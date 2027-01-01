package org.dbdatasync.biz.warehouse;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Wave226 单测：SQL 模型列级血缘图示化（ColumnLineageGraphRegistry 纯函数——
 * 分层布局 / 环安全 / 画布边界 / 影响高亮 / SVG 渲染与转义 / 播报行 / 端到端链路）。
 */
public class Wave226ColumnLineageGraphTest {

    private static JSONObject lineage(String model, String sql) {
        return ColumnLineageRegistry.buildColumnLineage(model, model, sql);
    }

    private static JSONObject graphOf(List<JSONObject> lineages) {
        return ColumnLineageImpactRegistry.buildGraph(lineages);
    }

    /** 两跳链：ODS_USER.ID/NAME → dwd_user.ID/NAME；dwd_user.ID → dws_user_cnt.ID_CNT */
    private static List<JSONObject> twoHop() {
        List<JSONObject> list = new ArrayList<>();
        list.add(lineage("dwd_user", "SELECT ID, NAME FROM ODS_USER"));
        list.add(lineage("dws_user_cnt", "SELECT COUNT(ID) AS ID_CNT FROM {{ ref('dwd_user') }}"));
        return list;
    }

    /** 三跳链：ODS_USER.ID → dwd_user.ID → dws_mid.ID → ads_final.CNT */
    private static List<JSONObject> chain3() {
        List<JSONObject> list = new ArrayList<>();
        list.add(lineage("dwd_user", "SELECT ID FROM ODS_USER"));
        list.add(lineage("dws_mid", "SELECT ID FROM {{ ref('dwd_user') }}"));
        list.add(lineage("ads_final", "SELECT COUNT(ID) AS CNT FROM {{ ref('dws_mid') }}"));
        return list;
    }

    private static JSONObject nodeBy(JSONObject layout, String id) {
        JSONArray nodes = layout.getJSONArray("nodes");
        for (int i = 0; i < nodes.size(); i++) {
            JSONObject n = nodes.getJSONObject(i);
            if (id.equalsIgnoreCase(n.getString("id"))) {
                return n;
            }
        }
        return null;
    }

    private static JSONObject edgeBy(JSONObject layout, String from, String to) {
        JSONArray edges = layout.getJSONArray("edges");
        for (int i = 0; i < edges.size(); i++) {
            JSONObject e = edges.getJSONObject(i);
            if (from.equalsIgnoreCase(e.getString("from")) && to.equalsIgnoreCase(e.getString("to"))) {
                return e;
            }
        }
        return null;
    }

    /** 手工图：nodes 为 id 字符串数组（偏移 4 为 model/column 拆分），edges 为 [from, to] 对 */
    private static JSONObject manualGraph(String[] ids, String[][] edges) {
        JSONObject g = new JSONObject();
        JSONArray nodes = new JSONArray();
        for (String id : ids) {
            JSONObject n = new JSONObject();
            int dot = id.indexOf('.');
            n.put("id", id);
            n.put("model", dot > 0 ? id.substring(0, dot) : id);
            n.put("column", dot > 0 ? id.substring(dot + 1) : "*");
            n.put("source", Boolean.TRUE);
            n.put("target", Boolean.TRUE);
            nodes.add(n);
        }
        JSONArray edgeArr = new JSONArray();
        for (String[] pair : edges) {
            JSONObject e = new JSONObject();
            int dotF = pair[0].indexOf('.');
            int dotT = pair[1].indexOf('.');
            e.put("from", pair[0]);
            e.put("to", pair[1]);
            e.put("sourceModel", dotF > 0 ? pair[0].substring(0, dotF) : pair[0]);
            e.put("sourceColumn", dotF > 0 ? pair[0].substring(dotF + 1) : "*");
            e.put("targetModel", dotT > 0 ? pair[1].substring(0, dotT) : pair[1]);
            e.put("targetColumn", dotT > 0 ? pair[1].substring(dotT + 1) : "*");
            edgeArr.add(e);
        }
        g.put("nodes", nodes);
        g.put("edges", edgeArr);
        return g;
    }

