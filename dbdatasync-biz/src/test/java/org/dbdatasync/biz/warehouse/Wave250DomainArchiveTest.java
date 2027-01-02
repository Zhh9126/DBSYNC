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
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Wave250 单测：指标域总览归档快照与趋势对比（快照提取 / 指纹 / 归并环形保留 / 对比 / 趋势 SVG / 归档编排）。
 */
public class Wave250DomainArchiveTest {

    /** 仿 Wave249 domain-summary 输出（常驻两指标 · 6 次执行 · 能力 11/11） */
    private static JSONObject residentSummary() {
        JSONObject s = new JSONObject();
        s.put("generatedAt", Long.valueOf(1798815824479L));
        s.put("health", "HEALTHY");
        s.put("metricCount", Integer.valueOf(2));
        s.put("atomicCount", Integer.valueOf(1));
        s.put("derivedCount", Integer.valueOf(1));
        s.put("calibreCount", Integer.valueOf(2));
        s.put("domainCount", Integer.valueOf(1));
        s.put("dimensionCount", Integer.valueOf(3));
        s.put("runCount", Integer.valueOf(6));
        s.put("queriedMetricCount", Integer.valueOf(2));
        s.put("unqueriedCount", Integer.valueOf(0));
        s.put("queriedRatio", Double.valueOf(100.0));
        s.put("totalDurationMs", Long.valueOf(1741L));
        s.put("avgDurationMs", Integer.valueOf(290));
        s.put("lineageNodeCount", Integer.valueOf(2));
        s.put("lineageEdgeCount", Integer.valueOf(1));
        s.put("lineageCycleFree", Boolean.TRUE);
        s.put("capabilityReadyCount", Integer.valueOf(11));
        s.put("capabilityTotalCount", Integer.valueOf(11));
        s.put("summaryLine", "指标域总览：指标 2 个（原子 1 · 派生 1）· 主题域 1 个 · 已执行 2/2 · 血缘节点 2 · 边 1 · 能力就绪 11/11");
        return s;
    }

    private static JSONObject snap(int metricCount, int runCount, int queried, double ratio, int ready,
                                   boolean cycleFree, String health, long at) {
        JSONObject s = new JSONObject();
        s.put("metricCount", Integer.valueOf(metricCount));
        s.put("runCount", Integer.valueOf(runCount));
        s.put("queriedMetricCount", Integer.valueOf(queried));
        s.put("queriedRatio", Double.valueOf(ratio));
        s.put("capabilityReadyCount", Integer.valueOf(ready));
        s.put("lineageCycleFree", Boolean.valueOf(cycleFree));
        s.put("health", health);
        s.put("capturedAt", Long.valueOf(at));
        s.put("snapshotId", MetricDomainArchiveRegistry.snapshotIdOf(at));
        return s;
    }

    private static List<JSONObject> list(JSONObject... arr) {
        return new ArrayList<JSONObject>(Arrays.asList(arr));
    }

    @Test
    public void test01_snapshotFields() {
        JSONObject s = MetricDomainArchiveRegistry.snapshotOf(residentSummary(), 1000L);
        assertEquals("DS1000", s.getString("snapshotId"));
        assertEquals(1000L, s.getLongValue("capturedAt"));
        assertEquals("HEALTHY", s.getString("health"));
        assertEquals(2, s.getIntValue("metricCount"));
        assertEquals(1, s.getIntValue("atomicCount"));
        assertEquals(1, s.getIntValue("derivedCount"));
        assertEquals(1, s.getIntValue("domainCount"));
        assertEquals(3, s.getIntValue("dimensionCount"));
        assertEquals(6, s.getIntValue("runCount"));
        assertEquals(2, s.getIntValue("queriedMetricCount"));
        assertEquals(0, s.getIntValue("unqueriedCount"));
        assertEquals(100.0, s.getDoubleValue("queriedRatio"), 0.001);
        assertEquals(1741L, s.getLongValue("totalDurationMs"));
        assertEquals(290, s.getIntValue("avgDurationMs"));
        assertEquals(2, s.getIntValue("lineageNodeCount"));
        assertEquals(1, s.getIntValue("lineageEdgeCount"));
        assertTrue(s.getBooleanValue("lineageCycleFree"));
        assertEquals(11, s.getIntValue("capabilityReadyCount"));
        assertEquals(11, s.getIntValue("capabilityTotalCount"));
        assertTrue(s.getString("summaryLine").contains("能力就绪 11/11"));
        assertNotNull(s.getString("fingerPrint"));
    }

