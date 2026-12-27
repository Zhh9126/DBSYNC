package org.dbdatasync.biz.sqloptimize;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import org.dbdatasync.biz.dblink.DbLinkConnectionSource;
import org.junit.Test;

import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Wave42-C：EXPLAIN 执行计划分析（SQL 校验、数据源校验、EXPLAIN 前缀与超时、行/列解析、指标 hints、失败容错）。
 * FakeExplainDb 用 Proxy 返回 Connection/Statement/ResultSet/ResultSetMetaData，参考 Wave35 FakeDb 模式。
 */
public class Wave42ExplainTest {

    private static SqlOptimizeService service(DbLinkConnectionSource source) {
        SqlOptimizeService svc = new SqlOptimizeService();
        svc.setConnectionSource(source);
        return svc;
    }

    private static JSONObject hintOf(JSONArray hints, String titlePart) {
        for (int i = 0; i < hints.size(); i++) {
            JSONObject h = hints.getJSONObject(i);
            if (h.getString("title").contains(titlePart)) {
                return h;
            }
        }
        return null;
    }

    @Test
    public void selectExplainParsedWithPrefixAndTimeout() {
        FakeExplainDb db = new FakeExplainDb(
                Arrays.asList("id", "select_type", "table", "type", "possible_keys", "key", "rows", "Extra"),
                Arrays.asList(
                        Arrays.asList("1", "SIMPLE", "t_user", "ref", "idx_name", "idx_name", "10", "Using where"),
                        Arrays.asList("1", "SIMPLE", "t_order", "ref", "PRIMARY", "PRIMARY", "20", "Using index")));
        JSONObject res = service(db).explain("conn-1",
                "/* join plan */ select u.id from t_user u join t_order o on o.uid = u.id where u.name = 'a'");
        assertTrue(res.getBooleanValue("executed"));
        assertEquals("conn-1", res.getString("connectorId"));
        assertEquals("select", res.getString("sqlType"));
        JSONArray columns = res.getJSONArray("columns");
        assertEquals(8, columns.size());
        assertEquals("id", columns.getString(0));
        assertEquals("Extra", columns.getString(7));
        JSONArray rows = res.getJSONArray("rows");
        assertEquals(2, rows.size());
        assertEquals("SIMPLE", rows.getJSONObject(0).getString("select_type"));
        assertEquals("20", rows.getJSONObject(1).getString("rows"));
        assertEquals(1, db.executedSql.size());
        assertTrue(db.executedSql.get(0).startsWith("EXPLAIN select"));
        assertTrue(db.executedSql.get(0).contains("t_user"));
        assertFalse(db.executedSql.get(0).contains("/*"));
        assertEquals(30, db.timeout.get());
        assertTrue(res.containsKey("analyzedAt"));
        assertTrue(res.getJSONArray("hints").isEmpty());
        String rowJson = rows.getJSONObject(0).toJSONString();
        assertTrue(rowJson.indexOf("\"id\"") < rowJson.indexOf("\"select_type\""));
    }

    @Test
    public void nonSelectSqlRejected() {
        SqlOptimizeService svc = service(new FakeExplainDb(
                Arrays.asList("id"), Arrays.asList(Arrays.asList("1"))));
        List<String> bad = Arrays.asList(
                "delete from t_user",
                "update t_user set name = 'x' where id = 1",
                "insert into t_user (id) values (1)",
                "explain select 1",
                "truncate table t_user");
        for (String sql : bad) {
            try {
                svc.explain("conn-1", sql);
                fail("expected IllegalArgumentException for: " + sql);
            } catch (IllegalArgumentException e) {
                assertEquals("仅支持 SELECT 语句的执行计划分析", e.getMessage());
            }
        }
        try {
            svc.explain("conn-1", "   ");
            fail("expected IllegalArgumentException");
        } catch (IllegalArgumentException e) {
            assertEquals("SQL 不能为空", e.getMessage());
        }
    }

