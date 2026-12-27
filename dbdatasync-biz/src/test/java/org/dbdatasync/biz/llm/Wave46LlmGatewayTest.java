package org.dbdatasync.biz.llm;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import com.sun.net.httpserver.HttpServer;
import org.dbdatasync.biz.chatdba.ChatDbaService;
import org.dbdatasync.biz.text2sql.Text2SqlService;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Field;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Wave46-A：LLM 接入层（网关可用性、HTTP 往返、错误透传、上层服务可选降级 / LLM 路径）。
 */
public class Wave46LlmGatewayTest {

    @Test
    public void availableReflectsConfigCombination() throws Exception {
        assertTrue(new LlmGatewayService(
                "http://127.0.0.1:1/v1/chat/completions", "sk-test", "test-model").available());
        assertFalse(new LlmGatewayService(
                false, "http://127.0.0.1:1/v1/chat/completions", "sk-test", "test-model", 1000).available());
        assertFalse(new LlmGatewayService(
                true, "http://127.0.0.1:1/v1/chat/completions", "", "test-model", 1000).available());
        assertFalse(new LlmGatewayService(
                true, "", "sk-test", "test-model", 1000).available());
    }

    @Test
    public void chatRejectedWhenGatewayNotConfigured() {
        LlmGatewayService gw = new LlmGatewayService(true, "", "", "", 1000);
        try {
            gw.chat("sys", "user");
            fail("expected IllegalStateException");
        } catch (IllegalStateException expected) {
            assertEquals("LLM 未启用或未配置", expected.getMessage());
        } catch (Exception unexpected) {
            fail("unexpected: " + unexpected);
        }
    }

    @Test
    public void chatRoundTripAgainstMockServer() throws Exception {
        final AtomicReference<String> auth = new AtomicReference<String>();
        final AtomicReference<String> body = new AtomicReference<String>();
        HttpServer server = startMock(200,
                "{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":\"LLM 诊断答案\"}}]}",
                auth, body);
        try {
            LlmGatewayService gw = new LlmGatewayService(
                    "http://127.0.0.1:" + server.getAddress().getPort() + "/v1/chat/completions",
                    "sk-mock", "test-model");
            assertEquals("LLM 诊断答案", gw.chat("系统提示", "用户问题"));
            assertEquals("Bearer sk-mock", auth.get());
            JSONObject sent = JSON.parseObject(body.get());
            assertEquals("test-model", sent.getString("model"));
            assertEquals(0.2, sent.getDoubleValue("temperature"), 0.0001);
            JSONArray messages = sent.getJSONArray("messages");
            assertEquals(2, messages.size());
            assertEquals("system", messages.getJSONObject(0).getString("role"));
            assertEquals("系统提示", messages.getJSONObject(0).getString("content"));
            assertEquals("user", messages.getJSONObject(1).getString("role"));
            assertEquals("用户问题", messages.getJSONObject(1).getString("content"));
        } finally {
            server.stop(0);
        }
    }

    @Test
    public void chatSurfacesHttpErrorWithStatus() throws Exception {
        HttpServer server = startMock(500, "{\"error\":\"mock internal error\"}", null, null);
        try {
            LlmGatewayService gw = new LlmGatewayService(
                    "http://127.0.0.1:" + server.getAddress().getPort() + "/v1/chat/completions",
                    "sk-mock", "test-model");
            gw.chat("sys", "user");
            fail("expected IllegalStateException");
        } catch (IllegalStateException expected) {
            assertTrue("message should contain status: " + expected.getMessage(),
                    expected.getMessage().contains("500"));
            assertTrue(expected.getMessage().contains("mock internal error"));
        } finally {
            server.stop(0);
        }
    }

    @Test
    public void chatDbaFallsBackToRuleWhenGatewayNotUsable() throws Exception {
        ChatDbaService svc = new ChatDbaService();
        set(svc, "llmGateway",
                new LlmGatewayService(false, "http://127.0.0.1:1/x", "sk", "m", 100));
        JSONObject out = svc.ask("今天天气如何");
        assertEquals("rule", out.getString("engine"));
        assertEquals("UNKNOWN", out.getString("intent"));
        assertTrue(out.getString("answer").contains("同步任务状态"));
    }

    @Test
    public void chatDbaUsesLlmAnswerWhenGatewaySucceeds() throws Exception {
        ChatDbaService svc = new ChatDbaService();
        set(svc, "llmGateway", fakeGateway("LLM 诊断：平台同步任务当前全部正常"));
        JSONObject out = svc.ask("平台整体运行情况怎么样");
        assertEquals("llm", out.getString("engine"));
        assertEquals("LLM", out.getString("intent"));
        assertEquals("LLM 诊断：平台同步任务当前全部正常", out.getString("answer"));
        assertTrue(out.getBooleanValue("answered"));
    }

    @Test
    public void text2SqlUsesLlmSqlWhenGatewaySucceeds() throws Exception {
        Text2SqlService svc = new Text2SqlService();
        set(svc, "llmGateway", fakeGateway("SELECT * FROM t_user WHERE status = 1"));
        JSONObject out = svc.generate("查询 t_user 表中状态为 1 的用户");
        assertEquals("llm", out.getString("engine"));
        assertEquals("SELECT * FROM t_user WHERE status = 1", out.getString("sql"));
        assertTrue(out.getJSONArray("notes").isEmpty());
        assertEquals(0.8, out.getDoubleValue("confidence"), 0.0001);
    }

    @Test
    public void text2SqlFallsBackToRuleWhenLlmFails() throws Exception {
        Text2SqlService svc = new Text2SqlService();
        set(svc, "llmGateway", failingGateway());
        JSONObject out = svc.generate("从 t_user 表中查询全部数据");
        assertEquals("rule", out.getString("engine"));
        assertTrue(out.getString("sql").startsWith("SELECT"));
        assertTrue(out.getString("sql").contains("t_user"));
        assertTrue(String.valueOf(out.getJSONArray("notes").getString(0)).contains("LLM 调用失败已降级"));
    }

    /* ---------------- 构造与桩 ---------------- */

    private static LlmGatewayService fakeGateway(final String reply) {
        return new LlmGatewayService("http://127.0.0.1:1/v1/chat/completions", "sk", "m") {
            @Override
            public boolean available() {
                return true;
            }

            @Override
            public String chat(String systemPrompt, String userPrompt) {
                return reply;
            }
        };
    }

    private static LlmGatewayService failingGateway() {
        return new LlmGatewayService("http://127.0.0.1:1/v1/chat/completions", "sk", "m") {
            @Override
            public boolean available() {
                return true;
            }

            @Override
            public String chat(String systemPrompt, String userPrompt) {
                throw new IllegalStateException("gateway down");
            }
        };
    }

    private static HttpServer startMock(final int status, final String responseBody,
            final AtomicReference<String> auth, final AtomicReference<String> body) throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            if (auth != null) {
                auth.set(exchange.getRequestHeaders().getFirst("Authorization"));
            }
            if (body != null) {
                body.set(readAll(exchange.getRequestBody()));
            }
            byte[] resp = responseBody.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, resp.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(resp);
            }
        });
        server.start();
        return server;
    }

    private static String readAll(InputStream in) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        byte[] chunk = new byte[1024];
        int n;
        while ((n = in.read(chunk)) != -1) {
            buf.write(chunk, 0, n);
        }
        return new String(buf.toByteArray(), StandardCharsets.UTF_8);
    }

    private static void set(Object target, String field, Object value) throws Exception {
        Field f = target.getClass().getDeclaredField(field);
        f.setAccessible(true);
        f.set(target, value);
    }
}
