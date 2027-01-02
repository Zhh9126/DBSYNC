/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.web.controller.warehouse;

import org.dbdatasync.biz.vo.RestResult;
import org.dbdatasync.biz.warehouse.NotifyHubService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import javax.annotation.Resource;
import javax.servlet.http.HttpServletRequest;

/**
 * 通知中心一体化聚合（Wave228——只读：三源通知聚合视图）。
 *
 * @author DBDataSync
 * @version 2.2.1
 * @date 2027-01-02
 */
@RestController
@RequestMapping("/warehouse/notify-hub")
public class NotifyHubController {

    private final Logger logger = LoggerFactory.getLogger(getClass());

    @Resource
    private NotifyHubService notifyHubService;

    /** 通知中心聚合（只读白名单——三源新 → 旧 + 分源计数与未读） */
    @PostMapping("/summary")
    public RestResult summary(HttpServletRequest request) {
        try {
            String limitRaw = request.getParameter("limit");
            Integer limit = limitRaw == null || limitRaw.trim().isEmpty() ? null : Integer.valueOf(limitRaw.trim());
            return RestResult.restSuccess(notifyHubService.summary(limit));
        } catch (Exception e) {
            logger.warn("通知中心聚合查询失败: {}", e.getMessage());
            return RestResult.restFail(e.getMessage());
        }
    }
}
