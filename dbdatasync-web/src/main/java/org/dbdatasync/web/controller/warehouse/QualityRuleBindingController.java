/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.web.controller.warehouse;

import org.dbdatasync.biz.vo.RestResult;
import org.dbdatasync.biz.warehouse.QualityRuleBindingService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import javax.annotation.Resource;
import javax.servlet.http.HttpServletRequest;
import java.util.Map;

/**
 * Wave207：数仓质量规则绑定端点（模型级规则配置）。
 *
 * <p>POST /warehouse/quality/bindings（只读——绑定清单）+ /warehouse/quality/bindings/run
 * （只读——模型级质量报告：按绑定逐条执行）+ /bindings/save + /bindings/remove（写）。</p>
 *
 * @author DBDataSync
 * @version 2.1.7
 * @date 2027-01-01
 */
@RestController
@RequestMapping("/warehouse/quality")
public class QualityRuleBindingController {

    private final Logger logger = LoggerFactory.getLogger(getClass());

    @Resource
    private QualityRuleBindingService qualityRuleBindingService;

    /** 绑定清单（只读——modelId 可选过滤） */
    @PostMapping("/bindings")
    public RestResult list(HttpServletRequest request) {
        try {
            return RestResult.restSuccess(qualityRuleBindingService.list(getParams(request)));
        } catch (Exception e) {
            logger.warn("质量规则绑定查询失败: {}", e.getMessage());
            return RestResult.restFail(e.getMessage());
        }
    }

    /** 绑定登记（写，upsert by id）：modelId + ruleCode 必填 */
    @PostMapping("/bindings/save")
    public RestResult save(HttpServletRequest request) {
        try {
            return RestResult.restSuccess(qualityRuleBindingService.bind(getParams(request)));
        } catch (Exception e) {
            logger.warn("质量规则绑定登记失败: {}", e.getMessage());
            return RestResult.restFail(e.getMessage());
        }
    }

    /** 绑定删除（写，by id） */
    @PostMapping("/bindings/remove")
    public RestResult remove(HttpServletRequest request) {
        try {
            Map<String, String> params = getParams(request);
            return RestResult.restSuccess(qualityRuleBindingService.remove(params.get("id")));
        } catch (Exception e) {
            logger.warn("质量规则绑定删除失败: {}", e.getMessage());
            return RestResult.restFail(e.getMessage());
        }
    }

    /**
     * 模型级质量报告（只读）：按该模型全部绑定逐条执行。
     * 参数：modelId + connectorId + database + schema。
     */
    @PostMapping("/bindings/run")
    public RestResult runForModel(HttpServletRequest request) {
        try {
            Map<String, String> params = getParams(request);
            return RestResult.restSuccess(qualityRuleBindingService.runForModel(
                    params.get("modelId"), params.get("connectorId"),
                    params.get("database"), params.get("schema")));
        } catch (Exception e) {
            logger.warn("模型级质量报告失败: {}", e.getMessage());
            return RestResult.restFail(e.getMessage());
        }
    }

    /** 请求参数提取 */
    private Map<String, String> getParams(HttpServletRequest request) {
        Map<String, String> params = new java.util.LinkedHashMap<>();
        request.getParameterMap().forEach((k, v) -> params.put(k, v != null && v.length > 0 ? v[0] : ""));
        return params;
    }
}
