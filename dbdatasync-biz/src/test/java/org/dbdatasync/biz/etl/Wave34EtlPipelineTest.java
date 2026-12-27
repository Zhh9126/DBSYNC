package org.dbdatasync.biz.etl;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import org.dbdatasync.biz.dblink.DbLinkConnectionSource;
import org.junit.Test;
import java.lang.reflect.*;
import java.nio.file.*;
import java.sql.*;
import java.util.*;
import static org.junit.Assert.*;

public class Wave34EtlPipelineTest {
    private static final String S1 = "CREATE TABLE IF NOT EXISTS T_ETL (ID INTEGER PRIMARY KEY, NAME TEXT)";
    private static final String S2 = "INSERT INTO T_ETL (ID, NAME) VALUES (1, 'demo')";

    @Test public void saveListGetRemoveAndPersist() throws Exception {
        FakeDb db = new FakeDb(); String path = tmp();
        EtlPipelineService svc = new EtlPipelineService(db, path);
        JSONObject p = svc.save(params(null, "P1", "[{\"id\":\"s1\",\"sql\":\"" + S1 + "\"},{\"id\":\"s2\",\"dependsOn\":[\"s1\"],\"sql\":\"" + S2 + "\"}]"), true);
        assertTrue(p.getString("id").startsWith("PIPE-"));
        assertEquals(2, p.getJSONArray("steps").size());
        assertEquals("s2", p.getJSONArray("steps").getJSONObject(1).getString("name"));
        assertEquals(1, svc.list().size());
        EtlPipelineService reload = new EtlPipelineService(db, path);
        assertEquals(1, reload.list().size());
        assertEquals(p.getString("id"), reload.get(p.getString("id")).getString("id"));
        svc.remove(p.getString("id"), true);
        assertTrue(svc.list().isEmpty());
    }

    @Test public void rejectsInvalidGraphsAndAudit() throws Exception {
        EtlPipelineService svc = new EtlPipelineService(new FakeDb(), tmp());
        String[][] bad = {
            {"cycle", "[{\"id\":\"a\",\"dependsOn\":[\"b\"],\"sql\":\"SELECT 1\"},{\"id\":\"b\",\"dependsOn\":[\"a\"],\"sql\":\"SELECT 1\"}]"},
            {"missing", "[{\"id\":\"a\",\"dependsOn\":[\"x\"],\"sql\":\"SELECT 1\"}]"},
            {"dup", "[{\"id\":\"a\",\"sql\":\"SELECT 1\"},{\"id\":\"a\",\"sql\":\"SELECT 1\"}]"},
            {"self", "[{\"id\":\"a\",\"dependsOn\":[\"a\"],\"sql\":\"SELECT 1\"}]"},
            {"empty", "[]"},
            {"badjson", "{"},
            {"audit", "[{\"id\":\"a\",\"sql\":\"DELETE FROM t\"}]"}
        };
        for (String[] c : bad) {
            try { svc.save(params(null, "n", c[1]), true); fail("should reject: " + c[0]); }
            catch (IllegalArgumentException expected) { assertNotNull(expected.getMessage()); }
        }
        try { svc.save(params(null, " ", "[{\"id\":\"a\",\"sql\":\"SELECT 1\"}]"), true); fail(); } catch (IllegalArgumentException expected) { }
        try { svc.save(params(null, "n", "[{\"id\":\"a\",\"sql\":\"SELECT 1\"}]"), false); fail(); } catch (SecurityException expected) { }
        try { svc.run("PIPE-NONE", "bob", true); fail(); } catch (IllegalArgumentException expected) { }
        try { svc.remove("PIPE-NONE", true); fail(); } catch (IllegalArgumentException expected) { }
        assertTrue(svc.list().isEmpty());
    }