    // ---------------------------------------------------------------- 分层布局

    @Test
    public void test01_layoutNullAndEmpty() {
        JSONObject l1 = ColumnLineageGraphRegistry.layout(null);
        assertEquals(0, l1.getIntValue("nodeCount"));
        assertEquals(0, l1.getIntValue("edgeCount"));
        assertEquals(0, l1.getIntValue("layerCount"));
        assertEquals(0, l1.getIntValue("width"));
        assertEquals(0, l1.getIntValue("height"));
        JSONObject l2 = ColumnLineageGraphRegistry.layout(new JSONObject());
        assertEquals(0, l2.getIntValue("nodeCount"));
        assertTrue(ColumnLineageGraphRegistry.formatDiagramLine(l1).contains("暂无列级血缘数据"));
        assertEquals("", ColumnLineageGraphRegistry.renderSvg(l1));
        assertEquals("", ColumnLineageGraphRegistry.renderSvg(null));
    }

    @Test
    public void test02_layoutSingleEdge() {
        List<JSONObject> list = new ArrayList<>();
        list.add(lineage("dwd_user", "SELECT ID FROM ODS_USER"));
        JSONObject layout = ColumnLineageGraphRegistry.layout(graphOf(list));
        assertEquals(2, layout.getIntValue("nodeCount"));
        assertEquals(1, layout.getIntValue("edgeCount"));
        assertEquals(2, layout.getIntValue("layerCount"));
        JSONObject src = nodeBy(layout, "ODS_USER.ID");
        JSONObject tgt = nodeBy(layout, "dwd_user.ID");
        assertNotNull(src);
        assertNotNull(tgt);
        assertEquals(0, src.getIntValue("layer"));
        assertEquals(1, tgt.getIntValue("layer"));
        assertEquals(ColumnLineageGraphRegistry.PADDING, src.getIntValue("x"));
        assertEquals(ColumnLineageGraphRegistry.PADDING + ColumnLineageGraphRegistry.NODE_WIDTH
                + ColumnLineageGraphRegistry.LAYER_GAP, tgt.getIntValue("x"));
        assertEquals(src.getIntValue("y"), tgt.getIntValue("y"));
        assertEquals(ColumnLineageGraphRegistry.NODE_WIDTH, src.getIntValue("w"));
        assertEquals(ColumnLineageGraphRegistry.NODE_HEIGHT, src.getIntValue("h"));
    }

    @Test
    public void test03_layoutChainLayers() {
        JSONObject layout = ColumnLineageGraphRegistry.layout(graphOf(chain3()));
        assertEquals(4, layout.getIntValue("nodeCount"));
        assertEquals(3, layout.getIntValue("edgeCount"));
        assertEquals(4, layout.getIntValue("layerCount"));
        assertEquals(0, nodeBy(layout, "ODS_USER.ID").getIntValue("layer"));
        assertEquals(1, nodeBy(layout, "dwd_user.ID").getIntValue("layer"));
        assertEquals(2, nodeBy(layout, "dws_mid.ID").getIntValue("layer"));
        assertEquals(3, nodeBy(layout, "ads_final.CNT").getIntValue("layer"));
        JSONArray layers = layout.getJSONArray("layers");
        assertEquals(4, layers.size());
        assertEquals("ODS_USER.ID", layers.getJSONArray(0).getString(0));
        assertEquals("dwd_user.ID", layers.getJSONArray(1).getString(0));
        assertEquals("dws_mid.ID", layers.getJSONArray(2).getString(0));
        assertEquals("ads_final.CNT", layers.getJSONArray(3).getString(0));
        int x0 = nodeBy(layout, "ODS_USER.ID").getIntValue("x");
        int x1 = nodeBy(layout, "dwd_user.ID").getIntValue("x");
        int x2 = nodeBy(layout, "dws_mid.ID").getIntValue("x");
        int x3 = nodeBy(layout, "ads_final.CNT").getIntValue("x");
        assertTrue(x0 < x1 && x1 < x2 && x2 < x3);
    }

