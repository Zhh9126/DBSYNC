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
 * Wave216 单测：通知 webhook 投递渠道（WebhookRegistry 纯函数）。
 *
 * 覆盖：配置校验与归一 / 类型解析 / 载荷构造 / 响应分类 / 类型过滤 / 结果回写。
 */
public class Wave216WebhookTest {

    @Test
    public void test01_normalizeConfig_defaults() {
        JSONObject c = WebhookRegistry.normalizeConfig("http://127.0.0.1:18999/hook", "", "", "", "");
        assertEquals("http://127.0.0.1:18999/hook", c.getString("url"));
        assertEquals(5000, c.getIntValue("timeoutMs"));
        assertEquals(1, c.getIntValue("retry"));
        assertEquals(3, c.getJSONArray("types").size());
        assertTrue(c.getBooleanValue("enabled"));
        assertEquals("", c.getString("secret"));
    }

    @Test
    public void test02_normalizeConfig_custom() {
        JSONObject c = WebhookRegistry.normalizeConfig("https://example.com/hook", "10000", "2", "NEW_ALERT,RECOVERY", "s3cr3t");
        assertEquals(10000, c.getIntValue("timeoutMs"));
        assertEquals(2, c.getIntValue("retry"));
        assertEquals(2, c.getJSONArray("types").size());
        assertTrue(c.getJSONArray("types").contains("NEW_ALERT"));
        assertTrue(c.getJSONArray("types").contains("RECOVERY"));
        assertEquals("s3cr3t", c.getString("secret"));
    }

