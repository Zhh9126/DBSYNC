/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.biz.warehouse;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * Wave247：指标查询历史明细下钻纯函数层（方向 E 深化——单指标查询历史明细 + 耗时趋势折线 SVG）。
 *
 * <p>由指标查询历史（warehouse-metric-queries.json 的 runs）按指标名筛选（忽略大小写 / 前后空白；
 * 空名称 → 全部指标），输出：全量匹配统计（执行次数 / 总耗时 / 平均 / 最大 / 最小 / 快中慢三档次数 / tier）
 * + 明细清单（新 → 旧，取前 limit 条，默认 20 · 上限 50）+ 耗时趋势折线 SVG
 * （按 executedAt 升序从左到右 · 数据点按每点耗时分档着色——与 Wave245/246 一致：
 * 快 ≤1s 绿 #059669 · 中 ≤5s 黄 #ca8a04 · 慢 >5s 红 #b91c1c · 平均耗时虚线 · 无数据占位）。
 * 纯函数不碰 IO——取数由 MetricHistoryDrillService 承担。</p>
 *
 * <ul>
 *   <li>matchRuns——按指标名筛选（忽略大小写 · 空名称 → 全量）</li>
 *   <li>chronological / newestFirst——时间升序（趋势图） / 时间降序（明细清单）稳定排序</li>
 *   <li>parseLimit / normalizeLimit——明细条数归一（默认 20 · 上限 50）</li>
 *   <li>speedOf / tierColor——单次耗时分档（≤1000 FAST · ≤5000 MEDIUM · >5000 SLOW · 负数 UNKNOWN）</li>
 *   <li>drill——筛选 + 统计 + 明细 + 趋势折线 SVG + 摘要行</li>
 *   <li>summaryOf——摘要行（无数据占位按指标名区分 / 有数据：指标 · 次数 · 平均 · 最大 · 慢次数）</li>
 * </ul>
 *
 * @author DBDataSync
 * @version 2.7.0
 * @date 2027-01-02
 */
public final class MetricHistoryDrillRegistry {

    private MetricHistoryDrillRegistry() {
    }

    /** 默认明细条数 */
    public static final int DEFAULT_LIMIT = 20;
    /** 明细条数上限 */
    public static final int MAX_LIMIT = 50;
    /** 快耗时阈值（≤1s） */
    public static final int FAST_MS = 1000;
    /** 慢耗时阈值（>5s） */
    public static final int SLOW_MS = 5000;

    /** 分档色（与 Wave245/246 一致） */
    public static final String FAST_COLOR = MetricHotspotRegistry.FAST_COLOR;
    /** 中档色 */
    public static final String MEDIUM_COLOR = MetricHotspotRegistry.MEDIUM_COLOR;
    /** 慢档色 */
    public static final String SLOW_COLOR = MetricHotspotRegistry.SLOW_COLOR;
    /** 未知档位回退色 */
    public static final String UNKNOWN_COLOR = MetricHotspotRegistry.UNKNOWN_COLOR;

    /** 折线色 */
    public static final String LINE_COLOR = MetricLineageSvgRegistry.EDGE_COLOR;
    /** 平均耗时虚线色 */
    public static final String AVG_COLOR = "#94a3b8";
    /** 网格线色 */
    public static final String GRID_COLOR = "#e5e7eb";
    /** 画布底色 */
    public static final String BG_COLOR = MetricLineageSvgRegistry.BG_COLOR;
    /** 主要文本色 */
    public static final String TEXT_COLOR = MetricLineageSvgRegistry.TEXT_COLOR;
    /** 次要文本色 */
    public static final String MUTED_COLOR = MetricLineageSvgRegistry.MUTED_COLOR;

