/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.biz.warehouse;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Wave215：入仓链路运维持续深化测试（自定义延迟阈值分级 / 静默窗口 / 告警连续性 /
 * 告警与恢复通知规划 / 通知消息模板 / 通知历史环形与筛选 / 告警生命周期端到端）。
 *
 * @author DBDataSync
 * @version 2.2.1
 * @date 2027-01-02
 */
public class Wave215IngestNotifyTest {

    /** 固定基准时间 */
    private static final long NOW = 1798848000000L;

    private static final long MIN = 60L * 1000L;

    private static JSONObject monitor(String id, String taskName, int intervalMinutes,
                                      long lastSuccessAt, Integer warnMinutes, Integer criticalMinutes,
                                      Long snoozeUntil) {
        JSONObject m = new JSONObject();
        m.put("id", id);
        m.put("taskId", "");
        m.put("taskName", taskName);
        m.put("expectedIntervalMinutes", intervalMinutes);
        m.put("lastSuccessAt", lastSuccessAt);
        m.put("enabled", true);
        if (warnMinutes != null) {
            m.put("warnMinutes", warnMinutes);
        }
        if (criticalMinutes != null) {
            m.put("criticalMinutes", criticalMinutes);
        }
        if (snoozeUntil != null) {
            m.put("snoozeUntil", snoozeUntil.longValue());
        }
        return m;
    }

    private static JSONObject eval(String monitorId, String taskName, String level,
                                   long delayMs, int consecutive, Long snoozeUntil) {
        JSONObject e = new JSONObject();
        e.put("monitorId", monitorId);
        e.put("taskId", "");
        e.put("taskName", taskName);
        e.put("delayLevel", level);
        e.put("delayMs", Long.valueOf(delayMs));
        e.put("delayText", IngestOpsRegistry.formatDelay(delayMs));
        e.put("expectedIntervalMinutes", 30);
        e.put("consecutiveAlertRounds", consecutive);
        if (snoozeUntil != null) {
            e.put("snoozeUntil", snoozeUntil);
        }
        return e;
    }

    private static JSONObject round(List<JSONObject> evaluations) {
        JSONObject r = new JSONObject();
        JSONArray arr = new JSONArray();
        for (JSONObject e : evaluations) {
            arr.add(e);
        }
        r.put("evaluations", arr);
        return r;
    }

    private static List<JSONObject> list(JSONObject... items) {
        List<JSONObject> out = new ArrayList<>();
        for (JSONObject x : items) {
            out.add(x);
        }
        return out;
    }

    private static JSONObject firstNotification(JSONObject planned) {
        JSONArray arr = planned.getJSONArray("notifications");
        assertNotNull(arr);
        assertEquals(1, arr.size());
        return arr.getJSONObject(0);
    }

    /* ===== 阈值归一 ===== */

    @Test
    public void testNormalizeThresholdDefaultsAndValid() {
        assertNull(IngestOpsRegistry.normalizeThreshold(null, "告警阈值"));
        assertNull(IngestOpsRegistry.normalizeThreshold("", "告警阈值"));
        assertNull(IngestOpsRegistry.normalizeThreshold("   ", "告警阈值"));
        assertEquals(Integer.valueOf(15), IngestOpsRegistry.normalizeThreshold("15", "告警阈值"));
        assertEquals(Integer.valueOf(10080), IngestOpsRegistry.normalizeThreshold("10080", "告警阈值"));
    }

    @Test(expected = IllegalArgumentException.class)
    public void testNormalizeThresholdInvalidNumber() {
        IngestOpsRegistry.normalizeThreshold("abc", "告警阈值（warnMinutes）");
    }

    @Test(expected = IllegalArgumentException.class)
    public void testNormalizeThresholdOutOfRange() {
        IngestOpsRegistry.normalizeThreshold("10081", "严重阈值（criticalMinutes）");
    }

