/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.biz.warehouse;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Wave208：质量轮询纯函数测试（groupByModel/resolveConnectorParams/mergeRounds/summarizeRound）。
 *
 * @author DBDataSync
 * @version 2.1.8
 * @date 2027-01-01
 */
public class Wave208QualityReportTest {

    private static JSONObject binding(String modelId, String cid, String db, String schema) {
        JSONObject b = new JSONObject();
        b.put("modelId", modelId);
        b.put("connectorId", cid);
        b.put("database", db);
        b.put("schema", schema);
        return b;
    }

    @Test
    public void testGroupByModelKeepsOrderAndGroups() {
        JSONArray arr = new JSONArray();
        arr.add(binding("m1", "c1", "db1", "sch1"));
        arr.add(binding("m2", "c2", "db2", ""));
        arr.add(binding("m1", "c1b", "db1b", null));
        Map<String, List<JSONObject>> groups = QualityReportService.groupByModel(arr);
        assertEquals(2, groups.size());
        List<String> keys = new ArrayList<>(groups.keySet());
        assertEquals("m1", keys.get(0));
        assertEquals("m2", keys.get(1));
        assertEquals(2, groups.get("m1").size());
        assertEquals(1, groups.get("m2").size());
    }

    @Test
    public void testGroupByModelNullAndMissingId() {
        assertNull(QualityReportService.groupByModel(null).get("m1"));
        JSONArray arr = new JSONArray();
        arr.add(binding("", "c1", null, null));
        arr.add(binding(null, "c2", null, null));
        assertTrue(QualityReportService.groupByModel(arr).isEmpty());
    }

    @Test
    public void testResolveConnectorParamsExplicitWins() {
        List<JSONObject> group = new ArrayList<>();
        group.add(binding("m1", "fallback-cid", "fallback-db", "fallback-sch"));
        Map<String, String> conn = QualityRuleBindingService.resolveConnectorParams(
                group, "explicit-cid", "explicit-db", "explicit-sch");
        assertEquals("explicit-cid", conn.get("connectorId"));
        assertEquals("explicit-db", conn.get("database"));
        assertEquals("explicit-sch", conn.get("schema"));
    }

    @Test
    public void testResolveConnectorParamsFallbackFromBinding() {
        List<JSONObject> group = new ArrayList<>();
        group.add(binding("m1", null, null, null));
        group.add(binding("m1", "cid2", "db2", "sch2"));
        Map<String, String> conn = QualityRuleBindingService.resolveConnectorParams(
                group, null, null, null);
        assertEquals("cid2", conn.get("connectorId"));
        assertEquals("db2", conn.get("database"));
        assertEquals("sch2", conn.get("schema"));
    }

    @Test
    public void testResolveConnectorParamsFieldLevelFallback() {
        List<JSONObject> group = new ArrayList<>();
        group.add(binding("m1", "cid", "db", "sch"));
        Map<String, String> conn = QualityRuleBindingService.resolveConnectorParams(
                group, "explicit-cid", "", null);
        assertEquals("explicit-cid", conn.get("connectorId"));
        assertEquals("db", conn.get("database"));
        assertEquals("sch", conn.get("schema"));
    }

    @Test
    public void testResolveConnectorParamsEmptyWhenNoBindingInfo() {
        Map<String, String> conn = QualityRuleBindingService.resolveConnectorParams(
                new ArrayList<JSONObject>(), null, null, null);
        assertEquals("", conn.get("connectorId"));
        assertEquals("", conn.get("database"));
        assertEquals("", conn.get("schema"));
    }

    @Test
    public void testMergeRoundsAppendsAndEvictsOldest() {
        List<JSONObject> history = new ArrayList<>();
        for (int i = 1; i <= 100; i++) {
            JSONObject r = new JSONObject();
            r.put("seq", i);
            history.add(r);
        }
        JSONObject fresh = new JSONObject();
        fresh.put("seq", 101);
        List<JSONObject> merged = QualityReportService.mergeRounds(history, fresh, 100);
        assertEquals(100, merged.size());
        assertEquals(2, merged.get(0).getIntValue("seq"));
        assertEquals(101, merged.get(99).getIntValue("seq"));
    }

    @Test
    public void testMergeRoundsNullHistoryAndMaxRoundsDefault() {
        List<JSONObject> merged = QualityReportService.mergeRounds(null, new JSONObject(), 0);
        assertEquals(1, merged.size());
        List<JSONObject> empty = QualityReportService.mergeRounds(new ArrayList<JSONObject>(), null, 5);
        assertTrue(empty.isEmpty());
    }

    @Test
    public void testSummarizeRoundAccumulatesAndAllPass() {
        JSONObject round = new JSONObject();
        List<JSONObject> models = new ArrayList<>();
        models.add(modelEntry(4, 3, 1, true, ""));
        models.add(modelEntry(2, 2, 0, true, ""));
        round.put("models", models);
        QualityReportService.summarizeRound(round);
        assertEquals(6, round.getIntValue("checkCount"));
        assertEquals(5, round.getIntValue("passCount"));
        assertEquals(1, round.getIntValue("failCount"));
        assertFalse(round.getBooleanValue("allPass"));
    }

    @Test
    public void testSummarizeRoundErrorEntryFailsAllPass() {
        JSONObject round = new JSONObject();
        List<JSONObject> models = new ArrayList<>();
        models.add(modelEntry(2, 2, 0, false, "连接失败"));
        round.put("models", models);
        QualityReportService.summarizeRound(round);
        assertEquals(0, round.getIntValue("failCount"));
        assertFalse(round.getBooleanValue("allPass"));
    }

    @Test
    public void testSummarizeRoundEmptyModelsAllPass() {
        JSONObject round = new JSONObject();
        round.put("models", new ArrayList<JSONObject>());
        QualityReportService.summarizeRound(round);
        assertTrue(round.getBooleanValue("allPass"));
        assertEquals(0, round.getIntValue("checkCount"));
    }

    private static JSONObject modelEntry(int checkCount, int passCount, int failCount, boolean allPass, String error) {
        JSONObject m = new JSONObject();
        m.put("modelId", "m");
        m.put("checkCount", checkCount);
        m.put("passCount", passCount);
        m.put("failCount", failCount);
        m.put("allPass", allPass);
        m.put("error", error);
        return m;
    }
}
