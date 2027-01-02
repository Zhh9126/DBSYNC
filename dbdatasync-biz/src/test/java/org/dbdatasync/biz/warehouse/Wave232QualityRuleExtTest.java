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
 * Wave232：质量规则模板扩展测试（REGEX_MATCH 正则匹配 + VALUE_RANGE 数值范围——
 * 评估纯函数 / 入参校验 / 统计 SQL 方言 / 绑定参数映射 / 模板清单）。
 *
 * @author DBDataSync
 * @version 2.1.9
 * @date 2027-01-02
 */
public class Wave232QualityRuleExtTest {

    @Test
    public void testRegexMatchPass() {
        Map<String, Object> r = QualityRuleRegistry.evaluateRegexMatch(1, 100, 1.0);
        assertTrue((Boolean) r.get("pass"));
        assertEquals(1.0, r.get("invalidRatePct"));
        assertEquals(100L, r.get("total"));
        assertEquals(1L, r.get("invalidCount"));
    }

    @Test
    public void testRegexMatchFail() {
        Map<String, Object> r = QualityRuleRegistry.evaluateRegexMatch(5, 100, 1.0);
        assertFalse((Boolean) r.get("pass"));
        assertEquals(5.0, r.get("invalidRatePct"));
    }

    @Test
    public void testRegexMatchZeroTotal() {
        Map<String, Object> r = QualityRuleRegistry.evaluateRegexMatch(0, 0, 1.0);
        assertTrue((Boolean) r.get("pass"));
        assertEquals(0.0, r.get("invalidRatePct"));
    }

    @Test
    public void testValueRangePass() {
        Map<String, Object> r = QualityRuleRegistry.evaluateValueRange(0, 50, 1.0);
        assertTrue((Boolean) r.get("pass"));
        assertEquals(0.0, r.get("invalidRatePct"));
    }

    @Test
    public void testValueRangeFail() {
        Map<String, Object> r = QualityRuleRegistry.evaluateValueRange(4, 50, 1.0);
        assertFalse((Boolean) r.get("pass"));
        assertEquals(8.0, r.get("invalidRatePct"));
    }

    @Test
    public void testValueRangeZeroTotal() {
        Map<String, Object> r = QualityRuleRegistry.evaluateValueRange(0, 0, 1.0);
        assertTrue((Boolean) r.get("pass"));
        assertEquals(0.0, r.get("invalidRatePct"));
    }

    @Test
    public void testValidateRegexPattern() {
        assertEquals("正则匹配规则须配置正则表达式（regexPattern）", QualityRuleRegistry.validateRegexPattern(null));
        assertEquals("正则匹配规则须配置正则表达式（regexPattern）", QualityRuleRegistry.validateRegexPattern("   "));
        assertEquals("正则表达式无效: [", QualityRuleRegistry.validateRegexPattern("["));
        assertNull(QualityRuleRegistry.validateRegexPattern("^[A-Z]+$"));
    }

    @Test
    public void testValidateRange() {
        assertEquals("数值范围规则须配置最小值或最大值（minValue / maxValue）",
                QualityRuleRegistry.validateRange(null, null));
        assertEquals("数值范围规则须配置最小值或最大值（minValue / maxValue）",
                QualityRuleRegistry.validateRange("  ", ""));
        assertEquals("最小值必须为数字: abc", QualityRuleRegistry.validateRange("abc", null));
        assertEquals("最大值必须为数字: x", QualityRuleRegistry.validateRange(null, "x"));
        assertEquals("最小值不能大于最大值: min=10, max=1", QualityRuleRegistry.validateRange("10", "1"));
        assertNull(QualityRuleRegistry.validateRange("0", "100"));
        assertNull(QualityRuleRegistry.validateRange("-5.5", null));
        assertNull(QualityRuleRegistry.validateRange(null, "5"));
    }

    @Test
    public void testValidateRuleInputs() {
        assertEquals("正则匹配规则须配置正则表达式（regexPattern）",
                QualityRuleRegistry.validateRuleInputs(QualityRuleRegistry.RULE_REGEX_MATCH, null, null, null));
        assertEquals("数值范围规则须配置最小值或最大值（minValue / maxValue）",
                QualityRuleRegistry.validateRuleInputs(QualityRuleRegistry.RULE_VALUE_RANGE, null, null, null));
        assertNull(QualityRuleRegistry.validateRuleInputs(QualityRuleRegistry.RULE_REGEX_MATCH, "^A", null, null));
        assertNull(QualityRuleRegistry.validateRuleInputs(QualityRuleRegistry.RULE_VALUE_RANGE, null, "1", "9"));
        assertNull(QualityRuleRegistry.validateRuleInputs(QualityRuleRegistry.RULE_NULL_RATE, null, null, null));
    }

    @Test
    public void testStatSqlOracleRegex() {
        String sql = QualityRuleRegistry.buildProfileStatSql("Oracle", "t", "NAME", null, "^[A-Z]+$", null, null);
        assertTrue(sql.contains("NOT REGEXP_LIKE(NAME, '^[A-Z]+$')"));
        assertTrue(sql.contains("AS regex_invalid"));
        assertFalse(sql.contains("range_invalid"));
    }

