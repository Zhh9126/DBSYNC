/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.biz.scd;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;

/**
 * Wave197：SCD2 build 链路 keyColumns 透传与列定义组装测试。
 *
 * @author DBDataSync
 * @version 2.1.7
 * @date 2026-12-31
 */
public class Wave197Scd2BuildKeyTest {

    @Test
    public void testBuildColumnDefs() {
        List<String> defs = Scd2BuildService.buildColumnDefs(
                Arrays.asList("id", "name", "val"),
                Arrays.asList("INT", "VARCHAR", "BIGINT"));
        assertEquals(Arrays.asList("id INT", "name VARCHAR2(255)", "val BIGINT"), defs);
    }

    @Test
    public void testBuildColumnDefsTypeFallback() {
        // 类型缺失/null 回退 VARCHAR(255)（DDL 语法保底）
        List<String> defs = Scd2BuildService.buildColumnDefs(
                Arrays.asList("id", "name"),
                Arrays.asList(null, " "));
        assertEquals(Arrays.asList("id VARCHAR(255)", "name VARCHAR(255)"), defs);
    }

    @Test
    public void testBuildColumnDefsEmpty() {
        assertEquals(0, Scd2BuildService.buildColumnDefs(null, null).size());
        assertEquals(0, Scd2BuildService.buildColumnDefs(Arrays.asList(), Arrays.asList()).size());
    }

    @Test
    public void testDdlWithColumnDefsAndKeys() {
        // 端到端纯函数：列定义（名+类型）+ keyColumns → 分析端 UNIQUE KEY DDL
        List<String> defs = Scd2BuildService.buildColumnDefs(
                Arrays.asList("id", "name"), Arrays.asList("INT", "VARCHAR"));
        String ddl = Scd2Support.buildScd2Ddl("Doris", "t_scd", defs, Arrays.asList("id"));
        assertTrue(ddl.contains("id INT"));
        assertTrue(ddl.contains("name VARCHAR"));
        assertTrue(ddl.contains("UNIQUE KEY(id)"));
    }

    private static void assertTrue(boolean v) {
        org.junit.Assert.assertTrue(v);
    }
}
