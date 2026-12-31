/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.web.controller.warehouse;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;

/**
 * Wave200：数仓分层管理页（方向 B 前端——模型目录一站式）。
 *
 * <p>页面路由 GET /warehouse/index（与 JSON API 同前缀不同方法——
 * 页面 GET /warehouse/index 与 API POST /warehouse/layers|models/* 无冲突）。</p>
 *
 * @author DBDataSync
 * @version 2.1.7
 * @date 2026-12-31
 */
@Controller
@RequestMapping("/warehouse")
public class WarehousePageController {

    /**
     * 数仓分层管理页：四层定义 + 模型登记/查询/删除一站式。
     */
    @GetMapping("/index")
    public String index() {
        return "warehouse/index";
    }
}
