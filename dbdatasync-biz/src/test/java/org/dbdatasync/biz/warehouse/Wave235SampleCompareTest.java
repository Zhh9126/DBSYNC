package org.dbdatasync.biz.warehouse;

import com.alibaba.fastjson2.JSONObject;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Wave235 单测：行级抽样比对（SampleCompareRegistry 纯函数——抽样参数 / SQL 方言 / 行列差异）。
 */
public class Wave235SampleCompareTest {

    private static Map<String, Object> row(Object... kv) {
        Map<String, Object> m = new HashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            m.put((String) kv[i], kv[i + 1]);
        }
        return m;
    }

    @Test
    public void test01_normalizeSampleSize() {
        assertEquals(100, SampleCompareRegistry.normalizeSampleSize(null));
        assertEquals(100, SampleCompareRegistry.normalizeSampleSize(""));
        assertEquals(50, SampleCompareRegistry.normalizeSampleSize("50"));
        assertEquals(10000, SampleCompareRegistry.normalizeSampleSize("10000"));
        assertEquals(1, SampleCompareRegistry.normalizeSampleSize("1"));
        try {
            SampleCompareRegistry.normalizeSampleSize("0");
            fail("下界外应拒绝");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage().contains("1~10000"));
        }
        try {
            SampleCompareRegistry.normalizeSampleSize("abc");
            fail("非整数应拒绝");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage().contains("整数"));
        }
    }

    @Test
    public void test02_parseColumns() {
        assertNull(SampleCompareRegistry.parseColumns(null));
        assertNull(SampleCompareRegistry.parseColumns(""));
        assertNull(SampleCompareRegistry.parseColumns("  "));
        assertEquals(Arrays.asList("ID", "NAME"), SampleCompareRegistry.parseColumns("ID, NAME"));
        // 去重
        assertEquals(Arrays.asList("ID"), SampleCompareRegistry.parseColumns("ID,id"));
        try {
            SampleCompareRegistry.parseColumns("ID;DROP");
            fail("非法列名应拒绝");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage().contains("格式非法"));
        }
    }

    @Test
    public void test03_buildSampleSqlDialects() {
        assertEquals("SELECT * FROM ODS_USER ORDER BY ID FETCH FIRST 50 ROWS ONLY",
                SampleCompareRegistry.buildSampleSql("Oracle", "ODS_USER", "ID", 50, null));
        assertEquals("SELECT * FROM ods_user ORDER BY id LIMIT 50",
                SampleCompareRegistry.buildSampleSql("MySQL", "ods_user", "id", 50, null));
        assertEquals("SELECT ID, NAME FROM T ORDER BY ID LIMIT 10",
                SampleCompareRegistry.buildSampleSql("PG", "T", "ID", 10, Arrays.asList("ID", "NAME")));
        try {
            SampleCompareRegistry.buildSampleSql("MySQL", "T;DROP", "ID", 10, null);
            fail("非法表名应拒绝");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage().contains("表名"));
        }
    }

    @Test
    public void test04_diffAllMatch() {
        List<Map<String, Object>> src = Arrays.asList(row("ID", 1, "NAME", "A"), row("ID", 2, "NAME", "B"));
        List<Map<String, Object>> tgt = Arrays.asList(row("ID", 1, "NAME", "A"), row("ID", 2, "NAME", "B"));
        JSONObject d = SampleCompareRegistry.diffRows(src, tgt, "ID", null);
        assertEquals(2, d.getIntValue("comparedRows"));
        assertEquals(2, d.getIntValue("matchedRows"));
        assertEquals(0, d.getIntValue("mismatchRows"));
        assertEquals(0, d.getJSONArray("valueMismatch").size());
        assertEquals("抽样比对：对齐 2 行 · 一致 2 · 不一致 0 · 源缺失 0 · 目标缺失 0", d.getString("summaryLine"));
    }

    @Test
    public void test05_diffValueMismatch() {
        List<Map<String, Object>> src = Arrays.asList(row("ID", 1, "NAME", "A", "BAL", 100));
        List<Map<String, Object>> tgt = Arrays.asList(row("ID", 1, "NAME", "A", "BAL", 200));
        JSONObject d = SampleCompareRegistry.diffRows(src, tgt, "ID", null);
        assertEquals(1, d.getIntValue("mismatchRows"));
        assertEquals(1, d.getJSONArray("valueMismatch").size());
        JSONObject mm = d.getJSONArray("valueMismatch").getJSONObject(0);
        assertEquals(1, mm.getIntValue("key"));
        assertEquals("BAL", mm.getString("column"));
        assertEquals("100", mm.getString("source"));
        assertEquals("200", mm.getString("target"));
        assertEquals(1, d.getJSONArray("mismatchColumns").size());
        assertTrue(d.getString("summaryLine").contains("差异列 1（BAL）"));
    }

    @Test
    public void test06_diffMissingRows() {
        List<Map<String, Object>> src = Arrays.asList(row("ID", 1, "NAME", "A"), row("ID", 2, "NAME", "B"));
        List<Map<String, Object>> tgt = Arrays.asList(row("ID", 1, "NAME", "A"), row("ID", 3, "NAME", "C"));
        JSONObject d = SampleCompareRegistry.diffRows(src, tgt, "ID", null);
        // 源缺 3；目标缺 2；对齐 1
        assertEquals(1, d.getJSONArray("missingInSource").size());
        assertEquals(1, d.getJSONArray("missingInTarget").size());
        assertEquals(1, d.getIntValue("comparedRows"));
        assertEquals("3", d.getJSONArray("missingInSource").getJSONObject(0).getString("key"));
        assertEquals("2", d.getJSONArray("missingInTarget").getJSONObject(0).getString("key"));
    }

    @Test
    public void test07_diffColumnSubset() {
        List<Map<String, Object>> src = Arrays.asList(row("ID", 1, "NAME", "A", "BAL", 100));
        List<Map<String, Object>> tgt = Arrays.asList(row("ID", 1, "NAME", "X", "BAL", 100));
        // 只比 BAL——NAME 差异不检出
        JSONObject d = SampleCompareRegistry.diffRows(src, tgt, "ID", Arrays.asList("BAL"));
        assertEquals(0, d.getIntValue("mismatchRows"));
        assertEquals(1, d.getJSONArray("comparedColumns").size());
        // 全列比对——NAME 检出
        JSONObject d2 = SampleCompareRegistry.diffRows(src, tgt, "ID", null);
        assertEquals(1, d2.getIntValue("mismatchRows"));
        assertEquals("NAME", d2.getJSONArray("mismatchColumns").getString(0));
    }

    @Test
    public void test08_diffNullAndCase() {
        // null==null；单侧 null 差异；大小写列名容错
        List<Map<String, Object>> src = Arrays.asList(row("ID", 1, "name", null));
        List<Map<String, Object>> tgt = Arrays.asList(row("ID", 1, "NAME", null));
        JSONObject d = SampleCompareRegistry.diffRows(src, tgt, "ID", null);
        assertEquals(0, d.getIntValue("mismatchRows"));
        List<Map<String, Object>> tgt2 = Arrays.asList(row("ID", 1, "NAME", "x"));
        JSONObject d2 = SampleCompareRegistry.diffRows(src, tgt2, "ID", null);
        assertEquals(1, d2.getIntValue("mismatchRows"));
    }

    @Test
    public void test09_diffEmptyAndNull() {
        JSONObject d = SampleCompareRegistry.diffRows(null, null, "ID", null);
        assertEquals(0, d.getIntValue("comparedRows"));
        assertEquals("抽样比对：对齐 0 行 · 一致 0 · 不一致 0 · 源缺失 0 · 目标缺失 0", d.getString("summaryLine"));
        JSONObject d2 = SampleCompareRegistry.diffRows(new ArrayList<Map<String, Object>>(),
                new ArrayList<Map<String, Object>>(), "ID", null);
        assertEquals(0, d2.getIntValue("comparedRows"));
    }

    @Test
    public void test10_formatNullSafe() {
        assertEquals("抽样比对无数据", SampleCompareRegistry.formatSummaryLine(null));
    }
}