    @Test
    public void testNormalizeThresholdsBothEmpty() {
        assertNull(IngestOpsRegistry.normalizeThresholds(null, null));
        assertNull(IngestOpsRegistry.normalizeThresholds("", "  "));
    }

    @Test
    public void testNormalizeThresholdsPair() {
        int[] th = IngestOpsRegistry.normalizeThresholds("10", "30");
        assertNotNull(th);
        assertEquals(10, th[0]);
        assertEquals(30, th[1]);
    }

    @Test(expected = IllegalArgumentException.class)
    public void testNormalizeThresholdsOnlyOneRejected() {
        IngestOpsRegistry.normalizeThresholds("10", "");
    }

    @Test(expected = IllegalArgumentException.class)
    public void testNormalizeThresholdsCriticalMustBeGreater() {
        IngestOpsRegistry.normalizeThresholds("30", "30");
    }

    /* ===== 阈值分级定级 ===== */

    @Test
    public void testResolveLevelCustomThresholdBoundary() {
        long intervalMs = 30 * MIN;
        assertEquals(IngestOpsRegistry.LEVEL_UNKNOWN, IngestOpsRegistry.resolveLevel(null, intervalMs, 10, 20));
        assertEquals(IngestOpsRegistry.LEVEL_OK, IngestOpsRegistry.resolveLevel(10 * MIN, intervalMs, 10, 20));
        assertEquals(IngestOpsRegistry.LEVEL_WARN, IngestOpsRegistry.resolveLevel(10 * MIN + 1, intervalMs, 10, 20));
        assertEquals(IngestOpsRegistry.LEVEL_WARN, IngestOpsRegistry.resolveLevel(20 * MIN, intervalMs, 10, 20));
        assertEquals(IngestOpsRegistry.LEVEL_CRITICAL, IngestOpsRegistry.resolveLevel(20 * MIN + 1, intervalMs, 10, 20));
    }

    @Test
    public void testResolveLevelFallbackDefault() {
        long intervalMs = 30 * MIN;
        assertEquals(IngestOpsRegistry.LEVEL_OK, IngestOpsRegistry.resolveLevel(25 * MIN, intervalMs, null, null));
        assertEquals(IngestOpsRegistry.LEVEL_WARN, IngestOpsRegistry.resolveLevel(45 * MIN, intervalMs, null, null));
        assertEquals(IngestOpsRegistry.LEVEL_CRITICAL, IngestOpsRegistry.resolveLevel(100 * MIN, intervalMs, null, null));
    }

    @Test
    public void testEvaluateWithThresholdsAndSnooze() {
        JSONObject ok = IngestOpsRegistry.evaluate(NOW, monitor("m1", "任务A", 30, NOW - 15 * MIN, 20, 40, null), null);
        assertEquals(IngestOpsRegistry.LEVEL_OK, ok.getString("delayLevel"));
        assertEquals(Integer.valueOf(20), ok.getInteger("warnMinutes"));
        assertEquals(Integer.valueOf(40), ok.getInteger("criticalMinutes"));
        assertNull(ok.getLong("snoozeUntil"));

        JSONObject warn = IngestOpsRegistry.evaluate(NOW, monitor("m2", "任务B", 30, NOW - 25 * MIN, 20, 40, null), null);
        assertEquals(IngestOpsRegistry.LEVEL_WARN, warn.getString("delayLevel"));

        JSONObject crit = IngestOpsRegistry.evaluate(NOW, monitor("m3", "任务C", 30, NOW - 45 * MIN, 20, 40, null), null);
        assertEquals(IngestOpsRegistry.LEVEL_CRITICAL, crit.getString("delayLevel"));
    }

    @Test
    public void testEvaluateWithoutThresholdsCompat() {
        JSONObject ev = IngestOpsRegistry.evaluate(NOW, monitor("m4", "任务D", 30, NOW - 20 * MIN, null, null, null), null);
        assertEquals(IngestOpsRegistry.LEVEL_OK, ev.getString("delayLevel"));
        assertNull(ev.getInteger("warnMinutes"));
        assertNull(ev.getInteger("criticalMinutes"));
    }

