/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.biz.warehouse;

import com.alibaba.fastjson2.JSONObject;
import org.junit.Test;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Wave214：入仓链路运维纯函数测试（周期归一 / 启用归一 / 时间解析 / 延迟计算与定级 /
 * 延迟文本 / 类型归一 / 评估 / 告警与异常恢复判定 / 汇总 / 巡检播报 / 历史环形与筛选）。
 *
 * @author DBDataSync
 * @version 2.2.1
 * @date 2027-01-02
 */
public class Wave214IngestOpsTest {

    /** 固定基准时间（整秒毫秒——便于格式化回读） */
    private static final long NOW = 1798848000000L;

    private static final long MIN = 60L * 1000L;

    private static final long HOUR = 60L * MIN;

    private static final long DAY = 24L * HOUR;

    private static String fmt(long ms) {
        return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(new Date(ms));
    }

    private static JSONObject monitor(String id, String taskId, String taskName,
                                      long lastSuccessAt, int intervalMinutes, boolean enabled) {
        JSONObject m = new JSONObject();
        m.put("id", id);
        m.put("taskId", taskId);
        m.put("taskName", taskName);
        m.put("expectedIntervalMinutes", intervalMinutes);
        m.put("lastSuccessAt", lastSuccessAt);
        m.put("enabled", enabled);
        return m;
    }

    private static JSONObject catalogTask(String id, String name, String type, String updateTime) {
        JSONObject t = new JSONObject();
        t.put("id", id);
        t.put("name", name);
        t.put("type", type);
        t.put("updateTime", updateTime);
        return t;
    }

    private static JSONObject evaluation(String monitorId, String taskName, String level, Long delayMs) {
        JSONObject e = new JSONObject();
        e.put("monitorId", monitorId);
        e.put("taskName", taskName);
        e.put("delayLevel", level);
        e.put("delayMs", delayMs);
        e.put("delayText", delayMs == null ? "" : IngestOpsRegistry.formatDelay(delayMs));
        e.put("expectedIntervalMinutes", 30);
        return e;
    }

    @Test
    public void testNormalizeIntervalDefaultsAndValid() {
        assertEquals(30, IngestOpsRegistry.normalizeInterval(null));
        assertEquals(30, IngestOpsRegistry.normalizeInterval(""));
        assertEquals(30, IngestOpsRegistry.normalizeInterval("   "));
        assertEquals(15, IngestOpsRegistry.normalizeInterval("15"));
        assertEquals(60, IngestOpsRegistry.normalizeInterval(" 60 "));
        assertEquals(1, IngestOpsRegistry.normalizeInterval("1"));
        assertEquals(1440, IngestOpsRegistry.normalizeInterval("1440"));
    }

    @Test(expected = IllegalArgumentException.class)
    public void testNormalizeIntervalInvalidNumber() {
        IngestOpsRegistry.normalizeInterval("abc");
    }

    @Test(expected = IllegalArgumentException.class)
    public void testNormalizeIntervalOutOfRangeZero() {
        IngestOpsRegistry.normalizeInterval("0");
    }

    @Test(expected = IllegalArgumentException.class)
    public void testNormalizeIntervalOutOfRangeTooLarge() {
        IngestOpsRegistry.normalizeInterval("1441");
    }

    @Test
    public void testNormalizeEnabledValues() {
        assertTrue(IngestOpsRegistry.normalizeEnabled(null));
        assertTrue(IngestOpsRegistry.normalizeEnabled(""));
        assertTrue(IngestOpsRegistry.normalizeEnabled("true"));
        assertTrue(IngestOpsRegistry.normalizeEnabled("1"));
        assertTrue(IngestOpsRegistry.normalizeEnabled("ON"));
        assertTrue(IngestOpsRegistry.normalizeEnabled("yes"));
        assertFalse(IngestOpsRegistry.normalizeEnabled("false"));
        assertFalse(IngestOpsRegistry.normalizeEnabled("0"));
        assertFalse(IngestOpsRegistry.normalizeEnabled("off"));
        assertFalse(IngestOpsRegistry.normalizeEnabled("NO"));
    }

