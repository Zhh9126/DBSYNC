package org.dbdatasync.biz.warehouse;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * Wave246 单测：指标慢查询热点排行（查询历史聚合 + 平均耗时分档 + 排行 SVG）。
 */
public class Wave246HotspotTest {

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

    @Test
    public void test01_statsAggregate() {
        List<JSONObject> stats = MetricHotspotRegistry.statsOf(runs(
                run("用户数", 1000L, 100), run("用户数", 2000L, 300), run("用户数", 3000L, 200)));
        assertEquals(1, stats.size());
        JSONObject s = stats.get(0);
        assertEquals("用户数", s.getString("metricName"));
        assertEquals(3, s.getIntValue("runCount"));
        assertEquals(600L, s.getLongValue("totalDurationMs"));
        assertEquals(200, s.getIntValue("avgDurationMs"));
        assertEquals(300, s.getIntValue("maxDurationMs"));
        assertEquals(100, s.getIntValue("minDurationMs"));
        assertEquals(200, s.getIntValue("lastDurationMs"));
        assertEquals(3000L, s.getLongValue("lastExecutedAt"));
        assertEquals("r-用户数-3000", s.getString("lastRunId"));
        assertEquals(3, s.getIntValue("fastCount"));
        assertEquals(0, s.getIntValue("mediumCount"));
        assertEquals(0, s.getIntValue("slowCount"));
        assertEquals("FAST", s.getString("tier"));
    }

    @Test
    public void test02_tierCounts() {
        List<JSONObject> stats = MetricHotspotRegistry.statsOf(runs(
                run("m", 1L, 1000), run("m", 2L, 1001), run("m", 3L, 5000), run("m", 4L, 5001)));
        JSONObject s = stats.get(0);
        assertEquals(1, s.getIntValue("fastCount"));
        assertEquals(2, s.getIntValue("mediumCount"));
        assertEquals(1, s.getIntValue("slowCount"));
        assertEquals("MEDIUM", s.getString("tier"));
    }

    @Test
    public void test03_rankOrder() {
        List<JSONObject> stats = MetricHotspotRegistry.statsOf(runs(
                run("b", 1L, 300), run("a", 1L, 700), run("c", 1L, 700), run("d", 1L, 100), run("d", 2L, 100), run("d", 3L, 100)));
        List<JSONObject> ranked = MetricHotspotRegistry.rank(stats);
        assertEquals(4, ranked.size());
        // a 与 c 同平均 700 → 同次数 1 → 名称升序 a < c；d 平均 100 但次数 3 —— 平均优先仍排后
        assertEquals("a", ranked.get(0).getString("metricName"));
        assertEquals("c", ranked.get(1).getString("metricName"));
        assertEquals("b", ranked.get(2).getString("metricName"));
        assertEquals("d", ranked.get(3).getString("metricName"));
    }

    @Test
    public void test04_rankSameAvgRunCountWins() {
        List<JSONObject> stats = MetricHotspotRegistry.statsOf(runs(
                run("x", 1L, 400), run("y", 1L, 400), run("y", 2L, 400)));
        List<JSONObject> ranked = MetricHotspotRegistry.rank(stats);
        assertEquals("y", ranked.get(0).getString("metricName"));
        assertEquals("x", ranked.get(1).getString("metricName"));
    }

    @Test
    public void test05_limitNormalizeAndParse() {
        assertEquals(10, MetricHotspotRegistry.normalizeLimit(0));
        assertEquals(10, MetricHotspotRegistry.normalizeLimit(-3));
        assertEquals(5, MetricHotspotRegistry.normalizeLimit(5));
        assertEquals(50, MetricHotspotRegistry.normalizeLimit(999));
        assertEquals(10, MetricHotspotRegistry.parseLimit(null));
        assertEquals(10, MetricHotspotRegistry.parseLimit("  "));
        assertEquals(10, MetricHotspotRegistry.parseLimit("abc"));
        assertEquals(3, MetricHotspotRegistry.parseLimit("3"));
        assertEquals(50, MetricHotspotRegistry.parseLimit("100"));
    }

    @Test
    public void test06_buildHotspotsTopN() {
        List<JSONObject> list = new ArrayList<JSONObject>();
        for (int i = 1; i <= 12; i++) {
            list.add(run("m" + i, (long) i, i * 100));
        }
        JSONObject out = MetricHotspotRegistry.buildHotspots(list, 3);
        assertEquals(3, out.getIntValue("limit"));
        assertEquals(12, out.getIntValue("total"));
        assertEquals(12, out.getIntValue("metricCount"));
        assertEquals(12, out.getIntValue("runCount"));
        JSONArray items = out.getJSONArray("items");
        assertEquals(3, items.size());
        assertEquals("m12", items.getJSONObject(0).getString("metricName"));
        assertEquals(1, items.getJSONObject(0).getIntValue("rank"));
        assertEquals("m11", items.getJSONObject(1).getString("metricName"));
        assertEquals("m10", items.getJSONObject(2).getString("metricName"));
        assertEquals(3, items.getJSONObject(2).getIntValue("rank"));
        assertFalse(out.getBooleanValue("empty"));
    }

