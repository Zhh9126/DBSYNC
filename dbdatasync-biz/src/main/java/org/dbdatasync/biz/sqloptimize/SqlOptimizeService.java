package org.dbdatasync.biz.sqloptimize;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import org.dbdatasync.biz.dblink.DbLinkConnectionSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * SQL 优化建议规则引擎（Wave39-C，对标 NineData SQL 开发）。
 *
 * <p>纯规则实现：正则 + 字符串分析（大小写不敏感），不接外部模型、无状态无存储。
 * 已知局限（当前版本暂不处理）：未剥离字符串字面量，字面量内部出现的相似模式
 * （如 '--'、文本 "select * from"）可能产生误报；行注释与块注释会先剥离再匹配。
 *
 * <p>Wave42-C 新增 EXPLAIN 执行计划分析（{@link #explain(String, String)}）：
 * 传入数据源连接器 ID，真实执行 EXPLAIN 并解析指标（MySQL/PostgreSQL 通用前缀）。
 *
 * <p>Wave43-B 增强执行计划分析：结合 SQL 文本静态解析（表名 / 别名 / WHERE-ON 条件列 /
 * ORDER BY-GROUP BY 列）输出具体索引建议 indexSuggestions（不查表结构元数据，保持无侵入）。
 * 已知局限：纯文本正则解析，CTE 名会被当作表名、列名前缀未命中别名时归属第一个 FROM 表。
 */
@Component("sqlOptimizeService")
public class SqlOptimizeService {

    private static final int MAX_SQL_LENGTH = 100000;

    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private static final int EXPLAIN_TIMEOUT_SECONDS = 30;

    private static final long EXPLAIN_SCAN_ROWS_THRESHOLD = 100000L;

    private static final Pattern SELECT_STAR = Pattern.compile("\\bselect\\s+\\*\\s+from\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern UPDATE_HEAD = Pattern.compile("\\bupdate\\s+[^\\s;]+\\s+set\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern DELETE_HEAD = Pattern.compile("\\bdelete\\s+from\\s+[^\\s;]+", Pattern.CASE_INSENSITIVE);
    private static final Pattern WHERE_CLAUSE = Pattern.compile("\\bwhere\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern IMPLICIT_CONVERT_STR_NUM = Pattern.compile("\\bwhere\\b[^;]*'[^']*'\\s*=\\s*\\d", Pattern.CASE_INSENSITIVE);
    private static final Pattern IMPLICIT_CONVERT_NUM_STR = Pattern.compile("\\bwhere\\b[^;]*\\d\\s*=\\s*'[^']*'", Pattern.CASE_INSENSITIVE);
    private static final Pattern LEADING_WILDCARD = Pattern.compile("\\blike\\s+'%", Pattern.CASE_INSENSITIVE);
    private static final Pattern OR_CONDITION = Pattern.compile("\\bor\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern ORDER_BY = Pattern.compile("\\border\\s+by\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern LIMIT_CLAUSE = Pattern.compile("\\blimit\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern NOT_IN_SUBQUERY = Pattern.compile("\\bnot\\s+in\\s*\\(\\s*select\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern INDEX_FUNCTION = Pattern.compile("\\bwhere\\b[^;]*\\b(upper|lower|substring|date_format)\\s*\\([^)]*\\)\\s*(=|<>|!=|>=|<=|>|<)", Pattern.CASE_INSENSITIVE);
    private static final Pattern INSERT_NO_COLUMNS = Pattern.compile("\\binsert\\s+into\\s+\\S+\\s+values\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern LARGE_OFFSET = Pattern.compile("\\blimit\\s+\\d{5,}\\s*,", Pattern.CASE_INSENSITIVE);
    private static final Pattern COMMENT_BLOCK = Pattern.compile("/\\*.*?\\*/", Pattern.DOTALL);
    private static final Pattern COMMENT_LINE = Pattern.compile("--[^\\r\\n]*");
    private static final Pattern FIRST_WORD = Pattern.compile("([A-Za-z_]+)");

    /** 索引建议组合列上限（Wave43-B）。 */
    private static final int MAX_INDEX_COLUMNS = 5;

    private static final Pattern FROM_TABLE = Pattern.compile("\\bfrom\\s+([a-zA-Z_][\\w.]*)\\s*(?:as\\s+)?([a-zA-Z_]\\w*)?", Pattern.CASE_INSENSITIVE);
    private static final Pattern JOIN_TABLE = Pattern.compile("\\bjoin\\s+([a-zA-Z_][\\w.]*)\\s*(?:as\\s+)?([a-zA-Z_]\\w*)?", Pattern.CASE_INSENSITIVE);
    private static final Pattern WHERE_SNIPPET = Pattern.compile("\\bwhere\\b(.{0,800})", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern COLUMN_EQ_COLUMN = Pattern.compile("([a-zA-Z_][\\w.]*)\\s*=\\s*([a-zA-Z_][\\w.]*)", Pattern.CASE_INSENSITIVE);
    private static final Pattern COLUMN_EQ_VALUE = Pattern.compile("([a-zA-Z_][\\w.]*)\\s*=\\s*('[^']*'|\"[^\"]*\"|\\S+)", Pattern.CASE_INSENSITIVE);
    private static final Pattern COLUMN_RANGE = Pattern.compile("([a-zA-Z_][\\w.]*)\\s*(>=|<=|>|<)(?![=<>])\\s*('[^']*'|\"[^\"]*\"|\\S+)", Pattern.CASE_INSENSITIVE);
    private static final Pattern COLUMN_IN = Pattern.compile("\\b([a-zA-Z_][\\w.]*)\\s+in\\s*\\(", Pattern.CASE_INSENSITIVE);
    private static final Pattern ORDER_BY_COLUMNS = Pattern.compile("\\border\\s+by\\s+([\\w\\s,.`]+?)(?:\\blimit\\b|;|$)", Pattern.CASE_INSENSITIVE);
    private static final Pattern GROUP_BY_COLUMNS = Pattern.compile("\\bgroup\\s+by\\s+([\\w\\s,.`]+?)(?:\\bhaving\\b|\\border\\b|\\blimit\\b|;|$)", Pattern.CASE_INSENSITIVE);

    /** 表名后紧跟 token 若为这些 SQL 关键字则不是别名。 */
    private static final Set<String> ALIAS_RESERVED = new HashSet<>(Arrays.asList(
            "where", "group", "order", "limit", "having", "join", "left", "right", "inner", "outer",
            "full", "cross", "on", "union", "all", "select", "set", "using", "for", "window", "offset",
            "by", "as", "distinct", "straight_join"));

    /** 连接器连接来源：生产自动注入（ConnectorDbLinkConnectionSource），测试注入 fake，可为空。 */
    private DbLinkConnectionSource connectionSource;

    @Autowired(required = false)
    public void setConnectionSource(DbLinkConnectionSource connectionSource) {
        this.connectionSource = connectionSource;
    }

    /**
     * 对输入 SQL 做规则审查并输出结构化建议：
     * {summary:{total,critical,warn,info,sqlType}, suggestions:[{rule,level,title,detail,suggestion}], analyzedAt}。
     */
    public JSONObject suggest(String sql) {
        if (sql == null || sql.trim().isEmpty()) {
            throw new IllegalArgumentException("SQL 不能为空");
        }
        if (sql.length() > MAX_SQL_LENGTH) {
            throw new IllegalArgumentException("SQL 过长（超过 " + MAX_SQL_LENGTH + " 字符）");
        }
        String clean = stripComments(sql);
        String sqlType = detectSqlType(clean);
        List<JSONObject> tips = new ArrayList<>();

        checkSelectStar(clean, tips);
        checkUpdateDeleteWithoutWhere(clean, tips);
        checkImplicitConvert(clean, tips);
        checkLeadingWildcard(clean, tips);
        checkOrCondition(clean, tips);
        checkOrderByNoLimit(clean, sqlType, tips);
        checkNotInSubquery(clean, tips);
        checkIndexFunction(clean, tips);
        checkMultiStatement(clean, tips);
        checkInsertWithoutColumns(clean, tips);
        checkLargeOffset(clean, tips);

        int critical = 0;
        int warn = 0;
        int info = 0;
        for (JSONObject t : tips) {
            String level = t.getString("level");
            if ("CRITICAL".equals(level)) {
                critical++;
            } else if ("WARN".equals(level)) {
                warn++;
            } else {
                info++;
            }
        }
        JSONObject summary = new JSONObject();
        summary.put("total", tips.size());
        summary.put("critical", critical);
        summary.put("warn", warn);
        summary.put("info", info);
        summary.put("sqlType", sqlType);

        JSONArray suggestions = new JSONArray();
        suggestions.addAll(tips);

        JSONObject result = new JSONObject();
        result.put("summary", summary);
        result.put("suggestions", suggestions);
        result.put("analyzedAt", LocalDateTime.now().format(TIME_FORMAT));
        return result;
    }

    /**
     * 对 SELECT / WITH 语句在指定数据源上真实执行 EXPLAIN 并解析执行计划（Wave42-C）。
     *
     * <p>输出：{executed:true, connectorId, sqlType, columns:[列名], rows:[{列名:值}], hints:[{level,title,detail}],
     * indexSuggestions:[{table,columns,reason}], analyzedAt}。indexSuggestions 为 Wave43-B 新增的
     * 具体索引建议（SQL 文本静态解析：条件列在前、排序列在后，每表最多 5 列）。
     * MySQL / PostgreSQL 通用 "EXPLAIN <sql>" 前缀；Oracle 不支持该语法，通过异常消息 ORA-
     * 前缀或结果列 PLAN_TABLE_OUTPUT 兜底提示。连接/执行失败不抛出，返回 {executed:false, error}；
     * 入参非法（SQL 为空 / 非 SELECT / 未选数据源）直接抛 IllegalArgumentException。
     */
    public JSONObject explain(String connectorId, String sql) {
        if (sql == null || sql.trim().isEmpty()) {
            throw new IllegalArgumentException("SQL 不能为空");
        }
        if (sql.length() > MAX_SQL_LENGTH) {
            throw new IllegalArgumentException("SQL 过长（超过 " + MAX_SQL_LENGTH + " 字符）");
        }
        String clean = stripComments(sql).trim();
        String head = firstKeyword(clean);
        if (!"select".equals(head) && !"with".equals(head)) {
            throw new IllegalArgumentException("仅支持 SELECT 语句的执行计划分析");
        }
        if (connectorId == null || connectorId.trim().isEmpty() || connectionSource == null) {
            throw new IllegalArgumentException("请选择数据源");
        }
        String target = connectorId.trim();
        try (Connection conn = connectionSource.open(target);
             Statement st = conn.createStatement()) {
            st.setQueryTimeout(EXPLAIN_TIMEOUT_SECONDS);
            List<String> columns = new ArrayList<>();
            JSONArray rows = new JSONArray();
            try (ResultSet rs = st.executeQuery("EXPLAIN " + clean)) {
                ResultSetMetaData md = rs.getMetaData();
                int count = md.getColumnCount();
                for (int i = 1; i <= count; i++) {
                    String label = md.getColumnLabel(i);
                    columns.add(label == null || label.isEmpty() ? ("COL" + i) : label);
                }
                while (rs.next()) {
                    JSONObject row = new JSONObject();
                    for (int i = 1; i <= count; i++) {
                        row.put(columns.get(i - 1), rs.getString(i));
                    }
                    rows.add(row);
                }
            }
            if (isOraclePlan(columns)) {
                return explainFailure(target, "Oracle 使用 EXPLAIN PLAN FOR，暂不支持");
            }
            JSONObject result = new JSONObject();
            result.put("executed", true);
            result.put("connectorId", target);
            result.put("sqlType", head);
            result.put("columns", columns);
            result.put("rows", rows);
            JSONArray hints = scanPlanHints(rows);
            result.put("indexSuggestions", buildIndexSuggestions(clean, rows, hints));
            result.put("hints", hints);
            result.put("analyzedAt", LocalDateTime.now().format(TIME_FORMAT));
            return result;
        } catch (Exception e) {
            String message = e.getMessage();
            if (message == null || message.trim().isEmpty()) {
                message = "执行计划获取失败";
            }
            if (message.contains("ORA-")) {
                message = "Oracle 使用 EXPLAIN PLAN FOR，暂不支持";
            }
            return explainFailure(target, message);
        }
    }

    private static JSONObject explainFailure(String connectorId, String error) {
        JSONObject result = new JSONObject();
        result.put("executed", false);
        result.put("connectorId", connectorId);
        result.put("error", error);
        result.put("analyzedAt", LocalDateTime.now().format(TIME_FORMAT));
        return result;
    }

    /** 指标扫描：Extra/QUERY PLAN 文本含 Using filesort / Using temporary、type=ALL、rows 超阈值（按标题去重）。 */
    private static JSONArray scanPlanHints(JSONArray rows) {
        JSONArray hints = new JSONArray();
        Set<String> seen = new HashSet<>();
        for (int r = 0; r < rows.size(); r++) {
            JSONObject row = rows.getJSONObject(r);
            for (Map.Entry<String, Object> entry : row.entrySet()) {
                String col = entry.getKey().toLowerCase(Locale.ROOT);
                String value = entry.getValue() == null ? "" : String.valueOf(entry.getValue());
                if ("extra".equals(col) || "query plan".equals(col)) {
                    String lower = value.toLowerCase(Locale.ROOT);
                    if (lower.contains("using filesort") && seen.add("filesort")) {
                        hints.add(planHint("WARN", "排序无法利用索引，考虑 ORDER BY 列加索引",
                                "执行计划出现 Using filesort，排序未利用索引，大结果集会触发额外排序开销。"));
                    }
                    if (lower.contains("using temporary") && seen.add("temporary")) {
                        hints.add(planHint("WARN", "查询使用了临时表",
                                "执行计划出现 Using temporary，常见于 GROUP BY / DISTINCT / UNION 列与索引不一致，中间结果需物化临时表。"));
                    }
                } else if ("type".equals(col)) {
                    if ("ALL".equalsIgnoreCase(value.trim()) && seen.add("fullScan")) {
                        hints.add(planHint("WARN", "全表扫描",
                                "MySQL 执行计划 type=ALL，该表访问未走索引，全表逐行扫描，数据量大时是主要瓶颈。"));
                    }
                } else if (col.contains("rows")) {
                    Long n = parseLong(value);
                    if (n != null && n > EXPLAIN_SCAN_ROWS_THRESHOLD && seen.add("largeRows")) {
                        hints.add(planHint("INFO", "扫描行数较大",
                                "预估扫描行数约 " + n + " 行（超过 " + EXPLAIN_SCAN_ROWS_THRESHOLD + "），建议检查过滤条件与索引命中情况。"));
                    }
                }
            }
        }
        return hints;
    }

    private static Long parseLong(String value) {
        try {
            String v = value.trim();
            return v.isEmpty() ? null : Long.parseLong(v);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static JSONObject planHint(String level, String title, String detail) {
        JSONObject h = new JSONObject();
        h.put("level", level);
        h.put("title", title);
        h.put("detail", detail);
        return h;
    }

    /**
     * Wave43-B：结合 SQL 文本静态解析生成具体索引建议（纯正则，不查表结构元数据）。
     *
     * <p>规则：FROM/JOIN 提取表名（去 schema 前缀取最后段，紧跟 token 非关键字时登记为别名）；
     * 全局列=列（覆盖 JOIN ON 两侧）与 WHERE 段内列=值 / 列 IN (...) / 范围比较提取条件列；
     * ORDER BY / GROUP BY 提取排序列。每表一条建议：条件列（等值在前、范围在后）在前、
     * 排序列在后，去重后最多 {@value #MAX_INDEX_COLUMNS} 列。列名带前缀且命中别名/表名时归属
     * 对应表，否则归属第一个 FROM 表。EXPLAIN rows（MySQL）中该表 key 或 possible_keys 已有值
     * 时降级：不追加 hints 摘要，仅在 reason 标注已有可用索引。解析不出表/列时返回空数组。
     */
    private static JSONArray buildIndexSuggestions(String sql, JSONArray rows, JSONArray hints) {
        JSONArray suggestions = new JSONArray();
        List<String> tables = new ArrayList<>();
        Map<String, String> aliasMap = new HashMap<>();
        collectTables(sql, tables, aliasMap);
        if (tables.isEmpty()) {
            return suggestions;
        }
        Map<String, LinkedHashSet<String>> perTable = new LinkedHashMap<>();
        Map<String, Boolean> hasCond = new HashMap<>();
        Matcher eqColumn = COLUMN_EQ_COLUMN.matcher(sql);
        while (eqColumn.find()) {
            addCondColumn(perTable, hasCond, eqColumn.group(1), aliasMap, tables);
            addCondColumn(perTable, hasCond, eqColumn.group(2), aliasMap, tables);
        }
        Matcher where = WHERE_SNIPPET.matcher(sql);
        if (where.find()) {
            String snippet = where.group(1);
            collectWhereColumn(snippet, COLUMN_EQ_VALUE, perTable, hasCond, aliasMap, tables);
            collectWhereColumn(snippet, COLUMN_IN, perTable, hasCond, aliasMap, tables);
            collectWhereColumn(snippet, COLUMN_RANGE, perTable, hasCond, aliasMap, tables);
        }
        collectClauseColumns(sql, ORDER_BY_COLUMNS, perTable, aliasMap, tables);
        collectClauseColumns(sql, GROUP_BY_COLUMNS, perTable, aliasMap, tables);
        for (String table : tables) {
            LinkedHashSet<String> cols = perTable.get(table);
            if (cols == null || cols.isEmpty()) {
                continue;
            }
            List<String> limited = new ArrayList<>(cols);
            if (limited.size() > MAX_INDEX_COLUMNS) {
                limited = new ArrayList<>(limited.subList(0, MAX_INDEX_COLUMNS));
            }
            String key = existingKey(rows, table, aliasMap);
            String reason = "WHERE 等值列 + ORDER BY 列组合";
            if (key != null) {
                reason = reason + "（已有可用索引 key=" + key + "）";
            }
            JSONObject suggestion = new JSONObject();
            suggestion.put("table", table);
            suggestion.put("columns", limited);
            suggestion.put("reason", reason);
            suggestions.add(suggestion);
            if (key == null && Boolean.TRUE.equals(hasCond.get(table))) {
                hints.add(planHint("INFO", "索引建议：" + table,
                        "建议在 " + table + " 的 (" + String.join(", ", limited)
                                + ") 上建立索引：WHERE 等值列 + ORDER BY 列组合"));
            }
        }
        return suggestions;
    }

    private static void collectTables(String sql, List<String> tables, Map<String, String> aliasMap) {
        Matcher from = FROM_TABLE.matcher(sql);
        while (from.find()) {
            registerTable(from.group(1), from.group(2), tables, aliasMap);
        }
        Matcher join = JOIN_TABLE.matcher(sql);
        while (join.find()) {
            registerTable(join.group(1), join.group(2), tables, aliasMap);
        }
    }

    private static void registerTable(String rawTable, String rawAlias, List<String> tables, Map<String, String> aliasMap) {
        String table = lastSegment(rawTable);
        if (table == null || table.isEmpty()) {
            return;
        }
        if (!tables.contains(table)) {
            tables.add(table);
        }
        aliasMap.put(table.toLowerCase(Locale.ROOT), table);
        if (rawAlias != null && !ALIAS_RESERVED.contains(rawAlias.toLowerCase(Locale.ROOT))) {
            aliasMap.put(rawAlias.toLowerCase(Locale.ROOT), table);
        }
    }

    private static void collectWhereColumn(String snippet, Pattern columnPattern, Map<String, LinkedHashSet<String>> perTable,
                                           Map<String, Boolean> hasCond, Map<String, String> aliasMap, List<String> tables) {
        Matcher m = columnPattern.matcher(snippet);
        while (m.find()) {
            addCondColumn(perTable, hasCond, m.group(1), aliasMap, tables);
        }
    }

    private static void addCondColumn(Map<String, LinkedHashSet<String>> perTable, Map<String, Boolean> hasCond,
                                      String rawColumn, Map<String, String> aliasMap, List<String> tables) {
        String column = lastSegment(rawColumn);
        String table = resolveTable(rawColumn, aliasMap, tables);
        if (table == null || column == null || column.isEmpty()) {
            return;
        }
        LinkedHashSet<String> cols = perTable.get(table);
        if (cols == null) {
            cols = new LinkedHashSet<>();
            perTable.put(table, cols);
        }
        cols.add(column);
        hasCond.put(table, Boolean.TRUE);
    }

    private static void collectClauseColumns(String sql, Pattern clause, Map<String, LinkedHashSet<String>> perTable,
                                             Map<String, String> aliasMap, List<String> tables) {
        Matcher m = clause.matcher(sql);
        if (!m.find()) {
            return;
        }
        for (String part : m.group(1).split(",")) {
            String p = part.trim().replace("`", "").replaceAll("(?i)\\s+(asc|desc)$", "").trim();
            String column = lastSegment(p);
            String table = resolveTable(p, aliasMap, tables);
            if (table == null || column == null || column.isEmpty()) {
                continue;
            }
            LinkedHashSet<String> cols = perTable.get(table);
            if (cols == null) {
                cols = new LinkedHashSet<>();
                perTable.put(table, cols);
            }
            cols.add(column);
        }
    }

    private static String resolveTable(String rawColumn, Map<String, String> aliasMap, List<String> tables) {
        int dot = rawColumn.lastIndexOf('.');
        if (dot < 0) {
            return tables.isEmpty() ? null : tables.get(0);
        }
        String prefix = rawColumn.substring(0, dot);
        String table = aliasMap.get(prefix.toLowerCase(Locale.ROOT));
        return table != null ? table : tables.get(0);
    }

    private static String lastSegment(String raw) {
        if (raw == null) {
            return null;
        }
        int dot = raw.lastIndexOf('.');
        return dot < 0 ? raw : raw.substring(dot + 1);
    }

    /** EXPLAIN rows（MySQL）中该表 key 或 possible_keys 已有值时返回该值，否则 null。 */
    private static String existingKey(JSONArray rows, String table, Map<String, String> aliasMap) {
        for (int i = 0; i < rows.size(); i++) {
            JSONObject row = rows.getJSONObject(i);
            String rowTable = null;
            String key = null;
            String possibleKeys = null;
            for (Map.Entry<String, Object> entry : row.entrySet()) {
                String col = entry.getKey().toLowerCase(Locale.ROOT);
                String value = entry.getValue() == null ? "" : String.valueOf(entry.getValue()).trim();
                if ("table".equals(col)) {
                    rowTable = value;
                } else if ("key".equals(col)) {
                    key = value;
                } else if ("possible_keys".equals(col)) {
                    possibleKeys = value;
                }
            }
            if (rowTable == null || rowTable.isEmpty()) {
                continue;
            }
            String mapped = aliasMap.get(rowTable.toLowerCase(Locale.ROOT));
            boolean hit = mapped != null ? mapped.equalsIgnoreCase(table) : rowTable.equalsIgnoreCase(table);
            if (hit) {
                if (key != null && !key.isEmpty()) {
                    return key;
                }
                if (possibleKeys != null && !possibleKeys.isEmpty()) {
                    return possibleKeys;
                }
            }
        }
        return null;
    }

    private static boolean isOraclePlan(List<String> columns) {
        for (String c : columns) {
            if ("PLAN_TABLE_OUTPUT".equalsIgnoreCase(c)) {
                return true;
            }
        }
        return false;
    }

    private static String firstKeyword(String clean) {
        Matcher m = FIRST_WORD.matcher(clean);
        if (!m.find() || m.start() != 0) {
            return "";
        }
        return m.group(1).toLowerCase(Locale.ROOT);
    }

    private static String stripComments(String sql) {
        String s = COMMENT_BLOCK.matcher(sql).replaceAll(" ");
        return COMMENT_LINE.matcher(s).replaceAll(" ");
    }

    private static String detectSqlType(String clean) {
        Matcher m = FIRST_WORD.matcher(clean.trim());
        if (!m.find() || m.start() != 0) {
            return "unknown";
        }
        String word = m.group(1).toLowerCase(Locale.ROOT);
        if ("select".equals(word) || "update".equals(word) || "delete".equals(word) || "insert".equals(word)) {
            return word;
        }
        if ("create".equals(word) || "alter".equals(word) || "drop".equals(word) || "truncate".equals(word)) {
            return "ddl";
        }
        return "unknown";
    }

    private static void checkSelectStar(String clean, List<JSONObject> tips) {
        if (SELECT_STAR.matcher(clean).find()) {
            tips.add(tip("selectStar", "WARN", "SELECT * 未指定列清单",
                    "查询使用了 SELECT *，会拉取全部列，增加网络与内存开销，且表结构变更后结果不稳定。",
                    "改为明确的列清单，例如：SELECT id, name, created_at FROM t_user;"));
        }
    }

    /** 规范正则 \b(update\s+\S+\s+set|delete\s+from\s+\S+)\s*(where|;) 匹配不到 where 即告警；此处按分号分段逐段判定，语义等价且覆盖结尾无分号写法。 */
    private static void checkUpdateDeleteWithoutWhere(String clean, List<JSONObject> tips) {
        for (String seg : clean.split(";")) {
            String stmt = seg.trim();
            if (stmt.isEmpty()) {
                continue;
            }
            boolean update = UPDATE_HEAD.matcher(stmt).find();
            boolean delete = DELETE_HEAD.matcher(stmt).find();
            if ((update || delete) && !WHERE_CLAUSE.matcher(stmt).find()) {
                tips.add(tip("updateDeleteWithoutWhere", "CRITICAL", (update ? "UPDATE" : "DELETE") + " 缺少 WHERE 条件",
                        (update ? "UPDATE" : "DELETE") + " 语句未携带 WHERE 条件，命中后将影响全表数据，属于高危写法。",
                        "补充可精确限定范围的 WHERE 条件（建议基于主键或有索引的列），并在事务/备份确认后执行。"));
            }
        }
    }

    private static void checkImplicitConvert(String clean, List<JSONObject> tips) {
        if (IMPLICIT_CONVERT_STR_NUM.matcher(clean).find() || IMPLICIT_CONVERT_NUM_STR.matcher(clean).find()) {
            tips.add(tip("implicitTypeConvert", "WARN", "隐式类型转换风险",
                    "WHERE 条件中存在字符串字面量与数字直接比较，可能触发隐式类型转换，导致索引失效或精度丢失。",
                    "统一比较双方类型：字符串列与字符串比（col = '123'），数字列与数字比（col = 123）。"));
        }
    }

    private static void checkLeadingWildcard(String clean, List<JSONObject> tips) {
        if (LEADING_WILDCARD.matcher(clean).find()) {
            tips.add(tip("leadingWildcardLike", "WARN", "LIKE 前置通配符",
                    "LIKE 模式以 % 开头时，B+Tree 索引无法用于定位，将退化为全表/全索引扫描。",
                    "尽量使用前缀匹配 LIKE 'abc%'；确需包含匹配时，考虑全文索引或搜索引擎。"));
        }
    }

    private static void checkOrCondition(String clean, List<JSONObject> tips) {
        int count = 0;
        Matcher m = OR_CONDITION.matcher(clean);
        while (m.find()) {
            count++;
        }
        if (count >= 3) {
            tips.add(tip("orConditionTooMany", "INFO", "OR 条件过多（" + count + " 处）",
                    "同一语句中出现 " + count + " 处 OR，多个 OR 可能令优化器放弃索引合并，执行计划不稳定。",
                    "同列多值改用 IN (...)；跨列条件可拆分为 UNION / UNION ALL 分支分别命中索引。"));
        }
    }

    private static void checkOrderByNoLimit(String clean, String sqlType, List<JSONObject> tips) {
        if (!"select".equals(sqlType)) {
            return;
        }
        if (ORDER_BY.matcher(clean).find() && !LIMIT_CLAUSE.matcher(clean).find()) {
            tips.add(tip("orderByNoLimit", "INFO", "ORDER BY 未配合 LIMIT",
                    "排序后未限制返回行数，大结果集会完整物化排序并占用内存与网络。",
                    "按业务需求补充分页：ORDER BY created_at DESC LIMIT 100;"));
        }
    }

    private static void checkNotInSubquery(String clean, List<JSONObject> tips) {
        if (NOT_IN_SUBQUERY.matcher(clean).find()) {
            tips.add(tip("notInSubquery", "WARN", "NOT IN 子查询",
                    "NOT IN (SELECT ...) 需要逐行比对子查询结果，且子查询含 NULL 时整个条件恒为 UNKNOWN。",
                    "改写为 NOT EXISTS 关联写法：NOT EXISTS (SELECT 1 FROM child c WHERE c.pid = t.id)。"));
        }
    }

    private static void checkIndexFunction(String clean, List<JSONObject> tips) {
        if (INDEX_FUNCTION.matcher(clean).find()) {
            tips.add(tip("indexColumnFunction", "INFO", "函数作用于比较列",
                    "WHERE 中对列使用 UPPER/LOWER/SUBSTRING/DATE_FORMAT 等函数后比较，索引列经函数包裹后将失效。",
                    "改为常量侧转换，或使用函数索引/生成列索引，例如 WHERE col = UPPER('abc')。"));
        }
    }

    private static void checkMultiStatement(String clean, List<JSONObject> tips) {
        int idx = clean.indexOf(';');
        if (idx >= 0 && !clean.substring(idx + 1).trim().isEmpty()) {
            tips.add(tip("multiStatement", "CRITICAL", "多语句提交",
                    "输入在分号后仍包含其他语句，一次提交执行多条 SQL 会导致影响面不可控（复用 SQL 规范的多语句拦截语义）。",
                    "拆分为单条语句分别提交审核与执行。"));
        }
    }

    private static void checkInsertWithoutColumns(String clean, List<JSONObject> tips) {
        if (INSERT_NO_COLUMNS.matcher(clean).find()) {
            tips.add(tip("insertWithoutColumns", "WARN", "INSERT 未指定列清单",
                    "INSERT INTO ... VALUES 未列出目标列，表结构变更（加列/调序）后写入将错位或失败。",
                    "补全列清单：INSERT INTO t_user (id, name) VALUES (1, 'a');"));
        }
    }

    private static void checkLargeOffset(String clean, List<JSONObject> tips) {
        if (LARGE_OFFSET.matcher(clean).find()) {
            tips.add(tip("largeOffsetPaging", "INFO", "大偏移量分页",
                    "LIMIT offset, size 的偏移量达到万级以上，数据库需扫描并丢弃 offset 行，深分页代价线性放大。",
                    "改用游标/键集分页：WHERE id > :lastId ORDER BY id LIMIT 20;"));
        }
    }

    private static JSONObject tip(String rule, String level, String title, String detail, String suggestion) {
        JSONObject t = new JSONObject();
        t.put("rule", rule);
        t.put("level", level);
        t.put("title", title);
        t.put("detail", detail);
        t.put("suggestion", suggestion);
        return t;
    }
}
