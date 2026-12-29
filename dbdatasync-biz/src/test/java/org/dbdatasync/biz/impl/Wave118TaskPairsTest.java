/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.biz.impl;

import org.dbdatasync.parser.model.TableGroup;
import org.dbdatasync.sdk.model.Table;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * Wave118：任务表组生成结构对比表对（DatabaseSyncServiceImpl.buildTaskPairs）。
 *
 * <p>覆盖：常规「源表|目标表」、目标缺省同名、源表空防御跳过、null 组防御、
 * 空列表兜底。</p>
 *
 * @author DBDataSync
 * @version 2.1.6
 * @date 2026-12-29
 */
public class Wave118TaskPairsTest {

    private static TableGroup group(String source, String target) {
        TableGroup g = new TableGroup();
        if (source != null) {
            Table s = new Table();
            s.setName(source);
            g.setSourceTable(s);
        }
        if (target != null) {
            Table t = new Table();
            t.setName(target);
            g.setTargetTable(t);
        }
        return g;
    }

    @Test
    public void testNormalPairs() {
        List<String> pairs = DatabaseSyncServiceImpl.buildTaskPairs(Arrays.asList(
                group("t_order", "T_ORDER"),
                group("t_user", "T_USER")));
        assertEquals(2, pairs.size());
        assertEquals("t_order|T_ORDER", pairs.get(0));
        assertEquals("t_user|T_USER", pairs.get(1));
    }

    @Test
    public void testTargetFallbackSameName() {
        List<String> pairs = DatabaseSyncServiceImpl.buildTaskPairs(Arrays.asList(
                group("w118_a", null),
                group("w118_b", "")));
        assertEquals(2, pairs.size());
        assertEquals("w118_a|w118_a", pairs.get(0));
        assertEquals("w118_b|w118_b", pairs.get(1));
    }

    @Test
    public void testDefensiveSkip() {
        List<String> pairs = DatabaseSyncServiceImpl.buildTaskPairs(Arrays.asList(
                group(null, "T_X"),
                group("", "T_Y"),
                new TableGroup(),
                null,
                group("ok", "OK")));
        assertEquals(1, pairs.size());
        assertEquals("ok|OK", pairs.get(0));
    }

    @Test
    public void testEmptyInput() {
        assertTrue(DatabaseSyncServiceImpl.buildTaskPairs(null).isEmpty());
        assertTrue(DatabaseSyncServiceImpl.buildTaskPairs(new ArrayList<TableGroup>()).isEmpty());
    }
}
