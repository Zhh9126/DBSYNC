package org.dbdatasync.biz.llm;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import com.sun.net.httpserver.HttpServer;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Wave71：LLM 用量按日统计（byDay 最近 7 个有数据日期按日期升序，今日调用/成功/失败差值累计；
 * resetUsageStats 同时清空 byDay）。
 */
public class Wave71LlmUsageDailyTest {

    private HttpServer server;
    private String baseUrl;

    @Before
    public void setUp() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/chat", exchange -> {
            readAll(exchange.getRequestBody());
            send(exchange, 200, "{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":\"OK\"}}]}");
        });
        server.createContext("/bad", exchange -> {
            readAll(exchange.getRequestBody());
            send(exchange, 401, "{\"error\":\"bad key\"}");
        });
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @After
    public void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    private static String today() {
        return new SimpleDateFormat("yyyy-MM-dd").format(new Date());
    }

    private static JSONObject dayStat(JSONArray byDay, String date) {
        if (byDay == null) {
            return null;
        }
        for (int i = 0; i < byDay.size(); i++) {
            JSONObject o = byDay.getJSONObject(i);
            if (o != null && date.equals(o.getString("date"))) {
                return o;
            }
        }
        return null;
    }

    @Test
    public void usageStatsTracksByDayWithTodayDelta() throws Exception {
        String today = today();
        JSONObject before = LlmGatewayService.usageStats();
        JSONObject todayBefore = dayStat(before.getJSONArray("byDay"), today);
        long c0 = todayBefore == null ? 0L : todayBefore.getLongValue("calls");
        long s0 = todayBefore == null ? 0L : todayBefore.getLongValue("success");
        long f0 = todayBefore == null ? 0L : todayBefore.getLongValue("failed");

        LlmGatewayService ok = new LlmGatewayService(true, baseUrl + "/chat", "k", "wave71-model", 3000);
        ok.chat("s", "u");
        ok.chat("s", "u");
        LlmGatewayService bad = new LlmGatewayService(true, baseUrl + "/bad", "k", "wave71-model", 3000);
        try {
            bad.chat("s", "u");
            fail("401 should throw");
        } catch (IllegalStateException expected) {
            // expected
        }

        JSONObject after = LlmGatewayService.usageStats();
        JSONArray byDay = after.getJSONArray("byDay");
        assertNotNull(byDay);
        assertTrue("byDay should keep at most 7 days", byDay.size() <= 7);
        JSONObject todayAfter = dayStat(byDay, today);
        assertNotNull("today entry missing", todayAfter);
        assertEquals(3L, todayAfter.getLongValue("calls") - c0);
        assertEquals(2L, todayAfter.getLongValue("success") - s0);
        assertEquals(1L, todayAfter.getLongValue("failed") - f0);
        // 日期升序：最后一个日期不早于今天
        String lastDate = byDay.getJSONObject(byDay.size() - 1).getString("date");
        assertTrue(lastDate.compareTo(today) >= 0);
    }

    @Test
    public void resetClearsByDayAsWell() throws Exception {
        LlmGatewayService ok = new LlmGatewayService(true, baseUrl + "/chat", "k", "wave71-model", 3000);
        ok.chat("s", "u");
        assertTrue(LlmGatewayService.usageStats().getJSONArray("byDay").size() > 0);

        LlmGatewayService.resetUsageStats();

        JSONObject after = LlmGatewayService.usageStats();
        assertEquals(0, after.getJSONArray("byDay").size());
        assertEquals(0, after.getJSONArray("byModel").size());
        assertEquals(0L, after.getLongValue("totalCalls"));
    }

    /* ---------------- 本地 mock 工具 ---------------- */

    private static String readAll(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[1024];
        int n;
        while ((n = in.read(buf)) != -1) {
            out.write(buf, 0, n);
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    private static void send(com.sun.net.httpserver.HttpExchange exchange, int status, String body)
            throws IOException {
        byte[] b = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json; charset=utf-8");
        exchange.sendResponseHeaders(status, b.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(b);
        }
    }
}