    @Test
    public void test04_layoutDiamondLongestPath() {
        JSONObject g = manualGraph(
                new String[]{"t.a", "m.b", "m.c", "x.d"},
                new String[][]{{"t.a", "m.b"}, {"t.a", "m.c"}, {"m.b", "x.d"}, {"m.c", "x.d"}});
        JSONObject layout = ColumnLineageGraphRegistry.layout(g);
        assertEquals(4, layout.getIntValue("nodeCount"));
        assertEquals(4, layout.getIntValue("edgeCount"));
        assertEquals(3, layout.getIntValue("layerCount"));
        assertEquals(0, nodeBy(layout, "t.a").getIntValue("layer"));
        assertEquals(1, nodeBy(layout, "m.b").getIntValue("layer"));
        assertEquals(1, nodeBy(layout, "m.c").getIntValue("layer"));
        assertEquals(2, nodeBy(layout, "x.d").getIntValue("layer"));
        assertEquals(0, nodeBy(layout, "m.b").getIntValue("row"));
        assertEquals(1, nodeBy(layout, "m.c").getIntValue("row"));
    }

    @Test
    public void test05_layoutNoOverlap() {
        JSONObject g = manualGraph(
                new String[]{"t.a", "m.b", "m.c", "x.d"},
                new String[][]{{"t.a", "m.b"}, {"t.a", "m.c"}, {"m.b", "x.d"}, {"m.c", "x.d"}});
        JSONObject layout = ColumnLineageGraphRegistry.layout(g);
        JSONArray nodes = layout.getJSONArray("nodes");
        for (int i = 0; i < nodes.size(); i++) {
            JSONObject a = nodes.getJSONObject(i);
            for (int j = i + 1; j < nodes.size(); j++) {
                JSONObject b = nodes.getJSONObject(j);
                boolean overlapX = a.getIntValue("x") < b.getIntValue("x") + b.getIntValue("w")
                        && b.getIntValue("x") < a.getIntValue("x") + a.getIntValue("w");
                boolean overlapY = a.getIntValue("y") < b.getIntValue("y") + b.getIntValue("h")
                        && b.getIntValue("y") < a.getIntValue("y") + a.getIntValue("h");
                assertFalse("节点矩形重叠: " + a.getString("id") + " / " + b.getString("id"), overlapX && overlapY);
            }
        }
    }

    @Test
    public void test06_layoutCycleSafe() {
        JSONObject g = manualGraph(
                new String[]{"m.a", "m.b"},
                new String[][]{{"m.a", "m.b"}, {"m.b", "m.a"}});
        JSONObject layout = ColumnLineageGraphRegistry.layout(g);
        assertEquals(2, layout.getIntValue("nodeCount"));
        assertEquals(2, layout.getIntValue("edgeCount"));
        assertTrue(layout.getIntValue("layerCount") >= 2);
        assertTrue(layout.getIntValue("layerCount") < 64);
        JSONArray nodes = layout.getJSONArray("nodes");
        int width = layout.getIntValue("width");
        for (int i = 0; i < nodes.size(); i++) {
            JSONObject n = nodes.getJSONObject(i);
            assertTrue(n.getIntValue("x") >= ColumnLineageGraphRegistry.PADDING);
            assertTrue(n.getIntValue("x") + n.getIntValue("w") <= width);
        }
        JSONArray edges = layout.getJSONArray("edges");
        boolean anyBack = false;
        for (int i = 0; i < edges.size(); i++) {
            if (edges.getJSONObject(i).getBooleanValue("back")) {
                anyBack = true;
            }
        }
        assertTrue(anyBack);
    }

