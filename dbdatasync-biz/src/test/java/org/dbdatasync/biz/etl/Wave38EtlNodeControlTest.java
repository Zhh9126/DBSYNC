package org.dbdatasync.biz.etl;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import org.dbdatasync.biz.dblink.DbLinkConnectionSource;
import org.junit.Test;

import java.nio.file.Files;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;

/**
 * Wave38-B：ETL 节点级超时与单节点重跑。
 */
public class Wave38EtlNodeControlTest {

    private static final String CREATE_SQL = "CREATE TABLE IF NOT EXISTS T_ETL (ID INTEGER PRIMARY KEY, NAME TEXT)";
    private static final String INSERT_SQL = "INSERT INTO T_ETL (ID, NAME) VALUES (1, 'demo')";
    private static final String UPDATE_SQL = "UPDATE T_ETL SET NAME = 'x' WHERE ID = 1 LIMIT 1";

    @Test
    public void timeoutSecondsValidatedAndStored() throws Exception {
        FakeDb db = new FakeDb();
        EtlPipelineService svc = new EtlPipelineService(db, tmp());
        // 0 / 5 / 600 边界通过
        assertEquals(0, step(svc.save(params(null, "t0", "[{\"id\":\"a\",\"sql\":\"" + CREATE_SQL + "\"}]"), true), "a").getIntValue("timeoutSeconds"));
        assertEquals(0, step(svc.save(params(null, "t0b", "[{\"id\":\"a\",\"sql\":\"" + CREATE_SQL + "\",\"timeoutSeconds\":0}]"), true), "a").getIntValue("timeoutSeconds"));
        assertEquals(5, step(svc.save(params(null, "t5", "[{\"id\":\"a\",\"sql\":\"" + CREATE_SQL + "\",\"timeoutSeconds\":5}]"), true), "a").getIntValue("timeoutSeconds"));
        assertEquals(600, step(svc.save(params(null, "t600", "[{\"id\":\"a\",\"sql\":\"" + CREATE_SQL + "\",\"timeoutSeconds\":600}]"), true), "a").getIntValue("timeoutSeconds"));
        // 非法值：5 以下 / 600 以上 / 非数字
        for (String bad : new String[]{"1", "4", "-5", "601", "abc"}) {
            try {
                svc.save(params(null, "bad", "[{\"id\":\"a\",\"sql\":\"" + CREATE_SQL + "\",\"timeoutSeconds\":\"" + bad + "\"}]"), true);
                fail("should reject timeoutSeconds: " + bad);
            } catch (IllegalArgumentException expected) {
                assertTrue(expected.getMessage().contains("超时必须为 5-600 秒"));
            }
        }
    }

    @Test
    public void sqlStepTimeoutAppliedToStatement() throws Exception {
        FakeDb db = new FakeDb();
        EtlPipelineService svc = new EtlPipelineService(db, tmp());
        String steps = "[{\"id\":\"a\",\"sql\":\"" + CREATE_SQL + "\",\"timeoutSeconds\":120},"
                + "{\"id\":\"b\",\"dependsOn\":[\"a\"],\"sql\":\"" + INSERT_SQL + "\"}]";
        JSONObject saved = svc.save(params(null, "timeout-run", steps), true);
        JSONObject run = svc.run(saved.getString("id"), "alice", true);
        assertEquals("SUCCESS", run.getString("lastRunStatus"));
        // 步骤 a 收到 120，步骤 b 未设置时收到全局默认 60
        assertTrue(db.timeouts.contains(120));
        assertTrue(db.timeouts.contains(60));
        assertEquals(2, db.timeouts.size());
        assertFalse(db.timeouts.contains(0));
    }

