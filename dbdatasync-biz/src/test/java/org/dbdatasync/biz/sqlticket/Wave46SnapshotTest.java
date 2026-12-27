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
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Wave46-B：SQL 工单执行前快照 snapshotBeforeExecute 的行为测试（FakeDb Proxy 触库）。
 */
public class Wave46SnapshotTest {

    @Test
    public void executeUpdateTicketWritesSnapshot() throws Exception {
        FakeDb db = new FakeDb();
        SqlTicketService service = newService(db);
        SqlTicket t = service.submit("更新用户", "c1", "MySQL-主库", "dbsync",
                "UPDATE t_user SET status = 1 WHERE id = 101", "alice", true);
        service.approve(t.getId(), "bob", "ok", true);

        SqlTicket executed = service.execute(t.getId(), "bob", true);

        assertEquals(SqlTicketService.STATUS_EXECUTED, executed.getStatus());
        assertEquals("执行成功：影响 2 行", executed.getExecuteMessage());
        assertEquals(1, db.snapshots.size());
        assertEquals("SELECT * FROM t_user WHERE id = 101", db.snapshots.get(0));
        assertEquals(1, db.executed.size());
        assertEquals("UPDATE t_user SET status = 1 WHERE id = 101", db.executed.get(0));

        Path file = db.snapshotDir.resolve(t.getId() + ".json");
        assertTrue(Files.exists(file));
        JSONObject snapshot = readSnapshot(file);
        assertEquals(t.getId(), snapshot.getString("ticketId"));
        assertNotNull(snapshot.getString("snapshotAt"));
        JSONArray statements = snapshot.getJSONArray("statements");
        assertEquals(1, statements.size());
        JSONObject item = statements.getJSONObject(0);
        assertEquals(1, item.getIntValue("index"));
        assertEquals("UPDATE t_user SET status = 1 WHERE id = 101", item.getString("statement"));
        assertEquals("t_user", item.getString("table"));
        assertEquals(2, item.getIntValue("rowCount"));
        List<String> columns = item.getJSONArray("columns").toJavaList(String.class);
        assertEquals(Arrays.asList("id", "name", "status"), columns);
        JSONArray rows = item.getJSONArray("rows");
        assertEquals(2, rows.size());
        assertEquals(3, rows.getJSONArray(0).size());
        assertEquals("101", rows.getJSONArray(0).getString(0));
        assertEquals("alice", rows.getJSONArray(0).getString(1));
        assertEquals("1", rows.getJSONArray(0).getString(2));
        assertEquals("102", rows.getJSONArray(1).getString(0));
        assertTrue(item.getString("note").contains("快照"));
    }

    @Test
    public void snapshotFailureDoesNotBlockExecute() throws Exception {
        FakeDb db = new FakeDb();
        db.snapshotFailure = new SQLException("select-boom");
        SqlTicketService service = newService(db);
        SqlTicket t = service.submit("清理日志", "c1", "MySQL-主库", "dbsync",
                "DELETE FROM t_log WHERE day = '2026-01-01'", "alice", true);
        service.approve(t.getId(), "bob", "ok", true);

        SqlTicket executed = service.execute(t.getId(), "bob", true);

        assertEquals(SqlTicketService.STATUS_EXECUTED, executed.getStatus());
        assertTrue(executed.getExecuteMessage().contains("执行成功"));
        assertEquals(1, db.executed.size());
        Path file = db.snapshotDir.resolve(t.getId() + ".json");
        assertTrue(Files.exists(file));
        JSONObject snapshot = readSnapshot(file);
        JSONArray statements = snapshot.getJSONArray("statements");
        assertEquals(1, statements.size());
        JSONObject item = statements.getJSONObject(0);
        assertEquals("t_log", item.getString("table"));
        assertEquals(0, item.getIntValue("rowCount"));
        assertTrue(item.getString("note").contains("select-boom"));
        assertEquals(SqlTicketService.STATUS_EXECUTED, service.get(t.getId()).getStatus());
    }

    @Test
    public void getSnapshotReadsBackWrittenFile() throws Exception {
        FakeDb db = new FakeDb();
        SqlTicketService service = newService(db);
        SqlTicket t = service.submit("更新用户", "c1", "MySQL-主库", "dbsync",
                "UPDATE t_user SET status = 2 WHERE id = 101", "alice", true);
        service.approve(t.getId(), "bob", "ok", true);
        service.execute(t.getId(), "bob", true);

        JSONObject snapshot = service.getSnapshot(t.getId());

        assertEquals(t.getId(), snapshot.getString("ticketId"));
        assertNotNull(snapshot.getString("snapshotAt"));
        JSONObject item = snapshot.getJSONArray("statements").getJSONObject(0);
        assertEquals("t_user", item.getString("table"));
        assertEquals(2, item.getIntValue("rowCount"));
        assertEquals(3, item.getJSONArray("columns").size());
        assertEquals(2, item.getJSONArray("rows").size());
    }

    @Test
    public void getSnapshotMissingThrows() throws Exception {
        SqlTicketService service = newService(new FakeDb());
        try {
            service.getSnapshot("SQL-NOT-EXISTS");
            fail("missing snapshot should throw");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage().contains("快照不存在"));
        }
        try {
            service.getSnapshot("../evil");
            fail("illegal snapshot id should throw");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage().contains("快照不存在"));
        }
    }

    @Test
    public void pureSelectTicketWritesNoSnapshot() throws Exception {
        FakeDb db = new FakeDb();
        SqlTicketService service = newService(db);
        SqlTicket t = service.submit("查询", "c1", "MySQL-主库", "dbsync",
                "SELECT * FROM t_user WHERE id = 1", "alice", true);
        service.approve(t.getId(), "bob", "ok", true);

        SqlTicket executed = service.execute(t.getId(), "bob", true);

        assertEquals(SqlTicketService.STATUS_EXECUTED, executed.getStatus());
        assertTrue(db.snapshots.isEmpty());
        assertFalse(Files.exists(db.snapshotDir.resolve(t.getId() + ".json")));
        assertFalse(Files.exists(db.snapshotDir));
    }

    private static JSONObject readSnapshot(Path file) throws IOException {
        return JSON.parseObject(new String(Files.readAllBytes(file), StandardCharsets.UTF_8));
    }

    private static SqlTicketService newService(FakeDb db) throws IOException {
        Path dir = Files.createTempDirectory("wave46-snapshot");
        db.snapshotDir = dir.resolve("snapshots");
        return new SqlTicketService(db, dir.resolve("tickets.json").toString(), db.snapshotDir.toString());
    }

    private static final class FakeDb implements DbLinkConnectionSource {
        final List<String> snapshots = new ArrayList<String>();
        final List<String> executed = new ArrayList<String>();
        Path snapshotDir;
        SQLException snapshotFailure;
        int updateCount = 2;

        private static final String[] COLUMNS = {"id", "name", "status"};
        private static final Object[][] DATA = {
                {101, "alice", 1},
                {102, "bob", 0}
        };

        @Override
        public Connection open(String connectorId) throws SQLException {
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
                                if (snapshotFailure != null) {
                                    throw snapshotFailure;
                                }
                                return resultSet();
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