    @Test
    public void testEvaluateSnoozeUntilField() {
        long snooze = NOW + 60 * MIN;
        JSONObject ev = IngestOpsRegistry.evaluate(NOW, monitor("m5", "任务E", 30, NOW - 5 * MIN, null, null, snooze), null);
        assertEquals(Long.valueOf(snooze), ev.getLong("snoozeUntil"));
    }

    /* ===== 告警连续性 ===== */

    @Test
    public void testApplyAlertContinuityFirstRound() {
        List<JSONObject> cur = list(eval("m1", "任务A", "WARN", 45 * MIN, 0, null),
                eval("m2", "任务B", "OK", 5 * MIN, 0, null));
        List<JSONObject> out = IngestOpsRegistry.applyAlertContinuity(cur, null, NOW);
        assertEquals(2, out.size());
        assertEquals(1, out.get(0).getIntValue("consecutiveAlertRounds"));
        assertEquals(Long.valueOf(NOW), out.get(0).getLong("alertSinceAt"));
        assertEquals(0, out.get(1).getIntValue("consecutiveAlertRounds"));
        assertNull(out.get(1).get("alertSinceAt"));
        assertEquals(0, cur.get(0).getIntValue("consecutiveAlertRounds"));
        assertNull(cur.get(0).get("alertSinceAt"));
    }

    @Test
    public void testApplyAlertContinuityIncrement() {
        long since = NOW - 2 * 60 * MIN;
        JSONObject prev = round(list(eval("m1", "任务A", "WARN", 45 * MIN, 2, null)));
        prev.getJSONArray("evaluations").getJSONObject(0).put("alertSinceAt", since);
        List<JSONObject> cur = list(eval("m1", "任务A", "CRITICAL", 120 * MIN, 0, null));
        List<JSONObject> out = IngestOpsRegistry.applyAlertContinuity(cur, prev, NOW);
        assertEquals(3, out.get(0).getIntValue("consecutiveAlertRounds"));
        assertEquals(Long.valueOf(since), out.get(0).getLong("alertSinceAt"));
    }

    @Test
    public void testApplyAlertContinuityReset() {
        JSONObject prev = round(list(eval("m1", "任务A", "CRITICAL", 120 * MIN, 3, null)));
        List<JSONObject> cur = list(eval("m1", "任务A", "OK", 1 * MIN, 0, null));
        List<JSONObject> out = IngestOpsRegistry.applyAlertContinuity(cur, prev, NOW);
        assertEquals(0, out.get(0).getIntValue("consecutiveAlertRounds"));
        assertNull(out.get(0).get("alertSinceAt"));
    }

    /* ===== 通知规划 ===== */

    @Test
    public void testPlanNotificationsNewAlert() {
        List<JSONObject> evals = list(eval("m1", "任务A", "WARN", 45 * MIN, 1, null));
        JSONObject planned = IngestOpsRegistry.planNotifications(evals, null, NOW, 1, null);
        assertEquals(1, planned.getIntValue("notifyCount"));
        assertEquals(1, planned.getIntValue("newAlertNotifyCount"));
        assertEquals(0, planned.getIntValue("suppressedCount"));
        JSONObject n = firstNotification(planned);
        assertEquals(IngestOpsRegistry.NOTIFY_NEW_ALERT, n.getString("type"));
        assertEquals("WARN", n.getString("level"));
        assertEquals("outbox", n.getString("channel"));
        assertEquals(1, n.getIntValue("roundNo"));
        assertTrue(n.getString("message").contains("延迟告警"));
        assertTrue(n.getString("message").contains("任务A"));
    }

