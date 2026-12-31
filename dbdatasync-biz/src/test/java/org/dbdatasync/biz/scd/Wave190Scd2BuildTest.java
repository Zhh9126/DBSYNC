/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.biz.scd;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;

/**
 * Wave190：SCD2 全量构建纯函数测试——buildInsertArgs（开链参数组装）。
 *
 * @author DBDataSync
 * @version 2.1.7
 * @date 2026-12-31
 */
public class Wave190Scd2BuildTest {

    @Test
    public void testBuildInsertArgs() {
        List<Object> row = Arrays.asList(1, "alice", 100L);
        Object[] args = Scd2BuildService.buildInsertArgs(row, "2026-12-31");
        assertEquals(6, args.length);
        assertEquals(1, args[0]);
        assertEquals("alice", args[1]);
        assertEquals(100L, args[2]);
        assertEquals("2026-12-31", args[3]);
        assertEquals("9999-12-31", args[4]);
        assertEquals(1, args[5]);
    }

    @Test
    public void testBuildInsertArgsEmptyRow() {
        Object[] args = Scd2BuildService.buildInsertArgs(Arrays.asList(), "2026-01-01");
        assertEquals(3, args.length);
        assertEquals("2026-01-01", args[0]);
        assertEquals("9999-12-31", args[1]);
        assertEquals(1, args[2]);
    }

    @Test
    public void testBuildInsertArgsNullRow() {
        Object[] args = Scd2BuildService.buildInsertArgs(null, "2026-01-01");
        assertEquals(3, args.length);
        assertEquals(1, args[2]);
    }

    @Test
    public void testBuildInsertArgsKeepsNullValues() {
        // null 值保位（JDBC setNull 语义——批量插入按原位透传）
        List<Object> row = Arrays.asList(1, null, "x");
        Object[] args = Scd2BuildService.buildInsertArgs(row, "2026-01-01");
        assertEquals(6, args.length);
        assertSame(null, args[1]);
        assertEquals("x", args[2]);
    }
}
