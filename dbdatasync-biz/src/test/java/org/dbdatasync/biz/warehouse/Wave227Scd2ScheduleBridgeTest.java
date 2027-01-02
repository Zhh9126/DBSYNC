package org.dbdatasync.biz.warehouse;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Wave227 单测：SCD2 物化与 SQL 建模调度整合纯函数（Scd2ScheduleBridgeRegistry——
 * 策略归一 / 主键解析 / 登记校验 / 中间表命名与 DDL / auto 策略落地 / 拉链引擎入参 /
 * 播报行 / 执行计划整合 / 端到端链路）。
 */
public class Wave227Scd2ScheduleBridgeTest {

    private static final String SCD2_SQL = "{{ config(materialized='scd2', unique_key='ID', scd2_strategy='auto') }} "
            + "SELECT * FROM {{ ref('dwd_ods_user_copy') }}";

    private static JSONObject model(String name, String layer, String table, String sql) {
        JSONObject m = new JSONObject();
        m.put("modelName", name);
        m.put("layerCode", layer);
        m.put("targetTable", table);
        m.put("connectorId", "1570390719229726720");
        m.put("modelSql", sql);
        return m;
    }

    private static String errorOf(Runnable body) {
        try {
            body.run();
            fail("应拒绝");
            return "";
        } catch (IllegalArgumentException e) {
            return e.getMessage();
        }
    }

    private static JSONObject itemOf(List<JSONObject> plan, String name) {
        for (JSONObject p : plan) {
            if (name.equals(p.getString("modelName"))) {
                return p;
            }
        }
        return null;
    }

    @Test
    public void test01_resolveStrategy_defaultAndExplicit() {
        assertEquals("auto", Scd2ScheduleBridgeRegistry.resolveStrategy(null, null));
        assertEquals("auto", Scd2ScheduleBridgeRegistry.resolveStrategy("SELECT 1", "  "));
        assertEquals("fresh", Scd2ScheduleBridgeRegistry.resolveStrategy(null, "fresh"));
        assertEquals("rebuild", Scd2ScheduleBridgeRegistry.resolveStrategy(null, " REBUILD "));
        assertEquals("sync", Scd2ScheduleBridgeRegistry.resolveStrategy(null, "Sync"));
        assertEquals("auto", Scd2ScheduleBridgeRegistry.resolveStrategy(null, "auto"));
    }

    @Test
    public void test02_resolveStrategy_configFallbackAndOverride() {
        String sql = "{{ config(materialized='scd2', scd2_strategy='sync') }} SELECT * FROM ODS_USER";
        assertEquals("sync", Scd2ScheduleBridgeRegistry.resolveStrategy(sql, null));
        assertEquals("sync", Scd2ScheduleBridgeRegistry.resolveStrategy(sql, ""));
        assertEquals("fresh", Scd2ScheduleBridgeRegistry.resolveStrategy(sql, "fresh"));
        assertEquals("auto", Scd2ScheduleBridgeRegistry.resolveStrategy(
                "{{ config(materialized='scd2') }} SELECT * FROM ODS_USER", null));
    }

    @Test
    public void test03_resolveStrategy_rejectsUnknown() {
        String msg = errorOf(() -> Scd2ScheduleBridgeRegistry.resolveStrategy(null, "merge"));
        assertEquals("不支持的 SCD2 物化策略: merge（合法值 auto / fresh / rebuild / sync）", msg);
        String cfgMsg = errorOf(() -> Scd2ScheduleBridgeRegistry.resolveStrategy(
                "{{ config(materialized='scd2', scd2_strategy='merge') }} SELECT 1", null));
        assertTrue(cfgMsg.contains("不支持的 SCD2 物化策略: merge"));
    }

    @Test
    public void test04_resolveKeyColumns_explicitConfigDedup() {
        assertEquals(Arrays.asList("ID", "NAME"),
                Scd2ScheduleBridgeRegistry.resolveKeyColumns(null, "ID, NAME"));
        assertEquals(Collections.singletonList("ID"),
                Scd2ScheduleBridgeRegistry.resolveKeyColumns(
                        "{{ config(materialized='scd2', unique_key='ID') }} SELECT 1", null));
        assertEquals(Collections.singletonList("ID"),
                Scd2ScheduleBridgeRegistry.resolveKeyColumns(
                        "{{ config(materialized='scd2', unique_key='ID') }} SELECT 1", "ID"));
        assertEquals(Arrays.asList("id", "Name"),
                Scd2ScheduleBridgeRegistry.resolveKeyColumns(null, "id,ID,Name"));
        assertTrue(Scd2ScheduleBridgeRegistry.resolveKeyColumns(null, "  ").isEmpty());
        assertTrue(Scd2ScheduleBridgeRegistry.resolveKeyColumns("SELECT * FROM ODS_USER", null).isEmpty());
    }

