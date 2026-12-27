package org.dbdatasync.biz.etl;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import org.dbdatasync.biz.dblink.DbLinkConnectionSource;
import org.dbdatasync.biz.sqlticket.SqlAuditReport;
import org.dbdatasync.biz.sqlticket.SqlAuditService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.scheduling.support.CronExpression;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * ETL 管道编排（Wave34 起，Wave35 增强）：DAG 步骤、拓扑校验、顺序执行。
 *
 * <p>Wave35 扩展：步骤类型（SQL / 数据同步任务 / 数据对比任务 / SQL 工单）、
 * cron 定时调度（由 {@link EtlPipelineScheduler} 注册到平台定时任务）、
 * 失败重试、并发保护与运行历史持久化（data/etl-pipeline-runs.json）。</p>
 *
 * <p>Wave37 扩展：管道定义导出（剔除运行态字段）、导入（新 id + “（导入）”后缀，
 * 默认仅手动运行，不继承 cron/enabled）与克隆（新 id + “（副本）”后缀，保留定义）。</p>
 */
@Component("etlPipelineService")
public class EtlPipelineService {

    public static final String STATUS_SUCCESS = "SUCCESS";
    public static final String STATUS_FAILED = "FAILED";
    public static final String STATUS_SKIPPED = "SKIPPED";

    public static final String TRIGGER_MANUAL = "MANUAL";
    public static final String TRIGGER_SCHEDULE = "SCHEDULE";
    public static final String TRIGGER_RERUN_NODE = "RERUN_NODE";

    public static final String TYPE_SQL = "SQL";
    public static final String TYPE_SYNC_TASK = "SYNC_TASK";
    public static final String TYPE_COMPARE_TASK = "COMPARE_TASK";
    public static final String TYPE_TICKET = "SQL_TICKET";
    public static final String TYPE_NOTICE = "NOTICE";
    public static final Set<String> SUPPORTED_TYPES = new LinkedHashSet<>(
            Arrays.asList(TYPE_SQL, TYPE_SYNC_TASK, TYPE_COMPARE_TASK, TYPE_TICKET, TYPE_NOTICE));

    private static final int MAX_STEPS = 50;
    private static final int MAX_RETRY = 3;
    private static final int MAX_RUN_HISTORY = 200;
    private static final int MAX_SQL_ROWS = 1000;
    private static final int QUERY_TIMEOUT_SECONDS = 60;
    private static final long RETRY_BACKOFF_MILLIS = 100L;
    private static final String HISTORY_FILE = "etl-pipeline-runs.json";

    private final Logger logger = LoggerFactory.getLogger(getClass());

    private final DbLinkConnectionSource connectionSource;
    private final Path filePath;
    private final Path historyPath;
    private final SqlAuditService auditService = new SqlAuditService();
    private final Object lock = new Object();
    private final Object historyLock = new Object();
    private final Set<String> running = ConcurrentHashMap.newKeySet();

    private EtlTaskInvoker invoker;
    private EtlNoticeSender noticeSender;
    private ApplicationEventPublisher publisher;

    public EtlPipelineService(DbLinkConnectionSource connectionSource,
                              @Value("${dbdatasync.etlPipeline.storePath:data/etl-pipelines.json}") String storePath) {
        this.connectionSource = connectionSource;
        String p = storePath == null || storePath.trim().isEmpty() ? "data/etl-pipelines.json" : storePath.trim();
        this.filePath = Paths.get(p).toAbsolutePath().normalize();
        Path parent = this.filePath.getParent();
        this.historyPath = (parent == null ? this.filePath : parent.resolve(HISTORY_FILE)).toAbsolutePath().normalize();
    }

    @Autowired(required = false)
    public void setTaskInvoker(EtlTaskInvoker invoker) {
        this.invoker = invoker;
    }

    @Autowired(required = false)
    public void setNoticeSender(EtlNoticeSender noticeSender) {
        this.noticeSender = noticeSender;
    }

    @Autowired(required = false)
    public void setEventPublisher(ApplicationEventPublisher publisher) {
        this.publisher = publisher;
    }

    public List<JSONObject> list() {
        List<JSONObject> all = load();
        all.sort((a, b) -> safe(b.getString("updatedAt")).compareTo(safe(a.getString("updatedAt"))));
        return all;
    }

    public JSONObject get(String id) {
        return find(load(), id);
    }

    /** 查询管道，不存在时返回 null（供调度器刷新使用）。 */
    public JSONObject find(String id) {
        return findOrNull(load(), id);
    }

