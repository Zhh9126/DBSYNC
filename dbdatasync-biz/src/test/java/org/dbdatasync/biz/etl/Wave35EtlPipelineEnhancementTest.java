package org.dbdatasync.biz.etl;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import org.dbdatasync.biz.dblink.DbLinkConnectionSource;
import org.dbdatasync.common.scheduled.ScheduledTaskJob;
import org.dbdatasync.common.scheduled.ScheduledTaskService;
import org.junit.Test;

import java.lang.reflect.Field;
import java.nio.file.Files;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.*;

/**
 * Wave35：ETL 管道增强（cron 调度、运行历史、多类型节点、失败重试、并发保护、变更事件）。
 */
public class Wave35EtlPipelineEnhancementTest {

    private static final String CREATE_SQL = "CREATE TABLE IF NOT EXISTS T_ETL (ID INTEGER PRIMARY KEY, NAME TEXT)";
    private static final String INSERT_SQL = "INSERT INTO T_ETL (ID, NAME) VALUES (1, 'demo')";
    private static final String UPDATE_SQL = "UPDATE T_ETL SET NAME = 'x' WHERE ID = 1 LIMIT 1";

    @Test
    public void cronValidatedAndNormalized() throws Exception {
        EtlPipelineService svc = new EtlPipelineService(new FakeDb(), tmp());
        Map<String, String> p = params(null, "cron-pipe", "[{\"id\":\"a\",\"sql\":\"" + CREATE_SQL + "\"}]");
        p.put("cron", "*/5 * * * *");
        p.put("enabled", "true");
        p.put("retryCount", "2");
        JSONObject saved = svc.save(p, true);
        assertEquals("0 */5 * * * *", saved.getString("cron"));
        assertTrue(saved.getBooleanValue("enabled"));
        assertEquals(2, saved.getIntValue("retryCount"));

        // 空 cron + 未传 enabled 时不启用调度
        JSONObject plain = svc.save(params(null, "plain", "[{\"id\":\"a\",\"sql\":\"" + CREATE_SQL + "\"}]"), true);
        assertNull(plain.getString("cron"));
        assertFalse(plain.getBooleanValue("enabled"));

        // 非法 cron 必须被拒绝
        for (String bad : new String[]{"not a cron", "61 * * * * *", "* * *", "0 0 0 1 1 8"}) {
            Map<String, String> q = params(null, "bad", "[{\"id\":\"a\",\"sql\":\"" + CREATE_SQL + "\"}]");
            q.put("cron", bad);
            try {
                svc.save(q, true);
                fail("should reject cron: " + bad);
            } catch (IllegalArgumentException expected) {
                assertTrue(expected.getMessage().contains("cron"));
            }
        }
        // 6 位 cron 保留
        Map<String, String> six = params(null, "six", "[{\"id\":\"a\",\"sql\":\"" + CREATE_SQL + "\"}]");
        six.put("cron", "30 0 2 * * ?");
        assertEquals("30 0 2 * * ?", svc.save(six, true).getString("cron"));
    }

