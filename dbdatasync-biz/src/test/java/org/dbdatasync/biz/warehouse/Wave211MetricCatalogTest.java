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
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Wave211：指标目录与血缘收尾纯函数测试（主题域分组/维度索引/传递上游链/深度/单指标血缘子图）。
 *
 * @author DBDataSync
 * @version 2.2.0
 * @date 2027-01-01
 */
public class Wave211MetricCatalogTest {

    private static JSONObject metric(String name, String type, String sql, List<String> dims, String domain) {
        JSONObject m = new JSONObject();
        m.put("metricName", name);
        m.put("metricType", type);
        m.put("calibreSql", sql);
        m.put("dimensions", dims);
        m.put("domain", domain);
        return m;
    }

    private static JSONArray sample() {
        JSONArray arr = new JSONArray();
        arr.add(metric("用户数", "ATOMIC", "SELECT COUNT(1) AS user_cnt FROM ODS_USER",
                Arrays.asList("日期", "省份"), "用户域"));
        arr.add(metric("用户数占比", "DERIVED",
                "SELECT {{ metric('用户数') }} / (SELECT COUNT(1) FROM ODS_USER) AS ratio FROM DUAL",
                Arrays.asList("日期"), "用户域"));
        arr.add(metric("订单数", "ATOMIC", "SELECT COUNT(1) AS order_cnt FROM ODS_ORDER",
                Arrays.asList("省份"), ""));
        return arr;
    }

    @Test
    public void testGroupByDomainOrderAndCount() {
        Map<String, JSONObject> groups = MetricCatalogRegistry.groupByDomain(sample());
        assertEquals(2, groups.size());
        assertEquals(Arrays.asList("用户域", "未分组"), new ArrayList<>(groups.keySet()));
        JSONObject user = groups.get("用户域");
        assertEquals(2, ((Number) user.get("total")).intValue());
        assertEquals(1, ((Number) user.get("atomicCount")).intValue());
        assertEquals(1, ((Number) user.get("derivedCount")).intValue());
        assertEquals(Arrays.asList("用户数", "用户数占比"), user.getJSONArray("metricNames").toJavaList(String.class));
        JSONObject ungrouped = groups.get("未分组");
        assertEquals(1, ((Number) ungrouped.get("total")).intValue());
        assertEquals(Arrays.asList("订单数"), ungrouped.getJSONArray("metricNames").toJavaList(String.class));
    }

    @Test
    public void testGroupByDomainNullSafe() {
        assertTrue(MetricCatalogRegistry.groupByDomain(null).isEmpty());
        JSONArray empty = new JSONArray();
        empty.add(new JSONObject());
        assertTrue(MetricCatalogRegistry.groupByDomain(empty).isEmpty());
    }

    @Test
    public void testDimensionIndex() {
        Map<String, List<String>> index = MetricCatalogRegistry.dimensionIndex(sample());
        assertEquals(2, index.size());
        assertEquals(Arrays.asList("用户数", "用户数占比"), index.get("日期"));
        assertEquals(Arrays.asList("用户数", "订单数"), index.get("省份"));
    }

    @Test
    public void testDimensionIndexNullAndDedup() {
        assertTrue(MetricCatalogRegistry.dimensionIndex(null).isEmpty());
        JSONArray arr = new JSONArray();
        // 同一指标重复维度（脏数据）只入一次
        arr.add(metric("m1", "ATOMIC", "SELECT 1", Arrays.asList("日期", "日期"), ""));
        Map<String, List<String>> index = MetricCatalogRegistry.dimensionIndex(arr);
        assertEquals(1, index.size());
        assertEquals(Arrays.asList("m1"), index.get("日期"));
        // 无维度指标不入索引
        arr.add(metric("m2", "ATOMIC", "SELECT 2", new ArrayList<String>(), ""));
        index = MetricCatalogRegistry.dimensionIndex(arr);
        assertEquals(1, index.size());
        assertEquals(Arrays.asList("m1"), index.get("日期"));
    }

    @Test
    public void testUpstreamChainTransitive() {
        Map<String, List<String>> depsOf = new LinkedHashMap<>();
        depsOf.put("C", Arrays.asList("B"));
        depsOf.put("B", Arrays.asList("A"));
        depsOf.put("A", new ArrayList<String>());
        List<String> chain = MetricCatalogRegistry.upstreamChain("C", depsOf);
        assertEquals(Arrays.asList("B", "A"), chain);
        assertTrue(MetricCatalogRegistry.upstreamChain("A", depsOf).isEmpty());
    }

    @Test
    public void testUpstreamChainCycleSafeAndNull() {
        Map<String, List<String>> depsOf = new LinkedHashMap<>();
        depsOf.put("A", Arrays.asList("B"));
        depsOf.put("B", Arrays.asList("A"));
        // 环输入不死循环（A 出现在上游链——照实展示，执行层另有环校验拒绝）
        List<String> chain = MetricCatalogRegistry.upstreamChain("A", depsOf);
        assertEquals(Arrays.asList("B", "A"), chain);
        assertTrue(MetricCatalogRegistry.upstreamChain(null, depsOf).isEmpty());
        assertTrue(MetricCatalogRegistry.upstreamChain("A", null).isEmpty());
    }

