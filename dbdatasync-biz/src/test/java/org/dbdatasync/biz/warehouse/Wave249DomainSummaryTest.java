package org.dbdatasync.biz.warehouse;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Wave249 单测：指标域能力总览与活力自检（目录 / 查询 / 血缘汇总 + 能力编目就绪状态 + 健康度 + 摘要行）。
 */
public class Wave249DomainSummaryTest {

    private static JSONObject metric(String name, String type, String domain, String[] dims, String sql) {
        JSONObject m = new JSONObject();
        m.put("metricName", name);
        m.put("metricType", type);
        m.put("domain", domain);
        m.put("dimensions", dims == null ? null : new ArrayList<String>(Arrays.asList(dims)));
        m.put("calibreSql", sql);
        return m;
    }

    private static JSONObject run(String name, long at, Object durationMs) {
        JSONObject r = new JSONObject();
        r.put("metricName", name);
        r.put("runId", "r-" + name + "-" + at);
        r.put("executedAt", at);
        r.put("durationMs", durationMs);
        r.put("rowCount", 1);
        return r;
    }

    private static List<JSONObject> list(JSONObject... arr) {
        return new ArrayList<JSONObject>(Arrays.asList(arr));
    }

    private static List<JSONObject> residentMetrics() {
        return list(metric("用户数", "ATOMIC", "用户域", new String[]{"日期", "省份", "渠道"},
                        "SELECT COUNT(1) AS user_cnt FROM ODS_USER"),
                metric("用户数占比", "DERIVED", "用户域", new String[]{"日期"},
                        "SELECT {{ metric('用户数') }} / (SELECT COUNT(1) FROM ODS_USER) AS ratio FROM DUAL"));
    }

    private static List<JSONObject> residentRuns() {
        return list(run("用户数", 1000L, 217), run("用户数", 2000L, 314), run("用户数", 3000L, 335),
                run("用户数占比", 4000L, 246), run("用户数占比", 5000L, 309), run("用户数占比", 6000L, 320));
    }

    private static JSONObject residentLineage() {
        JSONObject l = new JSONObject();
        JSONArray nodes = new JSONArray();
        JSONObject n1 = new JSONObject();
        n1.put("metricName", "用户数");
        n1.put("missing", Boolean.FALSE);
        JSONObject n2 = new JSONObject();
        n2.put("metricName", "用户数占比");
        n2.put("missing", Boolean.FALSE);
        nodes.add(n1);
        nodes.add(n2);
        JSONArray edges = new JSONArray();
        JSONObject e = new JSONObject();
        e.put("from", "用户数");
        e.put("to", "用户数占比");
        edges.add(e);
        l.put("nodes", nodes);
        l.put("edges", edges);
        l.put("cycle", new JSONArray());
        l.put("cycleFree", Boolean.TRUE);
        l.put("nodeCount", Integer.valueOf(2));
        l.put("edgeCount", Integer.valueOf(1));
        return l;
    }

    @Test
    public void test01_catalogCounts() {
        JSONObject c = MetricDomainSummaryRegistry.catalogOf(residentMetrics());
        assertEquals(2, c.getIntValue("metricCount"));
        assertEquals(1, c.getIntValue("atomicCount"));
        assertEquals(1, c.getIntValue("derivedCount"));
        assertEquals(2, c.getIntValue("calibreCount"));
        assertEquals(1, c.getIntValue("domainCount"));
        assertEquals(3, c.getIntValue("dimensionCount"));
        JSONArray dims = c.getJSONArray("dimensions");
        assertEquals("日期", dims.getString(0));
        assertEquals("省份", dims.getString(1));
        assertEquals("渠道", dims.getString(2));
        JSONArray domains = c.getJSONArray("domains");
        assertEquals(1, domains.size());
        JSONObject g = domains.getJSONObject(0);
        assertEquals("用户域", g.getString("domain"));
        assertEquals(2, g.getIntValue("total"));
        assertEquals(2, g.getJSONArray("metricNames").size());
    }

