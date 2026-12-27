package org.dbdatasync.biz.transform;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import org.dbdatasync.biz.MappingService;
import org.dbdatasync.biz.dblink.DbLinkConnectionSource;
import org.dbdatasync.biz.vo.MappingCustomTableVO;
import org.dbdatasync.parser.ProfileComponent;
import org.dbdatasync.parser.enums.ConvertEnum;
import org.dbdatasync.parser.model.Convert;
import org.dbdatasync.parser.model.Mapping;
import org.dbdatasync.sdk.model.Field;
import org.dbdatasync.sdk.model.Table;
import org.junit.Test;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.sql.Connection;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

/**
 * Wave39-B：结构转换模板应用一键写入（applyCommit）。
 * MappingService 用 JDK Proxy 伪造返回真实 MappingCustomTableVO（读字段结构），
 * ProfileComponent 用 JDK Proxy 伪造 getMapping/editConfigModel（真实写入分支），
 * 记录 editConfigModel 调用后断言任务字段转换列表被正确合并；同时覆盖
 * 只读角色、模板不存在、匹配为空、组件未注入降级 export、写入失败降级。
 */
public class Wave39TransformApplyCommitTest {

    /** 真实写入：matched 字段的 expression 写入 mapping.convert（code/args/名称），editConfigModel 被调用。 */
    @Test
    public void applyCommitWritesConvertsToMapping() throws Exception {
        Mapping mapping = mapping("M-001");
        List<Object> edited = new ArrayList<>();
        TransformTemplateService svc = serviceWithMapping(
                table("T_USER", "NAME", "VARCHAR(20)", "AGE", "BIGINT"), mapping, null, edited);
        JSONObject template = svc.save(templateParams("写入模板",
                "[{\"sourceType\":\"VARCHAR(32)\",\"targetType\":\"TEXT\",\"expression\":\"UPPER\"},"
                        + "{\"sourceType\":\"bigint\",\"targetType\":\"NUMERIC\",\"expression\":\"DEFAULT:0\"}]"), true);

        JSONObject result = svc.applyCommit(applyParams("M-001", template.getString("id")), true);

        assertTrue(result.getBooleanValue("applied"));
        assertEquals("M-001", result.getString("mappingId"));
        assertEquals(template.getString("id"), result.getString("templateId"));
        assertEquals(1, edited.size());

        JSONArray updated = result.getJSONArray("updated");
        assertEquals(2, updated.size());
        JSONObject first = updated.getJSONObject(0);
        assertEquals("T_USER", first.getString("tableName"));
        assertEquals("NAME", first.getString("columnName"));
        JSONObject c1 = first.getJSONObject("convert");
        assertEquals("NAME", c1.getString("name"));
        assertEquals("UPPER", c1.getString("convertCode"));
        assertEquals(enumName("UPPER"), c1.getString("convertName"));
        assertNull(c1.getString("args"));
        JSONObject c2 = updated.getJSONObject(1).getJSONObject("convert");
        assertEquals("AGE", c2.getString("name"));
        assertEquals("DEFAULT", c2.getString("convertCode"));
        assertEquals("0", c2.getString("args"));
        assertTrue(result.getJSONArray("skipped").isEmpty());
        assertTrue(result.getString("message").contains("2"));

        List<Convert> converts = mapping.getConvert();
        assertEquals(2, converts.size());
        assertEquals("NAME", converts.get(0).getName());
        assertEquals("UPPER", converts.get(0).getConvertCode());
        assertEquals("AGE", converts.get(1).getName());
        assertEquals("DEFAULT", converts.get(1).getConvertCode());
        assertEquals("0", converts.get(1).getArgs());
    }

    /** 无 expression 的匹配字段跳过：skipped 带 reason，不写入。 */
    @Test
    public void applyCommitSkipsMatchedWithoutExpression() throws Exception {
        Mapping mapping = mapping("M-002");
        TransformTemplateService svc = serviceWithMapping(
                table("T_ORDER", "NOTE", "TEXT", "ID", "BIGINT"), mapping, null, new ArrayList<Object>());
        JSONObject template = svc.save(templateParams("混合模板",
                "[{\"sourceType\":\"TEXT\",\"targetType\":\"CLOB\"},"
                        + "{\"sourceType\":\"bigint\",\"targetType\":\"NUMERIC\",\"expression\":\"UPPER\"}]"), true);

        JSONObject result = svc.applyCommit(applyParams("M-002", template.getString("id")), true);

        assertTrue(result.getBooleanValue("applied"));
        JSONArray skipped = result.getJSONArray("skipped");
        assertEquals(1, skipped.size());
        assertEquals("NOTE", skipped.getJSONObject(0).getString("columnName"));
        assertEquals("T_ORDER", skipped.getJSONObject(0).getString("tableName"));
        assertTrue(skipped.getJSONObject(0).getString("reason").contains("转换表达式"));
        assertEquals(1, result.getJSONArray("updated").size());
        assertEquals("ID", result.getJSONArray("updated").getJSONObject(0).getString("columnName"));
        assertEquals(1, mapping.getConvert().size());
    }

