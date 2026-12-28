package org.dbdatasync.biz.sso;

import com.alibaba.fastjson2.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Wave58-B：SSO 自动开通 defaultRole 支持 operator 别名（保存归一为 user、读取兼容旧文件 operator、非法 admin 仍拒绝）。
 */
public class Wave58DefaultRoleAliasTest {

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
    public void operatorAliasNormalizedToUserOnSave() throws Exception {
        SsoConfigService cfg = newConfig();
        JSONObject saved = cfg.save(params("enabled", "false", "provider", "OIDC",
                "autoProvision", "true", "defaultRole", "OPERATOR"), true);
        assertEquals("user", saved.getString("defaultRole"));
        assertEquals("user", cfg.get().getString("defaultRole"));
        assertEquals("user", new SsoLoginService(cfg).defaultRole());
    }

    @Test
    public void invalidRoleStillRejected() throws Exception {
        SsoConfigService cfg = newConfig();
        try {
            cfg.save(params("enabled", "false", "provider", "OIDC", "defaultRole", "admin"), true);
            fail("admin role must be rejected");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("defaultRole"));
        }
    }

    @Test
    public void legacyFileOperatorTreatedAsUser() throws Exception {
        File dir = tmp.newFolder();
        File file = new File(dir, "sso-config.json");
        Files.write(file.toPath(), "{\"enabled\":false,\"defaultRole\":\"operator\"}"
                .getBytes(StandardCharsets.UTF_8));
        SsoConfigService cfg = new SsoConfigService(file.getAbsolutePath());
        assertEquals("user", cfg.get().getString("defaultRole"));
        assertEquals("user", new SsoLoginService(cfg).defaultRole());
    }

    @Test
    public void viewerRemainsViewer() throws Exception {
        SsoConfigService cfg = newConfig();
        cfg.save(params("enabled", "false", "provider", "OIDC", "defaultRole", "viewer"), true);
        assertEquals("viewer", cfg.get().getString("defaultRole"));
        assertEquals("viewer", new SsoLoginService(cfg).defaultRole());
    }
}
