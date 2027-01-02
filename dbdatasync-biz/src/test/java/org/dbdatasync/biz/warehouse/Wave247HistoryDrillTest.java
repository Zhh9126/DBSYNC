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
 * Wave247 单测：指标查询历史明细下钻（单指标筛选 + 统计 + 明细清单 + 耗时趋势折线 SVG）。
 */
public class Wave247HistoryDrillTest {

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
    public void test01_matchRunsIgnoreCaseAndBlank() {
        List<JSONObject> all = runs(run("用户数", 1L, 100), run("用户数占比", 2L, 200),
                run(" user ", 3L, 300));
        List<JSONObject> hit = MetricHistoryDrillRegistry.matchRuns(all, "  用户数 ");
        assertEquals(1, hit.size());
        assertEquals("用户数", hit.get(0).getString("metricName"));
        List<JSONObject> ci = MetricHistoryDrillRegistry.matchRuns(runs(run("Users", 1L, 10)), "users");
        assertEquals(1, ci.size());
        assertEquals(3, MetricHistoryDrillRegistry.matchRuns(all, null).size());
        assertEquals(3, MetricHistoryDrillRegistry.matchRuns(all, "   ").size());
        assertEquals(0, MetricHistoryDrillRegistry.matchRuns(null, "x").size());
    }

    @Test
    public void test02_chronologicalAndNewestFirst() {
        List<JSONObject> all = runs(run("m", 3000L, 30), run("m", 1000L, 10), run("m", 2000L, 20));
        List<JSONObject> asc = MetricHistoryDrillRegistry.chronological(all);
        assertEquals(1000L, asc.get(0).getLongValue("executedAt"));
        assertEquals(3000L, asc.get(2).getLongValue("executedAt"));
        List<JSONObject> desc = MetricHistoryDrillRegistry.newestFirst(all);
        assertEquals(3000L, desc.get(0).getLongValue("executedAt"));
        assertEquals(1000L, desc.get(2).getLongValue("executedAt"));
        List<JSONObject> nulls = new ArrayList<JSONObject>();
        nulls.add(null);
        assertEquals(0, MetricHistoryDrillRegistry.chronological(nulls).size());
        assertEquals(0, MetricHistoryDrillRegistry.newestFirst(null).size());
    }

    @Test
    public void test03_limitNormalizeAndParse() {
        assertEquals(20, MetricHistoryDrillRegistry.DEFAULT_LIMIT);
        assertEquals(50, MetricHistoryDrillRegistry.MAX_LIMIT);
        assertEquals(20, MetricHistoryDrillRegistry.normalizeLimit(0));
        assertEquals(20, MetricHistoryDrillRegistry.normalizeLimit(-3));
        assertEquals(5, MetricHistoryDrillRegistry.normalizeLimit(5));
        assertEquals(50, MetricHistoryDrillRegistry.normalizeLimit(99));
        assertEquals(20, MetricHistoryDrillRegistry.parseLimit(null));
        assertEquals(20, MetricHistoryDrillRegistry.parseLimit("abc"));
        assertEquals(20, MetricHistoryDrillRegistry.parseLimit("  "));
        assertEquals(20, MetricHistoryDrillRegistry.parseLimit("-1"));
        assertEquals(3, MetricHistoryDrillRegistry.parseLimit(" 3 "));
        assertEquals(50, MetricHistoryDrillRegistry.parseLimit("99"));
    }

