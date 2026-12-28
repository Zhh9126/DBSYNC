package org.dbdatasync.biz.tracking;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 数据追踪服务（Wave62，对标 NineData 数据变更追踪）：按关键词（表名 / 工单号 / 管道名，忽略大小写模糊）
 * 与来源（TICKET 工单 / ROLLBACK 回滚执行 / ETL 运行，空=全部）聚合数据变更时间线。
 *
 * <p>数据源（均为只读、缺失或损坏按空容错）：
 * <ul>
 *   <li>SQL 工单 {@code data/sql-tickets.json}：sqlText / id / title 命中关键词 → 变更事件（时间取 executedAt→reviewedAt→createdAt）；</li>
 *   <li>回滚执行 {@code data/operation-logs.json}（source=ROLLBACK）：targetName / detail 命中关键词，
 *       或 targetName 属于命中的工单号集合（由工单 SQL 关联到回滚）；</li>
 *   <li>ETL 运行 {@code data/etl-pipeline-runs.json}：pipelineName / pipelineId / runId 命中关键词。</li>
 * </ul>
 * 结果按 time 字符串降序，替换为 {@code limit}（默认 100，上限 300）；返回
 * {keyword, source, limit, total, count, sources{TICKET,ROLLBACK,ETL}, items}。</p>
 */
@Component("dataTraceService")
public class DataTraceService {

    public static final int DEFAULT_LIMIT = 100;
    public static final int MAX_LIMIT = 300;

    private final Logger logger = LoggerFactory.getLogger(getClass());

    private final Path ticketsPath;
    private final Path runsPath;
    private final Path opLogsPath;

    @Autowired
    public DataTraceService(
            @Value("${dbdatasync.trace.ticketsPath:data/sql-tickets.json}") String ticketsPath,
            @Value("${dbdatasync.trace.etlRunsPath:data/etl-pipeline-runs.json}") String etlRunsPath,
            @Value("${dbdatasync.trace.operationLogsPath:data/operation-logs.json}") String operationLogsPath) {
        this.ticketsPath = resolve(ticketsPath, "data/sql-tickets.json");
        this.runsPath = resolve(etlRunsPath, "data/etl-pipeline-runs.json");
        this.opLogsPath = resolve(operationLogsPath, "data/operation-logs.json");
    }

    /**
     * 聚合数据变更时间线。
     *
     * @param keyword 关键词（表名 / 工单号 / 管道名，忽略大小写模糊；空=全部）
     * @param source  来源过滤：TICKET / ROLLBACK / ETL，空=全部
     * @param limit   返回条数（≤0 取默认 100，最大 300）
     * @throws IllegalArgumentException source 非法
     */
    public JSONObject trace(String keyword, String source, int limit) {
        return trace(keyword, source, limit, "");
    }

