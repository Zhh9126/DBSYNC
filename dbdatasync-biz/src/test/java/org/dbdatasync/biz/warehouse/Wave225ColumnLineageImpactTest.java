package org.dbdatasync.biz.warehouse;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Wave225 单测：SQL 模型列级血缘影响分析（ColumnLineageImpactRegistry 纯函数——
 * 边构建 / 血缘图 / 影响面反查 / 星号通配 / 环安全 / 快照与比对 / 播报行）。
 */
public class Wave225ColumnLineageImpactTest {

    private static JSONObject lineage(String model, String sql) {
        return ColumnLineageRegistry.buildColumnLineage(model, model, sql);
    }

    /** 两跳链：ODS_USER → dwd_user(ID, NAME) → dws_user_cnt(ID_CNT ← COUNT(ID)) */
    private static List<JSONObject> twoHop() {
        List<JSONObject> list = new ArrayList<>();
        list.add(lineage("dwd_user", "SELECT ID, NAME FROM ODS_USER"));
        list.add(lineage("dws_user_cnt", "SELECT COUNT(ID) AS ID_CNT FROM {{ ref('dwd_user') }}"));
        return list;
    }

    private static JSONObject findImpacted(JSONObject impact, String node) {
        JSONArray arr = impact.getJSONArray("impacted");
        for (int i = 0; i < arr.size(); i++) {
            JSONObject it = arr.getJSONObject(i);
            if (node.equalsIgnoreCase(it.getString("node"))) {
                return it;
            }
        }
        return null;
    }

    // ---------------------------------------------------------------- 边与图

    @Test
    public void test01_buildEdges() {
        JSONArray edges = ColumnLineageImpactRegistry.buildEdges(twoHop());
        assertEquals(3, edges.size());
        assertEquals("ODS_USER.ID", edges.getJSONObject(0).getString("from"));
        assertEquals("dwd_user.ID", edges.getJSONObject(0).getString("to"));
        assertEquals("ODS_USER", edges.getJSONObject(0).getString("sourceModel"));
        assertEquals("ID", edges.getJSONObject(0).getString("sourceColumn"));
        assertEquals("dwd_user", edges.getJSONObject(0).getString("targetModel"));
        assertEquals("ID", edges.getJSONObject(0).getString("targetColumn"));
        assertEquals("dwd_user.ID", edges.getJSONObject(2).getString("from"));
        assertEquals("dws_user_cnt.ID_CNT", edges.getJSONObject(2).getString("to"));
    }

    @Test
    public void test02_buildGraphNodes() {
        JSONObject graph = ColumnLineageImpactRegistry.buildGraph(twoHop());
        assertEquals(5, graph.getIntValue("nodeCount"));
        assertEquals(3, graph.getIntValue("edgeCount"));
        JSONArray nodes = graph.getJSONArray("nodes");
        JSONObject dwdId = null;
        JSONObject odsId = null;
        for (int i = 0; i < nodes.size(); i++) {
            JSONObject n = nodes.getJSONObject(i);
            if ("ODS_USER.ID".equals(n.getString("id"))) {
                odsId = n;
            }
            if ("dwd_user.ID".equals(n.getString("id"))) {
                dwdId = n;
            }
        }
        assertNotNull(odsId);
        assertTrue(odsId.getBooleanValue("source"));
        assertFalse(odsId.getBooleanValue("target"));
        assertNotNull(dwdId);
        assertTrue(dwdId.getBooleanValue("source"));
        assertTrue(dwdId.getBooleanValue("target"));
        assertEquals("dwd_user", dwdId.getString("model"));
        assertEquals("ID", dwdId.getString("column"));
    }

    // ---------------------------------------------------------------- 影响面反查

