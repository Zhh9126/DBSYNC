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
import static org.junit.Assert.assertTrue;

/**
 * Wave233：质量规则模板再扩展测试（DISTINCT_COUNT 去重计数 + FRESHNESS 时效性——
 * 评估纯函数 / 入参校验 / 统计 SQL 方言 / 绑定参数映射 / 模板清单）。
 *
 * @author DBDataSync
 * @version 2.1.10
 * @date 2027-01-02
 */
public class Wave233QualityRuleExt2Test {

    @Test
    public void testDistinctCountPass() {
        Map<String, Object> r = QualityRuleRegistry.evaluateDistinctCount(20, 20, 10L, 30L);
        assertTrue((Boolean) r.get("pass"));
        assertEquals(20L, r.get("distinctCount"));
        assertEquals(20L, r.get("total"));
        assertEquals(Long.valueOf(10L), r.get("minDistinct"));
        assertEquals(Long.valueOf(30L), r.get("maxDistinct"));
    }

    @Test
    public void testDistinctCountBelowMin() {
        Map<String, Object> r = QualityRuleRegistry.evaluateDistinctCount(5, 20, 10L, null);
        assertFalse((Boolean) r.get("pass"));
        assertEquals(5L, r.get("distinctCount"));
    }

    @Test
    public void testDistinctCountAboveMax() {
        Map<String, Object> r = QualityRuleRegistry.evaluateDistinctCount(25, 20, null, 20L);
        assertFalse((Boolean) r.get("pass"));
    }

    @Test
    public void testDistinctCountBoundsInclusive() {
        assertTrue((Boolean) QualityRuleRegistry.evaluateDistinctCount(10, 20, 10L, 10L).get("pass"));
        assertTrue((Boolean) QualityRuleRegistry.evaluateDistinctCount(10, 20, null, 10L).get("pass"));
        assertTrue((Boolean) QualityRuleRegistry.evaluateDistinctCount(10, 20, 10L, null).get("pass"));
    }

    @Test
    public void testDistinctCountZeroTotal() {
        Map<String, Object> r = QualityRuleRegistry.evaluateDistinctCount(0, 0, 5L, null);
        assertTrue((Boolean) r.get("pass"));
        assertEquals(0L, r.get("total"));
    }

    @Test
    public void testFreshnessPass() {
        Map<String, Object> r = QualityRuleRegistry.evaluateFreshness(0.5, 24.0);
        assertTrue((Boolean) r.get("pass"));
        assertEquals(0.5, r.get("ageHours"));
        assertEquals(24.0, r.get("threshold"));
    }

    @Test
    public void testFreshnessFail() {
        Map<String, Object> r = QualityRuleRegistry.evaluateFreshness(30.123, 24.0);
        assertFalse((Boolean) r.get("pass"));
        assertEquals(30.12, r.get("ageHours"));
    }

    @Test
    public void testFreshnessNullAgeFails() {
        Map<String, Object> r = QualityRuleRegistry.evaluateFreshness(null, 24.0);
        assertFalse((Boolean) r.get("pass"));
        assertNull(r.get("ageHours"));
        assertEquals(24.0, r.get("threshold"));
    }

    @Test
    public void testFreshnessFutureAgePass() {
        assertTrue((Boolean) QualityRuleRegistry.evaluateFreshness(-1.0, 24.0).get("pass"));
    }

    @Test
    public void testParseDistinctRange() {
        Long[] both = QualityRuleRegistry.parseDistinctRange("1, 100");
        assertEquals(Long.valueOf(1L), both[0]);
        assertEquals(Long.valueOf(100L), both[1]);
        Long[] maxOnly = QualityRuleRegistry.parseDistinctRange(",100");
        assertNull(maxOnly[0]);
        assertEquals(Long.valueOf(100L), maxOnly[1]);
        Long[] minOnly = QualityRuleRegistry.parseDistinctRange("10,");
        assertEquals(Long.valueOf(10L), minOnly[0]);
        assertNull(minOnly[1]);
    }

