package org.dbdatasync.biz.warehouse;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Wave236 单测：行级抽样比对增强（一致判定 / 按列差异聚合 / 分表名归一 / 差异明细 CSV 导出）。
 */
public class Wave236SampleCompareDiffTest {

    private static Map<String, Object> row(Object... kv) {
        Map<String, Object> m = new HashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            m.put((String) kv[i], kv[i + 1]);
        }
        return m;
    }

    @SafeVarargs
    private static List<Map<String, Object>> rows(Map<String, Object>... items) {
        return new ArrayList<>(Arrays.asList(items));
    }

    private static JSONObject mm(String key, String col, String src, String tgt) {
        JSONObject o = new JSONObject();
        o.put("key", key);
        o.put("column", col);
        o.put("source", src);
        o.put("target", tgt);
        return o;
    }

    @Test
    public void test01_diffRowsIdenticalFlag() {
        List<Map<String, Object>> src = rows(row("ID", 1, "BAL", 10), row("ID", 2, "BAL", 20));
        List<Map<String, Object>> same = rows(row("ID", 1, "BAL", 10), row("ID", 2, "BAL", 20));
        JSONObject eq = SampleCompareRegistry.diffRows(src, same, "ID", null);
        assertTrue(eq.getBooleanValue("identical"));
        List<Map<String, Object>> changed = rows(row("ID", 1, "BAL", 10), row("ID", 2, "BAL", 99));
        assertFalse(SampleCompareRegistry.diffRows(src, changed, "ID", null).getBooleanValue("identical"));
        List<Map<String, Object>> less = rows(row("ID", 1, "BAL", 10));
        assertFalse(SampleCompareRegistry.diffRows(src, less, "ID", null).getBooleanValue("identical"));
        List<Map<String, Object>> more = rows(row("ID", 1, "BAL", 10), row("ID", 2, "BAL", 20), row("ID", 3, "BAL", 30));
        assertFalse(SampleCompareRegistry.diffRows(src, more, "ID", null).getBooleanValue("identical"));
    }

    @Test
    public void test02_isIdenticalNullAndEmpty() {
        assertFalse(SampleCompareRegistry.isIdentical(null));
        assertTrue(SampleCompareRegistry.isIdentical(new JSONObject()));
        JSONObject d = new JSONObject();
        d.put("mismatchRows", 1);
        assertFalse(SampleCompareRegistry.isIdentical(d));
    }

    @Test
    public void test03_summarizeByColumnAggregates() {
        JSONObject diff = new JSONObject();
        JSONArray arr = new JSONArray();
        arr.add(mm("1", "BAL", "10", "11"));
        arr.add(mm("2", "NAME", "A", "B"));
        arr.add(mm("3", "BAL", "20", "21"));
        diff.put("valueMismatch", arr);
        JSONArray out = SampleCompareRegistry.summarizeByColumn(diff);
        assertEquals(2, out.size());
        assertEquals("BAL", out.getJSONObject(0).getString("column"));
        assertEquals(2, out.getJSONObject(0).getIntValue("mismatchCount"));
        assertEquals("NAME", out.getJSONObject(1).getString("column"));
        assertEquals(1, out.getJSONObject(1).getIntValue("mismatchCount"));
    }

    @Test
    public void test04_summarizeByColumnTieSort() {
        JSONObject diff = new JSONObject();
        JSONArray arr = new JSONArray();
        arr.add(mm("1", "NAME", "A", "B"));
        arr.add(mm("2", "BAL", "1", "2"));
        arr.add(mm("3", "AMOUNT", "1", "2"));
        diff.put("valueMismatch", arr);
        JSONArray out = SampleCompareRegistry.summarizeByColumn(diff);
        assertEquals(3, out.size());
        assertEquals("AMOUNT", out.getJSONObject(0).getString("column"));
        assertEquals("BAL", out.getJSONObject(1).getString("column"));
        assertEquals("NAME", out.getJSONObject(2).getString("column"));
    }

    @Test
    public void test05_summarizeByColumnEmptyAndBlank() {
        assertEquals(0, SampleCompareRegistry.summarizeByColumn(null).size());
        assertEquals(0, SampleCompareRegistry.summarizeByColumn(new JSONObject()).size());
        JSONObject diff = new JSONObject();
        JSONArray arr = new JSONArray();
        arr.add(mm("1", "", "a", "b"));
        arr.add(mm("2", null, "a", "b"));
        arr.add(null);
        diff.put("valueMismatch", arr);
        assertEquals(0, SampleCompareRegistry.summarizeByColumn(diff).size());
    }

    @Test
    public void test06_resolveTable() {
        assertEquals("", SampleCompareRegistry.resolveTable(null, null));
        assertEquals("", SampleCompareRegistry.resolveTable("", ""));
        assertEquals("ODS_USER", SampleCompareRegistry.resolveTable("ODS_USER", null));
        assertEquals("ODS_USER", SampleCompareRegistry.resolveTable("ODS_USER", "  "));
        assertEquals("ODS_USER", SampleCompareRegistry.resolveTable("T_X", " ODS_USER "));
        assertEquals("W236_COPY", SampleCompareRegistry.resolveTable(null, "W236_COPY"));
    }

    @Test
    public void test07_buildDiffExportRowsAndOrder() {
        List<Map<String, Object>> src = rows(
                row("ID", 1, "NAME", "A", "BAL", 10),
                row("ID", 2, "NAME", "B", "BAL", 20),
                row("ID", 3, "NAME", "C", "BAL", 30));
        List<Map<String, Object>> tgt = rows(
                row("ID", 1, "NAME", "A", "BAL", 11),
                row("ID", 2, "NAME", "B", "BAL", 20),
                row("ID", 4, "NAME", "D", "BAL", 40));
        JSONObject diff = SampleCompareRegistry.diffRows(src, tgt, "ID", null);
        JSONObject export = SampleCompareRegistry.buildDiffExport(diff);
        assertEquals(3, export.getIntValue("rowCount"));
        assertEquals(1, export.getIntValue("missingInSourceCount"));
        assertEquals(1, export.getIntValue("missingInTargetCount"));
        assertEquals(1, export.getIntValue("valueMismatchCount"));
        assertFalse(export.getBooleanValue("identical"));
        String csv = export.getString("csv");
        assertEquals("type,key,column,source,target\n"
                + "MISSING_IN_SOURCE,4,,,\n"
                + "MISSING_IN_TARGET,3,,,\n"
                + "VALUE_MISMATCH,1,BAL,10,11\n", csv);
        assertTrue(export.getString("summaryLine").startsWith("差异导出：明细 3 行（源缺失 1 · 目标缺失 1 · 值不一致 1）· 文件 warehouse-sample-diff-"));
        assertEquals(diff.getString("summaryLine"), export.getString("compareLine"));
    }

    @Test
    public void test08_buildDiffExportIdentical() {
        List<Map<String, Object>> src = rows(row("ID", 1, "BAL", 10), row("ID", 2, "BAL", 20));
        JSONObject diff = SampleCompareRegistry.diffRows(src, src, "ID", null);
        JSONObject export = SampleCompareRegistry.buildDiffExport(diff);
        assertEquals(0, export.getIntValue("rowCount"));
        assertTrue(export.getBooleanValue("identical"));
        assertEquals("type,key,column,source,target\n", export.getString("csv"));
        assertTrue(export.getString("summaryLine").contains("明细 0 行（源缺失 0 · 目标缺失 0 · 值不一致 0）"));
    }

    @Test
    public void test09_buildDiffExportCsvEscaping() {
        JSONObject diff = new JSONObject();
        JSONArray arr = new JSONArray();
        arr.add(mm("1", "NAME", "a,b", "c\"d"));
        diff.put("valueMismatch", arr);
        JSONObject export = SampleCompareRegistry.buildDiffExport(diff);
        assertTrue(export.getString("csv").contains("VALUE_MISMATCH,1,NAME,\"a,b\",\"c\"\"d\"\n"));
        assertEquals(1, export.getIntValue("valueMismatchCount"));
    }

    @Test
    public void test10_buildDiffExportNullValues() {
        JSONObject diff = new JSONObject();
        JSONArray arr = new JSONArray();
        arr.add(mm("1", "NAME", null, "X"));
        diff.put("valueMismatch", arr);
        JSONObject export = SampleCompareRegistry.buildDiffExport(diff);
        assertTrue(export.getString("csv").contains("VALUE_MISMATCH,1,NAME,,X\n"));
    }

    @Test
    public void test11_buildDiffExportNullDiff() {
        JSONObject export = SampleCompareRegistry.buildDiffExport(null);
        assertEquals(0, export.getIntValue("rowCount"));
        assertFalse(export.getBooleanValue("identical"));
        assertEquals("type,key,column,source,target\n", export.getString("csv"));
        assertNull(export.get("compareLine"));
        assertTrue(export.getString("summaryLine").contains("明细 0 行"));
    }

    @Test
    public void test12_fileNamePattern() {
        JSONObject export = SampleCompareRegistry.buildDiffExport(null);
        String fn = export.getString("fileName");
        assertTrue(fn.matches("^warehouse-sample-diff-\\d{8}-\\d{6}\\.csv$"));
        assertTrue(export.getString("summaryLine").endsWith(fn));
    }

    @Test
    public void test13_formatDiffExportLine() {
        assertEquals("差异导出：明细 6 行（源缺失 1 · 目标缺失 2 · 值不一致 3）· 文件 x.csv",
                SampleCompareRegistry.formatDiffExportLine(1, 2, 3, "x.csv"));
        assertEquals("差异导出：明细 0 行（源缺失 0 · 目标缺失 0 · 值不一致 0）· 文件 ",
                SampleCompareRegistry.formatDiffExportLine(0, 0, 0, null));
    }

    @Test
    public void test14_csvFieldEscaping() {
        assertEquals("", SampleCompareRegistry.csvField(null));
        assertEquals("abc", SampleCompareRegistry.csvField("abc"));
        assertEquals("\"a,b\"", SampleCompareRegistry.csvField("a,b"));
        assertEquals("\"a\"\"b\"", SampleCompareRegistry.csvField("a\"b"));
        assertEquals("\"a\nb\"", SampleCompareRegistry.csvField("a\nb"));
        assertEquals("\"a\rb\"", SampleCompareRegistry.csvField("a\rb"));
    }

    @Test
    public void test15_jointColumnSummaryAndExport() {
        List<Map<String, Object>> src = rows(
                row("ID", 1, "NAME", "A", "BAL", 10),
                row("ID", 2, "NAME", "B", "BAL", 20),
                row("ID", 5, "NAME", "E", "BAL", 50));
        List<Map<String, Object>> tgt = rows(
                row("ID", 1, "NAME", "X", "BAL", 11),
                row("ID", 2, "NAME", "B", "BAL", 20),
                row("ID", 4, "NAME", "D", "BAL", 40));
        JSONObject diff = SampleCompareRegistry.diffRows(src, tgt, "ID", null);
        JSONArray summary = SampleCompareRegistry.summarizeByColumn(diff);
        assertEquals(2, summary.size());
        assertEquals("BAL", summary.getJSONObject(0).getString("column"));
        assertEquals(1, summary.getJSONObject(0).getIntValue("mismatchCount"));
        assertEquals("NAME", summary.getJSONObject(1).getString("column"));
        assertEquals(1, summary.getJSONObject(1).getIntValue("mismatchCount"));
        JSONObject export = SampleCompareRegistry.buildDiffExport(diff);
        assertEquals(4, export.getIntValue("rowCount"));
        assertEquals(1, export.getIntValue("missingInSourceCount"));
        assertEquals(1, export.getIntValue("missingInTargetCount"));
        assertEquals(2, export.getIntValue("valueMismatchCount"));
        assertFalse(export.getBooleanValue("identical"));
    }
}
