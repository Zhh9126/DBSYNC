package org.dbdatasync.biz.warehouse;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Wave241 单测：看板内嵌趋势 SVG（QualityTrendChartRegistry.buildPassRateTrendSvg 的看板可用性——
 * 占位/有数据/边界——dashboard 聚合透传 svg 字段的纯函数层验证）。
 */
public class Wave241DashboardSvgTest {

    private static JSONObject analysis(boolean withPoints) {
        JSONObject a = new JSONObject();
        JSONArray points = new JSONArray();
        if (withPoints) {
            for (int i = 0; i < 5; i++) {
                JSONObject p = new JSONObject();
                p.put("runAt", 1000L + i);
                p.put("passRate", 90.0 + i * 2);
                p.put("allPass", i == 4);
                points.add(p);
            }
        }
        a.put("points", points);
        a.put("average", 94.0);
        a.put("latest", 98.0);
        a.put("lowest", 90.0);
        a.put("direction", "IMPROVING");
        return a;
    }

    @Test
    public void test01_svgWithData() {
        JSONObject out = QualityTrendChartRegistry.buildPassRateTrendSvg(analysis(true), 95.0);
        String svg = out.getString("svg");
        assertTrue(svg != null && svg.startsWith("<svg"));
        assertTrue(svg.contains("IMPROVING") || svg.contains("94"));
        assertTrue(svg.contains("95"));
    }

    @Test
    public void test02_placeholderWhenNoPoints() {
        JSONObject out = QualityTrendChartRegistry.buildPassRateTrendSvg(analysis(false), 95.0);
        String svg = out.getString("svg");
        assertTrue(svg != null && svg.startsWith("<svg"));
        assertTrue(svg.contains("尚无"));
    }

    @Test
    public void test03_nullAnalysisSafe() {
        JSONObject out = QualityTrendChartRegistry.buildPassRateTrendSvg(null, 95.0);
        assertTrue(out.getString("svg") != null);
    }

    @Test
    public void test04_dashboardFieldTransparent() {
        // dashboard 聚合透传：QualityDashboardRegistry 不动 svg 字段（Service 层追加——本例验证 Registry 输出无 svg 键）
        List<String> ruleTypes = new ArrayList<>();
        JSONArray bindings = new JSONArray();
        JSONObject d = QualityDashboardRegistry.buildDashboard(null, null, null, bindings);
        assertNull(d.get("trendSvg"));
        assertNull(d.get("svg"));
    }
}
