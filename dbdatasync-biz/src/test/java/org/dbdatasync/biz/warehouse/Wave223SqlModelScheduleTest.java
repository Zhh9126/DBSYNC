package org.dbdatasync.biz.warehouse;

import com.alibaba.fastjson2.JSONObject;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Wave223 单测：SQL 建模调度纯函数（SqlModelScheduleRegistry——配置归一 / 模型登记校验 /
 * DAG 依赖与拓扑排序 / 执行计划 / 上游失败阻塞 / 物化语句 / 轮次与环形历史 / 播报行 / 端到端链路）。
 */
public class Wave223SqlModelScheduleTest {

    private static JSONObject model(String name, String layer, String table, String sql) {
        JSONObject m = new JSONObject();
        m.put("modelName", name);
        m.put("layerCode", layer);
        m.put("targetTable", table);
        m.put("connectorId", "1570390719229726720");
        m.put("modelSql", sql);
        return m;
    }

    private static List<JSONObject> models(JSONObject... items) {
        return new ArrayList<>(Arrays.asList(items));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, List<String>> deps(Object... pairs) {
        Map<String, List<String>> map = new LinkedHashMap<>();
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            map.put(String.valueOf(pairs[i]), (List<String>) pairs[i + 1]);
        }
        return map;
    }

    @Test
    public void test01_normalizeEnabled() {
        assertFalse(SqlModelScheduleRegistry.normalizeEnabled(null));
        assertFalse(SqlModelScheduleRegistry.normalizeEnabled("  "));
        assertTrue(SqlModelScheduleRegistry.normalizeEnabled("true"));
        assertTrue(SqlModelScheduleRegistry.normalizeEnabled("1"));
        assertTrue(SqlModelScheduleRegistry.normalizeEnabled("on"));
        assertTrue(SqlModelScheduleRegistry.normalizeEnabled(" YES "));
        assertFalse(SqlModelScheduleRegistry.normalizeEnabled("false"));
        assertFalse(SqlModelScheduleRegistry.normalizeEnabled("0"));
        assertFalse(SqlModelScheduleRegistry.normalizeEnabled("off"));
        assertFalse(SqlModelScheduleRegistry.normalizeEnabled("no"));
        try {
            SqlModelScheduleRegistry.normalizeEnabled("maybe");
            fail("非法开关应拒绝");
        } catch (IllegalArgumentException e) {
            assertEquals("enabled 仅支持 true / false: maybe", e.getMessage());
        }
    }

    @Test
    public void test02_normalizeIntervalMinutes() {
        assertEquals(60, SqlModelScheduleRegistry.normalizeIntervalMinutes(null));
        assertEquals(60, SqlModelScheduleRegistry.normalizeIntervalMinutes("  "));
        assertEquals(1, SqlModelScheduleRegistry.normalizeIntervalMinutes("1"));
        assertEquals(30, SqlModelScheduleRegistry.normalizeIntervalMinutes(" 30 "));
        assertEquals(1440, SqlModelScheduleRegistry.normalizeIntervalMinutes("1440"));
        try {
            SqlModelScheduleRegistry.normalizeIntervalMinutes("abc");
            fail("非整数应拒绝");
        } catch (IllegalArgumentException e) {
            assertEquals("调度周期必须为正整数（分钟）: abc", e.getMessage());
        }
        try {
            SqlModelScheduleRegistry.normalizeIntervalMinutes("0");
            fail("零应拒绝");
        } catch (IllegalArgumentException e) {
            assertEquals("调度周期必须为正整数（分钟）: 0", e.getMessage());
        }
        try {
            SqlModelScheduleRegistry.normalizeIntervalMinutes("-5");
            fail("负数应拒绝");
        } catch (IllegalArgumentException e) {
            assertEquals("调度周期必须为正整数（分钟）: -5", e.getMessage());
        }
        try {
            SqlModelScheduleRegistry.normalizeIntervalMinutes("1441");
            fail("超界应拒绝");
        } catch (IllegalArgumentException e) {
            assertEquals("调度周期须在 1~1440 分钟之间: 1441", e.getMessage());
        }
    }

    @Test
    public void test03_parseTargetModels() {
        assertTrue(SqlModelScheduleRegistry.parseTargetModels(null).isEmpty());
        assertTrue(SqlModelScheduleRegistry.parseTargetModels("  ").isEmpty());
        List<String> parsed = SqlModelScheduleRegistry.parseTargetModels(" dwd_a , dws_b；ads_c\nDWD_A ");
        assertEquals(3, parsed.size());
        assertEquals("dwd_a", parsed.get(0));
        assertEquals("dws_b", parsed.get(1));
        assertEquals("ads_c", parsed.get(2));
    }

