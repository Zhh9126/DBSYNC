/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.web.controller.warehouse;

import org.dbdatasync.biz.vo.RestResult;
import org.dbdatasync.biz.warehouse.IngestOpsService;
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
 * Wave214：入仓链路运维端点（数仓方向 F——入仓任务延迟监控 / 告警 / 异常恢复对接巡检）。
 *
 * <p>POST /warehouse/ingest-ops/list|status|history（只读白名单——监控项目录 / 实时状态评估 /
 * 巡检历史）+ /save|remove|run（写——监控项保存与删除、执行一轮入仓运维巡检落盘）。</p>
 *
 * @author DBDataSync
 * @version 2.2.1
 * @date 2027-01-02
 */
@RestController
@RequestMapping("/warehouse/ingest-ops")
public class IngestOpsController {

    private final Logger logger = LoggerFactory.getLogger(getClass());

    @Resource
    private IngestOpsService ingestOpsService;

    /** 入仓监控项目录（只读——keyword 可选过滤 + 汇总） */
    @PostMapping("/list")
    public RestResult list(HttpServletRequest request) {
        try {
            return RestResult.restSuccess(ingestOpsService.list(getParams(request)));
        } catch (Exception e) {
            logger.warn("入仓监控项目录查询失败: {}", e.getMessage());
            return RestResult.restFail(e.getMessage());
        }
    }

    /** 入仓链路运维状态（只读——延迟定级 + 告警/异常恢复判定，巡检 0.85 段与页面共用） */
    @PostMapping("/status")
    public RestResult status(HttpServletRequest request) {
        try {
            return RestResult.restSuccess(ingestOpsService.status(getParams(request)));
        } catch (Exception e) {
            logger.warn("入仓链路运维状态评估失败: {}", e.getMessage());
            return RestResult.restFail(e.getMessage());
        }
    }

    /** 入仓监控项保存（写，upsert by 任务ID优先 / 任务名忽略大小写） */
    @PostMapping("/save")
    public RestResult save(HttpServletRequest request) {
        try {
            return RestResult.restSuccess(ingestOpsService.save(getParams(request)));
        } catch (Exception e) {
            logger.warn("入仓监控项保存失败: {}", e.getMessage());
            return RestResult.restFail(e.getMessage());
        }
    }

    /** 入仓监控项删除（写，by id） */
    @PostMapping("/remove")
    public RestResult remove(HttpServletRequest request) {
        try {
            return RestResult.restSuccess(ingestOpsService.remove(getParams(request).get("id")));
        } catch (Exception e) {
            logger.warn("入仓监控项删除失败: {}", e.getMessage());
            return RestResult.restFail(e.getMessage());
        }
    }

    /** 执行一轮入仓链路运维巡检（写——评估 + 告警/恢复判定 + 历史落盘） */
    @PostMapping("/run")
    public RestResult run(HttpServletRequest request) {
        try {
            return RestResult.restSuccess(ingestOpsService.run());
        } catch (Exception e) {
            logger.warn("入仓链路运维巡检执行失败: {}", e.getMessage());
            return RestResult.restFail(e.getMessage());
        }
    }

    /** 入仓运维巡检历史（只读——新 → 旧 + taskName 可选过滤） */
    @PostMapping("/history")
    public RestResult history(HttpServletRequest request) {
        try {
            return RestResult.restSuccess(ingestOpsService.history(getParams(request)));
        } catch (Exception e) {
            logger.warn("入仓运维巡检历史查询失败: {}", e.getMessage());
            return RestResult.restFail(e.getMessage());
        }
    }

    /**
     * 标记全部通知已读（写——Wave215）：lastReadAt = 当前时间戳。
     */
    @PostMapping("/mark-read")
    public RestResult markRead() {
        try {
            return RestResult.restSuccess(ingestOpsService.markRead());
        } catch (Exception e) {
            return RestResult.restFail(e.getMessage());
        }
    }

    /** Wave216：通知 webhook 投递配置（只读——secret 脱敏） */
    @PostMapping("/webhook/list")
    public RestResult webhookList() {
        try {
            return RestResult.restSuccess(ingestOpsService.webhookList());
        } catch (Exception e) {
            logger.warn("webhook 配置查询失败: {}", e.getMessage());
            return RestResult.restFail(e.getMessage());
        }
    }

    /** Wave216：webhook 配置保存（写——归一校验 + enabled 开关） */
    @PostMapping("/webhook/save")
    public RestResult webhookSave(HttpServletRequest request) {
        try {
            return RestResult.restSuccess(ingestOpsService.webhookSave(getParams(request)));
        } catch (Exception e) {
            logger.warn("webhook 配置保存失败: {}", e.getMessage());
            return RestResult.restFail(e.getMessage());
        }
    }

    /** Wave216：webhook 配置删除（写） */
    @PostMapping("/webhook/remove")
    public RestResult webhookRemove() {
        try {
            return RestResult.restSuccess(ingestOpsService.webhookRemove());
        } catch (Exception e) {
            logger.warn("webhook 配置删除失败: {}", e.getMessage());
            return RestResult.restFail(e.getMessage());
        }
    }

    /** Wave216：webhook 连通性测试（写——真实投递测试载荷返回投递结果） */
    @PostMapping("/webhook/test")
    public RestResult webhookTest() {
        try {
            return RestResult.restSuccess(ingestOpsService.webhookTest());
        } catch (Exception e) {
            logger.warn("webhook 测试失败: {}", e.getMessage());
            return RestResult.restFail(e.getMessage());
        }
    }

    /** Wave215：入仓告警通知记录（只读——新 → 旧 + type 可选过滤 + 类型计数） */
    @PostMapping("/notifications")
    public RestResult notifications(HttpServletRequest request) {
        try {
            return RestResult.restSuccess(ingestOpsService.notifications(getParams(request)));
        } catch (Exception e) {
            logger.warn("入仓告警通知记录查询失败: {}", e.getMessage());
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
