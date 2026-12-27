package org.dbdatasync.web.controller.transform;

import org.dbdatasync.biz.transform.TransformTemplateService;
import org.dbdatasync.biz.vo.RestResult;
import org.dbdatasync.web.config.RbacPolicy;
import org.dbdatasync.web.controller.BaseController;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.*;

import javax.annotation.Resource;
import javax.servlet.http.HttpServletRequest;
import java.util.Map;

/** 结构转换模板（Wave37-B）：字段类型映射与转换规则的持久化维护与内置建议。 */
@Controller
@RequestMapping("/transform-template")
public class TransformTemplateController extends BaseController {
    private final Logger logger = LoggerFactory.getLogger(getClass());
    @Resource private TransformTemplateService transformTemplateService;

    /** 页面（doLoader 片段）："" 与 "/list" 均渲染模板列表页，页面本身无需额外模型数据。 */
    @GetMapping({"", "/list"})
    public String index() {
        return "transform-template/index";
    }

    @PostMapping("/list") @ResponseBody
    public RestResult list() {
        return RestResult.restSuccess(transformTemplateService.list());
    }

    @PostMapping("/get") @ResponseBody
    public RestResult get(HttpServletRequest request) {
        return run(() -> transformTemplateService.get(getParams(request).get("id")));
    }

    @PostMapping("/save") @ResponseBody
    public RestResult save(HttpServletRequest request) {
        return run(() -> transformTemplateService.save(getParams(request), canOperate()));
    }

    @PostMapping("/remove") @ResponseBody
    public RestResult remove(HttpServletRequest request) {
        return run(() -> {
            transformTemplateService.remove(getParams(request).get("id"), canOperate());
            return "removed";
        });
    }

    @PostMapping("/preview") @ResponseBody
    public RestResult preview(HttpServletRequest request) {
        return run(() -> {
            Map<String, String> params = getParams(request);
            return transformTemplateService.preview(params.get("sourceType"), params.get("targetType"));
        });
    }

    /** 应用预览（Wave38-A）：按模板匹配任务字段类型生成 matched/unmatched 报告，只读不修改任务数据。 */
    @PostMapping("/apply") @ResponseBody
    public RestResult apply(HttpServletRequest request) {
        return run(() -> transformTemplateService.apply(getParams(request)));
    }

    /** 应用确认写入（Wave39-B）：把匹配字段的模板转换配置写入任务字段转换列表，失败降级返回 export 配置。 */
    @PostMapping("/apply-commit") @ResponseBody
    public RestResult applyCommit(HttpServletRequest request) {
        return run(() -> transformTemplateService.applyCommit(getParams(request), canOperate()));
    }

    private interface Action { Object exec(); }

    private RestResult run(Action a) {
        try {
            return RestResult.restSuccess(a.exec());
        } catch (SecurityException e) {
            return RestResult.restFail(e.getMessage(), 403);
        } catch (IllegalArgumentException | IllegalStateException e) {
            return RestResult.restFail(e.getMessage(), 400);
        } catch (Exception e) {
            logger.error("transform template error", e);
            return RestResult.restFail(e.getMessage() == null ? "结构转换模板操作失败" : e.getMessage());
        }
    }

    private boolean canOperate() {
        return !RbacPolicy.ROLE_VIEWER.equals(role());
    }

    private String role() {
        Authentication a = SecurityContextHolder.getContext().getAuthentication();
        if (a == null) return RbacPolicy.ROLE_VIEWER;
        boolean viewer = false;
        for (GrantedAuthority g : a.getAuthorities()) {
            String r = RbacPolicy.normalizeRole(g.getAuthority());
            if (RbacPolicy.ROLE_ADMIN.equals(r)) return RbacPolicy.ROLE_ADMIN;
            if (RbacPolicy.ROLE_VIEWER.equals(r)) viewer = true;
        }
        return viewer ? RbacPolicy.ROLE_VIEWER : RbacPolicy.ROLE_OPERATOR;
    }
}
