/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.biz.impl;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;

/**
 * Wave117：结构对比导出 CSV 辅助（csvCellOf 转义 + sizeOf 列表计数）。
 *
 * <p>覆盖：普通值透传、含逗号/引号包裹翻倍、换行合并空格、null 兜底；
 * 列表尺寸计数与 null 安全。</p>
 *
 * @author DBDataSync
 * @version 2.1.6
 * @date 2026-12-29
 */
public class Wave117SchemaDiffExportTest {

    @Test
    public void testCsvCellOf() {
        assertEquals("plain", DatabaseSyncServiceImpl.csvCellOf("plain"));
        assertEquals("BIGINT", DatabaseSyncServiceImpl.csvCellOf("BIGINT"));
        // 含逗号：引号包裹
        assertEquals("\"a,b\"", DatabaseSyncServiceImpl.csvCellOf("a,b"));
        // 含引号：包裹并翻倍
        assertEquals("\"a\"\"b\"", DatabaseSyncServiceImpl.csvCellOf("a\"b"));
        // 换行合并单空格（不破坏 CSV 行结构）
        assertEquals("a b", DatabaseSyncServiceImpl.csvCellOf("a\r\nb"));
        // null / 空串兜底
        assertEquals("", DatabaseSyncServiceImpl.csvCellOf(null));
        assertEquals("", DatabaseSyncServiceImpl.csvCellOf(""));
        // 表名带逗号（真实场景：连接器命名随意）
        assertEquals("\"w117, test\"", DatabaseSyncServiceImpl.csvCellOf("w117, test"));
    }

    @Test
    public void testSizeOf() {
        assertEquals(3, DatabaseSyncServiceImpl.sizeOf(Arrays.asList(1, 2, 3)));
        assertEquals(0, DatabaseSyncServiceImpl.sizeOf(new ArrayList<String>()));
        assertEquals(0, DatabaseSyncServiceImpl.sizeOf(null));
        assertEquals(0, DatabaseSyncServiceImpl.sizeOf("not-a-list"));
        List<Object> list = new ArrayList<>();
        list.add(null);
        list.add(new Object());
        assertEquals(2, DatabaseSyncServiceImpl.sizeOf(list));
    }
}
