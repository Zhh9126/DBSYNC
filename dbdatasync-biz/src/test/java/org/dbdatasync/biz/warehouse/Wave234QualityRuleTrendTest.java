/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.biz.warehouse;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * Wave234：规则维度趋势纯函数测试（展平 / 聚合 / 过滤 / 窗口 / 排序 / 连续失败 / CSV / 播报行）。
 *
 * @author DBDataSync
 * @version 2.2.0
 * @date 2027-01-02
 */
public class Wave234QualityRuleTrendTest {

    private static JSONObject check(String ruleCode, String column, boolean pass) {
        JSONObject c = new JSONObject();
        c.put("ruleCode", ruleCode);
        c.put("column", column);
        c.put("pass", pass);
        return c;
    }

    private static JSONObject model(String modelId, String modelName, JSONObject... checks) {
        JSONObject m = new JSONObject();
        m.put("modelId", modelId);
        m.put("modelName", modelName);
        JSONArray arr = new JSONArray();
        for (JSONObject c : checks) {
            arr.add(c);
        }
        m.put("checks", arr);
        return m;
    }

    private static JSONObject round(long runAt, JSONObject... models) {
        JSONObject r = new JSONObject();
        r.put("runAt", runAt);
        JSONArray arr = new JSONArray();
        for (JSONObject m : models) {
            arr.add(m);
        }
        r.put("models", arr);
        return r;
    }

    /** 三轮样本：NULL_RATE 轮1 两条(1 过 1 失败) / 轮2 过 / 轮3 失败；UNIQUE_PK 三轮全过；轮1 另有 error 模型（无 checks） */
    private static List<JSONObject> sample() {
        List<JSONObject> rounds = new ArrayList<>();
        JSONObject errorModel = new JSONObject();
        errorModel.put("modelId", "m2");
        errorModel.put("error", "connect refused");
        rounds.add(round(1000L, model("m1", "ODS_USER",
                check("NULL_RATE", "NAME", true), check("NULL_RATE", "NAME", false), check("UNIQUE_PK", "ID", true)), errorModel));
        rounds.add(round(2000L, model("m1", "ODS_USER",
                check("NULL_RATE", "NAME", true), check("UNIQUE_PK", "ID", true))));
        rounds.add(round(3000L, model("m1", "ODS_USER",
                check("NULL_RATE", "NAME", false), check("UNIQUE_PK", "ID", true))));
        return rounds;
    }

    @Test
    public void testCollectRuleChecksFlatten() {
        List<JSONObject> flat = QualityTrendRegistry.collectRuleChecks(sample().get(0));
        assertEquals(3, flat.size());
        JSONObject first = flat.get(0);
        assertEquals("m1", first.getString("modelId"));
        assertEquals("ODS_USER", first.getString("modelName"));
        assertEquals("NULL_RATE", first.getString("ruleCode"));
        assertEquals("NAME", first.getString("column"));
        assertTrue(first.getBooleanValue("pass"));
    }

    @Test
    public void testCollectRuleChecksNullSafe() {
        assertTrue(QualityTrendRegistry.collectRuleChecks(null).isEmpty());
        JSONObject empty = new JSONObject();
        assertTrue(QualityTrendRegistry.collectRuleChecks(empty).isEmpty());
        // 无 ruleCode 检查跳过
        JSONObject m = model("m1", "M", new JSONObject());
        JSONObject r = round(1L, m);
        assertTrue(QualityTrendRegistry.collectRuleChecks(r).isEmpty());
    }

    @Test
    public void testBuildRuleTrendAll() {
        JSONObject out = QualityTrendRegistry.buildRuleTrend(sample(), null, 10);
        assertEquals(3, out.getIntValue("roundsInWindow"));
        assertEquals(2, out.getIntValue("ruleCount"));
        JSONArray rules = out.getJSONArray("rules");
        // 排序：failCount 降序 → NULL_RATE(2) 在 UNIQUE_PK(0) 前
        assertEquals("NULL_RATE", rules.getJSONObject(0).getString("ruleCode"));
        assertEquals("UNIQUE_PK", rules.getJSONObject(1).getString("ruleCode"));
        JSONObject nullRate = rules.getJSONObject(0);
        assertEquals(3, nullRate.getIntValue("roundCount"));
        assertEquals(4, nullRate.getIntValue("checkCount"));
        assertEquals(2, nullRate.getIntValue("passCount"));
        assertEquals(2, nullRate.getIntValue("failCount"));
        assertEquals(50.0, nullRate.getDoubleValue("passRate"), 0.0001);
        assertEquals(2, nullRate.getIntValue("failRounds"));
        // 轮3 失败、轮2 通过 → 最近连续 1
        assertEquals(1, nullRate.getIntValue("consecutiveFail"));
        assertEquals("FAIL", nullRate.getString("latestConclusion"));
        assertEquals(1000L, nullRate.getLongValue("firstAt"));
        assertEquals(3000L, nullRate.getLongValue("lastAt"));
        JSONObject uniquePk = rules.getJSONObject(1);
        assertEquals(3, uniquePk.getIntValue("checkCount"));
        assertEquals(0, uniquePk.getIntValue("failCount"));
        assertEquals(100.0, uniquePk.getDoubleValue("passRate"), 0.0001);
        assertEquals(0, uniquePk.getIntValue("consecutiveFail"));
        assertEquals("PASS", uniquePk.getString("latestConclusion"));
    }

    @Test
    public void testBuildRuleTrendFilterIgnoreCase() {
        JSONObject out = QualityTrendRegistry.buildRuleTrend(sample(), "null_rate", 10);
        assertEquals(1, out.getIntValue("ruleCount"));
        assertEquals("NULL_RATE", out.getJSONArray("rules").getJSONObject(0).getString("ruleCode"));
        assertEquals("null_rate", out.getString("ruleCodeFilter"));
    }

