/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.biz.impl;

import org.dbdatasync.parser.model.TableGroup;
import org.dbdatasync.parser.model.TableSyncProgress;
import org.dbdatasync.sdk.model.Table;
import org.junit.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Wave110：整库迁移任务级进度汇总（DatabaseSyncServiceImpl.buildTaskProgress）。
 *
 * <p>覆盖：分片表 + 串行表混合聚合（表级/分片级 done/total 与百分比口径）、
 * 全部完成、全部串行（percentSlices 为 null）、空表组（0/0 兜底）、
 * 分片与表级混合的百分比计算（整除截断）。</p>
 *
 * @author DBDataSync
 * @version 2.1.6
 * @date 2026-12-29
 */
public class Wave110TaskProgressTest {

    private static TableGroup group(String id, String source, String target) {
        TableGroup g = new TableGroup();
        g.setId(id);
        Table s = new Table();
        s.setName(source);
        g.setSourceTable(s);
        Table t = new Table();
        t.setName(target);
        g.setTargetTable(t);
        return g;
    }

    private static TableSyncProgress progress(boolean done) {
        TableSyncProgress p = new TableSyncProgress();
        p.setDone(done);
        return p;
    }

    @Test
    public void aggregatesSlicedAndSerialTables() {
        List<TableGroup> groups = java.util.Arrays.asList(
                group("G1", "t_order", "T_ORDER"),
                group("G2", "t_user", "T_USER"),
                group("G3", "t_item", "T_ITEM"));

        Map<String, TableSyncProgress> progress = new HashMap<>();
        // G1 分 4 片：3 完成 1 未完成
        progress.put("G1#s0", progress(true));
        progress.put("G1#s1", progress(true));
        progress.put("G1#s2", progress(true));
        progress.put("G1#s3", progress(false));
        // G2 无分片（串行）：表级完成
        progress.put("G2", progress(true));
        // G3 无分片（串行）：表级进行中
        progress.put("G3", progress(false));

        Map<String, Object> view = DatabaseSyncServiceImpl.buildTaskProgress(groups, progress);
        assertEquals(3L, view.get("totalTables"));
        assertEquals(1L, view.get("doneTables"));
        assertEquals(1L, view.get("slicedTables"));
        assertEquals(4L, view.get("totalSlices"));
        assertEquals(3L, view.get("doneSlices"));
        // 表级 1/3 = 33%（整除截断）
        assertEquals(33L, view.get("percentTables"));
        // 分片 3/4 = 75%
        assertEquals(75L, view.get("percentSlices"));
    }

    @Test
    public void allDone() {
        List<TableGroup> groups = java.util.Arrays.asList(
                group("G1", "a", "A"),
                group("G2", "b", "B"));
        Map<String, TableSyncProgress> progress = new HashMap<>();
        progress.put("G1#s0", progress(true));
        progress.put("G1#s1", progress(true));
        // 表级键：全部分片完成后由 FullTableProgressUtil 写入表级完成态
        progress.put("G1", progress(true));
        progress.put("G2", progress(true));

        Map<String, Object> view = DatabaseSyncServiceImpl.buildTaskProgress(groups, progress);
        assertEquals(2L, view.get("totalTables"));
        assertEquals(2L, view.get("doneTables"));
        assertEquals(100L, view.get("percentTables"));
        assertEquals(100L, view.get("percentSlices"));
    }

    @Test
    public void allSerialNoSlices() {
        List<TableGroup> groups = java.util.Arrays.asList(
                group("G1", "a", "A"));
        Map<String, TableSyncProgress> progress = new HashMap<>();
        progress.put("G1", progress(false));

        Map<String, Object> view = DatabaseSyncServiceImpl.buildTaskProgress(groups, progress);
        assertEquals(1L, view.get("totalTables"));
        assertEquals(0L, view.get("doneTables"));
        assertEquals(0L, view.get("totalSlices"));
        assertEquals(0L, view.get("doneSlices"));
        // 无分片：percentSlices 为 null（串行表按表级口径）
        assertNull(view.get("percentSlices"));
        assertEquals(0L, view.get("percentTables"));
    }

    @Test
    public void emptyGroups() {
        Map<String, Object> view = DatabaseSyncServiceImpl.buildTaskProgress(
                java.util.Collections.emptyList(), null);
        assertEquals(0L, view.get("totalTables"));
        assertEquals(0L, view.get("doneTables"));
        assertEquals(0L, view.get("percentTables"));
        assertNull(view.get("percentSlices"));
        assertTrue(((Map<String, Object>) view).containsKey("totalSlices"));
    }
}
