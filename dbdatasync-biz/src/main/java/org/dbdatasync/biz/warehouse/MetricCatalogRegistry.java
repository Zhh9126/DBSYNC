/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.biz.warehouse;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Wave211：数仓指标目录与血缘收尾纯函数层（方向 E 第三步——主题域/维度目录浏览 + 血缘标注）。
 *
 * <p>目录侧：按主题域分组（groupByDomain）与维度索引（dimensionIndex——维度 → 指标清单）；
 * 血缘侧：传递上游链（upstreamChain）、血缘深度（depthOf）与单指标血缘子图
 * （lineageOfMetric——目标节点 + 全部上游 + 相关边 + 拓扑序）——供查询执行结果标注。
 * 全部静态纯函数（可单测）；环输入不死循环（照实展示，执行层另有环校验拒绝）。</p>
 *
 * @author DBDataSync
 * @version 2.2.0
 * @date 2027-01-01
 */
public final class MetricCatalogRegistry {

    private MetricCatalogRegistry() {
    }

    /** 空主题域分组显示名 */
    public static final String DOMAIN_UNGROUPED = "未分组";

    /**
     * 主题域分组（静态纯函数，可单测）：LinkedHashMap 保出现顺序；空 domain 归「未分组」。
     *
     * @return 域名 → {domain, total, atomicCount, derivedCount, metricNames:[...]}
     */
    static Map<String, JSONObject> groupByDomain(JSONArray metrics) {
        Map<String, JSONObject> out = new LinkedHashMap<>();
        if (metrics == null) {
            return out;
        }
        for (int i = 0; i < metrics.size(); i++) {
            JSONObject m = metrics.getJSONObject(i);
            if (m == null || m.getString("metricName") == null || m.getString("metricName").trim().isEmpty()) {
                continue;
            }
            String domain = m.getString("domain");
            String key = domain == null || domain.trim().isEmpty() ? DOMAIN_UNGROUPED : domain.trim();
            JSONObject group = out.get(key);
            if (group == null) {
                group = new JSONObject();
                group.put("domain", key);
                group.put("total", 0);
                group.put("atomicCount", 0);
                group.put("derivedCount", 0);
                group.put("metricNames", new JSONArray());
                out.put(key, group);
            }
            group.put("total", ((Number) group.get("total")).intValue() + 1);
            if (MetricRegistry.TYPE_DERIVED.equalsIgnoreCase(m.getString("metricType"))) {
                group.put("derivedCount", ((Number) group.get("derivedCount")).intValue() + 1);
            } else {
                group.put("atomicCount", ((Number) group.get("atomicCount")).intValue() + 1);
            }
            JSONArray names = group.getJSONArray("metricNames");
            names.add(m.getString("metricName").trim());
        }
        return out;
    }

    /**
     * 维度索引（静态纯函数，可单测）：维度 → 指标名清单（去重保序；空维度忽略）。
     *
     * @return LinkedHashMap 维度 → 指标名列表
     */
    static Map<String, List<String>> dimensionIndex(JSONArray metrics) {
        Map<String, List<String>> out = new LinkedHashMap<>();
        if (metrics == null) {
            return out;
        }
        for (int i = 0; i < metrics.size(); i++) {
            JSONObject m = metrics.getJSONObject(i);
            if (m == null || m.getString("metricName") == null || m.getString("metricName").trim().isEmpty()) {
                continue;
            }
            String name = m.getString("metricName").trim();
            Object d = m.get("dimensions");
            List<String> dims = new ArrayList<>();
            if (d instanceof List) {
                for (Object one : (List<?>) d) {
                    if (one != null && !String.valueOf(one).trim().isEmpty()) {
                        dims.add(String.valueOf(one).trim());
                    }
                }
            } else if (d != null) {
                dims.addAll(MetricRegistry.parseDimensions(String.valueOf(d)));
            }
            for (String dim : dims) {
                List<String> metricsOfDim = out.get(dim);
                if (metricsOfDim == null) {
                    metricsOfDim = new ArrayList<>();
                    out.put(dim, metricsOfDim);
                }
                if (!metricsOfDim.contains(name)) {
                    metricsOfDim.add(name);
                }
            }
        }
        return out;
    }

    /**
     * 传递上游链（静态纯函数，可单测）：从目标出发逐层收集全部上游依赖（直接上游优先、发现序去重）。
     * 环输入不死循环（重复节点只入列一次）；目标自身不入链。
     *
     * @param metricName 目标指标名
     * @param depsOf     指标名 → 直接依赖清单（全量注册表）
     * @return 上游指标名清单（空 = 原子指标无上游）
     */
    static List<String> upstreamChain(String metricName, Map<String, List<String>> depsOf) {
        List<String> out = new ArrayList<>();
        if (metricName == null || depsOf == null) {
            return out;
        }
        Set<String> visited = new LinkedHashSet<>();
        List<String> queue = new ArrayList<>();
        queue.add(metricName);
        while (!queue.isEmpty()) {
            String cur = queue.remove(0);
            List<String> deps = depsOf.get(cur);
            if (deps == null) {
                continue;
            }
            for (String d : deps) {
                if (d == null || d.isEmpty()) {
                    continue;
                }
                if (visited.add(d)) {
                    out.add(d);
                    queue.add(d);
                }
            }
        }
        return out;
    }

    /**
     * 血缘深度（静态纯函数，可单测）：原子指标 0；派生指标 1 + 最深上游深度。
     * 环输入按 0 处理（不死循环）。
     */
    static int depthOf(String metricName, Map<String, List<String>> depsOf) {
        if (metricName == null || depsOf == null) {
            return 0;
        }
        return depth(metricName, depsOf, new LinkedHashSet<String>(), new LinkedHashMap<String, Integer>());
    }