    @Test
    public void test02_catalogUngroupedAndSkipInvalid() {
        List<JSONObject> metrics = list(
                metric("A", "ATOMIC", "", new String[]{"日期"}, "SELECT 1"),
                metric("B", "DERIVED", null, null, null),
                metric("  ", "ATOMIC", "用户域", null, "SELECT 1"),
                metric("C", "ATOMIC", " 财务域 ", new String[]{"日期"}, "SELECT 1"));
        JSONObject c = MetricDomainSummaryRegistry.catalogOf(metrics);
        assertEquals(3, c.getIntValue("metricCount"));
        assertEquals(2, c.getIntValue("atomicCount"));
        assertEquals(1, c.getIntValue("derivedCount"));
        assertEquals(2, c.getIntValue("calibreCount"));
        assertEquals(2, c.getIntValue("domainCount"));
        JSONArray domains = c.getJSONArray("domains");
        assertEquals("未分组", domains.getJSONObject(0).getString("domain"));
        assertEquals(2, domains.getJSONObject(0).getIntValue("total"));
        assertEquals("财务域", domains.getJSONObject(1).getString("domain"));
    }

    @Test
    public void test03_catalogEmpty() {
        JSONObject c = MetricDomainSummaryRegistry.catalogOf(null);
        assertEquals(0, c.getIntValue("metricCount"));
        assertEquals(0, c.getIntValue("atomicCount"));
        assertEquals(0, c.getIntValue("derivedCount"));
        assertEquals(0, c.getIntValue("calibreCount"));
        assertEquals(0, c.getIntValue("domainCount"));
        assertEquals(0, c.getIntValue("dimensionCount"));
        assertEquals(0, c.getJSONArray("domains").size());
        assertEquals(0, c.getJSONArray("dimensions").size());
        assertEquals(0, MetricDomainSummaryRegistry.catalogOf(new ArrayList<JSONObject>()).getIntValue("metricCount"));
    }

    @Test
    public void test04_queryCoverageResident() {
        JSONObject q = MetricDomainSummaryRegistry.queryOf(residentRuns(), residentMetrics());
        assertEquals(6, q.getIntValue("runCount"));
        assertEquals(2, q.getIntValue("queriedMetricCount"));
        assertEquals(0, q.getIntValue("unqueriedCount"));
        assertEquals(0, q.getJSONArray("unqueriedMetrics").size());
        assertEquals(100.0, q.getDoubleValue("queriedRatio"), 0.0001);
        assertEquals(1741L, q.getLongValue("totalDurationMs"));
        assertEquals(290, q.getIntValue("avgDurationMs"));
        JSONObject sc = q.getJSONObject("speedCounts");
        assertEquals(6, sc.getIntValue("FAST"));
        assertEquals(0, sc.getIntValue("MEDIUM"));
        assertEquals(0, sc.getIntValue("SLOW"));
    }

    @Test
    public void test05_queryUnqueried() {
        List<JSONObject> runs = list(run("用户数", 1000L, 210));
        JSONObject q = MetricDomainSummaryRegistry.queryOf(runs, residentMetrics());
        assertEquals(1, q.getIntValue("queriedMetricCount"));
        assertEquals(1, q.getIntValue("unqueriedCount"));
        assertEquals(50.0, q.getDoubleValue("queriedRatio"), 0.0001);
        JSONArray un = q.getJSONArray("unqueriedMetrics");
        assertEquals(1, un.size());
        assertEquals("用户数占比", un.getString(0));
    }

    @Test
    public void test06_queryIgnoreCaseAndTrim() {
        List<JSONObject> metrics = list(metric("ABC", "ATOMIC", "d", null, "SELECT 1"));
        List<JSONObject> runs = list(run(" abc ", 1000L, 100), run("Abc", 2000L, 200));
        JSONObject q = MetricDomainSummaryRegistry.queryOf(runs, metrics);
        assertEquals(2, q.getIntValue("runCount"));
        assertEquals(1, q.getIntValue("queriedMetricCount"));
        assertEquals(0, q.getIntValue("unqueriedCount"));
        assertEquals(100.0, q.getDoubleValue("queriedRatio"), 0.0001);
    }

