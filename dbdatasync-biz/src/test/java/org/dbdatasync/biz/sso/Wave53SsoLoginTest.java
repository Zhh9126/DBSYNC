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
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Wave53-A：OIDC 单点登录登录闭环服务（授权地址构造与编码、token 换票表单与 Bearer 用户信息、
 * 用户名回退顺序 preferred_username → name → email → sub、HTTP 失败/缺 token/缺用户名错误、
 * 未启用或配置不完整判定、配置的 redirectUri 读取）。
 */
public class Wave53SsoLoginTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private HttpServer server;
    private String baseUrl;
    private final AtomicReference<String> lastTokenBody = new AtomicReference<String>();
    private final AtomicReference<String> lastUserInfoAuth = new AtomicReference<String>();

    @Before
    public void setUp() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/auth", exchange -> {
            exchange.getResponseHeaders().add("Location", "http://127.0.0.1/cb");
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
        });
        server.createContext("/token", exchange -> {
            String body = readAll(exchange.getRequestBody());
            lastTokenBody.set(body);
            if (!body.contains("grant_type=authorization_code")
                    || !body.contains("client_secret=cs3cret")) {
                send(exchange, 401, "{\"error\":\"invalid_client\"}");
            } else if (body.contains("code=bad-code")) {
                send(exchange, 400, "{\"error\":\"invalid_grant\"}");
            } else if (body.contains("code=notoken")) {
                send(exchange, 200, "not-a-json");
            } else if (body.contains("code=token500")) {
                send(exchange, 500, "{\"error\":\"boom\"}");
            } else {
                send(exchange, 200, "{\"access_token\":\"tok-abc\",\"token_type\":\"bearer\"}");
            }
        });
        server.createContext("/ui", exchange -> {
            lastUserInfoAuth.set(exchange.getRequestHeaders().getFirst("Authorization"));
            if (!"Bearer tok-abc".equals(lastUserInfoAuth.get())) {
                send(exchange, 401, "{\"error\":\"unauthorized\"}");
                return;
            }
            send(exchange, 200,
                    "{\"sub\":\"sub-1\",\"preferred_username\":\"admin\",\"name\":\"管理员\",\"email\":\"admin@example.com\"}");
        });
        server.createContext("/ui-name", exchange ->
                send(exchange, 200, "{\"sub\":\"sub-2\",\"name\":\"ops-user\"}"));
        server.createContext("/ui-sub", exchange ->
                send(exchange, 200, "{\"sub\":\"sub-9\"}"));
        server.createContext("/ui-bad", exchange ->
                send(exchange, 200, "{\"foo\":\"bar\"}"));
        server.createContext("/ui-401", exchange ->
                send(exchange, 401, "{\"error\":\"unauthorized\"}"));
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

    private Map<String, String> oidcParams(String userInfoPath) {
        return oidcParams(userInfoPath, "cid", "openid profile");
    }

    private Map<String, String> oidcParams(String userInfoPath, String clientId, String scope) {
        Map<String, String> p = params(
                "enabled", "true",
                "provider", "OIDC",
                "authorizeUrl", baseUrl + "/auth",
                "tokenUrl", baseUrl + "/token",
                "clientId", clientId,
                "clientSecret", "cs3cret",
                "redirectUri", "http://127.0.0.1:18686/sso/callback",
                "scope", scope);
        if (userInfoPath != null) {
            p.put("userInfoUrl", baseUrl + userInfoPath);
        }
        return p;
    }

    @Test
    public void disabledWhenNoConfigOrMissingField() throws Exception {
        SsoConfigService cfg = newConfig();
        SsoLoginService login = new SsoLoginService(cfg);
        assertFalse(login.enabled());
        assertEquals("OIDC", login.provider());
        assertEquals("", login.configuredRedirectUri());
        try {
            login.buildAuthorizeUrl("st", "http://cb");
            fail("disabled should throw");
        } catch (IllegalStateException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("未启用"));
        }

        cfg.save(oidcParams(null), true);
        assertFalse("userInfoUrl missing should not enable login", login.enabled());

        cfg.save(oidcParams("/ui"), true);
        assertTrue(login.enabled());
        assertEquals("http://127.0.0.1:18686/sso/callback", login.configuredRedirectUri());
    }

    @Test
    public void authorizeUrlAppendsEncodedParams() throws Exception {
        SsoConfigService cfg = newConfig();
        Map<String, String> p = oidcParams("/ui", "cid x", "openid profile");
        p.put("authorizeUrl", baseUrl + "/auth?tenant=abc");
        cfg.save(p, true);
        SsoLoginService login = new SsoLoginService(cfg);

        String url = login.buildAuthorizeUrl("st-1&2", "http://127.0.0.1:18686/sso/callback");

        assertTrue(url, url.startsWith(baseUrl + "/auth?tenant=abc&response_type=code"));
        assertTrue(url, url.contains("client_id=cid+x"));
        assertTrue(url, url.contains("scope=openid+profile"));
        assertTrue(url, url.contains("redirect_uri=http%3A%2F%2F127.0.0.1%3A18686%2Fsso%2Fcallback"));
        assertTrue(url, url.contains("state=st-1%262"));

        // authorizeUrl 无 query 时用 ? 起头
        cfg.save(oidcParams("/ui"), true);
        String plain = new SsoLoginService(cfg).buildAuthorizeUrl("s", "");
        assertTrue(plain, plain.startsWith(baseUrl + "/auth?response_type=code"));
        assertFalse(plain, plain.contains("redirect_uri="));
    }

    @Test
    public void exchangeSuccessParsesUserAndSendsBearer() throws Exception {
        SsoConfigService cfg = newConfig();
        cfg.save(oidcParams("/ui"), true);
        SsoLoginService login = new SsoLoginService(cfg);

        String username = login.exchangeCodeForUser("mock-code", "http://127.0.0.1:18686/sso/callback");

        assertEquals("admin", username);
        String body = lastTokenBody.get();
        assertTrue(body, body.contains("grant_type=authorization_code"));
        assertTrue(body, body.contains("code=mock-code"));
        assertTrue(body, body.contains("client_id=cid"));
        assertTrue(body, body.contains("client_secret=cs3cret"));
        assertTrue(body, body.contains("redirect_uri=" + URLEncoder.encode(
                "http://127.0.0.1:18686/sso/callback", "UTF-8")));
        assertEquals("Bearer tok-abc", lastUserInfoAuth.get());
    }

    @Test
    public void usernameFallbackOrder() throws Exception {
        SsoConfigService cfg = newConfig();
        cfg.save(oidcParams("/ui-name"), true);
        SsoLoginService login = new SsoLoginService(cfg);
        assertEquals("ops-user", login.exchangeCodeForUser("mock-code", "http://cb"));

        cfg.save(oidcParams("/ui-sub"), true);
        assertEquals("sub-9", new SsoLoginService(cfg).exchangeCodeForUser("mock-code", "http://cb"));
    }

    @Test
    public void tokenHttpErrorRejected() throws Exception {
        SsoConfigService cfg = newConfig();
        cfg.save(oidcParams("/ui"), true);
        SsoLoginService login = new SsoLoginService(cfg);
        try {
            login.exchangeCodeForUser("bad-code", "http://cb");
            fail("400 should throw");
        } catch (IllegalStateException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("令牌端点调用失败 HTTP 400"));
        }
        try {
            login.exchangeCodeForUser("token500", "http://cb");
            fail("500 should throw");
        } catch (IllegalStateException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("HTTP 500"));
        }
    }

    @Test
    public void missingAccessTokenRejected() throws Exception {
        SsoConfigService cfg = newConfig();
        cfg.save(oidcParams("/ui"), true);
        try {
            new SsoLoginService(cfg).exchangeCodeForUser("notoken", "http://cb");
            fail("missing access_token should throw");
        } catch (IllegalStateException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("access_token"));
        }
    }

    @Test
    public void userInfoHttpErrorRejected() throws Exception {
        SsoConfigService cfg = newConfig();
        cfg.save(oidcParams("/ui-401"), true);
        try {
            new SsoLoginService(cfg).exchangeCodeForUser("mock-code", "http://cb");
            fail("401 userinfo should throw");
        } catch (IllegalStateException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("用户信息端点调用失败 HTTP 401"));
        }
    }

    @Test
    public void missingUsernameRejected() throws Exception {
        SsoConfigService cfg = newConfig();
        cfg.save(oidcParams("/ui-bad"), true);
        try {
            new SsoLoginService(cfg).exchangeCodeForUser("mock-code", "http://cb");
            fail("missing username should throw");
        } catch (IllegalStateException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("缺少用户名"));
        }
    }

    @Test
    public void blankCodeRejected() throws Exception {
        SsoConfigService cfg = newConfig();
        cfg.save(oidcParams("/ui"), true);
        SsoLoginService login = new SsoLoginService(cfg);
        try {
            login.exchangeCodeForUser("   ", "http://cb");
            fail("blank code should throw");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("授权码"));
        }
    }

    @Test
    public void ldapProviderNotEnabledForOidcLogin() throws Exception {
        SsoConfigService cfg = newConfig();
        cfg.save(params("enabled", "true", "provider", "LDAP",
                "ldapUrl", "ldap://127.0.0.1:389", "ldapBaseDn", "dc=example,dc=com"), true);
        SsoLoginService login = new SsoLoginService(cfg);
        assertFalse(login.enabled());
        assertEquals("LDAP", login.provider());
        JSONObject raw = cfg.get();
        assertEquals("LDAP", raw.getString("provider"));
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
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json; charset=utf-8");
        if (status == 204 || bytes.length == 0) {
            exchange.sendResponseHeaders(status, -1);
            exchange.close();
            return;
        }
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(bytes);
        }
    }
}
