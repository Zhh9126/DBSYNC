package org.dbdatasync.web.controller.sqloptimize;

import org.dbdatasync.biz.ConnectorService;
import org.dbdatasync.biz.sqloptimize.SqlOptimizeService;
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

/** SQL 优化建议（Wave39-C / Wave42-C）：规则引擎审查 + EXPLAIN 执行计划分析，纯内存计算无存储。 */
@Controller
@RequestMapping("/sql-optimize")
public class SqlOptimizeController extends BaseController {

    private final Logger logger = LoggerFactory.getLogger(getClass());

    @Resource
    private SqlOptimizeService sqlOptimizeService;

    @Resource
    private ConnectorService connectorService;

    /** 页面（doLoader 片段）：" " 与 "/index" 均渲染审查页；connectors 供执行计划选择数据源。 */
    @GetMapping({ "", "/index" })
    public String index(ModelMap model) {
        model.put("connectors", connectorService.getConnectorAll());
        return "sqloptimize/index";
    }

    @PostMapping("/suggest") @ResponseBody
    public RestResult suggest(HttpServletRequest request) {
        return run(() -> sqlOptimizeService.suggest(getParams(request).get("sql")));
    }

    /** Wave42-C：EXPLAIN 执行计划分析（仅 SELECT / WITH），需选择数据源连接器。 */
    @PostMapping("/explain") @ResponseBody
    public RestResult explain(HttpServletRequest request) {
        Map<String, String> params = getParams(request);
        return run(() -> sqlOptimizeService.explain(params.get("connectorId"), params.get("sql")));
    }

    private interface Action { Object exec(); }

    private RestResult run(Action a) {
        try {
            return RestResult.restSuccess(a.exec());
        } catch (IllegalArgumentException | IllegalStateException e) {
            return RestResult.restFail(e.getMessage(), 400);
        } catch (Exception e) {
            logger.error("sql optimize error", e);
            return RestResult.restFail(e.getMessage() == null ? "SQL 分析失败" : e.getMessage());
        }
    }
}
