package org.dbdatasync.biz.warehouse;

import com.alibaba.fastjson2.JSONObject;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Wave222 单测：质量报告趋势与阈值告警（QualityTrendRegistry 纯函数——配置归一 / 通过率 /
 * 趋势序列与方向 / 连续失败轮数 / 阈值告警评估 / 告警箱环形与筛选 / 类型计数 / CSV 导出 / 播报行 / 端到端链路）。
 */
public class Wave222QualityTrendTest {

    private static JSONObject round(int check, int pass, boolean allPass, long runAt) {
        JSONObject r = new JSONObject();
        r.put("runAt", runAt);
        r.put("modelCount", 1);
        r.put("checkCount", check);
        r.put("passCount", pass);
        r.put("failCount", Math.max(check - pass, 0));
        r.put("allPass", allPass);
        return r;
    }

    private static List<JSONObject> rounds(JSONObject... items) {
        return new ArrayList<>(Arrays.asList(items));
    }

    @Test
    public void test01_normalizePassRateThreshold() {
        assertEquals(95.0, QualityTrendRegistry.normalizePassRateThreshold(null), 0.0001);
        assertEquals(95.0, QualityTrendRegistry.normalizePassRateThreshold("  "), 0.0001);
        assertEquals(80.0, QualityTrendRegistry.normalizePassRateThreshold("80"), 0.0001);
        assertEquals(0.0, QualityTrendRegistry.normalizePassRateThreshold("0"), 0.0001);
        assertEquals(100.0, QualityTrendRegistry.normalizePassRateThreshold("100"), 0.0001);
        assertEquals(99.5, QualityTrendRegistry.normalizePassRateThreshold(" 99.5 "), 0.0001);
        try {
            QualityTrendRegistry.normalizePassRateThreshold("abc");
            fail("非数值应拒绝");
        } catch (IllegalArgumentException e) {
            assertEquals("通过率阈值必须为数值（%）: abc", e.getMessage());
        }
        try {
            QualityTrendRegistry.normalizePassRateThreshold("-1");
            fail("越界应拒绝");
        } catch (IllegalArgumentException e) {
            assertEquals("通过率阈值须在 0~100 之间: -1", e.getMessage());
        }
        try {
            QualityTrendRegistry.normalizePassRateThreshold("101");
            fail("越界应拒绝");
        } catch (IllegalArgumentException e) {
            assertEquals("通过率阈值须在 0~100 之间: 101", e.getMessage());
        }
    }

    @Test
    public void test02_normalizeConsecutiveFailThreshold() {
        assertEquals(3, QualityTrendRegistry.normalizeConsecutiveFailThreshold(null));
        assertEquals(3, QualityTrendRegistry.normalizeConsecutiveFailThreshold(""));
        assertEquals(1, QualityTrendRegistry.normalizeConsecutiveFailThreshold("1"));
        assertEquals(20, QualityTrendRegistry.normalizeConsecutiveFailThreshold("20"));
        try {
            QualityTrendRegistry.normalizeConsecutiveFailThreshold("abc");
            fail("非数值应拒绝");
        } catch (IllegalArgumentException e) {
            assertEquals("连续失败轮数阈值必须为正整数: abc", e.getMessage());
        }
        try {
            QualityTrendRegistry.normalizeConsecutiveFailThreshold("0");
            fail("非正数应拒绝");
        } catch (IllegalArgumentException e) {
            assertEquals("连续失败轮数阈值必须为正整数: 0", e.getMessage());
        }
        try {
            QualityTrendRegistry.normalizeConsecutiveFailThreshold("21");
            fail("越界应拒绝");
        } catch (IllegalArgumentException e) {
            assertEquals("连续失败轮数阈值须在 1~20 之间: 21", e.getMessage());
        }
    }

    @Test
    public void test03_normalizeTrendWindow() {
        assertEquals(10, QualityTrendRegistry.normalizeTrendWindow(null));
        assertEquals(10, QualityTrendRegistry.normalizeTrendWindow(" "));
        assertEquals(1, QualityTrendRegistry.normalizeTrendWindow("1"));
        assertEquals(100, QualityTrendRegistry.normalizeTrendWindow("100"));
        try {
            QualityTrendRegistry.normalizeTrendWindow("abc");
            fail("非数值应拒绝");
        } catch (IllegalArgumentException e) {
            assertEquals("趋势窗口必须为正整数: abc", e.getMessage());
        }
        try {
            QualityTrendRegistry.normalizeTrendWindow("-5");
            fail("非正数应拒绝");
        } catch (IllegalArgumentException e) {
            assertEquals("趋势窗口必须为正整数: -5", e.getMessage());
        }
        try {
            QualityTrendRegistry.normalizeTrendWindow("101");
            fail("越界应拒绝");
        } catch (IllegalArgumentException e) {
            assertEquals("趋势窗口须在 1~100 之间: 101", e.getMessage());
        }
    }

