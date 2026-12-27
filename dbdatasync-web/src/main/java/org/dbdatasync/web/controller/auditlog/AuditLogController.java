package org.dbdatasync.web.controller.auditlog;

import org.dbdatasync.biz.auditlog.AuditQueryService;
import org.dbdatasync.biz.vo.RestResult;
import org.dbdatasync.web.controller.BaseController;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Controller;
import org.springframework.ui.ModelMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseBody;

import javax.annotation.Resource;
import javax.servlet.http.HttpServletRequest;
import java.util.Map;

/** 操作审计查询中心（Wave38-C）：统一查询 ETL 运行与 SQL 工单操作记录。 */
@Controller
@RequestMapping("/audit-log")
public class AuditLogController extends BaseController {

    private final Logger logger = LoggerFactory.getLogger(getClass());

    @Resource
    private AuditQueryService auditQueryService;

    @GetMapping({ "", "/list" })
    public String index(ModelMap model) {
        return "auditlog/index";
    }

    @PostMapping("/query") @ResponseBody
    public RestResult query(HttpServletRequest request) {
        try {
            Map<String, String> params = getParams(request);
            return RestResult.restSuccess(auditQueryService.query(params));
        } catch (Exception e) {
            logger.warn("操作审计查询失败：{}", e.getMessage());
            return RestResult.restFail("操作审计查询失败：" + e.getMessage());
        }
    }
}
