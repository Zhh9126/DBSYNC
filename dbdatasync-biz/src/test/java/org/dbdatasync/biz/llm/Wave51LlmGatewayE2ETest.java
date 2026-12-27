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
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Wave51-A：LLM 网关端到端实测（本地 HTTP 模拟 OpenAI 兼容 chat/completions）：
 * 真实 HttpURLConnection 线路验证 Bearer 鉴权头、请求体 model/messages/temperature、
 * 正常响应解析、HTTP 401、响应解析失败、读超时外抛 IOException、动态配置优先。
 */
public class Wave51LlmGatewayE2ETest {

    private HttpServer server;
    private String url;
    private final AtomicReference<String> mode = new AtomicReference<String>("NORMAL");
    private final AtomicReference<String> lastAuth = new AtomicReference<String>();
    private final AtomicReference<String> lastContentType = new AtomicReference<String>();
    private final AtomicReference<String> lastBody = new AtomicReference<String>();

    @Before
    public void setUp() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", exchange -> {
            lastAuth.set(exchange.getRequestHeaders().getFirst("Authorization"));
            lastContentType.set(exchange.getRequestHeaders().getFirst("Content-Type"));
            lastBody.set(readAll(exchange.getRequestBody()));
            try {
                String m = mode.get();
                if ("UNAUTHORIZED".equals(m)) {
                    send(exchange, 401, "{\"error\":\"invalid api key\"}");
                } else if ("BAD_JSON".equals(m)) {
                    send(exchange, 200, "not-a-json");
                } else if ("SLOW".equals(m)) {
                    Thread.sleep(1500L);
                    send(exchange, 200, okBody("slow-answer"));
                } else {
                    send(exchange, 200, okBody("mock-safe-answer"));
                }
            } catch (Exception e) {
                // 客户端超时断开后写响应失败，忽略
            }
        });
        server.start();
        url = "http://127.0.0.1:" + server.getAddress().getPort() + "/v1/chat/completions";
    }

    @After
    public void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    public void chatSendsBearerAuthModelAndMessages() throws Exception {
        LlmGatewayService gw = new LlmGatewayService(true, url, "sk-test-key-123456", "mock-model", 3000);
        assertTrue(gw.available());

        String answer = gw.chat("系统提示", "用户问题");

        assertEquals("mock-safe-answer", answer);
        assertEquals("Bearer sk-test-key-123456", lastAuth.get());
        assertTrue(lastContentType.get().contains("application/json"));
        JSONObject body = JSON.parseObject(lastBody.get());
        assertEquals("mock-model", body.getString("model"));
        assertEquals(0.2, body.getDoubleValue("temperature"), 0.0001);
        assertEquals(2, body.getJSONArray("messages").size());
        assertEquals("system", body.getJSONArray("messages").getJSONObject(0).getString("role"));
        assertEquals("系统提示", body.getJSONArray("messages").getJSONObject(0).getString("content"));
        assertEquals("user", body.getJSONArray("messages").getJSONObject(1).getString("role"));
        assertEquals("用户问题", body.getJSONArray("messages").getJSONObject(1).getString("content"));
    }

    @Test
    public void http401ThrowsIllegalStateWithStatusAndSnippet() {
        mode.set("UNAUTHORIZED");
        LlmGatewayService gw = new LlmGatewayService(true, url, "sk-bad", "mock-model", 3000);
        try {
            gw.chat("s", "u");
            fail("401 should throw");
        } catch (Exception e) {
            assertTrue(e instanceof IllegalStateException);
            assertTrue(e.getMessage(), e.getMessage().contains("HTTP 401"));
            assertTrue(e.getMessage(), e.getMessage().contains("LLM 调用失败"));
        }
    }

    @Test
    public void malformedResponseThrowsParseError() {
        mode.set("BAD_JSON");
        LlmGatewayService gw = new LlmGatewayService(true, url, "sk-test-key-123456", "mock-model", 3000);
        try {
            gw.chat("s", "u");
            fail("bad json should throw");
        } catch (Exception e) {
            assertTrue(e instanceof IllegalStateException);
            assertTrue(e.getMessage().contains("LLM 响应解析失败"));
        }
    }

    @Test
    public void readTimeoutPropagatesIOException() {
        mode.set("SLOW");
        LlmGatewayService gw = new LlmGatewayService(true, url, "sk-test-key-123456", "mock-model", 300);
        try {
            gw.chat("s", "u");
            fail("read timeout should throw");
        } catch (IOException expected) {
            // 超时以 IOException（SocketTimeoutException）外抛，由上层降级
        } catch (Exception other) {
            fail("expected IOException but got " + other);
        }
    }

    @Test
    public void dynamicConfigTakesPrecedenceOverStatic() throws Exception {
        Path dir = Files.createTempDirectory("wave51-llm");
        LlmConfigService cfg = new LlmConfigService(dir.resolve("llm-config.json").toString());
        Map<String, String> p = new HashMap<String, String>();
        p.put("enabled", "true");
        p.put("apiUrl", url);
        p.put("apiKey", "sk-dynamic-key-123");
        p.put("model", "dynamic-model");
        p.put("timeoutMillis", "3000");
        cfg.save(p, true);

        LlmGatewayService gw = new LlmGatewayService(false, "", "", "", 15000);
        assertFalse(gw.available());
        gw.setLlmConfigService(cfg);
        assertTrue(gw.available());
        assertEquals("mock-safe-answer", gw.chat("sys", "user"));
        assertEquals("Bearer sk-dynamic-key-123", lastAuth.get());
        assertEquals("dynamic-model", JSON.parseObject(lastBody.get()).getString("model"));

        p.put("enabled", "false");
        cfg.save(p, true);
        assertFalse(gw.available());
        try {
            gw.chat("sys", "user");
            fail("disabled should throw");
        } catch (IllegalStateException e) {
            assertTrue(e.getMessage().contains("未启用"));
        }
    }

    @Test
    public void staticUnconfiguredGatewayUnavailable() {
        LlmGatewayService gw = new LlmGatewayService(false, "", "", "", 15000);
        assertFalse(gw.available());
        try {
            gw.chat("s", "u");
            fail("unconfigured should throw");
        } catch (Exception e) {
            assertTrue(e instanceof IllegalStateException);
        }
    }

    /* ---------------- 本地 HTTP mock 工具 ---------------- */

    private static String readAll(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[1024];
        int n;
        while ((n = in.read(buf)) != -1) {
            out.write(buf, 0, n);
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    private static String okBody(String content) {
        JSONObject message = new JSONObject();
        message.put("role", "assistant");
        message.put("content", content);
        JSONObject choice = new JSONObject();
        choice.put("index", 0);
        choice.put("message", message);
        choice.put("finish_reason", "stop");
        JSONObject resp = new JSONObject();
        resp.put("id", "mock-1");
        resp.put("object", "chat.completion");
        resp.put("choices", java.util.Collections.singletonList(choice));
        return JSON.toJSONString(resp);
    }

    private static void send(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(bytes);
        }
    }
}
