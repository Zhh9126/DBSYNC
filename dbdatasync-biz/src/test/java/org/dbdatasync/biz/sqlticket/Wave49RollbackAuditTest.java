package org.dbdatasync.biz.sqlticket;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import org.dbdatasync.biz.auditlog.AuditQueryService;
import org.dbdatasync.biz.auditlog.OperationRecorder;
import org.dbdatasync.biz.dblink.DbLinkConnectionSource;
import org.junit.Test;

import java.io.IOException;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Wave49-B：回滚执行审计接入（source=ROLLBACK 埋点写入、成功/部分失败/连接失败状态、
 * 未注入记录器回归、审计查询中心按 ROLLBACK 来源过滤）。
 */
public class Wave49RollbackAuditTest {

    @Test
    public void operationRecorderSupportsRollbackSource() throws Exception {
        Path dir = Files.createTempDirectory("wave49-audit");
        Path opLog = dir.resolve("operation-logs.json");
        OperationRecorder recorder = new OperationRecorder(opLog.toString());
        recorder.record("ROLLBACK", "bob", "回滚执行", "SQL-1", "回滚 SQL 共 2 条：成功 2，失败 0，跳过语句 0", "SUCCESS");

        JSONArray arr = JSON.parseArray(new String(Files.readAllBytes(opLog), StandardCharsets.UTF_8));
        assertEquals(1, arr.size());
        JSONObject entry = arr.getJSONObject(0);
        assertEquals("ROLLBACK", entry.getString("source"));
        assertEquals("bob", entry.getString("operator"));
        assertEquals("回滚执行", entry.getString("action"));
        assertEquals("SQL-1", entry.getString("targetName"));
        assertEquals("SUCCESS", entry.getString("status"));
        try {
            recorder.record("UNKNOWN_SRC", "bob", "x", "y", "z", "SUCCESS");
            fail("unknown source should throw");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage().contains("不支持"));
        }
    }

    @Test
    public void rollbackSuccessRecordsAuditEntry() throws Exception {
        FakeDb db = new FakeDb();
        Path opLog = Files.createTempDirectory("wave49-audit-ok").resolve("operation-logs.json");
        SqlTicketService service = newService(db, opLog);
        SqlTicket t = executedUpdateTicket(service, "UPDATE t_user SET status = 1 WHERE id = 101");

        JSONObject result = service.rollbackBySnapshot(t.getId(), "bob", true, true);

        assertTrue(result.getBooleanValue("executed"));
        JSONArray arr = readArray(opLog);
        assertEquals(1, arr.size());
        JSONObject entry = arr.getJSONObject(0);
        assertEquals("ROLLBACK", entry.getString("source"));
        assertEquals("bob", entry.getString("operator"));
        assertEquals("回滚执行", entry.getString("action"));
        assertEquals(t.getId(), entry.getString("targetName"));
        assertEquals("SUCCESS", entry.getString("status"));
        assertTrue(entry.getString("detail").contains("成功 2"));
        assertTrue(entry.getString("detail").contains("失败 0"));
    }

    @Test
    public void partialFailureRecordsFailedAudit() throws Exception {
        FakeDb db = new FakeDb();
        db.failUpdateAt = 2;
        Path opLog = Files.createTempDirectory("wave49-audit-part").resolve("operation-logs.json");
        SqlTicketService service = newService(db, opLog);
        SqlTicket t = executedUpdateTicket(service, "UPDATE t_user SET status = 1 WHERE id = 101");

        JSONObject result = service.rollbackBySnapshot(t.getId(), "bob", true, true);

        assertTrue(result.getBooleanValue("executed"));
        assertEquals(1, result.getIntValue("totalFail"));
        JSONArray arr = readArray(opLog);
        assertEquals(1, arr.size());
        JSONObject entry = arr.getJSONObject(0);
        assertEquals("FAILED", entry.getString("status"));
        assertTrue(entry.getString("detail").contains("失败 1"));
    }

    @Test
    public void connectionOpenFailureRecordsFailedAudit() throws Exception {
        FakeDb db = new FakeDb();
        db.openFailure = new SQLException("open-boom");
        Path opLog = Files.createTempDirectory("wave49-audit-conn").resolve("operation-logs.json");
        SqlTicketService service = newService(db, opLog);
        SqlTicket t = executedUpdateTicket(service, "UPDATE t_user SET status = 1 WHERE id = 101");

        JSONObject result = service.rollbackBySnapshot(t.getId(), "bob", true, true);

        assertFalse(result.getBooleanValue("executed"));
        JSONArray arr = readArray(opLog);
        assertEquals(1, arr.size());
        JSONObject entry = arr.getJSONObject(0);
        assertEquals("ROLLBACK", entry.getString("source"));
        assertEquals("FAILED", entry.getString("status"));
        assertTrue(entry.getString("detail").contains("回滚连接打开失败"));
        assertTrue(entry.getString("detail").contains("open-boom"));
    }

    @Test
    public void rejectedRollbackDoesNotWriteAudit() throws Exception {
        FakeDb db = new FakeDb();
        Path opLog = Files.createTempDirectory("wave49-audit-rej").resolve("operation-logs.json");
        SqlTicketService service = newService(db, opLog);
        SqlTicket t = executedUpdateTicket(service, "UPDATE t_user SET status = 1 WHERE id = 101");
        try {
            service.rollbackBySnapshot(t.getId(), "bob", true, false);
            fail("unconfirmed rollback should throw");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage().contains("需确认"));
        }
        assertFalse(Files.exists(opLog));
    }

    @Test
    public void noRecorderInjectedStillRollsBack() throws Exception {
        FakeDb db = new FakeDb();
        Path dir = Files.createTempDirectory("wave49-audit-none");
        SqlTicketService service = new SqlTicketService(db, dir.resolve("tickets.json").toString(),
                dir.resolve("snapshots").toString());
        db.snapshotDir = dir.resolve("snapshots");
        SqlTicket t = executedUpdateTicket(service, "UPDATE t_user SET status = 1 WHERE id = 101");
        JSONObject result = service.rollbackBySnapshot(t.getId(), "bob", true, true);
        assertTrue(result.getBooleanValue("executed"));
        assertEquals(2, result.getIntValue("totalOk"));
    }

    @Test
    public void auditQueryFiltersRollbackSource() throws Exception {
        Path dir = Files.createTempDirectory("wave49-query");
        Path opLog = dir.resolve("operation-logs.json");
        OperationRecorder recorder = new OperationRecorder(opLog.toString());
        recorder.record("ROLLBACK", "bob", "回滚执行", "SQL-9", "回滚 SQL 共 1 条：成功 1，失败 0，跳过语句 0", "SUCCESS");
        recorder.record("LOGIN", "admin", "登录", "admin", "登录成功", "SUCCESS");

        AuditQueryService audit = new AuditQueryService(
                dir.resolve("no-runs.json").toString(), dir.resolve("no-tickets.json").toString(), opLog.toString());

        Map<String, String> p = new HashMap<String, String>();
        p.put("source", "ROLLBACK");
        List<JSONObject> rollbackOnly = audit.query(p);
        assertEquals(1, rollbackOnly.size());
        assertEquals("ROLLBACK", rollbackOnly.get(0).getString("source"));
        assertEquals("SQL-9", rollbackOnly.get(0).getString("targetName"));
        assertNotNull(rollbackOnly.get(0).getString("time"));

        Map<String, String> login = new HashMap<String, String>();
        login.put("source", "LOGIN");
        List<JSONObject> loginOnly = audit.query(login);
        assertEquals(1, loginOnly.size());
        assertEquals("LOGIN", loginOnly.get(0).getString("source"));

        List<JSONObject> all = audit.query(new HashMap<String, String>());
        assertEquals(2, all.size());
    }

    /* ---------------- 工具与 FakeDb（模式参照 Wave47RollbackExecuteTest） ---------------- */

    private static JSONArray readArray(Path file) throws IOException {
        return JSON.parseArray(new String(Files.readAllBytes(file), StandardCharsets.UTF_8));
    }

    private static SqlTicketService newService(FakeDb db, Path opLog) throws IOException {
        Path dir = Files.createTempDirectory("wave49-rollback");
        db.snapshotDir = dir.resolve("snapshots");
        SqlTicketService service = new SqlTicketService(db, dir.resolve("tickets.json").toString(),
                db.snapshotDir.toString());
        service.setOperationRecorder(new OperationRecorder(opLog.toString()));
        return service;
    }

    private static SqlTicket executedUpdateTicket(SqlTicketService service, String sql) {
        SqlTicket t = service.submit("回滚审计验证", "c1", "MySQL-主库", "dbsync", sql, "alice", true);
        service.approve(t.getId(), "bob", "ok", true);
        service.execute(t.getId(), "bob", true);
        return t;
    }

    private static final class FakeDb implements DbLinkConnectionSource {
        final List<String> snapshots = new ArrayList<String>();
        final List<String> executed = new ArrayList<String>();
        final List<String> rollback = new ArrayList<String>();
        Path snapshotDir;
        SQLException openFailure;
        int openCount = 0;
        int failUpdateAt = -1;
        int updateCount = 2;

        private static final String[] COLUMNS = {"id", "name", "status"};
        private static final Object[][] DATA = {
                {101, "alice", 1},
                {102, "bob", 0}
        };

        @Override
        public Connection open(String connectorId) throws SQLException {
            openCount++;
            if (openFailure != null && openCount > 1) {
                throw openFailure;
            }
            return (Connection) Proxy.newProxyInstance(Connection.class.getClassLoader(),
                    new Class<?>[]{Connection.class}, new InvocationHandler() {
                        @Override
                        public Object invoke(Object proxy, Method method, Object[] args) {
                            if ("createStatement".equals(method.getName())) {
                                return statement();
                            }
                            return defaultValue(method.getReturnType());
                        }
                    });
        }

        private Statement statement() {
            return (Statement) Proxy.newProxyInstance(Statement.class.getClassLoader(),
                    new Class<?>[]{Statement.class}, new InvocationHandler() {
                        @Override
                        public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
                            String name = method.getName();
                            if ("execute".equals(name)) {
                                executed.add((String) args[0]);
                                return false;
                            }
                            if ("executeQuery".equals(name)) {
                                snapshots.add((String) args[0]);
                                return resultSet();
                            }
                            if ("executeUpdate".equals(name)) {
                                rollback.add((String) args[0]);
                                if (failUpdateAt == rollback.size()) {
                                    throw new SQLException("update-boom");
                                }
                                return 1;
                            }
                            if ("getUpdateCount".equals(name)) {
                                return updateCount;
                            }
                            return defaultValue(method.getReturnType());
                        }
                    });
        }

        private ResultSet resultSet() {
            final int[] cursor = {0};
            return (ResultSet) Proxy.newProxyInstance(ResultSet.class.getClassLoader(),
                    new Class<?>[]{ResultSet.class}, new InvocationHandler() {
                        @Override
                        public Object invoke(Object proxy, Method method, Object[] args) {
                            String name = method.getName();
                            if ("next".equals(name)) {
                                cursor[0]++;
                                return cursor[0] <= DATA.length;
                            }
                            if ("getMetaData".equals(name)) {
                                return metaData();
                            }
                            if ("getObject".equals(name) || "getString".equals(name)) {
                                Object value = DATA[cursor[0] - 1][(Integer) args[0] - 1];
                                return "getString".equals(name) && value != null ? String.valueOf(value) : value;
                            }
                            return defaultValue(method.getReturnType());
                        }
                    });
        }

        private ResultSetMetaData metaData() {
            return (ResultSetMetaData) Proxy.newProxyInstance(ResultSetMetaData.class.getClassLoader(),
                    new Class<?>[]{ResultSetMetaData.class}, new InvocationHandler() {
                        @Override
                        public Object invoke(Object proxy, Method method, Object[] args) {
                            String name = method.getName();
                            if ("getColumnCount".equals(name)) {
                                return COLUMNS.length;
                            }
                            if ("getColumnLabel".equals(name) || "getColumnName".equals(name)) {
                                return COLUMNS[(Integer) args[0] - 1];
                            }
                            return defaultValue(method.getReturnType());
                        }
                    });
        }
    }

    private static Object defaultValue(Class<?> type) {
        if (type == boolean.class) {
            return Boolean.FALSE;
        }
        if (type == int.class) {
            return 0;
        }
        if (type == long.class) {
            return 0L;
        }
        if (type == short.class) {
            return (short) 0;
        }
        if (type == byte.class) {
            return (byte) 0;
        }
        if (type == double.class) {
            return 0d;
        }
        if (type == float.class) {
            return 0f;
        }
        if (type == char.class) {
            return '\0';
        }
        return null;
    }
}
