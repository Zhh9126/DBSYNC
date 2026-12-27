package org.dbdatasync.web.controller.sqlconsole;

import org.dbdatasync.biz.ConnectorService;
import org.dbdatasync.biz.sqlconsole.SqlConsoleManager;
import org.dbdatasync.biz.sqlconsole.SqlConsoleResult;
import org.dbdatasync.biz.vo.RestResult;
import org.dbdatasync.web.controller.BaseController;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.Authentication;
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
 * SQL 控制台（Wave32）：只读 SQL 执行与执行历史。
 */
@Controller
@RequestMapping("/sql-console")
public class SqlConsoleController extends BaseController {

    private final Logger logger = LoggerFactory.getLogger(getClass());

    @Resource
    private SqlConsoleManager sqlConsoleManager;

    @Resource
    private ConnectorService connectorService;

    @GetMapping("")
    public String index(ModelMap model) {
        model.put("connectors", connectorService.getConnectorAll());
        return "sql-console/index";
    }

    @PostMapping("/execute")
    @ResponseBody
    public RestResult execute(HttpServletRequest request) {
        try {
            Map<String, String> params = getParams(request);
            String connectorId = params.get("connectorId");
            String sql = params.get("sql");
            int maxRows = parseInt(params.get("maxRows"), 0);
            int timeoutSeconds = parseInt(params.get("timeoutSeconds"), 0);
            SqlConsoleResult result = sqlConsoleManager.execute(connectorId, sql, maxRows, timeoutSeconds, currentOperator());
            return RestResult.restSuccess(result);
        } catch (IllegalArgumentException e) {
            return RestResult.restFail(e.getMessage(), 400);
        } catch (Exception e) {
            logger.error("sql console execute failed", e);
            return RestResult.restFail(e.getMessage() == null ? "SQL 执行失败" : e.getMessage());
        }
    }

    @PostMapping("/history")
    @ResponseBody
    public RestResult history(HttpServletRequest request) {
        Map<String, String> params = getParams(request);
        int limit = parseInt(params.get("limit"), 20);
        return RestResult.restSuccess(sqlConsoleManager.history(limit));
    }

    private static int parseInt(String raw, int defaultValue) {
        if (raw == null || raw.trim().isEmpty()) {
            return defaultValue;
        }
        try {
            return Integer.parseInt(raw.trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("数值参数格式非法：" + raw);
        }
    }

    private static String currentOperator() {
        try {
            Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
            if (authentication != null && authentication.isAuthenticated()) {
                return authentication.getName();
            }
        } catch (Exception ignore) {
            // fall through
        }
        return "anonymous";
    }
}