    @Test
    public void test03_directAndIndirect() {
        JSONObject impact = ColumnLineageImpactRegistry.impactOf(twoHop(), "ODS_USER", "ID");
        assertEquals("ODS_USER.ID", impact.getString("source"));
        assertEquals(2, impact.getIntValue("total"));
        assertEquals(1, impact.getIntValue("directCount"));
        assertEquals(1, impact.getIntValue("indirectCount"));
        JSONObject direct = findImpacted(impact, "dwd_user.ID");
        assertNotNull(direct);
        assertEquals(1, direct.getIntValue("depth"));
        assertTrue(direct.getBooleanValue("direct"));
        JSONObject indirect = findImpacted(impact, "dws_user_cnt.ID_CNT");
        assertNotNull(indirect);
        assertEquals(2, indirect.getIntValue("depth"));
        assertFalse(indirect.getBooleanValue("direct"));
        JSONArray path = indirect.getJSONArray("path");
        assertEquals(3, path.size());
        assertEquals("ODS_USER.ID", path.getString(0));
        assertEquals("dwd_user.ID", path.getString(1));
        assertEquals("dws_user_cnt.ID_CNT", path.getString(2));
    }

    @Test
    public void test04_defaultColumnIsTableWildcard() {
        JSONObject impact = ColumnLineageImpactRegistry.impactOf(twoHop(), "ODS_USER", "");
        assertEquals("*", impact.getString("sourceColumn"));
        assertEquals("ODS_USER.*", impact.getString("source"));
        assertEquals(3, impact.getIntValue("total"));
        assertEquals(2, impact.getIntValue("directCount"));
        assertEquals(1, impact.getIntValue("indirectCount"));
    }

    @Test
    public void test05_columnFilterIsolatesBranch() {
        JSONObject impact = ColumnLineageImpactRegistry.impactOf(twoHop(), "ODS_USER", "NAME");
        assertEquals(1, impact.getIntValue("total"));
        assertEquals("dwd_user.NAME", impact.getJSONArray("impacted").getJSONObject(0).getString("node"));
    }

    @Test
    public void test06_starSourceHitsConcreteColumn() {
        List<JSONObject> list = new ArrayList<>();
        list.add(lineage("dwd_copy", "SELECT * FROM {{ ref('ods_src') }}"));
        JSONObject impact = ColumnLineageImpactRegistry.impactOf(list, "ods_src", "ID");
        assertEquals(1, impact.getIntValue("total"));
        assertEquals("dwd_copy.*", impact.getJSONArray("impacted").getJSONObject(0).getString("node"));
        assertTrue(impact.getJSONArray("impacted").getJSONObject(0).getBooleanValue("direct"));
    }

    @Test
    public void test07_starNodePropagatesToCountStar() {
        List<JSONObject> list = new ArrayList<>();
        list.add(lineage("dwd_copy", "SELECT * FROM {{ ref('ods_src') }}"));
        list.add(lineage("dws_cnt", "SELECT COUNT(*) AS CNT FROM {{ ref('dwd_copy') }}"));
        JSONObject impact = ColumnLineageImpactRegistry.impactOf(list, "ods_src", "NAME");
        assertEquals(2, impact.getIntValue("total"));
        assertEquals(1, impact.getIntValue("directCount"));
        assertEquals(1, impact.getIntValue("indirectCount"));
        JSONObject second = findImpacted(impact, "dws_cnt.CNT");
        assertNotNull(second);
        assertEquals(2, second.getIntValue("depth"));
        JSONArray path = second.getJSONArray("path");
        assertEquals("ods_src.NAME", path.getString(0));
        assertEquals("dwd_copy.*", path.getString(1));
        assertEquals("dws_cnt.CNT", path.getString(2));
    }

    @Test
    public void test08_caseInsensitiveModelMatch() {
        JSONObject impact = ColumnLineageImpactRegistry.impactOf(twoHop(), "ods_user", "id");
        assertEquals(2, impact.getIntValue("total"));
        assertEquals("ods_user.id", impact.getString("source"));
        JSONObject direct = findImpacted(impact, "dwd_user.ID");
        assertNotNull(direct);
    }

