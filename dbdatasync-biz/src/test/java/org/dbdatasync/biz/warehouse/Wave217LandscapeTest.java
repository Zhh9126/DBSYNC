package org.dbdatasync.biz.warehouse;

import com.alibaba.fastjson2.JSONObject;
import org.junit.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Wave217 单测：数仓能力全景（LandscapeRegistry 纯函数——六域聚合 + 播报行）。
 */
public class Wave217LandscapeTest {

    private static JSONObject model(String name, String layer, long update) {
        JSONObject m = new JSONObject();
        m.put("name", name);
        m.put("layer", layer);
        m.put("updateTime", update);
        return m;
    }

    @Test
    public void test01_modelsDomain_countsByLayer() {
        List<JSONObject> models = new ArrayList<>();
        models.add(model("用户表", "DWD", 1000L));
        models.add(model("订单表", "DWD", 2000L));
        models.add(model("汇总表", "DWS", 1500L));
        models.add(model("明细表", "", 1200L));
        JSONObject d = LandscapeRegistry.modelsDomain(models);
        assertEquals(LandscapeRegistry.KEY_MODELS, d.getString("key"));
        assertEquals(4, d.getIntValue("count"));
        assertEquals("DWD 2 / DWS 1 / 未分层 1", d.getString("detail"));
        assertEquals(2000L, d.getLongValue("latestAt"));
    }

    @Test
    public void test02_modelsDomain_empty() {
        JSONObject d = LandscapeRegistry.modelsDomain(null);
        assertEquals(0, d.getIntValue("count"));
        assertEquals("无模型", d.getString("detail"));
        assertNull(d.get("latestAt"));
    }

    @Test
    public void test03_qualityDomain_latestRound() {
        List<JSONObject> bindings = new ArrayList<>();
        bindings.add(new JSONObject());
        bindings.add(new JSONObject());
        List<JSONObject> rounds = new ArrayList<>();
        JSONObject r = new JSONObject();
        r.put("verdict", "PASS");
        r.put("passCount", 2);
        r.put("failCount", 0);
        r.put("runAt", 5000L);
        rounds.add(r);
        JSONObject d = LandscapeRegistry.qualityDomain(bindings, rounds);
        assertEquals(2, d.getIntValue("count"));
        assertEquals("最近报告 PASS（通过 2 · 失败 0）", d.getString("detail"));
        assertEquals(5000L, d.getLongValue("latestAt"));
    }

    @Test
    public void test04_qualityDomain_conclusionFallbackAndEmpty() {
        List<JSONObject> rounds = new ArrayList<>();
        JSONObject r = new JSONObject();
        r.put("conclusion", "FAIL");
        r.put("passCount", 1);
        r.put("failCount", 2);
        rounds.add(r);
        JSONObject d = LandscapeRegistry.qualityDomain(null, rounds);
        assertEquals("最近报告 FAIL（通过 1 · 失败 2）", d.getString("detail"));
        // 空报告
        JSONObject empty = LandscapeRegistry.qualityDomain(null, null);
        assertEquals("无报告", empty.getString("detail"));
        assertEquals(0, empty.getIntValue("count"));
    }

    @Test
    public void test05_metricsDomain_latestRun() {
        List<JSONObject> metrics = new ArrayList<>();
        metrics.add(new JSONObject());
        List<JSONObject> runs = new ArrayList<>();
        JSONObject r = new JSONObject();
        r.put("metricName", "用户数");
        r.put("rows", 1);
        r.put("durationMillis", 314);
        r.put("executedAt", 9000L);
        runs.add(r);
        JSONObject d = LandscapeRegistry.metricsDomain(metrics, runs);
        assertEquals(1, d.getIntValue("count"));
        assertEquals("最近执行 用户数（rows 1 · 314ms）", d.getString("detail"));
        assertEquals(9000L, d.getLongValue("latestAt"));
    }

