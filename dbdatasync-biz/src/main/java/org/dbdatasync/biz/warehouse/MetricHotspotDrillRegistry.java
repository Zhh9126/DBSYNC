/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.biz.warehouse;

import com.alibaba.fastjson2.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Wave248：指标热点下钻联动纯函数层（方向 E 深化——慢查询热点排行 → 单指标查询明细下钻）。
 *
 * <p>按排行名次（rank · 1 基，默认 1）从 MetricHotspotRegistry 热点排行中定位焦点指标，
 * 再以该指标名调用 MetricHistoryDrillRegistry.drill 生成查询明细 + 耗时趋势折线，
 * 实现「热点排行 → 点击条形 → 该指标历史明细」一键联动：排行第 1 名即最慢指标；
 * rank 越界钳到最后一名、非法归一为 1；无查询历史时 focusFound=false、drill=null。</p>
 *
 * <ul>
 *   <li>parseRank / normalizeRank——排行名次解析与钳位（≤0 / 非数字 → 1；> 热点数 → 热点数；无热点 → 0）</li>
 *   <li>parseDrillLimit——明细条数解析（沿用 Wave247：缺省 20 · 上限 50）</li>
 *   <li>focusOf——排行条 → 焦点指标摘要（found / rank / metricName / 统计 / tier / tierColor / tierLabel / share）</li>
 *   <li>buildLink——热点排行 + 焦点指标查询明细（drill）+ 联动摘要行</li>
 *   <li>summaryOf——摘要行（无数据 / 有数据）</li>
 * </ul>
 *
 * @author DBDataSync
 * @version 2.8.0
 * @date 2027-01-02
 */
public final class MetricHotspotDrillRegistry {

    private MetricHotspotDrillRegistry() {
    }

    /** 默认下钻名次（最慢指标） */
    public static final int DEFAULT_RANK = 1;
    /** 默认明细条数（沿用 Wave247） */
    public static final int DEFAULT_DRILL_LIMIT = MetricHistoryDrillRegistry.DEFAULT_LIMIT;
    /** 明细条数上限（沿用 Wave247） */
    public static final int MAX_DRILL_LIMIT = MetricHistoryDrillRegistry.MAX_LIMIT;
    /** 排行 SVG 点击提示 */
    public static final String HINT = "点击排行条形下钻该指标查询明细";

    /** 排行名次解析（纯函数，可单测）：空 / 非数字 / ≤0 → 1 */
    public static int parseRank(String raw) {
        String t = trim(raw);
        if (t == null) {
            return DEFAULT_RANK;
        }
        try {
            int v = Integer.parseInt(t);
            return v <= 0 ? DEFAULT_RANK : v;
        } catch (NumberFormatException ignore) {
            return DEFAULT_RANK;
        }
    }

    /** 排行名次归一（纯函数，可单测）：无热点（count ≤0）→ 0；≤0 → 1；> count → count */
    public static int normalizeRank(int requested, int count) {
        if (count <= 0) {
            return 0;
        }
        int r = requested <= 0 ? DEFAULT_RANK : requested;
        return Math.min(r, count);
    }

    /** 明细条数解析（纯函数，可单测）：沿用 Wave247 口径（空 / 非数字 / ≤0 → 20；>50 → 50） */
    public static int parseDrillLimit(String raw) {
        return MetricHistoryDrillRegistry.parseLimit(raw);
    }

    /** 档位色（纯函数）：沿用 Wave246 / Wave247 分档色 */
    static String tierColor(String tier) {
        return MetricHotspotRegistry.tierColor(tier);
    }

    /** 档位标签（纯函数）：快 ≤1s / 中 ≤5s / 慢 >5s / 未知 */
    static String tierLabel(String tier) {
        return MetricHistoryDrillRegistry.speedLabel(tier);
    }

    /**
     * 焦点指标（纯函数，可单测）：按 1 基名次从热点排行条中取焦点。
     *
     * <p>found=false 时仅含 {found:false, rank:0, rankCount}；found=true 时含
     * {found, rank, rankCount, metricName, runCount, avgDurationMs, maxDurationMs, slowCount,
     * tier, tierColor, tierLabel, share}，share = 平均耗时占首名百分比（保留 1 位小数，首名平均 ≤0 → 0.0）。</p>
     */
    public static JSONObject focusOf(List<JSONObject> items, int rank) {
        JSONObject focus = new JSONObject();
        int count = items == null ? 0 : items.size();
        int r = normalizeRank(rank, count);
        if (r <= 0) {
            focus.put("found", Boolean.FALSE);
            focus.put("rank", Integer.valueOf(0));
            focus.put("rankCount", Integer.valueOf(0));
            return focus;
        }
        JSONObject item = items.get(r - 1);
        if (item == null) {
            focus.put("found", Boolean.FALSE);
            focus.put("rank", Integer.valueOf(0));
            focus.put("rankCount", Integer.valueOf(count));
            return focus;
        }
        int avg = item.getIntValue("avgDurationMs");
        JSONObject top = items.get(0);
        int topAvg = top == null ? 0 : top.getIntValue("avgDurationMs");
        double share = topAvg <= 0 ? 0.0 : Math.round(avg * 1000.0 / topAvg) / 10.0;
        String tier = item.getString("tier");
        focus.put("found", Boolean.TRUE);
        focus.put("rank", Integer.valueOf(r));
        focus.put("rankCount", Integer.valueOf(count));
        focus.put("metricName", item.getString("metricName"));
        focus.put("runCount", Integer.valueOf(item.getIntValue("runCount")));
        focus.put("avgDurationMs", Integer.valueOf(avg));
        focus.put("maxDurationMs", Integer.valueOf(item.getIntValue("maxDurationMs")));
        focus.put("slowCount", Integer.valueOf(item.getIntValue("slowCount")));
        focus.put("tier", tier);
        focus.put("tierColor", tierColor(tier));
        focus.put("tierLabel", tierLabel(tier));
        focus.put("share", Double.valueOf(share));
        return focus;
    }

