/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.web.controller.warehouse;

import org.dbdatasync.biz.vo.RestResult;
import org.dbdatasync.biz.warehouse.SqlModelService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import javax.annotation.Resource;
import javax.servlet.http.HttpServletRequest;
import java.util.Map;

/**
 * Wave203：dbt 风格 SQL 建模端点（方向 C——编译预览只读）。
 *
 * <p>POST /warehouse/sql-model/compile（只读白名单）：模型 SQL 的 ref 解析预览
 * + 依赖提取 + 物化策略判定——编译产物可复制到 ETL 管道 SQL 节点执行（整合而非另起炉灶）。</p>
 *
 * @author DBDataSync
 * @version 2.1.7
 * @date 2026-12-31
 */
@RestController
@RequestMapping("/warehouse/sql-model")
public class SqlModelController {

    private final Logger logger = LoggerFactory.getLogger(getClass());

    @Resource
    private SqlModelService sqlModelService;

    /**
     * 编译预览（只读）：modelSql 必填；incrementalWhere 可选（增量模型条件）。
     */
    @PostMapping("/compile")
    public RestResult compile(HttpServletRequest request) {
        try {
            return RestResult.restSuccess(sqlModelService.compilePreview(getParams(request)));
        } catch (Exception e) {
            logger.warn("SQL 建模编译失败: {}", e.getMessage());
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