    /**
     * Wave72：同 {@link #trace(String, String, int)} 并支持排序方向：order=asc 按 time 升序，
     * 其余默认 desc 降序（忽略大小写）。
     */
    public JSONObject trace(String keyword, String source, int limit, String order) {
        String kw = keyword == null ? "" : keyword.trim().toLowerCase(Locale.ROOT);
        String src = source == null ? "" : source.trim().toUpperCase(Locale.ROOT);
        if (!src.isEmpty() && !"TICKET".equals(src) && !"ROLLBACK".equals(src) && !"ETL".equals(src)) {
            throw new IllegalArgumentException("source 仅支持 TICKET / ROLLBACK / ETL（空=全部）");
        }
        int cap = limit <= 0 ? DEFAULT_LIMIT : Math.min(limit, MAX_LIMIT);

        final List<JSONObject> all = new ArrayList<JSONObject>();
        int ticketCount = 0;
        int rollbackCount = 0;
        int etlCount = 0;

        // 1) SQL 工单：命中关键词的工单号集合同时用于关联回滚事件
        Set<String> hitTicketIds = new HashSet<String>();
        JSONArray tickets = readJsonArray(ticketsPath, "SQL 工单");
        for (int i = 0; i < tickets.size(); i++) {
            JSONObject t = tickets.getJSONObject(i);
            if (t == null) {
                continue;
            }
            String sql = safe(t.getString("sqlText"));
            String id = safe(t.getString("id"));
            String title = safe(t.getString("title"));
            String database = safe(t.getString("database"));
            boolean hit = kw.isEmpty()
                    || sql.toLowerCase(Locale.ROOT).contains(kw)
                    || id.toLowerCase(Locale.ROOT).contains(kw)
                    || title.toLowerCase(Locale.ROOT).contains(kw)
                    || database.toLowerCase(Locale.ROOT).contains(kw);
            if (!hit) {
                continue;
            }
            if (!id.isEmpty()) {
                hitTicketIds.add(id);
            }
            if (!src.isEmpty() && !"TICKET".equals(src)) {
                continue;
            }
            JSONObject e = new JSONObject();
            e.put("time", firstNonBlank(t.getString("executedAt"), t.getString("reviewedAt"),
                    t.getString("createdAt")));
            e.put("source", "TICKET");
            e.put("operator", firstNonBlank(t.getString("executor"), t.getString("submitter")));
            e.put("ref", id);
            e.put("action", "SQL 工单·" + safe(t.getString("sqlType")));
            e.put("status", safe(t.getString("status")));
            String detail = sql.length() > 200 ? sql.substring(0, 200) + "…" : sql;
            String execMsg = safe(t.getString("executeMessage"));
            if (!execMsg.isEmpty()) {
                detail = detail + " | " + execMsg;
            }
            e.put("detail", detail);
            all.add(e);
            ticketCount++;
        }

        // 2) 回滚执行：operation-logs 中 source=ROLLBACK
        if (src.isEmpty() || "ROLLBACK".equals(src)) {
            JSONArray logs = readJsonArray(opLogsPath, "操作日志");
            for (int i = 0; i < logs.size(); i++) {
                JSONObject o = logs.getJSONObject(i);
                if (o == null) {
                    continue;
                }
                if (!"ROLLBACK".equalsIgnoreCase(safe(o.getString("source")))) {
                    continue;
                }
                String target = safe(o.getString("targetName"));
                String detail = safe(o.getString("detail"));
                boolean hit = kw.isEmpty()
                        || target.toLowerCase(Locale.ROOT).contains(kw)
                        || detail.toLowerCase(Locale.ROOT).contains(kw)
                        || hitTicketIds.contains(target);
                if (!hit) {
                    continue;
                }
                JSONObject e = new JSONObject();
                e.put("time", safe(o.getString("time")));
                e.put("source", "ROLLBACK");
                e.put("operator", safe(o.getString("operator")));
                e.put("ref", target);
                e.put("action", firstNonBlank(o.getString("action"), "回滚执行"));
                e.put("status", safe(o.getString("status")));
                e.put("detail", detail);
                all.add(e);
                rollbackCount++;
            }
        }

        // 3) ETL 运行
        if (src.isEmpty() || "ETL".equals(src)) {
            JSONArray runs = readJsonArray(runsPath, "ETL 运行历史");
            for (int i = 0; i < runs.size(); i++) {
                JSONObject r = runs.getJSONObject(i);
                if (r == null) {
                    continue;
                }
                String name = safe(r.getString("pipelineName"));
                String pid = safe(r.getString("pipelineId"));
                String runId = safe(r.getString("runId"));
                boolean hit = kw.isEmpty()
                        || name.toLowerCase(Locale.ROOT).contains(kw)
                        || pid.toLowerCase(Locale.ROOT).contains(kw)
                        || runId.toLowerCase(Locale.ROOT).contains(kw);
                if (!hit) {
                    continue;
                }
                JSONObject e = new JSONObject();
                e.put("time", safe(r.getString("startedAt")));
                e.put("source", "ETL");
                e.put("operator", safe(r.getString("operator")));
                e.put("ref", firstNonBlank(name, pid, runId));
                e.put("action", "ETL 运行·" + firstNonBlank(r.getString("trigger"), "MANUAL"));
                e.put("status", safe(r.getString("status")));
                String msg = safe(r.getString("message"));
                e.put("detail", (msg.isEmpty() ? "" : msg) + (runId.isEmpty() ? "" : " (" + runId + ")"));
                all.add(e);
                etlCount++;
            }
        }

        final boolean asc = "asc".equalsIgnoreCase(order == null ? "" : order.trim());
        all.sort(new Comparator<JSONObject>() {
            @Override
            public int compare(JSONObject a, JSONObject b) {
                int c = safe(b.getString("time")).compareTo(safe(a.getString("time")));
                return asc ? -c : c;
            }
        });
        int total = all.size();
        List<JSONObject> items = total > cap
                ? new ArrayList<JSONObject>(all.subList(0, cap)) : new ArrayList<JSONObject>(all);
        JSONObject out = new JSONObject();
        out.put("keyword", kw);
        out.put("source", src);
        out.put("order", asc ? "asc" : "desc");
        out.put("limit", cap);
        out.put("total", total);
        out.put("count", items.size());
        JSONObject sources = new JSONObject();
        sources.put("TICKET", ticketCount);
        sources.put("ROLLBACK", rollbackCount);
        sources.put("ETL", etlCount);
        out.put("sources", sources);
        out.put("items", items);
        return out;
    }

