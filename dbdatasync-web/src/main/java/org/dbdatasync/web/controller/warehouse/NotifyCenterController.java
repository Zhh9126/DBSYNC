/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.web.controller.warehouse;

import org.dbdatasync.biz.vo.RestResult;
import org.dbdatasync.biz.warehouse.NotifyCenterService;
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
 * Wave228：数仓统一通知中心端点（通知渠道收敛——质量/追踪/入仓三源通知一体化聚合）。
 *
 * <p>POST /warehouse/notify-center/overview（只读白名单——三源合并通知流 + 来源/级别/仅未读过滤 +
 * 三源统计与播报行）+ POST /warehouse/notify-center/mark-all-read（写——三源 lastReadAt 一次落盘）。</p>
 *
 * @author DBDataSync
 * @version 2.2.2
 * @date 2027-01-02
 */
@RestController
@RequestMapping("/warehouse/notify-center")
public class NotifyCenterController {

    private final Logger logger = LoggerFactory.getLogger(getClass());

    @Resource
    private NotifyCenterService notifyCenterService;

    /** 通知中心总览（只读——source / level / onlyUnread / limit） */
    @PostMapping("/overview")
    public RestResult overview(HttpServletRequest request) {
        try {
            return RestResult.restSuccess(notifyCenterService.overview(getParams(request)));
        } catch (Exception e) {
            logger.warn("通知中心总览查询失败: {}", e.getMessage());
            return RestResult.restFail(e.getMessage());
        }
    }

    /** 通知中心全部标记已读（写——三源 lastReadAt 一次落盘） */
    @PostMapping("/mark-all-read")
    public RestResult markAllRead() {
        try {
            return RestResult.restSuccess(notifyCenterService.markAllRead());
        } catch (Exception e) {
            logger.warn("通知中心全部标记已读失败: {}", e.getMessage());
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