    @Test
    public void test04_passRateOf() {
        assertEquals(75.0, QualityTrendRegistry.passRateOf(round(4, 3, true, 1L)), 0.0001);
        assertEquals(100.0, QualityTrendRegistry.passRateOf(round(2, 2, true, 1L)), 0.0001);
        assertEquals(42.9, QualityTrendRegistry.passRateOf(round(7, 3, true, 1L)), 0.0001);
        assertEquals(100.0, QualityTrendRegistry.passRateOf(round(0, 0, true, 1L)), 0.0001);
        assertEquals(0.0, QualityTrendRegistry.passRateOf(round(0, 0, false, 1L)), 0.0001);
        assertEquals(0.0, QualityTrendRegistry.passRateOf(null), 0.0001);
    }

    @Test
    public void test05_classifyPassRate() {
        assertEquals("OK", QualityTrendRegistry.classifyPassRate(100.0, 95.0));
        assertEquals("OK", QualityTrendRegistry.classifyPassRate(95.0, 95.0));
        assertEquals("WARN", QualityTrendRegistry.classifyPassRate(94.9, 95.0));
        assertEquals("WARN", QualityTrendRegistry.classifyPassRate(85.0, 95.0));
        assertEquals("CRITICAL", QualityTrendRegistry.classifyPassRate(84.9, 95.0));
        assertEquals("CRITICAL", QualityTrendRegistry.classifyPassRate(50.0, 95.0));
    }

    @Test
    public void test06_buildTrendPoint() {
        JSONObject pt = QualityTrendRegistry.buildTrendPoint(round(4, 3, false, 1700000000000L));
        assertEquals(1700000000000L, pt.getLongValue("runAt"));
        assertEquals(1, pt.getIntValue("modelCount"));
        assertEquals(4, pt.getIntValue("checkCount"));
        assertEquals(3, pt.getIntValue("passCount"));
        assertEquals(1, pt.getIntValue("failCount"));
        assertEquals(75.0, pt.getDoubleValue("passRate"), 0.0001);
        assertFalse(pt.getBooleanValue("allPass"));
        assertEquals("FAIL", pt.getString("conclusion"));
        assertEquals("PASS", QualityTrendRegistry.buildTrendPoint(round(2, 2, true, 2L)).getString("conclusion"));
        assertTrue(QualityTrendRegistry.buildTrendPoint(null).isEmpty());
    }

    @Test
    public void test07_buildTrendSeriesWindowAndStats() {
        List<JSONObject> list = rounds(
                round(2, 2, true, 1000L),
                round(4, 3, false, 2000L),
                round(2, 1, false, 3000L));
        JSONObject series = QualityTrendRegistry.buildTrendSeries(list, 2);
        assertEquals(2, series.getIntValue("window"));
        assertEquals(3, series.getIntValue("totalRounds"));
        assertEquals(2, series.getIntValue("pointCount"));
        assertEquals(2, series.getJSONArray("points").size());
        assertEquals(62.5, series.getDoubleValue("averagePassRate"), 0.0001);
        assertEquals(50.0, series.getDoubleValue("latestPassRate"), 0.0001);
        assertEquals(50.0, series.getDoubleValue("minPassRate"), 0.0001);
        assertEquals(75.0, series.getDoubleValue("maxPassRate"), 0.0001);
        assertEquals(0, series.getIntValue("passRounds"));
        assertEquals(2, series.getIntValue("failRounds"));
        assertEquals(2, series.getIntValue("consecutiveFail"));
        assertEquals(3000L, series.getJSONArray("points").getJSONObject(1).getLongValue("runAt"));
        assertNotNull(series.getString("summaryLine"));
        assertTrue(series.getString("summaryLine").startsWith("趋势 近 2 轮"));
    }

