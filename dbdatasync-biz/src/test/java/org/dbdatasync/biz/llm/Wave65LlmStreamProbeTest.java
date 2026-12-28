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

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Wave65：LLM 流式能力探针（正常 SSE 收集增量/字符/样例、HTTP 401 报错、空流无增量报错、
 * 超时报错、未启用报错）与 onDelta 抛异常时中断读取（客户端断开取消语义）。
 */
public class Wave65LlmStreamProbeTest {

    private HttpServer server;
    private String baseUrl;

    @Before
    public void setUp() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/stream", exchange -> {
            readAll(exchange.getRequestBody());
            exchange.getResponseHeaders().add("Content-Type", "text/event-stream;charset=UTF-8");
            exchange.sendResponseHeaders(200, 0);
            try (OutputStream os = exchange.getResponseBody()) {
                write(os, "data: {\"choices\":[{\"delta\":{\"content\":\"你好\"}}]}\n\n");
                write(os, "data: {\"choices\":[{\"delta\":{\"content\":\"!\"}}]}\n\n");
                write(os, "data: [DONE]\n\n");
            } catch (Exception ignore) {
                // ignore
            }
        });
        server.createContext("/stream401", exchange -> {
            readAll(exchange.getRequestBody());
            byte[] b = "{\"error\":\"bad key\"}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(401, b.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(b);
            }
        });
        server.createContext("/stream-empty", exchange -> {
            readAll(exchange.getRequestBody());
            exchange.getResponseHeaders().add("Content-Type", "text/event-stream;charset=UTF-8");
            exchange.sendResponseHeaders(200, 0);
            try (OutputStream os = exchange.getResponseBody()) {
                write(os, "data: [DONE]\n\n");
            } catch (Exception ignore) {
                // ignore
            }
        });
        server.createContext("/stream-slow", exchange -> {
            readAll(exchange.getRequestBody());
            exchange.getResponseHeaders().add("Content-Type", "text/event-stream;charset=UTF-8");
            exchange.sendResponseHeaders(200, 0);
            try (OutputStream os = exchange.getResponseBody()) {
                write(os, "data: {\"choices\":[{\"delta\":{\"content\":\"首段\"}}]}\n\n");
                Thread.sleep(1000L);
                write(os, "data: {\"choices\":[{\"delta\":{\"content\":\"次段\"}}]}\n\n");
                write(os, "data: [DONE]\n\n");
            } catch (Exception ignore) {
                // ignore
            }
        });
        server.createContext("/stream-two", exchange -> {
            readAll(exchange.getRequestBody());
            exchange.getResponseHeaders().add("Content-Type", "text/event-stream;charset=UTF-8");
            exchange.sendResponseHeaders(200, 0);
            try (OutputStream os = exchange.getResponseBody()) {
                write(os, "data: {\"choices\":[{\"delta\":{\"content\":\"一\"}}]}\n\n");
                Thread.sleep(300L);
                write(os, "data: {\"choices\":[{\"delta\":{\"content\":\"二\"}}]}\n\n");
                write(os, "data: [DONE]\n\n");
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

    @Test
    public void probeStreamOkCollectsDeltasCharsAndSample() throws Exception {
        LlmGatewayService gw = new LlmGatewayService(true, baseUrl + "/stream", "key", "model", 3000);
        JSONObject out = gw.probeStream(3000);
        assertTrue(String.valueOf(out), out.getBooleanValue("ok"));
        assertEquals(2, out.getIntValue("deltas"));
        assertEquals(3, out.getIntValue("chars"));
        assertEquals("你好!", out.getString("sample"));
        assertEquals("", out.getString("error"));
        assertTrue(out.getLongValue("latencyMillis") >= 0);
    }

    @Test
    public void probeStreamReportsHttpError() throws Exception {
        LlmGatewayService gw = new LlmGatewayService(true, baseUrl + "/stream401", "key", "model", 3000);
        JSONObject out = gw.probeStream(3000);
        assertFalse(out.getBooleanValue("ok"));
        assertTrue(out.getString("error"), out.getString("error").contains("HTTP 401"));
        assertEquals(0, out.getIntValue("deltas"));
        assertEquals("", out.getString("sample"));
    }

    @Test
    public void probeStreamReportsEmptyDeltas() throws Exception {
        LlmGatewayService gw = new LlmGatewayService(true, baseUrl + "/stream-empty", "key", "model", 3000);
        JSONObject out = gw.probeStream(3000);
        assertFalse(out.getBooleanValue("ok"));
        assertTrue(out.getString("error"), out.getString("error").contains("未收到任何增量"));
        assertEquals(0, out.getIntValue("deltas"));
    }

    @Test
    public void probeStreamReportsTimeout() throws Exception {
        LlmGatewayService gw = new LlmGatewayService(true, baseUrl + "/stream-slow", "key", "model", 3000);
        JSONObject out = gw.probeStream(500L);
        assertFalse(out.getBooleanValue("ok"));
        assertTrue(out.getString("error"), out.getString("error").contains("最大时长"));
        assertEquals(1, out.getIntValue("deltas"));
    }

    @Test
    public void probeStreamDisabledReturnsError() {
        LlmGatewayService gw = new LlmGatewayService(false, "", "", "", 15000);
        JSONObject out = gw.probeStream();
        assertFalse(out.getBooleanValue("ok"));
        assertTrue(out.getString("error"), out.getString("error").contains("未启用"));
        assertEquals(0, out.getIntValue("deltas"));
    }

    @Test
    public void onDeltaExceptionStopsConsuming() throws Exception {
        LlmGatewayService gw = new LlmGatewayService(true, baseUrl + "/stream-two", "key", "model", 3000);
        final int[] calls = {0};
        try {
            gw.chatStream("s", "u", delta -> {
                calls[0]++;
                throw new RuntimeException("客户端已断开");
            }, 5000L);
            fail("exception from onDelta should propagate");
        } catch (RuntimeException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("客户端已断开"));
        }
        assertEquals(1, calls[0]);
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
}
