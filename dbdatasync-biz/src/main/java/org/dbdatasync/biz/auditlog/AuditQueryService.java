package org.dbdatasync.biz.auditlog;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import org.dbdatasync.biz.sqlticket.SqlTicket;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 操作审计查询中心（Wave38-C）：聚合 ETL 运行历史（data/etl-pipeline-runs.json）
 * 与 SQL 工单记录（data/sql-tickets.json），统一输出审计条目。
 *
 * <p>纯只读服务：不写源文件，损坏文件仅告警并按空源容错，绝不影响其他模块。
 * 统一条目结构：{id, source, operator, action, status, targetName, time, detail}。</p>
 */
@Component("auditQueryService")
public class AuditQueryService {

    public static final String SOURCE_ETL = "ETL";
    public static final String SOURCE_SQL_TICKET = "SQL_TICKET";

    private static final int DEFAULT_LIMIT = 100;
    private static final int MAX_LIMIT = 500;
    private static final String DEFAULT_ETL_RUNS = "data/etl-pipeline-runs.json";
    private static final String DEFAULT_TICKETS = "data/sql-tickets.json";

    private final Logger logger = LoggerFactory.getLogger(getClass());

    private final Path etlRunsPath;
    private final Path ticketsPath;
    private final Path operationLogPath;

    @org.springframework.beans.factory.annotation.Autowired
    public AuditQueryService(
            @Value("${dbdatasync.audit.storeEtlRuns:data/etl-pipeline-runs.json}") String etlRunsPath,
            @Value("${dbdatasync.audit.storeTickets:data/sql-tickets.json}") String ticketsPath,
            @Value("${dbdatasync.audit.operationLogPath:data/operation-logs.json}") String operationLogPath) {
        this.etlRunsPath = resolve(etlRunsPath, DEFAULT_ETL_RUNS);
        this.ticketsPath = resolve(ticketsPath, DEFAULT_TICKETS);
        this.operationLogPath = resolve(operationLogPath, "data/operation-logs.json");
    }

    /** 兼容 Wave38 两参构造（测试用）。 */
    public AuditQueryService(String etlRunsPath, String ticketsPath) {
        this(etlRunsPath, ticketsPath, "data/operation-logs.json");
    }

    /**
     * 统一审计查询：operator 模糊、beginTime/endTime 闭区间（yyyy-MM-dd HH:mm:ss 字符串比较，
     * ETL 按 startedAt、工单按 createdAt）、source（ETL/SQL_TICKET/LOGIN/CONFIG/CONNECTOR/ROLLBACK，空=全部）、limit（默认 100 上限 500）。
     * 结果按 time 降序返回。
     */
    public List<JSONObject> query(Map<String, String> params) {
        Map<String, String> p = params == null ? Collections.<String, String>emptyMap() : params;
        String operator = trimToNull(p.get("operator"));
        String beginTime = trimToNull(p.get("beginTime"));
        String endTime = trimToNull(p.get("endTime"));
        String source = trimToNull(p.get("source"));
        int limit = parseLimit(p.get("limit"));

        List<JSONObject> merged = new ArrayList<>();
        if (source == null || source.isEmpty() || SOURCE_ETL.equalsIgnoreCase(source)) {
            merged.addAll(loadEtlRuns());
        }
        if (source == null || source.isEmpty() || "LOGIN".equalsIgnoreCase(source)
                || "CONFIG".equalsIgnoreCase(source) || "CONNECTOR".equalsIgnoreCase(source)
                || "ROLLBACK".equalsIgnoreCase(source)) {
            merged.addAll(loadOperationLogs(source));
        }
        if (source == null || source.isEmpty() || SOURCE_SQL_TICKET.equalsIgnoreCase(source)) {
            merged.addAll(loadTickets());
        }

        String opLower = operator == null ? null : operator.toLowerCase();
        List<JSONObject> out = new ArrayList<>();
        for (JSONObject entry : merged) {
            if (opLower != null && !safe(entry.getString("operator")).toLowerCase().contains(opLower)) {
                continue;
            }
            String time = safe(entry.getString("time"));
            if (beginTime != null && time.compareTo(beginTime) < 0) {
                continue;
            }
            if (endTime != null && time.compareTo(endTime) > 0) {
                continue;
            }
            out.add(entry);
        }

        out.sort(new Comparator<JSONObject>() {
            @Override
            public int compare(JSONObject a, JSONObject b) {
                return safe(b.getString("time")).compareTo(safe(a.getString("time")));
            }
        });
        if (out.size() > limit) {
            return new ArrayList<>(out.subList(0, limit));
        }
        return out;
    }