    @Test(expected = IllegalArgumentException.class)
    public void testNormalizeEnabledInvalid() {
        IngestOpsRegistry.normalizeEnabled("maybe");
    }

    @Test
    public void testParseTimeMillisAndDatetime() {
        assertEquals(Long.valueOf(1800000000000L), IngestOpsRegistry.parseTime("1800000000000"));
        assertEquals(Long.valueOf(NOW), IngestOpsRegistry.parseTime(fmt(NOW)));
        assertEquals(Long.valueOf(NOW - 20 * MIN), IngestOpsRegistry.parseTime(" " + fmt(NOW - 20 * MIN) + " "));
        assertNull(IngestOpsRegistry.parseTime(null));
        assertNull(IngestOpsRegistry.parseTime(""));
        assertNull(IngestOpsRegistry.parseTime("not-a-time"));
        assertNull(IngestOpsRegistry.parseTime("2027-13-40 99:99:99"));
        assertNull(IngestOpsRegistry.parseTime("2027-01-02"));
    }

    @Test
    public void testComputeDelayMs() {
        assertNull(IngestOpsRegistry.computeDelayMs(NOW, null));
        assertEquals(Long.valueOf(10 * MIN), IngestOpsRegistry.computeDelayMs(NOW, NOW - 10 * MIN));
        assertEquals(Long.valueOf(0L), IngestOpsRegistry.computeDelayMs(NOW, NOW + 5000));
        assertEquals(Long.valueOf(0L), IngestOpsRegistry.computeDelayMs(NOW, NOW));
    }

    @Test
    public void testDelayLevelBoundaries() {
        long interval = 30 * MIN;
        assertEquals("UNKNOWN", IngestOpsRegistry.delayLevel(null, interval));
        assertEquals("OK", IngestOpsRegistry.delayLevel(0L, interval));
        assertEquals("OK", IngestOpsRegistry.delayLevel(interval, interval));
        assertEquals("WARN", IngestOpsRegistry.delayLevel(interval + 1, interval));
        assertEquals("WARN", IngestOpsRegistry.delayLevel(3 * interval, interval));
        assertEquals("CRITICAL", IngestOpsRegistry.delayLevel(3 * interval + 1, interval));
        assertEquals("CRITICAL", IngestOpsRegistry.delayLevel(1000L, 0L));
        assertEquals(Arrays.asList("OK", "WARN", "CRITICAL", "UNKNOWN", "DISABLED"),
                IngestOpsRegistry.LEVELS);
    }

    @Test
    public void testFormatDelay() {
        assertEquals("45s", IngestOpsRegistry.formatDelay(45000L));
        assertEquals("59s", IngestOpsRegistry.formatDelay(59999L));
        assertEquals("1m", IngestOpsRegistry.formatDelay(MIN));
        assertEquals("12m", IngestOpsRegistry.formatDelay(12 * MIN));
        assertEquals("1h", IngestOpsRegistry.formatDelay(HOUR));
        assertEquals("3h20m", IngestOpsRegistry.formatDelay(3 * HOUR + 20 * MIN));
        assertEquals("2d", IngestOpsRegistry.formatDelay(2 * DAY));
        assertEquals("2d5h", IngestOpsRegistry.formatDelay(2 * DAY + 5 * HOUR));
        assertEquals("0s", IngestOpsRegistry.formatDelay(-5L));
    }

    @Test
    public void testNormalizeType() {
        assertEquals("SYNC", IngestOpsRegistry.normalizeType(null));
        assertEquals("SYNC", IngestOpsRegistry.normalizeType(""));
        assertEquals("SYNC", IngestOpsRegistry.normalizeType("mapping"));
        assertEquals("SYNC", IngestOpsRegistry.normalizeType("database_sync"));
        assertEquals("SYNC", IngestOpsRegistry.normalizeType("SYNC"));
        assertEquals("ETL", IngestOpsRegistry.normalizeType("etl"));
        assertEquals("COMPARE", IngestOpsRegistry.normalizeType("validate_sync"));
        assertEquals("COMPARE", IngestOpsRegistry.normalizeType("compare"));
        assertEquals("CUSTOM", IngestOpsRegistry.normalizeType(" custom "));
        assertEquals(Arrays.asList("SYNC", "COMPARE", "ETL"), IngestOpsRegistry.TASK_TYPES);
    }

