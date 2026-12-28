package org.dbdatasync.biz.llm;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;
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
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Wave67：流式探针使用智能诊断场景模型（chatModel 优先、空回退主模型），并在返回中给出实际使用的 model；
 * 未启用时 model 为空且 ok=false。
 */
public class Wave67SceneProbeModelTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private HttpServer server;
    private String baseUrl;
    private final AtomicReference<String> lastStreamModel = new AtomicReference<String>();

    @Before
    public void setUp() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/stream", exchange -> {
            String body = readAll(exchange.getRequestBody());
            JSONObject req = JSON.parseObject(body);
            lastStreamModel.set(req == null ? null : req.getString("model"));
            exchange.getResponseHeaders().add("Content-Type", "text/event-stream;charset=UTF-8");
            exchange.sendResponseHeaders(200, 0);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write("data: {\"choices\":[{\"delta\":{\"content\":\"OK\"}}]}\n\ndata: [DONE]\n\n"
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
    public void probeUsesChatSceneModel() throws Exception {
        LlmConfigService cfg = newConfig();
        cfg.save(params("enabled", "true", "apiUrl", baseUrl + "/stream", "apiKey", "k",
                "model", "main-model", "chatModel", "chat-stream", "timeoutMillis", "3000"), true);
        LlmGatewayService gw = new LlmGatewayService(false, "", "", "", 15000);
        gw.setLlmConfigService(cfg);

        JSONObject out = gw.probeStream(3000);

        assertTrue(String.valueOf(out), out.getBooleanValue("ok"));
        assertEquals("chat-stream", out.getString("model"));
        assertEquals("chat-stream", lastStreamModel.get());
    }

    @Test
    public void probeFallsBackToMainModelWhenSceneEmpty() throws Exception {
        LlmConfigService cfg = newConfig();
        cfg.save(params("enabled", "true", "apiUrl", baseUrl + "/stream", "apiKey", "k",
                "model", "main-model", "timeoutMillis", "3000"), true);
        LlmGatewayService gw = new LlmGatewayService(false, "", "", "", 15000);
        gw.setLlmConfigService(cfg);

        JSONObject out = gw.probeStream(3000);

        assertTrue(String.valueOf(out), out.getBooleanValue("ok"));
        assertEquals("main-model", out.getString("model"));
        assertEquals("main-model", lastStreamModel.get());
    }

    @Test
    public void probeDisabledReportsEmptyModelAndError() {
        LlmGatewayService gw = new LlmGatewayService(false, "", "", "", 15000);
        JSONObject out = gw.probeStream();
        assertFalse(out.getBooleanValue("ok"));
        assertEquals("", out.getString("model"));
        assertTrue(out.getString("error"), out.getString("error").contains("未启用"));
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
