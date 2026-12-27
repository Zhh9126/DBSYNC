package org.dbdatasync.web.controller.sso;

import com.alibaba.fastjson2.JSONObject;
import org.dbdatasync.biz.UserConfigService;
import org.dbdatasync.biz.auditlog.OperationRecorder;
import org.dbdatasync.biz.sso.SsoLoginService;
import org.dbdatasync.biz.vo.RestResult;
import org.dbdatasync.parser.model.UserInfo;
import org.dbdatasync.web.controller.BaseController;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseBody;

import javax.annotation.Resource;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.servlet.http.HttpSession;
import java.net.URLEncoder;
import java.util.UUID;

/**
 * OIDC 单点登录登录闭环（Wave53-A，对标 NineData 企业 SSO 登录）：
 * <ul>
 *   <li>{@code GET /sso/status}：登录页查询单点登录是否启用（不暴露敏感配置）；</li>
 *   <li>{@code GET /sso/authorize}：生成随机 state 存入会话后 302 到 IdP 授权端点；</li>
 *   <li>{@code GET /sso/callback}：校验 state → 换票取用户名 → 本地已开通账号映射 → 建立 Spring Security 会话 → 302 首页。</li>
 * </ul>
 * 三个端点已在 WebAppConfig 中 permitAll；失败统一 302 回 {@code /login.html?ssoError=...} 并在登录页展示原因。
 * 说明：仅允许平台已存在（已开通）的本地账号完成单点登录（按用户名匹配，权限沿用本地角色）。
 */
@Controller
@RequestMapping("/sso")
public class SsoLoginController extends BaseController {

    private static final String SESSION_STATE = "SSO_OIDC_STATE";
    private static final int MAX_ERROR = 160;

    private final Logger logger = LoggerFactory.getLogger(getClass());

    @Resource
    private SsoLoginService ssoLoginService;

    @Resource
    private UserConfigService userConfigService;

    @Resource
    private OperationRecorder operationRecorder;

    /** 登录页查询单点登录入口是否显示（enabled/provider，不含敏感配置）。 */
    @GetMapping("/status")
    @ResponseBody
    public RestResult status() {
        JSONObject out = new JSONObject();
        out.put("enabled", ssoLoginService.enabled());
        out.put("provider", ssoLoginService.provider());
        return RestResult.restSuccess(out);
    }

    /** 发起 OIDC 授权：state 存会话后 302 到 IdP 授权端点。 */
    @GetMapping("/authorize")
    public void authorize(HttpServletRequest request, HttpServletResponse response) throws Exception {
        if (!ssoLoginService.enabled()) {
            fail(response, request, "单点登录未启用或配置不完整");
            return;
        }
        try {
            String redirectUri = callbackUri(request);
            String state = UUID.randomUUID().toString().replace("-", "");
            HttpSession session = request.getSession(true);
            session.setAttribute(SESSION_STATE, state);
            response.sendRedirect(ssoLoginService.buildAuthorizeUrl(state, redirectUri));
        } catch (Exception e) {
            logger.warn("sso authorize failed: {}", e.getMessage());
            fail(response, request, brief(e));
        }
    }

    /** OIDC 回调：state 校验 → 换取用户 → 本地账号映射 → 建立会话 → 跳转首页。 */
    @GetMapping("/callback")
    public void callback(HttpServletRequest request, HttpServletResponse response) throws Exception {
        String code = trim(request.getParameter("code"));
        String state = trim(request.getParameter("state"));
        HttpSession session = request.getSession(false);
        String expected = session == null ? null : (String) session.getAttribute(SESSION_STATE);
        if (session != null) {
            session.removeAttribute(SESSION_STATE);
        }
        if (expected == null || !expected.equals(state)) {
            fail(response, request, "单点登录状态校验失败，请重新发起登录");
            return;
        }
        if (code.isEmpty()) {
            fail(response, request, "授权码缺失");
            return;
        }
        try {
            String username = ssoLoginService.exchangeCodeForUser(code, callbackUri(request));
            UserInfo user = userConfigService.getUserInfo(username);
            if (user == null && ssoLoginService.autoProvision()) {
                // Wave57-A：SSO 自动开通默认角色账号（仅 user/viewer，绝不创建 admin）
                String role = userConfigService.addSsoUser(username, ssoLoginService.defaultRole());
                user = userConfigService.getUserInfo(username);
                if (user != null) {
                    try {
                        operationRecorder.record("CONFIG", "sso", "SSO 自动开通用户", username,
                                "角色=" + role, "SUCCESS");
                    } catch (Exception ignore) {
                        // 审计写入失败不影响登录
                    }
                    logger.info("sso auto provisioned user {} with role {}", username, role);
                }
            }
            if (user == null) {
                logger.warn("sso login rejected, local user not found: {}", username);
                fail(response, request, "单点登录用户未在平台开通：" + username);
                return;
            }
            Authentication authentication = new UsernamePasswordAuthenticationToken(username, null,
                    AuthorityUtils.commaSeparatedStringToAuthorityList(user.getRoleCode()));
            SecurityContext context = SecurityContextHolder.createEmptyContext();
            context.setAuthentication(authentication);
            SecurityContextHolder.setContext(context);
            try {
                request.changeSessionId();
            } catch (Exception ignore) {
                // 容器不支持 changeSessionId 时忽略（会话仍由下面 saveContext 绑定）
            }
            new HttpSessionSecurityContextRepository().saveContext(context, request, response);
            try {
                operationRecorder.record("LOGIN", username, "单点登录", "SSO", "OIDC 单点登录成功", "SUCCESS");
            } catch (Exception ignore) {
                // 审计写入失败不影响登录
            }
            logger.info("sso login success: {}", username);
            response.sendRedirect(request.getContextPath() + "/");
        } catch (Exception e) {
            logger.warn("sso callback failed: {}", e.getMessage());
            fail(response, request, brief(e));
        }
    }

    /** 回调地址：优先配置的 redirectUri，为空时按当前请求推导 scheme://host[:port][ctx]/sso/callback。 */
    private String callbackUri(HttpServletRequest request) {
        String configured = ssoLoginService.configuredRedirectUri();
        if (configured != null && !configured.isEmpty()) {
            return configured;
        }
        String scheme = request.getScheme();
        int port = request.getServerPort();
        StringBuilder sb = new StringBuilder();
        sb.append(scheme).append("://").append(request.getServerName());
        boolean defaultPort = ("http".equalsIgnoreCase(scheme) && port == 80)
                || ("https".equalsIgnoreCase(scheme) && port == 443);
        if (!defaultPort) {
            sb.append(':').append(port);
        }
        sb.append(request.getContextPath()).append("/sso/callback");
        return sb.toString();
    }

    private void fail(HttpServletResponse response, HttpServletRequest request, String message) throws Exception {
        String encoded = URLEncoder.encode(message == null ? "单点登录失败" : message, "UTF-8");
        response.sendRedirect(request.getContextPath() + "/login.html?ssoError=" + encoded);
    }

    private static String brief(Exception e) {
        String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
        return msg.length() > MAX_ERROR ? msg.substring(0, MAX_ERROR) : msg;
    }

    private static String trim(String v) {
        return v == null ? "" : v.trim();
    }
}