    @Test
    public void test02_snapshotNullSummary() {
        JSONObject s = MetricDomainArchiveRegistry.snapshotOf(null, 0L);
        assertEquals("DS0", s.getString("snapshotId"));
        assertEquals(0L, s.getLongValue("capturedAt"));
        assertEquals("EMPTY", s.getString("health"));
        assertEquals(0, s.getIntValue("metricCount"));
        assertEquals(0.0, s.getDoubleValue("queriedRatio"), 0.001);
        assertFalse(s.getBooleanValue("lineageCycleFree"));
        assertEquals("", s.getString("summaryLine"));
    }

    @Test
    public void test03_fingerprint() {
        JSONObject a = MetricDomainArchiveRegistry.snapshotOf(residentSummary(), 1000L);
        JSONObject b = MetricDomainArchiveRegistry.snapshotOf(residentSummary(), 2000L);
        assertEquals(MetricDomainArchiveRegistry.fingerprintOf(a), MetricDomainArchiveRegistry.fingerprintOf(b));
        String fp = MetricDomainArchiveRegistry.fingerprintOf(a);
        assertEquals("HEALTHY|2|6|2|2|11|11", fp);
        JSONObject c = snap(2, 8, 2, 100.0, 11, true, "HEALTHY", 3000L);
        assertFalse(fp.equals(MetricDomainArchiveRegistry.fingerprintOf(c)));
        JSONObject d = snap(2, 6, 2, 100.0, 11, true, "PARTIAL", 3000L);
        assertFalse(fp.equals(MetricDomainArchiveRegistry.fingerprintOf(d)));
        assertEquals("", MetricDomainArchiveRegistry.fingerprintOf(null));
    }

    @Test
    public void test04_mergeFirstAppend() {
        JSONObject s = MetricDomainArchiveRegistry.snapshotOf(residentSummary(), 1000L);
        JSONObject m = MetricDomainArchiveRegistry.mergeSnapshot(new ArrayList<JSONObject>(), s, 30);
        assertTrue(m.getBooleanValue("appended"));
        assertFalse(m.getBooleanValue("replaced"));
        assertEquals(0, m.getIntValue("dropped"));
        assertEquals(1, m.getIntValue("total"));
        assertEquals(1, m.getJSONArray("snapshots").size());
        assertEquals("DS1000", m.getJSONArray("snapshots").getJSONObject(0).getString("snapshotId"));
    }

    @Test
    public void test05_mergeSameFingerprintReplace() {
        JSONObject s1 = MetricDomainArchiveRegistry.snapshotOf(residentSummary(), 1000L);
        JSONObject s2 = MetricDomainArchiveRegistry.snapshotOf(residentSummary(), 2000L);
        JSONObject m = MetricDomainArchiveRegistry.mergeSnapshot(list(s1), s2, 30);
        assertTrue(m.getBooleanValue("replaced"));
        assertFalse(m.getBooleanValue("appended"));
        assertEquals(1, m.getIntValue("total"));
        JSONObject last = m.getJSONArray("snapshots").getJSONObject(0);
        assertEquals(2000L, last.getLongValue("capturedAt"));
        assertEquals("DS2000", last.getString("snapshotId"));
    }

    @Test
    public void test06_mergeDifferentFingerprintAppend() {
        JSONObject s1 = snap(1, 1, 1, 100.0, 9, true, "HEALTHY", 1000L);
        JSONObject s2 = MetricDomainArchiveRegistry.snapshotOf(residentSummary(), 2000L);
        JSONObject s3 = snap(2, 8, 2, 100.0, 11, true, "HEALTHY", 3000L);
        JSONObject m = MetricDomainArchiveRegistry.mergeSnapshot(list(s1, s2), s3, 30);
        assertTrue(m.getBooleanValue("appended"));
        assertFalse(m.getBooleanValue("replaced"));
        assertEquals(3, m.getIntValue("total"));
        assertEquals("DS1000", m.getJSONArray("snapshots").getJSONObject(0).getString("snapshotId"));
        assertEquals("DS2000", m.getJSONArray("snapshots").getJSONObject(1).getString("snapshotId"));
        assertEquals("DS3000", m.getJSONArray("snapshots").getJSONObject(2).getString("snapshotId"));
    }

