package org.dbdatasync.biz.warehouse;

import com.alibaba.fastjson2.JSONObject;
import org.junit.Test;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Wave228 单测：数仓统一通知中心（NotifyCenterRegistry 纯函数）。
 */
public class Wave228NotifyCenterTest {

    private static JSONObject ingestNotify(String type, String level, String taskName, String message, long at) {
        JSONObject n = new JSONObject();
        n.put("id", "ing-" + at);
        n.put("type", type);
        n.put("level", level);
        n.put("taskName", taskName);
        n.put("message", message);
        n.put("notifyAt", at);
        n.put("roundNo", 3);
        n.put("channel", "outbox");
        return n;
    }

    private static JSONObject trackerNotify(String type, String level, String taskName, String message, long at) {
        JSONObject n = new JSONObject();
        n.put("id", "trk-" + at);
        n.put("type", type);
        n.put("level", level);
        n.put("taskName", taskName);
        n.put("message", message);
        n.put("notifyAt", at);
        n.put("roundNo", 7);
        n.put("channel", "webhook");
        n.put("deliveryStatus", "SENT");
        return n;
    }

    private static JSONObject qualityNotify(String qualityType, String level, String message, long at) {
        JSONObject n = new JSONObject();
        n.put("id", "qa-" + at);
        n.put("type", "QUALITY_ALERT");
        n.put("qualityType", qualityType);
        n.put("level", level);
        n.put("taskName", "质量报告");
        n.put("message", message);
        n.put("notifyAt", at);
        n.put("roundNo", 5);
        n.put("channel", "outbox");
        return n;
    }

