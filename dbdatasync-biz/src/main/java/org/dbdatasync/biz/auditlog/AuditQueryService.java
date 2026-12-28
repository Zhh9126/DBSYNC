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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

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
     * 统一审计查询：operator 模糊、action（Wave56-B：动作关键词模糊匹配，忽略大小写，空=全部）、
     * beginTime/endTime 闭区间（yyyy-MM-dd HH:mm:ss 字符串比较，
     * ETL 按 startedAt、工单按 createdAt）、source（ETL/SQL_TICKET/LOGIN/CONFIG/CONNECTOR/ROLLBACK，空=全部）、
     * status（Wave55-A：SUCCESS/FAILED/PENDING/APPROVED/REJECTED/EXECUTED/CANCELLED 等，忽略大小写精确匹配，空=全部）、
     * order（Wave60-B：asc=按 time 升序，其余默认 desc 降序）、limit（默认 100 上限 500）。结果按 time 排序返回。
     */
    public List<JSONObject> query(Map<String, String> params) {
        Map<String, String> p = params == null ? Collections.<String, String>emptyMap() : params;
        List<JSONObject> out = collect(p);
        int limit = parseLimit(p.get("limit"));
        if (out.size() > limit) {
            return new ArrayList<>(out.subList(0, limit));
        }
        return out;
    }

    /**
     * 审计统计摘要（Wave58-A）：筛选条件与 {@link #query} 完全一致（operator/action/source/status/时间窗），
     * 聚合返回：{total, bySource:[{key,label,count}], byStatus:[{key,label,count}],
     * topOperators:[{operator,count}], byDay:[{date,count}]}。
     * bySource/byStatus/topOperators 按次数降序（并列按 key 升序），topOperators 最多 10 个；
     * byDay 按日期升序，最多取最近 days 个有数据的日期（time 前 10 位 yyyy-MM-dd；Wave59-A：days 参数 1-90，默认 7）。
     * 非法时间窗 / 非法 days 抛 IllegalArgumentException。
     */
    public JSONObject stats(Map<String, String> params) {
        Map<String, String> p = params == null
                ? new HashMap<String, String>() : new HashMap<String, String>(params);
        validateExportWindow(p.get("beginTime"), p.get("endTime"));
        int days = parseStatsDays(p.get("days"));
        List<JSONObject> all = collect(p);
        JSONObject out = new JSONObject();
        out.put("total", all.size());
        Map<String, Integer> sourceCount = new LinkedHashMap<String, Integer>();
        Map<String, Integer> statusCount = new LinkedHashMap<String, Integer>();
        Map<String, Integer> operatorCount = new LinkedHashMap<String, Integer>();
        Map<String, Integer> dayCount = new TreeMap<String, Integer>();
        for (JSONObject o : all) {
            String source = safe(o.getString("source")).toUpperCase(Locale.ROOT);
            if (!source.isEmpty()) {
                bump(sourceCount, source);
            }
            String status = safe(o.getString("status")).toUpperCase(Locale.ROOT);
            if (!status.isEmpty()) {
                bump(statusCount, status);
            }
            String operator = safe(o.getString("operator"));
            if (!operator.isEmpty()) {
                bump(operatorCount, operator);
            }
            String time = safe(o.getString("time"));
            if (time.length() >= 10) {
                bump(dayCount, time.substring(0, 10));
            }
        }
        JSONArray bySource = new JSONArray();
        for (Map.Entry<String, Integer> e : sortedCounts(sourceCount)) {
            JSONObject item = new JSONObject();
            item.put("key", e.getKey());
            item.put("label", sourceText(e.getKey()));
            item.put("count", e.getValue());
            bySource.add(item);
        }
        out.put("bySource", bySource);
        JSONArray byStatus = new JSONArray();
        for (Map.Entry<String, Integer> e : sortedCounts(statusCount)) {
            JSONObject item = new JSONObject();
            item.put("key", e.getKey());
            item.put("label", statusText(e.getKey()));
            item.put("count", e.getValue());
            byStatus.add(item);
        }
        out.put("byStatus", byStatus);
        JSONArray topOperators = new JSONArray();
        int opLimit = 0;
        for (Map.Entry<String, Integer> e : sortedCounts(operatorCount)) {
            if (opLimit >= 10) {
                break;
            }
            JSONObject item = new JSONObject();
            item.put("operator", e.getKey());
            item.put("count", e.getValue());
            topOperators.add(item);
            opLimit++;
        }
        out.put("topOperators", topOperators);
        JSONArray byDay = new JSONArray();
        for (Map.Entry<String, Integer> e : dayCount.entrySet()) {
            JSONObject item = new JSONObject();
            item.put("date", e.getKey());
            item.put("count", e.getValue());
            byDay.add(item);
        }
        if (byDay.size() > days) {
            JSONArray tail = new JSONArray();
            for (int i = byDay.size() - days; i < byDay.size(); i++) {
                tail.add(byDay.get(i));
            }
            byDay = tail;
        }
        out.put("byDay", byDay);
        return out;
    }

    /**
     * 审计统计摘要 CSV 导出（Wave59-A）：先按 {@link #stats} 计算（筛选条件与 days 参数一致），
     * 输出长表 CSV（UTF-8 BOM）：表头「分节,键,标签,数量」，行依次为
     * 汇总（全部）、来源（key/中文标签）、状态（key/中文标签）、操作者（Top10，标签为空）、日期（date，标签为空）。
     * 时间窗格式非法 / days 非法抛 IllegalArgumentException。
     */
    public String exportStatsCsv(Map<String, String> params) {
        JSONObject st = stats(params);
        StringBuilder sb = new StringBuilder();
        sb.append('\uFEFF');
        sb.append("分节,键,标签,数量\r\n");
        sb.append("汇总,全部,全部,").append(st.getIntValue("total")).append("\r\n");
        appendStatsSection(sb, "来源", st.getJSONArray("bySource"), "key");
        appendStatsSection(sb, "状态", st.getJSONArray("byStatus"), "key");
        appendStatsSection(sb, "操作者", st.getJSONArray("topOperators"), "operator");
        appendStatsSection(sb, "日期", st.getJSONArray("byDay"), "date");
        return sb.toString();
    }

    private static void appendStatsSection(StringBuilder sb, String section, JSONArray arr, String keyField) {
        if (arr == null) {
            return;
        }
        for (int i = 0; i < arr.size(); i++) {
            JSONObject item = arr.getJSONObject(i);
            if (item == null) {
                continue;
            }
            String label = item.getString("label");
            sb.append(csvField(section)).append(',')
                    .append(csvField(item.getString(keyField))).append(',')
                    .append(csvField(label == null ? "" : label)).append(',')
                    .append(item.getIntValue("count"))
                    .append("\r\n");
        }
    }

    /** Wave59-A：统计摘要日期分布条数（1-90，默认 7），非法抛 IllegalArgumentException。 */
    private static int parseStatsDays(String raw) {
        String v = trimToNull(raw);
        if (v == null) {
            return 7;
        }
        int n;
        try {
            n = Integer.parseInt(v);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("days 须在 1-90 之间");
        }
        if (n < 1 || n > 90) {
            throw new IllegalArgumentException("days 须在 1-90 之间");
        }
        return n;
    }

    private static void bump(Map<String, Integer> counts, String key) {
        Integer old = counts.get(key);
        counts.put(key, old == null ? 1 : old + 1);
    }

    private static List<Map.Entry<String, Integer>> sortedCounts(Map<String, Integer> counts) {
        List<Map.Entry<String, Integer>> list = new ArrayList<Map.Entry<String, Integer>>(counts.entrySet());
        list.sort(new Comparator<Map.Entry<String, Integer>>() {
            @Override
            public int compare(Map.Entry<String, Integer> a, Map.Entry<String, Integer> b) {
                int c = b.getValue().compareTo(a.getValue());
                return c != 0 ? c : a.getKey().compareTo(b.getKey());
            }
        });
        return list;
    }

    /** 合并 + 过滤（operator 模糊 / action 模糊（Wave56-B）/ 时间窗闭区间 / 来源 / 状态（Wave55-A））+ 按 time 排序（order=asc 升序，默认降序；无条数上限，供 query 截断与导出分页共用）。 */
    private List<JSONObject> collect(Map<String, String> p) {
        String operator = trimToNull(p.get("operator"));
        String action = trimToNull(p.get("action"));
        String beginTime = trimToNull(p.get("beginTime"));
        String endTime = trimToNull(p.get("endTime"));
        String source = trimToNull(p.get("source"));
        String status = trimToNull(p.get("status"));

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
        String actLower = action == null ? null : action.toLowerCase();
        String statusUpper = status == null ? null : status.toUpperCase(Locale.ROOT);
        List<JSONObject> out = new ArrayList<>();
        for (JSONObject entry : merged) {
            if (opLower != null && !safe(entry.getString("operator")).toLowerCase().contains(opLower)) {
                continue;
            }
            if (actLower != null && !safe(entry.getString("action")).toLowerCase().contains(actLower)) {
                continue;
            }
            if (statusUpper != null
                    && !statusUpper.equals(safe(entry.getString("status")).toUpperCase(Locale.ROOT))) {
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

        // Wave60-B：排序方向（order=asc 时间升序、其余默认 desc 降序，忽略大小写）
        final boolean asc = "asc".equalsIgnoreCase(trimToNull(p.get("order")));
        out.sort(new Comparator<JSONObject>() {
            @Override
            public int compare(JSONObject a, JSONObject b) {
                int c = safe(b.getString("time")).compareTo(safe(a.getString("time")));
                return asc ? -c : c;
            }
        });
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
     * （operator/source/beginTime/endTime），默认导出前 500 条、时间降序；
     * UTF-8 BOM 头便于 Excel 直接打开，来源/状态转中文标签，字段含逗号/引号/换行时双引号包裹并双写引号。
     */
    public String exportCsv(Map<String, String> params) {
        return exportPage(params).getString("csv");
    }

    /**
     * 审计记录导出分页（Wave51-B）：在 exportCsv 基础上增加时间窗格式严格校验
     * （yyyy-MM-dd HH:mm:ss 且 beginTime ≤ endTime）与 page/pageSize 分页
     * （page ≥1 默认 1；pageSize 1-500 默认 500）。非法参数抛 IllegalArgumentException。
     *
     * @return {csv, total, page, pageSize, rows}（total 为过滤后总条数，rows 为当前页数据行数）
     */
    public JSONObject exportPage(Map<String, String> params) {
        Map<String, String> p = params == null
                ? new HashMap<String, String>() : new HashMap<String, String>(params);
        validateExportWindow(p.get("beginTime"), p.get("endTime"));
        int page = parsePositiveInt(p.get("page"), 1, "page");
        int pageSize = parsePositiveInt(p.get("pageSize"), MAX_LIMIT, "pageSize");
        if (pageSize > MAX_LIMIT) {
            throw new IllegalArgumentException("pageSize 须在 1-" + MAX_LIMIT + " 之间");
        }
        List<JSONObject> all = collect(p);
        int total = all.size();
        long fromLong = (long) (page - 1) * pageSize;
        int from = (int) Math.min((long) total, fromLong);
        int to = (int) Math.min((long) total, fromLong + pageSize);
        List<JSONObject> rows = from >= to
                ? new ArrayList<JSONObject>() : new ArrayList<JSONObject>(all.subList(from, to));
        JSONObject out = new JSONObject();
        out.put("csv", buildCsv(rows));
        out.put("total", total);
        out.put("page", page);
        out.put("pageSize", pageSize);
        out.put("rows", rows.size());
        return out;
    }

    private String buildCsv(List<JSONObject> rows) {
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

    /**
     * 异步导出任务使用（Wave52-A）：过滤与时间窗校验同 {@link #exportPage}，不做分页，
     * 取前 maxRows 条（maxRows≤0 表示不限）。
     *
     * @return {csv, rows, total}（total 为过滤后总条数，rows 为实际导出行数）
     */
    public JSONObject exportAll(Map<String, String> params, int maxRows) {
        Map<String, String> p = params == null
                ? new HashMap<String, String>() : new HashMap<String, String>(params);
        validateExportWindow(p.get("beginTime"), p.get("endTime"));
        List<JSONObject> all = collect(p);
        int total = all.size();
        int cap = maxRows <= 0 ? total : Math.min(maxRows, total);
        List<JSONObject> rows = new ArrayList<JSONObject>(all.subList(0, cap));
        JSONObject out = new JSONObject();
        out.put("csv", buildCsv(rows));
        out.put("rows", rows.size());
        out.put("total", total);
        return out;
    }

    /** 导出时间窗校验：非空须为 yyyy-MM-dd HH:mm:ss 且为真实日期，begin ≤ end。 */
    public static void validateExportWindow(String beginRaw, String endRaw) {
        String b = trimToNull(beginRaw);
        String e = trimToNull(endRaw);
        if (b != null) {
            validateTime(b, "开始时间");
        }
        if (e != null) {
            validateTime(e, "结束时间");
        }
        if (b != null && e != null && b.compareTo(e) > 0) {
            throw new IllegalArgumentException("开始时间不能晚于结束时间");
        }
    }

    private static void validateTime(String value, String label) {
        if (!value.matches("\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}")) {
            throw new IllegalArgumentException(label + "格式须为 yyyy-MM-dd HH:mm:ss：" + value);
        }
        try {
            java.text.SimpleDateFormat fmt =
                    new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.CHINA);
            fmt.setLenient(false);
            fmt.parse(value);
        } catch (Exception e) {
            throw new IllegalArgumentException(label + "格式须为 yyyy-MM-dd HH:mm:ss：" + value);
        }
    }

    private static int parsePositiveInt(String raw, int fallback, String label) {
        String v = trimToNull(raw);
        if (v == null) {
            return fallback;
        }
        int n;
        try {
            n = Integer.parseInt(v);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(label + " 须为 ≥1 的整数");
        }
        if (n < 1) {
            throw new IllegalArgumentException(label + " 须为 ≥1 的整数");
        }
        return n;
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