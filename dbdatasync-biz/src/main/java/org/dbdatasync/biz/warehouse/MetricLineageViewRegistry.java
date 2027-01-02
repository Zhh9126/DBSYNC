/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.biz.warehouse;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Wave244：指标血缘视图纯函数层（方向 E 深化——主题域过滤 + 查询执行标注）。
 *
 * <p>在 Wave242 血缘图 SVG 之上叠加两层语义：① 主题域过滤（按指标目录 domain 仅保留匹配主题域的节点——
 * 未登记引用 missing 跟随保留；依赖边仅保留两端均保留者）；② 查询执行标注（由指标查询历史
 * warehouse-metric-queries.json 计算每指标最近一次执行摘要 → 节点标记 execRowCount/execDurationMs/executedAt
 * → SVG 节点右上角绿色圆点 + 悬浮提示 + 「已执行」图例）。纯函数不碰 IO——取数/落盘由 MetricLineageViewService 承担。</p>
 *
 * <ul>
 *   <li>domainIndex——指标目录 → 指标名（小写）→ 主题域</li>
 *   <li>filterByDomain——主题域过滤（domain 空 → 克隆原血缘）</li>
 *   <li>execMarks——查询历史 → 指标名 → 最近执行摘要（按 executedAt 最大）</li>
 *   <li>annotate——血缘节点叠加执行标记（不改入参）+ executedCount/unexecutedCount</li>
 *   <li>buildView——主题域过滤 + 执行标注 + SVG 生成 + 摘要行</li>
 *   <li>Wave245：annotate 追加 execSpeed 耗时分档（FAST ≤1s / MEDIUM ≤5s / SLOW >5s）→ SVG 圆点分色 + 三档图例 + 摘要 speedCounts 透传</li>
 * </ul>
 *
 * @author DBDataSync
 * @version 2.5.0
 * @date 2027-01-02
 */
public final class MetricLineageViewRegistry {

    private MetricLineageViewRegistry() {
    }

    /** 未分组主题域显示名（与 MetricCatalogRegistry 一致） */
    public static final String DOMAIN_UNGROUPED = MetricCatalogRegistry.DOMAIN_UNGROUPED;

    /**
     * 主题域索引（纯函数，可单测）：指标目录 → 指标名（小写去空白）→ 主题域（去空白；空 domain 记空串）。
     */
    static Map<String, String> domainIndex(List<JSONObject> metrics) {
        Map<String, String> out = new LinkedHashMap<String, String>();
        if (metrics == null) {
            return out;
        }
        for (JSONObject m : metrics) {
            if (m == null) {
                continue;
            }
            String name = trim(m.getString("metricName"));
            if (name == null) {
                continue;
            }
            String domain = trim(m.getString("domain"));
            out.put(name.toLowerCase(Locale.ROOT), domain == null ? "" : domain);
        }
        return out;
    }

    /**
     * 主题域过滤（纯函数，可单测）：domain 为空 → 克隆原血缘；非空 → 仅保留主题域匹配（忽略大小写 / 前后空白）的节点，
     * 未登记引用（missing）跟随保留；依赖边仅保留两端均保留者；环清单过滤到保留节点；nodeCount/edgeCount 重算。
     *
     * @param lineage 血缘（MetricService.lineage 输出——全量或子图）
     * @param metrics 指标目录（MetricService.allMetrics——含 domain）
     * @param domain  目标主题域（空 → 不过滤）
     * @return 过滤后的血缘（新对象——不改入参）；节点全部被过滤时 nodes 为空数组
     */
    public static JSONObject filterByDomain(JSONObject lineage, List<JSONObject> metrics, String domain) {
        if (lineage == null) {
            return new JSONObject();
        }
        String want = trim(domain);
        Map<String, String> domains = domainIndex(metrics);
        JSONObject out = JSON.parseObject(JSON.toJSONString(lineage));
        if (out == null) {
            out = new JSONObject();
        }
        List<Object> keptNodes = new ArrayList<Object>();
        Set<String> keptNames = new HashSet<String>();
        Object nodeObj = out.get("nodes");
        if (nodeObj instanceof List) {
            for (Object item : (List<?>) nodeObj) {
                if (!(item instanceof JSONObject)) {
                    continue;
                }
                JSONObject n = (JSONObject) item;
                String name = trim(n.getString("metricName"));
                if (name == null || keptNames.contains(name)) {
                    continue;
                }
                if (want != null) {
                    boolean missing = flag(n, "missing");
                    String dom = domains.get(name.toLowerCase(Locale.ROOT));
                    boolean match = missing || (dom != null && want.equalsIgnoreCase(dom));
                    if (!match) {
                        continue;
                    }
                }
                keptNodes.add(n);
                keptNames.add(name);
            }
        }
        List<Object> keptEdges = new ArrayList<Object>();
        Object edgeObj = out.get("edges");
        if (edgeObj instanceof List) {
            for (Object item : (List<?>) edgeObj) {
                if (!(item instanceof JSONObject)) {
                    continue;
                }
                JSONObject e = (JSONObject) item;
                String from = trim(e.getString("from"));
                String to = trim(e.getString("to"));
                if (from == null || to == null || !keptNames.contains(from) || !keptNames.contains(to)) {
                    continue;
                }
                keptEdges.add(e);
            }
        }
        JSONArray cycArr = new JSONArray();
        Object cycleObj = out.get("cycle");
        if (cycleObj instanceof List) {
            for (Object item : (List<?>) cycleObj) {
                if (item == null) {
                    continue;
                }
                String name = trim(String.valueOf(item));
                if (name != null && keptNames.contains(name)) {
                    cycArr.add(name);
                }
            }
        }
        JSONArray nodeArr = new JSONArray();
        nodeArr.addAll(keptNodes);
        JSONArray edgeArr = new JSONArray();
        edgeArr.addAll(keptEdges);
        out.put("nodes", nodeArr);
        out.put("edges", edgeArr);
        out.put("cycle", cycArr);
        out.put("cycleFree", Boolean.valueOf(cycArr.isEmpty()));
        out.put("nodeCount", keptNodes.size());
        out.put("edgeCount", keptEdges.size());
        out.put("domain", want);
        return out;
    }

