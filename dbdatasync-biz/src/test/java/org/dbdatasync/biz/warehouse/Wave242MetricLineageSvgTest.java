package org.dbdatasync.biz.warehouse;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import org.junit.Test;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Wave242 单测：指标血缘图 SVG（MetricLineageSvgRegistry——分层布局 / 节点着色 / 依赖边箭头 /
 * 环徽标 / 目标与未登记引用标记 / XML 注入转义 / 长名截断 / 高度自适应 / 占位与 null 安全）。
 */
public class Wave242MetricLineageSvgTest {

    private static JSONObject node(String name, String type, String... deps) {
        JSONObject n = new JSONObject();
        n.put("metricName", name);
        n.put("metricType", type);
        JSONArray d = new JSONArray();
        for (String dep : deps) {
            d.add(dep);
        }
        n.put("deps", d);
        n.put("dimensions", new JSONArray());
        n.put("missing", Boolean.FALSE);
        return n;
    }

    private static JSONObject edge(String from, String to) {
        JSONObject e = new JSONObject();
        e.put("from", from);
        e.put("to", to);
        return e;
    }

    private static JSONObject fullLineage() {
        JSONArray nodes = new JSONArray();
        nodes.add(node("用户数", "ATOMIC"));
        nodes.add(node("用户数占比", "DERIVED", "用户数"));
        JSONArray edges = new JSONArray();
        edges.add(edge("用户数", "用户数占比"));
        JSONObject l = new JSONObject();
        l.put("nodes", nodes);
        l.put("edges", edges);
        l.put("cycle", new JSONArray());
        l.put("cycleFree", Boolean.TRUE);
        l.put("nodeCount", 2);
        l.put("edgeCount", 1);
        return l;
    }

    private static int count(String text, String token) {
        int c = 0;
        int idx = 0;
        while ((idx = text.indexOf(token, idx)) >= 0) {
            c++;
            idx += token.length();
        }
        return c;
    }

    @Test
    public void test01_nullLineagePlaceholder() {
        JSONObject out = MetricLineageSvgRegistry.buildLineageSvg(null);
        assertTrue(out.getString("svg").startsWith("<svg"));
        assertTrue(out.getString("svg").contains("尚无指标血缘数据"));
        assertTrue(out.getBooleanValue("empty"));
        assertEquals(0, out.getIntValue("nodeCount"));
        assertEquals(0, out.getIntValue("layerCount"));
        assertTrue(out.getString("summaryLine").contains("暂无数据"));
    }

    @Test
    public void test02_emptyNodesPlaceholder() {
        JSONObject l = new JSONObject();
        l.put("nodes", new JSONArray());
        l.put("edges", new JSONArray());
        JSONObject out = MetricLineageSvgRegistry.buildLineageSvg(l);
        assertTrue(out.getString("svg").contains("尚无指标血缘数据"));
        assertTrue(out.getBooleanValue("empty"));
        assertTrue(out.getBooleanValue("cycleFree"));
    }

    @Test
    public void test03_basicTwoLayers() {
        JSONObject out = MetricLineageSvgRegistry.buildLineageSvg(fullLineage());
        String svg = out.getString("svg");
        assertTrue(svg.startsWith("<svg"));
        assertTrue(svg.contains("用户数"));
        assertTrue(svg.contains("用户数占比"));
        assertFalse(out.getBooleanValue("empty"));
        assertEquals(2, out.getIntValue("nodeCount"));
        assertEquals(1, out.getIntValue("edgeCount"));
        assertEquals(2, out.getIntValue("layerCount"));
        assertTrue(out.getBooleanValue("cycleFree"));
        assertEquals(1, count(svg, "marker-end=\"url(#mlArrow)\""));
        assertEquals("指标血缘图：节点 2 个 · 依赖边 1 条 · 层级 2 层 · 无环", out.getString("summaryLine"));
    }

    @Test
    public void test04_depthFieldRespected() {
        JSONObject l = fullLineage();
        l.getJSONArray("nodes").getJSONObject(0).put("depth", 0);
        l.getJSONArray("nodes").getJSONObject(1).put("depth", 1);
        JSONObject out = MetricLineageSvgRegistry.buildLineageSvg(l);
        assertEquals(2, out.getIntValue("layerCount"));
        String svg = out.getString("svg");
        assertTrue(svg.contains("x=\"24.0\""));
        assertTrue(svg.contains("x=\"240.0\""));
    }

    @Test
    public void test05_missingNodeMarked() {
        JSONArray nodes = new JSONArray();
        nodes.add(node("用户数", "ATOMIC"));
        JSONObject miss = node("缺失指标", "");
        miss.put("missing", Boolean.TRUE);
        nodes.add(miss);
        JSONArray edges = new JSONArray();
        edges.add(edge("缺失指标", "用户数"));
        JSONObject l = new JSONObject();
        l.put("nodes", nodes);
        l.put("edges", edges);
        l.put("cycle", new JSONArray());
        l.put("cycleFree", Boolean.TRUE);
        JSONObject out = MetricLineageSvgRegistry.buildLineageSvg(l);
        String svg = out.getString("svg");
        assertTrue(svg.contains("未登记引用"));
        assertTrue(svg.contains(MetricLineageSvgRegistry.MISSING_COLOR));
        assertTrue(svg.contains("stroke-dasharray=\"4,3\""));
    }