    @Test
    public void test08_buildTrendSeriesDirections() {
        assertEquals(QualityTrendRegistry.DIRECTION_IMPROVING,
                QualityTrendRegistry.buildTrendSeries(rounds(
                        round(5, 3, false, 1L), round(5, 4, false, 2L), round(5, 5, true, 3L)), 10)
                        .getString("direction"));
        assertEquals(QualityTrendRegistry.DIRECTION_WORSENING,
                QualityTrendRegistry.buildTrendSeries(rounds(
                        round(5, 5, true, 1L), round(5, 4, true, 2L), round(5, 3, false, 3L)), 10)
                        .getString("direction"));
        assertEquals(QualityTrendRegistry.DIRECTION_STABLE,
                QualityTrendRegistry.buildTrendSeries(rounds(
                        round(5, 5, true, 1L), round(5, 5, true, 2L), round(5, 5, true, 3L)), 10)
                        .getString("direction"));
        assertEquals(QualityTrendRegistry.DIRECTION_NONE,
                QualityTrendRegistry.buildTrendSeries(rounds(round(5, 5, true, 1L)), 10)
                        .getString("direction"));
        assertEquals("趋势 尚无报告", QualityTrendRegistry.buildTrendSeries(new ArrayList<>(), 10)
                .getString("summaryLine"));
    }

    @Test
    public void test09_consecutiveFailRounds() {
        assertEquals(2, QualityTrendRegistry.consecutiveFailRounds(rounds(
                round(2, 2, true, 1L), round(2, 2, true, 2L), round(2, 1, false, 3L), round(2, 0, false, 4L))));
        assertEquals(0, QualityTrendRegistry.consecutiveFailRounds(rounds(
                round(2, 2, true, 1L), round(2, 2, true, 2L))));
        assertEquals(0, QualityTrendRegistry.consecutiveFailRounds(new ArrayList<>()));
        assertEquals(0, QualityTrendRegistry.consecutiveFailRounds(null));
    }

    @Test
    public void test10_evaluateAlertsPassRateLow() {
        List<JSONObject> low = QualityTrendRegistry.evaluateAlerts(rounds(
                round(10, 10, true, 1000L), round(10, 5, false, 2000L)), 95.0, 3, 5000L);
        JSONObject lowAlert = null;
        for (JSONObject a : low) {
            if (QualityTrendRegistry.ALERT_PASS_RATE_LOW.equals(a.getString("type"))) {
                lowAlert = a;
            }
        }
        assertNotNull(lowAlert);
        assertEquals("CRITICAL", lowAlert.getString("level"));
        assertEquals(50.0, lowAlert.getDoubleValue("passRate"), 0.0001);
        assertEquals(95.0, lowAlert.getDoubleValue("threshold"), 0.0001);
        assertEquals(2000L, lowAlert.getLongValue("runAt"));
        assertEquals(5000L, lowAlert.getLongValue("notifyAt"));
        assertEquals("qa-2000-PASS_RATE_LOW", lowAlert.getString("id"));
        assertTrue(lowAlert.getString("message").contains("50.0%"));
        assertTrue(lowAlert.getString("message").contains("95.0%"));

        List<JSONObject> warn = QualityTrendRegistry.evaluateAlerts(rounds(
                round(10, 10, true, 1000L), round(10, 9, false, 2000L)), 95.0, 3, 5000L);
        JSONObject warnAlert = null;
        for (JSONObject a : warn) {
            if (QualityTrendRegistry.ALERT_PASS_RATE_LOW.equals(a.getString("type"))) {
                warnAlert = a;
            }
        }
        assertNotNull(warnAlert);
        assertEquals("WARN", warnAlert.getString("level"));
    }

    @Test
    public void test11_evaluateAlertsConsecutiveFail() {
        List<JSONObject> three = QualityTrendRegistry.evaluateAlerts(rounds(
                round(2, 1, false, 1L), round(2, 1, false, 2L), round(2, 1, false, 3L)), 95.0, 3, 9L);
        boolean hasConsecutive = false;
        for (JSONObject a : three) {
            if (QualityTrendRegistry.ALERT_CONSECUTIVE_FAIL.equals(a.getString("type"))) {
                hasConsecutive = true;
                assertEquals("CRITICAL", a.getString("level"));
                assertEquals(3, a.getIntValue("consecutiveFail"));
                assertTrue(a.getString("message").contains("连续 3 轮"));
            }
        }
        assertTrue("连续 3 轮失败应产生 CONSECUTIVE_FAIL 告警", hasConsecutive);

        List<JSONObject> two = QualityTrendRegistry.evaluateAlerts(rounds(
                round(2, 1, false, 1L), round(2, 1, false, 2L)), 95.0, 3, 9L);
        for (JSONObject a : two) {
            assertFalse(QualityTrendRegistry.ALERT_CONSECUTIVE_FAIL.equals(a.getString("type")));
        }
    }

