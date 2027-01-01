package org.dbdatasync.biz.warehouse;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * SQL 模型列级血缘（纯函数——Wave224，启发式解析：表级血缘 → 列级血缘深化）。
 *
 * <p>对 SQL 建模登记的模型 SQL（含 {@code {{ ref('上游') }}} 占位）做启发式列级解析：
 * 目标列 → 源列映射。支持：单表 / 多表 JOIN（表别名）/ ref 占位上游 / SELECT * 全列传递 /
 * 表达式列（COUNT(*) AS CNT / id + 1 AS next_id——函数名不误判为列）。
 * 局限（启发式边界）：嵌套子查询不展开（解析为 UNRESOLVED）、多表 SELECT * 不拆列、
 * 表达式语义不推导（源列为表达式内出现的列引用集合）。</p>
 *
 * @author DBDataSync
 * @version 2.2.1
 * @date 2027-01-02
 */
public final class ColumnLineageRegistry {

    private ColumnLineageRegistry() {
    }

    /** ref 占位模式（{{ ref('name') }}——引号容错） */
    private static final Pattern REF_PATTERN = Pattern.compile("\\{\\{\\s*ref\\s*\\(\\s*['\"]([^'\"]+)['\"]\\s*\\)\\s*\\}\\}");

    /** FROM/JOIN 表名提取（表名——别名独立轻解析，避免贪婪误吃 JOIN 关键词） */
    private static final Pattern FROM_TABLE_PATTERN = Pattern.compile(
            "(?i)\\b(?:from|join)\\s+([A-Za-z_][A-Za-z0-9_]*)");

    /** 表别名轻解析（表名 + 空格 + 标识符——候选别名，后续按关键词过滤） */
    private static final Pattern ALIAS_CANDIDATE_PATTERN = Pattern.compile(
            "(?i)\\b([A-Za-z_][A-Za-z0-9_]*)\\s+(?:as\\s+)?([A-Za-z_][A-Za-z0-9_]*)\\b");

    /** 限定列引用（a.b） */
    private static final Pattern COLUMN_REF_PATTERN = Pattern.compile("\\b([A-Za-z_][A-Za-z0-9_]*)\\.([A-Za-z_][A-Za-z0-9_]*)\\b");

    /** 裸标识符 */
    private static final Pattern BARE_IDENT_PATTERN = Pattern.compile("\\b([A-Za-z_][A-Za-z0-9_]*)\\b");