    @Test
    public void test07_mergeRingTrim() {
        JSONObject s1 = snap(1, 1, 1, 100.0, 9, true, "HEALTHY", 1000L);
        JSONObject s2 = snap(2, 2, 2, 100.0, 10, true, "HEALTHY", 2000L);
        JSONObject s3 = snap(3, 3, 3, 100.0, 11, true, "HEALTHY", 3000L);
        JSONObject s4 = snap(4, 4, 4, 100.0, 11, true, "HEALTHY", 4000L);
        JSONObject m = MetricDomainArchiveRegistry.mergeSnapshot(list(s1, s2, s3), s4, 3);
        assertTrue(m.getBooleanValue("appended"));
        assertEquals(1, m.getIntValue("dropped"));
        assertEquals(3, m.getIntValue("total"));
        JSONArray arr = m.getJSONArray("snapshots");
        assertEquals("DS2000", arr.getJSONObject(0).getString("snapshotId"));
        assertEquals("DS4000", arr.getJSONObject(2).getString("snapshotId"));
    }

    @Test
    public void test08_normalizeAndParseKeep() {
        assertEquals(30, MetricDomainArchiveRegistry.normalizeKeep(0));
        assertEquals(30, MetricDomainArchiveRegistry.normalizeKeep(-5));
        assertEquals(100, MetricDomainArchiveRegistry.normalizeKeep(200));
        assertEquals(100, MetricDomainArchiveRegistry.normalizeKeep(100));
        assertEquals(5, MetricDomainArchiveRegistry.normalizeKeep(5));
        assertEquals(30, MetricDomainArchiveRegistry.parseMaxKeep(null));
        assertEquals(30, MetricDomainArchiveRegistry.parseMaxKeep("abc"));
        assertEquals(30, MetricDomainArchiveRegistry.parseMaxKeep("  "));
        assertEquals(3, MetricDomainArchiveRegistry.parseMaxKeep("3"));
        assertEquals(100, MetricDomainArchiveRegistry.parseMaxKeep("999"));
    }

    @Test
    public void test09_mergeNullInputs() {
        JSONObject m = MetricDomainArchiveRegistry.mergeSnapshot(null, null, 0);
        assertFalse(m.getBooleanValue("appended"));
        assertFalse(m.getBooleanValue("replaced"));
        assertEquals(0, m.getIntValue("dropped"));
        assertEquals(0, m.getIntValue("total"));
        assertEquals(0, m.getJSONArray("snapshots").size());
    }

    @Test
    public void test10_diffNoChange() {
        JSONObject a = MetricDomainArchiveRegistry.snapshotOf(residentSummary(), 1000L);
        JSONObject b = MetricDomainArchiveRegistry.snapshotOf(residentSummary(), 2000L);
        JSONObject d = MetricDomainArchiveRegistry.diff(a, b);
        assertTrue(d.getBooleanValue("comparable"));
        assertFalse(d.getBooleanValue("changed"));
        assertEquals(0, d.getIntValue("changeCount"));
        assertFalse(d.getBooleanValue("healthChanged"));
        assertEquals(0, d.getJSONArray("changes").size());
        assertEquals("总览归档对比：无变化", d.getString("summaryLine"));
    }

    @Test
    public void test11_diffNumericChanges() {
        JSONObject before = snap(2, 6, 1, 50.0, 9, true, "HEALTHY", 1000L);
        JSONObject after = snap(3, 8, 2, 100.0, 11, true, "HEALTHY", 2000L);
        JSONObject d = MetricDomainArchiveRegistry.diff(before, after);
        assertTrue(d.getBooleanValue("comparable"));
        assertTrue(d.getBooleanValue("changed"));
        assertEquals(5, d.getIntValue("changeCount"));
        assertEquals(5, d.getIntValue("increasedCount"));
        assertEquals(0, d.getIntValue("decreasedCount"));
        JSONObject first = d.getJSONArray("changes").getJSONObject(0);
        assertEquals("metricCount", first.getString("field"));
        assertEquals("指标数", first.getString("label"));
        assertEquals(2, first.getIntValue("before"));
        assertEquals(3, first.getIntValue("after"));
        assertEquals(1, first.getIntValue("delta"));
        assertEquals("+1", first.getString("deltaText"));
        String line = d.getString("summaryLine");
        assertTrue(line.startsWith("总览归档对比：5 项变化——"));
        assertTrue(line.contains("指标数 2 → 3（+1）"));
        assertTrue(line.contains("执行次数 6 → 8（+2）"));
        assertTrue(line.contains("覆盖率% 50.0 → 100.0（+50）"));
    }