    @Test
    public void runHistoryPersistedAndQueryable() throws Exception {
        String path = tmp();
        EtlPipelineService svc = new EtlPipelineService(new FakeDb(), path);
        JSONObject p = svc.save(params(null, "history", "[{\"id\":\"a\",\"sql\":\"" + CREATE_SQL + "\"},{\"id\":\"b\",\"dependsOn\":[\"a\"],\"sql\":\"" + INSERT_SQL + "\"}]"), true);
        svc.run(p.getString("id"), "alice", true);
        JSONObject lastRun = svc.run(p.getString("id"), "bob", true);

        List<JSONObject> runs = svc.listRuns(p.getString("id"), 10);
        assertEquals(2, runs.size());
        assertEquals("bob", runs.get(0).getString("operator"));
        assertEquals("alice", runs.get(1).getString("operator"));
        assertEquals("SUCCESS", runs.get(0).getString("status"));
        assertEquals("MANUAL", runs.get(0).getString("trigger"));
        assertNotNull(runs.get(0).getString("runId"));
        assertNotNull(runs.get(0).getString("startedAt"));
        assertNotNull(runs.get(0).getString("finishedAt"));
        assertEquals(2, runs.get(0).getJSONArray("results").size());
        assertTrue(runs.get(0).getString("runId").startsWith("RUN-"));
        assertEquals(p.getString("id"), runs.get(0).getString("pipelineId"));
        assertEquals("history", runs.get(0).getString("pipelineName"));
        assertEquals(runs.get(0).getString("runId"), lastRun.getString("lastRunId"));

        // 重启后历史仍可查
        EtlPipelineService reload = new EtlPipelineService(new FakeDb(), path);
        assertEquals(2, reload.listRuns(null, 10).size());
        assertEquals("bob", reload.getRun(reload.listRuns(null, 10).get(0).getString("runId")).getString("operator"));
        try {
            reload.getRun("RUN-NONE");
            fail();
        } catch (IllegalArgumentException expected) {
        }
        // 其它管道过滤
        assertTrue(svc.listRuns("PIPE-OTHER", 10).isEmpty());
    }

    @Test
    public void mixedNodeTypesInvokeTasksInTopologicalOrderWithoutOpeningSqlConnection() throws Exception {
        FakeDb db = new FakeDb();
        db.openError = new SQLException("sql connection must not be opened for non-SQL pipeline");
        EtlPipelineService svc = new EtlPipelineService(db, tmp());
        RecordingInvoker invoker = new RecordingInvoker();
        svc.setTaskInvoker(invoker);
        String steps = "[{\"id\":\"t1\",\"type\":\"SQL_TICKET\",\"name\":\"执行工单\",\"refId\":\"T-1\",\"dependsOn\":[\"c1\"]},"
                + "{\"id\":\"c1\",\"type\":\"COMPARE_TASK\",\"refId\":\"V-1\",\"dependsOn\":[\"s1\"]},"
                + "{\"id\":\"s1\",\"type\":\"SYNC_TASK\",\"refId\":\"M-1\"}]";
        JSONObject p = svc.save(params(null, "mixed", steps), true);
        JSONObject run = svc.run(p.getString("id"), "carol", true);
        assertEquals("SUCCESS", run.getString("lastRunStatus"));
        assertEquals(0, db.openCount.get());
        assertEquals(java.util.Arrays.asList("sync:M-1", "compare:V-1", "ticket:T-1:carol"), invoker.calls);
        JSONArray results = run.getJSONArray("lastRunResults");
        assertEquals("s1", results.getJSONObject(0).getString("id"));
        assertEquals("c1", results.getJSONObject(1).getString("id"));
        assertEquals("t1", results.getJSONObject(2).getString("id"));
        assertEquals("SYNC_TASK", results.getJSONObject(0).getString("type"));
        assertTrue(results.getJSONObject(0).getString("message").contains("M-1"));
        assertTrue(results.getJSONObject(1).getString("message").contains("V-1"));
        assertTrue(results.getJSONObject(2).getString("message").contains("T-1"));

        // 非法类型 / 缺少 refId 拒绝保存
        try {
            svc.save(params(null, "bad-type", "[{\"id\":\"a\",\"type\":\"SHELL\",\"refId\":\"x\"}]"), true);
            fail();
        } catch (IllegalArgumentException expected) {
        }
        try {
            svc.save(params(null, "no-ref", "[{\"id\":\"a\",\"type\":\"SYNC_TASK\"}]"), true);
            fail();
        } catch (IllegalArgumentException expected) {
        }
    }

