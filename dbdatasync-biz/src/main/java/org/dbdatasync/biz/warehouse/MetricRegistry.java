/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.biz.warehouse;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Wave209：数仓指标管理（方向 E——指标定义纯函数层）。
 *
 * <p>指标模型（对标主流指标平台）：指标名 + 指标类型（ATOMIC 原子指标 / DERIVED 派生指标）
 * + 口径 SQL（只读 SELECT/WITH）+ 维度清单 + 主题域/单位/描述；派生指标口径中用
 * <code>{{ metric('指标名') }}</code> 引用其他指标——提取依赖、编译展开、环检测、血缘拓扑。</p>
 *
 * <p>全部为静态纯函数（可单测）；持久化与执行由 MetricService 薄封装。</p>
 *
 * @author DBDataSync
 * @version 2.1.9
 * @date 2027-01-01
 */
public final class MetricRegistry {

    private MetricRegistry() {
    }

    /** 指标类型码 */
    public static final String TYPE_ATOMIC = "ATOMIC";
    public static final String TYPE_DERIVED = "DERIVED";

    /** 指标类型清单（码/名/说明） */
    public static final List<Map<String, Object>> TYPES = buildTypes();

    private static List<Map<String, Object>> buildTypes() {
        List<Map<String, Object>> list = new ArrayList<>();
        list.add(type(TYPE_ATOMIC, "原子指标", "直接来自明细表的聚合口径（COUNT/SUM/AVG 等）——不可再拆"));
        list.add(type(TYPE_DERIVED, "派生指标", "引用其他指标口径（{{ metric('指标名') }} 占位）——按依赖推导血缘"));
        return list;
    }