    public JSONObject save(Map<String, String> params, boolean canOperate) {
        requireOperate(canOperate);
        String name = trim(params.get("name"));
        String connectorId = trim(params.get("connectorId"));
        if (name == null || name.length() > 100) throw new IllegalArgumentException("管道名称不能为空且不超过 100 字符");
        if (connectorId == null) throw new IllegalArgumentException("请选择数据源");
        JSONArray steps = normalizeSteps(parseSteps(params.get("steps")));
        validateAudit(steps);
        topoOrder(steps);
        String cron = normalizeCron(trim(params.get("cron")));
        boolean enabled = parseBool(params.get("enabled"), cron != null);
        boolean notifyOnFail = parseBool(params.get("notifyOnFail"), false);
        int retryCount = parseInt(params.get("retryCount"), 0, 0, MAX_RETRY, "重试次数");
        JSONObject saved;
        synchronized (lock) {
            List<JSONObject> all = load();
            String id = trim(params.get("id"));
            JSONObject p = id == null ? null : findOrNull(all, id);
            if (p == null) {
                p = new JSONObject();
                p.put("id", "PIPE-" + UUID.randomUUID().toString().replace("-", "").substring(0, 10).toUpperCase(Locale.ROOT));
                p.put("createdAt", now());
                all.add(p);
            }
            p.put("name", name);
            p.put("description", trim(params.get("description")));
            p.put("connectorId", connectorId);
            p.put("connectorName", trim(params.get("connectorName")));
            p.put("steps", steps);
            p.put("cron", cron);
            p.put("enabled", enabled);
            p.put("retryCount", retryCount);
            p.put("notifyOnFail", notifyOnFail);
            p.put("updatedAt", now());
            save(all);
            saved = p;
        }
        publishChanged(saved.getString("id"));
        return saved;
    }

    /** Wave37：导出管道定义（含 name/description/connectorId/connectorName/steps/cron/retryCount），剔除 id、createdAt/updatedAt 与 lastRun* 运行态字段。 */
    public JSONObject export(String id) {
        JSONObject p;
        synchronized (lock) {
            p = find(load(), id);
        }
        JSONObject out = new JSONObject();
        out.put("name", p.getString("name"));
        out.put("description", p.getString("description"));
        out.put("connectorId", p.getString("connectorId"));
        out.put("connectorName", p.getString("connectorName"));
        out.put("steps", p.getJSONArray("steps") == null ? new JSONArray() : p.getJSONArray("steps"));
        out.put("cron", p.getString("cron"));
        out.put("retryCount", p.getIntValue("retryCount", 0));
        return out;
    }

    /** Wave37：导入管道 JSON：校验后以新 id 保存，名称追加“（导入）”，默认仅手动运行（不继承 cron/enabled），并发布变更事件。 */
    public JSONObject importPipeline(String json, boolean canOperate) {
        requireOperate(canOperate);
        JSONObject in = parseImportJson(json);
        String name = trim(in.getString("name"));
        if (name == null) throw new IllegalArgumentException("导入失败：缺少管道名称（name）");
        if (name.length() > 100) throw new IllegalArgumentException("导入失败：管道名称不能超过 100 字符");
        JSONArray rawSteps = in.getJSONArray("steps");
        if (rawSteps == null || rawSteps.isEmpty()) throw new IllegalArgumentException("导入失败：缺少步骤（steps）");
        String connectorId = trim(in.getString("connectorId"));
        if (connectorId == null) throw new IllegalArgumentException("导入失败：缺少数据源（connectorId）");
        JSONArray steps;
        try {
            steps = normalizeSteps(rawSteps);
            validateAudit(steps);
            topoOrder(steps);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("导入失败：" + e.getMessage());
        }
        Map<String, String> params = new HashMap<>();
        params.put("name", nameWithSuffix(name, "（导入）"));
        params.put("description", trim(in.getString("description")));
        params.put("connectorId", connectorId);
        params.put("connectorName", trim(in.getString("connectorName")));
        params.put("steps", steps.toJSONString());
        params.put("cron", "");
        params.put("enabled", "false");
        params.put("retryCount", String.valueOf(parseInt(in.get("retryCount"), 0, 0, MAX_RETRY, "导入失败：重试次数")));
        return save(params, true);
    }

    /** Wave37：克隆管道：深拷贝定义（steps/cron/enabled/retryCount/connectorId 等），新 id 与“（副本）”后缀，不复制 lastRun* 运行态字段。 */
    public JSONObject clone(String id, boolean canOperate) {
        requireOperate(canOperate);
        JSONObject saved;
        synchronized (lock) {
            List<JSONObject> all = load();
            JSONObject src = find(all, id);
            JSONObject p = new JSONObject();
            p.put("id", "PIPE-" + UUID.randomUUID().toString().replace("-", "").substring(0, 10).toUpperCase(Locale.ROOT));
            p.put("name", nameWithSuffix(src.getString("name"), "（副本）"));
            p.put("description", src.getString("description"));
            p.put("connectorId", src.getString("connectorId"));
            p.put("connectorName", src.getString("connectorName"));
            p.put("steps", deepCopySteps(src.getJSONArray("steps")));
            p.put("cron", src.getString("cron"));
            p.put("enabled", src.getBooleanValue("enabled"));
            p.put("retryCount", src.getIntValue("retryCount", 0));
            p.put("createdAt", now());
            p.put("updatedAt", now());
            all.add(p);
            save(all);
            saved = p;
        }
        publishChanged(saved.getString("id"));
        return saved;
    }