    @Test
    public void test05_validateScd2Model_layerMustBeDwd() {
        String msg = Scd2ScheduleBridgeRegistry.validateScd2Model("DWS", "dwd_ods_user_scd",
                Collections.singletonList("ID"));
        assertEquals("SCD2 物化限 DWD 层模型（当前层: DWS）", msg);
        String nullMsg = Scd2ScheduleBridgeRegistry.validateScd2Model(null, "dwd_ods_user_scd",
                Collections.singletonList("ID"));
        assertTrue(nullMsg.contains("当前层: 空"));
        assertEquals("", Scd2ScheduleBridgeRegistry.validateScd2Model("DWD", "dwd_ods_user_scd",
                Collections.singletonList("ID")));
        assertEquals("", Scd2ScheduleBridgeRegistry.validateScd2Model("dwd", "dwd_ods_user_scd",
                Collections.singletonList("ID")));
    }

    @Test
    public void test06_validateScd2Model_tableAndKeys() {
        assertEquals("目标表名不能为空",
                Scd2ScheduleBridgeRegistry.validateScd2Model("DWD", "  ", Collections.singletonList("ID")));
        assertEquals("目标表名「dws_x」须以 dwd_ 前缀开头（DWD 层命名规范）",
                Scd2ScheduleBridgeRegistry.validateScd2Model("DWD", "dws_x", Collections.singletonList("ID")));
        assertEquals("SCD2 物化需要业务主键列（keyColumns 或 config unique_key——逗号分隔）",
                Scd2ScheduleBridgeRegistry.validateScd2Model("DWD", "dwd_x", null));
        assertEquals("SCD2 物化需要业务主键列（keyColumns 或 config unique_key——逗号分隔）",
                Scd2ScheduleBridgeRegistry.validateScd2Model("DWD", "dwd_x", new ArrayList<String>()));
        assertEquals("业务主键列名非法: 1bad",
                Scd2ScheduleBridgeRegistry.validateScd2Model("DWD", "dwd_x", Collections.singletonList("1bad")));
        assertEquals("业务主键列名非法: a b",
                Scd2ScheduleBridgeRegistry.validateScd2Model("DWD", "dwd_x", Collections.singletonList("a b")));
        assertEquals("",
                Scd2ScheduleBridgeRegistry.validateScd2Model("DWD", "dwd_x", Arrays.asList("ID", "NAME")));
    }

    @Test
    public void test07_stageTableOf_namingAndTruncate() {
        assertEquals("dwd_ods_user_scd__stg", Scd2ScheduleBridgeRegistry.stageTableOf("dwd_ods_user_scd"));
        assertEquals("dwd_ods_user_scd__stg", Scd2ScheduleBridgeRegistry.stageTableOf("  dwd_ods_user_scd  "));
        StringBuilder sb = new StringBuilder("dwd_");
        for (int i = 0; i < 124; i++) {
            sb.append('a');
        }
        String longTarget = sb.toString();
        assertEquals(128, longTarget.length());
        String staging = Scd2ScheduleBridgeRegistry.stageTableOf(longTarget);
        assertEquals(128, staging.length());
        assertTrue(staging.endsWith(Scd2ScheduleBridgeRegistry.STAGING_SUFFIX));
        assertEquals("目标表名非法: bad name",
                errorOf(() -> Scd2ScheduleBridgeRegistry.stageTableOf("bad name")));
        assertEquals("目标表名非法: null",
                errorOf(() -> Scd2ScheduleBridgeRegistry.stageTableOf(null)));
    }

    @Test
    public void test08_buildStagingStatements_oracle() {
        List<String> stmts = Scd2ScheduleBridgeRegistry.buildStagingStatements(
                "ORACLE", "dwd_x__stg", "  SELECT 1 FROM DUAL  ");
        assertEquals(2, stmts.size());
        assertEquals("DROP TABLE \"dwd_x__stg\"", stmts.get(0));
        assertEquals("CREATE TABLE \"dwd_x__stg\" AS SELECT 1 FROM DUAL", stmts.get(1));
        assertEquals("\"dwd_x__stg\"", Scd2ScheduleBridgeRegistry.quoteScd2Ident("ORACLE", "dwd_x__stg"));
    }

