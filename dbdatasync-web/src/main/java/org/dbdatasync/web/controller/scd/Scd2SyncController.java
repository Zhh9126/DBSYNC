/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.web.controller.scd;

import org.dbdatasync.biz.scd.Scd2SyncService;
import org.dbdatasync.biz.vo.RestResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import javax.annotation.Resource;
import javax.servlet.http.HttpServletRequest;

/**
 * Wave191：SCD2 增量拉链端点（写链路）。
 *
 * <p>POST /scd2/sync：源当前快照 vs 目标当前链 hash 对比——变更行封旧链+开新链、
 * 新增行直接开链、源删除行保留历史仅计数。</p>
 *
 * @author DBDataSync
 * @version 2.1.7
 * @date 2026-12-31
 */
@RestController
@RequestMapping("/scd2")
public class Scd2SyncController {

    private final Logger logger = LoggerFactory.getLogger(getClass());

    @Resource
    private Scd2SyncService scd2SyncService;

    /**
     * 增量拉链同步（写链路）：
     * sourceConnectorId/sourceDatabase/sourceSchema/sourceTable/targetConnectorId/targetDatabase/
     * targetTable（可选默认 源表_scd）/keyColumns（必填——逗号分隔业务主键列）。
     */
    @PostMapping("/sync")
    public RestResult sync(HttpServletRequest request) {
        try {
            return RestResult.restSuccess(scd2SyncService.sync(getParams(request)));
        } catch (Exception e) {
            logger.warn("SCD2 增量同步失败: {}", e.getMessage());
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
