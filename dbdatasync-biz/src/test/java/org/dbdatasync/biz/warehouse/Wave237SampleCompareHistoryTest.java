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
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Wave237 单测：抽样比对历史留痕（记录构造 / 追加裁剪 / 查询过滤 / 播报行 / CSV 导出）。
 */
public class Wave237SampleCompareHistoryTest {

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

    private static JSONObject sampleDiff() {
        List<Map<String, Object>> src = rows(
                row("ID", 1, "NAME", "A", "BAL", 10),
                row("ID", 2, "NAME", "B", "BAL", 20),
                row("ID", 3, "NAME", "C", "BAL", 30));
        List<Map<String, Object>> tgt = rows(
                row("ID", 1, "NAME", "A", "BAL", 11),
                row("ID", 2, "NAME", "B", "BAL", 20),
                row("ID", 4, "NAME", "D", "BAL", 40));
        JSONObject diff = SampleCompareRegistry.diffRows(src, tgt, "ID", null);
        diff.put("table", "ODS_USER");
        diff.put("sourceTable", "ODS_USER");
        diff.put("targetTable", "W237_COPY");
        diff.put("sampleSize", 100);
        diff.put("sourceConnectorId", "1570390719229726720");
        diff.put("targetConnectorId", "1570390719229726720");
        diff.put("columnSummary", SampleCompareRegistry.summarizeByColumn(diff));
        return diff;
    }

    private static JSONObject identicalDiff() {
        List<Map<String, Object>> src = rows(row("ID", 1, "BAL", 10), row("ID", 2, "BAL", 20));
        JSONObject diff = SampleCompareRegistry.diffRows(src, src, "ID", null);
        diff.put("sourceTable", "ODS_USER");
        diff.put("targetTable", "ODS_USER");
        diff.put("sampleSize", 50);
        diff.put("sourceConnectorId", "C1");
        diff.put("targetConnectorId", "C2");
        return diff;
    }

    @Test
    public void test01_buildRecordFields() {
        JSONObject diff = sampleDiff();
        long at = 1767336000000L;
        JSONObject rec = SampleCompareHistoryRegistry.buildRecord(diff, at);
        assertEquals(String.valueOf(at), rec.getString("id"));
        assertEquals(at, rec.getLongValue("at"));
        assertTrue(rec.getString("atText").matches("^\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}$"));
        assertEquals("ODS_USER", rec.getString("sourceTable"));
        assertEquals("W237_COPY", rec.getString("targetTable"));
        assertEquals("ID", rec.getString("keyColumn"));
        assertEquals(100, rec.getIntValue("sampleSize"));
        assertEquals(2, rec.getIntValue("comparedRows"));
        assertEquals(1, rec.getIntValue("matchedRows"));
        assertEquals(1, rec.getIntValue("mismatchRows"));
        assertEquals(1, rec.getIntValue("missingInSourceCount"));
        assertEquals(1, rec.getIntValue("missingInTargetCount"));
        assertEquals(1, rec.getIntValue("valueMismatchCount"));
        assertFalse(rec.getBooleanValue("identical"));
        assertEquals("1570390719229726720", rec.getString("sourceConnectorId"));
        assertEquals("1570390719229726720", rec.getString("targetConnectorId"));
        assertEquals(1, rec.getJSONArray("mismatchColumns").size());
        assertEquals("BAL", rec.getJSONArray("mismatchColumns").getString(0));
        assertEquals(1, rec.getJSONArray("columnSummary").size());
        assertEquals("BAL", rec.getJSONArray("columnSummary").getJSONObject(0).getString("column"));
        assertTrue(rec.getString("summaryLine").startsWith("抽样比对："));
    }

    @Test
    public void test02_buildRecordIdentical() {
        JSONObject rec = SampleCompareHistoryRegistry.buildRecord(identicalDiff(), 1000L);
        assertTrue(rec.getBooleanValue("identical"));
        assertEquals(0, rec.getIntValue("mismatchRows"));
        assertEquals(0, rec.getIntValue("missingInSourceCount"));
        assertEquals(0, rec.getIntValue("valueMismatchCount"));
        assertEquals(0, rec.getJSONArray("mismatchColumns").size());
        assertEquals(0, rec.getJSONArray("columnSummary").size());
    }

