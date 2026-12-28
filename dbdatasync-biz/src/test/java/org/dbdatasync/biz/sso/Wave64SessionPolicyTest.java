package org.dbdatasync.biz.sso;

import com.alibaba.fastjson2.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Wave64-B：会话与安全策略只读摘要（默认值、会话超时格式解析（裸秒/ms/s/m/h/d/非法回退）、
 * 单点登录状态与自动开通配置反映）。
 */
public class Wave64SessionPolicyTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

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

    @Test
    public void defaultsWithoutSsoConfig() throws Exception {
        SessionPolicyService svc = new SessionPolicyService(new SsoLoginService(newConfig()), "1800");
        JSONObject p = svc.policy();
        assertEquals(1800, p.getIntValue("sessionTimeoutSeconds"));
        assertEquals("1800", p.getString("sessionTimeoutRaw"));
        assertEquals("migrateSession", p.getString("sessionFixation"));
        assertTrue(p.getBooleanValue("csrfEnabled"));
        assertFalse(p.getBooleanValue("ssoEnabled"));
        assertEquals("OIDC", p.getString("ssoProvider"));
        assertFalse(p.getBooleanValue("autoProvision"));
        assertEquals("viewer", p.getString("defaultRole"));
    }

    @Test
    public void parseTimeoutVariants() {
        assertEquals(1800, SessionPolicyService.parseTimeoutSeconds("30m"));
        assertEquals(7200, SessionPolicyService.parseTimeoutSeconds("2h"));
        assertEquals(45, SessionPolicyService.parseTimeoutSeconds("45s"));
        assertEquals(90, SessionPolicyService.parseTimeoutSeconds("90"));
        assertEquals(86400, SessionPolicyService.parseTimeoutSeconds("1d"));
        assertEquals(120, SessionPolicyService.parseTimeoutSeconds("120000ms"));
        assertEquals(1800, SessionPolicyService.parseTimeoutSeconds("bad"));
        assertEquals(1800, SessionPolicyService.parseTimeoutSeconds(null));
        assertEquals(1800, SessionPolicyService.parseTimeoutSeconds(""));
        assertEquals(1800, SessionPolicyService.parseTimeoutSeconds("  "));
    }

    @Test
    public void reflectsSsoConfigState() throws Exception {
        SsoConfigService cfg = newConfig();
        cfg.save(params(
                "enabled", "true", "provider", "OIDC",
                "authorizeUrl", "https://idp.example.com/auth",
                "tokenUrl", "https://idp.example.com/token",
                "userInfoUrl", "https://idp.example.com/ui",
                "clientId", "cid",
                "autoProvision", "true", "defaultRole", "user"), true);
        SessionPolicyService svc = new SessionPolicyService(new SsoLoginService(cfg), "30m");
        JSONObject p = svc.policy();
        assertEquals(1800, p.getIntValue("sessionTimeoutSeconds"));
        assertEquals("30m", p.getString("sessionTimeoutRaw"));
        assertTrue(p.getBooleanValue("ssoEnabled"));
        assertEquals("OIDC", p.getString("ssoProvider"));
        assertTrue(p.getBooleanValue("autoProvision"));
        assertEquals("user", p.getString("defaultRole"));
    }
}
