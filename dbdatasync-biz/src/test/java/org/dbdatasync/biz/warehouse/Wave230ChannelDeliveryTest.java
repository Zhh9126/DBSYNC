package org.dbdatasync.biz.warehouse;

import com.alibaba.fastjson2.JSONObject;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * Wave230 单测：数仓通知渠道统一配置接入三源投递路径（NotifyChannelRegistry.resolveDelivery 纯函数）。
 */
public class Wave230ChannelDeliveryTest {

    private static JSONObject webhook(String url, int timeoutMs, int retry, String secret, boolean enabled, List<String> types) {
        JSONObject c = new JSONObject();
        c.put("url", url);
        c.put("timeoutMs", timeoutMs);
        c.put("retry", retry);
        c.put("secret", secret);
        c.put("enabled", enabled);
        if (types != null) {
            c.put("types", types);
        }
        return c;
    }

    private static JSONObject unified(String mode, String channels, String url, String secret, boolean enabled) {
        JSONObject u = new JSONObject();
        u.put("mode", mode);
        u.put("channels", channels == null ? new ArrayList<String>() : Arrays.asList(channels.split(",")));
        u.put("url", url);
        u.put("timeoutMs", 4000);
        u.put("retry", 2);
        u.put("secret", secret);
        u.put("enabled", enabled);
        return u;
    }

