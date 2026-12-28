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
import java.lang.reflect.Field;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Wave75：LLM 用量按日趋势（LlmGatewayService.usageTrend）——最近 days 天连续日期序列（无数据日补 0、按日期升序），
 * 真实调用计入当天，历史数据按 date 命中，超出窗口不计入；days 仅支持 1-30（默认 7 由 Controller 提供）。
 */
public class Wave75LlmUsageTrendTest {

    private HttpServer server;
    private String baseUrl;

    @Before
    public void setUp() throws Exception {
        LlmGatewayService.resetUsageStats();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/chat", exchange -> {
            readAll(exchange.getRequestBody());
            byte[] b = "{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":\"OK\"}}]}"
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json; charset=utf-8");
            exchange.sendResponseHeaders(200, b.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(b);
            }
        });
        server.createContext("/bad", exchange -> {
            readAll(exchange.getRequestBody());
            byte[] b = "{\"error\":\"boom\"}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json; charset=utf-8");
            exchange.sendResponseHeaders(500, b.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(b);
            }
        });
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @After
    public void tearDown() {
        if (server != null) {
            server.stop(0);
        }
        LlmGatewayService.resetUsageStats();
    }

    private static String dateOffset(int minusDays) {
        Calendar cal = Calendar.getInstance();
        cal.add(Calendar.DAY_OF_MONTH, -minusDays);
        return new SimpleDateFormat("yyyy-MM-dd").format(cal.getTime());
    }

    @SuppressWarnings("unchecked")
    private static ConcurrentHashMap<String, long[]> dailyMap() throws Exception {
        Field f = LlmGatewayService.class.getDeclaredField("DAILY_CALLS");
        f.setAccessible(true);
        return (ConcurrentHashMap<String, long[]>) f.get(null);
    }

    @Test
    public void emptyTrendHasContinuousZeroDays() {
        JSONObject t = LlmGatewayService.usageTrend(7);
        assertEquals(7, t.getIntValue("days"));
        JSONArray pts = t.getJSONArray("points");
        assertNotNull(pts);
        assertEquals(7, pts.size());
        assertEquals(dateOffset(6), t.getString("startDate"));
        assertEquals(dateOffset(0), t.getString("endDate"));
        assertEquals(0L, t.getLongValue("maxCalls"));
        for (int i = 0; i < pts.size(); i++) {
            JSONObject p = pts.getJSONObject(i);
            assertEquals(dateOffset(6 - i), p.getString("date"));
            assertEquals(0L, p.getLongValue("calls"));
            assertEquals(0L, p.getLongValue("success"));
            assertEquals(0L, p.getLongValue("failed"));
        }
    }

    @Test
    public void trendFillsRealCallsHistoricalDataAndWindowBoundary() throws Exception {
        LlmGatewayService gw = new LlmGatewayService(true, baseUrl + "/chat", "k", "wave75-main", 3000);
        gw.chat("s", "u");
        gw.chat("s", "u");
        LlmGatewayService bad = new LlmGatewayService(true, baseUrl + "/bad", "k", "wave75-main", 3000);
        try {
            bad.chat("s", "u");
            fail("HTTP 500 should throw");
        } catch (Exception expected) {
            // recordCall 失败埋点
        }

        // 3 天前写入 3 次（2 成功 1 失败）；8 天前写入 9 次（应在 7 天窗口外，不计入）
        String past = dateOffset(3);
        String outOfWindow = dateOffset(8);
        dailyMap().put(past, new long[]{3L, 2L, 1L});
        dailyMap().put(outOfWindow, new long[]{9L, 9L, 0L});

        JSONObject t = LlmGatewayService.usageTrend(7);
        JSONArray pts = t.getJSONArray("points");
        assertEquals(7, pts.size());
        assertEquals(dateOffset(0), t.getString("endDate"));
        assertEquals(dateOffset(6), t.getString("startDate"));

        JSONObject today = pts.getJSONObject(6);
        assertEquals(dateOffset(0), today.getString("date"));
        assertEquals(3L, today.getLongValue("calls"));
        assertEquals(2L, today.getLongValue("success"));
        assertEquals(1L, today.getLongValue("failed"));

        JSONObject pastPoint = pts.getJSONObject(3);
        assertEquals(past, pastPoint.getString("date"));
        assertEquals(3L, pastPoint.getLongValue("calls"));
        assertEquals(2L, pastPoint.getLongValue("success"));
        assertEquals(1L, pastPoint.getLongValue("failed"));

        assertEquals(3L, t.getLongValue("maxCalls"));
        for (int i = 0; i < pts.size(); i++) {
            assertNotEquals("out-of-window date should not appear", outOfWindow, pts.getJSONObject(i).getString("date"));
        }

        // 与 usageStats().byDay 中当日调用次数一致
        JSONArray byDay = LlmGatewayService.usageStats().getJSONArray("byDay");
        long todayByDay = -1L;
        for (int i = 0; i < byDay.size(); i++) {
            JSONObject d = byDay.getJSONObject(i);
            if (dateOffset(0).equals(d.getString("date"))) {
                todayByDay = d.getLongValue("calls");
            }
        }
        assertEquals(3L, todayByDay);
    }

    @Test
    public void daysArgumentValidatedAndRangeWorks() {
        try {
            LlmGatewayService.usageTrend(0);
            fail("days=0 should be rejected");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("1-30"));
        }
        try {
            LlmGatewayService.usageTrend(31);
            fail("days=31 should be rejected");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("1-30"));
        }
        try {
            LlmGatewayService.usageTrend(-5);
            fail("days=-5 should be rejected");
        } catch (IllegalArgumentException expected) {
            // ok
        }

        JSONObject one = LlmGatewayService.usageTrend(1);
        assertEquals(1, one.getJSONArray("points").size());
        assertEquals(dateOffset(0), one.getString("startDate"));
        assertEquals(one.getString("startDate"), one.getString("endDate"));

        JSONObject thirty = LlmGatewayService.usageTrend(30);
        assertEquals(30, thirty.getJSONArray("points").size());
        assertEquals(dateOffset(29), thirty.getString("startDate"));
        assertEquals(dateOffset(0), thirty.getString("endDate"));
        assertEquals(30, thirty.getIntValue("days"));
        // 日期严格升序且唯一
        JSONArray pts = thirty.getJSONArray("points");
        for (int i = 1; i < pts.size(); i++) {
            String prev = pts.getJSONObject(i - 1).getString("date");
            String cur = pts.getJSONObject(i).getString("date");
            assertTrue(prev + " < " + cur, prev.compareTo(cur) < 0);
        }
    }

    private static String readAll(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[1024];
        int n;
        while ((n = in.read(buf)) != -1) {
            out.write(buf, 0, n);
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }
}