    @Test
    public void testDepthOf() {
        Map<String, List<String>> depsOf = new LinkedHashMap<>();
        depsOf.put("C", Arrays.asList("B"));
        depsOf.put("B", Arrays.asList("A"));
        depsOf.put("A", new ArrayList<String>());
        assertEquals(0, MetricCatalogRegistry.depthOf("A", depsOf));
        assertEquals(1, MetricCatalogRegistry.depthOf("B", depsOf));
        assertEquals(2, MetricCatalogRegistry.depthOf("C", depsOf));
        assertEquals(0, MetricCatalogRegistry.depthOf("不存在", depsOf));
        assertEquals(0, MetricCatalogRegistry.depthOf(null, null));
        // 环安全
        Map<String, List<String>> cycle = new LinkedHashMap<>();
        cycle.put("A", Arrays.asList("B"));
        cycle.put("B", Arrays.asList("A"));
        assertTrue(MetricCatalogRegistry.depthOf("A", cycle) >= 0);
    }

    @Test
    public void testLineageOfMetricDerived() {
        JSONObject out = MetricCatalogRegistry.lineageOfMetric(sample(), "用户数占比");
        assertNotNull(out);
        assertEquals("用户数占比", out.getString("metricName"));
        assertEquals("DERIVED", out.getString("metricType"));
        assertEquals(Arrays.asList("用户数"), out.getJSONArray("upstream").toJavaList(String.class));
        assertEquals(1, out.getIntValue("upstreamCount"));
        assertEquals(1, out.getIntValue("depth"));
        assertEquals(2, out.getIntValue("nodeCount"));
        assertEquals(1, out.getIntValue("edgeCount"));
        assertEquals(Arrays.asList("用户数", "用户数占比"), out.getJSONArray("order").toJavaList(String.class));
        // 边：用户数 → 用户数占比
        JSONObject edge = out.getJSONArray("edges").getJSONObject(0);
        assertEquals("用户数", edge.getString("from"));
        assertEquals("用户数占比", edge.getString("to"));
        // 目标节点标记（nodes 顺序上游优先：[用户数, 用户数占比]）
        JSONObject targetNode = out.getJSONArray("nodes").getJSONObject(1);
        assertTrue(targetNode.getBooleanValue("target"));
        assertFalse(targetNode.getBooleanValue("missing"));
        assertEquals(1, targetNode.getIntValue("depth"));
        assertEquals(0, out.getJSONArray("nodes").getJSONObject(0).getIntValue("depth"));
    }

    @Test
    public void testLineageOfMetricAtomicSelf() {
        JSONObject out = MetricCatalogRegistry.lineageOfMetric(sample(), "订单数");
        assertNotNull(out);
        assertEquals("订单数", out.getString("metricName"));
        assertEquals(0, out.getIntValue("upstreamCount"));
        assertEquals(0, out.getIntValue("depth"));
        assertEquals(1, out.getIntValue("nodeCount"));
        assertEquals(0, out.getIntValue("edgeCount"));
        assertEquals(0, out.getJSONArray("nodes").getJSONObject(0).getIntValue("depth"));
    }

    @Test
    public void testLineageOfMetricNotFoundAndCase() {
        assertNull(MetricCatalogRegistry.lineageOfMetric(sample(), "不存在指标"));
        assertNull(MetricCatalogRegistry.lineageOfMetric(null, "用户数"));
        assertNull(MetricCatalogRegistry.lineageOfMetric(sample(), null));
        assertNull(MetricCatalogRegistry.lineageOfMetric(sample(), "  "));
        // 大小写不敏感（英文名验证）
        JSONArray arr = new JSONArray();
        arr.add(metric("UserCount", "ATOMIC", "SELECT COUNT(1) AS c FROM T", new ArrayList<String>(), ""));
        JSONObject out = MetricCatalogRegistry.lineageOfMetric(arr, "usercount");
        assertNotNull(out);
        assertEquals("UserCount", out.getString("metricName"));
    }

    @Test
    public void testExecuteUpstreamAnnotationChain() {
        // 组合链路（Wave210 execute 血缘标注）：目录 → 依赖表 → 上游链 + 深度
        JSONArray arr = sample();
        Map<String, List<String>> depsOf = new LinkedHashMap<>();
        Map<String, String> sqlByMetric = new LinkedHashMap<>();
        for (int i = 0; i < arr.size(); i++) {
            JSONObject m = arr.getJSONObject(i);
            String name = m.getString("metricName").trim();
            depsOf.put(name, MetricRegistry.extractMetricRefs(m.getString("calibreSql")));
            sqlByMetric.put(name, m.getString("calibreSql"));
        }
        assertTrue(MetricRegistry.detectCycle(depsOf).isEmpty());
        List<String> upstream = MetricCatalogRegistry.upstreamChain("用户数占比", depsOf);
        assertEquals(Arrays.asList("用户数"), upstream);
        assertEquals(1, MetricCatalogRegistry.depthOf("用户数占比", depsOf));
        // 编译可执行（引用展开成功）
        String compiled = MetricRegistry.compileSql(
                "SELECT {{ metric('用户数') }} / 2 AS half FROM DUAL", sqlByMetric);
        assertTrue(compiled.contains("(SELECT COUNT(1) AS user_cnt FROM ODS_USER)"));
    }
}
