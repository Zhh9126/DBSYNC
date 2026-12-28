package org.dbdatasync.biz.sso;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/**
 * OIDC 单点登录登录服务（Wave53-A，对标 NineData 企业 SSO 登录闭环）：
 * <ol>
 *   <li>由 {@link SsoConfigService} 的当前配置判断 OIDC 登录是否可用
 *       （enabled && provider=OIDC 且 authorizeUrl/tokenUrl/userInfoUrl/clientId 非空）；</li>
 *   <li>{@link #buildAuthorizeUrl} 构造授权跳转地址（response_type=code、client_id、redirect_uri、scope、state）；</li>
 *   <li>{@link #exchangeCodeForUser} 回调换票：POST tokenUrl（application/x-www-form-urlencoded，
 *       grant_type=authorization_code）→ access_token；再 GET userInfoUrl（Bearer access_token）
 *       → 解析用户名（preferred_username → name → email → sub）。</li>
 * </ol>
 * 仅依赖 JDK HttpURLConnection；HTTP 非 2xx / 解析失败以 {@link IllegalStateException} 抛出并带状态与片段。
 */
@Component("ssoLoginService")
public class SsoLoginService {

    private static final int TIMEOUT_MILLIS = 5000;
    private static final int MAX_SNIPPET = 200;

    private final Logger logger = LoggerFactory.getLogger(getClass());

    private final SsoConfigService ssoConfigService;

    @Autowired
    public SsoLoginService(SsoConfigService ssoConfigService) {
        this.ssoConfigService = ssoConfigService;
    }

    /** 当前单点登录是否可走 OIDC 登录闭环（供登录页入口与控制器判断）。 */
    public boolean enabled() {
        return oidcConfig() != null;
    }

    /** 当前身份源类型（OIDC/LDAP，无配置默认 OIDC）。 */
    public String provider() {
        JSONObject cfg = ssoConfigService.raw();
        String p = cfg == null ? "" : trim(cfg.getString("provider"));
        return p.isEmpty() ? "OIDC" : p.toUpperCase();
    }

    /** 配置的回调地址（可为空，为空时由控制层按请求推导）。 */
    public String configuredRedirectUri() {
        JSONObject cfg = ssoConfigService.raw();
        return cfg == null ? "" : trim(cfg.getString("redirectUri"));
    }

    /** Wave57-A：是否启用 SSO 自动开通（未开通的映射用户名自动创建账号，默认关闭）。 */
    public boolean autoProvision() {
        JSONObject cfg = ssoConfigService.raw();
        return cfg != null && cfg.getBooleanValue("autoProvision");
    }

    /** Wave57-A：自动开通默认角色（user 或 viewer，默认 viewer；Wave58-B：operator 为 user 别名；其它值一律按 viewer）。 */
    public String defaultRole() {
        JSONObject cfg = ssoConfigService.raw();
        String role = cfg == null ? "" : trim(cfg.getString("defaultRole")).toLowerCase();
        return ("user".equals(role) || "operator".equals(role)) ? "user" : "viewer";
    }

    /**
     * 构造授权跳转地址：在 authorizeUrl 上追加 response_type=code、client_id、scope、redirect_uri（非空时）、state
     * （authorizeUrl 已带 query 时用 &amp; 拼接）。
     *
     * @throws IllegalStateException 单点登录未启用或 OIDC 配置不完整
     */
    public String buildAuthorizeUrl(String state, String redirectUri) {
        JSONObject cfg = oidcConfig();
        if (cfg == null) {
            throw new IllegalStateException("单点登录未启用或配置不完整");
        }
        String base = trim(cfg.getString("authorizeUrl"));
        StringBuilder url = new StringBuilder(base);
        url.append(base.contains("?") ? '&' : '?')
                .append("response_type=code")
                .append("&client_id=").append(enc(trim(cfg.getString("clientId"))))
                .append("&scope=").append(enc(trim(cfg.getString("scope"))));
        String ru = trim(redirectUri);
        if (!ru.isEmpty()) {
            url.append("&redirect_uri=").append(enc(ru));
        }
        url.append("&state=").append(enc(state == null ? "" : state));
        return url.toString();
    }