    @Test
    public void test04_speedOfBoundaries() {
        assertEquals("FAST", MetricHistoryDrillRegistry.speedOf(0));
        assertEquals("FAST", MetricHistoryDrillRegistry.speedOf(1000));
        assertEquals("MEDIUM", MetricHistoryDrillRegistry.speedOf(1001));
        assertEquals("MEDIUM", MetricHistoryDrillRegistry.speedOf(5000));
        assertEquals("SLOW", MetricHistoryDrillRegistry.speedOf(5001));
        assertEquals("UNKNOWN", MetricHistoryDrillRegistry.speedOf(-1));
        assertEquals(MetricHistoryDrillRegistry.FAST_COLOR, MetricHistoryDrillRegistry.tierColor("FAST"));
        assertEquals(MetricHistoryDrillRegistry.MEDIUM_COLOR, MetricHistoryDrillRegistry.tierColor("MEDIUM"));
        assertEquals(MetricHistoryDrillRegistry.SLOW_COLOR, MetricHistoryDrillRegistry.tierColor("SLOW"));
        assertEquals(MetricHistoryDrillRegistry.UNKNOWN_COLOR, MetricHistoryDrillRegistry.tierColor(null));
        assertEquals("快 ≤1s", MetricHistoryDrillRegistry.speedLabel("FAST"));
        assertEquals("中 ≤5s", MetricHistoryDrillRegistry.speedLabel("MEDIUM"));
        assertEquals("慢 >5s", MetricHistoryDrillRegistry.speedLabel("SLOW"));
        assertEquals("未知", MetricHistoryDrillRegistry.speedLabel("X"));
    }

    @Test
    public void test05_drillStats() {
        JSONObject out = MetricHistoryDrillRegistry.drill(runs(
                run("用户数", 1000L, 100), run("用户数", 2000L, 200), run("用户数", 3000L, 300),
                run("其他", 1500L, 9000)), "用户数", 20);
        assertEquals("用户数", out.getString("metricName"));
        assertEquals(3, out.getIntValue("runCount"));
        assertEquals(600L, out.getLongValue("totalDurationMs"));
        assertEquals(200, out.getIntValue("avgDurationMs"));
        assertEquals(300, out.getIntValue("maxDurationMs"));
        assertEquals(100, out.getIntValue("minDurationMs"));
        assertEquals(3, out.getIntValue("fastCount"));
        assertEquals(0, out.getIntValue("mediumCount"));
        assertEquals(0, out.getIntValue("slowCount"));
        assertEquals("FAST", out.getString("tier"));
        assertFalse(out.getBooleanValue("empty"));
        assertEquals(3, out.getIntValue("points"));
    }

    @Test
    public void test06_drillItemsNewestFirstAndTruncated() {
        JSONObject out = MetricHistoryDrillRegistry.drill(runs(
                run("m", 1000L, 100), run("m", 3000L, 7000), run("m", 2000L, 2000)), "m", 2);
        JSONArray items = out.getJSONArray("items");
        assertEquals(2, items.size());
        JSONObject first = items.getJSONObject(0);
        assertEquals(1, first.getIntValue("seq"));
        assertEquals(3000L, first.getLongValue("executedAt"));
        assertEquals(7000, first.getIntValue("durationMs"));
        assertEquals("SLOW", first.getString("tier"));
        assertEquals("r-m-3000", first.getString("runId"));
        JSONObject second = items.getJSONObject(1);
        assertEquals(2, second.getIntValue("seq"));
        assertEquals(2000L, second.getLongValue("executedAt"));
        assertEquals("MEDIUM", second.getString("tier"));
        // 统计基于全量（非 limit 截断）
        assertEquals(3, out.getIntValue("runCount"));
        assertEquals(3, out.getIntValue("points"));
        assertEquals(1, out.getIntValue("fastCount"));
        assertEquals(1, out.getIntValue("mediumCount"));
        assertEquals(1, out.getIntValue("slowCount"));
        assertEquals(2, out.getIntValue("limit"));
    }

    @Test
    public void test07_emptyNoHistory() {
        JSONObject out = MetricHistoryDrillRegistry.drill(runs(), null, 20);
        assertTrue(out.getBooleanValue("empty"));
        assertEquals(0, out.getIntValue("runCount"));
        assertEquals(0, out.getIntValue("avgDurationMs"));
        assertEquals(0, out.getIntValue("maxDurationMs"));
        assertEquals(0, out.getIntValue("minDurationMs"));
        assertEquals("UNKNOWN", out.getString("tier"));
        assertEquals(0, out.getIntValue("points"));
        assertEquals("查询明细下钻：暂无指标查询历史", out.getString("summaryLine"));
        String svg = out.getString("svg");
        assertTrue(svg.startsWith("<svg xmlns"));
        assertTrue(svg.contains("暂无指标查询历史（执行指标查询后生成明细趋势）"));
    }

