package org.dbdatasync.biz.warehouse;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Wave244 单测：指标血缘视图（MetricLineageViewRegistry——主题域过滤 / 查询执行标注 /
 * SVG 已执行圆点与图例 / 摘要行 / null 与大小写安全）。
 */
public class Wave244MetricLineageViewTest {

    private static JSONObject node(String name, String type, String... deps) {
        JSONObject n = new JSONObject();
        n.put("metricName", name);
        n.put("metricType", type);
        JSONArray d = new JSONArray();
        for (String dep : deps) {
            d.add(dep);
        }
        n.put("deps", d);
        n.put("dimensions", new JSONArray());
        n.put("missing", Boolean.FALSE);
        return n;
    }

    private static JSONObject edge(String from, String to) {
        JSONObject e = new JSONObject();
        e.put("from", from);
        e.put("to", to);
        return e;
    }

    private static JSONObject metric(String name, String domain) {
        JSONObject m = new JSONObject();
        m.put("metricName", name);
        m.put("domain", domain);
        return m;
    }

    private static JSONObject run(String metricName, long executedAt, int rowCount, int durationMs) {
        JSONObject r = new JSONObject();
        r.put("runId", "run-" + metricName + "-" + executedAt);
        r.put("metricName", metricName);
        r.put("executedAt", executedAt);
        r.put("rowCount", rowCount);
        r.put("durationMs", durationMs);
        r.put("truncated", Boolean.FALSE);
        r.put("connectorId", "1570390719229726720");
        return r;
    }

    private static JSONObject fullLineage() {
        JSONArray nodes = new JSONArray();
        nodes.add(node("用户数", "ATOMIC"));
        nodes.add(node("用户数占比", "DERIVED", "用户数"));
        JSONArray edges = new JSONArray();
        edges.add(edge("用户数", "用户数占比"));
        JSONObject l = new JSONObject();
        l.put("nodes", nodes);
        l.put("edges", edges);
        l.put("cycle", new JSONArray());
        l.put("cycleFree", Boolean.TRUE);
        l.put("nodeCount", 2);
        l.put("edgeCount", 1);
        return l;
    }

    private static List<JSONObject> userMetrics() {
        List<JSONObject> metrics = new ArrayList<JSONObject>();
        metrics.add(metric("用户数", "用户域"));
        metrics.add(metric("用户数占比", "用户域"));
        return metrics;
    }

    private static JSONObject multiDomainLineage() {
        JSONArray nodes = new JSONArray();
        nodes.add(node("订单数", "ATOMIC"));
        nodes.add(node("用户数", "ATOMIC"));
        nodes.add(node("用户数占比", "DERIVED", "用户数", "订单数"));
        JSONArray edges = new JSONArray();
        edges.add(edge("用户数", "用户数占比"));
        edges.add(edge("订单数", "用户数占比"));
        JSONObject l = new JSONObject();
        l.put("nodes", nodes);
        l.put("edges", edges);
        l.put("cycle", new JSONArray());
        l.put("cycleFree", Boolean.TRUE);
        l.put("nodeCount", 3);
        l.put("edgeCount", 2);
        return l;
    }

    private static List<JSONObject> multiDomainMetrics() {
        List<JSONObject> metrics = new ArrayList<JSONObject>();
        metrics.add(metric("订单数", "订单域"));
        metrics.add(metric("用户数", "用户域"));
        metrics.add(metric("用户数占比", "用户域"));
        return metrics;
    }

    private static int count(String text, String token) {
        int c = 0;
        int idx = 0;
        while ((idx = text.indexOf(token, idx)) >= 0) {
            c++;
            idx += token.length();
        }
        return c;
    }

    @Test
    public void test01_filterNullDomainPassthrough() {
        JSONObject l = fullLineage();
        JSONObject out = MetricLineageViewRegistry.filterByDomain(l, userMetrics(), null);
        assertEquals(2, out.getJSONArray("nodes").size());
        assertEquals(1, out.getJSONArray("edges").size());
        assertTrue(out.getBooleanValue("cycleFree"));
        assertNull(out.getString("domain"));
        out = MetricLineageViewRegistry.filterByDomain(l, userMetrics(), "   ");
        assertEquals(2, out.getJSONArray("nodes").size());
        assertNull(out.getString("domain"));
    }

