package org.dbdatasync.biz.warehouse;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Wave248 单测：指标热点下钻联动（慢查询热点排行 → 第 rank 名指标查询明细 + 耗时趋势折线）。
 */
public class Wave248HotspotDrillTest {

    private static JSONObject run(String name, long at, Object durationMs) {
        JSONObject r = new JSONObject();
        r.put("metricName", name);
        r.put("runId", "r-" + name + "-" + at);
        r.put("executedAt", at);
        r.put("durationMs", durationMs);
        r.put("rowCount", 1);
        return r;
    }

    private static List<JSONObject> runs(JSONObject... arr) {
        return new ArrayList<JSONObject>(Arrays.asList(arr));
    }

    private static JSONObject item(String name, int avg, int rc, int max, int slow, String tier) {
        JSONObject o = new JSONObject();
        o.put("metricName", name);
        o.put("avgDurationMs", avg);
        o.put("runCount", rc);
        o.put("maxDurationMs", max);
        o.put("slowCount", slow);
        o.put("tier", tier);
        return o;
    }

    private static List<JSONObject> threeItems() {
        return runs(item("慢指标A", 8000, 1, 8000, 1, "SLOW"),
                item("中指标B", 2000, 1, 2000, 0, "MEDIUM"),
                item("快指标C", 200, 1, 200, 0, "FAST"));
    }

    private static List<JSONObject> residentRuns() {
        return runs(
                run("用户数", 1000L, 217), run("用户数", 2000L, 314), run("用户数", 3000L, 335),
                run("用户数占比", 4000L, 246), run("用户数占比", 5000L, 309), run("用户数占比", 6000L, 320));
    }

    private static int countOf(String s, String sub) {
        int c = 0;
        int i = 0;
        while (true) {
            int j = s.indexOf(sub, i);
            if (j < 0) {
                return c;
            }
            c++;
            i = j + sub.length();
        }
    }

    @Test
    public void test01_parseRank() {
        assertEquals(1, MetricHotspotDrillRegistry.parseRank(null));
        assertEquals(1, MetricHotspotDrillRegistry.parseRank(""));
        assertEquals(1, MetricHotspotDrillRegistry.parseRank("   "));
        assertEquals(1, MetricHotspotDrillRegistry.parseRank("abc"));
        assertEquals(1, MetricHotspotDrillRegistry.parseRank("0"));
        assertEquals(1, MetricHotspotDrillRegistry.parseRank("-5"));
        assertEquals(3, MetricHotspotDrillRegistry.parseRank("3"));
        assertEquals(2, MetricHotspotDrillRegistry.parseRank(" 2 "));
    }

    @Test
    public void test02_normalizeRank() {
        assertEquals(0, MetricHotspotDrillRegistry.normalizeRank(1, 0));
        assertEquals(0, MetricHotspotDrillRegistry.normalizeRank(3, -1));
        assertEquals(1, MetricHotspotDrillRegistry.normalizeRank(0, 2));
        assertEquals(1, MetricHotspotDrillRegistry.normalizeRank(-2, 2));
        assertEquals(2, MetricHotspotDrillRegistry.normalizeRank(2, 2));
        assertEquals(2, MetricHotspotDrillRegistry.normalizeRank(9, 2));
        assertEquals(1, MetricHotspotDrillRegistry.normalizeRank(1, 3));
        assertEquals(3, MetricHotspotDrillRegistry.normalizeRank(5, 3));
    }

    @Test
    public void test03_parseDrillLimit() {
        assertEquals(20, MetricHotspotDrillRegistry.DEFAULT_DRILL_LIMIT);
        assertEquals(50, MetricHotspotDrillRegistry.MAX_DRILL_LIMIT);
        assertEquals(MetricHistoryDrillRegistry.DEFAULT_LIMIT, MetricHotspotDrillRegistry.DEFAULT_DRILL_LIMIT);
        assertEquals(MetricHistoryDrillRegistry.MAX_LIMIT, MetricHotspotDrillRegistry.MAX_DRILL_LIMIT);
        assertEquals(20, MetricHotspotDrillRegistry.parseDrillLimit(null));
        assertEquals(20, MetricHotspotDrillRegistry.parseDrillLimit("abc"));
        assertEquals(20, MetricHotspotDrillRegistry.parseDrillLimit("0"));
        assertEquals(20, MetricHotspotDrillRegistry.parseDrillLimit("-1"));
        assertEquals(5, MetricHotspotDrillRegistry.parseDrillLimit(" 5 "));
        assertEquals(50, MetricHotspotDrillRegistry.parseDrillLimit("99"));
    }

