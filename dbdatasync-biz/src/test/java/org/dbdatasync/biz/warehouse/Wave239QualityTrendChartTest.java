package org.dbdatasync.biz.warehouse;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Wave239 单测：质量趋势 SVG 图表纯函数（QualityTrendChartRegistry——XML 转义 / 坐标映射 /
 * 规则维度折线图 / 整体通过率趋势折线图 / 阈值虚线 / 空数据占位 / 单点与多规则 / 时间轴对齐）。
 */
public class Wave239QualityTrendChartTest {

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

    /** 三轮样本：NULL_RATE 轮1 两条(1 过 1 失败) / 轮2 过 / 轮3 失败；UNIQUE_PK 三轮全过 */
    private static List<JSONObject> sample() {
        List<JSONObject> rounds = new ArrayList<JSONObject>();
        rounds.add(round(1000L, model("m1", "ODS_USER",
                check("NULL_RATE", "NAME", true), check("NULL_RATE", "NAME", false),
                check("UNIQUE_PK", "ID", true))));
        rounds.add(round(2000L, model("m1", "ODS_USER",
                check("NULL_RATE", "NAME", true), check("UNIQUE_PK", "ID", true))));
        rounds.add(round(3000L, model("m1", "ODS_USER",
                check("NULL_RATE", "NAME", false), check("UNIQUE_PK", "ID", true))));
        return rounds;
    }

    private static JSONObject trendRound(long runAt, int checkCount, int passCount) {
        JSONObject r = new JSONObject();
        r.put("runAt", runAt);
        r.put("checkCount", checkCount);
        r.put("passCount", passCount);
        r.put("failCount", checkCount - passCount);
        r.put("allPass", passCount >= checkCount);
        return r;
    }

    private static JSONObject point(long runAt, double passRate, boolean pass) {
        JSONObject p = new JSONObject();
        p.put("runAt", runAt);
        p.put("checkCount", 1);
        p.put("passCount", pass ? 1 : 0);
        p.put("failCount", pass ? 0 : 1);
        p.put("passRate", passRate);
        p.put("conclusion", pass ? "PASS" : "FAIL");
        return p;
    }

    private static JSONObject rule(String code, double passRate, JSONObject... points) {
        JSONObject r = new JSONObject();
        r.put("ruleCode", code);
        r.put("passRate", passRate);
        JSONArray arr = new JSONArray();
        for (JSONObject p : points) {
            arr.add(p);
        }
        r.put("points", arr);
        return r;
    }

    private static JSONObject ruleTrend(int window, JSONObject... rules) {
        JSONObject out = new JSONObject();
        out.put("window", window);
        JSONArray arr = new JSONArray();
        for (JSONObject r : rules) {
            arr.add(r);
        }
        out.put("rules", arr);
        return out;
    }

    private static int countOf(String text, String sub) {
        int count = 0;
        int idx = 0;
        while (true) {
            int at = text.indexOf(sub, idx);
            if (at < 0) {
                return count;
            }
            count++;
            idx = at + sub.length();
        }
    }

    @Test
    public void test01_xmlEscape() {
        assertEquals("", QualityTrendChartRegistry.xmlEscape(null));
        assertEquals("NULL_RATE", QualityTrendChartRegistry.xmlEscape("NULL_RATE"));
        assertEquals("A&lt;B&gt;&amp;&quot;C&quot;&#39;D&#39;", QualityTrendChartRegistry.xmlEscape("A<B>&\"C\"'D'"));
    }

    @Test
    public void test02_plotX() {
        assertEquals(56.0, QualityTrendChartRegistry.plotX(0, 3, 56.0, 560.0), 0.0001);
        assertEquals(336.0, QualityTrendChartRegistry.plotX(1, 3, 56.0, 560.0), 0.0001);
        assertEquals(616.0, QualityTrendChartRegistry.plotX(2, 3, 56.0, 560.0), 0.0001);
        assertEquals(336.0, QualityTrendChartRegistry.plotX(0, 1, 56.0, 560.0), 0.0001);
        assertEquals(336.0, QualityTrendChartRegistry.plotX(5, 0, 56.0, 560.0), 0.0001);
        assertEquals(56.0, QualityTrendChartRegistry.plotX(-5, 3, 56.0, 560.0), 0.0001);
        assertEquals(616.0, QualityTrendChartRegistry.plotX(99, 3, 56.0, 560.0), 0.0001);
    }