    @Test
    public void test08_emptyWithUnknownMetricName() {
        JSONObject out = MetricHistoryDrillRegistry.drill(runs(run("用户数", 1L, 100)), "不存在指标", 20);
        assertTrue(out.getBooleanValue("empty"));
        assertEquals("不存在指标", out.getString("metricName"));
        assertEquals("查询明细下钻：指标「不存在指标」暂无查询历史", out.getString("summaryLine"));
        String svg = out.getString("svg");
        assertTrue(svg.contains("指标「不存在指标」暂无查询历史"));
        assertEquals(0, out.getJSONArray("items").size());
    }

    @Test
    public void test09_svgTrendPolylinePointsAvgLineLegend() {
        JSONObject out = MetricHistoryDrillRegistry.drill(runs(
                run("用户数", 1000L, 100), run("用户数", 2000L, 200), run("用户数", 3000L, 300)), "用户数", 20);
        String svg = out.getString("svg");
        assertEquals(660, out.getIntValue("width"));
        assertEquals(240, out.getIntValue("height"));
        assertEquals(3, out.getIntValue("points"));
        assertTrue(svg.startsWith("<svg xmlns"));
        assertTrue(svg.contains("指标查询明细趋势（用户数 · 执行 3 次 · 平均 200ms · 最大 300ms）"));
        assertTrue(svg.contains("<polyline fill=\"none\" stroke=\"#6b7280\" stroke-width=\"2\""));
        assertTrue(svg.contains("64.0,129.3 350.0,90.7 636.0,52.0"));
        // 平均耗时虚线（avg=200 → y=90.7）
        assertTrue(svg.contains("<line x1=\"64\" y1=\"90.7\" x2=\"636\" y2=\"90.7\" stroke=\"#94a3b8\" stroke-width=\"1\" stroke-dasharray=\"4 3\"/>"));
        // 三个数据点均 FAST 色 + 悬浮提示
        assertEquals(3, countOf(svg, "<circle "));
        assertEquals(3, countOf(svg, "fill=\"" + MetricHistoryDrillRegistry.FAST_COLOR + "\"><title>"));
        assertTrue(svg.contains("第 1 次（共 3 次）：100ms · 1 行 · 快 ≤1s"));
        assertTrue(svg.contains("第 3 次（共 3 次）：300ms · 1 行 · 快 ≤1s"));
        // 三档图例 + 平均耗时图例
        assertTrue(svg.contains("快 ≤1s"));
        assertTrue(svg.contains("中 ≤5s"));
        assertTrue(svg.contains("慢 &gt;5s"));
        assertTrue(svg.contains("平均耗时"));
        // 网格与 Y 轴标签
        assertTrue(svg.contains(">ms</text>"));
        assertTrue(svg.contains(">300</text>"));
        assertTrue(svg.contains(">150</text>"));
        assertTrue(svg.contains(">0</text>"));
        assertTrue(svg.contains("时间顺序（早 → 近 · 共 3 次）"));
    }

    @Test
    public void test10_svgSinglePointCenteredNoPolyline() {
        JSONObject out = MetricHistoryDrillRegistry.drill(runs(
                run("m", 500L, 800), run("其他", 600L, 100)), "m", 20);
        String svg = out.getString("svg");
        assertEquals(1, out.getIntValue("points"));
        assertFalse(svg.contains("<polyline"));
        assertEquals(1, countOf(svg, "<circle "));
        assertTrue(svg.contains("cx=\"350.0\" cy=\"52.0\" r=\"4\" fill=\"" + MetricHistoryDrillRegistry.FAST_COLOR + "\""));
        assertTrue(svg.contains("指标查询明细趋势（m · 执行 1 次 · 平均 800ms · 最大 800ms）"));
        assertTrue(svg.contains("第 1 次（共 1 次）：800ms · 1 行 · 快 ≤1s"));
    }