    @Test
    public void test12_evaluateAlertsConditionFailed() {
        List<JSONObject> list = QualityTrendRegistry.evaluateAlerts(rounds(
                round(10, 10, true, 1000L), round(10, 9, false, 2000L)), 95.0, 3, 5000L);
        JSONObject failed = null;
        for (JSONObject a : list) {
            if (QualityTrendRegistry.ALERT_CONDITION_FAILED.equals(a.getString("type"))) {
                failed = a;
            }
        }
        assertNotNull(failed);
        assertEquals("CRITICAL", failed.getString("level"));
        assertTrue(failed.getString("message").contains("PASS 转为 FAIL"));
        // 首轮即 FAIL（无上一轮 PASS）不产生 CONDITION_FAILED
        List<JSONObject> firstFail = QualityTrendRegistry.evaluateAlerts(rounds(
                round(10, 9, false, 2000L)), 95.0, 3, 5000L);
        for (JSONObject a : firstFail) {
            assertFalse(QualityTrendRegistry.ALERT_CONDITION_FAILED.equals(a.getString("type")));
        }
    }

    @Test
    public void test13_evaluateAlertsRecovered() {
        List<JSONObject> list = QualityTrendRegistry.evaluateAlerts(rounds(
                round(10, 5, false, 1000L), round(10, 10, true, 2000L)), 95.0, 3, 5000L);
        assertEquals(1, list.size());
        JSONObject a = list.get(0);
        assertEquals(QualityTrendRegistry.ALERT_CONDITION_RECOVERED, a.getString("type"));
        assertEquals("INFO", a.getString("level"));
        assertTrue(a.getString("message").contains("恢复 PASS"));
    }

    @Test
    public void test14_evaluateAlertsNoAlertAndEmpty() {
        assertTrue(QualityTrendRegistry.evaluateAlerts(rounds(
                round(2, 2, true, 1000L), round(2, 2, true, 2000L)), 95.0, 3, 5000L).isEmpty());
        assertTrue(QualityTrendRegistry.evaluateAlerts(new ArrayList<>(), 95.0, 3, 5000L).isEmpty());
        assertTrue(QualityTrendRegistry.evaluateAlerts(null, 95.0, 3, 5000L).isEmpty());
        // 阈值越界回退缺省（95.0）——50% 通过率仍判 CRITICAL
        List<JSONObject> fallback = QualityTrendRegistry.evaluateAlerts(rounds(
                round(4, 2, false, 2000L)), -5.0, 3, 5000L);
        assertFalse(fallback.isEmpty());
        assertEquals(95.0, fallback.get(0).getDoubleValue("threshold"), 0.0001);
    }