    @Test
    public void test12_diffRateAndBool() {
        JSONObject before = snap(2, 6, 1, 50.0, 9, true, "HEALTHY", 1000L);
        JSONObject after = snap(2, 6, 1, 100.0, 9, false, "HEALTHY", 2000L);
        JSONObject d = MetricDomainArchiveRegistry.diff(before, after);
        assertEquals(2, d.getIntValue("changeCount"));
        assertEquals(1, d.getIntValue("increasedCount"));
        assertEquals(1, d.getIntValue("decreasedCount"));
        JSONObject rate = d.getJSONArray("changes").getJSONObject(0);
        assertEquals("queriedRatio", rate.getString("field"));
        assertEquals("覆盖率%", rate.getString("label"));
        assertEquals(50.0, rate.getDoubleValue("before"), 0.001);
        assertEquals(100.0, rate.getDoubleValue("after"), 0.001);
        assertEquals(50.0, rate.getDoubleValue("delta"), 0.001);
        assertEquals("+50", rate.getString("deltaText"));
        JSONObject bool = d.getJSONArray("changes").getJSONObject(1);
        assertEquals("lineageCycleFree", bool.getString("field"));
        assertTrue(bool.getBooleanValue("before"));
        assertFalse(bool.getBooleanValue("after"));
        assertEquals(-1, bool.getIntValue("delta"));
        assertEquals("-1", bool.getString("deltaText"));
    }

    @Test
    public void test13_diffHealthChangedOnly() {
        JSONObject before = snap(2, 6, 2, 100.0, 11, true, "HEALTHY", 1000L);
        JSONObject after = snap(2, 6, 2, 100.0, 11, true, "PARTIAL", 2000L);
        JSONObject d = MetricDomainArchiveRegistry.diff(before, after);
        assertTrue(d.getBooleanValue("comparable"));
        assertTrue(d.getBooleanValue("changed"));
        assertEquals(0, d.getIntValue("changeCount"));
        assertTrue(d.getBooleanValue("healthChanged"));
        assertEquals("HEALTHY", d.getString("healthBefore"));
        assertEquals("PARTIAL", d.getString("healthAfter"));
        assertEquals("总览归档对比：1 项变化——健康度 HEALTHY → PARTIAL", d.getString("summaryLine"));
        assertEquals(1, MetricDomainArchiveRegistry.changeTotalOf(d));
    }

    @Test
    public void test14_diffNullNotComparable() {
        JSONObject after = snap(2, 6, 2, 100.0, 11, true, "HEALTHY", 1000L);
        JSONObject d = MetricDomainArchiveRegistry.diff(null, after);
        assertFalse(d.getBooleanValue("comparable"));
        assertFalse(d.getBooleanValue("changed"));
        assertEquals(0, d.getIntValue("changeCount"));
        assertNull(d.get("healthBefore"));
        assertEquals("HEALTHY", d.getString("healthAfter"));
        assertEquals(0, d.getJSONArray("changes").size());
        assertEquals("总览归档对比：无法对比（缺少历史快照）", d.getString("summaryLine"));
        assertEquals(0, MetricDomainArchiveRegistry.changeTotalOf(d));
        assertEquals(0, MetricDomainArchiveRegistry.changeTotalOf(null));
    }

    @Test
    public void test15_diffNegativeDeltas() {
        JSONObject before = snap(3, 8, 2, 100.0, 11, true, "HEALTHY", 1000L);
        JSONObject after = snap(2, 6, 1, 50.0, 9, true, "HEALTHY", 2000L);
        JSONObject d = MetricDomainArchiveRegistry.diff(before, after);
        assertEquals(5, d.getIntValue("changeCount"));
        assertEquals(0, d.getIntValue("increasedCount"));
        assertEquals(5, d.getIntValue("decreasedCount"));
        JSONObject first = d.getJSONArray("changes").getJSONObject(0);
        assertEquals(-1, first.getIntValue("delta"));
        assertEquals("-1", first.getString("deltaText"));
        assertTrue(d.getString("summaryLine").contains("指标数 3 → 2（-1）"));
    }

