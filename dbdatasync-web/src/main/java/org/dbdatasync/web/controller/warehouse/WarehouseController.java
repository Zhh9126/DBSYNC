/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.web.controller.warehouse;

import org.dbdatasync.biz.vo.RestResult;
import org.dbdatasync.biz.warehouse.WarehouseModelService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import javax.annotation.Resource;
import javax.servlet.http.HttpServletRequest;
import java.util.Map;

/**
 * Wave198：数仓分层建模端点（方向 B——层注册 + 模型目录）。
 *
 * <p>POST /warehouse/layers（只读——层定义）+ /warehouse/models/list（只读——目录查询）
 * + /warehouse/models/save（写——模型登记 upsert）+ /warehouse/models/remove（写——删除）。</p>
 *
 * @author DBDataSync
 * @version 2.1.7
 * @date 2026-12-31
 */
@RestController
@RequestMapping("/warehouse")
public class WarehouseController {

    private final Logger logger = LoggerFactory.getLogger(getClass());

    @Resource
    private WarehouseModelService warehouseModelService;

    /**
     * 层定义（只读）：ODS/DWD/DWS/ADS 四层（码/名/表前缀/描述/顺序）。
     */
    @PostMapping("/layers")
    public RestResult layers() {
        try {
            return RestResult.restSuccess(warehouseModelService.layers());
        } catch (Exception e) {
            logger.warn("数仓层定义查询失败: {}", e.getMessage());
            return RestResult.restFail(e.getMessage());
        }
    }

    /**
     * 模型目录查询（只读）：layerCode 过滤（层视图）+ searchKey 模糊（模型名/表名/主题域）。
     */
    @PostMapping("/models/list")
    public RestResult list(HttpServletRequest request) {
        try {
            return RestResult.restSuccess(warehouseModelService.list(getParams(request)));
        } catch (Exception e) {
            logger.warn("数仓模型目录查询失败: {}", e.getMessage());
            return RestResult.restFail(e.getMessage());
        }
    }

    /**
     * 模型登记（写，upsert by id）：modelName/layerCode/tableName 必填（命名规范校验）；
     * description/topic 可选。
     */
    @PostMapping("/models/save")
    public RestResult save(HttpServletRequest request) {
        try {
            return RestResult.restSuccess(warehouseModelService.save(getParams(request)));
        } catch (Exception e) {
            logger.warn("数仓模型登记失败: {}", e.getMessage());
            return RestResult.restFail(e.getMessage());
        }
    }

    /**
     * 模型删除（写，by id）。
     */
    @PostMapping("/models/remove")
    public RestResult remove(HttpServletRequest request) {
        try {
            Map<String, String> params = getParams(request);
            return RestResult.restSuccess(warehouseModelService.remove(params.get("id")));
        } catch (Exception e) {
            logger.warn("数仓模型删除失败: {}", e.getMessage());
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
