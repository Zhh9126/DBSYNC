/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.biz.warehouse;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;

/**
 * Wave239：质量趋势 SVG 图表纯函数层（方向 D 深化——规则趋势可视化增强，对标 Great Expectations 趋势图 / dbt 质量看板）。
 *
 * <p>由既有趋势聚合产物（QualityTrendRegistry.buildRuleTrend / buildTrendSeries）直接生成可内嵌的 SVG 图表文本
 * （不依赖任何前端图表库——离线可用）：规则维度多折线图（每规则一条通过率折线 + 数据点按 PASS/FAIL 着色 +
 * 阈值虚线 + 右侧图例）与整体通过率趋势折线图；无数据时输出占位文本 SVG。规则码等文本统一 XML 转义
 * （防 XML 注入）。纯函数不碰 IO——落盘/取数由 QualityReportService 承担。</p>
 *
 * <ul>
 *   <li>xmlEscape——XML 文本转义（&amp; &lt; &gt; &quot; &#39;）</li>
 *   <li>plotX / plotY——绘图坐标映射（X 按时间轴索引均分 · 单点居中；Y 0~100% 映射且钳制越界）</li>
 *   <li>buildRuleTrendSvg——规则维度折线图（时间轴 = 各规则 points.runAt 并集升序）</li>
 *   <li>buildPassRateTrendSvg——整体通过率趋势折线图（数据点按 allPass 着色）</li>
 * </ul>
 *
 * @author DBDataSync
 * @version 2.3.0
 * @date 2027-01-02
 */
public final class QualityTrendChartRegistry {

    private QualityTrendChartRegistry() {
    }

    /** 画布宽（px） */
    public static final int WIDTH = 860;
    /** 画布高（px） */
    public static final int HEIGHT = 320;
    /** 绘图区左边界 */
    public static final double LEFT = 56.0;
    /** 绘图区上边界 */
    public static final double TOP = 28.0;
    /** 绘图区宽（右侧留图例区） */
    public static final double PLOT_WIDTH = 560.0;
    /** 绘图区高 */
    public static final double PLOT_HEIGHT = 252.0;
    /** 数据点半径 */
    public static final double DOT_RADIUS = 3.0;

    /** 通过率折线缺省色 */
    public static final String LINE_COLOR = "#2563eb";
    /** 失败数据点色 */
    public static final String FAIL_COLOR = "#dc2626";
    /** 阈值虚线色 */
    public static final String THRESHOLD_COLOR = "#b91c1c";
    /** 网格线色 */
    public static final String GRID_COLOR = "#e5e7eb";
    /** 坐标轴色 */
    public static final String AXIS_COLOR = "#9ca3af";
    /** 次要文本色 */
    public static final String MUTED_COLOR = "#6b7280";
    /** 主要文本色 */
    public static final String TEXT_COLOR = "#24292f";

    /** 多规则折线色板（按规则顺序取模） */
    public static final List<String> PALETTE = Collections.unmodifiableList(
            Arrays.asList("#2563eb", "#16a34a", "#d97706", "#7c3aed", "#0891b2", "#db2777", "#4b5563", "#65a30d"));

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
     * X 坐标映射（纯函数，可单测）：索引按时间轴均分到绘图区；count 小于等于 1 → 单点居中；
     * 索引越界钳制到 [0, count-1]。
     */
    public static double plotX(int index, int count, double left, double plotWidth) {
        if (count <= 1) {
            return left + plotWidth / 2.0;
        }
        int idx = index < 0 ? 0 : Math.min(index, count - 1);
        return left + plotWidth * idx / (count - 1);
    }

    /**
     * Y 坐标映射（纯函数，可单测）：通过率 0~100% → 绘图区（100% 在顶 · 0% 在底）；越界钳制 0~100。
     */
    public static double plotY(double passRate, double top, double plotHeight) {
        double r = passRate < 0.0 ? 0.0 : Math.min(passRate, 100.0);
        return top + plotHeight * (1.0 - r / 100.0);
    }

