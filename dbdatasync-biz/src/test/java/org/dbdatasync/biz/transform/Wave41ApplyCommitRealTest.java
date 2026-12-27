package org.dbdatasync.biz.transform;

import com.alibaba.fastjson2.JSONObject;
import org.dbdatasync.biz.MappingService;
import org.dbdatasync.biz.dblink.DbLinkConnectionSource;
import org.dbdatasync.biz.vo.MappingCustomTableVO;
import org.dbdatasync.parser.ProfileComponent;
import org.dbdatasync.parser.model.Convert;
import org.dbdatasync.parser.model.Mapping;
import org.dbdatasync.sdk.model.Field;
import org.dbdatasync.sdk.model.Table;
import org.junit.Test;

import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.*;

/**
 * Wave41-B：ProfileComponent 真实写入路径验证（生产 Bean 已存在，此处验证写入语义）。
 */
public class Wave41ApplyCommitRealTest {

    @Test
    public void applyCommitWritesConvertAndKeepsExisting() throws Exception {
        TransformTemplateService svc = serviceWithColumns();
        Mapping mapping = new Mapping();
        List<Convert> existing = new ArrayList<>();
        Convert old = new Convert();
        old.setName("REMARK");
        old.setConvertName("旧转换");
        old.setConvertCode("TRIM");
        existing.add(old);
        mapping.setConvert(existing);
        AtomicReference<Mapping> saved = new AtomicReference<>();
        ProfileComponent profile = (ProfileComponent) Proxy.newProxyInstance(
                ProfileComponent.class.getClassLoader(), new Class<?>[]{ProfileComponent.class},
                (p, m, a) -> {
                    if ("getMapping".equals(m.getName())) {
                        return mapping;
                    }
                    if ("editConfigModel".equals(m.getName())) {
                        saved.set((Mapping) a[0]);
                        return null;
                    }
                    return null;
                });
        svc.setProfileComponent(profile);

        JSONObject template = svc.save(templateParams(), true);
        JSONObject out = svc.applyCommit(params(template.getString("id")), true);
        // 真实写入路径：applied=true（两个 VARCHAR 字段都命中模板）
        assertTrue(out.getBooleanValue("applied"));
        assertEquals(2, out.getJSONArray("updated").size());
        assertNotNull(saved.get());
        List<Convert> result = saved.get().getConvert();
        // REMARK 同名替换（模板转换覆盖旧值）+ NAME 新增：共 2 条
        assertEquals(2, result.size());
        boolean remarkReplaced = false;
        boolean nameAdded = false;
        for (Convert c : result) {
            if ("REMARK".equals(c.getName()) && !"TRIM".equals(c.getConvertCode())) {
                remarkReplaced = true;
            }
            if ("NAME".equals(c.getName())) {
                nameAdded = true;
                assertNotNull(c.getConvertCode());
            }
        }
        assertTrue("REMARK 既有转换应被模板同名替换", remarkReplaced);
        assertTrue("NAME 模板转换应写入", nameAdded);
    }

    @Test
    public void missingMappingReturnsFailureWithoutException() throws Exception {
        TransformTemplateService svc = serviceWithColumns();
        ProfileComponent profile = (ProfileComponent) Proxy.newProxyInstance(
                ProfileComponent.class.getClassLoader(), new Class<?>[]{ProfileComponent.class},
                (p, m, a) -> null);
        svc.setProfileComponent(profile);
        JSONObject template = svc.save(templateParams(), true);
        JSONObject out = svc.applyCommit(params(template.getString("id")), true);
        // getMapping 返回 null：任务不存在分支，不抛 500
        assertFalse(out.getBooleanValue("applied"));
        assertNotNull(out.getString("reason"));
    }

    private static Map<String, String> templateParams() {
        Map<String, String> m = new HashMap<>();
        m.put("name", "MySQL→PG-真实写入");
        m.put("sourceType", "MySQL");
        m.put("targetType", "PostgreSQL");
        m.put("typeMappings", "[{\"sourceType\":\"VARCHAR(64)\",\"targetType\":\"TEXT\",\"expression\":\"UPPER:1\"}]");
        return m;
    }

    private static Map<String, String> params(String templateId) {
        Map<String, String> m = new HashMap<>();
        m.put("mappingId", "M1");
        m.put("templateId", templateId);
        return m;
    }

    private static TransformTemplateService service(MappingService mappingService) throws Exception {
        TransformTemplateService svc = new TransformTemplateService(new FakeDb(),
                Files.createTempDirectory("w41b").resolve("tt.json").toString());
        if (mappingService != null) {
            java.lang.reflect.Field f = TransformTemplateService.class.getDeclaredField("mappingService");
            f.setAccessible(true);
            f.set(svc, mappingService);
        }
        return svc;
    }

    private static TransformTemplateService serviceWithColumns() throws Exception {
        Table table = new Table();
        table.setName("T1");
        List<Field> cols = new ArrayList<>();
        cols.add(new Field("NAME", "VARCHAR(32)", 0));
        cols.add(new Field("REMARK", "VARCHAR(200)", 0));
        table.setColumn(cols);
        MappingCustomTableVO vo = new MappingCustomTableVO();
        vo.setMainTables(java.util.Collections.singletonList(table));
        MappingService proxy = (MappingService) Proxy.newProxyInstance(
                MappingService.class.getClassLoader(), new Class<?>[]{MappingService.class},
                (p, m, a) -> "getMappingCustomTable".equals(m.getName()) ? vo : null);
        return service(proxy);
    }

    private static final class FakeDb implements DbLinkConnectionSource {
        public java.sql.Connection open(String connectorId) {
            throw new UnsupportedOperationException();
        }
    }
}
