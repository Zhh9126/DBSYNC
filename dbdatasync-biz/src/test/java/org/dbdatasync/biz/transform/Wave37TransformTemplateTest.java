package org.dbdatasync.biz.transform;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import org.dbdatasync.biz.dblink.DbLinkConnectionSource;
import org.junit.Test;

import java.nio.file.Files;
import java.sql.Connection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

/**
 * Wave37-B：结构转换模板（持久化字段类型映射、内置建议、权限与重启持久化）。
 */
public class Wave37TransformTemplateTest {

    @Test
    public void saveCreatesAndUpdatesById() throws Exception {
        TransformTemplateService svc = new TransformTemplateService(new FakeDb(), tmp());
        JSONObject created = svc.save(params(null, "MySQL转PG", "MySQL", "PostgreSQL"), true);
        // id 规则："TT-" + 10 位随机大写
        assertTrue(created.getString("id").startsWith("TT-"));
        assertEquals(13, created.getString("id").length());
        assertNotNull(created.getString("createdAt"));
        assertNotNull(created.getString("updatedAt"));
        assertEquals(2, created.getJSONArray("typeMappings").size());

        // 同 id 更新：id 不变、内容覆盖、总数不增
        Map<String, String> update = params(created.getString("id"), "MySQL转PG-改", "MySQL", "PostgreSQL");
        update.put("typeMappings", "[{\"sourceType\":\"INT\",\"targetType\":\"INTEGER\"}]");
        JSONObject updated = svc.save(update, true);
        assertEquals(created.getString("id"), updated.getString("id"));
        assertEquals("MySQL转PG-改", updated.getString("name"));
        assertEquals(1, updated.getJSONArray("typeMappings").size());
        assertEquals("INTEGER", updated.getJSONArray("typeMappings").getJSONObject(0).getString("targetType"));
        assertEquals(1, svc.list().size());
        assertEquals("MySQL转PG-改", svc.get(created.getString("id")).getString("name"));
    }

    @Test
    public void listSortedByUpdatedAtDesc() throws Exception {
        TransformTemplateService svc = new TransformTemplateService(new FakeDb(), tmp());
        svc.save(params(null, "最早", "MySQL", "Oracle"), true);
        Thread.sleep(1100); // 保证 updatedAt 秒级字符串可区分
        svc.save(params(null, "居中", "MySQL", "PostgreSQL"), true);
        Thread.sleep(1100);
        svc.save(params(null, "最新", "Oracle", "MySQL"), true);
        List<JSONObject> all = svc.list();
        assertEquals(3, all.size());
        assertEquals("最新", all.get(0).getString("name"));
        assertEquals("居中", all.get(1).getString("name"));
        assertEquals("最早", all.get(2).getString("name"));
    }

