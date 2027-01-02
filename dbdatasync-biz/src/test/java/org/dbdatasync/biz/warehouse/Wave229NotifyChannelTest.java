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
import static org.junit.Assert.fail;

/**
 * Wave229 单测：数仓通知渠道统一配置（NotifyChannelRegistry 纯函数）。
 */
public class Wave229NotifyChannelTest {

    private static JSONObject webhook(String url, int timeoutMs, int retry, String secret, boolean enabled) {
        JSONObject c = new JSONObject();
        c.put("url", url);
        c.put("timeoutMs", timeoutMs);
        c.put("retry", retry);
        c.put("secret", secret);
        c.put("enabled", enabled);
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
    public void normalizeMode() {
        assertEquals(NotifyChannelRegistry.MODE_INDEPENDENT, NotifyChannelRegistry.normalizeMode(null));
        assertEquals(NotifyChannelRegistry.MODE_INDEPENDENT, NotifyChannelRegistry.normalizeMode("  "));
        assertEquals(NotifyChannelRegistry.MODE_UNIFIED, NotifyChannelRegistry.normalizeMode("unified"));
        assertEquals(NotifyChannelRegistry.MODE_INDEPENDENT, NotifyChannelRegistry.normalizeMode("Independent"));
        try {
            NotifyChannelRegistry.normalizeMode("oops");
            fail("非法模式应被拒绝");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage().contains("不支持的通知渠道模式: oops"));
            assertTrue(e.getMessage().contains("INDEPENDENT / UNIFIED"));
        }
    }