    @Test
    public void testPlanNotificationsOngoingCooldown() {
        List<JSONObject> suppressed = list(eval("m1", "任务A", "CRITICAL", 120 * MIN, 2, null),
                eval("m2", "任务B", "WARN", 45 * MIN, 3, null));
        JSONObject plan2 = IngestOpsRegistry.planNotifications(suppressed, null, NOW, 2, null);
        assertEquals(0, plan2.getIntValue("notifyCount"));
        assertEquals(2, plan2.getIntValue("suppressedCount"));

        List<JSONObject> remind = list(eval("m1", "任务A", "CRITICAL", 120 * MIN, 4, null));
        JSONObject plan4 = IngestOpsRegistry.planNotifications(remind, null, NOW, 4, null);
        assertEquals(1, plan4.getIntValue("notifyCount"));
        assertEquals(1, plan4.getIntValue("ongoingAlertNotifyCount"));
        JSONObject n = firstNotification(plan4);
        assertEquals(IngestOpsRegistry.NOTIFY_ONGOING_ALERT, n.getString("type"));
        assertTrue(n.getString("message").contains("持续"));
        assertTrue(n.getString("message").contains("告警尚未恢复"));
    }

    @Test
    public void testPlanNotificationsCustomCooldown() {
        List<JSONObject> evals = list(eval("m1", "任务A", "WARN", 45 * MIN, 3, null));
        JSONObject plan = IngestOpsRegistry.planNotifications(evals, null, NOW, 3, 2);
        assertEquals(1, plan.getIntValue("ongoingAlertNotifyCount"));
        assertEquals(2, plan.getIntValue("cooldownRounds"));
    }

    @Test
    public void testPlanNotificationsRecovery() {
        JSONObject prev = round(list(eval("m1", "任务A", "WARN", 45 * MIN, 2, null),
                eval("m2", "任务B", "UNKNOWN", 0, 0, null)));
        List<JSONObject> cur = list(eval("m1", "任务A", "OK", 2 * MIN, 0, null),
                eval("m2", "任务B", "OK", 1 * MIN, 0, null));
        JSONObject planned = IngestOpsRegistry.planNotifications(cur, prev, NOW, 3, null);
        assertEquals(2, planned.getIntValue("recoveryNotifyCount"));
        JSONArray arr = planned.getJSONArray("notifications");
        assertEquals(2, arr.size());
        JSONObject n = arr.getJSONObject(0);
        assertEquals(IngestOpsRegistry.NOTIFY_RECOVERY, n.getString("type"));
        assertEquals("INFO", n.getString("level"));
        assertEquals("WARN", n.getString("fromLevel"));
        assertTrue(n.getString("message").contains("告警恢复"));
        assertEquals("UNKNOWN", arr.getJSONObject(1).getString("fromLevel"));
    }

    @Test
    public void testPlanNotificationsStableOkNoNotify() {
        JSONObject prev = round(list(eval("m1", "任务A", "OK", 5 * MIN, 0, null)));
        List<JSONObject> cur = list(eval("m1", "任务A", "OK", 5 * MIN, 0, null));
        JSONObject planned = IngestOpsRegistry.planNotifications(cur, prev, NOW, 2, null);
        assertEquals(0, planned.getIntValue("notifyCount"));
        assertEquals(0, planned.getIntValue("suppressedCount"));
    }

    @Test
    public void testPlanNotificationsSnooze() {
        List<JSONObject> snoozed = list(eval("m1", "任务A", "WARN", 45 * MIN, 1, NOW + 30 * MIN));
        JSONObject plan = IngestOpsRegistry.planNotifications(snoozed, null, NOW, 1, null);
        assertEquals(0, plan.getIntValue("notifyCount"));
        assertEquals(1, plan.getIntValue("suppressedCount"));

        List<JSONObject> expired = list(eval("m1", "任务A", "WARN", 45 * MIN, 1, NOW - 1));
        JSONObject planExpired = IngestOpsRegistry.planNotifications(expired, null, NOW, 2, null);
        assertEquals(1, planExpired.getIntValue("notifyCount"));
        assertEquals(0, planExpired.getIntValue("suppressedCount"));
    }

