package org.dbdatasync.web.config;

import org.dbdatasync.biz.UserConfigService;
import org.dbdatasync.biz.vo.RestResult;
import org.dbdatasync.common.util.JsonUtil;
import org.dbdatasync.common.util.SHA1Util;
import org.dbdatasync.common.util.StringUtil;
import org.dbdatasync.parser.model.UserInfo;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configuration.WebSecurityConfigurerAdapter;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.web.authentication.AuthenticationFailureHandler;
import org.springframework.security.web.authentication.SavedRequestAwareAuthenticationSuccessHandler;
import org.springframework.security.web.authentication.logout.LogoutSuccessHandler;

import javax.annotation.Resource;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.servlet.http.HttpSessionEvent;
import javax.servlet.http.HttpSessionListener;

import java.io.IOException;
import java.io.PrintWriter;
import java.util.List;

/**
 * @author AE86
 * @version 1.0.0
 * @date 2019/10/23 23:57
 */
@Configuration
@EnableWebSecurity
@ConfigurationProperties(prefix = "dbdatasync.web.security")
public class WebAppConfig extends WebSecurityConfigurerAdapter implements AuthenticationProvider, HttpSessionListener {

    private final Logger logger = LoggerFactory.getLogger(getClass());

    /**
     * 认证地址
     */
    private static final String LOGIN = "/login";

    /**
     * 认证页面
     */
    private static final String LOGIN_PAGE = "/login.html";

    /**
     * 每个帐号允许同时登录会话数, 默认同一个帐号只能在一个地方登录
     */
    private static final int MAXIMUM_SESSIONS = 1;

    @Resource
    private UserConfigService userConfigService;

    /** Wave39-A：操作审计埋点（登录/配置/连接器变更） */
    @Resource
    private org.dbdatasync.biz.auditlog.OperationRecorder operationRecorder;

    /** Wave24：运行期安全策略（RBAC / CSRF 均按严格模式即时生效） */
    @Resource
    private WebSecurityPolicy webSecurityPolicy;

    /** Wave54-B：LDAP 用户登录绑定（本地密码校验失败后，启用 LDAP 时按目录绑定回退） */
    @Resource
    private org.dbdatasync.biz.sso.SsoLdapService ssoLdapService;

    /**
     * 是否重置管理员密码
     */
    private boolean resetPwd;

    /** Wave23 严格安全模式：/actuator/**、/system/** 仅 admin 可访问 */
    private boolean strict;

    /**
     * 登录失败
     *
     * @return
     */
    @Bean
    public AuthenticationFailureHandler loginFailHandler() {
        return (request, response, e) -> {
            write(response, RestResult.restFail(e.getMessage(), 401));
            // Wave54-A：登录失败审计（仅记录尝试用户名与原因，绝不记录密码）
            try {
                String attempted = request.getParameter("username");
                String user = attempted == null || attempted.trim().isEmpty() ? "unknown" : attempted.trim();
                String reason = e.getMessage() == null ? "登录失败" : e.getMessage();
                if (reason.length() > 120) {
                    reason = reason.substring(0, 120);
                }
                operationRecorder.record("LOGIN", user, "登录失败", "控制台", reason, "FAILED");
            } catch (Exception ignore) {
                // 审计失败不影响登录响应
            }
        };
    }

    /**
     * 登录成功
     *
     * @return
     */
    @Bean
    public SavedRequestAwareAuthenticationSuccessHandler loginSuccessHandler() {
        return new SavedRequestAwareAuthenticationSuccessHandler() {

            @Override
            public void onAuthenticationSuccess(HttpServletRequest request, HttpServletResponse response, Authentication authentication) {
                String msg = String.format("%s 登录成功!", authentication.getPrincipal());
                write(response, RestResult.restSuccess(msg));
                logger.info(msg);
                try {
                    operationRecorder.record("LOGIN", String.valueOf(authentication.getPrincipal()), "登录", "控制台", "登录成功", "SUCCESS");
                } catch (Exception ignore) {
                }
            }
        };
    }

    @Bean
    public LogoutSuccessHandler logoutHandler() {
        return (request, response, authentication)-> {
            try {
                String msg = String.format("%s 注销成功!", authentication.getPrincipal());
                write(response, RestResult.restSuccess(msg));
                logger.info(msg);
            } catch (Exception e) {
                write(response, RestResult.restFail(e.getMessage(), 403));
                logger.info("注销失败: {}", e.getMessage());
            }
        };
    }