    /**
     * 规则维度通过率趋势折线图（纯函数，可单测）：入参为 QualityTrendRegistry.buildRuleTrend 输出；
     * 时间轴 = 各规则 points.runAt 并集升序；每规则一条折线（≥2 点）+ 数据点（FAIL 红 · PASS 按色板）；
     * 阈值虚线（threshold 为 null 或越界 [0,100] 不画）；右侧图例（规则码 · 通过率）。
     *
     * <p>输出：{svg, width, height, threshold, seriesCount, pointCount, tickCount, ruleCodes, empty, summaryLine}。</p>
     */
    public static JSONObject buildRuleTrendSvg(JSONObject ruleTrend, Double threshold) {
        List<JSONObject> ruleList = new ArrayList<JSONObject>();
        JSONArray rules = ruleTrend == null ? null : ruleTrend.getJSONArray("rules");
        if (rules != null) {
            for (int i = 0; i < rules.size(); i++) {
                JSONObject r = rules.getJSONObject(i);
                if (r != null) {
                    ruleList.add(r);
                }
            }
        }
        TreeSet<Long> axisSet = new TreeSet<Long>();
        int dataPoints = 0;
        JSONArray codes = new JSONArray();
        for (JSONObject r : ruleList) {
            codes.add(safe(r.getString("ruleCode")));
            JSONArray pts = r.getJSONArray("points");
            if (pts == null) {
                continue;
            }
            for (int i = 0; i < pts.size(); i++) {
                JSONObject p = pts.getJSONObject(i);
                if (p == null) {
                    continue;
                }
                axisSet.add(Long.valueOf(p.getLongValue("runAt")));
                dataPoints++;
            }
        }
        JSONObject out = new JSONObject();
        out.put("width", Integer.valueOf(WIDTH));
        out.put("height", Integer.valueOf(HEIGHT));
        out.put("threshold", threshold);
        out.put("seriesCount", Integer.valueOf(ruleList.size()));
        out.put("pointCount", Integer.valueOf(dataPoints));
        out.put("tickCount", Integer.valueOf(axisSet.size()));
        out.put("ruleCodes", codes);
        if (ruleList.isEmpty() || axisSet.isEmpty()) {
            out.put("empty", Boolean.TRUE);
            out.put("svg", placeholderSvg("尚无规则趋势数据（请先运行质量检查并积累报告）"));
            out.put("summaryLine", "规则趋势图：尚无数据");
            return out;
        }
        List<Long> axis = new ArrayList<Long>(axisSet);
        Map<Long, Integer> axisIndex = new LinkedHashMap<Long, Integer>();
        for (int i = 0; i < axis.size(); i++) {
            axisIndex.put(axis.get(i), Integer.valueOf(i));
        }
        int win = ruleTrend.getIntValue("window");
        if (win <= 0) {
            win = axis.size();
        }
        StringBuilder sb = new StringBuilder();
        openSvg(sb);
        appendFrame(sb);
        appendTitle(sb, "质量规则通过率趋势（近 " + win + " 轮 · 规则 " + ruleList.size()
                + " 个 · 时间轴 " + axis.size() + " 轮）");
        appendGrid(sb);
        appendXAxisTicks(sb, axis);
        appendThresholdLine(sb, threshold);
        for (int i = 0; i < ruleList.size(); i++) {
            appendRuleSeries(sb, ruleList.get(i), colorOf(i), axisIndex, axis.size());
        }
        appendLegend(sb, ruleList);
        sb.append("</svg>");
        out.put("empty", Boolean.FALSE);
        out.put("svg", sb.toString());
        out.put("summaryLine", "规则趋势图：规则 " + ruleList.size() + " 个 · 数据点 " + dataPoints
                + " · 时间轴 " + axis.size() + " 轮" + thresholdPart(threshold));
        return out;
    }

