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
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Wave43-B：EXPLAIN 结合 SQL 文本解析的具体索引建议。
 * 覆盖：WHERE 等值 + ORDER BY 列组合、JOIN ON 两侧列按别名归属、
 * 已有 key/possible_keys 时降级为 reason 标注、无 WHERE 全表不加建议、列数上限 5。
 * FakeExplainDb 复用 Wave42ExplainTest 的 Proxy fake 模式。
 */
public class Wave43IndexSuggestTest {

    private static SqlOptimizeService service(DbLinkConnectionSource source) {
        SqlOptimizeService svc = new SqlOptimizeService();
        svc.setConnectionSource(source);
        return svc;
    }

    private static JSONObject suggestionOf(JSONArray suggestions, String table) {
        for (int i = 0; i < suggestions.size(); i++) {
            JSONObject s = suggestions.getJSONObject(i);
            if (table.equals(s.getString("table"))) {
                return s;
            }
        }
        return null;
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

    private static List<String> columnsOf(JSONObject suggestion) {
        JSONArray arr = suggestion.getJSONArray("columns");
        List<String> cols = new ArrayList<>();
        for (int i = 0; i < arr.size(); i++) {
            cols.add(arr.getString(i));
        }
        return cols;
    }

    @Test
    public void whereEqAndOrderByColumnsCombined() {
        FakeExplainDb db = new FakeExplainDb(
                Arrays.asList("id", "select_type", "table", "type", "possible_keys", "key", "rows", "Extra"),
                Arrays.asList(Arrays.asList("1", "SIMPLE", "t_order", "ALL", null, null, "1000", "Using where")));
        JSONObject res = service(db).explain("conn-1",
                "select * from t_order where user_id = 1 and status = 2 order by created_at desc limit 10");
        assertTrue(res.getBooleanValue("executed"));
        JSONArray suggestions = res.getJSONArray("indexSuggestions");
        assertEquals(1, suggestions.size());
        JSONObject sug = suggestions.getJSONObject(0);
        assertEquals("t_order", sug.getString("table"));
        assertEquals(Arrays.asList("user_id", "status", "created_at"), columnsOf(sug));
        assertTrue(sug.getString("reason").contains("WHERE 等值列"));
        JSONObject hint = hintOf(res.getJSONArray("hints"), "索引建议：t_order");
        assertEquals("INFO", hint.getString("level"));
        assertTrue(hint.getString("detail").contains("(user_id, status, created_at)"));
    }

    @Test
    public void joinOnColumnsMappedByAlias() {
        FakeExplainDb db = new FakeExplainDb(
                Arrays.asList("id", "select_type", "table", "type", "rows", "Extra"),
                Arrays.asList(
                        Arrays.asList("1", "SIMPLE", "t_a", "ALL", "100", "Using where"),
                        Arrays.asList("1", "SIMPLE", "t_b", "ALL", "50", "Using where")));
        JSONObject res = service(db).explain("conn-1",
                "select a.id from t_a a join t_b b on a.b_id = b.id where b.name = 'x'");
        JSONArray suggestions = res.getJSONArray("indexSuggestions");
        assertEquals(2, suggestions.size());
        assertEquals(Arrays.asList("b_id"), columnsOf(suggestionOf(suggestions, "t_a")));
        assertEquals(Arrays.asList("id", "name"), columnsOf(suggestionOf(suggestions, "t_b")));
        assertEquals("INFO", hintOf(res.getJSONArray("hints"), "索引建议：t_a").getString("level"));
        assertEquals("INFO", hintOf(res.getJSONArray("hints"), "索引建议：t_b").getString("level"));
    }

    @Test
    public void existingKeyInPlanDowngradesToReasonNote() {
        FakeExplainDb db = new FakeExplainDb(
                Arrays.asList("id", "select_type", "table", "type", "possible_keys", "key", "rows", "Extra"),
                Arrays.asList(Arrays.asList("1", "SIMPLE", "t_user", "ref", "idx_name", "idx_name", "10",
                        "Using index condition")));
        JSONObject res = service(db).explain("conn-1", "select * from t_user where name = 'a'");
        JSONArray suggestions = res.getJSONArray("indexSuggestions");
        assertEquals(1, suggestions.size());
        JSONObject sug = suggestions.getJSONObject(0);
        assertEquals(Arrays.asList("name"), columnsOf(sug));
        assertTrue(sug.getString("reason").contains("已有可用索引"));
        assertTrue(sug.getString("reason").contains("key=idx_name"));
        assertNull(hintOf(res.getJSONArray("hints"), "索引建议"));
    }

    @Test
    public void fullScanWithoutWhereHasNoIndexSuggestion() {
        FakeExplainDb db = new FakeExplainDb(
                Arrays.asList("id", "select_type", "table", "type", "rows", "Extra"),
                Arrays.asList(Arrays.asList("1", "SIMPLE", "t_user", "ALL", "1000", "Using where")));
        JSONObject res = service(db).explain("conn-1", "select * from t_user");
        assertTrue(res.getJSONArray("indexSuggestions").isEmpty());
        JSONObject warn = hintOf(res.getJSONArray("hints"), "全表扫描");
        assertEquals("WARN", warn.getString("level"));
    }

    @Test
    public void suggestionColumnsCappedAtFive() {
        FakeExplainDb db = new FakeExplainDb(
                Arrays.asList("id", "select_type", "table", "type", "rows", "Extra"),
                Arrays.asList(Arrays.asList("1", "SIMPLE", "t_big", "ALL", "200", "Using where")));
        JSONObject res = service(db).explain("conn-1",
                "select * from t_big where c1 = 1 and c2 = 2 and c3 = 3 and c4 = 4 and c5 = 5 and c6 = 6");
        JSONArray suggestions = res.getJSONArray("indexSuggestions");
        assertEquals(1, suggestions.size());
        List<String> cols = columnsOf(suggestions.getJSONObject(0));
        assertEquals(5, cols.size());
        assertEquals(Arrays.asList("c1", "c2", "c3", "c4", "c5"), cols);
    }

    private static final class FakeExplainDb implements DbLinkConnectionSource {
        final List<String> executedSql = new ArrayList<>();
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