    @Test
    public void test06_targetHighlight() {
        JSONObject l = fullLineage();
        l.getJSONArray("nodes").getJSONObject(1).put("target", Boolean.TRUE);
        JSONObject out = MetricLineageSvgRegistry.buildLineageSvg(l);
        String svg = out.getString("svg");
        assertTrue(svg.contains("· 目标"));
        assertTrue(svg.contains("stroke-width=\"3.0\""));
        assertTrue(svg.contains(MetricLineageSvgRegistry.TARGET_COLOR));
    }

    @Test
    public void test07_cycleBadge() {
        JSONObject l = fullLineage();
        JSONArray cycle = new JSONArray();
        cycle.add("a");
        cycle.add("b");
        l.put("cycle", cycle);
        l.put("cycleFree", Boolean.FALSE);
        JSONObject out = MetricLineageSvgRegistry.buildLineageSvg(l);
        assertFalse(out.getBooleanValue("cycleFree"));
        String svg = out.getString("svg");
        assertTrue(svg.contains("存在环"));
        assertTrue(svg.contains("a → b"));
        assertTrue(out.getString("summaryLine").contains("存在环"));
        assertTrue(out.getString("summaryLine").contains("a → b"));
    }

    @Test
    public void test08_xmlEscapeInjection() {
        assertEquals("&lt;a&gt;&amp;&quot;&#39;", MetricLineageSvgRegistry.xmlEscape("<a>&\"'"));
        assertEquals("", MetricLineageSvgRegistry.xmlEscape(null));
        JSONArray nodes = new JSONArray();
        nodes.add(node("<script>&", "ATOMIC"));
        nodes.add(node("x'y", "ATOMIC"));
        JSONObject l = new JSONObject();
        l.put("nodes", nodes);
        l.put("edges", new JSONArray());
        l.put("cycleFree", Boolean.TRUE);
        l.put("cycle", new JSONArray());
        JSONObject out = MetricLineageSvgRegistry.buildLineageSvg(l);
        String svg = out.getString("svg");
        assertFalse(svg.contains("<script>"));
        assertTrue(svg.contains("&lt;script&gt;&amp;"));
        assertTrue(svg.contains("x&#39;y"));
    }

    @Test
    public void test09_longNameTruncated() {
        assertEquals("abc", MetricLineageSvgRegistry.truncate("abc", 3));
        assertEquals("ab…", MetricLineageSvgRegistry.truncate("abcd", 3));
        assertEquals("", MetricLineageSvgRegistry.truncate(null, 3));
        String longName = "超长指标名称超长指标名称超长指标名称超长";
        JSONArray nodes = new JSONArray();
        nodes.add(node(longName, "ATOMIC"));
        JSONObject l = new JSONObject();
        l.put("nodes", nodes);
        l.put("edges", new JSONArray());
        JSONObject out = MetricLineageSvgRegistry.buildLineageSvg(l);
        String svg = out.getString("svg");
        String shown = MetricLineageSvgRegistry.truncate(longName, MetricLineageSvgRegistry.MAX_NAME_LEN);
        assertEquals(MetricLineageSvgRegistry.MAX_NAME_LEN, shown.length());
        assertTrue(svg.contains(shown));
        assertFalse(svg.contains(longName));
    }

    @Test
    public void test10_heightAdaptiveSameLayer() {
        JSONArray nodes = new JSONArray();
        for (int i = 0; i < 5; i++) {
            nodes.add(node("原子指标" + i, "ATOMIC"));
        }
        JSONObject l = new JSONObject();
        l.put("nodes", nodes);
        l.put("edges", new JSONArray());
        JSONObject out = MetricLineageSvgRegistry.buildLineageSvg(l);
        assertTrue(out.getIntValue("height") > MetricLineageSvgRegistry.MIN_HEIGHT);
        assertEquals(1, out.getIntValue("layerCount"));
        assertEquals(5, out.getIntValue("nodeCount"));
        assertTrue(out.getString("summaryLine").contains("依赖边 0 条"));
    }

    @Test
    public void test11_edgeInvalidNodesSkipped() {
        JSONObject l = fullLineage();
        l.getJSONArray("edges").add(edge("幽灵节点", "用户数"));
        l.getJSONArray("edges").add(edge("用户数", "用户数"));
        JSONObject out = MetricLineageSvgRegistry.buildLineageSvg(l);
        assertEquals(1, out.getIntValue("edgeCount"));
    }

