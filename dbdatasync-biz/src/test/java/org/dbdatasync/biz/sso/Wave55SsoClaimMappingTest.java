package org.dbdatasync.biz.sso;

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
import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Wave55-B：SSO 账号映射规则配置（usernameClaim 取值校验与持久化、stripDomain 开关、
 * pickUsername 默认回退/指定字段/缺失回退/去域后缀、换票端到端使用映射规则）。
 */
public class Wave55SsoClaimMappingTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private HttpServer server;
    private String baseUrl;

    @Before
    public void setUp() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/token", exchange -> send(exchange, 200, "{\"access_token\":\"tok-1\"}"));
        server.createContext("/ui", exchange -> send(exchange, 200,
                "{\"sub\":\"sub-42\",\"preferred_username\":\"admin\",\"name\":\"管理员\",\"email\":\"ops@corp.com\"}"));
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @After
    public void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    private SsoConfigService newConfig() throws Exception {
        File dir = tmp.newFolder();
        return new SsoConfigService(new File(dir, "sso-config.json").getAbsolutePath());
    }

    private static Map<String, String> params(String... kv) {
        Map<String, String> m = new HashMap<String, String>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            m.put(kv[i], kv[i + 1]);
        }
        return m;
    }

    private Map<String, String> oidcParams(String... extra) {
        Map<String, String> p = params(
                "enabled", "true", "provider", "OIDC",
                "authorizeUrl", baseUrl + "/auth",
                "tokenUrl", baseUrl + "/token",
                "userInfoUrl", baseUrl + "/ui",
                "clientId", "cid",
                "clientSecret", "cs");
        for (int i = 0; i + 1 < extra.length; i += 2) {
            p.put(extra[i], extra[i + 1]);
        }
        return p;
    }

    @Test
    public void defaultsWhenFileMissing() throws Exception {
        JSONObject cfg = newConfig().get();
        assertEquals("", cfg.getString("usernameClaim"));
        assertFalse(cfg.getBooleanValue("stripDomain"));
    }

    @Test
    public void saveAndReloadMappingRules() throws Exception {
        SsoConfigService cfg = newConfig();
        JSONObject saved = cfg.save(oidcParams("usernameClaim", "EMAIL", "stripDomain", "true"), true);
        assertEquals("email", saved.getString("usernameClaim"));
        assertTrue(saved.getBooleanValue("stripDomain"));
        JSONObject reloaded = cfg.get();
        assertEquals("email", reloaded.getString("usernameClaim"));
        assertTrue(reloaded.getBooleanValue("stripDomain"));

        // 不传两个映射字段即清空回默认
        JSONObject cleared = cfg.save(oidcParams(), true);
        assertEquals("", cleared.getString("usernameClaim"));
        assertFalse(cleared.getBooleanValue("stripDomain"));
    }

    @Test
    public void invalidClaimOrStripDomainRejected() throws Exception {
        SsoConfigService cfg = newConfig();
        try {
            cfg.save(oidcParams("usernameClaim", "foo"), true);
            fail("unsupported claim should throw");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("usernameClaim"));
        }
        try {
            cfg.save(oidcParams("stripDomain", "maybe"), true);
            fail("bad stripDomain should throw");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("stripDomain"));
        }
    }

    @Test
    public void pickUsernameFallbackAndClaimAndStripDomain() {
        JSONObject user = new JSONObject();
        user.put("sub", "sub-42");
        user.put("preferred_username", "admin");
        user.put("name", "管理员");
        user.put("email", "ops@corp.com");

        assertEquals("admin", SsoLoginService.pickUsername(user, "", false));
        assertEquals("ops@corp.com", SsoLoginService.pickUsername(user, "email", false));
        assertEquals("ops", SsoLoginService.pickUsername(user, "email", true));
        assertEquals("sub-42", SsoLoginService.pickUsername(user, "sub", false));

        // 指定字段缺失时回退默认顺序
        JSONObject withoutName = new JSONObject();
        withoutName.put("sub", "sub-9");
        withoutName.put("email", "x@y.com");
        assertEquals("x@y.com", SsoLoginService.pickUsername(withoutName, "name", false));
        // stripDomain 对不含 @ 的值不变；@ 在首位不剥离
        assertEquals("admin", SsoLoginService.pickUsername(user, "preferred_username", true));
        JSONObject weird = new JSONObject();
        weird.put("sub", "@weird");
        assertEquals("@weird", SsoLoginService.pickUsername(weird, "sub", true));
        // null 用户返回 null
        assertEquals(null, SsoLoginService.pickUsername(null, "email", true));
    }

    @Test
    public void exchangeUsesConfiguredMappingRules() throws Exception {
        SsoConfigService cfg = newConfig();

        cfg.save(oidcParams("usernameClaim", "email", "stripDomain", "true"), true);
        assertEquals("ops", new SsoLoginService(cfg).exchangeCodeForUser("mock-code", "http://cb"));

        cfg.save(oidcParams("usernameClaim", "sub"), true);
        assertEquals("sub-42", new SsoLoginService(cfg).exchangeCodeForUser("mock-code", "http://cb"));

        cfg.save(oidcParams(), true);
        assertEquals("admin", new SsoLoginService(cfg).exchangeCodeForUser("mock-code", "http://cb"));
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

    private static void send(HttpExchange exchange, int status, String body) throws IOException {
        // 消费请求体，避免客户端写入阻塞
        readAll(exchange.getRequestBody());
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json; charset=utf-8");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(bytes);
        }
    }
}