    @Test
    public void test07_querySpeedBuckets() {
        List<JSONObject> runs = list(
                run("A", 1L, 1000), run("A", 2L, 1001), run("A", 3L, 5000), run("A", 4L, 5001),
                run("A", 5L, null), run("A", 6L, -5), run("A", 7L, "abc"));
        JSONObject q = MetricDomainSummaryRegistry.queryOf(runs, null);
        JSONObject sc = q.getJSONObject("speedCounts");
        assertEquals(7, q.getIntValue("runCount"));
        assertEquals(4, sc.getIntValue("FAST"));
        assertEquals(2, sc.getIntValue("MEDIUM"));
        assertEquals(1, sc.getIntValue("SLOW"));
        assertEquals(1000L + 1001L + 5000L + 5001L, q.getLongValue("totalDurationMs"));
    }

    @Test
    public void test08_queryLastExecuted() {
        List<JSONObject> runs = list(run("用户数", 1000L, 100), run("用户数占比", 9000L, 200), run("用户数", 5000L, 300));
        JSONObject q = MetricDomainSummaryRegistry.queryOf(runs, residentMetrics());
        assertEquals(9000L, q.getLongValue("lastExecutedAt"));
        assertEquals("用户数占比", q.getString("lastMetricName"));
    }

    @Test
    public void test09_queryEmpty() {
        JSONObject q = MetricDomainSummaryRegistry.queryOf(null, residentMetrics());
        assertEquals(0, q.getIntValue("runCount"));
        assertEquals(0, q.getIntValue("queriedMetricCount"));
        assertEquals(2, q.getIntValue("unqueriedCount"));
        assertEquals(0.0, q.getDoubleValue("queriedRatio"), 0.0001);
        assertEquals(0L, q.getLongValue("totalDurationMs"));
        assertEquals(0, q.getIntValue("avgDurationMs"));
        assertEquals(0L, q.getLongValue("lastExecutedAt"));
        assertNull(q.get("lastMetricName"));
        JSONObject sc = q.getJSONObject("speedCounts");
        assertEquals(0, sc.getIntValue("FAST"));
        assertEquals(0, sc.getIntValue("MEDIUM"));
        assertEquals(0, sc.getIntValue("SLOW"));
        JSONObject q2 = MetricDomainSummaryRegistry.queryOf(new ArrayList<JSONObject>(), null);
        assertEquals(0, q2.getIntValue("unqueriedCount"));
        assertEquals(0.0, q2.getDoubleValue("queriedRatio"), 0.0001);
    }

    @Test
    public void test10_lineageCounts() {
        JSONObject l = residentLineage();
        l.getJSONArray("nodes").getJSONObject(0).put("missing", Boolean.TRUE);
        JSONObject s = MetricDomainSummaryRegistry.lineageOf(l);
        assertEquals(2, s.getIntValue("nodeCount"));
        assertEquals(1, s.getIntValue("edgeCount"));
        assertTrue(s.getBooleanValue("cycleFree"));
        assertEquals(0, s.getIntValue("cycleCount"));
        assertEquals(1, s.getIntValue("missingCount"));
    }

    @Test
    public void test11_lineageCycleAndNull() {
        JSONObject l = residentLineage();
        JSONArray cycle = new JSONArray();
        cycle.add("A");
        cycle.add("B");
        l.put("cycle", cycle);
        l.put("cycleFree", Boolean.FALSE);
        JSONObject s = MetricDomainSummaryRegistry.lineageOf(l);
        assertFalse(s.getBooleanValue("cycleFree"));
        assertEquals(2, s.getIntValue("cycleCount"));
        JSONObject n = MetricDomainSummaryRegistry.lineageOf(null);
        assertEquals(0, n.getIntValue("nodeCount"));
        assertEquals(0, n.getIntValue("edgeCount"));
        assertTrue(n.getBooleanValue("cycleFree"));
        assertEquals(0, n.getIntValue("cycleCount"));
        assertEquals(0, n.getIntValue("missingCount"));
    }

