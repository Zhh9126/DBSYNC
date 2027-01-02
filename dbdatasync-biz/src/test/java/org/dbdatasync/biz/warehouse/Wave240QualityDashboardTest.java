package org.dbdatasync.biz.warehouse;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import org.junit.Test;

import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Wave240 单测：质量看板聚合（QualityDashboardRegistry 纯函数——四块聚合 / 综合状态 / 播报行）。
 *
 * <p>入参结构严格对齐真实服务输出：trend() → analysis.latestPassRate 等；
 * alertConfig() → total/unread/types(五计数)/latest/summaryLine；
 * notifyConfig() → enabled/cooldownRounds/notifyCount/unread/webhook{configured,enabled}；
 * QualityRuleBindingService.list() → bindings[{ruleCode,modelId,...}]。</p>
 */
public class Wave240QualityDashboardTest {

    private static JSONObject trend(String direction, double avg, double latest, double min, int points) {
        return trend(direction, avg, latest, min, points, 95.0);
    }

    private static JSONObject trend(String direction, double avg, double latest, double min, int points, double threshold) {
        JSONObject config = new JSONObject();
        config.put("passRateThreshold", threshold);
        config.put("consecutiveFailThreshold", 3);
        config.put("window", 10);
        JSONArray pts = new JSONArray();
        for (int i = 0; i < points; i++) {
            JSONObject p = new JSONObject();
            p.put("runAt", 1000L + i);
            p.put("passRate", 100.0);
            pts.add(p);
        }
        JSONObject analysis = new JSONObject();
        analysis.put("window", 10);
        analysis.put("totalRounds", 70);
        analysis.put("pointCount", points);
        analysis.put("points", pts);
        analysis.put("latestPassRate", latest);
        analysis.put("averagePassRate", avg);
        analysis.put("minPassRate", min);
        analysis.put("maxPassRate", 100.0);
        analysis.put("passRounds", points > 0 ? points - 1 : 0);
        analysis.put("failRounds", points > 0 ? 1 : 0);
        analysis.put("consecutiveFail", 0);
        analysis.put("direction", direction);
        analysis.put("summaryLine", "通过率趋势 10 轮");
        JSONObject t = new JSONObject();
        t.put("config", config);
        t.put("totalRounds", 70);
        t.put("analysis", analysis);
        t.put("summaryLine", "通过率趋势 10 轮 · 平均 96.7%");
        return t;
    }

    private static JSONObject alertBox(int total, int unread, int passRateLow, int consecutiveFail,
                                       int conditionFailed, int conditionRecovered,
                                       String latestType, String latestLevel) {
        JSONObject types = new JSONObject();
        types.put("total", total);
        types.put("passRateLow", passRateLow);
        types.put("consecutiveFail", consecutiveFail);
        types.put("conditionFailed", conditionFailed);
        types.put("conditionRecovered", conditionRecovered);
        JSONObject a = new JSONObject();
        a.put("total", total);
        a.put("unread", unread);
        a.put("types", types);
        if (latestType != null) {
            JSONObject latest = new JSONObject();
            latest.put("type", latestType);
            latest.put("level", latestLevel);
            latest.put("notifyAt", 1700000000000L);
            a.put("latest", latest);
        }
        a.put("summaryLine", "质量告警 共 " + total + " 条 · 未读 " + unread);
        return a;
    }

    private static JSONObject notify(boolean enabled, int cooldown, int notifyCount, int unread,
                                     boolean webhookConfigured, boolean webhookEnabled) {
        JSONObject n = new JSONObject();
        n.put("enabled", enabled);
        n.put("cooldownRounds", cooldown);
        n.put("notifyCount", notifyCount);
        n.put("unread", unread);
        JSONObject wh = new JSONObject();
        wh.put("configured", webhookConfigured);
        if (webhookConfigured) {
            wh.put("url", "http://127.0.0.1/hook");
            wh.put("enabled", webhookEnabled);
        }
        n.put("webhook", wh);
        return n;
    }

