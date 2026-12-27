package org.dbdatasync.biz.transform;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import org.dbdatasync.biz.MappingService;
import com.alibaba.fastjson2.JSON;
import org.dbdatasync.biz.dblink.DbLinkConnectionSource;
import org.dbdatasync.biz.vo.MappingCustomTableVO;
import org.dbdatasync.biz.vo.MappingVO;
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
 * Wave38-A：结构转换模板一键应用（匹配报告模式，不修改任务数据）。
 * MappingService 用 JDK Proxy 伪造，getMappingCustomTable 返回真实构造的
 * MappingCustomTableVO（Table + Field 可公共构造）；同时覆盖降级 getMapping
 * 与“无法读取任务字段结构”分支。
 */
public class Wave38TransformApplyTest {

    /** 归一化匹配：VARCHAR(20) 命中模板 VARCHAR(32)（忽略长度与大小写），BIGINT 命中 bigint 并带回表达式。 */
    @Test
    public void applyMatchesTypesIgnoringLengthAndCase() throws Exception {
        TransformTemplateService svc = serviceWithColumns(table("T_USER", "NAME", "VARCHAR(20)", "AGE", "BIGINT"));
        JSONObject template = svc.save(templateParams("varchar/BIGINT 模板",
                "[{\"sourceType\":\"VARCHAR(32)\",\"targetType\":\"TEXT\"},"
                        + "{\"sourceType\":\"bigint\",\"targetType\":\"NUMERIC\",\"expression\":\"TO_NUMBER\"}]"), true);
        JSONObject report = svc.apply(applyParams("M-001", template.getString("id")));

        JSONArray matched = report.getJSONArray("matched");
        assertEquals(2, matched.size());
        assertEquals(0, report.getJSONArray("unmatched").size());

        JSONObject first = matched.getJSONObject(0);
        assertEquals("T_USER", first.getString("tableName"));
        assertEquals("NAME", first.getString("columnName"));
        assertEquals("VARCHAR(20)", first.getString("columnType"));
        assertEquals("TEXT", first.getString("targetType"));
        assertNull(first.getString("expression"));

        JSONObject second = matched.getJSONObject(1);
        assertEquals("AGE", second.getString("columnName"));
        assertEquals("BIGINT", second.getString("columnType"));
        assertEquals("NUMERIC", second.getString("targetType"));
        assertEquals("TO_NUMBER", second.getString("expression"));

        assertEquals(2, report.getJSONObject("summary").getIntValue("matchedCount"));
        assertEquals(0, report.getJSONObject("summary").getIntValue("unmatchedCount"));
    }

    /** 无匹配：模板 sourceType 均未命中字段类型 → matched 为空、unmatched 计满。 */
    @Test
    public void applyNoMatchReturnsEmptyMatched() throws Exception {
        TransformTemplateService svc = serviceWithColumns(table("T_ORDER", "ID", "BIGINT", "NOTE", "TEXT"));
        JSONObject template = svc.save(templateParams("DATE 模板",
                "[{\"sourceType\":\"DATE\",\"targetType\":\"TIMESTAMP\"}]"), true);
        JSONObject report = svc.apply(applyParams("M-002", template.getString("id")));

        assertTrue(report.getJSONArray("matched").isEmpty());
        assertEquals(2, report.getJSONArray("unmatched").size());
        JSONObject miss = report.getJSONArray("unmatched").getJSONObject(0);
        assertEquals("T_ORDER", miss.getString("tableName"));
        assertEquals("ID", miss.getString("columnName"));
        assertEquals("BIGINT", miss.getString("columnType"));
        assertEquals(0, report.getJSONObject("summary").getIntValue("matchedCount"));
        assertEquals(2, report.getJSONObject("summary").getIntValue("unmatchedCount"));
    }