    @Test
    public void test09_multiTargetsFromOneSource() {
        List<JSONObject> list = new ArrayList<>();
        list.add(lineage("dwd_user", "SELECT ID, NAME FROM ODS_USER"));
        list.add(lineage("dws_a", "SELECT COUNT(ID) AS C1, MAX(NAME) AS C2 FROM {{ ref('dwd_user') }}"));
        JSONObject byId = ColumnLineageImpactRegistry.impactOf(list, "ODS_USER", "ID");
        assertEquals(2, byId.getIntValue("total"));
        assertNotNull(findImpacted(byId, "dws_a.C1"));
        assertEquals(1, byId.getIntValue("indirectCount"));
        JSONObject table = ColumnLineageImpactRegistry.impactOf(list, "dwd_user", "");
        assertEquals(2, table.getIntValue("total"));
        assertEquals(2, table.getIntValue("directCount"));
        assertNotNull(findImpacted(table, "dws_a.C1"));
        assertNotNull(findImpacted(table, "dws_a.C2"));
    }

    @Test
    public void test10_noMatchReturnsEmpty() {
        JSONObject impact = ColumnLineageImpactRegistry.impactOf(twoHop(), "ODS_USER", "NO_SUCH_COL");
        assertEquals(0, impact.getIntValue("total"));
        assertEquals(0, impact.getIntValue("directCount"));
        assertEquals(0, impact.getIntValue("indirectCount"));
        assertEquals("影响分析 ODS_USER.NO_SUCH_COL → 未找到受影响的下游列", impact.getString("summaryLine"));
    }

    @Test
    public void test11_selfCycleTerminates() {
        List<JSONObject> list = new ArrayList<>();
        list.add(lineage("self_ref", "SELECT ID FROM {{ ref('self_ref') }}"));
        JSONObject impact = ColumnLineageImpactRegistry.impactOf(list, "self_ref", "ID");
        assertEquals(1, impact.getIntValue("total"));
        assertEquals(1, impact.getIntValue("directCount"));
        assertEquals(0, impact.getIntValue("indirectCount"));
    }

    @Test
    public void test12_threeHopChain() {
        List<JSONObject> list = new ArrayList<>();
        list.add(lineage("dwd_mid", "SELECT ID, AMT FROM {{ ref('ods_src') }}"));
        list.add(lineage("dws_mid", "SELECT ID AS USER_ID FROM {{ ref('dwd_mid') }}"));
        list.add(lineage("ads_top", "SELECT COUNT(USER_ID) AS CNT FROM {{ ref('dws_mid') }}"));
        JSONObject impact = ColumnLineageImpactRegistry.impactOf(list, "ods_src", "ID");
        assertEquals(3, impact.getIntValue("total"));
        assertEquals(1, impact.getIntValue("directCount"));
        assertEquals(2, impact.getIntValue("indirectCount"));
        JSONObject top = findImpacted(impact, "ads_top.CNT");
        assertNotNull(top);
        assertEquals(3, top.getIntValue("depth"));
        JSONArray path = top.getJSONArray("path");
        assertEquals(4, path.size());
        assertEquals("ods_src.ID", path.getString(0));
        assertEquals("dwd_mid.ID", path.getString(1));
        assertEquals("dws_mid.USER_ID", path.getString(2));
        assertEquals("ads_top.CNT", path.getString(3));
    }

    // ---------------------------------------------------------------- 校验

    @Test
    public void test13_blankSourceRejected() {
        try {
            ColumnLineageImpactRegistry.impactOf(twoHop(), "  ", "ID");
            fail("应拒绝空源模型");
        } catch (IllegalArgumentException e) {
            assertEquals("源模型不能为空", e.getMessage());
        }
    }