    @Test
    public void test12_lineageNodeCountFallback() {
        JSONObject l = new JSONObject();
        JSONArray nodes = new JSONArray();
        JSONObject n = new JSONObject();
        n.put("metricName", "用户数");
        nodes.add(n);
        l.put("nodes", nodes);
        JSONObject s = MetricDomainSummaryRegistry.lineageOf(l);
        assertEquals(1, s.getIntValue("nodeCount"));
        assertEquals(0, s.getIntValue("edgeCount"));
        assertTrue(s.getBooleanValue("cycleFree"));
    }

    @Test
    public void test13_capabilitiesAllReady() {
        JSONArray caps = MetricDomainSummaryRegistry.capabilitiesOf(2, 6);
        assertEquals(11, caps.size());
        for (int i = 0; i < caps.size(); i++) {
            JSONObject c = caps.getJSONObject(i);
            assertTrue(c.getBooleanValue("ready"));
            assertEquals("READY", c.getString("status"));
        }
        assertEquals("define", caps.getJSONObject(0).getString("code"));
        assertEquals("/warehouse/metrics/save", caps.getJSONObject(0).getString("endpoint"));
        assertEquals("Wave209", caps.getJSONObject(0).getString("wave"));
        assertEquals("hotspot-drill", caps.getJSONObject(10).getString("code"));
        assertEquals("Wave248", caps.getJSONObject(10).getString("wave"));
    }

    @Test
    public void test14_capabilitiesQueryLayerIdle() {
        JSONArray caps = MetricDomainSummaryRegistry.capabilitiesOf(2, 0);
        int ready = 0;
        int idle = 0;
        for (int i = 0; i < caps.size(); i++) {
            JSONObject c = caps.getJSONObject(i);
            if (c.getBooleanValue("ready")) {
                ready++;
                assertEquals("READY", c.getString("status"));
            } else {
                idle++;
                assertEquals("IDLE", c.getString("status"));
            }
        }
        assertEquals(6, ready);
        assertEquals(5, idle);
        assertEquals("execute", caps.getJSONObject(3).getString("code"));
        assertFalse(caps.getJSONObject(3).getBooleanValue("ready"));
    }

    @Test
    public void test15_capabilitiesEmpty() {
        JSONArray caps = MetricDomainSummaryRegistry.capabilitiesOf(0, 0);
        assertEquals(11, caps.size());
        for (int i = 0; i < caps.size(); i++) {
            assertFalse(caps.getJSONObject(i).getBooleanValue("ready"));
            assertEquals("IDLE", caps.getJSONObject(i).getString("status"));
        }
    }

    @Test
    public void test16_healthOf() {
        assertEquals("EMPTY", MetricDomainSummaryRegistry.healthOf(0, 0, 0));
        assertEquals("IDLE", MetricDomainSummaryRegistry.healthOf(2, 0, 2));
        assertEquals("PARTIAL", MetricDomainSummaryRegistry.healthOf(2, 1, 1));
        assertEquals("HEALTHY", MetricDomainSummaryRegistry.healthOf(2, 6, 0));
    }

    @Test
    public void test17_summaryOf() {
        assertEquals("指标域总览：暂无指标定义",
                MetricDomainSummaryRegistry.summaryOf(0, 0, 0, 0, 0, 0, 0, true, 0, 0, 11));
        String s = MetricDomainSummaryRegistry.summaryOf(2, 1, 1, 1, 2, 2, 1, true, 0, 11, 11);
        assertEquals("指标域总览：指标 2 个（原子 1 · 派生 1）· 主题域 1 个 · 已执行 2/2 · 血缘节点 2 · 边 1 · 能力就绪 11/11", s);
        String cyc = MetricDomainSummaryRegistry.summaryOf(2, 1, 1, 1, 2, 2, 1, false, 2, 11, 11);
        assertEquals("指标域总览：指标 2 个（原子 1 · 派生 1）· 主题域 1 个 · 已执行 2/2 · 血缘节点 2 · 边 1 · 血缘环 2 · 能力就绪 11/11", cyc);
    }

