package org.dbdatasync.biz.sso;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.naming.Context;
import javax.naming.directory.InitialDirContext;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.HashMap;
import java.util.Hashtable;
import java.util.Locale;
import java.util.Map;

/**
 * 单点登录配置服务（Wave52-B，对标 NineData 企业 SSO/LDAP 集成第一步：配置中心 + 连接测试）。
 *
 * <p>配置落盘 {@code data/sso-config.json}：
 * <pre>
 *   enabled          是否启用单点登录（默认 false）
 *   provider         OIDC（默认）或 LDAP
 *   authorizeUrl     OIDC 授权端点（enabled 且 OIDC 时必填，http/https）
 *   tokenUrl         OIDC 令牌端点（enabled 且 OIDC 时必填，http/https）
 *   userInfoUrl      OIDC 用户信息端点（可选，http/https）
 *   clientId         客户端 ID（enabled 且 OIDC 时必填）
 *   clientSecret     客户端密钥（返回脱敏前4后4；留空保存即清空）
 *   redirectUri      回调地址（可选）
 *   scope            授权范围（默认 openid profile email）
 *   ldapUrl          LDAP 地址（enabled 且 LDAP 时必填，ldap:// 或 ldaps://）
 *   ldapBaseDn       Base DN（enabled 且 LDAP 时必填）
 *   ldapUserFilter   用户过滤模板（默认 (uid={0})）
 *   ldapBindDn       绑定账号 DN（可选，匿名绑定可为空）
 *   ldapBindPassword 绑定口令（返回脱敏前4后4；留空保存即清空）
 *   updatedAt        最近保存时间
 * </pre>
 * 写操作（{@link #save}）只读角色抛 SecurityException；文件损坏按默认值容错。
 * {@link #test()} 只做连接探测（OIDC 授权端点 HTTP 可达性 / LDAP 绑定），不执行登录换票。</p>
 */
@Component("ssoConfigService")
public class SsoConfigService {

    private static final String TIME_PATTERN = "yyyy-MM-dd HH:mm:ss";
    private static final int MAX_URL = 500;
    private static final int MAX_TEXT = 200;
    private static final int TIMEOUT_MILLIS = 3000;
    private static final int MAX_ERROR = 200;
    private static final String DEFAULT_SCOPE = "openid profile email";
    private static final String DEFAULT_USER_FILTER = "(uid={0})";

    private final Logger logger = LoggerFactory.getLogger(getClass());

    private final Path filePath;
    private final Object lock = new Object();

    @Autowired
    public SsoConfigService(@Value("${dbdatasync.sso.configPath:data/sso-config.json}") String configPath) {
        String p = configPath == null || configPath.trim().isEmpty()
                ? "data/sso-config.json" : configPath.trim();
        this.filePath = Paths.get(p).toAbsolutePath().normalize();
    }

    /** 当前配置（密钥字段脱敏前4后4；文件不存在/损坏返回默认空配置）。 */
    public JSONObject get() {
        synchronized (lock) {
            return mask(loadLocked());
        }
    }

    /** 内部使用：返回未脱敏的当前配置（同包登录服务换票取 clientSecret 用，不对外暴露接口）。 */
    JSONObject raw() {
        synchronized (lock) {
            return loadLocked();
        }
    }

