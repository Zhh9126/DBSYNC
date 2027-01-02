/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.biz.warehouse;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Wave242：指标血缘图 SVG 纯函数层（方向 E 深化——指标血缘可视化，对标 dbt docs 血缘 DAG / 数据血缘图）。
 *
 * <p>由既有血缘产物（MetricService.lineage 全量图 / 单指标子图——节点 + 依赖边 + depth/target/missing 标记）
 * 直接生成可内嵌的 SVG 图（不依赖任何前端图表库——离线可用）：按血缘深度分列布局（上游在左 · 下游在右），
 * 节点色条区分原子/派生/未登记引用，目标指标加粗描边；边为贝塞尔曲线 + 箭头；含标题、环徽标与图例；
 * 无数据输出占位文本 SVG。指标名统一 XML 转义（防 XML 注入）。纯函数不碰 IO——落盘/取数由 MetricService 承担。</p>
 *
 * <ul>
 *   <li>xmlEscape——XML 文本转义（&amp; &lt; &gt; &quot; &#39;）</li>
 *   <li>truncate——指标名截断（超出加 …）</li>
 *   <li>fmt——坐标/数值格式化（1 位小数 · NaN/Infinity 归零——防 SVG 出现 NaN）</li>
 *   <li>depthFor——节点血缘深度（自带 depth 字段优先；否则按 deps 递归求最深上游 + 1；环安全）</li>
 *   <li>buildLineageSvg——血缘图 SVG（分层布局 + 节点 + 边 + 标题 + 环徽标 + 图例）</li>
 * </ul>
 *
 * <p>Wave245：执行圆点耗时分档——FAST（≤1s 绿 #059669）/ MEDIUM（≤5s 黄 #ca8a04）/ SLOW（>5s 红 #b91c1c）/ 未知回退 EXEC_COLOR；
 * 悬浮提示追加档位；图例三档（有已执行节点才显示）；输出追加 speedCounts（FAST/MEDIUM/SLOW/UNKNOWN 计数）。</p>
 *
 * @author DBDataSync
 * @version 2.5.0
 * @date 2027-01-02
 */
public final class MetricLineageSvgRegistry {

    private MetricLineageSvgRegistry() {
    }

    /** 节点宽（px） */
    public static final int NODE_W = 160;
    /** 节点高（px） */
    public static final int NODE_H = 46;
    /** 列间距（px） */
    public static final int H_GAP = 56;
    /** 行间距（px） */
    public static final int V_GAP = 22;
    /** 左边距 */
    public static final double LEFT = 24.0;
    /** 上边距（标题区） */
    public static final double TOP = 48.0;
    /** 最小画布宽 */
    public static final int MIN_WIDTH = 520;
    /** 最小画布高 */
    public static final int MIN_HEIGHT = 220;
    /** 底部图例区高 */
    public static final int LEGEND_H = 40;
    /** 节点指标名最大展示长度（超出截断加 …） */
    public static final int MAX_NAME_LEN = 18;

    /** 原子指标色 */
    public static final String ATOMIC_COLOR = "#2563eb";
    /** 派生指标色 */
    public static final String DERIVED_COLOR = "#16a34a";
    /** 未登记引用（missing）色 */
    public static final String MISSING_COLOR = "#dc2626";
    /** 目标指标描边色 */
    public static final String TARGET_COLOR = "#d97706";
    /** 依赖边色 */
    public static final String EDGE_COLOR = "#6b7280";
    /** Wave244：已执行标注色（节点右上角圆点 + 图例「已执行」） */
    public static final String EXEC_COLOR = "#0d9488";
    /** Wave245：执行耗时分档色（FAST 快绿 / MEDIUM 中黄 / SLOW 慢红——圆点与图例三档；FAST 取 #059669 与派生指标色 #16a34a 区分） */
    public static final String EXEC_FAST_COLOR = "#059669";
    /** Wave245：中档耗时色（1s < 耗时 ≤ 5s；取 #ca8a04 与目标指标描边色 #d97706 区分） */
    public static final String EXEC_MEDIUM_COLOR = "#ca8a04";
    /** Wave245：慢档耗时色（> 5s） */
    public static final String EXEC_SLOW_COLOR = "#b91c1c";
    /** 画布底色 */
    public static final String BG_COLOR = "#ffffff";
    /** 主要文本色 */
    public static final String TEXT_COLOR = "#24292f";
    /** 次要文本色 */
    public static final String MUTED_COLOR = "#6b7280";