    @Override
    protected void configure(HttpSecurity http) throws Exception {
        // http.csrf().disable()
        // .authorizeRequests()
        // .anyRequest().permitAll()
        // .and().logout().permitAll();

        // Wave23：严格安全模式改为运行期求值，系统配置页保存后即时生效；
        // 关闭时表达式退化为 isAuthenticated()，与存量部署完全一致。
        String privileged = "isAuthenticated() and (!@webSecurityPolicy.isStrict() "
                + "or hasAnyAuthority('admin','ADMIN','ROLE_ADMIN'))";
        // Wave24：CSRF（仅严格模式下的管理动作）+ RBAC（逐请求按角色矩阵求值）。
        // 严格模式关闭时两者都退化为原有行为，存量页面与 AJAX 请求零影响。
        http.csrf()
                .csrfTokenRepository(org.springframework.security.web.csrf.CookieCsrfTokenRepository.withHttpOnlyFalse())
                .requireCsrfProtectionMatcher(new StrictModeCsrfMatcher(webSecurityPolicy))
                .and()
                .authorizeRequests()
                .antMatchers("/css/**", "/js/**", "/img/**", "/plugins/**", "/index/version.json", "/openapi/**",
                        "/sso/status", "/sso/authorize", "/sso/callback").permitAll()
                .antMatchers("/actuator/**").access(privileged)
                .antMatchers("/system/**", "/user/**").access(privileged)
                .anyRequest().access("@rbacPolicy.check(authentication,request)")
                .and()
                .formLogin().loginProcessingUrl(LOGIN).loginPage(LOGIN_PAGE).successHandler(loginSuccessHandler()).failureHandler(loginFailHandler()).permitAll().and().logout().permitAll()
                .invalidateHttpSession(true).deleteCookies("JSESSIONID").logoutSuccessHandler(logoutHandler()).and().sessionManagement().sessionFixation().migrateSession()
                .maximumSessions(MAXIMUM_SESSIONS);
    }

    @Override
    public Authentication authenticate(Authentication authentication) throws AuthenticationException {
        // 获取表单用户名
        String username = (String) authentication.getPrincipal();
        // 获取表单用户填写的密码
        String password = (String) authentication.getCredentials();
        // Wave54-B：保留原始密码用于 LDAP 绑定校验（本地密码哈希校验仍用 SHA1 摘要）
        String rawPassword = password;
        password = SHA1Util.b64_sha1(password);

        UserInfo userInfo = userConfigService.getUserInfo(username);
        // 重置密码
        if (resetPwd && userInfo != null) {
            UserInfo defUser = userConfigService.getDefaultUser();
            if (StringUtil.equals(defUser.getUsername(), username) && StringUtil.equals(defUser.getPassword(), password)) {
                userInfo.setPassword(password);
                logger.info("重置[{}]密码成功!", username);
            }
        }
        if (null == userInfo) {
            throw new BadCredentialsException("对不起,您输入的帐号或密码错误");
        }
        // 优先 BCrypt 强哈希校验
        boolean match = false;
        if (org.dbdatasync.common.util.SecurePasswordEncoder.isBcryptHash(userInfo.getPasswordHash())
                && org.dbdatasync.common.util.SecurePasswordEncoder.matches(password, userInfo.getPasswordHash())) {
            match = true;
        } else if (StringUtil.equals(userInfo.getPassword(), password)) {
            // 回落旧 SHA1；匹配成功后自动升级为 BCrypt 并持久化，完成平滑迁移
            match = true;
            userInfo.setPasswordHash(org.dbdatasync.common.util.SecurePasswordEncoder.encode(password));
            try {
                userConfigService.upgradePasswordHash(userInfo.getUsername(), userInfo.getPasswordHash());
            } catch (Exception e) {
                logger.warn("升级密码哈希失败(下次登录重试):{}", e.getMessage());
            }
        }
        // Wave54-B：本地密码校验未通过时，若单点登录配置启用了 LDAP，且该用户为平台已开通账号，
        // 则尝试 LDAP 目录绑定校验（用户 DN 搜索 + 用户密码 bind）；成功即为匹配（不写本地密码哈希）。
        if (!match && ssoLdapService != null) {
            try {
                if (ssoLdapService.authenticate(username, rawPassword)) {
                    match = true;
                    logger.info("LDAP 登录绑定成功: {}", username);
                }
            } catch (Exception e) {
                logger.warn("LDAP 登录校验异常: {}", e.getMessage());
            }
        }
        if (!match) {
            throw new BadCredentialsException("对不起,您输入的帐号或密码错误");
        }
        List<GrantedAuthority> authorities = AuthorityUtils.commaSeparatedStringToAuthorityList(userInfo.getRoleCode());
        return new UsernamePasswordAuthenticationToken(username, password, authorities);
    }

    @Override
    public boolean supports(Class<?> aClass) {
        return true;
    }

    @Override
    public void sessionCreated(HttpSessionEvent se) {
        logger.info("创建会话:{}", se.getSession().getId());
        int maxInactiveInterval = se.getSession().getMaxInactiveInterval();
        logger.info(String.valueOf(maxInactiveInterval));
    }

    @Override
    public void sessionDestroyed(HttpSessionEvent se) {
        logger.info("销毁会话:{}", se.getSession().getId());
    }

    /**
     * 响应
     *
     * @param response
     * @param result
     */
    private void write(HttpServletResponse response, RestResult result) {
        PrintWriter out = null;
        try {
            response.setContentType("application/json;charset=utf-8");
            response.setStatus(result.getStatus());
            out = response.getWriter();
            out.write(JsonUtil.objToJson(result));
            out.flush();
        } catch (IOException e) {
            logger.error(e.getMessage());
        } finally {
            if (null != out) {
                out.close();
            }
        }
    }

    public void setResetPwd(boolean resetPwd) {
        this.resetPwd = resetPwd;
    }

    public void setStrict(boolean strict) {
        this.strict = strict;
    }
}