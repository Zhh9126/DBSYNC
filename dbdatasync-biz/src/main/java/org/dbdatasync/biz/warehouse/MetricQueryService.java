/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.biz.warehouse;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import org.apache.commons.io.FileUtils;
import org.dbdatasync.connector.base.ConnectorFactory;
import org.dbdatasync.parser.ProfileComponent;
import org.dbdatasync.parser.util.ConnectorServiceContextUtil;
import org.dbdatasync.sdk.connector.ConnectorInstance;
import org.dbdatasync.sdk.connector.DefaultConnectorServiceContext;
import org.dbdatasync.sdk.connector.database.DatabaseConnectorInstance;
import org.dbdatasync.sdk.model.ConnectorConfig;
import org.dbdatasync.sdk.spi.ConnectorService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import javax.annotation.Resource;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.sql.ResultSetMetaData;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Wave210：数仓指标查询执行服务（方向 E 第二步——口径 SQL 编译后在目标库执行取数）。
 *
 * <p>execute：注册表联动编译（引用展开 + 环校验 + 只读校验）→ 分页包装 →
 * 临时连接执行取数（行数限制 + 单元格格式化）→ 摘要落盘 warehouse-metric-queries.json
 * （环形保留 50 条，mergeRuns 纯函数）。history：新 → 旧查询历史（metricName 过滤）。</p>
 *
 * @author DBDataSync
 * @version 2.2.0
 * @date 2027-01-01
 */
@Service("metricQueryService")
public class MetricQueryService {

    private final Logger logger = LoggerFactory.getLogger(getClass());

    /** 查询历史落盘文件 */
    private static final File STORE = new File("/datasync/run-wave32/data/warehouse-metric-queries.json");

    @Resource
    private ProfileComponent profileComponent;

    @Resource
    private ConnectorFactory connectorFactory;

    @Resource
    private MetricService metricService;