    /**
     * XML 文本转义（纯函数，可单测）：& < > " ' 五字符实体化；null → 空串。
     */
    public static String xmlEscape(String raw) {
        if (raw == null) {
            return "";
        }
        return raw.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;").replace("'", "&#39;");
    }

    /**
     * 指标名截断（纯函数，可单测）：长度超过 max → 前 max-1 字符 + …；null → 空串。
     */
    public static String truncate(String raw, int max) {
        if (raw == null) {
            return "";
        }
        if (max <= 0) {
            return "";
        }
        if (raw.length() <= max) {
            return raw;
        }
        if (max <= 1) {
            return raw.substring(0, max);
        }
        return raw.substring(0, max - 1) + "…";
    }

    /**
     * 数值格式化（纯函数，可单测）：1 位小数；NaN / Infinity 归零——防 SVG 出现 NaN。
     */
    public static String fmt(double v) {
        if (Double.isNaN(v) || Double.isInfinite(v)) {
            return "0.0";
        }
        return String.format(Locale.ROOT, "%.1f", v);
    }

    /** 字符串列表归一（JSONArray / ArrayList 均按 List 处理；null 安全） */
    static List<String> strList(Object raw) {
        List<String> out = new ArrayList<String>();
        if (raw instanceof List) {
            for (Object v : (List<?>) raw) {
                if (v != null) {
                    out.add(String.valueOf(v));
                }
            }
        }
        return out;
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

    /**
     * 节点血缘深度（纯函数，可单测）：节点自带 depth 字段时优先使用；否则按 deps 递归求「最深上游深度 + 1」
     * （无上游 → 0；环输入不死循环——重复访问按 0 处理）。
     */
    static int depthFor(String name, Map<String, JSONObject> byName, Map<String, Integer> memo, Set<String> visiting) {
        if (name == null) {
            return 0;
        }
        Integer cached = memo.get(name);
        if (cached != null) {
            return cached.intValue();
        }
        JSONObject node = byName.get(name);
        if (node != null) {
            Integer explicit = node.getInteger("depth");
            if (explicit != null) {
                int d = explicit.intValue() < 0 ? 0 : explicit.intValue();
                memo.put(name, Integer.valueOf(d));
                return d;
            }
        }
        if (!visiting.add(name)) {
            return 0;
        }
        int d = 0;
        if (node != null) {
            for (String raw : strList(node.get("deps"))) {
                String dep = raw == null ? null : raw.trim();
                if (dep == null || dep.isEmpty() || dep.equals(name)) {
                    continue;
                }
                int dd = depthFor(dep, byName, memo, visiting) + 1;
                if (dd > d) {
                    d = dd;
                }
            }
        }
        visiting.remove(name);
        memo.put(name, Integer.valueOf(d));
        return d;
    }

    /**
     * 指标血缘图 SVG（纯函数，可单测）：入参为 MetricService.lineage 输出（全量图或单指标子图）。
     *
     * <p>分层布局：节点按血缘深度分列（上游在左 · 下游在右），同层节点纵向排布；节点 = 圆角矩形 + 左侧类型色条 +
     * 指标名（截断）+ 副标题（原子/派生 · 目标 · 维度数）；missing 节点红色虚线框 + 「未登记引用」；
     * target 节点加粗橙框；边为贝塞尔曲线 + 箭头；顶部标题（节点数/层级数/环徽标）+ 底部图例；
     * 无节点输出占位 SVG「尚无指标血缘数据」。</p>
     *
     * <p>输出：{svg, width, height, nodeCount, edgeCount, layerCount, cycleFree, cycle, metricName, empty, summaryLine}。</p>
     */
    public static JSONObject buildLineageSvg(JSONObject lineage) {
        List<JSONObject> nodes = new ArrayList<JSONObject>();
        Map<String, JSONObject> byName = new LinkedHashMap<String, JSONObject>();
        Object nodeObj = lineage == null ? null : lineage.get("nodes");
        if (nodeObj instanceof List) {
            for (Object item : (List<?>) nodeObj) {
                if (!(item instanceof JSONObject)) {
                    continue;
                }
                JSONObject n = (JSONObject) item;
                String name = n.getString("metricName");
                if (name == null || name.trim().isEmpty()) {
                    continue;
                }
                String key = name.trim();
                if (byName.containsKey(key)) {
                    continue;
                }
                nodes.add(n);
                byName.put(key, n);
            }
        }
        if (nodes.isEmpty()) {
            return placeholder(lineage);
        }

        Map<String, Integer> memo = new LinkedHashMap<String, Integer>();
        Map<String, Integer> depths = new LinkedHashMap<String, Integer>();
        for (JSONObject n : nodes) {
            String name = n.getString("metricName").trim();
            int d = depthFor(name, byName, memo, new HashSet<String>());
            depths.put(name, Integer.valueOf(d < 0 ? 0 : d));
        }

        TreeMap<Integer, List<JSONObject>> layers = new TreeMap<Integer, List<JSONObject>>();
        for (JSONObject n : nodes) {
            String name = n.getString("metricName").trim();
            Integer d = depths.get(name);
            List<JSONObject> col = layers.get(d);
            if (col == null) {
                col = new ArrayList<JSONObject>();
                layers.put(d, col);
            }
            col.add(n);
        }
        List<List<JSONObject>> cols = new ArrayList<List<JSONObject>>(layers.values());
        Map<String, double[]> pos = new LinkedHashMap<String, double[]>();
        int maxRows = 0;
        for (int c = 0; c < cols.size(); c++) {
            List<JSONObject> col = cols.get(c);
            if (col.size() > maxRows) {
                maxRows = col.size();
            }
            for (int r = 0; r < col.size(); r++) {
                String name = col.get(r).getString("metricName").trim();
                double x = LEFT + c * (NODE_W + H_GAP);
                double y = TOP + r * (NODE_H + V_GAP);
                pos.put(name, new double[]{x, y});
            }
        }
        int width = Math.max(MIN_WIDTH, (int) Math.ceil(LEFT * 2 + cols.size() * (NODE_W + H_GAP) - H_GAP));
        int height = Math.max(MIN_HEIGHT, (int) Math.ceil(TOP + maxRows * (NODE_H + V_GAP) - V_GAP + LEGEND_H));

        List<String[]> drawEdges = new ArrayList<String[]>();
        Set<String> seenEdges = new HashSet<String>();
        Object edgeObj = lineage.get("edges");
        if (edgeObj instanceof List) {
            for (Object item : (List<?>) edgeObj) {
                if (!(item instanceof JSONObject)) {
                    continue;
                }
                JSONObject e = (JSONObject) item;
                String from = e.getString("from");
                String to = e.getString("to");
                if (from == null || to == null) {
                    continue;
                }
                from = from.trim();
                to = to.trim();
                if (from.equals(to) || !pos.containsKey(from) || !pos.containsKey(to)) {
                    continue;
                }
                if (!seenEdges.add(from + "\u0000" + to)) {
                    continue;
                }
                drawEdges.add(new String[]{from, to});
            }
        }
        int edgeCount = drawEdges.size();

        List<String> cycle = strList(lineage.get("cycle"));
        Object cycleFreeObj = lineage.get("cycleFree");
        boolean cycleFree = cycleFreeObj instanceof Boolean ? ((Boolean) cycleFreeObj).booleanValue() : cycle.isEmpty();

        String metricName = lineage.getString("metricName");
        boolean subGraph = metricName != null && !metricName.trim().isEmpty();

        StringBuilder title = new StringBuilder();
        title.append("指标血缘图");
        if (subGraph) {
            title.append("：").append(truncate(metricName.trim(), 24));
        }
        title.append("（节点 ").append(nodes.size()).append(" 个 · 依赖边 ").append(edgeCount)
                .append(" 条 · 层级 ").append(cols.size()).append(" 层）");
        if (!cycleFree) {
            title.append(" · 存在环");
            if (!cycle.isEmpty()) {
                title.append("：").append(String.join(" → ", cycle));
            }
        }

        StringBuilder sb = new StringBuilder();
        sb.append("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"").append(width).append("\" height=\"").append(height)
                .append("\" viewBox=\"0 0 ").append(width).append(' ').append(height)
                .append("\" role=\"img\" aria-label=\"指标血缘图\">");
        sb.append("<defs><marker id=\"mlArrow\" markerWidth=\"10\" markerHeight=\"7\" refX=\"9\" refY=\"3.5\" orient=\"auto\">")
                .append("<path d=\"M0,0 L10,3.5 L0,7 Z\" fill=\"").append(EDGE_COLOR).append("\"/></marker></defs>");
        sb.append("<rect x=\"0\" y=\"0\" width=\"").append(width).append("\" height=\"").append(height)
                .append("\" fill=\"").append(BG_COLOR).append("\"/>");
        sb.append("<text x=\"").append(fmt(LEFT)).append("\" y=\"24\" font-size=\"14\" font-weight=\"bold\" fill=\"")
                .append(cycleFree ? TEXT_COLOR : MISSING_COLOR).append("\">").append(xmlEscape(title.toString()))
                .append("</text>");

        for (String[] pair : drawEdges) {
            double[] a = pos.get(pair[0]);
            double[] b = pos.get(pair[1]);
            if (a == null || b == null) {
                continue;
            }
            double x1 = a[0] + NODE_W;
            double y1 = a[1] + NODE_H / 2.0;
            double x2 = b[0];
            double y2 = b[1] + NODE_H / 2.0;
            double cx = Math.max(20.0, Math.abs(x2 - x1) / 2.0);
            sb.append("<path d=\"M").append(fmt(x1)).append(',').append(fmt(y1))
                    .append(" C").append(fmt(x1 + cx)).append(',').append(fmt(y1)).append(' ')
                    .append(fmt(x2 - cx)).append(',').append(fmt(y2)).append(' ')
                    .append(fmt(x2 - 2.0)).append(',').append(fmt(y2))
                    .append("\" fill=\"none\" stroke=\"").append(EDGE_COLOR)
                    .append("\" stroke-width=\"1.5\" marker-end=\"url(#mlArrow)\"/>");
        }

        // Wave244：已执行标注统计（节点含 execRowCount 数字 → 已执行）
        // Wave245：按 execSpeed 分档计数（FAST / MEDIUM / SLOW / UNKNOWN）
        int executedCount = 0;
        int fastCount = 0;
        int mediumCount = 0;
        int slowCount = 0;
        int unknownCount = 0;
        for (JSONObject n : nodes) {
            if (n != null && n.get("execRowCount") instanceof Number) {
                executedCount++;
                String speed = speedOf(n);
                if ("FAST".equals(speed)) {
                    fastCount++;
                } else if ("MEDIUM".equals(speed)) {
                    mediumCount++;
                } else if ("SLOW".equals(speed)) {
                    slowCount++;
                } else {
                    unknownCount++;
                }
            }
        }

        for (JSONObject n : nodes) {
            String name = n.getString("metricName").trim();
            double[] p = pos.get(name);
            if (p == null) {
                continue;
            }
            String typeRaw = n.getString("metricType");
            boolean derived = MetricRegistry.TYPE_DERIVED.equalsIgnoreCase(typeRaw == null ? "" : typeRaw.trim());
            boolean missing = flag(n, "missing");
            boolean target = flag(n, "target");
            String color = missing ? MISSING_COLOR : (derived ? DERIVED_COLOR : ATOMIC_COLOR);
            String stroke = target ? TARGET_COLOR : color;
            double sw = target ? 3.0 : 1.5;
            String dash = missing ? " stroke-dasharray=\"4,3\"" : "";
            String sub = missing ? "未登记引用" : (derived ? "派生" : "原子");
            if (target) {
                sub = sub + " · 目标";
            }
            int dims = strList(n.get("dimensions")).size();
            if (!missing && dims > 0) {
                sub = sub + " · 维度 " + dims;
            }
            sb.append("<g><rect x=\"").append(fmt(p[0])).append("\" y=\"").append(fmt(p[1]))
                    .append("\" width=\"").append(NODE_W).append("\" height=\"").append(NODE_H)
                    .append("\" rx=\"6\" ry=\"6\" fill=\"").append(BG_COLOR).append("\" stroke=\"").append(stroke)
                    .append("\" stroke-width=\"").append(fmt(sw)).append('"').append(dash).append("/>");
            sb.append("<rect x=\"").append(fmt(p[0] + 1.0)).append("\" y=\"").append(fmt(p[1] + 1.0))
                    .append("\" width=\"4\" height=\"").append(NODE_H - 2).append("\" fill=\"").append(color).append("\"/>");
            sb.append("<text x=\"").append(fmt(p[0] + 12.0)).append("\" y=\"").append(fmt(p[1] + 19.0))
                    .append("\" font-size=\"12\" font-weight=\"bold\" fill=\"").append(TEXT_COLOR).append("\">")
                    .append(xmlEscape(truncate(name, MAX_NAME_LEN))).append("</text>");
            sb.append("<text x=\"").append(fmt(p[0] + 12.0)).append("\" y=\"").append(fmt(p[1] + 36.0))
                    .append("\" font-size=\"10\" fill=\"").append(MUTED_COLOR).append("\">")
                    .append(xmlEscape(sub)).append("</text>");
            if (n.get("execRowCount") instanceof Number) {
                sb.append("<circle cx=\"").append(fmt(p[0] + NODE_W - 10.0)).append("\" cy=\"").append(fmt(p[1] + 10.0))
                        .append("\" r=\"4\" fill=\"").append(execDotColor(n)).append("\"><title>")
                        .append(xmlEscape(execTooltip(n))).append("</title></circle>");
            }
            sb.append("</g>");
        }

        double legendY = height - 14.0;
        double lx = LEFT;
        lx = legendItem(sb, lx, legendY, ATOMIC_COLOR, false, "原子指标");
        lx = legendItem(sb, lx, legendY, DERIVED_COLOR, false, "派生指标");
        lx = legendItem(sb, lx, legendY, MISSING_COLOR, true, "未登记引用");
        lx = legendItem(sb, lx, legendY, TARGET_COLOR, false, "目标指标");
        if (executedCount > 0) {
            lx = legendItem(sb, lx, legendY, EXEC_FAST_COLOR, false, "执行快 ≤1s");
            legendItem(sb, lx, legendY, EXEC_MEDIUM_COLOR, false, "中 ≤5s");
            legendItem(sb, lx, legendY, EXEC_SLOW_COLOR, false, "慢 >5s");
        }
        sb.append("</svg>");

        StringBuilder summary = new StringBuilder();
        summary.append("指标血缘图：节点 ").append(nodes.size()).append(" 个 · 依赖边 ").append(edgeCount)
                .append(" 条 · 层级 ").append(cols.size()).append(" 层");
        if (subGraph) {
            summary.append(" · 目标 ").append(metricName.trim());
        }
        if (cycleFree) {
            summary.append(" · 无环");
        } else {
            summary.append(" · 存在环");
            if (!cycle.isEmpty()) {
                summary.append("（").append(String.join(" → ", cycle)).append("）");
            }
        }

        JSONArray cycleArr = new JSONArray();
        cycleArr.addAll(cycle);

        JSONObject out = new JSONObject();
        out.put("svg", sb.toString());
        out.put("width", width);
        out.put("height", height);
        out.put("nodeCount", nodes.size());
        out.put("edgeCount", edgeCount);
        out.put("layerCount", cols.size());
        out.put("cycleFree", Boolean.valueOf(cycleFree));
        out.put("cycle", cycleArr);
        out.put("metricName", subGraph ? metricName.trim() : null);
        out.put("empty", Boolean.FALSE);
        out.put("executedCount", executedCount);
        JSONObject speedCounts = new JSONObject();
        speedCounts.put("FAST", Integer.valueOf(fastCount));
        speedCounts.put("MEDIUM", Integer.valueOf(mediumCount));
        speedCounts.put("SLOW", Integer.valueOf(slowCount));
        speedCounts.put("UNKNOWN", Integer.valueOf(unknownCount));
        out.put("speedCounts", speedCounts);
        out.put("summaryLine", summary.toString());
        return out;
    }

    /** Wave245：执行耗时档位（FAST/MEDIUM/SLOW；缺档或非标准值 → UNKNOWN） */
    private static String speedOf(JSONObject n) {
        String speed = n == null ? null : n.getString("execSpeed");
        if ("FAST".equals(speed) || "MEDIUM".equals(speed) || "SLOW".equals(speed)) {
            return speed;
        }
        return "UNKNOWN";
    }

    /** Wave245：执行圆点分档色（FAST/MEDIUM/SLOW——缺档回退 EXEC_COLOR） */
    private static String execDotColor(JSONObject n) {
        String speed = speedOf(n);
        if ("FAST".equals(speed)) {
            return EXEC_FAST_COLOR;
        }
        if ("MEDIUM".equals(speed)) {
            return EXEC_MEDIUM_COLOR;
        }
        if ("SLOW".equals(speed)) {
            return EXEC_SLOW_COLOR;
        }
        return EXEC_COLOR;
    }

    /** Wave245：档位展示标签（快 ≤1s / 中 ≤5s / 慢 >5s；UNKNOWN → 空串） */
    private static String execSpeedLabel(JSONObject n) {
        String speed = speedOf(n);
        if ("FAST".equals(speed)) {
            return "快 ≤1s";
        }
        if ("MEDIUM".equals(speed)) {
            return "中 ≤5s";
        }
        if ("SLOW".equals(speed)) {
            return "慢 >5s";
        }
        return "";
    }

    /** Wave244：执行标注悬浮提示（「最近执行：N 行 · Xms」；Wave245 追加「 · 档位」） */
    private static String execTooltip(JSONObject n) {
        StringBuilder sb = new StringBuilder("最近执行：");
        sb.append(n.get("execRowCount") instanceof Number ? ((Number) n.get("execRowCount")).intValue() : 0).append(" 行");
        Object dur = n.get("execDurationMs");
        if (dur instanceof Number) {
            sb.append(" · ").append(((Number) dur).intValue()).append("ms");
        }
        String label = execSpeedLabel(n);
        if (!label.isEmpty()) {
            sb.append(" · ").append(label);
        }
        return sb.toString();
    }

    /** 图例项（色块 + 标签）→ 返回下一项起始 x */
    private static double legendItem(StringBuilder sb, double x, double y, String color, boolean dashed, String label) {
        sb.append("<rect x=\"").append(fmt(x)).append("\" y=\"").append(fmt(y - 8.0))
                .append("\" width=\"10\" height=\"10\" fill=\"").append(dashed ? BG_COLOR : color)
                .append("\" stroke=\"").append(color).append("\" stroke-width=\"1.5\"")
                .append(dashed ? " stroke-dasharray=\"3,2\"" : "").append("/>");
        sb.append("<text x=\"").append(fmt(x + 14.0)).append("\" y=\"").append(fmt(y))
                .append("\" font-size=\"10\" fill=\"").append(MUTED_COLOR).append("\">")
                .append(xmlEscape(label)).append("</text>");
        return x + 14.0 + label.length() * 11.0 + 18.0;
    }

    /** 空数据占位 SVG */
    private static JSONObject placeholder(JSONObject lineage) {
        int w = MIN_WIDTH;
        int h = MIN_HEIGHT;
        String svg = "<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"" + w + "\" height=\"" + h
                + "\" viewBox=\"0 0 " + w + " " + h + "\" role=\"img\" aria-label=\"指标血缘图\">"
                + "<rect x=\"0\" y=\"0\" width=\"" + w + "\" height=\"" + h + "\" fill=\"" + BG_COLOR + "\"/>"
                + "<text x=\"" + (w / 2) + "\" y=\"" + (h / 2) + "\" text-anchor=\"middle\" font-size=\"14\" fill=\""
                + MUTED_COLOR + "\">尚无指标血缘数据</text></svg>";
        JSONObject out = new JSONObject();
        out.put("svg", svg);
        out.put("width", w);
        out.put("height", h);
        out.put("nodeCount", 0);
        out.put("edgeCount", 0);
        out.put("layerCount", 0);
        out.put("cycleFree", Boolean.TRUE);
        out.put("cycle", new JSONArray());
        out.put("metricName", lineage == null ? null : lineage.getString("metricName"));
        out.put("empty", Boolean.TRUE);
        out.put("executedCount", 0);
        JSONObject speedCounts = new JSONObject();
        speedCounts.put("FAST", Integer.valueOf(0));
        speedCounts.put("MEDIUM", Integer.valueOf(0));
        speedCounts.put("SLOW", Integer.valueOf(0));
        speedCounts.put("UNKNOWN", Integer.valueOf(0));
        out.put("speedCounts", speedCounts);
        out.put("summaryLine", "指标血缘图：暂无数据");
        return out;
    }
}