    @Test
    public void test03_buildRecordDefaults() {
        JSONObject rec = SampleCompareHistoryRegistry.buildRecord(new JSONObject(), 5L);
        assertEquals("", rec.getString("sourceTable"));
        assertEquals("", rec.getString("keyColumn"));
        assertEquals(0, rec.getIntValue("sampleSize"));
        assertEquals(0, rec.getIntValue("missingInSourceCount"));
        assertEquals(0, rec.getIntValue("missingInTargetCount"));
        assertEquals(0, rec.getIntValue("valueMismatchCount"));
        assertEquals(0, rec.getJSONArray("mismatchColumns").size());
        assertEquals(0, rec.getJSONArray("columnSummary").size());
        assertFalse(rec.getBooleanValue("identical"));
        assertNotNull(rec.getString("atText"));
    }

    @Test
    public void test04_buildRecordNullRejected() {
        try {
            SampleCompareHistoryRegistry.buildRecord(null, 1L);
            fail("应拒绝空比对结果");
        } catch (IllegalArgumentException e) {
            assertEquals("比对结果为空，无法生成历史记录", e.getMessage());
        }
    }

    @Test
    public void test05_appendRecordOrderAndNullTolerance() {
        JSONArray empty = new JSONArray();
        JSONObject r1 = new JSONObject();
        r1.put("at", 1L);
        JSONObject r2 = new JSONObject();
        r2.put("at", 2L);
        List<JSONObject> h1 = SampleCompareHistoryRegistry.appendRecord(null, r1, 0);
        assertEquals(1, h1.size());
        List<JSONObject> h2 = SampleCompareHistoryRegistry.appendRecord(h1, r2, 0);
        assertEquals(2, h2.size());
        assertEquals(1L, h2.get(0).getLongValue("at"));
        assertEquals(2L, h2.get(1).getLongValue("at"));
        List<JSONObject> h3 = SampleCompareHistoryRegistry.appendRecord(h2, null, 0);
        assertEquals(2, h3.size());
        assertTrue(empty.isEmpty());
    }

    @Test
    public void test06_appendRecordTrimsOldest() {
        List<JSONObject> h = new ArrayList<>();
        for (long i = 1; i <= 3; i++) {
            JSONObject r = new JSONObject();
            r.put("at", i);
            h = SampleCompareHistoryRegistry.appendRecord(h, r, 3);
        }
        assertEquals(3, h.size());
        JSONObject r4 = new JSONObject();
        r4.put("at", 4L);
        h = SampleCompareHistoryRegistry.appendRecord(h, r4, 3);
        assertEquals(3, h.size());
        assertEquals(2L, h.get(0).getLongValue("at"));
        assertEquals(4L, h.get(2).getLongValue("at"));
    }

    @Test
    public void test07_queryNewestFirstAndLimit() {
        List<JSONObject> h = new ArrayList<>();
        h.add(SampleCompareHistoryRegistry.buildRecord(identicalDiff(), 1000L));
        h.add(SampleCompareHistoryRegistry.buildRecord(sampleDiff(), 2000L));
        h.add(SampleCompareHistoryRegistry.buildRecord(identicalDiff(), 3000L));
        JSONObject out = SampleCompareHistoryRegistry.query(h, null, false, null);
        assertEquals(3, out.getIntValue("total"));
        assertEquals(3, out.getIntValue("matched"));
        assertEquals(3, out.getIntValue("returned"));
        assertEquals(2, out.getIntValue("identicalCount"));
        assertEquals(1, out.getIntValue("diffCount"));
        assertEquals(2, out.getIntValue("totalIdentical"));
        assertEquals(1, out.getIntValue("totalDiff"));
        assertEquals(20, out.getIntValue("limit"));
        JSONArray recs = out.getJSONArray("records");
        assertEquals(3000L, recs.getJSONObject(0).getLongValue("at"));
        assertEquals(2000L, recs.getJSONObject(1).getLongValue("at"));
        assertEquals(1000L, recs.getJSONObject(2).getLongValue("at"));
        JSONObject limited = SampleCompareHistoryRegistry.query(h, null, false, "2");
        assertEquals(2, limited.getIntValue("returned"));
        assertEquals(3, limited.getIntValue("matched"));
        assertEquals(3000L, limited.getJSONArray("records").getJSONObject(0).getLongValue("at"));
    }