    private static JSONObject parseImportJson(String json) {
        if (json == null || json.trim().isEmpty()) throw new IllegalArgumentException("导入失败：管道 JSON 不能为空");
        try {
            JSONObject o = JSON.parseObject(json.trim());
            if (o == null) throw new IllegalArgumentException("导入失败：管道 JSON 不能为空");
            return o;
        } catch (IllegalArgumentException e) {
            if (e.getMessage() != null && e.getMessage().startsWith("导入")) throw e;
            throw new IllegalArgumentException("导入失败：JSON 解析失败：" + e.getMessage());
        } catch (Exception e) {
            throw new IllegalArgumentException("导入失败：JSON 解析失败：" + e.getMessage());
        }
    }

    /** 名称追加后缀，超出 100 字符时先截断原名称。 */
    private static String nameWithSuffix(String name, String suffix) {
        String base = name == null ? "未命名管道" : name;
        if (base.length() + suffix.length() <= 100) return base + suffix;
        return base.substring(0, 100 - suffix.length()) + suffix;
    }

    private static JSONArray deepCopySteps(JSONArray steps) {
        if (steps == null) return new JSONArray();
        JSONArray copy = JSON.parseArray(steps.toJSONString());
        return copy == null ? new JSONArray() : copy;
    }

    public void remove(String id, boolean canOperate) {
        requireOperate(canOperate);
        String removedId;
        synchronized (lock) {
            List<JSONObject> all = load();
            JSONObject p = find(all, id);
            removedId = p.getString("id");
            all.remove(p);
            save(all);
        }
        publishChanged(removedId);
    }

    public JSONObject run(String id, String operator, boolean canOperate) {
        requireOperate(canOperate);
        return runInternal(id, operator, TRIGGER_MANUAL);
    }

    /** 定时任务触发入口：由调度器调用，操作者固定为 scheduler。 */
    public JSONObject runScheduled(String id) {
        return runInternal(id, "scheduler", TRIGGER_SCHEDULE);
    }