    private static Map<String, String> params(String... kv) {
        Map<String, String> p = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            p.put(kv[i], kv[i + 1]);
        }
        return p;
    }

    @Test
    public void resolveDeliveryUnified() {
        JSONObject u = unified("UNIFIED", "INGEST,TRACKER,QUALITY", "https://u.example/hook", "usec", true);
        JSONObject raw = webhook("http://own.example/hook", 6000, 1, "own", true,
                Arrays.asList("NEW_ALERT", "ONGOING_ALERT"));
        JSONObject d = NotifyChannelRegistry.resolveDelivery("INGEST", u, raw);
        assertEquals("INGEST", d.getString("channel"));
        assertEquals("入仓告警", d.getString("channelText"));
        assertEquals("UNIFIED", d.getString("source"));
        assertEquals("统一渠道", d.getString("sourceText"));
        assertTrue(d.getBooleanValue("enabled"));
        assertTrue(d.getBooleanValue("deliverable"));
        assertEquals("", d.getString("reason"));
        assertEquals("https://u.example/hook", d.getString("url"));
        assertEquals(4000, d.getIntValue("timeoutMs"));
        assertEquals(2, d.getIntValue("retry"));
        assertEquals("usec", d.getString("secret"));
        assertEquals(Arrays.asList("NEW_ALERT", "ONGOING_ALERT"), d.getList("types", String.class));
    }

    @Test
    public void resolveDeliveryUnifiedSecretFallback() {
        JSONObject u = unified("UNIFIED", "INGEST,TRACKER,QUALITY", "https://u.example/hook", "", true);
        JSONObject raw = webhook("", 0, 0, "own-secret", true, null);
        JSONObject d = NotifyChannelRegistry.resolveDelivery("TRACKER", u, raw);
        assertEquals("UNIFIED", d.getString("source"));
        assertEquals("统一渠道", d.getString("sourceText"));
        assertTrue(d.getBooleanValue("deliverable"));
        assertEquals("own-secret", d.getString("secret"));
        JSONObject noRaw = NotifyChannelRegistry.resolveDelivery("QUALITY", u, null);
        assertEquals("UNIFIED", noRaw.getString("source"));
        assertTrue(noRaw.getBooleanValue("deliverable"));
        assertEquals("", noRaw.getString("secret"));
        assertTrue(noRaw.getList("types", String.class).isEmpty());
    }

    @Test
    public void resolveDeliveryChannel() {
        JSONObject raw = webhook("http://own.example/hook", 6000, 1, "own", true,
                Arrays.asList("DATA_CHANGE"));
        JSONObject d = NotifyChannelRegistry.resolveDelivery("TRACKER", null, raw);
        assertEquals("TRACKER", d.getString("channel"));
        assertEquals("表数据追踪", d.getString("channelText"));
        assertEquals("CHANNEL", d.getString("source"));
        assertEquals("渠道独立", d.getString("sourceText"));
        assertTrue(d.getBooleanValue("deliverable"));
        assertEquals("", d.getString("reason"));
        assertEquals("http://own.example/hook", d.getString("url"));
        assertEquals(6000, d.getIntValue("timeoutMs"));
        assertEquals(1, d.getIntValue("retry"));
        assertEquals("own", d.getString("secret"));
        assertEquals(Arrays.asList("DATA_CHANGE"), d.getList("types", String.class));
    }

    @Test
    public void resolveDeliveryChannelDisabled() {
        JSONObject raw = webhook("http://own.example/hook", 6000, 1, "own", false, null);
        JSONObject d = NotifyChannelRegistry.resolveDelivery("QUALITY", null, raw);
        assertEquals("CHANNEL", d.getString("source"));
        assertFalse(d.getBooleanValue("enabled"));
        assertFalse(d.getBooleanValue("deliverable"));
        assertEquals("webhook 已停用", d.getString("reason"));
    }

    @Test
    public void resolveDeliveryNone() {
        JSONObject d = NotifyChannelRegistry.resolveDelivery("INGEST", null, null);
        assertEquals("NONE", d.getString("source"));
        assertEquals("未配置", d.getString("sourceText"));
        assertFalse(d.getBooleanValue("enabled"));
        assertFalse(d.getBooleanValue("deliverable"));
        assertEquals("未配置 webhook", d.getString("reason"));
        assertEquals("", d.getString("url"));
        assertTrue(d.getList("types", String.class).isEmpty());
        JSONObject emptyUrl = NotifyChannelRegistry.resolveDelivery("TRACKER", null,
                webhook("", 0, 0, "", false, null));
        assertEquals("NONE", emptyUrl.getString("source"));
        assertFalse(emptyUrl.getBooleanValue("deliverable"));
    }

    @Test
    public void resolveDeliveryUnifiedDisabledFallback() {
        JSONObject uOff = unified("UNIFIED", "INGEST,TRACKER,QUALITY", "https://u.example/hook", "", false);
        JSONObject raw = webhook("http://own.example/hook", 6000, 1, "own", true, null);
        JSONObject d = NotifyChannelRegistry.resolveDelivery("INGEST", uOff, raw);
        assertEquals("CHANNEL", d.getString("source"));
        assertEquals("http://own.example/hook", d.getString("url"));
        assertTrue(d.getBooleanValue("deliverable"));
        JSONObject none = NotifyChannelRegistry.resolveDelivery("INGEST", uOff, null);
        assertEquals("NONE", none.getString("source"));
        assertFalse(none.getBooleanValue("deliverable"));
    }

    @Test
    public void resolveDeliveryModeIndependentFallback() {
        JSONObject u = unified("INDEPENDENT", "INGEST,TRACKER,QUALITY", "https://u.example/hook", "", true);
        JSONObject raw = webhook("http://own.example/hook", 6000, 1, "own", true, null);
        JSONObject d = NotifyChannelRegistry.resolveDelivery("QUALITY", u, raw);
        assertEquals("CHANNEL", d.getString("source"));
        assertEquals("http://own.example/hook", d.getString("url"));
        JSONObject none = NotifyChannelRegistry.resolveDelivery("QUALITY", u, null);
        assertEquals("NONE", none.getString("source"));
        assertEquals("未配置 webhook", none.getString("reason"));
    }

    @Test
    public void resolveDeliveryOutsideUnifiedList() {
        JSONObject u = unified("UNIFIED", "QUALITY", "https://u.example/hook", "", true);
        JSONObject raw = webhook("http://own.example/hook", 6000, 1, "own", true, null);
        JSONObject tracker = NotifyChannelRegistry.resolveDelivery("TRACKER", u, raw);
        assertEquals("CHANNEL", tracker.getString("source"));
        assertEquals("http://own.example/hook", tracker.getString("url"));
        JSONObject ingest = NotifyChannelRegistry.resolveDelivery("INGEST", u, null);
        assertEquals("NONE", ingest.getString("source"));
        JSONObject quality = NotifyChannelRegistry.resolveDelivery("QUALITY", u, null);
        assertEquals("UNIFIED", quality.getString("source"));
        assertEquals("https://u.example/hook", quality.getString("url"));
    }

    @Test
    public void resolveDeliveryUnifiedMissingChannels() {
        JSONObject u = unified("UNIFIED", null, "https://u.example/hook", "", true);
        u.put("channels", new ArrayList<String>());
        JSONObject raw = webhook("http://own.example/hook", 6000, 1, "own", true, null);
        JSONObject d = NotifyChannelRegistry.resolveDelivery("INGEST", u, raw);
        assertEquals("CHANNEL", d.getString("source"));
        JSONObject none = NotifyChannelRegistry.resolveDelivery("INGEST", u, null);
        assertEquals("NONE", none.getString("source"));
    }

    @Test
    public void typesOfNullSafety() {
        assertTrue(NotifyChannelRegistry.typesOf(null).isEmpty());
        assertTrue(NotifyChannelRegistry.typesOf(new JSONObject()).isEmpty());
        JSONObject nonList = new JSONObject();
        nonList.put("types", "DATA_CHANGE");
        assertTrue(NotifyChannelRegistry.typesOf(nonList).isEmpty());
        JSONObject withNull = new JSONObject();
        withNull.put("types", Arrays.asList("DATA_CHANGE", null, "CHANGE_SETTLED"));
        assertEquals(Arrays.asList("DATA_CHANGE", "CHANGE_SETTLED"), NotifyChannelRegistry.typesOf(withNull));
    }

    @Test
    public void resolveDeliveryThreeChannels() {
        JSONObject u = unified("UNIFIED", "INGEST,TRACKER,QUALITY", "https://u.example/hook", "usec", true);
        String[] channels = {"INGEST", "TRACKER", "QUALITY"};
        String[] texts = {"入仓告警", "表数据追踪", "质量告警"};
        for (int i = 0; i < channels.length; i++) {
            JSONObject d = NotifyChannelRegistry.resolveDelivery(channels[i], u, null);
            assertEquals(channels[i], d.getString("channel"));
            assertEquals(texts[i], d.getString("channelText"));
            assertEquals("UNIFIED", d.getString("source"));
            assertTrue(d.getBooleanValue("deliverable"));
        }
    }

    @Test
    public void resolveDeliveryFromUnifiedConfig() {
        JSONObject built = NotifyChannelRegistry.buildUnifiedConfig(params(
                "mode", "UNIFIED", "channels", "QUALITY", "url", "http://u.example/hook",
                "timeoutMs", "3000", "retry", "3", "secret", "abc"));
        JSONObject q = NotifyChannelRegistry.resolveDelivery("QUALITY", built,
                webhook("http://own.example/hook", 6000, 1, "own", true, Arrays.asList("QUALITY_ALERT")));
        assertEquals("UNIFIED", q.getString("source"));
        assertTrue(q.getBooleanValue("deliverable"));
        assertEquals("http://u.example/hook", q.getString("url"));
        assertEquals(3000, q.getIntValue("timeoutMs"));
        assertEquals(3, q.getIntValue("retry"));
        assertEquals("abc", q.getString("secret"));
        assertEquals(Arrays.asList("QUALITY_ALERT"), q.getList("types", String.class));
        JSONObject i = NotifyChannelRegistry.resolveDelivery("INGEST", built, null);
        assertEquals("NONE", i.getString("source"));
        assertFalse(i.getBooleanValue("deliverable"));
    }

    @Test
    public void formatDeliveryLine() {
        JSONObject delivery = new JSONObject();
        delivery.put("source", "UNIFIED");
        JSONObject sent = new JSONObject();
        sent.put("status", "SENT");
        sent.put("httpCode", 200);
        sent.put("attempts", 1);
        sent.put("durationMs", 7L);
        assertEquals("入仓告警 webhook 投递（统一渠道）→ SENT HTTP 200 · 投递 2 条",
                NotifyChannelRegistry.formatDeliveryLine("INGEST", delivery, sent, 2));
        JSONObject failed = new JSONObject();
        failed.put("status", "FAILED");
        failed.put("error", "ConnectException: Connection refused");
        JSONObject channelDelivery = new JSONObject();
        channelDelivery.put("source", "CHANNEL");
        assertEquals("表数据追踪 webhook 投递（渠道独立）→ FAILED · ConnectException: Connection refused · 投递 1 条",
                NotifyChannelRegistry.formatDeliveryLine("TRACKER", channelDelivery, failed, 1));
        JSONObject noneDelivery = new JSONObject();
        noneDelivery.put("source", "NONE");
        assertEquals("质量告警 webhook 投递（未配置）→ SKIPPED · 投递 0 条",
                NotifyChannelRegistry.formatDeliveryLine("QUALITY", noneDelivery, null, 0));
        assertNotNull(NotifyChannelRegistry.formatDeliveryLine("INGEST", null, null, 0));
        assertEquals("入仓告警 webhook 投递（未配置）→ SKIPPED · 投递 0 条",
                NotifyChannelRegistry.formatDeliveryLine("INGEST", null, null, 0));
    }
}