    @Test
    public void rerunNodeRunsSingleNodeAndRecordsHistory() throws Exception {
        FakeDb db = new FakeDb();
        EtlPipelineService svc = new EtlPipelineService(db, tmp());
        String steps = "[{\"id\":\"a\",\"sql\":\"" + CREATE_SQL + "\"},"
                + "{\"id\":\"b\",\"dependsOn\":[\"a\"],\"sql\":\"" + INSERT_SQL + "\"}]";
        JSONObject saved = svc.save(params(null, "rerun-ok", steps), true);
        String id = saved.getString("id");
        svc.run(id, "alice", true);
        assertEquals(2, db.executed.size());

        JSONObject after = svc.rerunNode(id, "b", "bob", true);
        assertEquals("SUCCESS", after.getString("lastRunStatus"));
        assertEquals("RERUN_NODE", after.getString("lastRunTrigger"));
        assertEquals("bob", after.getString("lastRunBy"));
        assertTrue(after.getString("lastRunId").startsWith("RUN-"));
        assertTrue(after.getString("lastRunMessage").contains("重跑节点 b"));
        // 仅该节点重新执行
        assertEquals(3, db.executed.size());
        // lastRunResults 仍保留全部节点（b 被替换更新）
        JSONArray results = after.getJSONArray("lastRunResults");
        assertEquals(2, results.size());
        assertEquals("b", results.getJSONObject(1).getString("id"));

        // 历史记录 trigger=RERUN_NODE、results 只含该节点
        List<JSONObject> runs = svc.listRuns(id, 10);
        assertEquals(2, runs.size());
        JSONObject last = runs.get(0);
        assertEquals("RERUN_NODE", last.getString("trigger"));
        assertEquals("bob", last.getString("operator"));
        assertTrue(last.getString("runId").startsWith("RUN-"));
        assertEquals("SUCCESS", last.getString("status"));
        assertEquals(1, last.getJSONArray("results").size());
        assertEquals("b", last.getJSONArray("results").getJSONObject(0).getString("id"));
        assertEquals(1, last.getJSONArray("results").getJSONObject(0).getIntValue("attempts"));
        assertTrue(last.getString("message").contains("重跑节点 b"));
    }

    @Test
    public void rerunNodeRejectedWhenUpstreamNotSuccessful() throws Exception {
        FakeDb db = new FakeDb();
        db.failTimesSqlPart = "UPDATE T_ETL";
        db.failTimes = 9;
        EtlPipelineService svc = new EtlPipelineService(db, tmp());
        String steps = "[{\"id\":\"a\",\"sql\":\"" + UPDATE_SQL + "\"},"
                + "{\"id\":\"b\",\"dependsOn\":[\"a\"],\"sql\":\"" + INSERT_SQL + "\"}]";
        JSONObject saved = svc.save(params(null, "rerun-dep", steps), true);
        String id = saved.getString("id");
        JSONObject run = svc.run(id, "alice", true);
        assertEquals("FAILED", run.getString("lastRunStatus"));
        assertEquals("SKIPPED", run.getJSONArray("lastRunResults").getJSONObject(1).getString("status"));

        // 上游 a 未成功：重跑 b 被拒绝
        try {
            svc.rerunNode(id, "b", "bob", true);
            fail("should reject rerun when upstream not successful");
        } catch (IllegalArgumentException expected) {
            assertEquals("上游节点未成功，不能重跑", expected.getMessage());
        }
        // 上游失败但自身无上游（a）：放行
        assertEquals("FAILED", svc.rerunNode(id, "a", "bob", true).getString("lastRunStatus"));

        // lastRunResults 为空且无依赖：放行
        FakeDb db2 = new FakeDb();
        EtlPipelineService svc2 = new EtlPipelineService(db2, tmp());
        JSONObject p2 = svc2.save(params(null, "rerun-empty", "[{\"id\":\"x\",\"sql\":\"" + CREATE_SQL + "\"}]"), true);
        assertEquals("SUCCESS", svc2.rerunNode(p2.getString("id"), "x", "carol", true).getString("lastRunStatus"));
    }

    @Test
    public void rerunNodeUpdatesLastRunResultsEntry() throws Exception {
        FakeDb db = new FakeDb();
        EtlPipelineService svc = new EtlPipelineService(db, tmp());
        String steps = "[{\"id\":\"a\",\"sql\":\"" + CREATE_SQL + "\"},"
                + "{\"id\":\"b\",\"dependsOn\":[\"a\"],\"sql\":\"" + INSERT_SQL + "\",\"retryCount\":1}]";
        JSONObject saved = svc.save(params(null, "rerun-update", steps), true);
        String id = saved.getString("id");
        JSONObject run = svc.run(id, "alice", true);
        JSONArray first = run.getJSONArray("lastRunResults");
        assertEquals("SUCCESS", first.getJSONObject(0).getString("status"));
        assertEquals(1, first.getJSONObject(0).getIntValue("attempts"));
        assertEquals("SUCCESS", first.getJSONObject(1).getString("status"));
        assertEquals(1, first.getJSONObject(1).getIntValue("attempts"));

        // 让节点 b 重跑时先失败一次再重试成功（attempts 增加）
        db.failOnceSqlPart = "INSERT INTO T_ETL";
        JSONObject after = svc.rerunNode(id, "b", "dave", true);
        assertEquals("SUCCESS", after.getString("lastRunStatus"));
        JSONArray results = after.getJSONArray("lastRunResults");
        assertEquals(2, results.size());
        // 其余节点保留原条目
        assertEquals("a", results.getJSONObject(0).getString("id"));
        assertEquals(1, results.getJSONObject(0).getIntValue("attempts"));
        assertEquals("SUCCESS", results.getJSONObject(0).getString("status"));
        // 该节点条目被更新：attempts 从 1 增加到 2
        assertEquals("b", results.getJSONObject(1).getString("id"));
        assertEquals(2, results.getJSONObject(1).getIntValue("attempts"));
        assertEquals("SUCCESS", results.getJSONObject(1).getString("status"));
        assertTrue(results.getJSONObject(1).getString("message") != null);
    }