    private JSONObject runInternal(String id, String operator, String trigger) {
        String op = trim(operator) == null ? "unknown" : operator.trim();
        String pipelineId = trim(id);
        if (pipelineId == null) throw new IllegalArgumentException("管道不存在：null");
        if (!running.add(pipelineId)) throw new IllegalStateException("管道正在运行中，请稍后再试");
        try {
            synchronized (lock) {
                long runStartNanos = System.nanoTime();
                String startedAt = now();
                String runId = "RUN-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12).toUpperCase(Locale.ROOT);
                List<JSONObject> all = load();
                JSONObject p = find(all, id);
                String pid = p.getString("id");
                String pname = p.getString("name");
                JSONArray results = new JSONArray();
                boolean failed = false;
                String failMessage = null;
                int totalSteps = 0;
                try {
                    JSONArray steps = normalizeSteps(p.getJSONArray("steps"));
                    validateAudit(steps);
                    List<String> order = topoOrder(steps);
                    totalSteps = order.size();
                    Map<String, JSONObject> byId = new HashMap<>();
                    for (int i = 0; i < steps.size(); i++) {
                        byId.put(steps.getJSONObject(i).getString("id"), steps.getJSONObject(i));
                    }
                    int pipelineRetry = Math.min(Math.max(p.getIntValue("retryCount", 0), 0), MAX_RETRY);
                    Connection conn = null;
                    try {
                        if (needsConnection(steps)) {
                            try {
                                conn = connectionSource.open(p.getString("connectorId"));
                            } catch (Exception e) {
                                failed = true;
                                failMessage = "连接数据源失败：" + errorText(e);
                            }
                        }
                        if (!failed) {
                            for (String sid : order) {
                                JSONObject step = byId.get(sid);
                                JSONObject r = new JSONObject();
                                r.put("id", sid);
                                r.put("name", step.getString("name"));
                                r.put("type", step.getString("type"));
                                if (failed) {
                                    r.put("status", STATUS_SKIPPED);
                                    r.put("message", "上游步骤失败，已跳过");
                                    results.add(r);
                                    continue;
                                }
                                int retries = step.getIntValue("retryCount", 0);
                                if (retries <= 0) retries = pipelineRetry;
                                if (retries < 0) retries = 0;
                                if (retries > MAX_RETRY) retries = MAX_RETRY;
                                int attempts = 0;
                                String message = null;
                                String error = null;
                                long start = System.nanoTime();
                                for (int i = 0; i <= retries; i++) {
                                    attempts++;
                                    try {
                                        message = executeStep(step, conn, op);
                                        error = null;
                                        break;
                                    } catch (Exception e) {
                                        error = errorText(e);
                                        if (i < retries) {
                                            try {
                                                Thread.sleep(RETRY_BACKOFF_MILLIS);
                                            } catch (InterruptedException ie) {
                                                Thread.currentThread().interrupt();
                                                break;
                                            }
                                        }
                                    }
                                }
                                r.put("attempts", attempts);
                                r.put("elapsedMillis", (System.nanoTime() - start) / 1000000L);
                                if (error == null) {
                                    r.put("status", STATUS_SUCCESS);
                                    r.put("message", message);
                                } else {
                                    failed = true;
                                    r.put("status", STATUS_FAILED);
                                    String retryNote = attempts > 1 ? "（已重试 " + (attempts - 1) + " 次）" : "";
                                    r.put("message", "执行失败" + retryNote + "：" + error);
                                }
                                results.add(r);
                            }
                        }
                    } finally {
                        closeQuietly(conn);
                    }
                } catch (Exception e) {
                    failed = true;
                    failMessage = errorText(e);
                }
                String status = failed ? STATUS_FAILED : STATUS_SUCCESS;
                String runMessage = failMessage != null ? failMessage
                        : failed ? "部分步骤执行失败，后续步骤已跳过"
                        : "全部 " + totalSteps + " 个步骤执行成功";
                long elapsedMillis = (System.nanoTime() - runStartNanos) / 1000000L;

                p.put("lastRunId", runId);
                p.put("lastRunStatus", status);
                p.put("lastRunAt", startedAt);
                p.put("lastRunBy", op);
                p.put("lastRunTrigger", trigger);
                p.put("lastRunMessage", runMessage);
                p.put("lastRunResults", results);
                p.put("updatedAt", now());
                save(all);

                JSONObject record = new JSONObject();
                record.put("runId", runId);
                record.put("pipelineId", pid);
                record.put("pipelineName", pname);
                record.put("trigger", trigger);
                record.put("operator", op);
                record.put("status", status);
                record.put("startedAt", startedAt);
                record.put("finishedAt", now());
                record.put("elapsedMillis", elapsedMillis);
                record.put("message", runMessage);
                record.put("results", results);
                appendHistory(record);
                if (failed && p.getBooleanValue("notifyOnFail")) {
                    EtlNoticeSender sender = this.noticeSender;
                    if (sender != null) {
                        try {
                            String brief = runMessage == null ? "" : (runMessage.length() > 200 ? runMessage.substring(0, 200) : runMessage);
                            sender.send("ETL 管道失败：" + pname, op + " 于 " + startedAt + " 运行失败：" + brief, null);
                        } catch (Exception e) {
                            logger.warn("管道失败通知发送异常：{}", errorText(e));
                        }
                    }
                }
                return p;
            }
        } finally {
            running.remove(pipelineId);
        }
    }

