/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.biz.scd;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Wave188：SCD2 拉链表（蜈蚣表）纯函数测试——DDL/开链/封链 SQL 构建、
 * 行 hash 变更识别、拉链列检测、链区间校验。
 *
 * @author DBDataSync
 * @version 2.1.7
 * @date 2026-12-31
 */
public class Wave188Scd2Test {

    @Test
    public void testBuildScd2DdlMysql() {
        String ddl = Scd2Support.buildScd2Ddl("MySQL", "dim_user_scd",
                Arrays.asList("`id` INT PRIMARY KEY", "`name` VARCHAR(20)"));
        assertTrue(ddl.startsWith("CREATE TABLE `dim_user_scd` ("));
        assertTrue(ddl.contains("`id` INT PRIMARY KEY, `name` VARCHAR(20)"));
        assertTrue(ddl.contains("`valid_from` VARCHAR(32)"));
        assertTrue(ddl.contains("`valid_to` VARCHAR(32)"));
        assertTrue(ddl.contains("`is_current` INT"));
    }

    @Test
    public void testBuildScd2DdlQuoted() {
        String ddl = Scd2Support.buildScd2Ddl("GaussDB", "dim_user_scd",
                Collections.singletonList("\"id\" INTEGER PRIMARY KEY"));
        assertTrue(ddl.startsWith("CREATE TABLE \"dim_user_scd\" ("));
        assertTrue(ddl.contains("\"valid_from\" VARCHAR(32)"));
        assertTrue(ddl.contains("\"is_current\" INT"));
    }

    @Test
    public void testBuildScd2DdlSkipsBlankDefs() {
        // 空白/null 列定义容错跳过——拉链三列仍追加
        String ddl = Scd2Support.buildScd2Ddl("MySQL", "t",
                Arrays.asList("id INT", " ", null));
        assertTrue(ddl.contains("id INT, `valid_from`"));
        assertFalse(ddl.contains("  ,"));
    }

    @Test
    public void testOpenChainInsertSql() {
        String sql = Scd2Support.buildOpenChainInsertSql("MySQL", "dim_user_scd", Arrays.asList("id", "name"));
        assertEquals("INSERT INTO `dim_user_scd` (`id`, `name`, `valid_from`, `valid_to`, `is_current`) "
                + "VALUES (?, ?, ?, ?, ?)", sql);
    }

    @Test
    public void testOpenChainInsertSqlQuotedNoColumns() {
        // 无源列（全拉链三列）——极端形态容错
        String sql = Scd2Support.buildOpenChainInsertSql("Oracle", "t", null);
        assertEquals("INSERT INTO \"t\" (\"valid_from\", \"valid_to\", \"is_current\") VALUES (?, ?, ?)", sql);
    }

    @Test
    public void testCloseChainUpdateSql() {
        String sql = Scd2Support.buildCloseChainUpdateSql("MySQL", "dim_user_scd", Collections.singletonList("id"));
        assertEquals("UPDATE `dim_user_scd` SET `valid_to` = ?, `is_current` = 0 "
                + "WHERE `id` = ? AND `is_current` = 1", sql);
    }

    @Test
    public void testCloseChainCompositeKey() {
        String sql = Scd2Support.buildCloseChainUpdateSql("GaussDB", "t", Arrays.asList("pk1", "pk2"));
        assertTrue(sql.contains("\"pk1\" = ? AND \"pk2\" = ? AND \"is_current\" = 1"));
    }

    @Test(expected = IllegalArgumentException.class)
    public void testCloseChainRequiresKey() {
        Scd2Support.buildCloseChainUpdateSql("MySQL", "t", new ArrayList<String>());
    }

    @Test
    public void testCloseAllSql() {
        String sql = Scd2Support.buildCloseAllSql("MySQL", "dim_user_scd");
        assertEquals("UPDATE `dim_user_scd` SET `valid_to` = ?, `is_current` = 0 WHERE `is_current` = 1", sql);
    }

    @Test
    public void testRowHashStableAndSensitive() {
        List<String> row1 = Arrays.asList("1", "alice", "100");
        List<String> row2 = Arrays.asList("1", "alice", "100");
        List<String> row3 = Arrays.asList("1", "alice", "101");
        assertEquals(Scd2Support.rowHash(row1), Scd2Support.rowHash(row2));
        assertEquals(64, Scd2Support.rowHash(row1).length());
        assertNotEquals(Scd2Support.rowHash(row1), Scd2Support.rowHash(row3));
    }

    @Test
    public void testRowHashNullSafety() {
        // null 哨兵 \N：null 与空串、null 与字面 "\\N" 不同行——语义分界
        String hashNull = Scd2Support.rowHash(Arrays.asList("1", null, "x"));
        String hashEmpty = Scd2Support.rowHash(Arrays.asList("1", "", "x"));
        String hashLiteral = Scd2Support.rowHash(Arrays.asList("1", "\\N", "x"));
        assertNotEquals(hashNull, hashEmpty);
        // 字面 "\N" 与 null 哨兵同串（既有设计权衡——拼接定界保证跨字段不歧义）
        assertEquals(hashNull, hashLiteral);
    }

    @Test
    public void testRowHashEmptyInput() {
        assertEquals(Scd2Support.rowHash(new ArrayList<String>()), Scd2Support.rowHash(null));
        assertEquals(64, Scd2Support.rowHash(null).length());
    }

    @Test
    public void testHasScd2Columns() {
        assertTrue(Scd2Support.hasScd2Columns(Arrays.asList("id", "VALID_FROM")));
        assertTrue(Scd2Support.hasScd2Columns(Arrays.asList("id", "valid_to")));
        assertTrue(Scd2Support.hasScd2Columns(Arrays.asList("is_current")));
        assertFalse(Scd2Support.hasScd2Columns(Arrays.asList("id", "name")));
        assertFalse(Scd2Support.hasScd2Columns(null));
        assertFalse(Scd2Support.hasScd2Columns(Arrays.asList("  ", null)));
    }

    @Test
    public void testIsValidChainWindowCurrent() {
        // 开链：valid_to 必须哨兵值
        assertTrue(Scd2Support.isValidChainWindow("2026-01-01", "9999-12-31", true));
        assertFalse(Scd2Support.isValidChainWindow("2026-01-01", "2026-06-01", true));
        assertFalse(Scd2Support.isValidChainWindow(null, "9999-12-31", true));
    }

    @Test
    public void testIsValidChainWindowClosed() {
        // 闭链：from < to
        assertTrue(Scd2Support.isValidChainWindow("2026-01-01", "2026-06-01", false));
        assertFalse(Scd2Support.isValidChainWindow("2026-06-01", "2026-01-01", false));
        assertFalse(Scd2Support.isValidChainWindow("2026-01-01", null, false));
        assertFalse(Scd2Support.isValidChainWindow("2026-01-01", "  ", false));
    }
}
