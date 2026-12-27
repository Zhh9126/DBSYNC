package org.dbdatasync.biz.etl;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import org.dbdatasync.biz.dblink.DbLinkConnectionSource;
import org.junit.Test;

import java.nio.file.Files;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;

/**
 * Wave37：ETL 管道导入导出与克隆。
 * 导出剔除 id/createdAt/updatedAt/lastRun* 运行态字段；导入生成新 id、
 * 名称追加“（导入）”、默认仅手动运行（不继承 cron/enabled）；克隆保留定义但新 id。
 */
public class Wave37EtlPortabilityTest {

    private static final String CREATE_SQL = "CREATE TABLE IF NOT EXISTS T_ETL (ID INTEGER PRIMARY KEY, NAME TEXT)";

    @Test
    public void exportStripsRuntimeFieldsAndKeepsDefinition() throws Exception {
        EtlPipelineService svc = new EtlPipelineService(new FakeDb(), tmp());
        Map<String, String> p = params(null, "portable", "[{\"id\":\"a\",\"sql\":\"" + CREATE_SQL + "\"}]");
        p.put("cron", "0 0 2 * * ?");
        p.put("enabled", "true");
        p.put("retryCount", "2");
        JSONObject saved = svc.save(p, true);
        // 运行一次，产生 lastRun* 运行态字段
        svc.run(saved.getString("id"), "alice", true);

        JSONObject exported = svc.export(saved.getString("id"));
        assertEquals("portable", exported.getString("name"));
        assertEquals("test", exported.getString("description"));
        assertEquals("c1", exported.getString("connectorId"));
        assertEquals("SQLite", exported.getString("connectorName"));
        assertEquals("0 0 2 * * ?", exported.getString("cron"));
        assertEquals(2, exported.getIntValue("retryCount"));
        JSONArray steps = exported.getJSONArray("steps");
        assertNotNull(steps);
        assertEquals(1, steps.size());
        assertEquals("a", steps.getJSONObject(0).getString("id"));
        assertEquals(CREATE_SQL, steps.getJSONObject(0).getString("sql"));

        // 剔除 id 与运行态/审计字段
        assertNull(exported.get("id"));
        assertNull(exported.get("createdAt"));
        assertNull(exported.get("updatedAt"));
        assertNull(exported.get("lastRunId"));
        assertNull(exported.get("lastRunStatus"));
        assertNull(exported.get("lastRunAt"));
        assertNull(exported.get("lastRunBy"));
        assertNull(exported.get("lastRunTrigger"));
        assertNull(exported.get("lastRunMessage"));
        assertNull(exported.get("lastRunResults"));

        // 管道不存在时报错
        try {
            svc.export("PIPE-NONE");
            fail("should reject missing pipeline");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().contains("管道不存在"));
        }
    }

    @Test
    public void importCreatesNewManualOnlyPipeline() throws Exception {
        EtlPipelineService svc = new EtlPipelineService(new FakeDb(), tmp());
        JSONObject origin = svc.save(params(null, "origin", "[{\"id\":\"a\",\"sql\":\"" + CREATE_SQL + "\"}]"), true);

        // 导入 JSON 里即使带有 cron/enabled 也不继承：导入后默认仅手动运行
        String json = "{\"name\":\"外部管道\",\"description\":\"来自导出文件\",\"connectorId\":\"c1\",\"connectorName\":\"SQLite\","
                + "\"cron\":\"0 0 5 * * ?\",\"enabled\":true,\"retryCount\":1,"
                + "\"steps\":[{\"id\":\"a\",\"sql\":\"" + CREATE_SQL + "\"}]}";
        JSONObject imported = svc.importPipeline(json, true);

        assertNotNull(imported.getString("id"));
        assertFalse(origin.getString("id").equals(imported.getString("id")));
        assertTrue(imported.getString("name").contains("（导入）"));
        assertNull(imported.getString("cron"));
        assertFalse(imported.getBooleanValue("enabled"));
        assertEquals(1, imported.getIntValue("retryCount"));
        assertEquals("c1", imported.getString("connectorId"));
        assertEquals(1, imported.getJSONArray("steps").size());
        assertEquals(2, svc.list().size());

        // 导入后可直接手动运行
        JSONObject run = svc.run(imported.getString("id"), "bob", true);
        assertEquals("SUCCESS", run.getString("lastRunStatus"));
    }

    @Test
    public void importRejectsInvalidJson() throws Exception {
        EtlPipelineService svc = new EtlPipelineService(new FakeDb(), tmp());
        String steps = "\"steps\":[{\"id\":\"a\",\"sql\":\"" + CREATE_SQL + "\"}]";
        for (String bad : new String[]{
                "not-json{",
                "{\"steps\":[{\"id\":\"a\",\"sql\":\"" + CREATE_SQL + "\"}]}",   // 缺 name
                "{\"name\":\"no-steps\"}",                                       // 缺 steps
                "{\"name\":\"no-connector\"," + steps + "}"                     // 缺 connectorId
        }) {
            try {
                svc.importPipeline(bad, true);
                fail("should reject: " + bad);
            } catch (IllegalArgumentException expected) {
                assertTrue(expected.getMessage(), expected.getMessage().contains("导入"));
            }
        }
        try {
            svc.importPipeline(null, true);
            fail("should reject null json");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().contains("导入"));
        }
        // 只读角色拒绝导入
        try {
            svc.importPipeline("{\"name\":\"x\"," + steps + "}", false);
            fail("should reject viewer");
        } catch (SecurityException expected) {
        }
    }

    @Test
    public void clonePreservesDefinitionWithoutRuntimeState() throws Exception {
        EtlPipelineService svc = new EtlPipelineService(new FakeDb(), tmp());
        Map<String, String> p = params(null, "cloneable",
                "[{\"id\":\"a\",\"sql\":\"" + CREATE_SQL + "\"},{\"id\":\"b\",\"dependsOn\":[\"a\"],\"sql\":\"" + CREATE_SQL + "\"}]");
        p.put("cron", "30 0 4 * * ?");
        p.put("enabled", "true");
        p.put("retryCount", "2");
        JSONObject saved = svc.save(p, true);
        // 运行一次产生运行态，克隆不得复制
        svc.run(saved.getString("id"), "alice", true);

        JSONObject copy = svc.clone(saved.getString("id"), true);
        assertNotNull(copy.getString("id"));
        assertFalse(saved.getString("id").equals(copy.getString("id")));
        assertTrue(copy.getString("name").contains("（副本）"));
        assertEquals("30 0 4 * * ?", copy.getString("cron"));
        assertTrue(copy.getBooleanValue("enabled"));
        assertEquals(2, copy.getIntValue("retryCount"));
        assertEquals("c1", copy.getString("connectorId"));
        JSONArray steps = copy.getJSONArray("steps");
        assertEquals(2, steps.size());
        assertEquals("a", steps.getJSONObject(0).getString("id"));
        assertEquals("b", steps.getJSONObject(1).getString("id"));
        assertTrue(steps.getJSONObject(1).getJSONArray("dependsOn").contains("a"));
        // 不复制 lastRun* 运行态字段
        assertNull(copy.get("lastRunId"));
        assertNull(copy.get("lastRunStatus"));
        assertNull(copy.get("lastRunAt"));
        assertNull(copy.get("lastRunResults"));
        assertEquals(2, svc.list().size());

        // 原管道运行态不受影响；副本定义完整可运行
        assertEquals("SUCCESS", svc.get(saved.getString("id")).getString("lastRunStatus"));
        JSONObject run = svc.run(copy.getString("id"), "carol", true);
        assertEquals("SUCCESS", run.getString("lastRunStatus"));

        try {
            svc.clone("PIPE-NONE", true);
            fail("should reject missing pipeline");
        } catch (IllegalArgumentException expected) {
        }
        // 只读角色拒绝克隆
        try {
            svc.clone(saved.getString("id"), false);
            fail("should reject viewer");
        } catch (SecurityException expected) {
        }
    }

    @Test
    public void importedPipelineHasNoRunHistory() throws Exception {
        EtlPipelineService svc = new EtlPipelineService(new FakeDb(), tmp());
        JSONObject origin = svc.save(params(null, "history-src", "[{\"id\":\"a\",\"sql\":\"" + CREATE_SQL + "\"}]"), true);
        svc.run(origin.getString("id"), "alice", true);
        assertEquals(1, svc.listRuns(origin.getString("id"), 10).size());

        // 导出 → 导入：新管道不携带任何运行历史
        String json = JSON.toJSONString(svc.export(origin.getString("id")));
        JSONObject imported = svc.importPipeline(json, true);
        assertTrue(svc.listRuns(imported.getString("id"), 10).isEmpty());
        assertEquals(1, svc.listRuns(null, 10).size());
    }

    private static Map<String, String> params(String id, String name, String steps) {
        Map<String, String> m = new HashMap<>();
        if (id != null) m.put("id", id);
        m.put("name", name);
        m.put("connectorId", "c1");
        m.put("connectorName", "SQLite");
        m.put("steps", steps);
        m.put("description", "test");
        return m;
    }

    private static String tmp() throws Exception {
        return Files.createTempDirectory("wave37-etl").resolve("etl.json").toString();
    }

    private static final class FakeDb implements DbLinkConnectionSource {
        final List<String> executed = new ArrayList<>();
        final AtomicInteger openCount = new AtomicInteger();

        public Connection open(String connectorId) throws SQLException {
            openCount.incrementAndGet();
            return (Connection) java.lang.reflect.Proxy.newProxyInstance(Connection.class.getClassLoader(), new Class<?>[]{Connection.class}, (p, m, a) -> {
                if ("createStatement".equals(m.getName())) return stmt();
                return def(m.getReturnType());
            });
        }

        private Statement stmt() {
            return (Statement) java.lang.reflect.Proxy.newProxyInstance(Statement.class.getClassLoader(), new Class<?>[]{Statement.class}, (p, m, a) -> {
                if ("execute".equals(m.getName())) {
                    executed.add((String) a[0]);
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
