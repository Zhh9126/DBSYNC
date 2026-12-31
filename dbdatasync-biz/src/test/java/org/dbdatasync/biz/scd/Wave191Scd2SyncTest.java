/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.biz.scd;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;

/**
 * Wave191：SCD2 增量拉链纯函数测试——classifyRows（三分类变更识别）与
 * pkKeyOf（主键值串）。
 *
 * @author DBDataSync
 * @version 2.1.7
 * @date 2026-12-31
 */
public class Wave191Scd2SyncTest {

    // 行结构：[id, name, val]——主键索引 0

    @Test
    public void testClassifyRowsAllNew() {
        List<List<Object>> src = Arrays.asList(
                Arrays.asList(1, "a", 10),
                Arrays.asList(2, "b", 20));
        Scd2SyncService.SyncPlan plan = Scd2SyncService.classifyRows(src, null, new int[]{0});
        assertEquals(2, plan.newRows.size());
        assertEquals(0, plan.changedRows.size());
        assertEquals(0, plan.removedKeys.size());
    }

    @Test
    public void testClassifyRowsUnchanged() {
        List<List<Object>> src = Arrays.asList(Arrays.asList(1, "a", 10));
        List<List<Object>> tgt = Arrays.asList(Arrays.asList(1, "a", 10));
        Scd2SyncService.SyncPlan plan = Scd2SyncService.classifyRows(src, tgt, new int[]{0});
        assertEquals(0, plan.newRows.size());
        assertEquals(0, plan.changedRows.size());
        assertEquals(0, plan.removedKeys.size());
    }

    @Test
    public void testClassifyRowsChanged() {
        List<List<Object>> src = Arrays.asList(Arrays.asList(1, "a", 99));
        List<List<Object>> tgt = Arrays.asList(Arrays.asList(1, "a", 10));
        Scd2SyncService.SyncPlan plan = Scd2SyncService.classifyRows(src, tgt, new int[]{0});
        assertEquals(0, plan.newRows.size());
        assertEquals(1, plan.changedRows.size());
        assertEquals(0, plan.removedKeys.size());
        assertEquals(99, plan.changedRows.get(0).get(2));
    }

    @Test
    public void testClassifyRowsRemoved() {
        // 源删除行：SCD2 保留历史——仅 removedKeys 计数
        List<List<Object>> src = Arrays.asList(Arrays.asList(1, "a", 10));
        List<List<Object>> tgt = Arrays.asList(
                Arrays.asList(1, "a", 10),
                Arrays.asList(2, "gone", 20));
        Scd2SyncService.SyncPlan plan = Scd2SyncService.classifyRows(src, tgt, new int[]{0});
        assertEquals(0, plan.newRows.size());
        assertEquals(0, plan.changedRows.size());
        assertEquals(1, plan.removedKeys.size());
        assertEquals("2", plan.removedKeys.get(0));
    }

    @Test
    public void testClassifyRowsMixed() {
        List<List<Object>> src = Arrays.asList(
                Arrays.asList(1, "a", 10),      // 不变
                Arrays.asList(2, "b", 200),     // 变更
                Arrays.asList(3, "c", 30));     // 新增
        List<List<Object>> tgt = Arrays.asList(
                Arrays.asList(1, "a", 10),
                Arrays.asList(2, "b", 20),
                Arrays.asList(9, "deleted", 90)); // 源删除
        Scd2SyncService.SyncPlan plan = Scd2SyncService.classifyRows(src, tgt, new int[]{0});
        assertEquals(1, plan.newRows.size());
        assertEquals(1, plan.changedRows.size());
        assertEquals(1, plan.removedKeys.size());
    }

    @Test
    public void testClassifyRowsNullValuesDiffer() {
        // null 与空串在 rowHash 哨兵下不同——变更识别正确触发
        List<List<Object>> src = Arrays.asList(Arrays.asList(1, "a", null));
        List<List<Object>> tgt = Arrays.asList(Arrays.asList(1, "a", ""));
        Scd2SyncService.SyncPlan plan = Scd2SyncService.classifyRows(src, tgt, new int[]{0});
        assertEquals(1, plan.changedRows.size());
    }

    @Test
    public void testPkKeyOfComposite() {
        // 复合主键 "§" 定界
        String pk = Scd2SyncService.pkKeyOf(Arrays.asList(1, "x", 7), new int[]{0, 2});
        assertEquals("1§7", pk);
    }

    @Test
    public void testPkKeyOfNullAndEmpty() {
        assertEquals("", Scd2SyncService.pkKeyOf(null, new int[]{0}));
        assertEquals("", Scd2SyncService.pkKeyOf(new ArrayList<Object>(), new int[]{0}));
        // 越界索引容错（null 值）
        assertEquals("", Scd2SyncService.pkKeyOf(Arrays.asList(1), new int[]{5}));
    }
}
