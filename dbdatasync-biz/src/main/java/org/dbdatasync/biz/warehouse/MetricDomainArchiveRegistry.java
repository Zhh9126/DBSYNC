/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.biz.warehouse;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Wave250：指标域总览归档快照与趋势对比纯函数层（方向 E 收口归档——Wave209~249 演进归档）。
 *
 * <p>把 Wave249 指标域总览（domain-summary）的当期产物归档为快照（环形保留 30 条 · 同指纹刷新时间不增条），
 * 与上一次归档对比（指标数/原子/派生/主题域/维度/执行次数/已覆盖指标/覆盖率/平均耗时/血缘节点边/血缘无环/
 * 能力就绪度 + 健康度变化），并绘制能力就绪度与已覆盖指标的双折线趋势 SVG。只读纯函数——不落盘、不改入参。</p>
 *
 * <ul>
 *   <li>snapshotOf——总览 → 快照（含 snapshotId / capturedAt / fingerPrint）</li>
 *   <li>fingerprintOf——快照指纹（同指纹视为无变化，刷新时间而不新增条目）</li>
 *   <li>mergeSnapshot——追加/同指纹替换 + 环形保留（裁剪最旧）</li>
 *   <li>diff——两次快照对比（数值 13 项 + 健康度）</li>
 *   <li>trendSeries / buildTrendSvg——趋势序列与双折线 SVG（按各自峰值归一）</li>
 *   <li>buildView——归档查看（最新/上次/对比/趋势/播报行）</li>
 *   <li>archiveOf——归档写入（快照 + 合并 + 查看 + 播报行）</li>
 * </ul>
 *
 * @author DBDataSync
 * @version 3.0.0
 * @date 2027-01-02
 */
public final class MetricDomainArchiveRegistry {

    private MetricDomainArchiveRegistry() {
    }

    /** 快照环形保留条数（缺省） */
    public static final int MAX_SNAPSHOTS = 30;
    /** 快照保留条数上限 */
    public static final int MAX_KEEP_LIMIT = 100;
    /** 健康度缺省值（总览为空时） */
    public static final String HEALTH_EMPTY = "EMPTY";

    /** 趋势折线画布宽（px） */
    public static final int SVG_WIDTH = 660;
    /** 趋势折线画布高（px） */
    public static final int SVG_HEIGHT = 240;
    /** 占位画布高（px） */
    public static final int SVG_PLACEHOLDER_HEIGHT = 120;
    /** 绘图区左边界 */
    public static final double LEFT = 50.0;
    /** 绘图区上边界 */
    public static final double TOP = 34.0;
    /** 绘图区宽 */
    public static final double PLOT_WIDTH = 580.0;
    /** 绘图区高 */
    public static final double PLOT_HEIGHT = 140.0;
    /** 网格 / 边框色 */
    public static final String GRID_COLOR = "#e5e7eb";
    /** 坐标轴色 */
    public static final String AXIS_COLOR = "#9ca3af";
    /** 次要文本色 */
    public static final String MUTED_COLOR = "#6b7280";
    /** 主要文本色 */
    public static final String TEXT_COLOR = "#24292f";
    /** 折线色：能力就绪度 */
    public static final String READY_COLOR = "#2563eb";
    /** 折线色：已覆盖指标 */
    public static final String QUERIED_COLOR = "#16a34a";

    /** 对比字段：{field, label, kind(int/rate/bool)}——顺序即播报序 */
    static final String[][] DIFF_FIELDS = new String[][] {
            {"metricCount", "指标数", "int"},
            {"atomicCount", "原子指标", "int"},
            {"derivedCount", "派生指标", "int"},
            {"domainCount", "主题域", "int"},
            {"dimensionCount", "维度", "int"},
            {"runCount", "执行次数", "int"},
            {"queriedMetricCount", "已覆盖指标", "int"},
            {"queriedRatio", "覆盖率%", "rate"},
            {"avgDurationMs", "平均耗时ms", "int"},
            {"lineageNodeCount", "血缘节点", "int"},
            {"lineageEdgeCount", "血缘边", "int"},
            {"lineageCycleFree", "血缘无环", "bool"},
            {"capabilityReadyCount", "能力就绪", "int"}
    };