    /**
     * 执行标记索引（纯函数，可单测）：查询历史（任意顺序）→ 指标名 → 最近一次执行摘要。
     *
     * <p>每指标取 executedAt 最大的一条；输出 {metricName: {runId, executedAt, rowCount, durationMs,
     * truncated, connectorId}}；null / 空入参 → 空对象；缺 executedAt 按 0 处理。</p>
     */
    public static JSONObject execMarks(List<JSONObject> runs) {
        JSONObject out = new JSONObject();
        if (runs == null) {
            return out;
        }
        Map<String, Long> latestOf = new LinkedHashMap<String, Long>();
        for (JSONObject r : runs) {
            if (r == null) {
                continue;
            }
            String name = trim(r.getString("metricName"));
            if (name == null) {
                continue;
            }
            long at = longOf(r.get("executedAt"));
            Long prev = latestOf.get(name);
            if (prev != null && prev.longValue() >= at) {
                continue;
            }
            JSONObject mark = new JSONObject();
            mark.put("runId", r.getString("runId"));
            mark.put("executedAt", Long.valueOf(at));
            mark.put("rowCount", Integer.valueOf(intOf(r.get("rowCount"))));
            mark.put("durationMs", Integer.valueOf(intOf(r.get("durationMs"))));
            mark.put("truncated", Boolean.valueOf(flag(r, "truncated")));
            mark.put("connectorId", r.getString("connectorId"));
            out.put(name, mark);
            latestOf.put(name, Long.valueOf(at));
        }
        return out;
    }

    /**
     * 节点执行标注（纯函数，可单测）：将执行标记叠加到血缘节点（不改入参）——
     * 命中节点写入 execRunId/executedAt/execRowCount/execDurationMs/execTruncated；
     * 返回新血缘并追加 executedCount/unexecutedCount。名称匹配精确优先、忽略大小写兜底。
     */
    public static JSONObject annotate(JSONObject lineage, JSONObject marks) {
        JSONObject out = lineage == null ? new JSONObject() : JSON.parseObject(JSON.toJSONString(lineage));
        if (out == null) {
            out = new JSONObject();
        }
        Map<String, String> lowerKeyOf = new LinkedHashMap<String, String>();
        if (marks != null) {
            for (String k : marks.keySet()) {
                if (k == null) {
                    continue;
                }
                lowerKeyOf.put(k.trim().toLowerCase(Locale.ROOT), k);
            }
        }
        int total = 0;
        int executed = 0;
        Object nodeObj = out.get("nodes");
        if (nodeObj instanceof List) {
            for (Object item : (List<?>) nodeObj) {
                if (!(item instanceof JSONObject)) {
                    continue;
                }
                JSONObject n = (JSONObject) item;
                String name = trim(n.getString("metricName"));
                if (name == null) {
                    continue;
                }
                total++;
                if (marks == null) {
                    continue;
                }
                Object mv = marks.get(name);
                if (!(mv instanceof JSONObject)) {
                    String k = lowerKeyOf.get(name.toLowerCase(Locale.ROOT));
                    mv = k == null ? null : marks.get(k);
                }
                if (!(mv instanceof JSONObject)) {
                    continue;
                }
                JSONObject mark = (JSONObject) mv;
                executed++;
                n.put("execRunId", mark.getString("runId"));
                n.put("executedAt", mark.get("executedAt"));
                n.put("execRowCount", mark.get("rowCount"));
                n.put("execDurationMs", mark.get("durationMs"));
                n.put("execTruncated", mark.get("truncated"));
                // Wave245：耗时分档（FAST ≤1s / MEDIUM ≤5s / SLOW >5s——视图层展示语义）
                Object dur = mark.get("durationMs");
                int ms = dur instanceof Number ? ((Number) dur).intValue() : -1;
                if (ms < 0) {
                    n.put("execSpeed", "UNKNOWN");
                } else if (ms <= 1000) {
                    n.put("execSpeed", "FAST");
                } else if (ms <= 5000) {
                    n.put("execSpeed", "MEDIUM");
                } else {
                    n.put("execSpeed", "SLOW");
                }
            }
        }
        out.put("executedCount", executed);
        out.put("unexecutedCount", total - executed);
        return out;
    }

