/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.web.controller.warehouse;

import org.dbdatasync.biz.vo.RestResult;
import org.dbdatasync.biz.warehouse.QualityReportService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import javax.annotation.Resource;
import javax.servlet.http.HttpServletRequest;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Wave208：数仓质量报告端点（方向 D 收尾——报告历史与手动全量轮询）。
 *
 * <p>POST /warehouse/quality/reports（只读白名单——报告历史查询）+
 * POST /warehouse/quality/reports/run（只读白名单——手动触发全量质量轮询，
 * 与 /bindings/run 同语义：执行检查不改业务数据）。</p>
 *
 * @author DBDataSync
 * @version 2.1.8
 * @date 2027-01-01
 */
@RestController
@RequestMapping("/warehouse/quality")
public class QualityReportController {

    private final Logger logger = LoggerFactory.getLogger(getClass());

    @Resource
    private QualityReportService qualityReportService;

    /** 报告历史（只读——limit 缺省 20，新 → 旧，附最近一轮 latest） */
    @PostMapping("/reports")
    public RestResult history(HttpServletRequest request) {
        try {
            Map<String, String> params = getParams(request);
            Integer limit = null;
            String raw = params.get("limit");
            if (raw != null && !raw.trim().isEmpty()) {
                try {
                    limit = Integer.parseInt(raw.trim());
                } catch (NumberFormatException e) {
                    limit = null;
                }
            }
            return RestResult.restSuccess(qualityReportService.history(limit));
        } catch (Exception e) {
            logger.warn("质量报告历史查询失败: {}", e.getMessage());
            return RestResult.restFail(e.getMessage());
        }
    }

    /** 手动全量质量轮询（只读执行——与定时调度同路径 runAll，巡检 0.8 段前置手动入口） */
    @PostMapping("/reports/run")
    public RestResult runAll(HttpServletRequest request) {
        try {
            return RestResult.restSuccess(qualityReportService.runAll());
        } catch (Exception e) {
            logger.warn("手动质量轮询失败: {}", e.getMessage());
            return RestResult.restFail(e.getMessage());
        }
    }

    /** 请求参数提取 */
    private Map<String, String> getParams(HttpServletRequest request) {
        Map<String, String> params = new LinkedHashMap<>();
        request.getParameterMap().forEach((k, v) -> params.put(k, v != null && v.length > 0 ? v[0] : ""));
        return params;
    }
}