    @Test
    public void test08_queryKeywordMatchesTableAndColumn() {
        List<JSONObject> h = new ArrayList<>();
        h.add(SampleCompareHistoryRegistry.buildRecord(sampleDiff(), 2000L));
        h.add(SampleCompareHistoryRegistry.buildRecord(identicalDiff(), 3000L));
        JSONObject byTable = SampleCompareHistoryRegistry.query(h, "w237_copy", false, null);
        assertEquals(1, byTable.getIntValue("matched"));
        assertEquals(2000L, byTable.getJSONArray("records").getJSONObject(0).getLongValue("at"));
        JSONObject byIdenticalTable = SampleCompareHistoryRegistry.query(h, "ODS_USER", false, null);
        assertEquals(2, byIdenticalTable.getIntValue("matched"));
        JSONObject byConnector = SampleCompareHistoryRegistry.query(h, "c2", false, null);
        assertEquals(1, byConnector.getIntValue("matched"));
        assertEquals(3000L, byConnector.getJSONArray("records").getJSONObject(0).getLongValue("at"));
        JSONObject none = SampleCompareHistoryRegistry.query(h, "NOT_EXIST", false, null);
        assertEquals(0, none.getIntValue("matched"));
        assertEquals(0, none.getIntValue("returned"));
        assertEquals("比对历史：尚无记录", none.getString("summaryLine"));
    }

    @Test
    public void test09_queryOnlyDiff() {
        List<JSONObject> h = new ArrayList<>();
        h.add(SampleCompareHistoryRegistry.buildRecord(identicalDiff(), 1000L));
        h.add(SampleCompareHistoryRegistry.buildRecord(sampleDiff(), 2000L));
        h.add(SampleCompareHistoryRegistry.buildRecord(identicalDiff(), 3000L));
        JSONObject out = SampleCompareHistoryRegistry.query(h, null, true, null);
        assertEquals(3, out.getIntValue("total"));
        assertEquals(1, out.getIntValue("matched"));
        assertEquals(0, out.getIntValue("identicalCount"));
        assertEquals(1, out.getIntValue("diffCount"));
        assertEquals(2000L, out.getJSONArray("records").getJSONObject(0).getLongValue("at"));
    }

    @Test
    public void test10_queryNullAndEmptyHistory() {
        JSONObject out = SampleCompareHistoryRegistry.query(null, null, false, null);
        assertEquals(0, out.getIntValue("total"));
        assertEquals(0, out.getIntValue("matched"));
        assertEquals(0, out.getIntValue("returned"));
        assertEquals(0, out.getJSONArray("records").size());
        assertEquals("比对历史：尚无记录", out.getString("summaryLine"));
    }

    @Test
    public void test11_normalizeLimitRejectsInvalid() {
        try {
            SampleCompareHistoryRegistry.normalizeLimit("abc");
            fail("应拒绝非整数条数");
        } catch (IllegalArgumentException e) {
            assertEquals("历史条数必须为正整数: abc", e.getMessage());
        }
        try {
            SampleCompareHistoryRegistry.normalizeLimit("0");
            fail("应拒绝 0");
        } catch (IllegalArgumentException e) {
            assertEquals("历史条数必须为正整数: 0", e.getMessage());
        }
        try {
            SampleCompareHistoryRegistry.normalizeLimit("-3");
            fail("应拒绝负数");
        } catch (IllegalArgumentException e) {
            assertEquals("历史条数必须为正整数: -3", e.getMessage());
        }
        assertEquals(20, SampleCompareHistoryRegistry.normalizeLimit("  "));
        assertEquals(20, SampleCompareHistoryRegistry.normalizeLimit(null));
        assertEquals(100, SampleCompareHistoryRegistry.normalizeLimit("500"));
        assertEquals(100, SampleCompareHistoryRegistry.normalizeLimit("9999"));
    }

    @Test
    public void test12_formatHistoryLine() {
        assertEquals("比对历史：尚无记录", SampleCompareHistoryRegistry.formatHistoryLine(0, 0, 0, "2027-01-02 14:40:00"));
        assertEquals("比对历史：尚无记录", SampleCompareHistoryRegistry.formatHistoryLine(-1, 0, 0, null));
        assertEquals("比对历史：命中 3 条（一致 1 · 有差异 2） · 最近 2027-01-02 14:40:00",
                SampleCompareHistoryRegistry.formatHistoryLine(3, 1, 2, "2027-01-02 14:40:00"));
        assertEquals("比对历史：命中 2 条（一致 2 · 有差异 0）",
                SampleCompareHistoryRegistry.formatHistoryLine(2, 2, 0, ""));
    }

