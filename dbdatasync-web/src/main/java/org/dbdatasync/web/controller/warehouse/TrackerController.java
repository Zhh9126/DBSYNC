/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.web.controller.warehouse;

import org.dbdatasync.biz.vo.RestResult;
import org.dbdatasync.biz.warehouse.TrackerService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import javax.annotation.Resource;
import javax.servlet.http.HttpServletRequest;
import java.util.Map;

/**
 * 表数据追踪（Wave218——对标数据管理平台「数据追踪」：表级行数与结构变化审计）。
 *
 * @author DBDataSync
 * @version 2.2.1
 * @date 2027-01-02
 */
@RestController
@RequestMapping("/warehouse/tracker")
public class TrackerController {

    private final Logger logger = LoggerFactory.getLogger(getClass());

    @Resource
    private TrackerService trackerService;

    /** 追踪目标列表（只读——目标 + 每目标快照数与最近快照） */
    @PostMapping("/list")
    public RestResult list() {
        try {
            return RestResult.restSuccess(trackerService.list());
        } catch (Exception e) {
            logger.warn("表数据追踪目标查询失败: {}", e.getMessage());
            return RestResult.restFail(e.getMessage());
        }
    }

    /** 快照历史（只读——快照列表 + 相邻差异链） */
    @PostMapping("/history")
    public RestResult history(HttpServletRequest request) {
        try {
            return RestResult.restSuccess(trackerService.history(getParams(request)));
        } catch (Exception e) {
            logger.warn("表数据追踪历史查询失败: {}", e.getMessage());
            return RestResult.restFail(e.getMessage());
        }
    }

    /** 添加追踪目标（写——校验 + 目标键 upsert） */
    @PostMapping("/add")
    public RestResult add(HttpServletRequest request) {
        try {
            return RestResult.restSuccess(trackerService.add(getParams(request)));
        } catch (Exception e) {
            logger.warn("表数据追踪目标添加失败: {}", e.getMessage());
            return RestResult.restFail(e.getMessage());
        }
    }

    /** 删除追踪目标（写——目标与快照一并移除） */
    @PostMapping("/remove")
    public RestResult remove(HttpServletRequest request) {
        try {
            return RestResult.restSuccess(trackerService.remove(getParams(request)));
        } catch (Exception e) {
            logger.warn("表数据追踪目标删除失败: {}", e.getMessage());
            return RestResult.restFail(e.getMessage());
        }
    }

    /** 采集快照（写——JDBC COUNT + 列清单 → 差异对比） */
    @PostMapping("/snapshot")
    public RestResult snapshot(HttpServletRequest request) {
        try {
            return RestResult.restSuccess(trackerService.snapshot(getParams(request)));
        } catch (Exception e) {
            logger.warn("表数据追踪快照采集失败: {}", e.getMessage());
            return RestResult.restFail(e.getMessage());
        }
    }

    /** Wave219：定时轮询配置与最近轮次（只读——配置 + 到期判定 + 轮次摘要 + 播报行） */
    @PostMapping("/schedule")
    public RestResult schedule() {
        try {
            return RestResult.restSuccess(trackerService.schedule());
        } catch (Exception e) {
            logger.warn("表数据追踪定时轮询配置查询失败: {}", e.getMessage());
            return RestResult.restFail(e.getMessage());
        }
    }

    /** Wave219：轮询轮次历史（只读——onlyChanges 过滤 + limit） */
    @PostMapping("/schedule-runs")
    public RestResult scheduleRuns(HttpServletRequest request) {
        try {
            return RestResult.restSuccess(trackerService.scheduleRuns(getParams(request)));
        } catch (Exception e) {
            logger.warn("表数据追踪轮询历史查询失败: {}", e.getMessage());
            return RestResult.restFail(e.getMessage());
        }
    }

    /** Wave219：保存定时轮询配置（写——enabled / intervalMinutes / targetKeys） */
    @PostMapping("/schedule-save")
    public RestResult scheduleSave(HttpServletRequest request) {
        try {
            return RestResult.restSuccess(trackerService.scheduleSave(getParams(request)));
        } catch (Exception e) {
            logger.warn("表数据追踪定时轮询配置保存失败: {}", e.getMessage());
            return RestResult.restFail(e.getMessage());
        }
    }

    /** Wave219：立即执行一轮轮询采集（写——手动触发，trigger=manual） */
    @PostMapping("/schedule-run")
    public RestResult scheduleRun() {
        try {
            return RestResult.restSuccess(trackerService.scheduleRun("manual"));
        } catch (Exception e) {
            logger.warn("表数据追踪轮询采集失败: {}", e.getMessage());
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
