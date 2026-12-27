/**
 * DBDataSync Copyright 2020-2024 All Rights Reserved.
 */
package org.dbdatasync.biz.schemacompare;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import org.dbdatasync.biz.MappingService;
import org.dbdatasync.common.model.Paging;
import org.dbdatasync.sdk.model.Field;
import org.dbdatasync.sdk.model.Table;
import org.junit.Test;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Wave45-A：结构对比（表/列级差异 + DDL 建议）。
 * MappingService 以 JDK Proxy 模拟：searchTables 按调用参数（id|type）区分源/目标返回构造的 Paging&lt;Table&gt;，
 * 可指定某端拉取时抛异常以验证容错。覆盖：仅源有→CREATE、仅目标有→DROP、缺列→ADD COLUMN、
 * 类型不同→MODIFY+方言 note、两端一致→sameTables、同连接器报错、单端拉取异常→空清单+note 不抛、null 容错。
 */
public class Wave45SchemaCompareTest {

    @SuppressWarnings("unchecked")
    private static MappingService fakeMappingService(final Map<String, List<Table>> tablesByKey, final Set<String> failingKeys) {
        return (MappingService) Proxy.newProxyInstance(MappingService.class.getClassLoader(),
                new Class<?>[]{MappingService.class},
                new InvocationHandler() {
                    @Override
                    public Object invoke(Object proxy, Method method, Object[] args) {
                        if (!"searchTables".equals(method.getName())) {
                            return null;
                        }
                        Map<String, String> p = (Map<String, String>) args[0];
                        String key = p.get("id") + "|" + p.get("type");
                        if (failingKeys != null && failingKeys.contains(key)) {
                            throw new RuntimeException("db down");
                        }
                        List<Table> tables = tablesByKey.get(key);
                        if (tables == null) {
                            tables = Collections.emptyList();
                        }
                        int pageNum = Integer.parseInt(p.get("pageNum"));
                        int pageSize = Integer.parseInt(p.get("pageSize"));
                        Paging<Table> paging = new Paging<>(pageNum, pageSize);
                        paging.setTotal(tables.size());
                        int from = Math.min((pageNum - 1) * pageSize, tables.size());
                        int to = Math.min(from + pageSize, tables.size());
                        paging.setData(new ArrayList<>(tables.subList(from, to)));
                        return paging;
                    }
                });
    }

    private static SchemaCompareService service(MappingService mappingService) throws Exception {
        SchemaCompareService svc = new SchemaCompareService();
        java.lang.reflect.Field f = svc.getClass().getDeclaredField("mappingService");
        f.setAccessible(true);
        f.set(svc, mappingService);
        return svc;
    }

    private static Map<String, String> params(String source, String target) {
        Map<String, String> p = new HashMap<>();
        p.put("sourceConnectorId", source);
        p.put("targetConnectorId", target);
        return p;
    }

    private static Table table(String name, Field... columns) {
        Table t = new Table();
        t.setName(name);
        t.setType("TABLE");
        t.setColumn(new ArrayList<>(Arrays.asList(columns)));
        return t;
    }

    private static Field col(String name, String typeName) {
        return new Field(name, typeName, 0);
    }

    @Test
    public void sourceOnlyTableSuggestsCreate() throws Exception {
        Map<String, List<Table>> byKey = new HashMap<>();
        byKey.put("conn-src|source", Arrays.asList(table("t_user", col("id", "INT"), col("name", "VARCHAR(100)"))));
        byKey.put("conn-tgt|target", Collections.<Table>emptyList());
        JSONObject res = service(fakeMappingService(byKey, null)).compare(params("conn-src", "conn-tgt"));
        JSONObject summary = res.getJSONObject("summary");
        assertEquals(1, summary.getIntValue("sourceTables"));
        assertEquals(0, summary.getIntValue("targetTables"));
        assertEquals(1, summary.getIntValue("missingInTarget"));
        assertEquals(0, summary.getIntValue("missingInSource"));
        assertEquals(0, summary.getIntValue("columnDiff"));
        assertEquals(0, summary.getIntValue("sameTables"));
        JSONArray items = res.getJSONArray("items");
        assertEquals(1, items.size());
        JSONObject item = items.getJSONObject(0);
        assertEquals("t_user", item.getString("table"));
        assertEquals("MISSING_IN_TARGET", item.getString("category"));
        assertEquals("CREATE TABLE t_user (id INT, name VARCHAR(100));", item.getString("ddl"));
        assertTrue(res.getString("comparedAt") != null);
    }

