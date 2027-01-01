/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.web.controller.warehouse;

import org.dbdatasync.biz.vo.RestResult;
import org.dbdatasync.biz.warehouse.Scd2MaterialService;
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
 * Wave213：SCD2 物化选项端点（数仓方向 F——DWD 层拉链物化与 SQL 建模对接）。
 *
 * <p>POST /warehouse/scd2-material/list|plan|history（只读白名单——目录/物化计划/执行历史）+
 * /save|remove|execute（写——选项保存/删除与拉链引擎执行物化）。</p>
 *
 * @author DBDataSync
 * @version 2.2.1
 * @date 2027-01-02
 */
@RestController
@RequestMapping("/warehouse/scd2-material")
public class Scd2MaterialController {

    private final Logger logger = LoggerFactory.getLogger(getClass());

    @Resource
    private Scd2MaterialService scd2MaterialService;

    /** 物化选项目录（只读——strategy/keyword 可选过滤 + 汇总） */
    @PostMapping("/list")
    public RestResult list(HttpServletRequest request) {
        try {
            return RestResult.restSuccess(scd2MaterialService.list(getParams(request)));
        } catch (Exception e) {
            logger.warn("SCD2 物化选项目录查询失败: {}", e.getMessage());
            return RestResult.restFail(e.getMessage());
        }
    }

    /** SCD2 物化选项保存（写，upsert by 模型名忽略大小写） */
    @PostMapping("/save")
    public RestResult save(HttpServletRequest request) {
        try {
            return RestResult.restSuccess(scd2MaterialService.save(getParams(request)));
        } catch (Exception e) {
            logger.warn("SCD2 物化选项保存失败: {}", e.getMessage());
            return RestResult.restFail(e.getMessage());
        }
    }

    /** SCD2 物化选项删除（写，by id） */
    @PostMapping("/remove")
    public RestResult remove(HttpServletRequest request) {
        try {
            return RestResult.restSuccess(scd2MaterialService.remove(getParams(request).get("id")));
        } catch (Exception e) {
            logger.warn("SCD2 物化选项删除失败: {}", e.getMessage());
            return RestResult.restFail(e.getMessage());
        }
    }

    /** 物化计划（只读——拉链引擎入参 + DDL 骨架 + SQL 模型编译预览） */
    @PostMapping("/plan")
    public RestResult plan(HttpServletRequest request) {
        try {
            return RestResult.restSuccess(scd2MaterialService.plan(getParams(request)));
        } catch (Exception e) {
            logger.warn("SCD2 物化计划生成失败: {}", e.getMessage());
            return RestResult.restFail(e.getMessage());
        }
    }

    /** SCD2 物化执行（写——调用既有拉链引擎 fresh/rebuild/sync + 执行历史落盘） */
    @PostMapping("/execute")
    public RestResult execute(HttpServletRequest request) {
        try {
            return RestResult.restSuccess(scd2MaterialService.execute(getParams(request)));
        } catch (Exception e) {
            logger.warn("SCD2 物化执行失败: {}", e.getMessage());
            return RestResult.restFail(e.getMessage());
        }
    }

    /** 物化执行历史（只读——新 → 旧 + modelName 可选过滤） */
    @PostMapping("/history")
    public RestResult history(HttpServletRequest request) {
        try {
            return RestResult.restSuccess(scd2MaterialService.history(getParams(request)));
        } catch (Exception e) {
            logger.warn("SCD2 物化执行历史查询失败: {}", e.getMessage());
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