    @Test
    public void test09_buildStagingStatements_mysqlAndDrop() {
        List<String> stmts = Scd2ScheduleBridgeRegistry.buildStagingStatements(
                "mysql", "dwd_x__stg", "SELECT 1");
        assertEquals("DROP TABLE `dwd_x__stg`", stmts.get(0));
        assertEquals("CREATE TABLE `dwd_x__stg` AS SELECT 1", stmts.get(1));
        assertEquals("DROP TABLE `dwd_x__stg`",
                Scd2ScheduleBridgeRegistry.buildDropStagingStatement("MYSQL", "dwd_x__stg"));
        assertEquals("DROP TABLE \"dwd_x__stg\"",
                Scd2ScheduleBridgeRegistry.buildDropStagingStatement(null, "dwd_x__stg"));
    }

    @Test
    public void test10_effectiveStrategy_autoAndExplicit() {
        assertEquals("fresh", Scd2ScheduleBridgeRegistry.effectiveStrategy("auto", false));
        assertEquals("sync", Scd2ScheduleBridgeRegistry.effectiveStrategy("auto", true));
        assertEquals("fresh", Scd2ScheduleBridgeRegistry.effectiveStrategy(null, false));
        assertEquals("sync", Scd2ScheduleBridgeRegistry.effectiveStrategy("  ", true));
        assertEquals("fresh", Scd2ScheduleBridgeRegistry.effectiveStrategy(" FRESH ", true));
        assertEquals("rebuild", Scd2ScheduleBridgeRegistry.effectiveStrategy("rebuild", true));
        assertEquals("sync", Scd2ScheduleBridgeRegistry.effectiveStrategy("sync", false));
        String msg = errorOf(() -> Scd2ScheduleBridgeRegistry.effectiveStrategy("merge", true));
        assertTrue(msg.contains("不支持的 SCD2 物化策略: merge"));
    }

    @Test
    public void test11_buildEngineParams_freshNoRebuild() {
        Map<String, String> p = Scd2ScheduleBridgeRegistry.buildEngineParams(
                " 1570390719229726720 ", "dwd_x__stg", "dwd_x", "fresh", Arrays.asList("ID", "NAME"));
        assertEquals("1570390719229726720", p.get("sourceConnectorId"));
        assertEquals("1570390719229726720", p.get("targetConnectorId"));
        assertEquals("dwd_x__stg", p.get("sourceTable"));
        assertEquals("dwd_x", p.get("targetTable"));
        assertEquals("ID,NAME", p.get("keyColumns"));
        assertEquals(5, p.size());
        assertFalse(p.containsKey("rebuild"));
        Map<String, String> noKeys = Scd2ScheduleBridgeRegistry.buildEngineParams(
                "c1", "s1", "t1", "sync", new ArrayList<String>());
        assertFalse(noKeys.containsKey("keyColumns"));
        assertFalse(noKeys.containsKey("rebuild"));
    }

    @Test
    public void test12_buildEngineParams_rebuildFlag() {
        Map<String, String> p = Scd2ScheduleBridgeRegistry.buildEngineParams(
                "c1", "s1", "t1", "rebuild", Collections.singletonList("ID"));
        assertEquals("1", p.get("rebuild"));
        assertEquals("ID", p.get("keyColumns"));
        assertEquals(6, p.size());
        Map<String, String> sync = Scd2ScheduleBridgeRegistry.buildEngineParams(
                "c1", "s1", "t1", "sync", Collections.singletonList("ID"));
        assertFalse(sync.containsKey("rebuild"));
    }

    @Test
    public void test13_summarize_freshAndRebuild() {
        JSONObject fresh = new JSONObject();
        fresh.put("insertRows", Integer.valueOf(20));
        assertEquals("SCD2 物化 fresh · 开链 20 行",
                Scd2ScheduleBridgeRegistry.summarize("fresh", "fresh", fresh));
        assertEquals("SCD2 物化 rebuild · 封全重开 20 行",
                Scd2ScheduleBridgeRegistry.summarize("rebuild", "rebuild", fresh));
        assertEquals("SCD2 物化 auto→fresh · 开链 20 行",
                Scd2ScheduleBridgeRegistry.summarize("auto", "fresh", fresh));
    }