    @Test
    public void rerunNodeValidatesNodeExistsAndGuardsConcurrency() throws Exception {
        FakeDb db = new FakeDb();
        EtlPipelineService svc = new EtlPipelineService(db, tmp());
        JSONObject saved = svc.save(params(null, "rerun-guard", "[{\"id\":\"a\",\"sql\":\"" + CREATE_SQL + "\"}]"), true);
        String id = saved.getString("id");
        // 节点不存在
        try {
            svc.rerunNode(id, "nope", "bob", true);
            fail("should reject unknown node");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().contains("节点不存在"));
        }
        // 只读角色
        try {
            svc.rerunNode(id, "a", "bob", false);
            fail("should reject viewer");
        } catch (SecurityException expected) {
        }
        // 并发保护：节点执行期间再次重跑被拒绝
        final AtomicInteger reentrant = new AtomicInteger();
        db.onExecute = sql -> {
            reentrant.incrementAndGet();
            try {
                svc.rerunNode(id, "a", "other", true);
            } catch (IllegalStateException expected) {
            }
        };
        assertEquals("SUCCESS", svc.rerunNode(id, "a", "eve", true).getString("lastRunStatus"));
        assertEquals(1, reentrant.get());
        // 重跑完成后可再次执行
        db.onExecute = null;
        assertEquals("SUCCESS", svc.rerunNode(id, "a", "eve", true).getString("lastRunStatus"));
        assertEquals(2, svc.listRuns(id, 10).size());
    }

    private static JSONObject step(JSONObject pipeline, String stepId) {
        JSONArray steps = pipeline.getJSONArray("steps");
        for (int i = 0; i < steps.size(); i++) {
            JSONObject s = steps.getJSONObject(i);
            if (stepId.equals(s.getString("id"))) return s;
        }
        throw new AssertionError("step not found: " + stepId);
    }

    private static Map<String, String> params(String id, String name, String steps) {
        Map<String, String> m = new HashMap<>();
        if (id != null) m.put("id", id);
        m.put("name", name);
        m.put("connectorId", "c1");
        m.put("connectorName", "SQLite");
        m.put("steps", steps);
        m.put("description", "test");
        return m;
    }

    private static String tmp() throws Exception {
        return Files.createTempDirectory("wave38-etl").resolve("etl.json").toString();
    }

    private static final class FakeDb implements DbLinkConnectionSource {
        final List<String> executed = new ArrayList<>();
        final List<Integer> timeouts = new ArrayList<>();
        final AtomicInteger openCount = new AtomicInteger();
        SQLException openError;
        String failOnceSqlPart;
        String failTimesSqlPart;
        int failTimes;
        java.util.function.Consumer<String> onExecute;
        private boolean failedOnce;

        public Connection open(String connectorId) throws SQLException {
            openCount.incrementAndGet();
            if (openError != null) throw openError;
            return (Connection) java.lang.reflect.Proxy.newProxyInstance(Connection.class.getClassLoader(), new Class<?>[]{Connection.class}, (p, m, a) -> {
                if ("createStatement".equals(m.getName())) return stmt();
                return def(m.getReturnType());
            });
        }

        private Statement stmt() {
            return (Statement) java.lang.reflect.Proxy.newProxyInstance(Statement.class.getClassLoader(), new Class<?>[]{Statement.class}, (p, m, a) -> {
                if ("execute".equals(m.getName())) {
                    String sql = (String) a[0];
                    if (onExecute != null) onExecute.accept(sql);
                    if (failOnceSqlPart != null && !failedOnce && sql.contains(failOnceSqlPart)) {
                        failedOnce = true;
                        throw new SQLException("transient failure");
                    }
                    if (failTimesSqlPart != null && failTimes > 0 && sql.contains(failTimesSqlPart)) {
                        failTimes--;
                        throw new SQLException("permanent failure");
                    }
                    executed.add(sql);
                    return false;
                }
                if ("setQueryTimeout".equals(m.getName())) {
                    timeouts.add((Integer) a[0]);
                    return null;
                }
                if ("getUpdateCount".equals(m.getName())) return 2;
                return def(m.getReturnType());
            });
        }

        private static Object def(Class<?> t) {
            if (t == boolean.class) return false;
            if (t == int.class) return 0;
            if (t == long.class) return 0L;
            return null;
        }
    }
}