    @Test
    public void testPlanNotificationsSnoozeDoesNotBlockRecovery() {
        JSONObject prev = round(list(eval("m1", "任务A", "WARN", 45 * MIN, 2, null)));
        List<JSONObject> cur = list(eval("m1", "任务A", "OK", 2 * MIN, 0, NOW + 30 * MIN));
        JSONObject planned = IngestOpsRegistry.planNotifications(cur, prev, NOW, 3, null);
        assertEquals(1, planned.getIntValue("recoveryNotifyCount"));
        assertEquals(IngestOpsRegistry.NOTIFY_RECOVERY, firstNotification(planned).getString("type"));
    }

    @Test
    public void testPlanNotificationsDisabledUnknownNoNotify() {
        List<JSONObject> evals = list(eval("m1", "任务A", "UNKNOWN", 0, 0, null),
                eval("m2", "任务B", "DISABLED", 0, 0, null));
        JSONObject planned = IngestOpsRegistry.planNotifications(evals, null, NOW, 1, null);
        assertEquals(0, planned.getIntValue("notifyCount"));
        assertEquals(0, planned.getIntValue("suppressedCount"));
    }

    /* ===== 消息模板与汇总 ===== */

    @Test
    public void testRenderNotifyMessageTypes() {
        String alert = IngestOpsRegistry.renderNotifyMessage(IngestOpsRegistry.NOTIFY_NEW_ALERT,
                "任务A", "CRITICAL", "1h30m", 15, "");
        assertEquals("【严重延迟】入仓任务「任务A」延迟 1h30m（期望周期 15 分钟）——请及时处理", alert);

        String ongoing = IngestOpsRegistry.renderNotifyMessage(IngestOpsRegistry.NOTIFY_ONGOING_ALERT,
                "任务A", "WARN", "45m", 30, "");
        assertTrue(ongoing.startsWith("【持续延迟告警】入仓任务「任务A」仍延迟 45m"));

        String recovery = IngestOpsRegistry.renderNotifyMessage(IngestOpsRegistry.NOTIFY_RECOVERY,
                "任务A", "INFO", "1m", 30, "CRITICAL");
        assertEquals("【告警恢复】入仓任务「任务A」已恢复正常（前值 严重延迟 · 当前延迟 1m）", recovery);
    }

    @Test
    public void testLevelLabel() {
        assertEquals("正常", IngestOpsRegistry.levelLabel("OK"));
        assertEquals("延迟告警", IngestOpsRegistry.levelLabel("warn"));
        assertEquals("严重延迟", IngestOpsRegistry.levelLabel("CRITICAL"));
        assertEquals("无入仓记录", IngestOpsRegistry.levelLabel("UNKNOWN"));
        assertEquals("已停用", IngestOpsRegistry.levelLabel("DISABLED"));
        assertEquals("OTHER", IngestOpsRegistry.levelLabel("OTHER"));
    }

    @Test
    public void testFormatNotifySummary() {
        List<JSONObject> ns = list(eval("m1", "任务A", "WARN", 0, 1, null),
                eval("m1", "任务A", "WARN", 0, 1, null),
                eval("m3", "任务C", "OK", 0, 0, null));
        ns.get(0).put("type", IngestOpsRegistry.NOTIFY_NEW_ALERT);
        ns.get(1).put("type", IngestOpsRegistry.NOTIFY_RECOVERY);
        ns.get(2).put("type", IngestOpsRegistry.NOTIFY_ONGOING_ALERT);
        String line = IngestOpsRegistry.formatNotifySummary(ns, 2);
        assertEquals("通知 3 条（新增 1 · 持续提醒 1 · 恢复 1）· 冷却/静默抑制 2 条", line);
    }

    /* ===== 通知历史 ===== */