    @Test
    public void test02_filterKeepsMatchingNodesAndEdges() {
        JSONObject out = MetricLineageViewRegistry.filterByDomain(multiDomainLineage(), multiDomainMetrics(), "订单域");
        JSONArray nodes = out.getJSONArray("nodes");
        assertEquals(1, nodes.size());
        assertEquals("订单数", nodes.getJSONObject(0).getString("metricName"));
        assertEquals(0, out.getJSONArray("edges").size());
        assertEquals(1, out.getIntValue("nodeCount"));
        assertEquals(0, out.getIntValue("edgeCount"));
        assertEquals("订单域", out.getString("domain"));
        // 用户域 → 用户数 + 用户数占比（边 用户数→用户数占比 保留，订单数边剔除）
        JSONObject userOut = MetricLineageViewRegistry.filterByDomain(multiDomainLineage(), multiDomainMetrics(), "用户域");
        assertEquals(2, userOut.getJSONArray("nodes").size());
        assertEquals(1, userOut.getJSONArray("edges").size());
    }

    @Test
    public void test03_filterIgnoreCaseAndTrim() {
        JSONObject out = MetricLineageViewRegistry.filterByDomain(multiDomainLineage(), multiDomainMetrics(), "  订单域 ");
        assertEquals(1, out.getJSONArray("nodes").size());
        List<JSONObject> metrics = new ArrayList<JSONObject>();
        metrics.add(metric("UserCnt", "UserDomain"));
        JSONArray nodes = new JSONArray();
        nodes.add(node("UserCnt", "ATOMIC"));
        JSONObject l = new JSONObject();
        l.put("nodes", nodes);
        l.put("edges", new JSONArray());
        l.put("cycle", new JSONArray());
        JSONObject out2 = MetricLineageViewRegistry.filterByDomain(l, metrics, "userdomain");
        assertEquals(1, out2.getJSONArray("nodes").size());
    }

    @Test
    public void test04_filterNoMatchEmpty() {
        JSONObject out = MetricLineageViewRegistry.filterByDomain(multiDomainLineage(), multiDomainMetrics(), "营销域");
        assertEquals(0, out.getJSONArray("nodes").size());
        assertEquals(0, out.getJSONArray("edges").size());
        assertTrue(out.getBooleanValue("cycleFree"));
        assertEquals(0, out.getIntValue("nodeCount"));
        assertEquals(0, out.getIntValue("edgeCount"));
    }

    @Test
    public void test05_filterMissingNodeKept() {
        JSONArray nodes = new JSONArray();
        JSONObject miss = node("缺失指标", "");
        miss.put("missing", Boolean.TRUE);
        nodes.add(miss);
        nodes.add(node("用户数", "ATOMIC"));
        JSONArray edges = new JSONArray();
        edges.add(edge("缺失指标", "用户数"));
        JSONObject l = new JSONObject();
        l.put("nodes", nodes);
        l.put("edges", edges);
        l.put("cycle", new JSONArray());
        List<JSONObject> metrics = new ArrayList<JSONObject>();
        metrics.add(metric("用户数", "用户域"));
        JSONObject out = MetricLineageViewRegistry.filterByDomain(l, metrics, "用户域");
        assertEquals(2, out.getJSONArray("nodes").size());
        assertEquals(1, out.getJSONArray("edges").size());
    }

