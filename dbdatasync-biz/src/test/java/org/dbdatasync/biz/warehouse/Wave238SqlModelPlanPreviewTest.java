package org.dbdatasync.biz.warehouse;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Wave238 单测：SQL 建模执行计划预览纯函数（SqlModelPlanRegistry——探查开关归一 / DAG 深度与文本行 /
 * 编译与物化语句预览 / SCD2 策略预测 / 编译失败隔离 / 播报行）。
 */
public class Wave238SqlModelPlanPreviewTest {

    private static final String CID = "C1";

    private static JSONObject model(String name, String layer, String table, String sql) {
        return modelMat(name, layer, table, sql, null);
    }

    private static JSONObject modelMat(String name, String layer, String table, String sql, String mat) {
        JSONObject m = new JSONObject();
        m.put("modelName", name);
        m.put("layerCode", layer);
        m.put("targetTable", table);
        m.put("connectorId", CID);
        m.put("modelSql", sql);
        m.put("incrementalWhere", "");
        m.put("materialization", mat == null ? Scd2MaterialRegistry.resolveMaterialization(sql, null) : mat);
        m.put("keyColumns", new JSONArray());
        return m;
    }

    private static JSONObject modelWithWhere(String name, String layer, String table, String sql,
                                             String incrementalWhere, String mat) {
        JSONObject m = modelMat(name, layer, table, sql, mat);
        m.put("incrementalWhere", incrementalWhere);
        return m;
    }

    private static Map<String, String> typesOracle() {
        Map<String, String> t = new LinkedHashMap<String, String>();
        t.put(CID, "Oracle");
        return t;
    }

    private static Map<String, String> typesMysql() {
        Map<String, String> t = new LinkedHashMap<String, String>();
        t.put(CID, "MySQL");
        return t;
    }