    /**
     * 指标查询执行（只读取数）：metricName + connectorId 必填；database/schema 可选；
     * limit 缺省 100、上限 1000。
     *
     * @return {runId, executedAt, metricName, metricType, connectorId, limit, compiledSql,
     *          executedSql, columns, rows, rowCount, truncated, durationMs}
     */
    public synchronized JSONObject execute(Map<String, String> params) {
        String metricName = trimToNull(params.get("metricName"));
        if (metricName == null) {
            throw new IllegalArgumentException("指标名不能为空");
        }
        String connectorId = trimToNull(params.get("connectorId"));
        if (connectorId == null) {
            throw new IllegalArgumentException("连接器不能为空");
        }
        // 1) 注册表联动：全量指标 → 名称/口径/依赖
        List<JSONObject> metrics = metricService.allMetrics();
        Map<String, String> sqlByMetric = new LinkedHashMap<>();
        Map<String, List<String>> depsOf = new LinkedHashMap<>();
        JSONObject target = null;
        for (JSONObject m : metrics) {
            String name = m.getString("metricName");
            if (name == null || name.trim().isEmpty()) {
                continue;
            }
            String key = name.trim();
            sqlByMetric.put(key, m.getString("calibreSql"));
            depsOf.put(key, MetricRegistry.extractMetricRefs(m.getString("calibreSql")));
            if (key.equalsIgnoreCase(metricName)) {
                target = m;
            }
        }
        if (target == null) {
            throw new IllegalArgumentException("指标不存在: " + metricName);
        }
        List<String> cycle = MetricRegistry.detectCycle(depsOf);
        if (!cycle.isEmpty()) {
            throw new IllegalArgumentException("指标血缘存在环，拒绝执行: " + cycle);
        }
        String displayName = target.getString("metricName");
        String calibreSql = target.getString("calibreSql");
        String type = target.getString("metricType") == null
                ? MetricRegistry.TYPE_ATOMIC : target.getString("metricType");
        String error = MetricRegistry.validate(displayName, type, calibreSql);
        if (error != null) {
            throw new IllegalArgumentException(error);
        }
        // 2) 编译展开（未登记引用拒绝）+ 编译后只读复检
        String compiled = MetricRegistry.compileSql(calibreSql, sqlByMetric);
        String postError = MetricRegistry.validate(displayName, MetricRegistry.TYPE_ATOMIC, compiled);
        if (postError != null) {
            throw new IllegalArgumentException("编译后 SQL 只读复检失败: " + postError);
        }
        int limit = MetricQueryRegistry.normalizeLimit(parseInt(params.get("limit")));
        ConnectorConfig config = profileComponent.getConnector(connectorId).getConfig();
        String executedSql = MetricQueryRegistry.wrapPagingSql(config.getConnectorType(), compiled, limit);
        // 3) 临时连接执行取数
        long start = System.currentTimeMillis();
        QueryOutcome outcome = executeQuery(connectorId, trimToNull(params.get("database")),
                trimToNull(params.get("schema")), executedSql, limit);
        long duration = System.currentTimeMillis() - start;
        // 4) 执行结果 + 摘要落盘（环形保留）
        JSONObject run = new JSONObject();
        run.put("runId", UUID.randomUUID().toString());
        run.put("executedAt", System.currentTimeMillis());
        run.put("metricName", displayName);
        run.put("metricType", type);
        run.put("connectorId", connectorId);
        run.put("database", trimOrEmpty(params.get("database")));
        run.put("schema", trimOrEmpty(params.get("schema")));
        run.put("limit", limit);
        run.put("compiledSql", compiled);
        run.put("executedSql", executedSql);
        run.put("columns", outcome.columns);
        run.put("rows", outcome.rows);
        run.put("rowCount", outcome.rows.size());
        run.put("truncated", outcome.truncated);
        run.put("durationMs", duration);
        // Wave211：查询结果血缘标注——传递上游链（原子指标为空清单）
        List<String> upstream = MetricCatalogRegistry.upstreamChain(displayName, depsOf);
        run.put("upstream", upstream);
        run.put("upstreamCount", upstream.size());

        JSONObject summary = new JSONObject();
        summary.put("runId", run.getString("runId"));
        summary.put("executedAt", run.get("executedAt"));
        summary.put("metricName", displayName);
        summary.put("metricType", type);
        summary.put("connectorId", connectorId);
        summary.put("database", run.getString("database"));
        summary.put("schema", run.getString("schema"));
        summary.put("limit", limit);
        summary.put("columns", outcome.columns);
        summary.put("rowCount", outcome.rows.size());
        summary.put("truncated", outcome.truncated);
        summary.put("durationMs", duration);
        summary.put("upstream", upstream);
        summary.put("upstreamCount", upstream.size());
        JSONArray preview = new JSONArray();
        preview.addAll(MetricQueryRegistry.previewRows(outcome.rows, MetricQueryRegistry.PREVIEW_ROWS));
        summary.put("previewRows", preview);
        List<JSONObject> merged = MetricQueryRegistry.mergeRuns(load(), summary, MetricQueryRegistry.MAX_HISTORY);
        persist(merged);
        return run;
    }

    /**
     * 查询历史（新 → 旧）：metricName 可选过滤；limit 缺省 20、上限 50。
     *
     * @return {total, runs:[...], latest:{...}|null}
     */
    public JSONObject history(Map<String, String> params) {
        String metricName = trimToNull(params.get("metricName"));
        Integer limit = parseInt(params.get("limit"));
        List<JSONObject> all = load();
        List<JSONObject> runs = MetricQueryRegistry.filterHistory(all, metricName, limit);
        JSONObject out = new JSONObject();
        out.put("total", MetricQueryRegistry.countHistory(all));
        out.put("runs", runs);
        out.put("latest", all.isEmpty() ? null : all.get(all.size() - 1));
        return out;
    }