    @Test
    public void test13_buildHistoryExportRowsAndOrder() {
        List<JSONObject> h = new ArrayList<>();
        h.add(SampleCompareHistoryRegistry.buildRecord(identicalDiff(), 1000L));
        h.add(SampleCompareHistoryRegistry.buildRecord(sampleDiff(), 2000L));
        JSONObject export = SampleCompareHistoryRegistry.buildHistoryExport(h, null, false);
        assertEquals(2, export.getIntValue("rowCount"));
        String fn = export.getString("fileName");
        assertTrue(fn.matches("^warehouse-sample-compare-history-\\d{8}-\\d{6}\\.csv$"));
        assertEquals("比对历史导出：共 2 条 · 文件 " + fn, export.getString("summaryLine"));
        String csv = export.getString("csv");
        String[] lines = csv.split("\n");
        assertEquals(3, lines.length);
        assertEquals("at,atText,sourceConnectorId,targetConnectorId,sourceTable,targetTable,keyColumn,"
                + "sampleSize,comparedRows,matchedRows,mismatchRows,missingInSourceCount,missingInTargetCount,"
                + "valueMismatchCount,identical,mismatchColumns,summaryLine", lines[0]);
        assertTrue(lines[1].startsWith("2000,"));
        assertTrue(lines[1].contains(",ODS_USER,W237_COPY,ID,100,2,1,1,1,1,1,false,BAL,"));
        assertTrue(lines[2].startsWith("1000,"));
        assertTrue(lines[2].contains(",ODS_USER,ODS_USER,ID,50,2,2,0,0,0,0,true,,抽样比对："));
        assertTrue(csv.endsWith("\n"));
    }

    @Test
    public void test14_buildHistoryExportFilterAndEmpty() {
        List<JSONObject> h = new ArrayList<>();
        h.add(SampleCompareHistoryRegistry.buildRecord(identicalDiff(), 1000L));
        h.add(SampleCompareHistoryRegistry.buildRecord(sampleDiff(), 2000L));
        JSONObject onlyDiff = SampleCompareHistoryRegistry.buildHistoryExport(h, null, true);
        assertEquals(1, onlyDiff.getIntValue("rowCount"));
        assertTrue(onlyDiff.getString("csv").contains("2000,"));
        JSONObject byKw = SampleCompareHistoryRegistry.buildHistoryExport(h, "W237_COPY", false);
        assertEquals(1, byKw.getIntValue("rowCount"));
        JSONObject empty = SampleCompareHistoryRegistry.buildHistoryExport(null, null, false);
        assertEquals(0, empty.getIntValue("rowCount"));
        assertEquals("at,atText,sourceConnectorId,targetConnectorId,sourceTable,targetTable,keyColumn,"
                + "sampleSize,comparedRows,matchedRows,mismatchRows,missingInSourceCount,missingInTargetCount,"
                + "valueMismatchCount,identical,mismatchColumns,summaryLine\n", empty.getString("csv"));
        assertTrue(empty.getString("summaryLine").startsWith("比对历史导出：共 0 条 · 文件 warehouse-sample-compare-history-"));
    }

    @Test
    public void test15_buildHistoryExportCsvEscaping() {
        JSONObject rec = new JSONObject();
        rec.put("at", 7L);
        rec.put("atText", "2027-01-02 14:40:00");
        rec.put("sourceTable", "T,1");
        rec.put("targetTable", "T\"2");
        rec.put("keyColumn", "ID");
        rec.put("summaryLine", "a,b");
        JSONArray cols = new JSONArray();
        cols.add("BAL");
        cols.add("NAME");
        rec.put("mismatchColumns", cols);
        rec.put("identical", false);
        List<JSONObject> h = new ArrayList<>();
        h.add(rec);
        JSONObject export = SampleCompareHistoryRegistry.buildHistoryExport(h, null, false);
        String csv = export.getString("csv");
        assertTrue(csv.contains(",\"T,1\",\"T\"\"2\",ID,"));
        assertTrue(csv.contains(",false,BAL;NAME,\"a,b\"\n"));
        assertEquals(1, export.getIntValue("rowCount"));
    }

    @Test
    public void test16_constantsBaseline() {
        assertEquals(100, SampleCompareHistoryRegistry.MAX_RECORDS);
        assertEquals(20, SampleCompareHistoryRegistry.DEFAULT_LIMIT);
    }
}