    /**
     * 快照 ID（纯函数）：DS + capturedAt 毫秒。
     */
    public static String snapshotIdOf(long capturedAt) {
        return "DS" + (capturedAt > 0 ? capturedAt : 0L);
    }

    /**
     * 快照指纹（纯函数）：健康度 + 指标数 + 执行次数 + 已覆盖指标 + 血缘节点 + 能力就绪/总数。
     * 指纹一致视为「总览无变化」——刷新时间而不新增条目。
     */
    public static String fingerprintOf(JSONObject snapshot) {
        if (snapshot == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        sb.append(healthOf(snapshot)).append('|')
                .append(intOf(snapshot.get("metricCount"))).append('|')
                .append(intOf(snapshot.get("runCount"))).append('|')
                .append(intOf(snapshot.get("queriedMetricCount"))).append('|')
                .append(intOf(snapshot.get("lineageNodeCount"))).append('|')
                .append(intOf(snapshot.get("capabilityReadyCount"))).append('|')
                .append(intOf(snapshot.get("capabilityTotalCount")));
        return sb.toString();
    }

    /**
     * 总览 → 快照（纯函数，可单测）：缺失字段按零值 / 缺省值（health 为空 → EMPTY）。
     * 不改入参。
     */
    public static JSONObject snapshotOf(JSONObject summary, long capturedAt) {
        long at = capturedAt > 0 ? capturedAt : 0L;
        JSONObject out = new JSONObject();
        out.put("snapshotId", snapshotIdOf(at));
        out.put("capturedAt", Long.valueOf(at));
        String health = summary == null ? null : trim(summary.getString("health"));
        out.put("health", health == null ? HEALTH_EMPTY : health);
        out.put("metricCount", Integer.valueOf(intOf(summary == null ? null : summary.get("metricCount"))));
        out.put("atomicCount", Integer.valueOf(intOf(summary == null ? null : summary.get("atomicCount"))));
        out.put("derivedCount", Integer.valueOf(intOf(summary == null ? null : summary.get("derivedCount"))));
        out.put("domainCount", Integer.valueOf(intOf(summary == null ? null : summary.get("domainCount"))));
        out.put("dimensionCount", Integer.valueOf(intOf(summary == null ? null : summary.get("dimensionCount"))));
        out.put("runCount", Integer.valueOf(intOf(summary == null ? null : summary.get("runCount"))));
        out.put("queriedMetricCount", Integer.valueOf(intOf(summary == null ? null : summary.get("queriedMetricCount"))));
        out.put("unqueriedCount", Integer.valueOf(intOf(summary == null ? null : summary.get("unqueriedCount"))));
        out.put("queriedRatio", Double.valueOf(rateOf(summary == null ? null : summary.get("queriedRatio"))));
        out.put("totalDurationMs", Long.valueOf(longOf(summary == null ? null : summary.get("totalDurationMs"))));
        out.put("avgDurationMs", Integer.valueOf(intOf(summary == null ? null : summary.get("avgDurationMs"))));
        out.put("lineageNodeCount", Integer.valueOf(intOf(summary == null ? null : summary.get("lineageNodeCount"))));
        out.put("lineageEdgeCount", Integer.valueOf(intOf(summary == null ? null : summary.get("lineageEdgeCount"))));
        out.put("lineageCycleFree", Boolean.valueOf(summary != null && flagValue(summary.get("lineageCycleFree"))));
        out.put("capabilityReadyCount", Integer.valueOf(intOf(summary == null ? null : summary.get("capabilityReadyCount"))));
        out.put("capabilityTotalCount", Integer.valueOf(intOf(summary == null ? null : summary.get("capabilityTotalCount"))));
        String line = summary == null ? null : summary.getString("summaryLine");
        out.put("summaryLine", line == null ? "" : line);
        out.put("fingerPrint", fingerprintOf(out));
        return out;
    }

    /**
     * 快照归并（纯函数，可单测）：列表按时间升序存储（旧 → 新）。
     * 新快照指纹与最后一条一致 → 替换最后一条（replaced=true · 不增条）；
     * 否则追加（appended=true）；随后环形裁剪最旧（超出 keep → dropped 计数）。不改入参。
     */
    public static JSONObject mergeSnapshot(List<JSONObject> snapshots, JSONObject snapshot, int maxKeep) {
        int keep = normalizeKeep(maxKeep);
        List<JSONObject> list = new ArrayList<JSONObject>();
        if (snapshots != null) {
            for (JSONObject s : snapshots) {
                if (s != null) {
                    list.add(s);
                }
            }
        }
        boolean appended = false;
        boolean replaced = false;
        int dropped = 0;
        if (snapshot != null) {
            String fp = fingerprintOf(snapshot);
            JSONObject last = list.isEmpty() ? null : list.get(list.size() - 1);
            if (last != null && fp.equals(fingerprintOf(last))) {
                list.set(list.size() - 1, snapshot);
                replaced = true;
            } else {
                list.add(snapshot);
                appended = true;
            }
            while (list.size() > keep) {
                list.remove(0);
                dropped++;
            }
        }
        JSONArray arr = new JSONArray();
        arr.addAll(list);
        JSONObject out = new JSONObject();
        out.put("snapshots", arr);
        out.put("appended", Boolean.valueOf(appended));
        out.put("replaced", Boolean.valueOf(replaced));
        out.put("dropped", Integer.valueOf(dropped));
        out.put("total", Integer.valueOf(list.size()));
        return out;
    }

    /** 保留条数归一（纯函数）：≤0 → 缺省 30；>100 → 100 */
    public static int normalizeKeep(int raw) {
        if (raw <= 0) {
            return MAX_SNAPSHOTS;
        }
        return raw > MAX_KEEP_LIMIT ? MAX_KEEP_LIMIT : raw;
    }

    /** 保留条数参数解析（纯函数）：空 / 非数字 → 缺省 30；其余归一 */
    public static int parseMaxKeep(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return MAX_SNAPSHOTS;
        }
        try {
            return normalizeKeep(Integer.parseInt(raw.trim()));
        } catch (NumberFormatException e) {
            return MAX_SNAPSHOTS;
        }
    }