    @Test
    public void test07_layoutSelfLoopSkipped() {
        JSONObject g = manualGraph(
                new String[]{"m.a", "m.b"},
                new String[][]{{"m.a", "m.a"}, {"m.a", "m.b"}});
        JSONObject layout = ColumnLineageGraphRegistry.layout(g);
        assertEquals(0, nodeBy(layout, "m.a").getIntValue("layer"));
        assertEquals(1, nodeBy(layout, "m.b").getIntValue("layer"));
        assertEquals(2, layout.getIntValue("layerCount"));
    }

    @Test
    public void test08_layoutNodesInsideCanvas() {
        JSONObject layout = ColumnLineageGraphRegistry.layout(graphOf(twoHop()));
        int width = layout.getIntValue("width");
        int height = layout.getIntValue("height");
        JSONArray nodes = layout.getJSONArray("nodes");
        for (int i = 0; i < nodes.size(); i++) {
            JSONObject n = nodes.getJSONObject(i);
            assertTrue(n.getIntValue("x") >= ColumnLineageGraphRegistry.PADDING);
            assertTrue(n.getIntValue("y") >= ColumnLineageGraphRegistry.PADDING);
            assertTrue(n.getIntValue("x") + n.getIntValue("w") <= width - ColumnLineageGraphRegistry.PADDING);
            assertTrue(n.getIntValue("y") + n.getIntValue("h") <= height - ColumnLineageGraphRegistry.PADDING);
        }
        assertTrue(width >= 360);
        assertTrue(height >= 96);
    }

    @Test
    public void test09_layoutDuplicateNodesDedup() {
        JSONObject g = new JSONObject();
        JSONArray nodes = new JSONArray();
        JSONObject n1 = new JSONObject();
        n1.put("id", "m.a");
        nodes.add(n1);
        JSONObject n2 = new JSONObject();
        n2.put("id", "M.A");
        nodes.add(n2);
        JSONObject n3 = new JSONObject();
        n3.put("id", "m.b");
        nodes.add(n3);
        g.put("nodes", nodes);
        g.put("edges", new JSONArray());
        JSONObject layout = ColumnLineageGraphRegistry.layout(g);
        assertEquals(2, layout.getIntValue("nodeCount"));
        assertEquals("m.a", layout.getJSONArray("nodes").getJSONObject(0).getString("id"));
    }

    @Test
    public void test10_layoutUnknownEdgeIgnored() {
        JSONObject g = manualGraph(new String[]{"m.a", "m.b"}, new String[][]{{"m.a", "m.b"}});
        JSONObject ghost = new JSONObject();
        ghost.put("id", "ghost.x");
        g.getJSONArray("nodes").add(ghost);
        JSONObject extra = new JSONObject();
        extra.put("from", "m.b");
        extra.put("to", "nowhere.z");
        g.getJSONArray("edges").add(extra);
        JSONObject layout = ColumnLineageGraphRegistry.layout(g);
        assertEquals(1, layout.getIntValue("edgeCount"));
        assertNull(edgeBy(layout, "m.b", "nowhere.z"));
        assertEquals(0, nodeBy(layout, "ghost.x").getIntValue("layer"));
        assertEquals(1, nodeBy(layout, "m.b").getIntValue("layer"));
    }

    // ---------------------------------------------------------------- 影响高亮

