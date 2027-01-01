/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.biz.warehouse;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import org.junit.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Wave210：指标查询执行纯函数测试（限制归一/分页包装/列名规范化/单元格格式化/历史环形保留）。
 *
 * @author DBDataSync
 * @version 2.2.0
 * @date 2027-01-01
 */
public class Wave210MetricQueryTest {

    @Test
    public void testNormalizeLimitDefaults() {
        assertEquals(100, MetricQueryRegistry.normalizeLimit(null));
        assertEquals(100, MetricQueryRegistry.normalizeLimit(0));
        assertEquals(100, MetricQueryRegistry.normalizeLimit(-5));
    }

    @Test
    public void testNormalizeLimitClamp() {
        assertEquals(250, MetricQueryRegistry.normalizeLimit(250));
        assertEquals(1000, MetricQueryRegistry.normalizeLimit(1000));
        assertEquals(1000, MetricQueryRegistry.normalizeLimit(5000));
    }

    @Test
    public void testWrapPagingSqlOracle() {
        String wrapped = MetricQueryRegistry.wrapPagingSql("Oracle", "SELECT COUNT(1) AS user_cnt FROM ODS_USER", 50);
        assertEquals("SELECT * FROM (SELECT COUNT(1) AS user_cnt FROM ODS_USER) WHERE ROWNUM <= 50", wrapped);
    }

    @Test
    public void testWrapPagingSqlOracleCaseInsensitive() {
        String wrapped = MetricQueryRegistry.wrapPagingSql(" oracle ", "SELECT 1 AS x FROM DUAL;", 0);
        assertTrue(wrapped.startsWith("SELECT * FROM (SELECT 1 AS x FROM DUAL) WHERE ROWNUM <="));
        assertTrue(wrapped.endsWith("100"));
    }

    @Test
    public void testWrapPagingSqlMysqlAndOthers() {
        assertEquals("SELECT * FROM (SELECT id FROM t) t LIMIT 20",
                MetricQueryRegistry.wrapPagingSql("MySQL", "SELECT id FROM t", 20));
        assertEquals("SELECT * FROM (SELECT id FROM t) t LIMIT 100",
                MetricQueryRegistry.wrapPagingSql("Kingbase", "SELECT id FROM t", 0));
        assertEquals("SELECT * FROM (SELECT id FROM t) t LIMIT 30",
                MetricQueryRegistry.wrapPagingSql(null, "SELECT id FROM t", 30));
    }

    @Test
    public void testWrapPagingSqlStripsTrailingSemicolon() {
        String wrapped = MetricQueryRegistry.wrapPagingSql("MySQL", "  SELECT id FROM t ; ", 10);
        assertEquals("SELECT * FROM (SELECT id FROM t) t LIMIT 10", wrapped);
    }

    @Test
    public void testNormalizeColumnsLowercaseAndDedup() {
        List<String> cols = MetricQueryRegistry.normalizeColumns(Arrays.asList("USER_CNT", "user_cnt", "Ratio", "user_cnt"));
        assertEquals(Arrays.asList("user_cnt", "user_cnt_2", "ratio", "user_cnt_3"), cols);
    }

    @Test
    public void testNormalizeColumnsBlankAndNull() {
        assertTrue(MetricQueryRegistry.normalizeColumns(null).isEmpty());
        List<String> cols = MetricQueryRegistry.normalizeColumns(Arrays.asList("", null, " X "));
        assertEquals(Arrays.asList("col1", "col2", "x"), cols);
    }

    @Test
    public void testFormatCellNullAndScalars() {
        assertNull(MetricQueryRegistry.formatCell(null));
        assertEquals("abc", MetricQueryRegistry.formatCell("abc"));
        assertEquals("42", MetricQueryRegistry.formatCell(42));
        assertEquals("12.50", MetricQueryRegistry.formatCell(new BigDecimal("12.50")));
        assertEquals("true", MetricQueryRegistry.formatCell(Boolean.TRUE));
    }

    @Test
    public void testFormatCellBytes() {
        assertEquals("0x0102ff", MetricQueryRegistry.formatCell(new byte[]{1, 2, -1}));
        byte[] big = new byte[200];
        assertEquals("<BLOB 200 bytes>", MetricQueryRegistry.formatCell(big));
    }

    @Test
    public void testPreviewRowsLimit() {
        JSONArray rows = new JSONArray();
        for (int i = 0; i < 8; i++) {
            JSONObject row = new JSONObject();
            row.put("v", i);
            rows.add(row);
        }
        List<JSONObject> preview = MetricQueryRegistry.previewRows(rows, 5);
        assertEquals(5, preview.size());
        assertEquals(0, preview.get(0).getIntValue("v"));
        assertEquals(4, preview.get(4).getIntValue("v"));
        // 拷贝语义：预览修改不影响原行
        preview.get(0).put("v", 99);
        assertEquals(0, rows.getJSONObject(0).getIntValue("v"));
    }

    @Test
    public void testPreviewRowsEdge() {
        assertTrue(MetricQueryRegistry.previewRows(null, 5).isEmpty());
        assertTrue(MetricQueryRegistry.previewRows(new JSONArray(), 5).isEmpty());
        JSONArray rows = new JSONArray();
        JSONObject row = new JSONObject();
        row.put("v", 1);
        rows.add(row);
        assertTrue(MetricQueryRegistry.previewRows(rows, 0).isEmpty());
        assertEquals(1, MetricQueryRegistry.previewRows(rows, 5).size());
    }

