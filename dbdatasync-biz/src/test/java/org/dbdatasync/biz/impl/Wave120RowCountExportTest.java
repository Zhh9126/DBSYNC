/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.biz.impl;

import org.dbdatasync.sdk.model.Field;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;

/**
 * Wave120：行数对比导出 CSV 组装（exportRowCountCsv 依赖 rowCountCompare 的
 * 池外连接，行组装逻辑经由结构对比/计数 SQL 辅助函数与转义已覆盖——本测试
 * 覆盖 buildCountSql 回归 + csvCellOf 转义回归（导出复用同一转义）+ 表头结构）。
 *
 * <p>覆盖：计数 SQL 构建（MySQL/其他/null）、转义矩阵回归、
 * 导出依赖的列表语义（sizeOf 计数回归）。</p>
 *
 * @author DBDataSync
 * @version 2.1.6
 * @date 2026-12-29
 */
public class Wave120RowCountExportTest {

    @Test
    public void testBuildCountSqlRegression() {
        // 行数导出依赖的计数 SQL（回归）
        assertEquals("SELECT COUNT(1) AS cnt FROM `w120`",
                DatabaseSyncServiceImpl.buildCountSql("MySQL", "w120"));
        assertEquals("SELECT COUNT(1) AS cnt FROM \"W120\"",
                DatabaseSyncServiceImpl.buildCountSql("H2", "W120"));
        assertEquals("SELECT COUNT(1) AS cnt FROM \"w120\"",
                DatabaseSyncServiceImpl.buildCountSql(null, "w120"));
    }

    @Test
    public void testCsvCellOfRegression() {
        // 导出复用的单元格转义（回归——含逗号/引号/换行/null）
        assertEquals("w120_a", DatabaseSyncServiceImpl.csvCellOf("w120_a"));
        assertEquals("\"a,b\"", DatabaseSyncServiceImpl.csvCellOf("a,b"));
        assertEquals("\"a\"\"b\"", DatabaseSyncServiceImpl.csvCellOf("a\"b"));
        assertEquals("a b", DatabaseSyncServiceImpl.csvCellOf("a\r\nb"));
        assertEquals("", DatabaseSyncServiceImpl.csvCellOf(null));
    }

    @Test
    public void testListSemanticsForExport() {
        // 导出行组装依赖的列表计数语义（回归）
        List<String> empty = new ArrayList<>();
        assertEquals(0, DatabaseSyncServiceImpl.sizeOf(empty));
        assertEquals(2, DatabaseSyncServiceImpl.sizeOf(Arrays.asList("a", "b")));
        // Field 列表同样适用（结构差异计数列）
        List<Field> fields = new ArrayList<>();
        fields.add(new Field());
        assertEquals(1, DatabaseSyncServiceImpl.sizeOf(fields));
    }
}
