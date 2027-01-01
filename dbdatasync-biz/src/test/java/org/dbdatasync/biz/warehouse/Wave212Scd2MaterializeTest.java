/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.biz.warehouse;

import org.junit.Test;

import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Wave212：SCD2 物化选项整合纯函数测试（计划层——parseScd2Options/buildStagingSql/
 * buildScd2MaterializePlan/isValidIdentifier）。
 *
 * @author DBDataSync
 * @version 2.1.7
 * @date 2027-01-02
 */
public class Wave212Scd2MaterializeTest {

    @Test
    public void testParseScd2OptionsOk() {
        assertEquals("", Scd2MaterializeRegistry.parseScd2Options("SCD2", "ID", "dwd_stg"));
        // 大小写容错
        assertEquals("", Scd2MaterializeRegistry.parseScd2Options("scd2", "ID, CODE", "w_stg"));
    }

    @Test
    public void testParseScd2OptionsErrors() {
        assertEquals("物化策略非 SCD2（当前仅支持 SCD2 计划生成）",
                Scd2MaterializeRegistry.parseScd2Options("FULL", "ID", "t"));
        assertEquals("SCD2 物化需要业务主键列（keyColumns——逗号分隔）",
                Scd2MaterializeRegistry.parseScd2Options("SCD2", null, "t"));
        assertEquals("SCD2 物化需要业务主键列（keyColumns——逗号分隔）",
                Scd2MaterializeRegistry.parseScd2Options("SCD2", "  ", "t"));
        // 非法标识符（空格/引号注入）
        assertFalse(Scd2MaterializeRegistry.parseScd2Options("SCD2", "ID; DROP", "t").isEmpty());
        assertFalse(Scd2MaterializeRegistry.parseScd2Options("SCD2", "ID", "t; --").isEmpty());
    }

    @Test
    public void testIsValidIdentifier() {
        assertTrue(Scd2MaterializeRegistry.isValidIdentifier("dwd_user"));
        assertTrue(Scd2MaterializeRegistry.isValidIdentifier("dwd_1"));
        assertTrue(Scd2MaterializeRegistry.isValidIdentifier("_x"));
        assertFalse(Scd2MaterializeRegistry.isValidIdentifier(null));
        assertFalse(Scd2MaterializeRegistry.isValidIdentifier(""));
        assertFalse(Scd2MaterializeRegistry.isValidIdentifier("1abc"));
        assertFalse(Scd2MaterializeRegistry.isValidIdentifier("a b"));
        assertFalse(Scd2MaterializeRegistry.isValidIdentifier("a\"b"));
        assertFalse(Scd2MaterializeRegistry.isValidIdentifier("a-b"));
    }

    @Test
    public void testBuildStagingSqlDialects() {
        assertEquals("CREATE TABLE `w_stg` AS SELECT 1",
                Scd2MaterializeRegistry.buildStagingSql("MySQL", "w_stg", "SELECT 1"));
        assertEquals("CREATE TABLE W_STG AS SELECT 1",
                Scd2MaterializeRegistry.buildStagingSql("Oracle", "W_STG", "SELECT 1"));
        assertEquals("CREATE TABLE \"w_stg\" AS SELECT 1",
                Scd2MaterializeRegistry.buildStagingSql("GaussDB", "w_stg", "SELECT 1"));
    }

    @Test
    @SuppressWarnings("unchecked")
    public void testBuildPlanValid() {
        Map<String, Object> plan = Scd2MaterializeRegistry.buildScd2MaterializePlan(
                "cid1", "cid2", "TEST", "public", "w_stg", "dwd_user_scd",
                "ID", "SELECT id, name FROM ods_user", "Oracle");
        assertEquals(Boolean.TRUE, plan.get("valid"));
        assertEquals("", plan.get("error"));
        assertEquals("SCD2", plan.get("materialization"));
        List<Map<String, Object>> steps = (List<Map<String, Object>>) plan.get("steps");
        assertEquals(3, steps.size());
        // ① CTAS
        assertEquals("CTAS_STAGING", steps.get(0).get("action"));
        assertEquals("CREATE TABLE w_stg AS SELECT id, name FROM ods_user", steps.get(0).get("sql"));
        // ② scd2 build（keyColumns 透传）
        assertEquals("SCD2_BUILD", steps.get(1).get("action"));
        Map<String, Object> p2 = (Map<String, Object>) steps.get(1).get("params");
        assertEquals("cid1", p2.get("sourceConnectorId"));
        assertEquals("cid2", p2.get("targetConnectorId"));
        assertEquals("w_stg", p2.get("sourceTable"));
        assertEquals("dwd_user_scd", p2.get("targetTable"));
        assertEquals("ID", p2.get("keyColumns"));
        assertEquals("/scd2/build", p2.get("endpoint"));
        // ③ DROP
        assertEquals("DROP_STAGING", steps.get(2).get("action"));
        assertEquals("DROP TABLE w_stg", steps.get(2).get("sql"));
    }

    @Test
    @SuppressWarnings("unchecked")
    public void testBuildPlanCompositeKey() {
        Map<String, Object> plan = Scd2MaterializeRegistry.buildScd2MaterializePlan(
                "c1", "c1", "db", "sch", "stg_t", "dwd_t", "ID, CODE", "SELECT * FROM src", "MySQL");
        assertEquals(Boolean.TRUE, plan.get("valid"));
        List<String> keys = (List<String>) plan.get("keyColumns");
        assertEquals(2, keys.size());
        Map<String, Object> p2 = (Map<String, Object>) ((List<Map<String, Object>>) plan.get("steps")).get(1).get("params");
        assertEquals("ID, CODE", p2.get("keyColumns"));
    }

    @Test
    public void testBuildPlanInvalid() {
        // 目标表空
        Map<String, Object> plan = Scd2MaterializeRegistry.buildScd2MaterializePlan(
                "c1", "c2", "db", "sch", "stg", " ", "ID", "SELECT 1", "Oracle");
        assertEquals(Boolean.FALSE, plan.get("valid"));
        assertEquals("目标拉链表名不能为空", plan.get("error"));
        // keyColumns 空
        Map<String, Object> plan2 = Scd2MaterializeRegistry.buildScd2MaterializePlan(
                "c1", "c2", "db", "sch", "stg", "dwd_t", null, "SELECT 1", "Oracle");
        assertEquals(Boolean.FALSE, plan2.get("valid"));
        assertEquals("SCD2 物化需要业务主键列（keyColumns——逗号分隔）", plan2.get("error"));
    }


}