    /** 画布宽 */
    public static final int WIDTH = 660;
    /** 画布高 */
    public static final int HEIGHT = 240;
    /** 左边距 */
    public static final int LEFT = 24;
    /** 标题 Y */
    public static final int TITLE_Y = 26;
    /** 绘图区左 */
    public static final int PLOT_LEFT = 64;
    /** 绘图区右 */
    public static final int PLOT_RIGHT = WIDTH - 24;
    /** 绘图区上 */
    public static final int PLOT_TOP = 52;
    /** 绘图区下 */
    public static final int PLOT_BOTTOM = 168;
    /** 图例 Y */
    public static final int LEGEND_Y = 204;
    /** 指标名最大展示长度 */
    public static final int MAX_NAME_LEN = 16;

    /**
     * 按指标名筛选查询历史（纯函数，可单测）：忽略大小写 / 前后空白；名称为空 → 全部；
     * 返回新列表（含原记录引用）不改入参。
     */
    public static List<JSONObject> matchRuns(List<JSONObject> runs, String metricName) {
        List<JSONObject> out = new ArrayList<JSONObject>();
        if (runs == null) {
            return out;
        }
        String filter = trim(metricName);
        for (JSONObject r : runs) {
            if (r == null) {
                continue;
            }
            if (filter != null) {
                String name = trim(r.getString("metricName"));
                if (name == null || !filter.equalsIgnoreCase(name)) {
                    continue;
                }
            }
            out.add(r);
        }
        return out;
    }

    /** 时间升序（纯函数，可单测）：按 executedAt 升序（稳定排序 · 缺字段按 0）——趋势图从左到右 */
    public static List<JSONObject> chronological(List<JSONObject> matched) {
        List<JSONObject> out = copyNonNull(matched);
        Collections.sort(out, new Comparator<JSONObject>() {
            @Override
            public int compare(JSONObject a, JSONObject b) {
                return Long.compare(longOf(a.get("executedAt")), longOf(b.get("executedAt")));
            }
        });
        return out;
    }

    /** 时间降序（纯函数，可单测）：按 executedAt 降序（稳定排序 · 缺字段按 0）——明细清单最新在前 */
    public static List<JSONObject> newestFirst(List<JSONObject> matched) {
        List<JSONObject> out = copyNonNull(matched);
        Collections.sort(out, new Comparator<JSONObject>() {
            @Override
            public int compare(JSONObject a, JSONObject b) {
                return Long.compare(longOf(b.get("executedAt")), longOf(a.get("executedAt")));
            }
        });
        return out;
    }

    /** 明细条数归一（纯函数，可单测）：非法 / ≤0 → 默认 20；>50 → 50 */
    public static int normalizeLimit(int requested) {
        if (requested <= 0) {
            return DEFAULT_LIMIT;
        }
        return Math.min(requested, MAX_LIMIT);
    }

    /** 明细条数解析（纯函数，可单测）：空 / 非数字 / ≤0 → 默认 20；>50 → 50 */
    public static int parseLimit(String raw) {
        String t = trim(raw);
        if (t == null) {
            return DEFAULT_LIMIT;
        }
        try {
            return normalizeLimit(Integer.parseInt(t));
        } catch (NumberFormatException ignore) {
            return DEFAULT_LIMIT;
        }
    }

    /** 单次耗时分档（纯函数，可单测）：≤1000 FAST · ≤5000 MEDIUM · >5000 SLOW · 负数 UNKNOWN */
    public static String speedOf(int durationMs) {
        if (durationMs < 0) {
            return "UNKNOWN";
        }
        if (durationMs <= FAST_MS) {
            return "FAST";
        }
        if (durationMs <= SLOW_MS) {
            return "MEDIUM";
        }
        return "SLOW";
    }

    /** 档位色（纯函数）：FAST / MEDIUM / SLOW / 其他回退 UNKNOWN_COLOR */
    static String tierColor(String tier) {
        if ("FAST".equals(tier)) {
            return FAST_COLOR;
        }
        if ("MEDIUM".equals(tier)) {
            return MEDIUM_COLOR;
        }
        if ("SLOW".equals(tier)) {
            return SLOW_COLOR;
        }
        return UNKNOWN_COLOR;
    }