    @Test
    public void test11_markHighlightsSpecificColumn() {
        List<JSONObject> lineages = twoHop();
        JSONObject layout = ColumnLineageGraphRegistry.layout(graphOf(lineages));
        JSONObject impact = ColumnLineageImpactRegistry.impactOf(lineages, "ODS_USER", "ID");
        JSONObject marked = ColumnLineageGraphRegistry.markHighlights(layout, impact);
        assertEquals(ColumnLineageGraphRegistry.HL_SOURCE, nodeBy(marked, "ODS_USER.ID").getIntValue("hl"));
        assertEquals(ColumnLineageGraphRegistry.HL_IMPACTED, nodeBy(marked, "dwd_user.ID").getIntValue("hl"));
        assertEquals(ColumnLineageGraphRegistry.HL_IMPACTED, nodeBy(marked, "dws_user_cnt.ID_CNT").getIntValue("hl"));
        assertEquals(ColumnLineageGraphRegistry.HL_NONE, nodeBy(marked, "ODS_USER.NAME").getIntValue("hl"));
        assertEquals(1, marked.getIntValue("sourceCount"));
        assertEquals(2, marked.getIntValue("highlightCount"));
        assertEquals(5, marked.getIntValue("nodeCount"));
        assertEquals(3, marked.getIntValue("edgeCount"));
    }

    @Test
    public void test12_markHighlightsWildcardSource() {
        List<JSONObject> lineages = twoHop();
        JSONObject layout = ColumnLineageGraphRegistry.layout(graphOf(lineages));
        JSONObject impact = ColumnLineageImpactRegistry.impactOf(lineages, "ODS_USER", "");
        JSONObject marked = ColumnLineageGraphRegistry.markHighlights(layout, impact);
        assertEquals(ColumnLineageGraphRegistry.HL_SOURCE, nodeBy(marked, "ODS_USER.ID").getIntValue("hl"));
        assertEquals(ColumnLineageGraphRegistry.HL_SOURCE, nodeBy(marked, "ODS_USER.NAME").getIntValue("hl"));
        assertEquals(ColumnLineageGraphRegistry.HL_IMPACTED, nodeBy(marked, "dwd_user.NAME").getIntValue("hl"));
        assertEquals(2, marked.getIntValue("sourceCount"));
        assertEquals(3, marked.getIntValue("highlightCount"));
    }

    @Test
    public void test13_markHighlightsEdges() {
        List<JSONObject> lineages = twoHop();
        JSONObject layout = ColumnLineageGraphRegistry.layout(graphOf(lineages));
        JSONObject impact = ColumnLineageImpactRegistry.impactOf(lineages, "ODS_USER", "ID");
        JSONObject marked = ColumnLineageGraphRegistry.markHighlights(layout, impact);
        assertTrue(edgeBy(marked, "ODS_USER.ID", "dwd_user.ID").getBooleanValue("hl"));
        assertTrue(edgeBy(marked, "dwd_user.ID", "dws_user_cnt.ID_CNT").getBooleanValue("hl"));
        assertFalse(edgeBy(marked, "ODS_USER.NAME", "dwd_user.NAME").getBooleanValue("hl"));
    }

    @Test
    public void test14_markHighlightsNullImpactUnchanged() {
        JSONObject layout = ColumnLineageGraphRegistry.layout(graphOf(twoHop()));
        JSONObject marked = ColumnLineageGraphRegistry.markHighlights(layout, null);
        assertTrue(marked == layout);
        assertEquals(0, marked.getIntValue("highlightCount"));
        assertEquals(0, marked.getIntValue("sourceCount"));
        assertTrue(ColumnLineageGraphRegistry.markHighlights(null, new JSONObject()) == null);
    }

    @Test
    public void test15_markHighlightsCaseInsensitive() {
        List<JSONObject> lineages = twoHop();
        JSONObject layout = ColumnLineageGraphRegistry.layout(graphOf(lineages));
        JSONObject impact = ColumnLineageImpactRegistry.impactOf(lineages, "ods_user", "id");
        JSONObject marked = ColumnLineageGraphRegistry.markHighlights(layout, impact);
        assertEquals(ColumnLineageGraphRegistry.HL_SOURCE, nodeBy(marked, "ODS_USER.ID").getIntValue("hl"));
        assertEquals(ColumnLineageGraphRegistry.HL_IMPACTED, nodeBy(marked, "dws_user_cnt.ID_CNT").getIntValue("hl"));
    }