    @Test
    public void test04_scheduleTiming() {
        assertEquals(3_600_000L, SqlModelScheduleRegistry.intervalMillis(60));
        assertEquals(60 * 60_000L, SqlModelScheduleRegistry.intervalMillis(0));
        assertEquals(60 * 60_000L, SqlModelScheduleRegistry.intervalMillis(-1));
        assertTrue(SqlModelScheduleRegistry.isRunDue(1_000L, 0L, 60));
        assertFalse(SqlModelScheduleRegistry.isRunDue(1_000L, 1_000L, 60));
        assertFalse(SqlModelScheduleRegistry.isRunDue(3_600_000L + 499L, 500L, 60));
        assertTrue(SqlModelScheduleRegistry.isRunDue(3_600_000L + 500L, 500L, 60));
        assertEquals(0L, SqlModelScheduleRegistry.nextRunAt(0L, 60));
        assertEquals(500L + 3_600_000L, SqlModelScheduleRegistry.nextRunAt(500L, 60));
        assertEquals("—", SqlModelScheduleRegistry.formatRunTime(0L));
        assertEquals("—", SqlModelScheduleRegistry.formatRunTime(-1L));
        assertTrue(SqlModelScheduleRegistry.formatRunTime(1_700_000_000_000L).matches("\\d{2}-\\d{2} \\d{2}:\\d{2}"));
    }

    @Test
    public void test05_validateModel() {
        assertEquals("", SqlModelScheduleRegistry.validateModel("dwd_ods_user_copy", "DWD",
                "dwd_ods_user_copy", "1570390719229726720", "SELECT * FROM ODS_USER"));
        assertTrue(SqlModelScheduleRegistry.validateModel("", "DWD", "dwd_x", "c1", "SELECT 1").contains("模型名不能为空"));
        assertEquals("层码无效（合法值 ODS/DWD/DWS/ADS）",
                SqlModelScheduleRegistry.validateModel("m1", "XYZ", "dwd_x", "c1", "SELECT 1"));
        assertTrue(SqlModelScheduleRegistry.validateModel("m1", "DWD", "ods_x", "c1", "SELECT 1").contains("不符合"));
        assertTrue(SqlModelScheduleRegistry.validateModel("m1", "DWD", "dwd_bad-name", "c1", "SELECT 1").contains("目标表名非法"));
        assertTrue(SqlModelScheduleRegistry.validateModel("m1", "DWD", "dwd_ok", " ", "SELECT 1").contains("连接器 ID"));
        assertTrue(SqlModelScheduleRegistry.validateModel("m1", "DWD", "dwd_ok", "c1", " ").contains("模型 SQL 不能为空"));
        assertTrue(SqlModelScheduleRegistry.validateModel("m1", "DWD", "dwd_ok", "c1",
                "DELETE FROM ODS_USER").contains("SELECT"));
    }

    @Test
    public void test06_isSelectSqlAndIdentifiers() {
        assertTrue(SqlModelScheduleRegistry.isSelectSql("SELECT 1 FROM DUAL"));
        assertTrue(SqlModelScheduleRegistry.isSelectSql("  with t as (select 1 from dual) select * from t"));
        assertTrue(SqlModelScheduleRegistry.isSelectSql("SELECT*FROM t"));
        assertTrue(SqlModelScheduleRegistry.isSelectSql("-- 注释\nSELECT * FROM ODS_USER"));
        assertTrue(SqlModelScheduleRegistry.isSelectSql("/* 块注释 */ SELECT * FROM t"));
        assertTrue(SqlModelScheduleRegistry.isSelectSql("SELECT"));
        assertFalse(SqlModelScheduleRegistry.isSelectSql(""));
        assertFalse(SqlModelScheduleRegistry.isSelectSql(null));
        assertFalse(SqlModelScheduleRegistry.isSelectSql("UPDATE t SET a = 1"));
        assertFalse(SqlModelScheduleRegistry.isSelectSql("SELECTED FROM t"));
        assertFalse(SqlModelScheduleRegistry.isSelectSql("WITHOUT x"));
        assertTrue(SqlModelScheduleRegistry.isValidIdentifier("dwd_ods_user_copy"));
        assertTrue(SqlModelScheduleRegistry.isValidIdentifier("_tmp$1#a"));
        assertFalse(SqlModelScheduleRegistry.isValidIdentifier("1abc"));
        assertFalse(SqlModelScheduleRegistry.isValidIdentifier("dwd;drop"));
        assertFalse(SqlModelScheduleRegistry.isValidIdentifier(""));
        assertFalse(SqlModelScheduleRegistry.isValidIdentifier(null));
    }

