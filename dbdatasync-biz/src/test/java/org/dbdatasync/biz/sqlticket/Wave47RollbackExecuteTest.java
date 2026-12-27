package org.dbdatasync.biz.sqlticket;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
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
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Wave47-A：快照一键回滚执行 rollbackBySnapshot 的行为测试（FakeDb Proxy 记录 executeUpdate 的 SQL）。
 */
public class Wave47RollbackExecuteTest {

    @Test
    public void rollbackUpdateSnapshotGeneratesRowUpdates() throws Exception {
        FakeDb db = new FakeDb();
        SqlTicketService service = newService(db);
        SqlTicket t = executedUpdateTicket(service, "UPDATE t_user SET status = 1 WHERE id = 101");

        JSONObject result = service.rollbackBySnapshot(t.getId(), "bob", true, true);

        assertTrue(result.getBooleanValue("executed"));
        assertEquals(2, db.rollback.size());
        assertEquals("UPDATE t_user SET id = 101, name = 'alice', status = 1 WHERE id = 101", db.rollback.get(0));
        assertEquals("UPDATE t_user SET id = 102, name = 'bob', status = 0 WHERE id = 102", db.rollback.get(1));
        assertEquals(2, result.getIntValue("totalSql"));
        assertEquals(2, result.getIntValue("totalOk"));
        assertEquals(0, result.getIntValue("totalFail"));
        assertEquals(0, result.getIntValue("totalSkipped"));
        assertEquals("bob", result.getString("operator"));
        assertEquals(t.getId(), result.getString("ticketId"));
        assertNotNull(result.getString("rolledBackAt"));
        JSONObject stat = result.getJSONArray("statements").getJSONObject(0);
        assertEquals(1, stat.getIntValue("index"));
        assertEquals("t_user", stat.getString("table"));
        assertEquals("UPDATE", stat.getString("type"));
        assertEquals(2, stat.getIntValue("sqlCount"));
        assertEquals(2, stat.getIntValue("ok"));
        assertEquals(0, stat.getIntValue("fail"));
        assertFalse(stat.containsKey("firstError"));
        assertTrue(stat.getString("note").contains("近似主键"));
    }

    @Test
    public void rollbackDeleteSnapshotGeneratesInserts() throws Exception {
        FakeDb db = new FakeDb();
        SqlTicketService service = newService(db);
        SqlTicket t = executedUpdateTicket(service, "DELETE FROM t_log WHERE day = '2026-01-01'");

        JSONObject result = service.rollbackBySnapshot(t.getId(), "bob", true, true);

        assertTrue(result.getBooleanValue("executed"));
        assertEquals(2, db.rollback.size());
        assertEquals("INSERT INTO t_log (id, name, status) VALUES (101, 'alice', 1)", db.rollback.get(0));
        assertEquals("INSERT INTO t_log (id, name, status) VALUES (102, 'bob', 0)", db.rollback.get(1));
        assertEquals(2, result.getIntValue("totalSql"));
        assertEquals(2, result.getIntValue("totalOk"));
        JSONObject stat = result.getJSONArray("statements").getJSONObject(0);
        assertEquals("DELETE", stat.getString("type"));
        assertEquals("t_log", stat.getString("table"));
        assertEquals(2, stat.getIntValue("ok"));
    }

    @Test
    public void rollbackRequiresOperatePermission() throws Exception {
        SqlTicketService service = newService(new FakeDb());
        SqlTicket t = executedUpdateTicket(service, "UPDATE t_user SET status = 1 WHERE id = 101");
        try {
            service.rollbackBySnapshot(t.getId(), "bob", false, true);
            fail("viewer should not rollback");
        } catch (SecurityException e) {
            assertTrue(e.getMessage().contains("只读"));
        }
    }

    @Test
    public void rollbackRequiresConfirmedFlag() throws Exception {
        FakeDb db = new FakeDb();
        SqlTicketService service = newService(db);
        SqlTicket t = executedUpdateTicket(service, "UPDATE t_user SET status = 1 WHERE id = 101");
        try {
            service.rollbackBySnapshot(t.getId(), "bob", true, false);
            fail("rollback without confirm should throw");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage().contains("需确认后才可执行回滚"));
        }
        assertTrue(db.rollback.isEmpty());
    }

    @Test
    public void singleFailureContinuesOthers() throws Exception {
        FakeDb db = new FakeDb();
        db.failUpdateAt = 2;
        SqlTicketService service = newService(db);
        SqlTicket t = executedUpdateTicket(service, "UPDATE t_user SET status = 1 WHERE id = 101");

        JSONObject result = service.rollbackBySnapshot(t.getId(), "bob", true, true);

        assertTrue(result.getBooleanValue("executed"));
        assertEquals(2, db.rollback.size());
        assertEquals(2, result.getIntValue("totalSql"));
        assertEquals(1, result.getIntValue("totalOk"));
        assertEquals(1, result.getIntValue("totalFail"));
        JSONObject stat = result.getJSONArray("statements").getJSONObject(0);
        assertEquals(1, stat.getIntValue("ok"));
        assertEquals(1, stat.getIntValue("fail"));
        assertNotNull(stat.getString("firstError"));
        assertTrue(stat.getString("firstError").contains("update-boom"));
    }

    @Test
    public void rollbackMissingSnapshotThrows() throws Exception {
        SqlTicketService service = newService(new FakeDb());
        try {
            service.rollbackBySnapshot("SQL-NOT-EXISTS", "bob", true, true);
            fail("missing snapshot should throw");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage().contains("快照不存在"));
        }
    }

    @Test
    public void connectionOpenFailureReturnsNotExecuted() throws Exception {
        FakeDb db = new FakeDb();
        db.openFailure = new SQLException("open-boom");
        SqlTicketService service = newService(db);
        SqlTicket t = executedUpdateTicket(service, "UPDATE t_user SET status = 1 WHERE id = 101");

        JSONObject result = service.rollbackBySnapshot(t.getId(), "bob", true, true);

        assertFalse(result.getBooleanValue("executed"));
        assertTrue(result.getString("error").contains("open-boom"));
        assertTrue(db.rollback.isEmpty());
        assertEquals(t.getId(), result.getString("ticketId"));
        assertEquals("bob", result.getString("operator"));
        assertNotNull(result.getString("rolledBackAt"));
    }

    private static SqlTicket executedUpdateTicket(SqlTicketService service, String sql) {
        SqlTicket t = service.submit("回滚验证", "c1", "MySQL-主库", "dbsync", sql, "alice", true);
        service.approve(t.getId(), "bob", "ok", true);
        service.execute(t.getId(), "bob", true);
        return t;
    }

    private static JSONObject readSnapshot(Path file) throws IOException {
        return JSON.parseObject(new String(Files.readAllBytes(file), StandardCharsets.UTF_8));
    }

    private static SqlTicketService newService(FakeDb db) throws IOException {
        Path dir = Files.createTempDirectory("wave47-rollback");
        db.snapshotDir = dir.resolve("snapshots");
        return new SqlTicketService(db, dir.resolve("tickets.json").toString(), db.snapshotDir.toString());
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