    @Test public void runExecutesInTopologicalOrder() throws Exception {
        FakeDb db = new FakeDb(); EtlPipelineService svc = new EtlPipelineService(db, tmp());
        String steps = "[{\"id\":\"s3\",\"name\":\"依赖汇总\",\"dependsOn\":[\"s1\",\"s2\"],\"sql\":\"UPDATE T_ETL SET NAME = 'x' WHERE ID = 1 LIMIT 1\"},"
            + "{\"id\":\"s1\",\"sql\":\"" + S1 + "\"},{\"id\":\"s2\",\"dependsOn\":[\"s1\"],\"sql\":\"" + S2 + "\"}]";
        JSONObject p = svc.save(params(null, "p", steps), true);
        JSONObject run = svc.run(p.getString("id"), "bob", true);
        assertEquals("SUCCESS", run.getString("lastRunStatus"));
        assertEquals("bob", run.getString("lastRunBy"));
        assertNotNull(run.getString("lastRunAt"));
        JSONArray results = run.getJSONArray("lastRunResults");
        assertEquals(3, results.size());
        assertEquals("s1", results.getJSONObject(0).getString("id"));
        assertEquals("s2", results.getJSONObject(1).getString("id"));
        assertEquals("s3", results.getJSONObject(2).getString("id"));
        assertEquals(3, db.executed.size());
        assertEquals(S1, db.executed.get(0));
        assertEquals(S2, db.executed.get(1));
        assertTrue(db.executed.get(2).contains("UPDATE T_ETL"));
        for (int i = 0; i < 3; i++) assertEquals("SUCCESS", results.getJSONObject(i).getString("status"));
    }

    @Test public void failureSkipsDownstreamSteps() throws Exception {
        FakeDb db = new FakeDb(); db.failBoom = true;
        EtlPipelineService svc = new EtlPipelineService(db, tmp());
        String steps = "[{\"id\":\"a\",\"sql\":\"UPDATE T_ETL SET A = 1 WHERE ID = 2 -- BOOM\"},{\"id\":\"b\",\"dependsOn\":[\"a\"],\"sql\":\"" + S2 + "\"}]";
        JSONObject p = svc.save(params(null, "fail-pipe", steps), true);
        JSONObject run = svc.run(p.getString("id"), "bob", true);
        assertEquals("FAILED", run.getString("lastRunStatus"));
        JSONArray r = run.getJSONArray("lastRunResults");
        assertEquals("FAILED", r.getJSONObject(0).getString("status"));
        assertEquals("SKIPPED", r.getJSONObject(1).getString("status"));
        assertEquals(1, db.executed.size());
    }

    @Test public void connectionFailureMarksPipelineFailed() throws Exception {
        FakeDb db = new FakeDb(); db.openError = new SQLException("no route");
        EtlPipelineService svc = new EtlPipelineService(db, tmp());
        JSONObject p = svc.save(params(null, "conn-fail", "[{\"id\":\"a\",\"sql\":\"SELECT COUNT(*) FROM T_ETL\"}]"), true);
        JSONObject run = svc.run(p.getString("id"), "bob", true);
        assertEquals("FAILED", run.getString("lastRunStatus"));
        assertTrue(run.getString("lastRunMessage").contains("连接数据源失败"));
        try { svc.run(p.getString("id"), "bob", false); fail(); } catch (SecurityException expected) { }
    }

    private static Map<String, String> params(String id, String name, String steps) {
        Map<String, String> m = new HashMap<>();
        if (id != null) m.put("id", id);
        m.put("name", name); m.put("connectorId", "c1"); m.put("connectorName", "SQLite");
        m.put("steps", steps); m.put("description", "test");
        return m;
    }
    private static String tmp() throws Exception { return Files.createTempDirectory("wave34-etl").resolve("etl.json").toString(); }

    private static final class FakeDb implements DbLinkConnectionSource {
        final List<String> executed = new ArrayList<>();
        SQLException openError; boolean failBoom;
        public Connection open(String connectorId) throws SQLException {
            if (openError != null) throw openError;
            return (Connection) Proxy.newProxyInstance(Connection.class.getClassLoader(), new Class<?>[]{Connection.class}, (p, m, a) -> {
                if ("createStatement".equals(m.getName())) return stmt();
                return def(m.getReturnType());
            });
        }
        private Statement stmt() {
            return (Statement) Proxy.newProxyInstance(Statement.class.getClassLoader(), new Class<?>[]{Statement.class}, (p, m, a) -> {
                if ("execute".equals(m.getName())) {
                    String sql = (String) a[0]; executed.add(sql);
                    if (failBoom && sql.contains("BOOM")) throw new SQLException("boom");
                    return false;
                }
                if ("getUpdateCount".equals(m.getName())) return 2;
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
