/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.biz.warehouse;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Wave246：指标慢查询热点纯函数层（方向 E 深化——查询历史聚合 + 平均耗时分档排行）。
 *
 * <p>由指标查询历史（warehouse-metric-queries.json 的 runs）按指标聚合执行统计：
 * 执行次数 / 总耗时 / 平均耗时 / 最大耗时 / 最小耗时 / 最近一次耗时与时间 / 快中慢三档次数；
 * 按平均耗时降序排行（同平均耗时按执行次数降序、再按名称升序），取 TOP N（默认 10 · 上限 50），
 * 生成可内嵌的横向条形图 SVG（条形长度按平均耗时占首名比例 · 按平均耗时分档着色——与 Wave245 执行标注分档一致：
 * 快 ≤1s 绿 #059669 · 中 ≤5s 黄 #ca8a04 · 慢 >5s 红 #b91c1c）。纯函数不碰 IO——取数由 MetricHotspotService 承担。</p>
 *
 * <ul>
 *   <li>statsOf——查询历史 → 每指标统计（次数/总/平均/最大/最小/最近/三档次数/tier）</li>
 *   <li>rank——排行排序（平均耗时降序 → 执行次数降序 → 指标名升序）</li>
 *   <li>parseLimit / normalizeLimit——展示条数归一（默认 10 · 上限 50）</li>
 *   <li>buildHotspots——聚合 + 排序 + TOP N + SVG 排行图 + 汇总 + 摘要行</li>
 *   <li>summaryOf——摘要行（无数据占位 / 有数据：指标数 · 执行次数 · 最慢指标 · 慢次数）</li>
 * </ul>
 *
 * @author DBDataSync
 * @version 2.6.0
 * @date 2027-01-02
 */
public final class MetricHotspotRegistry {

    private MetricHotspotRegistry() {
    }

    /** 默认展示排行条数 */
    public static final int DEFAULT_LIMIT = 10;
    /** 排行条数上限 */
    public static final int MAX_LIMIT = 50;
    /** 快耗时阈值（≤1s） */
    public static final int FAST_MS = 1000;
    /** 慢耗时阈值（>5s） */
    public static final int SLOW_MS = 5000;

    /** 分档色（与 Wave245 血缘执行标注分档一致） */
    public static final String FAST_COLOR = MetricLineageSvgRegistry.EXEC_FAST_COLOR;
    /** 中档色（平均 1s~5s） */
    public static final String MEDIUM_COLOR = MetricLineageSvgRegistry.EXEC_MEDIUM_COLOR;
    /** 慢档色（平均 >5s） */
    public static final String SLOW_COLOR = MetricLineageSvgRegistry.EXEC_SLOW_COLOR;
    /** 未知档位回退色 */
    public static final String UNKNOWN_COLOR = MetricLineageSvgRegistry.EXEC_COLOR;

    /** 条形底色 */
    public static final String BAR_BG_COLOR = "#e5e7eb";
    /** 画布底色 */
    public static final String BG_COLOR = MetricLineageSvgRegistry.BG_COLOR;
    /** 主要文本色 */
    public static final String TEXT_COLOR = MetricLineageSvgRegistry.TEXT_COLOR;
    /** 次要文本色 */
    public static final String MUTED_COLOR = MetricLineageSvgRegistry.MUTED_COLOR;

    /** 画布宽（固定——名称列 + 条形列 + 数值列） */
    public static final int WIDTH = 660;
    /** 最小画布高 */
    public static final int MIN_HEIGHT = 200;
    /** 左边距 */
    public static final int LEFT = 24;
    /** 上边距（标题区） */
    public static final int TOP = 48;
    /** 行高 */
    public static final int ROW_H = 34;
    /** 名称列宽 */
    public static final int NAME_W = 160;
    /** 条形区最大宽 */
    public static final int BAR_MAX_W = 280;
    /** 条形高 */
    public static final int BAR_H = 18;
    /** 底部图例区高 */
    public static final int LEGEND_H = 36;
    /** 指标名最大展示长度 */
    public static final int MAX_NAME_LEN = 16;
    /** 条形起始 X */
    public static final int BAR_X = LEFT + NAME_W + 12;
    /** 数值文本 X */
    public static final int VALUE_X = BAR_X + BAR_MAX_W + 10;