    @Test
    public void test14_summarize_syncAndAuto() {
        JSONObject sync = new JSONObject();
        sync.put("newCount", Integer.valueOf(1));
        sync.put("changedCount", Integer.valueOf(1));
        sync.put("closedCount", Integer.valueOf(1));
        sync.put("openedCount", Integer.valueOf(2));
        assertEquals("SCD2 物化 auto→sync · 新增 1 · 变更 1 · 关闭 1 · 新开 2",
                Scd2ScheduleBridgeRegistry.summarize("auto", "sync", sync));
        assertEquals("SCD2 物化 sync · 新增 1 · 变更 1 · 关闭 1 · 新开 2",
                Scd2ScheduleBridgeRegistry.summarize("sync", "sync", sync));
        JSONObject empty = new JSONObject();
        assertEquals("SCD2 物化 sync · 新增 0 · 变更 0 · 关闭 0 · 新开 0",
                Scd2ScheduleBridgeRegistry.summarize(null, "sync", empty));
    }

    @Test
    public void test15_executionPlan_scd2FromConfig() {
        List<JSONObject> models = new ArrayList<>();
        models.add(model("dwd_ods_user_scd", "DWD", "dwd_ods_user_scd", SCD2_SQL));
        models.add(model("dwd_ods_user_copy", "DWD", "dwd_ods_user_copy", "SELECT * FROM ODS_USER"));
        List<JSONObject> plan = SqlModelScheduleRegistry.buildExecutionPlan(models, null);
        assertEquals(2, plan.size());
        assertEquals("dwd_ods_user_copy", plan.get(0).getString("modelName"));
        assertEquals("FULL", plan.get(0).getString("materialization"));
        JSONObject scd = itemOf(plan, "dwd_ods_user_scd");
        assertNotNull(scd);
        assertEquals(Integer.valueOf(2), scd.getInteger("order"));
        assertEquals("DWD", scd.getString("layerCode"));
        assertEquals("dwd_ods_user_scd", scd.getString("targetTable"));
        assertEquals("SCD2", scd.getString("materialization"));
        assertEquals(Collections.singletonList("ID"), scd.getJSONArray("keyColumns").toJavaList(String.class));
        assertEquals("auto", scd.getString("scd2Strategy"));
        assertEquals(Collections.singletonList("dwd_ods_user_copy"),
                scd.getJSONArray("refs").toJavaList(String.class));
    }

    @Test
    public void test16_executionPlan_explicitMaterializationWins() {
        JSONObject m = model("dwd_ods_user_scd", "DWD", "dwd_ods_user_scd",
                "{{ config(unique_key='ID') }} SELECT * FROM ODS_USER");
        m.put("materialization", "SCD2");
        JSONArray keys = new JSONArray();
        keys.add("ID");
        m.put("keyColumns", keys);
        m.put("scd2Strategy", "fresh");
        List<JSONObject> plan = SqlModelScheduleRegistry.buildExecutionPlan(
                Collections.singletonList(m), null);
        assertEquals(1, plan.size());
        JSONObject p = plan.get(0);
        assertEquals("SCD2", p.getString("materialization"));
        assertEquals(Collections.singletonList("ID"), p.getJSONArray("keyColumns").toJavaList(String.class));
        assertEquals("fresh", p.getString("scd2Strategy"));
    }

    @Test
    public void test17_executionPlan_nonScd2Unaffected() {
        JSONObject full = model("dwd_ods_user_copy", "DWD", "dwd_ods_user_copy", "SELECT * FROM ODS_USER");
        full.put("materialization", "FULL");
        JSONObject inc = model("dwd_ods_user_inc", "DWD", "dwd_ods_user_inc",
                "SELECT * FROM ODS_USER WHERE {{ incremental_where() }}");
        List<JSONObject> plan = SqlModelScheduleRegistry.buildExecutionPlan(
                Arrays.asList(full, inc), null);
        assertEquals(2, plan.size());
        JSONObject pFull = itemOf(plan, "dwd_ods_user_copy");
        JSONObject pInc = itemOf(plan, "dwd_ods_user_inc");
        assertEquals("FULL", pFull.getString("materialization"));
        assertEquals("INCREMENTAL", pInc.getString("materialization"));
        assertFalse(pFull.containsKey("keyColumns"));
        assertFalse(pFull.containsKey("scd2Strategy"));
        assertFalse(pInc.containsKey("keyColumns"));
    }

