/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.biz.warehouse;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Wave249：指标域能力总览与活力自检纯函数层（方向 E 收口复盘——Wave209~248 演进盘点）。
 *
 * <p>聚合指标域三类数据：指标目录（定义数/原子派生/主题域/维度/口径完整度）、
 * 查询历史（执行次数/覆盖指标/耗时均分档/最近执行）、血缘图（节点/依赖边/环/缺失引用），
 * 产出指标域总览 + 能力编目就绪状态（Wave209~248 共 11 项能力：定义/目录/预览/执行/历史/
 * 血缘/血缘图/血缘视图图/慢查询热点排行/查询历史明细下钻/热点下钻联动）+ 综合健康度 + 播报摘要行。
 * 只读纯函数——不落盘、不改入参。</p>
 *
 * <ul>
 *   <li>catalogOf——指标目录汇总（复用 MetricCatalogRegistry.groupByDomain / dimensionIndex 口径）</li>
 *   <li>queryOf——查询历史活力（覆盖指标按目录名忽略大小写匹配 · 耗时分档沿用 Wave245 口径）</li>
 *   <li>lineageOf——血缘健康（节点 / 边 / 环 / 缺失引用）</li>
 *   <li>capabilitiesOf——能力编目就绪状态（目录层依赖 metricCount &gt; 0 · 查询层依赖 runCount &gt; 0）</li>
 *   <li>healthOf——综合健康度（EMPTY / IDLE / PARTIAL / HEALTHY）</li>
 *   <li>buildSummary——总览聚合 + 摘要行</li>
 * </ul>
 *
 * @author DBDataSync
 * @version 2.9.0
 * @date 2027-01-02
 */
public final class MetricDomainSummaryRegistry {

    private MetricDomainSummaryRegistry() {
    }

    /** 健康度：暂无指标定义 */
    public static final String HEALTH_EMPTY = "EMPTY";
    /** 健康度：有指标但尚无查询执行 */
    public static final String HEALTH_IDLE = "IDLE";
    /** 健康度：有指标未覆盖查询历史 */
    public static final String HEALTH_PARTIAL = "PARTIAL";
    /** 健康度：指标全覆盖执行且无未覆盖 */
    public static final String HEALTH_HEALTHY = "HEALTHY";

    /** 能力状态：就绪 */
    public static final String STATUS_READY = "READY";
    /** 能力状态：空闲（依赖数据为空） */
    public static final String STATUS_IDLE = "IDLE";

    /** 耗时分档阈值（沿用 Wave245 / Wave246 口径：≤1s 快 · ≤5s 中 · >5s 慢） */
    public static final int FAST_MS = MetricHotspotRegistry.FAST_MS;
    public static final int SLOW_MS = MetricHotspotRegistry.SLOW_MS;

    /** 能力编目：{code, name, endpoint, wave, layer}（layer = catalog · query）——顺序即演进序 */
    public static final String[][] CAPABILITIES = new String[][] {
            {"define", "指标定义", "/warehouse/metrics/save", "Wave209", "catalog"},
            {"catalog", "指标目录", "/warehouse/metrics/catalog", "Wave211", "catalog"},
            {"preview", "口径编译预览", "/warehouse/metrics/preview", "Wave209", "catalog"},
            {"execute", "指标查询执行", "/warehouse/metrics/execute", "Wave210", "query"},
            {"history", "查询历史", "/warehouse/metrics/history", "Wave210", "query"},
            {"lineage", "指标血缘", "/warehouse/metrics/lineage", "Wave209", "catalog"},
            {"lineage-svg", "血缘图", "/warehouse/metrics/lineage-svg", "Wave242", "catalog"},
            {"lineage-view-svg", "血缘视图图", "/warehouse/metrics/lineage-view-svg", "Wave244", "catalog"},
            {"hotspots", "慢查询热点排行", "/warehouse/metrics/hotspots", "Wave246", "query"},
            {"history-drill", "查询历史明细下钻", "/warehouse/metrics/history-drill", "Wave247", "query"},
            {"hotspot-drill", "热点下钻联动", "/warehouse/metrics/hotspot-drill", "Wave248", "query"}
    };