    /**
     * 查询历史 → 每指标统计（纯函数，可单测）。
     *
     * <p>输出列表每项：{metricName, runCount, totalDurationMs, avgDurationMs, maxDurationMs, minDurationMs,
     * lastDurationMs, lastExecutedAt, lastRunId, fastCount, mediumCount, slowCount, tier}。
     * 最近一次执行按 executedAt 最大者胜出（相同 executedAt 后者覆盖）；durationMs 缺失/负数/非数字按 0 计。</p>
     */
    public static List<JSONObject> statsOf(List<JSONObject> runs) {
        Map<String, JSONObject> byName = new LinkedHashMap<String, JSONObject>();
        if (runs != null) {
            for (JSONObject r : runs) {
                if (r == null) {
                    continue;
                }
                String name = trim(r.getString("metricName"));
                if (name == null) {
                    continue;
                }
                JSONObject s = byName.get(name);
                if (s == null) {
                    s = new JSONObject();
                    s.put("metricName", name);
                    s.put("runCount", Integer.valueOf(0));
                    s.put("totalDurationMs", Long.valueOf(0L));
                    s.put("maxDurationMs", Integer.valueOf(0));
                    s.put("minDurationMs", Integer.valueOf(Integer.MAX_VALUE));
                    s.put("lastDurationMs", Integer.valueOf(0));
                    s.put("lastExecutedAt", Long.valueOf(0L));
                    s.put("lastRunId", null);
                    s.put("fastCount", Integer.valueOf(0));
                    s.put("mediumCount", Integer.valueOf(0));
                    s.put("slowCount", Integer.valueOf(0));
                    byName.put(name, s);
                }
                int dur = intOf(r.get("durationMs"));
                if (dur < 0) {
                    dur = 0;
                }
                long at = longOf(r.get("executedAt"));
                s.put("runCount", Integer.valueOf(s.getIntValue("runCount") + 1));
                s.put("totalDurationMs", Long.valueOf(s.getLongValue("totalDurationMs") + dur));
                if (dur > s.getIntValue("maxDurationMs")) {
                    s.put("maxDurationMs", Integer.valueOf(dur));
                }
                if (dur < s.getIntValue("minDurationMs")) {
                    s.put("minDurationMs", Integer.valueOf(dur));
                }
                if (at >= s.getLongValue("lastExecutedAt")) {
                    s.put("lastExecutedAt", Long.valueOf(at));
                    s.put("lastDurationMs", Integer.valueOf(dur));
                    s.put("lastRunId", r.getString("runId"));
                }
                if (dur <= FAST_MS) {
                    s.put("fastCount", Integer.valueOf(s.getIntValue("fastCount") + 1));
                } else if (dur <= SLOW_MS) {
                    s.put("mediumCount", Integer.valueOf(s.getIntValue("mediumCount") + 1));
                } else {
                    s.put("slowCount", Integer.valueOf(s.getIntValue("slowCount") + 1));
                }
            }
        }
        List<JSONObject> out = new ArrayList<JSONObject>();
        for (JSONObject s : byName.values()) {
            int rc = s.getIntValue("runCount");
            long total = s.getLongValue("totalDurationMs");
            int avg = rc <= 0 ? 0 : (int) Math.round((double) total / rc);
            s.put("avgDurationMs", Integer.valueOf(avg));
            if (s.getIntValue("minDurationMs") == Integer.MAX_VALUE) {
                s.put("minDurationMs", Integer.valueOf(0));
            }
            s.put("tier", speedOf(avg));
            out.add(s);
        }
        return out;
    }