    /**
     * 数据追踪 CSV 导出（Wave63-A）：复用 {@link #trace} 的过滤（关键词 / 来源）取最多 limit 条
     * （≤0 取默认 100，上限 300），输出 UTF-8 BOM CSV：表头「时间,来源,操作者,对象,动作,状态,详情」，
     * 来源转中文标签（SQL 工单 / 回滚执行 / ETL 运行），字段含逗号/引号/换行时双引号包裹并双写引号。
     * source 非法抛 IllegalArgumentException。
     */
    public String exportCsv(String keyword, String source, int limit) {
        return exportCsv(keyword, source, limit, "");
    }

    /** Wave72：同 {@link #exportCsv(String, String, int)} 并透传排序方向 order（asc 升序，其余默认降序）。 */
    public String exportCsv(String keyword, String source, int limit, String order) {
        JSONObject out = trace(keyword, source, limit, order);
        JSONArray items = out.getJSONArray("items");
        StringBuilder sb = new StringBuilder();
        sb.append('\uFEFF');
        sb.append("时间,来源,操作者,对象,动作,状态,详情\r\n");
        if (items != null) {
            for (int i = 0; i < items.size(); i++) {
                JSONObject it = items.getJSONObject(i);
                if (it == null) {
                    continue;
                }
                sb.append(csvField(it.getString("time"))).append(',')
                        .append(csvField(sourceLabel(it.getString("source")))).append(',')
                        .append(csvField(it.getString("operator"))).append(',')
                        .append(csvField(it.getString("ref"))).append(',')
                        .append(csvField(it.getString("action"))).append(',')
                        .append(csvField(it.getString("status"))).append(',')
                        .append(csvField(it.getString("detail")))
                        .append("\r\n");
            }
        }
        return sb.toString();
    }

    private static String sourceLabel(String source) {
        String v = source == null ? "" : source.trim().toUpperCase(Locale.ROOT);
        if ("TICKET".equals(v)) {
            return "SQL 工单";
        }
        if ("ROLLBACK".equals(v)) {
            return "回滚执行";
        }
        if ("ETL".equals(v)) {
            return "ETL 运行";
        }
        return source == null ? "" : source;
    }

    private static String csvField(String value) {
        String v = value == null ? "" : value;
        if (v.indexOf(',') >= 0 || v.indexOf('"') >= 0 || v.indexOf('\n') >= 0 || v.indexOf('\r') >= 0) {
            return "\"" + v.replace("\"", "\"\"") + "\"";
        }
        return v;
    }

    /* ---------------- 内部 ---------------- */

    private JSONArray readJsonArray(Path path, String label) {
        try {
            if (!Files.exists(path)) {
                return new JSONArray();
            }
            String text = new String(Files.readAllBytes(path), StandardCharsets.UTF_8).trim();
            if (text.isEmpty()) {
                return new JSONArray();
            }
            JSONArray arr = JSON.parseArray(text);
            return arr == null ? new JSONArray() : arr;
        } catch (Exception e) {
            logger.warn("数据追踪读取{}失败：{}", label, e.getMessage());
            return new JSONArray();
        }
    }

    private static Path resolve(String raw, String fallback) {
        String v = raw == null ? "" : raw.trim();
        return Paths.get(v.isEmpty() ? fallback : v).toAbsolutePath().normalize();
    }

    private static String safe(String s) {
        return s == null ? "" : s;
    }

    private static String firstNonBlank(String... values) {
        if (values == null) {
            return "";
        }
        for (String v : values) {
            if (v != null && !v.trim().isEmpty()) {
                return v.trim();
            }
        }
        return "";
    }
}