    @Test
    public void test14_unknownSourceModelRejected() {
        try {
            ColumnLineageImpactRegistry.impactOf(twoHop(), "ghost_table", "ID");
            fail("应拒绝未知源模型");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage().contains("源模型不存在于列级血缘图: ghost_table"));
        }
    }

    // ---------------------------------------------------------------- 播报行

    @Test
    public void test15_formatImpactLine() {
        String line = ColumnLineageImpactRegistry.formatImpactLine(
                ColumnLineageImpactRegistry.impactOf(twoHop(), "ODS_USER", "ID"));
        assertTrue(line.startsWith("影响分析 ODS_USER.ID → 受影响 2 列（直接 1 · 间接 1）: "));
        assertTrue(line.contains("dwd_user.ID（直接）"));
        assertTrue(line.contains("dws_user_cnt.ID_CNT（间接·2 跳）"));
        assertEquals("影响分析 未执行", ColumnLineageImpactRegistry.formatImpactLine(null));
    }

    // ---------------------------------------------------------------- 快照与比对

    @Test
    public void test16_buildSnapshot() {
        JSONObject snap = ColumnLineageImpactRegistry.buildSnapshot(twoHop(), 1767310000000L);
        assertEquals(1, snap.getIntValue("version"));
        assertEquals(1767310000000L, snap.getLongValue("savedAt"));
        assertEquals(2, snap.getIntValue("modelCount"));
        assertEquals(3, snap.getIntValue("columnCount"));
        assertEquals(0, snap.getIntValue("unresolvedTotal"));
        assertEquals(2, snap.getJSONArray("lineages").size());
        assertNotNull(snap.getString("savedAtText"));
        assertFalse("—".equals(snap.getString("savedAtText")));
    }

    @Test
    public void test17_diffDetectsAddedRemovedChanged() {
        List<JSONObject> prev = twoHop();
        List<JSONObject> curr = new ArrayList<>();
        curr.add(lineage("dwd_user", "SELECT ID, NAME, AGE FROM ODS_USER"));
        curr.add(lineage("dws_new", "SELECT ID FROM {{ ref('dwd_user') }}"));
        JSONObject diff = ColumnLineageImpactRegistry.diffSnapshots(prev, curr, 1767310000000L);
        assertTrue(diff.getBooleanValue("prevExists"));
        assertEquals(1, diff.getIntValue("addedCount"));
        assertEquals(1, diff.getIntValue("removedCount"));
        assertEquals(1, diff.getIntValue("changedCount"));
        assertEquals(0, diff.getIntValue("unchangedCount"));
        assertEquals(3, diff.getIntValue("diffTotal"));
        assertFalse(diff.getBooleanValue("identical"));
        assertEquals("dws_new", diff.getJSONArray("added").getJSONObject(0).getString("model"));
        assertEquals("dws_user_cnt", diff.getJSONArray("removed").getJSONObject(0).getString("model"));
        JSONObject ch = diff.getJSONArray("changed").getJSONObject(0);
        assertEquals("dwd_user", ch.getString("model"));
        assertEquals(2, ch.getIntValue("prevColumnCount"));
        assertEquals(3, ch.getIntValue("currColumnCount"));
        assertTrue(ch.getString("reason").contains("列数变化（2 → 3）"));
        String line = diff.getString("summaryLine");
        assertTrue(line.startsWith("血缘快照对比（基线 "));
        assertTrue(line.contains("新增 1 · 删除 1 · 变更 1 · 未变 0（共 2 模型）"));
    }

    @Test
    public void test18_identicalAndFirstSnapshot() {
        JSONObject same = ColumnLineageImpactRegistry.diffSnapshots(twoHop(), twoHop(), 1767310000000L);
        assertEquals(0, same.getIntValue("diffTotal"));
        assertEquals(2, same.getIntValue("unchangedCount"));
        assertTrue(same.getBooleanValue("identical"));
        assertTrue(same.getString("summaryLine").contains("与基线一致"));

        List<JSONObject> empty = new ArrayList<>();
        JSONObject first = ColumnLineageImpactRegistry.diffSnapshots(empty, twoHop(), 0L);
        assertFalse(first.getBooleanValue("prevExists"));
        assertEquals(2, first.getIntValue("addedCount"));
        assertTrue(first.getString("summaryLine").startsWith("血缘快照对比 首次快照（无历史基线）"));
        assertTrue(first.getString("summaryLine").contains("共 2 模型"));
    }
}