    /**
     * 模型列级血缘构建（纯函数，可单测）：模型 SQL → 目标列 → 源列集合。
     *
     * 输出：model / targetTable / columnCount / columns（target + sources[{model, column, inExpression}]）/ 
     * unresolved（无法归属的列段）/ upstreams（ref 上游模型名列表）+ summaryLine 播报行。
     * FROM 中的 ref 占位按上游模型名记源；非 ref 的表名按物理表记源。
     */
    public static JSONObject buildColumnLineage(String modelName, String targetTable, String modelSql) {
        JSONObject out = new JSONObject();
        out.put("model", safeText(modelName));
        out.put("targetTable", safeText(targetTable));
        List<JSONObject> columns = new ArrayList<>();
        List<String> unresolved = new ArrayList<>();
        String sql = safeText(modelSql);
        if (sql.isEmpty()) {
            out.put("columns", columns);
            out.put("columnCount", 0);
            out.put("unresolved", unresolved);
            out.put("summaryLine", "模型 " + out.getString("model") + "：SQL 为空（无列级血缘）");
            return out;
        }
        // 1) ref 占位 → 上游模型名（替换为同名表引用）
        List<String> upstreamRefs = new ArrayList<>();
        Matcher refMatcher = REF_PATTERN.matcher(sql);
        StringBuffer expanded = new StringBuffer();
        while (refMatcher.find()) {
            String refName = refMatcher.group(1).trim();
            upstreamRefs.add(refName);
            refMatcher.appendReplacement(expanded, Matcher.quoteReplacement(refName));
        }
        refMatcher.appendTail(expanded);
        String expandedSql = expanded.toString();
        // 2) FROM/JOIN 表名 + 别名归并（表名 → 别名双向：表名自身与别名都映射回表名）
        List<String> fromTables = new ArrayList<>();
        Map<String, String> aliasToTable = new LinkedHashMap<>();
        Matcher tableMatcher = FROM_TABLE_PATTERN.matcher(expandedSql);
        while (tableMatcher.find()) {
            String table = tableMatcher.group(1);
            if (table == null || isKeyword(table)) {
                continue;
            }
            if (!fromTables.contains(table)) {
                fromTables.add(table);
            }
            aliasToTable.put(table.toLowerCase(Locale.ROOT), table);
        }
        // 2b) 别名轻解析：表名后紧跟的非关键词标识符记为别名（FROM t1 a JOIN t2 b）
        for (String table : fromTables) {
            Matcher cand = Pattern.compile("(?i)\\b" + Pattern.quote(table) + "\\s+(?:as\\s+)?([A-Za-z_][A-Za-z0-9_]*)\\b")
                    .matcher(expandedSql);
            if (cand.find() && cand.group(1) != null && !isKeyword(cand.group(1))) {
                String alias = cand.group(1);
                // 排除「表名 紧跟括号/逗号」形态（子查询别名 t AS x(列) 少见——不处理）
                aliasToTable.put(alias.toLowerCase(Locale.ROOT), table);
            }
        }
        // 3) 顶层 SELECT 列段 → 逐列解析
        String selectList = extractSelectList(expandedSql);
        List<String> exprs = splitTopLevel(selectList);
        int exprIndex = 0;
        for (String raw : exprs) {
            exprIndex++;
            String expr = raw.trim();
            if (!expr.isEmpty()) {
                columns.add(parseColumnExpr(expr, exprIndex, aliasToTable, fromTables, unresolved));
            }
        }
        out.put("columns", columns);
        out.put("columnCount", columns.size());
        out.put("unresolved", unresolved);
        out.put("upstreams", upstreamRefs);
        out.put("summaryLine", formatLine(out));
        return out;
    }

    /**
     * 单列表达式解析（纯函数，可单测）：目标列名 + 源列集合。
     *
     * AS 别名优先；无别名时限定引用 a.b 取 b、裸标识取自身、其它取 EXPR_N；
     * 源列——限定引用按 FROM 别名归并；裸列单表归该表、多表记 UNRESOLVED；
     * SELECT * 单表星号传递、多表记 UNRESOLVED；函数名（后跟左括号）不作为列。
     */
    static JSONObject parseColumnExpr(String rawExpr, int exprIndex, Map<String, String> aliasToTable,
                                      List<String> fromTables, List<String> unresolved) {
        JSONObject col = new JSONObject();
        String expr = rawExpr.trim();
        boolean star = "*".equals(expr);
        String target;
        String sourceExpr = expr;
        int asIdx = findTopLevelAs(expr);
        if (star) {
            target = "*";
        } else if (asIdx > 0) {
            // asIdx 指向 " as " 前导空格——别名为其后第 5 个字符起（跳过 " as " 四字符）
            target = expr.substring(asIdx + 4).trim();
            sourceExpr = expr.substring(0, asIdx).trim();
        } else {
            Matcher qualified = COLUMN_REF_PATTERN.matcher(expr);
            if (qualified.matches()) {
                target = qualified.group(2);
            } else if (isBareIdentifier(expr)) {
                target = expr;
            } else {
                target = "EXPR_" + exprIndex;
            }
        }
        col.put("target", target);
        List<JSONObject> sources = new ArrayList<>();
        if (star) {
            if (fromTables.size() == 1) {
                addSource(sources, fromTables.get(0), "*");
                col.put("star", true);
            } else {
                unresolved.add("*（多表 JOIN 的 SELECT * 不拆列）");
                col.put("star", true);
            }
        } else {
            boolean anyQualified = false;
            Matcher qualified = COLUMN_REF_PATTERN.matcher(sourceExpr);
            while (qualified.find()) {
                anyQualified = true;
                String alias = qualified.group(1).toLowerCase(Locale.ROOT);
                String column = qualified.group(2);
                String table = aliasToTable.get(alias);
                if (table != null) {
                    addSource(sources, table, column);
                } else {
                    unresolved.add(sourceExpr + "（限定名 " + qualified.group(1) + " 未在 FROM 中找到）");
                }
            }
            if (!anyQualified) {
                collectBareColumns(sourceExpr, sources, fromTables, unresolved);
            }
        }
        col.put("sources", sources);
        return col;
    }

