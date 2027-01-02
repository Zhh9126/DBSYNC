package org.dbdatasync.biz.warehouse;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * Wave245 单测：血缘视图执行标注耗时分档（FAST ≤1s / MEDIUM ≤5s / SLOW >5s——annotate 分档 + SVG 分色）。
 */
public class Wave245ExecSpeedTest {

    private static JSONObject node(String name) {
        JSONObject n = new JSONObject();
        n.put("metricName", name);
        n.put("kind", "atomic");
        n.put("deps", new ArrayList<String>());
        return n;
    }

    private static JSONObject lineage(String... names) {
        JSONObject l = new JSONObject();
        JSONArray nodes = new JSONArray();
        for (String n : names) {
            nodes.add(node(n));
        }
        l.put("nodes", nodes);
        return l;
    }

    private static JSONObject run(String name, int durationMs) {
        JSONObject r = new JSONObject();
        r.put("metricName", name);
        r.put("runId", "r-" + name);
        r.put("executedAt", 1000L);
        r.put("rowCount", 1);
        r.put("durationMs", durationMs);
        return r;
    }

    @Test
    public void test01_speedTiers() {
        JSONObject marks = MetricLineageViewRegistry.execMarks(java.util.Arrays.asList(
                run("fast", 500), run("medium", 3000), run("slow", 8000)));
        JSONObject annotated = MetricLineageViewRegistry.annotate(
                lineage("fast", "medium", "slow"), marks);
        JSONArray nodes = annotated.getJSONArray("nodes");
        assertEquals("FAST", nodes.getJSONObject(0).getString("execSpeed"));
        assertEquals("MEDIUM", nodes.getJSONObject(1).getString("execSpeed"));
        assertEquals("SLOW", nodes.getJSONObject(2).getString("execSpeed"));
    }

    @Test
    public void test02_boundaryValues() {
        // 边界：1000 → FAST；1001 → MEDIUM；5000 → MEDIUM；5001 → SLOW
        JSONObject marks = MetricLineageViewRegistry.execMarks(java.util.Arrays.asList(
                run("a", 1000), run("b", 1001), run("c", 5000), run("d", 5001)));
        JSONObject annotated = MetricLineageViewRegistry.annotate(
                lineage("a", "b", "c", "d"), marks);
        JSONArray nodes = annotated.getJSONArray("nodes");
        assertEquals("FAST", nodes.getJSONObject(0).getString("execSpeed"));
        assertEquals("MEDIUM", nodes.getJSONObject(1).getString("execSpeed"));
        assertEquals("MEDIUM", nodes.getJSONObject(2).getString("execSpeed"));
        assertEquals("SLOW", nodes.getJSONObject(3).getString("execSpeed"));
    }

    @Test
    public void test03_missingDurationFallsFast() {
        // durationMs 缺失时 execMarks 以 0 容错（intOf 默认 0）→ 数字 0 → 0 ≤ 1000 → FAST
        JSONObject r = run("x", 314);
        r.remove("durationMs");
        JSONObject marks = MetricLineageViewRegistry.execMarks(java.util.Collections.singletonList(r));
        JSONObject annotated = MetricLineageViewRegistry.annotate(lineage("x"), marks);
        assertEquals("FAST", annotated.getJSONArray("nodes").getJSONObject(0).getString("execSpeed"));
    }

    @Test
    public void test04_unexecutedNoSpeed() {
        JSONObject annotated = MetricLineageViewRegistry.annotate(lineage("never"), new JSONObject());
        JSONObject n = annotated.getJSONArray("nodes").getJSONObject(0);
        assertTrue(n.get("execSpeed") == null);
        assertEquals(1, annotated.getIntValue("unexecutedCount"));
    }

    private static int count(String text, String sub) {
        if (text == null || sub == null || sub.isEmpty()) {
            return 0;
        }
        int n = 0;
        int idx = 0;
        while ((idx = text.indexOf(sub, idx)) >= 0) {
            n++;
            idx += sub.length();
        }
        return n;
    }

    @Test
    public void test07_tooltipShowsTierLabel() {
        JSONObject marks = MetricLineageViewRegistry.execMarks(java.util.Arrays.asList(
                run("fast", 180), run("slow", 9000)));
        JSONObject annotated = MetricLineageViewRegistry.annotate(lineage("fast", "slow"), marks);
        String svg = MetricLineageSvgRegistry.buildLineageSvg(annotated).getString("svg");
        assertTrue(svg.contains("最近执行：1 行 · 180ms · 快 ≤1s"));
        assertTrue(svg.contains("最近执行：1 行 · 9000ms · 慢 &gt;5s"));
    }