    /**
     * 保存配置：只读角色（canOperate=false）抛 SecurityException；provider 仅 OIDC/LDAP；
     * 启用时校验必填项与地址协议前缀；密钥字段留空即清空；原子写；返回脱敏后的最新配置。
     */
    public JSONObject save(Map<String, String> params, boolean canOperate) {
        if (!canOperate) {
            throw new SecurityException("当前账号为只读角色，无法保存单点登录配置");
        }
        Map<String, String> p = params == null ? new HashMap<String, String>() : params;
        boolean enabled = parseBoolean(p.get("enabled"));
        String providerRaw = trimToNull(p.get("provider"));
        String provider = providerRaw == null ? "OIDC" : providerRaw.toUpperCase();
        if (!"OIDC".equals(provider) && !"LDAP".equals(provider)) {
            throw new IllegalArgumentException("provider 仅支持 OIDC 或 LDAP");
        }
        String authorizeUrl = bounded(p.get("authorizeUrl"), MAX_URL, "OIDC 授权地址");
        String tokenUrl = bounded(p.get("tokenUrl"), MAX_URL, "OIDC 令牌地址");
        String userInfoUrl = bounded(p.get("userInfoUrl"), MAX_URL, "OIDC 用户信息地址");
        String clientId = bounded(p.get("clientId"), MAX_TEXT, "客户端 ID");
        String clientSecret = bounded(p.get("clientSecret"), MAX_TEXT, "客户端密钥");
        String redirectUri = bounded(p.get("redirectUri"), MAX_URL, "回调地址");
        String scope = bounded(p.get("scope"), MAX_TEXT, "授权范围");
        String ldapUrl = bounded(p.get("ldapUrl"), MAX_URL, "LDAP 地址");
        String ldapBaseDn = bounded(p.get("ldapBaseDn"), MAX_TEXT, "Base DN");
        String ldapUserFilter = bounded(p.get("ldapUserFilter"), MAX_TEXT, "用户过滤模板");
        String ldapBindDn = bounded(p.get("ldapBindDn"), MAX_TEXT, "绑定账号 DN");
        String ldapBindPassword = bounded(p.get("ldapBindPassword"), MAX_TEXT, "绑定口令");
        // Wave55-B：OIDC 用户名映射规则（空=自动回退；stripDomain 去除 @ 及之后）
        String usernameClaim = bounded(p.get("usernameClaim"), 40, "用户名映射字段").toLowerCase(Locale.ROOT);
        if (!usernameClaim.isEmpty() && !"preferred_username".equals(usernameClaim)
                && !"name".equals(usernameClaim) && !"email".equals(usernameClaim)
                && !"sub".equals(usernameClaim)) {
            throw new IllegalArgumentException("usernameClaim 仅支持 preferred_username / name / email / sub");
        }
        boolean stripDomain = parseBooleanField(p.get("stripDomain"), "stripDomain");
        // Wave57-A：SSO 自动开通策略（未开通账号自动创建；默认角色仅 user/viewer，绝不创建 admin）
        boolean autoProvision = parseBooleanField(p.get("autoProvision"), "autoProvision");
        String defaultRole = bounded(p.get("defaultRole"), 20, "默认角色").toLowerCase(Locale.ROOT);
        if (defaultRole.isEmpty()) {
            defaultRole = "viewer";
        }
        if ("operator".equals(defaultRole)) {
            // Wave58-B：operator 为 user 的别名（RBAC 中 user 账号即 operator 权限）
            defaultRole = "user";
        }
        if (!"user".equals(defaultRole) && !"viewer".equals(defaultRole)) {
            throw new IllegalArgumentException("defaultRole 仅支持 user 或 viewer");
        }

        if (!authorizeUrl.isEmpty()) {
            requireScheme(authorizeUrl, "OIDC 授权地址");
        }
        if (!tokenUrl.isEmpty()) {
            requireScheme(tokenUrl, "OIDC 令牌地址");
        }
        if (!userInfoUrl.isEmpty()) {
            requireScheme(userInfoUrl, "OIDC 用户信息地址");
        }
        if (!redirectUri.isEmpty() && !redirectUri.startsWith("http://") && !redirectUri.startsWith("https://")) {
            throw new IllegalArgumentException("回调地址须以 http:// 或 https:// 开头");
        }
        if (!ldapUrl.isEmpty() && !ldapUrl.startsWith("ldap://") && !ldapUrl.startsWith("ldaps://")) {
            throw new IllegalArgumentException("LDAP 地址须以 ldap:// 或 ldaps:// 开头");
        }
        if (enabled && "OIDC".equals(provider)) {
            if (authorizeUrl.isEmpty()) {
                throw new IllegalArgumentException("启用 OIDC 单点登录需填写 authorizeUrl");
            }
            if (tokenUrl.isEmpty()) {
                throw new IllegalArgumentException("启用 OIDC 单点登录需填写 tokenUrl");
            }
            if (clientId.isEmpty()) {
                throw new IllegalArgumentException("启用 OIDC 单点登录需填写 clientId");
            }
        }
        if (enabled && "LDAP".equals(provider)) {
            if (ldapUrl.isEmpty()) {
                throw new IllegalArgumentException("启用 LDAP 单点登录需填写 ldapUrl");
            }
            if (ldapBaseDn.isEmpty()) {
                throw new IllegalArgumentException("启用 LDAP 单点登录需填写 ldapBaseDn");
            }
        }

        JSONObject cfg = new JSONObject();
        cfg.put("enabled", enabled);
        cfg.put("provider", provider);
        cfg.put("authorizeUrl", authorizeUrl);
        cfg.put("tokenUrl", tokenUrl);
        cfg.put("userInfoUrl", userInfoUrl);
        cfg.put("clientId", clientId);
        cfg.put("clientSecret", clientSecret);
        cfg.put("redirectUri", redirectUri);
        cfg.put("scope", scope.isEmpty() ? DEFAULT_SCOPE : scope);
        cfg.put("usernameClaim", usernameClaim);
        cfg.put("stripDomain", stripDomain);
        cfg.put("autoProvision", autoProvision);
        cfg.put("defaultRole", defaultRole);
        cfg.put("ldapUrl", ldapUrl);
        cfg.put("ldapBaseDn", ldapBaseDn);
        cfg.put("ldapUserFilter", ldapUserFilter.isEmpty() ? DEFAULT_USER_FILTER : ldapUserFilter);
        cfg.put("ldapBindDn", ldapBindDn);
        cfg.put("ldapBindPassword", ldapBindPassword);
        cfg.put("updatedAt", new SimpleDateFormat(TIME_PATTERN).format(new Date()));
        synchronized (lock) {
            try {
                write(cfg);
            } catch (Exception e) {
                throw new IllegalStateException("单点登录配置写入失败：" + e.getMessage(), e);
            }
            return mask(loadLocked());
        }
    }