    @Test
    public void test04_focusOfTop1() {
        JSONObject f = MetricHotspotDrillRegistry.focusOf(threeItems(), 1);
        assertEquals(Boolean.TRUE, f.get("found"));
        assertEquals(1, f.getIntValue("rank"));
        assertEquals(3, f.getIntValue("rankCount"));
        assertEquals("慢指标A", f.getString("metricName"));
        assertEquals(1, f.getIntValue("runCount"));
        assertEquals(8000, f.getIntValue("avgDurationMs"));
        assertEquals(8000, f.getIntValue("maxDurationMs"));
        assertEquals(1, f.getIntValue("slowCount"));
        assertEquals("SLOW", f.getString("tier"));
        assertEquals(MetricHotspotRegistry.SLOW_COLOR, f.getString("tierColor"));
        assertEquals("慢 >5s", f.getString("tierLabel"));
        assertEquals(100.0, f.getDoubleValue("share"), 0.0001);
    }

    @Test
    public void test05_focusOfSecondShare() {
        JSONObject f = MetricHotspotDrillRegistry.focusOf(threeItems(), 2);
        assertEquals(Boolean.TRUE, f.get("found"));
        assertEquals(2, f.getIntValue("rank"));
        assertEquals("中指标B", f.getString("metricName"));
        assertEquals("MEDIUM", f.getString("tier"));
        assertEquals(MetricHotspotRegistry.MEDIUM_COLOR, f.getString("tierColor"));
        assertEquals("中 ≤5s", f.getString("tierLabel"));
        assertEquals(25.0, f.getDoubleValue("share"), 0.0001);
    }

    @Test
    public void test06_focusOfClampAndEmpty() {
        JSONObject clamped = MetricHotspotDrillRegistry.focusOf(threeItems(), 99);
        assertEquals(3, clamped.getIntValue("rank"));
        assertEquals("快指标C", clamped.getString("metricName"));
        assertEquals("FAST", clamped.getString("tier"));
        assertEquals("快 ≤1s", clamped.getString("tierLabel"));
        assertEquals(2.5, clamped.getDoubleValue("share"), 0.0001);
        JSONObject zero = MetricHotspotDrillRegistry.focusOf(threeItems(), 0);
        assertEquals(1, zero.getIntValue("rank"));
        assertEquals("慢指标A", zero.getString("metricName"));
        JSONObject none = MetricHotspotDrillRegistry.focusOf(null, 1);
        assertEquals(Boolean.FALSE, none.get("found"));
        assertEquals(0, none.getIntValue("rank"));
        assertEquals(0, none.getIntValue("rankCount"));
        assertNull(none.getString("metricName"));
        JSONObject emptyList = MetricHotspotDrillRegistry.focusOf(new ArrayList<JSONObject>(), 2);
        assertEquals(Boolean.FALSE, emptyList.get("found"));
    }

    @Test
    public void test07_focusOfZeroTopAvg() {
        List<JSONObject> items = runs(item("零耗时", 0, 2, 0, 0, "FAST"), item("次名", 0, 1, 0, 0, "FAST"));
        JSONObject f = MetricHotspotDrillRegistry.focusOf(items, 2);
        assertEquals(Boolean.TRUE, f.get("found"));
        assertEquals(0.0, f.getDoubleValue("share"), 0.0001);
    }

    @Test
    public void test08_buildLinkEmpty() {
        JSONObject out = MetricHotspotDrillRegistry.buildLink(null, null, null);
        assertEquals(Boolean.TRUE, out.get("empty"));
        assertEquals(Boolean.FALSE, out.get("focusFound"));
        assertEquals(0, out.getIntValue("rank"));
        assertEquals(0, out.getIntValue("rankCount"));
        assertNull(out.get("drill"));
        assertNull(out.getString("focusMetric"));
        assertEquals(20, out.getIntValue("drillLimit"));
        assertEquals("热点下钻：暂无指标查询历史", out.getString("summaryLine"));
        assertEquals("指标慢查询热点：暂无指标查询历史", out.getString("hotspotSummaryLine"));
        assertEquals(MetricHotspotDrillRegistry.HINT, out.getString("hint"));
        JSONObject emptyRuns = MetricHotspotDrillRegistry.buildLink(new ArrayList<JSONObject>(), "2", "5");
        assertEquals(Boolean.TRUE, emptyRuns.get("empty"));
        assertNull(emptyRuns.get("drill"));
        assertEquals("热点下钻：暂无指标查询历史", emptyRuns.getString("summaryLine"));
    }

