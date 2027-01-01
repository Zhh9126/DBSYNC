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
import static org.junit.Assert.fail;

/**
 * Wave220 单测：表数据追踪变更通知（TrackerNotifyRegistry 纯函数——配置归一 / 通知计划（冷却抑制 ·
 * 连续升级 · 消退恢复）/ 通知条目 / 投递载荷 / 类型解析 / 类型计数 / 播报行 / 端到端链路）。
 */
public class Wave220TrackerNotifyTest {

    private static JSONObject item(String key, String table, String level, boolean structural) {
        JSONObject snap = new JSONObject();
        snap.put("schema", "SYSTEM");
        JSONObject diff = new JSONObject();
        diff.put("changeLevel", level);
        diff.put("structuralChange", structural);
        diff.put("summaryLine", "行数 20 → 23（+3 · 15.0%）· 新增列 0 · 删除列 0 · 类型变化 0 · 重大变更");
        JSONObject i = new JSONObject();
        i.put("targetKey", key);
        i.put("table", table);
        i.put("snapshot", snap);
        i.put("diff", diff);
        return i;
    }

    private static JSONObject baselineItem(String key, String table) {
        JSONObject snap = new JSONObject();
        snap.put("schema", "SYSTEM");
        JSONObject i = new JSONObject();
        i.put("targetKey", key);
        i.put("table", table);
        i.put("snapshot", snap);
        i.put("diff", null);
        return i;
    }

    private static List<JSONObject> list(JSONObject... items) {
        return new ArrayList<>(Arrays.asList(items));
    }

    @Test
    public void test01_normalizeNotifyEnabled() {
        assertTrue(TrackerNotifyRegistry.normalizeNotifyEnabled(null));
        assertTrue(TrackerNotifyRegistry.normalizeNotifyEnabled("  "));
        assertTrue(TrackerNotifyRegistry.normalizeNotifyEnabled("true"));
        assertTrue(TrackerNotifyRegistry.normalizeNotifyEnabled("1"));
        assertTrue(TrackerNotifyRegistry.normalizeNotifyEnabled("ON"));
        assertTrue(TrackerNotifyRegistry.normalizeNotifyEnabled("yes"));
        assertFalse(TrackerNotifyRegistry.normalizeNotifyEnabled("false"));
        assertFalse(TrackerNotifyRegistry.normalizeNotifyEnabled("0"));
        assertFalse(TrackerNotifyRegistry.normalizeNotifyEnabled("off"));
        assertFalse(TrackerNotifyRegistry.normalizeNotifyEnabled("NO"));
        try {
            TrackerNotifyRegistry.normalizeNotifyEnabled("maybe");
            fail("非法开关应拒绝");
        } catch (IllegalArgumentException e) {
            assertEquals("enabled 仅支持 true / false: maybe", e.getMessage());
        }
    }

