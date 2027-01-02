package org.dbdatasync.biz.warehouse;

import com.alibaba.fastjson2.JSONObject;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Wave227 单测：质量告警通知联动（QualityNotifyRegistry 纯函数）。
 */
public class Wave227QualityNotifyTest {

    private static JSONObject alert(String type, String level, String line, long at) {
        JSONObject a = new JSONObject();
        a.put("type", type);
        a.put("level", level);
        a.put("summaryLine", line);
        a.put("notifyAt", at);
        return a;
    }

    @Test
    public void test01_buildNotification_fields() {
        JSONObject n = QualityNotifyRegistry.buildQualityNotification(
                alert("PASS_RATE_LOW", "CRITICAL", "通过率 80% 低于阈值 95%", 1000L), 7, 1000L);
        assertEquals(QualityNotifyRegistry.TYPE_QUALITY_ALERT, n.getString("type"));
        assertEquals("PASS_RATE_LOW", n.getString("qualityType"));
        assertEquals("CRITICAL", n.getString("level"));
        assertEquals("质量报告", n.getString("taskName"));
        assertEquals("通过率 80% 低于阈值 95%", n.getString("message"));
        assertEquals(7, n.getIntValue("roundNo"));
        assertEquals(IngestOpsRegistry.CHANNEL_OUTBOX, n.getString("channel"));
        assertEquals("RECORDED", n.getString("status"));
        assertTrue(n.getString("id").startsWith("qa-"));
    }