    /**
     * Wave38-B：单节点重跑。仅执行指定节点（带该节点自身 retryCount 重试逻辑），
     * 并更新该节点在 lastRunResults 中的条目；运行历史 trigger 固定为 RERUN_NODE。
     */
    public JSONObject rerunNode(String pipelineId, String nodeId, String operator, boolean canOperate) {
        requireOperate(canOperate);
        String op = trim(operator) == null ? "unknown" : operator.trim();
        String pid = trim(pipelineId);
        if (pid == null) throw new IllegalArgumentException("管道不存在：null");
        if (!running.add(pid)) throw new IllegalStateException("管道正在运行中，请稍后再试");
        try {
            synchronized (lock) {
                long runStartNanos = System.nanoTime();
                String startedAt = now();
                String runId = "RUN-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12).toUpperCase(Locale.ROOT);
                List<JSONObject> all = load();
                JSONObject p = find(all, pipelineId);
                String targetNode = trim(nodeId);
                JSONArray steps = normalizeSteps(p.getJSONArray("steps"));
                JSONObject step = null;
                if (targetNode != null) {
                    for (int i = 0; i < steps.size(); i++) {
                        JSONObject s = steps.getJSONObject(i);
                        if (targetNode.equals(s.getString("id"))) {
                            step = s;
                            break;
                        }
                    }
                }
                if (step == null) throw new IllegalArgumentException("节点不存在：" + targetNode);

                JSONArray lastResults = p.getJSONArray("lastRunResults");
                Map<String, String> lastStatus = new HashMap<>();
                if (lastResults != null) {
                    for (int i = 0; i < lastResults.size(); i++) {
                        JSONObject r = lastResults.getJSONObject(i);
                        if (r != null && r.getString("id") != null) lastStatus.put(r.getString("id"), r.getString("status"));
                    }
                }
                JSONArray deps = step.getJSONArray("dependsOn");
                if (deps != null) {
                    for (int j = 0; j < deps.size(); j++) {
                        String d = deps.getString(j);
                        if (!STATUS_SUCCESS.equals(lastStatus.get(d))) {
                            throw new IllegalArgumentException("上游节点未成功，不能重跑");
                        }
                    }
                }

                int retries = Math.min(Math.max(step.getIntValue("retryCount", 0), 0), MAX_RETRY);
                Connection conn = null;
                boolean openFailed = false;
                String openError = null;
                if (TYPE_SQL.equals(step.getString("type"))) {
                    try {
                        conn = connectionSource.open(p.getString("connectorId"));
                    } catch (Exception e) {
                        openFailed = true;
                        openError = "连接数据源失败：" + errorText(e);
                    }
                }
                int attempts = 0;
                String message = null;
                String error = openFailed ? openError : null;
                long start = System.nanoTime();
                try {
                    if (!openFailed) {
                        for (int i = 0; i <= retries; i++) {
                            attempts++;
                            try {
                                message = executeStep(step, conn, op);
                                error = null;
                                break;
                            } catch (Exception e) {
                                error = errorText(e);
                                if (i < retries) {
                                    try {
                                        Thread.sleep(RETRY_BACKOFF_MILLIS);
                                    } catch (InterruptedException ie) {
                                        Thread.currentThread().interrupt();
                                        break;
                                    }
                                }
                            }
                        }
                    }
                } finally {
                    closeQuietly(conn);
                }

                JSONObject r = new JSONObject();
                r.put("id", targetNode);
                r.put("name", step.getString("name"));
                r.put("type", step.getString("type"));
                r.put("attempts", attempts);
                r.put("elapsedMillis", (System.nanoTime() - start) / 1000000L);
                if (error == null) {
                    r.put("status", STATUS_SUCCESS);
                    r.put("message", message);
                } else {
                    r.put("status", STATUS_FAILED);
                    String retryNote = attempts > 1 ? "（已重试 " + (attempts - 1) + " 次）" : "";
                    r.put("message", "执行失败" + retryNote + "：" + error);
                }
                String status = STATUS_FAILED.equals(r.getString("status")) ? STATUS_FAILED : STATUS_SUCCESS;
                String runMessage = "重跑节点 " + targetNode + "：" + r.getString("message");

                JSONArray merged = new JSONArray();
                boolean replaced = false;
                if (lastResults != null) {
                    for (int i = 0; i < lastResults.size(); i++) {
                        JSONObject old = lastResults.getJSONObject(i);
                        if (old == null) continue;
                        if (targetNode.equals(old.getString("id"))) {
                            merged.add(r);
                            replaced = true;
                        } else {
                            merged.add(old);
                        }
                    }
                }
                if (!replaced) merged.add(r);

                p.put("lastRunId", runId);
                p.put("lastRunStatus", status);
                p.put("lastRunAt", startedAt);
                p.put("lastRunBy", op);
                p.put("lastRunTrigger", TRIGGER_RERUN_NODE);
                p.put("lastRunMessage", runMessage);
                p.put("lastRunResults", merged);
                p.put("updatedAt", now());
                save(all);

                JSONArray results = new JSONArray();
                results.add(r);
                JSONObject record = new JSONObject();
                record.put("runId", runId);
                record.put("pipelineId", p.getString("id"));
                record.put("pipelineName", p.getString("name"));
                record.put("trigger", TRIGGER_RERUN_NODE);
                record.put("operator", op);
                record.put("status", status);
                record.put("startedAt", startedAt);
                record.put("finishedAt", now());
                record.put("elapsedMillis", (System.nanoTime() - runStartNanos) / 1000000L);
                record.put("message", runMessage);
                record.put("results", results);
                appendHistory(record);
                // Wave44：单节点重跑失败同样遵循管道级失败通知开关
                if (STATUS_FAILED.equals(status) && p.getBooleanValue("notifyOnFail")) {
                    try {
                        EtlNoticeSender sender = this.noticeSender;
                        if (sender != null) {
                            String brief = runMessage.length() > 200 ? runMessage.substring(0, 200) : runMessage;
                            sender.send("ETL 管道失败：" + p.getString("name"),
                                    op + " 于 " + startedAt + " 重跑节点失败：" + brief, null);
                        }
                    } catch (Exception notifyError) {
                        logger.warn("ETL pipeline {} rerun notify failed: {}", p.getString("id"), notifyError.getMessage());
                    }
                }
                return p;
            }
        } finally {
            running.remove(pid);
        }
    }