    @Test
    public void test03_plotY() {
        assertEquals(280.0, QualityTrendChartRegistry.plotY(0.0, 28.0, 252.0), 0.0001);
        assertEquals(28.0, QualityTrendChartRegistry.plotY(100.0, 28.0, 252.0), 0.0001);
        assertEquals(154.0, QualityTrendChartRegistry.plotY(50.0, 28.0, 252.0), 0.0001);
        assertEquals(280.0, QualityTrendChartRegistry.plotY(-10.0, 28.0, 252.0), 0.0001);
        assertEquals(28.0, QualityTrendChartRegistry.plotY(150.0, 28.0, 252.0), 0.0001);
    }

    @Test
    public void test04_emptyRuleTrend() {
        JSONObject a = QualityTrendChartRegistry.buildRuleTrendSvg(null, null);
        assertTrue(a.getBooleanValue("empty"));
        assertTrue(a.getString("svg").contains("尚无规则趋势数据"));
        assertEquals("规则趋势图：尚无数据", a.getString("summaryLine"));
        assertEquals(0, a.getIntValue("seriesCount"));
        assertEquals(0, a.getIntValue("pointCount"));
        assertEquals(0, a.getIntValue("tickCount"));
        assertEquals(860, a.getIntValue("width"));
        assertEquals(320, a.getIntValue("height"));
        JSONObject b = QualityTrendChartRegistry.buildRuleTrendSvg(ruleTrend(10), 95.0);
        assertTrue(b.getBooleanValue("empty"));
        JSONObject noPoints = ruleTrend(10, rule("NULL_RATE", 0.0));
        JSONObject c = QualityTrendChartRegistry.buildRuleTrendSvg(noPoints, null);
        assertTrue(c.getBooleanValue("empty"));
        assertEquals("规则趋势图：尚无数据", c.getString("summaryLine"));
    }

    @Test
    public void test05_singleRuleAllPass() {
        JSONObject rt = QualityTrendRegistry.buildRuleTrend(sample(), "UNIQUE_PK", 3);
        JSONObject out = QualityTrendChartRegistry.buildRuleTrendSvg(rt, null);
        assertFalse(out.getBooleanValue("empty"));
        assertEquals(1, out.getIntValue("seriesCount"));
        assertEquals(3, out.getIntValue("pointCount"));
        assertEquals(3, out.getIntValue("tickCount"));
        assertEquals("UNIQUE_PK", out.getJSONArray("ruleCodes").getString(0));
        String svg = out.getString("svg");
        assertTrue(svg.startsWith("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"860\" height=\"320\""));
        assertTrue(svg.endsWith("</svg>"));
        assertEquals(1, countOf(svg, "<polyline "));
        assertTrue(svg.contains("stroke=\"#2563eb\""));
        assertEquals(3, countOf(svg, "<circle "));
        assertFalse(svg.contains(QualityTrendChartRegistry.FAIL_COLOR));
        assertTrue(svg.contains(">UNIQUE_PK · 通过率 100.0%</text>"));
        assertFalse(svg.contains("stroke-dasharray"));
        assertEquals("规则趋势图：规则 1 个 · 数据点 3 · 时间轴 3 轮", out.getString("summaryLine"));
    }

    @Test
    public void test06_ruleWithFailPoints() {
        JSONObject rt = QualityTrendRegistry.buildRuleTrend(sample(), "NULL_RATE", 3);
        JSONObject out = QualityTrendChartRegistry.buildRuleTrendSvg(rt, 95.0);
        assertFalse(out.getBooleanValue("empty"));
        String svg = out.getString("svg");
        assertEquals(1, countOf(svg, "<polyline "));
        assertEquals(3, countOf(svg, "<circle "));
        assertEquals(2, countOf(svg, "fill=\"" + QualityTrendChartRegistry.FAIL_COLOR + "\""));
        assertTrue(svg.contains(">NULL_RATE · 通过率 50.0%</text>"));
        assertTrue(svg.contains("stroke-dasharray=\"4 3\""));
        assertTrue(svg.contains("阈值 95.0%"));
        assertEquals("规则趋势图：规则 1 个 · 数据点 3 · 时间轴 3 轮 · 阈值 95.0%", out.getString("summaryLine"));
        assertEquals(95.0, out.getDoubleValue("threshold"), 0.0001);
    }