    @Test
    public void test18_endToEnd_compileToEngineParams() {
        String sql = "{{ config(materialized='scd2', unique_key='ID', scd2_strategy='auto') }} "
                + "SELECT * FROM {{ ref('dwd_ods_user_copy') }}";
        String mat = Scd2MaterialRegistry.resolveMaterialization(sql, null);
        assertEquals("SCD2", mat);
        String stripped = Scd2MaterialRegistry.stripConfig(sql);
        String compiled = SqlModelCompiler.compile(stripped,
                Collections.singletonMap("dwd_ods_user_copy", "dwd_ods_user_copy"), null);
        assertTrue(compiled.contains("dwd_ods_user_copy"));
        assertFalse(compiled.contains("config("));
        List<String> keys = Scd2ScheduleBridgeRegistry.resolveKeyColumns(sql, null);
        assertEquals(Collections.singletonList("ID"), keys);
        assertEquals("", Scd2ScheduleBridgeRegistry.validateScd2Model("DWD", "dwd_ods_user_scd", keys));
        String staging = Scd2ScheduleBridgeRegistry.stageTableOf("dwd_ods_user_scd");
        assertEquals("dwd_ods_user_scd__stg", staging);
        List<String> stmts = Scd2ScheduleBridgeRegistry.buildStagingStatements("ORACLE", staging, compiled);
        assertTrue(stmts.get(1).startsWith("CREATE TABLE \"dwd_ods_user_scd__stg\" AS "));
        String strategy = Scd2ScheduleBridgeRegistry.resolveStrategy(sql, null);
        String fresh = Scd2ScheduleBridgeRegistry.effectiveStrategy(strategy, false);
        String sync = Scd2ScheduleBridgeRegistry.effectiveStrategy(strategy, true);
        assertEquals("fresh", fresh);
        assertEquals("sync", sync);
        Map<String, String> params = Scd2ScheduleBridgeRegistry.buildEngineParams(
                "1570390719229726720", staging, "dwd_ods_user_scd", fresh, keys);
        assertEquals("dwd_ods_user_scd__stg", params.get("sourceTable"));
        assertEquals("dwd_ods_user_scd", params.get("targetTable"));
        assertEquals("ID", params.get("keyColumns"));
        assertFalse(params.containsKey("rebuild"));
        JSONObject freshResult = new JSONObject();
        freshResult.put("insertRows", Integer.valueOf(20));
        assertEquals("SCD2 物化 auto→fresh · 开链 20 行",
                Scd2ScheduleBridgeRegistry.summarize(strategy, fresh, freshResult));
        JSONObject syncResult = new JSONObject();
        syncResult.put("newCount", Integer.valueOf(0));
        syncResult.put("changedCount", Integer.valueOf(0));
        syncResult.put("closedCount", Integer.valueOf(0));
        syncResult.put("openedCount", Integer.valueOf(0));
        assertEquals("SCD2 物化 auto→sync · 新增 0 · 变更 0 · 关闭 0 · 新开 0",
                Scd2ScheduleBridgeRegistry.summarize(strategy, sync, syncResult));
    }

    @Test
    public void test19_negative_registerValidationChain() {
        String noKeySql = "{{ config(materialized='scd2') }} SELECT * FROM ODS_USER";
        List<String> keys = Scd2ScheduleBridgeRegistry.resolveKeyColumns(noKeySql, null);
        assertTrue(keys.isEmpty());
        String msg = Scd2ScheduleBridgeRegistry.validateScd2Model("DWD", "dwd_ods_user_scd", keys);
        assertTrue(msg.contains("业务主键"));
        String badMat = errorOf(() -> Scd2MaterialRegistry.resolveMaterialization(
                "{{ config(materialized='xyz') }} SELECT 1", null));
        assertEquals("不支持的物化策略: xyz（合法值 FULL / INCREMENTAL / SCD2）", badMat);
        String badStrategy = errorOf(() -> Scd2ScheduleBridgeRegistry.resolveStrategy(
                "{{ config(materialized='scd2', scd2_strategy='upsert') }} SELECT 1", null));
        assertTrue(badStrategy.contains("upsert"));
        String badLayer = Scd2ScheduleBridgeRegistry.validateScd2Model("ADS", "dwd_x",
                Collections.singletonList("ID"));
        assertTrue(badLayer.startsWith("SCD2 物化限 DWD 层模型"));
    }
}