    /**
     * 整体通过率趋势折线图（纯函数，可单测）：入参为 QualityTrendRegistry.buildTrendSeries 输出
     * （points 旧 → 新 · 每点 passRate/allPass/runAt）；数据点按 allPass 着色（PASS 蓝 · FAIL 红）；
     * 阈值虚线；X 轴首/中/末时间标签。
     *
     * <p>输出：{svg, width, height, threshold, pointCount, latestPassRate, averagePassRate, minPassRate,
     * maxPassRate, direction, empty, summaryLine}。</p>
     */
    public static JSONObject buildPassRateTrendSvg(JSONObject analysis, Double threshold) {
        List<JSONObject> pts = new ArrayList<JSONObject>();
        JSONArray arr = analysis == null ? null : analysis.getJSONArray("points");
        if (arr != null) {
            for (int i = 0; i < arr.size(); i++) {
                JSONObject p = arr.getJSONObject(i);
                if (p != null) {
                    pts.add(p);
                }
            }
        }
        JSONObject out = new JSONObject();
        out.put("width", Integer.valueOf(WIDTH));
        out.put("height", Integer.valueOf(HEIGHT));
        out.put("threshold", threshold);
        out.put("pointCount", Integer.valueOf(pts.size()));
        if (pts.isEmpty()) {
            out.put("empty", Boolean.TRUE);
            out.put("svg", placeholderSvg("尚无通过率趋势数据（请先运行质量检查）"));
            out.put("summaryLine", "通过率趋势图：尚无数据");
            return out;
        }
        List<Long> axis = new ArrayList<Long>();
        for (JSONObject p : pts) {
            axis.add(Long.valueOf(p.getLongValue("runAt")));
        }
        StringBuilder sb = new StringBuilder();
        openSvg(sb);
        appendFrame(sb);
        double avg = analysis.getDoubleValue("averagePassRate");
        double latest = analysis.getDoubleValue("latestPassRate");
        String direction = safe(analysis.getString("direction"));
        appendTitle(sb, "整体通过率趋势（近 " + pts.size() + " 轮 · 平均 " + f1(avg) + "% · 最近 "
                + f1(latest) + "% · 方向 " + (direction.isEmpty() ? "NONE" : direction) + "）");
        appendGrid(sb);
        appendXAxisTicks(sb, axis);
        appendThresholdLine(sb, threshold);
        StringBuilder poly = new StringBuilder();
        for (int i = 0; i < pts.size(); i++) {
            double x = plotX(i, pts.size(), LEFT, PLOT_WIDTH);
            double y = plotY(pts.get(i).getDoubleValue("passRate"), TOP, PLOT_HEIGHT);
            if (poly.length() > 0) {
                poly.append(' ');
            }
            poly.append(f1(x)).append(',').append(f1(y));
        }
        if (pts.size() >= 2) {
            sb.append("<polyline fill=\"none\" stroke=\"").append(LINE_COLOR)
                    .append("\" stroke-width=\"2\" points=\"").append(poly).append("\"/>");
        }
        for (int i = 0; i < pts.size(); i++) {
            JSONObject p = pts.get(i);
            double x = plotX(i, pts.size(), LEFT, PLOT_WIDTH);
            double y = plotY(p.getDoubleValue("passRate"), TOP, PLOT_HEIGHT);
            boolean allPass = p.getBooleanValue("allPass");
            sb.append("<circle cx=\"").append(f1(x)).append("\" cy=\"").append(f1(y)).append("\" r=\"")
                    .append(f1(DOT_RADIUS)).append("\" fill=\"").append(allPass ? LINE_COLOR : FAIL_COLOR)
                    .append("\"><title>").append(xmlEscape(f1(p.getDoubleValue("passRate")) + "% "
                            + (allPass ? "PASS" : "FAIL"))).append("</title></circle>");
        }
        sb.append("</svg>");
        out.put("empty", Boolean.FALSE);
        out.put("svg", sb.toString());
        out.put("latestPassRate", Double.valueOf(round1(latest)));
        out.put("averagePassRate", Double.valueOf(round1(avg)));
        out.put("minPassRate", Double.valueOf(round1(analysis.getDoubleValue("minPassRate"))));
        out.put("maxPassRate", Double.valueOf(round1(analysis.getDoubleValue("maxPassRate"))));
        out.put("direction", direction.isEmpty() ? "NONE" : direction);
        out.put("summaryLine", "通过率趋势图：" + pts.size() + " 轮 · 最近 " + f1(latest) + "% · 平均 " + f1(avg)
                + "% · 方向 " + (direction.isEmpty() ? "NONE" : direction) + thresholdPart(threshold));
        return out;
    }

    /** 坐标/数值格式化（1 位小数；NaN/Infinity 归零——防 SVG 出现 NaN） */
    public static String f1(double v) {
        double d = Double.isNaN(v) || Double.isInfinite(v) ? 0.0 : v;
        return String.format(Locale.ROOT, "%.1f", d);
    }

    // ---------------------------------------------------------------- SVG 拼装私有

