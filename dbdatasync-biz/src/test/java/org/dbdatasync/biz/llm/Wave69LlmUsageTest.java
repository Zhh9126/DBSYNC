package org.dbdatasync.biz.llm;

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
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Wave69：LLM 用量统计（问答/流式调用计数、成功失败、平均与最大延迟、最近调用时间与最近错误；
 * 未配置前置校验失败不计入）。
 */
public class Wave69LlmUsageTest {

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
        server.createContext("/stream401", exchange -> {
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

    @Test
    public void usageStatsCountsChatStreamSuccessFailureAndLatency() throws Exception {
        JSONObject before = LlmGatewayService.usageStats();

        LlmGatewayService ok = new LlmGatewayService(true, baseUrl + "/chat", "k", "m", 3000);
        ok.chat("s", "u");
        ok.chat("s", "u");
        LlmGatewayService bad = new LlmGatewayService(true, baseUrl + "/bad", "k", "m", 3000);
        try {
            bad.chat("s", "u");
            fail("401 chat should throw");
        } catch (IllegalStateException expected) {
            // expected
        }

        LlmGatewayService okStream = new LlmGatewayService(true, baseUrl + "/stream", "k", "m", 3000);
        final List<String> deltas = new ArrayList<String>();
        okStream.chatStream("s", "u", deltas::add, 3000L);
        assertEquals(1, deltas.size());
        LlmGatewayService badStream = new LlmGatewayService(true, baseUrl + "/stream401", "k", "m", 3000);
        try {
            badStream.chatStream("s", "u", d -> { }, 3000L);
            fail("401 stream should throw");
        } catch (IllegalStateException expected) {
            // expected
        }

        // 未启用（前置校验失败）不计入
        LlmGatewayService disabled = new LlmGatewayService(false, "", "", "", 3000);
        try {
            disabled.chat("s", "u");
            fail("disabled should throw");
        } catch (IllegalStateException expected) {
            // expected
        }

        JSONObject after = LlmGatewayService.usageStats();
        assertEquals(3L, after.getLongValue("chatCalls") - before.getLongValue("chatCalls"));
        assertEquals(2L, after.getLongValue("streamCalls") - before.getLongValue("streamCalls"));
        assertEquals(5L, after.getLongValue("totalCalls") - before.getLongValue("totalCalls"));
        assertEquals(3L, after.getLongValue("successCalls") - before.getLongValue("successCalls"));
        assertEquals(2L, after.getLongValue("failedCalls") - before.getLongValue("failedCalls"));
        assertTrue(after.getLongValue("avgLatencyMillis") >= 0L);
        assertTrue(after.getLongValue("maxLatencyMillis") >= 0L);
        assertFalse(after.getString("lastCallAt").isEmpty());
        assertTrue(after.getString("lastError"), after.getString("lastError").contains("HTTP 401"));
        for (String key : new String[]{"chatCalls", "streamCalls", "totalCalls", "successCalls", "failedCalls",
                "avgLatencyMillis", "maxLatencyMillis", "lastCallAt", "lastError"}) {
            assertTrue(key, after.containsKey(key));
        }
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