    @Test
    public void test11_svgTierColorsPerPoint() {
        JSONObject out = MetricHistoryDrillRegistry.drill(runs(
                run("m", 1000L, 800), run("m", 2000L, 3000), run("m", 3000L, 9000)), "m", 20);
        String svg = out.getString("svg");
        assertTrue(svg.contains("fill=\"" + MetricHistoryDrillRegistry.FAST_COLOR + "\"><title>第 1 次"));
        assertTrue(svg.contains("fill=\"" + MetricHistoryDrillRegistry.MEDIUM_COLOR + "\"><title>第 2 次"));
        assertTrue(svg.contains("fill=\"" + MetricHistoryDrillRegistry.SLOW_COLOR + "\"><title>第 3 次"));
        assertTrue(svg.contains("第 2 次（共 3 次）：3000ms · 1 行 · 中 ≤5s"));
        assertTrue(svg.contains("第 3 次（共 3 次）：9000ms · 1 行 · 慢 &gt;5s"));
        assertEquals(1, out.getIntValue("fastCount"));
        assertEquals(1, out.getIntValue("mediumCount"));
        assertEquals(1, out.getIntValue("slowCount"));
        assertEquals("MEDIUM", out.getString("tier"));
        assertEquals(4267, out.getIntValue("avgDurationMs"));
    }

    @Test
    public void test12_xmlEscapeAndLongNameTruncate() {
        String evil = "a<b>&\"'x";
        JSONObject out = MetricHistoryDrillRegistry.drill(runs(
                new JSONObject(), run(evil, 1000L, 100)), evil, 20);
        String svg = out.getString("svg");
        assertTrue(svg.contains("a&lt;b&gt;&amp;&quot;&#39;x"));
        assertFalse(svg.contains("a<b>"));
        assertEquals("查询明细下钻：指标 a<b>&\"'x · 执行 1 次 · 平均 100ms · 最大 100ms · 慢 >5s 0 次", out.getString("summaryLine"));
        String longName = "这是一个非常非常非常长的指标名称用于截断验证";
        JSONObject out2 = MetricHistoryDrillRegistry.drill(runs(run(longName, 1000L, 100)), longName, 20);
        String truncated = MetricLineageSvgRegistry.truncate(longName, MetricHistoryDrillRegistry.MAX_NAME_LEN);
        assertEquals(16, truncated.length());
        assertTrue(truncated.endsWith("…"));
        assertTrue(out2.getString("svg").contains("指标查询明细趋势（" + truncated + " · 执行 1 次"));
    }

    @Test
    public void test13_missingOrInvalidDurationSafe() {
        JSONObject noDur = new JSONObject();
        noDur.put("metricName", "m");
        noDur.put("executedAt", 1000L);
        JSONObject negDur = run("m", 2000L, -50);
        JSONObject strDur = run("m", 3000L, "300");
        JSONObject badDur = run("m", 4000L, "abc");
        JSONObject out = MetricHistoryDrillRegistry.drill(runs(noDur, negDur, strDur, badDur), "m", 20);
        assertEquals(4, out.getIntValue("runCount"));
        assertEquals(300L, out.getLongValue("totalDurationMs"));
        assertEquals(300, out.getIntValue("maxDurationMs"));
        assertEquals(0, out.getIntValue("minDurationMs"));
        assertEquals(4, out.getIntValue("fastCount"));
        JSONArray items = out.getJSONArray("items");
        JSONObject neg = null;
        for (int i = 0; i < items.size(); i++) {
            JSONObject it = items.getJSONObject(i);
            if (it.getLongValue("executedAt") == 2000L) {
                neg = it;
            }
        }
        assertNotNull(neg);
        assertEquals(0, neg.getIntValue("durationMs"));
        assertEquals("FAST", neg.getString("tier"));
    }