    /** 档位标签（纯函数）：FAST → 快 ≤1s · MEDIUM → 中 ≤5s · SLOW → 慢 >5s · 其他 → 未知 */
    static String speedLabel(String tier) {
        if ("FAST".equals(tier)) {
            return "快 ≤1s";
        }
        if ("MEDIUM".equals(tier)) {
            return "中 ≤5s";
        }
        if ("SLOW".equals(tier)) {
            return "慢 >5s";
        }
        return "未知";
    }

    /**
     * 指标查询历史明细下钻（纯函数，可单测）：筛选 → 统计 → 明细清单（新 → 旧 · 前 limit 条）→
     * 耗时趋势折线 SVG → 摘要行。
     *
     * <p>统计基于全部匹配记录（非 limit 截断）。明细项：{seq, metricName, runId, executedAt,
     * durationMs, rowCount, truncated, limit, connectorId, tier}。</p>
     *
     * @param runs       查询历史（原序）
     * @param metricName 指标名（可空 → 全部指标）
     * @param limit      明细条数（归一后默认 20 · 上限 50）
     * @return {metricName, limit, runCount, totalDurationMs, avgDurationMs, maxDurationMs,
     *          minDurationMs, fastCount, mediumCount, slowCount, tier, items, empty,
     *          svg, width, height, points, summaryLine}
     */
    public static JSONObject drill(List<JSONObject> runs, String metricName, int limit) {
        int lim = normalizeLimit(limit);
        String filter = trim(metricName);
        List<JSONObject> matched = matchRuns(runs, filter);
        int runCount = 0;
        long totalDurationMs = 0L;
        int max = 0;
        int min = Integer.MAX_VALUE;
        int fast = 0;
        int medium = 0;
        int slow = 0;
        for (JSONObject r : matched) {
            int dur = intOf(r.get("durationMs"));
            if (dur < 0) {
                dur = 0;
            }
            runCount++;
            totalDurationMs += dur;
            if (dur > max) {
                max = dur;
            }
            if (dur < min) {
                min = dur;
            }
            String t = speedOf(dur);
            if ("FAST".equals(t)) {
                fast++;
            } else if ("MEDIUM".equals(t)) {
                medium++;
            } else if ("SLOW".equals(t)) {
                slow++;
            }
        }
        int avg = runCount <= 0 ? 0 : (int) Math.round((double) totalDurationMs / runCount);
        if (min == Integer.MAX_VALUE) {
            min = 0;
        }
        String tier = runCount <= 0 ? "UNKNOWN" : speedOf(avg);
        List<JSONObject> desc = newestFirst(matched);
        JSONArray items = new JSONArray();
        for (int i = 0; i < desc.size() && i < lim; i++) {
            JSONObject r = desc.get(i);
            JSONObject item = new JSONObject();
            item.put("seq", Integer.valueOf(i + 1));
            item.put("metricName", r.getString("metricName"));
            item.put("runId", r.getString("runId"));
            item.put("executedAt", Long.valueOf(longOf(r.get("executedAt"))));
            item.put("durationMs", Integer.valueOf(Math.max(0, intOf(r.get("durationMs")))));
            item.put("rowCount", Integer.valueOf(intOf(r.get("rowCount"))));
            item.put("truncated", Boolean.valueOf(flag(r.get("truncated"))));
            item.put("limit", Integer.valueOf(intOf(r.get("limit"))));
            item.put("connectorId", r.getString("connectorId"));
            item.put("tier", speedOf(Math.max(0, intOf(r.get("durationMs")))));
            items.add(item);
        }
        List<JSONObject> series = chronological(matched);
        JSONObject svgOut = buildSvg(series, filter, runCount, avg, max);
        JSONObject out = new JSONObject();
        out.put("metricName", filter);
        out.put("limit", Integer.valueOf(lim));
        out.put("runCount", Integer.valueOf(runCount));
        out.put("totalDurationMs", Long.valueOf(totalDurationMs));
        out.put("avgDurationMs", Integer.valueOf(avg));
        out.put("maxDurationMs", Integer.valueOf(max));
        out.put("minDurationMs", Integer.valueOf(min));
        out.put("fastCount", Integer.valueOf(fast));
        out.put("mediumCount", Integer.valueOf(medium));
        out.put("slowCount", Integer.valueOf(slow));
        out.put("tier", tier);
        out.put("items", items);
        out.put("empty", Boolean.valueOf(runCount == 0));
        out.put("svg", svgOut.getString("svg"));
        out.put("width", svgOut.get("width"));
        out.put("height", svgOut.get("height"));
        out.put("points", svgOut.get("points"));
        out.put("summaryLine", summaryOf(filter, runCount, avg, max, slow));
        return out;
    }