    @Test
    public void testValidateMonitor() {
        assertEquals("", IngestOpsRegistry.validateMonitor("任务A", ""));
        assertEquals("", IngestOpsRegistry.validateMonitor("", "task-1"));
        assertEquals("", IngestOpsRegistry.validateMonitor("任务A", "task-1"));
        assertFalse(IngestOpsRegistry.validateMonitor("", "").isEmpty());
        assertFalse(IngestOpsRegistry.validateMonitor(null, null).isEmpty());
        assertTrue(IngestOpsRegistry.validateMonitor(" ", "  ").contains("至少填写一项"));
    }

    @Test
    public void testEvaluateOkManual() {
        JSONObject e = IngestOpsRegistry.evaluate(NOW,
                monitor("m1", "1570391929588420608", "LIVE-同步", NOW - 10 * MIN, 30, true), null);
        assertEquals("m1", e.getString("monitorId"));
        assertEquals("LIVE-同步", e.getString("taskName"));
        assertEquals("SYNC", e.getString("taskType"));
        assertEquals("OK", e.getString("delayLevel"));
        assertEquals(Long.valueOf(10 * MIN), e.getLong("delayMs"));
        assertEquals("10m", e.getString("delayText"));
        assertEquals("manual", e.getString("lastSuccessSource"));
        assertEquals(Long.valueOf(NOW - 10 * MIN), e.getLong("lastSuccessAt"));
        assertEquals(30, e.getIntValue("expectedIntervalMinutes"));
        assertFalse(e.getBooleanValue("alert"));
        assertFalse(e.getBooleanValue("inCatalog"));
        assertTrue(e.getBooleanValue("enabled"));
    }

    @Test
    public void testEvaluateWarn() {
        JSONObject e = IngestOpsRegistry.evaluate(NOW,
                monitor("m2", "", "延迟任务", NOW - 45 * MIN, 30, true), null);
        assertEquals("WARN", e.getString("delayLevel"));
        assertEquals("45m", e.getString("delayText"));
        assertTrue(e.getBooleanValue("alert"));
    }

    @Test
    public void testEvaluateCritical() {
        JSONObject e = IngestOpsRegistry.evaluate(NOW,
                monitor("m3", "", "严重延迟任务", NOW - 120 * MIN, 30, true), null);
        assertEquals("CRITICAL", e.getString("delayLevel"));
        assertEquals("2h", e.getString("delayText"));
        assertTrue(e.getBooleanValue("alert"));
    }

    @Test
    public void testEvaluateUnknown() {
        JSONObject e = IngestOpsRegistry.evaluate(NOW,
                monitor("m4", "", "无记录任务", 0L, 30, true), null);
        assertEquals("UNKNOWN", e.getString("delayLevel"));
        assertNull(e.get("delayMs"));
        assertEquals("", e.getString("delayText"));
        assertEquals("none", e.getString("lastSuccessSource"));
        assertNull(e.get("lastSuccessAt"));
        assertFalse(e.getBooleanValue("alert"));
    }

    @Test
    public void testEvaluateCatalogFallback() {
        JSONObject meta = catalogTask("1570391929588420608", "LIVE-同步-MySQL170-订单与用户", "mapping",
                fmt(NOW - 20 * MIN));
        JSONObject e = IngestOpsRegistry.evaluate(NOW,
                monitor("m5", "1570391929588420608", "", 0L, 30, true), meta);
        assertEquals("task-catalog", e.getString("lastSuccessSource"));
        assertEquals(Long.valueOf(20 * MIN), e.getLong("delayMs"));
        assertEquals("20m", e.getString("delayText"));
        assertEquals("OK", e.getString("delayLevel"));
        assertEquals("LIVE-同步-MySQL170-订单与用户", e.getString("taskName"));
        assertEquals("SYNC", e.getString("taskType"));
        assertTrue(e.getBooleanValue("inCatalog"));
    }