    @Test
    public void targetOnlyTableSuggestsDropWithCautionNote() throws Exception {
        Map<String, List<Table>> byKey = new HashMap<>();
        byKey.put("conn-src|source", Collections.<Table>emptyList());
        byKey.put("conn-tgt|target", Arrays.asList(table("t_order", col("id", "BIGINT"))));
        JSONObject res = service(fakeMappingService(byKey, null)).compare(params("conn-src", "conn-tgt"));
        JSONObject summary = res.getJSONObject("summary");
        assertEquals(1, summary.getIntValue("missingInSource"));
        assertEquals(0, summary.getIntValue("missingInTarget"));
        JSONArray items = res.getJSONArray("items");
        assertEquals(1, items.size());
        JSONObject item = items.getJSONObject(0);
        assertEquals("MISSING_IN_SOURCE", item.getString("category"));
        assertEquals("DROP TABLE t_order;", item.getString("ddl"));
        assertTrue(item.getString("note").contains("谨慎执行"));
    }

    @Test
    public void missingColumnSuggestsAddColumn() throws Exception {
        Map<String, List<Table>> byKey = new HashMap<>();
        byKey.put("conn-src|source", Arrays.asList(table("t_user", col("id", "INT"), col("age", "INT"))));
        byKey.put("conn-tgt|target", Arrays.asList(table("t_user", col("id", "INT"))));
        JSONObject res = service(fakeMappingService(byKey, null)).compare(params("conn-src", "conn-tgt"));
        JSONObject summary = res.getJSONObject("summary");
        assertEquals(1, summary.getIntValue("columnDiff"));
        assertEquals(0, summary.getIntValue("sameTables"));
        JSONArray items = res.getJSONArray("items");
        assertEquals(1, items.size());
        JSONObject item = items.getJSONObject(0);
        assertEquals("COLUMN_DIFF", item.getString("category"));
        assertEquals("t_user", item.getString("table"));
        JSONArray detail = item.getJSONArray("detail");
        assertEquals(1, detail.size());
        JSONObject d = detail.getJSONObject(0);
        assertEquals("age", d.getString("column"));
        assertEquals("INT", d.getString("sourceType"));
        assertNull(d.get("targetType"));
        assertEquals("ALTER TABLE t_user ADD COLUMN age INT;", item.getString("ddl"));
    }

    @Test
    public void typeMismatchSuggestsModifyWithDialectNote() throws Exception {
        Map<String, List<Table>> byKey = new HashMap<>();
        byKey.put("conn-src|source", Arrays.asList(table("t_user", col("name", "VARCHAR(50)"))));
        byKey.put("conn-tgt|target", Arrays.asList(table("t_user", col("name", "VARCHAR(255)"))));
        JSONObject res = service(fakeMappingService(byKey, null)).compare(params("conn-src", "conn-tgt"));
        JSONObject summary = res.getJSONObject("summary");
        assertEquals(1, summary.getIntValue("columnDiff"));
        JSONObject item = res.getJSONArray("items").getJSONObject(0);
        JSONArray detail = item.getJSONArray("detail");
        assertEquals(1, detail.size());
        JSONObject d = detail.getJSONObject(0);
        assertEquals("name", d.getString("column"));
        assertEquals("VARCHAR(50)", d.getString("sourceType"));
        assertEquals("VARCHAR(255)", d.getString("targetType"));
        assertEquals("ALTER TABLE t_user MODIFY COLUMN name VARCHAR(255);", item.getString("ddl"));
        assertTrue(item.getString("note").contains("方言"));
    }