    private String executeStep(JSONObject step, Connection conn, String operator) throws Exception {
        String type = step.getString("type");
        if (type == null) type = TYPE_SQL;
        if (TYPE_SQL.equals(type)) {
            if (conn == null) throw new SQLException("数据源连接不可用");
            Statement st = null;
            ResultSet rs = null;
            try {
                st = conn.createStatement();
                int stepTimeout = step.getIntValue("timeoutSeconds", 0);
                st.setQueryTimeout(stepTimeout > 0 ? stepTimeout : QUERY_TIMEOUT_SECONDS);
                boolean hasRs = st.execute(step.getString("sql"));
                if (hasRs) {
                    rs = st.getResultSet();
                    int c = 0;
                    while (rs.next() && c < MAX_SQL_ROWS) c++;
                    return "查询返回 " + c + (c >= MAX_SQL_ROWS ? "+ 行（上限 " + MAX_SQL_ROWS + "）" : " 行");
                }
                return "影响 " + st.getUpdateCount() + " 行";
            } finally {
                closeQuietly(rs);
                closeQuietly(st);
            }
        }
        if (TYPE_NOTICE.equals(type)) {
            EtlNoticeSender sender = this.noticeSender;
            if (sender == null) throw new IllegalStateException("未配置通知发送器");
            String noticeContent = step.getString("content");
            String receiver = trim(step.getString("refId"));
            sender.send("ETL 管道通知", noticeContent, receiver);
            String brief = noticeContent == null ? "" : (noticeContent.length() > 40 ? noticeContent.substring(0, 40) + "…" : noticeContent);
            return "通知已发送" + (receiver == null ? "" : "（" + receiver + "）") + "：" + brief;
        }
        EtlTaskInvoker inv = this.invoker;
        if (inv == null) throw new IllegalStateException("未配置任务执行器");
        String refId = step.getString("refId");
        if (TYPE_SYNC_TASK.equals(type)) {
            String m = inv.startSync(refId);
            return "已触发数据同步任务 " + refId + (trim(m) == null ? "" : "：" + m);
        }
        if (TYPE_COMPARE_TASK.equals(type)) {
            String m = inv.startCompare(refId);
            return "已触发数据对比任务 " + refId + (trim(m) == null ? "" : "：" + m);
        }
        if (TYPE_TICKET.equals(type)) {
            String m = inv.executeTicket(refId, operator, true);
            return trim(m) == null ? "已执行 SQL 工单 " + refId : m;
        }
        throw new IllegalArgumentException("不支持的步骤类型：" + type);
    }

    /** 最近运行历史（最新在前）。 */
    public List<JSONObject> listRuns(String pipelineId, int limit) {
        int max = limit <= 0 ? 20 : Math.min(limit, 100);
        String pid = trim(pipelineId);
        JSONArray arr = loadJsonArray(historyPath);
        List<JSONObject> out = new ArrayList<>();
        for (int i = arr.size() - 1; i >= 0 && out.size() < max; i--) {
            JSONObject r = arr.getJSONObject(i);
            if (r == null) continue;
            if (pid != null && !pid.equals(r.getString("pipelineId"))) continue;
            out.add(r);
        }
        return out;
    }

    public JSONObject getRun(String runId) {
        String target = trim(runId);
        if (target == null) throw new IllegalArgumentException("运行记录不存在：null");
        JSONArray arr = loadJsonArray(historyPath);
        for (int i = arr.size() - 1; i >= 0; i--) {
            JSONObject r = arr.getJSONObject(i);
            if (r != null && target.equals(r.getString("runId"))) return r;
        }
        throw new IllegalArgumentException("运行记录不存在：" + target);
    }

    private void appendHistory(JSONObject record) {
        synchronized (historyLock) {
            JSONArray arr = loadJsonArray(historyPath);
            arr.add(record);
            while (arr.size() > MAX_RUN_HISTORY) arr.remove(0);
            writeJson(historyPath, arr, "ETL 运行历史");
        }
    }

    private void validateAudit(JSONArray steps) {
        for (int i = 0; i < steps.size(); i++) {
            JSONObject s = steps.getJSONObject(i);
            if (!TYPE_SQL.equals(s.getString("type"))) continue;
            SqlAuditReport report = auditService.audit(s.getString("sql"));
            if (!report.isPassed()) {
                throw new IllegalArgumentException("步骤 " + s.getString("id") + " SQL 审核未通过（阻断 " + report.getBlockCount() + " 项）");
            }
        }
    }

    private JSONArray parseSteps(String text) {
        if (text == null || text.trim().isEmpty()) throw new IllegalArgumentException("请填写步骤 JSON");
        try {
            JSONArray arr = JSON.parseArray(text.trim());
            if (arr == null) throw new IllegalArgumentException("步骤 JSON 必须是数组");
            return arr;
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalArgumentException("步骤 JSON 解析失败：" + e.getMessage());
        }
    }

