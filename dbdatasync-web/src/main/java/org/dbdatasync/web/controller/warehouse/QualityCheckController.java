/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.web.controller.warehouse;

import org.dbdatasync.biz.vo.RestResult;
import org.dbdatasync.biz.warehouse.QualityCheckService;
import org.dbdatasync.biz.warehouse.QualityRuleRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import javax.annotation.Resource;
import javax.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Map;

/**
 * Wave206：数仓数据质量端点（方向 D——只读检查）。
 *
 * <p>POST /warehouse/quality/templates（规则模板清单）+ POST /warehouse/quality/run
 * （表级四规则一次执行——统计查询 + 纯函数评估，均只读白名单）。</p>
 *
 * @author DBDataSync
 * @version 2.1.7
 * @date 2027-01-01
 */
@RestController
@RequestMapping("/warehouse/quality")
public class QualityCheckController {

    private final Logger logger = LoggerFactory.getLogger(getClass());

    @Resource
    private QualityCheckService qualityCheckService;

    /** 规则模板清单（只读——四类规则/默认阈值/说明） */
    @PostMapping("/templates")
    public RestResult templates() {
        try {
            List<Map<String, Object>> templates = QualityRuleRegistry.TEMPLATES;
            return RestResult.restSuccess(templates);
        } catch (Exception e) {
            logger.warn("质量规则模板查询失败: {}", e.getMessage());
            return RestResult.restFail(e.getMessage());
        }
    }

    /**
     * 质量检查执行（只读）：connectorId/database/schema/table 必填；column 目标列；
     * enumValues 逗号分隔；nullThreshold/invalidThreshold/driftPct 阈值；baseline 行数基线。
     */
    @PostMapping("/run")
    public RestResult run(HttpServletRequest request) {
        try {
            return RestResult.restSuccess(qualityCheckService.check(getParams(request)));
        } catch (Exception e) {
            logger.warn("质量检查失败: {}", e.getMessage());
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