    @Test
    public void test07_buildHotspotsSummaryTotalsAll() {
        List<JSONObject> list = runs(run("slow", 1L, 7000), run("fast", 1L, 700), run("fast", 2L, 800));
        JSONObject out = MetricHotspotRegistry.buildHotspots(list, 1);
        assertEquals(1, out.getJSONArray("items").size());
        assertEquals(2, out.getIntValue("metricCount"));
        assertEquals(3, out.getIntValue("runCount"));
        assertEquals(2, out.getIntValue("fastCount"));
        assertEquals(0, out.getIntValue("mediumCount"));
        assertEquals(1, out.getIntValue("slowCount"));
        assertEquals(8500L, out.getLongValue("totalDurationMs"));
        assertEquals("指标慢查询热点：指标 2 个 · 执行 3 次 · 最慢 slow（平均 7000ms）· 慢 >5s 1 次",
                out.getString("summaryLine"));
    }

    @Test
    public void test08_emptyPlaceholder() {
        JSONObject out = MetricHotspotRegistry.buildHotspots(new ArrayList<JSONObject>(), 10);
        assertTrue(out.getBooleanValue("empty"));
        assertEquals(0, out.getIntValue("metricCount"));
        assertEquals(0, out.getIntValue("runCount"));
        assertEquals(0, out.getIntValue("rows"));
        assertEquals("指标慢查询热点：暂无指标查询历史", out.getString("summaryLine"));
        String svg = out.getString("svg");
        assertTrue(svg.startsWith("<svg xmlns"));
        assertTrue(svg.contains("暂无指标查询历史"));
        assertEquals(200, out.getIntValue("height"));
        assertEquals(660, out.getIntValue("width"));
    }

    @Test
    public void test09_nullInputsSafe() {
        JSONObject out = MetricHotspotRegistry.buildHotspots(null, 0);
        assertTrue(out.getBooleanValue("empty"));
        assertEquals("指标慢查询热点：暂无指标查询历史", out.getString("summaryLine"));
        List<JSONObject> stats = MetricHotspotRegistry.statsOf(null);
        assertNotNull(stats);
        assertEquals(0, stats.size());
        assertNotNull(MetricHotspotRegistry.rank(null));
        assertEquals(0, MetricHotspotRegistry.rank(null).size());
    }

    @Test
    public void test10_missingNameAndDuration() {
        List<JSONObject> list = new ArrayList<JSONObject>();
        list.add(null);
        JSONObject noName = new JSONObject();
        noName.put("durationMs", 500);
        list.add(noName);
        JSONObject noDur = new JSONObject();
        noDur.put("metricName", "无耗时");
        noDur.put("executedAt", 100L);
        list.add(noDur);
        list.add(run("负耗时", 100L, -50));
        list.add(run("非数字", 100L, "abc"));
        List<JSONObject> stats = MetricHotspotRegistry.statsOf(list);
        assertEquals(3, stats.size());
        JSONObject s = stats.get(0);
        assertEquals("无耗时", s.getString("metricName"));
        assertEquals(0, s.getIntValue("avgDurationMs"));
        assertEquals("FAST", s.getString("tier"));
        assertEquals("负耗时", stats.get(1).getString("metricName"));
        assertEquals(0, stats.get(1).getIntValue("avgDurationMs"));
        assertEquals("非数字", stats.get(2).getString("metricName"));
        assertEquals(0, stats.get(2).getIntValue("avgDurationMs"));
    }

    @Test
    public void test11_lastByMaxExecutedAt() {
        List<JSONObject> stats = MetricHotspotRegistry.statsOf(runs(
                run("m", 500L, 900), run("m", 2000L, 120), run("m", 1000L, 400)));
        JSONObject s = stats.get(0);
        assertEquals(2000L, s.getLongValue("lastExecutedAt"));
        assertEquals(120, s.getIntValue("lastDurationMs"));
        assertEquals("r-m-2000", s.getString("lastRunId"));
        assertEquals(3, s.getIntValue("runCount"));
    }

