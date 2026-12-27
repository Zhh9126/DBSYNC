package org.dbdatasync.biz.sqlticket;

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
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class Wave33SqlTicketServiceTest {

    @Test
    public void submitCreatesPendingTicketAndPersists() throws Exception {
        FakeDb db = new FakeDb();
        String path = newStorePath();
        SqlTicketService service = new SqlTicketService(db, path);
        SqlTicket ticket = service.submit("修复手机号数据", "c1", "MySQL-主库", "dbsync",
                "UPDATE t_user SET phone = '13800000000' WHERE id = 1", "alice", true);
        assertNotNull(ticket.getId());
        assertTrue(ticket.getId().startsWith("SQL-"));
        assertEquals(SqlTicketService.STATUS_PENDING, ticket.getStatus());
        assertEquals("UPDATE", ticket.getSqlType());
        assertEquals("MEDIUM", ticket.getRiskLevel());
        assertEquals("alice", ticket.getSubmitter());
        assertEquals("MySQL-主库", ticket.getConnectorName());
        assertEquals("dbsync", ticket.getDatabase());
        assertNotNull(ticket.getCreatedAt());
        assertNotNull(ticket.getUpdatedAt());
        assertNotNull(ticket.getIssues());
        assertFalse(ticket.getIssues().isEmpty());
        assertTrue(db.executed.isEmpty());

        List<SqlTicket> all = service.list(null, null);
        assertEquals(1, all.size());
        assertEquals(1, service.list("PENDING", null).size());
        assertEquals(0, service.list("APPROVED", null).size());
        assertEquals(1, service.list(null, "手机号").size());
        assertEquals(1, service.list(null, "mysql").size());
        assertEquals(0, service.list(null, "not-exists").size());

        SqlTicketService reloaded = new SqlTicketService(db, path);
        assertEquals(1, reloaded.list(null, null).size());
        assertEquals(ticket.getId(), reloaded.get(ticket.getId()).getId());
    }

    @Test
    public void submitRejectsBlockedSqlAndInvalidInput() throws Exception {
        FakeDb db = new FakeDb();
        SqlTicketService service = new SqlTicketService(db, newStorePath());
        try {
            service.submit("危险变更", "c1", "MySQL", null, "UPDATE t_user SET a = 1", "alice", true);
            fail("blocked sql should be rejected");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().contains("审核未通过"));
        }
        assertTrue(service.list(null, null).isEmpty());

        expectIae(service, " ", "c1", "sql", "SELECT 1");
        expectIae(service, "t", " ", "sql", "SELECT 1");
        expectIae(service, "t", "c1", "sql", "  ");
        expectIae(service, "t", "c1", "sql", "SELECT 1; SELECT 2");
        StringBuilder tooLong = new StringBuilder("SELECT '");
        for (int i = 0; i < 20010; i++) {
            tooLong.append('x');
        }
        tooLong.append("'");
        expectIae(service, "t", "c1", "sql", tooLong.toString());
        expectIae(service, repeat("x", 101), "c1", "sql", "SELECT 1");
        expectIae(service, "t", "c1", "sql", "DELETE FROM t");
        assertTrue(db.executed.isEmpty());
    }

    @Test
    public void roleGuardsAreEnforced() throws Exception {
        FakeDb db = new FakeDb();
        SqlTicketService service = new SqlTicketService(db, newStorePath());
        try {
            service.submit("t", "c1", "n", "d", "SELECT a FROM t LIMIT 1", "alice", false);
            fail("viewer should not submit");
        } catch (SecurityException expected) {
            assertTrue(expected.getMessage().contains("只读"));
        }
        SqlTicket ticket = service.submit("t", "c1", "n", "d", "SELECT a FROM t LIMIT 1", "alice", true);
        try {
            service.approve(ticket.getId(), "bob", "ok", false);
            fail("viewer should not approve");
        } catch (SecurityException expected) {
            // expected
        }
        try {
            service.execute(ticket.getId(), "bob", false);
            fail("viewer should not execute");
        } catch (SecurityException expected) {
            // expected
        }
        try {
            service.cancel(ticket.getId(), "bob", false, false);
            fail("viewer should not cancel");
        } catch (SecurityException expected) {
            // expected
        }
        assertEquals(SqlTicketService.STATUS_PENDING, service.get(ticket.getId()).getStatus());
    }

    @Test
    public void approveRejectAndSelfApprovalAreRecorded() throws Exception {
        FakeDb db = new FakeDb();
        SqlTicketService service = new SqlTicketService(db, newStorePath());
        SqlTicket t1 = service.submit("查询一", "c1", "n", "d", "SELECT a FROM t LIMIT 1", "alice", true);
        SqlTicket approved = service.approve(t1.getId(), "bob", "确认可执行", true);
        assertEquals(SqlTicketService.STATUS_APPROVED, approved.getStatus());
        assertEquals("bob", approved.getReviewer());
        assertEquals("确认可执行", approved.getReviewComment());
        assertNotNull(approved.getReviewedAt());
        assertFalse(approved.isSelfApproved());

        try {
            service.approve(t1.getId(), "bob", "again", true);
            fail("double approve should be rejected");
        } catch (IllegalStateException expected) {
            // expected
        }

        SqlTicket t2 = service.submit("查询二", "c1", "n", "d", "SELECT a FROM t LIMIT 1", "alice", true);
        SqlTicket self = service.approve(t2.getId(), "alice", "自审通过", true);
        assertTrue(self.isSelfApproved());

        SqlTicket t3 = service.submit("危险查询", "c1", "n", "d", "SELECT a FROM t LIMIT 1", "alice", true);
        SqlTicket rejected = service.reject(t3.getId(), "bob", "缺少过滤说明", true);
        assertEquals(SqlTicketService.STATUS_REJECTED, rejected.getStatus());
        assertEquals("缺少过滤说明", rejected.getReviewComment());
        try {
            service.execute(t3.getId(), "bob", true);
            fail("rejected ticket should not execute");
        } catch (IllegalStateException expected) {
            // expected
        }
    }

    @Test
    public void executeTransitionsAndRetryOnFailure() throws Exception {
        FakeDb db = new FakeDb();
        SqlTicketService service = new SqlTicketService(db, newStorePath());
        SqlTicket ticket = service.submit("更新一列", "c1", "n", "d",
                "UPDATE t_user SET status = 1 WHERE id = 1", "alice", true);
        try {
            service.execute(ticket.getId(), "bob", true);
            fail("pending ticket should not execute");
        } catch (IllegalStateException expected) {
            // expected
        }
        service.approve(ticket.getId(), "bob", "ok", true);
        db.updateCount = 3;
        SqlTicket executed = service.execute(ticket.getId(), "bob", true);
        assertEquals(SqlTicketService.STATUS_EXECUTED, executed.getStatus());
        assertTrue(executed.isExecuteSuccess());
        assertTrue(executed.getExecuteMessage().contains("3"));
        assertEquals("bob", executed.getExecutor());
        assertNotNull(executed.getExecutedAt());
        assertEquals(1, db.executed.size());
        assertTrue(db.executed.get(0).startsWith("UPDATE t_user"));

        try {
            service.execute(ticket.getId(), "bob", true);
            fail("executed ticket should not execute again");
        } catch (IllegalStateException expected) {
            // expected
        }

        SqlTicket retry = service.submit("创建索引", "c1", "n", "d",
                "CREATE INDEX idx_user_phone ON t_user(phone)", "alice", true);
        service.approve(retry.getId(), "bob", "ok", true);
        db.failOnExecute = new SQLException("boom");
        SqlTicket failed = service.execute(retry.getId(), "bob", true);
        assertEquals(SqlTicketService.STATUS_FAILED, failed.getStatus());
        assertFalse(failed.isExecuteSuccess());
        assertTrue(failed.getExecuteMessage().contains("boom"));

        db.failOnExecute = null;
        db.updateCount = 0;
        SqlTicket retried = service.execute(retry.getId(), "bob", true);
        assertEquals(SqlTicketService.STATUS_EXECUTED, retried.getStatus());
        assertTrue(retried.isExecuteSuccess());
    }

    @Test
    public void executeSupportsQueryResultSet() throws Exception {
        FakeDb db = new FakeDb();
        SqlTicketService service = new SqlTicketService(db, newStorePath());
        SqlTicket ticket = service.submit("统计用户数", "c1", "n", "d",
                "SELECT COUNT(*) FROM t_user", "alice", true);
        assertEquals("SELECT", ticket.getSqlType());
        service.approve(ticket.getId(), "bob", "ok", true);
        db.hasResultSet = true;
        db.rows = 4;
        SqlTicket executed = service.execute(ticket.getId(), "bob", true);
        assertEquals(SqlTicketService.STATUS_EXECUTED, executed.getStatus());
        assertTrue(executed.getExecuteMessage().contains("4"));
    }

    @Test
    public void cancelRules() throws Exception {
        FakeDb db = new FakeDb();
        SqlTicketService service = new SqlTicketService(db, newStorePath());
        SqlTicket t = service.submit("查询", "c1", "n", "d", "SELECT a FROM t LIMIT 1", "alice", true);
        try {
            service.cancel(t.getId(), "bob", false, true);
            fail("non-submitter operator should not cancel");
        } catch (SecurityException expected) {
            // expected
        }
        SqlTicket cancelled = service.cancel(t.getId(), "alice", false, true);
        assertEquals(SqlTicketService.STATUS_CANCELLED, cancelled.getStatus());

        SqlTicket t2 = service.submit("查询2", "c1", "n", "d", "SELECT a FROM t LIMIT 1", "alice", true);
        SqlTicket adminCancel = service.cancel(t2.getId(), "root", true, true);
        assertEquals(SqlTicketService.STATUS_CANCELLED, adminCancel.getStatus());

        try {
            service.cancel(t2.getId(), "root", true, true);
            fail("double cancel should be rejected");
        } catch (IllegalStateException expected) {
            // expected
        }

        SqlTicket t3 = service.submit("查询3", "c1", "n", "d", "SELECT a FROM t LIMIT 1", "alice", true);
        service.approve(t3.getId(), "bob", "ok", true);
        service.execute(t3.getId(), "bob", true);
        try {
            service.cancel(t3.getId(), "root", true, true);
            fail("executed ticket should not be cancelled");
        } catch (IllegalStateException expected) {
            // expected
        }
    }

    @Test
    public void corruptStoreFileIsBackedUpAndTreatedAsEmpty() throws Exception {
        FakeDb db = new FakeDb();
        Path dir = Files.createTempDirectory("wave33-corrupt");
        Path file = dir.resolve("tickets.json");
        Files.write(file, "{not-json".getBytes(StandardCharsets.UTF_8));
        SqlTicketService service = new SqlTicketService(db, file.toString());
        assertTrue(service.list(null, null).isEmpty());
        assertTrue(Files.exists(dir.resolve("tickets.json.corrupt")));
        SqlTicket ticket = service.submit("恢复", "c1", "n", "d", "SELECT a FROM t LIMIT 1", "alice", true);
        assertEquals(1, service.list(null, null).size());
        assertEquals(ticket.getId(), service.get(ticket.getId()).getId());
    }

    @Test
    public void unknownTicketAndAuditOnlyPath() throws Exception {
        SqlTicketService service = new SqlTicketService(new FakeDb(), newStorePath());
        try {
            service.get("SQL-NOT-EXISTS");
            fail("unknown id should be rejected");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().contains("工单不存在"));
        }
        try {
            service.approve("SQL-NOT-EXISTS", "bob", "ok", true);
            fail("unknown id should be rejected");
        } catch (IllegalArgumentException expected) {
            // expected
        }
        assertFalse(service.audit("DELETE FROM t").isPassed());
        assertTrue(service.audit("SELECT id FROM t LIMIT 1").isPassed());
        assertTrue(service.list(null, null).isEmpty());
    }

    private static void expectIae(SqlTicketService service, String title, String connectorId, String dbName, String sql) {
        try {
            service.submit(title, connectorId, "n", dbName, sql, "alice", true);
            fail("expected IllegalArgumentException for " + sql);
        } catch (IllegalArgumentException expected) {
            assertNotNull(expected.getMessage());
        }
    }

    private static String repeat(String s, int n) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < n; i++) {
            sb.append(s);
        }
        return sb.toString();
    }

    private static String newStorePath() throws IOException {
        Path dir = Files.createTempDirectory("wave33-tickets");
        return dir.resolve("tickets.json").toString();
    }

    private static final class FakeDb implements DbLinkConnectionSource {
        final List<String> executed = new ArrayList<String>();
        SQLException failOnOpen;
        SQLException failOnExecute;
        int updateCount = 3;
        boolean hasResultSet = false;
        int rows = 0;

        @Override
        public Connection open(String connectorId) throws SQLException {
            if (failOnOpen != null) {
                throw failOnOpen;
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