    /**
     * 指标目录汇总（纯函数，可单测）：metricCount / atomicCount / derivedCount / calibreCount（有口径 SQL 数）/
     * domainCount / domains（主题域分组数组）/ dimensionCount / dimensions（维度名数组）。
     */
    public static JSONObject catalogOf(List<JSONObject> metrics) {
        JSONArray arr = new JSONArray();
        int calibreCount = 0;
        if (metrics != null) {
            for (JSONObject m : metrics) {
                if (m == null || trim(m.getString("metricName")) == null) {
                    continue;
                }
                arr.add(m);
                if (trim(m.getString("calibreSql")) != null) {
                    calibreCount++;
                }
            }
        }
        Map<String, JSONObject> grouped = MetricCatalogRegistry.groupByDomain(arr);
        JSONArray domains = new JSONArray(new ArrayList<Object>(grouped.values()));
        Map<String, List<String>> dimIndex = MetricCatalogRegistry.dimensionIndex(arr);
        JSONArray dimensions = new JSONArray();
        for (String d : dimIndex.keySet()) {
            dimensions.add(d);
        }
        int atomic = 0;
        int derived = 0;
        for (JSONObject g : grouped.values()) {
            atomic += g.getIntValue("atomicCount");
            derived += g.getIntValue("derivedCount");
        }
        JSONObject out = new JSONObject();
        out.put("metricCount", Integer.valueOf(arr.size()));
        out.put("atomicCount", Integer.valueOf(atomic));
        out.put("derivedCount", Integer.valueOf(derived));
        out.put("calibreCount", Integer.valueOf(calibreCount));
        out.put("domainCount", Integer.valueOf(grouped.size()));
        out.put("domains", domains);
        out.put("dimensionCount", Integer.valueOf(dimIndex.size()));
        out.put("dimensions", dimensions);
        return out;
    }

    /**
     * 查询活力汇总（纯函数，可单测）：runCount / queriedMetricCount（目录中已有查询历史的指标数 · 忽略大小写与空白）/
     * unqueriedCount / unqueriedMetrics（目录顺序）/ queriedRatio（百分比 1 位小数）/ totalDurationMs / avgDurationMs /
     * speedCounts{FAST,MEDIUM,SLOW}（每次执行耗时分档——缺失 / 负数 / 非数字按 0 计 → FAST）/
     * lastExecutedAt（最大 executedAt，空 → 0）/ lastMetricName（空 → null）。
     */
    public static JSONObject queryOf(List<JSONObject> runs, List<JSONObject> metrics) {
        Map<String, String> catalogByLower = new LinkedHashMap<String, String>();
        List<String> catalogOrder = new ArrayList<String>();
        if (metrics != null) {
            for (JSONObject m : metrics) {
                if (m == null) {
                    continue;
                }
                String name = trim(m.getString("metricName"));
                if (name == null) {
                    continue;
                }
                String lower = name.toLowerCase(Locale.ROOT);
                if (!catalogByLower.containsKey(lower)) {
                    catalogByLower.put(lower, name);
                    catalogOrder.add(name);
                }
            }
        }
        Map<String, Boolean> queried = new LinkedHashMap<String, Boolean>();
        int runCount = 0;
        int fast = 0;
        int medium = 0;
        int slow = 0;
        long totalDuration = 0L;
        long lastAt = 0L;
        String lastMetric = null;
        if (runs != null) {
            for (JSONObject r : runs) {
                if (r == null) {
                    continue;
                }
                runCount++;
                int dur = intOf(r.get("durationMs"));
                if (dur < 0) {
                    dur = 0;
                }
                totalDuration += dur;
                if (dur <= FAST_MS) {
                    fast++;
                } else if (dur <= SLOW_MS) {
                    medium++;
                } else {
                    slow++;
                }
                String name = trim(r.getString("metricName"));
                if (name != null) {
                    String key = name.toLowerCase(Locale.ROOT);
                    if (catalogByLower.containsKey(key)) {
                        queried.put(key, Boolean.TRUE);
                    }
                }
                long at = longOf(r.get("executedAt"));
                if (lastMetric == null || at >= lastAt) {
                    lastAt = at;
                    lastMetric = name;
                }
            }
        }
        JSONArray unqueried = new JSONArray();
        for (String name : catalogOrder) {
            if (!queried.containsKey(name.toLowerCase(Locale.ROOT))) {
                unqueried.add(name);
            }
        }
        int catalogCount = catalogOrder.size();
        int queriedCount = catalogCount - unqueried.size();
        double ratio = catalogCount <= 0 ? 0.0 : Math.round(queriedCount * 1000.0 / catalogCount) / 10.0;
        int avg = runCount <= 0 ? 0 : (int) Math.round((double) totalDuration / runCount);
        JSONObject speedCounts = new JSONObject();
        speedCounts.put("FAST", Integer.valueOf(fast));
        speedCounts.put("MEDIUM", Integer.valueOf(medium));
        speedCounts.put("SLOW", Integer.valueOf(slow));
        JSONObject out = new JSONObject();
        out.put("runCount", Integer.valueOf(runCount));
        out.put("queriedMetricCount", Integer.valueOf(queriedCount));
        out.put("unqueriedCount", Integer.valueOf(unqueried.size()));
        out.put("unqueriedMetrics", unqueried);
        out.put("queriedRatio", Double.valueOf(ratio));
        out.put("totalDurationMs", Long.valueOf(totalDuration));
        out.put("avgDurationMs", Integer.valueOf(avg));
        out.put("speedCounts", speedCounts);
        out.put("lastExecutedAt", Long.valueOf(lastAt));
        out.put("lastMetricName", lastMetric);
        return out;
    }