    /**
     * 热点下钻联动（纯函数，可单测）：热点排行（默认 TOP 10）→ 定位第 rank 名焦点指标 →
     * 该指标查询明细下钻（统计 + 明细 + 耗时趋势折线 SVG）。
     *
     * @param runs          查询历史（原序）
     * @param rankRaw       排行名次（可空——默认 1；非法 → 1；越界钳到最后一名）
     * @param drillLimitRaw 明细条数（可空——默认 20 · 上限 50）
     * @return {empty, rankCount, rank, focusMetric, focusFound, focus, drillLimit, metricCount, runCount,
     *          slowCount, hotspotSummaryLine, drill, hint, summaryLine}
     */
    public static JSONObject buildLink(List<JSONObject> runs, String rankRaw, String drillLimitRaw) {
        JSONObject hotspots = MetricHotspotRegistry.buildHotspots(runs, MetricHotspotRegistry.DEFAULT_LIMIT);
        List<JSONObject> items = itemList(hotspots.get("items"));
        int rankCount = items.size();
        int rank = normalizeRank(parseRank(rankRaw), rankCount);
        JSONObject focus = focusOf(items, rank);
        boolean found = Boolean.TRUE.equals(focus.get("found"));
        int drillLimit = parseDrillLimit(drillLimitRaw);
        JSONObject drill = null;
        if (found) {
            drill = MetricHistoryDrillRegistry.drill(runs, focus.getString("metricName"), drillLimit);
        }
        JSONObject out = new JSONObject();
        out.put("empty", Boolean.valueOf(!found));
        out.put("rankCount", Integer.valueOf(rankCount));
        out.put("rank", Integer.valueOf(rank));
        out.put("focusMetric", focus.getString("metricName"));
        out.put("focusFound", Boolean.valueOf(found));
        out.put("focus", focus);
        out.put("drillLimit", Integer.valueOf(drillLimit));
        out.put("metricCount", hotspots.get("metricCount"));
        out.put("runCount", hotspots.get("runCount"));
        out.put("slowCount", hotspots.get("slowCount"));
        out.put("hotspotSummaryLine", hotspots.getString("summaryLine"));
        out.put("drill", drill);
        out.put("hint", HINT);
        out.put("summaryLine", summaryOf(focus, drill, found));
        return out;
    }

    /**
     * 摘要行（纯函数，可单测）：无热点 → 「热点下钻：暂无指标查询历史」；
     * 有热点 → 「热点下钻：排行 #R X（平均 Ams）→ 查询明细 N 次 · 平均 Ams · 最大 Mms · 慢 >5s K 次」。
     */
    static String summaryOf(JSONObject focus, JSONObject drill, boolean found) {
        if (!found || focus == null) {
            return "热点下钻：暂无指标查询历史";
        }
        String name = focus.getString("metricName");
        int rank = focus.getIntValue("rank");
        int avg = focus.getIntValue("avgDurationMs");
        String prefix = "热点下钻：排行 #" + rank + " " + (name == null ? "" : name) + "（平均 " + avg + "ms）";
        if (drill == null || drill.getIntValue("runCount") <= 0) {
            return prefix + "→ 暂无查询明细";
        }
        return prefix + "→ 查询明细 " + drill.getIntValue("runCount") + " 次 · 平均 " + drill.getIntValue("avgDurationMs")
                + "ms · 最大 " + drill.getIntValue("maxDurationMs") + "ms · 慢 >5s " + drill.getIntValue("slowCount") + " 次";
    }

    /** 热点排行条列表转换（List 兼容；null 安全） */
    private static List<JSONObject> itemList(Object raw) {
        List<JSONObject> out = new ArrayList<JSONObject>();
        if (raw instanceof List) {
            for (Object item : (List<?>) raw) {
                if (item instanceof JSONObject) {
                    out.add((JSONObject) item);
                }
            }
        }
        return out;
    }

    private static String trim(String raw) {
        if (raw == null) {
            return null;
        }
        String t = raw.trim();
        return t.isEmpty() ? null : t;
    }
}