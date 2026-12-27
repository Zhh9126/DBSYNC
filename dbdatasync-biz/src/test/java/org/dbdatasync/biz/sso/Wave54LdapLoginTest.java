package org.dbdatasync.biz.sso;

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
 * Wave54-B：LDAP 用户登录绑定服务（启用判定、空白密码/用户名拒绝、RFC 4515 过滤器转义、
 * 不可达/未配置目录快速返回 false 不抛异常；实际绑定成功路径需真实 LDAP 目录，不在离线单测覆盖）。
 */
public class Wave54LdapLoginTest {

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
    public void disabledByDefaultReturnsFalse() throws Exception {
        SsoLdapService ldap = new SsoLdapService(newConfig());
        assertFalse(ldap.enabled());
        assertFalse(ldap.authenticate("admin", "pw"));
    }

    @Test
    public void oidcProviderNotEnabledForLdap() throws Exception {
        SsoConfigService cfg = newConfig();
        cfg.save(params("enabled", "true", "provider", "OIDC",
                "authorizeUrl", "http://127.0.0.1:1/auth",
                "tokenUrl", "http://127.0.0.1:1/token",
                "clientId", "cid"), true);
        SsoLdapService ldap = new SsoLdapService(cfg);
        assertFalse(ldap.enabled());
        assertFalse(ldap.authenticate("admin", "pw"));
    }

    @Test
    public void disabledLdapNotUsed() throws Exception {
        SsoConfigService cfg = newConfig();
        cfg.save(params("enabled", "false", "provider", "LDAP",
                "ldapUrl", "ldap://127.0.0.1:1", "ldapBaseDn", "dc=example,dc=com"), true);
        SsoLdapService ldap = new SsoLdapService(cfg);
        assertFalse(ldap.enabled());
        assertFalse(ldap.authenticate("admin", "pw"));
    }

    @Test
    public void blankPasswordOrUsernameRejected() throws Exception {
        SsoConfigService cfg = newConfig();
        cfg.save(params("enabled", "true", "provider", "LDAP",
                "ldapUrl", "ldap://127.0.0.1:1", "ldapBaseDn", "dc=example,dc=com"), true);
        SsoLdapService ldap = new SsoLdapService(cfg);
        assertTrue(ldap.enabled());
        // 空白密码/用户名在连接目录前直接拒绝（LDAP 简单绑定空密码等价匿名，必须拒绝）
        assertFalse(ldap.authenticate("admin", ""));
        assertFalse(ldap.authenticate("admin", null));
        assertFalse(ldap.authenticate("   ", "pw"));
        assertFalse(ldap.authenticate(null, "pw"));
    }

    @Test
    public void escapeFilterSpecialChars() {
        assertEquals("admin", SsoLdapService.escapeFilter("admin"));
        assertEquals("a\\28b\\29\\2ac\\5cd", SsoLdapService.escapeFilter("a(b)*c\\d"));
        assertEquals("\\00x", SsoLdapService.escapeFilter("\0x"));
        assertEquals("", SsoLdapService.escapeFilter(null));
    }

    @Test
    public void unreachableLdapReturnsFalseWithoutThrowing() throws Exception {
        SsoConfigService cfg = newConfig();
        cfg.save(params("enabled", "true", "provider", "LDAP",
                "ldapUrl", "ldap://127.0.0.1:1", "ldapBaseDn", "dc=example,dc=com",
                "ldapBindDn", "cn=admin,dc=example,dc=com", "ldapBindPassword", "bind-pass"), true);
        SsoLdapService ldap = new SsoLdapService(cfg);
        assertTrue(ldap.enabled());
        assertFalse(ldap.authenticate("admin", "pw"));
    }
}
