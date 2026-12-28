package org.dbdatasync.web.controller.sso;

import com.alibaba.fastjson2.JSONObject;
import org.dbdatasync.biz.sso.SessionPolicyService;
import org.dbdatasync.biz.sso.SsoConfigService;
import org.dbdatasync.biz.vo.RestResult;
import org.dbdatasync.web.config.RbacPolicy;
import org.dbdatasync.web.config.WebAppConfig;
import org.dbdatasync.web.config.WebSecurityPolicy;
import org.dbdatasync.web.controller.BaseController;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Controller;
import org.springframework.ui.ModelMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseBody;

import javax.annotation.Resource;
import javax.servlet.http.HttpServletRequest;
import java.util.Map;

/**
 * 单点登录配置（Wave52-B，对标 NineData 企业 SSO/LDAP 集成）：
 * {@code GET /sso-config} 配置页面；{@code POST /sso-config/get} 查询（脱敏，只读白名单）；
 * {@code POST /sso-config/save} 保存（非只读角色）；{@code POST /sso-config/test} 连接测试。
 */
@Controller
@RequestMapping("/sso-config")
public class SsoConfigController extends BaseController {

    private final Logger logger = LoggerFactory.getLogger(getClass());

    @Resource
    private SsoConfigService ssoConfigService;

    @Resource
    private SessionPolicyService sessionPolicyService;

    @Resource
    private WebSecurityPolicy webSecurityPolicy;

    @GetMapping({ "", "/index" })
    public String index(ModelMap model) {
        return "ssoconfig/index";
    }

    @PostMapping("/get")
    @ResponseBody
    public RestResult get() {
        return run(() -> ssoConfigService.get());
    }

    @PostMapping("/save")
    @ResponseBody
    public RestResult save(HttpServletRequest request) {
        Map<String, String> params = getParams(request);
        return run(() -> ssoConfigService.save(params, canOperate()));
    }

    @PostMapping("/test")
    @ResponseBody
    public RestResult test() {
        return run(() -> ssoConfigService.test());
    }

    /**
     * 会话与安全策略只读摘要（Wave64-B，已加入 RBAC 白名单）：
     * 会话超时（秒/原始值）、最大并发会话、会话固定防护、CSRF、严格模式、单点登录与自动开通状态。
     */
    @PostMapping("/session-policy")
    @ResponseBody
    public RestResult sessionPolicy() {
        try {
            JSONObject p = sessionPolicyService.policy();
            p.put("strictMode", webSecurityPolicy.isStrict());
            p.put("maxConcurrentSessions", WebAppConfig.MAXIMUM_SESSIONS);
            return RestResult.restSuccess(p);
        } catch (Exception e) {
            logger.error("session policy query failed", e);
            return RestResult.restFail("会话与安全策略查询失败：" + e.getMessage());
        }
    }

    private interface Action {
        Object exec();
    }

    private RestResult run(Action a) {
        try {
            return RestResult.restSuccess(a.exec());
        } catch (SecurityException e) {
            return RestResult.restFail(e.getMessage(), 403);
        } catch (IllegalArgumentException | IllegalStateException e) {
            return RestResult.restFail(e.getMessage(), 400);
        } catch (Exception e) {
            logger.error("sso config error", e);
            return RestResult.restFail(e.getMessage() == null ? "单点登录配置操作失败" : e.getMessage());
        }
    }

    private boolean canOperate() {
        return !RbacPolicy.ROLE_VIEWER.equals(role());
    }

    private String role() {
        Authentication a = SecurityContextHolder.getContext().getAuthentication();
        if (a == null) {
            return RbacPolicy.ROLE_VIEWER;
        }
        boolean viewer = false;
        for (GrantedAuthority g : a.getAuthorities()) {
            String r = RbacPolicy.normalizeRole(g.getAuthority());
            if (RbacPolicy.ROLE_ADMIN.equals(r)) {
                return RbacPolicy.ROLE_ADMIN;
            }
            if (RbacPolicy.ROLE_VIEWER.equals(r)) {
                viewer = true;
            }
        }
        return viewer ? RbacPolicy.ROLE_VIEWER : RbacPolicy.ROLE_OPERATOR;
    }
}
