package org.dbdatasync.biz.impl;

import org.dbdatasync.parser.model.TableGroup;
import org.dbdatasync.parser.model.TableSyncProgress;
import org.dbdatasync.sdk.model.Table;
import org.junit.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Wave83：任务分片进度统计（DatabaseSyncServiceImpl.buildSliceItems）。
 * 分片键格式 组ID#s+下标：统计每表分片总数 / 已完成数；无分片键的表为串行路径（表级 done）；
 * 断点页码与游标透出（供前端 badge title 展示）。
 */
public class Wave83SliceProgressTest {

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
    public void countsSlicesAndDoneSlicesPerTable() {
        List<TableGroup> groups = java.util.Arrays.asList(
                group("G1", "t_order", "T_ORDER"),
                group("G2", "t_user", "T_USER"));

        Map<String, TableSyncProgress> progress = new HashMap<>();
        // G1 分 4 片：3 片完成 1 片未完成
        progress.put("G1#s0", progress(true));
        progress.put("G1#s1", progress(true));
        progress.put("G1#s2", progress(true));
        progress.put("G1#s3", progress(false));
        // G2 无分片键（串行路径）：表级进行中
        progress.put("G2", progress(false));

        List<Map<String, Object>> items = DatabaseSyncServiceImpl.buildSliceItems(groups, progress);
        assertEquals(2, items.size());

        Map<String, Object> g1 = items.get(0);
        assertEquals("G1", g1.get("tableGroupId"));
        assertEquals("t_order", g1.get("sourceTable"));
        assertTrue((Boolean) g1.get("sliced"));
        assertEquals(4, g1.get("totalSlices"));
        assertEquals(3, g1.get("doneSlices"));
        // 分片未全部完成，表级 done 为 false（表级进度键不存在）
        assertFalse((Boolean) g1.get("done"));

        Map<String, Object> g2 = items.get(1);
        assertFalse((Boolean) g2.get("sliced"));
        assertEquals(0, g2.get("totalSlices"));
        assertEquals(0, g2.get("doneSlices"));
        assertFalse((Boolean) g2.get("done"));
    }

    @Test
    public void serialTableDoneAndProgressFieldsExposed() {
        List<TableGroup> groups = java.util.Collections.singletonList(group("G9", "t_a", "T_A"));
        Map<String, TableSyncProgress> progress = new HashMap<>();
        TableSyncProgress p = progress(true);
        p.setPageIndex(7);
        p.setCursor("1001");
        progress.put("G9", p);

        Map<String, Object> item = DatabaseSyncServiceImpl.buildSliceItems(groups, progress).get(0);
        assertFalse((Boolean) item.get("sliced"));
        assertTrue((Boolean) item.get("done"));
        assertEquals(7, item.get("pageIndex"));
        assertEquals("1001", item.get("cursor"));
    }

    @Test
    public void sliceKeyPrefixDoesNotCrossTables() {
        // 组 ID 前缀重叠（G1 与 G11）：G1#s 前缀不能误吞 G11#s 的分片
        List<TableGroup> groups = java.util.Arrays.asList(
                group("G1", "t1", "T1"),
                group("G11", "t11", "T11"));
        Map<String, TableSyncProgress> progress = new HashMap<>();
        progress.put("G1#s0", progress(true));
        progress.put("G11#s0", progress(true));
        progress.put("G11#s1", progress(false));

        List<Map<String, Object>> items = DatabaseSyncServiceImpl.buildSliceItems(groups, progress);
        Map<String, Object> g1 = items.get(0);
        Map<String, Object> g11 = items.get(1);
        assertEquals(1, g1.get("totalSlices"));
        assertEquals(1, g1.get("doneSlices"));
        assertEquals(2, g11.get("totalSlices"));
        assertEquals(1, g11.get("doneSlices"));
    }

    @Test
    public void nullOrEmptyInputsProduceSafeItems() {
        // groups 为 null / 进度为 null：不抛异常、空列表或全默认项
        assertTrue(DatabaseSyncServiceImpl.buildSliceItems(null, null).isEmpty());
        List<TableGroup> groups = java.util.Collections.singletonList(group("G0", "t", "T"));
        List<Map<String, Object>> items = DatabaseSyncServiceImpl.buildSliceItems(groups, null);
        assertEquals(1, items.size());
        Map<String, Object> item = items.get(0);
        assertFalse((Boolean) item.get("sliced"));
        assertEquals(0, item.get("totalSlices"));
        assertFalse((Boolean) item.get("done"));
        assertEquals(0, item.get("pageIndex"));
        assertEquals("", item.get("cursor"));

        // 表组缺 Table 引用不抛 NPE（表名空串兜底）
        TableGroup bare = new TableGroup();
        bare.setId("GB");
        Map<String, Object> bareItem = DatabaseSyncServiceImpl.buildSliceItems(
                java.util.Collections.singletonList(bare), new HashMap<String, TableSyncProgress>()).get(0);
        assertEquals("", bareItem.get("sourceTable"));
        assertEquals("", bareItem.get("targetTable"));
    }
}