    private static JSONArray bindings(String[][] rows) {
        JSONArray arr = new JSONArray();
        for (String[] row : rows) {
            JSONObject b = new JSONObject();
            b.put("modelId", row[0]);
            if (row[1] != null) {
                b.put("ruleCode", row[1]);
            }
            if (row.length > 2 && row[2] != null) {
                b.put("ruleType", row[2]);
            }
            arr.add(b);
        }
        return arr;
    }

    private static String[][] twoBindings() {
        return new String[][] {
                {"m-1", "NULL_RATE"},
                {"m-1", "UNIQUE_PK"}
        };
    }

    @Test
    public void test01_fullDashboardBlocks() {
        JSONObject d = QualityDashboardRegistry.buildDashboard(
                trend("IMPROVING", 96.7, 100.0, 66.7, 10),
                alertBox(16, 10, 3, 1, 5, 7, "CONDITION_RECOVERED", "INFO"),
                notify(true, 2, 6, 0, true, true),
                bindings(twoBindings()));
        JSONObject trendBlock = d.getJSONObject("trend");
        assertEquals("IMPROVING", trendBlock.getString("direction"));
        assertEquals(10, trendBlock.getIntValue("pointCount"));
        assertEquals(0, trendBlock.getIntValue("consecutiveFail"));
        assertFalse(trendBlock.getBooleanValue("empty"));
        assertEquals(100.0, trendBlock.getDoubleValue("latestPassRate"), 0.0001);
        JSONObject alertBlock = d.getJSONObject("alerts");
        assertEquals(16, alertBlock.getIntValue("total"));
        assertEquals(10, alertBlock.getIntValue("unread"));
        assertEquals(5, alertBlock.getJSONObject("types").getIntValue("conditionFailed"));
        assertEquals("CONDITION_RECOVERED", alertBlock.getString("latestType"));
        assertEquals("INFO", alertBlock.getString("latestLevel"));
        JSONObject notifyBlock = d.getJSONObject("notify");
        assertTrue(notifyBlock.getBooleanValue("enabled"));
        assertEquals(2, notifyBlock.getIntValue("cooldownRounds"));
        assertEquals(6, notifyBlock.getIntValue("notifyCount"));
        assertTrue(notifyBlock.getBooleanValue("webhookConfigured"));
        assertTrue(notifyBlock.getBooleanValue("webhookEnabled"));
        JSONObject bindBlock = d.getJSONObject("bindings");
        assertEquals(2, bindBlock.getIntValue("total"));
        assertEquals(1, bindBlock.getIntValue("modelCount"));
        assertEquals(1, ((Map<?, ?>) bindBlock.get("byRuleCode")).get("UNIQUE_PK"));
        assertEquals("HEALTHY", d.getString("status"));
        assertEquals(95.0, d.getDoubleValue("passRateThreshold"), 0.0001);
    }

    @Test
    public void test02_summaryLineFull() {
        JSONObject d = QualityDashboardRegistry.buildDashboard(
                trend("IMPROVING", 96.7, 100.0, 66.7, 10),
                alertBox(16, 10, 3, 1, 5, 7, "CONDITION_RECOVERED", "INFO"),
                notify(true, 2, 6, 0, true, true),
                bindings(twoBindings()));
        assertEquals("质量看板：趋势 IMPROVING（均 96.7% · 最近 100.0%） · 告警 16（未读 10） · 通知已启用 · 绑定 2（NULL_RATE 1 · UNIQUE_PK 1）",
                d.getString("summaryLine"));
    }

