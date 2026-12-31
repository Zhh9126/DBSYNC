/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.web.controller.scd;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;

/**
 * Wave193：SCD2 拉链管理页（阶段 6 前端——数仓分层入口）。
 *
 * <p>页面路由 GET /scd2/index（与 JSON API 的 @RestController 同前缀不同方法——
 * 页面 GET /scd2/index 与 API POST /scd2/preview|ddl|build|sync 无冲突）。</p>
 *
 * @author DBDataSync
 * @version 2.1.7
 * @date 2026-12-31
 */
@Controller
@RequestMapping("/scd2")
public class Scd2PageController {

    /**
     * 拉链管理页：预览 / 生成 DDL / 全量构建 / 增量同步一站式。
     */
    @GetMapping("/index")
    public String index() {
        return "scd2/index";
    }
}