    @Test
    public void testEvaluateDisabled() {
        JSONObject e = IngestOpsRegistry.evaluate(NOW,
                monitor("m6", "", "停用任务", NOW - 5 * HOUR, 30, false), null);
        assertEquals("DISABLED", e.getString("delayLevel"));
        assertNull(e.get("delayMs"));
        assertEquals("", e.getString("delayText"));
        assertFalse(e.getBooleanValue("alert"));
        assertFalse(e.getBooleanValue("enabled"));
    }

    @Test
    public void testEvaluateAllWithIndex() {
        Map<String, JSONObject> index = new LinkedHashMap<>();
        index.put("t1", catalogTask("t1", "目录任务", "SYNC", fmt(NOW - 5 * MIN)));
        List<JSONObject> monitors = new ArrayList<>();
        monitors.add(monitor("a", "t1", "", 0L, 30, true));
        monitors.add(monitor("b", "t2", "手填任务", NOW - 50 * MIN, 30, true));
        List<JSONObject> evaluations = IngestOpsRegistry.evaluateAll(NOW, monitors, index);
        assertEquals(2, evaluations.size());
        assertEquals("OK", evaluations.get(0).getString("delayLevel"));
        assertEquals("task-catalog", evaluations.get(0).getString("lastSuccessSource"));
        assertEquals("WARN", evaluations.get(1).getString("delayLevel"));
        assertEquals("manual", evaluations.get(1).getString("lastSuccessSource"));
        assertEquals(0, IngestOpsRegistry.evaluateAll(NOW, null, index).size());
    }

    @Test
    public void testSummarize() {
        List<JSONObject> evaluations = new ArrayList<>();
        evaluations.add(evaluation("a", "任务A", "OK", 1 * MIN));
        evaluations.add(evaluation("b", "任务B", "WARN", 3 * MIN));
        evaluations.add(evaluation("c", "任务C", "CRITICAL", null));
        evaluations.add(evaluation("d", "任务D", "UNKNOWN", null));
        evaluations.add(evaluation("e", "任务E", "DISABLED", null));
        evaluations.add(null);
        JSONObject s = IngestOpsRegistry.summarize(evaluations);
        assertEquals(5, s.getIntValue("total"));
        assertEquals(1, s.getIntValue("ok"));
        assertEquals(1, s.getIntValue("warn"));
        assertEquals(1, s.getIntValue("critical"));
        assertEquals(1, s.getIntValue("unknown"));
        assertEquals(1, s.getIntValue("disabled"));
        assertEquals(2, s.getIntValue("alertCount"));
        assertEquals(Long.valueOf(3 * MIN), s.getLong("maxDelayMs"));
        assertEquals(Long.valueOf(2 * MIN), s.getLong("avgDelayMs"));
    }

    @Test
    public void testSummarizeEmpty() {
        JSONObject s = IngestOpsRegistry.summarize(null);
        assertEquals(0, s.getIntValue("total"));
        assertEquals(0, s.getIntValue("alertCount"));
        assertNull(s.get("maxDelayMs"));
        assertNull(s.get("avgDelayMs"));
    }

    @Test
    public void testDetectRecoveryRecoveredFromWarn() {
        JSONObject previous = new JSONObject();
        List<JSONObject> prevEvals = new ArrayList<>();
        prevEvals.add(evaluation("m1", "任务A", "WARN", 45 * MIN));
        previous.put("evaluations", prevEvals);
        List<JSONObject> cur = new ArrayList<>();
        cur.add(evaluation("m1", "任务A", "OK", 5 * MIN));
        JSONObject r = IngestOpsRegistry.detectRecovery(previous, cur, NOW);
        assertEquals(1, r.getIntValue("recoveredCount"));
        assertEquals(0, r.getIntValue("newAlertCount"));
        assertEquals(0, r.getIntValue("ongoingAlertCount"));
        JSONObject ev = r.getJSONArray("recoveries").getJSONObject(0);
        assertEquals("m1", ev.getString("monitorId"));
        assertEquals("WARN", ev.getString("fromLevel"));
        assertEquals("OK", ev.getString("toLevel"));
        assertEquals(Long.valueOf(NOW), ev.getLong("recoveredAt"));
    }