    /**
     * 排行排序（纯函数，可单测）：平均耗时降序 → 执行次数降序 → 指标名升序（忽略大小写）；返回新列表不改入参。
     */
    public static List<JSONObject> rank(List<JSONObject> stats) {
        List<JSONObject> out = new ArrayList<JSONObject>();
        if (stats != null) {
            for (JSONObject s : stats) {
                if (s != null) {
                    out.add(s);
                }
            }
        }
        Collections.sort(out, new Comparator<JSONObject>() {
            @Override
            public int compare(JSONObject a, JSONObject b) {
                int c = Integer.compare(b.getIntValue("avgDurationMs"), a.getIntValue("avgDurationMs"));
                if (c != 0) {
                    return c;
                }
                c = Integer.compare(b.getIntValue("runCount"), a.getIntValue("runCount"));
                if (c != 0) {
                    return c;
                }
                String an = a.getString("metricName");
                String bn = b.getString("metricName");
                return (an == null ? "" : an).compareToIgnoreCase(bn == null ? "" : bn);
            }
        });
        return out;
    }

    /** 展示条数归一（纯函数，可单测）：非法 / ≤0 → 默认 10；>50 → 50 */
    public static int normalizeLimit(int requested) {
        if (requested <= 0) {
            return DEFAULT_LIMIT;
        }
        return Math.min(requested, MAX_LIMIT);
    }

    /** 展示条数解析（纯函数，可单测）：空 / 非数字 / ≤0 → 默认 10；>50 → 50 */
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

    /** 平均耗时分档（纯函数，可单测）：≤1000 FAST · ≤5000 MEDIUM · >5000 SLOW · 负数 UNKNOWN */
    public static String speedOf(int avgMs) {
        if (avgMs < 0) {
            return "UNKNOWN";
        }
        if (avgMs <= FAST_MS) {
            return "FAST";
        }
        if (avgMs <= SLOW_MS) {
            return "MEDIUM";
        }
        return "SLOW";
    }

    /**
     * 指标慢查询热点排行（纯函数，可单测）：聚合 → 排序 → TOP N（含 rank 字段）→ SVG 排行图 → 摘要行。
     *
     * <p>汇总统计（metricCount / runCount / fastCount / mediumCount / slowCount / totalDurationMs）
     * 基于全部指标（非 TOP N 截断）。</p>
     *
     * @return {items, limit, total, metricCount, runCount, fastCount, mediumCount, slowCount,
     *          totalDurationMs, empty, svg, width, height, rows, summaryLine}
     */
    public static JSONObject buildHotspots(List<JSONObject> runs, int limit) {
        int lim = normalizeLimit(limit);
        List<JSONObject> all = statsOf(runs);
        List<JSONObject> ranked = rank(all);
        JSONArray items = new JSONArray();
        for (int i = 0; i < ranked.size() && i < lim; i++) {
            JSONObject s = ranked.get(i);
            s.put("rank", Integer.valueOf(i + 1));
            items.add(s);
        }
        int metricCount = all.size();
        int runCount = 0;
        int fastCount = 0;
        int mediumCount = 0;
        int slowCount = 0;
        long totalDurationMs = 0L;
        for (JSONObject s : all) {
            runCount += s.getIntValue("runCount");
            fastCount += s.getIntValue("fastCount");
            mediumCount += s.getIntValue("mediumCount");
            slowCount += s.getIntValue("slowCount");
            totalDurationMs += s.getLongValue("totalDurationMs");
        }
        JSONObject svgOut = buildSvg(items, metricCount, runCount, slowCount);
        JSONObject out = new JSONObject();
        out.put("items", items);
        out.put("limit", Integer.valueOf(lim));
        out.put("total", Integer.valueOf(ranked.size()));
        out.put("metricCount", Integer.valueOf(metricCount));
        out.put("runCount", Integer.valueOf(runCount));
        out.put("fastCount", Integer.valueOf(fastCount));
        out.put("mediumCount", Integer.valueOf(mediumCount));
        out.put("slowCount", Integer.valueOf(slowCount));
        out.put("totalDurationMs", Long.valueOf(totalDurationMs));
        out.put("empty", Boolean.valueOf(items.isEmpty()));
        out.put("svg", svgOut.getString("svg"));
        out.put("width", svgOut.get("width"));
        out.put("height", svgOut.get("height"));
        out.put("rows", svgOut.get("rows"));
        out.put("summaryLine", summaryOf(ranked, metricCount, runCount, slowCount));
        return out;
    }