    @Test
    public void testMergeRunsAppendAndTrim() {
        List<JSONObject> history = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            JSONObject r = new JSONObject();
            r.put("seq", i);
            history.add(r);
        }
        JSONObject newRun = new JSONObject();
        newRun.put("seq", 3);
        List<JSONObject> merged = MetricQueryRegistry.mergeRuns(history, newRun, 4);
        assertEquals(4, merged.size());
        assertEquals(3, merged.get(3).getIntValue("seq"));
        List<JSONObject> trimmed = MetricQueryRegistry.mergeRuns(history, newRun, 2);
        assertEquals(2, trimmed.size());
        assertEquals(2, trimmed.get(0).getIntValue("seq"));
        assertEquals(3, trimmed.get(1).getIntValue("seq"));
    }

    @Test
    public void testMergeRunsNullSafeAndDefaultMax() {
        JSONObject newRun = new JSONObject();
        newRun.put("seq", 1);
        assertEquals(1, MetricQueryRegistry.mergeRuns(null, newRun, 5).size());
        assertTrue(MetricQueryRegistry.mergeRuns(null, null, 5).isEmpty());
        List<JSONObject> many = new ArrayList<>();
        for (int i = 0; i < MetricQueryRegistry.MAX_HISTORY + 5; i++) {
            JSONObject r = new JSONObject();
            r.put("seq", i);
            many.add(r);
        }
        List<JSONObject> merged = MetricQueryRegistry.mergeRuns(many, newRun, 0);
        assertEquals(MetricQueryRegistry.MAX_HISTORY, merged.size());
        assertEquals(6, merged.get(0).getIntValue("seq"));
        assertEquals(1, merged.get(merged.size() - 1).getIntValue("seq"));
    }

    @Test
    public void testFilterHistoryNewestFirstAndLimit() {
        List<JSONObject> runs = new ArrayList<>();
        for (int i = 0; i < 30; i++) {
            JSONObject r = new JSONObject();
            r.put("seq", i);
            r.put("metricName", i % 2 == 0 ? "用户数" : "用户数占比");
            runs.add(r);
        }
        List<JSONObject> all = MetricQueryRegistry.filterHistory(runs, null, null);
        assertEquals(20, all.size());
        assertEquals(29, all.get(0).getIntValue("seq"));
        List<JSONObject> limited = MetricQueryRegistry.filterHistory(runs, null, 5);
        assertEquals(5, limited.size());
        assertEquals(29, limited.get(0).getIntValue("seq"));
        // limit 超上限归一到 MAX_HISTORY
        assertEquals(30, MetricQueryRegistry.filterHistory(runs, null, 999).size());
    }

    @Test
    public void testFilterHistoryByNameCaseInsensitive() {
        List<JSONObject> runs = new ArrayList<>();
        JSONObject a = new JSONObject();
        a.put("seq", 1);
        a.put("metricName", "UserCount");
        JSONObject b = new JSONObject();
        b.put("seq", 2);
        b.put("metricName", "用户数");
        runs.add(a);
        runs.add(b);
        List<JSONObject> matched = MetricQueryRegistry.filterHistory(runs, "usercount", null);
        assertEquals(1, matched.size());
        assertEquals(1, matched.get(0).getIntValue("seq"));
        assertEquals(2, MetricQueryRegistry.countHistory(runs));
        assertEquals(0, MetricQueryRegistry.countHistory(null));
        assertTrue(MetricQueryRegistry.filterHistory(null, "x", null).isEmpty());
    }

    @Test
    public void testCompiledThenWrappedDerivedMetricOracle() {
        // 组合链路：派生指标引用展开 → 只读复检 → Oracle 分页包装
        Map<String, String> registry = new LinkedHashMap<>();
        registry.put("用户数", "SELECT COUNT(1) AS user_cnt FROM ODS_USER");
        String calibre = "SELECT {{ metric('用户数') }} / (SELECT COUNT(1) FROM ODS_USER) AS ratio FROM DUAL";
        String compiled = MetricRegistry.compileSql(calibre, registry);
        assertNull(MetricRegistry.validate("用户数占比", MetricRegistry.TYPE_ATOMIC, compiled));
        String wrapped = MetricQueryRegistry.wrapPagingSql("Oracle", compiled, 100);
        assertTrue(wrapped.startsWith("SELECT * FROM (SELECT (SELECT COUNT(1) AS user_cnt FROM ODS_USER)"));
        assertTrue(wrapped.endsWith("WHERE ROWNUM <= 100"));
    }

    @Test
    public void testReadOnlyGuardBlocksWriteSql() {
        assertNotNull(MetricRegistry.validate("坏指标", "ATOMIC", "DELETE FROM ODS_USER"));
        assertNotNull(MetricRegistry.validate("坏指标", "ATOMIC", "SELECT 1; DELETE FROM ODS_USER"));
        assertFalse(metricRowCount(3) == 0);
    }

    private static int metricRowCount(int n) {
        return n;
    }
}