    @Test
    public void testMergeNotificationsRing() {
        List<JSONObject> hist = list(new JSONObject(), new JSONObject());
        List<JSONObject> adds = list(new JSONObject(), new JSONObject());
        List<JSONObject> merged = IngestOpsRegistry.mergeNotifications(hist, adds, 3);
        assertEquals(3, merged.size());
        assertEquals(hist.get(1), merged.get(0));
        assertEquals(2, IngestOpsRegistry.mergeNotifications(null, adds, 0).size());
    }

    @Test
    public void testFilterNotificationsTypeAndLimit() {
        List<JSONObject> hist = new ArrayList<>();
        hist.add(notification(IngestOpsRegistry.NOTIFY_NEW_ALERT));
        hist.add(notification(IngestOpsRegistry.NOTIFY_RECOVERY));
        hist.add(notification(IngestOpsRegistry.NOTIFY_ONGOING_ALERT));
        hist.add(notification(IngestOpsRegistry.NOTIFY_RECOVERY));

        List<JSONObject> rec = IngestOpsRegistry.filterNotifications(hist, "recovery", null);
        assertEquals(2, rec.size());
        assertTrue(rec.get(0).getString("type").equals(IngestOpsRegistry.NOTIFY_RECOVERY));

        List<JSONObject> limited = IngestOpsRegistry.filterNotifications(hist, "ALL", 1);
        assertEquals(1, limited.size());
        assertEquals(IngestOpsRegistry.NOTIFY_RECOVERY, limited.get(0).getString("type"));

        assertEquals(4, IngestOpsRegistry.filterNotifications(hist, "", 50).size());
        assertEquals(0, IngestOpsRegistry.filterNotifications(null, null, null).size());
    }

    @Test
    public void testFilterNotificationsUpperBound() {
        List<JSONObject> hist = new ArrayList<>();
        for (int i = 0; i < 150; i++) {
            hist.add(notification(IngestOpsRegistry.NOTIFY_NEW_ALERT));
        }
        assertEquals(IngestOpsRegistry.MAX_NOTIFY_FILTER,
                IngestOpsRegistry.filterNotifications(hist, null, 500).size());
        assertEquals(IngestOpsRegistry.DEFAULT_NOTIFY_LIMIT,
                IngestOpsRegistry.filterNotifications(hist, null, null).size());
    }

    @Test
    public void testCountNotifications() {
        assertEquals(0, IngestOpsRegistry.countNotifications(null));
        assertEquals(2, IngestOpsRegistry.countNotifications(list(new JSONObject(), new JSONObject())));
    }

    /* ===== 端到端告警生命周期 ===== */

    @Test
    public void testEndToEndAlertLifecycle() {
        List<String> types = new ArrayList<>();
        JSONObject prev = null;
        long now = NOW;
        for (int r = 1; r <= 5; r++) {
            String level = r == 5 ? "OK" : "WARN";
            long delay = r == 5 ? 2 * MIN : 45 * MIN;
            List<JSONObject> evals = IngestOpsRegistry.applyAlertContinuity(
                    list(eval("m1", "任务A", level, delay, 0, null)), prev, now);
            JSONObject planned = IngestOpsRegistry.planNotifications(evals, prev, now, r, null);
            JSONArray arr = planned.getJSONArray("notifications");
            if (arr.size() > 0) {
                types.add(arr.getJSONObject(0).getString("type"));
            }
            prev = round(evals);
            now += 30 * MIN;
        }
        assertEquals(3, types.size());
        assertEquals(IngestOpsRegistry.NOTIFY_NEW_ALERT, types.get(0));
        assertEquals(IngestOpsRegistry.NOTIFY_ONGOING_ALERT, types.get(1));
        assertEquals(IngestOpsRegistry.NOTIFY_RECOVERY, types.get(2));
    }

    private static JSONObject notification(String type) {
        JSONObject n = new JSONObject();
        n.put("type", type);
        return n;
    }
}