    @Test
    public void identicalStructuresCountedAsSameAndNoItems() throws Exception {
        Map<String, List<Table>> byKey = new HashMap<>();
        byKey.put("conn-src|source", Arrays.asList(
                table("t_a", col("id", "INT")),
                table("t_b", col("name", "VARCHAR(10)"))));
        byKey.put("conn-tgt|target", Arrays.asList(
                table("t_a", col("id", "INT")),
                table("t_b", col("name", "VARCHAR(10)"))));
        JSONObject res = service(fakeMappingService(byKey, null)).compare(params("conn-src", "conn-tgt"));
        JSONObject summary = res.getJSONObject("summary");
        assertEquals(2, summary.getIntValue("sourceTables"));
        assertEquals(2, summary.getIntValue("targetTables"));
        assertEquals(2, summary.getIntValue("sameTables"));
        assertEquals(0, summary.getIntValue("columnDiff"));
        assertEquals(0, summary.getIntValue("missingInTarget"));
        assertEquals(0, summary.getIntValue("missingInSource"));
        assertTrue(res.getJSONArray("items").isEmpty());
        assertTrue(res.getString("comparedAt") != null);
    }

    @Test
    public void sameConnectorRejected() throws Exception {
        MappingService mappingService = fakeMappingService(new HashMap<String, List<Table>>(), null);
        try {
            service(mappingService).compare(params("conn-same", "conn-same"));
            fail("expected IllegalArgumentException for identical source and target");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage().contains("源与目标数据源相同"));
        }
    }

    @Test
    public void sourceFetchFailureFallsBackToEmptyWithNote() throws Exception {
        Map<String, List<Table>> byKey = new HashMap<>();
        byKey.put("conn-src|source", Arrays.asList(table("t_ghost", col("id", "INT"))));
        byKey.put("conn-tgt|target", Arrays.asList(table("t_keep", col("id", "INT"))));
        Set<String> failing = new HashSet<>();
        failing.add("conn-src|source");
        JSONObject res = service(fakeMappingService(byKey, failing)).compare(params("conn-src", "conn-tgt"));
        JSONObject summary = res.getJSONObject("summary");
        assertEquals(0, summary.getIntValue("sourceTables"));
        assertEquals(1, summary.getIntValue("targetTables"));
        assertEquals(1, summary.getIntValue("missingInSource"));
        JSONArray notes = res.getJSONArray("notes");
        assertEquals(1, notes.size());
        assertTrue(notes.getString(0).contains("拉取失败"));
        JSONArray items = res.getJSONArray("items");
        assertEquals(1, items.size());
        assertEquals("DROP TABLE t_keep;", items.getJSONObject(0).getString("ddl"));
    }

    @Test
    public void nullFieldsToleratedWithoutException() throws Exception {
        Map<String, List<Table>> byKey = new HashMap<>();
        List<Table> source = new ArrayList<>();
        source.add(table("t_n", col("id", null)));
        source.add(null);
        byKey.put("conn-src|source", source);
        byKey.put("conn-tgt|target", Collections.<Table>emptyList());
        JSONObject res = service(fakeMappingService(byKey, null)).compare(params("conn-src", "conn-tgt"));
        JSONObject summary = res.getJSONObject("summary");
        assertEquals(1, summary.getIntValue("sourceTables"));
        assertEquals(1, summary.getIntValue("missingInTarget"));
        JSONObject item = res.getJSONArray("items").getJSONObject(0);
        assertEquals("t_n", item.getString("table"));
        assertTrue(item.getString("ddl").startsWith("CREATE TABLE t_n ("));
        assertTrue(item.getString("ddl").contains("id"));
    }
}
