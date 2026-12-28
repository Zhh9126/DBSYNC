package org.dbdatasync.biz.llm;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Wave66：LLM 多模型场景路由（chatModel/text2SqlModel 配置保存与回显、超长校验、
 * gateway 场景模型生效值与空值回退主模型、chat 与 chatStream 使用场景模型覆盖）。
 */
public class Wave66LlmSceneModelTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private HttpServer server;
    private String baseUrl;
    private final AtomicReference<String> lastModel = new AtomicReference<String>();
    private final AtomicReference<String> lastStreamModel = new AtomicReference<String>();
    private final AtomicReference<String> lastStreamFlag = new AtomicReference<String>();

    @Before
    public void setUp() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/chat", exchange -> {
            String body = readAll(exchange.getRequestBody());
            JSONObject req = JSON.parseObject(body);
            lastModel.set(req == null ? null : req.getString("model"));
            sendJson(exchange, 200, "{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":\"OK\"}}]}");
        });
        server.createContext("/stream", exchange -> {
            String body = readAll(exchange.getRequestBody());
            JSONObject req = JSON.parseObject(body);
            lastStreamModel.set(req == null ? null : req.getString("model"));
            lastStreamFlag.set(req == null ? null : String.valueOf(req.getBooleanValue("stream")));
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

    private LlmConfigService newConfig() throws Exception {
        File dir = tmp.newFolder();
        return new LlmConfigService(new File(dir, "llm-config.json").getAbsolutePath());
    }

    private static Map<String, String> params(String... kv) {
        Map<String, String> m = new HashMap<String, String>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            m.put(kv[i], kv[i + 1]);
        }
        return m;
    }

    @Test
    public void configSavesAndReturnsSceneModels() throws Exception {
        LlmConfigService cfg = newConfig();
        cfg.save(params(
                "enabled", "true", "apiUrl", baseUrl + "/chat", "apiKey", "k",
                "model", "main-model", "chatModel", "chat-x", "text2SqlModel", "sql-y",
                "timeoutMillis", "3000"), true);
        JSONObject got = cfg.get();
        assertEquals("chat-x", got.getString("chatModel"));
        assertEquals("sql-y", got.getString("text2SqlModel"));
        JSONObject merged = cfg.merged();
        assertEquals("chat-x", merged.getString("chatModel"));
        assertEquals("sql-y", merged.getString("text2SqlModel"));

        cfg.save(params("enabled", "true", "apiUrl", baseUrl + "/chat", "apiKey", "k",
                "model", "main-model", "timeoutMillis", "3000"), true);
        JSONObject cleared = cfg.get();
        assertEquals("", cleared.getString("chatModel"));
        assertEquals("", cleared.getString("text2SqlModel"));

        StringBuilder longName = new StringBuilder();
        for (int i = 0; i < 101; i++) {
            longName.append('m');
        }
        try {
            cfg.save(params("model", "main-model", "chatModel", longName.toString()), true);
            fail("over-length chatModel should throw");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("智能诊断模型"));
        }
        try {
            cfg.save(params("model", "main-model", "text2SqlModel", longName.toString()), true);
            fail("over-length text2SqlModel should throw");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("语句生成模型"));
        }
    }

    @Test
    public void gatewayRoutesSceneModelsAndFallsBackToMain() throws Exception {
        LlmConfigService cfg = newConfig();
        cfg.save(params("enabled", "true", "apiUrl", baseUrl + "/chat", "apiKey", "k",
                "model", "main-model", "chatModel", "chat-x", "text2SqlModel", "sql-y",
                "timeoutMillis", "3000"), true);
        LlmGatewayService gw = new LlmGatewayService(false, "", "", "", 15000);
        gw.setLlmConfigService(cfg);

        assertEquals("chat-x", gw.chatModel());
        assertEquals("sql-y", gw.text2SqlModel());

        gw.chat("s", "u");
        assertEquals("main-model", lastModel.get());
        gw.chat("s", "u", gw.chatModel());
        assertEquals("chat-x", lastModel.get());
        gw.chat("s", "u", gw.text2SqlModel());
        assertEquals("sql-y", lastModel.get());

        // 场景模型留空回退主模型
        cfg.save(params("enabled", "true", "apiUrl", baseUrl + "/chat", "apiKey", "k",
                "model", "main-model", "timeoutMillis", "3000"), true);
        assertEquals("main-model", gw.chatModel());
        assertEquals("main-model", gw.text2SqlModel());
    }

    @Test
    public void streamUsesSceneModelOverrideAndDefaultMain() throws Exception {
        LlmConfigService cfg = newConfig();
        cfg.save(params("enabled", "true", "apiUrl", baseUrl + "/stream", "apiKey", "k",
                "model", "main-model", "chatModel", "chat-stream", "timeoutMillis", "3000"), true);
        LlmGatewayService gw = new LlmGatewayService(false, "", "", "", 15000);
        gw.setLlmConfigService(cfg);

        final List<String> deltas = new ArrayList<String>();
        gw.chatStream("s", "u", deltas::add, 3000L, gw.chatModel());
        assertEquals(1, deltas.size());
        assertEquals("A", deltas.get(0));
        assertEquals("chat-stream", lastStreamModel.get());
        assertEquals("true", lastStreamFlag.get());

        deltas.clear();
        gw.chatStream("s", "u", deltas::add);
        assertEquals("main-model", lastStreamModel.get());
        assertEquals(1, deltas.size());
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

    private static void sendJson(HttpExchange exchange, int status, String body) throws IOException {
        byte[] b = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json; charset=utf-8");
        exchange.sendResponseHeaders(status, b.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(b);
        }
    }
}