    @Test
    public void test02_normalizeCooldownRounds() {
        assertEquals(3, TrackerNotifyRegistry.normalizeCooldownRounds(null));
        assertEquals(3, TrackerNotifyRegistry.normalizeCooldownRounds(""));
        assertEquals(0, TrackerNotifyRegistry.normalizeCooldownRounds("0"));
        assertEquals(5, TrackerNotifyRegistry.normalizeCooldownRounds(" 5 "));
        assertEquals(20, TrackerNotifyRegistry.normalizeCooldownRounds("20"));
        try {
            TrackerNotifyRegistry.normalizeCooldownRounds("-1");
            fail("负冷却轮数应拒绝");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage().contains("冷却轮数必须为非负整数"));
        }
        try {
            TrackerNotifyRegistry.normalizeCooldownRounds("abc");
            fail("非整数冷却轮数应拒绝");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage().contains("冷却轮数必须为非负整数"));
        }
        try {
            TrackerNotifyRegistry.normalizeCooldownRounds("21");
            fail("超界冷却轮数应拒绝");
        } catch (IllegalArgumentException e) {
            assertEquals("冷却轮数须在 0~20 之间: 21", e.getMessage());
        }
    }

    @Test
    public void test03_parseTypes() {
        assertEquals(Arrays.asList("DATA_CHANGE", "CHANGE_SETTLED"), TrackerNotifyRegistry.parseTypes(null));
        assertEquals(Arrays.asList("DATA_CHANGE", "CHANGE_SETTLED"), TrackerNotifyRegistry.parseTypes("  "));
        assertEquals(Arrays.asList("DATA_CHANGE"), TrackerNotifyRegistry.parseTypes("data_change"));
        assertEquals(Arrays.asList("CHANGE_SETTLED", "DATA_CHANGE"),
                TrackerNotifyRegistry.parseTypes("CHANGE_SETTLED， data_change；change_settled"));
        try {
            TrackerNotifyRegistry.parseTypes("NEW_ALERT");
            fail("入仓类型不属于追踪通知类型应拒绝");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage().contains("不支持的追踪通知投递类型: NEW_ALERT"));
        }
    }

    @Test
    public void test04_buildNotification_rowMajorWarn() {
        JSONObject n = TrackerNotifyRegistry.buildNotification(
                item("1570390719229726720|system|ods_user", "ODS_USER", TrackerRegistry.LEVEL_MAJOR, false), 5, 1, 9000L);
        assertEquals(TrackerNotifyRegistry.TYPE_DATA_CHANGE, n.getString("type"));
        assertEquals(IngestOpsRegistry.LEVEL_WARN, n.getString("level"));
        assertFalse(n.getBooleanValue("escalated"));
        assertEquals("trk-5-1570390719229726720|system|ods_user", n.getString("id"));
        assertEquals("SYSTEM.ODS_USER", n.getString("taskName"));
        assertEquals(5, n.getIntValue("roundNo"));
        assertEquals(1, n.getIntValue("consecutiveRounds"));
        assertEquals(9000L, n.getLongValue("notifyAt"));
        assertEquals(IngestOpsRegistry.CHANNEL_OUTBOX, n.getString("channel"));
        assertTrue(n.getString("message").startsWith("表 SYSTEM.ODS_USER 重大变更: 行数 20 → 23"));
        assertFalse(n.getString("message").contains("连续第"));
    }

    @Test
    public void test05_buildNotification_structuralCritical() {
        JSONObject n = TrackerNotifyRegistry.buildNotification(
                item("k", "T1", TrackerRegistry.LEVEL_MAJOR, true), 1, 1, 1000L);
        assertEquals(IngestOpsRegistry.LEVEL_CRITICAL, n.getString("level"));
        assertFalse(n.getBooleanValue("escalated"));
        assertEquals("SYSTEM.T1", n.getString("taskName"));
    }

    @Test
    public void test06_buildNotification_consecutiveEscalation() {
        JSONObject n = TrackerNotifyRegistry.buildNotification(
                item("k", "T1", TrackerRegistry.LEVEL_MAJOR, false), 3, 3, 1000L);
        assertEquals(IngestOpsRegistry.LEVEL_CRITICAL, n.getString("level"));
        assertTrue(n.getBooleanValue("escalated"));
        assertTrue(n.getString("message").contains("连续第 3 轮重大变更"));
        assertTrue(n.getString("message").contains("已升级 CRITICAL"));
        // 连续 2 轮未达阈值——仍 WARN
        JSONObject two = TrackerNotifyRegistry.buildNotification(
                item("k", "T1", TrackerRegistry.LEVEL_MAJOR, false), 2, 2, 1000L);
        assertEquals(IngestOpsRegistry.LEVEL_WARN, two.getString("level"));
        assertTrue(two.getString("message").contains("连续第 2 轮重大变更"));
    }

    @Test
    public void test07_buildSettledNotification() {
        JSONObject n = TrackerNotifyRegistry.buildSettledNotification(
                item("k", "ODS_USER", TrackerRegistry.LEVEL_NONE, false), 4, TrackerRegistry.LEVEL_NONE, 2, 7000L);
        assertEquals(TrackerNotifyRegistry.TYPE_CHANGE_SETTLED, n.getString("type"));
        assertEquals(TrackerNotifyRegistry.LEVEL_INFO, n.getString("level"));
        assertEquals("trk-4-k-settled", n.getString("id"));
        assertEquals(0, n.getIntValue("consecutiveRounds"));
        assertEquals(2, n.getIntValue("previousConsecutiveRounds"));
        assertEquals("表 SYSTEM.ODS_USER 重大变更已消退（最近一轮: 无变化）· 此前连续 2 轮重大变更", n.getString("message"));
        // 轻微变更消退文案
        JSONObject minor = TrackerNotifyRegistry.buildSettledNotification(
                item("k", "T", TrackerRegistry.LEVEL_MINOR, false), 5, TrackerRegistry.LEVEL_MINOR, 1, 1L);
        assertTrue(minor.getString("message").contains("最近一轮: 轻微变更"));
        // 基线快照消退文案
        JSONObject base = TrackerNotifyRegistry.buildSettledNotification(
                baselineItem("k", "T"), 6, TrackerNotifyRegistry.LEVEL_BASELINE, 1, 1L);
        assertTrue(base.getString("message").contains("最近一轮: 基线快照"));
    }

    @Test
    public void test08_plan_firstMajorNotifies() {
        JSONObject planned = TrackerNotifyRegistry.planChangeNotifications(
                list(item("k1", "ODS_USER", TrackerRegistry.LEVEL_MAJOR, false)),
                new JSONObject(), 1, 5000L, 3);
        assertEquals(1, planned.getIntValue("notifyCount"));
        assertEquals(0, planned.getIntValue("suppressedCount"));
        JSONArray arr = planned.getJSONArray("notifications");
        assertEquals(1, arr.size());
        assertEquals(TrackerNotifyRegistry.TYPE_DATA_CHANGE, arr.getJSONObject(0).getString("type"));
        assertEquals("变更通知 1 条（重大变更 1 · 变化消退 0）", planned.getString("summaryLine"));
        JSONObject st = planned.getJSONObject("states").getJSONObject("k1");
        assertEquals(1, st.getIntValue("consecutiveMajorRounds"));
        assertEquals(1, st.getIntValue("lastNotifyRound"));
        assertEquals(5000L, st.getLongValue("lastNotifyAt"));
    }

    @Test
    public void test09_plan_cooldownSuppress() {
        JSONObject states = new JSONObject();
        JSONObject s = new JSONObject();
        s.put("consecutiveMajorRounds", 1);
        s.put("lastNotifyRound", 1);
        s.put("lastNotifyAt", 5000L);
        states.put("k1", s);
        JSONObject planned = TrackerNotifyRegistry.planChangeNotifications(
                list(item("k1", "ODS_USER", TrackerRegistry.LEVEL_MAJOR, false)), states, 2, 9000L, 3);
        assertEquals(0, planned.getIntValue("notifyCount"));
        assertEquals(1, planned.getIntValue("suppressedCount"));
        assertEquals("本轮无变更通知 · 抑制 1 条", planned.getString("summaryLine"));
        JSONObject st = planned.getJSONObject("states").getJSONObject("k1");
        assertEquals(2, st.getIntValue("consecutiveMajorRounds"));
        assertEquals(1, st.getIntValue("lastNotifyRound"));
        assertEquals(5000L, st.getLongValue("lastNotifyAt"));
        // 冷却期满（轮次差 = 3）→ 恢复通知
        JSONObject later = TrackerNotifyRegistry.planChangeNotifications(
                list(item("k1", "ODS_USER", TrackerRegistry.LEVEL_MAJOR, false)),
                planned.getJSONObject("states"), 4, 12000L, 3);
        assertEquals(1, later.getIntValue("notifyCount"));
        assertEquals(0, later.getIntValue("suppressedCount"));
        assertEquals(4, later.getJSONObject("states").getJSONObject("k1").getIntValue("lastNotifyRound"));
        // 连续第 4 轮 WARN → 升级 CRITICAL
        JSONObject n = later.getJSONArray("notifications").getJSONObject(0);
        assertEquals(IngestOpsRegistry.LEVEL_CRITICAL, n.getString("level"));
        assertTrue(n.getBooleanValue("escalated"));
    }

    @Test
    public void test10_plan_cooldownZeroNeverSuppresses() {
        JSONObject states = new JSONObject();
        JSONObject s = new JSONObject();
        s.put("consecutiveMajorRounds", 1);
        s.put("lastNotifyRound", 1);
        states.put("k1", s);
        JSONObject planned = TrackerNotifyRegistry.planChangeNotifications(
                list(item("k1", "T", TrackerRegistry.LEVEL_MAJOR, false)), states, 2, 1000L, 0);
        assertEquals(1, planned.getIntValue("notifyCount"));
        assertEquals(0, planned.getIntValue("suppressedCount"));
    }

    @Test
    public void test11_plan_settledAfterMajor() {
        JSONObject states = new JSONObject();
        JSONObject s = new JSONObject();
        s.put("consecutiveMajorRounds", 2);
        s.put("lastNotifyRound", 1);
        s.put("lastNotifyAt", 5000L);
        states.put("k1", s);
        JSONObject planned = TrackerNotifyRegistry.planChangeNotifications(
                list(item("k1", "ODS_USER", TrackerRegistry.LEVEL_NONE, false)), states, 3, 8000L, 3);
        assertEquals(1, planned.getIntValue("notifyCount"));
        JSONObject n = planned.getJSONArray("notifications").getJSONObject(0);
        assertEquals(TrackerNotifyRegistry.TYPE_CHANGE_SETTLED, n.getString("type"));
        assertEquals("变更通知 1 条（重大变更 0 · 变化消退 1）", planned.getString("summaryLine"));
        JSONObject st = planned.getJSONObject("states").getJSONObject("k1");
        assertEquals(0, st.getIntValue("consecutiveMajorRounds"));
        assertEquals(8000L, st.getLongValue("settledAt"));
        assertEquals(1, st.getIntValue("lastNotifyRound"));
        // 下一轮再 NONE → 无通知（仅消退一次）
        JSONObject again = TrackerNotifyRegistry.planChangeNotifications(
                list(item("k1", "ODS_USER", TrackerRegistry.LEVEL_NONE, false)),
                planned.getJSONObject("states"), 4, 9000L, 3);
        assertEquals(0, again.getIntValue("notifyCount"));
        assertEquals("本轮无变更通知", again.getString("summaryLine"));
    }

    @Test
    public void test12_plan_baselineAndNullTolerant() {
        JSONObject planned = TrackerNotifyRegistry.planChangeNotifications(
                list(baselineItem("k1", "T1")), null, 1, 1000L, 3);
        assertEquals(0, planned.getIntValue("notifyCount"));
        assertEquals(TrackerNotifyRegistry.LEVEL_BASELINE,
                planned.getJSONObject("states").getJSONObject("k1").getString("lastLevel"));
        // 全空容错
        JSONObject empty = TrackerNotifyRegistry.planChangeNotifications(null, null, 1, 1000L, 3);
        assertEquals(0, empty.getIntValue("notifyCount"));
        assertEquals(0, empty.getIntValue("suppressedCount"));
        assertEquals("本轮无变更通知", empty.getString("summaryLine"));
        assertNotNull(empty.getJSONObject("states"));
    }

    @Test
    public void test13_plan_keepsUnrelatedStates() {
        JSONObject states = new JSONObject();
        JSONObject s = new JSONObject();
        s.put("consecutiveMajorRounds", 1);
        s.put("lastNotifyRound", 2);
        s.put("lastLevel", "MAJOR");
        states.put("other-key", s);
        JSONObject planned = TrackerNotifyRegistry.planChangeNotifications(
                list(item("k1", "T1", TrackerRegistry.LEVEL_MAJOR, false)), states, 3, 1000L, 3);
        assertEquals(1, planned.getIntValue("notifyCount"));
        JSONObject kept = planned.getJSONObject("states").getJSONObject("other-key");
        assertNotNull(kept);
        assertEquals(1, kept.getIntValue("consecutiveMajorRounds"));
        assertEquals("MAJOR", kept.getString("lastLevel"));
        // 原 states 不被修改（深拷贝）
        assertEquals(1, states.getJSONObject("other-key").getIntValue("consecutiveMajorRounds"));
        assertNull(states.getJSONObject("k1"));
    }

    @Test
    public void test14_plan_mixedTargets() {
        JSONObject states = new JSONObject();
        JSONObject major = new JSONObject();
        major.put("consecutiveMajorRounds", 1);
        major.put("lastNotifyRound", 1);
        states.put("a", major);
        JSONObject minor = new JSONObject();
        minor.put("consecutiveMajorRounds", 2);
        minor.put("lastNotifyRound", 1);
        states.put("b", minor);
        JSONObject planned = TrackerNotifyRegistry.planChangeNotifications(
                list(item("a", "TA", TrackerRegistry.LEVEL_MAJOR, false),
                        item("b", "TB", TrackerRegistry.LEVEL_NONE, false),
                        item("c", "TC", TrackerRegistry.LEVEL_MAJOR, true)),
                states, 2, 4000L, 3);
        assertEquals(2, planned.getIntValue("notifyCount"));
        assertEquals(1, planned.getIntValue("suppressedCount"));
        assertEquals("变更通知 2 条（重大变更 1 · 变化消退 1） · 抑制 1 条", planned.getString("summaryLine"));
        JSONArray arr = planned.getJSONArray("notifications");
        assertEquals(TrackerNotifyRegistry.TYPE_CHANGE_SETTLED, arr.getJSONObject(0).getString("type"));
        assertEquals(TrackerNotifyRegistry.TYPE_DATA_CHANGE, arr.getJSONObject(1).getString("type"));
        assertEquals(IngestOpsRegistry.LEVEL_CRITICAL, arr.getJSONObject(1).getString("level"));
    }

    @Test
    public void test15_countTypesAndPayload() {
        List<JSONObject> notifications = list(
                TrackerNotifyRegistry.buildNotification(item("k1", "ODS_USER", TrackerRegistry.LEVEL_MAJOR, false), 1, 1, 1000L),
                TrackerNotifyRegistry.buildSettledNotification(item("k1", "ODS_USER", TrackerRegistry.LEVEL_NONE, false), 2, "NONE", 1, 2000L),
                TrackerNotifyRegistry.buildNotification(item("k2", "T2", TrackerRegistry.LEVEL_MAJOR, true), 2, 1, 2000L));
        JSONObject types = TrackerNotifyRegistry.countTypes(notifications);
        assertEquals(3, types.getIntValue("total"));
        assertEquals(2, types.getIntValue("dataChange"));
        assertEquals(1, types.getIntValue("changeSettled"));
        JSONObject payload = TrackerNotifyRegistry.buildPayload(notifications, 9000L);
        assertEquals("DBDataSync-tracker", payload.getString("source"));
        assertEquals(3, payload.getIntValue("eventCount"));
        assertEquals(2, payload.getIntValue("dataChange"));
        assertEquals(1, payload.getIntValue("changeSettled"));
        assertEquals(9000L, payload.getLongValue("generatedAt"));
        assertEquals("追踪通知 3 条（重大变更 2 · 变化消退 1）", payload.getString("summaryLine"));
        JSONObject first = payload.getJSONArray("events").getJSONObject(0);
        assertEquals("DATA_CHANGE", first.getString("type"));
        assertEquals("SYSTEM.ODS_USER", first.getString("taskName"));
        assertEquals(1, first.getIntValue("roundNo"));
        // 空容错
        JSONObject empty = TrackerNotifyRegistry.buildPayload(null, 1L);
        assertEquals(0, empty.getIntValue("eventCount"));
        assertEquals("追踪通知 0 条（重大变更 0 · 变化消退 0）", empty.getString("summaryLine"));
    }

    @Test
    public void test16_formatPlanLineVariants() {
        assertEquals("本轮无变更通知", TrackerNotifyRegistry.formatPlanLine(0, 0, 0, 0));
        assertEquals("本轮无变更通知 · 抑制 2 条", TrackerNotifyRegistry.formatPlanLine(0, 0, 0, 2));
        assertEquals("变更通知 2 条（重大变更 1 · 变化消退 1）", TrackerNotifyRegistry.formatPlanLine(2, 1, 1, 0));
        assertEquals("变更通知 1 条（重大变更 1 · 变化消退 0） · 抑制 1 条",
                TrackerNotifyRegistry.formatPlanLine(1, 1, 0, 1));
    }

    @Test
    public void test17_formatNotifyLine() {
        assertEquals("变更通知 未配置", TrackerNotifyRegistry.formatNotifyLine(null, null, null));
        JSONObject config = new JSONObject();
        config.put("enabled", true);
        config.put("cooldownRounds", 3);
        assertEquals("变更通知 启用 · 冷却 3 轮 · 尚无通知",
                TrackerNotifyRegistry.formatNotifyLine(config, new ArrayList<JSONObject>(), null));
        JSONObject disabled = new JSONObject();
        disabled.put("enabled", false);
        disabled.put("cooldownRounds", 0);
        assertEquals("变更通知 停用 · 冷却 0 轮 · 尚无通知",
                TrackerNotifyRegistry.formatNotifyLine(disabled, null, null));
        List<JSONObject> notifications = list(
                TrackerNotifyRegistry.buildNotification(item("k1", "ODS_USER", TrackerRegistry.LEVEL_MAJOR, false), 1, 1, 1000L),
                TrackerNotifyRegistry.buildSettledNotification(item("k1", "ODS_USER", TrackerRegistry.LEVEL_NONE, false), 2, "NONE", 1, 2000L));
        String line = TrackerNotifyRegistry.formatNotifyLine(config, notifications, Long.valueOf(1500L));
        assertTrue(line.startsWith("变更通知 启用 · 冷却 3 轮 · 通知 2 条（重大变更 1 · 变化消退 1） · 未读 1 · 最近 "));
        // 全部已读 → 未读 0
        String read = TrackerNotifyRegistry.formatNotifyLine(config, notifications, Long.valueOf(2000L));
        assertTrue(read.contains("未读 0"));
        // 缺 cooldownRounds 字段 → 缺省 3
        JSONObject bare = new JSONObject();
        bare.put("enabled", true);
        assertTrue(TrackerNotifyRegistry.formatNotifyLine(bare, null, null).contains("冷却 3 轮"));
    }

    @Test
    public void test18_endToEnd_multiRoundLifecycle() {
        JSONObject states = new JSONObject();
        int cooldown = TrackerNotifyRegistry.DEFAULT_COOLDOWN_ROUNDS;
        // 第 1 轮：MAJOR → 通知 1（WARN，连续 1）
        JSONObject r1 = TrackerNotifyRegistry.planChangeNotifications(
                list(item("k1", "ODS_USER", TrackerRegistry.LEVEL_MAJOR, false)), states, 1, 1000L, cooldown);
        assertEquals(1, r1.getIntValue("notifyCount"));
        states = r1.getJSONObject("states");
        // 第 2 轮：MAJOR 持续 → 冷却抑制，连续 2
        JSONObject r2 = TrackerNotifyRegistry.planChangeNotifications(
                list(item("k1", "ODS_USER", TrackerRegistry.LEVEL_MAJOR, false)), states, 2, 2000L, cooldown);
        assertEquals(0, r2.getIntValue("notifyCount"));
        assertEquals(1, r2.getIntValue("suppressedCount"));
        states = r2.getJSONObject("states");
        assertEquals(2, states.getJSONObject("k1").getIntValue("consecutiveMajorRounds"));
        // 第 3 轮：回到 NONE → 消退通知
        JSONObject r3 = TrackerNotifyRegistry.planChangeNotifications(
                list(item("k1", "ODS_USER", TrackerRegistry.LEVEL_NONE, false)), states, 3, 3000L, cooldown);
        assertEquals(1, r3.getIntValue("notifyCount"));
        assertEquals(TrackerNotifyRegistry.TYPE_CHANGE_SETTLED,
                r3.getJSONArray("notifications").getJSONObject(0).getString("type"));
        states = r3.getJSONObject("states");
        // 第 4 轮：再次 MAJOR——距上次通知轮次 3 → 差 3 ≥ cooldown 3 → 通知
        JSONObject r4 = TrackerNotifyRegistry.planChangeNotifications(
                list(item("k1", "ODS_USER", TrackerRegistry.LEVEL_MAJOR, true)), states, 4, 4000L, cooldown);
        assertEquals(1, r4.getIntValue("notifyCount"));
        JSONObject n4 = r4.getJSONArray("notifications").getJSONObject(0);
        assertEquals(IngestOpsRegistry.LEVEL_CRITICAL, n4.getString("level"));
        // 通知箱环形合并（复盘 IngestOpsRegistry 复用）
        List<JSONObject> box = new ArrayList<>();
        box = IngestOpsRegistry.mergeNotifications(box, r1.getJSONArray("notifications").toJavaList(JSONObject.class), 200);
        box = IngestOpsRegistry.mergeNotifications(box, r3.getJSONArray("notifications").toJavaList(JSONObject.class), 200);
        box = IngestOpsRegistry.mergeNotifications(box, r4.getJSONArray("notifications").toJavaList(JSONObject.class), 200);
        assertEquals(3, box.size());
        // 筛选：type=DATA_CHANGE → 新 → 旧 2 条
        List<JSONObject> filtered = IngestOpsRegistry.filterNotifications(box, "DATA_CHANGE", 10);
        assertEquals(2, filtered.size());
        assertEquals(4, filtered.get(0).getIntValue("roundNo"));
        assertEquals(1, filtered.get(1).getIntValue("roundNo"));
        // 未读计数
        assertEquals(3, IngestAlertRegistry.unreadCount(box, null));
        assertEquals(0, IngestAlertRegistry.unreadCount(box, Long.valueOf(4000L)));
    }
}