    @Test
    public void test14_inputNotModified() {
        JSONObject a = run("m", 3000L, 300);
        JSONObject b = run("m", 1000L, 100);
        List<JSONObject> input = runs(a, b);
        MetricHistoryDrillRegistry.drill(input, "m", 20);
        assertEquals(2, input.size());
        assertEquals(3000L, input.get(0).getLongValue("executedAt"));
        assertEquals(1000L, input.get(1).getLongValue("executedAt"));
        MetricHistoryDrillRegistry.chronological(input);
        MetricHistoryDrillRegistry.newestFirst(input);
        assertEquals(3000L, input.get(0).getLongValue("executedAt"));
    }

    @Test
    public void test15_summaryOfRules() {
        assertEquals("查询明细下钻：暂无指标查询历史",
                MetricHistoryDrillRegistry.summaryOf(null, 0, 0, 0, 0));
        assertEquals("查询明细下钻：暂无指标查询历史",
                MetricHistoryDrillRegistry.summaryOf("  ", 0, 0, 0, 0));
        assertEquals("查询明细下钻：指标「财务指标」暂无查询历史",
                MetricHistoryDrillRegistry.summaryOf(" 财务指标 ", 0, 0, 0, 0));
        assertEquals("查询明细下钻：指标 用户数 · 执行 3 次 · 平均 200ms · 最大 400ms · 慢 >5s 1 次",
                MetricHistoryDrillRegistry.summaryOf("用户数", 3, 200, 400, 1));
        assertEquals("查询明细下钻：指标 全部指标 · 执行 2 次 · 平均 50ms · 最大 80ms · 慢 >5s 0 次",
                MetricHistoryDrillRegistry.summaryOf(null, 2, 50, 80, 0));
    }

    @Test
    public void test16_allMetricsNoName() {
        JSONObject out = MetricHistoryDrillRegistry.drill(runs(
                run("a", 1000L, 100), run("b", 2000L, 700)), null, 20);
        assertEquals(2, out.getIntValue("runCount"));
        assertFalse(out.getBooleanValue("empty"));
        assertEquals(2, out.getIntValue("points"));
        assertEquals("查询明细下钻：指标 全部指标 · 执行 2 次 · 平均 400ms · 最大 700ms · 慢 >5s 0 次", out.getString("summaryLine"));
        assertTrue(out.getString("svg").contains("指标查询明细趋势（全部指标 · 执行 2 次 · 平均 400ms · 最大 700ms）"));
        JSONArray items = out.getJSONArray("items");
        assertEquals(2, items.size());
        assertEquals("b", items.getJSONObject(0).getString("metricName"));
        assertEquals("a", items.getJSONObject(1).getString("metricName"));
    }

    @Test
    public void test17_constantsAndZeroMaxScale() {
        assertEquals("#059669", MetricHistoryDrillRegistry.FAST_COLOR);
        assertEquals("#ca8a04", MetricHistoryDrillRegistry.MEDIUM_COLOR);
        assertEquals("#b91c1c", MetricHistoryDrillRegistry.SLOW_COLOR);
        assertEquals("#16a34a", MetricLineageSvgRegistry.DERIVED_COLOR);
        assertEquals("#d97706", MetricLineageSvgRegistry.TARGET_COLOR);
        assertFalse(MetricHistoryDrillRegistry.FAST_COLOR.equals(MetricLineageSvgRegistry.DERIVED_COLOR));
        assertFalse(MetricHistoryDrillRegistry.MEDIUM_COLOR.equals(MetricLineageSvgRegistry.TARGET_COLOR));
        JSONObject out = MetricHistoryDrillRegistry.drill(runs(run("z", 1L, 0), run("z", 2L, 0)), "z", 20);
        String svg = out.getString("svg");
        assertTrue(svg.contains("平均 0ms · 最大 0ms"));
        assertFalse(svg.contains("NaN"));
        assertTrue(svg.contains("cy=\"168.0\""));
    }

    private static int countOf(String text, String needle) {
        int count = 0;
        int idx = 0;
        while ((idx = text.indexOf(needle, idx)) >= 0) {
            count++;
            idx += needle.length();
        }
        return count;
    }
}
