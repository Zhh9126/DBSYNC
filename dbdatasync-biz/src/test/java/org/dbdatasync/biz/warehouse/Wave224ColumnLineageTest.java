package org.dbdatasync.biz.warehouse;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Wave224 单测：SQL 模型列级血缘（ColumnLineageRegistry 启发式解析纯函数）。
 */
public class Wave224ColumnLineageTest {

    private static JSONArray sourcesOf(JSONObject lineage, String target) {
        JSONArray columns = lineage.getJSONArray("columns");
        for (int i = 0; i < columns.size(); i++) {
            JSONObject c = columns.getJSONObject(i);
            if (target.equals(c.getString("target"))) {
                return c.getJSONArray("sources");
            }
        }
        return null;
    }

    private static String sourceLine(JSONArray sources) {
        if (sources == null || sources.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < sources.size(); i++) {
            JSONObject s = sources.getJSONObject(i);
            if (i > 0) {
                sb.append("|");
            }
            sb.append(s.getString("model")).append(".").append(s.getString("column"));
        }
        return sb.toString();
    }

    @Test
    public void test01_starSingleTable() {
        JSONObject l = ColumnLineageRegistry.buildColumnLineage("dwd_copy", "dwd_copy",
                "SELECT * FROM {{ ref('ods_src') }}");
        assertEquals(1, l.getIntValue("columnCount"));
        assertEquals("ods_src.*", sourceLine(sourcesOf(l, "*")));
        assertTrue(sourcesOf(l, "*").getJSONObject(0).getBooleanValue("star")
                || l.getJSONArray("columns").getJSONObject(0).getBooleanValue("star"));
        JSONArray ups = l.getJSONArray("upstreams");
        assertEquals(1, ups.size());
        assertEquals("ods_src", ups.getString(0));
    }

    @Test
    public void test02_bareColumnsSingleTable() {
        JSONObject l = ColumnLineageRegistry.buildColumnLineage("m", "t",
                "SELECT id, name FROM ODS_USER");
        assertEquals(2, l.getIntValue("columnCount"));
        assertEquals("ODS_USER.id", sourceLine(sourcesOf(l, "id")));
        assertEquals("ODS_USER.name", sourceLine(sourcesOf(l, "name")));
        assertTrue(l.getJSONArray("unresolved").isEmpty());
    }

    @Test
    public void test03_expressionWithAlias() {
        JSONObject l = ColumnLineageRegistry.buildColumnLineage("dws_cnt", "dws_cnt",
                "SELECT COUNT(*) AS CNT FROM {{ ref('dwd_user') }}");
        assertEquals(1, l.getIntValue("columnCount"));
        assertEquals("dwd_user.*", sourceLine(sourcesOf(l, "CNT")));
        assertEquals("dws_cnt 1 列：CNT←dwd_user.*", l.getString("summaryLine"));
    }

    @Test
    public void test04_qualifiedColumnsWithJoin() {
        String sql = "SELECT a.id, b.name FROM t1 a JOIN t2 b ON a.id = b.id";
        JSONObject l = ColumnLineageRegistry.buildColumnLineage("m", "t", sql);
        assertEquals(2, l.getIntValue("columnCount"));
        assertEquals("t1.id", sourceLine(sourcesOf(l, "id")));
        assertEquals("t2.name", sourceLine(sourcesOf(l, "name")));
    }

    @Test
    public void test05_qualifiedNoAlias() {
        String sql = "SELECT t1.id FROM t1";
        JSONObject l = ColumnLineageRegistry.buildColumnLineage("m", "t", sql);
        assertEquals("t1.id", sourceLine(sourcesOf(l, "id")));
    }

    @Test
    public void test06_expressionBareColumn() {
        JSONObject l = ColumnLineageRegistry.buildColumnLineage("m", "t",
                "SELECT id + 1 AS next_id FROM ODS_USER");
        assertEquals("ODS_USER.id", sourceLine(sourcesOf(l, "next_id")));
        JSONArray srcs = sourcesOf(l, "next_id");
        assertTrue(srcs.getJSONObject(0).getBooleanValue("inExpression"));
    }

    @Test
    public void test07_bareMultiTableUnresolved() {
        String sql = "SELECT id FROM t1 JOIN t2 ON t1.id = t2.id";
        JSONObject l = ColumnLineageRegistry.buildColumnLineage("m", "t", sql);
        // 裸列 + 多表 —— 未解析
        JSONArray srcs = sourcesOf(l, "id");
        assertTrue(srcs == null || srcs.isEmpty());
        assertTrue(l.getJSONArray("unresolved").size() >= 1);
    }

    @Test
    public void test08_starMultiTableUnresolved() {
        String sql = "SELECT * FROM t1 JOIN t2 ON t1.id = t2.id";
        JSONObject l = ColumnLineageRegistry.buildColumnLineage("m", "t", sql);
        assertTrue(l.getJSONArray("unresolved").size() >= 1);
    }

    @Test
    public void test09_whereStopsList() {
        String sql = "SELECT id FROM ODS_USER WHERE id > 5";
        JSONObject l = ColumnLineageRegistry.buildColumnLineage("m", "t", sql);
        assertEquals(1, l.getIntValue("columnCount"));
        assertEquals("ODS_USER.id", sourceLine(sourcesOf(l, "id")));
    }

    @Test
    public void test10_emptyAndNull() {
        JSONObject empty = ColumnLineageRegistry.buildColumnLineage("m", "t", "");
        assertEquals(0, empty.getIntValue("columnCount"));
        assertTrue(empty.getJSONArray("unresolved").isEmpty());
        JSONObject nul = ColumnLineageRegistry.buildColumnLineage("m", "t", null);
        assertEquals(0, nul.getIntValue("columnCount"));
        assertEquals("模型 m：SQL 为空（无列级血缘）", nul.getString("summaryLine"));
    }

    @Test
    public void test11_splitTopLevelParens() {
        List<String> parts = ColumnLineageRegistry.splitTopLevel("COUNT(*) AS C, id, concat(a, b) AS d");
        assertEquals(3, parts.size());
        assertEquals("COUNT(*) AS C", parts.get(0).trim());
        assertEquals("concat(a, b) AS d", parts.get(2).trim());
        assertTrue(ColumnLineageRegistry.splitTopLevel("").isEmpty());
        assertTrue(ColumnLineageRegistry.splitTopLevel(null).isEmpty());
    }

    @Test
    public void test12_realModelShapes() {
        // 现有两个真实模型的 SQL 形态
        JSONObject copy = ColumnLineageRegistry.buildColumnLineage("dwd_ods_user_copy", "dwd_ods_user_copy",
                "SELECT * FROM ODS_USER");
        assertEquals("ODS_USER.*", sourceLine(sourcesOf(copy, "*")));
        JSONObject cnt = ColumnLineageRegistry.buildColumnLineage("dws_ods_user_cnt", "dws_ods_user_cnt",
                "SELECT COUNT(*) AS CNT FROM {{ ref('dwd_ods_user_copy') }}");
        assertEquals("dwd_ods_user_copy.*", sourceLine(sourcesOf(cnt, "CNT")));
    }
}
