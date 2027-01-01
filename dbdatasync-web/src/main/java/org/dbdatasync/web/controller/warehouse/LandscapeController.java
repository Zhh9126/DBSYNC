/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.web.controller.warehouse;

import org.dbdatasync.biz.vo.RestResult;
import org.dbdatasync.biz.warehouse.LandscapeService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import javax.annotation.Resource;

/**
 * 数仓能力全景（Wave217——只读）：六域规模与最近状态聚合视图。
 *
 * @author DBDataSync
 * @version 2.2.1
 * @date 2027-01-02
 */
@RestController
@RequestMapping("/warehouse/landscape")
public class LandscapeController {

    private final Logger logger = LoggerFactory.getLogger(getClass());

    @Resource
    private LandscapeService landscapeService;

    /** 数仓能力全景（只读白名单——六域 + 播报行） */
    @PostMapping("/summary")
    public RestResult summary() {
        try {
            return RestResult.restSuccess(landscapeService.landscape());
        } catch (Exception e) {
            logger.warn("数仓全景查询失败: {}", e.getMessage());
            return RestResult.restFail(e.getMessage());
        }
    }
}