    /** ETL 运行历史 → 审计条目（单源异常容错返回空）。 */
    private List<JSONObject> loadEtlRuns() {
        List<JSONObject> out = new ArrayList<>();
        try {
            JSONArray arr = loadJsonArray(etlRunsPath);
            for (int i = 0; i < arr.size(); i++) {
                JSONObject r = arr.getJSONObject(i);
                if (r == null) {
                    continue;
                }
                JSONObject entry = new JSONObject();
                entry.put("id", firstNonBlank(r.getString("runId"), r.getString("id")));
                entry.put("source", SOURCE_ETL);
                entry.put("operator", safe(r.getString("operator")));
                entry.put("action", "运行");
                entry.put("status", safe(r.getString("status")));
                entry.put("targetName", firstNonBlank(r.getString("pipelineName"), r.getString("pipelineId")));
                entry.put("time", safe(r.getString("startedAt")));
                entry.put("detail", buildEtlDetail(r));
                out.add(entry);
            }
        } catch (Exception e) {
            logger.warn("ETL 运行审计源读取失败：{}", e.getMessage());
        }
        return out;
    }

    /** SQL 工单 → 审计条目（单源异常容错返回空）。 */
    private List<JSONObject> loadTickets() {
        List<JSONObject> out = new ArrayList<>();
        try {
            String text = readText(ticketsPath);
            if (text != null) {
                List<SqlTicket> tickets = JSON.parseArray(text, SqlTicket.class);
                if (tickets != null) {
                    for (SqlTicket t : tickets) {
                        if (t != null) {
                            out.add(ticketEntry(t));
                        }
                    }
                }
            }
        } catch (Exception e) {
            logger.warn("SQL 工单审计源读取失败：{}", e.getMessage());
        }
        return out;
    }

    private JSONObject ticketEntry(SqlTicket t) {
        String status = safe(t.getStatus());
        JSONObject entry = new JSONObject();
        entry.put("id", firstNonBlank(t.getId()));
        entry.put("source", SOURCE_SQL_TICKET);
        entry.put("operator", ticketOperator(t, status));
        entry.put("action", ticketAction(status));
        entry.put("status", status);
        entry.put("targetName", firstNonBlank(t.getTitle()));
        entry.put("time", safe(t.getCreatedAt()));
        entry.put("detail", ticketDetail(t));
        return entry;
    }

    /** 当前状态对应动作的责任人：审批类取 reviewer、执行类取 executor，否则取 submitter。 */
    private String ticketOperator(SqlTicket t, String status) {
        if ("APPROVED".equals(status) || "REJECTED".equals(status)) {
            String reviewer = trimToNull(t.getReviewer());
            if (reviewer != null) {
                return reviewer;
            }
        }
        if ("EXECUTED".equals(status) || "FAILED".equals(status)) {
            String executor = trimToNull(t.getExecutor());
            if (executor != null) {
                return executor;
            }
        }
        String submitter = trimToNull(t.getSubmitter());
        return submitter == null ? "" : submitter;
    }

    private String ticketAction(String status) {
        if ("PENDING".equals(status)) {
            return "提交";
        }
        if ("APPROVED".equals(status)) {
            return "审批";
        }
        if ("REJECTED".equals(status)) {
            return "驳回";
        }
        if ("EXECUTED".equals(status)) {
            return "执行";
        }
        if ("FAILED".equals(status)) {
            return "执行失败";
        }
        if ("CANCELLED".equals(status)) {
            return "取消";
        }
        return "操作";
    }

    private String ticketDetail(SqlTicket t) {
        List<String> parts = new ArrayList<>();
        String executeMessage = trimToNull(t.getExecuteMessage());
        if (executeMessage != null) {
            parts.add(executeMessage);
        }
        String reviewComment = trimToNull(t.getReviewComment());
        if (reviewComment != null) {
            parts.add("审批意见：" + reviewComment);
        }
        String sqlType = trimToNull(t.getSqlType());
        if (sqlType != null) {
            parts.add("SQL 类型：" + sqlType);
        }
        return parts.isEmpty() ? "-" : String.join(" · ", parts);
    }

    private String buildEtlDetail(JSONObject r) {
        List<String> parts = new ArrayList<>();
        String trigger = trimToNull(r.getString("trigger"));
        if (trigger != null) {
            parts.add("触发：" + trigger);
        }
        String message = trimToNull(r.getString("message"));
        if (message != null) {
            parts.add(message);
        }
        return parts.isEmpty() ? "-" : String.join(" · ", parts);
    }

    /** 只读解析 JSON 数组：不存在 / 空文件 / 损坏均返回空数组（不移动源文件）。 */
    private JSONArray loadJsonArray(Path path) {
        try {
            String text = readText(path);
            if (text == null) {
                return new JSONArray();
            }
            JSONArray arr = JSON.parseArray(text);
            return arr == null ? new JSONArray() : arr;
        } catch (Exception e) {
            logger.warn("审计源文件解析失败（{}）：{}", path, e.getMessage());
            return new JSONArray();
        }
    }

    private String readText(Path path) {
        try {
            if (!Files.exists(path)) {
                return null;
            }
            String text = new String(Files.readAllBytes(path), StandardCharsets.UTF_8).trim();
            return text.isEmpty() ? null : text;
        } catch (Exception e) {
            logger.warn("审计源文件读取失败（{}）：{}", path, e.getMessage());
            return null;
        }
    }