    /** 指标查询取数（临时连接，用后即关） */
    private QueryOutcome executeQuery(String connectorId, String database, String schema, String sql, int limit) {
        DefaultConnectorServiceContext context = ConnectorServiceContextUtil.buildConnectorServiceContext(
                "metric-query", connectorId, database, schema, connectorId, database, schema, false);
        ConnectorService service = connectorFactory.getConnectorService(
                profileComponent.getConnector(connectorId).getConfig());
        ConnectorInstance temp = null;
        try {
            temp = service.connect(profileComponent.getConnector(connectorId).getConfig(), context);
            if (!(temp instanceof DatabaseConnectorInstance)) {
                throw new IllegalArgumentException("连接器类型不支持指标查询");
            }
            DatabaseConnectorInstance db = (DatabaseConnectorInstance) temp;
            Object outcome = db.execute(t -> t.query(sql, rs -> {
                ResultSetMetaData meta = rs.getMetaData();
                int n = meta.getColumnCount();
                List<String> raw = new ArrayList<>();
                for (int i = 1; i <= n; i++) {
                    raw.add(meta.getColumnLabel(i));
                }
                List<String> columns = MetricQueryRegistry.normalizeColumns(raw);
                JSONArray rows = new JSONArray();
                boolean truncated = false;
                while (rs.next()) {
                    if (rows.size() >= limit) {
                        truncated = true;
                        break;
                    }
                    JSONObject row = new JSONObject();
                    for (int i = 1; i <= n; i++) {
                        row.put(columns.get(i - 1), MetricQueryRegistry.formatCell(rs.getObject(i)));
                    }
                    rows.add(row);
                }
                QueryOutcome o = new QueryOutcome();
                o.columns = columns;
                o.rows = rows;
                o.truncated = truncated;
                return o;
            }));
            if (!(outcome instanceof QueryOutcome)) {
                QueryOutcome empty = new QueryOutcome();
                empty.columns = new ArrayList<>();
                empty.rows = new JSONArray();
                empty.truncated = false;
                return empty;
            }
            return (QueryOutcome) outcome;
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            logger.warn("指标查询执行失败: {} -> {}", sql, e.getMessage());
            throw new IllegalArgumentException("指标查询执行失败: " + brief(e.getMessage()));
        } finally {
            if (temp != null) {
                try {
                    service.disconnect(temp);
                } catch (Exception ignore) {
                    // 临时连接关闭失败可忽略
                }
            }
        }
    }

    /** 指标查询取数产物（列名 + 行 + 是否截断） */
    static class QueryOutcome {
        List<String> columns;
        JSONArray rows;
        boolean truncated;
    }

    /** 读查询历史（空文件容错） */
    private List<JSONObject> load() {
        try {
            if (!STORE.exists() || STORE.length() == 0) {
                return new ArrayList<>();
            }
            JSONObject root = JSON.parseObject(FileUtils.readFileToString(STORE, StandardCharsets.UTF_8));
            JSONArray arr = root.getJSONArray("runs");
            List<JSONObject> out = new ArrayList<>();
            if (arr != null) {
                for (int i = 0; i < arr.size(); i++) {
                    out.add(arr.getJSONObject(i));
                }
            }
            return out;
        } catch (Exception e) {
            logger.warn("指标查询历史读取失败（回退空）: {}", e.getMessage());
            return new ArrayList<>();
        }
    }

    /** 持久化（原子写——先删目标再 move，模式与 Wave209 指标目录一致） */
    private void persist(List<JSONObject> runs) {
        try {
            STORE.getParentFile().mkdirs();
            JSONObject root = new JSONObject();
            root.put("runs", runs);
            File tmp = new File(STORE.getAbsolutePath() + ".tmp");
            FileUtils.writeStringToFile(tmp, root.toJSONString(), StandardCharsets.UTF_8);
            if (STORE.exists()) {
                FileUtils.deleteQuietly(STORE);
            }
            FileUtils.moveFile(tmp, STORE);
        } catch (Exception e) {
            throw new IllegalArgumentException("指标查询历史保存失败: " + e.getMessage());
        }
    }

    private static Integer parseInt(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return null;
        }
        try {
            return Integer.parseInt(raw.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String trimToNull(String raw) {
        if (raw == null) {
            return null;
        }
        String t = raw.trim();
        return t.isEmpty() ? null : t;
    }

    private static String trimOrEmpty(String raw) {
        return raw == null ? "" : raw.trim();
    }

    private static String brief(String message) {
        if (message == null) {
            return "";
        }
        String oneLine = message.split("\n")[0];
        return oneLine.length() > 120 ? oneLine.substring(0, 120) : oneLine;
    }
}