    @Test
    public void retrySucceedsAndPipelineLevelRetryApplies() throws Exception {
        FakeDb db = new FakeDb();
        db.failOnceSqlPart = "UPDATE T_ETL";
        EtlPipelineService svc = new EtlPipelineService(db, tmp());
        Map<String, String> p = params(null, "retry", "[{\"id\":\"a\",\"sql\":\"" + UPDATE_SQL + "\"},{\"id\":\"b\",\"dependsOn\":[\"a\"],\"sql\":\"" + INSERT_SQL + "\",\"retryCount\":1}]");
        p.put("retryCount", "1");
        JSONObject saved = svc.save(p, true);
        JSONObject run = svc.run(saved.getString("id"), "dave", true);
        assertEquals("SUCCESS", run.getString("lastRunStatus"));
        JSONArray results = run.getJSONArray("lastRunResults");
        assertEquals("SUCCESS", results.getJSONObject(0).getString("status"));
        assertEquals(2, results.getJSONObject(0).getIntValue("attempts"));
        assertEquals("SUCCESS", results.getJSONObject(1).getString("status"));
        assertEquals(1, results.getJSONObject(1).getIntValue("attempts"));
        assertEquals(2, db.executed.size());
    }

    @Test
    public void retryExhaustedThenDownstreamSkipped() throws Exception {
        FakeDb db = new FakeDb();
        db.failTimesSqlPart = "UPDATE T_ETL";
        db.failTimes = 5;
        EtlPipelineService svc = new EtlPipelineService(db, tmp());
        Map<String, String> p = params(null, "retry-fail", "[{\"id\":\"a\",\"sql\":\"" + UPDATE_SQL + "\",\"retryCount\":1},{\"id\":\"b\",\"dependsOn\":[\"a\"],\"sql\":\"" + INSERT_SQL + "\"}]");
        JSONObject saved = svc.save(p, true);
        JSONObject run = svc.run(saved.getString("id"), "dave", true);
        assertEquals("FAILED", run.getString("lastRunStatus"));
        JSONArray results = run.getJSONArray("lastRunResults");
        assertEquals("FAILED", results.getJSONObject(0).getString("status"));
        assertEquals(2, results.getJSONObject(0).getIntValue("attempts"));
        assertTrue(results.getJSONObject(0).getString("message").contains("已重试 1 次"));
        assertEquals("SKIPPED", results.getJSONObject(1).getString("status"));

        // 重试次数越界
        Map<String, String> tooMany = params(null, "too-many", "[{\"id\":\"a\",\"sql\":\"" + CREATE_SQL + "\"}]");
        tooMany.put("retryCount", "9");
        try {
            svc.save(tooMany, true);
            fail();
        } catch (IllegalArgumentException expected) {
        }
    }

    @Test
    public void concurrentRunIsRejectedAndSaveBroadcastsEvent() throws Exception {
        FakeDb db = new FakeDb();
        EtlPipelineService svc = new EtlPipelineService(db, tmp());
        AtomicReference<Object> event = new AtomicReference<>();
        svc.setEventPublisher(event::set);
        JSONObject p = svc.save(params(null, "locked", "[{\"id\":\"a\",\"sql\":\"" + CREATE_SQL + "\"}]"), true);
        assertEquals(p.getString("id"), ((EtlPipelineChangedEvent) event.get()).getPipelineId());

        final AtomicInteger reentrant = new AtomicInteger();
        db.onExecute = sql -> {
            reentrant.incrementAndGet();
            try {
                svc.run(p.getString("id"), "other", true);
            } catch (IllegalStateException expected) {
                // 正常拒绝并发运行
            }
        };
        svc.run(p.getString("id"), "eve", true);
        assertEquals(1, reentrant.get());
        // 运行完成后可再次执行
        db.onExecute = null;
        assertEquals("SUCCESS", svc.run(p.getString("id"), "eve", true).getString("lastRunStatus"));
        assertEquals(2, svc.listRuns(p.getString("id"), 10).size());

        event.set(null);
        svc.remove(p.getString("id"), true);
        assertEquals(p.getString("id"), ((EtlPipelineChangedEvent) event.get()).getPipelineId());
    }