    @Test
    public void test16_trendSeriesSorted() {
        JSONObject s1 = snap(1, 1, 1, 100.0, 9, true, "HEALTHY", 1000L);
        JSONObject s2 = snap(2, 6, 2, 100.0, 11, true, "HEALTHY", 2000L);
        JSONObject s3 = snap(3, 7, 2, 66.7, 11, true, "PARTIAL", 3000L);
        JSONObject t = MetricDomainArchiveRegistry.trendSeries(list(s3, null, s1, s2));
        assertEquals(3, t.getIntValue("count"));
        JSONArray ready = t.getJSONArray("readyCounts");
        assertEquals(9, ready.getIntValue(0));
        assertEquals(11, ready.getIntValue(1));
        assertEquals(11, ready.getIntValue(2));
        assertEquals(1, t.getJSONArray("queriedCounts").getIntValue(0));
        assertEquals(2, t.getJSONArray("queriedCounts").getIntValue(2));
        assertEquals(1, t.getJSONArray("metricCounts").getIntValue(0));
        assertEquals(3, t.getJSONArray("metricCounts").getIntValue(2));
        assertEquals("HEALTHY", t.getJSONArray("healths").getString(0));
        assertEquals("PARTIAL", t.getJSONArray("healths").getString(2));
        assertEquals(1000L, t.getJSONArray("times").getLongValue(0));
        assertEquals(3000L, t.getJSONArray("times").getLongValue(2));
    }

    @Test
    public void test17_trendSeriesEmpty() {
        JSONObject t = MetricDomainArchiveRegistry.trendSeries(null);
        assertEquals(0, t.getIntValue("count"));
        assertEquals(0, t.getJSONArray("times").size());
        JSONObject t2 = MetricDomainArchiveRegistry.trendSeries(new ArrayList<JSONObject>());
        assertEquals(0, t2.getIntValue("count"));
    }

    @Test
    public void test18_trendSvgStructure() {
        JSONObject s1 = snap(2, 6, 1, 50.0, 9, true, "HEALTHY", 1000L);
        JSONObject s2 = snap(2, 8, 2, 100.0, 11, true, "HEALTHY", 2000L);
        JSONObject t = MetricDomainArchiveRegistry.buildTrendSvg(list(s2, s1));
        assertFalse(t.getBooleanValue("empty"));
        assertEquals(660, t.getIntValue("width"));
        assertEquals(240, t.getIntValue("height"));
        assertEquals(2, t.getIntValue("pointCount"));
        String svg = t.getString("svg");
        assertTrue(svg.startsWith("<svg"));
        assertTrue(svg.contains("指标域归档趋势"));
        assertTrue(svg.contains("共 2 次快照"));
        assertTrue(svg.contains("polyline"));
        assertTrue(svg.contains(MetricDomainArchiveRegistry.READY_COLOR));
        assertTrue(svg.contains(MetricDomainArchiveRegistry.QUERIED_COLOR));
        assertTrue(svg.contains("能力就绪度（峰值 11）"));
        assertTrue(svg.contains("已覆盖指标（峰值 2）"));
        assertTrue(svg.contains("<title>能力就绪度 9</title>"));
        assertTrue(svg.contains("<title>已覆盖指标 2</title>"));
        JSONArray lines = t.getJSONArray("lines");
        assertEquals(2, lines.size());
        JSONObject ready = lines.getJSONObject(0);
        assertEquals("ready", ready.getString("key"));
        assertEquals(11, ready.getIntValue("max"));
        assertEquals(2, ready.getJSONArray("points").size());
        assertEquals(9, ready.getJSONArray("points").getJSONObject(0).getIntValue("value"));
        assertEquals(11, ready.getJSONArray("points").getJSONObject(1).getIntValue("value"));
        JSONObject queried = lines.getJSONObject(1);
        assertEquals("queried", queried.getString("key"));
        assertEquals(2, queried.getIntValue("max"));
        assertEquals(1, queried.getJSONArray("points").getJSONObject(0).getIntValue("value"));
    }

    @Test
    public void test19_trendSvgPlaceholder() {
        JSONObject t = MetricDomainArchiveRegistry.buildTrendSvg(new ArrayList<JSONObject>());
        assertTrue(t.getBooleanValue("empty"));
        assertEquals(660, t.getIntValue("width"));
        assertEquals(120, t.getIntValue("height"));
        assertEquals(0, t.getIntValue("pointCount"));
        assertEquals(0, t.getJSONArray("lines").size());
        assertTrue(t.getString("svg").contains("暂无归档快照"));
        assertTrue(t.getString("svg").startsWith("<svg"));
    }