    /**
     * 回调换票并解析用户名：POST tokenUrl → access_token → GET userInfoUrl（Bearer）→ 用户名。
     *
     * @param code        IdP 回调的授权码
     * @param redirectUri 与授权请求一致的 redirect_uri（可为空）
     * @return 用户名（preferred_username → name → email → sub，非空）
     * @throws IllegalArgumentException 缺少授权码
     * @throws IllegalStateException    配置不完整 / 端点 HTTP 失败 / 响应缺少 access_token 或用户名
     */
    public String exchangeCodeForUser(String code, String redirectUri) {
        JSONObject cfg = oidcConfig();
        if (cfg == null) {
            throw new IllegalStateException("单点登录未启用或配置不完整");
        }
        String codeValue = trim(code);
        if (codeValue.isEmpty()) {
            throw new IllegalArgumentException("缺少授权码 code");
        }
        StringBuilder form = new StringBuilder();
        form.append("grant_type=authorization_code")
                .append("&code=").append(enc(codeValue))
                .append("&client_id=").append(enc(trim(cfg.getString("clientId"))))
                .append("&client_secret=").append(enc(trim(cfg.getString("clientSecret"))));
        String ru = trim(redirectUri);
        if (!ru.isEmpty()) {
            form.append("&redirect_uri=").append(enc(ru));
        }
        String tokenBody = httpPostForm(trim(cfg.getString("tokenUrl")), form.toString());
        String accessToken = null;
        try {
            JSONObject tokenJson = JSON.parseObject(tokenBody);
            accessToken = tokenJson == null ? null : trim(tokenJson.getString("access_token"));
        } catch (Exception ignore) {
            // 解析失败统一走下方缺 access_token 分支
        }
        if (accessToken == null || accessToken.isEmpty()) {
            throw new IllegalStateException("令牌响应缺少 access_token：" + snippet(tokenBody));
        }
        String userBody = httpGet(trim(cfg.getString("userInfoUrl")), accessToken);
        String username = null;
        try {
            JSONObject user = JSON.parseObject(userBody);
            if (user != null) {
                username = pickUsername(user, trim(cfg.getString("usernameClaim")),
                        cfg.getBooleanValue("stripDomain"));
            }
        } catch (Exception ignore) {
            // 解析失败统一走下方缺用户名分支
        }
        if (username == null || username.isEmpty()) {
            throw new IllegalStateException("用户信息缺少用户名（preferred_username/name/email/sub）：" + snippet(userBody));
        }
        logger.info("OIDC user resolved: {}", username);
        return username;
    }

    /* ---------------- 内部 ---------------- */

    /** 可用 OIDC 配置（明文，仅服务内部使用）；未启用/非 OIDC/缺关键字段返回 null。 */
    private JSONObject oidcConfig() {
        JSONObject cfg = ssoConfigService.raw();
        if (cfg == null || !cfg.getBooleanValue("enabled")) {
            return null;
        }
        if (!"OIDC".equalsIgnoreCase(cfg.getString("provider"))) {
            return null;
        }
        if (trim(cfg.getString("authorizeUrl")).isEmpty() || trim(cfg.getString("tokenUrl")).isEmpty()
                || trim(cfg.getString("userInfoUrl")).isEmpty() || trim(cfg.getString("clientId")).isEmpty()) {
            return null;
        }
        return cfg;
    }

    private static String httpPostForm(String url, String form) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(TIMEOUT_MILLIS);
            conn.setReadTimeout(TIMEOUT_MILLIS);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded;charset=UTF-8");
            byte[] payload = form.getBytes(StandardCharsets.UTF_8);
            conn.setFixedLengthStreamingMode(payload.length);
            try (OutputStream os = conn.getOutputStream()) {
                os.write(payload);
            }
            int status = conn.getResponseCode();
            String body = readStream(status >= 200 && status < 300 ? conn.getInputStream() : conn.getErrorStream());
            if (status < 200 || status >= 300) {
                throw new IllegalStateException("令牌端点调用失败 HTTP " + status + "：" + snippet(body));
            }
            return body;
        } catch (IllegalStateException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("令牌端点调用失败：" + brief(e));
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    private static String httpGet(String url, String bearer) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(TIMEOUT_MILLIS);
            conn.setReadTimeout(TIMEOUT_MILLIS);
            conn.setRequestProperty("Authorization", "Bearer " + bearer);
            int status = conn.getResponseCode();
            String body = readStream(status >= 200 && status < 300 ? conn.getInputStream() : conn.getErrorStream());
            if (status < 200 || status >= 300) {
                throw new IllegalStateException("用户信息端点调用失败 HTTP " + status + "：" + snippet(body));
            }
            return body;
        } catch (IllegalStateException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("用户信息端点调用失败：" + brief(e));
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    private static String readStream(InputStream in) throws Exception {
        if (in == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                sb.append(line);
            }
        }
        return sb.toString();
    }

    private static String enc(String v) {
        try {
            return URLEncoder.encode(v == null ? "" : v, "UTF-8");
        } catch (Exception e) {
            return v == null ? "" : v;
        }
    }

    private static String snippet(String body) {
        String text = body == null ? "" : body;
        return text.length() > MAX_SNIPPET ? text.substring(0, MAX_SNIPPET) : text;
    }

    private static String brief(Exception e) {
        String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
        return msg.length() > MAX_SNIPPET ? msg.substring(0, MAX_SNIPPET) : msg;
    }

    /**
     * Wave55-B 账号映射规则：配置了 usernameClaim 时优先取该字段（值为空则回退默认顺序）；
     * 默认顺序 preferred_username → name → email → sub；stripDomain 为 true 时去掉 @ 及之后的域后缀。
     */
    static String pickUsername(JSONObject user, String configuredClaim, boolean stripDomain) {
        if (user == null) {
            return null;
        }
        String raw = null;
        String claim = trim(configuredClaim);
        if (!claim.isEmpty()) {
            raw = trim(user.getString(claim));
        }
        if (raw == null || raw.isEmpty()) {
            raw = firstNonBlank(user.getString("preferred_username"), user.getString("name"),
                    user.getString("email"), user.getString("sub"));
        }
        if (raw == null) {
            return null;
        }
        if (stripDomain) {
            int at = raw.indexOf('@');
            if (at > 0) {
                raw = raw.substring(0, at);
            }
        }
        return raw;
    }

    private static String firstNonBlank(String... values) {
        if (values == null) {
            return null;
        }
        for (String v : values) {
            String s = trim(v);
            if (!s.isEmpty()) {
                return s;
            }
        }
        return null;
    }

    private static String trim(String v) {
        return v == null ? "" : v.trim();
    }
}