    /**
     * 血缘视图图（纯函数，可单测）：主题域过滤 → 执行标注 → SVG（Wave242 分层布局 + 执行圆点）→ 摘要行。
     *
     * @return {svg, width, height, nodeCount, edgeCount, layerCount, cycleFree, cycle, metricName, empty,
     *          domain, totalCount, executedCount, unexecutedCount, marks, summaryLine}
     */
    public static JSONObject buildView(JSONObject lineage, List<JSONObject> runs, List<JSONObject> metrics, String domain) {
        String want = trim(domain);
        JSONObject filtered = filterByDomain(lineage, metrics, want);
        JSONObject marks = execMarks(runs);
        JSONObject annotated = annotate(filtered, marks);
        JSONObject out = MetricLineageSvgRegistry.buildLineageSvg(annotated);
        int nodeCount = out.getIntValue("nodeCount");
        int executedCount = annotated.getIntValue("executedCount");
        int unexecutedCount = nodeCount - executedCount;
        if (unexecutedCount < 0) {
            unexecutedCount = 0;
        }
        out.put("domain", want);
        out.put("totalCount", Integer.valueOf(nodeCount));
        out.put("executedCount", Integer.valueOf(executedCount));
        out.put("unexecutedCount", Integer.valueOf(unexecutedCount));
        out.put("marks", marks);
        out.put("summaryLine", summaryOf(out.getString("summaryLine"), want, nodeCount, executedCount));
        return out;
    }

    /**
     * 摘要行（纯函数，可单测）：无节点且指定主题域 → 「尚无匹配指标」；有节点 → 基础摘要 + 「主题域 X」+ 「已执行 a/b」。
     */
    static String summaryOf(String base, String domain, int nodeCount, int executedCount) {
        String b = base == null ? "" : base;
        if (nodeCount <= 0) {
            if (domain != null) {
                return "指标血缘图：主题域「" + domain + "」无匹配指标";
            }
            return b;
        }
        StringBuilder sb = new StringBuilder(b);
        if (domain != null) {
            sb.append(" · 主题域 ").append(domain);
        }
        sb.append(" · 已执行 ").append(executedCount).append('/').append(nodeCount);
        return sb.toString();
    }

    /** 布尔标记读取（Boolean / 字符串均兼容；缺省 false） */
    private static boolean flag(JSONObject n, String key) {
        if (n == null) {
            return false;
        }
        Object v = n.get(key);
        if (v instanceof Boolean) {
            return ((Boolean) v).booleanValue();
        }
        if (v instanceof String) {
            return "true".equalsIgnoreCase(((String) v).trim());
        }
        return false;
    }

    /** 整数读取（Number / 数字字符串兼容；缺省 0） */
    private static int intOf(Object raw) {
        if (raw instanceof Number) {
            return ((Number) raw).intValue();
        }
        if (raw instanceof String) {
            try {
                return Integer.parseInt(((String) raw).trim());
            } catch (NumberFormatException ignore) {
                return 0;
            }
        }
        return 0;
    }

    /** 长整数读取（Number / 数字字符串兼容；缺省 0） */
    private static long longOf(Object raw) {
        if (raw instanceof Number) {
            return ((Number) raw).longValue();
        }
        if (raw instanceof String) {
            try {
                return Long.parseLong(((String) raw).trim());
            } catch (NumberFormatException ignore) {
                return 0L;
            }
        }
        return 0L;
    }

    private static String trim(String raw) {
        if (raw == null) {
            return null;
        }
        String t = raw.trim();
        return t.isEmpty() ? null : t;
    }
}