    @Test
    public void missingConnectorOrSourceRejected() {
        FakeExplainDb db = new FakeExplainDb(
                Arrays.asList("id"), Arrays.asList(Arrays.asList("1")));
        try {
            service(db).explain(null, "select 1");
            fail("expected IllegalArgumentException");
        } catch (IllegalArgumentException e) {
            assertEquals("请选择数据源", e.getMessage());
        }
        try {
            service(db).explain("   ", "select 1");
            fail("expected IllegalArgumentException");
        } catch (IllegalArgumentException e) {
            assertEquals("请选择数据源", e.getMessage());
        }
        try {
            new SqlOptimizeService().explain("conn-1", "select 1");
            fail("expected IllegalArgumentException");
        } catch (IllegalArgumentException e) {
            assertEquals("请选择数据源", e.getMessage());
        }
    }

    @Test
    public void usingFilesortTemporaryAndFullScanProduceWarnHints() {
        FakeExplainDb db = new FakeExplainDb(
                Arrays.asList("id", "select_type", "table", "type", "rows", "Extra"),
                Arrays.asList(
                        Arrays.asList("1", "SIMPLE", "t_user", "ALL", "1000",
                                "Using where; Using temporary; Using filesort"),
                        Arrays.asList("1", "SIMPLE", "", "", "", "Using filesort")));
        JSONObject res = service(db).explain("conn-1",
                "select name, count(*) c from t_user group by name order by c");
        assertTrue(res.getBooleanValue("executed"));
        JSONArray hints = res.getJSONArray("hints");
        assertEquals(3, hints.size());
        JSONObject filesort = hintOf(hints, "排序");
        assertEquals("WARN", filesort.getString("level"));
        assertTrue(filesort.getString("title").contains("索引"));
        JSONObject temporary = hintOf(hints, "临时表");
        assertEquals("WARN", temporary.getString("level"));
        JSONObject fullScan = hintOf(hints, "全表扫描");
        assertEquals("WARN", fullScan.getString("level"));
        assertTrue(fullScan.getString("detail").contains("ALL"));
        assertNull(hintOf(hints, "扫描行数"));
    }

    @Test
    public void largeScanRowsProduceInfoHint() {
        FakeExplainDb db = new FakeExplainDb(
                Arrays.asList("id", "select_type", "table", "type", "possible_keys", "key", "rows", "Extra"),
                Arrays.asList(Arrays.asList("1", "SIMPLE", "t_big", "index", null, "idx_a", "2000000", "Using index")));
        JSONObject res = service(db).explain("conn-1", "select a from t_big");
        assertTrue(res.getBooleanValue("executed"));
        JSONArray hints = res.getJSONArray("hints");
        assertEquals(1, hints.size());
        JSONObject hint = hints.getJSONObject(0);
        assertEquals("INFO", hint.getString("level"));
        assertTrue(hint.getString("title").contains("扫描行数较大"));
        assertTrue(hint.getString("detail").contains("2000000"));
    }

    @Test
    public void postgresQueryPlanTextParsed() {
        FakeExplainDb db = new FakeExplainDb(
                Arrays.asList("QUERY PLAN"),
                Arrays.asList(
                        Arrays.asList("Sort  (cost=100.00..200.00 rows=10 width=100)"),
                        Arrays.asList("  Sort Method: quicksort  Memory: 25kB"),
                        Arrays.asList("  ->  Seq Scan on t_user  (cost=0.00..50.00 rows=300000 width=100)")));
        JSONObject res = service(db).explain("conn-pg",
                "with x as (select id from t_user) select * from x order by id");
        assertTrue(res.getBooleanValue("executed"));
        assertEquals("with", res.getString("sqlType"));
        JSONArray columns = res.getJSONArray("columns");
        assertEquals(1, columns.size());
        assertEquals("QUERY PLAN", columns.getString(0));
        JSONArray rows = res.getJSONArray("rows");
        assertEquals(3, rows.size());
        assertTrue(rows.getJSONObject(2).getString("QUERY PLAN").contains("Seq Scan"));
        assertEquals(1, db.executedSql.size());
        assertTrue(db.executedSql.get(0).startsWith("EXPLAIN with"));
        assertTrue(res.getJSONArray("hints").isEmpty());
    }

    @Test
    public void connectionFailureReturnsNotExecutedWithoutThrow() {
        FakeExplainDb db = new FakeExplainDb(
                Arrays.asList("id"), Arrays.asList(Arrays.asList("1")));
        db.openError = new SQLException("connect refused");
        JSONObject res = service(db).explain("conn-1", "select 1");
        assertFalse(res.getBooleanValue("executed"));
        assertEquals("conn-1", res.getString("connectorId"));
        assertTrue(res.getString("error").contains("connect refused"));
        assertTrue(res.containsKey("analyzedAt"));
    }

