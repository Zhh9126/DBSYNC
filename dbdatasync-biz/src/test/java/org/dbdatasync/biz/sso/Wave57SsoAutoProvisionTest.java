package org.dbdatasync.biz.sso;

import com.alibaba.fastjson2.JSONObject;
import org.dbdatasync.biz.impl.UserConfigServiceImpl;
import org.dbdatasync.parser.ProfileComponent;
import org.dbdatasync.parser.model.UserConfig;
import org.dbdatasync.parser.model.UserInfo;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Wave57-A：SSO 自动开通策略（SsoConfigService autoProvision/defaultRole 校验与持久化、
 * SsoLoginService 读取、UserConfigServiceImpl.addSsoUser 角色限制（仅 user/viewer 绝不 admin）、幂等与空白拒绝）。
 */
public class Wave57SsoAutoProvisionTest {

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
    public void defaultsAndSaveAutoProvisionFields() throws Exception {
        SsoConfigService cfg = newConfig();
        JSONObject d = cfg.get();
        assertFalse(d.getBooleanValue("autoProvision"));
        assertEquals("viewer", d.getString("defaultRole"));

        JSONObject saved = cfg.save(params("enabled", "false", "provider", "OIDC",
                "autoProvision", "true", "defaultRole", "USER"), true);
        assertTrue(saved.getBooleanValue("autoProvision"));
        assertEquals("user", saved.getString("defaultRole"));

        JSONObject reloaded = cfg.get();
        assertTrue(reloaded.getBooleanValue("autoProvision"));
        assertEquals("user", reloaded.getString("defaultRole"));

        JSONObject cleared = cfg.save(params("enabled", "false", "provider", "OIDC"), true);
        assertFalse(cleared.getBooleanValue("autoProvision"));
        assertEquals("viewer", cleared.getString("defaultRole"));
    }

    @Test
    public void invalidDefaultRoleRejected() throws Exception {
        SsoConfigService cfg = newConfig();
        try {
            cfg.save(params("enabled", "false", "provider", "OIDC", "defaultRole", "admin"), true);
            fail("admin role must be rejected");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("defaultRole"));
        }
    }

    @Test
    public void loginServiceReadsAutoProvision() throws Exception {
        SsoConfigService cfg = newConfig();
        SsoLoginService login = new SsoLoginService(cfg);
        assertFalse(login.autoProvision());
        assertEquals("viewer", login.defaultRole());

        cfg.save(params("enabled", "false", "provider", "OIDC",
                "autoProvision", "true", "defaultRole", "user"), true);
        assertTrue(login.autoProvision());
        assertEquals("user", login.defaultRole());
    }

    @Test
    public void addSsoUserCreatesViewerOrUserNeverAdmin() throws Exception {
        InMemoryUsers users = new InMemoryUsers();
        int base = users.config.getUserInfoList().size();
        UserConfigServiceImpl impl = newImpl(users);

        assertEquals("viewer", impl.addSsoUser("alice", "viewer"));
        UserInfo alice = users.config.getUserInfo("alice");
        assertNotNull(alice);
        assertEquals("viewer", alice.getRoleCode());
        assertEquals("alice", alice.getNickname());
        assertNotNull(alice.getPasswordHash());
        assertFalse(alice.getPasswordHash().isEmpty());

        assertEquals("user", impl.addSsoUser("bob", "user"));
        assertEquals("user", users.config.getUserInfo("bob").getRoleCode());

        // 任何其它角色值一律降级为 viewer，绝不创建 admin
        assertEquals("viewer", impl.addSsoUser("carol", "admin"));
        assertEquals("viewer", users.config.getUserInfo("carol").getRoleCode());
        assertEquals(base + 3, users.config.getUserInfoList().size());
    }

    @Test
    public void addSsoUserIsIdempotentAndKeepsExistingRole() throws Exception {
        InMemoryUsers users = new InMemoryUsers();
        int base = users.config.getUserInfoList().size();
        UserConfigServiceImpl impl = newImpl(users);

        assertEquals("viewer", impl.addSsoUser("alice", "viewer"));
        int editsAfterFirst = users.edits.get();

        // 再次调用不重复创建，也不把已存在账号的 viewer 提升为 user
        assertEquals("viewer", impl.addSsoUser("alice", "user"));
        assertEquals(editsAfterFirst, users.edits.get());
        assertEquals(base + 1, users.config.getUserInfoList().size());
        assertEquals("viewer", users.config.getUserInfo("alice").getRoleCode());
    }

    @Test
    public void addSsoUserBlankRejected() throws Exception {
        UserConfigServiceImpl impl = newImpl(new InMemoryUsers());
        try {
            impl.addSsoUser("  ", "viewer");
            fail("blank username should be rejected");
        } catch (IllegalArgumentException expected) {
            // expected
        }
        try {
            impl.addSsoUser(null, "viewer");
            fail("null username should be rejected");
        } catch (IllegalArgumentException expected) {
            // expected
        }
    }

    /** 假 ProfileComponent：内存 UserConfig + 编辑计数。 */
    private static final class InMemoryUsers {
        final UserConfig config = new UserConfig();
        final AtomicInteger edits = new AtomicInteger();

        ProfileComponent proxy() {
            return (ProfileComponent) Proxy.newProxyInstance(ProfileComponent.class.getClassLoader(),
                    new Class<?>[]{ProfileComponent.class}, (p, m, a) -> {
                        String name = m.getName();
                        if ("getUserConfig".equals(name)) {
                            return config;
                        }
                        if ("editConfigModel".equals(name)) {
                            edits.incrementAndGet();
                            return "ok";
                        }
                        return null;
                    });
        }
    }

    private static UserConfigServiceImpl newImpl(InMemoryUsers users) throws Exception {
        UserConfigServiceImpl impl = new UserConfigServiceImpl();
        Field f = UserConfigServiceImpl.class.getDeclaredField("profileComponent");
        f.setAccessible(true);
        f.set(impl, users.proxy());
        return impl;
    }
}