    @Test
    public void test03_nullInputsSafe() {
        JSONObject d = QualityDashboardRegistry.buildDashboard(null, null, null, null);
        assertEquals("质量看板：趋势 — · 告警 0 · 绑定 0", d.getString("summaryLine"));
        assertEquals(0, d.getJSONObject("bindings").getIntValue("total"));
        assertTrue(((Map<?, ?>) d.getJSONObject("bindings").get("byRuleCode")).isEmpty());
        assertTrue(d.getJSONObject("trend").getBooleanValue("empty"));
        assertEquals("UNKNOWN", d.getString("status"));
        assertEquals(95.0, d.getDoubleValue("passRateThreshold"), 0.0001);
        assertNull(d.getJSONObject("alerts").get("latestType"));
        assertNull(d.getJSONObject("notify").get("enabled"));
    }

    @Test
    public void test04_emptyInputs() {
        JSONObject d = QualityDashboardRegistry.buildDashboard(new JSONObject(), new JSONObject(),
                new JSONObject(), new JSONArray());
        assertEquals("质量看板：趋势 — · 告警 0（未读 0） · 通知未启用 · 绑定 0", d.getString("summaryLine"));
        assertEquals("UNKNOWN", d.getString("status"));
    }

    @Test
    public void test05_ruleCodeFallbackAndUnknown() {
        JSONArray arr = new JSONArray();
        JSONObject b1 = new JSONObject();
        b1.put("ruleType", "FRESHNESS");
        b1.put("modelId", "m-1");
        arr.add(b1);
        JSONObject b2 = new JSONObject();
        b2.put("modelId", "m-2");
        arr.add(b2);
        JSONObject d = QualityDashboardRegistry.buildDashboard(null, null, null, arr);
        Map<?, ?> byRule = (Map<?, ?>) d.getJSONObject("bindings").get("byRuleCode");
        assertEquals(1, byRule.get("FRESHNESS"));
        assertEquals(1, byRule.get("UNKNOWN"));
        assertEquals(2, d.getJSONObject("bindings").getIntValue("modelCount"));
    }

    @Test
    public void test06_manyRulesTruncatedInLine() {
        String[][] rows = new String[][] {
                {"m-1", "NULL_RATE"},
                {"m-1", "UNIQUE_PK"},
                {"m-1", "ENUM_VALID"},
                {"m-1", "ROW_BASELINE"},
                {"m-1", "REGEX_MATCH"}
        };
        JSONObject d = QualityDashboardRegistry.buildDashboard(null, null, null, bindings(rows));
        String line = d.getString("summaryLine");
        assertTrue(line.contains("NULL_RATE 1 · UNIQUE_PK 1 · ENUM_VALID 1"));
        assertTrue(line.contains("· …"));
        assertTrue(line.endsWith("）"));
        assertFalse(line.contains("ROW_BASELINE 1"));
    }

    @Test
    public void test07_formatNullSafe() {
        assertEquals("质量看板无数据", QualityDashboardRegistry.formatLine(null));
    }

    @Test
    public void test08_statusAttentionWhenLatestBelowThreshold() {
        JSONObject d = QualityDashboardRegistry.buildDashboard(
                trend("WORSENING", 80.0, 66.7, 66.7, 10),
                null, null, null);
        assertEquals("ATTENTION", d.getString("status"));
        assertEquals("质量看板：趋势 WORSENING（均 80.0% · 最近 66.7%） · 告警 0 · 绑定 0", d.getString("summaryLine"));
    }

    @Test
    public void test09_thresholdFromTrendConfig() {
        JSONObject d = QualityDashboardRegistry.buildDashboard(
                trend("STABLE", 96.0, 96.0, 96.0, 5, 60.0),
                null, null, null);
        assertEquals(60.0, d.getDoubleValue("passRateThreshold"), 0.0001);
        assertEquals("HEALTHY", d.getString("status"));
    }

    @Test
    public void test10_statusUnknownWhenNoPoints() {
        JSONObject t = trend("NONE", 0.0, 50.0, 50.0, 0);
        JSONObject d = QualityDashboardRegistry.buildDashboard(t, null, null, null);
        assertEquals("UNKNOWN", d.getString("status"));
        assertTrue(d.getJSONObject("trend").getBooleanValue("empty"));
    }