    private JSONArray normalizeSteps(JSONArray raw) {
        if (raw == null || raw.isEmpty()) throw new IllegalArgumentException("至少需要 1 个步骤");
        if (raw.size() > MAX_STEPS) throw new IllegalArgumentException("步骤不能超过 " + MAX_STEPS + " 个");
        JSONArray out = new JSONArray();
        Set<String> ids = new LinkedHashSet<>();
        for (int i = 0; i < raw.size(); i++) {
            JSONObject in = raw.getJSONObject(i);
            if (in == null) throw new IllegalArgumentException("步骤 " + (i + 1) + " 不能为空");
            String sid = trim(in.getString("id"));
            if (sid == null || !sid.matches("[A-Za-z0-9_-]{1,32}")) throw new IllegalArgumentException("步骤 " + (i + 1) + " 的 id 必须为 1-32 位字母数字_-");
            if (!ids.add(sid)) throw new IllegalArgumentException("步骤 id 重复：" + sid);
            String type = trim(in.getString("type"));
            type = type == null ? TYPE_SQL : type.toUpperCase(Locale.ROOT);
            if (!SUPPORTED_TYPES.contains(type)) throw new IllegalArgumentException("步骤 " + sid + " 的类型不支持：" + type);
            String sql = trim(in.getString("sql"));
            String refId = trim(in.getString("refId"));
            String content = null;
            if (TYPE_NOTICE.equals(type)) {
                content = trim(in.getString("content"));
                if (content == null) throw new IllegalArgumentException("步骤 " + sid + " 缺少通知内容（content）");
                if (content.length() > 500) throw new IllegalArgumentException("步骤 " + sid + " 的通知内容不能超过 500 字符");
                sql = null;
            } else if (TYPE_SQL.equals(type)) {
                if (sql == null) throw new IllegalArgumentException("步骤 " + sid + " 缺少 SQL");
            } else {
                if (refId == null) throw new IllegalArgumentException("步骤 " + sid + " 缺少引用任务 ID（refId）");
                if (refId.length() > 64) throw new IllegalArgumentException("步骤 " + sid + " 的 refId 不能超过 64 字符");
                sql = null;
            }
            JSONObject s = new JSONObject();
            s.put("id", sid);
            s.put("type", type);
            s.put("name", trim(in.getString("name")) == null ? sid : trim(in.getString("name")));
            s.put("sql", sql);
            s.put("refId", refId);
            s.put("content", content);
            s.put("retryCount", parseInt(in.get("retryCount"), 0, 0, MAX_RETRY, "步骤 " + sid + " 的重试次数"));
            s.put("timeoutSeconds", parseStepTimeout(in.get("timeoutSeconds"), "步骤 " + sid + " 超时"));
            JSONArray deps = new JSONArray();
            JSONArray din = in.getJSONArray("dependsOn");
            if (din != null) {
                for (int j = 0; j < din.size(); j++) {
                    String d = trim(String.valueOf(din.get(j)));
                    if (d != null && !d.isEmpty()) deps.add(d);
                }
            }
            s.put("dependsOn", deps);
            out.add(s);
        }
        for (int i = 0; i < out.size(); i++) {
            JSONObject s = out.getJSONObject(i);
            JSONArray deps = s.getJSONArray("dependsOn");
            for (int j = 0; j < deps.size(); j++) {
                String d = deps.getString(j);
                if (d.equals(s.getString("id"))) throw new IllegalArgumentException("步骤 " + d + " 不能依赖自身");
                if (!ids.contains(d)) throw new IllegalArgumentException("步骤 " + s.getString("id") + " 依赖不存在的步骤：" + d);
            }
        }
        return out;
    }

    private List<String> topoOrder(JSONArray steps) {
        Map<String, Integer> indegree = new LinkedHashMap<>();
        Map<String, List<String>> next = new LinkedHashMap<>();
        for (int i = 0; i < steps.size(); i++) {
            JSONObject s = steps.getJSONObject(i);
            String id = s.getString("id");
            indegree.put(id, s.getJSONArray("dependsOn").size());
            next.put(id, new ArrayList<>());
        }
        for (int i = 0; i < steps.size(); i++) {
            JSONObject s = steps.getJSONObject(i);
            JSONArray deps = s.getJSONArray("dependsOn");
            for (int j = 0; j < deps.size(); j++) next.get(deps.getString(j)).add(s.getString("id"));
        }
        Deque<String> q = new ArrayDeque<>();
        for (Map.Entry<String, Integer> e : indegree.entrySet()) if (e.getValue() == 0) q.add(e.getKey());
        List<String> order = new ArrayList<>();
        while (!q.isEmpty()) {
            String cur = q.poll();
            order.add(cur);
            for (String n : next.get(cur)) {
                int v = indegree.get(n) - 1;
                indegree.put(n, v);
                if (v == 0) q.add(n);
            }
        }
        if (order.size() != steps.size()) throw new IllegalArgumentException("步骤依赖存在循环，无法确定执行顺序");
        return order;
    }

    private static boolean needsConnection(JSONArray steps) {
        for (int i = 0; i < steps.size(); i++) {
            if (TYPE_SQL.equals(steps.getJSONObject(i).getString("type"))) return true;
        }
        return false;
    }

