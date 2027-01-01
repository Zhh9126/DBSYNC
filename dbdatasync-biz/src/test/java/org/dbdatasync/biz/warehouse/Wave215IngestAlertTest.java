package org.dbdatasync.biz.warehouse;

import com.alibaba.fastjson2.JSONObject;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Wave215 增值单测：告警升级 + 通知箱未读管理（IngestAlertRegistry 纯函数）。
 *
 * 通知主体（类型三分/冷却/静默/阈值/通知箱）的 31 例见 Wave215IngestNotifyTest。
 */
public class Wave215IngestAlertTest {

    @Test
    public void test01_escalateLevel_warnReachesThreshold() {
        JSONObject esc = IngestAlertRegistry.escalateLevel(IngestOpsRegistry.LEVEL_WARN, 3);
        assertEquals(IngestOpsRegistry.LEVEL_CRITICAL, esc.getString("level"));
        assertTrue(esc.getBooleanValue("escalated"));
        assertEquals(3, esc.getIntValue("ongoingRounds"));
    }

    @Test
    public void test02_escalateLevel_belowThresholdNoEscalation() {
        JSONObject esc = IngestAlertRegistry.escalateLevel(IngestOpsRegistry.LEVEL_WARN, 2);
        assertEquals(IngestOpsRegistry.LEVEL_WARN, esc.getString("level"));
        assertFalse(esc.getBooleanValue("escalated"));
    }

    @Test
    public void test03_escalateLevel_criticalStaysAndClamp() {
        JSONObject esc = IngestAlertRegistry.escalateLevel(IngestOpsRegistry.LEVEL_CRITICAL, 5);
        assertEquals(IngestOpsRegistry.LEVEL_CRITICAL, esc.getString("level"));
        assertFalse(esc.getBooleanValue("escalated"));
        JSONObject neg = IngestAlertRegistry.escalateLevel(IngestOpsRegistry.LEVEL_WARN, -1);
        assertEquals(IngestOpsRegistry.LEVEL_WARN, neg.getString("level"));
        assertEquals(0, neg.getIntValue("ongoingRounds"));
    }

    private static JSONObject notify(String type, String level, int rounds, long at, String message) {
        JSONObject n = new JSONObject();
        n.put("type", type);
        n.put("level", level);
        n.put("consecutiveAlertRounds", rounds);
        n.put("notifyAt", at);
        n.put("message", message);
        return n;
    }

    @Test
    public void test04_escalateOngoing_upgradesWarnAtThreshold() {
        List<JSONObject> ns = new ArrayList<>();
        ns.add(notify(IngestOpsRegistry.NOTIFY_ONGOING_ALERT, IngestOpsRegistry.LEVEL_WARN, 3, 1000L, "任务B 持续告警（延迟 60 分钟）"));
        ns.add(notify(IngestOpsRegistry.NOTIFY_ONGOING_ALERT, IngestOpsRegistry.LEVEL_WARN, 4, 1001L, "任务C 持续告警（延迟 75 分钟）"));
        int count = IngestAlertRegistry.escalateOngoingNotifications(ns);
        assertEquals(2, count);
        assertEquals(IngestOpsRegistry.LEVEL_CRITICAL, ns.get(0).getString("level"));
        assertTrue(ns.get(0).getBooleanValue("escalated"));
        assertEquals("任务B 持续告警（延迟 60 分钟）（第 3 轮已升级 CRITICAL）", ns.get(0).getString("message"));
        assertEquals(IngestOpsRegistry.LEVEL_CRITICAL, ns.get(1).getString("level"));
    }

    @Test
    public void test05_escalateOngoing_leavesOthersUntouched() {
        List<JSONObject> ns = new ArrayList<>();
        // 未达阈值
        ns.add(notify(IngestOpsRegistry.NOTIFY_ONGOING_ALERT, IngestOpsRegistry.LEVEL_WARN, 2, 1000L, "低轮次"));
        // 非 ONGOING 类型（新增告警——即使 3 轮也不升级）
        ns.add(notify(IngestOpsRegistry.NOTIFY_NEW_ALERT, IngestOpsRegistry.LEVEL_WARN, 5, 1001L, "新增"));
        // 已是 CRITICAL
        ns.add(notify(IngestOpsRegistry.NOTIFY_ONGOING_ALERT, IngestOpsRegistry.LEVEL_CRITICAL, 6, 1002L, "严重"));
        int count = IngestAlertRegistry.escalateOngoingNotifications(ns);
        assertEquals(0, count);
        assertEquals(IngestOpsRegistry.LEVEL_WARN, ns.get(0).getString("level"));
        assertFalse(ns.get(0).containsKey("escalated"));
        assertEquals(IngestOpsRegistry.LEVEL_WARN, ns.get(1).getString("level"));
        assertEquals(IngestOpsRegistry.LEVEL_CRITICAL, ns.get(2).getString("level"));
        assertFalse(ns.get(2).containsKey("escalated"));
    }

    @Test
    public void test06_escalateOngoing_nullAndEmptySafe() {
        assertEquals(0, IngestAlertRegistry.escalateOngoingNotifications(null));
        assertEquals(0, IngestAlertRegistry.escalateOngoingNotifications(new ArrayList<JSONObject>()));
        // 空消息兜底文案
        List<JSONObject> ns = new ArrayList<>();
        ns.add(notify(IngestOpsRegistry.NOTIFY_ONGOING_ALERT, IngestOpsRegistry.LEVEL_WARN, 3, 1000L, ""));
        assertEquals(1, IngestAlertRegistry.escalateOngoingNotifications(ns));
        assertEquals("持续告警第 3 轮，已升级 CRITICAL", ns.get(0).getString("message"));
    }

    @Test
    public void test07_unreadCount_notifyAtKey() {
        List<JSONObject> ns = new ArrayList<>();
        ns.add(notify(IngestOpsRegistry.NOTIFY_NEW_ALERT, IngestOpsRegistry.LEVEL_CRITICAL, 1, 3000L, "a"));
        ns.add(notify(IngestOpsRegistry.NOTIFY_ONGOING_ALERT, IngestOpsRegistry.LEVEL_CRITICAL, 3, 2000L, "b"));
        ns.add(notify(IngestOpsRegistry.NOTIFY_RECOVERY, "INFO", 0, 1000L, "c"));
        assertEquals(3, IngestAlertRegistry.unreadCount(ns, null));
        assertEquals(2, IngestAlertRegistry.unreadCount(ns, 1500L));
        assertEquals(1, IngestAlertRegistry.unreadCount(ns, 2500L));
        assertEquals(0, IngestAlertRegistry.unreadCount(ns, 5000L));
        assertEquals(0, IngestAlertRegistry.unreadCount(new ArrayList<JSONObject>(), null));
    }

    @Test
    public void test08_unreadCount_occurredAtFallback() {
        List<JSONObject> ns = new ArrayList<>();
        JSONObject n = notify(IngestOpsRegistry.NOTIFY_NEW_ALERT, IngestOpsRegistry.LEVEL_WARN, 1, 0L, "x");
        n.remove("notifyAt");
        n.put("occurredAt", 900L);
        ns.add(n);
        assertEquals(1, IngestAlertRegistry.unreadCount(ns, 500L));
        assertEquals(0, IngestAlertRegistry.unreadCount(ns, 999L));
    }
}
