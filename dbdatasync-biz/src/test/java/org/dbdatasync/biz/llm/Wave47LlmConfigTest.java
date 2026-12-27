package org.dbdatasync.biz.llm;

import com.alibaba.fastjson2.JSONObject;
import com.sun.net.httpserver.HttpServer;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Wave47-B：LLM 动态配置（save/get 脱敏、动态优先静态融合、只读角色拦截、损坏容错、边界校验）。
 */
public class Wave47LlmConfigTest {

    private static String tmp() throws Exception {
        return Files.createTempDirectory("wave47-llm").resolve("llm-config.json").toString();
    }

    private static Map<String, String> params(boolean enabled, String apiUrl, String apiKey,
            String model, String timeout) {
        Map<String, String> p = new HashMap<String, String>();
        p.put("enabled", String.valueOf(enabled));
        if (apiUrl != null) { p.put("apiUrl", apiUrl); }
        if (apiKey != null) { p.put("apiKey", apiKey); }
        if (model != null) { p.put("model", model); }
        if (timeout != null) { p.put("timeoutMillis", timeout); }
        return p;
    }

    @Test
    public void saveAndGetMaskApiKey() throws Exception {
        LlmConfigService svc = new LlmConfigService(tmp());
        JSONObject saved = svc.save(params(true,
                "http://127.0.0.1:1/v1/chat/completions", "sk-abcdefgh1234wxyz", "test-model", "8000"), true);
        assertEquals("sk-a****wxyz", saved.getString("apiKey"));
        JSONObject loaded = svc.get();
        assertEquals("sk-a****wxyz", loaded.getString("apiKey"));
        assertEquals("http://127.0.0.1:1/v1/chat/completions", loaded.getString("apiUrl"));
        assertEquals("test-model", loaded.getString("model"));
        assertEquals(8000, loaded.getIntValue("timeoutMillis"));
        assertTrue(loaded.getBooleanValue("enabled"));
        assertFalse(loaded.getString("updatedAt").isEmpty());
    }

    @Test
    public void mergedDynamicOverridesStaticConfig() throws Exception {
        final AtomicReference<String> auth = new AtomicReference<String>();
        HttpServer server = startMock(200,
                "{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":\"pong\"}}]}", auth);
        try {
            LlmConfigService cfg = new LlmConfigService(tmp());
            String dynUrl = "http://127.0.0.1:" + server.getAddress().getPort() + "/v1/chat/completions";
            cfg.save(params(true, dynUrl, "sk-dynamic", "dyn-model", "5000"), true);
            JSONObject merged = cfg.merged();
            assertEquals("sk-dynamic", merged.getString("apiKey"));
            assertEquals(dynUrl, merged.getString("apiUrl"));
            assertEquals(5000, merged.getIntValue("timeoutMillis"));
            // 静态三项齐备但指向不可达地址：chat 成功且凭证为动态值，证明动态优先
            LlmGatewayService gw = new LlmGatewayService(true,
                    "http://127.0.0.1:1/v1/chat/completions", "sk-static", "static-model", 3000);
            gw.setLlmConfigService(cfg);
            assertTrue(gw.available());
            assertEquals("pong", gw.chat("你是连通性测试", "ping"));
            assertEquals("Bearer sk-dynamic", auth.get());
        } finally {
            server.stop(0);
        }
    }

    @Test
    public void mergedDisabledOverridesStaticEnabled() throws Exception {
        LlmConfigService cfg = new LlmConfigService(tmp());
        cfg.save(params(false, "http://127.0.0.1:1/v1/chat/completions", "sk-dynamic", "dyn-model", "5000"), true);
        LlmGatewayService gw = new LlmGatewayService(true,
                "http://127.0.0.1:1/v1/chat/completions", "sk-static", "static-model", 3000);
        gw.setLlmConfigService(cfg);
        assertFalse(gw.available());
        try {
            gw.chat("sys", "user");
            fail("动态禁用应阻断调用");
        } catch (IllegalStateException expected) {
            assertEquals("LLM 未启用或未配置", expected.getMessage());
        }
    }

    @Test
    public void saveRejectsReadOnlyRole() throws Exception {
        LlmConfigService svc = new LlmConfigService(tmp());
        try {
            svc.save(params(true, "http://127.0.0.1:1/v1/chat/completions", "sk-x", "m", "5000"), false);
            fail("只读角色应抛 SecurityException");
        } catch (SecurityException expected) {
            assertTrue(expected.getMessage().contains("只读角色"));
        }
        JSONObject after = svc.get();
        assertFalse(after.getBooleanValue("enabled"));
        assertEquals("", after.getString("apiUrl"));
        assertEquals("", after.getString("apiKey"));
        assertEquals(15000, after.getIntValue("timeoutMillis"));
    }

    @Test
    public void corruptedFileResetsToDefaults() throws Exception {
        String path = tmp();
        LlmConfigService svc = new LlmConfigService(path);
        svc.save(params(true, "http://127.0.0.1:1/v1/chat/completions", "sk-1234567890abcd", "m", "9000"), true);
        try (OutputStream os = new java.io.FileOutputStream(path)) {
            os.write("{not-a-valid-json".getBytes(StandardCharsets.UTF_8));
        }
        JSONObject cfg = svc.get();
        assertFalse(cfg.getBooleanValue("enabled"));
        assertEquals("", cfg.getString("apiUrl"));
        assertEquals("", cfg.getString("apiKey"));
        assertEquals("", cfg.getString("model"));
        assertEquals(15000, cfg.getIntValue("timeoutMillis"));
        // 损坏后 merged 视为无动态配置：静态兜底恢复 available
        LlmGatewayService gw = new LlmGatewayService(true,
                "http://127.0.0.1:1/v1/chat/completions", "sk-static", "static-model", 3000);
        gw.setLlmConfigService(svc);
        assertTrue(gw.available());
    }

    @Test
    public void timeoutBoundsValidated() throws Exception {
        LlmConfigService svc = new LlmConfigService(tmp());
        assertRejected(svc, "2999");
        assertRejected(svc, "60001");
        assertRejected(svc, "abc");
        assertRejected(svc, "-5000");
        assertEquals(3000, svc.save(params(true, "http://x", "sk", "m", "3000"), true).getIntValue("timeoutMillis"));
        assertEquals(60000, svc.save(params(true, "http://x", "sk", "m", "60000"), true).getIntValue("timeoutMillis"));
        assertEquals(15000, svc.save(params(true, "http://x", "sk", "m", null), true).getIntValue("timeoutMillis"));
        // 长度边界
        try {
            svc.save(params(true, "http://x", "sk", repeat('m', 101), "5000"), true);
            fail("模型名超 100 字符应拒绝");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().contains("模型名称"));
        }
    }

    private static void assertRejected(LlmConfigService svc, String timeout) {
        try {
            svc.save(params(true, "http://x", "sk", "m", timeout), true);
            fail("timeout=" + timeout + " 应拒绝");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().contains("3000-60000"));
        }
    }

    private static String repeat(char c, int len) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < len; i++) {
            sb.append(c);
        }
        return sb.toString();
    }

    private static HttpServer startMock(final int status, final String responseBody,
            final AtomicReference<String> auth) throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            if (auth != null) {
                auth.set(exchange.getRequestHeaders().getFirst("Authorization"));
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
}