    @Test
    public void test01_normalizeSource() {
        assertEquals(NotifyCenterRegistry.SOURCE_ALL, NotifyCenterRegistry.normalizeSource(null));
        assertEquals(NotifyCenterRegistry.SOURCE_ALL, NotifyCenterRegistry.normalizeSource("  "));
        assertEquals(NotifyCenterRegistry.SOURCE_ALL, NotifyCenterRegistry.normalizeSource("all"));
        assertEquals(NotifyCenterRegistry.SOURCE_INGEST, NotifyCenterRegistry.normalizeSource("ingest"));
        assertEquals(NotifyCenterRegistry.SOURCE_TRACKER, NotifyCenterRegistry.normalizeSource("Tracker"));
        assertEquals(NotifyCenterRegistry.SOURCE_QUALITY, NotifyCenterRegistry.normalizeSource("QUALITY"));
        try {
            NotifyCenterRegistry.normalizeSource("weird");
            fail("非法来源应拒绝");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage().contains("不支持的来源过滤"));
            assertTrue(e.getMessage().contains("INGEST / TRACKER / QUALITY"));
        }
    }

    @Test
    public void test02_normalizeLevel() {
        assertEquals(NotifyCenterRegistry.LEVEL_ALL, NotifyCenterRegistry.normalizeLevel(null));
        assertEquals(NotifyCenterRegistry.LEVEL_ALL, NotifyCenterRegistry.normalizeLevel(""));
        assertEquals(NotifyCenterRegistry.LEVEL_ALL, NotifyCenterRegistry.normalizeLevel("all"));
        assertEquals("WARN", NotifyCenterRegistry.normalizeLevel("warn"));
        assertEquals("CRITICAL", NotifyCenterRegistry.normalizeLevel("CRITICAL"));
        assertEquals("INFO", NotifyCenterRegistry.normalizeLevel(" Info "));
        try {
            NotifyCenterRegistry.normalizeLevel("DEBUG");
            fail("非法级别应拒绝");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage().contains("不支持的级别过滤"));
        }
    }

    @Test
    public void test03_normalizeLimit() {
        assertEquals(NotifyCenterRegistry.DEFAULT_LIMIT, NotifyCenterRegistry.normalizeLimit(null));
        assertEquals(NotifyCenterRegistry.DEFAULT_LIMIT, NotifyCenterRegistry.normalizeLimit("  "));
        assertEquals(5, NotifyCenterRegistry.normalizeLimit("5"));
        assertEquals(NotifyCenterRegistry.MAX_LIMIT, NotifyCenterRegistry.normalizeLimit("999"));
        try {
            NotifyCenterRegistry.normalizeLimit("abc");
            fail("非整数应拒绝");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage().contains("limit 必须为正整数"));
        }
        try {
            NotifyCenterRegistry.normalizeLimit("0");
            fail("0 应拒绝");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage().contains("limit 必须为正整数"));
        }
        try {
            NotifyCenterRegistry.normalizeLimit("-3");
            fail("负数应拒绝");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage().contains("limit 必须为正整数"));
        }
    }

    @Test
    public void test04_normalizeOnlyUnread() {
        assertFalse(NotifyCenterRegistry.normalizeOnlyUnread(null));
        assertFalse(NotifyCenterRegistry.normalizeOnlyUnread(""));
        assertTrue(NotifyCenterRegistry.normalizeOnlyUnread("true"));
        assertTrue(NotifyCenterRegistry.normalizeOnlyUnread("1"));
        assertTrue(NotifyCenterRegistry.normalizeOnlyUnread("YES"));
        assertFalse(NotifyCenterRegistry.normalizeOnlyUnread("false"));
        assertFalse(NotifyCenterRegistry.normalizeOnlyUnread("0"));
        assertFalse(NotifyCenterRegistry.normalizeOnlyUnread("off"));
        try {
            NotifyCenterRegistry.normalizeOnlyUnread("maybe");
            fail("非法开关应拒绝");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage().contains("onlyUnread 仅支持 true / false"));
        }
    }

    @Test
    public void test05_sourceTextAndTypeText() {
        assertEquals("入仓告警", NotifyCenterRegistry.sourceText(NotifyCenterRegistry.SOURCE_INGEST));
        assertEquals("表数据追踪", NotifyCenterRegistry.sourceText(NotifyCenterRegistry.SOURCE_TRACKER));
        assertEquals("质量告警", NotifyCenterRegistry.sourceText(NotifyCenterRegistry.SOURCE_QUALITY));
        assertEquals("新增告警", NotifyCenterRegistry.typeText(NotifyCenterRegistry.SOURCE_INGEST, "NEW_ALERT"));
        assertEquals("持续告警", NotifyCenterRegistry.typeText(NotifyCenterRegistry.SOURCE_INGEST, "ONGOING_ALERT"));
        assertEquals("告警恢复", NotifyCenterRegistry.typeText(NotifyCenterRegistry.SOURCE_INGEST, "RECOVERY"));
        assertEquals("重大变更", NotifyCenterRegistry.typeText(NotifyCenterRegistry.SOURCE_TRACKER, "DATA_CHANGE"));
        assertEquals("变化消退", NotifyCenterRegistry.typeText(NotifyCenterRegistry.SOURCE_TRACKER, "CHANGE_SETTLED"));
        assertEquals("通过率低", NotifyCenterRegistry.typeText(NotifyCenterRegistry.SOURCE_QUALITY, "PASS_RATE_LOW"));
        assertEquals("条件恢复", NotifyCenterRegistry.typeText(NotifyCenterRegistry.SOURCE_QUALITY, "CONDITION_RECOVERED"));
        assertEquals("UNKNOWN", NotifyCenterRegistry.typeText(NotifyCenterRegistry.SOURCE_INGEST, "UNKNOWN"));
    }

    @Test
    public void test06_isUnread() {
        JSONObject n = ingestNotify("NEW_ALERT", "WARN", "t", "m", 1000L);
        assertTrue(NotifyCenterRegistry.isUnread(n, null));
        assertFalse(NotifyCenterRegistry.isUnread(n, Long.valueOf(1000L)));
        assertFalse(NotifyCenterRegistry.isUnread(n, Long.valueOf(2000L)));
        assertTrue(NotifyCenterRegistry.isUnread(n, Long.valueOf(999L)));
        // occurredAt 回退
        JSONObject o = new JSONObject();
        o.put("occurredAt", 1500L);
        assertEquals(Long.valueOf(1500L), NotifyCenterRegistry.notifyTimeOf(o));
        assertTrue(NotifyCenterRegistry.isUnread(o, Long.valueOf(1000L)));
        // 无时间戳视为已读
        JSONObject none = new JSONObject();
        assertNull(NotifyCenterRegistry.notifyTimeOf(none));
        assertFalse(NotifyCenterRegistry.isUnread(none, null));
    }

    @Test
    public void test07_buildItem_fields() {
        JSONObject item = NotifyCenterRegistry.buildItem(NotifyCenterRegistry.SOURCE_INGEST,
                ingestNotify("NEW_ALERT", "WARN", "用户入仓监控", "延迟告警", 2000L), Long.valueOf(1500L));
        assertNotNull(item);
        assertEquals("INGEST", item.getString("source"));
        assertEquals("入仓告警", item.getString("sourceText"));
        assertEquals("NEW_ALERT", item.getString("type"));
        assertEquals("新增告警", item.getString("typeText"));
        assertEquals("WARN", item.getString("level"));
        assertEquals("用户入仓监控", item.getString("taskName"));
        assertEquals("延迟告警", item.getString("message"));
        assertEquals(2000L, item.getLongValue("notifyAt"));
        assertEquals(3, item.getIntValue("roundNo"));
        assertEquals("outbox", item.getString("channel"));
        assertFalse("notifyAt 2000 > lastReadAt 1500 应未读", item.getBooleanValue("read"));
        // 质量告警 type 取 qualityType 优先
        JSONObject q = NotifyCenterRegistry.buildItem(NotifyCenterRegistry.SOURCE_QUALITY,
                qualityNotify("PASS_RATE_LOW", "CRITICAL", "通过率低", 1000L), Long.valueOf(2000L));
        assertEquals("PASS_RATE_LOW", q.getString("type"));
        assertEquals("通过率低", q.getString("typeText"));
        assertEquals("质量告警", q.getString("sourceText"));
        assertTrue(q.getBooleanValue("read"));
    }

    @Test
    public void test08_buildItem_nullAndAllReject() {
        assertNull(NotifyCenterRegistry.buildItem(NotifyCenterRegistry.SOURCE_TRACKER, null, null));
        try {
            NotifyCenterRegistry.buildItem(NotifyCenterRegistry.SOURCE_ALL,
                    ingestNotify("NEW_ALERT", "WARN", "t", "m", 1L), null);
            fail("来源 ALL 应拒绝");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage().contains("来源不能为 ALL"));
        }
    }

    @Test
    public void test09_collect_threeSources() {
        List<JSONObject> ingest = new ArrayList<>();
        ingest.add(ingestNotify("NEW_ALERT", "WARN", "a", "ma", 100L));
        ingest.add(ingestNotify("RECOVERY", "INFO", "b", "mb", 200L));
        List<JSONObject> tracker = new ArrayList<>();
        tracker.add(trackerNotify("DATA_CHANGE", "CRITICAL", "SYSTEM.ODS_USER", "mc", 300L));
        List<JSONObject> quality = new ArrayList<>();
        quality.add(qualityNotify("CONDITION_FAILED", "CRITICAL", "md", 400L));
        List<JSONObject> all = new ArrayList<>();
        all.addAll(NotifyCenterRegistry.collect(NotifyCenterRegistry.SOURCE_INGEST, ingest, null));
        all.addAll(NotifyCenterRegistry.collect(NotifyCenterRegistry.SOURCE_TRACKER, tracker, null));
        all.addAll(NotifyCenterRegistry.collect(NotifyCenterRegistry.SOURCE_QUALITY, quality, null));
        assertEquals(4, all.size());
        assertEquals("INGEST", all.get(0).getString("source"));
        assertEquals("INGEST", all.get(1).getString("source"));
        assertEquals("TRACKER", all.get(2).getString("source"));
        assertEquals("QUALITY", all.get(3).getString("source"));
        assertTrue(NotifyCenterRegistry.collect(NotifyCenterRegistry.SOURCE_INGEST, null, null).isEmpty());
    }

    @Test
    public void test10_mergeFeed_sortDescStable() {
        List<JSONObject> items = new ArrayList<>();
        items.add(NotifyCenterRegistry.buildItem(NotifyCenterRegistry.SOURCE_INGEST,
                ingestNotify("NEW_ALERT", "WARN", "a", "m1", 100L), null));
        items.add(NotifyCenterRegistry.buildItem(NotifyCenterRegistry.SOURCE_TRACKER,
                trackerNotify("DATA_CHANGE", "WARN", "b", "m2", 300L), null));
        items.add(NotifyCenterRegistry.buildItem(NotifyCenterRegistry.SOURCE_QUALITY,
                qualityNotify("PASS_RATE_LOW", "CRITICAL", "m3", 300L), null));
        items.add(NotifyCenterRegistry.buildItem(NotifyCenterRegistry.SOURCE_QUALITY,
                qualityNotify("CONDITION_RECOVERED", "INFO", "m4", 200L), null));
        List<JSONObject> merged = NotifyCenterRegistry.mergeFeed(items);
        assertEquals(4, merged.size());
        assertEquals(300L, merged.get(0).getLongValue("notifyAt"));
        assertEquals("TRACKER", merged.get(0).getString("source"));
        assertEquals(300L, merged.get(1).getLongValue("notifyAt"));
        assertEquals("QUALITY", merged.get(1).getString("source"));
        assertEquals(200L, merged.get(2).getLongValue("notifyAt"));
        assertEquals(100L, merged.get(3).getLongValue("notifyAt"));
        assertTrue(NotifyCenterRegistry.mergeFeed(null).isEmpty());
    }

    @Test
    public void test11_filterFeed() {
        List<JSONObject> items = new ArrayList<>();
        items.add(NotifyCenterRegistry.buildItem(NotifyCenterRegistry.SOURCE_INGEST,
                ingestNotify("NEW_ALERT", "WARN", "a", "m1", 100L), Long.valueOf(150L)));
        items.add(NotifyCenterRegistry.buildItem(NotifyCenterRegistry.SOURCE_TRACKER,
                trackerNotify("DATA_CHANGE", "CRITICAL", "b", "m2", 200L), Long.valueOf(150L)));
        items.add(NotifyCenterRegistry.buildItem(NotifyCenterRegistry.SOURCE_QUALITY,
                qualityNotify("CONDITION_RECOVERED", "INFO", "m3", 300L), Long.valueOf(150L)));
        assertEquals(3, NotifyCenterRegistry.filterFeed(items, "ALL", "ALL", false).size());
        assertEquals(1, NotifyCenterRegistry.filterFeed(items, "INGEST", "ALL", false).size());
        assertEquals(1, NotifyCenterRegistry.filterFeed(items, "TRACKER", "ALL", false).size());
        List<JSONObject> qualityOnly = NotifyCenterRegistry.filterFeed(items, "QUALITY", "ALL", false);
        assertEquals(1, qualityOnly.size());
        assertEquals("QUALITY", qualityOnly.get(0).getString("source"));
        List<JSONObject> critical = NotifyCenterRegistry.filterFeed(items, "ALL", "CRITICAL", false);
        assertEquals(1, critical.size());
        assertEquals("b", critical.get(0).getString("taskName"));
        List<JSONObject> unreadOnly = NotifyCenterRegistry.filterFeed(items, "ALL", "ALL", true);
        assertEquals(2, unreadOnly.size());
        assertEquals(200L, unreadOnly.get(0).getLongValue("notifyAt"));
        List<JSONObject> combo = NotifyCenterRegistry.filterFeed(items, "ALL", "INFO", true);
        assertEquals(1, combo.size());
        assertEquals("QUALITY", combo.get(0).getString("source"));
        assertTrue(NotifyCenterRegistry.filterFeed(null, "ALL", "ALL", false).isEmpty());
    }

    @Test
    public void test12_limitFeed() {
        List<JSONObject> items = new ArrayList<>();
        for (int i = 0; i < 30; i++) {
            JSONObject it = new JSONObject();
            it.put("notifyAt", Long.valueOf(1000L - i));
            items.add(it);
        }
        assertEquals(5, NotifyCenterRegistry.limitFeed(items, 5).size());
        assertEquals(1000L, NotifyCenterRegistry.limitFeed(items, 5).get(0).getLongValue("notifyAt"));
        assertEquals(NotifyCenterRegistry.DEFAULT_LIMIT, NotifyCenterRegistry.limitFeed(items, 0).size());
        assertEquals(30, NotifyCenterRegistry.limitFeed(items, 999).size());
        assertTrue(NotifyCenterRegistry.limitFeed(null, 5).isEmpty());
    }

    @Test
    public void test13_summarizeSource() {
        List<JSONObject> list = new ArrayList<>();
        list.add(ingestNotify("NEW_ALERT", "WARN", "a", "m", 100L));
        list.add(ingestNotify("RECOVERY", "INFO", "b", "m", 500L));
        JSONObject s = NotifyCenterRegistry.summarizeSource(list, Long.valueOf(200L));
        assertEquals(2, s.getIntValue("total"));
        assertEquals(1, s.getIntValue("unread"));
        assertEquals(500L, s.getLongValue("latestAt"));
        JSONObject empty = NotifyCenterRegistry.summarizeSource(null, null);
        assertEquals(0, empty.getIntValue("total"));
        assertEquals(0, empty.getIntValue("unread"));
        assertEquals(0L, empty.getLongValue("latestAt"));
    }

    @Test
    public void test14_summarize_threeSources() {
        List<JSONObject> ingest = new ArrayList<>();
        ingest.add(ingestNotify("NEW_ALERT", "WARN", "a", "m", 100L));
        ingest.add(ingestNotify("ONGOING_ALERT", "CRITICAL", "a", "m", 400L));
        List<JSONObject> tracker = new ArrayList<>();
        tracker.add(trackerNotify("DATA_CHANGE", "CRITICAL", "SYSTEM.ODS_USER", "m", 300L));
        List<JSONObject> quality = new ArrayList<>();
        quality.add(qualityNotify("PASS_RATE_LOW", "CRITICAL", "m", 500L));
        quality.add(qualityNotify("CONDITION_RECOVERED", "INFO", "m", 600L));
        JSONObject sum = NotifyCenterRegistry.summarize(ingest, Long.valueOf(200L),
                tracker, Long.valueOf(350L), quality, Long.valueOf(550L));
        assertEquals(5, sum.getIntValue("total"));
        assertEquals(2, sum.getIntValue("unread"));
        assertEquals(600L, sum.getLongValue("latestAt"));
        JSONObject sources = sum.getJSONObject("sources");
        assertEquals(2, sources.getJSONObject("INGEST").getIntValue("total"));
        assertEquals(1, sources.getJSONObject("INGEST").getIntValue("unread"));
        assertEquals(1, sources.getJSONObject("TRACKER").getIntValue("total"));
        assertEquals(2, sources.getJSONObject("QUALITY").getIntValue("total"));
        assertEquals(1, sources.getJSONObject("QUALITY").getIntValue("unread"));
        JSONObject byLevel = sum.getJSONObject("byLevel");
        assertEquals(3, byLevel.getIntValue("CRITICAL"));
        assertEquals(1, byLevel.getIntValue("WARN"));
        assertEquals(1, byLevel.getIntValue("INFO"));
        assertEquals(0, byLevel.getIntValue("OTHER"));
    }

    @Test
    public void test15_formatCenterLine() {
        List<JSONObject> ingest = new ArrayList<>();
        ingest.add(ingestNotify("NEW_ALERT", "WARN", "a", "m", 100L));
        List<JSONObject> tracker = new ArrayList<>();
        tracker.add(trackerNotify("DATA_CHANGE", "CRITICAL", "SYSTEM.ODS_USER", "m", 300L));
        List<JSONObject> quality = new ArrayList<>();
        quality.add(qualityNotify("PASS_RATE_LOW", "CRITICAL", "m", 500L));
        quality.add(qualityNotify("CONDITION_FAILED", "CRITICAL", "m", 600L));
        JSONObject sum = NotifyCenterRegistry.summarize(ingest, Long.valueOf(50L),
                tracker, Long.valueOf(350L), quality, Long.valueOf(150L));
        String expectedTime = new SimpleDateFormat("MM-dd HH:mm", Locale.ROOT).format(new Date(600L));
        String line = NotifyCenterRegistry.formatCenterLine(sum);
        assertEquals("通知中心 合计 4 条（未读 3） · 入仓告警 1（未读 1） · 表数据追踪 1（未读 0）"
                + " · 质量告警 2（未读 2） · 最近 " + expectedTime, line);
        assertEquals("通知中心 尚无通知", NotifyCenterRegistry.formatCenterLine(null));
        JSONObject zero = NotifyCenterRegistry.summarize(null, null, null, null, null, null);
        assertEquals("通知中心 尚无通知", NotifyCenterRegistry.formatCenterLine(zero));
    }

    @Test
    public void test16_formatMarkAllLine() {
        assertEquals("通知中心已全部标记已读 · 入仓告警 0/5 · 表数据追踪 0/2 · 质量告警 0/6",
                NotifyCenterRegistry.formatMarkAllLine(5, 0, 2, 0, 6, 0));
        assertEquals("通知中心已全部标记已读 · 入仓告警 0/0 · 表数据追踪 0/0 · 质量告警 0/0",
                NotifyCenterRegistry.formatMarkAllLine(0, 0, 0, 0, 0, 0));
    }

    @Test
    public void test17_endToEnd_pipeline() {
        // 模拟 overview：三源 → collect → merge → filter → limit + summarize
        List<JSONObject> ingest = new ArrayList<>();
        ingest.add(ingestNotify("NEW_ALERT", "WARN", "用户入仓监控", "延迟告警", 1000L));
        List<JSONObject> tracker = new ArrayList<>();
        tracker.add(trackerNotify("DATA_CHANGE", "CRITICAL", "SYSTEM.ODS_USER", "重大变更", 4000L));
        tracker.add(trackerNotify("CHANGE_SETTLED", "INFO", "SYSTEM.ODS_USER", "变化消退", 2000L));
        List<JSONObject> quality = new ArrayList<>();
        quality.add(qualityNotify("PASS_RATE_LOW", "CRITICAL", "通过率低", 3000L));
        Long ingestRead = Long.valueOf(500L);
        Long trackerRead = Long.valueOf(2500L);
        Long qualityRead = Long.valueOf(3500L);
        JSONObject summary = NotifyCenterRegistry.summarize(ingest, ingestRead, tracker, trackerRead, quality, qualityRead);
        List<JSONObject> all = new ArrayList<>();
        all.addAll(NotifyCenterRegistry.collect(NotifyCenterRegistry.SOURCE_INGEST, ingest, ingestRead));
        all.addAll(NotifyCenterRegistry.collect(NotifyCenterRegistry.SOURCE_TRACKER, tracker, trackerRead));
        all.addAll(NotifyCenterRegistry.collect(NotifyCenterRegistry.SOURCE_QUALITY, quality, qualityRead));
        List<JSONObject> merged = NotifyCenterRegistry.mergeFeed(all);
        assertEquals(4, merged.size());
        assertEquals(4000L, merged.get(0).getLongValue("notifyAt"));
        assertEquals("表数据追踪", merged.get(0).getString("sourceText"));
        // 仅未读 → 入仓 1000 未读 + 追踪 4000 未读（2000 已读）+ 质量 3000 已读 → 2 条
        List<JSONObject> unread = NotifyCenterRegistry.filterFeed(merged, "ALL", "ALL", true);
        assertEquals(2, unread.size());
        assertEquals(4000L, unread.get(0).getLongValue("notifyAt"));
        assertEquals(1000L, unread.get(1).getLongValue("notifyAt"));
        // 来源过滤 + 截断
        List<JSONObject> trackerFeed = NotifyCenterRegistry.limitFeed(
                NotifyCenterRegistry.filterFeed(merged, "TRACKER", "ALL", false), 1);
        assertEquals(1, trackerFeed.size());
        assertEquals(4000L, trackerFeed.get(0).getLongValue("notifyAt"));
        // 汇总口径
        assertEquals(4, summary.getIntValue("total"));
        assertEquals(2, summary.getIntValue("unread"));
        assertEquals(4000L, summary.getLongValue("latestAt"));
        assertTrue(NotifyCenterRegistry.formatCenterLine(summary).startsWith("通知中心 合计 4 条（未读 2）"));
    }
}