    /**
     * 血缘健康汇总（纯函数，可单测）：nodeCount / edgeCount / cycleFree / cycleCount / missingCount（missing=true 节点数）。
     */
    public static JSONObject lineageOf(JSONObject lineage) {
        int nodeCount = lineage == null ? 0 : lineage.getIntValue("nodeCount");
        Object nodes = lineage == null ? null : lineage.get("nodes");
        if (lineage != null && nodeCount == 0 && nodes instanceof List) {
            nodeCount = ((List<?>) nodes).size();
        }
        int edgeCount = lineage == null ? 0 : lineage.getIntValue("edgeCount");
        int missingCount = 0;
        if (nodes instanceof List) {
            for (Object n : (List<?>) nodes) {
                if (n instanceof JSONObject && flag((JSONObject) n, "missing")) {
                    missingCount++;
                }
            }
        }
        int cycleCount = 0;
        boolean cycleFree = true;
        if (lineage != null) {
            Object cycle = lineage.get("cycle");
            if (cycle instanceof List) {
                cycleCount = ((List<?>) cycle).size();
                cycleFree = cycleCount == 0;
            } else if (lineage.containsKey("cycleFree")) {
                cycleFree = flagValue(lineage.get("cycleFree"));
                cycleCount = cycleFree ? 0 : 1;
            }
        }
        JSONObject out = new JSONObject();
        out.put("nodeCount", Integer.valueOf(nodeCount));
        out.put("edgeCount", Integer.valueOf(edgeCount));
        out.put("cycleFree", Boolean.valueOf(cycleFree));
        out.put("cycleCount", Integer.valueOf(cycleCount));
        out.put("missingCount", Integer.valueOf(missingCount));
        return out;
    }

    /**
     * 能力编目就绪状态（纯函数，可单测）：catalog 层依赖 metricCount &gt; 0；query 层依赖 runCount &gt; 0。
     * 每项 {code, name, endpoint, wave, ready, status(READY/IDLE)}。
     */
    public static JSONArray capabilitiesOf(int metricCount, int runCount) {
        JSONArray out = new JSONArray();
        for (String[] cap : CAPABILITIES) {
            boolean catalogLayer = "catalog".equals(cap[4]);
            boolean ready = catalogLayer ? metricCount > 0 : runCount > 0;
            JSONObject item = new JSONObject();
            item.put("code", cap[0]);
            item.put("name", cap[1]);
            item.put("endpoint", cap[2]);
            item.put("wave", cap[3]);
            item.put("ready", Boolean.valueOf(ready));
            item.put("status", ready ? STATUS_READY : STATUS_IDLE);
            out.add(item);
        }
        return out;
    }

