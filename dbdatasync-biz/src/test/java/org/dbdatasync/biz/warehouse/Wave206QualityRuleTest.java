/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.biz.warehouse;

import org.junit.Test;

import java.util.Arrays;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Wave206：数仓数据质量规则引擎纯函数测试（四类规则评估 + 统计 SQL 构建）。
 *
 * @author DBDataSync
 * @version 2.1.7
 * @date 2027-01-01
 */
public class Wave206QualityRuleTest {

    @Test
    public void testNullRatePass() {
        Map<String, Object> r = QualityRuleRegistry.evaluateNullRate(2, 100, 5.0);
        assertTrue((Boolean) r.get("pass"));
        assertEquals(2.0, r.get("nullRatePct"));
        assertEquals(100L, r.get("total"));
    }

    @Test
    public void testNullRateFail() {
        Map<String, Object> r = QualityRuleRegistry.evaluateNullRate(6, 100, 5.0);
        assertFalse((Boolean) r.get("pass"));
        assertEquals(6.0, r.get("nullRatePct"));
    }

    @Test
    public void testNullRateZeroTotal() {
        // 空表：空值率 0（不除零）
        Map<String, Object> r = QualityRuleRegistry.evaluateNullRate(0, 0, 5.0);
        assertTrue((Boolean) r.get("pass"));
        assertEquals(0.0, r.get("nullRatePct"));
    }

    @Test
    public void testUniquePass() {
        Map<String, Object> r = QualityRuleRegistry.evaluateUniquePk(100, 100);
        assertTrue((Boolean) r.get("pass"));
        assertEquals(0L, r.get("duplicateCount"));
    }

    @Test
    public void testUniqueFail() {
        Map<String, Object> r = QualityRuleRegistry.evaluateUniquePk(100, 97);
        assertFalse((Boolean) r.get("pass"));
        assertEquals(3L, r.get("duplicateCount"));
    }

    @Test
    public void testEnumPass() {
        Map<String, Object> r = QualityRuleRegistry.evaluateEnumValid(1, 100, 1.0);
        assertTrue((Boolean) r.get("pass"));
        assertEquals(1.0, r.get("invalidRatePct"));
    }

    @Test
    public void testEnumFail() {
        Map<String, Object> r = QualityRuleRegistry.evaluateEnumValid(5, 100, 1.0);
        assertFalse((Boolean) r.get("pass"));
        assertEquals(5.0, r.get("invalidRatePct"));
    }

    @Test
    public void testRowBaselinePass() {
        // 100 -> 110：偏移 10% ≤ 20% 通过
        Map<String, Object> r = QualityRuleRegistry.evaluateRowBaseline(110, 100, 20.0);
        assertTrue((Boolean) r.get("pass"));
        assertEquals(10.0, r.get("driftPct"));
    }

    @Test
    public void testRowBaselineFail() {
        // 100 -> 130：偏移 30% > 20% 失败
        Map<String, Object> r = QualityRuleRegistry.evaluateRowBaseline(130, 100, 20.0);
        assertFalse((Boolean) r.get("pass"));
        assertEquals(30.0, r.get("driftPct"));
    }

    @Test
    public void testRowBaselineZeroBaseline() {
        // 基线 0：空对空通过；非空失败
        assertTrue((Boolean) QualityRuleRegistry.evaluateRowBaseline(0, 0, 20.0).get("pass"));
        assertFalse((Boolean) QualityRuleRegistry.evaluateRowBaseline(5, 0, 20.0).get("pass"));
    }

    @Test
    public void testStatSqlMysql() {
        String sql = QualityRuleRegistry.buildProfileStatSql("MySQL", "t", "name", Arrays.asList("A", "B"));
        assertTrue(sql.startsWith("SELECT COUNT(1) AS cnt"));
        assertTrue(sql.contains("COUNT(`name`) AS nn"));
        assertTrue(sql.contains("COUNT(DISTINCT `name`) AS dis"));
        assertTrue(sql.contains("`name` IS NULL THEN 1 ELSE 0 END) AS null_cnt"));
        assertTrue(sql.contains("NOT IN ('A', 'B')"));
        assertTrue(sql.endsWith("FROM `t`"));
    }

    @Test
    public void testStatSqlOracleUnquoted() {
        // Wave207 修复：Oracle 标识符不带引号（大写折叠——带引号小写表名 ORA-00942）
        String sql = QualityRuleRegistry.buildProfileStatSql("Oracle", "dwd_q207", "NAME", null);
        assertTrue(sql.contains("COUNT(NAME) AS nn"));
        assertTrue(sql.contains("FROM dwd_q207"));
        assertFalse(sql.contains("\"NAME\""));
        // 无枚举值——不出 enum_invalid
        assertFalse(sql.contains("enum_invalid"));
    }

    @Test
    public void testStatSqlEnumEscaped() {
        // 枚举含单引号转义
        String sql = QualityRuleRegistry.buildProfileStatSql("MySQL", "t", "s", Arrays.asList("it's"));
        assertTrue(sql.contains("'it''s'"));
    }

    @Test
    public void testStatSqlNoColumn() {
        String sql = QualityRuleRegistry.buildProfileStatSql("MySQL", "t", null, null);
        assertEquals("SELECT COUNT(1) AS cnt FROM `t`", sql);
    }

    @Test
    public void testTemplates() {
        // Wave233 扩展至八类（Wave232 新增 REGEX_MATCH / VALUE_RANGE；Wave233 新增 DISTINCT_COUNT / FRESHNESS）
        assertEquals(8, QualityRuleRegistry.TEMPLATES.size());
        assertEquals(QualityRuleRegistry.RULE_NULL_RATE, QualityRuleRegistry.TEMPLATES.get(0).get("code"));
        assertEquals(8, QualityRuleRegistry.ruleCodes().size());
    }
}