    @Test
    public void schedulerRegistersAndStopsCronTasks() throws Exception {
        FakeDb db = new FakeDb();
        String path = tmp();
        EtlPipelineService svc = new EtlPipelineService(db, path);
        Map<String, String> p = params(null, "scheduled", "[{\"id\":\"a\",\"sql\":\"" + CREATE_SQL + "\"}]");
        p.put("cron", "0 0 3 * * ?");
        p.put("enabled", "true");
        JSONObject saved = svc.save(p, true);

        FakeScheduledTaskService tasks = new FakeScheduledTaskService();
        EtlPipelineScheduler scheduler = new EtlPipelineScheduler();
        setField(scheduler, "etlPipelineService", svc);
        setField(scheduler, "scheduledTaskService", tasks);
        setField(scheduler, "enabled", true);

        scheduler.refreshOne(saved.getString("id"));
        assertEquals(1, tasks.started.size());
        assertEquals("etl-pipeline-" + saved.getString("id"), tasks.started.get(0));
        assertEquals("0 0 3 * * ?", tasks.crons.get(0));
        assertNotNull(tasks.jobs.get(0));

        // 定时触发 → 运行历史记录 trigger=SCHEDULE / operator=scheduler
        tasks.jobs.get(0).run();
        List<JSONObject> runs = svc.listRuns(saved.getString("id"), 5);
        assertEquals(1, runs.size());
        assertEquals("SCHEDULE", runs.get(0).getString("trigger"));
        assertEquals("scheduler", runs.get(0).getString("operator"));

        // 再次刷新先停后启
        scheduler.refreshOne(saved.getString("id"));
        assertEquals(1, tasks.stopped.size());
        assertEquals(2, tasks.started.size());

        // 停用后只停止不重启
        Map<String, String> off = params(saved.getString("id"), "scheduled", "[{\"id\":\"a\",\"sql\":\"" + CREATE_SQL + "\"}]");
        off.put("cron", "0 0 3 * * ?");
        off.put("enabled", "false");
        svc.save(off, true);
        scheduler.refreshOne(saved.getString("id"));
        assertEquals(2, tasks.stopped.size());
        assertEquals(2, tasks.started.size());

        // 重新启用后删除：调度必须停止
        off.put("enabled", "true");
        svc.save(off, true);
        scheduler.refreshOne(saved.getString("id"));
        assertEquals(3, tasks.started.size());
        svc.remove(saved.getString("id"), true);
        scheduler.refreshOne(saved.getString("id"));
        assertEquals(3, tasks.stopped.size());
    }

    private static void setField(Object target, String name, Object value) throws Exception {
        Field f = target.getClass().getDeclaredField(name);
        f.setAccessible(true);
        f.set(target, value);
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
        return Files.createTempDirectory("wave35-etl").resolve("etl.json").toString();
    }

    private static final class RecordingInvoker implements EtlTaskInvoker {
        final List<String> calls = new ArrayList<>();
        public String startSync(String taskId) { calls.add("sync:" + taskId); return "同步任务已启动"; }
        public String startCompare(String taskId) { calls.add("compare:" + taskId); return "对比任务已启动"; }
        public String executeTicket(String ticketId, String operator, boolean canOperate) {
            calls.add("ticket:" + ticketId + ":" + operator);
            return "工单 " + ticketId + " 状态 EXECUTED";
        }
    }

    private static final class FakeScheduledTaskService implements ScheduledTaskService {
        final List<String> started = new ArrayList<>();
        final List<String> crons = new ArrayList<>();
        final List<ScheduledTaskJob> jobs = new ArrayList<>();
        final List<String> stopped = new ArrayList<>();
        public void start(String key, String cron, ScheduledTaskJob job) { started.add(key); crons.add(cron); jobs.add(job); }
        public void start(String key, long period, ScheduledTaskJob job) { started.add(key); }
        public void start(String cron, ScheduledTaskJob job) { started.add(cron); }
        public void start(long period, ScheduledTaskJob job) { started.add(String.valueOf(period)); }
        public void stop(String key) { stopped.add(key); }
    }

    private static final class FakeDb implements DbLinkConnectionSource {
        final List<String> executed = new ArrayList<>();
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