    @Test
    public void test09_buildLinkDefaultTop1() {
        JSONObject out = MetricHotspotDrillRegistry.buildLink(residentRuns(), null, null);
        assertEquals(Boolean.FALSE, out.get("empty"));
        assertEquals(Boolean.TRUE, out.get("focusFound"));
        assertEquals(1, out.getIntValue("rank"));
        assertEquals(2, out.getIntValue("rankCount"));
        assertEquals("用户数占比", out.getString("focusMetric"));
        assertEquals(2, out.getIntValue("metricCount"));
        assertEquals(6, out.getIntValue("runCount"));
        assertEquals(0, out.getIntValue("slowCount"));
        assertEquals("指标慢查询热点：指标 2 个 · 执行 6 次 · 最慢 用户数占比（平均 292ms）· 慢 >5s 0 次", out.getString("hotspotSummaryLine"));
        JSONObject drill = out.getJSONObject("drill");
        assertNotNull(drill);
        assertEquals("用户数占比", drill.getString("metricName"));
        assertEquals(3, drill.getIntValue("runCount"));
        assertEquals(292, drill.getIntValue("avgDurationMs"));
        assertEquals(320, drill.getIntValue("maxDurationMs"));
        assertEquals(246, drill.getIntValue("minDurationMs"));
        assertEquals(0, drill.getIntValue("slowCount"));
        assertTrue(drill.getString("svg").startsWith("<svg xmlns"));
        JSONObject focus = out.getJSONObject("focus");
        assertEquals("FAST", focus.getString("tier"));
        assertEquals(100.0, focus.getDoubleValue("share"), 0.0001);
        assertEquals("热点下钻：排行 #1 用户数占比（平均 292ms）→ 查询明细 3 次 · 平均 292ms · 最大 320ms · 慢 >5s 0 次", out.getString("summaryLine"));
    }

    @Test
    public void test10_buildLinkRank2() {
        JSONObject out = MetricHotspotDrillRegistry.buildLink(residentRuns(), "2", null);
        assertEquals(2, out.getIntValue("rank"));
        assertEquals("用户数", out.getString("focusMetric"));
        JSONObject drill = out.getJSONObject("drill");
        assertEquals("用户数", drill.getString("metricName"));
        assertEquals(3, drill.getIntValue("runCount"));
        assertEquals(289, drill.getIntValue("avgDurationMs"));
        assertEquals(335, drill.getIntValue("maxDurationMs"));
        assertEquals(217, drill.getIntValue("minDurationMs"));
        JSONObject focus = out.getJSONObject("focus");
        assertEquals(99.0, focus.getDoubleValue("share"), 0.0001);
        assertEquals("热点下钻：排行 #2 用户数（平均 289ms）→ 查询明细 3 次 · 平均 289ms · 最大 335ms · 慢 >5s 0 次", out.getString("summaryLine"));
    }

    @Test
    public void test11_buildLinkRankInvalidAndClamp() {
        JSONObject invalid = MetricHotspotDrillRegistry.buildLink(residentRuns(), "abc", null);
        assertEquals(1, invalid.getIntValue("rank"));
        assertEquals("用户数占比", invalid.getString("focusMetric"));
        JSONObject negative = MetricHotspotDrillRegistry.buildLink(residentRuns(), "-3", null);
        assertEquals(1, negative.getIntValue("rank"));
        JSONObject clamped = MetricHotspotDrillRegistry.buildLink(residentRuns(), "99", null);
        assertEquals(2, clamped.getIntValue("rank"));
        assertEquals("用户数", clamped.getString("focusMetric"));
        JSONObject blank = MetricHotspotDrillRegistry.buildLink(residentRuns(), "  ", null);
        assertEquals(1, blank.getIntValue("rank"));
    }

    @Test
    public void test12_buildLinkDrillLimit() {
        JSONObject one = MetricHotspotDrillRegistry.buildLink(residentRuns(), "1", "1");
        assertEquals(1, one.getIntValue("drillLimit"));
        JSONObject drillOne = one.getJSONObject("drill");
        assertEquals(1, drillOne.getIntValue("limit"));
        assertEquals(1, drillOne.getJSONArray("items").size());
        JSONObject bad = MetricHotspotDrillRegistry.buildLink(residentRuns(), "1", "abc");
        assertEquals(20, bad.getIntValue("drillLimit"));
        assertEquals(20, bad.getJSONObject("drill").getIntValue("limit"));
        JSONObject capped = MetricHotspotDrillRegistry.buildLink(residentRuns(), "1", "99");
        assertEquals(50, capped.getIntValue("drillLimit"));
        assertEquals(50, capped.getJSONObject("drill").getIntValue("limit"));
    }