    @Test
    public void test07_buildDepsOf() {
        List<JSONObject> list = models(
                model("dwd_a", "DWD", "dwd_a", "SELECT * FROM ODS_USER"),
                model("dws_b", "DWS", "dws_b", "SELECT COUNT(*) FROM {{ ref('dwd_a') }}"),
                model("ads_c", "ADS", "ads_c", "SELECT * FROM {{ ref(\"dws_b\") }} JOIN {{ ref('dwd_a') }} ON 1=1"));
        Map<String, List<String>> depsOf = SqlModelScheduleRegistry.buildDepsOf(list);
        assertEquals(3, depsOf.size());
        assertTrue(depsOf.get("dwd_a").isEmpty());
        assertEquals(Arrays.asList("dwd_a"), depsOf.get("dws_b"));
        assertEquals(Arrays.asList("dws_b", "dwd_a"), depsOf.get("ads_c"));
        assertTrue(SqlModelScheduleRegistry.unknownRefs(depsOf).isEmpty());
    }

    @Test
    public void test08_unknownRefs() {
        Map<String, List<String>> depsOf = deps(
                "dws_b", Arrays.asList("dwd_missing"),
                "ads_c", Arrays.asList("dws_b", "ghost"));
        List<String> unknown = SqlModelScheduleRegistry.unknownRefs(depsOf);
        assertEquals(2, unknown.size());
        assertEquals("dws_b → dwd_missing", unknown.get(0));
        assertEquals("ads_c → ghost", unknown.get(1));
        try {
            SqlModelScheduleRegistry.topologicalOrder(depsOf);
            fail("未登记上游应拒绝");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage().contains("未登记的上游模型"));
        }
    }

    @Test
    public void test09_topologicalOrderStable() {
        List<String> order = SqlModelScheduleRegistry.topologicalOrder(deps(
                "dws_b", Arrays.asList("DWD_A"),
                "dwd_a", new ArrayList<String>(),
                "ads_c", Arrays.asList("dws_b", "dwd_a")));
        assertEquals(Arrays.asList("dwd_a", "dws_b", "ads_c"), order);
        List<String> plain = SqlModelScheduleRegistry.topologicalOrder(deps(
                "a", new ArrayList<String>(),
                "b", new ArrayList<String>(),
                "c", Arrays.asList("a", "b")));
        assertEquals(Arrays.asList("a", "b", "c"), plain);
        assertTrue(SqlModelScheduleRegistry.topologicalOrder(null).isEmpty());
    }

    @Test
    public void test10_topologicalOrderCycleRejected() {
        try {
            SqlModelScheduleRegistry.topologicalOrder(deps(
                    "a", Arrays.asList("b"),
                    "b", Arrays.asList("a")));
            fail("环应拒绝");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage().contains("环"));
        }
        try {
            SqlModelScheduleRegistry.topologicalOrder(deps("self_m", Arrays.asList("self_m")));
            fail("自引用应拒绝");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage().contains("环"));
        }
    }

    @Test
    public void test11_selectModels() {
        List<JSONObject> all = models(
                model("dwd_a", "DWD", "dwd_a", "SELECT 1 FROM DUAL"),
                model("dws_b", "DWS", "dws_b", "SELECT 1 FROM DUAL"));
        assertEquals(2, SqlModelScheduleRegistry.selectModels(all, new ArrayList<String>()).size());
        List<JSONObject> one = SqlModelScheduleRegistry.selectModels(all, Arrays.asList("DWS_B"));
        assertEquals(1, one.size());
        assertEquals("dws_b", one.get(0).getString("modelName"));
        try {
            SqlModelScheduleRegistry.selectModels(all, Arrays.asList("nope"));
            fail("未知目标模型应拒绝");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage().contains("目标模型不存在"));
        }
    }

    @Test
    public void test12_buildExecutionPlanClosure() {
        List<JSONObject> all = models(
                model("ads_c", "ADS", "ads_c", "SELECT * FROM {{ ref('dws_b') }}"),
                model("dws_b", "DWS", "dws_b", "SELECT COUNT(*) FROM {{ ref('dwd_a') }}"),
                model("dwd_a", "DWD", "dwd_a", "SELECT * FROM ODS_USER"));
        List<JSONObject> plan = SqlModelScheduleRegistry.buildExecutionPlan(all, Arrays.asList("ads_c"));
        assertEquals(3, plan.size());
        assertEquals(1, plan.get(0).getIntValue("order"));
        assertEquals("dwd_a", plan.get(0).getString("modelName"));
        assertEquals("dws_b", plan.get(1).getString("modelName"));
        assertEquals("ads_c", plan.get(2).getString("modelName"));
        assertEquals("FULL", plan.get(0).getString("materialization"));
        assertEquals("DWD", plan.get(0).getString("layerCode"));
        assertEquals("dwd_a", plan.get(0).getString("targetTable"));
        assertEquals(Arrays.asList("dws_b"), plan.get(2).getJSONArray("refs").toJavaList(String.class));
        List<JSONObject> fullPlan = SqlModelScheduleRegistry.buildExecutionPlan(all, null);
        assertEquals(3, fullPlan.size());
        assertEquals("dwd_a", fullPlan.get(0).getString("modelName"));
    }

    @Test
    public void test13_blockedModels() {
        Map<String, List<String>> depsOf = deps(
                "dwd_a", new ArrayList<String>(),
                "dws_b", Arrays.asList("dwd_a"),
                "ads_c", Arrays.asList("dws_b"),
                "ads_other", Arrays.asList("dwd_a"));
        List<String> order = Arrays.asList("dwd_a", "dws_b", "ads_c", "ads_other");
        Set<String> failed = new HashSet<>();
        failed.add("DWD_A");
        Set<String> blocked = SqlModelScheduleRegistry.blockedModels(order, depsOf, failed);
        assertEquals(3, blocked.size());
        assertTrue(blocked.contains("dws_b"));
        assertTrue(blocked.contains("ads_c"));
        assertTrue(blocked.contains("ads_other"));
        assertFalse(blocked.contains("dwd_a"));
        Set<String> noBlocked = SqlModelScheduleRegistry.blockedModels(order, depsOf, new HashSet<String>());
        assertTrue(noBlocked.isEmpty());
    }

    @Test
    public void test14_buildMaterializeStatements() {
        List<String> oracleFull = SqlModelScheduleRegistry.buildMaterializeStatements("Oracle",
                "dwd_ods_user_copy", "SELECT * FROM ODS_USER", "FULL");
        assertEquals(2, oracleFull.size());
        assertEquals("DROP TABLE dwd_ods_user_copy", oracleFull.get(0));
        assertEquals("CREATE TABLE dwd_ods_user_copy AS SELECT * FROM ODS_USER", oracleFull.get(1));
        List<String> mysqlFull = SqlModelScheduleRegistry.buildMaterializeStatements("MySQL",
                "dwd_ods_user_copy", "SELECT * FROM t", null);
        assertEquals("DROP TABLE `dwd_ods_user_copy`", mysqlFull.get(0));
        assertEquals("CREATE TABLE `dwd_ods_user_copy` AS SELECT * FROM t", mysqlFull.get(1));
        List<String> other = SqlModelScheduleRegistry.buildMaterializeStatements("PostgreSQL",
                "dwd_x", "SELECT 1", "FULL");
        assertEquals("DROP TABLE \"dwd_x\"", other.get(0));
        List<String> incr = SqlModelScheduleRegistry.buildMaterializeStatements("Oracle",
                "dwd_x", "SELECT * FROM t WHERE ID > 1", "INCREMENTAL");
        assertEquals(1, incr.size());
        assertEquals("INSERT INTO dwd_x SELECT * FROM t WHERE ID > 1", incr.get(0));
        assertEquals("\"dwd_x\"", SqlModelScheduleRegistry.quoteIdent(null, " dwd_x "));
        assertEquals("dwd_x", SqlModelScheduleRegistry.quoteIdent("Oracle", "dwd_x"));
    }

    @Test
    public void test15_buildItemResultAndRound() {
        JSONObject ok = SqlModelScheduleRegistry.buildItemResult("dwd_a", SqlModelScheduleRegistry.STATUS_SUCCESS,
                "dwd_a", "FULL", 120L, Long.valueOf(20L), "");
        assertEquals("dwd_a", ok.getString("modelName"));
        assertEquals("SUCCESS", ok.getString("status"));
        assertEquals(20L, ok.getLongValue("rowCount"));
        assertEquals("", ok.getString("error"));
        JSONObject failed = SqlModelScheduleRegistry.buildItemResult("dws_b", SqlModelScheduleRegistry.STATUS_FAILED,
                "dws_b", "FULL", 30L, null, "表不存在");
        JSONObject skipped = SqlModelScheduleRegistry.buildItemResult("ads_c", SqlModelScheduleRegistry.STATUS_SKIPPED,
                "ads_c", "FULL", -5L, null, "上游模型执行失败，跳过: dws_b");
        assertEquals(0L, skipped.getLongValue("durationMs"));
        JSONObject round = SqlModelScheduleRegistry.buildRunRound(
                Arrays.asList(ok, failed, skipped), 1_700_000_000_000L, 200L);
        assertEquals(3, round.getIntValue("totalModels"));
        assertEquals(1, round.getIntValue("successCount"));
        assertEquals(1, round.getIntValue("failedCount"));
        assertEquals(1, round.getIntValue("skippedCount"));
        assertFalse(round.getBooleanValue("allSuccess"));
        assertEquals(Arrays.asList("dwd_a", "dws_b", "ads_c"), round.getJSONArray("order").toJavaList(String.class));
        assertTrue(round.getString("summaryLine").contains("执行 3 模型"));
        JSONObject good = SqlModelScheduleRegistry.buildRunRound(Arrays.asList(ok), 1L, 10L);
        assertTrue(good.getBooleanValue("allSuccess"));
        JSONObject empty = SqlModelScheduleRegistry.buildRunRound(null, 1L, 0L);
        assertEquals(0, empty.getIntValue("totalModels"));
        assertFalse(empty.getBooleanValue("allSuccess"));
    }

    @Test
    public void test16_formatRunLine() {
        JSONObject round = new JSONObject();
        round.put("totalModels", Integer.valueOf(2));
        round.put("successCount", Integer.valueOf(2));
        round.put("failedCount", Integer.valueOf(0));
        round.put("skippedCount", Integer.valueOf(0));
        round.put("durationMs", Long.valueOf(185L));
        round.put("order", Arrays.asList("dwd_a", "dws_b"));
        assertEquals("执行 2 模型 · 成功 2 · 失败 0 · 跳过 0 · 耗时 185ms · 顺序 dwd_a → dws_b",
                SqlModelScheduleRegistry.formatRunLine(round));
        assertEquals("无执行记录", SqlModelScheduleRegistry.formatRunLine(null));
    }

    @Test
    public void test17_mergeAndFilterRounds() {
        JSONObject r1 = new JSONObject();
        r1.put("roundNo", Integer.valueOf(1));
        r1.put("failedCount", Integer.valueOf(0));
        r1.put("skippedCount", Integer.valueOf(0));
        JSONObject r2 = new JSONObject();
        r2.put("roundNo", Integer.valueOf(2));
        r2.put("failedCount", Integer.valueOf(1));
        r2.put("skippedCount", Integer.valueOf(0));
        List<JSONObject> merged = SqlModelScheduleRegistry.mergeRounds(Arrays.asList(r1), r2,
                SqlModelScheduleRegistry.MAX_ROUNDS);
        assertEquals(2, merged.size());
        assertEquals(2, merged.get(0).getIntValue("roundNo"));
        assertEquals(1, merged.get(1).getIntValue("roundNo"));
        List<JSONObject> capped = new ArrayList<>();
        for (int i = 0; i < 25; i++) {
            JSONObject r = new JSONObject();
            r.put("roundNo", Integer.valueOf(i + 1));
            r.put("failedCount", Integer.valueOf(i % 2 == 0 ? 0 : 1));
            r.put("skippedCount", Integer.valueOf(0));
            capped.add(r);
        }
        List<JSONObject> ring = SqlModelScheduleRegistry.mergeRounds(capped,
                null, SqlModelScheduleRegistry.MAX_ROUNDS);
        assertEquals(20, ring.size());
        List<JSONObject> onlyFailed = SqlModelScheduleRegistry.filterRounds(ring, true, 0);
        assertEquals(10, onlyFailed.size());
        assertEquals(2, onlyFailed.get(0).getIntValue("roundNo"));
        List<JSONObject> limited = SqlModelScheduleRegistry.filterRounds(ring, false, 3);
        assertEquals(3, limited.size());
        assertEquals(1, limited.get(0).getIntValue("roundNo"));
        List<JSONObject> all = SqlModelScheduleRegistry.filterRounds(ring, false, 0);
        assertEquals(10, all.size());
        List<JSONObject> max = SqlModelScheduleRegistry.filterRounds(ring, false, 999);
        assertEquals(20, max.size());
        assertTrue(SqlModelScheduleRegistry.filterRounds(null, true, 5).isEmpty());
    }

    @Test
    public void test18_formatScheduleLine() {
        JSONObject schedule = new JSONObject();
        schedule.put("enabled", Boolean.TRUE);
        schedule.put("intervalMinutes", Integer.valueOf(60));
        schedule.put("targetModels", new ArrayList<String>());
        assertEquals("SQL 建模调度 启用 · 周期 60 分钟 · 目标 全部 · 尚无轮次",
                SqlModelScheduleRegistry.formatScheduleLine(schedule, new ArrayList<JSONObject>()));
        JSONObject round = new JSONObject();
        round.put("runAt", 1_700_000_000_000L);
        round.put("totalModels", Integer.valueOf(2));
        round.put("successCount", Integer.valueOf(2));
        round.put("failedCount", Integer.valueOf(0));
        round.put("skippedCount", Integer.valueOf(0));
        String line = SqlModelScheduleRegistry.formatScheduleLine(schedule, Arrays.asList(round));
        assertTrue(line.startsWith("SQL 建模调度 启用 · 周期 60 分钟 · 目标 全部 · 最近 "));
        assertTrue(line.contains("执行 2 模型（成功 2 · 失败 0 · 跳过 0） · 历史 1 轮"));
        JSONObject off = new JSONObject();
        off.put("enabled", Boolean.FALSE);
        off.put("intervalMinutes", Integer.valueOf(0));
        off.put("targetModels", Arrays.asList("dwd_a", "dws_b"));
        String offLine = SqlModelScheduleRegistry.formatScheduleLine(off, null);
        assertEquals("SQL 建模调度 停用 · 周期 60 分钟 · 目标 2 个 · 尚无轮次", offLine);
        assertEquals("SQL 建模调度 未配置", SqlModelScheduleRegistry.formatScheduleLine(null, null));
    }

    @Test
    public void test19_endToEndDagWithFailureSkip() {
        List<JSONObject> all = models(
                model("ads_stat", "ADS", "ads_stat", "SELECT * FROM {{ ref('dws_cnt') }}"),
                model("dws_cnt", "DWS", "dws_cnt", "SELECT COUNT(*) AS CNT FROM {{ ref('dwd_copy') }}"),
                model("dwd_copy", "DWD", "dwd_copy", "SELECT * FROM ODS_USER"));
        List<JSONObject> plan = SqlModelScheduleRegistry.buildExecutionPlan(all, null);
        assertEquals(3, plan.size());
        Map<String, String> registry = new LinkedHashMap<>();
        Map<String, List<String>> depsOf = new LinkedHashMap<>();
        for (JSONObject m : all) {
            registry.put(m.getString("modelName"), m.getString("targetTable"));
        }
        for (JSONObject p : plan) {
            depsOf.put(p.getString("modelName"), p.getJSONArray("refs").toJavaList(String.class));
        }
        String compiled = SqlModelCompiler.compile(Scd2MaterialRegistry.stripConfig(
                all.get(1).getString("modelSql")), registry, null);
        assertEquals("SELECT COUNT(*) AS CNT FROM dwd_copy", compiled);
        List<String> statements = SqlModelScheduleRegistry.buildMaterializeStatements("Oracle",
                "dws_cnt", compiled, plan.get(1).getString("materialization"));
        assertEquals("CREATE TABLE dws_cnt AS SELECT COUNT(*) AS CNT FROM dwd_copy", statements.get(1));
        Set<String> failed = new HashSet<>();
        failed.add("dwd_copy");
        Set<String> blocked = SqlModelScheduleRegistry.blockedModels(
                Arrays.asList("dwd_copy", "dws_cnt", "ads_stat"), depsOf, failed);
        assertTrue(blocked.contains("dws_cnt"));
        assertTrue(blocked.contains("ads_stat"));
        assertNotNull(plan.get(0));
    }
}