    /** 综合健康度（纯函数，可单测）：无指标 EMPTY · 无执行 IDLE · 有未覆盖指标 PARTIAL · 全覆盖 HEALTHY */
    public static String healthOf(int metricCount, int runCount, int unqueriedCount) {
        if (metricCount <= 0) {
            return HEALTH_EMPTY;
        }
        if (runCount <= 0) {
            return HEALTH_IDLE;
        }
        return unqueriedCount > 0 ? HEALTH_PARTIAL : HEALTH_HEALTHY;
    }

    /**
     * 摘要行（纯函数，可单测）：无指标 → 「指标域总览：暂无指标定义」；
     * 有指标 → 「指标域总览：指标 N 个（原子 a · 派生 b）· 主题域 d 个 · 已执行 x/N · 血缘节点 n · 边 m
     * ·（有环时追加「血缘环 c ·」）能力就绪 k/t」。
     */
    static String summaryOf(int metricCount, int atomicCount, int derivedCount, int domainCount,
                            int queriedCount, int nodeCount, int edgeCount, boolean cycleFree,
                            int cycleCount, int readyCount, int totalCount) {
        if (metricCount <= 0) {
            return "指标域总览：暂无指标定义";
        }
        StringBuilder sb = new StringBuilder();
        sb.append("指标域总览：指标 ").append(metricCount).append(" 个（原子 ").append(atomicCount)
                .append(" · 派生 ").append(derivedCount).append("）· 主题域 ").append(domainCount)
                .append(" 个 · 已执行 ").append(queriedCount).append('/').append(metricCount)
                .append(" · 血缘节点 ").append(nodeCount).append(" · 边 ").append(edgeCount);
        if (!cycleFree) {
            sb.append(" · 血缘环 ").append(cycleCount);
        }
        sb.append(" · 能力就绪 ").append(readyCount).append('/').append(totalCount);
        return sb.toString();
    }