    @Test
    public void test03_normalizeConfig_rejections() {
        // 空 URL
        try {
            WebhookRegistry.normalizeConfig("", "", "", "", "");
            fail("空 URL 应拒绝");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage().contains("不能为空"));
        }
        // 非 http 协议
        try {
            WebhookRegistry.normalizeConfig("ftp://x/hook", "", "", "", "");
            fail("非 http 协议应拒绝");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage().contains("http"));
        }
        // 超时越界
        try {
            WebhookRegistry.normalizeConfig("http://x/hook", "500", "", "", "");
            fail("超时越界应拒绝");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage().contains("超时"));
        }
        try {
            WebhookRegistry.normalizeConfig("http://x/hook", "50000", "", "", "");
            fail("超时越界应拒绝");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage().contains("超时"));
        }
        // 重试越界
        try {
            WebhookRegistry.normalizeConfig("http://x/hook", "", "4", "", "");
            fail("重试越界应拒绝");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage().contains("重试"));
        }
        // 非整数
        try {
            WebhookRegistry.normalizeConfig("http://x/hook", "abc", "", "", "");
            fail("非整数应拒绝");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage().contains("整数"));
        }
    }

    @Test
    public void test04_parseTypes_emptyMeansAll() {
        List<String> all = WebhookRegistry.parseTypes(null);
        assertEquals(3, all.size());
        assertTrue(all.contains("NEW_ALERT"));
        assertTrue(all.contains("ONGOING_ALERT"));
        assertTrue(all.contains("RECOVERY"));
        // 全分隔符空串 → 也回退全类型
        assertEquals(3, WebhookRegistry.parseTypes("，，;;").size());
    }

    @Test
    public void test05_parseTypes_caseAndDedup() {
        List<String> t = WebhookRegistry.parseTypes("new_alert,NEW_ALERT；recovery");
        assertEquals(2, t.size());
        assertTrue(t.contains("NEW_ALERT"));
        assertTrue(t.contains("RECOVERY"));
        try {
            WebhookRegistry.parseTypes("NEW_ALERT,BAD_TYPE");
            fail("非法类型应拒绝");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage().contains("BAD_TYPE"));
        }
    }

    private static JSONObject notify(String type, String taskName, String level, String message, long at) {
        JSONObject n = new JSONObject();
        n.put("type", type);
        n.put("taskName", taskName);
        n.put("level", level);
        n.put("message", message);
        n.put("notifyAt", at);
        return n;
    }

    @Test
    public void test06_buildPayload_countsAndSummary() {
        List<JSONObject> ns = new ArrayList<>();
        ns.add(notify(IngestOpsRegistry.NOTIFY_NEW_ALERT, "任务A", "CRITICAL", "新增告警", 1000L));
        ns.add(notify(IngestOpsRegistry.NOTIFY_ONGOING_ALERT, "任务B", "WARN", "持续告警", 2000L));
        ns.add(notify(IngestOpsRegistry.NOTIFY_RECOVERY, "任务C", "INFO", "已恢复", 3000L));
        JSONObject payload = WebhookRegistry.buildPayload(ns, 5000L);
        assertEquals(3, payload.getIntValue("eventCount"));
        assertEquals(1, payload.getIntValue("newAlert"));
        assertEquals(1, payload.getIntValue("ongoingAlert"));
        assertEquals(1, payload.getIntValue("recovery"));
        assertEquals("通知 3 条（新增告警 1 · 持续告警 1 · 恢复 1）", payload.getString("summaryLine"));
        assertEquals("DBDataSync-ingest-ops", payload.getString("source"));
        assertEquals(5000L, payload.getLongValue("generatedAt"));
        assertEquals(3, payload.getJSONArray("events").size());
        JSONObject first = payload.getJSONArray("events").getJSONObject(0);
        assertEquals("任务A", first.getString("taskName"));
        assertEquals("CRITICAL", first.getString("level"));
    }

    @Test
    public void test07_buildPayload_nullAndEmpty() {
        JSONObject empty = WebhookRegistry.buildPayload(null, 1L);
        assertEquals(0, empty.getIntValue("eventCount"));
        assertEquals("通知 0 条（新增告警 0 · 持续告警 0 · 恢复 0）", empty.getString("summaryLine"));
        JSONObject withNull = WebhookRegistry.buildPayload(new ArrayList<JSONObject>(), 1L);
        assertEquals(0, withNull.getIntValue("eventCount"));
    }

    @Test
    public void test08_classifyResponse() {
        assertEquals("SENT", WebhookRegistry.classifyResponse(200));
        assertEquals("SENT", WebhookRegistry.classifyResponse(204));
        assertEquals("SENT", WebhookRegistry.classifyResponse(299));
        assertEquals("FAILED", WebhookRegistry.classifyResponse(300));
        assertEquals("FAILED", WebhookRegistry.classifyResponse(404));
        assertEquals("FAILED", WebhookRegistry.classifyResponse(500));
    }

    @Test
    public void test09_filterByTypes() {
        List<JSONObject> ns = new ArrayList<>();
        ns.add(notify(IngestOpsRegistry.NOTIFY_NEW_ALERT, "A", "WARN", "m", 1L));
        ns.add(notify(IngestOpsRegistry.NOTIFY_RECOVERY, "C", "INFO", "m", 2L));
        // types 为 null → 全投
        assertEquals(2, WebhookRegistry.filterByTypes(ns, null).size());
        assertEquals(2, WebhookRegistry.filterByTypes(ns, new ArrayList<String>()).size());
        // 只投恢复
        List<String> only = new ArrayList<>();
        only.add(IngestOpsRegistry.NOTIFY_RECOVERY);
        List<JSONObject> matched = WebhookRegistry.filterByTypes(ns, only);
        assertEquals(1, matched.size());
        assertEquals("C", matched.get(0).getString("taskName"));
        assertEquals(0, WebhookRegistry.filterByTypes(null, null).size());
    }

    @Test
    public void test10_applyDeliveryResult_sent() {
        List<JSONObject> ns = new ArrayList<>();
        ns.add(notify(IngestOpsRegistry.NOTIFY_NEW_ALERT, "A", "WARN", "m", 1L));
        WebhookRegistry.applyDeliveryResult(ns, true, null, 9000L);
        JSONObject n = ns.get(0);
        assertEquals("SENT", n.getString("deliveryStatus"));
        assertEquals(9000L, n.getLongValue("deliveredAt"));
        assertNull(n.get("lastError"));
        assertEquals(WebhookRegistry.CHANNEL_WEBHOOK, n.getString("channel"));
    }

    @Test
    public void test11_applyDeliveryResult_failed() {
        List<JSONObject> ns = new ArrayList<>();
        ns.add(notify(IngestOpsRegistry.NOTIFY_NEW_ALERT, "A", "WARN", "m", 1L));
        ns.get(0).put("channel", IngestOpsRegistry.CHANNEL_OUTBOX);
        WebhookRegistry.applyDeliveryResult(ns, false, "Connection refused", 9000L);
        JSONObject n = ns.get(0);
        assertEquals("FAILED", n.getString("deliveryStatus"));
        assertNull(n.get("deliveredAt"));
        assertEquals("Connection refused", n.getString("lastError"));
        // 失败保持 outbox 渠道
        assertEquals(IngestOpsRegistry.CHANNEL_OUTBOX, n.getString("channel"));
        // null 安全
        WebhookRegistry.applyDeliveryResult(null, true, null, 1L);
    }

    @Test
    public void test12_typeArrayHelper() {
        List<JSONObject> ns = new ArrayList<>();
        ns.add(notify(IngestOpsRegistry.NOTIFY_NEW_ALERT, "A", "WARN", "m", 1L));
        ns.add(notify(IngestOpsRegistry.NOTIFY_RECOVERY, "B", "INFO", "m", 2L));
        assertEquals(2, WebhookRegistry.typeArray(ns).size());
        assertEquals(0, WebhookRegistry.typeArray(null).size());
        assertFalse(WebhookRegistry.typeArray(ns).isEmpty());
    }
}