    private static int depth(String node, Map<String, List<String>> depsOf,
                             Set<String> visiting, Map<String, Integer> memo) {
        if (memo.containsKey(node)) {
            return memo.get(node);
        }
        if (!visiting.add(node)) {
            return 0;
        }
        List<String> deps = depsOf.get(node);
        int max = 0;
        if (deps != null && !deps.isEmpty()) {
            for (String d : deps) {
                if (d == null || d.isEmpty()) {
                    continue;
                }
                max = Math.max(max, depth(d, depsOf, visiting, memo));
            }
        }
        visiting.remove(node);
        int v = deps == null || deps.isEmpty() ? 0 : max + 1;
        memo.put(node, v);
        return v;
    }

    /**
     * 单指标血缘子图（静态纯函数，可单测）：目标节点 + 全部传递上游 + 相关依赖边 + 子图拓扑序 + 深度。
     *
     * @param metrics    指标目录（JSON 数组）
     * @param metricName 目标指标名（大小写不敏感）
     * @return 血缘子图；目标不存在返回 null
     */
    static JSONObject lineageOfMetric(JSONArray metrics, String metricName) {
        if (metrics == null || metricName == null || metricName.trim().isEmpty()) {
            return null;
        }
        String want = metricName.trim();
        JSONObject target = null;
        Map<String, String> lowerToName = new LinkedHashMap<>();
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
            lowerToName.put(key.toLowerCase(Locale.ROOT), key);
            if (key.equalsIgnoreCase(want)) {
                target = m;
            }
        }
        if (target == null) {
            return null;
        }
        String name = target.getString("metricName").trim();
        // 全量依赖表
        Map<String, List<String>> depsOf = new LinkedHashMap<>();
        for (int i = 0; i < metrics.size(); i++) {
            JSONObject m = metrics.getJSONObject(i);
            if (m == null || m.getString("metricName") == null || m.getString("metricName").trim().isEmpty()) {
                continue;
            }
            String key = m.getString("metricName").trim();
            depsOf.put(key, MetricRegistry.extractMetricRefs(m.getString("calibreSql")));
        }
        List<String> upstream = upstreamChain(name, depsOf);
        // 子图节点集（上游优先、目标最后——血缘展示语义）
        Set<String> nodeNames = new LinkedHashSet<>();
        nodeNames.addAll(upstream);
        nodeNames.add(name);
        // 节点详情（原始目录优先；不在目录中的上游标记 missing）
        Map<String, JSONObject> byName = new LinkedHashMap<>();
        for (int i = 0; i < metrics.size(); i++) {
            JSONObject m = metrics.getJSONObject(i);
            if (m == null || m.getString("metricName") == null || m.getString("metricName").trim().isEmpty()) {
                continue;
            }
            byName.put(m.getString("metricName").trim(), m);
        }
        JSONArray nodes = new JSONArray();
        for (String n : nodeNames) {
            JSONObject src = byName.get(n);
            JSONObject node = new JSONObject();
            node.put("metricName", n);
            node.put("metricType", src == null ? "" : (src.getString("metricType") == null
                    ? MetricRegistry.TYPE_ATOMIC : src.getString("metricType")));
            node.put("dimensions", src == null || src.get("dimensions") == null
                    ? new ArrayList<String>() : src.get("dimensions"));
            node.put("deps", depsOf.get(n) == null ? new ArrayList<String>() : depsOf.get(n));
            node.put("depth", depthOf(n, depsOf));
            node.put("missing", src == null);
            node.put("target", n.equals(name));
            nodes.add(node);
        }
        // 相关边（from 与 to 均在子图内）
        JSONArray edges = new JSONArray();
        for (int i = 0; i < metrics.size(); i++) {
            JSONObject m = metrics.getJSONObject(i);
            if (m == null || m.getString("metricName") == null || m.getString("metricName").trim().isEmpty()) {
                continue;
            }
            String to = m.getString("metricName").trim();
            if (!nodeNames.contains(to)) {
                continue;
            }
            for (String ref : MetricRegistry.extractMetricRefs(m.getString("calibreSql"))) {
                String resolved = lowerToName.get(ref.toLowerCase(Locale.ROOT));
                if (resolved == null) {
                    resolved = ref;
                }
                if (nodeNames.contains(resolved)) {
                    JSONObject edge = new JSONObject();
                    edge.put("from", resolved);
                    edge.put("to", to);
                    edges.add(edge);
                }
            }
        }
        // 子图拓扑序（上游优先）
        Map<String, List<String>> subDeps = new LinkedHashMap<>();
        for (String n : nodeNames) {
            List<String> filtered = new ArrayList<>();
            List<String> deps = depsOf.get(n);
            if (deps != null) {
                for (String d : deps) {
                    String resolved = lowerToName.get(d.toLowerCase(Locale.ROOT));
                    if (resolved == null) {
                        resolved = d;
                    }
                    if (nodeNames.contains(resolved) && !filtered.contains(resolved)) {
                        filtered.add(resolved);
                    }
                }
            }
            subDeps.put(n, filtered);
        }
        List<String> order = MetricRegistry.topoOrder(subDeps);
        JSONObject out = new JSONObject();
        out.put("metricName", name);
        out.put("metricType", target.getString("metricType") == null
                ? MetricRegistry.TYPE_ATOMIC : target.getString("metricType"));
        out.put("dimensions", target.get("dimensions") == null ? new ArrayList<String>() : target.get("dimensions"));
        out.put("upstream", upstream);
        out.put("upstreamCount", upstream.size());
        out.put("depth", depthOf(name, depsOf));
        out.put("nodes", nodes);
        out.put("edges", edges);
        out.put("order", order);
        out.put("nodeCount", nodes.size());
        out.put("edgeCount", edges.size());
        return out;
    }
}
