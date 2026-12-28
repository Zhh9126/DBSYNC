package org.dbdatasync.biz.llm;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import com.sun.net.httpserver.HttpServer;
import org.dbdatasync.biz.chatdba.ChatDbaService;
import org.dbdatasync.biz.text2sql.Text2SqlService;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Field;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * Wave73：LLM 用量按场景统计（ChatDbaService → chat、Text2SqlService → text2sql、probeStream → probe；
 * 场景标记通过 ThreadLocal setScene/clearScene 传递，CSV 导出含按场景节，reset 清空 byScene）。
 */
public class Wave73LlmUsageSceneTest {

    private HttpServer server;
    private String baseUrl;

    @Before
    public void setUp() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/chat", exchange -> {
            readAll(exchange.getRequestBody());
            byte[] b = "{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":\"OK\"}}]}"
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json; charset=utf-8");
            exchange.sendResponseHeaders(200, b.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(b);
            }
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

    private static void set(Object target, String name, Object value) throws Exception {
        Field f = target.getClass().getDeclaredField(name);
        f.setAccessible(true);
        f.set(target, value);
    }

    private static long[] sceneCounts(JSONObject st, String scene) {
        JSONArray arr = st.getJSONArray("byScene");
        long calls = 0;
        long ok = 0;
        long fail = 0;
        if (arr != null) {
            for (int i = 0; i < arr.size(); i++) {
                JSONObject o = arr.getJSONObject(i);
                if (o != null && scene.equals(o.getString("scene"))) {
                    calls = o.getLongValue("calls");
                    ok = o.getLongValue("success");
                    fail = o.getLongValue("failed");
                }
            }
        }
        return new long[]{calls, ok, fail};
    }

    @Test
    public void servicesRecordTheirUsageScenes() throws Exception {
        JSONObject before = LlmGatewayService.usageStats();
        long[] t0 = sceneCounts(before, "text2sql");
        long[] c0 = sceneCounts(before, "chat");
        long[] p0 = sceneCounts(before, "probe");

        LlmGatewayService gw = new LlmGatewayService(true, baseUrl + "/chat", "k", "wave73-main", 3000);
        ChatDbaService chat = new ChatDbaService();
        set(chat, "llmGateway", gw);
        JSONObject askOut = chat.ask("平台整体运行情况怎么样", null);
        assertEquals("llm", askOut.getString("engine"));

        Text2SqlService sql = new Text2SqlService();
        set(sql, "llmGateway", gw);
        JSONObject genOut = sql.generate("查询 t_user 表中状态为 1 的用户");
        assertEquals("llm", genOut.getString("engine"));

        LlmGatewayService gwStream = new LlmGatewayService(true, baseUrl + "/stream", "k", "wave73-main", 3000);
        JSONObject probe = gwStream.probeStream(3000);
        assertTrue(String.valueOf(probe), probe.getBooleanValue("ok"));

        JSONObject after = LlmGatewayService.usageStats();
        long[] t1 = sceneCounts(after, "text2sql");
        long[] c1 = sceneCounts(after, "chat");
        long[] p1 = sceneCounts(after, "probe");

        assertEquals(1L, t1[0] - t0[0]);
        assertEquals(1L, t1[1] - t0[1]);
        assertEquals(0L, t1[2] - t0[2]);
        assertEquals(1L, c1[0] - c0[0]);
        assertEquals(1L, c1[1] - c0[1]);
        assertEquals(1L, p1[0] - p0[0]);
        assertEquals(1L, p1[1] - p0[1]);

        String csv = LlmGatewayService.usageExportCsv();
        assertNotNull(csv);
        assertTrue(csv, csv.contains("按场景,text2sql,"));
        assertTrue(csv, csv.contains("按场景,probe,"));
        assertTrue(csv, csv.contains("按场景,chat,"));
    }

    @Test
    public void resetClearsByScene() throws Exception {
        LlmGatewayService gw = new LlmGatewayService(true, baseUrl + "/chat", "k", "wave73-reset", 3000);
        gw.chat("s", "u");
        assertTrue(LlmGatewayService.usageStats().getJSONArray("byScene").size() > 0);

        LlmGatewayService.resetUsageStats();

        JSONObject after = LlmGatewayService.usageStats();
        assertEquals(0, after.getJSONArray("byScene").size());
        assertEquals(0L, after.getLongValue("totalCalls"));
        // 线程场景标记清理：reset 后直接 chat 应重新为 chat 场景（无残留 text2sql 等）
        gw.chat("s", "u");
        long[] c = sceneCounts(LlmGatewayService.usageStats(), "chat");
        assertEquals(1L, c[0]);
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