    /**
     * 两次快照对比（纯函数，可单测）：数值 13 项 + 健康度；仅收录有变化的项。
     * 任一入参 null → comparable=false「无法对比（缺少历史快照）」。不改入参。
     */
    public static JSONObject diff(JSONObject before, JSONObject after) {
        JSONObject out = new JSONObject();
        if (before == null || after == null) {
            out.put("comparable", Boolean.FALSE);
            out.put("changed", Boolean.FALSE);
            out.put("changeCount", Integer.valueOf(0));
            out.put("healthBefore", before == null ? null : healthOf(before));
            out.put("healthAfter", after == null ? null : healthOf(after));
            out.put("healthChanged", Boolean.FALSE);
            out.put("increasedCount", Integer.valueOf(0));
            out.put("decreasedCount", Integer.valueOf(0));
            out.put("changes", new JSONArray());
            out.put("summaryLine", "总览归档对比：无法对比（缺少历史快照）");
            return out;
        }
        JSONArray changes = new JSONArray();
        int increased = 0;
        int decreased = 0;
        for (String[] f : DIFF_FIELDS) {
            String key = f[0];
            String label = f[1];
            String kind = f[2];
            JSONObject item = new JSONObject();
            double numeric;
            if ("rate".equals(kind)) {
                double bv = rateOf(before.get(key));
                double av = rateOf(after.get(key));
                double d = Math.round((av - bv) * 10.0) / 10.0;
                if (d == 0.0) {
                    continue;
                }
                item.put("before", Double.valueOf(bv));
                item.put("after", Double.valueOf(av));
                item.put("delta", Double.valueOf(d));
                item.put("deltaText", deltaText(d));
                numeric = d;
            } else if ("bool".equals(kind)) {
                boolean bv = flagValue(before.get(key));
                boolean av = flagValue(after.get(key));
                if (bv == av) {
                    continue;
                }
                int d = (av ? 1 : 0) - (bv ? 1 : 0);
                item.put("before", Boolean.valueOf(bv));
                item.put("after", Boolean.valueOf(av));
                item.put("delta", Integer.valueOf(d));
                item.put("deltaText", (d > 0 ? "+" : "") + d);
                numeric = d;
            } else {
                int bv = intOf(before.get(key));
                int av = intOf(after.get(key));
                int d = av - bv;
                if (d == 0) {
                    continue;
                }
                item.put("before", Integer.valueOf(bv));
                item.put("after", Integer.valueOf(av));
                item.put("delta", Integer.valueOf(d));
                item.put("deltaText", (d > 0 ? "+" : "") + d);
                numeric = d;
            }
            if (numeric > 0) {
                increased++;
            } else {
                decreased++;
            }
            item.put("field", key);
            item.put("label", label);
            changes.add(item);
        }
        String healthBefore = healthOf(before);
        String healthAfter = healthOf(after);
        boolean healthChanged = !healthBefore.equals(healthAfter);
        int count = changes.size();
        out.put("comparable", Boolean.TRUE);
        out.put("changed", Boolean.valueOf(count > 0 || healthChanged));
        out.put("changeCount", Integer.valueOf(count));
        out.put("healthBefore", healthBefore);
        out.put("healthAfter", healthAfter);
        out.put("healthChanged", Boolean.valueOf(healthChanged));
        out.put("increasedCount", Integer.valueOf(increased));
        out.put("decreasedCount", Integer.valueOf(decreased));
        out.put("changes", changes);
        out.put("summaryLine", diffSummaryOf(changes, healthChanged, healthBefore, healthAfter));
        return out;
    }