    /**
     * 摘要行（纯函数，可单测）：无数据按指标名区分（空 → 「查询明细下钻：暂无指标查询历史」；
     * 有名称 → 「查询明细下钻：指标「X」暂无查询历史」）；有数据 →
     * 「查询明细下钻：指标 X · 执行 N 次 · 平均 Ams · 最大 Mms · 慢 >5s K 次」（名称空 → 「全部指标」）。
     */
    public static String summaryOf(String metricName, int runCount, int avgDurationMs, int maxDurationMs, int slowCount) {
        String name = trim(metricName);
        if (runCount <= 0) {
            if (name == null) {
                return "查询明细下钻：暂无指标查询历史";
            }
            return "查询明细下钻：指标「" + name + "」暂无查询历史";
        }
        String prefix = name == null ? "全部指标" : name;
        return "查询明细下钻：指标 " + prefix + " · 执行 " + runCount + " 次 · 平均 " + avgDurationMs
                + "ms · 最大 " + maxDurationMs + "ms · 慢 >5s " + slowCount + " 次";
    }

    /** 趋势折线 SVG（纯函数）：series 为空 → 占位 SVG；否则时间升序折线 + 分档着色数据点 + 平均虚线 + 图例 */
    static JSONObject buildSvg(List<JSONObject> series, String metricName, int runCount, int avgMs, int maxMs) {
        JSONObject out = new JSONObject();
        int n = series == null ? 0 : series.size();
        String name = trim(metricName);
        if (n <= 0) {
            StringBuilder sb = new StringBuilder();
            sb.append("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"").append(WIDTH).append("\" height=\"").append(HEIGHT)
                    .append("\" viewBox=\"0 0 ").append(WIDTH).append(' ').append(HEIGHT).append("\">");
            sb.append("<rect width=\"100%\" height=\"100%\" fill=\"").append(BG_COLOR).append("\"/>");
            String title = name == null ? "指标查询明细趋势" : "指标查询明细趋势：" + truncateName(name);
            sb.append("<text x=\"").append(LEFT).append("\" y=\"").append(TITLE_Y)
                    .append("\" font-size=\"14\" font-weight=\"bold\" fill=\"").append(TEXT_COLOR).append("\">")
                    .append(MetricLineageSvgRegistry.xmlEscape(title)).append("</text>");
            String emptyText = name == null
                    ? "暂无指标查询历史（执行指标查询后生成明细趋势）"
                    : "指标「" + name + "」暂无查询历史（执行该指标查询后生成明细趋势）";
            sb.append("<text x=\"").append(LEFT).append("\" y=\"118\" font-size=\"13\" fill=\"").append(MUTED_COLOR).append("\">")
                    .append(MetricLineageSvgRegistry.xmlEscape(emptyText)).append("</text>");
            sb.append("</svg>");
            out.put("svg", sb.toString());
            out.put("width", Integer.valueOf(WIDTH));
            out.put("height", Integer.valueOf(HEIGHT));
            out.put("points", Integer.valueOf(0));
            return out;
        }
        int scale = maxMs <= 0 ? 1 : maxMs;
        StringBuilder sb = new StringBuilder();
        sb.append("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"").append(WIDTH).append("\" height=\"").append(HEIGHT)
                .append("\" viewBox=\"0 0 ").append(WIDTH).append(' ').append(HEIGHT).append("\">");
        sb.append("<rect width=\"100%\" height=\"100%\" fill=\"").append(BG_COLOR).append("\"/>");
        String who = name == null ? "全部指标" : truncateName(name);
        String title = "指标查询明细趋势（" + who + " · 执行 " + runCount + " 次 · 平均 " + avgMs + "ms · 最大 " + maxMs + "ms）";
        sb.append("<text x=\"").append(LEFT).append("\" y=\"").append(TITLE_Y)
                .append("\" font-size=\"14\" font-weight=\"bold\" fill=\"").append(TEXT_COLOR).append("\">")
                .append(MetricLineageSvgRegistry.xmlEscape(title)).append("</text>");
        // 网格线：0 / 50% / 100%
        int mid = scale / 2;
        appendGrid(sb, PLOT_BOTTOM, 0);
        appendGrid(sb, yOf(mid, scale), mid);
        appendGrid(sb, PLOT_TOP, scale);
        sb.append("<text x=\"").append(PLOT_LEFT - 6).append("\" y=\"").append(PLOT_TOP - 6)
                .append("\" font-size=\"10\" fill=\"").append(MUTED_COLOR).append("\" text-anchor=\"end\">ms</text>");
        // 平均耗时虚线
        double avgY = yOf(Math.max(0, avgMs), scale);
        sb.append("<line x1=\"").append(PLOT_LEFT).append("\" y1=\"").append(MetricLineageSvgRegistry.fmt(avgY))
                .append("\" x2=\"").append(PLOT_RIGHT).append("\" y2=\"").append(MetricLineageSvgRegistry.fmt(avgY))
                .append("\" stroke=\"").append(AVG_COLOR).append("\" stroke-width=\"1\" stroke-dasharray=\"4 3\"/>");
        // 折线
        if (n >= 2) {
            sb.append("<polyline fill=\"none\" stroke=\"").append(LINE_COLOR).append("\" stroke-width=\"2\" points=\"");
            for (int i = 0; i < n; i++) {
                JSONObject r = series.get(i);
                int dur = Math.max(0, intOf(r == null ? null : r.get("durationMs")));
                if (i > 0) {
                    sb.append(' ');
                }
                sb.append(MetricLineageSvgRegistry.fmt(xOf(i, n))).append(',').append(MetricLineageSvgRegistry.fmt(yOf(dur, scale)));
            }
            sb.append("\"/>");
        }
        // 数据点（按单次耗时分档着色 + 悬浮提示）
        for (int i = 0; i < n; i++) {
            JSONObject r = series.get(i);
            int dur = Math.max(0, intOf(r == null ? null : r.get("durationMs")));
            String tier = speedOf(dur);
            double cx = xOf(i, n);
            double cy = yOf(dur, scale);
            int rows = intOf(r == null ? null : r.get("rowCount"));
            String tip = "第 " + (i + 1) + " 次（共 " + n + " 次）：" + dur + "ms · " + rows + " 行 · " + speedLabel(tier);
            sb.append("<circle cx=\"").append(MetricLineageSvgRegistry.fmt(cx)).append("\" cy=\"").append(MetricLineageSvgRegistry.fmt(cy))
                    .append("\" r=\"4\" fill=\"").append(tierColor(tier)).append("\"><title>")
                    .append(MetricLineageSvgRegistry.xmlEscape(tip)).append("</title></circle>");
        }
        // 横轴说明
        String axis = "时间顺序（早 → 近 · 共 " + n + " 次）";
        sb.append("<text x=\"").append(PLOT_RIGHT).append("\" y=\"").append(PLOT_BOTTOM + 14)
                .append("\" font-size=\"11\" fill=\"").append(MUTED_COLOR).append("\" text-anchor=\"end\">")
                .append(MetricLineageSvgRegistry.xmlEscape(axis)).append("</text>");
        // 图例
        double lx = LEFT;
        lx = legendItem(sb, lx, LEGEND_Y, FAST_COLOR, "快 ≤1s");
        lx = legendItem(sb, lx, LEGEND_Y, MEDIUM_COLOR, "中 ≤5s");
        lx = legendItem(sb, lx, LEGEND_Y, SLOW_COLOR, "慢 >5s");
        sb.append("<line x1=\"").append(MetricLineageSvgRegistry.fmt(lx)).append("\" y1=\"").append(LEGEND_Y + 6)
                .append("\" x2=\"").append(MetricLineageSvgRegistry.fmt(lx + 12)).append("\" y2=\"").append(LEGEND_Y + 6)
                .append("\" stroke=\"").append(AVG_COLOR).append("\" stroke-width=\"1\" stroke-dasharray=\"4 3\"/>");
        sb.append("<text x=\"").append(MetricLineageSvgRegistry.fmt(lx + 16)).append("\" y=\"").append(LEGEND_Y + 10)
                .append("\" font-size=\"11\" fill=\"").append(MUTED_COLOR).append("\">平均耗时</text>");
        sb.append("</svg>");
        out.put("svg", sb.toString());
        out.put("width", Integer.valueOf(WIDTH));
        out.put("height", Integer.valueOf(HEIGHT));
        out.put("points", Integer.valueOf(n));
        return out;
    }

