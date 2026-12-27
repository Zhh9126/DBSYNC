package org.dbdatasync.web.controller.etl;

import org.dbdatasync.biz.etl.EtlNoticeQueryService;
import org.dbdatasync.biz.vo.RestResult;
import org.dbdatasync.web.config.RbacPolicy;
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

/** ETL 通知中心（Wave41-A）：查询展示 Wave40-C 通知节点落盘的发送记录。 */
@Controller
@RequestMapping("/etl-notice")
public class EtlNoticeController extends BaseController {

    private final Logger logger = LoggerFactory.getLogger(getClass());

    @Resource
    private EtlNoticeQueryService etlNoticeQueryService;

    @GetMapping({ "", "/list" })
    public String index(ModelMap model) {
        return "etl-notice/index";
    }

    @PostMapping("/list") @ResponseBody
    public RestResult list(HttpServletRequest request) {
        Map<String, String> params = getParams(request);
        return RestResult.restSuccess(etlNoticeQueryService.list(params.get("receiver"), parseLimit(params.get("limit"))));
    }

    @PostMapping("/clear") @ResponseBody
    public RestResult clear() {
        return run(() -> etlNoticeQueryService.clear(canOperate()));
    }

    private int parseLimit(String raw) {
        if (raw != null && !raw.trim().isEmpty()) {
            try {
                return Integer.parseInt(raw.trim());
            } catch (NumberFormatException ignore) {
            }
        }
        return 50;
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
            logger.error("etl notice error", e);
            return RestResult.restFail(e.getMessage() == null ? "通知操作失败" : e.getMessage());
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