    /**
     * 摘要行（纯函数，可单测）：无数据 → 「指标慢查询热点：暂无指标查询历史」；
     * 有数据 → 「指标慢查询热点：指标 N 个 · 执行 M 次 · 最慢 X（平均 Ams）· 慢 >5s K 次」。
     */
    static String summaryOf(List<JSONObject> ranked, int metricCount, int runCount, int slowCount) {
        if (ranked == null || ranked.isEmpty() || metricCount <= 0) {
            return "指标慢查询热点：暂无指标查询历史";
        }
        JSONObject top = ranked.get(0);
        String topName = top.getString("metricName");
        int topAvg = top.getIntValue("avgDurationMs");
        return "指标慢查询热点：指标 " + metricCount + " 个 · 执行 " + runCount + " 次 · 最慢 "
                + (topName == null ? "" : topName) + "（平均 " + topAvg + "ms）· 慢 >5s " + slowCount + " 次";
    }

    /** 排行 SVG（纯函数）：rows 为空 → 占位 SVG；否则横向条形排行（按平均耗时占首名比例 + 分档色 + 图例） */
    static JSONObject buildSvg(JSONArray items, int metricCount, int runCount, int slowCount) {
        JSONObject out = new JSONObject();
        int rows = items == null ? 0 : items.size();
        if (rows <= 0) {
            StringBuilder sb = new StringBuilder();
            sb.append("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"").append(WIDTH).append("\" height=\"").append(MIN_HEIGHT)
                    .append("\" viewBox=\"0 0 ").append(WIDTH).append(' ').append(MIN_HEIGHT).append("\">");
            sb.append("<rect width=\"100%\" height=\"100%\" fill=\"").append(BG_COLOR).append("\"/>");
            sb.append("<text x=\"").append(LEFT).append("\" y=\"26\" font-size=\"14\" font-weight=\"bold\" fill=\"").append(TEXT_COLOR)
                    .append("\">指标慢查询热点排行</text>");
            sb.append("<text x=\"").append(LEFT).append("\" y=\"108\" font-size=\"13\" fill=\"").append(MUTED_COLOR)
                    .append("\">暂无指标查询历史（执行指标查询后生成热点排行）</text>");
            sb.append("</svg>");
            out.put("svg", sb.toString());
            out.put("width", Integer.valueOf(WIDTH));
            out.put("height", Integer.valueOf(MIN_HEIGHT));
            out.put("rows", Integer.valueOf(0));
            return out;
        }
        int height = Math.max(MIN_HEIGHT, TOP + rows * ROW_H + LEGEND_H);
        int maxAvg = 0;
        for (int i = 0; i < rows; i++) {
            JSONObject s = items.getJSONObject(i);
            if (s != null && s.getIntValue("avgDurationMs") > maxAvg) {
                maxAvg = s.getIntValue("avgDurationMs");
            }
        }
        StringBuilder sb = new StringBuilder();
        sb.append("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"").append(WIDTH).append("\" height=\"").append(height)
                .append("\" viewBox=\"0 0 ").append(WIDTH).append(' ').append(height).append("\">");
        sb.append("<rect width=\"100%\" height=\"100%\" fill=\"").append(BG_COLOR).append("\"/>");
        String title = "指标慢查询热点排行（指标 " + metricCount + " 个 · 执行 " + runCount + " 次 · 慢 >5s " + slowCount + " 次）";
        sb.append("<text x=\"").append(LEFT).append("\" y=\"26\" font-size=\"14\" font-weight=\"bold\" fill=\"").append(TEXT_COLOR).append("\">")
                .append(MetricLineageSvgRegistry.xmlEscape(title)).append("</text>");
        sb.append("<text x=\"").append(WIDTH - LEFT).append("\" y=\"26\" text-anchor=\"end\" font-size=\"11\" fill=\"").append(MUTED_COLOR)
                .append("\">").append(MetricLineageSvgRegistry.xmlEscape("点击条形下钻")).append("</text>");
        for (int i = 0; i < rows; i++) {
            JSONObject s = items.getJSONObject(i);
            if (s == null) {
                continue;
            }
            int y = TOP + i * ROW_H;
            String name = s.getString("metricName");
            String tier = s.getString("tier");
            String color = tierColor(tier);
            int avg = s.getIntValue("avgDurationMs");
            int rc = s.getIntValue("runCount");
            int max = s.getIntValue("maxDurationMs");
            int slow = s.getIntValue("slowCount");
            double barW = avg <= 0 || maxAvg <= 0 ? 0.0 : (double) BAR_MAX_W * avg / maxAvg;
            if (avg > 0 && barW < 2.0) {
                barW = 2.0;
            }
            String shown = MetricLineageSvgRegistry.truncate(name, MAX_NAME_LEN);
            String tip = shown + "：平均 " + avg + "ms · " + rc + " 次 · 最大 " + max + "ms · 慢 " + slow + " 次";
            sb.append("<text x=\"").append(LEFT).append("\" y=\"").append(y + 15).append("\" font-size=\"12\" fill=\"").append(TEXT_COLOR).append("\">")
                    .append(MetricLineageSvgRegistry.xmlEscape(shown)).append("</text>");
            sb.append("<rect class=\"wh-hotspot-bar\" data-rank=\"").append(i + 1).append("\" x=\"").append(BAR_X).append("\" y=\"").append(y + 3).append("\" width=\"").append(BAR_MAX_W)
                    .append("\" height=\"").append(BAR_H).append("\" rx=\"3\" fill=\"").append(BAR_BG_COLOR).append("\" style=\"cursor:pointer\"/>");
            sb.append("<rect class=\"wh-hotspot-bar\" data-rank=\"").append(i + 1).append("\" x=\"").append(BAR_X).append("\" y=\"").append(y + 3).append("\" width=\"")
                    .append(MetricLineageSvgRegistry.fmt(barW)).append("\" height=\"").append(BAR_H).append("\" rx=\"3\" fill=\"")
                    .append(color).append("\" style=\"cursor:pointer\"><title>").append(MetricLineageSvgRegistry.xmlEscape(tip)).append("</title></rect>");
            String val = "平均 " + avg + "ms · " + rc + " 次 · 最大 " + max + "ms" + (slow > 0 ? " · 慢 " + slow : "");
            sb.append("<text x=\"").append(VALUE_X).append("\" y=\"").append(y + 15).append("\" font-size=\"11\" fill=\"").append(MUTED_COLOR).append("\">")
                    .append(MetricLineageSvgRegistry.xmlEscape(val)).append("</text>");
        }
        double ly = TOP + rows * ROW_H + 10;
        double lx = LEFT;
        lx = legendItem(sb, lx, ly, FAST_COLOR, "平均快 ≤1s");
        lx = legendItem(sb, lx, ly, MEDIUM_COLOR, "平均中 ≤5s");
        lx = legendItem(sb, lx, ly, SLOW_COLOR, "平均慢 >5s");
        sb.append("</svg>");
        out.put("svg", sb.toString());
        out.put("width", Integer.valueOf(WIDTH));
        out.put("height", Integer.valueOf(height));
        out.put("rows", Integer.valueOf(rows));
        return out;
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

    private static double legendItem(StringBuilder sb, double x, double y, String color, String label) {
        sb.append("<rect x=\"").append(MetricLineageSvgRegistry.fmt(x)).append("\" y=\"").append(MetricLineageSvgRegistry.fmt(y))
                .append("\" width=\"12\" height=\"12\" rx=\"2\" fill=\"").append(color).append("\"/>");
        sb.append("<text x=\"").append(MetricLineageSvgRegistry.fmt(x + 16)).append("\" y=\"").append(MetricLineageSvgRegistry.fmt(y + 10))
                .append("\" font-size=\"11\" fill=\"").append(MUTED_COLOR).append("\">").append(MetricLineageSvgRegistry.xmlEscape(label)).append("</text>");
        double next = x + 16 + label.length() * 12 + 18;
        return next;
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