    @Test
    public void test15_mergeAlertsRing() {
        List<JSONObject> existing = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            existing.add(QualityTrendRegistry.buildAlert(QualityTrendRegistry.ALERT_PASS_RATE_LOW, "WARN",
                    i, i, round(2, 1, false, i), 50.0, 95.0, 1, "m" + i));
        }
        List<JSONObject> fresh = new ArrayList<>();
        fresh.add(QualityTrendRegistry.buildAlert(QualityTrendRegistry.ALERT_CONDITION_FAILED, "CRITICAL",
                9L, 9L, round(2, 1, false, 9L), 50.0, 95.0, 1, "new"));
        List<JSONObject> merged = QualityTrendRegistry.mergeAlerts(existing, fresh, 3);
        assertEquals(3, merged.size());
        assertEquals("qa-1-PASS_RATE_LOW", merged.get(0).getString("id"));
        assertEquals("qa-9-CONDITION_FAILED", merged.get(2).getString("id"));
        assertEquals(4, QualityTrendRegistry.mergeAlerts(existing, fresh, 10).size());
        assertEquals(3, QualityTrendRegistry.mergeAlerts(existing, null, 0).size());
        assertEquals(1, QualityTrendRegistry.mergeAlerts(null, fresh, 0).size());
    }

    @Test
    public void test16_filterAlerts() {
        List<JSONObject> all = new ArrayList<>();
        all.add(QualityTrendRegistry.buildAlert(QualityTrendRegistry.ALERT_PASS_RATE_LOW, "WARN", 1L, 1L,
                round(2, 1, false, 1L), 50.0, 95.0, 1, "a"));
        all.add(QualityTrendRegistry.buildAlert(QualityTrendRegistry.ALERT_CONDITION_FAILED, "CRITICAL", 2L, 2L,
                round(2, 1, false, 2L), 50.0, 95.0, 1, "b"));
        all.add(QualityTrendRegistry.buildAlert(QualityTrendRegistry.ALERT_PASS_RATE_LOW, "WARN", 3L, 3L,
                round(2, 1, false, 3L), 50.0, 95.0, 1, "c"));
        List<JSONObject> byType = QualityTrendRegistry.filterAlerts(all, "pass_rate_low", null);
        assertEquals(2, byType.size());
        assertEquals("c", byType.get(0).getString("message"));
        assertEquals("a", byType.get(1).getString("message"));
        List<JSONObject> limited = QualityTrendRegistry.filterAlerts(all, "ALL", 2);
        assertEquals(2, limited.size());
        assertEquals("c", limited.get(0).getString("message"));
        assertEquals(3, QualityTrendRegistry.filterAlerts(all, null, 10).size());
        assertEquals(3, QualityTrendRegistry.filterAlerts(all, "", null).size());
        try {
            QualityTrendRegistry.filterAlerts(all, "NO_SUCH", null);
            fail("未知类型应拒绝");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage().startsWith("不支持的质量告警类型: NO_SUCH"));
        }
    }

    @Test
    public void test17_countAlertTypes() {
        List<JSONObject> all = new ArrayList<>();
        all.add(QualityTrendRegistry.buildAlert(QualityTrendRegistry.ALERT_PASS_RATE_LOW, "WARN", 1L, 1L, null, 50.0, 95.0, 1, "a"));
        all.add(QualityTrendRegistry.buildAlert(QualityTrendRegistry.ALERT_CONSECUTIVE_FAIL, "CRITICAL", 2L, 2L, null, 50.0, 95.0, 3, "b"));
        all.add(QualityTrendRegistry.buildAlert(QualityTrendRegistry.ALERT_CONDITION_FAILED, "CRITICAL", 3L, 3L, null, 50.0, 95.0, 1, "c"));
        all.add(QualityTrendRegistry.buildAlert(QualityTrendRegistry.ALERT_CONDITION_RECOVERED, "INFO", 4L, 4L, null, 100.0, 95.0, 0, "d"));
        all.add(QualityTrendRegistry.buildAlert(QualityTrendRegistry.ALERT_PASS_RATE_LOW, "WARN", 5L, 5L, null, 40.0, 95.0, 1, "e"));
        JSONObject types = QualityTrendRegistry.countAlertTypes(all);
        assertEquals(5, types.getIntValue("total"));
        assertEquals(2, types.getIntValue("passRateLow"));
        assertEquals(1, types.getIntValue("consecutiveFail"));
        assertEquals(1, types.getIntValue("conditionFailed"));
        assertEquals(1, types.getIntValue("conditionRecovered"));
        assertEquals(0, QualityTrendRegistry.countAlertTypes(null).getIntValue("total"));
    }

    @Test
    public void test18_buildExportCsv() {
        List<JSONObject> list = rounds(
                round(2, 2, true, 1700000000000L),
                round(4, 3, false, 1700000060000L));
        JSONObject ex = QualityTrendRegistry.buildExport(list, null);
        assertEquals(2, ex.getIntValue("rowCount"));
        assertEquals(2, ex.getIntValue("total"));
        assertTrue(ex.getString("fileName").startsWith("warehouse-quality-trend-"));
        assertTrue(ex.getString("fileName").endsWith(".csv"));
        String csv = ex.getString("csv");
        assertTrue(csv.startsWith("runAt,time,modelCount,checkCount,passCount,failCount,passRate,allPass\n"));
        assertEquals(3, csv.split("\n").length);
        assertTrue(csv.contains("1700000000000,"));
        assertTrue(csv.contains(",100.0,PASS"));
        assertTrue(csv.contains(",75.0,FAIL"));
        JSONObject one = QualityTrendRegistry.buildExport(list, 1);
        assertEquals(1, one.getIntValue("rowCount"));
        assertTrue(one.getString("csv").contains(",75.0,FAIL"));
        assertFalse(one.getString("csv").contains(",100.0,PASS"));
        assertEquals("abc", QualityTrendRegistry.csvField("abc"));
        assertEquals("\"a,b\"", QualityTrendRegistry.csvField("a,b"));
        assertEquals("\"he said \"\"hi\"\"\"", QualityTrendRegistry.csvField("he said \"hi\""));
    }

    @Test
    public void test19_formatLines() {
        JSONObject series = QualityTrendRegistry.buildTrendSeries(rounds(round(2, 2, true, 1000L)), 10);
        assertEquals("趋势 近 1 轮 · 平均通过率 100.0% · 最近 100.0% · 最低 100.0% · 方向 样本不足 · 失败 0 轮",
                series.getString("summaryLine"));
        assertEquals("趋势 尚无报告", QualityTrendRegistry.formatTrendLine(null));
        JSONObject alert = QualityTrendRegistry.buildAlert(QualityTrendRegistry.ALERT_PASS_RATE_LOW, "WARN",
                2000L, 3000L, round(4, 2, false, 2000L), 50.0, 95.0, 1, "通过率低");
        assertEquals("[WARN] PASS_RATE_LOW 通过率低 · 通过率 50.0%", QualityTrendRegistry.formatAlertLine(alert));
        assertEquals("", QualityTrendRegistry.formatAlertLine(null));
        List<JSONObject> alerts = new ArrayList<>();
        alerts.add(alert);
        assertEquals("告警 1 条 · 未读 1 · 最近 [WARN] PASS_RATE_LOW",
                QualityTrendRegistry.formatAlertSummary(alerts, 0L));
        assertEquals("告警 1 条 · 未读 0 · 最近 [WARN] PASS_RATE_LOW",
                QualityTrendRegistry.formatAlertSummary(alerts, 5000L));
        assertEquals("尚无质量告警", QualityTrendRegistry.formatAlertSummary(new ArrayList<>(), 0L));
    }

    @Test
    public void test20_endToEndChain() {
        List<JSONObject> history = rounds(
                round(2, 2, true, 1000L),
                round(2, 2, true, 2000L),
                round(2, 2, true, 3000L));
        JSONObject okSeries = QualityTrendRegistry.buildTrendSeries(history, 10);
        assertEquals(3, okSeries.getIntValue("pointCount"));
        assertEquals(QualityTrendRegistry.DIRECTION_STABLE, okSeries.getString("direction"));
        assertEquals(0, QualityTrendRegistry.evaluateAlerts(history, 95.0, 3, 3500L).size());

        history.add(round(4, 2, false, 4000L));
        JSONObject badSeries = QualityTrendRegistry.buildTrendSeries(history, 10);
        assertEquals(1, badSeries.getIntValue("failRounds"));
        assertEquals(1, badSeries.getIntValue("consecutiveFail"));
        List<JSONObject> alerts = QualityTrendRegistry.evaluateAlerts(history, 95.0, 3, 4500L);
        assertEquals(2, alerts.size());
        assertEquals(QualityTrendRegistry.ALERT_PASS_RATE_LOW, alerts.get(0).getString("type"));
        assertEquals("CRITICAL", alerts.get(0).getString("level"));
        assertEquals(QualityTrendRegistry.ALERT_CONDITION_FAILED, alerts.get(1).getString("type"));

        List<JSONObject> box = QualityTrendRegistry.mergeAlerts(null, alerts, 100);
        assertEquals(2, QualityTrendRegistry.countAlertTypes(box).getIntValue("total"));
        assertEquals(2, QualityTrendRegistry.filterAlerts(box, "ALL", null).size());
        assertEquals(1, QualityTrendRegistry.filterAlerts(box, "CONDITION_FAILED", null).size());
        assertEquals("告警 2 条 · 未读 2 · 最近 [CRITICAL] CONDITION_FAILED",
                QualityTrendRegistry.formatAlertSummary(box, 0L));

        history.add(round(4, 4, true, 5000L));
        List<JSONObject> recovered = QualityTrendRegistry.evaluateAlerts(history, 95.0, 3, 5500L);
        assertEquals(1, recovered.size());
        assertEquals(QualityTrendRegistry.ALERT_CONDITION_RECOVERED, recovered.get(0).getString("type"));
        List<JSONObject> box2 = QualityTrendRegistry.mergeAlerts(box, recovered, 100);
        assertEquals(3, box2.size());
        assertEquals("告警 3 条 · 未读 3 · 最近 [INFO] CONDITION_RECOVERED",
                QualityTrendRegistry.formatAlertSummary(box2, 0L));
        JSONObject exported = QualityTrendRegistry.buildExport(history, null);
        assertEquals(5, exported.getIntValue("rowCount"));
        assertTrue(exported.getString("csv").contains(",50.0,FAIL"));
        assertTrue(exported.getString("csv").contains(",100.0,PASS"));
    }
}
