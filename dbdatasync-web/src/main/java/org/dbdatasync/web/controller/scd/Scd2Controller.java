/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.web.controller.scd;

import com.alibaba.fastjson2.JSONObject;
import org.dbdatasync.biz.scd.Scd2Service;
import org.dbdatasync.biz.vo.RestResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.bind.annotation.RestController;

import javax.annotation.Resource;
import javax.servlet.http.HttpServletRequest;
import java.util.Map;

/**
 * Wave189：SCD2 拉链表（蜈蚣表）只读端点——预览与 DDL 生成。
 *
 * <p>数仓分层（贴源层 ODS → DWD 清洗）能力入口：预览源表拉链形态、
 * 生成目标拉链表 DDL（写链路构建/增量由后续阶段交付）。</p>
 *
 * @author DBDataSync
 * @version 2.1.7
 * @date 2026-12-31
 */
@RestController
@RequestMapping("/scd2")
public class Scd2Controller {

    private final Logger logger = LoggerFactory.getLogger(getClass());

    @Resource
    private Scd2Service scd2Service;

    /**
     * 拉链形态预览（只读）：源表样本行 + 模拟拉链三列（首批全开链）。
     * 参数：connectorId/database/schema/table/limit（默认 10，上限 200）。
     */
    @PostMapping("/preview")
    @ResponseBody
    public RestResult preview(HttpServletRequest request) {
        try {
            return RestResult.restSuccess(scd2Service.preview(getParams(request)));
        } catch (Exception e) {
            logger.warn("SCD2 预览失败: {}", e.getMessage());
            return RestResult.restFail(e.getMessage());
        }
    }

    /**
     * 目标拉链表 DDL 生成（只读）：源表元数据列 → 蜈蚣形态 DDL。
     * 参数：connectorId/database/schema/table/targetTable（可选，默认 表名_scd）。
     */
    @PostMapping("/ddl")
    @ResponseBody
    public RestResult ddl(HttpServletRequest request) {
        try {
            return RestResult.restSuccess(scd2Service.ddl(getParams(request)));
        } catch (Exception e) {
            logger.warn("SCD2 DDL 生成失败: {}", e.getMessage());
            return RestResult.restFail(e.getMessage());
        }
    }

    /** 请求参数提取（application/x-www-form-urlencoded） */
    private Map<String, String> getParams(HttpServletRequest request) {
        Map<String, String> params = new java.util.LinkedHashMap<>();
        request.getParameterMap().forEach((k, v) -> params.put(k, v != null && v.length > 0 ? v[0] : ""));
        return params;
    }
}
