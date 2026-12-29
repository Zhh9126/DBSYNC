/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.biz.impl;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

/**
 * Wave119：行数对比计数 SQL 构建（DatabaseSyncServiceImpl.buildCountSql）。
 *
 * <p>覆盖：MySQL 族反引号、其他类型双引号、null 类型兜底双引号。</p>
 *
 * @author DBDataSync
 * @version 2.1.6
 * @date 2026-12-29
 */
public class Wave119RowCountTest {

    @Test
    public void testBuildCountSql() {
        // MySQL 族：反引号
        assertEquals("SELECT COUNT(1) AS cnt FROM `t_order`",
                DatabaseSyncServiceImpl.buildCountSql("MySQL", "t_order"));
        assertEquals("SELECT COUNT(1) AS cnt FROM `t_order`",
                DatabaseSyncServiceImpl.buildCountSql("mysql", "t_order"));
        // 其他：双引号（PG 系/H2/SQLite/Oracle 等）
        assertEquals("SELECT COUNT(1) AS cnt FROM \"T_ORDER\"",
                DatabaseSyncServiceImpl.buildCountSql("PostgreSQL", "T_ORDER"));
        assertEquals("SELECT COUNT(1) AS cnt FROM \"W119_A\"",
                DatabaseSyncServiceImpl.buildCountSql("H2", "W119_A"));
        assertEquals("SELECT COUNT(1) AS cnt FROM \"w119_a\"",
                DatabaseSyncServiceImpl.buildCountSql("SQLite", "w119_a"));
        assertEquals("SELECT COUNT(1) AS cnt FROM \"T_ORDER\"",
                DatabaseSyncServiceImpl.buildCountSql("Oracle", "T_ORDER"));
        // null 类型兜底：双引号
        assertEquals("SELECT COUNT(1) AS cnt FROM \"t\"",
                DatabaseSyncServiceImpl.buildCountSql(null, "t"));
    }
}