    @Test
    public void getMissingThrows() throws Exception {
        TransformTemplateService svc = new TransformTemplateService(new FakeDb(), tmp());
        try {
            svc.get("TT-NOTEXIST");
            fail("模板不存在时应抛出 IllegalArgumentException");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage().contains("模板不存在"));
        }
    }

    @Test
    public void removeDeletesTemplate() throws Exception {
        TransformTemplateService svc = new TransformTemplateService(new FakeDb(), tmp());
        JSONObject t = svc.save(params(null, "待删除", "DM", "Kingbase"), true);
        assertEquals(1, svc.list().size());
        svc.remove(t.getString("id"), true);
        assertTrue(svc.list().isEmpty());
        try {
            svc.get(t.getString("id"));
            fail("删除后 get 应抛出异常");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().contains("模板不存在"));
        }
    }

    @Test
    public void invalidTypeMappingsJsonRejected() throws Exception {
        TransformTemplateService svc = new TransformTemplateService(new FakeDb(), tmp());
        Map<String, String> p = params(null, "bad-json", "MySQL", "PostgreSQL");
        p.put("typeMappings", "not-a-json");
        try {
            svc.save(p, true);
            fail("非法 typeMappings JSON 应被拒绝");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage().contains("类型映射 JSON 解析失败"));
        }
    }

    @Test
    public void typeMappingRulesValidated() throws Exception {
        TransformTemplateService svc = new TransformTemplateService(new FakeDb(), tmp());
        // 超过 50 条
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < 51; i++) {
            if (i > 0) sb.append(',');
            sb.append("{\"sourceType\":\"C").append(i).append("\",\"targetType\":\"T").append(i).append("\"}");
        }
        sb.append(']');
        Map<String, String> over = params(null, "over-50", "MySQL", "PostgreSQL");
        over.put("typeMappings", sb.toString());
        try {
            svc.save(over, true);
            fail("超过 50 条映射应被拒绝");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage().contains("50"));
        }
        // 缺 sourceType
        Map<String, String> missing = params(null, "missing-src", "MySQL", "PostgreSQL");
        missing.put("typeMappings", "[{\"targetType\":\"TEXT\"}]");
        try {
            svc.save(missing, true);
            fail("缺少源字段类型应被拒绝");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage().contains("源字段类型"));
        }
        // 重复 sourceType（忽略大小写）
        Map<String, String> dup = params(null, "dup-src", "MySQL", "PostgreSQL");
        dup.put("typeMappings", "[{\"sourceType\":\"VARCHAR(32)\",\"targetType\":\"TEXT\"},"
                + "{\"sourceType\":\"varchar(32)\",\"targetType\":\"TEXT2\"}]");
        try {
            svc.save(dup, true);
            fail("重复源字段类型应被拒绝");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage().contains("重复"));
        }
        // 恰好 50 条合法
        sb = new StringBuilder("[");
        for (int i = 0; i < 50; i++) {
            if (i > 0) sb.append(',');
            sb.append("{\"sourceType\":\"C").append(i).append("\",\"targetType\":\"T").append(i).append("\"}");
        }
        sb.append(']');
        Map<String, String> exact = params(null, "exact-50", "MySQL", "PostgreSQL");
        exact.put("typeMappings", sb.toString());
        assertEquals(50, svc.save(exact, true).getJSONArray("typeMappings").size());
    }

    @Test
    public void previewReturnsBuiltInSuggestions() throws Exception {
        TransformTemplateService svc = new TransformTemplateService(new FakeDb(), tmp());
        JSONObject pg = svc.preview("MySQL", "PostgreSQL");
        JSONArray mappings = pg.getJSONArray("typeMappings");
        assertTrue(mappings.size() >= 7);
        boolean hasVarchar = false;
        boolean hasBytea = false;
        boolean hasTimestamp = false;
        for (int i = 0; i < mappings.size(); i++) {
            JSONObject m = mappings.getJSONObject(i);
            if (m.getString("sourceType").startsWith("VARCHAR")) hasVarchar = true;
            if ("BYTEA".equals(m.getString("targetType"))) hasBytea = true;
            if ("TIMESTAMP".equals(m.getString("targetType"))) hasTimestamp = true;
        }
        assertTrue(hasVarchar);
        assertTrue(hasBytea);
        assertTrue(hasTimestamp);
        // 大小写不敏感
        assertEquals(mappings.size(), svc.preview("mysql", "postgresql").getJSONArray("typeMappings").size());
        // MySQL → Oracle 组合
        assertEquals(7, svc.preview("MySQL", "Oracle").getJSONArray("typeMappings").size());
        // 其它组合返回空数组
        assertTrue(svc.preview("SQLite", "DM").getJSONArray("typeMappings").isEmpty());
    }

    @Test
    public void viewerCannotSaveOrRemove() throws Exception {
        TransformTemplateService svc = new TransformTemplateService(new FakeDb(), tmp());
        try {
            svc.save(params(null, "x", "MySQL", "PostgreSQL"), false);
            fail("只读角色保存应抛出 SecurityException");
        } catch (SecurityException expected) {
        }
        JSONObject t = svc.save(params(null, "y", "MySQL", "PostgreSQL"), true);
        try {
            svc.remove(t.getString("id"), false);
            fail("只读角色删除应抛出 SecurityException");
        } catch (SecurityException expected) {
        }
        assertEquals(1, svc.list().size());
    }

    @Test
    public void dataSurvivesRestart() throws Exception {
        String path = tmp();
        TransformTemplateService first = new TransformTemplateService(new FakeDb(), path);
        JSONObject saved = first.save(params(null, "重启仍在", "MySQL", "PostgreSQL"), true);
        // 第二个实例读同一文件，模拟重启
        TransformTemplateService second = new TransformTemplateService(new FakeDb(), path);
        List<JSONObject> all = second.list();
        assertEquals(1, all.size());
        assertEquals(saved.getString("id"), all.get(0).getString("id"));
        JSONObject got = second.get(saved.getString("id"));
        assertEquals("重启仍在", got.getString("name"));
        assertEquals("MySQL", got.getString("sourceType"));
        assertEquals(2, got.getJSONArray("typeMappings").size());
        // 重启后仍可继续更新
        JSONObject upd = second.save(params(saved.getString("id"), "重启仍在2", "MySQL", "PostgreSQL"), true);
        assertEquals(saved.getString("id"), upd.getString("id"));
        assertEquals("重启仍在2", upd.getString("name"));
    }

    @Test
    public void requiredFieldsValidated() throws Exception {
        TransformTemplateService svc = new TransformTemplateService(new FakeDb(), tmp());
        try {
            svc.save(params(null, "", "MySQL", "PostgreSQL"), true);
            fail("缺少模板名称应被拒绝");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage().contains("模板名称"));
        }
        try {
            svc.save(params(null, "n", "", "PostgreSQL"), true);
            fail("缺少源数据源类型应被拒绝");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage().contains("源数据源类型"));
        }
        try {
            svc.save(params(null, "n", "MySQL", ""), true);
            fail("缺少目标数据源类型应被拒绝");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage().contains("目标数据源类型"));
        }
    }

    /** DbLinkConnectionSource 空实现：模板服务不连库，仅供构造器注入。 */
    private static final class FakeDb implements DbLinkConnectionSource {
        @Override
        public Connection open(String connectorId) {
            throw new UnsupportedOperationException("结构转换模板测试无需数据库连接");
        }
    }

    private static Map<String, String> params(String id, String name, String sourceType, String targetType) {
        Map<String, String> m = new HashMap<>();
        if (id != null) m.put("id", id);
        m.put("name", name);
        m.put("description", "wave37 测试");
        m.put("sourceType", sourceType);
        m.put("targetType", targetType);
        m.put("typeMappings", "[{\"sourceType\":\"VARCHAR(32)\",\"targetType\":\"TEXT\"},"
                + "{\"sourceType\":\"DATETIME\",\"targetType\":\"TIMESTAMP\"}]");
        return m;
    }

    private static String tmp() throws Exception {
        return Files.createTempDirectory("wave37-tt").resolve("transform-templates.json").toString();
    }
}
