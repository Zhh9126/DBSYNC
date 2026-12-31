/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.biz.scd;

import org.junit.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * Wave189：SCD2 执行层纯函数测试——buildPreviewRow（拉链预览行组装）与
 * buildPreviewQuerySql（方言采样 SQL）。
 *
 * @author DBDataSync
 * @version 2.1.7
 * @date 2026-12-31
 */
public class Wave189Scd2ServiceTest {

    @Test
    public void testBuildPreviewRow() {
        Map<String, Object> source = new LinkedHashMap<>();
        source.put("id", 1);
        source.put("name", "alice");
        Map<String, Object> row = Scd2Service.buildPreviewRow(source, "2026-12-31");
        assertEquals(1, row.get("id"));
        assertEquals("alice", row.get("name"));
        assertEquals("2026-12-31", row.get(Scd2Support.VALID_FROM));
        assertEquals("9999-12-31", row.get(Scd2Support.VALID_TO));
        assertEquals(1, row.get(Scd2Support.IS_CURRENT));
        // 源列顺序在前、拉链三列追加在后
        assertEquals("[id, name, valid_from, valid_to, is_current]",
                row.keySet().toString());
    }

    @Test
    public void testBuildPreviewRowNullSource() {
        Map<String, Object> row = Scd2Service.buildPreviewRow(null, "2026-01-01");
        assertEquals(3, row.size());
        assertEquals("9999-12-31", row.get(Scd2Support.VALID_TO));
        assertEquals(1, row.get(Scd2Support.IS_CURRENT));
    }

    @Test
    public void testPreviewQuerySqlMysql() {
        assertEquals("SELECT * FROM `t_user` LIMIT 10",
                Scd2Service.buildPreviewQuerySql("MySQL", "t_user", 10));
    }

    @Test
    public void testPreviewQuerySqlQuoted() {
        assertEquals("SELECT * FROM \"t_user\" LIMIT 20",
                Scd2Service.buildPreviewQuerySql("GaussDB", "t_user", 20));
    }

    @Test
    public void testPreviewQuerySqlOracle() {
        assertEquals("SELECT * FROM (SELECT * FROM \"T_USER\") WHERE ROWNUM <= 5",
                Scd2Service.buildPreviewQuerySql("Oracle", "T_USER", 5));
    }

    @Test
    public void testPreviewQuerySqlLimitFallback() {
        // 非法/非正 limit 回默认 10
        assertEquals("SELECT * FROM `t` LIMIT 10",
                Scd2Service.buildPreviewQuerySql("MySQL", "t", 0));
        assertEquals("SELECT * FROM `t` LIMIT 10",
                Scd2Service.buildPreviewQuerySql("MySQL", "t", -5));
        assertEquals("SELECT * FROM `t` LIMIT 10",
                Scd2Service.buildPreviewQuerySql("MySQL", "t", 99999));
    }
}