    @Test
    public void test11_notifyDisabledAndWebhookUnconfigured() {
        JSONObject d = QualityDashboardRegistry.buildDashboard(
                trend("IMPROVING", 96.7, 100.0, 66.7, 10),
                null,
                notify(false, 3, 0, 0, false, false),
                null);
        JSONObject notifyBlock = d.getJSONObject("notify");
        assertFalse(notifyBlock.getBooleanValue("enabled"));
        assertFalse(notifyBlock.getBooleanValue("webhookConfigured"));
        assertFalse(notifyBlock.getBooleanValue("webhookEnabled"));
        assertTrue(d.getString("summaryLine").contains("通知未启用"));
        assertFalse(d.getString("summaryLine").contains("未读 0）· 通知"));
    }

    @Test
    public void test12_bindingsDistinctModelCount() {
        String[][] rows = new String[][] {
                {"m-1", "NULL_RATE"},
                {"m-1", "UNIQUE_PK"},
                {"m-2", "NULL_RATE"}
        };
        JSONObject d = QualityDashboardRegistry.buildDashboard(null, null, null, bindings(rows));
        JSONObject bindBlock = d.getJSONObject("bindings");
        assertEquals(3, bindBlock.getIntValue("total"));
        assertEquals(2, bindBlock.getIntValue("modelCount"));
        assertEquals(2, ((Map<?, ?>) bindBlock.get("byRuleCode")).get("NULL_RATE"));
    }

    @Test
    public void test13_alertLatestAbsent() {
        JSONObject d = QualityDashboardRegistry.buildDashboard(
                null,
                alertBox(4, 2, 1, 1, 1, 1, null, null),
                null, null);
        JSONObject alertBlock = d.getJSONObject("alerts");
        assertEquals(4, alertBlock.getIntValue("total"));
        assertNull(alertBlock.get("latestType"));
        assertNull(alertBlock.get("latestLevel"));
        assertNotNull(alertBlock.getJSONObject("types"));
    }

    @Test
    public void test14_noAlertBoxUnreadOmitted() {
        JSONObject d = QualityDashboardRegistry.buildDashboard(
                trend("IMPROVING", 96.7, 100.0, 66.7, 10),
                null, null, null);
        String line = d.getString("summaryLine");
        assertTrue(line.contains("· 告警 0 ·"));
        assertFalse(line.contains("未读"));
        assertEquals(0, d.getJSONObject("alerts").getIntValue("total"));
    }

    @Test
    public void test15_trendDirectionNullFallsBackDash() {
        JSONObject t = new JSONObject();
        t.put("analysis", new JSONObject());
        JSONObject d = QualityDashboardRegistry.buildDashboard(t, null, null, null);
        assertTrue(d.getString("summaryLine").startsWith("质量看板：趋势 —"));
        assertEquals("UNKNOWN", d.getString("status"));
    }

    @Test
    public void test16_singleRuleNoTruncation() {
        String[][] rows = new String[][] {{"m-1", "NULL_RATE"}};
        JSONObject d = QualityDashboardRegistry.buildDashboard(null, null, null, bindings(rows));
        String line = d.getString("summaryLine");
        assertTrue(line.contains("绑定 1（NULL_RATE 1）"));
        assertFalse(line.contains("…"));
    }

    @Test
    public void test17_statusBoundaryEqualThreshold() {
        JSONObject d = QualityDashboardRegistry.buildDashboard(
                trend("STABLE", 95.0, 95.0, 95.0, 10, 95.0),
                null, null, null);
        assertEquals("HEALTHY", d.getString("status"));
        assertEquals("HEALTHY", QualityDashboardRegistry.statusOf(d.getJSONObject("trend"), 95.0));
    }
}
