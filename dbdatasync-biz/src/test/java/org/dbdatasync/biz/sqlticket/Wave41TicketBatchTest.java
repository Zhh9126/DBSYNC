package org.dbdatasync.biz.sqlticket;

import com.alibaba.fastjson2.JSONObject;
import org.dbdatasync.biz.dblink.DbLinkConnectionSource;
import org.junit.Test;

import java.io.IOException;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Wave41-C：SQL 工单批量执行 executeBatch 的行为测试。
 */
public class Wave41TicketBatchTest {

    @Test
    public void batchExecuteAllSuccess() throws Exception {
        FakeDb db = new FakeDb();
        SqlTicketService service = new SqlTicketService(db, newStorePath());
        SqlTicket t1 = service.submit("更新一", "c1", "MySQL-主库", "dbsync",
                "UPDATE t_user SET status = 1 WHERE id = 1", "alice", true);
        SqlTicket t2 = service.submit("查询二", "c1", "MySQL-主库", "dbsync",
                "SELECT a FROM t LIMIT 1", "alice", true);
        service.approve(t1.getId(), "bob", "ok", true);
        service.approve(t2.getId(), "bob", "ok", true);

        List<JSONObject> results = service.executeBatch(" " + t1.getId() + " , " + t2.getId() + " ", "bob", true);

        assertEquals(2, results.size());
        assertEquals(t1.getId(), results.get(0).getString("id"));
        assertTrue(results.get(0).getBooleanValue("success"));
        assertEquals("已执行", results.get(0).getString("message"));
        assertEquals(t2.getId(), results.get(1).getString("id"));
        assertTrue(results.get(1).getBooleanValue("success"));
        assertEquals("已执行", results.get(1).getString("message"));
        assertEquals(2, db.executed.size());
        assertEquals(SqlTicketService.STATUS_EXECUTED, service.get(t1.getId()).getStatus());
        assertEquals(SqlTicketService.STATUS_EXECUTED, service.get(t2.getId()).getStatus());
        assertEquals("bob", service.get(t1.getId()).getExecutor());
    }

    @Test
    public void batchExecuteRejectsBlankIds() throws Exception {
        SqlTicketService service = new SqlTicketService(new FakeDb(), newStorePath());
        String[] blanks = {null, "", "   ", " , , "};
        for (String ids : blanks) {
            try {
                service.executeBatch(ids, "bob", true);
                fail("blank ids should be rejected: " + ids);
            } catch (IllegalArgumentException expected) {
                assertEquals("请选择要执行的工单", expected.getMessage());
            }
        }
    }

    @Test
    public void batchExecutePartiallyFailsContinues() throws Exception {
        FakeDb db = new FakeDb();
        SqlTicketService service = new SqlTicketService(db, newStorePath());
        SqlTicket t1 = service.submit("查询一", "c1", "n", "d", "SELECT a FROM t LIMIT 1", "alice", true);
        service.approve(t1.getId(), "bob", "ok", true);

        List<JSONObject> results = service.executeBatch("SQL-NOT-EXISTS," + t1.getId(), "bob", true);

        assertEquals(2, results.size());
        assertEquals("SQL-NOT-EXISTS", results.get(0).getString("id"));
        assertFalse(results.get(0).getBooleanValue("success"));
        assertTrue(results.get(0).getString("message").contains("工单不存在"));
        assertEquals(t1.getId(), results.get(1).getString("id"));
        assertTrue(results.get(1).getBooleanValue("success"));
        assertEquals("已执行", results.get(1).getString("message"));
        assertEquals(1, db.executed.size());
        assertEquals(SqlTicketService.STATUS_EXECUTED, service.get(t1.getId()).getStatus());
    }

    @Test
    public void batchExecuteRequiresOperateRole() throws Exception {
        FakeDb db = new FakeDb();
        SqlTicketService service = new SqlTicketService(db, newStorePath());
        SqlTicket t1 = service.submit("查询一", "c1", "n", "d", "SELECT a FROM t LIMIT 1", "alice", true);
        service.approve(t1.getId(), "bob", "ok", true);
        try {
            service.executeBatch(t1.getId(), "bob", false);
            fail("viewer should not batch execute");
        } catch (SecurityException expected) {
            assertTrue(expected.getMessage().contains("只读"));
        }
        assertTrue(db.executed.isEmpty());
        assertEquals(SqlTicketService.STATUS_APPROVED, service.get(t1.getId()).getStatus());
    }

    @Test
    public void batchExecuteSingleFailureDoesNotAffectOthers() throws Exception {
        FakeDb db = new FakeDb();
        db.failConnectorId = "c-bad";
        SqlTicketService service = new SqlTicketService(db, newStorePath());
        SqlTicket bad = service.submit("坏数据源", "c-bad", "n", "d", "SELECT a FROM t LIMIT 1", "alice", true);
        SqlTicket good = service.submit("好数据源", "c-ok", "n", "d", "SELECT a FROM t LIMIT 1", "alice", true);
        service.approve(bad.getId(), "bob", "ok", true);
        service.approve(good.getId(), "bob", "ok", true);

        List<JSONObject> results = service.executeBatch(bad.getId() + "," + good.getId(), "bob", true);

        assertEquals(2, results.size());
        assertEquals(bad.getId(), results.get(0).getString("id"));
        assertFalse(results.get(0).getBooleanValue("success"));
        assertTrue(results.get(0).getString("message").contains("open-boom"));
        assertEquals(good.getId(), results.get(1).getString("id"));
        assertTrue(results.get(1).getBooleanValue("success"));
        assertEquals("已执行", results.get(1).getString("message"));
        assertEquals(SqlTicketService.STATUS_FAILED, service.get(bad.getId()).getStatus());
        assertEquals(SqlTicketService.STATUS_EXECUTED, service.get(good.getId()).getStatus());
        assertEquals(1, db.executed.size());
    }

    private static String newStorePath() throws IOException {
        Path dir = Files.createTempDirectory("wave41-batch");
        return dir.resolve("tickets.json").toString();
    }

    private static final class FakeDb implements DbLinkConnectionSource {
        final List<String> executed = new ArrayList<String>();
        SQLException failOnOpen;
        SQLException failOnExecute;
        String failConnectorId;
        int updateCount = 3;
        boolean hasResultSet = false;
        int rows = 0;

        @Override
        public Connection open(String connectorId) throws SQLException {
            if (failOnOpen != null) {
                throw failOnOpen;
            }
            if (failConnectorId != null && failConnectorId.equals(connectorId)) {
                throw new SQLException("open-boom");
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
                                if (failOnExecute != null) {
                                    throw failOnExecute;
                                }
                                return hasResultSet;
                            }
                            if ("getUpdateCount".equals(name)) {
                                return updateCount;
                            }
                            if ("getResultSet".equals(name)) {
                                return resultSet();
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
                            if ("next".equals(method.getName())) {
                                cursor[0]++;
                                return cursor[0] <= rows;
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