    @Test
    public void test02_buildNotification_rejections() {
        try {
            QualityNotifyRegistry.buildQualityNotification(null, 1, 1L);
            fail("空告警应拒绝");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage().contains("不能为空"));
        }
        try {
            QualityNotifyRegistry.buildQualityNotification(alert("WEIRD", "WARN", "x", 1L), 1, 1L);
            fail("未知类型应拒绝");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage().contains("不支持的告警类型"));
        }
    }

    @Test
    public void test03_planNotifications_noCooldown() {
        List<JSONObject> alerts = new ArrayList<>();
        alerts.add(alert("PASS_RATE_LOW", "CRITICAL", "低", 1L));
        alerts.add(alert("CONSECUTIVE_FAIL", "CRITICAL", "连续", 1L));
        JSONObject plan = QualityNotifyRegistry.planQualityNotifications(alerts, null, 1, 0);
        assertEquals(2, plan.getJSONArray("notifications").size());
        assertEquals(0, plan.getIntValue("suppressedCount"));
        assertEquals("质量通知 2 条（通过率低 1 · 连续失败 1）", plan.getString("summaryLine"));
        JSONObject states = plan.getJSONObject("states");
        assertEquals(1, states.getIntValue("PASS_RATE_LOW"));
        assertEquals(1, states.getIntValue("CONSECUTIVE_FAIL"));
    }

    @Test
    public void test04_planNotifications_cooldownSuppresses() {
        // states：PASS_RATE_LOW 上次第 1 轮；cooldown=3 → 第 3 轮（差 2）抑制
        JSONObject states = new JSONObject();
        states.put("PASS_RATE_LOW", 1);
        List<JSONObject> alerts = new ArrayList<>();
        alerts.add(alert("PASS_RATE_LOW", "WARN", "低", 1L));
        JSONObject plan = QualityNotifyRegistry.planQualityNotifications(alerts, states, 3, 3);
        assertEquals(0, plan.getJSONArray("notifications").size());
        assertEquals(1, plan.getIntValue("suppressedCount"));
        // 第 5 轮（差 4 > 3）解除
        JSONObject plan2 = QualityNotifyRegistry.planQualityNotifications(alerts, states, 5, 3);
        assertEquals(1, plan2.getJSONArray("notifications").size());
        assertEquals(5, plan2.getJSONObject("states").getIntValue("PASS_RATE_LOW"));
    }

    @Test
    public void test05_planNotifications_recoveredNeverCooled() {
        JSONObject states = new JSONObject();
        states.put("CONDITION_RECOVERED", 1);
        List<JSONObject> alerts = new ArrayList<>();
        alerts.add(alert("CONDITION_RECOVERED", "INFO", "恢复", 1L));
        // 同轮连续——恢复类不冷却
        JSONObject plan = QualityNotifyRegistry.planQualityNotifications(alerts, states, 2, 3);
        assertEquals(1, plan.getJSONArray("notifications").size());
        assertEquals(0, plan.getIntValue("suppressedCount"));
    }

    @Test
    public void test06_mergeNotifications_ring() {
        List<JSONObject> box = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            JSONObject n = new JSONObject();
            n.put("id", "old" + i);
            box.add(n);
        }
        List<JSONObject> added = new ArrayList<>();
        JSONObject fresh = new JSONObject();
        fresh.put("id", "fresh");
        added.add(fresh);
        List<JSONObject> merged = QualityNotifyRegistry.mergeNotifications(box, added, 5);
        assertEquals(5, merged.size());
        assertEquals("fresh", merged.get(0).getString("id"));
        assertEquals("old3", merged.get(4).getString("id"));
        assertTrue(QualityNotifyRegistry.mergeNotifications(null, null, 5).isEmpty());
        assertEquals(1, QualityNotifyRegistry.mergeNotifications(null, added, 5).size());
    }

    @Test
    public void test07_formatNotifyLine() {
        List<JSONObject> ns = new ArrayList<>();
        ns.add(newQuality("PASS_RATE_LOW"));
        ns.add(newQuality("PASS_RATE_LOW"));
        ns.add(newQuality("CONDITION_RECOVERED"));
        assertEquals("质量通知 3 条（通过率低 2 · 条件恢复 1） · 抑制 2",
                QualityNotifyRegistry.formatNotifyLine(ns, 2));
        assertEquals("质量通知 0 条", QualityNotifyRegistry.formatNotifyLine(null, 0));
    }

    private static JSONObject newQuality(String type) {
        JSONObject n = new JSONObject();
        n.put("qualityType", type);
        return n;
    }

    @Test
    public void test08_normalizers() {
        assertFalse(QualityNotifyRegistry.normalizeNotifyEnabled(null));
        assertFalse(QualityNotifyRegistry.normalizeNotifyEnabled(""));
        assertTrue(QualityNotifyRegistry.normalizeNotifyEnabled("true"));
        assertFalse(QualityNotifyRegistry.normalizeNotifyEnabled("false"));
        assertEquals(3, QualityNotifyRegistry.normalizeCooldownRounds(null));
        assertEquals(3, QualityNotifyRegistry.normalizeCooldownRounds(""));
        assertEquals(5, QualityNotifyRegistry.normalizeCooldownRounds("5"));
        assertEquals(20, QualityNotifyRegistry.normalizeCooldownRounds("99"));
        assertEquals(0, QualityNotifyRegistry.normalizeCooldownRounds("-1"));
        try {
            QualityNotifyRegistry.normalizeCooldownRounds("abc");
            fail("非整数应拒绝");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage().contains("整数"));
        }
    }

    @Test
    public void test10_messageFallbackFromAlertMessage() {
        // 真实质量告警对象字段为 message（QualityTrendRegistry.buildAlert）——summaryLine 缺省时回退 message
        JSONObject real = new JSONObject();
        real.put("type", "PASS_RATE_LOW");
        real.put("level", "CRITICAL");
        real.put("message", "质量通过率 66.7% 低于阈值 95.0%");
        real.put("notifyAt", 2000L);
        JSONObject n = QualityNotifyRegistry.buildQualityNotification(real, 3, 2000L);
        assertEquals("质量通过率 66.7% 低于阈值 95.0%", n.getString("message"));
        // 两者都有时优先 summaryLine
        JSONObject both = alert("CONDITION_RECOVERED", "INFO", "摘要行", 3000L);
        both.put("message", "原始消息");
        assertEquals("摘要行", QualityNotifyRegistry.buildQualityNotification(both, 4, 3000L).getString("message"));
    }

    @Test
    public void test09_planNotifications_nullSafe() {
        JSONObject plan = QualityNotifyRegistry.planQualityNotifications(null, null, 1, 3);
        assertEquals(0, plan.getJSONArray("notifications").size());
        assertEquals("质量通知 0 条", plan.getString("summaryLine"));
        assertNull(plan.getJSONObject("states").get("ANY"));
    }
}