    /** 对比变化总项数（数值变化项 + 健康度变化） */
    public static int changeTotalOf(JSONObject diff) {
        if (diff == null) {
            return 0;
        }
        int n = diff.getIntValue("changeCount");
        return n + (flagValue(diff.get("healthChanged")) ? 1 : 0);
    }

    /**
     * 趋势序列（纯函数，可单测）：按 capturedAt 升序 → 时间 / 能力就绪度 / 已覆盖指标 / 指标数 / 健康度序列。
     */
    public static JSONObject trendSeries(List<JSONObject> snapshots) {
        List<JSONObject> sorted = sortedAsc(snapshots);
        JSONArray times = new JSONArray();
        JSONArray ready = new JSONArray();
        JSONArray queried = new JSONArray();
        JSONArray metrics = new JSONArray();
        JSONArray healths = new JSONArray();
        for (JSONObject s : sorted) {
            times.add(s.get("capturedAt"));
            ready.add(Integer.valueOf(intOf(s.get("capabilityReadyCount"))));
            queried.add(Integer.valueOf(intOf(s.get("queriedMetricCount"))));
            metrics.add(Integer.valueOf(intOf(s.get("metricCount"))));
            healths.add(healthOf(s));
        }
        JSONObject out = new JSONObject();
        out.put("count", Integer.valueOf(sorted.size()));
        out.put("times", times);
        out.put("readyCounts", ready);
        out.put("queriedCounts", queried);
        out.put("metricCounts", metrics);
        out.put("healths", healths);
        return out;
    }