    private static void openSvg(StringBuilder sb) {
        sb.append("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"").append(WIDTH)
                .append("\" height=\"").append(HEIGHT).append("\" viewBox=\"0 0 ").append(WIDTH)
                .append(" ").append(HEIGHT).append("\" font-family=\"sans-serif\" font-size=\"11\" role=\"img\">");
    }

    private static void appendFrame(StringBuilder sb) {
        sb.append("<rect x=\"0\" y=\"0\" width=\"").append(WIDTH).append("\" height=\"").append(HEIGHT)
                .append("\" fill=\"#ffffff\" stroke=\"#d0d7de\"/>");
    }

    private static void appendTitle(StringBuilder sb, String title) {
        appendText(sb, 12.0, 18.0, null, TEXT_COLOR, 13, title, true);
    }

    private static void appendGrid(StringBuilder sb) {
        for (int rate = 0; rate <= 100; rate += 25) {
            double y = plotY(rate, TOP, PLOT_HEIGHT);
            appendLine(sb, LEFT, y, LEFT + PLOT_WIDTH, y, GRID_COLOR, "");
            appendText(sb, LEFT - 8.0, y + 4.0, "end", MUTED_COLOR, 10, rate + "%", false);
        }
        appendLine(sb, LEFT, TOP, LEFT, TOP + PLOT_HEIGHT, AXIS_COLOR, "");
        appendLine(sb, LEFT, TOP + PLOT_HEIGHT, LEFT + PLOT_WIDTH, TOP + PLOT_HEIGHT, AXIS_COLOR, "");
    }

    private static void appendXAxisTicks(StringBuilder sb, List<Long> axis) {
        int count = axis.size();
        if (count <= 0) {
            return;
        }
        List<Integer> ticks = new ArrayList<Integer>();
        ticks.add(Integer.valueOf(0));
        int mid = count / 2;
        if (mid > 0 && mid < count - 1) {
            ticks.add(Integer.valueOf(mid));
        }
        if (count - 1 > 0) {
            ticks.add(Integer.valueOf(count - 1));
        }
        double baseY = TOP + PLOT_HEIGHT;
        for (Integer idx : ticks) {
            double x = plotX(idx.intValue(), count, LEFT, PLOT_WIDTH);
            appendLine(sb, x, baseY, x, baseY + 4.0, AXIS_COLOR, "");
            appendText(sb, x, baseY + 18.0, "middle", MUTED_COLOR, 10,
                    formatTick(axis.get(idx.intValue()).longValue()), false);
        }
    }

    private static void appendThresholdLine(StringBuilder sb, Double threshold) {
        if (threshold == null || threshold.doubleValue() < 0.0 || threshold.doubleValue() > 100.0) {
            return;
        }
        double y = plotY(threshold.doubleValue(), TOP, PLOT_HEIGHT);
        appendLine(sb, LEFT, y, LEFT + PLOT_WIDTH, y, THRESHOLD_COLOR, " stroke-dasharray=\"4 3\"");
        appendText(sb, LEFT + PLOT_WIDTH - 4.0, y - 4.0, "end", THRESHOLD_COLOR, 10,
                "阈值 " + f1(threshold.doubleValue()) + "%", false);
    }

    private static void appendRuleSeries(StringBuilder sb, JSONObject rule, String color,
                                         Map<Long, Integer> axisIndex, int tickCount) {
        JSONArray pts = rule.getJSONArray("points");
        if (pts == null || pts.isEmpty()) {
            return;
        }
        String code = safe(rule.getString("ruleCode"));
        StringBuilder poly = new StringBuilder();
        int drawn = 0;
        for (int pass = 0; pass < 2; pass++) {
            for (int i = 0; i < pts.size(); i++) {
                JSONObject p = pts.getJSONObject(i);
                if (p == null) {
                    continue;
                }
                Integer idx = axisIndex.get(Long.valueOf(p.getLongValue("runAt")));
                if (idx == null) {
                    continue;
                }
                double x = plotX(idx.intValue(), tickCount, LEFT, PLOT_WIDTH);
                double y = plotY(p.getDoubleValue("passRate"), TOP, PLOT_HEIGHT);
                if (pass == 0) {
                    if (poly.length() > 0) {
                        poly.append(' ');
                    }
                    poly.append(f1(x)).append(',').append(f1(y));
                    drawn++;
                } else {
                    boolean fail = p.getIntValue("failCount") > 0
                            || "FAIL".equalsIgnoreCase(safe(p.getString("conclusion")));
                    sb.append("<circle cx=\"").append(f1(x)).append("\" cy=\"").append(f1(y)).append("\" r=\"")
                            .append(f1(DOT_RADIUS)).append("\" fill=\"").append(fail ? FAIL_COLOR : color)
                            .append("\"><title>").append(xmlEscape(code + " " + f1(p.getDoubleValue("passRate"))
                                    + "% " + (fail ? "FAIL" : "PASS"))).append("</title></circle>");
                }
            }
        }
        if (drawn >= 2) {
            sb.append("<polyline fill=\"none\" stroke=\"").append(color)
                    .append("\" stroke-width=\"2\" points=\"").append(poly).append("\"/>");
        }
    }

    private static void appendLegend(StringBuilder sb, List<JSONObject> ruleList) {
        double x0 = LEFT + PLOT_WIDTH + 16.0;
        double y0 = TOP + 6.0;
        for (int i = 0; i < ruleList.size(); i++) {
            JSONObject r = ruleList.get(i);
            double y = y0 + i * 22.0;
            sb.append("<rect x=\"").append(f1(x0)).append("\" y=\"").append(f1(y))
                    .append("\" width=\"10\" height=\"10\" fill=\"").append(colorOf(i)).append("\"/>");
            String label = truncate(safe(r.getString("ruleCode")), 20) + " · 通过率 "
                    + f1(r.getDoubleValue("passRate")) + "%";
            appendText(sb, x0 + 16.0, y + 9.0, null, TEXT_COLOR, 11, label, false);
        }
    }

    private static void appendLine(StringBuilder sb, double x1, double y1, double x2, double y2,
                                   String stroke, String extra) {
        sb.append("<line x1=\"").append(f1(x1)).append("\" y1=\"").append(f1(y1)).append("\" x2=\"")
                .append(f1(x2)).append("\" y2=\"").append(f1(y2)).append("\" stroke=\"").append(stroke)
                .append("\"").append(extra == null ? "" : extra).append("/>");
    }

    private static void appendText(StringBuilder sb, double x, double y, String anchor, String fill,
                                   int fontSize, String text, boolean bold) {
        sb.append("<text x=\"").append(f1(x)).append("\" y=\"").append(f1(y)).append("\"");
        if (anchor != null && !anchor.isEmpty()) {
            sb.append(" text-anchor=\"").append(anchor).append("\"");
        }
        if (fill != null && !fill.isEmpty()) {
            sb.append(" fill=\"").append(fill).append("\"");
        }
        if (fontSize > 0) {
            sb.append(" font-size=\"").append(fontSize).append("\"");
        }
        if (bold) {
            sb.append(" font-weight=\"bold\"");
        }
        sb.append(">").append(xmlEscape(text)).append("</text>");
    }

    /** 占位 SVG（无数据）：画布同宽同高 + 居中提示文本 */
    private static String placeholderSvg(String text) {
        StringBuilder sb = new StringBuilder();
        openSvg(sb);
        appendFrame(sb);
        appendText(sb, WIDTH / 2.0, HEIGHT / 2.0, "middle", MUTED_COLOR, 13, text, false);
        sb.append("</svg>");
        return sb.toString();
    }

    private static String formatTick(long ms) {
        if (ms <= 0L) {
            return "";
        }
        return new SimpleDateFormat("MM-dd HH:mm", Locale.ROOT).format(new Date(ms));
    }

    private static String colorOf(int index) {
        return PALETTE.get(Math.abs(index) % PALETTE.size());
    }

    private static String thresholdPart(Double threshold) {
        if (threshold == null || threshold.doubleValue() < 0.0 || threshold.doubleValue() > 100.0) {
            return "";
        }
        return " · 阈值 " + f1(threshold.doubleValue()) + "%";
    }

    private static String truncate(String raw, int max) {
        String s = raw == null ? "" : raw;
        if (s.length() <= max) {
            return s;
        }
        return s.substring(0, Math.max(1, max - 1)) + "…";
    }

    private static double round1(double v) {
        if (Double.isNaN(v) || Double.isInfinite(v)) {
            return 0.0;
        }
        return Math.round(v * 10.0) / 10.0;
    }

    private static String safe(String raw) {
        return raw == null ? "" : raw.trim();
    }
}
