/**
 * DBDataSync Copyright 2020-2024 All Rights Reserved.
 */
package org.dbdatasync.web.controller.schemacompare;

import org.dbdatasync.biz.ConnectorService;
import org.dbdatasync.biz.schemacompare.SchemaCompareService;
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

/** 结构对比（Wave45-A）：源/目标数据源表与列结构差异报告与 DDL 建议预览，纯查询无写操作。 */
@Controller
@RequestMapping("/schema-compare")
public class SchemaCompareController extends BaseController {

    private final Logger logger = LoggerFactory.getLogger(getClass());

    @Resource
    private SchemaCompareService schemaCompareService;

    @Resource
    private ConnectorService connectorService;

    /** 页面（doLoader 片段）："" 与 "/index" 均渲染结构对比页；connectors 供选择源/目标数据源。 */
    @GetMapping({ "", "/index" })
    public String index(ModelMap model) {
        model.put("connectors", connectorService.getConnectorAll());
        return "schemacompare/index";
    }

    @PostMapping("/compare") @ResponseBody
    public RestResult compare(HttpServletRequest request) {
        return run(() -> schemaCompareService.compare(getParams(request)));
    }

    private interface Action { Object exec(); }

    private RestResult run(Action a) {
        try {
            return RestResult.restSuccess(a.exec());
        } catch (IllegalArgumentException | IllegalStateException e) {
            return RestResult.restFail(e.getMessage(), 400);
        } catch (Exception e) {
            logger.error("schema compare error", e);
            return RestResult.restFail(e.getMessage() == null ? "结构对比失败" : e.getMessage());
        }
    }
}