    @Test
    public void testDetectRecoveryFromUnknown() {
        JSONObject previous = new JSONObject();
        List<JSONObject> prevEvals = new ArrayList<>();
        prevEvals.add(evaluation("m1", "任务A", "UNKNOWN", null));
        previous.put("evaluations", prevEvals);
        List<JSONObject> cur = new ArrayList<>();
        cur.add(evaluation("m1", "任务A", "OK", 2 * MIN));
        JSONObject r = IngestOpsRegistry.detectRecovery(previous, cur, NOW);
        assertEquals(1, r.getIntValue("recoveredCount"));
        assertEquals("UNKNOWN", r.getJSONArray("recoveries").getJSONObject(0).getString("fromLevel"));
    }

    @Test
    public void testDetectRecoveryNewAndOngoing() {
        JSONObject previous = new JSONObject();
        List<JSONObject> prevEvals = new ArrayList<>();
        prevEvals.add(evaluation("m1", "任务A", "WARN", 45 * MIN));
        prevEvals.add(evaluation("m2", "任务B", "OK", 5 * MIN));
        previous.put("evaluations", prevEvals);
        List<JSONObject> cur = new ArrayList<>();
        cur.add(evaluation("m1", "任务A", "CRITICAL", 120 * MIN));
        cur.add(evaluation("m2", "任务B", "WARN", 50 * MIN));
        cur.add(evaluation("m3", "任务C", "WARN", 40 * MIN));
        JSONObject r = IngestOpsRegistry.detectRecovery(previous, cur, NOW);
        assertEquals(0, r.getIntValue("recoveredCount"));
        assertEquals(2, r.getIntValue("newAlertCount"));
        assertEquals(1, r.getIntValue("ongoingAlertCount"));
        JSONObject ongoing = r.getJSONArray("ongoingAlerts").getJSONObject(0);
        assertEquals("m1", ongoing.getString("monitorId"));
        assertEquals("CRITICAL", ongoing.getString("level"));
        assertEquals(30, ongoing.getIntValue("expectedIntervalMinutes"));
    }

    @Test
    public void testDetectRecoveryNoPrevious() {
        List<JSONObject> cur = new ArrayList<>();
        cur.add(evaluation("m1", "任务A", "WARN", 45 * MIN));
        cur.add(evaluation("m2", "任务B", "OK", 5 * MIN));
        JSONObject r = IngestOpsRegistry.detectRecovery(null, cur, NOW);
        assertEquals(0, r.getIntValue("recoveredCount"));
        assertEquals(1, r.getIntValue("newAlertCount"));
        assertEquals(0, r.getIntValue("ongoingAlertCount"));
        assertTrue(r.getJSONArray("recoveries").isEmpty());
    }

    @Test
    public void testFormatCheckLineEmpty() {
        assertEquals("未配置入仓监控项（历史 3 轮）",
                IngestOpsRegistry.formatCheckLine(IngestOpsRegistry.summarize(null), 0, 3));
        assertEquals("未配置入仓监控项（历史 0 轮）",
                IngestOpsRegistry.formatCheckLine(null, 0, -1));
    }

    @Test
    public void testFormatCheckLine() {
        List<JSONObject> evaluations = new ArrayList<>();
        evaluations.add(evaluation("a", "任务A", "OK", 5 * MIN));
        evaluations.add(evaluation("b", "任务B", "WARN", 45 * MIN));
        evaluations.add(evaluation("c", "任务C", "CRITICAL", 120 * MIN));
        String line = IngestOpsRegistry.formatCheckLine(IngestOpsRegistry.summarize(evaluations), 1, 5);
        assertEquals("监控 3 项 · 正常 1 · 延迟 1 · 严重 1 · 未知 0 · 恢复 1（历史 5 轮）", line);
    }

