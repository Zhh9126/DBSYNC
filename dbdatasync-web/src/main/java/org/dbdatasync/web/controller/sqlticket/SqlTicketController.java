package org.dbdatasync.web.controller.sqlticket;

import org.dbdatasync.biz.ConnectorService;
import org.dbdatasync.biz.sqlticket.SqlTicket;
import org.dbdatasync.biz.sqlticket.SqlTicketService;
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
import java.util.List;
import java.util.Map;

/**
 * SQL 工单（Wave33）：规范审核、提交、审批/驳回、执行与取消。
 */
@Controller
@RequestMapping("/sql-ticket")
public class SqlTicketController extends BaseController {

    private final Logger logger = LoggerFactory.getLogger(getClass());

    @Resource
    private SqlTicketService sqlTicketService;

    @Resource
    private ConnectorService connectorService;

    @GetMapping("")
    public String index(ModelMap model) {
        model.put("connectors", connectorService.getConnectorAll());
        return "sql-ticket/index";
    }

    @PostMapping("/audit")
    @ResponseBody
    public RestResult audit(HttpServletRequest request) {
        try {
            Map<String, String> params = getParams(request);
            return RestResult.restSuccess(sqlTicketService.audit(params.get("sql")));
        } catch (Exception e) {
            return fail(e);
        }
    }

    @PostMapping("/submit")
    @ResponseBody
    public RestResult submit(HttpServletRequest request) {
        try {
            Map<String, String> params = getParams(request);
            SqlTicket ticket = sqlTicketService.submit(params.get("title"), params.get("connectorId"),
                    params.get("connectorName"), params.get("database"), params.get("sql"),
                    currentOperator(), canOperate());
            return RestResult.restSuccess(ticket);
        } catch (Exception e) {
            return fail(e);
        }
    }

    @PostMapping("/list")
    @ResponseBody
    public RestResult list(HttpServletRequest request) {
        try {
            Map<String, String> params = getParams(request);
            List<SqlTicket> list = sqlTicketService.list(params.get("status"), params.get("keyword"));
            return RestResult.restSuccess(list);
        } catch (Exception e) {
            return fail(e);
        }
    }

    @PostMapping("/get")
    @ResponseBody
    public RestResult get(HttpServletRequest request) {
        try {
            Map<String, String> params = getParams(request);
            return RestResult.restSuccess(sqlTicketService.get(params.get("id")));
        } catch (Exception e) {
            return fail(e);
        }
    }

    @PostMapping("/approve")
    @ResponseBody
    public RestResult approve(HttpServletRequest request) {
        try {
            Map<String, String> params = getParams(request);
            return RestResult.restSuccess(sqlTicketService.approve(params.get("id"), currentOperator(),
                    params.get("comment"), canOperate()));
        } catch (Exception e) {
            return fail(e);
        }
    }

    @PostMapping("/reject")
    @ResponseBody
    public RestResult reject(HttpServletRequest request) {
        try {
            Map<String, String> params = getParams(request);
            return RestResult.restSuccess(sqlTicketService.reject(params.get("id"), currentOperator(),
                    params.get("comment"), canOperate()));
        } catch (Exception e) {
            return fail(e);
        }
    }

    @PostMapping("/execute")
    @ResponseBody
    public RestResult execute(HttpServletRequest request) {
        try {
            Map<String, String> params = getParams(request);
            return RestResult.restSuccess(sqlTicketService.execute(params.get("id"), currentOperator(), canOperate()));
        } catch (Exception e) {
            return fail(e);
        }
    }

    @PostMapping("/cancel")
    @ResponseBody
    public RestResult cancel(HttpServletRequest request) {
        try {
            Map<String, String> params = getParams(request);
            return RestResult.restSuccess(sqlTicketService.cancel(params.get("id"), currentOperator(),
                    isAdmin(), canOperate()));
        } catch (Exception e) {
            return fail(e);
        }
    }

    @PostMapping("/execute-batch")
    @ResponseBody
    public RestResult executeBatch(HttpServletRequest request) {
        try {
            Map<String, String> params = getParams(request);
            return RestResult.restSuccess(sqlTicketService.executeBatch(params.get("ids"),
                    currentOperator(), canOperate()));
        } catch (Exception e) {
            return fail(e);
        }
    }

    @PostMapping("/rollback-preview")
    @ResponseBody
    public RestResult rollbackPreview(HttpServletRequest request) {
        try {
            Map<String, String> params = getParams(request);
            return RestResult.restSuccess(sqlTicketService.buildRollback(params.get("id")));
        } catch (Exception e) {
            return fail(e);
        }
    }

    /**
     * 执行前快照查询（Wave46-B）：读取工单执行前落盘的快照文件（只读接口，viewer 也可查看）。
     */
    @PostMapping("/snapshot")
    @ResponseBody
    public RestResult snapshot(HttpServletRequest request) {
        try {
            Map<String, String> params = getParams(request);
            return RestResult.restSuccess(sqlTicketService.getSnapshot(params.get("id")));
        } catch (Exception e) {
            return fail(e);
        }
    }

    /**
     * 快照一键回滚执行（Wave47-A）：按执行前快照生成并真实执行回滚 SQL，
     * 需 canOperate 且前端 confirmed=true 双重确认。
     */
    @PostMapping("/rollback-execute")
    @ResponseBody
    public RestResult rollbackExecute(HttpServletRequest request) {
        try {
            Map<String, String> params = getParams(request);
            return RestResult.restSuccess(sqlTicketService.rollbackBySnapshot(params.get("id"), currentOperator(),
                    canOperate(), "true".equals(params.get("confirmed"))));
        } catch (Exception e) {
            return fail(e);
        }
    }

    private RestResult fail(Exception e) {
        if (e instanceof SecurityException) {
            return RestResult.restFail(e.getMessage(), 403);
        }
        if (e instanceof IllegalArgumentException || e instanceof IllegalStateException) {
            return RestResult.restFail(e.getMessage(), 400);
        }
        logger.error("sql ticket operation failed", e);
        return RestResult.restFail(e.getMessage() == null ? "SQL 工单操作失败" : e.getMessage());
    }

    private boolean canOperate() {
        return !RbacPolicy.ROLE_VIEWER.equals(currentRole());
    }

    private boolean isAdmin() {
        return RbacPolicy.ROLE_ADMIN.equals(currentRole());
    }

    private String currentRole() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null) {
            return RbacPolicy.ROLE_VIEWER;
        }
        boolean viewer = false;
        for (GrantedAuthority authority : authentication.getAuthorities()) {
            String role = RbacPolicy.normalizeRole(authority.getAuthority());
            if (RbacPolicy.ROLE_ADMIN.equals(role)) {
                return RbacPolicy.ROLE_ADMIN;
            }
            if (RbacPolicy.ROLE_VIEWER.equals(role)) {
                viewer = true;
            }
        }
        return viewer ? RbacPolicy.ROLE_VIEWER : RbacPolicy.ROLE_OPERATOR;
    }

    private String currentOperator() {
        try {
            Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
            if (authentication != null && authentication.isAuthenticated()) {
                return authentication.getName();
            }
        } catch (Exception ignore) {
            // fall through
        }
        return "unknown";
    }
}