    @Test
    public void test07_multiRuleSeriesAndLegend() {
        JSONObject rt = QualityTrendRegistry.buildRuleTrend(sample(), null, 3);
        JSONObject out = QualityTrendChartRegistry.buildRuleTrendSvg(rt, 90.0);
        assertEquals(2, out.getIntValue("seriesCount"));
        assertEquals(6, out.getIntValue("pointCount"));
        assertEquals(3, out.getIntValue("tickCount"));
        assertEquals(2, out.getJSONArray("ruleCodes").size());
        String svg = out.getString("svg");
        assertEquals(2, countOf(svg, "<polyline "));
        assertTrue(svg.contains("stroke=\"#2563eb\""));
        assertTrue(svg.contains("stroke=\"#16a34a\""));
        assertTrue(svg.contains(">NULL_RATE · 通过率 50.0%</text>"));
        assertTrue(svg.contains(">UNIQUE_PK · 通过率 100.0%</text>"));
        assertEquals(6, countOf(svg, "<circle "));
        assertTrue(svg.contains("阈值 90.0%"));
    }

    @Test
    public void test08_timeAxisUnionAlignment() {
        JSONObject rt = ruleTrend(10,
                rule("RULE_A", 90.0, point(1000L, 100.0, true), point(3000L, 80.0, false)),
                rule("RULE_B", 100.0, point(1000L, 100.0, true), point(2000L, 100.0, true), point(3000L, 100.0, true)));
        JSONObject out = QualityTrendChartRegistry.buildRuleTrendSvg(rt, null);
        assertEquals(3, out.getIntValue("tickCount"));
        String svg = out.getString("svg");
        assertEquals(2, countOf(svg, "<polyline "));
        // RULE_A 的点按时间轴并集（1000/2000/3000）对齐：首点 x=56.0、末点 x=616.0（跳过 2000 的 336.0）
        assertTrue(svg.contains("points=\"56.0,28.0 616.0,78.4\""));
        // RULE_B 三点均分：56.0 / 336.0 / 616.0 全部 100%（y=28.0）
        assertTrue(svg.contains("points=\"56.0,28.0 336.0,28.0 616.0,28.0\""));
        assertEquals(5, countOf(svg, "<circle "));
    }

    @Test
    public void test09_thresholdOptional() {
        JSONObject rt = QualityTrendRegistry.buildRuleTrend(sample(), "UNIQUE_PK", 3);
        JSONObject withT = QualityTrendChartRegistry.buildRuleTrendSvg(rt, 95.0);
        assertTrue(withT.getString("svg").contains("阈值 95.0%"));
        assertTrue(withT.getString("summaryLine").contains(" · 阈值 95.0%"));
        JSONObject noT = QualityTrendChartRegistry.buildRuleTrendSvg(rt, null);
        assertFalse(noT.getString("svg").contains("dasharray"));
        assertFalse(noT.getString("summaryLine").contains("阈值"));
        JSONObject over = QualityTrendChartRegistry.buildRuleTrendSvg(rt, 120.0);
        assertFalse(over.getString("svg").contains("dasharray"));
        assertFalse(over.getString("summaryLine").contains("阈值"));
        JSONObject zero = QualityTrendChartRegistry.buildRuleTrendSvg(rt, 0.0);
        assertTrue(zero.getString("svg").contains("阈值 0.0%"));
        assertEquals(280.0, QualityTrendChartRegistry.plotY(0.0, QualityTrendChartRegistry.TOP,
                QualityTrendChartRegistry.PLOT_HEIGHT), 0.0001);
    }

    @Test
    public void test10_xmlEscapeInSvg() {
        JSONObject rt = ruleTrend(10, rule("X<A>&\"Y\"", 66.7,
                point(1000L, 66.7, true), point(2000L, 66.7, false)));
        JSONObject out = QualityTrendChartRegistry.buildRuleTrendSvg(rt, null);
        String svg = out.getString("svg");
        assertTrue(svg.contains("X&lt;A&gt;&amp;&quot;Y&quot;"));
        assertFalse(svg.contains("X<A>"));
        assertEquals(1, countOf(svg, "<polyline "));
    }