    // ---------------------------------------------------------------- SVG 渲染

    @Test
    public void test16_renderSvgStructure() {
        JSONObject layout = ColumnLineageGraphRegistry.layout(graphOf(twoHop()));
        String svg = ColumnLineageGraphRegistry.renderSvg(layout);
        assertTrue(svg.startsWith("<svg "));
        assertTrue(svg.endsWith("</svg>"));
        assertTrue(svg.contains("viewBox=\"0 0 " + layout.getIntValue("width") + " " + layout.getIntValue("height") + "\""));
        assertTrue(svg.contains("<marker id=\"whLineageArrow\""));
        assertTrue(svg.contains("<marker id=\"whLineageArrowHl\""));
        assertTrue(svg.contains("class=\"wh-lineage-svg\""));
        assertTrue(svg.contains("dwd_user.ID"));
        assertTrue(svg.contains("dws_user_cnt.ID_CNT"));
        assertTrue(svg.contains("data-from=\"ODS_USER.ID\""));
        int rects = countOf(svg, "<rect ");
        assertEquals(5, rects);
        int paths = countOf(svg, "class=\"wh-lineage-edge\"") + countOf(svg, "class=\"wh-lineage-edge hl\"");
        assertEquals(3, paths);
        int nodes = countOf(svg, "class=\"wh-lineage-node\"") + countOf(svg, "class=\"wh-lineage-node hl");
        assertEquals(5, nodes);
    }

    @Test
    public void test17_renderSvgEscapesSpecialChars() {
        JSONObject g = manualGraph(new String[]{"a<b&c.\"d\"", "m.e"}, new String[][]{{"a<b&c.\"d\"", "m.e"}});
        JSONObject layout = ColumnLineageGraphRegistry.layout(g);
        String svg = ColumnLineageGraphRegistry.renderSvg(layout);
        assertFalse(svg.contains("a<b&c"));
        assertTrue(svg.contains("&lt;"));
        assertTrue(svg.contains("&amp;"));
        assertTrue(svg.contains("&quot;"));
        assertTrue(svg.contains("data-id=\"a&lt;b&amp;c.&quot;d&quot;\""));
        assertEquals("a&lt;b&gt;&amp;&quot;&#39;", ColumnLineageGraphRegistry.escapeXml("a<b>&\"'"));
        assertEquals("", ColumnLineageGraphRegistry.escapeXml(null));
    }

    @Test
    public void test18_renderSvgHighlightColors() {
        List<JSONObject> lineages = twoHop();
        JSONObject layout = ColumnLineageGraphRegistry.layout(graphOf(lineages));
        JSONObject impact = ColumnLineageImpactRegistry.impactOf(lineages, "ODS_USER", "ID");
        JSONObject marked = ColumnLineageGraphRegistry.markHighlights(layout, impact);
        String svg = ColumnLineageGraphRegistry.renderSvg(marked);
        assertTrue(svg.contains("fill=\"#dbeafe\""));
        assertTrue(svg.contains("fill=\"#fee2e2\""));
        assertTrue(svg.contains("fill=\"#f6f8fa\""));
        assertTrue(svg.contains("whLineageArrowHl"));
        assertTrue(svg.contains("class=\"wh-lineage-node hl-source\""));
        assertTrue(svg.contains("class=\"wh-lineage-node hl-impacted\""));
        String plain = ColumnLineageGraphRegistry.renderSvg(layout);
        assertFalse(plain.contains("hl-source"));
        assertFalse(plain.contains("hl-impacted"));
    }