    /** 只读角色：canOperate=false 抛 SecurityException。 */
    @Test
    public void applyCommitRequiresOperate() throws Exception {
        TransformTemplateService svc = serviceWithMapping(
                table("T_USER", "NAME", "VARCHAR(20)"), mapping("M-001"), null, new ArrayList<Object>());
        JSONObject template = svc.save(templateParams("权限模板",
                "[{\"sourceType\":\"VARCHAR(32)\",\"targetType\":\"TEXT\",\"expression\":\"UPPER\"}]"), true);
        try {
            svc.applyCommit(applyParams("M-001", template.getString("id")), false);
            fail("只读角色应抛出 SecurityException");
        } catch (SecurityException e) {
            assertTrue(e.getMessage().contains("只读角色"));
        }
    }

    /** 模板不存在：抛 IllegalArgumentException（复用 get 的“模板不存在”语义）。 */
    @Test
    public void applyCommitMissingTemplateThrows() throws Exception {
        TransformTemplateService svc = serviceWithMapping(
                table("T_USER", "NAME", "VARCHAR(20)"), mapping("M-001"), null, new ArrayList<Object>());
        try {
            svc.applyCommit(applyParams("M-001", "TT-NOTEXIST"), true);
            fail("模板不存在时应抛出 IllegalArgumentException");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage().contains("模板不存在"));
        }
    }

    /** 匹配为空：applied=false 带原因，不调用写入。 */
    @Test
    public void applyCommitNoMatchReturnsNotApplied() throws Exception {
        Mapping mapping = mapping("M-003");
        List<Object> edited = new ArrayList<>();
        TransformTemplateService svc = serviceWithMapping(
                table("T_ORDER", "ID", "BIGINT"), mapping, null, edited);
        JSONObject template = svc.save(templateParams("日期模板",
                "[{\"sourceType\":\"DATE\",\"targetType\":\"TIMESTAMP\",\"expression\":\"UPPER\"}]"), true);

        JSONObject result = svc.applyCommit(applyParams("M-003", template.getString("id")), true);

        assertFalse(result.getBooleanValue("applied"));
        assertTrue(result.getString("reason").contains("未匹配到任何字段"));
        assertTrue(result.getJSONArray("updated").isEmpty());
        assertTrue(result.getJSONArray("skipped").isEmpty());
        assertTrue(edited.isEmpty());
        assertTrue(mapping.getConvert().isEmpty());
    }

    /** ProfileComponent 未注入：降级 export，applied=false 带原因，export 含可粘贴 convert 配置。 */
    @Test
    public void applyCommitFallsBackToExportWithoutProfileComponent() throws Exception {
        TransformTemplateService svc = serviceWithMapping(
                table("T_USER", "NAME", "VARCHAR(20)"), null, null, null);
        JSONObject template = svc.save(templateParams("降级模板",
                "[{\"sourceType\":\"VARCHAR(32)\",\"targetType\":\"TEXT\",\"expression\":\"MASK_MOBILE:3\"}]"), true);

        JSONObject result = svc.applyCommit(applyParams("M-004", template.getString("id")), true);

        assertFalse(result.getBooleanValue("applied"));
        assertTrue(result.getString("reason").contains("ProfileComponent"));
        JSONArray export = result.getJSONArray("export");
        assertEquals(1, export.size());
        JSONObject c = export.getJSONObject(0).getJSONObject("convert");
        assertEquals("NAME", c.getString("name"));
        assertEquals("MASK_MOBILE", c.getString("convertCode"));
        assertEquals("3", c.getString("args"));
        assertEquals(enumName("MASK_MOBILE"), c.getString("convertName"));
        assertTrue(result.getJSONArray("updated").isEmpty());
        assertTrue(result.getString("message").contains("手动应用"));
    }

    /** 合并语义：同名字段既有转换被替换，其它字段既有转换保持原值。 */
    @Test
    public void applyCommitMergesAndKeepsUnrelatedConverts() throws Exception {
        Mapping mapping = mapping("M-005");
        List<Convert> existing = new ArrayList<>();
        existing.add(convert("NAME", "TRIM", enumName("TRIM")));
        existing.add(convert("MEMO", "UPPER", enumName("UPPER")));
        mapping.setConvert(existing);
        TransformTemplateService svc = serviceWithMapping(
                table("T_USER", "NAME", "VARCHAR(20)"), mapping, null, new ArrayList<Object>());
        JSONObject template = svc.save(templateParams("替换模板",
                "[{\"sourceType\":\"VARCHAR(32)\",\"targetType\":\"TEXT\",\"expression\":\"MASK_EMAIL:2\"}]"), true);

        JSONObject result = svc.applyCommit(applyParams("M-005", template.getString("id")), true);

        assertTrue(result.getBooleanValue("applied"));
        List<Convert> converts = mapping.getConvert();
        assertEquals(2, converts.size());
        assertEquals("NAME", converts.get(0).getName());
        assertEquals("MASK_EMAIL", converts.get(0).getConvertCode());
        assertEquals("2", converts.get(0).getArgs());
        assertEquals("MEMO", converts.get(1).getName());
        assertEquals("UPPER", converts.get(1).getConvertCode());
    }

    /** 写入失败：editConfigModel 抛异常 → applied=false + 原因 + export 兜底，不抛 500。 */
    @Test
    public void applyCommitReturnsFalseWhenEditFails() throws Exception {
        TransformTemplateService svc = serviceWithMapping(
                table("T_USER", "NAME", "VARCHAR(20)"), mapping("M-006"),
                new IllegalStateException("存储不可用"), new ArrayList<Object>());
        JSONObject template = svc.save(templateParams("失败模板",
                "[{\"sourceType\":\"VARCHAR(32)\",\"targetType\":\"TEXT\",\"expression\":\"UPPER\"}]"), true);

        JSONObject result = svc.applyCommit(applyParams("M-006", template.getString("id")), true);

        assertFalse(result.getBooleanValue("applied"));
        assertTrue(result.getString("reason").contains("存储不可用"));
        assertTrue(result.getString("message").contains("手动应用"));
        assertEquals(1, result.getJSONArray("export").size());
        assertTrue(result.getJSONArray("updated").isEmpty());
    }

    /** 必填校验：缺 mappingId / 缺 templateId 分别报错。 */
    @Test
    public void applyCommitRequiresMappingIdAndTemplateId() throws Exception {
        TransformTemplateService svc = serviceWithMapping(
                table("T_USER", "NAME", "VARCHAR(20)"), mapping("M-001"), null, new ArrayList<Object>());
        try {
            svc.applyCommit(applyParams(null, "TT-ANY"), true);
            fail("缺少 mappingId 应被拒绝");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage().contains("mappingId"));
        }
        try {
            svc.applyCommit(applyParams("M-001", null), true);
            fail("缺少 templateId 应被拒绝");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage().contains("templateId"));
        }
    }

    /** expression 解析直测：内置码取 ConvertEnum 名称、非内置码用编码本身、无冒号 args 为空。 */
    @Test
    public void buildConvertParsesExpression() {
        JSONObject upper = TransformTemplateService.buildConvert("NAME", "UPPER");
        assertEquals("NAME", upper.getString("name"));
        assertEquals("UPPER", upper.getString("convertCode"));
        assertEquals(enumName("UPPER"), upper.getString("convertName"));
        assertNull(upper.getString("args"));

        JSONObject masked = TransformTemplateService.buildConvert("TEL", "MASK_MOBILE:138****");
        assertEquals("MASK_MOBILE", masked.getString("convertCode"));
        assertEquals("138****", masked.getString("args"));

        JSONObject custom = TransformTemplateService.buildConvert("X", "MY_CUSTOM_CODE:1,2");
        assertEquals("MY_CUSTOM_CODE", custom.getString("convertCode"));
        assertEquals("MY_CUSTOM_CODE", custom.getString("convertName"));
        assertEquals("1,2", custom.getString("args"));
    }

    /* ---------------- 构造工具 ---------------- */

    /**
     * 搭建被测服务：MappingService 伪造返回 mainTables（读字段结构）；
     * profileComponent 为 null 时不注入（覆盖降级分支），否则伪造
     * getMapping 返回 mapping、editConfigModel 记录调用（editError 时抛出）。
     */
    private static TransformTemplateService serviceWithMapping(Table table, Mapping mapping,
                                                                RuntimeException editError,
                                                                List<Object> edited) throws Exception {
        TransformTemplateService svc = new TransformTemplateService(new FakeDb(), tmp());
        MappingCustomTableVO vo = new MappingCustomTableVO();
        vo.setId(table.getName() + "-TASK");
        vo.setName("测试任务");
        vo.setMainTables(Collections.singletonList(table));
        svc.setMappingService(mappingServiceBridge(vo));
        if (mapping != null || editError != null) {
            svc.setProfileComponent(profileComponentBridge(mapping, editError, edited));
        }
        return svc;
    }

    /** 成对参数构造表：table("T", "NAME", "VARCHAR(20)", "AGE", "BIGINT")。 */
    private static Table table(String name, Object... fieldNameTypePairs) {
        Table t = new Table();
        t.setName(name);
        List<Field> cols = new ArrayList<>();
        for (int i = 0; i + 1 < fieldNameTypePairs.length; i += 2) {
            cols.add(new Field((String) fieldNameTypePairs[i], (String) fieldNameTypePairs[i + 1], 0));
        }
        t.setColumn(cols);
        return t;
    }

    private static Mapping mapping(String id) {
        Mapping m = new Mapping();
        m.setId(id);
        m.setName("测试任务-" + id);
        return m;
    }

    private static Convert convert(String name, String code, String convertName) {
        Convert c = new Convert();
        c.setName(name);
        c.setConvertCode(code);
        c.setConvertName(convertName);
        return c;
    }

    /** 从 ConvertEnum 动态取显示名，避免测试硬编码内置枚举的中文名。 */
    private static String enumName(String code) {
        for (ConvertEnum e : ConvertEnum.values()) {
            if (e.getCode().equals(code)) return e.getName();
        }
        return code;
    }

    /** JDK Proxy 伪造 MappingService：仅支持 getMappingCustomTable 只读入口。 */
    private static MappingService mappingServiceBridge(final MappingCustomTableVO customVo) {
        return (MappingService) Proxy.newProxyInstance(MappingService.class.getClassLoader(),
                new Class<?>[]{MappingService.class}, new InvocationHandler() {
                    @Override
                    public Object invoke(Object proxy, Method method, Object[] args) {
                        if ("getMappingCustomTable".equals(method.getName())) {
                            return customVo;
                        }
                        throw new UnsupportedOperationException("测试仅伪造读取方法：" + method.getName());
                    }
                });
    }

    /** JDK Proxy 伪造 ProfileComponent：getMapping 返回任务模型，editConfigModel 记录调用（可注入失败）。 */
    private static ProfileComponent profileComponentBridge(final Mapping mapping,
                                                            final RuntimeException editError,
                                                            final List<Object> edited) {
        return (ProfileComponent) Proxy.newProxyInstance(ProfileComponent.class.getClassLoader(),
                new Class<?>[]{ProfileComponent.class}, new InvocationHandler() {
                    @Override
                    public Object invoke(Object proxy, Method method, Object[] args) {
                        if ("getMapping".equals(method.getName())) {
                            return mapping;
                        }
                        if ("editConfigModel".equals(method.getName())) {
                            if (editError != null) throw editError;
                            if (edited != null && args != null && args.length > 0) edited.add(args[0]);
                            return mapping == null ? null : mapping.getId();
                        }
                        throw new UnsupportedOperationException("测试仅伪造读写方法：" + method.getName());
                    }
                });
    }

    /** DbLinkConnectionSource 空实现：模板服务不连库，仅供构造器注入。 */
    private static final class FakeDb implements DbLinkConnectionSource {
        @Override
        public Connection open(String connectorId) {
            throw new UnsupportedOperationException("结构转换模板测试无需数据库连接");
        }
    }

    private static Map<String, String> templateParams(String name, String typeMappings) {
        Map<String, String> m = new HashMap<>();
        m.put("name", name);
        m.put("description", "wave39 测试");
        m.put("sourceType", "MySQL");
        m.put("targetType", "PostgreSQL");
        m.put("typeMappings", typeMappings);
        return m;
    }

    private static Map<String, String> applyParams(String mappingId, String templateId) {
        Map<String, String> m = new HashMap<>();
        if (mappingId != null) m.put("mappingId", mappingId);
        if (templateId != null) m.put("templateId", templateId);
        return m;
    }

    private static String tmp() throws Exception {
        return Files.createTempDirectory("wave39-tt").resolve("transform-templates.json").toString();
    }
}