    @Test(expected = IllegalArgumentException.class)
    public void testParseDistinctRangeInvalidThrows() {
        QualityRuleRegistry.parseDistinctRange("5");
    }

    @Test
    public void testValidateDistinctRange() {
        assertEquals("去重计数规则须配置去重数范围（distinctRange，格式 min,max）",
                QualityRuleRegistry.validateDistinctRange(null));
        assertEquals("去重计数规则须配置去重数范围（distinctRange，格式 min,max）",
                QualityRuleRegistry.validateDistinctRange("   "));
        assertEquals("去重计数规则须配置去重数范围（distinctRange，格式 min,max）",
                QualityRuleRegistry.validateDistinctRange(","));
        assertEquals("去重数范围格式无效: 5（应为 min,max，如 1,100 或 ,100）",
                QualityRuleRegistry.validateDistinctRange("5"));
        assertEquals("去重数范围格式无效: 1,2,3（应为 min,max，如 1,100 或 ,100）",
                QualityRuleRegistry.validateDistinctRange("1,2,3"));
        assertEquals("去重数必须为非负整数: abc", QualityRuleRegistry.validateDistinctRange("abc,10"));
        assertEquals("去重数必须为非负整数: -1", QualityRuleRegistry.validateDistinctRange("0,-1"));
        assertEquals("去重数必须为非负整数: 1.5", QualityRuleRegistry.validateDistinctRange(",1.5"));
        assertEquals("最小去重数不能大于最大去重数: min=10, max=5",
                QualityRuleRegistry.validateDistinctRange("10,5"));
        assertNull(QualityRuleRegistry.validateDistinctRange("0,100"));
        assertNull(QualityRuleRegistry.validateDistinctRange(",100"));
        assertNull(QualityRuleRegistry.validateDistinctRange("10,"));
    }

    @Test
    public void testValidateFreshnessThreshold() {
        assertEquals("时效性规则须配置最大时效小时数（threshold）",
                QualityRuleRegistry.validateFreshnessThreshold(null));
        assertEquals("时效性规则须配置最大时效小时数（threshold）",
                QualityRuleRegistry.validateFreshnessThreshold("  "));
        assertEquals("时效性阈值必须为正数: 0", QualityRuleRegistry.validateFreshnessThreshold("0"));
        assertEquals("时效性阈值必须为正数: -3", QualityRuleRegistry.validateFreshnessThreshold("-3"));
        assertEquals("时效性阈值必须为正数: abc", QualityRuleRegistry.validateFreshnessThreshold("abc"));
        assertEquals("时效性阈值必须为正数: 1;DROP", QualityRuleRegistry.validateFreshnessThreshold("1;DROP"));
        assertNull(QualityRuleRegistry.validateFreshnessThreshold("24"));
        assertNull(QualityRuleRegistry.validateFreshnessThreshold("0.5"));
    }

    @Test
    public void testValidateRuleInputsExtended() {
        assertEquals("去重计数规则须配置去重数范围（distinctRange，格式 min,max）",
                QualityRuleRegistry.validateRuleInputs(QualityRuleRegistry.RULE_DISTINCT_COUNT, null, null, null, null, null));
        assertEquals("时效性规则须配置最大时效小时数（threshold）",
                QualityRuleRegistry.validateRuleInputs(QualityRuleRegistry.RULE_FRESHNESS, null, null, null, null, null));
        assertNull(QualityRuleRegistry.validateRuleInputs(QualityRuleRegistry.RULE_DISTINCT_COUNT, null, null, null, "1,100", null));
        assertNull(QualityRuleRegistry.validateRuleInputs(QualityRuleRegistry.RULE_FRESHNESS, null, null, null, null, "24"));
        assertNull(QualityRuleRegistry.validateRuleInputs(QualityRuleRegistry.RULE_NULL_RATE, null, null, null));
    }

