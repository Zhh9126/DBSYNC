package org.dbdatasync.biz.sso;

import com.alibaba.fastjson2.JSONObject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import javax.naming.Context;
import javax.naming.NamingEnumeration;
import javax.naming.directory.InitialDirContext;
import javax.naming.directory.SearchControls;
import javax.naming.directory.SearchResult;
import java.util.Hashtable;

/**
 * LDAP 用户登录绑定服务（Wave54-B，对标 NineData 企业 LDAP 登录）：
 * <ol>
 *   <li>当前单点登录配置启用且 provider=LDAP（ldapUrl / ldapBaseDn 非空）时才生效；</li>
 *   <li>使用服务绑定账号（ldapBindDn/ldapBindPassword，未配置时匿名）在 ldapBaseDn 下按
 *       ldapUserFilter（默认 (uid={0})，{0} 替换为 RFC 4515 转义后的用户名）搜索用户 DN；</li>
 *   <li>再用用户 DN + 用户密码发起 simple 绑定验证；成功即通过。</li>
 * </ol>
 * 安全约束：空白密码直接拒绝（LDAP 简单绑定空密码等价匿名且可能成功）；用户名按 RFC 4515
 * 转义防过滤器注入；任何异常/未找到/绑定失败均返回 false（不向登录响应泄露目录细节）。
 * 说明：本服务只负责目录校验，账号是否已开通（本地角色）由调用方（WebAppConfig）保证。
 */
@Component("ssoLdapService")
public class SsoLdapService {

    private static final int TIMEOUT_MILLIS = 3000;

    private final Logger logger = LoggerFactory.getLogger(getClass());

    private final SsoConfigService ssoConfigService;

    @Autowired
    public SsoLdapService(SsoConfigService ssoConfigService) {
        this.ssoConfigService = ssoConfigService;
    }

    /** 当前是否启用 LDAP 登录（enabled && provider=LDAP 且 ldapUrl/ldapBaseDn 非空）。 */
    public boolean enabled() {
        return ldapConfig() != null;
    }

    /**
     * LDAP 用户登录校验。
     *
     * @param username    登录用户名（按 ldapUserFilter 搜索）
     * @param rawPassword 用户输入的原始密码（空白直接拒绝）
     * @return true 仅当目录中匹配到用户且用户 DN + 密码绑定成功
     */
    public boolean authenticate(String username, String rawPassword) {
        JSONObject cfg = ldapConfig();
        if (cfg == null) {
            return false;
        }
        String user = trim(username);
        if (user.isEmpty() || rawPassword == null || rawPassword.isEmpty()) {
            return false;
        }
        String url = trim(cfg.getString("ldapUrl"));
        String baseDn = trim(cfg.getString("ldapBaseDn"));
        String filterTemplate = trim(cfg.getString("ldapUserFilter"));
        if (filterTemplate.isEmpty()) {
            filterTemplate = "(uid={0})";
        }
        String filter = filterTemplate.replace("{0}", escapeFilter(user));
        InitialDirContext ctx = null;
        try {
            ctx = new InitialDirContext(serviceEnv(url, cfg));
            SearchControls controls = new SearchControls();
            controls.setSearchScope(SearchControls.SUBTREE_SCOPE);
            controls.setCountLimit(1);
            controls.setTimeLimit(TIMEOUT_MILLIS);
            controls.setReturningAttributes(new String[0]);
            String userDn = null;
            NamingEnumeration<SearchResult> results = ctx.search(baseDn, filter, controls);
            try {
                if (results.hasMore()) {
                    SearchResult sr = results.next();
                    userDn = sr.getNameInNamespace();
                }
            } finally {
                try {
                    results.close();
                } catch (Exception ignore) {
                    // 关闭异常忽略
                }
            }
            if (userDn == null || userDn.isEmpty()) {
                logger.warn("LDAP 登录未匹配到用户: {}", user);
                return false;
            }
            return bindAsUser(url, userDn, rawPassword);
        } catch (Exception e) {
            logger.warn("LDAP 登录校验失败: {}", brief(e));
            return false;
        } finally {
            if (ctx != null) {
                try {
                    ctx.close();
                } catch (Exception ignore) {
                    // 关闭异常忽略
                }
            }
        }
    }