    private static String normalizeCron(String raw) {
        if (raw == null) return null;
        String expr = raw.trim().replaceAll("\\s+", " ");
        if (expr.isEmpty()) return null;
        String[] parts = expr.split(" ");
        String six = parts.length == 5 ? "0 " + expr : expr;
        try {
            CronExpression.parse(six);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("cron 表达式不合法（支持 5 位「分 时 日 月 周」或 6 位「秒 分 时 日 月 周」）：" + e.getMessage());
        }
        return six;
    }

    private static boolean parseBool(Object raw, boolean def) {
        String text = raw == null ? null : trim(String.valueOf(raw));
        if (text == null) return def;
        if ("true".equalsIgnoreCase(text) || "1".equals(text) || "on".equalsIgnoreCase(text) || "yes".equalsIgnoreCase(text)) return true;
        if ("false".equalsIgnoreCase(text) || "0".equals(text) || "off".equalsIgnoreCase(text) || "no".equalsIgnoreCase(text)) return false;
        throw new IllegalArgumentException("启用状态必须为 true 或 false");
    }

    private static int parseInt(Object raw, int def, int min, int max, String label) {
        String text = raw == null ? null : trim(String.valueOf(raw));
        if (text == null) return def;
        try {
            int v = Integer.parseInt(text);
            if (v < min || v > max) throw new IllegalArgumentException(label + "必须为 " + min + "–" + max + " 的整数");
            return v;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(label + "必须为 " + min + "–" + max + " 的整数");
        }
    }

    private static int parseStepTimeout(Object raw, String label) {
        String text = raw == null ? null : trim(String.valueOf(raw));
        if (text == null) return 0;
        int v;
        try {
            v = Integer.parseInt(text);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(label + "必须为 5-600 秒");
        }
        if (v != 0 && (v < 5 || v > 600)) {
            throw new IllegalArgumentException(label + "必须为 5-600 秒");
        }
        return v;
    }

    private List<JSONObject> load() {
        JSONArray arr = loadJsonArray(filePath);
        List<JSONObject> out = new ArrayList<>();
        for (int i = 0; i < arr.size(); i++) {
            JSONObject o = arr.getJSONObject(i);
            if (o != null) out.add(o);
        }
        return out;
    }

    private JSONArray loadJsonArray(Path path) {
        try {
            if (!Files.exists(path)) return new JSONArray();
            String text = new String(Files.readAllBytes(path), StandardCharsets.UTF_8).trim();
            if (text.isEmpty()) return new JSONArray();
            JSONArray arr = JSON.parseArray(text);
            return arr == null ? new JSONArray() : arr;
        } catch (Exception e) {
            try {
                Files.move(path, path.resolveSibling(path.getFileName().toString() + ".corrupt"), StandardCopyOption.REPLACE_EXISTING);
            } catch (Exception ignore) {
            }
            return new JSONArray();
        }
    }

    private void save(List<JSONObject> all) {
        writeJson(filePath, all, "ETL 管道");
    }

    private void writeJson(Path path, Object value, String label) {
        try {
            Path parent = path.getParent();
            if (parent != null) Files.createDirectories(parent);
            Path tmp = path.resolveSibling(path.getFileName().toString() + ".tmp");
            Files.write(tmp, JSON.toJSONString(value).getBytes(StandardCharsets.UTF_8));
            try {
                Files.move(tmp, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, path, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (Exception e) {
            throw new IllegalStateException(label + "存储失败：" + e.getMessage(), e);
        }
    }

    private void publishChanged(String id) {
        ApplicationEventPublisher pub = this.publisher;
        if (pub == null || id == null) return;
        try {
            pub.publishEvent(new EtlPipelineChangedEvent(id));
        } catch (Exception ignore) {
        }
    }

    private static JSONObject find(List<JSONObject> all, String id) {
        JSONObject p = findOrNull(all, id);
        if (p == null) throw new IllegalArgumentException("管道不存在：" + trim(id));
        return p;
    }

    private static JSONObject findOrNull(List<JSONObject> all, String id) {
        String target = trim(id);
        if (target == null) return null;
        for (JSONObject p : all) if (target.equals(p.getString("id"))) return p;
        return null;
    }

    private static void requireOperate(boolean canOperate) {
        if (!canOperate) throw new SecurityException("当前账号为只读角色，无法执行该 ETL 管道操作");
    }

    private static String errorText(Exception e) {
        return e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
    }

    private static String now() {
        return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(new Date());
    }

    private static String trim(String v) {
        if (v == null) return null;
        String t = v.trim();
        return t.isEmpty() ? null : t;
    }

    private static String safe(String v) {
        return v == null ? "" : v;
    }

    private static void closeQuietly(AutoCloseable c) {
        if (c != null) try {
            c.close();
        } catch (Exception ignore) {
        }
    }
}
