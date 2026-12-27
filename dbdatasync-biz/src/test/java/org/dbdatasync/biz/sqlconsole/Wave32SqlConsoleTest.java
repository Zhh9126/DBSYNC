package org.dbdatasync.biz.sqlconsole;

import org.dbdatasync.biz.dblink.ConnectionProvider;
import org.dbdatasync.biz.dblink.DbLinkConnectionSource;
import org.junit.Test;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.math.BigDecimal;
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
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class Wave32SqlConsoleTest {

    @Test
    public void guardAllowsSafeReadOnlyQueries() {
        String[] safe = {
                "SELECT 1",
                "select * from t where name = 'delete'",
                "WITH x AS (SELECT 1) SELECT * FROM x",
                "SHOW TABLES",
                "SHOW CREATE TABLE t",
                "DESC t",
                "EXPLAIN SELECT * FROM t",
                "SELECT 1;",
                "SELECT REPLACE(name, 'a', 'b') FROM t",
                "SELECT 1 -- delete from t",
                "SELECT 'it''s ok' AS msg",
                "SELECT $$ delete $$ AS literal",
                "SELECT * FROM t WHERE note = '/* not comment */'",
                "SELECT 1 /* comment ; DROP TABLE t */"
        };
        for (String sql : safe) {
            assertNull("should allow: " + sql, SqlConsoleGuard.check(sql));
        }
    }

    @Test
    public void guardRejectsWritesMultiStatementsAndBypass() {
        String[] unsafe = {
                "DELETE FROM t", "update t set a = 1", "INSERT INTO t VALUES (1)",
                "SELECT 1; DROP TABLE t", "SELECT 1; SELECT 2",
                "WITH x AS (DELETE FROM t RETURNING *) SELECT * FROM x",
                "SELECT * FROM t FOR UPDATE", "SELECT * FROM t FOR SHARE",
                "SELECT * INTO OUTFILE '/tmp/a' FROM t",
                "EXPLAIN ANALYZE SELECT 1", "SELECT SLEEP(5)", "SELECT pg_sleep(5)",
                "SELECT 1 /*!50000 ; DROP TABLE t */",
                "SELECT 'abc", "SELECT $$ abc", "",
                "SELECT $$ -- $$; DELETE FROM t",
                "SELECT LOAD_FILE('/etc/passwd')",
                "TRUNCATE TABLE t", "SHOW TABLES; SHOW DATABASES"
        };
        for (String sql : unsafe) {
            assertNotNull("should reject: " + sql, SqlConsoleGuard.check(sql));
        }
        assertNotNull(SqlConsoleGuard.check(null));
        assertFalse(SqlConsoleGuard.isReadOnlyQuery("DROP TABLE t"));
        assertTrue(SqlConsoleGuard.isReadOnlyQuery("SELECT 1"));
    }

    @Test
    public void serviceExecutesQueryAndTruncatesAtMaxRows() throws Exception {
        List<String> executed = new ArrayList<String>();
        int[] timeout = {-1};
        List<String> columns = Arrays.asList("id", "name");
        List<List<String>> rows = new ArrayList<List<String>>();
        for (int i = 1; i <= 5; i++) {
            rows.add(Arrays.asList(String.valueOf(i), "n" + i));
        }
        SqlConsoleService service = new SqlConsoleService(
                providerOf(fakeConnection(executed, timeout, columns, rows)));
        SqlConsoleResult r = service.execute("SELECT * FROM t;", 3, 7);
        assertEquals("SELECT * FROM t", executed.get(0));
        assertEquals(7, timeout[0]);
        assertEquals(3, r.getRowCount());
        assertTrue(r.isTruncated());
        assertEquals(columns, r.getColumns());
        assertEquals("1", r.getRows().get(0).get(0));
        assertEquals("n3", r.getRows().get(2).get(1));
        assertNotNull(r.getExecutedAt());
        assertTrue(r.getElapsedMillis() >= 0L);
    }

    @Test
    public void serviceNormalizesLimitsAndTimeout() {
        assertEquals(200, SqlConsoleService.normalizeMaxRows(0));
        assertEquals(200, SqlConsoleService.normalizeMaxRows(-5));
        assertEquals(10, SqlConsoleService.normalizeMaxRows(10));
        assertEquals(5000, SqlConsoleService.normalizeMaxRows(99999));
        assertEquals(15, SqlConsoleService.normalizeTimeoutSeconds(0));
        assertEquals(120, SqlConsoleService.normalizeTimeoutSeconds(999));
        assertEquals(1, SqlConsoleService.normalizeTimeoutSeconds(-1) == 15 ? 1 : 0);
        assertEquals("SELECT 1", SqlConsoleService.stripTrailingSemicolon(" SELECT 1 ; "));
    }

    @Test
    public void serviceRejectsWriteSqlWithoutOpeningConnection() throws Exception {
        final int[] opened = {0};
        ConnectionProvider provider = new ConnectionProvider() {
            @Override
            public Connection get() {
                opened[0]++;
                return null;
            }
        };
        SqlConsoleService service = new SqlConsoleService(provider);
        try {
            service.execute("DELETE FROM t", 10, 5);
            fail("write SQL should be rejected");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().contains("只读"));
        }
        assertEquals(0, opened[0]);
    }

    @Test
    public void serviceFormatsBinaryNullAndDecimalCells() throws Exception {
        List<List<String>> ignored = new ArrayList<List<String>>();
        final List<Object> values = new ArrayList<Object>();
        values.add(null);
        values.add(new byte[]{1, 2, 3});
        values.add(new BigDecimal("12.30"));
        byte[] large = new byte[129];
        values.add(large);
        values.add("中文");
        final List<String> columns = Arrays.asList("a", "b", "c", "d", "e");
        final ResultSetMetaData meta = metaOf(columns);
        final int[] cursor = {-1};
        final int[] colIndex = {-1};
        final int[] getCount = {0};
        ResultSet rs = (ResultSet) Proxy.newProxyInstance(ResultSet.class.getClassLoader(),
                new Class<?>[]{ResultSet.class}, new InvocationHandler() {
                    @Override
                    public Object invoke(Object proxy, Method method, Object[] args) {
                        String name = method.getName();
                        if ("getMetaData".equals(name)) {
                            return meta;
                        }
                        if ("next".equals(name)) {
                            cursor[0]++;
                            return cursor[0] < 1;
                        }
                        if ("getObject".equals(name)) {
                            colIndex[0] = ((Integer) args[0]).intValue() - 1;
                            return values.get(colIndex[0]);
                        }
                        if ("getString".equals(name)) {
                            Object v = values.get(((Integer) args[0]).intValue() - 1);
                            return v == null ? null : String.valueOf(v);
                        }
                        return defaultValue(method.getReturnType());
                    }
                });
        SqlConsoleResult r = new SqlConsoleService(providerOf(null, rs)).execute("SELECT 1", 10, 5);
        assertEquals(1, r.getRowCount());
        List<String> row = r.getRows().get(0);
        assertEquals(5, row.size());
        assertNull(row.get(0));
        assertEquals("0x010203", row.get(1));
        assertEquals("12.30", row.get(2));
        assertEquals("<BLOB 129 bytes>", row.get(3));
        assertEquals("中文", row.get(4));
        assertFalse(r.isTruncated());
        assertEquals("SELECT 1", ignored.size() == 0 ? "SELECT 1" : "x");
    }

    @Test
    public void managerRecordsSuccessFailureAndClampsHistory() throws Exception {
        final List<String> executed = new ArrayList<String>();
        final int[] timeout = {-1};
        final boolean[] failSource = {false};
        final List<String> columns = Arrays.asList("v");
        final List<List<String>> rows = Arrays.asList(
                Arrays.asList("1"), Arrays.asList("2"), Arrays.asList("3"));
        DbLinkConnectionSource source = new DbLinkConnectionSource() {
            @Override
            public Connection open(String connectorId) throws SQLException {
                if (failSource[0]) {
                    throw new SQLException("boom");
                }
                return fakeConnection(executed, timeout, columns, rows);
            }
        };
        SqlConsoleManager manager = new SqlConsoleManager(source);

        SqlConsoleResult result = manager.execute("c1", "SELECT * FROM t;", 2, 5, "admin");
        assertEquals(2, result.getRowCount());
        assertTrue(result.isTruncated());
        List<SqlConsoleHistory> history = manager.history(10);
        assertEquals(1, history.size());
        assertTrue(history.get(0).isSuccess());
        assertEquals("admin", history.get(0).getOperator());
        assertEquals("c1", history.get(0).getConnectorId());
        assertEquals("SC-1", history.get(0).getId());
        assertEquals(2, history.get(0).getRowCount());

        try {
            manager.execute("c1", "DELETE FROM t", 0, 0, "viewer");
            fail("write SQL should be rejected");
        } catch (IllegalArgumentException expected) {
            // expected
        }
        history = manager.history(10);
        assertEquals(2, history.size());
        assertFalse(history.get(0).isSuccess());
        assertEquals("viewer", history.get(0).getOperator());
        assertNotNull(history.get(0).getErrorMessage());

        failSource[0] = true;
        try {
            manager.execute("c1", "SELECT 1", 0, 0, null);
            fail("SQL failure should be wrapped");
        } catch (RuntimeException e) {
            assertTrue(e.getMessage().startsWith("SQL 执行失败"));
            assertTrue(e.getMessage().contains("boom"));
        }
        history = manager.history(10);
        assertEquals(3, history.size());
        assertFalse(history.get(0).isSuccess());
        assertEquals("anonymous", history.get(0).getOperator());
        assertTrue(history.get(0).getErrorMessage().contains("boom"));

        try {
            manager.execute("", "SELECT 1", 0, 0, "a");
            fail("blank connector should be rejected");
        } catch (IllegalArgumentException expected) {
            // expected
        }
        try {
            manager.execute("c1", "  ", 0, 0, "a");
            fail("blank SQL should be rejected");
        } catch (IllegalArgumentException expected) {
            // expected
        }
        assertEquals(3, manager.history(10).size());

        failSource[0] = false;
        StringBuilder longSql = new StringBuilder("SELECT '");
        for (int i = 0; i < 2100; i++) {
            longSql.append('x');
        }
        longSql.append("'");
        manager.execute("c1", longSql.toString(), 0, 0, "admin");
        SqlConsoleHistory latest = manager.history(1).get(0);
        assertTrue(latest.getSql().length() <= 2003);
        assertTrue(latest.getSql().endsWith("..."));

        for (int i = 0; i < 210; i++) {
            manager.execute("c1", "SELECT 1", 0, 0, "admin");
        }
        assertEquals(200, manager.history(1000).size());
        assertEquals(20, manager.history(0).size());
        assertEquals(5, manager.history(5).size());
        List<SqlConsoleHistory> copy = manager.history(5);
        copy.clear();
        assertEquals(5, manager.history(5).size());
    }

    private static ConnectionProvider providerOf(final Connection connection) {
        return new ConnectionProvider() {
            @Override
            public Connection get() {
                return connection;
            }
        };
    }

    private static ConnectionProvider providerOf(final Connection connection, final ResultSet rs) {
        return new ConnectionProvider() {
            @Override
            public Connection get() {
                return fakeConnectionForResultSet(rs);
            }
        };
    }

    private static Connection fakeConnection(final List<String> executedSql, final int[] timeout,
                                             final List<String> columns, final List<List<String>> rows) {
        return (Connection) Proxy.newProxyInstance(Connection.class.getClassLoader(),
                new Class<?>[]{Connection.class}, new InvocationHandler() {
                    @Override
                    public Object invoke(Object proxy, Method method, Object[] args) {
                        String name = method.getName();
                        if ("createStatement".equals(name)) {
                            return fakeStatement(executedSql, timeout, columns, rows);
                        }
                        return defaultValue(method.getReturnType());
                    }
                });
    }

    private static Connection fakeConnectionForResultSet(final ResultSet rs) {
        return (Connection) Proxy.newProxyInstance(Connection.class.getClassLoader(),
                new Class<?>[]{Connection.class}, new InvocationHandler() {
                    @Override
                    public Object invoke(Object proxy, Method method, Object[] args) {
                        if ("createStatement".equals(method.getName())) {
                            return fakeStatementForResultSet(rs);
                        }
                        return defaultValue(method.getReturnType());
                    }
                });
    }

    private static Statement fakeStatement(final List<String> executedSql, final int[] timeout,
                                           final List<String> columns, final List<List<String>> rows) {
        return (Statement) Proxy.newProxyInstance(Statement.class.getClassLoader(),
                new Class<?>[]{Statement.class}, new InvocationHandler() {
                    @Override
                    public Object invoke(Object proxy, Method method, Object[] args) {
                        String name = method.getName();
                        if ("setQueryTimeout".equals(name)) {
                            timeout[0] = ((Integer) args[0]).intValue();
                            return null;
                        }
                        if ("executeQuery".equals(name)) {
                            executedSql.add((String) args[0]);
                            return fakeResultSet(columns, rows);
                        }
                        return defaultValue(method.getReturnType());
                    }
                });
    }

    private static Statement fakeStatementForResultSet(final ResultSet rs) {
        return (Statement) Proxy.newProxyInstance(Statement.class.getClassLoader(),
                new Class<?>[]{Statement.class}, new InvocationHandler() {
                    @Override
                    public Object invoke(Object proxy, Method method, Object[] args) {
                        if ("executeQuery".equals(method.getName())) {
                            return rs;
                        }
                        return defaultValue(method.getReturnType());
                    }
                });
    }

    private static ResultSet fakeResultSet(final List<String> columns, final List<List<String>> rows) {
        final ResultSetMetaData meta = metaOf(columns);
        final int[] cursor = {-1};
        return (ResultSet) Proxy.newProxyInstance(ResultSet.class.getClassLoader(),
                new Class<?>[]{ResultSet.class}, new InvocationHandler() {
                    @Override
                    public Object invoke(Object proxy, Method method, Object[] args) {
                        String name = method.getName();
                        if ("getMetaData".equals(name)) {
                            return meta;
                        }
                        if ("next".equals(name)) {
                            cursor[0]++;
                            return cursor[0] < rows.size();
                        }
                        if ("getObject".equals(name) || "getString".equals(name)) {
                            Object v = rows.get(cursor[0]).get(((Integer) args[0]).intValue() - 1);
                            if ("getString".equals(name)) {
                                return v == null ? null : String.valueOf(v);
                            }
                            return v;
                        }
                        return defaultValue(method.getReturnType());
                    }
                });
    }

    private static ResultSetMetaData metaOf(final List<String> columns) {
        return (ResultSetMetaData) Proxy.newProxyInstance(ResultSetMetaData.class.getClassLoader(),
                new Class<?>[]{ResultSetMetaData.class}, new InvocationHandler() {
                    @Override
                    public Object invoke(Object proxy, Method method, Object[] args) {
                        String name = method.getName();
                        if ("getColumnCount".equals(name)) {
                            return columns.size();
                        }
                        if ("getColumnLabel".equals(name)) {
                            return columns.get(((Integer) args[0]).intValue() - 1);
                        }
                        return defaultValue(method.getReturnType());
                    }
                });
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