    /** 模板不存在：apply 抛 IllegalArgumentException（复用 get 的“模板不存在”语义）。 */
    @Test
    public void applyMissingTemplateThrows() throws Exception {
        TransformTemplateService svc = serviceWithColumns(table("T_USER", "NAME", "VARCHAR(20)"));
        try {
            svc.apply(applyParams("M-001", "TT-NOTEXIST"));
            fail("模板不存在时应抛出 IllegalArgumentException");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage().contains("模板不存在"));
        }
    }

    /** 报告结构字段齐全：templateId/mappingId/matched/unmatched/summary 及两个计数。 */
    @Test
    public void applyReportStructureComplete() throws Exception {
        TransformTemplateService svc = serviceWithColumns(table("T_A", "C1", "INT"));
        JSONObject template = svc.save(templateParams("结构模板",
                "[{\"sourceType\":\"int\",\"targetType\":\"INTEGER\"}]"), true);
        JSONObject report = svc.apply(applyParams("M-STRUCT", template.getString("id")));

        assertEquals(template.getString("id"), report.getString("templateId"));
        assertEquals("M-STRUCT", report.getString("mappingId"));
        assertTrue(report.containsKey("matched"));
        assertTrue(report.containsKey("unmatched"));
        JSONObject summary = report.getJSONObject("summary");
        assertNotNull(summary);
        assertTrue(summary.containsKey("matchedCount"));
        assertTrue(summary.containsKey("unmatchedCount"));
        JSONObject hit = report.getJSONArray("matched").getJSONObject(0);
        assertTrue(hit.containsKey("tableName"));
        assertTrue(hit.containsKey("columnName"));
        assertTrue(hit.containsKey("columnType"));
        assertTrue(hit.containsKey("targetType"));
        assertTrue(hit.containsKey("expression"));
    }

    /** 无法读取任务字段结构：getMappingCustomTable 与 getMapping 均返回 null → 明确报错。 */
    @Test
    public void applyCannotReadTaskStructureThrows() throws Exception {
        TransformTemplateService svc = new TransformTemplateService(new FakeDb(), tmp());
        svc.setMappingService(mappingServiceBridge(null, null, null));
        JSONObject template = svc.save(templateParams("空任务模板",
                "[{\"sourceType\":\"int\",\"targetType\":\"INTEGER\"}]"), true);
        try {
            svc.apply(applyParams("M-BROKEN", template.getString("id")));
            fail("无法读取字段结构时应抛出 IllegalArgumentException");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage().contains("无法读取任务字段结构"));
        }
    }

    /** 降级路径：getMappingCustomTable 抛异常（连接器不可用）→ 改用 getMapping 的 sourceTable。 */
    @Test
    public void applyFallsBackToGetMappingSourceTable() throws Exception {
        MappingVO vo = new MappingVO(null, null, null);
        vo.setSourceTable(Collections.singletonList(table("T_FALLBACK", "VAL", "DATETIME")));
        TransformTemplateService svc = new TransformTemplateService(new FakeDb(), tmp());
        svc.setMappingService(mappingServiceBridge(null, new RuntimeException("connector 不可用"), vo));
        JSONObject template = svc.save(templateParams("降级模板",
                "[{\"sourceType\":\"DATETIME\",\"targetType\":\"TIMESTAMP\",\"expression\":\"TO_TS\"}]"), true);

        JSONObject report = svc.apply(applyParams("M-FALLBACK", template.getString("id")));
        assertEquals(1, report.getJSONArray("matched").size());
        assertEquals("TIMESTAMP", report.getJSONArray("matched").getJSONObject(0).getString("targetType"));
        assertEquals("TO_TS", report.getJSONArray("matched").getJSONObject(0).getString("expression"));
        assertEquals(1, report.getJSONObject("summary").getIntValue("matchedCount"));
    }

    /** 必填校验：缺 mappingId / 缺 templateId 分别报错。 */
    @Test
    public void applyRequiresMappingIdAndTemplateId() throws Exception {
        TransformTemplateService svc = serviceWithColumns(table("T_USER", "NAME", "VARCHAR(20)"));
        try {
            svc.apply(applyParams(null, "TT-ANY"));
            fail("缺少 mappingId 应被拒绝");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage().contains("mappingId"));
        }
        try {
            svc.apply(applyParams("M-001", null));
            fail("缺少 templateId 应被拒绝");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage().contains("templateId"));
        }
    }

    /** 归一化与匹配静态方法直测：去空白、去括号、大小写不敏感、首条映射优先。 */
    @Test
    public void normalizeTypeAndMatchColumnsDirect() {
        assertEquals("varchar", TransformTemplateService.normalizeType(" VARCHAR(32) "));
        assertEquals("decimal", TransformTemplateService.normalizeType("DECIMAL(p,s)"));
        assertEquals("int", TransformTemplateService.normalizeType("  int "));
        assertEquals("", TransformTemplateService.normalizeType(null));

        JSONArray columns = new JSONArray();
        columns.add(col("T1", "A", "VARCHAR(10)"));
        columns.add(col("T1", "B", "INT"));
        columns.add(col("T1", "C", "INT"));
        JSONArray mappings = JSON.parseArray(
                "[{\"sourceType\":\"varchar(64)\",\"targetType\":\"TEXT\"},{\"sourceType\":\"int\",\"targetType\":\"INTEGER\"}]");
        JSONObject groups = TransformTemplateService.matchColumns(columns, mappings);
        assertEquals(3, groups.getJSONArray("matched").size());
        assertEquals(0, groups.getJSONArray("unmatched").size());
        assertEquals("TEXT", groups.getJSONArray("matched").getJSONObject(0).getString("targetType"));
        assertEquals("INTEGER", groups.getJSONArray("matched").getJSONObject(1).getString("targetType"));
        assertEquals("INTEGER", groups.getJSONArray("matched").getJSONObject(2).getString("targetType"));
        // 无映射模板：全部 unmatched
        JSONObject none = TransformTemplateService.matchColumns(columns, null);
        assertEquals(3, none.getJSONArray("unmatched").size());
        assertTrue(none.getJSONArray("matched").isEmpty());
    }

    /* ---------------- 构造工具 ---------------- */

    /** 带一个“源表两列”任务的模板服务：MappingService 伪造返回真实 MappingCustomTableVO。 */
    private static TransformTemplateService serviceWithColumns(Table table) throws Exception {
        TransformTemplateService svc = new TransformTemplateService(new FakeDb(), tmp());
        MappingCustomTableVO vo = new MappingCustomTableVO();
        vo.setId("M-001");
        vo.setName("测试任务");
        vo.setMainTables(Collections.singletonList(table));
        svc.setMappingService(mappingServiceBridge(vo, null, null));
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

    private static JSONObject col(String tableName, String columnName, String columnType) {
        JSONObject c = new JSONObject();
        c.put("tableName", tableName);
        c.put("columnName", columnName);
        c.put("columnType", columnType);
        return c;
    }

    /** JDK Proxy 伪造 MappingService：仅支持 getMappingCustomTable / getMapping 两个只读入口。 */
    private static MappingService mappingServiceBridge(final MappingCustomTableVO customVo,
                                                        final RuntimeException customError,
                                                        final MappingVO mappingVo) {
        return (MappingService) Proxy.newProxyInstance(MappingService.class.getClassLoader(),
                new Class<?>[]{MappingService.class}, new InvocationHandler() {
                    @Override
                    public Object invoke(Object proxy, Method method, Object[] args) {
                        if ("getMappingCustomTable".equals(method.getName())) {
                            if (customError != null) throw customError;
                            return customVo;
                        }
                        if ("getMapping".equals(method.getName())) return mappingVo;
                        throw new UnsupportedOperationException("测试仅伪造读取方法：" + method.getName());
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
        m.put("description", "wave38 测试");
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
        return Files.createTempDirectory("wave38-tt").resolve("transform-templates.json").toString();
    }
}
