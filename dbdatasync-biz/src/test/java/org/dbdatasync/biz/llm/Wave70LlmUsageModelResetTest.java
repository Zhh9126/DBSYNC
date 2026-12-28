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

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Wave70：LLM 用量按模型维度统计（byModel：calls/success/failed，按 calls 降序）与用量重置
 * （resetUsageStats 清零全部计数器、按模型分布与最近错误）。
 */
public class Wave70LlmUsageModelResetTest {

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
        server.createContext("/stream", exchange -> {
            readAll(exchange.getRequestBody());
            exchange.getResponseHeaders().add("Content-Type", "text/event-stream;charset=UTF-8");
            exchange.sendResponseHeaders(200, 0);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write("data: {\"choices\":[{\"delta\":{\"content\":\"A\"}}]}\n\ndata: [DONE]\n\n"
                        .getBytes(StandardCharsets.UTF_8));
                os.flush();
            } catch (Exception ignore) {
                // ignore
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
    }

    private static JSONObject modelStat(JSONArray byModel, String name) {
        for (int i = 0; i < byModel.size(); i++) {
            JSONObject o = byModel.getJSONObject(i);
            if (o != null && name.equals(o.getString("model"))) {
                return o;
            }
        }
        return null;
    }

    @Test
    public void usageTracksByModelDistribution() throws Exception {
        LlmGatewayService gw = new LlmGatewayService(true, baseUrl + "/chat", "k", "wave70-main", 3000);
        gw.chat("s", "u", "wave70-a");
        gw.chat("s", "u", "wave70-a");
        gw.chat("s", "u");

        LlmGatewayService bad = new LlmGatewayService(true, baseUrl + "/bad", "k", "wave70-main", 3000);
        try {
            bad.chat("s", "u", "wave70-f");
            fail("401 should throw");
        } catch (IllegalStateException expected) {
            // expected
        }

        LlmGatewayService stream = new LlmGatewayService(true, baseUrl + "/stream", "k", "wave70-main", 3000);
        stream.chatStream("s", "u", d -> { }, 3000L, "wave70-b");

        JSONArray byModel = LlmGatewayService.usageStats().getJSONArray("byModel");
        assertNotNull(byModel);

        JSONObject a = modelStat(byModel, "wave70-a");
        assertNotNull("wave70-a missing", a);
        assertEquals(2, a.getIntValue("calls"));
        assertEquals(2, a.getIntValue("success"));
        assertEquals(0, a.getIntValue("failed"));

        JSONObject main = modelStat(byModel, "wave70-main");
        assertNotNull("wave70-main missing", main);
        assertEquals(1, main.getIntValue("calls"));
        assertEquals(1, main.getIntValue("success"));

        JSONObject f = modelStat(byModel, "wave70-f");
        assertNotNull("wave70-f missing", f);
        assertEquals(1, f.getIntValue("calls"));
        assertEquals(0, f.getIntValue("success"));
        assertEquals(1, f.getIntValue("failed"));

        JSONObject b = modelStat(byModel, "wave70-b");
        assertNotNull("wave70-b missing", b);
        assertEquals(1, b.getIntValue("calls"));
        assertEquals(1, b.getIntValue("success"));

        // 按 calls 降序：wave70-a（2 次）排第一
        assertEquals("wave70-a", byModel.getJSONObject(0).getString("model"));
    }

    @Test
    public void resetUsageStatsClearsAllCountersAndByModel() throws Exception {
        LlmGatewayService gw = new LlmGatewayService(true, baseUrl + "/chat", "k", "wave70-reset", 3000);
        gw.chat("s", "u");
        LlmGatewayService bad = new LlmGatewayService(true, baseUrl + "/bad", "k", "wave70-reset", 3000);
        try {
            bad.chat("s", "u");
            fail("401 should throw");
        } catch (IllegalStateException expected) {
            // expected
        }
        JSONObject before = LlmGatewayService.usageStats();
        assertTrue(before.getLongValue("totalCalls") >= 2L);
        assertTrue(before.getJSONArray("byModel").size() > 0);

        LlmGatewayService.resetUsageStats();

        JSONObject after = LlmGatewayService.usageStats();
        assertEquals(0L, after.getLongValue("chatCalls"));
        assertEquals(0L, after.getLongValue("streamCalls"));
        assertEquals(0L, after.getLongValue("totalCalls"));
        assertEquals(0L, after.getLongValue("successCalls"));
        assertEquals(0L, after.getLongValue("failedCalls"));
        assertEquals(0L, after.getLongValue("avgLatencyMillis"));
        assertEquals(0L, after.getLongValue("maxLatencyMillis"));
        assertEquals("", after.getString("lastCallAt"));
        assertEquals("", after.getString("lastError"));
        assertEquals(0, after.getJSONArray("byModel").size());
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