    @Test
    public void test06_execMarksLatestWins() {
        List<JSONObject> runs = new ArrayList<JSONObject>();
        runs.add(run("用户数", 100L, 1, 50));
        runs.add(run("用户数", 300L, 2, 30));
        runs.add(run("用户数占比", 200L, 1, 320));
        JSONObject marks = MetricLineageViewRegistry.execMarks(runs);
        JSONObject a = marks.getJSONObject("用户数");
        assertNotNull(a);
        assertEquals(300L, a.getLongValue("executedAt"));
        assertEquals(2, a.getIntValue("rowCount"));
        assertEquals(30, a.getIntValue("durationMs"));
        assertEquals("run-用户数-300", a.getString("runId"));
        assertEquals(200L, marks.getJSONObject("用户数占比").getLongValue("executedAt"));
        // 乱序（新在前）同样取最大 executedAt
        List<JSONObject> reversed = new ArrayList<JSONObject>();
        reversed.add(run("用户数", 300L, 2, 30));
        reversed.add(run("用户数", 100L, 1, 50));
        assertEquals(300L, MetricLineageViewRegistry.execMarks(reversed).getJSONObject("用户数").getLongValue("executedAt"));
    }

    @Test
    public void test07_execMarksNullAndEmpty() {
        assertEquals(0, MetricLineageViewRegistry.execMarks(null).size());
        assertEquals(0, MetricLineageViewRegistry.execMarks(new ArrayList<JSONObject>()).size());
        List<JSONObject> runs = new ArrayList<JSONObject>();
        runs.add(null);
        runs.add(new JSONObject());
        assertEquals(0, MetricLineageViewRegistry.execMarks(runs).size());
    }

    @Test
    public void test08_execMarksMissingFieldsSafe() {
        List<JSONObject> runs = new ArrayList<JSONObject>();
        JSONObject r = new JSONObject();
        r.put("metricName", "用户数");
        runs.add(r);
        JSONObject mark = MetricLineageViewRegistry.execMarks(runs).getJSONObject("用户数");
        assertNotNull(mark);
        assertEquals(0L, mark.getLongValue("executedAt"));
        assertEquals(0, mark.getIntValue("rowCount"));
        assertEquals(0, mark.getIntValue("durationMs"));
        assertFalse(mark.getBooleanValue("truncated"));
        assertNull(mark.getString("runId"));
    }

    @Test
    public void test09_annotateMarksAndCounts() {
        JSONObject l = fullLineage();
        JSONObject marks = new JSONObject();
        JSONObject m = new JSONObject();
        m.put("runId", "r1");
        m.put("executedAt", Long.valueOf(123L));
        m.put("rowCount", Integer.valueOf(1));
        m.put("durationMs", Integer.valueOf(217));
        m.put("truncated", Boolean.FALSE);
        marks.put("用户数", m);
        JSONObject out = MetricLineageViewRegistry.annotate(l, marks);
        assertEquals(1, out.getIntValue("executedCount"));
        assertEquals(1, out.getIntValue("unexecutedCount"));
        JSONObject hit = out.getJSONArray("nodes").getJSONObject(0);
        assertEquals(1, hit.getIntValue("execRowCount"));
        assertEquals(217, hit.getIntValue("execDurationMs"));
        assertEquals(123L, hit.getLongValue("executedAt"));
        assertEquals("r1", hit.getString("execRunId"));
        // 入参未被修改
        assertFalse(l.getJSONArray("nodes").getJSONObject(0).containsKey("execRowCount"));
        assertFalse(out.getJSONArray("nodes").getJSONObject(1).containsKey("execRowCount"));
    }

    @Test
    public void test10_annotateCaseInsensitiveFallback() {
        JSONArray nodes = new JSONArray();
        nodes.add(node("UserCnt", "ATOMIC"));
        JSONObject l = new JSONObject();
        l.put("nodes", nodes);
        l.put("edges", new JSONArray());
        JSONObject marks = new JSONObject();
        JSONObject m = new JSONObject();
        m.put("runId", "r2");
        m.put("rowCount", Integer.valueOf(3));
        m.put("durationMs", Integer.valueOf(9));
        marks.put("usercnt", m);
        JSONObject out = MetricLineageViewRegistry.annotate(l, marks);
        assertEquals(1, out.getIntValue("executedCount"));
        assertEquals(3, out.getJSONArray("nodes").getJSONObject(0).getIntValue("execRowCount"));
    }

