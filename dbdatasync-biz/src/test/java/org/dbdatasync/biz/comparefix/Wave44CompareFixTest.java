/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.biz.comparefix;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import org.dbdatasync.biz.ValidateSyncService;
import org.junit.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Wave44-C：对比差异修复 SQL 生成（明细行键名按 TaskDetailProfile 铺平结构构造）。
 */
public class Wave44CompareFixTest {

    @Test
    public void twoDiffRowsGenerateTwoUpdatesWithCorrectPk() throws Exception {
        List<Map<String, Object>> rows = new ArrayList<>();
        rows.add(rowData("db_user.t_member", diffItem("数据不一致", "1", Arrays.asList("id"),
                detail("name", "张三", "李四", false))));
        rows.add(rowData("db_order.t_order", diffItem("数据不一致", "100", Arrays.asList("id"),
                detail("amount", 10, 20, false))));
        CompareFixService svc = service(fake(rows, null));

        JSONObject result = svc.buildFixSql(params("taskId", "T1"));

        assertEquals("T1", result.getString("taskId"));
        assertEquals(2, result.getIntValue("total"));
        assertNotNull(result.getString("generatedAt"));
        JSONArray items = result.getJSONArray("items");
        assertEquals(2, items.size());
        JSONObject first = items.getJSONObject(0);
        assertEquals("UPDATE db_user.t_member SET name = '李四' WHERE id = 1", first.getString("sql"));
        assertEquals("id=1", first.getString("key"));
        JSONObject second = items.getJSONObject(1);
        assertEquals("UPDATE db_order.t_order SET amount = 20 WHERE id = 100", second.getString("sql"));
        assertEquals("id=100", second.getString("key"));
    }

    @Test
    public void singleQuoteInValueEscapedAsDoubledQuote() throws Exception {
        List<Map<String, Object>> rows = new ArrayList<>();
        rows.add(rowData("db_user.t_member", diffItem("数据不一致", "9", Arrays.asList("id"),
                detail("remark", "O'Neil", "O'Brien", false))));
        CompareFixService svc = service(fake(rows, null));

        JSONArray items = svc.buildFixSql(params("taskId", "T1")).getJSONArray("items");

        assertEquals(1, items.size());
        assertEquals("UPDATE db_user.t_member SET remark = 'O''Brien' WHERE id = 9",
                items.getJSONObject(0).getString("sql"));
    }

    @Test
    public void nullValueRenderedAsBareNull() throws Exception {
        List<Map<String, Object>> rows = new ArrayList<>();
        rows.add(rowData("db_user.t_member", diffItem("数据不一致", "5", Arrays.asList("id"),
                detail("age", 25, null, false))));
        CompareFixService svc = service(fake(rows, null));

        JSONArray items = svc.buildFixSql(params("taskId", "T1")).getJSONArray("items");

        assertEquals(1, items.size());
        assertEquals("UPDATE db_user.t_member SET age = NULL WHERE id = 5",
                items.getJSONObject(0).getString("sql"));
    }

    @Test
    public void missingAndExtraRowsGenerateInsertAndDelete() throws Exception {
        List<Map<String, Object>> rows = new ArrayList<>();
        rows.add(rowData("db_user.t_member", diffItem("目标缺失", null, null,
                detail("id", 1, null, true),
                detail("name", "张三", null, false),
                detail("age", 20, null, false))));
        rows.add(rowData("db_user.t_member", diffItem("目标多余", "7", Arrays.asList("id"),
                detail("id", 7, 7, true))));
        CompareFixService svc = service(fake(rows, null));

        JSONArray items = svc.buildFixSql(params("taskId", "T1")).getJSONArray("items");

        assertEquals(2, items.size());
        assertEquals("INSERT INTO db_user.t_member (id, name, age) VALUES (1, '张三', 20)",
                items.getJSONObject(0).getString("sql"));
        assertEquals("DELETE FROM db_user.t_member WHERE id = 7", items.getJSONObject(1).getString("sql"));
    }

    @Test
    public void detailStatusPassedThroughAndLimitTruncates() throws Exception {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 0; i < 150; i++) {
            rows.add(rowData("db_user.t_member", diffItem("数据不一致", String.valueOf(i), Arrays.asList("id"),
                    detail("age", i, i + 1, false))));
        }
        List<String[]> calls = new ArrayList<>();
        CompareFixService svc = service(fake(rows, calls));