    /** 裸列采集（纯函数）：表达式内的非函数裸标识符——单表归该表、多表记未解析；表达式含星号记聚合全列 */
    private static void collectBareColumns(String sourceExpr, List<JSONObject> sources,
                                           List<String> fromTables, List<String> unresolved) {
        Matcher bare = BARE_IDENT_PATTERN.matcher(sourceExpr);
        List<String> idents = new ArrayList<>();
        while (bare.find()) {
            String id = bare.group(1);
            if (isKeyword(id) || isFunctionName(sourceExpr, bare.start())) {
                continue;
            }
            if (!idents.contains(id)) {
                idents.add(id);
            }
        }
        if (idents.size() == 1 && sourceExpr.trim().equals(idents.get(0))) {
            // 整列裸标识
            if (fromTables.size() == 1) {
                addSource(sources, fromTables.get(0), idents.get(0));
            } else {
                unresolved.add(sourceExpr + "（裸列且多表——未限定无法归属）");
            }
            return;
        }
        // 表达式：源为其中出现的列；含 * 记聚合全列
        if (sourceExpr.contains("*")) {
            if (!fromTables.isEmpty()) {
                addSource(sources, fromTables.get(0), "*", true);
            }
            return;
        }
        for (String id : idents) {
            if (fromTables.size() == 1) {
                addSource(sources, fromTables.get(0), id, true);
            } else {
                unresolved.add(id + "（表达式内裸列且多表）");
            }
        }
    }

    /** 函数名判定（纯函数）：标识符起始位置之后紧跟左括号 → 函数名（不是列） */
    private static boolean isFunctionName(String expr, int identStart) {
        Matcher m = BARE_IDENT_PATTERN.matcher(expr);
        if (m.find(identStart) && m.start() == identStart) {
            int end = m.end();
            for (int i = end; i < expr.length(); i++) {
                char c = expr.charAt(i);
                if (c == ' ' || c == '\t') {
                    continue;
                }
                return c == '(';
            }
        }
        return false;
    }

