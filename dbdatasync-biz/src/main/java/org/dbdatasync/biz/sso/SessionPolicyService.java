package org.dbdatasync.biz.sso;

import com.alibaba.fastjson2.JSONObject;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Locale;

/**
 * 会话与安全策略只读摘要服务（Wave64，对标 NineData 企业安全策略可观测）：
 * 汇总服务端会话超时（{@code server.servlet.session.timeout}，支持裸秒数或 ms/s/m/h/d 后缀，
 * 解析失败回退 1800）、会话固定防护（migrateSession）与 CSRF 启用状态，以及当前单点登录状态
 * （enabled / provider / autoProvision / defaultRole）。
 * 说明：最大并发会话数与严格模式运行时开关由 Web 控制层合并
 * （WebAppConfig.MAXIMUM_SESSIONS、WebSecurityPolicy.isStrict）。
 */
@Component("sessionPolicyService")
public class SessionPolicyService {

    public static final int DEFAULT_SESSION_TIMEOUT_SECONDS = 1800;

    private final SsoLoginService ssoLoginService;
    private final String sessionTimeoutRaw;

    @Autowired
    public SessionPolicyService(SsoLoginService ssoLoginService,
                                @Value("${server.servlet.session.timeout:1800}") String sessionTimeout) {
        this.ssoLoginService = ssoLoginService;
        this.sessionTimeoutRaw = sessionTimeout == null ? "" : sessionTimeout.trim();
    }

    /** 会话与安全策略摘要（不含最大并发会话与严格模式，由控制层补充）。 */
    public JSONObject policy() {
        JSONObject out = new JSONObject();
        out.put("sessionTimeoutSeconds", parseTimeoutSeconds(sessionTimeoutRaw));
        out.put("sessionTimeoutRaw", sessionTimeoutRaw);
        out.put("sessionFixation", "migrateSession");
        out.put("csrfEnabled", true);
        out.put("ssoEnabled", ssoLoginService.enabled());
        out.put("ssoProvider", ssoLoginService.provider());
        out.put("autoProvision", ssoLoginService.autoProvision());
        out.put("defaultRole", ssoLoginService.defaultRole());
        return out;
    }

    /** 会话超时解析为秒：裸数字按秒；ms/s/m/h/d 后缀；空或非法回退 DEFAULT_SESSION_TIMEOUT_SECONDS。 */
    public static int parseTimeoutSeconds(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return DEFAULT_SESSION_TIMEOUT_SECONDS;
        }
        String v = raw.trim().toLowerCase(Locale.ROOT);
        try {
            if (v.endsWith("ms")) {
                return (int) (Long.parseLong(v.substring(0, v.length() - 2)) / 1000L);
            }
            if (v.endsWith("s")) {
                return Integer.parseInt(v.substring(0, v.length() - 1));
            }
            if (v.endsWith("m")) {
                return Integer.parseInt(v.substring(0, v.length() - 1)) * 60;
            }
            if (v.endsWith("h")) {
                return Integer.parseInt(v.substring(0, v.length() - 1)) * 3600;
            }
            if (v.endsWith("d")) {
                return Integer.parseInt(v.substring(0, v.length() - 1)) * 86400;
            }
            return Integer.parseInt(v);
        } catch (Exception e) {
            return DEFAULT_SESSION_TIMEOUT_SECONDS;
        }
    }
}