    @Test
    public void test11_buildViewAnnotatedSvg() {
        List<JSONObject> runs = new ArrayList<JSONObject>();
        runs.add(run("用户数", 1798815824810L, 1, 217));
        JSONObject out = MetricLineageViewRegistry.buildView(fullLineage(), runs, userMetrics(), null);
        assertEquals(2, out.getIntValue("nodeCount"));
        assertEquals(1, out.getIntValue("executedCount"));
        assertEquals(1, out.getIntValue("unexecutedCount"));
        assertEquals(2, out.getIntValue("totalCount"));
        assertEquals("指标血缘图：节点 2 个 · 依赖边 1 条 · 层级 2 层 · 无环 · 已执行 1/2", out.getString("summaryLine"));
        assertNull(out.getString("domain"));
        // Wave245：217ms 走 FAST 档——圆点 1 处 FAST 色 + 图例「执行快」色块 1 处 = 2 处 FAST 填充；中/慢仅图例各 1
        assertEquals(2, count(out.getString("svg"), "fill=\"" + MetricLineageSvgRegistry.EXEC_FAST_COLOR + "\""));
        assertEquals(1, count(out.getString("svg"), "fill=\"" + MetricLineageSvgRegistry.EXEC_MEDIUM_COLOR + "\""));
        assertEquals(1, count(out.getString("svg"), "fill=\"" + MetricLineageSvgRegistry.EXEC_SLOW_COLOR + "\""));
        assertTrue(out.getString("svg").contains("<circle"));
        assertTrue(out.getString("svg").contains("最近执行：1 行 · 217ms"));
        assertTrue(out.getString("svg").contains("执行快"));
        assertNotNull(out.getJSONObject("marks").getJSONObject("用户数"));
    }

    @Test
    public void test12_buildViewWithDomainFilter() {
        List<JSONObject> runs = new ArrayList<JSONObject>();
        runs.add(run("订单数", 100L, 5, 88));
        runs.add(run("用户数", 200L, 1, 314));
        JSONObject out = MetricLineageViewRegistry.buildView(multiDomainLineage(), runs, multiDomainMetrics(), "用户域");
        assertEquals(2, out.getIntValue("nodeCount"));
        assertEquals(1, out.getIntValue("executedCount"));
        assertEquals("用户域", out.getString("domain"));
        assertEquals("指标血缘图：节点 2 个 · 依赖边 1 条 · 层级 2 层 · 无环 · 主题域 用户域 · 已执行 1/2",
                out.getString("summaryLine"));
        assertTrue(out.getString("svg").contains("最近执行：1 行 · 314ms"));
        assertEquals(1, count(out.getString("svg"), "marker-end=\"url(#mlArrow)\""));
    }

    @Test
    public void test13_buildViewDomainNoMatchPlaceholder() {
        JSONObject out = MetricLineageViewRegistry.buildView(multiDomainLineage(), new ArrayList<JSONObject>(),
                multiDomainMetrics(), "营销域");
        assertTrue(out.getBooleanValue("empty"));
        assertEquals(0, out.getIntValue("nodeCount"));
        assertEquals(0, out.getIntValue("executedCount"));
        assertEquals("指标血缘图：主题域「营销域」无匹配指标", out.getString("summaryLine"));
        assertTrue(out.getString("svg").contains("尚无指标血缘数据"));
    }

    @Test
    public void test14_buildViewNoRunsNoExecLegend() {
        JSONObject out = MetricLineageViewRegistry.buildView(fullLineage(), null, userMetrics(), null);
        assertEquals(0, out.getIntValue("executedCount"));
        assertEquals(2, out.getIntValue("unexecutedCount"));
        assertEquals("指标血缘图：节点 2 个 · 依赖边 1 条 · 层级 2 层 · 无环 · 已执行 0/2", out.getString("summaryLine"));
        String svg = out.getString("svg");
        assertFalse(svg.contains(MetricLineageSvgRegistry.EXEC_COLOR));
        assertFalse(svg.contains("<circle"));
    }