    @Test
    public void testMergeHistoryRing() {
        List<JSONObject> history = new ArrayList<>();
        JSONObject r1 = new JSONObject();
        r1.put("runId", "r1");
        JSONObject r2 = new JSONObject();
        r2.put("runId", "r2");
        JSONObject r3 = new JSONObject();
        r3.put("runId", "r3");
        history.addAll(Arrays.asList(r1, r2, r3));
        JSONObject r4 = new JSONObject();
        r4.put("runId", "r4");
        List<JSONObject> merged = IngestOpsRegistry.mergeHistory(history, r4, 3);
        assertEquals(3, merged.size());
        assertEquals("r2", merged.get(0).getString("runId"));
        assertEquals("r4", merged.get(2).getString("runId"));
        // 默认上限 MAX_HISTORY
        List<JSONObject> empty = IngestOpsRegistry.mergeHistory(null, r1, 0);
        assertEquals(1, empty.size());
        List<JSONObject> big = new ArrayList<>();
        for (int i = 0; i < 60; i++) {
            JSONObject r = new JSONObject();
            r.put("runId", "x" + i);
            big.add(r);
        }
        assertEquals(IngestOpsRegistry.MAX_HISTORY, IngestOpsRegistry.mergeHistory(big, r4, 0).size());
    }

    @Test
    public void testFilterHistoryLatestFirstAndFilter() {
        List<JSONObject> history = new ArrayList<>();
        history.add(round("r1", "任务A"));
        history.add(round("r2", "任务B"));
        history.add(round("r3", "任务A"));
        List<JSONObject> latest2 = IngestOpsRegistry.filterHistory(history, null, 2);
        assertEquals(2, latest2.size());
        assertEquals("r3", latest2.get(0).getString("runId"));
        assertEquals("r2", latest2.get(1).getString("runId"));
        List<JSONObject> filtered = IngestOpsRegistry.filterHistory(history, "任务a", null);
        assertEquals(2, filtered.size());
        assertEquals("r3", filtered.get(0).getString("runId"));
        assertEquals("r1", filtered.get(1).getString("runId"));
        assertTrue(IngestOpsRegistry.filterHistory(history, "不存在", null).isEmpty());
        assertTrue(IngestOpsRegistry.filterHistory(null, null, null).isEmpty());
    }

    private static JSONObject round(String runId, String taskName) {
        JSONObject r = new JSONObject();
        r.put("runId", runId);
        List<JSONObject> evals = new ArrayList<>();
        evals.add(evaluation("m1", taskName, "OK", 5 * MIN));
        r.put("evaluations", evals);
        return r;
    }

    @Test
    public void testCountHistory() {
        assertEquals(0, IngestOpsRegistry.countHistory(null));
        List<JSONObject> history = new ArrayList<>();
        history.add(new JSONObject());
        history.add(new JSONObject());
        assertEquals(2, IngestOpsRegistry.countHistory(history));
    }

    @Test
    public void testEndToEndEvaluateToCheckLine() {
        List<JSONObject> monitors = new ArrayList<>();
        monitors.add(monitor("a", "", "任务A", NOW - 5 * MIN, 30, true));
        monitors.add(monitor("b", "", "任务B", NOW - 45 * MIN, 30, true));
        List<JSONObject> evaluations = IngestOpsRegistry.evaluateAll(NOW, monitors, null);
        JSONObject summary = IngestOpsRegistry.summarize(evaluations);
        assertEquals(2, summary.getIntValue("total"));
        assertEquals(1, summary.getIntValue("ok"));
        assertEquals(1, summary.getIntValue("warn"));
        JSONObject alerts = IngestOpsRegistry.detectRecovery(null, evaluations, NOW);
        assertEquals(1, alerts.getIntValue("newAlertCount"));
        assertEquals("监控 2 项 · 正常 1 · 延迟 1 · 严重 0 · 未知 0 · 恢复 0（历史 1 轮）",
                IngestOpsRegistry.formatCheckLine(summary, alerts.getIntValue("recoveredCount"), 1));
        assertNotNull(summary);
    }
}
