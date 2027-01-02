/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.web.controller.warehouse;

import org.dbdatasync.biz.vo.RestResult;
import org.dbdatasync.biz.warehouse.SampleCompareService;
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
 * 行级抽样比对（Wave235——只读：两侧同 key 有序取前 N 行逐行逐列比对）；
 * Wave236 增加 /export 差异明细 CSV 导出（只读白名单）；
 * Wave237 增加 /history 比对历史查询 + /history-export 历史 CSV 导出（只读白名单）。
 *
 * @author DBDataSync
 * @version 2.3.0
 * @date 2027-01-02
 */
@RestController
@RequestMapping("/warehouse/sample-compare")
public class SampleCompareController {

    private final Logger logger = LoggerFactory.getLogger(getClass());

    @Resource
    private SampleCompareService sampleCompareService;

    /** 抽样比对（只读白名单——行缺失 + 列值差异 + 汇总统计） */
    @PostMapping("/run")
    public RestResult run(HttpServletRequest request) {
        try {
            return RestResult.restSuccess(sampleCompareService.compare(getParams(request)));
        } catch (Exception e) {
            logger.warn("抽样比对失败: {}", e.getMessage());
            return RestResult.restFail(e.getMessage());
        }
    }

    /** 差异明细导出（Wave236——只读白名单：抽样比对 + 差异明细 CSV 文本） */
    @PostMapping("/export")
    public RestResult export(HttpServletRequest request) {
        try {
            return RestResult.restSuccess(sampleCompareService.compareExport(getParams(request)));
        } catch (Exception e) {
            logger.warn("抽样差异导出失败: {}", e.getMessage());
            return RestResult.restFail(e.getMessage());
        }
    }

    /** 比对历史查询（Wave237——只读白名单：关键词/仅差异/最近 N 条 新→旧） */
    @PostMapping("/history")
    public RestResult history(HttpServletRequest request) {
        try {
            return RestResult.restSuccess(sampleCompareService.history(getParams(request)));
        } catch (Exception e) {
            logger.warn("抽样比对历史查询失败: {}", e.getMessage());
            return RestResult.restFail(e.getMessage());
        }
    }

    /** 历史 CSV 导出（Wave237——只读白名单：历史全量/过滤后 CSV 文本） */
    @PostMapping("/history-export")
    public RestResult historyExport(HttpServletRequest request) {
        try {
            return RestResult.restSuccess(sampleCompareService.historyExport(getParams(request)));
        } catch (Exception e) {
            logger.warn("抽样比对历史导出失败: {}", e.getMessage());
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
