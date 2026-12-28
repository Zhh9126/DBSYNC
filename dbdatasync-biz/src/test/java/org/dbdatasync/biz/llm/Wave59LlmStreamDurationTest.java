package org.dbdatasync.biz.llm;

import com.sun.net.httpserver.HttpServer;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Wave59-B：LLM 流式问答总时长上限保护（慢速滴流超过 maxDuration 抛 SocketTimeoutException，
 * <=0 不限制；3 参默认重载使用 60000ms 常量且快速流正常）。
 */
public class Wave59LlmStreamDurationTest {

    private HttpServer server;
    private String baseUrl;

    @Before
    public void setUp() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/slow", exchange -> {
            readAll(exchange.getRequestBody());
            exchange.getResponseHeaders().add("Content-Type", "text/event-stream;charset=UTF-8");
            exchange.sendResponseHeaders(200, 0);
            try (OutputStream os = exchange.getResponseBody()) {
                write(os, "data: {\"choices\":[{\"delta\":{\"content\":\"第一段\"}}]}\n\n");
                Thread.sleep(1000L);
                write(os, "data: {\"choices\":[{\"delta\":{\"content\":\"第二段\"}}]}\n\n");
                write(os, "data: [DONE]\n\n");
            } catch (Exception ignore) {
                // 客户端断开或线程中断忽略
            }
        });
        server.createContext("/fast", exchange -> {
            readAll(exchange.getRequestBody());
            exchange.getResponseHeaders().add("Content-Type", "text/event-stream;charset=UTF-8");
            exchange.sendResponseHeaders(200, 0);
            try (OutputStream os = exchange.getResponseBody()) {
                write(os, "data: {\"choices\":[{\"delta\":{\"content\":\"A\"}}]}\n\n");
                write(os, "data: [DONE]\n\n");
            } catch (Exception ignore) {
                // 忽略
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
    public void maxDurationAbortsSlowStream() throws Exception {
        LlmGatewayService gw = new LlmGatewayService(true, baseUrl + "/slow", "key", "model", 3000);
        final List<String> deltas = new ArrayList<String>();
        try {
            gw.chatStream("s", "u", delta -> deltas.add(delta), 450L);
            fail("slow stream over max duration should throw");
        } catch (SocketTimeoutException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("最大时长"));
        }
        assertEquals(1, deltas.size());
        assertEquals("第一段", deltas.get(0));
    }

    @Test
    public void nonPositiveLimitDisablesDeadline() throws Exception {
        LlmGatewayService gw = new LlmGatewayService(true, baseUrl + "/slow", "key", "model", 3000);
        final List<String> deltas = new ArrayList<String>();
        gw.chatStream("s", "u", delta -> deltas.add(delta), 0L);
        assertEquals(2, deltas.size());
        assertEquals("第一段", deltas.get(0));
        assertEquals("第二段", deltas.get(1));
    }

    @Test
    public void defaultOverloadWorksAndUsesSixtySecondsConstant() throws Exception {
        assertEquals(60000L, LlmGatewayService.STREAM_MAX_DURATION_MILLIS);
        LlmGatewayService gw = new LlmGatewayService(true, baseUrl + "/fast", "key", "model", 3000);
        final List<String> deltas = new ArrayList<String>();
        gw.chatStream("s", "u", delta -> deltas.add(delta));
        assertEquals(1, deltas.size());
        assertEquals("A", deltas.get(0));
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