    @Test
    public void test18_buildSummaryResident() {
        JSONObject out = MetricDomainSummaryRegistry.buildSummary(residentMetrics(), residentRuns(), residentLineage());
        assertEquals("HEALTHY", out.getString("health"));
        assertEquals(2, out.getIntValue("metricCount"));
        assertEquals(1, out.getIntValue("atomicCount"));
        assertEquals(1, out.getIntValue("derivedCount"));
        assertEquals(2, out.getIntValue("calibreCount"));
        assertEquals(1, out.getIntValue("domainCount"));
        assertEquals(3, out.getIntValue("dimensionCount"));
        assertEquals(6, out.getIntValue("runCount"));
        assertEquals(2, out.getIntValue("queriedMetricCount"));
        assertEquals(0, out.getIntValue("unqueriedCount"));
        assertEquals(100.0, out.getDoubleValue("queriedRatio"), 0.0001);
        assertEquals(1741L, out.getLongValue("totalDurationMs"));
        assertEquals(290, out.getIntValue("avgDurationMs"));
        assertEquals(6, out.getJSONObject("speedCounts").getIntValue("FAST"));
        assertEquals(6000L, out.getLongValue("lastExecutedAt"));
        assertEquals("用户数占比", out.getString("lastMetricName"));
        assertEquals(2, out.getIntValue("lineageNodeCount"));
        assertEquals(1, out.getIntValue("lineageEdgeCount"));
        assertTrue(out.getBooleanValue("lineageCycleFree"));
        assertEquals(0, out.getIntValue("lineageCycleCount"));
        assertEquals(0, out.getIntValue("lineageMissingCount"));
        assertEquals(11, out.getIntValue("capabilityReadyCount"));
        assertEquals(11, out.getIntValue("capabilityTotalCount"));
        assertEquals(11, out.getJSONArray("capabilities").size());
        assertTrue(out.getLongValue("generatedAt") > 0L);
        assertEquals("指标域总览：指标 2 个（原子 1 · 派生 1）· 主题域 1 个 · 已执行 2/2 · 血缘节点 2 · 边 1 · 能力就绪 11/11",
                out.getString("summaryLine"));
    }

    @Test
    public void test19_buildSummaryEmpty() {
        JSONObject out = MetricDomainSummaryRegistry.buildSummary(null, null, null);
        assertEquals("EMPTY", out.getString("health"));
        assertEquals(0, out.getIntValue("metricCount"));
        assertEquals(0, out.getIntValue("runCount"));
        assertEquals(0, out.getIntValue("capabilityReadyCount"));
        assertEquals(11, out.getIntValue("capabilityTotalCount"));
        assertEquals("指标域总览：暂无指标定义", out.getString("summaryLine"));
        assertEquals(0, out.getJSONArray("domains").size());
        assertEquals(0, out.getJSONArray("unqueriedMetrics").size());
    }

    @Test
    public void test20_buildSummaryPartial() {
        List<JSONObject> runs = list(run("用户数", 1000L, 210));
        JSONObject out = MetricDomainSummaryRegistry.buildSummary(residentMetrics(), runs, residentLineage());
        assertEquals("PARTIAL", out.getString("health"));
        assertEquals(1, out.getIntValue("queriedMetricCount"));
        assertEquals(1, out.getIntValue("unqueriedCount"));
        assertEquals("用户数占比", out.getJSONArray("unqueriedMetrics").getString(0));
        assertEquals(11, out.getIntValue("capabilityReadyCount"));
        assertEquals(50.0, out.getDoubleValue("queriedRatio"), 0.0001);
        assertTrue(out.getString("summaryLine").contains("已执行 1/2"));
    }

    @Test
    public void test21_buildSummaryDoesNotMutateInputs() {
        List<JSONObject> metrics = residentMetrics();
        List<JSONObject> runs = residentRuns();
        JSONObject lineage = residentLineage();
        int mSize = metrics.size();
        int rSize = runs.size();
        MetricDomainSummaryRegistry.buildSummary(metrics, runs, lineage);
        assertEquals(mSize, metrics.size());
        assertEquals(rSize, runs.size());
        assertNull(metrics.get(0).get("domainCount"));
        assertNull(runs.get(0).get("speedCounts"));
        assertEquals(2, lineage.getIntValue("nodeCount"));
        assertEquals("用户数", metrics.get(0).getString("metricName"));
    }
}