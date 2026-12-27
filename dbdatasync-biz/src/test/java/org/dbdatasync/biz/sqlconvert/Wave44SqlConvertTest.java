package org.dbdatasync.biz.sqlconvert;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import org.junit.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Wave44-B：SQL 方言智能转换（分页 / 函数映射 / 反引号标识符 / 字面量保护 /
 * notes 人工确认提示 / 入参校验含白名单与同方言拦截）。
 */
public class Wave44SqlConvertTest {

    private final SqlConvertService svc = new SqlConvertService();

    private static Map<String, String> params(String sql, String source, String target) {
        Map<String, String> p = new HashMap<>();
        p.put("sql", sql);
        p.put("sourceType", source);
        p.put("targetType", target);
        return p;
    }

    private static JSONObject changeOf(JSONArray changes, String from) {
        for (int i = 0; i < changes.size(); i++) {
            JSONObject c = changes.getJSONObject(i);
            if (from.equals(c.getString("from"))) {
                return c;
            }
        }
        return null;
    }

    private static boolean notesContain(JSONArray notes, String keyword) {
        for (int i = 0; i < notes.size(); i++) {
            if (String.valueOf(notes.get(i)).contains(keyword)) {
                return true;
            }
        }
        return false;
    }

    @Test
    public void mysqlToPgFunctionAndBacktick() {
        JSONObject res = svc.convert(params(
                "SELECT `name`, IFNULL(age, 0) FROM `t_user` WHERE IFNULL(score, 0) > 60",
                "MySQL", "PostgreSQL"));
        assertEquals("MySQL", res.getString("sourceType"));
        assertEquals("PostgreSQL", res.getString("targetType"));
        String sql = res.getString("convertedSql");
        assertTrue(sql.contains("\"name\""));
        assertTrue(sql.contains("\"t_user\""));
        assertTrue(sql.contains("COALESCE(age, 0)"));
        assertTrue(sql.contains("COALESCE(score, 0)"));
        assertFalse(sql.contains("IFNULL"));
        assertFalse(sql.contains("`"));
        JSONArray changes = res.getJSONArray("changes");
        JSONObject func = changeOf(changes, "IFNULL");
        assertNotNull(func);
        assertEquals("functionMapping", func.getString("rule"));
        assertEquals("COALESCE", func.getString("to"));
        assertEquals(2, func.getIntValue("count"));
        JSONObject quote = changeOf(changes, "`标识符`");
        assertNotNull(quote);
        assertEquals("quoteIdentifier", quote.getString("rule"));
        assertEquals("\"标识符\"", quote.getString("to"));
        assertEquals(2, quote.getIntValue("count"));
        assertTrue(res.getString("convertedAt") != null && !res.getString("convertedAt").isEmpty());
    }

    @Test
    public void mysqlToOraclePaginationAndNow() {
        JSONObject res = svc.convert(params(
                "SELECT NOW() AS ts, name FROM t_user ORDER BY id LIMIT 10 OFFSET 5",
                "MySQL", "Oracle"));
        String sql = res.getString("convertedSql");
        assertTrue(sql.contains("OFFSET 5 ROWS FETCH NEXT 10 ROWS ONLY"));
        assertFalse(sql.toUpperCase().contains("LIMIT"));
        assertTrue(sql.contains("SYSDATE"));
        assertFalse(sql.contains("NOW"));
        JSONArray changes = res.getJSONArray("changes");
        JSONObject page = changeOf(changes, "LIMIT n OFFSET m");
        assertNotNull(page);
        assertEquals("pagination", page.getString("rule"));
        assertEquals(1, page.getIntValue("count"));
        JSONObject now = changeOf(changes, "NOW()");
        assertNotNull(now);
        assertEquals("functionMapping", now.getString("rule"));
        assertEquals("SYSDATE", now.getString("to"));
        assertEquals(1, now.getIntValue("count"));
        assertTrue(notesContain(res.getJSONArray("notes"), "OFFSET ... FETCH"));
    }

    @Test
    public void sameDialectRejected() {
        try {
            svc.convert(params("SELECT 1", "MySQL", "mysql"));
            fail("源与目标同方言应报错");
        } catch (IllegalArgumentException e) {
            assertEquals("源与目标方言相同", e.getMessage());
        }
    }

    @Test
    public void invalidInputRejected() {
        try {
            svc.convert(params("   ", "MySQL", "Oracle"));
            fail("空 SQL 应报错");
        } catch (IllegalArgumentException e) {
            assertEquals("SQL 不能为空", e.getMessage());
        }
        try {
            svc.convert(params(new String(new char[100001]).replace('\0', 'a'), "MySQL", "Oracle"));
            fail("超长 SQL 应报错");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage().contains("SQL 过长"));
        }
        try {
            svc.convert(params("SELECT TOP 1 id FROM t_user", "SQLServer", "Oracle"));
            fail("SQL Server 源应被方言白名单拒绝");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage().contains("不支持的 SQL 方言"));
        }
    }

    @Test
    public void stringLiteralProtected() {
        JSONObject res = svc.convert(params(
                "SELECT IFNULL(a, 1) AS v, remark FROM t WHERE remark = 'IFNULL(x,1)' AND label = 'NOW'",
                "MySQL", "PostgreSQL"));
        String sql = res.getString("convertedSql");
        assertTrue(sql.contains("'IFNULL(x,1)'"));
        assertTrue(sql.contains("'NOW'"));
        assertTrue(sql.contains("COALESCE(a, 1)"));
        JSONObject func = changeOf(res.getJSONArray("changes"), "IFNULL");
        assertNotNull(func);
        assertEquals(1, func.getIntValue("count"));
    }

    @Test
    public void mysqlToDmIfnullToNvl() {
        JSONObject res = svc.convert(params("SELECT IFNULL(a, 1) FROM t_user", "MySQL", "DM"));
        assertEquals("DM", res.getString("targetType"));
        JSONObject func = changeOf(res.getJSONArray("changes"), "IFNULL");
        assertNotNull(func);
        assertEquals("NVL", func.getString("to"));
        assertEquals(1, func.getIntValue("count"));
        assertTrue(res.getString("convertedSql").contains("NVL(a, 1)"));
    }

    @Test
    public void autoIncrementNote() {
        JSONObject res = svc.convert(params(
                "CREATE TABLE t_user (id INT AUTO_INCREMENT PRIMARY KEY, name VARCHAR(50))",
                "MySQL", "PostgreSQL"));
        JSONArray notes = res.getJSONArray("notes");
        assertTrue(notesContain(notes, "AUTO_INCREMENT"));
        assertTrue(notesContain(notes, "SERIAL"));
        assertTrue(res.getString("convertedSql").contains("AUTO_INCREMENT"));
    }

    @Test
    public void unsupportedSyntaxNotesAndPgLimitKept() {
        JSONObject res = svc.convert(params(
                "SELECT SUBSTRING_INDEX(email, '@', 1) AS domain FROM t_user",
                "MySQL", "Oracle"));
        assertTrue(notesContain(res.getJSONArray("notes"), "SUBSTRING_INDEX"));
        assertTrue(res.getString("convertedSql").contains("SUBSTRING_INDEX(email, '@', 1)"));

        JSONObject pg = svc.convert(params("SELECT id FROM t_user LIMIT 10 OFFSET 5", "MySQL", "PostgreSQL"));
        assertTrue(pg.getString("convertedSql").contains("LIMIT 10 OFFSET 5"));
        assertTrue(pg.getJSONArray("changes").isEmpty());
        assertTrue(pg.getJSONArray("notes").isEmpty());
    }
}