    @Test
    public void test11_longRuleCodeTruncated() {
        String longCode = "RULE_VERY_LONG_CODE_0123456789";
        JSONObject rt = ruleTrend(10, rule(longCode, 100.0,
                point(1000L, 100.0, true), point(2000L, 100.0, true)));
        JSONObject out = QualityTrendChartRegistry.buildRuleTrendSvg(rt, null);
        String svg = out.getString("svg");
        assertTrue(svg.contains("RULE_VERY_LONG_CODE…"));
        assertFalse(svg.contains(">RULE_VERY_LONG_CODE_0123456789 · 通过率"));
        assertTrue(svg.contains("通过率 100.0%"));
    }

    @Test
    public void test12_passRateTrendSvg() {
        List<JSONObject> rounds = new ArrayList<JSONObject>();
        rounds.add(trendRound(1000L, 2, 2));
        rounds.add(trendRound(2000L, 2, 1));
        rounds.add(trendRound(3000L, 2, 2));
        JSONObject analysis = QualityTrendRegistry.buildTrendSeries(rounds, 10);
        JSONObject out = QualityTrendChartRegistry.buildPassRateTrendSvg(analysis, 95.0);
        assertFalse(out.getBooleanValue("empty"));
        assertEquals(3, out.getIntValue("pointCount"));
        assertEquals(100.0, out.getDoubleValue("latestPassRate"), 0.001);
        assertEquals(83.3, out.getDoubleValue("averagePassRate"), 0.001);
        assertEquals("IMPROVING", out.getString("direction"));
        String svg = out.getString("svg");
        assertEquals(1, countOf(svg, "<polyline "));
        assertEquals(3, countOf(svg, "<circle "));
        assertEquals(1, countOf(svg, "fill=\"" + QualityTrendChartRegistry.FAIL_COLOR + "\""));
        assertTrue(svg.contains("stroke-dasharray=\"4 3\""));
        assertTrue(svg.contains("整体通过率趋势（近 3 轮 · 平均 83.3% · 最近 100.0% · 方向 IMPROVING）"));
        assertEquals("通过率趋势图：3 轮 · 最近 100.0% · 平均 83.3% · 方向 IMPROVING · 阈值 95.0%",
                out.getString("summaryLine"));
        // 三个点坐标：100% 顶部 / 50% 中部 / 100% 顶部
        assertTrue(svg.contains("points=\"56.0,28.0 336.0,154.0 616.0,28.0\""));
    }

    @Test
    public void test13_passRateTrendSvgEmpty() {
        JSONObject analysis = QualityTrendRegistry.buildTrendSeries(new ArrayList<JSONObject>(), 10);
        JSONObject out = QualityTrendChartRegistry.buildPassRateTrendSvg(analysis, 95.0);
        assertTrue(out.getBooleanValue("empty"));
        assertEquals(0, out.getIntValue("pointCount"));
        assertTrue(out.getString("svg").contains("尚无通过率趋势数据"));
        assertEquals("通过率趋势图：尚无数据", out.getString("summaryLine"));
        JSONObject nullOut = QualityTrendChartRegistry.buildPassRateTrendSvg(null, null);
        assertTrue(nullOut.getBooleanValue("empty"));
        assertEquals("通过率趋势图：尚无数据", nullOut.getString("summaryLine"));
    }

    @Test
    public void test14_singlePointNoNaN() {
        JSONObject rt = ruleTrend(10, rule("ONLY_ONE", 100.0, point(1000L, 100.0, true)));
        JSONObject out = QualityTrendChartRegistry.buildRuleTrendSvg(rt, 95.0);
        assertEquals(1, out.getIntValue("tickCount"));
        assertEquals(1, out.getIntValue("pointCount"));
        String svg = out.getString("svg");
        assertFalse(svg.contains("NaN"));
        assertFalse(svg.contains("Infinity"));
        assertEquals(0, countOf(svg, "<polyline "));
        assertEquals(1, countOf(svg, "<circle "));
        assertTrue(svg.contains("cx=\"336.0\""));
        List<JSONObject> rounds = new ArrayList<JSONObject>();
        rounds.add(trendRound(1000L, 1, 1));
        JSONObject analysis = QualityTrendRegistry.buildTrendSeries(rounds, 10);
        JSONObject passOut = QualityTrendChartRegistry.buildPassRateTrendSvg(analysis, 95.0);
        String ps = passOut.getString("svg");
        assertFalse(ps.contains("NaN"));
        assertFalse(ps.contains("Infinity"));
        assertEquals(0, countOf(ps, "<polyline "));
        assertEquals(1, countOf(ps, "<circle "));
    }

