/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.biz.warehouse;

import com.alibaba.fastjson2.JSONObject;
import org.junit.Test;

import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;

/**
 * Wave207：质量规则绑定纯函数测试（buildRuleParams——绑定转检查参数映射）。
 *
 * @author DBDataSync
 * @version 2.1.7
 * @date 2027-01-01
 */
public class Wave207QualityBindingTest {

    private static JSONObject binding(String ruleCode, String column, String threshold,
                                     String enumValues, String baseline) {
        JSONObject b = new JSONObject();
        b.put("ruleCode", ruleCode);
        b.put("column", column);
        b.put("threshold", threshold);
        b.put("enumValues", enumValues);
        b.put("baseline", baseline);
        return b;
    }

    @Test
    public void testBuildRuleParamsNullRate() {
        JSONObject b = binding(QualityRuleRegistry.RULE_NULL_RATE, "NAME", "3.5", null, null);
        Map<String, String> p = QualityRuleBindingService.buildRuleParams("cid", "db", "sch", "T", b);
        assertEquals("cid", p.get("connectorId"));
        assertEquals("T", p.get("table"));
        assertEquals("NAME", p.get("column"));
        assertEquals("3.5", p.get("nullThreshold"));
        assertNull(p.get("invalidThreshold"));
        assertNull(p.get("baseline"));
    }

    @Test
    public void testBuildRuleParamsEnumValid() {
        JSONObject b = binding(QualityRuleRegistry.RULE_ENUM_VALID, "STATUS", "2.0", "OK,BAD", null);
        Map<String, String> p = QualityRuleBindingService.buildRuleParams("cid", null, null, "T", b);
        assertEquals("OK,BAD", p.get("enumValues"));
        assertEquals("2.0", p.get("invalidThreshold"));
        assertNull(p.get("nullThreshold"));
    }

    @Test
    public void testBuildRuleParamsRowBaseline() {
        JSONObject b = binding(QualityRuleRegistry.RULE_ROW_BASELINE, null, "25.0", null, "1000");
        Map<String, String> p = QualityRuleBindingService.buildRuleParams("cid", "db", "sch", "T", b);
        assertEquals("25.0", p.get("driftPct"));
        assertEquals("1000", p.get("baseline"));
        assertNull(p.get("column"));
    }

    @Test
    public void testBuildRuleParamsUniqueNoThreshold() {
        // UNIQUE_PK 无阈值语义——threshold 不映射
        JSONObject b = binding(QualityRuleRegistry.RULE_UNIQUE_PK, "ID", "9", null, null);
        Map<String, String> p = QualityRuleBindingService.buildRuleParams("cid", null, null, "T", b);
        assertEquals("ID", p.get("column"));
        assertNull(p.get("nullThreshold"));
        assertNull(p.get("invalidThreshold"));
        assertNull(p.get("driftPct"));
    }

    @Test
    public void testBuildRuleParamsBlankFieldsSkipped() {
        // 空字段不进参数（check 用默认阈值）
        JSONObject b = binding(QualityRuleRegistry.RULE_NULL_RATE, "  ", "", "  ", null);
        Map<String, String> p = QualityRuleBindingService.buildRuleParams("cid", null, null, "T", b);
        assertNull(p.get("column"));
        assertNull(p.get("nullThreshold"));
        assertNull(p.get("enumValues"));
    }

    @Test
    public void testBuildRuleParamsNullBinding() {
        Map<String, String> p = QualityRuleBindingService.buildRuleParams("cid", "db", "sch", "T", null);
        assertEquals("cid", p.get("connectorId"));
        assertEquals("db", p.get("database"));
        assertEquals("sch", p.get("schema"));
        assertEquals("T", p.get("table"));
        assertFalse(p.containsKey("column"));
    }
}