    private static Map<String, Boolean> exists(Object... kv) {
        Map<String, Boolean> m = new LinkedHashMap<String, Boolean>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            m.put(String.valueOf(kv[i]), Boolean.valueOf(String.valueOf(kv[i + 1])));
        }
        return m;
    }

    private static List<JSONObject> fullPair() {
        return new ArrayList<JSONObject>(Arrays.asList(
                model("dwd_ods_user_copy", "DWD", "dwd_ods_user_copy", "SELECT * FROM ODS_USER"),
                model("dws_ods_user_cnt", "DWS", "dws_ods_user_cnt",
                        "SELECT COUNT(*) AS CNT FROM {{ ref('dwd_ods_user_copy') }}")));
    }

    private static JSONObject itemOf(JSONObject preview, String name) {
        JSONArray arr = preview.getJSONArray("models");
        for (int i = 0; arr != null && i < arr.size(); i++) {
            JSONObject it = arr.getJSONObject(i);
            if (name.equals(it.getString("modelName"))) {
                return it;
            }
        }
        return null;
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

    @Test
    public void test01_normalizeProbe() {
        assertTrue(SqlModelPlanRegistry.DEFAULT_PROBE);
        assertTrue(SqlModelPlanRegistry.normalizeProbe(null));
        assertTrue(SqlModelPlanRegistry.normalizeProbe("  "));
        assertTrue(SqlModelPlanRegistry.normalizeProbe("true"));
        assertTrue(SqlModelPlanRegistry.normalizeProbe("1"));
        assertTrue(SqlModelPlanRegistry.normalizeProbe(" ON "));
        assertTrue(SqlModelPlanRegistry.normalizeProbe("Yes"));
        assertFalse(SqlModelPlanRegistry.normalizeProbe("false"));
        assertFalse(SqlModelPlanRegistry.normalizeProbe("0"));
        assertFalse(SqlModelPlanRegistry.normalizeProbe("off"));
        assertFalse(SqlModelPlanRegistry.normalizeProbe("NO"));
        String msg = errorOf(() -> SqlModelPlanRegistry.normalizeProbe("abc"));
        assertEquals("probe 仅支持 true / false: abc", msg);
    }

    @Test
    public void test02_probeKey() {
        assertEquals("C1|dwd_x", SqlModelPlanRegistry.probeKey("C1", "DWD_X"));
        assertEquals("C1|dwd_x", SqlModelPlanRegistry.probeKey("  C1 ", "  Dwd_X "));
        assertEquals("1570390719229726720|dwd_ods_user_copy",
                SqlModelPlanRegistry.probeKey("1570390719229726720", "dwd_ods_user_copy"));
        assertEquals("", SqlModelPlanRegistry.probeKey("", "DWD_X"));
        assertEquals("", SqlModelPlanRegistry.probeKey(null, "DWD_X"));
    }

    @Test
    public void test03_emptyPlan() {
        JSONObject preview = SqlModelPlanRegistry.buildPreview(new ArrayList<JSONObject>(),
                new ArrayList<JSONObject>(), null, null, true, null);
        assertEquals(0, preview.getIntValue("total"));
        assertEquals(0, preview.getJSONArray("models").size());
        assertEquals(0, preview.getJSONArray("dagLines").size());
        assertTrue(preview.getBooleanValue("probe"));
        assertEquals("执行计划：尚无登记模型（请先登记模型）", preview.getString("summaryLine"));
    }

    @Test
    public void test04_fullTwoModelsTopological() {
        List<JSONObject> models = fullPair();
        List<JSONObject> plan = SqlModelScheduleRegistry.buildExecutionPlan(models, null);
        JSONObject preview = SqlModelPlanRegistry.buildPreview(plan, models, typesOracle(), null, true, null);
        assertEquals(2, preview.getIntValue("total"));
        assertEquals(2, preview.getIntValue("fullCount"));
        assertEquals(0, preview.getIntValue("incrementalCount"));
        assertEquals(0, preview.getIntValue("scd2Count"));
        assertEquals(2, preview.getIntValue("compiledCount"));
        assertEquals(0, preview.getIntValue("failedCount"));
        assertEquals(2, preview.getIntValue("maxDepth"));
        JSONObject first = itemOf(preview, "dwd_ods_user_copy");
        assertNotNull(first);
        assertEquals(1, first.getIntValue("order"));
        assertEquals(1, first.getIntValue("depth"));
        assertEquals("DWD", first.getString("layerCode"));
        assertTrue(first.getBooleanValue("compiled"));
        assertEquals("SELECT * FROM ODS_USER", first.getString("compiledSql"));
        JSONArray sts = first.getJSONArray("previewStatements");
        assertEquals(2, sts.size());
        assertEquals("DROP TABLE dwd_ods_user_copy", sts.getString(0));
        assertEquals("CREATE TABLE dwd_ods_user_copy AS SELECT * FROM ODS_USER", sts.getString(1));
        assertEquals(2, first.getIntValue("statementCount"));
        assertEquals("CREATE TABLE dwd_ods_user_copy AS SELECT * FROM ODS_USER", first.getString("executedSql"));
        JSONObject second = itemOf(preview, "dws_ods_user_cnt");
        assertNotNull(second);
        assertEquals(2, second.getIntValue("order"));
        assertEquals(2, second.getIntValue("depth"));
        assertEquals("dwd_ods_user_copy", second.getJSONArray("dependsOn").getString(0));
        assertEquals("SELECT COUNT(*) AS CNT FROM dwd_ods_user_copy", second.getString("compiledSql"));
        assertEquals("CREATE TABLE dws_ods_user_cnt AS SELECT COUNT(*) AS CNT FROM dwd_ods_user_copy",
                second.getString("executedSql"));
        JSONArray dags = preview.getJSONArray("dagLines");
        assertEquals(2, dags.size());
        assertEquals("L1 · dwd_ods_user_copy ← 源表", dags.getString(0));
        assertEquals("L2 · dws_ods_user_cnt ← dwd_ods_user_copy", dags.getString(1));
        assertEquals("执行计划 2 模型 · FULL 2 · INCREMENTAL 0 · SCD2 0 · 编译 2/2 · 最大层级 2",
                preview.getString("summaryLine"));
        assertTrue(first.getString("line").contains("#1 dwd_ods_user_copy [DWD · FULL] → dwd_ods_user_copy · 语句 2 条"));
    }

    @Test
    public void test05_mysqlQuotedIdent() {
        List<JSONObject> models = new ArrayList<JSONObject>(Collections.singletonList(
                model("dwd_mysql_t", "DWD", "dwd_mysql_t", "SELECT * FROM SRC_T")));
        List<JSONObject> plan = SqlModelScheduleRegistry.buildExecutionPlan(models, null);
        JSONObject preview = SqlModelPlanRegistry.buildPreview(plan, models, typesMysql(), null, true, null);
        JSONObject item = itemOf(preview, "dwd_mysql_t");
        JSONArray sts = item.getJSONArray("previewStatements");
        assertEquals("DROP TABLE `dwd_mysql_t`", sts.getString(0));
        assertEquals("CREATE TABLE `dwd_mysql_t` AS SELECT * FROM SRC_T", sts.getString(1));
    }

    @Test
    public void test06_incrementalModel() {
        JSONObject m = modelWithWhere("dwd_inc", "DWD", "dwd_inc",
                "SELECT ID, NAME FROM ODS_USER WHERE {{ incremental_where() }}", "ID > 0", null);
        assertEquals("INCREMENTAL", m.getString("materialization"));
        List<JSONObject> models = new ArrayList<JSONObject>(Collections.singletonList(m));
        List<JSONObject> plan = SqlModelScheduleRegistry.buildExecutionPlan(models, null);
        JSONObject preview = SqlModelPlanRegistry.buildPreview(plan, models, typesOracle(), null, true, null);
        assertEquals(0, preview.getIntValue("fullCount"));
        assertEquals(1, preview.getIntValue("incrementalCount"));
        JSONObject item = itemOf(preview, "dwd_inc");
        assertTrue(item.getBooleanValue("compiled"));
        assertEquals("SELECT ID, NAME FROM ODS_USER WHERE ID > 0", item.getString("compiledSql"));
        JSONArray sts = item.getJSONArray("previewStatements");
        assertEquals(1, sts.size());
        assertEquals("INSERT INTO dwd_inc SELECT ID, NAME FROM ODS_USER WHERE ID > 0", sts.getString(0));
        assertEquals(1, item.getIntValue("statementCount"));
        assertEquals("INSERT INTO dwd_inc SELECT ID, NAME FROM ODS_USER WHERE ID > 0", item.getString("executedSql"));
    }

    @Test
    public void test07_compiledIncrementalWhereDefaultTrue() {
        JSONObject m = modelMat("dwd_full_inc", "DWD", "dwd_full_inc",
                "SELECT * FROM T WHERE {{ incremental_where() }}", "FULL");
        List<JSONObject> models = new ArrayList<JSONObject>(Collections.singletonList(m));
        List<JSONObject> plan = SqlModelScheduleRegistry.buildExecutionPlan(models, null);
        JSONObject preview = SqlModelPlanRegistry.buildPreview(plan, models, typesOracle(), null, true, null);
        assertEquals(1, preview.getIntValue("fullCount"));
        JSONObject item = itemOf(preview, "dwd_full_inc");
        assertEquals("SELECT * FROM T WHERE 1 = 1", item.getString("compiledSql"));
    }

    private static List<JSONObject> scd2Models(String scd2Sql, String strategy) {
        JSONObject scd2 = model("dwd_scd2_tgt", "DWD", "dwd_scd2_tgt", scd2Sql);
        if (strategy != null) {
            scd2.put("scd2Strategy", strategy);
        }
        return new ArrayList<JSONObject>(Arrays.asList(
                model("dwd_ods_user_copy", "DWD", "dwd_ods_user_copy", "SELECT * FROM ODS_USER"),
                scd2));
    }

    private static final String SCD2_AUTO_SQL =
            "{{ config(materialized='scd2', unique_key='ID', scd2_strategy='auto') }} "
                    + "SELECT * FROM {{ ref('dwd_ods_user_copy') }}";

    @Test
    public void test08_scd2AutoProbeFresh() {
        List<JSONObject> models = scd2Models(SCD2_AUTO_SQL, null);
        List<JSONObject> plan = SqlModelScheduleRegistry.buildExecutionPlan(models, null);
        JSONObject preview = SqlModelPlanRegistry.buildPreview(plan, models, typesOracle(),
                exists("C1|dwd_scd2_tgt", "false"), true, null);
        assertEquals(1, preview.getIntValue("scd2Count"));
        assertEquals(1, preview.getIntValue("fullCount"));
        assertEquals(1, preview.getIntValue("scd2FreshCount"));
        assertEquals(0, preview.getIntValue("scd2SyncCount"));
        assertEquals(0, preview.getIntValue("scd2UnknownCount"));
        JSONObject item = itemOf(preview, "dwd_scd2_tgt");
        assertNotNull(item);
        assertEquals("SCD2", item.getString("materialization"));
        assertEquals("auto", item.getString("declaredStrategy"));
        assertEquals("fresh", item.getString("effectiveStrategy"));
        assertEquals("dwd_scd2_tgt__stg", item.getString("stagingTable"));
        assertEquals("ID", item.getJSONArray("keyColumns").getString(0));
        assertTrue(item.getString("strategyNote").isEmpty());
        JSONArray sts = item.getJSONArray("previewStatements");
        assertEquals(2, sts.size());
        assertEquals("DROP TABLE \"dwd_scd2_tgt__stg\"", sts.getString(0));
        assertEquals("CREATE TABLE \"dwd_scd2_tgt__stg\" AS SELECT * FROM dwd_ods_user_copy", sts.getString(1));
        assertEquals("CREATE TABLE \"dwd_scd2_tgt__stg\" AS SELECT * FROM dwd_ods_user_copy",
                item.getString("executedSql"));
        JSONObject ep = item.getJSONObject("engineParams");
        assertEquals("C1", ep.getString("sourceConnectorId"));
        assertEquals("dwd_scd2_tgt__stg", ep.getString("sourceTable"));
        assertEquals("C1", ep.getString("targetConnectorId"));
        assertEquals("dwd_scd2_tgt", ep.getString("targetTable"));
        assertEquals("ID", ep.getString("keyColumns"));
        assertFalse(ep.containsKey("rebuild"));
        assertEquals("L2 · dwd_scd2_tgt ← dwd_ods_user_copy", preview.getJSONArray("dagLines").getString(1));
        assertTrue(item.getString("line").contains("[DWD · SCD2 auto→fresh]"));
        String sum = preview.getString("summaryLine");
        assertTrue(sum.contains("SCD2 1"));
        assertTrue(sum.contains("SCD2 预测 fresh 1 · sync 0 · rebuild 0"));
        assertFalse(sum.contains("未定"));
    }

    @Test
    public void test09_scd2AutoProbeSync() {
        List<JSONObject> models = scd2Models(SCD2_AUTO_SQL, null);
        List<JSONObject> plan = SqlModelScheduleRegistry.buildExecutionPlan(models, null);
        JSONObject preview = SqlModelPlanRegistry.buildPreview(plan, models, typesOracle(),
                exists("C1|dwd_scd2_tgt", "true"), true, null);
        JSONObject item = itemOf(preview, "dwd_scd2_tgt");
        assertEquals("auto", item.getString("declaredStrategy"));
        assertEquals("sync", item.getString("effectiveStrategy"));
        assertEquals(1, preview.getIntValue("scd2SyncCount"));
        JSONObject ep = item.getJSONObject("engineParams");
        assertFalse(ep.containsKey("rebuild"));
        assertTrue(item.getString("line").contains("[DWD · SCD2 auto→sync]"));
        String sum = preview.getString("summaryLine");
        assertTrue(sum.contains("SCD2 预测 fresh 0 · sync 1 · rebuild 0"));
    }

    @Test
    public void test10_scd2ExplicitRebuild() {
        String sql = "{{ config(materialized='scd2', unique_key='ID', scd2_strategy='rebuild') }} "
                + "SELECT * FROM {{ ref('dwd_ods_user_copy') }}";
        List<JSONObject> models = scd2Models(sql, null);
        List<JSONObject> plan = SqlModelScheduleRegistry.buildExecutionPlan(models, null);
        JSONObject preview = SqlModelPlanRegistry.buildPreview(plan, models, typesOracle(),
                exists("C1|dwd_scd2_tgt", "false"), true, null);
        JSONObject item = itemOf(preview, "dwd_scd2_tgt");
        assertEquals("rebuild", item.getString("declaredStrategy"));
        assertEquals("rebuild", item.getString("effectiveStrategy"));
        assertEquals(1, preview.getIntValue("scd2RebuildCount"));
        JSONObject ep = item.getJSONObject("engineParams");
        assertEquals("1", ep.getString("rebuild"));
        assertTrue(item.getString("strategyNote").isEmpty());
        assertTrue(item.getString("line").contains("[DWD · SCD2 rebuild→rebuild]"));
        assertTrue(preview.getString("summaryLine").contains("SCD2 预测 fresh 0 · sync 0 · rebuild 1"));
    }

    @Test
    public void test11_scd2ProbeOff() {
        List<JSONObject> models = scd2Models(SCD2_AUTO_SQL, null);
        List<JSONObject> plan = SqlModelScheduleRegistry.buildExecutionPlan(models, null);
        JSONObject preview = SqlModelPlanRegistry.buildPreview(plan, models, typesOracle(),
                exists("C1|dwd_scd2_tgt", "true"), false, null);
        JSONObject item = itemOf(preview, "dwd_scd2_tgt");
        assertEquals("auto", item.getString("declaredStrategy"));
        assertEquals("", item.getString("effectiveStrategy"));
        assertTrue(item.getString("strategyNote").contains("未开启探查"));
        assertEquals(1, preview.getIntValue("scd2UnknownCount"));
        assertEquals(0, preview.getIntValue("scd2SyncCount"));
        assertFalse(preview.getBooleanValue("probe"));
        JSONObject ep = item.getJSONObject("engineParams");
        assertFalse(ep.containsKey("rebuild"));
        assertTrue(item.getString("line").contains("[DWD · SCD2 auto→?]"));
        String sum = preview.getString("summaryLine");
        assertTrue(sum.contains("SCD2 预测 fresh 0 · sync 0 · rebuild 0 · 未定 1"));
    }

    @Test
    public void test12_scd2ProbeMissingKey() {
        List<JSONObject> models = scd2Models(SCD2_AUTO_SQL, null);
        List<JSONObject> plan = SqlModelScheduleRegistry.buildExecutionPlan(models, null);
        JSONObject preview = SqlModelPlanRegistry.buildPreview(plan, models, typesOracle(),
                new HashMap<String, Boolean>(), true, null);
        JSONObject item = itemOf(preview, "dwd_scd2_tgt");
        assertEquals("", item.getString("effectiveStrategy"));
        assertTrue(item.getString("strategyNote").contains("未探查到目标拉链表"));
        assertEquals(1, preview.getIntValue("scd2UnknownCount"));
    }

    @Test
    public void test13_compileFailureIsolated() {
        List<JSONObject> models = new ArrayList<JSONObject>(Arrays.asList(
                model("bad_model", "DWD", "dwd_bad", "UPDATE T SET A = 1"),
                model("good_model", "DWD", "dwd_good", "SELECT * FROM T")));
        List<JSONObject> plan = SqlModelScheduleRegistry.buildExecutionPlan(models, null);
        JSONObject preview = SqlModelPlanRegistry.buildPreview(plan, models, typesOracle(), null, true, null);
        assertEquals(2, preview.getIntValue("total"));
        assertEquals(2, preview.getIntValue("fullCount"));
        assertEquals(1, preview.getIntValue("compiledCount"));
        assertEquals(1, preview.getIntValue("failedCount"));
        JSONObject bad = itemOf(preview, "bad_model");
        assertFalse(bad.getBooleanValue("compiled"));
        assertEquals("编译后 SQL 非 SELECT / WITH 查询，拒绝执行", bad.getString("compileError"));
        assertEquals(0, bad.getJSONArray("previewStatements").size());
        assertEquals("", bad.getString("executedSql"));
        assertTrue(bad.getString("line").contains("编译失败：编译后 SQL 非 SELECT / WITH 查询，拒绝执行"));
        JSONObject good = itemOf(preview, "good_model");
        assertTrue(good.getBooleanValue("compiled"));
        assertTrue(good.getString("compileError").isEmpty());
        String sum = preview.getString("summaryLine");
        assertTrue(sum.contains("编译 1/2"));
        assertTrue(sum.contains("编译失败 1"));
    }

    @Test
    public void test14_unknownRefRejected() {
        final List<JSONObject> models = new ArrayList<JSONObject>(Collections.singletonList(
                model("dwd_x", "DWD", "dwd_x", "SELECT * FROM {{ ref('missing_up') }}")));
        String msg = errorOf(() -> SqlModelScheduleRegistry.buildExecutionPlan(models, null));
        assertTrue(msg.contains("存在未登记的上游模型"));
        assertTrue(msg.contains("dwd_x → missing_up"));
    }

    @Test
    public void test15_targetModelsClosureAndUnknown() {
        List<JSONObject> models = fullPair();
        List<JSONObject> plan = SqlModelScheduleRegistry.buildExecutionPlan(models,
                Collections.singletonList("dws_ods_user_cnt"));
        assertEquals(2, plan.size());
        JSONObject preview = SqlModelPlanRegistry.buildPreview(plan, models, typesOracle(), null, true, null);
        assertEquals(2, preview.getIntValue("total"));
        assertNotNull(itemOf(preview, "dwd_ods_user_copy"));
        assertTrue(preview.getJSONArray("dagLines").getString(0).contains("dwd_ods_user_copy"));
        assertEquals(2, itemOf(preview, "dws_ods_user_cnt").getIntValue("depth"));
        final List<JSONObject> models2 = fullPair();
        String msg = errorOf(() -> SqlModelScheduleRegistry.buildExecutionPlan(models2,
                Collections.singletonList("nope")));
        assertTrue(msg.contains("目标模型不存在（请先登记模型）: nope"));
    }

    @Test
    public void test16_notesPreserved() {
        JSONObject m = model("dwd_n", "DWD", "dwd_n", "SELECT * FROM T");
        List<JSONObject> models = new ArrayList<JSONObject>(Collections.singletonList(m));
        List<JSONObject> plan = SqlModelScheduleRegistry.buildExecutionPlan(models, null);
        List<String> notes = new ArrayList<String>(Arrays.asList(" 连接器不可用，跳过探查: dwd_n ", "", null));
        JSONObject preview = SqlModelPlanRegistry.buildPreview(plan, models, typesOracle(), null, true, notes);
        JSONArray outNotes = preview.getJSONArray("notes");
        assertEquals(1, outNotes.size());
        assertEquals("连接器不可用，跳过探查: dwd_n", outNotes.getString(0));
    }

    @Test
    public void test17_diamondDepth() {
        List<JSONObject> models = new ArrayList<JSONObject>(Arrays.asList(
                model("m_a", "DWD", "dwd_a", "SELECT * FROM T"),
                model("m_b", "DWD", "dwd_b", "SELECT * FROM {{ ref('m_a') }}"),
                model("m_c", "DWD", "dwd_c", "SELECT * FROM {{ ref('m_a') }}"),
                model("m_d", "DWD", "dwd_d", "SELECT * FROM {{ ref('m_b') }} x JOIN {{ ref('m_c') }} y ON 1=1")));
        List<JSONObject> plan = SqlModelScheduleRegistry.buildExecutionPlan(models, null);
        JSONObject preview = SqlModelPlanRegistry.buildPreview(plan, models, typesOracle(), null, true, null);
        assertEquals(4, preview.getIntValue("total"));
        assertEquals(3, preview.getIntValue("maxDepth"));
        assertEquals(1, itemOf(preview, "m_a").getIntValue("depth"));
        assertEquals(2, itemOf(preview, "m_b").getIntValue("depth"));
        assertEquals(2, itemOf(preview, "m_c").getIntValue("depth"));
        JSONObject d = itemOf(preview, "m_d");
        assertEquals(3, d.getIntValue("depth"));
        assertEquals(4, d.getIntValue("order"));
        JSONArray dags = preview.getJSONArray("dagLines");
        boolean hit = false;
        for (int i = 0; i < dags.size(); i++) {
            if ("L3 · m_d ← m_b + m_c".equals(dags.getString(i))) {
                hit = true;
            }
        }
        assertTrue(hit);
        assertEquals("执行计划 4 模型 · FULL 4 · INCREMENTAL 0 · SCD2 0 · 编译 4/4 · 最大层级 3",
                preview.getString("summaryLine"));
    }

    @Test
    public void test18_scd2WithoutKeys() {
        String sql = "{{ config(materialized='scd2') }} SELECT * FROM ODS_USER";
        List<JSONObject> models = new ArrayList<JSONObject>(Collections.singletonList(
                model("dwd_nokey", "DWD", "dwd_nokey", sql)));
        List<JSONObject> plan = SqlModelScheduleRegistry.buildExecutionPlan(models, null);
        JSONObject preview = SqlModelPlanRegistry.buildPreview(plan, models, typesOracle(),
                exists("C1|dwd_nokey", "false"), true, null);
        JSONObject item = itemOf(preview, "dwd_nokey");
        assertNotNull(item);
        assertEquals("auto", item.getString("declaredStrategy"));
        assertEquals("fresh", item.getString("effectiveStrategy"));
        assertEquals(0, item.getJSONArray("keyColumns").size());
        assertNull(item.getJSONObject("engineParams").getString("keyColumns"));
        assertEquals("dwd_nokey__stg", item.getString("stagingTable"));
    }
}
