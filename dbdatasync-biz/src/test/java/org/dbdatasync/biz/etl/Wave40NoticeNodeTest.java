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
 * Wave40-C：ETL 管道通知节点。
 */
public class Wave40NoticeNodeTest {

    private static final String CREATE_SQL = "CREATE TABLE IF NOT EXISTS T_ETL (ID INTEGER PRIMARY KEY, NAME TEXT)";

    @Test
    public void noticeNodeSendsMessageWithReceiver() throws Exception {
        FakeDb db = new FakeDb();
        EtlPipelineService svc = new EtlPipelineService(db, tmp());
        RecordingSender sender = new RecordingSender();
        svc.setNoticeSender(sender);
        String steps = "[{\"id\":\"n1\",\"type\":\"NOTICE\",\"name\":\"管道完成通知\",\"content\":\"订单汇总已完成，请查收\",\"refId\":\"ops-team\"}]";
        JSONObject p = svc.save(params(null, "notice", steps), true);
        JSONObject run = svc.run(p.getString("id"), "alice", true);
        assertEquals("SUCCESS", run.getString("lastRunStatus"));
        assertEquals(1, sender.calls.size());
        assertEquals("ETL 管道通知", sender.calls.get(0)[0]);
        assertEquals("订单汇总已完成，请查收", sender.calls.get(0)[1]);
        assertEquals("ops-team", sender.calls.get(0)[2]);
        String message = run.getJSONArray("lastRunResults").getJSONObject(0).getString("message");
        assertTrue(message.contains("通知已发送"));
        assertTrue(message.contains("ops-team"));
        // 通知节点不打开数据库连接
        assertEquals(0, db.openCount.get());
    }

    @Test
    public void noticeWithoutContentRejected() throws Exception {
        EtlPipelineService svc = new EtlPipelineService(new FakeDb(), tmp());
        try {
            svc.save(params(null, "bad-notice", "[{\"id\":\"n1\",\"type\":\"NOTICE\"}]"), true);
            fail("缺少 content 应报错");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage().contains("通知内容"));
        }
        try {
            svc.save(params(null, "too-long", "[{\"id\":\"n1\",\"type\":\"NOTICE\",\"content\":\"" + pad(501) + "\"}]"), true);
            fail("超长 content 应报错");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage().contains("500"));
        }
    }

    @Test
    public void mixedPipelineRunsInTopologicalOrder() throws Exception {
        FakeDb db = new FakeDb();
        EtlPipelineService svc = new EtlPipelineService(db, tmp());
        RecordingSender sender = new RecordingSender();
        svc.setNoticeSender(sender);
        String steps = "[{\"id\":\"a\",\"sql\":\"" + CREATE_SQL + "\"},"
                + "{\"id\":\"n\",\"type\":\"NOTICE\",\"dependsOn\":[\"a\"],\"content\":\"第一步完成\"}]";
        JSONObject p = svc.save(params(null, "mixed", steps), true);
        JSONObject run = svc.run(p.getString("id"), "bob", true);
        assertEquals("SUCCESS", run.getString("lastRunStatus"));
        assertEquals(1, db.executed.size());
        assertEquals(1, sender.calls.size());
        assertEquals("第一步完成", sender.calls.get(0)[1]);
        assertNull(sender.calls.get(0)[2]);
    }

    @Test
    public void senderFailureRetriedThenSucceeds() throws Exception {
        FlakySender sender = new FlakySender();
        EtlPipelineService svc = new EtlPipelineService(new FakeDb(), tmp());
        svc.setNoticeSender(sender);
        String steps = "[{\"id\":\"n\",\"type\":\"NOTICE\",\"content\":\"重试通知\",\"retryCount\":1}]";
        JSONObject p = svc.save(params(null, "retry-notice", steps), true);
        JSONObject run = svc.run(p.getString("id"), "carol", true);
        assertEquals("SUCCESS", run.getString("lastRunStatus"));
        assertEquals(2, sender.attempts.get());
        JSONObject result = run.getJSONArray("lastRunResults").getJSONObject(0);
        assertEquals(2, result.getIntValue("attempts"));
    }

    private static String pad(int len) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < len; i++) {
            sb.append('a');
        }
        return sb.toString();
    }

    private static Map<String, String> params(String id, String name, String steps) {
        Map<String, String> m = new HashMap<>();
        if (id != null) m.put("id", id);
        m.put("name", name);
        m.put("connectorId", "c1");
        m.put("connectorName", "SQLite");
        m.put("steps", steps);
        return m;
    }

    private static String tmp() throws Exception {
        return Files.createTempDirectory("w40c").resolve("etl.json").toString();
    }

    private static final class RecordingSender implements EtlNoticeSender {
        final List<String[]> calls = new ArrayList<>();

        @Override
        public void send(String title, String content, String receiver) {
            calls.add(new String[]{title, content, receiver});
        }
    }

    private static final class FlakySender implements EtlNoticeSender {
        final AtomicInteger attempts = new AtomicInteger();

        @Override
        public void send(String title, String content, String receiver) {
            if (attempts.incrementAndGet() == 1) {
                throw new IllegalStateException("通知通道暂不可用");
            }
        }
    }

    private static final class FakeDb implements DbLinkConnectionSource {
        final List<String> executed = new ArrayList<>();
        final AtomicInteger openCount = new AtomicInteger();

        public Connection open(String connectorId) throws SQLException {
            openCount.incrementAndGet();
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
}
