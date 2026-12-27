package org.dbdatasync.biz.sso;

import com.alibaba.fastjson2.JSONObject;
import com.sun.net.httpserver.HttpServer;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Wave52-B：单点登录配置中心（SsoConfigService：默认值/保存读取/密钥脱敏与清空/
 * provider 与必填校验/URL 协议校验/只读拒绝/损坏容错/OIDC 端点探测/LDAP 探测失败路径）。
 */
public class Wave52SsoConfigTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private HttpServer server;
    private String baseUrl;

    @Before
    public void setUp() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/auth", exchange -> {
            exchange.getResponseHeaders().add("Location", "http://127.0.0.1/cb");
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
        });
        server.createContext("/ok", exchange -> {
            byte[] b = "ok".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, b.length);
            OutputStream os = exchange.getResponseBody();
            os.write(b);
            os.close();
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

    private SsoConfigService newService() throws Exception {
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

    @Test
    public void defaultsWhenFileMissing() throws Exception {
        JSONObject cfg = newService().get();
        assertFalse(cfg.getBooleanValue("enabled"));
        assertEquals("OIDC", cfg.getString("provider"));
        assertEquals("", cfg.getString("authorizeUrl"));
        assertEquals("", cfg.getString("clientSecret"));
        assertEquals("", cfg.getString("ldapBindPassword"));
        assertEquals("openid profile email", cfg.getString("scope"));
        assertEquals("(uid={0})", cfg.getString("ldapUserFilter"));
    }

    @Test
    public void saveOidcReloadAndMaskSecrets() throws Exception {
        SsoConfigService svc = newService();
        JSONObject saved = svc.save(params(
                "enabled", "true", "provider", "oidc",
                "authorizeUrl", baseUrl + "/auth",
                "tokenUrl", baseUrl + "/ok",
                "clientId", "dbsync-client",
                "clientSecret", "secret-123456",
                "scope", "openid"), true);
        assertTrue(saved.getBooleanValue("enabled"));
        assertEquals("OIDC", saved.getString("provider"));
        assertEquals("secr****3456", saved.getString("clientSecret"));
        assertEquals("dbsync-client", saved.getString("clientId"));
        assertNotNull(saved.getString("updatedAt"));

        JSONObject reloaded = svc.get();
        assertEquals("secr****3456", reloaded.getString("clientSecret"));
        assertEquals(baseUrl + "/auth", reloaded.getString("authorizeUrl"));
        assertEquals("openid", reloaded.getString("scope"));

        JSONObject cleared = svc.save(params(
                "enabled", "true", "provider", "OIDC",
                "authorizeUrl", baseUrl + "/auth",
                "tokenUrl", baseUrl + "/ok",
                "clientId", "dbsync-client",
                "clientSecret", ""), true);
        assertEquals("", cleared.getString("clientSecret"));
    }

    @Test
    public void invalidProviderRejected() throws Exception {
        try {
            newService().save(params("provider", "SAML"), true);
            fail("unknown provider should throw");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("OIDC 或 LDAP"));
        }
    }

    @Test
    public void oidcEnabledRequiresFields() throws Exception {
        SsoConfigService svc = newService();
        try {
            svc.save(params("enabled", "true", "provider", "OIDC"), true);
            fail("missing authorizeUrl should throw");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("authorizeUrl"));
        }
        try {
            svc.save(params("enabled", "true", "provider", "OIDC", "authorizeUrl", baseUrl + "/auth"), true);
            fail("missing tokenUrl should throw");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("tokenUrl"));
        }
        try {
            svc.save(params("enabled", "true", "provider", "OIDC",
                    "authorizeUrl", baseUrl + "/auth", "tokenUrl", baseUrl + "/ok"), true);
            fail("missing clientId should throw");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("clientId"));
        }
    }

    @Test
    public void urlSchemesValidated() throws Exception {
        SsoConfigService svc = newService();
        try {
            svc.save(params("authorizeUrl", "ftp://idp/auth"), true);
            fail("bad authorizeUrl scheme should throw");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("http://"));
        }
        try {
            svc.save(params("provider", "LDAP", "ldapUrl", "http://ldap:389"), true);
            fail("bad ldapUrl scheme should throw");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("ldap://"));
        }
    }

    @Test
    public void ldapEnabledRequiresFields() throws Exception {
        SsoConfigService svc = newService();
        try {
            svc.save(params("enabled", "true", "provider", "LDAP"), true);
            fail("missing ldapUrl should throw");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("ldapUrl"));
        }
        try {
            svc.save(params("enabled", "true", "provider", "LDAP", "ldapUrl", "ldap://127.0.0.1:389"), true);
            fail("missing ldapBaseDn should throw");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("ldapBaseDn"));
        }
        JSONObject saved = svc.save(params("enabled", "true", "provider", "LDAP",
                "ldapUrl", "ldap://127.0.0.1:389", "ldapBaseDn", "dc=example,dc=com",
                "ldapBindDn", "cn=admin,dc=example,dc=com", "ldapBindPassword", "pass-abcdef"), true);
        assertEquals("LDAP", saved.getString("provider"));
        assertEquals("pass****cdef", saved.getString("ldapBindPassword"));
    }

    @Test
    public void readonlyRejected() throws Exception {
        SsoConfigService svc = newService();
        try {
            svc.save(params("enabled", "true", "provider", "OIDC"), false);
            fail("viewer should not save sso config");
        } catch (SecurityException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("只读"));
        }
        assertFalse(svc.get().getBooleanValue("enabled"));
    }

    @Test
    public void corruptFileFallsBackToDefaults() throws Exception {
        File dir = tmp.newFolder();
        File file = new File(dir, "sso-config.json");
        Files.write(file.toPath(), "{not-json".getBytes(StandardCharsets.UTF_8));
        JSONObject cfg = new SsoConfigService(file.getAbsolutePath()).get();
        assertFalse(cfg.getBooleanValue("enabled"));
        assertEquals("OIDC", cfg.getString("provider"));
    }

    @Test
    public void oidcProbeOk() throws Exception {
        SsoConfigService svc = newService();
        svc.save(params("enabled", "true", "provider", "OIDC",
                "authorizeUrl", baseUrl + "/auth", "tokenUrl", baseUrl + "/ok", "clientId", "c1"), true);
        JSONObject out = svc.test();
        assertTrue(String.valueOf(out), out.getBooleanValue("ok"));
        assertEquals(302, out.getIntValue("httpStatus"));
        assertEquals("OIDC", out.getString("provider"));
        assertTrue(out.getLongValue("latencyMillis") >= 0);
        assertEquals("", out.getString("error"));
    }

    @Test
    public void oidcProbeFailureWhenUnreachable() throws Exception {
        SsoConfigService svc = newService();
        svc.save(params("enabled", "false", "provider", "OIDC",
                "authorizeUrl", "http://127.0.0.1:1/auth", "tokenUrl", baseUrl + "/ok", "clientId", "c1"), true);
        JSONObject out = svc.test();
        assertFalse(out.getBooleanValue("ok"));
        assertFalse(out.getString("error").isEmpty());
    }

    @Test
    public void ldapProbeWithoutUrlOrUnreachable() throws Exception {
        SsoConfigService svc = newService();
        svc.save(params("enabled", "false", "provider", "LDAP"), true);
        JSONObject out = svc.test();
        assertFalse(out.getBooleanValue("ok"));
        assertEquals("LDAP", out.getString("provider"));
        assertTrue(out.getString("error"), out.getString("error").contains("未配置 LDAP"));

        svc.save(params("enabled", "false", "provider", "LDAP", "ldapUrl", "ldap://127.0.0.1:1"), true);
        JSONObject out2 = svc.test();
        assertFalse(out2.getBooleanValue("ok"));
        assertFalse(out2.getString("error").isEmpty());
    }
}
