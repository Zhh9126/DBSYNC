/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.biz.impl;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * Wave115：多表批量结构对比表对解析（DatabaseSyncServiceImpl.parseTablePairs）。
 *
 * <p>覆盖：竖线分隔「源表|目标表」、目标缺省同名、换行（CRLF/LF/CR）分隔、
 * 逗号分隔兼容、空白行/空白项跳过、两侧 trim、空输入兜底。</p>
 *
 * @author DBDataSync
 * @version 2.1.6
 * @date 2026-12-29
 */
public class Wave115SchemaDiffBatchTest {

    @Test
    public void testParsePipePairs() {
        List<String[]> pairs = DatabaseSyncServiceImpl.parseTablePairs("t_order|T_ORDER\nt_user|T_USER");
        assertEquals(2, pairs.size());
        assertEquals("t_order", pairs.get(0)[0]);
        assertEquals("T_ORDER", pairs.get(0)[1]);
        assertEquals("t_user", pairs.get(1)[0]);
        assertEquals("T_USER", pairs.get(1)[1]);
    }

    @Test
    public void testTargetDefaultSameName() {
        // 单表名（无竖线）：目标同名
        List<String[]> pairs = DatabaseSyncServiceImpl.parseTablePairs("w115_a");
        assertEquals(1, pairs.size());
        assertEquals("w115_a", pairs.get(0)[0]);
        assertEquals("w115_a", pairs.get(0)[1]);
        // 竖线后空白：目标回退同名
        pairs = DatabaseSyncServiceImpl.parseTablePairs("w115_b|");
        assertEquals(1, pairs.size());
        assertEquals("w115_b", pairs.get(0)[1]);
    }

    @Test
    public void testSeparatorsAndTrim() {
        // CRLF / CR / LF 混合 + 两侧空白
        List<String[]> pairs = DatabaseSyncServiceImpl.parseTablePairs(" a|A \r\n b | B \r c|C ");
        assertEquals(3, pairs.size());
        assertEquals("a", pairs.get(0)[0]);
        assertEquals("A", pairs.get(0)[1]);
        assertEquals("b", pairs.get(1)[0]);
        assertEquals("B", pairs.get(1)[1]);
        assertEquals("c", pairs.get(2)[0]);
        // 逗号分隔兼容（无换行场景）
        pairs = DatabaseSyncServiceImpl.parseTablePairs("x|X,y|Y");
        assertEquals(2, pairs.size());
        assertEquals("x|X", pairs.get(0)[0] + "|" + pairs.get(0)[1]);
        assertEquals("y|Y", pairs.get(1)[0] + "|" + pairs.get(1)[1]);
    }

    @Test
    public void testSkipBlankAndNullInput() {
        List<String[]> pairs = DatabaseSyncServiceImpl.parseTablePairs("\n  \n\t\n");
        assertTrue(pairs.isEmpty());
        pairs = DatabaseSyncServiceImpl.parseTablePairs(null);
        assertTrue(pairs.isEmpty());
        pairs = DatabaseSyncServiceImpl.parseTablePairs("");
        assertTrue(pairs.isEmpty());
    }
}