    @Test
    public void testBuildRuleTrendWindow() {
        JSONObject out = QualityTrendRegistry.buildRuleTrend(sample(), null, 2);
        assertEquals(2, out.getIntValue("roundsInWindow"));
        JSONObject nullRate = out.getJSONArray("rules").getJSONObject(0);
        assertEquals(2, nullRate.getIntValue("roundCount"));
        assertEquals(2, nullRate.getIntValue("checkCount"));
        assertEquals(1, nullRate.getIntValue("failCount"));
        assertEquals(1, nullRate.getIntValue("consecutiveFail"));
    }

    @Test
    public void testBuildRuleTrendEmpty() {
        assertEquals(0, QualityTrendRegistry.buildRuleTrend(new ArrayList<JSONObject>(), null, 10).getIntValue("ruleCount"));
        assertEquals(0, QualityTrendRegistry.buildRuleTrend(null, null, 10).getIntValue("ruleCount"));
        assertEquals("规则趋势 尚无报告", QualityTrendRegistry.buildRuleTrend(new ArrayList<JSONObject>(), null, 10).getString("summaryLine"));
    }

    @Test
    public void testRuleTrendPointsOrder() {
        JSONObject out = QualityTrendRegistry.buildRuleTrend(sample(), null, 10);
        JSONArray points = out.getJSONArray("rules").getJSONObject(0).getJSONArray("points");
        assertEquals(3, points.size());
        // 旧 → 新
        assertEquals(1000L, points.getJSONObject(0).getLongValue("runAt"));
        assertEquals(3000L, points.getJSONObject(2).getLongValue("runAt"));
        // 轮1 轮内聚合：2 条检查 1 过 1 失败
        JSONObject first = points.getJSONObject(0);
        assertEquals(2, first.getIntValue("checkCount"));
        assertEquals(1, first.getIntValue("passCount"));
        assertEquals(1, first.getIntValue("failCount"));
        assertEquals(50.0, first.getDoubleValue("passRate"), 0.0001);
        assertEquals("FAIL", first.getString("conclusion"));
    }

    @Test
    public void testFormatRuleTrendLine() {
        JSONObject out = QualityTrendRegistry.buildRuleTrend(sample(), null, 10);
        assertEquals("规则趋势 近 3 轮 · 规则 2 个 · 失败规则 1 个 · 最差 NULL_RATE（通过率 50.0%）",
                QualityTrendRegistry.formatRuleTrendLine(out));
        assertEquals("规则趋势 尚无报告",
                QualityTrendRegistry.formatRuleTrendLine(new JSONObject()));
    }

    @Test
    public void testBuildRuleTrendExport() {
        JSONObject out = QualityTrendRegistry.buildRuleTrendExport(sample(), null);
        assertEquals(2, out.getIntValue("rowCount"));
        assertEquals(3, out.getIntValue("totalRounds"));
        assertTrue(out.getString("fileName").startsWith("warehouse-quality-rule-trend-"));
        String csv = out.getString("csv");
        assertTrue(csv.startsWith("ruleCode,roundCount,checkCount"));
        // 3 行（表头 + 2 规则行），NULL_RATE 排序在前
        String[] lines = csv.split("\n");
        assertEquals(3, lines.length);
        assertTrue(lines[1].startsWith("NULL_RATE,"));
        assertTrue(lines[1].contains(",FAIL,"));
        assertTrue(lines[2].startsWith("UNIQUE_PK,"));
    }

    @Test
    public void testBuildRuleTrendExportLimit() {
        // limit=1 → 只看最近一轮：NULL_RATE 1 检查 1 失败、UNIQUE_PK 1 检查 0 失败
        JSONObject out = QualityTrendRegistry.buildRuleTrendExport(sample(), 1);
        assertEquals(2, out.getIntValue("rowCount"));
        String[] lines = out.getString("csv").split("\n");
        assertTrue(lines[1].startsWith("NULL_RATE,1,1,0,1,0.0,1,1,FAIL,"));
        assertTrue(lines[2].startsWith("UNIQUE_PK,1,1,1,0,100.0,0,0,PASS,"));
    }

    @Test
    public void testBuildRuleTrendExportEmpty() {
        JSONObject out = QualityTrendRegistry.buildRuleTrendExport(new ArrayList<JSONObject>(), null);
        assertEquals(0, out.getIntValue("rowCount"));
        assertEquals("ruleCode,roundCount,checkCount,passCount,failCount,passRate,failRounds,consecutiveFail,latestConclusion,firstAt,firstTime,lastAt,lastTime\n",
                out.getString("csv"));
    }

    @Test
    public void testRuleTrendSortFallbackByCode() {
        // 同 failCount 同 passRate → ruleCode 升序
        List<JSONObject> rounds = new ArrayList<>();
        rounds.add(round(100L, model("m1", "M",
                check("ZZ_RULE", "C", true), check("AA_RULE", "C", true))));
        JSONObject out = QualityTrendRegistry.buildRuleTrend(rounds, null, 10);
        assertEquals(2, out.getIntValue("ruleCount"));
        assertEquals("AA_RULE", out.getJSONArray("rules").getJSONObject(0).getString("ruleCode"));
        assertEquals("ZZ_RULE", out.getJSONArray("rules").getJSONObject(1).getString("ruleCode"));
    }

    @Test
    public void testRuleTrendWindowInvalidFallback() {
        // window<=0 → 缺省 10
        JSONObject out = QualityTrendRegistry.buildRuleTrend(sample(), null, 0);
        assertEquals(10, out.getIntValue("window"));
        assertEquals(3, out.getIntValue("roundsInWindow"));
    }
}