    @Test
    public void testStatSqlMysqlRegex() {
        String sql = QualityRuleRegistry.buildProfileStatSql("MySQL", "t", "NAME", null, "^[A-Z]+$", null, null);
        assertTrue(sql.contains("(`NAME` REGEXP '^[A-Z]+$')"));
        assertTrue(sql.contains("AS regex_invalid"));
    }

    @Test
    public void testStatSqlPgRegex() {
        String sql = QualityRuleRegistry.buildProfileStatSql("PostgreSQL", "t", "NAME", null, "^[A-Z]+$", null, null);
        assertTrue(sql.contains("(\"NAME\" ~ '^[A-Z]+$')"));
        assertTrue(sql.contains("AS regex_invalid"));
    }

    @Test
    public void testStatSqlRegexEscaped() {
        String sql = QualityRuleRegistry.buildProfileStatSql("Oracle", "t", "NAME", null, "it's", null, null);
        assertTrue(sql.contains("'it''s'"));
    }

    @Test
    public void testStatSqlRangeBoth() {
        String sql = QualityRuleRegistry.buildProfileStatSql("MySQL", "t", "AGE", null, null, "0", "100");
        assertTrue(sql.contains("(`AGE` < 0 OR `AGE` > 100)"));
        assertTrue(sql.contains("AS range_invalid"));
    }

    @Test
    public void testStatSqlRangeMinOnly() {
        String sql = QualityRuleRegistry.buildProfileStatSql("Oracle", "t", "AGE", null, null, "0", null);
        assertTrue(sql.contains("(AGE < 0)"));
        assertFalse(sql.contains(" OR "));
    }

    @Test
    public void testStatSqlRangeMaxOnly() {
        String sql = QualityRuleRegistry.buildProfileStatSql("Oracle", "t", "AGE", null, null, null, "100");
        assertTrue(sql.contains("(AGE > 100)"));
        assertTrue(sql.contains("AS range_invalid"));
    }

    @Test(expected = IllegalArgumentException.class)
    public void testStatSqlRangeInvalidLiteralThrows() {
        QualityRuleRegistry.buildProfileStatSql("MySQL", "t", "AGE", null, null, "0; DROP TABLE x", null);
    }

    @Test
    public void testStatSqlBothNewColumns() {
        String sql = QualityRuleRegistry.buildProfileStatSql("Oracle", "t", "NAME", null, "^[A-Z]+$", null, null);
        assertTrue(sql.contains("regex_invalid"));
        String sql2 = QualityRuleRegistry.buildProfileStatSql("Oracle", "t", "AGE", null, null, "0", "100");
        assertTrue(sql2.contains("range_invalid"));
    }

    @Test
    public void testStatSqlLegacyNoNewColumns() {
        String sql = QualityRuleRegistry.buildProfileStatSql("Oracle", "t", "NAME", null);
        assertFalse(sql.contains("regex_invalid"));
        assertFalse(sql.contains("range_invalid"));
    }

    @Test
    public void testBuildRuleParamsRegex() {
        JSONObject b = new JSONObject();
        b.put("ruleCode", QualityRuleRegistry.RULE_REGEX_MATCH);
        b.put("column", "NAME");
        b.put("threshold", "2.5");
        b.put("regexPattern", "^[A-Z]+$");
        Map<String, String> p = QualityRuleBindingService.buildRuleParams("cid", "db", "sch", "T", b);
        assertEquals("2.5", p.get("regexThreshold"));
        assertEquals("^[A-Z]+$", p.get("regexPattern"));
        assertNull(p.get("invalidThreshold"));
        assertNull(p.get("rangeThreshold"));
    }

    @Test
    public void testBuildRuleParamsValueRange() {
        JSONObject b = new JSONObject();
        b.put("ruleCode", QualityRuleRegistry.RULE_VALUE_RANGE);
        b.put("column", "AGE");
        b.put("threshold", "3");
        b.put("minValue", "1");
        b.put("maxValue", "100");
        Map<String, String> p = QualityRuleBindingService.buildRuleParams("cid", "db", "sch", "T", b);
        assertEquals("3", p.get("rangeThreshold"));
        assertEquals("1", p.get("minValue"));
        assertEquals("100", p.get("maxValue"));
        assertNull(p.get("regexThreshold"));
    }

    @Test
    public void testTemplatesExtended() {
        assertEquals(6, QualityRuleRegistry.TEMPLATES.size());
        assertEquals(QualityRuleRegistry.RULE_REGEX_MATCH, QualityRuleRegistry.TEMPLATES.get(4).get("code"));
        assertEquals(QualityRuleRegistry.RULE_VALUE_RANGE, QualityRuleRegistry.TEMPLATES.get(5).get("code"));
        assertEquals(6, QualityRuleRegistry.ruleCodes().size());
        assertTrue(QualityRuleRegistry.ruleCodes().contains(QualityRuleRegistry.RULE_REGEX_MATCH));
        assertTrue(QualityRuleRegistry.ruleCodes().contains(QualityRuleRegistry.RULE_VALUE_RANGE));
    }
}
