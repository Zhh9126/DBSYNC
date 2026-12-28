package org.dbdatasync.web.controller.index;

import org.dbdatasync.biz.ConnectorService;
import org.dbdatasync.biz.connector.ConnectorCapabilityService;
import org.dbdatasync.biz.vo.RestResult;
import org.dbdatasync.web.controller.BaseController;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Controller;
import org.springframework.ui.ModelMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;

import javax.annotation.Resource;
import javax.servlet.http.HttpServletRequest;

import java.util.Map;

@Controller
@RequestMapping("/connector")
public class ConnectorController extends BaseController {

    /** Wave40-A：操作审计埋点（连接器写操作） */
    @Resource
    private org.dbdatasync.biz.auditlog.OperationRecorder operationRecorder;

    private void auditConnectorAction(String action, Map<String, String> params, String target, String result) {
        try {
            String name = target;
            if ((name == null || name.trim().isEmpty()) && params != null) {
                name = params.get("name");
            }
            String operator = "unknown";
            org.springframework.security.core.Authentication auth =
                    org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
            if (auth != null && auth.isAuthenticated()) {
                operator = String.valueOf(auth.getPrincipal());
            }
            operationRecorder.record("CONNECTOR", operator, "连接器变更",
                    name == null || name.trim().isEmpty() ? "unknown" : name,
                    action + (result == null || result.trim().isEmpty() ? "" : "：" + result), "SUCCESS");
        } catch (Exception ignore) {
        }
    }

    private final Logger logger = LoggerFactory.getLogger(getClass());

    @Resource
    private ConnectorService connectorService;

    @Resource
    private ConnectorCapabilityService connectorCapabilityService;

    /**
     * Wave78：数据库支持能力矩阵（只读，加入 RBAC 白名单）：24 个库型的源 / 目标 / 全量 / 增量 /
     * 结构能力与运行时 SPI 注册交叉校验（matrixOnly 与 noMatrix 均应为空）。
     */
    @PostMapping("/capability")
    @ResponseBody
    public RestResult capability() {
        try {
            return RestResult.restSuccess(connectorCapabilityService.matrix());
        } catch (Exception e) {
            logger.error("数据库能力矩阵查询失败", e);
            return RestResult.restFail("数据库能力矩阵查询失败：" + e.getMessage());
        }
    }

    @GetMapping("/list")
    public String pageList(HttpServletRequest request, ModelMap model) {
        return "connector/list";
    }

    @GetMapping("/page/add")
    public String pageAdd(HttpServletRequest request, ModelMap model) {
        model.put("connectorTypes", connectorService.getConnectorTypeAll());
        return "connector/add";
    }

    @GetMapping("/page/add{page}")
    public String page(HttpServletRequest request, ModelMap model, @PathVariable("page") String page) {
        return "connector/add" + page;
    }

    @GetMapping("/page/edit")
    public String pageEdit(HttpServletRequest request, ModelMap model, String id) {
        model.put("connector", connectorService.getConnector(id));
        return "connector/edit";
    }

    @PostMapping("/search")
    @ResponseBody
    public RestResult search(HttpServletRequest request) {
        try {
            Map<String, String> params = getParams(request);
            return RestResult.restSuccess(connectorService.search(params));
        } catch (Exception e) {
            logger.error(e.getLocalizedMessage(), e);
            return RestResult.restFail(e.getMessage());
        }
    }

    @PostMapping("/copy")
    @ResponseBody
    public RestResult add(@RequestParam("id") String id) {
        try {
            return RestResult.restSuccess(connectorService.copy(id));
        } catch (Exception e) {
            logger.error(e.getLocalizedMessage(), e);
            return RestResult.restFail(e.getMessage());
        }
    }

    @PostMapping("/add")
    @ResponseBody
    public RestResult add(HttpServletRequest request) {
        try {
            Map<String, String> params = getParams(request);
            String result = connectorService.add(params);
            auditConnectorAction("新增连接器", params, null, result);
            return RestResult.restSuccess(result);
        } catch (Exception e) {
            logger.error(e.getLocalizedMessage(), e);
            return RestResult.restFail(e.getMessage());
        }
    }

    @PostMapping("/edit")
    @ResponseBody
    public RestResult edit(HttpServletRequest request) {
        try {
            Map<String, String> params = getParams(request);
            String result = connectorService.edit(params);
            auditConnectorAction("编辑连接器", params, null, result);
            return RestResult.restSuccess(result);
        } catch (Exception e) {
            logger.error(e.getLocalizedMessage(), e);
            return RestResult.restFail(e.getMessage());
        }
    }

    @GetMapping("/get")
    @ResponseBody
    public RestResult get(HttpServletRequest request, String id) {
        try {
            return RestResult.restSuccess(connectorService.getConnector(id));
        } catch (Exception e) {
            logger.error(e.getLocalizedMessage(), e);
            return RestResult.restFail(e.getMessage());
        }
    }

    @PostMapping("/remove")
    @ResponseBody
    public RestResult remove(HttpServletRequest request, @RequestParam(value = "id") String id) {
        try {
            String result = connectorService.remove(id);
            auditConnectorAction("删除连接器", null, id, result);
            return RestResult.restSuccess(result);
        } catch (Exception e) {
            logger.error(e.getLocalizedMessage(), e);
            return RestResult.restFail(e.getMessage());
        }
    }

    @GetMapping(value = "/getPosition")
    @ResponseBody
    public RestResult getPosition(@RequestParam(value = "id") String id) {
        try {
            return RestResult.restSuccess(connectorService.getPosition(id));
        } catch (Exception e) {
            logger.error(e.getLocalizedMessage(), e);
            return RestResult.restFail(e.getMessage());
        }
    }

    @PostMapping("/test")
    @ResponseBody
    public RestResult test(@RequestParam(value = "id") String id) {
        try {
            boolean isAlive = connectorService.isAlive(id);
            if (isAlive) {
                return RestResult.restSuccess("连接测试成功");
            } else {
                return RestResult.restFail("连接测试失败");
            }
        } catch (Exception e) {
            logger.error(e.getLocalizedMessage(), e);
            return RestResult.restFail(e.getMessage());
        }
    }

    @RequestMapping("/getDatabase")
    @ResponseBody
    public RestResult getDatabase(String id) {
        try {
            return RestResult.restSuccess(connectorService.getDatabase(id));
        } catch (Exception e) {
            logger.error(e.getLocalizedMessage(), e);
            return RestResult.restFail(e.getMessage());
        }
    }

    @RequestMapping("/getSchema")
    @ResponseBody
    public RestResult getSchema(String id, String database) {
        try {
            return RestResult.restSuccess(connectorService.getSchema(id, database));
        } catch (Exception e) {
            logger.error(e.getLocalizedMessage(), e);
            return RestResult.restFail(e.getMessage());
        }
    }
}