    @Test
    public void test06_scd2Domain_latestRun() {
        List<JSONObject> materials = new ArrayList<>();
        materials.add(new JSONObject());
        List<JSONObject> runs = new ArrayList<>();
        JSONObject r = new JSONObject();
        r.put("modelName", "用户拉链物化");
        r.put("strategy", "sync");
        r.put("insertRows", 20);
        r.put("executedAt", 777L);
        runs.add(r);
        JSONObject d = LandscapeRegistry.scd2Domain(materials, runs);
        assertEquals(1, d.getIntValue("count"));
        assertEquals("最近执行 用户拉链物化（sync · rows 20）", d.getString("detail"));
        assertEquals(777L, d.getLongValue("latestAt"));
        JSONObject empty = LandscapeRegistry.scd2Domain(null, null);
        assertEquals("无执行", empty.getString("detail"));
    }

    @Test
    public void test07_ingestDomain_summaryLine() {
        List<JSONObject> monitors = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            monitors.add(new JSONObject());
        }
        List<JSONObject> runs = new ArrayList<>();
        JSONObject r = new JSONObject();
        r.put("summaryLine", "监控 4 项 · 正常 0 · 延迟 2 · 严重 2");
        r.put("runAt", 12345L);
        runs.add(r);
        JSONObject d = LandscapeRegistry.ingestDomain(monitors, runs);
        assertEquals(4, d.getIntValue("count"));
        assertEquals("监控 4 项 · 正常 0 · 延迟 2 · 严重 2", d.getString("detail"));
        assertEquals(12345L, d.getLongValue("latestAt"));
    }

    @Test
    public void test08_notifyDomain_typeDistribution() {
        List<JSONObject> ns = new ArrayList<>();
        ns.add(notify(IngestOpsRegistry.NOTIFY_NEW_ALERT));
        ns.add(notify(IngestOpsRegistry.NOTIFY_NEW_ALERT));
        ns.add(notify(IngestOpsRegistry.NOTIFY_ONGOING_ALERT));
        ns.add(notify(IngestOpsRegistry.NOTIFY_RECOVERY));
        JSONObject d = LandscapeRegistry.notifyDomain(ns);
        assertEquals(4, d.getIntValue("count"));
        assertEquals("通知 4 条（新增 2 · 持续 1 · 恢复 1）", d.getString("detail"));
        assertNull(d.get("latestAt"));
    }

    private static JSONObject notify(String type) {
        JSONObject n = new JSONObject();
        n.put("type", type);
        return n;
    }

    @Test
    public void test09_buildLandscape_sixDomainsAndTotal() {
        Map<String, List<JSONObject>> s = new LinkedHashMap<>();
        List<JSONObject> models = new ArrayList<>();
        models.add(model("用户表", "DWD", 1000L));
        s.put("models", models);
        s.put("qualityBindings", new ArrayList<JSONObject>());
        s.put("qualityRounds", new ArrayList<JSONObject>());
        s.put("metrics", new ArrayList<JSONObject>());
        s.put("metricRuns", new ArrayList<JSONObject>());
        s.put("materials", new ArrayList<JSONObject>());
        s.put("materialRuns", new ArrayList<JSONObject>());
        s.put("monitors", new ArrayList<JSONObject>());
        s.put("ingestRuns", new ArrayList<JSONObject>());
        s.put("notifications", new ArrayList<JSONObject>());
        JSONObject landscape = LandscapeRegistry.buildLandscape(s);
        assertEquals(6, landscape.getIntValue("domainCount"));
        assertEquals(1, landscape.getIntValue("totalCount"));
        assertNotNull(landscape.getJSONArray("domains"));
        assertEquals("数仓全景：分层建模 1 · 质量规则 0 · 指标管理 0 · 拉链物化 0 · 入仓运维 0 · 告警通知 0（合计 1 项）",
                landscape.getString("summaryLine"));
    }

    @Test
    public void test10_buildLandscape_nullSourcesAndLine() {
        JSONObject landscape = LandscapeRegistry.buildLandscape(null);
        assertEquals(6, landscape.getIntValue("domainCount"));
        assertEquals(0, landscape.getIntValue("totalCount"));
        assertEquals("数仓全景：分层建模 0 · 质量规则 0 · 指标管理 0 · 拉链物化 0 · 入仓运维 0 · 告警通知 0（合计 0 项）",
                landscape.getString("summaryLine"));
        // 空 landscape 播报兜底
        JSONObject empty = new JSONObject();
        assertEquals("数仓全景：暂无数据", LandscapeRegistry.formatLandscapeLine(empty));
        assertEquals("数仓全景：暂无数据", LandscapeRegistry.formatLandscapeLine(null));
    }
}
