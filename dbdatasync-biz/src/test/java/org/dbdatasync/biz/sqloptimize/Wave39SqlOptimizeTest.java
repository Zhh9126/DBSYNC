package org.dbdatasync.biz.sqloptimize;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Wave39-C：SQL 优化建议规则引擎（规则命中、汇总计数、sqlType 识别、入参校验、多语句拦截）。
 */
public class Wave39SqlOptimizeTest {

    private final SqlOptimizeService svc = new SqlOptimizeService();

    private static boolean hasRule(JSONArray tips, String rule) {
        for (int i = 0; i < tips.size(); i++) {
            if (rule.equals(tips.getJSONObject(i).getString("rule"))) {
                return true;
            }
        }
        return false;
    }

    private static String levelOf(JSONArray tips, String rule) {
        for (int i = 0; i < tips.size(); i++) {
            JSONObject t = tips.getJSONObject(i);
            if (rule.equals(t.getString("rule"))) {
                return t.getString("level");
            }
        }
        return null;
    }

    @Test
    public void selectStarAndLeadingWildcardBothHit() {
        JSONObject res = svc.suggest("select * from t_user where name like '%abc%'");
        JSONArray tips = res.getJSONArray("suggestions");
        assertEquals(2, tips.size());
        assertTrue(hasRule(tips, "selectStar"));
        assertEquals("WARN", levelOf(tips, "selectStar"));
        assertTrue(hasRule(tips, "leadingWildcardLike"));
        assertEquals("WARN", levelOf(tips, "leadingWildcardLike"));
    }

    @Test
    public void deleteWithoutWhereIsCritical() {
        JSONObject res = svc.suggest("delete from t_user");
        JSONObject summary = res.getJSONObject("summary");
        assertTrue(summary.getIntValue("critical") >= 1);
        assertEquals("delete", summary.getString("sqlType"));
        assertEquals("CRITICAL", levelOf(res.getJSONArray("suggestions"), "updateDeleteWithoutWhere"));
    }

    @Test
    public void notInSubqueryHit() {
        JSONObject res = svc.suggest("select id from orders where id not in (select user_id from black_list)");
        assertTrue(hasRule(res.getJSONArray("suggestions"), "notInSubquery"));
        assertEquals("WARN", levelOf(res.getJSONArray("suggestions"), "notInSubquery"));
    }

    @Test
    public void insertWithoutColumnsHit() {
        JSONObject res = svc.suggest("insert into t_user values (1, 'a')");
        JSONObject summary = res.getJSONObject("summary");
        assertTrue(hasRule(res.getJSONArray("suggestions"), "insertWithoutColumns"));
        assertEquals("insert", summary.getString("sqlType"));
        assertTrue(summary.getIntValue("warn") >= 1);
    }

    @Test
    public void cleanSqlHasNoSuggestion() {
        JSONObject res = svc.suggest("select id,name from t where id=1 limit 10");
        JSONObject summary = res.getJSONObject("summary");
        assertEquals(0, res.getJSONArray("suggestions").size());
        assertEquals(0, summary.getIntValue("total"));
        assertEquals(0, summary.getIntValue("critical"));
        assertEquals(0, summary.getIntValue("warn"));
        assertEquals(0, summary.getIntValue("info"));
        assertEquals("select", summary.getString("sqlType"));
        assertNotNull(res.getString("analyzedAt"));
        assertTrue(res.getString("analyzedAt").matches("\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}"));
    }

    @Test
    public void blankOrTooLongRejected() {
        try {
            svc.suggest("   ");
            fail("空白 SQL 应抛 IllegalArgumentException");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage().contains("SQL 不能为空"));
        }
        try {
            svc.suggest(null);
            fail("null SQL 应抛 IllegalArgumentException");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage().contains("SQL 不能为空"));
        }
        StringBuilder big = new StringBuilder("select ");
        for (int i = 0; i < 100000; i++) {
            big.append('a');
        }
        try {
            svc.suggest(big.toString());
            fail("超长 SQL 应抛 IllegalArgumentException");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage().contains("SQL 过长"));
        }
    }

    @Test
    public void sqlTypeDetectUpdateAndDdl() {
        assertEquals("update",
                svc.suggest("update t set a=1 where id=1").getJSONObject("summary").getString("sqlType"));
        assertEquals("ddl",
                svc.suggest("create table t (id int)").getJSONObject("summary").getString("sqlType"));
    }

    @Test
    public void multiStatementIsCritical() {
        JSONObject res = svc.suggest("select 1; select 2");
        JSONObject summary = res.getJSONObject("summary");
        assertEquals("CRITICAL", levelOf(res.getJSONArray("suggestions"), "multiStatement"));
        assertTrue(summary.getIntValue("critical") >= 1);
    }
}
