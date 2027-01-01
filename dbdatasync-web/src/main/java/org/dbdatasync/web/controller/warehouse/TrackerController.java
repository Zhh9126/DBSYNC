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
 * <p>Wave219：定时轮询配置 / 轮次历史 / 保存配置 / 立即执行一轮；Wave220：变更通知配置 / 通知历史 /
 * 标记已读 / 追踪通知 webhook 配置与测试。</p>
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

    /** Wave220：变更通知配置与最近通知（只读——配置 + 未读 + 类型计数 + webhook 视图 + 播报行） */
    @PostMapping("/notify-config")
    public RestResult notifyConfig() {
        try {
            return RestResult.restSuccess(trackerService.notifyConfig());
        } catch (Exception e) {
            logger.warn("追踪变更通知配置查询失败: {}", e.getMessage());
            return RestResult.restFail(e.getMessage());
        }
    }

    /** Wave220：变更通知历史（只读——type 过滤 DATA_CHANGE / CHANGE_SETTLED + limit 缺省 20 · 上限 100） */
    @PostMapping("/notify-history")
    public RestResult notifyHistory(HttpServletRequest request) {
        try {
            return RestResult.restSuccess(trackerService.notifyHistory(getParams(request)));
        } catch (Exception e) {
            logger.warn("追踪变更通知历史查询失败: {}", e.getMessage());
            return RestResult.restFail(e.getMessage());
        }
    }

    /** Wave220：追踪通知 webhook 配置查询（只读——secret 脱敏） */
    @PostMapping("/notify-webhook/list")
    public RestResult notifyWebhookList() {
        try {
            return RestResult.restSuccess(trackerService.notifyWebhookList());
        } catch (Exception e) {
            logger.warn("追踪通知 webhook 配置查询失败: {}", e.getMessage());
            return RestResult.restFail(e.getMessage());
        }
    }

    /** Wave220：保存变更通知配置（写——enabled / cooldownRounds） */
    @PostMapping("/notify-save")
    public RestResult notifySave(HttpServletRequest request) {
        try {
            return RestResult.restSuccess(trackerService.notifySave(getParams(request)));
        } catch (Exception e) {
            logger.warn("追踪变更通知配置保存失败: {}", e.getMessage());
            return RestResult.restFail(e.getMessage());
        }
    }

    /** Wave220：标记变更通知全部已读（写——lastReadAt 落盘） */
    @PostMapping("/notify-mark-read")
    public RestResult notifyMarkRead() {
        try {
            return RestResult.restSuccess(trackerService.notifyMarkRead());
        } catch (Exception e) {
            logger.warn("追踪变更通知标记已读失败: {}", e.getMessage());
            return RestResult.restFail(e.getMessage());
        }
    }

    /** Wave220：保存追踪通知 webhook 配置（写——URL/超时/重试/类型/secret） */
    @PostMapping("/notify-webhook/save")
    public RestResult notifyWebhookSave(HttpServletRequest request) {
        try {
            return RestResult.restSuccess(trackerService.notifyWebhookSave(getParams(request)));
        } catch (Exception e) {
            logger.warn("追踪通知 webhook 配置保存失败: {}", e.getMessage());
            return RestResult.restFail(e.getMessage());
        }
    }

    /** Wave220：删除追踪通知 webhook 配置（写） */
    @PostMapping("/notify-webhook/remove")
    public RestResult notifyWebhookRemove() {
        try {
            return RestResult.restSuccess(trackerService.notifyWebhookRemove());
        } catch (Exception e) {
            logger.warn("追踪通知 webhook 配置删除失败: {}", e.getMessage());
            return RestResult.restFail(e.getMessage());
        }
    }

    /** Wave220：追踪通知 webhook 投递测试（写——真实投递测试载荷） */
    @PostMapping("/notify-webhook/test")
    public RestResult notifyWebhookTest() {
        try {
            return RestResult.restSuccess(trackerService.notifyWebhookTest());
        } catch (Exception e) {
            logger.warn("追踪通知 webhook 投递测试失败: {}", e.getMessage());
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
