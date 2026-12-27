package org.dbdatasync.biz.text2sql;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Wave44-B：自然语言转 SELECT 模板（词法规则：表 / 列 / 条件 / 排序 / 条数、占位符与置信度）。
 */
public class Wave44Text2SqlTest {

    private final Text2SqlService svc = new Text2SqlService();

    private static boolean notesContain(JSONArray notes, String keyword) {
        for (int i = 0; i < notes.size(); i++) {
            if (String.valueOf(notes.getString(i)).contains(keyword)) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasCondition(JSONArray conditions, String column) {
        for (int i = 0; i < conditions.size(); i++) {
            if (column.equals(conditions.getJSONObject(i).getString("column"))) {
                return true;
            }
        }
        return false;
    }

    @Test
    public void fullPipelineWithConditionOrderLimit() {
        JSONObject r = svc.generate("查询 t_order 表中 status 等于 2 的前 10 条数据，按 created_at 倒序");
        assertEquals("SELECT * FROM t_order WHERE status = 2 ORDER BY created_at DESC LIMIT 10", r.getString("sql"));
        assertTrue(r.getDoubleValue("confidence") >= 0.5);
        assertEquals("t_order", r.getJSONArray("tables").getString(0));
        assertTrue(hasCondition(r.getJSONArray("conditions"), "status"));
    }

    @Test
    public void columnListSplitByConjunction() {
        JSONObject r = svc.generate("从 t_user 查询姓名和年龄的数据");
        assertEquals("SELECT 姓名, 年龄 FROM t_user", r.getString("sql"));
        JSONArray columns = r.getJSONArray("columns");
        assertEquals(2, columns.size());
        assertTrue(notesContain(r.getJSONArray("notes"), "列名请按实际表结构调整"));
    }

    @Test
    public void textValueQuoted() {
        JSONObject r = svc.generate("查找 t_log 中 level 为 ERROR 的记录");
        assertEquals("SELECT * FROM t_log WHERE level = 'ERROR'", r.getString("sql"));
    }

    @Test
    public void missingTableUsesPlaceholder() {
        JSONObject r = svc.generate("查询状态等于 1 的数据");
        assertTrue(r.getString("sql").contains("<table>"));
        assertTrue(r.getDoubleValue("confidence") <= 0.3);
        assertTrue(notesContain(r.getJSONArray("notes"), "未识别表名"));
    }

    @Test
    public void likeConditionAndLimit() {
        JSONObject r = svc.generate("从 t_user 找 name 包含 张 的前 5 条");
        String sql = r.getString("sql");
        assertTrue(sql.contains("name LIKE '%张%'"));
        assertTrue(sql.contains("LIMIT 5"));
    }

    @Test
    public void blankDescriptionRejected() {
        try {
            svc.generate("   ");
            fail("expected IllegalArgumentException");
        } catch (IllegalArgumentException e) {
            assertEquals("请输入描述", e.getMessage());
        }
        try {
            svc.generate(null);
            fail("expected IllegalArgumentException");
        } catch (IllegalArgumentException e) {
            assertEquals("请输入描述", e.getMessage());
        }
    }
}