    @Test
    public void testStatSqlFreshnessOracle() {
        String sql = QualityRuleRegistry.buildProfileStatSql("Oracle", "T", "TS", null, null, null, null, "24");
        assertTrue(sql.contains("ROUND((SYSDATE - CAST(MAX(TS) AS DATE)) * 24, 2) AS freshness_age"));
    }

    @Test
    public void testStatSqlFreshnessMysql() {
        String sql = QualityRuleRegistry.buildProfileStatSql("MySQL", "T", "TS", null, null, null, null, "24");
        assertTrue(sql.contains("ROUND(TIMESTAMPDIFF(MINUTE, MAX(`TS`), NOW()) / 60, 2) AS freshness_age"));
    }

    @Test
    public void testStatSqlFreshnessPg() {
        String sql = QualityRuleRegistry.buildProfileStatSql("PostgreSQL", "T", "TS", null, null, null, null, "24");
        assertTrue(sql.contains("ROUND(CAST(EXTRACT(EPOCH FROM (NOW() - MAX(\"TS\"))) / 3600 AS NUMERIC), 2) AS freshness_age"));
    }

    @Test
    public void testStatSqlFreshnessNoColumn() {
        String sql = QualityRuleRegistry.buildProfileStatSql("Oracle", "T", null, null, null, null, null, "24");
        assertFalse(sql.contains("freshness_age"));
        assertEquals("SELECT COUNT(1) AS cnt FROM T", sql);
    }

    @Test
    public void testStatSqlLegacyNoFreshness() {
        String sql7 = QualityRuleRegistry.buildProfileStatSql("Oracle", "T", "TS", null, null, null, null);
        assertFalse(sql7.contains("freshness_age"));
        String sql4 = QualityRuleRegistry.buildProfileStatSql("Oracle", "T", "TS", null);
        assertFalse(sql4.contains("freshness_age"));
    }

    @Test
    public void testStatSqlFreshnessWithOtherColumns() {
        String sql = QualityRuleRegistry.buildProfileStatSql("Oracle", "T", "TS", null, null, null, null, "24");
        assertTrue(sql.contains("null_cnt"));
        assertTrue(sql.contains("freshness_age"));
    }

    @Test
    public void testBuildRuleParamsFreshness() {
        JSONObject b = new JSONObject();
        b.put("ruleCode", QualityRuleRegistry.RULE_FRESHNESS);
        b.put("column", "TS");
        b.put("threshold", "24");
        Map<String, String> p = QualityRuleBindingService.buildRuleParams("cid", "db", "sch", "T", b);
        assertEquals("24", p.get("freshnessMaxAgeHours"));
        assertEquals("TS", p.get("column"));
        assertNull(p.get("rangeThreshold"));
        assertNull(p.get("regexThreshold"));
    }

    @Test
    public void testBuildRuleParamsDistinctCount() {
        JSONObject b = new JSONObject();
        b.put("ruleCode", QualityRuleRegistry.RULE_DISTINCT_COUNT);
        b.put("column", "ID");
        b.put("distinctRange", "1,100");
        Map<String, String> p = QualityRuleBindingService.buildRuleParams("cid", "db", "sch", "T", b);
        assertEquals("1,100", p.get("distinctRange"));
        assertEquals("ID", p.get("column"));
        assertNull(p.get("freshnessMaxAgeHours"));
    }

    @Test
    public void testTemplatesExtended() {
        assertEquals(8, QualityRuleRegistry.TEMPLATES.size());
        assertEquals(QualityRuleRegistry.RULE_DISTINCT_COUNT, QualityRuleRegistry.TEMPLATES.get(6).get("code"));
        assertEquals(QualityRuleRegistry.RULE_FRESHNESS, QualityRuleRegistry.TEMPLATES.get(7).get("code"));
        assertEquals(8, QualityRuleRegistry.ruleCodes().size());
        assertTrue(QualityRuleRegistry.ruleCodes().contains(QualityRuleRegistry.RULE_DISTINCT_COUNT));
        assertTrue(QualityRuleRegistry.ruleCodes().contains(QualityRuleRegistry.RULE_FRESHNESS));
    }
}