    @Test
    public void test12_depthFromDepsThreeLayers() {
        JSONArray nodes = new JSONArray();
        nodes.add(node("A", "ATOMIC"));
        nodes.add(node("B", "DERIVED", "A"));
        nodes.add(node("C", "DERIVED", "B"));
        JSONArray edges = new JSONArray();
        edges.add(edge("A", "B"));
        edges.add(edge("B", "C"));
        JSONObject l = new JSONObject();
        l.put("nodes", nodes);
        l.put("edges", edges);
        l.put("cycleFree", Boolean.TRUE);
        l.put("cycle", new JSONArray());
        JSONObject out = MetricLineageSvgRegistry.buildLineageSvg(l);
        assertEquals(3, out.getIntValue("layerCount"));
        assertEquals(2, out.getIntValue("edgeCount"));
        String svg = out.getString("svg");
        assertTrue(svg.contains("x=\"24.0\""));
        assertTrue(svg.contains("x=\"240.0\""));
        assertTrue(svg.contains("x=\"456.0\""));
    }

    @Test
    public void test13_titleAndLegend() {
        JSONObject out = MetricLineageSvgRegistry.buildLineageSvg(fullLineage());
        String svg = out.getString("svg");
        assertTrue(svg.contains("指标血缘图（节点 2 个 · 依赖边 1 条 · 层级 2 层）"));
        assertTrue(svg.contains("原子指标"));
        assertTrue(svg.contains("派生指标"));
        assertTrue(svg.contains("未登记引用"));
        assertTrue(svg.contains("目标指标"));
        assertTrue(svg.contains("<svg xmlns=\"http://www.w3.org/2000/svg\""));
    }

    @Test
    public void test14_singleAtomicNode() {
        JSONArray nodes = new JSONArray();
        nodes.add(node("用户数", "ATOMIC"));
        JSONObject l = new JSONObject();
        l.put("nodes", nodes);
        l.put("edges", new JSONArray());
        l.put("cycleFree", Boolean.TRUE);
        l.put("cycle", new JSONArray());
        JSONObject out = MetricLineageSvgRegistry.buildLineageSvg(l);
        assertEquals(1, out.getIntValue("nodeCount"));
        assertEquals(0, out.getIntValue("edgeCount"));
        assertEquals(1, out.getIntValue("layerCount"));
        assertEquals(0, count(out.getString("svg"), "marker-end"));
        assertTrue(out.getString("summaryLine").contains("节点 1 个 · 依赖边 0 条 · 层级 1 层"));
    }

    @Test
    public void test15_nullNodeEntriesSafe() {
        JSONObject l = new JSONObject();
        JSONArray nodes = new JSONArray();
        nodes.add(null);
        nodes.add(new JSONObject());
        nodes.add(node("用户数", "ATOMIC"));
        l.put("nodes", nodes);
        JSONObject out = MetricLineageSvgRegistry.buildLineageSvg(l);
        assertEquals(1, out.getIntValue("nodeCount"));
        assertTrue(out.getString("svg").contains("用户数"));
    }

    @Test
    public void test16_subGraphSummaryAndMetricName() {
        JSONObject l = fullLineage();
        l.put("metricName", "用户数占比");
        JSONObject out = MetricLineageSvgRegistry.buildLineageSvg(l);
        assertEquals("用户数占比", out.getString("metricName"));
        assertTrue(out.getString("summaryLine").contains("目标 用户数占比"));
        assertTrue(out.getString("summaryLine").contains("无环"));
        assertTrue(out.getString("svg").contains("指标血缘图：用户数占比"));
    }

    @Test
    public void test17_depthForCycleSafeAndExplicitPriority() {
        Map<String, JSONObject> byName = new LinkedHashMap<String, JSONObject>();
        byName.put("a", node("a", "DERIVED", "b"));
        byName.put("b", node("b", "DERIVED", "a"));
        int d = MetricLineageSvgRegistry.depthFor("a", byName, new LinkedHashMap<String, Integer>(), new HashSet<String>());
        assertTrue(d >= 0);
        JSONObject c = node("c", "DERIVED", "a");
        c.put("depth", 4);
        byName.put("c", c);
        assertEquals(4, MetricLineageSvgRegistry.depthFor("c", byName, new LinkedHashMap<String, Integer>(), new HashSet<String>()));
    }

    @Test
    public void test18_fmtAndConstants() {
        assertEquals("1.3", MetricLineageSvgRegistry.fmt(1.26));
        assertEquals("1.2", MetricLineageSvgRegistry.fmt(1.24));
        assertEquals("0.0", MetricLineageSvgRegistry.fmt(Double.NaN));
        assertEquals("0.0", MetricLineageSvgRegistry.fmt(Double.POSITIVE_INFINITY));
        assertEquals(520, MetricLineageSvgRegistry.MIN_WIDTH);
        assertEquals(220, MetricLineageSvgRegistry.MIN_HEIGHT);
        assertEquals(18, MetricLineageSvgRegistry.MAX_NAME_LEN);
    }
}