    @Test
    public void test20_buildViewSingle() {
        JSONObject s1 = MetricDomainArchiveRegistry.snapshotOf(residentSummary(), 1000L);
        JSONObject v = MetricDomainArchiveRegistry.buildView(list(s1));
        assertEquals(1, v.getIntValue("total"));
        assertNotNull(v.getJSONObject("latest"));
        assertNull(v.get("previous"));
        JSONObject d = v.getJSONObject("diff");
        assertFalse(d.getBooleanValue("comparable"));
        assertTrue(v.getString("summaryLine").contains("共 1 次快照"));
        assertTrue(v.getString("summaryLine").contains("指标 2 个"));
        assertTrue(v.getString("summaryLine").contains("能力就绪 11/11"));
        assertTrue(v.getString("summaryLine").contains("暂无对比基线"));
        assertEquals(1, v.getJSONObject("trend").getIntValue("pointCount"));
    }

    @Test
    public void test21_buildViewMultiple() {
        JSONObject s1 = snap(2, 6, 1, 50.0, 9, true, "HEALTHY", 1000L);
        JSONObject s2 = snap(2, 6, 2, 100.0, 11, true, "HEALTHY", 2000L);
        JSONObject s3 = snap(2, 8, 2, 100.0, 11, true, "HEALTHY", 3000L);
        JSONObject v = MetricDomainArchiveRegistry.buildView(list(s3, s1, s2));
        assertEquals(3, v.getIntValue("total"));
        assertEquals(3000L, v.getJSONObject("latest").getLongValue("capturedAt"));
        assertEquals(2000L, v.getJSONObject("previous").getLongValue("capturedAt"));
        JSONObject d = v.getJSONObject("diff");
        assertTrue(d.getBooleanValue("comparable"));
        assertEquals(1, d.getIntValue("changeCount"));
        assertEquals("runCount", d.getJSONArray("changes").getJSONObject(0).getString("field"));
        assertTrue(v.getString("summaryLine").contains("共 3 次快照"));
        assertTrue(v.getString("summaryLine").contains("较上次 1 项变化"));
        assertEquals(3, v.getJSONObject("trend").getIntValue("pointCount"));
    }

    @Test
    public void test22_archiveFirst() {
        JSONObject r = MetricDomainArchiveRegistry.archiveOf(new ArrayList<JSONObject>(), residentSummary(), 1000L, 30);
        assertTrue(r.getBooleanValue("appended"));
        assertFalse(r.getBooleanValue("replaced"));
        assertEquals(0, r.getIntValue("dropped"));
        assertEquals(1, r.getIntValue("total"));
        assertEquals("DS1000", r.getString("snapshotId"));
        assertEquals(1, r.getJSONArray("mergedSnapshots").size());
        assertNotNull(r.getJSONObject("latest"));
        assertNull(r.get("previous"));
        String line = r.getString("summaryLine");
        assertTrue(line.startsWith("指标域归档：首次归档 DS1000"));
        assertTrue(line.contains("指标 2 个"));
        assertTrue(line.contains("能力就绪 11/11"));
        assertTrue(line.contains("健康度 HEALTHY"));
        assertFalse(r.getJSONObject("diff").getBooleanValue("comparable"));
    }

    @Test
    public void test23_archiveSameFingerprint() {
        JSONObject s1 = MetricDomainArchiveRegistry.snapshotOf(residentSummary(), 1000L);
        JSONObject r = MetricDomainArchiveRegistry.archiveOf(list(s1), residentSummary(), 2000L, 30);
        assertTrue(r.getBooleanValue("replaced"));
        assertFalse(r.getBooleanValue("appended"));
        assertEquals(1, r.getIntValue("total"));
        JSONObject merged = r.getJSONArray("mergedSnapshots").getJSONObject(0);
        assertEquals(2000L, merged.getLongValue("capturedAt"));
        String line = r.getString("summaryLine");
        assertTrue(line.startsWith("指标域归档：快照指纹一致，刷新时间 DS2000"));
        assertFalse(line.contains("较上次"));
    }