    @Test
    public void test15_buildViewNullLineage() {
        JSONObject out = MetricLineageViewRegistry.buildView(null, new ArrayList<JSONObject>(), userMetrics(), null);
        assertTrue(out.getBooleanValue("empty"));
        assertEquals("指标血缘图：暂无数据", out.getString("summaryLine"));
        assertEquals(0, out.getIntValue("totalCount"));
        JSONObject withDomain = MetricLineageViewRegistry.buildView(null, null, null, "用户域");
        assertEquals("指标血缘图：主题域「用户域」无匹配指标", withDomain.getString("summaryLine"));
        assertTrue(withDomain.getBooleanValue("empty"));
    }

    @Test
    public void test16_summaryOfRules() {
        assertEquals("指标血缘图：节点 2 个 · 依赖边 1 条 · 层级 2 层 · 无环 · 已执行 2/2",
                MetricLineageViewRegistry.summaryOf("指标血缘图：节点 2 个 · 依赖边 1 条 · 层级 2 层 · 无环", null, 2, 2));
        assertEquals("指标血缘图：节点 2 个 · 依赖边 1 条 · 层级 2 层 · 无环 · 主题域 用户域 · 已执行 0/2",
                MetricLineageViewRegistry.summaryOf("指标血缘图：节点 2 个 · 依赖边 1 条 · 层级 2 层 · 无环", "用户域", 2, 0));
        assertEquals("指标血缘图：主题域「X」无匹配指标",
                MetricLineageViewRegistry.summaryOf("指标血缘图：暂无数据", "X", 0, 0));
        assertEquals("指标血缘图：暂无数据", MetricLineageViewRegistry.summaryOf("指标血缘图：暂无数据", null, 0, 0));
        assertEquals("", MetricLineageViewRegistry.summaryOf(null, null, 0, 0));
    }

    @Test
    public void test17_execMarksInOutputOnlyMatchedNodesCounted() {
        List<JSONObject> runs = new ArrayList<JSONObject>();
        runs.add(run("用户数", 100L, 1, 50));
        runs.add(run("未关联指标", 200L, 9, 99));
        JSONObject out = MetricLineageViewRegistry.buildView(fullLineage(), runs, userMetrics(), null);
        assertEquals(1, out.getIntValue("executedCount"));
        assertEquals(2, out.getJSONObject("marks").size());
        assertNotNull(out.getJSONObject("marks").getJSONObject("未关联指标"));
    }

    @Test
    public void test18_domainIndexAndConstants() {
        Map<String, String> idx = MetricLineageViewRegistry.domainIndex(multiDomainMetrics());
        assertEquals("订单域", idx.get("订单数"));
        assertEquals("用户域", idx.get("用户数"));
        List<JSONObject> blank = new ArrayList<JSONObject>();
        blank.add(metric("无名域指标", "  "));
        blank.add(null);
        Map<String, String> idx2 = MetricLineageViewRegistry.domainIndex(blank);
        assertEquals("", idx2.get("无名域指标"));
        assertEquals(0, MetricLineageViewRegistry.domainIndex(null).size());
        assertEquals("#0d9488", MetricLineageSvgRegistry.EXEC_COLOR);
        assertEquals("未分组", MetricLineageViewRegistry.DOMAIN_UNGROUPED);
    }

    @Test
    public void test19_buildViewSubGraphWithDomain() {
        JSONObject l = fullLineage();
        l.put("metricName", "用户数占比");
        List<JSONObject> runs = new ArrayList<JSONObject>();
        runs.add(run("用户数占比", 300L, 1, 320));
        runs.add(run("用户数", 310L, 1, 217));
        JSONObject out = MetricLineageViewRegistry.buildView(l, runs, userMetrics(), "用户域");
        assertEquals("用户数占比", out.getString("metricName"));
        assertEquals(2, out.getIntValue("nodeCount"));
        assertEquals(2, out.getIntValue("executedCount"));
        assertEquals("指标血缘图：节点 2 个 · 依赖边 1 条 · 层级 2 层 · 目标 用户数占比 · 无环 · 主题域 用户域 · 已执行 2/2",
                out.getString("summaryLine"));
    }
}
