package org.dbdatasync.biz.warehouse;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * Wave225 单测：跨模型列级血缘链路图（buildLineageGraph 纯函数——向上溯源完整链路）。
 */
public class Wave225LineageGraphTest {

    private static JSONObject lineageOf(String model, String table, String sql) {
        return ColumnLineageRegistry.buildColumnLineage(model, table, sql);
    }

    @Test
    public void test01_realChainTwoLevels() {
        List<JSONObject> lgs = new ArrayList<>();
        lgs.add(lineageOf("dwd_ods_user_copy", "dwd_ods_user_copy", "SELECT * FROM ODS_USER"));
        lgs.add(lineageOf("dws_ods_user_cnt", "dws_ods_user_cnt", "SELECT COUNT(*) AS CNT FROM {{ ref('dwd_ods_user_copy') }}"));
        JSONObject g = ColumnLineageRegistry.buildLineageGraph(lgs);
        assertEquals(2, g.getIntValue("chainCount"));
        JSONArray chains = g.getJSONArray("chains");
        // 链 1：ODS_USER.* → dwd_ods_user_copy.*
        JSONObject c1 = chains.getJSONObject(0);
        List<String> p1 = (List<String>) c1.get("path");
        assertEquals(2, p1.size());
        assertEquals("ODS_USER.*", p1.get(0));
        assertEquals("dwd_ods_user_copy.*", p1.get(1));
        // 链 2：ODS_USER.* → dwd_ods_user_copy.* → dws_ods_user_cnt.CNT
        JSONObject c2 = chains.getJSONObject(1);
        List<String> p2 = (List<String>) c2.get("path");
        assertEquals(3, p2.size());
        assertEquals("ODS_USER.*", p2.get(0));
        assertEquals("dwd_ods_user_copy.*", p2.get(1));
        assertEquals("dws_ods_user_cnt.CNT", p2.get(2));
        assertTrue(g.getString("summaryLine").contains("列级链路 2 条"));
    }

    @Test
    public void test02_singleModelNoUpstream() {
        List<JSONObject> lgs = new ArrayList<>();
        lgs.add(lineageOf("m1", "t1", "SELECT id, name FROM ODS_USER"));
        JSONObject g = ColumnLineageRegistry.buildLineageGraph(lgs);
        assertEquals(2, g.getIntValue("chainCount"));
        List<String> p = (List<String>) g.getJSONArray("chains").getJSONObject(0).get("path");
        assertEquals("ODS_USER.id", p.get(0));
        assertEquals("m1.id", p.get(1));
    }

    @Test
    public void test03_emptyAndNull() {
        assertEquals(0, ColumnLineageRegistry.buildLineageGraph(null).getIntValue("chainCount"));
        assertEquals(0, ColumnLineageRegistry.buildLineageGraph(new ArrayList<JSONObject>()).getIntValue("chainCount"));
        assertEquals("列级链路 0 条", ColumnLineageRegistry.buildLineageGraph(null).getString("summaryLine"));
    }

    @Test
    public void test04_unresolvedNoted() {
        List<JSONObject> lgs = new ArrayList<>();
        // 多表裸列 → 未解析
        lgs.add(lineageOf("m1", "t1", "SELECT id FROM t1 JOIN t2 ON t1.id = t2.id"));
        JSONObject g = ColumnLineageRegistry.buildLineageGraph(lgs);
        assertEquals(1, g.getIntValue("chainCount"));
        JSONObject ch = g.getJSONArray("chains").getJSONObject(0);
        assertEquals("未解析", ch.getString("note"));
        List<String> p = (List<String>) ch.get("path");
        assertEquals(1, p.size());
        assertEquals("m1.id", p.get(0));
    }

    @Test
    public void test05_threeLevelDeepChain() {
        List<JSONObject> lgs = new ArrayList<>();
        lgs.add(lineageOf("dwd", "dwd", "SELECT id FROM ODS_USER"));
        lgs.add(lineageOf("dmid", "dmid", "SELECT id AS id FROM {{ ref('dwd') }}"));
        lgs.add(lineageOf("dws", "dws", "SELECT id AS id FROM {{ ref('dmid') }}"));
        JSONObject g = ColumnLineageRegistry.buildLineageGraph(lgs);
        // 三条链：dwd.id / dmid.id（ODS→dwd→dmid）/ dws.id（ODS→dwd→dmid→dws）
        assertEquals(3, g.getIntValue("chainCount"));
        List<String> p = (List<String>) g.getJSONArray("chains").getJSONObject(2).get("path");
        assertEquals(4, p.size());
        assertEquals("ODS_USER.id", p.get(0));
        assertEquals("dws.id", p.get(3));
    }
}