    @Test
    public void test12_svgStructureAndTiers() {
        List<JSONObject> list = runs(run("慢指标", 1L, 8000), run("中指标", 1L, 3000), run("快指标", 1L, 200));
        JSONObject out = MetricHotspotRegistry.buildHotspots(list, 10);
        String svg = out.getString("svg");
        assertTrue(svg.startsWith("<svg xmlns=\"http://www.w3.org/2000/svg\""));
        assertTrue(svg.contains("指标慢查询热点排行（指标 3 个 · 执行 3 次 · 慢 &gt;5s 1 次）"));
        assertEquals(3, out.getIntValue("rows"));
        // 首名条形宽 = 280.0（占自身比例 100%）
        assertTrue(svg.contains("width=\"280.0\""));
        // 三档色均出现（条形 + 图例）
        assertTrue(svg.contains(MetricHotspotRegistry.SLOW_COLOR));
        assertTrue(svg.contains(MetricHotspotRegistry.MEDIUM_COLOR));
        assertTrue(svg.contains(MetricHotspotRegistry.FAST_COLOR));
        // 图例三项
        assertTrue(svg.contains("平均快 ≤1s"));
        assertTrue(svg.contains("平均中 ≤5s"));
        assertTrue(svg.contains("平均慢 &gt;5s"));
        // 悬浮提示
        assertTrue(svg.contains("<title>慢指标：平均 8000ms · 1 次 · 最大 8000ms · 慢 1 次</title>"));
        // 高度 = 48 + 3*34 + 36 = 186 → 最小 200
        assertEquals(200, out.getIntValue("height"));
    }

    @Test
    public void test13_svgHeightGrows() {
        List<JSONObject> list = new ArrayList<JSONObject>();
        for (int i = 1; i <= 8; i++) {
            list.add(run("m" + i, (long) i, i * 100));
        }
        JSONObject out = MetricHotspotRegistry.buildHotspots(list, 10);
        assertEquals(8, out.getIntValue("rows"));
        // 48 + 8*34 + 36 = 356
        assertEquals(356, out.getIntValue("height"));
    }

    @Test
    public void test14_xmlEscapeAndTruncate() {
        List<JSONObject> list = runs(run("<b>&\"x\"</b>", 1L, 600));
        JSONObject out = MetricHotspotRegistry.buildHotspots(list, 10);
        String svg = out.getString("svg");
        assertFalse(svg.contains("<b>"));
        assertTrue(svg.contains("&lt;b&gt;&amp;"));
        // 长名称截断（16 字符封顶——15 + …）
        StringBuilder longName = new StringBuilder();
        for (int i = 0; i < 30; i++) {
            longName.append('长');
        }
        JSONObject out2 = MetricHotspotRegistry.buildHotspots(runs(run(longName.toString(), 1L, 600)), 10);
        assertTrue(out2.getString("svg").contains("长…"));
        assertFalse(out2.getString("svg").contains(longName.toString()));
        assertEquals("长…", MetricLineageSvgRegistry.truncate(longName.toString(), 16).substring(14));
    }

    @Test
    public void test15_noMutationOfInput() {
        JSONObject r1 = run("a", 1L, 100);
        JSONObject r2 = run("a", 2L, 200);
        List<JSONObject> list = runs(r1, r2);
        List<JSONObject> stats = MetricHotspotRegistry.statsOf(list);
        List<JSONObject> ranked = MetricHotspotRegistry.rank(stats);
        JSONObject built = MetricHotspotRegistry.buildHotspots(list, 10);
        assertEquals(1, ranked.size());
        assertFalse(stats.get(0).containsKey("rank"));
        assertEquals(1, built.getJSONArray("items").size());
        assertEquals("r-a-1", r1.getString("runId"));
        assertEquals(100, r1.getIntValue("durationMs"));
        assertEquals(2, list.size());
    }

    @Test
    public void test16_speedBoundaries() {
        assertEquals("FAST", MetricHotspotRegistry.speedOf(1000));
        assertEquals("MEDIUM", MetricHotspotRegistry.speedOf(1001));
        assertEquals("MEDIUM", MetricHotspotRegistry.speedOf(5000));
        assertEquals("SLOW", MetricHotspotRegistry.speedOf(5001));
        assertEquals("UNKNOWN", MetricHotspotRegistry.speedOf(-1));
        assertEquals(MetricHotspotRegistry.FAST_COLOR, MetricHotspotRegistry.tierColor("FAST"));
        assertEquals(MetricHotspotRegistry.MEDIUM_COLOR, MetricHotspotRegistry.tierColor("MEDIUM"));
        assertEquals(MetricHotspotRegistry.SLOW_COLOR, MetricHotspotRegistry.tierColor("SLOW"));
        assertEquals(MetricHotspotRegistry.UNKNOWN_COLOR, MetricHotspotRegistry.tierColor("其他"));
        assertEquals("#059669", MetricHotspotRegistry.FAST_COLOR);
        assertEquals("#ca8a04", MetricHotspotRegistry.MEDIUM_COLOR);
        assertEquals("#b91c1c", MetricHotspotRegistry.SLOW_COLOR);
    }
}