        svc.buildFixSql(params("taskId", "T1", "detailStatus", "success"));
        assertEquals("success", calls.get(0)[1]);

        svc.buildFixSql(params("taskId", "T1"));
        assertEquals("fail", calls.get(1)[1]);

        svc.buildFixSql(params("taskId", "T1", "detailStatus", "all"));
        assertEquals("", calls.get(2)[1]);

        JSONObject limited = svc.buildFixSql(params("taskId", "T1", "limit", "2"));
        assertEquals(2, limited.getIntValue("total"));

        JSONObject capped = svc.buildFixSql(params("taskId", "T1", "limit", "200"));
        assertEquals(100, capped.getIntValue("total"));
    }

    @Test
    public void blankTaskIdRejected() {
        CompareFixService svc = service(fake(new ArrayList<>(), null));
        try {
            svc.buildFixSql(params("taskId", "  "));
            fail("blank taskId should be rejected");
        } catch (IllegalArgumentException e) {
            assertEquals("任务ID不能为空", e.getMessage());
        }
    }

    @Test
    public void unknownTypeQuotedWithNote() throws Exception {
        Object unknown = new java.sql.Timestamp(0);
        List<Map<String, Object>> rows = new ArrayList<>();
        rows.add(rowData("db_user.t_member", diffItem("数据不一致", "3", Arrays.asList("id"),
                detail("ext", "raw", unknown, false))));
        CompareFixService svc = service(fake(rows, null));

        JSONObject item = svc.buildFixSql(params("taskId", "T1")).getJSONArray("items").getJSONObject(0);

        String sql = item.getString("sql");
        assertTrue(sql.startsWith("UPDATE db_user.t_member SET ext = '"));
        assertTrue(sql.endsWith("' WHERE id = 3"));
        assertTrue(item.getString("note").contains("未知类型"));
    }

    /* ---------------- 构造与桩 ---------------- */

    private static Map<String, String> params(String... kv) {
        Map<String, String> m = new HashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            m.put(kv[i], kv[i + 1]);
        }
        return m;
    }

    private static Map<String, Object> rowData(String table, Map<String, Object> diffItem) {
        Map<String, Object> row = new HashMap<>();
        row.put("type", "rowData");
        row.put("targetTable", table);
        row.put("targetTableName", table);
        row.put("content", Arrays.asList(diffItem));
        row.put("diffTotal", 1);
        return row;
    }

    private static Map<String, Object> diffItem(String msg, String key, List<String> pkFields,
                                                Map<String, Object>... details) {
        Map<String, Object> item = new HashMap<>();
        item.put("type", "rowData");
        item.put("msg", msg);
        item.put("details", Arrays.asList(details));
        if (pkFields != null) {
            item.put("pkFields", pkFields);
        }
        if (key != null) {
            item.put("key", key);
        }
        return item;
    }

    private static Map<String, Object> detail(String field, Object source, Object target, boolean pk) {
        Map<String, Object> d = new HashMap<>();
        d.put("field", field);
        d.put("source", source);
        d.put("target", target);
        d.put("pk", pk);
        return d;
    }

    private static ValidateSyncService fake(List<Map<String, Object>> rows, List<String[]> calls) {
        return (ValidateSyncService) Proxy.newProxyInstance(
                ValidateSyncService.class.getClassLoader(),
                new Class<?>[]{ValidateSyncService.class},
                (proxy, method, args) -> {
                    if ("listResultDetails".equals(method.getName())) {
                        if (calls != null) {
                            calls.add(new String[]{
                                    String.valueOf(args[0]),
                                    args[1] == null ? null : String.valueOf(args[1])});
                        }
                        return new ArrayList<>(rows);
                    }
                    return null;
                });
    }

    private static CompareFixService service(ValidateSyncService validateSyncService) {
        CompareFixService svc = new CompareFixService();
        try {
            Field field = CompareFixService.class.getDeclaredField("validateSyncService");
            field.setAccessible(true);
            field.set(svc, validateSyncService);
        } catch (Exception e) {
            throw new IllegalStateException("inject fake ValidateSyncService failed", e);
        }
        return svc;
    }
}