    /**
     * 连接测试（按当前保存配置探测）：
     * OIDC——对 authorizeUrl 发起 GET（不跟随重定向，3 秒超时），收到任意 HTTP 响应即视为端点可达；
     * LDAP——JNDI 绑定 ldapUrl（bindDn 非空时 simple 认证），绑定成功即 ok。
     *
     * @return {ok, provider, latencyMillis, httpStatus(仅 OIDC 成功时), detail, error}
     */
    public JSONObject test() {
        JSONObject cfg = loadLocked();
        String provider = str(cfg.getString("provider"));
        JSONObject out = new JSONObject();
        out.put("provider", provider);
        long start = System.currentTimeMillis();
        try {
            if ("LDAP".equalsIgnoreCase(provider)) {
                String error = ldapProbe(cfg);
                out.put("ok", error == null);
                out.put("detail", error == null ? "LDAP 绑定成功" : "");
                out.put("error", error == null ? "" : error);
            } else {
                String authorizeUrl = str(cfg.getString("authorizeUrl"));
                if (authorizeUrl.isEmpty()) {
                    throw new IllegalArgumentException("未配置 OIDC 授权地址（authorizeUrl）");
                }
                int status = httpProbe(authorizeUrl);
                out.put("ok", true);
                out.put("httpStatus", status);
                out.put("detail", "授权端点可达（HTTP " + status + "）");
                out.put("error", "");
            }
        } catch (Exception e) {
            out.put("ok", false);
            out.put("error", brief(e));
        } finally {
            out.put("latencyMillis", System.currentTimeMillis() - start);
        }
        return out;
    }

    /* ---------------- 内部 ---------------- */