    @Test
    public void normalizeChannels() {
        assertEquals(NotifyChannelRegistry.CHANNELS, NotifyChannelRegistry.normalizeChannels(null));
        assertEquals(NotifyChannelRegistry.CHANNELS, NotifyChannelRegistry.normalizeChannels(""));
        assertEquals(Arrays.asList("QUALITY", "INGEST"), NotifyChannelRegistry.normalizeChannels("quality, ingest, QUALITY"));
        assertEquals(Arrays.asList("TRACKER"), NotifyChannelRegistry.normalizeChannels("TRACKER；TRACKER"));
        try {
            NotifyChannelRegistry.normalizeChannels("MAIL");
            fail("非法渠道应被拒绝");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage().contains("不支持的渠道: MAIL"));
            assertTrue(e.getMessage().contains("INGEST"));
        }
    }

    @Test
    public void channelText() {
        assertEquals("入仓告警", NotifyChannelRegistry.channelText("INGEST"));
        assertEquals("表数据追踪", NotifyChannelRegistry.channelText("TRACKER"));
        assertEquals("质量告警", NotifyChannelRegistry.channelText("QUALITY"));
        assertEquals("OTHER", NotifyChannelRegistry.channelText("OTHER"));
        assertEquals("", NotifyChannelRegistry.channelText(null));
    }

    @Test
    public void channelViewNullAndEmpty() {
        JSONObject none = NotifyChannelRegistry.channelView("INGEST", null);
        assertEquals("INGEST", none.getString("channel"));
        assertEquals("入仓告警", none.getString("channelText"));
        assertFalse(none.getBooleanValue("configured"));
        assertFalse(none.getBooleanValue("enabled"));
        assertEquals(WebhookRegistry.DEFAULT_TIMEOUT_MS, none.getIntValue("timeoutMs"));
        assertEquals(WebhookRegistry.DEFAULT_RETRY, none.getIntValue("retry"));
        assertFalse(none.getBooleanValue("secretSet"));
        JSONObject empty = NotifyChannelRegistry.channelView("QUALITY", webhook("", 0, 0, "", false));
        assertFalse(empty.getBooleanValue("configured"));
    }

    @Test
    public void channelViewConfigured() {
        JSONObject v = NotifyChannelRegistry.channelView("TRACKER",
                webhook("http://10.0.0.1/hook", 8000, 2, "s3cr3t", true));
        assertTrue(v.getBooleanValue("configured"));
        assertTrue(v.getBooleanValue("enabled"));
        assertEquals("http://10.0.0.1/hook", v.getString("url"));
        assertEquals(8000, v.getIntValue("timeoutMs"));
        assertEquals(2, v.getIntValue("retry"));
        assertTrue(v.getBooleanValue("secretSet"));
        JSONObject off = NotifyChannelRegistry.channelView("QUALITY",
                webhook("https://q.example/hook", 0, -1, null, false));
        assertTrue(off.getBooleanValue("configured"));
        assertFalse(off.getBooleanValue("enabled"));
        assertEquals(WebhookRegistry.DEFAULT_TIMEOUT_MS, off.getIntValue("timeoutMs"));
        assertEquals(WebhookRegistry.DEFAULT_RETRY, off.getIntValue("retry"));
        assertFalse(off.getBooleanValue("secretSet"));
    }

    @Test
    public void buildUnifiedConfigDefaults() {
        JSONObject c = NotifyChannelRegistry.buildUnifiedConfig(params("url", "https://u.example/hook"));
        assertEquals("INDEPENDENT", c.getString("mode"));
        assertEquals(NotifyChannelRegistry.CHANNELS, c.getList("channels", String.class));
        assertEquals(WebhookRegistry.DEFAULT_TIMEOUT_MS, c.getIntValue("timeoutMs"));
        assertEquals(WebhookRegistry.DEFAULT_RETRY, c.getIntValue("retry"));
        assertEquals("", c.getString("secret"));
        assertTrue(c.getBooleanValue("enabled"));
    }

    @Test
    public void buildUnifiedConfigExplicit() {
        JSONObject c = NotifyChannelRegistry.buildUnifiedConfig(params(
                "mode", "unified", "channels", "INGEST,QUALITY", "url", "http://u.example/hook",
                "timeoutMs", "3000", "retry", "3", "secret", "abc", "enabled", "false"));
        assertEquals("UNIFIED", c.getString("mode"));
        assertEquals(Arrays.asList("INGEST", "QUALITY"), c.getList("channels", String.class));
        assertEquals("http://u.example/hook", c.getString("url"));
        assertEquals(3000, c.getIntValue("timeoutMs"));
        assertEquals(3, c.getIntValue("retry"));
        assertEquals("abc", c.getString("secret"));
        assertFalse(c.getBooleanValue("enabled"));
    }

    @Test
    public void buildUnifiedConfigRejects() {
        try {
            NotifyChannelRegistry.buildUnifiedConfig(params("mode", "UNIFIED"));
            fail("空 URL 应拒绝");
        } catch (IllegalArgumentException e) {
            assertEquals("webhook URL 不能为空", e.getMessage());
        }
        try {
            NotifyChannelRegistry.buildUnifiedConfig(params("url", "ftp://u.example/hook"));
            fail("非 http URL 应拒绝");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage().contains("webhook URL 必须以 http:// 或 https:// 开头"));
        }
        try {
            NotifyChannelRegistry.buildUnifiedConfig(params("url", "http://u.example/hook", "timeoutMs", "99999"));
            fail("超时越界应拒绝");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage().contains("超时毫秒须在 1000~30000 之间"));
        }
        try {
            NotifyChannelRegistry.buildUnifiedConfig(params("url", "http://u.example/hook", "retry", "9"));
            fail("重试越界应拒绝");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage().contains("重试次数须在 0~3 之间"));
        }
    }

    @Test
    public void unifiedViewMasked() {
        JSONObject none = NotifyChannelRegistry.unifiedView(null);
        assertFalse(none.getBooleanValue("configured"));
        assertEquals("INDEPENDENT", none.getString("mode"));
        assertFalse(none.getBooleanValue("enabled"));
        JSONObject v = NotifyChannelRegistry.unifiedView(unified("UNIFIED", "INGEST,TRACKER", "https://u.example/hook", "topsecret", true));
        assertTrue(v.getBooleanValue("configured"));
        assertEquals("UNIFIED", v.getString("mode"));
        assertTrue(v.getBooleanValue("enabled"));
        assertFalse(v.containsKey("secret"));
        assertTrue(v.getBooleanValue("secretSet"));
        assertEquals(9, v.getIntValue("secretLength"));
        assertEquals(Arrays.asList("INGEST", "TRACKER"), v.getList("channels", String.class));
    }

    @Test
    public void resolveEffectiveUnified() {
        JSONObject u = unified("UNIFIED", "INGEST,TRACKER", "https://u.example/hook", "usec", true);
        JSONObject ingestRaw = webhook("http://own.example/hook", 6000, 1, "own", true);
        JSONObject eff = NotifyChannelRegistry.resolveEffective("INGEST", u, ingestRaw);
        assertEquals("UNIFIED", eff.getString("source"));
        assertEquals("https://u.example/hook", eff.getString("url"));
        assertEquals(4000, eff.getIntValue("timeoutMs"));
        assertEquals(2, eff.getIntValue("retry"));
        assertEquals("usec", eff.getString("secret"));
        JSONObject uNoSecret = unified("UNIFIED", "INGEST,TRACKER", "https://u.example/hook", "", true);
        JSONObject noSecret = NotifyChannelRegistry.resolveEffective("TRACKER", uNoSecret,
                webhook("", 0, 0, "own-secret", true));
        assertEquals("UNIFIED", noSecret.getString("source"));
        assertEquals("own-secret", noSecret.getString("secret"));
    }

    @Test
    public void resolveEffectiveFallback() {
        JSONObject u = unified("UNIFIED", "INGEST", "https://u.example/hook", "", true);
        JSONObject trackerRaw = webhook("http://own.example/hook", 6000, 1, "own", true);
        JSONObject outside = NotifyChannelRegistry.resolveEffective("TRACKER", u, trackerRaw);
        assertEquals("CHANNEL", outside.getString("source"));
        assertEquals("http://own.example/hook", outside.getString("url"));
        JSONObject independent = unified("INDEPENDENT", "INGEST,TRACKER,QUALITY", "https://u.example/hook", "", true);
        JSONObject effIndependent = NotifyChannelRegistry.resolveEffective("INGEST", independent, trackerRaw);
        assertEquals("CHANNEL", effIndependent.getString("source"));
        JSONObject disabledUnified = unified("UNIFIED", "INGEST", "https://u.example/hook", "", false);
        assertEquals("CHANNEL", NotifyChannelRegistry.resolveEffective("INGEST", disabledUnified, trackerRaw).getString("source"));
        JSONObject none = NotifyChannelRegistry.resolveEffective("QUALITY", disabledUnified, null);
        assertEquals("NONE", none.getString("source"));
        assertFalse(none.getBooleanValue("enabled"));
        assertEquals("", none.getString("url"));
    }

    @Test
    public void effectiveViewMasked() {
        JSONObject u = unified("UNIFIED", "QUALITY", "https://u.example/hook", "topsecret", true);
        JSONObject ev = NotifyChannelRegistry.effectiveView("QUALITY", u, null);
        assertEquals("QUALITY", ev.getString("channel"));
        assertEquals("质量告警", ev.getString("channelText"));
        assertEquals("UNIFIED", ev.getString("source"));
        assertEquals("统一渠道", ev.getString("sourceText"));
        assertTrue(ev.getBooleanValue("secretSet"));
        assertFalse(ev.containsKey("secret"));
        JSONObject noneView = NotifyChannelRegistry.effectiveView("INGEST", null, null);
        assertEquals("未配置", noneView.getString("sourceText"));
    }

    @Test
    public void summarizeAndSummaryLine() {
        List<JSONObject> views = new ArrayList<>();
        views.add(NotifyChannelRegistry.channelView("INGEST", null));
        views.add(NotifyChannelRegistry.channelView("TRACKER", null));
        views.add(NotifyChannelRegistry.channelView("QUALITY", webhook("http://q.example/hook", 5000, 1, "", false)));
        JSONObject sum = NotifyChannelRegistry.summarize(views, null);
        assertEquals(1, sum.getIntValue("configuredCount"));
        assertEquals(0, sum.getIntValue("enabledCount"));
        assertEquals(3, sum.getIntValue("total"));
        assertFalse(sum.getBooleanValue("unifiedConfigured"));
        assertEquals("通知渠道 独立配置 1/3 已配置（入仓告警 未配置 · 表数据追踪 未配置 · 质量告警 已配置停用）· 统一渠道 未启用（模式 独立）",
                NotifyChannelRegistry.formatSummaryLine(views, null));
        List<JSONObject> views2 = new ArrayList<>();
        views2.add(NotifyChannelRegistry.channelView("INGEST", webhook("http://i.example/hook", 5000, 1, "", true)));
        views2.add(NotifyChannelRegistry.channelView("TRACKER", null));
        views2.add(NotifyChannelRegistry.channelView("QUALITY", webhook("http://q.example/hook", 5000, 1, "", false)));
        JSONObject u = unified("UNIFIED", "INGEST,TRACKER,QUALITY", "https://u.example/hook", "", true);
        assertEquals("通知渠道 独立配置 2/3 已配置（入仓告警 已配置启用 · 表数据追踪 未配置 · 质量告警 已配置停用）· 统一渠道 已启用（模式 统一）",
                NotifyChannelRegistry.formatSummaryLine(views2, u));
        JSONObject sumAllNone = NotifyChannelRegistry.summarize(new ArrayList<JSONObject>(), null);
        assertEquals(0, sumAllNone.getIntValue("configuredCount"));
    }

    @Test
    public void pickTestChannel() {
        List<JSONObject> eff = new ArrayList<>();
        eff.add(NotifyChannelRegistry.effectiveView("INGEST", null, null));
        eff.add(NotifyChannelRegistry.effectiveView("TRACKER", null,
                webhook("http://t.example/hook", 5000, 1, "", true)));
        eff.add(NotifyChannelRegistry.effectiveView("QUALITY", null,
                webhook("http://q.example/hook", 5000, 1, "", false)));
        assertEquals("TRACKER", NotifyChannelRegistry.pickTestChannel(null, eff));
        assertEquals("QUALITY", NotifyChannelRegistry.pickTestChannel(" quality ", eff));
        assertEquals("INGEST", NotifyChannelRegistry.pickTestChannel(null, new ArrayList<JSONObject>()));
        JSONObject u = unified("UNIFIED", "QUALITY", "https://u.example/hook", "", true);
        List<JSONObject> eff2 = new ArrayList<>();
        eff2.add(NotifyChannelRegistry.effectiveView("INGEST", u, null));
        eff2.add(NotifyChannelRegistry.effectiveView("QUALITY", u, null));
        assertEquals("QUALITY", NotifyChannelRegistry.pickTestChannel(null, eff2));
        JSONObject uOff = unified("UNIFIED", "QUALITY", "https://u.example/hook", "", false);
        List<JSONObject> eff3 = new ArrayList<>();
        eff3.add(NotifyChannelRegistry.effectiveView("TRACKER", uOff,
                webhook("http://t.example/hook", 5000, 1, "", true)));
        assertEquals("TRACKER", NotifyChannelRegistry.pickTestChannel("", eff3));
    }

    @Test
    public void buildTestPayloadFields() {
        JSONObject p = NotifyChannelRegistry.buildTestPayload("QUALITY", 1700000000000L);
        assertEquals("DBDataSync-notify-channel", p.getString("source"));
        assertTrue(p.getBooleanValue("test"));
        assertEquals("QUALITY", p.getString("channel"));
        assertEquals("质量告警", p.getString("channelText"));
        assertTrue(p.getString("message").contains("质量告警"));
        assertEquals(1700000000000L, p.getLongValue("generatedAt"));
        assertEquals("通知渠道连通测试 质量告警 1 条", p.getString("summaryLine"));
    }

    @Test
    public void formatTestLine() {
        JSONObject sent = new JSONObject();
        sent.put("status", "SENT");
        sent.put("httpCode", 200);
        sent.put("attempts", 1);
        sent.put("durationMs", 9L);
        sent.put("source", "UNIFIED");
        assertEquals("渠道连通测试 表数据追踪（统一渠道）→ SENT HTTP 200 · 尝试 1 次 · 耗时 9ms",
                NotifyChannelRegistry.formatTestLine("TRACKER", sent));
        JSONObject failed = new JSONObject();
        failed.put("status", "FAILED");
        failed.put("error", "ConnectException: Connection refused");
        failed.put("attempts", 2);
        failed.put("durationMs", 120L);
        failed.put("source", "CHANNEL");
        assertEquals("渠道连通测试 入仓告警（渠道独立）→ FAILED · ConnectException: Connection refused · 尝试 2 次 · 耗时 120ms",
                NotifyChannelRegistry.formatTestLine("INGEST", failed));
        assertNotNull(NotifyChannelRegistry.formatTestLine("INGEST", null));
    }
}