    @Test
    public void test08_speedCounts() {
        JSONObject marks = MetricLineageViewRegistry.execMarks(java.util.Arrays.asList(
                run("fast", 100), run("medium", 2500), run("slow", 7000)));
        JSONObject annotated = MetricLineageViewRegistry.annotate(lineage("fast", "medium", "slow"), marks);
        JSONObject out = MetricLineageSvgRegistry.buildLineageSvg(annotated);
        JSONObject sc = out.getJSONObject("speedCounts");
        assertEquals(1, sc.getIntValue("FAST"));
        assertEquals(1, sc.getIntValue("MEDIUM"));
        assertEquals(1, sc.getIntValue("SLOW"));
        assertEquals(0, sc.getIntValue("UNKNOWN"));
    }

    @Test
    public void test09_unknownDurationFallsExecColor() {
        JSONObject m = new JSONObject();
        m.put("runId", "r-u");
        m.put("executedAt", Long.valueOf(1L));
        m.put("rowCount", Integer.valueOf(2));
        m.put("durationMs", "n/a");
        JSONObject marks = new JSONObject();
        marks.put("x", m);
        JSONObject annotated = MetricLineageViewRegistry.annotate(lineage("x"), marks);
        JSONObject node = annotated.getJSONArray("nodes").getJSONObject(0);
        assertEquals("UNKNOWN", node.getString("execSpeed"));
        JSONObject out = MetricLineageSvgRegistry.buildLineageSvg(annotated);
        String svg = out.getString("svg");
        assertEquals(1, count(svg, "fill=\"" + MetricLineageSvgRegistry.EXEC_COLOR + "\""));
        assertEquals(1, out.getJSONObject("speedCounts").getIntValue("UNKNOWN"));
        assertTrue(svg.contains("最近执行：2 行"));
        assertTrue(!svg.contains("最近执行：2 行 · 快"));
    }

    @Test
    public void test10_fastColorDistinctFromDerivedAndPlaceholderCounts() {
        assertTrue(!MetricLineageSvgRegistry.EXEC_FAST_COLOR.equalsIgnoreCase(MetricLineageSvgRegistry.DERIVED_COLOR));
        assertTrue(!MetricLineageSvgRegistry.EXEC_MEDIUM_COLOR.equalsIgnoreCase(MetricLineageSvgRegistry.TARGET_COLOR));
        assertTrue(!MetricLineageSvgRegistry.EXEC_SLOW_COLOR.equalsIgnoreCase(MetricLineageSvgRegistry.MISSING_COLOR));
        JSONObject empty = MetricLineageSvgRegistry.buildLineageSvg((JSONObject) null);
        JSONObject sc = empty.getJSONObject("speedCounts");
        assertEquals(0, sc.getIntValue("FAST"));
        assertEquals(0, sc.getIntValue("MEDIUM"));
        assertEquals(0, sc.getIntValue("SLOW"));
        assertEquals(0, sc.getIntValue("UNKNOWN"));
    }

    @Test
    public void test05_svgContainsTierColorsAndLegend() {
        JSONObject marks = MetricLineageViewRegistry.execMarks(java.util.Arrays.asList(
                run("fast", 100), run("slow", 9000)));
        JSONObject annotated = MetricLineageViewRegistry.annotate(lineage("fast", "slow"), marks);
        JSONObject svgOut = MetricLineageSvgRegistry.buildLineageSvg(annotated);
        String svg = svgOut.getString("svg");
        // 圆点分色（快绿 + 慢红）
        assertTrue(svg.contains(MetricLineageSvgRegistry.EXEC_FAST_COLOR));
        assertTrue(svg.contains(MetricLineageSvgRegistry.EXEC_SLOW_COLOR));
        // 三档图例
        assertTrue(svg.contains("执行快"));
        assertTrue(svg.contains("中 "));
        assertTrue(svg.contains("慢 "));
    }

    @Test
    public void test06_svgNoExecFallsBackNoLegend() {
        JSONObject svgOut = MetricLineageSvgRegistry.buildLineageSvg(lineage("plain"));
        String svg = svgOut.getString("svg");
        assertTrue(!svg.contains("执行快"));
        assertTrue(!svg.contains(MetricLineageSvgRegistry.EXEC_SLOW_COLOR));
    }
}