    @Test
    public void test15_constantsAndFormat() {
        assertEquals(860, QualityTrendChartRegistry.WIDTH);
        assertEquals(320, QualityTrendChartRegistry.HEIGHT);
        assertEquals(56.0, QualityTrendChartRegistry.LEFT, 0.0001);
        assertEquals(28.0, QualityTrendChartRegistry.TOP, 0.0001);
        assertEquals(560.0, QualityTrendChartRegistry.PLOT_WIDTH, 0.0001);
        assertEquals(252.0, QualityTrendChartRegistry.PLOT_HEIGHT, 0.0001);
        assertEquals(3.0, QualityTrendChartRegistry.DOT_RADIUS, 0.0001);
        assertEquals(8, QualityTrendChartRegistry.PALETTE.size());
        assertEquals("#2563eb", QualityTrendChartRegistry.PALETTE.get(0));
        assertEquals("0.0", QualityTrendChartRegistry.f1(Double.NaN));
        assertEquals("0.0", QualityTrendChartRegistry.f1(Double.POSITIVE_INFINITY));
        assertEquals("33.3", QualityTrendChartRegistry.f1(33.333));
    }

    @Test
    public void test16_balancedElements() {
        JSONObject rt = QualityTrendRegistry.buildRuleTrend(sample(), null, 3);
        JSONObject out = QualityTrendChartRegistry.buildRuleTrendSvg(rt, 95.0);
        String svg = out.getString("svg");
        assertEquals(1, countOf(svg, "<svg "));
        assertEquals(1, countOf(svg, "</svg>"));
        assertEquals(countOf(svg, "<text "), countOf(svg, "</text>"));
        assertEquals(countOf(svg, "<circle "), countOf(svg, "</circle>"));
        assertTrue(countOf(svg, "<line ") >= 7);
        assertTrue(countOf(svg, "<rect ") >= 3);
        List<JSONObject> rounds = new ArrayList<JSONObject>();
        rounds.add(trendRound(1000L, 2, 2));
        rounds.add(trendRound(2000L, 2, 1));
        JSONObject passOut = QualityTrendChartRegistry.buildPassRateTrendSvg(
                QualityTrendRegistry.buildTrendSeries(rounds, 10), 95.0);
        String ps = passOut.getString("svg");
        assertEquals(1, countOf(ps, "<svg "));
        assertEquals(1, countOf(ps, "</svg>"));
        assertEquals(countOf(ps, "<text "), countOf(ps, "</text>"));
        assertEquals(countOf(ps, "<circle "), countOf(ps, "</circle>"));
    }

    @Test
    public void test17_colorsCycleByRuleIndex() {
        JSONObject rt = ruleTrend(10,
                rule("R1", 100.0, point(1000L, 100.0, true), point(2000L, 100.0, true)),
                rule("R2", 100.0, point(1000L, 100.0, true), point(2000L, 100.0, true)),
                rule("R3", 60.0, point(1000L, 60.0, true), point(2000L, 60.0, false)));
        JSONObject out = QualityTrendChartRegistry.buildRuleTrendSvg(rt, null);
        String svg = out.getString("svg");
        assertTrue(svg.contains("stroke=\"" + QualityTrendChartRegistry.PALETTE.get(0) + "\""));
        assertTrue(svg.contains("stroke=\"" + QualityTrendChartRegistry.PALETTE.get(1) + "\""));
        assertTrue(svg.contains("stroke=\"" + QualityTrendChartRegistry.PALETTE.get(2) + "\""));
        assertEquals(3, countOf(svg, "<polyline "));
        assertEquals("规则趋势图：规则 3 个 · 数据点 6 · 时间轴 2 轮", out.getString("summaryLine"));
    }
}