    private static int httpProbe(String url) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        try {
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(TIMEOUT_MILLIS);
            conn.setReadTimeout(TIMEOUT_MILLIS);
            conn.setInstanceFollowRedirects(false);
            return conn.getResponseCode();
        } finally {
            conn.disconnect();
        }
    }

    private static String ldapProbe(JSONObject cfg) {
        String ldapUrl = str(cfg.getString("ldapUrl"));
        if (ldapUrl.isEmpty()) {
            return "未配置 LDAP 地址（ldapUrl）";
        }
        Hashtable<String, String> env = new Hashtable<String, String>();
        env.put(Context.INITIAL_CONTEXT_FACTORY, "com.sun.jndi.ldap.LdapCtxFactory");
        env.put(Context.PROVIDER_URL, ldapUrl);
        env.put("com.sun.jndi.ldap.connect.timeout", String.valueOf(TIMEOUT_MILLIS));
        env.put("com.sun.jndi.ldap.read.timeout", String.valueOf(TIMEOUT_MILLIS));
        String bindDn = str(cfg.getString("ldapBindDn"));
        if (bindDn.isEmpty()) {
            env.put(Context.SECURITY_AUTHENTICATION, "none");
        } else {
            env.put(Context.SECURITY_AUTHENTICATION, "simple");
            env.put(Context.SECURITY_PRINCIPAL, bindDn);
            env.put(Context.SECURITY_CREDENTIALS, str(cfg.getString("ldapBindPassword")));
        }
        InitialDirContext ctx = null;
        try {
            ctx = new InitialDirContext(env);
            return null;
        } catch (Exception e) {
            return brief(e);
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

    private JSONObject loadLocked() {
        JSONObject cfg = defaults();
        try {
            if (!Files.exists(filePath)) {
                return cfg;
            }
            String text = new String(Files.readAllBytes(filePath), StandardCharsets.UTF_8).trim();
            if (text.isEmpty()) {
                return cfg;
            }
            JSONObject raw = JSON.parseObject(text);
            if (raw == null) {
                return cfg;
            }
            cfg.put("enabled", raw.getBooleanValue("enabled"));
            String provider = trimToNull(raw.getString("provider"));
            cfg.put("provider", provider == null ? "OIDC" : provider.toUpperCase());
            copyIfPresent(raw, cfg, "authorizeUrl");
            copyIfPresent(raw, cfg, "tokenUrl");
            copyIfPresent(raw, cfg, "userInfoUrl");
            copyIfPresent(raw, cfg, "clientId");
            copyIfPresent(raw, cfg, "clientSecret");
            copyIfPresent(raw, cfg, "redirectUri");
            String scope = trimToNull(raw.getString("scope"));
            cfg.put("scope", scope == null ? DEFAULT_SCOPE : scope);
            copyIfPresent(raw, cfg, "usernameClaim");
            cfg.put("stripDomain", raw.getBooleanValue("stripDomain"));
            cfg.put("autoProvision", raw.getBooleanValue("autoProvision"));
            String defaultRole = trimToNull(raw.getString("defaultRole"));
            cfg.put("defaultRole", ("user".equalsIgnoreCase(defaultRole) || "operator".equalsIgnoreCase(defaultRole))
                    ? "user" : "viewer");
            copyIfPresent(raw, cfg, "ldapUrl");
            copyIfPresent(raw, cfg, "ldapBaseDn");
            String filter = trimToNull(raw.getString("ldapUserFilter"));
            cfg.put("ldapUserFilter", filter == null ? DEFAULT_USER_FILTER : filter);
            copyIfPresent(raw, cfg, "ldapBindDn");
            copyIfPresent(raw, cfg, "ldapBindPassword");
            copyIfPresent(raw, cfg, "updatedAt");
        } catch (Exception e) {
            logger.warn("单点登录配置解析失败，使用默认值：{}", e.getMessage());
        }
        return cfg;
    }

    private static JSONObject defaults() {
        JSONObject cfg = new JSONObject();
        cfg.put("enabled", false);
        cfg.put("provider", "OIDC");
        cfg.put("authorizeUrl", "");
        cfg.put("tokenUrl", "");
        cfg.put("userInfoUrl", "");
        cfg.put("clientId", "");
        cfg.put("clientSecret", "");
        cfg.put("redirectUri", "");
        cfg.put("scope", DEFAULT_SCOPE);
        cfg.put("usernameClaim", "");
        cfg.put("stripDomain", false);
        cfg.put("autoProvision", false);
        cfg.put("defaultRole", "viewer");
        cfg.put("ldapUrl", "");
        cfg.put("ldapBaseDn", "");
        cfg.put("ldapUserFilter", DEFAULT_USER_FILTER);
        cfg.put("ldapBindDn", "");
        cfg.put("ldapBindPassword", "");
        cfg.put("updatedAt", "");
        return cfg;
    }

    private static JSONObject mask(JSONObject cfg) {
        JSONObject out = new JSONObject();
        out.put("enabled", cfg.getBooleanValue("enabled"));
        out.put("provider", str(cfg.getString("provider")));
        out.put("authorizeUrl", str(cfg.getString("authorizeUrl")));
        out.put("tokenUrl", str(cfg.getString("tokenUrl")));
        out.put("userInfoUrl", str(cfg.getString("userInfoUrl")));
        out.put("clientId", str(cfg.getString("clientId")));
        out.put("clientSecret", maskKey(cfg.getString("clientSecret")));
        out.put("redirectUri", str(cfg.getString("redirectUri")));
        out.put("scope", str(cfg.getString("scope")));
        out.put("usernameClaim", str(cfg.getString("usernameClaim")));
        out.put("stripDomain", cfg.getBooleanValue("stripDomain"));
        out.put("autoProvision", cfg.getBooleanValue("autoProvision"));
        out.put("defaultRole", str(cfg.getString("defaultRole")));
        out.put("ldapUrl", str(cfg.getString("ldapUrl")));
        out.put("ldapBaseDn", str(cfg.getString("ldapBaseDn")));
        out.put("ldapUserFilter", str(cfg.getString("ldapUserFilter")));
        out.put("ldapBindDn", str(cfg.getString("ldapBindDn")));
        out.put("ldapBindPassword", maskKey(cfg.getString("ldapBindPassword")));
        out.put("updatedAt", str(cfg.getString("updatedAt")));
        return out;
    }

    /** 脱敏：前 4 后 4 中间 ****；空原样；过短（≤8）全遮。 */
    static String maskKey(String secret) {
        String key = str(secret);
        if (key.isEmpty()) {
            return key;
        }
        if (key.length() <= 8) {
            return "****";
        }
        return key.substring(0, 4) + "****" + key.substring(key.length() - 4);
    }

    private static void copyIfPresent(JSONObject from, JSONObject to, String key) {
        String v = trimToNull(from.getString(key));
        to.put(key, v == null ? "" : v);
    }

    private static void requireScheme(String url, String label) {
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            throw new IllegalArgumentException(label + "须以 http:// 或 https:// 开头");
        }
    }

    private static String bounded(String raw, int max, String label) {
        if (raw == null) {
            return "";
        }
        String v = raw.trim();
        if (v.length() > max) {
            throw new IllegalArgumentException(label + "不能超过 " + max + " 字符");
        }
        return v;
    }

    private static boolean parseBoolean(String raw) {
        String v = trimToNull(raw);
        if (v == null) {
            return false;
        }
        if ("true".equalsIgnoreCase(v) || "1".equals(v) || "yes".equalsIgnoreCase(v) || "on".equalsIgnoreCase(v)) {
            return true;
        }
        if ("false".equalsIgnoreCase(v) || "0".equals(v) || "no".equalsIgnoreCase(v) || "off".equalsIgnoreCase(v)) {
            return false;
        }
        throw new IllegalArgumentException("enabled 参数非法：" + raw);
    }

    private static boolean parseBooleanField(String raw, String label) {
        String v = trimToNull(raw);
        if (v == null) {
            return false;
        }
        if ("true".equalsIgnoreCase(v) || "1".equals(v) || "yes".equalsIgnoreCase(v) || "on".equalsIgnoreCase(v)) {
            return true;
        }
        if ("false".equalsIgnoreCase(v) || "0".equals(v) || "no".equalsIgnoreCase(v) || "off".equalsIgnoreCase(v)) {
            return false;
        }
        throw new IllegalArgumentException(label + " 参数非法：" + raw);
    }

    private void write(JSONObject cfg) throws Exception {
        Path parent = filePath.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        Path tmp = filePath.resolveSibling(filePath.getFileName().toString() + ".tmp");
        Files.write(tmp, JSON.toJSONString(cfg).getBytes(StandardCharsets.UTF_8));
        try {
            Files.move(tmp, filePath, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(tmp, filePath, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static String brief(Exception e) {
        String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
        return msg.length() > MAX_ERROR ? msg.substring(0, MAX_ERROR) : msg;
    }

    private static String str(String s) {
        return s == null ? "" : s;
    }

    private static String trimToNull(String s) {
        if (s == null) {
            return null;
        }
        String v = s.trim();
        return v.isEmpty() ? null : v;
    }
}