    private static void appendGrid(StringBuilder sb, double y, int label) {
        sb.append("<line x1=\"").append(PLOT_LEFT).append("\" y1=\"").append(MetricLineageSvgRegistry.fmt(y))
                .append("\" x2=\"").append(PLOT_RIGHT).append("\" y2=\"").append(MetricLineageSvgRegistry.fmt(y))
                .append("\" stroke=\"").append(GRID_COLOR).append("\" stroke-width=\"1\"/>");
        sb.append("<text x=\"").append(PLOT_LEFT - 6).append("\" y=\"").append(MetricLineageSvgRegistry.fmt(y + 4))
                .append("\" font-size=\"10\" fill=\"").append(MUTED_COLOR).append("\" text-anchor=\"end\">")
                .append(label).append("</text>");
    }

    private static double xOf(int i, int n) {
        if (n <= 1) {
            return (PLOT_LEFT + PLOT_RIGHT) / 2.0;
        }
        return PLOT_LEFT + (double) (PLOT_RIGHT - PLOT_LEFT) * i / (n - 1);
    }

    private static double yOf(int value, int scale) {
        if (value <= 0 || scale <= 0) {
            return PLOT_BOTTOM;
        }
        double ratio = (double) value / scale;
        if (ratio > 1.0) {
            ratio = 1.0;
        }
        return PLOT_BOTTOM - (PLOT_BOTTOM - PLOT_TOP) * ratio;
    }