    @Test
    public void test24_archiveChanged() {
        JSONObject s1 = snap(2, 6, 1, 50.0, 9, true, "HEALTHY", 1000L);
        JSONObject r = MetricDomainArchiveRegistry.archiveOf(list(s1), residentSummary(), 3000L, 30);
        assertTrue(r.getBooleanValue("appended"));
        assertFalse(r.getBooleanValue("replaced"));
        assertEquals(2, r.getIntValue("total"));
        String line = r.getString("summaryLine");
        assertTrue(line.startsWith("指标域归档：新增快照 DS3000"));
        assertTrue(line.contains("较上次"));
        assertEquals("DS3000", r.getString("snapshotId"));
        JSONObject d = r.getJSONObject("diff");
        assertTrue(d.getBooleanValue("comparable"));
        assertTrue(d.getBooleanValue("changed"));
        assertTrue(d.getIntValue("changeCount") > 0);
        assertEquals(0, r.getIntValue("dropped"));
    }

    @Test
    public void test25_archiveTrimSummary() {
        JSONObject s1 = snap(1, 1, 1, 100.0, 9, true, "HEALTHY", 1000L);
        JSONObject s2 = snap(2, 2, 2, 100.0, 10, true, "HEALTHY", 2000L);
        JSONObject r = MetricDomainArchiveRegistry.archiveOf(list(s1, s2), residentSummary(), 3000L, 2);
        assertTrue(r.getBooleanValue("appended"));
        assertEquals(2, r.getIntValue("total"));
        assertTrue(r.getString("summaryLine").contains("已裁剪最旧 1 条"));
        JSONArray merged = r.getJSONArray("mergedSnapshots");
        assertEquals(2000L, merged.getJSONObject(0).getLongValue("capturedAt"));
        assertEquals(3000L, merged.getJSONObject(1).getLongValue("capturedAt"));
    }

    @Test
    public void test26_xmlEscape() {
        assertEquals("a&amp;b&lt;c&gt;d&quot;e&#39;f", MetricDomainArchiveRegistry.xmlEscape("a&b<c>d\"e'f"));
        assertEquals("", MetricDomainArchiveRegistry.xmlEscape(null));
        assertEquals("原样", MetricDomainArchiveRegistry.xmlEscape("原样"));
    }

    @Test
    public void test27_formatTime() {
        assertEquals("-", MetricDomainArchiveRegistry.formatTime(0L));
        assertEquals("-", MetricDomainArchiveRegistry.formatTime(-1L));
        String t = MetricDomainArchiveRegistry.formatTime(1798815824479L);
        assertTrue(t.matches("\\d{2}-\\d{2} \\d{2}:\\d{2}"));
    }

    @Test
    public void test28_snapshotStringNumbers() {
        JSONObject sum = new JSONObject();
        sum.put("health", "  WARN ");
        sum.put("metricCount", "3");
        sum.put("queriedRatio", "66.7");
        sum.put("capabilityReadyCount", "10");
        sum.put("capabilityTotalCount", "11");
        sum.put("lineageCycleFree", "true");
        sum.put("totalDurationMs", "1741");
        JSONObject s = MetricDomainArchiveRegistry.snapshotOf(sum, 500L);
        assertEquals("WARN", s.getString("health"));
        assertEquals(3, s.getIntValue("metricCount"));
        assertEquals(66.7, s.getDoubleValue("queriedRatio"), 0.001);
        assertEquals(10, s.getIntValue("capabilityReadyCount"));
        assertEquals(11, s.getIntValue("capabilityTotalCount"));
        assertTrue(s.getBooleanValue("lineageCycleFree"));
        assertEquals(1741L, s.getLongValue("totalDurationMs"));
    }

    @Test
    public void test29_snapshotDoesNotMutateSummary() {
        JSONObject sum = residentSummary();
        String before = sum.toJSONString();
        MetricDomainArchiveRegistry.snapshotOf(sum, 1000L);
        assertEquals(before, sum.toJSONString());
    }

    @Test
    public void test30_trendSvgSinglePointCentered() {
        JSONObject s1 = snap(2, 6, 2, 100.0, 11, true, "HEALTHY", 1000L);
        JSONObject t = MetricDomainArchiveRegistry.buildTrendSvg(list(s1));
        assertEquals(1, t.getIntValue("pointCount"));
        assertFalse(t.getBooleanValue("empty"));
        double expectedX = MetricDomainArchiveRegistry.LEFT + MetricDomainArchiveRegistry.PLOT_WIDTH / 2.0;
        JSONObject ready = t.getJSONArray("lines").getJSONObject(0);
        double x = ready.getJSONArray("points").getJSONObject(0).getDoubleValue("x");
        assertEquals(expectedX, x, 0.001);
    }
}