    @Test
    public void test13_buildLinkSlowFocus() {
        List<JSONObject> data = runs(run("慢指标A", 1000L, 8000), run("中指标B", 2000L, 2000), run("快指标C", 3000L, 200));
        JSONObject out = MetricHotspotDrillRegistry.buildLink(data, null, null);
        assertEquals(3, out.getIntValue("rankCount"));
        assertEquals("慢指标A", out.getString("focusMetric"));
        JSONObject focus = out.getJSONObject("focus");
        assertEquals("SLOW", focus.getString("tier"));
        assertEquals(MetricHotspotRegistry.SLOW_COLOR, focus.getString("tierColor"));
        assertEquals("慢 >5s", focus.getString("tierLabel"));
        assertEquals(1, out.getIntValue("slowCount"));
        assertEquals("热点下钻：排行 #1 慢指标A（平均 8000ms）→ 查询明细 1 次 · 平均 8000ms · 最大 8000ms · 慢 >5s 1 次", out.getString("summaryLine"));
        JSONObject second = MetricHotspotDrillRegistry.buildLink(data, "2", null);
        assertEquals("中指标B", second.getString("focusMetric"));
        assertEquals("MEDIUM", second.getJSONObject("focus").getString("tier"));
        assertEquals(MetricHotspotRegistry.MEDIUM_COLOR, second.getJSONObject("focus").getString("tierColor"));
        JSONObject third = MetricHotspotDrillRegistry.buildLink(data, "3", null);
        assertEquals("快指标C", third.getString("focusMetric"));
        assertEquals("FAST", third.getJSONObject("focus").getString("tier"));
    }

    @Test
    public void test14_buildLinkDoesNotMutateInputs() {
        List<JSONObject> data = residentRuns();
        String before = JSON.toJSONString(data);
        MetricHotspotDrillRegistry.buildLink(data, "1", null);
        MetricHotspotDrillRegistry.buildLink(data, "2", "5");
        assertEquals(before, JSON.toJSONString(data));
    }

    @Test
    public void test15_hotspotSvgDrillable() {
        List<JSONObject> data = runs(run("慢指标A", 1000L, 8000), run("中指标B", 2000L, 2000), run("快指标C", 3000L, 200));
        JSONObject hotspots = MetricHotspotRegistry.buildHotspots(data, 10);
        String svg = hotspots.getString("svg");
        assertTrue(svg.contains("点击条形下钻"));
        assertEquals(6, countOf(svg, "class=\"wh-hotspot-bar\""));
        assertEquals(2, countOf(svg, "data-rank=\"1\""));
        assertEquals(2, countOf(svg, "data-rank=\"2\""));
        assertEquals(2, countOf(svg, "data-rank=\"3\""));
        assertEquals(6, countOf(svg, "style=\"cursor:pointer\""));
        JSONObject emptyHotspots = MetricHotspotRegistry.buildHotspots(new ArrayList<JSONObject>(), 10);
        String emptySvg = emptyHotspots.getString("svg");
        assertFalse(emptySvg.contains("wh-hotspot-bar"));
        assertFalse(emptySvg.contains("data-rank"));
        assertTrue(emptySvg.contains("暂无指标查询历史"));
    }

    @Test
    public void test16_summaryOfNullDrillAndHelpers() {
        JSONObject focus = MetricHotspotDrillRegistry.focusOf(threeItems(), 2);
        assertEquals("热点下钻：排行 #2 中指标B（平均 2000ms）→ 暂无查询明细",
                MetricHotspotDrillRegistry.summaryOf(focus, null, true));
        assertEquals("热点下钻：暂无指标查询历史", MetricHotspotDrillRegistry.summaryOf(null, null, false));
        JSONObject zeroDrill = new JSONObject();
        zeroDrill.put("runCount", Integer.valueOf(0));
        assertEquals("热点下钻：排行 #1 慢指标A（平均 8000ms）→ 暂无查询明细",
                MetricHotspotDrillRegistry.summaryOf(MetricHotspotDrillRegistry.focusOf(threeItems(), 1), zeroDrill, true));
        assertEquals(MetricHotspotRegistry.UNKNOWN_COLOR, MetricHotspotDrillRegistry.tierColor("X"));
        assertEquals("未知", MetricHotspotDrillRegistry.tierLabel("X"));
        assertEquals("点击排行条形下钻该指标查询明细", MetricHotspotDrillRegistry.HINT);
    }
}