    /**
     * 归档趋势双折线 SVG（纯函数，可单测）：能力就绪度（#2563eb）与已覆盖指标（#16a34a），
     * 按各自峰值归一；无快照输出占位 SVG。返回 {svg, width, height, pointCount, empty, lines}。
     */
    public static JSONObject buildTrendSvg(List<JSONObject> snapshots) {
        List<JSONObject> sorted = sortedAsc(snapshots);
        JSONObject out = new JSONObject();
        out.put("width", Integer.valueOf(SVG_WIDTH));
        out.put("pointCount", Integer.valueOf(sorted.size()));
        if (sorted.isEmpty()) {
            out.put("height", Integer.valueOf(SVG_PLACEHOLDER_HEIGHT));
            out.put("empty", Boolean.TRUE);
            out.put("lines", new JSONArray());
            out.put("svg", placeholderSvg("暂无归档快照"));
            return out;
        }
        int n = sorted.size();
        int maxReady = 0;
        int maxQueried = 0;
        int[] readyVals = new int[n];
        int[] queriedVals = new int[n];
        long[] times = new long[n];
        for (int i = 0; i < n; i++) {
            JSONObject s = sorted.get(i);
            readyVals[i] = intOf(s.get("capabilityReadyCount"));
            queriedVals[i] = intOf(s.get("queriedMetricCount"));
            times[i] = longOf(s.get("capturedAt"));
            if (readyVals[i] > maxReady) {
                maxReady = readyVals[i];
            }
            if (queriedVals[i] > maxQueried) {
                maxQueried = queriedVals[i];
            }
        }
        String title = "指标域归档趋势：能力就绪度 / 已覆盖指标（共 " + n + " 次快照 · 按各自峰值归一）";
        double bottom = TOP + PLOT_HEIGHT;
        StringBuilder svg = new StringBuilder();
        svg.append("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"").append(SVG_WIDTH)
                .append("\" height=\"").append(SVG_HEIGHT).append("\" viewBox=\"0 0 ").append(SVG_WIDTH)
                .append(' ').append(SVG_HEIGHT).append("\" role=\"img\" aria-label=\"").append(xmlEscape(title)).append("\">");
        svg.append("<rect x=\"0.5\" y=\"0.5\" width=\"").append(SVG_WIDTH - 1).append("\" height=\"")
                .append(SVG_HEIGHT - 1).append("\" fill=\"#ffffff\" stroke=\"").append(GRID_COLOR).append("\" rx=\"6\"/>");
        svg.append("<text x=\"16\" y=\"20\" font-size=\"13\" font-weight=\"600\" fill=\"").append(TEXT_COLOR)
                .append("\">").append(xmlEscape(title)).append("</text>");
        svg.append("<line x1=\"").append(fmt(LEFT)).append("\" y1=\"").append(fmt(TOP)).append("\" x2=\"")
                .append(fmt(LEFT)).append("\" y2=\"").append(fmt(bottom)).append("\" stroke=\"").append(AXIS_COLOR)
                .append("\" stroke-width=\"1\"/>");
        svg.append("<line x1=\"").append(fmt(LEFT)).append("\" y1=\"").append(fmt(bottom)).append("\" x2=\"")
                .append(fmt(LEFT + PLOT_WIDTH)).append("\" y2=\"").append(fmt(bottom)).append("\" stroke=\"")
                .append(AXIS_COLOR).append("\" stroke-width=\"1\"/>");
        double[] xs = new double[n];
        double[] ysReady = new double[n];
        double[] ysQueried = new double[n];
        StringBuilder readyPts = new StringBuilder();
        StringBuilder queriedPts = new StringBuilder();
        for (int i = 0; i < n; i++) {
            xs[i] = plotX(i, n);
            ysReady[i] = plotY(readyVals[i], maxReady);
            ysQueried[i] = plotY(queriedVals[i], maxQueried);
            readyPts.append(fmt(xs[i])).append(',').append(fmt(ysReady[i])).append(' ');
            queriedPts.append(fmt(xs[i])).append(',').append(fmt(ysQueried[i])).append(' ');
        }
        svg.append("<polyline fill=\"none\" stroke=\"").append(READY_COLOR).append("\" stroke-width=\"2\" points=\"")
                .append(readyPts.toString().trim()).append("\"/>");
        svg.append("<polyline fill=\"none\" stroke=\"").append(QUERIED_COLOR).append("\" stroke-width=\"2\" points=\"")
                .append(queriedPts.toString().trim()).append("\"/>");
        for (int i = 0; i < n; i++) {
            svg.append("<circle cx=\"").append(fmt(xs[i])).append("\" cy=\"").append(fmt(ysReady[i]))
                    .append("\" r=\"3\" fill=\"").append(READY_COLOR).append("\"><title>能力就绪度 ")
                    .append(readyVals[i]).append("</title></circle>");
            svg.append("<circle cx=\"").append(fmt(xs[i])).append("\" cy=\"").append(fmt(ysQueried[i]))
                    .append("\" r=\"3\" fill=\"").append(QUERIED_COLOR).append("\"><title>已覆盖指标 ")
                    .append(queriedVals[i]).append("</title></circle>");
        }
        int step = Math.max(1, (int) Math.ceil(n / 6.0));
        for (int i = 0; i < n; i++) {
            if (i % step != 0 && i != n - 1) {
                continue;
            }
            svg.append("<text x=\"").append(fmt(xs[i])).append("\" y=\"").append(fmt(bottom + 15))
                    .append("\" text-anchor=\"middle\" font-size=\"10\" fill=\"").append(MUTED_COLOR).append("\">")
                    .append(xmlEscape(formatTime(times[i]))).append("</text>");
        }
        double ly = bottom + 38;
        svg.append("<circle cx=\"64\" cy=\"").append(fmt(ly)).append("\" r=\"4\" fill=\"").append(READY_COLOR).append("\"/>");
        svg.append("<text x=\"74\" y=\"").append(fmt(ly + 4)).append("\" font-size=\"11\" fill=\"").append(MUTED_COLOR)
                .append("\">能力就绪度（峰值 ").append(maxReady).append("）</text>");
        svg.append("<circle cx=\"230\" cy=\"").append(fmt(ly)).append("\" r=\"4\" fill=\"").append(QUERIED_COLOR).append("\"/>");
        svg.append("<text x=\"240\" y=\"").append(fmt(ly + 4)).append("\" font-size=\"11\" fill=\"").append(MUTED_COLOR)
                .append("\">已覆盖指标（峰值 ").append(maxQueried).append("）</text>");
        svg.append("</svg>");
        JSONArray lines = new JSONArray();
        lines.add(seriesOf("ready", "能力就绪度", READY_COLOR, maxReady, xs, ysReady, readyVals));
        lines.add(seriesOf("queried", "已覆盖指标", QUERIED_COLOR, maxQueried, xs, ysQueried, queriedVals));
        out.put("height", Integer.valueOf(SVG_HEIGHT));
        out.put("empty", Boolean.FALSE);
        out.put("lines", lines);
        out.put("svg", svg.toString());
        return out;
    }

    /**
     * 归档查看（纯函数，可单测）：最新 / 上次 / 对比 / 趋势 / 播报行。不改入参。
     * 返回 {total, latest, previous, diff, trend, summaryLine}。
     */
    public static JSONObject buildView(List<JSONObject> snapshots) {
        List<JSONObject> sorted = sortedAsc(snapshots);
        int total = sorted.size();
        JSONObject latest = total > 0 ? sorted.get(total - 1) : null;
        JSONObject previous = total > 1 ? sorted.get(total - 2) : null;
        JSONObject d = diff(previous, latest);
        JSONObject trend = buildTrendSvg(sorted);
        JSONObject out = new JSONObject();
        out.put("total", Integer.valueOf(total));
        out.put("latest", latest);
        out.put("previous", previous);
        out.put("diff", d);
        out.put("trend", trend);
        out.put("summaryLine", viewSummaryOf(total, latest, previous, d));
        return out;
    }

    /**
     * 归档写入（纯函数编排，可单测）：snapshotOf → mergeSnapshot → buildView。
     * 返回 {appended, replaced, dropped, total, snapshotId, latest, previous, diff, trend, mergedSnapshots, summaryLine}。
     * mergedSnapshots（升序）供 Service 持久化——前端不直接展示该字段。
     */
    public static JSONObject archiveOf(List<JSONObject> snapshots, JSONObject summary, long capturedAt, int maxKeep) {
        JSONObject snap = snapshotOf(summary, capturedAt);
        JSONObject merged = mergeSnapshot(snapshots, snap, maxKeep);
        JSONArray mergedArr = merged.getJSONArray("snapshots");
        List<JSONObject> mergedList = new ArrayList<JSONObject>();
        for (int i = 0; i < mergedArr.size(); i++) {
            mergedList.add(mergedArr.getJSONObject(i));
        }
        JSONObject view = buildView(mergedList);
        boolean appended = flagValue(merged.get("appended"));
        boolean replaced = flagValue(merged.get("replaced"));
        int dropped = merged.getIntValue("dropped");
        int total = merged.getIntValue("total");
        JSONObject d = view.getJSONObject("diff");
        JSONObject out = new JSONObject();
        out.put("appended", Boolean.valueOf(appended));
        out.put("replaced", Boolean.valueOf(replaced));
        out.put("dropped", Integer.valueOf(dropped));
        out.put("total", Integer.valueOf(total));
        out.put("snapshotId", snap.get("snapshotId"));
        out.put("latest", view.get("latest"));
        out.put("previous", view.get("previous"));
        out.put("diff", d);
        out.put("trend", view.get("trend"));
        out.put("mergedSnapshots", mergedArr);
        out.put("summaryLine", archiveSummaryOf(snap, replaced, appended, total, dropped, d));
        return out;
    }

    /** 时间格式化（纯函数）：MM-dd HH:mm（本地时区） */
    public static String formatTime(long millis) {
        if (millis <= 0) {
            return "-";
        }
        return new SimpleDateFormat("MM-dd HH:mm", Locale.ROOT).format(new Date(millis));
    }

    /** XML 文本转义（纯函数）：& < > " ' 五字符实体化；null → 空串 */
    public static String xmlEscape(String raw) {
        if (raw == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            switch (c) {
                case '&':
                    sb.append("&amp;");
                    break;
                case '<':
                    sb.append("&lt;");
                    break;
                case '>':
                    sb.append("&gt;");
                    break;
                case '"':
                    sb.append("&quot;");
                    break;
                case '\'':
                    sb.append("&#39;");
                    break;
                default:
                    sb.append(c);
            }
        }
        return sb.toString();
    }

    /** 绘图 X 坐标：按索引均分；单点居中 */
    static double plotX(int index, int count) {
        if (count <= 1) {
            return LEFT + PLOT_WIDTH / 2.0;
        }
        return LEFT + PLOT_WIDTH * index / (count - 1);
    }

    /** 绘图 Y 坐标：0~max 映射且钳制越界；max ≤ 0 → 底部 */
    static double plotY(int value, int max) {
        if (max <= 0) {
            return TOP + PLOT_HEIGHT;
        }
        double ratio = (double) value / max;
        if (ratio < 0) {
            ratio = 0;
        }
        if (ratio > 1) {
            ratio = 1;
        }
        return TOP + PLOT_HEIGHT - PLOT_HEIGHT * ratio;
    }

    /** 健康度读取（空 → EMPTY） */
    static String healthOf(JSONObject snapshot) {
        if (snapshot == null) {
            return HEALTH_EMPTY;
        }
        String h = trim(snapshot.getString("health"));
        return h == null ? HEALTH_EMPTY : h;
    }

    /** 序列序列化（key/label/color/max/points） */
    private static JSONObject seriesOf(String key, String label, String color, int max,
                                       double[] xs, double[] ys, int[] vals) {
        JSONObject s = new JSONObject();
        s.put("key", key);
        s.put("label", label);
        s.put("color", color);
        s.put("max", Integer.valueOf(max));
        JSONArray pts = new JSONArray();
        for (int i = 0; i < vals.length; i++) {
            JSONObject p = new JSONObject();
            p.put("index", Integer.valueOf(i));
            p.put("x", Double.valueOf(xs[i]));
            p.put("y", Double.valueOf(ys[i]));
            p.put("value", Integer.valueOf(vals[i]));
            pts.add(p);
        }
        s.put("points", pts);
        return s;
    }

    /** 占位 SVG（无归档快照） */
    private static String placeholderSvg(String text) {
        return "<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"" + SVG_WIDTH + "\" height=\"" + SVG_PLACEHOLDER_HEIGHT
                + "\" viewBox=\"0 0 " + SVG_WIDTH + ' ' + SVG_PLACEHOLDER_HEIGHT + "\" role=\"img\" aria-label=\""
                + xmlEscape(text) + "\"><rect x=\"0.5\" y=\"0.5\" width=\"" + (SVG_WIDTH - 1) + "\" height=\""
                + (SVG_PLACEHOLDER_HEIGHT - 1) + "\" fill=\"#ffffff\" stroke=\"" + GRID_COLOR
                + "\" rx=\"6\"/><text x=\"" + (SVG_WIDTH / 2) + "\" y=\"64\" text-anchor=\"middle\" font-size=\"13\" fill=\""
                + MUTED_COLOR + "\">" + xmlEscape(text) + "</text></svg>";
    }

    /** 对比播报行 */
    private static String diffSummaryOf(JSONArray changes, boolean healthChanged, String healthBefore, String healthAfter) {
        List<String> parts = new ArrayList<String>();
        if (healthChanged) {
            parts.add("健康度 " + healthBefore + " → " + healthAfter);
        }
        int n = changes == null ? 0 : changes.size();
        for (int i = 0; i < n && parts.size() < 4; i++) {
            JSONObject c = changes.getJSONObject(i);
            parts.add(c.getString("label") + " " + c.get("before") + " → " + c.get("after")
                    + "（" + c.getString("deltaText") + "）");
        }
        int total = n + (healthChanged ? 1 : 0);
        if (total == 0) {
            return "总览归档对比：无变化";
        }
        StringBuilder sb = new StringBuilder();
        sb.append("总览归档对比：").append(total).append(" 项变化——");
        for (int i = 0; i < parts.size(); i++) {
            if (i > 0) {
                sb.append(" · ");
            }
            sb.append(parts.get(i));
        }
        if (total > parts.size()) {
            sb.append(" 等");
        }
        return sb.toString();
    }

    /** 归档查看播报行 */
    private static String viewSummaryOf(int total, JSONObject latest, JSONObject previous, JSONObject d) {
        if (total <= 0) {
            return "指标域归档：暂无归档快照";
        }
        StringBuilder sb = new StringBuilder();
        sb.append("指标域归档：共 ").append(total).append(" 次快照 · 最近 ")
                .append(formatTime(longOf(latest.get("capturedAt"))))
                .append(" · 指标 ").append(intOf(latest.get("metricCount"))).append(" 个")
                .append(" · 能力就绪 ").append(intOf(latest.get("capabilityReadyCount"))).append('/')
                .append(intOf(latest.get("capabilityTotalCount")));
        if (previous == null) {
            sb.append(" · 暂无对比基线");
        } else {
            sb.append(" · 较上次 ").append(changeTotalOf(d)).append(" 项变化");
        }
        return sb.toString();
    }

    /** 归档写入播报行 */
    private static String archiveSummaryOf(JSONObject snap, boolean replaced, boolean appended, int total,
                                           int dropped, JSONObject d) {
        StringBuilder sb = new StringBuilder("指标域归档：");
        if (replaced) {
            sb.append("快照指纹一致，刷新时间 ").append(snap.getString("snapshotId"));
        } else if (total <= 1) {
            sb.append("首次归档 ").append(snap.getString("snapshotId"));
        } else {
            sb.append("新增快照 ").append(snap.getString("snapshotId"));
        }
        sb.append("（指标 ").append(intOf(snap.get("metricCount"))).append(" 个 · 能力就绪 ")
                .append(intOf(snap.get("capabilityReadyCount"))).append('/')
                .append(intOf(snap.get("capabilityTotalCount"))).append(" · 健康度 ")
                .append(healthOf(snap)).append("）");
        if (appended && total > 1) {
            sb.append(" · 较上次 ").append(changeTotalOf(d)).append(" 项变化");
        }
        if (dropped > 0) {
            sb.append(" · 已裁剪最旧 ").append(dropped).append(" 条");
        }
        return sb.toString();
    }

    /** 有效快照升序（按 capturedAt 稳定排序） */
    private static List<JSONObject> sortedAsc(List<JSONObject> snapshots) {
        List<JSONObject> out = new ArrayList<JSONObject>();
        if (snapshots != null) {
            for (JSONObject s : snapshots) {
                if (s != null) {
                    out.add(s);
                }
            }
        }
        out.sort(new Comparator<JSONObject>() {
            @Override
            public int compare(JSONObject a, JSONObject b) {
                return Long.compare(longOf(a.get("capturedAt")), longOf(b.get("capturedAt")));
            }
        });
        return out;
    }

    /** 数值文本（1 位小数，Locale.ROOT） */
    private static String fmt(double v) {
        return String.format(Locale.ROOT, "%.1f", v);
    }

    /** 增量文本（+1 / -2 / +0.5） */
    private static String deltaText(double delta) {
        String sign = delta > 0 ? "+" : "";
        if (delta == Math.rint(delta)) {
            return sign + (long) delta;
        }
        return sign + delta;
    }

    /** 布尔标记读取（Boolean / 字符串 / 数字均兼容；缺省 false） */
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

    /** 比率读取（保留 1 位小数；null / 非数字 → 0.0） */
    private static double rateOf(Object raw) {
        if (raw instanceof Number) {
            return Math.round(((Number) raw).doubleValue() * 10.0) / 10.0;
        }
        if (raw instanceof String) {
            String s = ((String) raw).trim();
            if (!s.isEmpty()) {
                try {
                    return Math.round(Double.parseDouble(s) * 10.0) / 10.0;
                } catch (NumberFormatException ignore) {
                    return 0.0;
                }
            }
        }
        return 0.0;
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
