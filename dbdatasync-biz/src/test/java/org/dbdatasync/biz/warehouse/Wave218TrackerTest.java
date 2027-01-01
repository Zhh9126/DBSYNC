package org.dbdatasync.biz.warehouse;

import com.alibaba.fastjson2.JSONObject;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Wave218 单测：表数据追踪（TrackerRegistry 纯函数——快照构造 / 差异 / 定级 / 环形 / 差异链）。
 */
public class Wave218TrackerTest {

    @Test
    public void test01_targetKey_lowercaseJoin() {
        assertEquals("c1|sc|tb", TrackerRegistry.targetKey("C1", "SC", "TB"));
        assertEquals("c1||tb", TrackerRegistry.targetKey("c1", null, "TB"));
    }

    @Test
    public void test02_validateTarget_rules() {
        // 合法（schema 可空）
        TrackerRegistry.validateTarget("1570", "", "ODS_USER");
        TrackerRegistry.validateTarget("1570", "SYSTEM", "ODS_USER");
        // 缺连接器
        try {
            TrackerRegistry.validateTarget("", "S", "T");
            fail("缺连接器应拒绝");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage().contains("连接器"));
        }
        // 缺表名
        try {
            TrackerRegistry.validateTarget("c", "S", "");
            fail("缺表名应拒绝");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage().contains("表名"));
        }
        // 非法字符
        try {
            TrackerRegistry.validateTarget("c", "S", "T;DROP");
            fail("非法字符应拒绝");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage().contains("格式非法"));
        }
        try {
            TrackerRegistry.validateTarget("c", "S", " T ");
            fail("首尾空白应拒绝");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage().contains("格式非法"));
        }
    }

    @Test
    public void test03_buildSnapshot_fields() {
        JSONObject s = TrackerRegistry.buildSnapshot("k1", "c1", "S", "T", 20L,
                Arrays.asList("ID:NUMBER", "NAME:VARCHAR2"), 1000L);
        assertEquals("k1", s.getString("targetKey"));
        assertEquals(20L, s.getLongValue("rowCount"));
        assertEquals(2, s.getIntValue("columnCount"));
        assertEquals(1000L, s.getLongValue("snapshotAt"));
        assertEquals("T", s.getString("table"));
        // 负行数钳 0 / null 列清单容错
        JSONObject neg = TrackerRegistry.buildSnapshot("k", "c", "", "T", -5L, null, 1L);
        assertEquals(0L, neg.getLongValue("rowCount"));
        assertEquals(0, neg.getIntValue("columnCount"));
    }

    @Test
    public void test04_diffSnapshot_none() {
        JSONObject old = TrackerRegistry.buildSnapshot("k", "c", "", "T", 20L, Arrays.asList("ID:NUMBER"), 1L);
        JSONObject cur = TrackerRegistry.buildSnapshot("k", "c", "", "T", 20L, Arrays.asList("ID:NUMBER"), 2L);
        JSONObject d = TrackerRegistry.diffSnapshot(old, cur);
        assertEquals(0L, d.getLongValue("rowCountDelta"));
        assertEquals(TrackerRegistry.LEVEL_NONE, d.getString("changeLevel"));
        assertFalse(d.getBooleanValue("structuralChange"));
        assertTrue(d.getJSONArray("addedColumns").isEmpty());
        assertTrue(d.getJSONArray("removedColumns").isEmpty());
        assertEquals("行数 20 → 20（+0 · 0.0%） · 新增列 0 · 删除列 0 · 类型变化 0 · 无变化", d.getString("summaryLine"));
    }

    @Test
    public void test05_diffSnapshot_minorRate() {
        JSONObject old = TrackerRegistry.buildSnapshot("k", "c", "", "T", 200L, Arrays.asList("ID:NUMBER"), 1L);
        JSONObject cur = TrackerRegistry.buildSnapshot("k", "c", "", "T", 201L, Arrays.asList("ID:NUMBER"), 2L);
        JSONObject d = TrackerRegistry.diffSnapshot(old, cur);
        assertEquals(1L, d.getLongValue("rowCountDelta"));
        assertEquals(TrackerRegistry.LEVEL_MINOR, d.getString("changeLevel"));
        assertEquals(0.005D, d.getDoubleValue("rowCountChangeRate"), 0.0001D);
    }

    @Test
    public void test06_diffSnapshot_majorRate() {
        JSONObject old = TrackerRegistry.buildSnapshot("k", "c", "", "T", 100L, Arrays.asList("ID:NUMBER"), 1L);
        JSONObject cur = TrackerRegistry.buildSnapshot("k", "c", "", "T", 115L, Arrays.asList("ID:NUMBER"), 2L);
        JSONObject d = TrackerRegistry.diffSnapshot(old, cur);
        assertEquals(TrackerRegistry.LEVEL_MAJOR, d.getString("changeLevel"));
        assertEquals(0.15D, d.getDoubleValue("rowCountChangeRate"), 0.001D);
        // 减半也是重大
        JSONObject down = TrackerRegistry.diffSnapshot(
                TrackerRegistry.buildSnapshot("k", "c", "", "T", 100L, Arrays.asList("A:INT"), 1L),
                TrackerRegistry.buildSnapshot("k", "c", "", "T", 50L, Arrays.asList("A:INT"), 2L));
        assertEquals(TrackerRegistry.LEVEL_MAJOR, down.getString("changeLevel"));
        assertEquals(-50L, down.getLongValue("rowCountDelta"));
    }

    @Test
    public void test07_diffSnapshot_structural() {
        JSONObject old = TrackerRegistry.buildSnapshot("k", "c", "", "T", 20L,
                Arrays.asList("ID:NUMBER", "NAME:VARCHAR2", "OLD:DATE"), 1L);
        JSONObject cur = TrackerRegistry.buildSnapshot("k", "c", "", "T", 20L,
                Arrays.asList("ID:NUMBER", "NAME:VARCHAR2(50)", "BAL:NUMBER"), 2L);
        JSONObject d = TrackerRegistry.diffSnapshot(old, cur);
        assertTrue(d.getBooleanValue("structuralChange"));
        assertEquals(TrackerRegistry.LEVEL_MAJOR, d.getString("changeLevel"));
        assertEquals(1, d.getJSONArray("addedColumns").size());
        assertEquals("BAL:NUMBER", d.getJSONArray("addedColumns").getString(0));
        assertEquals(1, d.getJSONArray("removedColumns").size());
        assertEquals("OLD:DATE", d.getJSONArray("removedColumns").getString(0));
        // NAME: VARCHAR2 → VARCHAR2(50) —— 大小写不同型视为类型变化
        assertEquals(1, d.getJSONArray("typeChangedColumns").size());
    }

    @Test
    public void test08_diffSnapshot_firstBaseline() {
        // 旧无记录（rowCount 0）→ 新有数据 = 重大
        JSONObject d = TrackerRegistry.diffSnapshot(null,
                TrackerRegistry.buildSnapshot("k", "c", "", "T", 20L, Arrays.asList("A:INT"), 2L));
        assertEquals(1.0D, d.getDoubleValue("rowCountChangeRate"), 0.0001D);
        assertEquals(TrackerRegistry.LEVEL_MAJOR, d.getString("changeLevel"));
    }

    @Test
    public void test09_mergeSnapshots_ringAndOrder() {
        List<JSONObject> old = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            old.add(TrackerRegistry.buildSnapshot("k", "c", "", "T", i, null, 1000L + i));
        }
        JSONObject fresh = TrackerRegistry.buildSnapshot("k", "c", "", "T", 99, null, 2000L);
        List<JSONObject> merged = TrackerRegistry.mergeSnapshots(old, fresh, 5);
        assertEquals(5, merged.size());
        assertEquals(99L, merged.get(0).getLongValue("rowCount"));
        assertEquals(3L, merged.get(4).getLongValue("rowCount"));
        // null 容错
        assertEquals(1, TrackerRegistry.mergeSnapshots(null, fresh, 5).size());
        assertTrue(TrackerRegistry.mergeSnapshots(null, null, 5).isEmpty());
    }

    @Test
    public void test10_diffChain_adjacentPairs() {
        List<JSONObject> snaps = new ArrayList<>();
        snaps.add(TrackerRegistry.buildSnapshot("k", "c", "", "T", 30L, null, 3000L));
        snaps.add(TrackerRegistry.buildSnapshot("k", "c", "", "T", 25L, null, 2000L));
        snaps.add(TrackerRegistry.buildSnapshot("k", "c", "", "T", 20L, null, 1000L));
        List<JSONObject> chain = TrackerRegistry.diffChain(snaps);
        assertEquals(2, chain.size());
        assertEquals(5L, chain.get(0).getLongValue("rowCountDelta"));
        assertEquals(2000L, chain.get(0).getLongValue("fromSnapshotAt"));
        assertEquals(3000L, chain.get(0).getLongValue("toSnapshotAt"));
        // 单快照无链
        List<JSONObject> one = new ArrayList<>();
        one.add(snaps.get(0));
        assertTrue(TrackerRegistry.diffChain(one).isEmpty());
        assertTrue(TrackerRegistry.diffChain(null).isEmpty());
    }
}