    /**
     * 顶层 SELECT 列段提取（纯函数，可单测）：第一个 SELECT 与其后第一个顶层 FROM/WHERE/GROUP/ORDER/HAVING/LIMIT 之间。
     * 括号深度感知；注释剥离。
     */
    static String extractSelectList(String sql) {
        String s = stripComments(sql);
        Matcher m = Pattern.compile("(?i)\\bselect\\b").matcher(s);
        if (!m.find()) {
            return "";
        }
        int start = m.end();
        int depth = 0;
        for (int i = start; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '(') {
                depth++;
            } else if (c == ')') {
                depth--;
            } else if (depth == 0) {
                for (String kw : new String[]{"from", "where", "group", "order", "having", "limit"}) {
                    if (s.regionMatches(true, i, kw, 0, kw.length())
                            && (i + kw.length() >= s.length() || !isIdentPart(s.charAt(i + kw.length())))) {
                        return s.substring(start, i).trim();
                    }
                }
            }
        }
        return s.substring(start).trim();
    }

    /** 顶层逗号分割（括号深度感知——纯函数） */
    static List<String> splitTopLevel(String list) {
        List<String> out = new ArrayList<>();
        if (list == null || list.isEmpty()) {
            return out;
        }
        StringBuilder cur = new StringBuilder();
        int depth = 0;
        for (int i = 0; i < list.length(); i++) {
            char c = list.charAt(i);
            if (c == '(') {
                depth++;
            } else if (c == ')') {
                depth--;
            }
            if (c == ',' && depth == 0) {
                out.add(cur.toString());
                cur.setLength(0);
            } else {
                cur.append(c);
            }
        }
        if (cur.length() > 0) {
            out.add(cur.toString());
        }
        return out;
    }

    /** 顶层 AS 定位（返回 " as " 前导空格下标，无则 -1；纯函数） */
    static int findTopLevelAs(String expr) {
        String lower = expr.toLowerCase(Locale.ROOT);
        int depth = 0;
        for (int i = 0; i < lower.length(); i++) {
            char c = lower.charAt(i);
            if (c == '(') {
                depth++;
            } else if (c == ')') {
                depth--;
            } else if (depth == 0 && lower.startsWith(" as ", i)) {
                return i;
            }
        }
        return -1;
    }

    /** 裸标识符判定（纯函数） */
    static boolean isBareIdentifier(String expr) {
        return expr != null && expr.matches("[A-Za-z_][A-Za-z0-9_]*");
    }

    /** 播报行（纯函数）：「model N 列：target←src.col · ...（未解析 X 项）」 */
    static String formatLine(JSONObject lineage) {
        JSONArray columns = lineage.getJSONArray("columns");
        StringBuilder sb = new StringBuilder();
        sb.append(safeText(lineage.getString("model"))).append(" ").append(columns == null ? 0 : columns.size()).append(" 列");
        if (columns != null && !columns.isEmpty()) {
            sb.append("：");
            for (int i = 0; i < columns.size(); i++) {
                JSONObject c = columns.getJSONObject(i);
                if (i > 0) {
                    sb.append(" · ");
                }
                sb.append(c.getString("target")).append("←");
                JSONArray sources = c.getJSONArray("sources");
                if (sources == null || sources.isEmpty()) {
                    sb.append("?");
                } else {
                    for (int j = 0; j < sources.size(); j++) {
                        JSONObject s = sources.getJSONObject(j);
                        if (j > 0) {
                            sb.append("+");
                        }
                        sb.append(s.getString("model")).append(".").append(s.getString("column"));
                    }
                }
            }
        }
        JSONArray unresolved = lineage.getJSONArray("unresolved");
        if (unresolved != null && !unresolved.isEmpty()) {
            sb.append("（未解析 ").append(unresolved.size()).append(" 项）");
        }
        return sb.toString();
    }

    /**
     * 跨模型列级血缘链路图（纯函数，可单测——Wave225）：多个模型的列级血缘 → 链路列表。
     *
     * 对每个模型的每个目标列：源列若来自「已登记模型」（lineages 中 model 名匹配）则继续向上溯源
     * （广度递归——已访问环防护），形成「源叶子 → … → 目标模型.列」完整链路；
     * 源为物理表（非登记模型）时即为链路起点。输出 chains（每条 model.column 序列）+ chainCount + 播报行。
     */
    public static JSONObject buildLineageGraph(java.util.List<JSONObject> lineages) {
        // 模型名 → lineage 映射（忽略大小写）
        Map<String, JSONObject> byModel = new LinkedHashMap<>();
        if (lineages != null) {
            for (JSONObject lg : lineages) {
                if (lg != null && safeText(lg.getString("model")).length() > 0) {
                    byModel.put(safeText(lg.getString("model")).toLowerCase(Locale.ROOT), lg);
                }
            }
        }
        java.util.List<JSONObject> chains = new ArrayList<>();
        if (lineages != null) {
            for (JSONObject lg : lineages) {
                if (lg == null) {
                    continue;
                }
                String model = safeText(lg.getString("model"));
                JSONArray columns = lg.getJSONArray("columns");
                if (columns == null) {
                    continue;
                }
                for (int i = 0; i < columns.size(); i++) {
                    JSONObject c = columns.getJSONObject(i);
                    if (c == null) {
                        continue;
                    }
                    String target = safeText(c.getString("target"));
                    JSONArray sources = c.getJSONArray("sources");
                    if (sources == null || sources.isEmpty()) {
                        chains.add(chainOf(model, target, java.util.Collections.singletonList(model + "." + target), "未解析"));
                        continue;
                    }
                    for (int j = 0; j < sources.size(); j++) {
                        JSONObject s = sources.getJSONObject(j);
                        if (s == null) {
                            continue;
                        }
                        String srcModel = safeText(s.getString("model"));
                        String srcColumn = safeText(s.getString("column"));
                        java.util.List<String> path = new ArrayList<>();
                        path.add(model + "." + target);
                        traceUp(srcModel, srcColumn, byModel, path, 0);
                        java.util.Collections.reverse(path);
                        chains.add(chainOf(model, target, path, null));
                    }
                }
            }
        }
        JSONObject out = new JSONObject();
        out.put("chains", chains);
        out.put("chainCount", chains.size());
        StringBuilder sb = new StringBuilder();
        sb.append("列级链路 ").append(chains.size()).append(" 条");
        int shown = 0;
        for (JSONObject ch : chains) {
            if (shown >= 5) {
                sb.append(" · …");
                break;
            }
            if (shown > 0) {
                sb.append(" · ");
            }
            sb.append(String.join(" → ", (java.util.List<String>) ch.get("path")));
            shown++;
        }
        out.put("summaryLine", sb.toString());
        return out;
    }

    /** 向上溯源（辅助——环防护与深度上限 20） */
    private static void traceUp(String srcModel, String srcColumn, Map<String, JSONObject> byModel,
                                java.util.List<String> path, int depth) {
        String key = srcModel.toLowerCase(Locale.ROOT);
        path.add(srcModel + "." + srcColumn);
        if (depth >= 20) {
            return;
        }
        JSONObject upstream = byModel.get(key);
        if (upstream == null) {
            return; // 物理表（非登记模型）——链路起点
        }
        // 上游模型中找该列的目标（或星号传递）
        JSONArray columns = upstream.getJSONArray("columns");
        if (columns == null) {
            return;
        }
        for (int i = 0; i < columns.size(); i++) {
            JSONObject c = columns.getJSONObject(i);
            if (c == null) {
                continue;
            }
            String t = safeText(c.getString("target"));
            if (!t.equals(srcColumn) && !"*".equals(t)) {
                continue;
            }
            JSONArray sources = c.getJSONArray("sources");
            if (sources == null || sources.isEmpty()) {
                return;
            }
            // 取第一源继续向上（多源链路分链展示——此处取首源为主链）
            JSONObject s = sources.getJSONObject(0);
            if (s == null) {
                return;
            }
            String nextModel = safeText(s.getString("model"));
            String nextColumn = safeText(s.getString("column"));
            if ((nextModel + "." + nextColumn).equalsIgnoreCase(path.get(path.size() - 1))) {
                return; // 自引用防护
            }
            traceUp(nextModel, nextColumn, byModel, path, depth + 1);
            return;
        }
    }

    /** 链路条目构造（辅助） */
    private static JSONObject chainOf(String model, String target, java.util.List<String> path, String note) {
        JSONObject ch = new JSONObject();
        ch.put("model", model);
        ch.put("target", target);
        ch.put("path", path);
        if (note != null) {
            ch.put("note", note);
        }
        return ch;
    }

    /** 加源（辅助——去重） */
    private static void addSource(List<JSONObject> sources, String model, String column) {
        addSource(sources, model, column, false);
    }

    private static void addSource(List<JSONObject> sources, String model, String column, boolean inExpression) {
        for (JSONObject s : sources) {
            if (s.getString("model").equals(model) && s.getString("column").equals(column)) {
                return;
            }
        }
        JSONObject s = new JSONObject();
        s.put("model", model);
        s.put("column", column);
        if (inExpression) {
            s.put("inExpression", true);
        }
        sources.add(s);
    }

    /** 注释剥离（-- 行注释——纯函数） */
    private static String stripComments(String sql) {
        return sql == null ? "" : sql.replaceAll("--[^\n]*", " ");
    }

    private static boolean isIdentPart(char c) {
        return Character.isLetterOrDigit(c) || c == '_';
    }

    /** SQL 关键词判定（FROM 别名/函数排除防护） */
    private static boolean isKeyword(String word) {
        if (word == null) {
            return true;
        }
        String w = word.toLowerCase(Locale.ROOT);
        return w.equals("where") || w.equals("group") || w.equals("order") || w.equals("having")
                || w.equals("limit") || w.equals("join") || w.equals("inner") || w.equals("left")
                || w.equals("right") || w.equals("full") || w.equals("on") || w.equals("as")
                || w.equals("select") || w.equals("from") || w.equals("union") || w.equals("cross")
                || w.equals("outer") || w.equals("and") || w.equals("or") || w.equals("count")
                || w.equals("sum") || w.equals("min") || w.equals("max") || w.equals("avg")
                || w.equals("distinct") || w.equals("case") || w.equals("when") || w.equals("then")
                || w.equals("else") || w.equals("end") || w.equals("not") || w.equals("null");
    }

    private static String safeText(String raw) {
        return raw == null ? "" : raw.trim();
    }
}
