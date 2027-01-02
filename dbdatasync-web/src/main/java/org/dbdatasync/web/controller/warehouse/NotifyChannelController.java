/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.web.controller.warehouse;

import org.dbdatasync.biz.vo.RestResult;
import org.dbdatasync.biz.warehouse.NotifyChannelService;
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
 * Wave229：数仓通知渠道统一配置端点（webhook 渠道收敛——三源独立配置归一总览 + 统一渠道配置 + 连通测试）。
 *
 * <p>POST /warehouse/notify-channel/overview（只读白名单——三渠道视图 + 生效配置 + 统一配置脱敏视图 + 播报行）
 * + POST /warehouse/notify-channel/unified-save | unified-remove | test（写 3 端点）。</p>
 *
 * @author DBDataSync
 * @version 2.2.3
 * @date 2027-01-02
 */
@RestController
@RequestMapping("/warehouse/notify-channel")
public class NotifyChannelController {

    private final Logger logger = LoggerFactory.getLogger(getClass());

    @Resource
    private NotifyChannelService notifyChannelService;

    /** 通知渠道总览（只读） */
    @PostMapping("/overview")
    public RestResult overview() {
        try {
            return RestResult.restSuccess(notifyChannelService.overview());
        } catch (Exception e) {
            logger.warn("通知渠道总览查询失败: {}", e.getMessage());
            return RestResult.restFail(e.getMessage());
        }
    }

    /** 统一渠道配置保存（写） */
    @PostMapping("/unified-save")
    public RestResult unifiedSave(HttpServletRequest request) {
        try {
            return RestResult.restSuccess(notifyChannelService.unifiedSave(getParams(request)));
        } catch (Exception e) {
            logger.warn("通知渠道统一配置保存失败: {}", e.getMessage());
            return RestResult.restFail(e.getMessage());
        }
    }

    /** 统一渠道配置删除（写） */
    @PostMapping("/unified-remove")
    public RestResult unifiedRemove() {
        try {
            return RestResult.restSuccess(notifyChannelService.unifiedRemove());
        } catch (Exception e) {
            logger.warn("通知渠道统一配置删除失败: {}", e.getMessage());
            return RestResult.restFail(e.getMessage());
        }
    }

    /** 渠道连通测试（写——真实 HTTP 投递测试载荷） */
    @PostMapping("/test")
    public RestResult test(HttpServletRequest request) {
        try {
            return RestResult.restSuccess(notifyChannelService.test(getParams(request)));
        } catch (Exception e) {
            logger.warn("通知渠道连通测试失败: {}", e.getMessage());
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