    @Test
    public void oracleFailureFallsBackToFriendlyMessage() {
        FakeExplainDb db = new FakeExplainDb(
                Arrays.asList("id"), Arrays.asList(Arrays.asList("1")));
        db.openError = new SQLException("ORA-00900: invalid SQL statement");
        JSONObject res = service(db).explain("conn-1", "select 1 from dual");
        assertFalse(res.getBooleanValue("executed"));
        assertEquals("Oracle 使用 EXPLAIN PLAN FOR，暂不支持", res.getString("error"));
    }

    @Test
    public void oraclePlanTableOutputColumnFallsBack() {
        FakeExplainDb db = new FakeExplainDb(
                Arrays.asList("PLAN_TABLE_OUTPUT"),
                Arrays.asList(Arrays.asList("SELECT STATEMENT")));
        JSONObject res = service(db).explain("conn-oracle", "select 1 from dual");
        assertFalse(res.getBooleanValue("executed"));
        assertEquals("Oracle 使用 EXPLAIN PLAN FOR，暂不支持", res.getString("error"));
    }

    private static final class FakeExplainDb implements DbLinkConnectionSource {
        final List<String> executedSql = new ArrayList<>();
        final AtomicInteger timeout = new AtomicInteger(-1);
        private final List<String> columns;
        private final List<List<String>> data;
        SQLException openError;

        FakeExplainDb(List<String> columns, List<List<String>> data) {
            this.columns = columns;
            this.data = data;
        }

        public Connection open(String connectorId) throws SQLException {
            if (openError != null) {
                throw openError;
            }
            return (Connection) Proxy.newProxyInstance(Connection.class.getClassLoader(),
                    new Class<?>[]{Connection.class}, (proxy, method, args) -> {
                        if ("createStatement".equals(method.getName())) {
                            return statement();
                        }
                        return defaultValue(method.getReturnType());
                    });
        }

        private Statement statement() {
            return (Statement) Proxy.newProxyInstance(Statement.class.getClassLoader(),
                    new Class<?>[]{Statement.class}, (proxy, method, args) -> {
                        if ("setQueryTimeout".equals(method.getName())) {
                            timeout.set((Integer) args[0]);
                            return null;
                        }
                        if ("executeQuery".equals(method.getName())) {
                            executedSql.add((String) args[0]);
                            return resultSet();
                        }
                        return defaultValue(method.getReturnType());
                    });
        }

        private ResultSet resultSet() {
            AtomicInteger cursor = new AtomicInteger(-1);
            return (ResultSet) Proxy.newProxyInstance(ResultSet.class.getClassLoader(),
                    new Class<?>[]{ResultSet.class}, (proxy, method, args) -> {
                        String name = method.getName();
                        if ("next".equals(name)) {
                            return cursor.incrementAndGet() < data.size();
                        }
                        if ("getMetaData".equals(name)) {
                            return metaData();
                        }
                        if ("getString".equals(name) && args != null && args.length == 1 && args[0] instanceof Integer) {
                            int idx = (Integer) args[0] - 1;
                            return idx >= 0 && idx < columns.size() ? data.get(cursor.get()).get(idx) : null;
                        }
                        return defaultValue(method.getReturnType());
                    });
        }

        private ResultSetMetaData metaData() {
            return (ResultSetMetaData) Proxy.newProxyInstance(ResultSetMetaData.class.getClassLoader(),
                    new Class<?>[]{ResultSetMetaData.class}, (proxy, method, args) -> {
                        String name = method.getName();
                        if ("getColumnCount".equals(name)) {
                            return columns.size();
                        }
                        if ("getColumnLabel".equals(name) || "getColumnName".equals(name)) {
                            int idx = (Integer) args[0] - 1;
                            return idx >= 0 && idx < columns.size() ? columns.get(idx) : null;
                        }
                        return defaultValue(method.getReturnType());
                    });
        }

        private static Object defaultValue(Class<?> type) {
            if (type == boolean.class) {
                return false;
            }
            if (type == int.class) {
                return 0;
            }
            if (type == long.class) {
                return 0L;
            }
            return null;
        }
    }
}