    private static Map<String, Object> type(String code, String name, String description) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("code", code);
        m.put("name", name);
        m.put("description", description);
        return m;
    }

    /** 指标引用占位模式：{{ metric('指标名') }} / {{ metric("指标名") }}（容错空白） */
    static final Pattern METRIC_REF_PATTERN = Pattern.compile("\\{\\{\\s*metric\\s*\\(\\s*['\"]([^'\"]+)['\"]\\s*\\)\\s*\\}\\}");

    /** 只读 SQL 禁止关键字（整词匹配——口径 SQL 只读，禁止 DML/DDL） */
    private static final List<String> FORBIDDEN_KEYWORDS = Arrays.asList(
            "INSERT", "UPDATE", "DELETE", "DROP", "ALTER", "TRUNCATE", "CREATE", "MERGE", "GRANT", "REVOKE", "CALL", "EXEC");

    /** 指标类型码清单 */
    public static List<String> metricTypes() {
        return Arrays.asList(TYPE_ATOMIC, TYPE_DERIVED);
    }

    /**
     * 维度解析（静态纯函数，可单测）：逗号/中文顿号/分号分隔 → trim → 去重保序（空忽略）。
     *
     * @param raw 原始维度串（如 "省份, 渠道、日期"）
     * @return 规范化维度清单
     */
    static List<String> parseDimensions(String raw) {
        List<String> out = new ArrayList<>();
        if (raw == null) {
            return out;
        }
        String[] parts = raw.split("[,，、;；]");
        for (String p : parts) {
            if (p == null) {
                continue;
            }
            String t = p.trim();
            if (!t.isEmpty() && !out.contains(t)) {
                out.add(t);
            }
        }
        return out;
    }

    /**
     * 依赖解析（静态纯函数，可单测）：提取口径 SQL 中的全部指标引用（{{ metric('名') }}）。
     *
     * @return 指标名清单（出现顺序去重）
     */
    static List<String> extractMetricRefs(String calibreSql) {
        List<String> refs = new ArrayList<>();
        if (calibreSql == null) {
            return refs;
        }
        Matcher m = METRIC_REF_PATTERN.matcher(calibreSql);
        while (m.find()) {
            String name = m.group(1) == null ? "" : m.group(1).trim();
            if (!name.isEmpty() && !refs.contains(name)) {
                refs.add(name);
            }
        }
        return refs;
    }

    /**
     * 口径 SQL 编译（静态纯函数，可单测）：{{ metric('指标名') }} 替换为 ( 被引用指标口径 SQL ) 子查询。
     * 指标名大小写归一匹配；未登记指标拒绝（先定义后引用——血缘完整）。
     *
     * @param calibreSql  指标口径 SQL（含占位符）
     * @param sqlByMetric 指标名 → 口径 SQL（已登记指标注册表）
     * @return 编译后可执行 SQL
     * @throws IllegalArgumentException 存在未登记指标引用
     */
    static String compileSql(String calibreSql, Map<String, String> sqlByMetric) {
        if (calibreSql == null) {
            return "";
        }
        Map<String, String> lower = new LinkedHashMap<>();
        if (sqlByMetric != null) {
            for (Map.Entry<String, String> e : sqlByMetric.entrySet()) {
                if (e.getKey() == null) {
                    continue;
                }
                lower.put(e.getKey().trim().toLowerCase(Locale.ROOT), e.getValue());
            }
        }
        Matcher m = METRIC_REF_PATTERN.matcher(calibreSql);
        StringBuffer out = new StringBuffer();
        while (m.find()) {
            String ref = m.group(1) == null ? "" : m.group(1).trim();
            String sub = lower.get(ref.toLowerCase(Locale.ROOT));
            if (sub == null || sub.trim().isEmpty()) {
                throw new IllegalArgumentException("未登记的指标引用: " + ref + "（请先定义该指标）");
            }
            m.appendReplacement(out, Matcher.quoteReplacement("(" + sub.trim() + ")"));
        }
        m.appendTail(out);
        return out.toString();
    }

    /**
     * 指标校验（静态纯函数，可单测）：指标名/类型/口径 SQL 必填 + 口径 SQL 只读合法性。
     *
     * @return 错误消息；null = 合法
     */
    static String validate(String metricName, String metricType, String calibreSql) {
        if (metricName == null || metricName.trim().isEmpty()) {
            return "指标名不能为空";
        }
        String type = metricType == null || metricType.trim().isEmpty()
                ? TYPE_ATOMIC : metricType.trim().toUpperCase(Locale.ROOT);
        if (!metricTypes().contains(type)) {
            return "指标类型无效（合法值 " + metricTypes() + "）";
        }
        if (calibreSql == null || calibreSql.trim().isEmpty()) {
            return "口径 SQL 不能为空";
        }
        String sql = calibreSql.trim().toUpperCase(Locale.ROOT);
        if (!sql.startsWith("SELECT") && !sql.startsWith("WITH")) {
            return "口径 SQL 须为只读查询（SELECT / WITH 开头）";
        }
        // 字面量剥离后再做只读关键字/分号检查（字符串字面量中的词不误判）
        String stripped = sql.replaceAll("'([^']|'')*'", "''");
        if (stripped.contains(";")) {
            return "口径 SQL 不允许包含分号（单语句只读）";
        }
        for (String kw : FORBIDDEN_KEYWORDS) {
            if (Pattern.compile("\\b" + kw + "\\b").matcher(stripped).find()) {
                return "口径 SQL 含只读禁止关键字: " + kw;
            }
        }
        if (TYPE_DERIVED.equals(type) && extractMetricRefs(calibreSql).isEmpty()) {
            return "派生指标口径须引用至少一个指标（{{ metric('指标名') }}）";
        }
        return null;
    }

    /**
     * 血缘环检测（静态纯函数，可单测）：指标依赖表（指标名 → 依赖指标清单）成环检测。
     *
     * @param depsOf 指标名 → 直接依赖指标名清单
     * @return 环上节点（空清单 = 无环合法）
     */
    static List<String> detectCycle(Map<String, List<String>> depsOf) {
        Map<String, List<String>> deps = depsOf == null ? new LinkedHashMap<String, List<String>>() : depsOf;
        Map<String, Integer> state = new LinkedHashMap<>(); // 0=未访问 1=访问中 2=完成
        List<String> cycle = new ArrayList<>();
        for (String node : deps.keySet()) {
            if (visit(node, deps, state, cycle)) {
                return cycle;
            }
        }
        return cycle;
    }

    private static boolean visit(String node, Map<String, List<String>> deps, Map<String, Integer> state, List<String> cycle) {
        Integer s = state.get(node);
        if (s != null && s == 2) {
            return false;
        }
        if (s != null && s == 1) {
            cycle.add(node);
            return true;
        }
        state.put(node, 1);
        List<String> children = deps.get(node);
        if (children != null) {
            for (String c : children) {
                if (c == null || c.isEmpty()) {
                    continue;
                }
                if (visit(c, deps, state, cycle)) {
                    return true;
                }
            }
        }
        state.put(node, 2);
        return false;
    }

    /**
     * 血缘拓扑排序（静态纯函数，可单测）：上游依赖在前（被引用指标先于引用指标）；
     * 未登记的依赖同样入序（血缘可观察缺失节点）。
     */
    static List<String> topoOrder(Map<String, List<String>> depsOf) {
        Map<String, List<String>> deps = depsOf == null ? new LinkedHashMap<String, List<String>>() : depsOf;
        List<String> order = new ArrayList<>();
        Set<String> visiting = new LinkedHashSet<>();
        Set<String> visited = new LinkedHashSet<>();
        for (String node : deps.keySet()) {
            visitOrder(node, deps, visiting, visited, order);
        }
        return order;
    }

    private static void visitOrder(String node, Map<String, List<String>> deps, Set<String> visiting,
                                   Set<String> visited, List<String> order) {
        if (visited.contains(node) || visiting.contains(node)) {
            return;
        }
        visiting.add(node);
        List<String> children = deps.get(node);
        if (children != null) {
            for (String c : children) {
                if (c == null || c.isEmpty()) {
                    continue;
                }
                visitOrder(c, deps, visiting, visited, order);
            }
        }
        visiting.remove(node);
        visited.add(node);
        order.add(node);
    }

    /**
     * 指标目录汇总（静态纯函数，可单测）：总数 + 原子/派生计数 + 全量维度清单（去重保序）。
     *
     * @return {total, atomicCount, derivedCount, dimensions:[...]}
     */
    static JSONObject summarize(JSONArray metrics) {
        int atomic = 0;
        int derived = 0;
        Set<String> dims = new LinkedHashSet<>();
        if (metrics != null) {
            for (int i = 0; i < metrics.size(); i++) {
                JSONObject m = metrics.getJSONObject(i);
                if (m == null) {
                    continue;
                }
                String t = m.getString("metricType");
                if (TYPE_DERIVED.equalsIgnoreCase(t)) {
                    derived++;
                } else {
                    atomic++;
                }
                Object d = m.get("dimensions");
                if (d instanceof List) {
                    for (Object one : (List<?>) d) {
                        if (one != null && !String.valueOf(one).trim().isEmpty()) {
                            dims.add(String.valueOf(one).trim());
                        }
                    }
                } else if (d != null) {
                    dims.addAll(parseDimensions(String.valueOf(d)));
                }
            }
        }
        JSONObject out = new JSONObject();
        out.put("total", atomic + derived);
        out.put("atomicCount", atomic);
        out.put("derivedCount", derived);
        out.put("dimensions", new ArrayList<>(dims));
        return out;
    }

    /**
     * 指标血缘（静态纯函数，可单测）：节点（指标名/类型/维度/依赖/缺失标记）+ 依赖边（from 上游 → to 下游）
     * + 环 + 拓扑序。缺失依赖（口径引用了未登记指标）在节点中 missing=true。
     *
     * @param metrics 指标目录（JSON 数组——每条含 metricName/metricType/calibreSql/dimensions）
     */
    static JSONObject lineage(JSONArray metrics) {
        Map<String, JSONObject> nodes = new LinkedHashMap<>();
        Map<String, String> lowerToName = new LinkedHashMap<>();
        if (metrics != null) {
            for (int i = 0; i < metrics.size(); i++) {
                JSONObject m = metrics.getJSONObject(i);
                if (m == null) {
                    continue;
                }
                String name = m.getString("metricName");
                if (name == null || name.trim().isEmpty()) {
                    continue;
                }
                String key = name.trim();
                JSONObject node = new JSONObject();
                node.put("metricName", key);
                node.put("metricType", m.getString("metricType") == null ? TYPE_ATOMIC : m.getString("metricType"));
                node.put("dimensions", m.get("dimensions") == null ? new ArrayList<String>() : m.get("dimensions"));
                node.put("missing", false);
                nodes.put(key, node);
                lowerToName.put(key.toLowerCase(Locale.ROOT), key);
            }
        }
        Map<String, List<String>> depsOf = new LinkedHashMap<>();
        JSONArray edges = new JSONArray();
        if (metrics != null) {
            for (int i = 0; i < metrics.size(); i++) {
                JSONObject m = metrics.getJSONObject(i);
                if (m == null || m.getString("metricName") == null || m.getString("metricName").trim().isEmpty()) {
                    continue;
                }
                String name = m.getString("metricName").trim();
                List<String> resolvedDeps = new ArrayList<>();
                for (String ref : extractMetricRefs(m.getString("calibreSql"))) {
                    String resolved = lowerToName.get(ref.toLowerCase(Locale.ROOT));
                    if (resolved == null) {
                        resolved = ref;
                        if (!nodes.containsKey(resolved)) {
                            JSONObject missing = new JSONObject();
                            missing.put("metricName", resolved);
                            missing.put("metricType", "");
                            missing.put("dimensions", new ArrayList<String>());
                            missing.put("deps", new ArrayList<String>());
                            missing.put("missing", true);
                            nodes.put(resolved, missing);
                            lowerToName.put(resolved.toLowerCase(Locale.ROOT), resolved);
                        }
                    }
                    if (!resolvedDeps.contains(resolved)) {
                        resolvedDeps.add(resolved);
                    }
                    JSONObject edge = new JSONObject();
                    edge.put("from", resolved);
                    edge.put("to", name);
                    edges.add(edge);
                }
                depsOf.put(name, resolvedDeps);
                JSONObject node = nodes.get(name);
                if (node != null) {
                    node.put("deps", resolvedDeps);
                }
            }
        }
        List<String> cycle = detectCycle(depsOf);
        JSONArray nodeArr = new JSONArray();
        nodeArr.addAll(nodes.values());
        JSONObject out = new JSONObject();
        out.put("nodes", nodeArr);
        out.put("edges", edges);
        out.put("cycle", cycle);
        out.put("cycleFree", cycle.isEmpty());
        out.put("order", topoOrder(depsOf));
        out.put("nodeCount", nodes.size());
        out.put("edgeCount", edges.size());
        return out;
    }
}