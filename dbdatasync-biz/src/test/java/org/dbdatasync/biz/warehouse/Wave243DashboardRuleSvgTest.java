package org.dbdatasync.biz.warehouse;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import org.junit.Test;

import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Wave243 单测：看板内嵌规则维度趋势图（QualityTrendChartRegistry.buildRuleTrendSvg 的看板可用性——
 * 多规则折线/单规则/占位/Registry 字段透明）。
 */
public class Wave243DashboardRuleSvgTest {

    private static JSONObject ruleTrend(int rules, int points) {
        JSONObject t = new JSONObject();
        JSONArray series = new JSONArray();
        for (int r = 0; r < rules; r++) {
            JSONObject s = new JSONObject();
            s.put("ruleCode", "RULE_" + r);
            JSONArray pts = new JSONArray();
            for (int i = 0; i < points; i++) {
                JSONObject p = new JSONObject();
                p.put("runAt", 1000L + i);
                p.put("passRate", 90.0 + i);
                p.put("allPass", i == points - 1);
                pts.add(p);
            }
            s.put("points", pts);
            series.add(s);
        }
        t.put("rules", series);
        t.put("window", points);
        return t;
    }

    @Test
    public void test01_multiRuleSvg() {
        JSONObject out = QualityTrendChartRegistry.buildRuleTrendSvg(ruleTrend(2, 5), 95.0);
        String svg = out.getString("svg");
        assertTrue(svg != null && svg.startsWith("<svg"));
        assertTrue(svg.contains("RULE_0") || svg.contains("RULE_1"));
    }

    @Test
    public void test02_singleRuleSvg() {
        JSONObject out = QualityTrendChartRegistry.buildRuleTrendSvg(ruleTrend(1, 3), 95.0);
        assertTrue(out.getString("svg").startsWith("<svg"));
    }

    @Test
    public void test03_placeholderWhenEmpty() {
        JSONObject out = QualityTrendChartRegistry.buildRuleTrendSvg(ruleTrend(0, 0), 95.0);
        String svg = out.getString("svg");
        assertTrue(svg != null && svg.startsWith("<svg"));
        assertTrue(svg.contains("尚无"));
    }

    @Test
    public void test04_registryFieldTransparent() {
        JSONObject d = QualityDashboardRegistry.buildDashboard(null, null, null, null);
        assertNull(d.get("ruleTrendSvg"));
    }
}
