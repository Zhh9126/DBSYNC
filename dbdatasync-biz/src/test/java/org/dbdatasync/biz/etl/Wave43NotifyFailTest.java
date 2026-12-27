package org.dbdatasync.biz.etl;

import com.alibaba.fastjson2.JSONObject;
import org.dbdatasync.biz.dblink.DbLinkConnectionSource;
import org.junit.Test;

import java.nio.file.Files;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;

/**
 * Wave43-C：ETL 管道失败自动通知（管道级开关 notifyOnFail，默认 false）。
 */
public class Wave43NotifyFailTest {

    private static final String CREATE_SQL = "CREATE TABLE IF NOT EXISTS T_ETL (ID INTEGER PRIMARY KEY, NAME TEXT)";

    @Test
    public void notifyOnFailTrueSendsNoticeWhenRunFails() throws Exception {
        FakeDb db = new FakeDb();
        db.failOnOpen = true;
        EtlPipelineService svc = new EtlPipelineService(db, tmp());
        RecordingSender sender = new RecordingSender();
        svc.setNoticeSender(sender);
        JSONObject p = svc.save(params(null, "notify-fail", steps(), "true"), true);
        JSONObject run = svc.run(p.getString("id"), "alice", true);
        assertEquals("FAILED", run.getString("lastRunStatus"));
        assertEquals(1, sender.calls.size());
        String title = sender.calls.get(0)[0];
        String content = sender.calls.get(0)[1];
        assertTrue(title.contains("失败"));
        assertTrue(title.contains("notify-fail"));
        assertTrue(content.contains("alice"));
        assertTrue(content.contains("连接数据源失败"));
        assertNull(sender.calls.get(0)[2]);
    }

    @Test
    public void notifyOnFailFalseSkipsNoticeWhenRunFails() throws Exception {
        FakeDb db = new FakeDb();
        db.failOnOpen = true;
        EtlPipelineService svc = new EtlPipelineService(db, tmp());
        RecordingSender sender = new RecordingSender();
        svc.setNoticeSender(sender);
        JSONObject p = svc.save(params(null, "notify-off", steps(), "false"), true);
        JSONObject run = svc.run(p.getString("id"), "bob", true);
        assertEquals("FAILED", run.getString("lastRunStatus"));
        assertEquals(0, sender.calls.size());
    }

    @Test
    public void notifyOnFailTrueSkipsNoticeWhenRunSucceeds() throws Exception {
        EtlPipelineService svc = new EtlPipelineService(new FakeDb(), tmp());
        RecordingSender sender = new RecordingSender();
        svc.setNoticeSender(sender);
        JSONObject p = svc.save(params(null, "notify-ok", steps(), "true"), true);
        JSONObject run = svc.run(p.getString("id"), "carol", true);
        assertEquals("SUCCESS", run.getString("lastRunStatus"));
        assertEquals(0, sender.calls.size());
    }

    @Test
    public void senderFailureDoesNotAffectRunResult() throws Exception {
        FakeDb db = new FakeDb();
        db.failOnOpen = true;
        EtlPipelineService svc = new EtlPipelineService(db, tmp());
        svc.setNoticeSender(new ThrowingSender());
        JSONObject p = svc.save(params(null, "notify-throw", steps(), "true"), true);
        JSONObject run = svc.run(p.getString("id"), "dave", true);
        assertEquals("FAILED", run.getString("lastRunStatus"));
        assertTrue(run.getString("lastRunMessage").contains("连接数据源失败"));
    }

    @Test
    public void savePersistsNotifyOnFailField() throws Exception {
        EtlPipelineService svc = new EtlPipelineService(new FakeDb(), tmp());
        JSONObject p = svc.save(params(null, "persist-notify", steps(), "true"), true);
        assertTrue(svc.get(p.getString("id")).getBooleanValue("notifyOnFail"));
        JSONObject updated = svc.save(params(p.getString("id"), "persist-notify", steps(), null), true);
        assertFalse(svc.get(updated.getString("id")).getBooleanValue("notifyOnFail"));
    }

    private static String steps() {
        return "[{\"id\":\"s1\",\"sql\":\"" + CREATE_SQL + "\"}]";
    }

    private static Map<String, String> params(String id, String name, String steps, String notifyOnFail) {
        Map<String, String> m = new HashMap<>();
        if (id != null) m.put("id", id);
        m.put("name", name);
        m.put("connectorId", "c1");
        m.put("connectorName", "SQLite");
        m.put("steps", steps);
        if (notifyOnFail != null) m.put("notifyOnFail", notifyOnFail);
        return m;
    }

    private static String tmp() throws Exception {
        return Files.createTempDirectory("w43c").resolve("etl.json").toString();
    }

    private static final class RecordingSender implements EtlNoticeSender {
        final List<String[]> calls = new ArrayList<>();

        @Override
        public void send(String title, String content, String receiver) {
            calls.add(new String[]{title, content, receiver});
        }
    }

    private static final class ThrowingSender implements EtlNoticeSender {
        @Override
        public void send(String title, String content, String receiver) {
            throw new IllegalStateException("通知通道不可用");
        }
    }

    private static final class FakeDb implements DbLinkConnectionSource {
        final List<String> executed = new ArrayList<>();
        final AtomicInteger openCount = new AtomicInteger();
        volatile boolean failOnOpen;

        public Connection open(String connectorId) throws SQLException {
            openCount.incrementAndGet();
            if (failOnOpen) throw new SQLException("数据源连接失败（测试模拟）");
            return (Connection) java.lang.reflect.Proxy.newProxyInstance(Connection.class.getClassLoader(), new Class<?>[]{Connection.class}, (p, m, a) -> {
                if ("createStatement".equals(m.getName())) {
                    return (Statement) java.lang.reflect.Proxy.newProxyInstance(Statement.class.getClassLoader(), new Class<?>[]{Statement.class}, (p2, m2, a2) -> {
                        if ("execute".equals(m2.getName())) {
                            executed.add((String) a2[0]);
                            return false;
                        }
                        if ("getUpdateCount".equals(m2.getName())) return 0;
                        if ("setQueryTimeout".equals(m2.getName())) return null;
                        return def(m2.getReturnType());
                    });
                }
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

    @Test
    public void rerunNodeFailureAlsoNotifiesWhenEnabled() throws Exception {
        // Wave44：单节点重跑失败同样触发 notifyOnFail 通知
        FakeDb db = new FakeDb();
        EtlPipelineService svc = new EtlPipelineService(db, tmp());
        RecordingSender sender = new RecordingSender();
        svc.setNoticeSender(sender);
        JSONObject p = svc.save(params(null, "rerun-notify", steps(), "true"), true);
        svc.run(p.getString("id"), "alice", true);
        db.failOnOpen = true;
        JSONObject out = svc.rerunNode(p.getString("id"), "s1", "dave", true);
        assertEquals("FAILED", out.getString("lastRunStatus"));
        assertEquals(1, sender.calls.size());
        assertTrue(sender.calls.get(0)[0].contains("失败"));
        assertTrue(sender.calls.get(0)[1].contains("重跑节点失败"));
        assertTrue(sender.calls.get(0)[1].contains("dave"));
    }
}