    /** 用用户 DN + 密码做 simple 绑定验证。 */
    private boolean bindAsUser(String url, String userDn, String rawPassword) {
        Hashtable<String, String> env = new Hashtable<String, String>();
        env.put(Context.INITIAL_CONTEXT_FACTORY, "com.sun.jndi.ldap.LdapCtxFactory");
        env.put(Context.PROVIDER_URL, url);
        env.put(Context.SECURITY_AUTHENTICATION, "simple");
        env.put(Context.SECURITY_PRINCIPAL, userDn);
        env.put(Context.SECURITY_CREDENTIALS, rawPassword);
        env.put("com.sun.jndi.ldap.connect.timeout", String.valueOf(TIMEOUT_MILLIS));
        env.put("com.sun.jndi.ldap.read.timeout", String.valueOf(TIMEOUT_MILLIS));
        InitialDirContext userCtx = null;
        try {
            userCtx = new InitialDirContext(env);
            return true;
        } catch (Exception e) {
            logger.warn("LDAP 用户密码绑定失败: {}", brief(e));
            return false;
        } finally {
            if (userCtx != null) {
                try {
                    userCtx.close();
                } catch (Exception ignore) {
                    // 关闭异常忽略
                }
            }
        }
    }

    /** 服务绑定环境：配置了 bindDn 用 simple 认证，否则匿名（none）。 */
    private static Hashtable<String, String> serviceEnv(String url, JSONObject cfg) {
        Hashtable<String, String> env = new Hashtable<String, String>();
        env.put(Context.INITIAL_CONTEXT_FACTORY, "com.sun.jndi.ldap.LdapCtxFactory");
        env.put(Context.PROVIDER_URL, url);
        env.put("com.sun.jndi.ldap.connect.timeout", String.valueOf(TIMEOUT_MILLIS));
        env.put("com.sun.jndi.ldap.read.timeout", String.valueOf(TIMEOUT_MILLIS));
        String bindDn = trim(cfg.getString("ldapBindDn"));
        if (bindDn.isEmpty()) {
            env.put(Context.SECURITY_AUTHENTICATION, "none");
        } else {
            env.put(Context.SECURITY_AUTHENTICATION, "simple");
            env.put(Context.SECURITY_PRINCIPAL, bindDn);
            env.put(Context.SECURITY_CREDENTIALS, trim(cfg.getString("ldapBindPassword")));
        }
        return env;
    }

    /** LDAP 过滤器值转义（RFC 4515）：\ * ( ) 与 NUL 转十六进制。 */
    static String escapeFilter(String value) {
        if (value == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '\\':
                    sb.append("\\5c");
                    break;
                case '*':
                    sb.append("\\2a");
                    break;
                case '(':
                    sb.append("\\28");
                    break;
                case ')':
                    sb.append("\\29");
                    break;
                case '\0':
                    sb.append("\\00");
                    break;
                default:
                    sb.append(c);
            }
        }
        return sb.toString();
    }

    /** 可用的 LDAP 配置（明文，仅服务内部使用）；未启用/非 LDAP/缺关键字段返回 null。 */
    private JSONObject ldapConfig() {
        JSONObject cfg = ssoConfigService.raw();
        if (cfg == null || !cfg.getBooleanValue("enabled")) {
            return null;
        }
        if (!"LDAP".equalsIgnoreCase(cfg.getString("provider"))) {
            return null;
        }
        if (trim(cfg.getString("ldapUrl")).isEmpty() || trim(cfg.getString("ldapBaseDn")).isEmpty()) {
            return null;
        }
        return cfg;
    }

    private static String brief(Exception e) {
        String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
        return msg.length() > 200 ? msg.substring(0, 200) : msg;
    }

    private static String trim(String v) {
        return v == null ? "" : v.trim();
    }
}
