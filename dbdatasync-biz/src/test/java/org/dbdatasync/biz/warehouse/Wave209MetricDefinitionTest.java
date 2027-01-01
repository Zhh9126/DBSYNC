/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.biz.warehouse;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Wave209：指标管理纯函数测试（维度解析/引用提取/口径编译/只读校验/环检测/拓扑/血缘）。
 *
 * @author DBDataSync
 * @version 2.1.9
 * @date 2027-01-01
 */
public class Wave209MetricDefinitionTest {

    private static JSONObject metric(String name, String type, String sql, List<String> dims) {
        JSONObject m = new JSONObject();
        m.put("metricName", name);
        m.put("metricType", type);
        m.put("calibreSql", sql);
        m.put("dimensions", dims);
        return m;
    }

    @Test
    public void testParseDimensionsNormalizeAndDedup() {
        List<String> dims = MetricRegistry.parseDimensions("省份, 渠道、日期; 省份，地区");
        assertEquals(Arrays.asList("省份", "渠道", "日期", "地区"), dims);
    }

    @Test
    public void testParseDimensionsNullAndBlank() {
        assertTrue(MetricRegistry.parseDimensions(null).isEmpty());
        assertTrue(MetricRegistry.parseDimensions(" , ， 、 ").isEmpty());
    }

    @Test
    public void testExtractMetricRefsDedupAndQuotes() {
        String sql = "SELECT {{ metric('用户数') }} / {{metric(\"订单数\")}} FROM t WHERE x = {{ metric('用户数') }}";
        assertEquals(Arrays.asList("用户数", "订单数"), MetricRegistry.extractMetricRefs(sql));
        assertTrue(MetricRegistry.extractMetricRefs(null).isEmpty());
        assertTrue(MetricRegistry.extractMetricRefs("SELECT COUNT(1) FROM ods_user").isEmpty());
    }

    @Test
    public void testCompileSqlExpandsSubQuery() {
        Map<String, String> reg = new LinkedHashMap<>();
        reg.put("用户数", "SELECT COUNT(1) FROM ods_user");
        String compiled = MetricRegistry.compileSql(
                "SELECT {{ metric('用户数') }} AS v FROM DUAL", reg);
        assertEquals("SELECT (SELECT COUNT(1) FROM ods_user) AS v FROM DUAL", compiled);
    }

    @Test
    public void testCompileSqlCaseInsensitiveMatch() {
        Map<String, String> reg = new LinkedHashMap<>();
        reg.put("UserCnt", "SELECT COUNT(1) FROM ods_user");
        String compiled = MetricRegistry.compileSql("SELECT {{ metric('usercnt') }} FROM DUAL", reg);
        assertEquals("SELECT (SELECT COUNT(1) FROM ods_user) FROM DUAL", compiled);
    }