    @Test
    public void test19_renderBackEdgePath() {
        JSONObject g = manualGraph(
                new String[]{"m.a", "m.b"},
                new String[][]{{"m.a", "m.b"}, {"m.b", "m.a"}});
        JSONObject layout = ColumnLineageGraphRegistry.layout(g);
        String svg = ColumnLineageGraphRegistry.renderSvg(layout);
        assertEquals(2, countOf(svg, "class=\"wh-lineage-edge\"") + countOf(svg, "class=\"wh-lineage-edge hl\""));
        assertTrue(svg.contains("data-from=\"m.b\" data-to=\"m.a\""));
        assertTrue(svg.contains(" C "));
    }

    @Test
    public void test20_truncateLabel() {
        String longId = "very_long_model_name_that_exceeds_limit.column_name";
        assertTrue(longId.length() > ColumnLineageGraphRegistry.LABEL_MAX);
        String cut = ColumnLineageGraphRegistry.truncate(longId);
        assertEquals(ColumnLineageGraphRegistry.LABEL_MAX, cut.length());
        assertTrue(cut.endsWith("…"));
        assertEquals("short.id", ColumnLineageGraphRegistry.truncate("short.id"));
        assertEquals("", ColumnLineageGraphRegistry.truncate(null));
    }

    // ---------------------------------------------------------------- 播报行与端到端

    @Test
    public void test21_formatDiagramLine() {
        List<JSONObject> lineages = twoHop();
        JSONObject layout = ColumnLineageGraphRegistry.layout(graphOf(lineages));
        String plain = ColumnLineageGraphRegistry.formatDiagramLine(layout);
        assertTrue(plain.contains("列级血缘图示 节点 5"));
        assertTrue(plain.contains("边 3"));
        assertTrue(plain.contains("分层 3 层"));
        assertTrue(plain.contains("画布 " + layout.getIntValue("width") + "×" + layout.getIntValue("height")));
        assertFalse(plain.contains("高亮"));
        JSONObject impact = ColumnLineageImpactRegistry.impactOf(lineages, "ODS_USER", "ID");
        JSONObject marked = ColumnLineageGraphRegistry.markHighlights(layout, impact);
        String hlLine = ColumnLineageGraphRegistry.formatDiagramLine(marked);
        assertTrue(hlLine.contains("高亮 源 1 · 受影响 2 节点"));
        assertTrue(ColumnLineageGraphRegistry.formatDiagramLine(null).contains("暂无列级血缘数据"));
    }

    @Test
    public void test22_endToEndChain3Impact() {
        List<JSONObject> lineages = chain3();
        JSONObject layout = ColumnLineageGraphRegistry.layout(graphOf(lineages));
        JSONObject impact = ColumnLineageImpactRegistry.impactOf(lineages, "ODS_USER", "ID");
        assertEquals(3, impact.getIntValue("total"));
        JSONObject marked = ColumnLineageGraphRegistry.markHighlights(layout, impact);
        assertEquals(1, marked.getIntValue("sourceCount"));
        assertEquals(3, marked.getIntValue("highlightCount"));
        assertEquals(ColumnLineageGraphRegistry.HL_IMPACTED, nodeBy(marked, "ads_final.CNT").getIntValue("hl"));
        for (int i = 0; i < marked.getJSONArray("edges").size(); i++) {
            assertTrue(marked.getJSONArray("edges").getJSONObject(i).getBooleanValue("hl"));
        }
        String svg = ColumnLineageGraphRegistry.renderSvg(marked);
        assertTrue(svg.contains("ads_final.CNT"));
        assertTrue(svg.contains("dws_mid.ID"));
        assertEquals(4, countOf(svg, "class=\"wh-lineage-node\"") + countOf(svg, "class=\"wh-lineage-node hl"));
        assertEquals(4, marked.getIntValue("layerCount"));
        JSONObject positive = marked;
        assertEquals(1, positive.getIntValue("sourceCount"));
    }

    private static int countOf(String text, String token) {
        int count = 0;
        int from = 0;
        while (true) {
            int idx = text.indexOf(token, from);
            if (idx < 0) {
                break;
            }
            count++;
            from = idx + token.length();
        }
        return count;
    }
}
