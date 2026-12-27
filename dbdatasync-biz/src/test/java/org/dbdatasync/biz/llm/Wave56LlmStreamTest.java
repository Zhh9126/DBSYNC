package org.dbdatasync.biz.llm;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;
import com.sun.net.httpserver.HttpExchange;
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
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Wave56-A：LLM 网关流式问答（OpenAI 兼容 stream=true SSE：请求体 stream=true、
 * 逐段 delta 回调、跳过空/非 data/非法行、[DONE] 结束、无 [DONE] 也正常收尾、HTTP 401、未启用异常）。
 */
public class Wave56LlmStreamTest {

    private HttpServer server;
    private String baseUrl;
    private final AtomicReference<String> lastBody = new AtomicReference<String>();
    private final AtomicReference<String> lastAccept = new AtomicReference<String>();

    @Before
    public void setUp() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/stream", exchange -> {
            String body = readAll(exchange.getRequestBody());
            lastBody.set(body);
            lastAccept.set(exchange.getRequestHeaders().getFirst("Accept"));
            String auth = exchange.getRequestHeaders().getFirst("Authorization");
            if (!"Bearer stream-key".equals(auth)) {
                send(exchange, 401, "{\"error\":\"bad key\"}");
                return;
            }
            exchange.getResponseHeaders().add("Content-Type", "text/event-stream;charset=UTF-8");
            exchange.sendResponseHeaders(200, 0);
            try (OutputStream os = exchange.getResponseBody()) {
                write(os, "data: {\"choices\":[{\"delta\":{\"role\":\"assistant\"}}]}\n\n");
                write(os, ": keep-alive\n\n");
                write(os, "data: {\"choices\":[{\"delta\":{\"content\":\"你好\"}}]}\n\n");
                write(os, "data: not-json\n\n");
                write(os, "data: {\"choices\":[{\"delta\":{\"content\":\"，世界\"}}]}\n\n");
                write(os, "data: {\"choices\":[{\"delta\":{},\"finish_reason\":\"stop\"}]}\n\n");
                write(os, "data: [DONE]\n\n");
            } catch (Exception ignore) {
                // 客户端提前断开忽略
            }
        });
        server.createContext("/stream-trunc", exchange -> {
            readAll(exchange.getRequestBody());
            exchange.getResponseHeaders().add("Content-Type", "text/event-stream;charset=UTF-8");
            exchange.sendResponseHeaders(200, 0);
            try (OutputStream os = exchange.getResponseBody()) {
                write(os, "data: {\"choices\":[{\"delta\":{\"content\":\"片段\"}}]}\n\n");
            } catch (Exception ignore) {
                // 客户端提前断开忽略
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

    @Test
    public void chatStreamCollectsDeltasAndSendsStreamFlag() throws Exception {
        LlmGatewayService gw = new LlmGatewayService(true, baseUrl + "/stream", "stream-key", "mock-model", 3000);
        final List<String> deltas = new ArrayList<String>();
        gw.chatStream("系统提示", "用户问题", delta -> deltas.add(delta));

        assertEquals(2, deltas.size());
        assertEquals("你好", deltas.get(0));
        assertEquals("，世界", deltas.get(1));
        JSONObject body = JSON.parseObject(lastBody.get());
        assertEquals("mock-model", body.getString("model"));
        assertTrue(body.getBooleanValue("stream"));
        assertEquals(0.2, body.getDoubleValue("temperature"), 0.0001);
        assertEquals(2, body.getJSONArray("messages").size());
        assertEquals("系统提示", body.getJSONArray("messages").getJSONObject(0).getString("content"));
        assertEquals("用户问题", body.getJSONArray("messages").getJSONObject(1).getString("content"));
        assertEquals("text/event-stream", lastAccept.get());
    }

    @Test
    public void chatStreamHttp401Throws() throws Exception {
        LlmGatewayService gw = new LlmGatewayService(true, baseUrl + "/stream", "wrong-key", "mock-model", 3000);
        try {
            gw.chatStream("s", "u", delta -> { });
            fail("401 should throw");
        } catch (IllegalStateException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("HTTP 401"));
        }
    }

    @Test
    public void chatStreamWithoutDoneStillReturnsCollectedDeltas() throws Exception {
        LlmGatewayService gw = new LlmGatewayService(
                true, baseUrl + "/stream-trunc", "stream-key", "mock-model", 3000);
        final List<String> deltas = new ArrayList<String>();
        gw.chatStream("s", "u", delta -> deltas.add(delta));
        assertEquals(1, deltas.size());
        assertEquals("片段", deltas.get(0));
    }

    @Test
    public void chatStreamUnavailableThrowsIllegalState() {
        LlmGatewayService gw = new LlmGatewayService(false, "", "", "", 15000);
        try {
            gw.chatStream("s", "u", delta -> { });
            fail("unavailable should throw");
        } catch (IOException e) {
            fail("should be IllegalStateException not IOException: " + e);
        } catch (IllegalStateException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("未启用"));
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

    private static void write(OutputStream os, String s) throws IOException {
        os.write(s.getBytes(StandardCharsets.UTF_8));
        os.flush();
    }

    private static void send(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json; charset=utf-8");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(bytes);
        }
    }
}