    @Test
    public void testCompileSqlRejectsUnregistered() {
        try {
            MetricRegistry.compileSql("SELECT {{ metric('不存在指标') }} FROM DUAL", new LinkedHashMap<String, String>());
            fail("未登记指标应拒绝");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage().contains("不存在指标"));
        }
    }

    @Test
    public void testValidateAtomicOk() {
        assertNull(MetricRegistry.validate("用户数", "ATOMIC", "SELECT COUNT(1) FROM ods_user"));
        assertNull(MetricRegistry.validate("用户数", null, "WITH t AS (SELECT 1 FROM DUAL) SELECT COUNT(1) FROM t"));
    }

    @Test
    public void testValidateRejectsNonSelect() {
        String err = MetricRegistry.validate("坏指标", "ATOMIC", "DELETE FROM ods_user");
        assertNotNull(err);
        assertTrue(err.contains("只读"));
    }

    @Test
    public void testValidateRejectsSemicolon() {
        String err = MetricRegistry.validate("坏指标", "ATOMIC", "SELECT COUNT(1) FROM ods_user; DROP TABLE x");
        assertNotNull(err);
        assertTrue(err.contains("分号"));
    }

    @Test
    public void testValidateRejectsForbiddenKeywordOutsideLiteral() {
        String err = MetricRegistry.validate("坏指标", "ATOMIC", "SELECT COUNT(1) FROM ods_user WHERE 1 = 1 AND FLAG UPDATE");
        assertNotNull(err);
        assertTrue(err.contains("UPDATE"));
        assertNull(MetricRegistry.validate("好指标", "ATOMIC",
                "SELECT COUNT(1) FROM ods_user WHERE TAG = 'DELETE'"));
    }

    @Test
    public void testValidateDerivedRequiresRef() {
        String err = MetricRegistry.validate("活跃率", "DERIVED", "SELECT COUNT(1) FROM ods_user");
        assertNotNull(err);
        assertTrue(err.contains("派生"));
        assertNull(MetricRegistry.validate("活跃率", "DERIVED",
                "SELECT {{ metric('用户数') }} FROM DUAL"));
    }

    @Test
    public void testValidateEmptyNameOrSqlAndBadType() {
        assertTrue(MetricRegistry.validate("", "ATOMIC", "SELECT 1").contains("指标名"));
        assertTrue(MetricRegistry.validate("A", "ATOMIC", "  ").contains("口径 SQL"));
        assertTrue(MetricRegistry.validate("A", "XXX", "SELECT 1").contains("指标类型无效"));
    }

    @Test
    public void testDetectCycleDagIsFree() {
        Map<String, List<String>> deps = new LinkedHashMap<>();
        deps.put("A", new ArrayList<String>());
        deps.put("B", Arrays.asList("A"));
        assertTrue(MetricRegistry.detectCycle(deps).isEmpty());
    }

    @Test
    public void testDetectCycleFindsCycle() {
        Map<String, List<String>> deps = new LinkedHashMap<>();
        deps.put("A", Arrays.asList("B"));
        deps.put("B", Arrays.asList("A"));
        List<String> cycle = MetricRegistry.detectCycle(deps);
        assertTrue(!cycle.isEmpty());
        assertTrue(cycle.contains("A") || cycle.contains("B"));
    }

    @Test
    public void testTopoOrderUpstreamFirst() {
        Map<String, List<String>> deps = new LinkedHashMap<>();
        deps.put("C", Arrays.asList("B"));
        deps.put("B", Arrays.asList("A"));
        deps.put("A", new ArrayList<String>());
        List<String> order = MetricRegistry.topoOrder(deps);
        assertEquals(Arrays.asList("A", "B", "C"), order);
    }

    @Test
    public void testSummarizeCountsAndDimensions() {
        JSONArray arr = new JSONArray();
        arr.add(metric("用户数", "ATOMIC", "SELECT COUNT(1) FROM ods_user", Arrays.asList("日期", "省份")));
        arr.add(metric("活跃率", "DERIVED", "SELECT {{ metric('用户数') }} FROM DUAL", Arrays.asList("日期")));
        JSONObject s = MetricRegistry.summarize(arr);
        assertEquals(2, s.getIntValue("total"));
        assertEquals(1, s.getIntValue("atomicCount"));
        assertEquals(1, s.getIntValue("derivedCount"));
        assertEquals(Arrays.asList("日期", "省份"), s.getJSONArray("dimensions").toJavaList(String.class));
    }

    @Test
    public void testLineageNodesEdgesAndMissingDep() {
        JSONArray arr = new JSONArray();
        arr.add(metric("用户数", "ATOMIC", "SELECT COUNT(1) FROM ods_user", Arrays.asList("日期", "省份")));
        arr.add(metric("活跃率", "DERIVED", "SELECT {{ metric('用户数') }} / {{ metric('总量') }} FROM DUAL",
                Arrays.asList("日期")));
        JSONObject lg = MetricRegistry.lineage(arr);
        assertEquals(3, lg.getIntValue("nodeCount"));
        assertEquals(2, lg.getIntValue("edgeCount"));
        assertTrue(lg.getBooleanValue("cycleFree"));
        boolean foundMissing = false;
        boolean foundEdge = false;
        for (Object o : lg.getJSONArray("nodes")) {
            JSONObject n = (JSONObject) o;
            if ("总量".equals(n.getString("metricName")) && n.getBooleanValue("missing")) {
                foundMissing = true;
            }
        }
        for (Object o : lg.getJSONArray("edges")) {
            JSONObject e = (JSONObject) o;
            if ("用户数".equals(e.getString("from")) && "活跃率".equals(e.getString("to"))) {
                foundEdge = true;
            }
        }
        assertTrue(foundMissing);
        assertTrue(foundEdge);
    }

    @Test
    public void testLineageCycleDetected() {
        JSONArray arr = new JSONArray();
        arr.add(metric("A", "DERIVED", "SELECT {{ metric('B') }} FROM DUAL", new ArrayList<String>()));
        arr.add(metric("B", "DERIVED", "SELECT {{ metric('A') }} FROM DUAL", new ArrayList<String>()));
        JSONObject lg = MetricRegistry.lineage(arr);
        assertTrue(!lg.getBooleanValue("cycleFree"));
        assertTrue(!lg.getJSONArray("cycle").isEmpty());
        assertEquals(2, lg.getIntValue("nodeCount"));
    }
}