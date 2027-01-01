/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.biz.warehouse;

import com.alibaba.fastjson2.JSONObject;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Wave213：SCD2 物化选项纯函数测试（config 解析 / 物化策略判定 / 校验 / 拉链引擎计划 / DDL 骨架 / 历史筛选）。
 *
 * @author DBDataSync
 * @version 2.2.1
 * @date 2027-01-02
 */
public class Wave213Scd2MaterialTest {

    private static Map<String, String> option(String... pairs) {
        Map<String, String> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            m.put(pairs[i], pairs[i + 1]);
        }
        return m;
    }

    private static Map<String, String> validOption() {
        return option("modelName", "用户拉链物化", "layerCode", "DWD",
                "targetTable", "dwd_ods_user_scd", "sourceTable", "ODS_USER",
                "sourceConnectorId", "1570390719229726720", "targetConnectorId", "1570390719229726720",
                "keyColumns", "ID", "strategy", "fresh");
    }

    @Test
    public void testNormalizeMaterialization() {
        assertEquals("SCD2", Scd2MaterialRegistry.normalizeMaterialization("scd2"));
        assertEquals("INCREMENTAL", Scd2MaterialRegistry.normalizeMaterialization(" incremental "));
        assertEquals("FULL", Scd2MaterialRegistry.normalizeMaterialization("Full"));
        assertNull(Scd2MaterialRegistry.normalizeMaterialization("VIEW"));
        assertNull(Scd2MaterialRegistry.normalizeMaterialization(""));
        assertNull(Scd2MaterialRegistry.normalizeMaterialization(null));
        assertEquals(Arrays.asList("FULL", "INCREMENTAL", "SCD2"), Scd2MaterialRegistry.MATERIALIZATIONS);
    }

    @Test
    public void testParseConfig() {
        String sql = "{{ config(materialized='scd2', unique_key='ID', target_table='dwd_user_scd', "
                + "scd2_strategy='sync') }}\nSELECT * FROM ODS_USER";
        Map<String, String> cfg = Scd2MaterialRegistry.parseConfig(sql);
        assertEquals(4, cfg.size());
        assertEquals("scd2", cfg.get("materialized"));
        assertEquals("ID", cfg.get("unique_key"));
        assertEquals("dwd_user_scd", cfg.get("target_table"));
        assertEquals("sync", cfg.get("scd2_strategy"));
    }

    @Test
    public void testParseConfigDoubleQuoteAndComma() {
        // 双引号 + 值内逗号不拆 + 键大小写归一
        String sql = "{{ config(Materialized=\"scd2\", unique_key=\"A,B\", note='x,y') }} SELECT 1";
        Map<String, String> cfg = Scd2MaterialRegistry.parseConfig(sql);
        assertEquals("scd2", cfg.get("materialized"));
        assertEquals("A,B", cfg.get("unique_key"));
        assertEquals("x,y", cfg.get("note"));
        // 多个 config 块后者覆盖
        String multi = "{{ config(materialized='full') }} SELECT * FROM T {{ config(materialized='scd2') }}";
        assertEquals("scd2", Scd2MaterialRegistry.parseConfig(multi).get("materialized"));
    }

    @Test
    public void testParseConfigNullAndNone() {
        assertTrue(Scd2MaterialRegistry.parseConfig(null).isEmpty());
        assertTrue(Scd2MaterialRegistry.parseConfig("SELECT 1 FROM DUAL").isEmpty());
        assertTrue(Scd2MaterialRegistry.parseConfig("").isEmpty());
    }

    @Test
    public void testStripConfig() {
        String sql = "{{ config(materialized='scd2', unique_key='ID') }}\nSELECT * FROM ODS_USER";
        assertEquals("SELECT * FROM ODS_USER", Scd2MaterialRegistry.stripConfig(sql));
        assertEquals("", Scd2MaterialRegistry.stripConfig(null));
        String multi = "SELECT 1 {{ config(materialized='scd2') }} FROM T {{ config(unique_key='ID') }}";
        String stripped = Scd2MaterialRegistry.stripConfig(multi);
        assertFalse(stripped.contains("config("));
        assertTrue(stripped.contains("SELECT 1"));
        assertTrue(stripped.contains("FROM T"));
    }

    @Test
    public void testResolveMaterializationExplicitFirst() {
        // 显式选项优先于 SQL 判定
        String sql = "{{ config(materialized='scd2') }} SELECT * FROM T WHERE {{ incremental_where() }}";
        assertEquals("SCD2", Scd2MaterialRegistry.resolveMaterialization(sql, "scd2"));
        assertEquals("FULL", Scd2MaterialRegistry.resolveMaterialization(sql, "FULL"));
        assertEquals("SCD2", Scd2MaterialRegistry.resolveMaterialization("SELECT 1", "SCD2"));
    }

    @Test
    public void testResolveMaterializationFromConfig() {
        String scd2 = "{{ config(materialized='scd2', unique_key='ID') }} SELECT * FROM T";
        assertEquals("SCD2", Scd2MaterialRegistry.resolveMaterialization(scd2, null));
        String inc = "{{ config(materialized='INCREMENTAL') }} SELECT * FROM T";
        assertEquals("INCREMENTAL", Scd2MaterialRegistry.resolveMaterialization(inc, ""));
    }

    @Test
    public void testResolveMaterializationFallback() {
        String incSql = "SELECT * FROM T WHERE {{ incremental_where() }}";
        assertEquals("INCREMENTAL", Scd2MaterialRegistry.resolveMaterialization(incSql, null));
        assertEquals("FULL", Scd2MaterialRegistry.resolveMaterialization("SELECT * FROM T", null));
        assertEquals("FULL", Scd2MaterialRegistry.resolveMaterialization(null, null));
    }

    @Test(expected = IllegalArgumentException.class)
    public void testResolveMaterializationInvalidExplicit() {
        Scd2MaterialRegistry.resolveMaterialization("SELECT 1", "VIEW");
    }

    @Test(expected = IllegalArgumentException.class)
    public void testResolveMaterializationInvalidConfig() {
        Scd2MaterialRegistry.resolveMaterialization("{{ config(materialized='table') }} SELECT 1", null);
    }

    @Test
    public void testParseKeyColumns() {
        assertEquals(Arrays.asList("ID", "TENANT_ID"), Scd2MaterialRegistry.parseKeyColumns("ID, TENANT_ID"));
        assertEquals(Arrays.asList("ID", "CODE"), Scd2MaterialRegistry.parseKeyColumns("ID、CODE；id"));
        assertTrue(Scd2MaterialRegistry.parseKeyColumns(null).isEmpty());
        assertTrue(Scd2MaterialRegistry.parseKeyColumns("  ").isEmpty());
    }

    @Test
    public void testNormalizeStrategy() {
        assertEquals("fresh", Scd2MaterialRegistry.normalizeStrategy(null));
        assertEquals("fresh", Scd2MaterialRegistry.normalizeStrategy(""));
        assertEquals("sync", Scd2MaterialRegistry.normalizeStrategy("SYNC"));
        assertEquals("rebuild", Scd2MaterialRegistry.normalizeStrategy(" Rebuild "));
        assertEquals(Arrays.asList("fresh", "rebuild", "sync"), Scd2MaterialRegistry.SCD2_STRATEGIES);
    }

    @Test(expected = IllegalArgumentException.class)
    public void testNormalizeStrategyInvalid() {
        Scd2MaterialRegistry.normalizeStrategy("append");
    }

    @Test
    public void testValidateOptionHappy() {
        String error = Scd2MaterialRegistry.validateOption("DWD", "dwd_ods_user_scd", "ODS_USER",
                "c1", "c2", "fresh", new ArrayList<String>());
        assertEquals("", error);
        // sync 带主键列合法
        error = Scd2MaterialRegistry.validateOption("dwd", "dwd_ods_user_scd", "ODS_USER",
                "c1", "c2", "sync", Arrays.asList("ID"));
        assertEquals("", error);
    }

    @Test
    public void testValidateOptionRejects() {
        assertTrue(Scd2MaterialRegistry.validateOption("ODS", "dwd_ods_user_scd", "ODS_USER", "c1", "c2", "fresh", null)
                .contains("限 DWD 层"));
        assertTrue(Scd2MaterialRegistry.validateOption("DWD", "ods_user_scd", "ODS_USER", "c1", "c2", "fresh", null)
                .contains("dwd_ 前缀"));
        assertTrue(Scd2MaterialRegistry.validateOption("DWD", "dwd_x", "", "c1", "c2", "fresh", null)
                .contains("源表名不能为空"));
        assertTrue(Scd2MaterialRegistry.validateOption("DWD", "dwd_x", "T", "", "c2", "fresh", null)
                .contains("源连接器不能为空"));
        assertTrue(Scd2MaterialRegistry.validateOption("DWD", "dwd_x", "T", "c1", "", "fresh", null)
                .contains("目标连接器不能为空"));
        assertTrue(Scd2MaterialRegistry.validateOption("DWD", "dwd_x", "T", "c1", "c2", "sync", new ArrayList<String>())
                .contains("keyColumns"));
        assertTrue(Scd2MaterialRegistry.validateOption("DWD", "dwd_x", "T", "c1", "c2", "append", null)
                .contains("不支持的 SCD2 物化策略"));
    }

    @Test
    public void testBuildPlanFresh() {
        JSONObject plan = Scd2MaterialRegistry.buildPlan(validOption());
        assertEquals("DWD", plan.getString("layerCode"));
        assertEquals("SCD2", plan.getString("materialization"));
        assertEquals("fresh", plan.getString("strategy"));
        assertEquals("Scd2BuildService.build", plan.getString("engine"));
        assertFalse(plan.getBooleanValue("rebuild"));
        assertEquals(Arrays.asList("ID"), plan.getJSONArray("keyColumns").toJavaList(String.class));
        JSONObject params = plan.getJSONObject("scd2Params");
        assertEquals("1570390719229726720", params.getString("sourceConnectorId"));
        assertEquals("ODS_USER", params.getString("sourceTable"));
        assertEquals("dwd_ods_user_scd", params.getString("targetTable"));
        assertEquals("ID", params.getString("keyColumns"));
        assertEquals("0", params.getString("rebuild"));
        assertTrue(plan.getJSONArray("notes").toJavaList(String.class).get(0).startsWith("fresh"));
        assertNotNull(plan.getString("ddl"));
        assertTrue(plan.getString("ddl").contains("valid_from"));
    }

    @Test
    public void testBuildPlanRebuild() {
        Map<String, String> opt = validOption();
        opt.put("strategy", "rebuild");
        opt.put("sourceSchema", "SYSTEM");
        JSONObject plan = Scd2MaterialRegistry.buildPlan(opt);
        assertEquals("rebuild", plan.getString("strategy"));
        assertEquals("Scd2BuildService.build", plan.getString("engine"));
        assertTrue(plan.getBooleanValue("rebuild"));
        JSONObject params = plan.getJSONObject("scd2Params");
        assertEquals("1", params.getString("rebuild"));
        assertEquals("SYSTEM", params.getString("sourceSchema"));
        assertFalse(params.containsKey("targetSchema"));
    }

    @Test
    public void testBuildPlanSync() {
        Map<String, String> opt = validOption();
        opt.put("strategy", "sync");
        opt.put("keyColumns", "ID, CODE");
        JSONObject plan = Scd2MaterialRegistry.buildPlan(opt);
        assertEquals("sync", plan.getString("strategy"));
        assertEquals("Scd2SyncService.sync", plan.getString("engine"));
        assertFalse(plan.getBooleanValue("rebuild"));
        JSONObject params = plan.getJSONObject("scd2Params");
        assertEquals("ID,CODE", params.getString("keyColumns"));
        assertFalse(params.containsKey("rebuild"));
    }

    @Test(expected = IllegalArgumentException.class)
    public void testBuildPlanRejectsNonDwd() {
        Map<String, String> opt = validOption();
        opt.put("layerCode", "DWS");
        Scd2MaterialRegistry.buildPlan(opt);
    }

    @Test
    public void testPreviewDdlDialects() {
        String oracle = Scd2MaterialRegistry.previewDdl("Oracle", "dwd_ods_user_scd", Arrays.asList("ID"));
        assertTrue(oracle.startsWith("CREATE TABLE \"dwd_ods_user_scd\""));
        assertTrue(oracle.contains("ID VARCHAR2(64)"));
        assertTrue(oracle.contains("\"valid_from\" VARCHAR2(32)"));
        assertTrue(oracle.contains("\"is_current\" INT"));
        String mysql = Scd2MaterialRegistry.previewDdl("MySQL", "dwd_ods_user_scd", Arrays.asList("ID"));
        assertTrue(mysql.startsWith("CREATE TABLE `dwd_ods_user_scd`"));
        assertTrue(mysql.contains("ID VARCHAR(64)"));
        String doris = Scd2MaterialRegistry.previewDdl("Doris", "dwd_ods_user_scd", Arrays.asList("ID"));
        assertTrue(doris.contains("UNIQUE KEY(ID)"));
        String ansi = Scd2MaterialRegistry.previewDdl(null, "dwd_x", new ArrayList<String>());
        assertTrue(ansi.startsWith("CREATE TABLE \"dwd_x\""));
    }

    @Test
    public void testSummarize() {
        List<JSONObject> entries = new ArrayList<>();
        entries.add(optionEntry("fresh"));
        entries.add(optionEntry("fresh"));
        entries.add(optionEntry("sync"));
        entries.add(optionEntry(null));
        entries.add(null);
        JSONObject sum = Scd2MaterialRegistry.summarize(entries);
        assertEquals(4, sum.getIntValue("total"));
        JSONObject by = sum.getJSONObject("byStrategy");
        assertEquals(3, by.getIntValue("fresh"));
        assertEquals(0, by.getIntValue("rebuild"));
        assertEquals(1, by.getIntValue("sync"));
        assertEquals(0, Scd2MaterialRegistry.summarize(null).getIntValue("total"));
    }

    private static JSONObject optionEntry(String strategy) {
        JSONObject e = new JSONObject();
        e.put("modelName", "m");
        e.put("strategy", strategy);
        return e;
    }

    @Test
    public void testMergeRunsRing() {
        List<JSONObject> runs = new ArrayList<>();
        for (int i = 0; i < 60; i++) {
            JSONObject r = new JSONObject();
            r.put("runId", "r" + i);
            runs = Scd2MaterialRegistry.mergeRuns(runs, r, Scd2MaterialRegistry.MAX_HISTORY);
        }
        assertEquals(50, runs.size());
        assertEquals("r10", runs.get(0).getString("runId"));
        assertEquals("r59", runs.get(49).getString("runId"));
        // 小容量截断
        List<JSONObject> small = Scd2MaterialRegistry.mergeRuns(new ArrayList<JSONObject>(), optionEntry("fresh"), 2);
        small = Scd2MaterialRegistry.mergeRuns(small, optionEntry("sync"), 2);
        small = Scd2MaterialRegistry.mergeRuns(small, optionEntry("rebuild"), 2);
        assertEquals(2, small.size());
        assertEquals("sync", small.get(0).getString("strategy"));
        assertEquals("rebuild", small.get(1).getString("strategy"));
    }

    @Test
    public void testFilterRuns() {
        List<JSONObject> runs = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            JSONObject r = new JSONObject();
            r.put("runId", "r" + i);
            r.put("modelName", i % 2 == 0 ? "用户拉链物化" : "OrderScd");
            runs.add(r);
        }
        List<JSONObject> all = Scd2MaterialRegistry.filterRuns(runs, null, null);
        assertEquals(6, all.size());
        assertEquals("r5", all.get(0).getString("runId"));
        List<JSONObject> filtered = Scd2MaterialRegistry.filterRuns(runs, "用户拉链物化", null);
        assertEquals(3, filtered.size());
        assertEquals("r4", filtered.get(0).getString("runId"));
        // 大小写不敏感 + limit 上限
        List<JSONObject> ci = Scd2MaterialRegistry.filterRuns(runs, "orderscd", 2);
        assertEquals(2, ci.size());
        assertEquals("r5", ci.get(0).getString("runId"));
        assertEquals("r3", ci.get(1).getString("runId"));
        assertTrue(Scd2MaterialRegistry.filterRuns(null, null, null).isEmpty());
        assertEquals(6, Scd2MaterialRegistry.countRuns(runs));
        assertEquals(0, Scd2MaterialRegistry.countRuns(null));
    }

    @Test
    public void testConfigToPlanChain() {
        // 组合链路：SQL 模型 config 块 → 解析 → 剥离 → 物化判定 → 缺省转选项 → 拉链引擎计划
        String modelSql = "{{ config(materialized='scd2', unique_key='ID', target_table='dwd_ods_user_scd', "
                + "scd2_strategy='sync') }} SELECT * FROM {{ ref('ODS_USER') }}";
        Map<String, String> cfg = Scd2MaterialRegistry.parseConfig(modelSql);
        String pureSql = Scd2MaterialRegistry.stripConfig(modelSql);
        assertEquals("SELECT * FROM {{ ref('ODS_USER') }}", pureSql);
        assertEquals("SCD2", Scd2MaterialRegistry.resolveMaterialization(modelSql, null));
        // SQL 建模编译器（Wave203）可编译剥离 config 后的纯 SQL
        Map<String, String> registry = new LinkedHashMap<>();
        registry.put("ODS_USER", "ODS_USER");
        assertEquals("SELECT * FROM ODS_USER", SqlModelCompiler.compile(pureSql, registry, null));
        // config 缺省 → 选项 → 计划
        Map<String, String> opt = option("modelName", "用户拉链物化", "layerCode", "DWD",
                "sourceTable", "ODS_USER",
                "sourceConnectorId", "c1", "targetConnectorId", "c1",
                "targetTable", cfg.get("target_table"),
                "keyColumns", cfg.get("unique_key"),
                "strategy", cfg.get("scd2_strategy"));
        JSONObject plan = Scd2MaterialRegistry.buildPlan(opt);
        assertEquals("Scd2SyncService.sync", plan.getString("engine"));
        assertEquals("sync", plan.getString("strategy"));
        assertEquals("ID", plan.getJSONObject("scd2Params").getString("keyColumns"));
        assertFalse(plan.getBooleanValue("rebuild"));
    }
}