    /**
     * 指标域总览聚合（纯函数，可单测）：catalogOf + queryOf + lineageOf + capabilitiesOf + healthOf + summaryOf。
     *
     * @param metrics 指标目录（可为 null / 空）
     * @param runs    查询历史（可为 null / 空）
     * @param lineage 全量指标血缘（可为 null）
     * @return {generatedAt, health, metricCount, atomicCount, derivedCount, calibreCount, domainCount, domains,
     *          dimensionCount, dimensions, runCount, queriedMetricCount, unqueriedCount, unqueriedMetrics,
     *          queriedRatio, totalDurationMs, avgDurationMs, speedCounts, lastExecutedAt, lastMetricName,
     *          lineageNodeCount, lineageEdgeCount, lineageCycleFree, lineageCycleCount, lineageMissingCount,
     *          capabilities, capabilityReadyCount, capabilityTotalCount, summaryLine}
     */
    public static JSONObject buildSummary(List<JSONObject> metrics, List<JSONObject> runs, JSONObject lineage) {
        JSONObject catalog = catalogOf(metrics);
        JSONObject query = queryOf(runs, metrics);
        JSONObject lineageSum = lineageOf(lineage);
        int metricCount = catalog.getIntValue("metricCount");
        int atomicCount = catalog.getIntValue("atomicCount");
        int derivedCount = catalog.getIntValue("derivedCount");
        int domainCount = catalog.getIntValue("domainCount");
        int runCount = query.getIntValue("runCount");
        int queriedCount = query.getIntValue("queriedMetricCount");
        int unqueriedCount = query.getIntValue("unqueriedCount");
        int nodeCount = lineageSum.getIntValue("nodeCount");
        int edgeCount = lineageSum.getIntValue("edgeCount");
        boolean cycleFree = flagValue(lineageSum.get("cycleFree"));
        int cycleCount = lineageSum.getIntValue("cycleCount");
        JSONArray capabilities = capabilitiesOf(metricCount, runCount);
        int readyCount = 0;
        for (int i = 0; i < capabilities.size(); i++) {
            JSONObject cap = capabilities.getJSONObject(i);
            if (cap != null && flag(cap, "ready")) {
                readyCount++;
            }
        }
        String health = healthOf(metricCount, runCount, unqueriedCount);
        JSONObject out = new JSONObject();
        out.put("generatedAt", Long.valueOf(System.currentTimeMillis()));
        out.put("health", health);
        out.put("metricCount", Integer.valueOf(metricCount));
        out.put("atomicCount", Integer.valueOf(atomicCount));
        out.put("derivedCount", Integer.valueOf(derivedCount));
        out.put("calibreCount", catalog.get("calibreCount"));
        out.put("domainCount", Integer.valueOf(domainCount));
        out.put("domains", catalog.get("domains"));
        out.put("dimensionCount", catalog.get("dimensionCount"));
        out.put("dimensions", catalog.get("dimensions"));
        out.put("runCount", Integer.valueOf(runCount));
        out.put("queriedMetricCount", Integer.valueOf(queriedCount));
        out.put("unqueriedCount", Integer.valueOf(unqueriedCount));
        out.put("unqueriedMetrics", query.get("unqueriedMetrics"));
        out.put("queriedRatio", query.get("queriedRatio"));
        out.put("totalDurationMs", query.get("totalDurationMs"));
        out.put("avgDurationMs", query.get("avgDurationMs"));
        out.put("speedCounts", query.get("speedCounts"));
        out.put("lastExecutedAt", query.get("lastExecutedAt"));
        out.put("lastMetricName", query.get("lastMetricName"));
        out.put("lineageNodeCount", Integer.valueOf(nodeCount));
        out.put("lineageEdgeCount", Integer.valueOf(edgeCount));
        out.put("lineageCycleFree", Boolean.valueOf(cycleFree));
        out.put("lineageCycleCount", Integer.valueOf(cycleCount));
        out.put("lineageMissingCount", lineageSum.get("missingCount"));
        out.put("capabilities", capabilities);
        out.put("capabilityReadyCount", Integer.valueOf(readyCount));
        out.put("capabilityTotalCount", Integer.valueOf(capabilities.size()));
        out.put("summaryLine", summaryOf(metricCount, atomicCount, derivedCount, domainCount, queriedCount,
                nodeCount, edgeCount, cycleFree, cycleCount, readyCount, capabilities.size()));
        return out;
    }

    /** 布尔标记读取（Boolean / 字符串均兼容；缺省 false） */
    private static boolean flag(JSONObject n, String key) {
        if (n == null) {
            return false;
        }
        return flagValue(n.get(key));
    }

    /** 布尔值归一（Boolean / "true" / 数字非 0） */
    private static boolean flagValue(Object raw) {
        if (raw instanceof Boolean) {
            return ((Boolean) raw).booleanValue();
        }
        if (raw instanceof Number) {
            return ((Number) raw).intValue() != 0;
        }
        if (raw instanceof String) {
            String s = ((String) raw).trim();
            return "true".equalsIgnoreCase(s) || "1".equals(s);
        }
        return false;
    }

    /** 整数读取（Number / 数字字符串兼容；null 安全） */
    private static int intOf(Object raw) {
        if (raw instanceof Number) {
            return ((Number) raw).intValue();
        }
        if (raw instanceof String) {
            String s = ((String) raw).trim();
            if (!s.isEmpty()) {
                try {
                    return (int) Double.parseDouble(s);
                } catch (NumberFormatException ignore) {
                    return 0;
                }
            }
        }
        return 0;
    }

    /** 长整数读取（Number / 数字字符串兼容；null 安全） */
    private static long longOf(Object raw) {
        if (raw instanceof Number) {
            return ((Number) raw).longValue();
        }
        if (raw instanceof String) {
            String s = ((String) raw).trim();
            if (!s.isEmpty()) {
                try {
                    return (long) Double.parseDouble(s);
                } catch (NumberFormatException ignore) {
                    return 0L;
                }
            }
        }
        return 0L;
    }

    /** 去空白归一（空 → null） */
    private static String trim(String raw) {
        if (raw == null) {
            return null;
        }
        String t = raw.trim();
        return t.isEmpty() ? null : t;
    }
}