    private static int parseLimit(String raw) {
        String v = trimToNull(raw);
        if (v == null) {
            return DEFAULT_LIMIT;
        }
        try {
            int n = Integer.parseInt(v);
            if (n <= 0) {
                return DEFAULT_LIMIT;
            }
            return Math.min(n, MAX_LIMIT);
        } catch (NumberFormatException e) {
            return DEFAULT_LIMIT;
        }
    }

    private static Path resolve(String raw, String fallback) {
        String v = trimToNull(raw);
        return Paths.get(v == null ? fallback : v).toAbsolutePath().normalize();
    }

    private static String firstNonBlank(String... values) {
        if (values != null) {
            for (String v : values) {
                String s = trimToNull(v);
                if (s != null) {
                    return s;
                }
            }
        }
        return "-";
    }

    private static String trimToNull(String s) {
        if (s == null) {
            return null;
        }
        String v = s.trim();
        return v.isEmpty() ? null : v;
    }

    private static String safe(String s) {
        return s == null ? "" : s;
    }

    /** Wave39-A：操作埋点源（data/operation-logs.json，条目已按统一结构写入）。 */
    private List<JSONObject> loadOperationLogs(String sourceFilter) {
        try {
            if (!Files.exists(operationLogPath)) {
                return new ArrayList<>();
            }
            String text = new String(Files.readAllBytes(operationLogPath), java.nio.charset.StandardCharsets.UTF_8).trim();
            if (text.isEmpty()) {
                return new ArrayList<>();
            }
            JSONArray arr = JSON.parseArray(text);
            List<JSONObject> out = new ArrayList<>();
            if (arr != null) {
                for (int i = 0; i < arr.size(); i++) {
                    JSONObject o = arr.getJSONObject(i);
                    if (o != null && (sourceFilter == null || sourceFilter.isEmpty()
                            || sourceFilter.equalsIgnoreCase(o.getString("source")))) {
                        out.add(o);
                    }
                }
            }
            return out;
        } catch (Exception e) {
            logger.warn("audit read operation logs failed: {}", e.getMessage());
            return new ArrayList<>();
        }
    }

    /**
     * 审计记录 CSV 导出（Wave50-A）：过滤条件与 {@link #query} 一致
     * （operator/source/beginTime/endTime），导出上限 500 条、时间降序；
     * UTF-8 BOM 头便于 Excel 直接打开，来源/状态转中文标签，字段含逗号/引号/换行时双引号包裹并双写引号。
     */
    public String exportCsv(Map<String, String> params) {
        Map<String, String> p = new HashMap<String, String>();
        if (params != null) {
            p.putAll(params);
        }
        p.put("limit", String.valueOf(MAX_LIMIT));
        List<JSONObject> rows = query(p);
        StringBuilder sb = new StringBuilder();
        sb.append('\uFEFF');
        sb.append("时间,来源,操作者,动作,对象,状态,详情\r\n");
        for (JSONObject r : rows) {
            sb.append(csvField(r.getString("time"))).append(',')
                    .append(csvField(sourceText(r.getString("source")))).append(',')
                    .append(csvField(r.getString("operator"))).append(',')
                    .append(csvField(r.getString("action"))).append(',')
                    .append(csvField(r.getString("targetName"))).append(',')
                    .append(csvField(statusText(r.getString("status")))).append(',')
                    .append(csvField(r.getString("detail")))
                    .append("\r\n");
        }
        return sb.toString();
    }

    private static String sourceText(String source) {
        if (source == null) {
            return "";
        }
        if (SOURCE_ETL.equalsIgnoreCase(source)) {
            return "ETL 运行";
        }
        if (SOURCE_SQL_TICKET.equalsIgnoreCase(source)) {
            return "SQL 工单";
        }
        if ("LOGIN".equalsIgnoreCase(source)) {
            return "登录";
        }
        if ("CONFIG".equalsIgnoreCase(source)) {
            return "配置";
        }
        if ("CONNECTOR".equalsIgnoreCase(source)) {
            return "连接器";
        }
        if ("ROLLBACK".equalsIgnoreCase(source)) {
            return "回滚执行";
        }
        return source;
    }

    private static String statusText(String status) {
        if (status == null) {
            return "";
        }
        if ("SUCCESS".equalsIgnoreCase(status)) {
            return "成功";
        }
        if ("FAILED".equalsIgnoreCase(status)) {
            return "失败";
        }
        if ("PENDING".equalsIgnoreCase(status)) {
            return "待审批";
        }
        if ("APPROVED".equalsIgnoreCase(status)) {
            return "已通过";
        }
        if ("REJECTED".equalsIgnoreCase(status)) {
            return "已驳回";
        }
        if ("EXECUTED".equalsIgnoreCase(status)) {
            return "已执行";
        }
        if ("CANCELLED".equalsIgnoreCase(status)) {
            return "已取消";
        }
        return status;
    }

    private static String csvField(String value) {
        String v = value == null ? "" : value;
        if (v.indexOf(',') >= 0 || v.indexOf('"') >= 0 || v.indexOf('\n') >= 0 || v.indexOf('\r') >= 0) {
            return "\"" + v.replace("\"", "\"\"") + "\"";
        }
        return v;
    }
}