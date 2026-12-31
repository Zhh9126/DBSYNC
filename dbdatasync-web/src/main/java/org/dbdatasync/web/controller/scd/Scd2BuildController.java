/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.web.controller.scd;

import org.dbdatasync.biz.scd.Scd2BuildService;
import org.dbdatasync.biz.vo.RestResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import javax.annotation.Resource;
import javax.servlet.http.HttpServletRequest;

/**
 * Wave190：SCD2 全量构建执行端点（写链路）。
 *
 * <p>POST /scd2/build：源全量 → 目标拉链表首批全开链（建表/封全重开/批量开链）。
 * 写端点（不在只读白名单——走默认鉴权）。</p>
 *
 * @author DBDataSync
 * @version 2.1.7
 * @date 2026-12-31
 */
@RestController
@RequestMapping("/scd2")
public class Scd2BuildController {

    private final Logger logger = LoggerFactory.getLogger(getClass());

    @Resource
    private Scd2BuildService scd2BuildService;

    /**
     * 全量构建（写链路）：
     * sourceConnectorId/sourceDatabase/sourceSchema/sourceTable/targetConnectorId/targetDatabase/
     * targetTable（可选默认 源表_scd）/rebuild（可选 1=封全重开）。
     */
    @PostMapping("/build")
    public RestResult build(HttpServletRequest request) {
        try {
            return RestResult.restSuccess(scd2BuildService.build(getParams(request)));
        } catch (Exception e) {
            logger.warn("SCD2 构建失败: {}", e.getMessage());
            return RestResult.restFail(e.getMessage());
        }
    }

    /** 请求参数提取（application/x-www-form-urlencoded） */
    private java.util.Map<String, String> getParams(HttpServletRequest request) {
        java.util.Map<String, String> params = new java.util.LinkedHashMap<>();
        request.getParameterMap().forEach((k, v) -> params.put(k, v != null && v.length > 0 ? v[0] : ""));
        return params;
    }
}