    private static double legendItem(StringBuilder sb, double x, double y, String color, String label) {
        sb.append("<rect x=\"").append(MetricLineageSvgRegistry.fmt(x)).append("\" y=\"").append(MetricLineageSvgRegistry.fmt(y))
                .append("\" width=\"12\" height=\"12\" rx=\"2\" fill=\"").append(color).append("\"/>");
        sb.append("<text x=\"").append(MetricLineageSvgRegistry.fmt(x + 16)).append("\" y=\"").append(MetricLineageSvgRegistry.fmt(y + 10))
                .append("\" font-size=\"11\" fill=\"").append(MUTED_COLOR).append("\">")
                .append(MetricLineageSvgRegistry.xmlEscape(label)).append("</text>");
        return x + 16 + label.length() * 12 + 18;
    }

    private static String truncateName(String raw) {
        String t = trim(raw);
        if (t == null) {
            return "";
        }
        return MetricLineageSvgRegistry.truncate(t, MAX_NAME_LEN);
    }

    private static List<JSONObject> copyNonNull(List<JSONObject> raw) {
        List<JSONObject> out = new ArrayList<JSONObject>();
        if (raw != null) {
            for (JSONObject r : raw) {
                if (r != null) {
                    out.add(r);
                }
            }
        }
        return out;
    }

    private static boolean flag(Object raw) {
        if (raw instanceof Boolean) {
            return ((Boolean) raw).booleanValue();
        }
        if (raw instanceof String) {
            return "true".equalsIgnoreCase(((String) raw).trim());
        }
        if (raw instanceof Number) {
            return ((Number) raw).intValue() != 0;
        }
        return false;
    }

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
