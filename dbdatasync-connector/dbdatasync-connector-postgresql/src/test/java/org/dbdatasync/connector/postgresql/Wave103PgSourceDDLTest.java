/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.connector.postgresql;

import org.dbdatasync.common.util.StringUtil;
import org.dbdatasync.sdk.connector.database.DatabaseConnectorInstance;
import org.junit.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Wave103：PG 系源表结构 DDL 生成（getSourceTableDDL）单测。
 *
 * <p>覆盖：类型名归一（information_schema SQL 标准名 → 跨库通用名）、
 * 简单字面量 DEFAULT 判定（跳过序列/函数表达式）、列定义串组装
 * （长度/精度/NOT NULL/DEFAULT）、空参守卫（null 实例/空表名返回 EMPTY）。
 * 一次实现覆盖 PostgreSQL/OpenGauss/GaussDB/Kingbase 四连接器（继承复用）。</p>
 *
 * @author DBDataSync
 * @version 2.1.6
 * @date 2026-12-29
 */
public class Wave103PgSourceDDLTest {

    private static Map<String, Object> column(String name, String type, String nullable,
                                               Long charLen, Long numPrec, Long numScale, String def) {
        Map<String, Object> col = new LinkedHashMap<>();
        col.put("column_name", name);
        col.put("data_type", type);
        col.put("is_nullable", nullable);
        col.put("character_maximum_length", charLen);
        col.put("numeric_precision", numPrec);
        col.put("numeric_scale", numScale);
        col.put("column_default", def);
        return col;
    }

    @Test
    public void testNormalizePgTypeName() {
        assertEquals("VARCHAR", PostgreSQLConnector.normalizePgTypeName("character varying"));
        assertEquals("VARCHAR", PostgreSQLConnector.normalizePgTypeName("char varying"));
        assertEquals("CHAR", PostgreSQLConnector.normalizePgTypeName("character"));
        assertEquals("DOUBLE", PostgreSQLConnector.normalizePgTypeName("double precision"));
        assertEquals("TIMESTAMP", PostgreSQLConnector.normalizePgTypeName("timestamp without time zone"));
        assertEquals("TIMESTAMP", PostgreSQLConnector.normalizePgTypeName("timestamp with time zone"));
        assertEquals("TIME", PostgreSQLConnector.normalizePgTypeName("time with time zone"));
        assertEquals("DECIMAL", PostgreSQLConnector.normalizePgTypeName("numeric"));
        assertEquals("INT", PostgreSQLConnector.normalizePgTypeName("integer"));
        // 原样大写透传
        assertEquals("BIGINT", PostgreSQLConnector.normalizePgTypeName("bigint"));
        assertEquals("TEXT", PostgreSQLConnector.normalizePgTypeName("text"));
        assertEquals("BOOLEAN", PostgreSQLConnector.normalizePgTypeName("boolean"));
        assertEquals("DATE", PostgreSQLConnector.normalizePgTypeName("date"));
        // 兜底
        assertEquals("VARCHAR", PostgreSQLConnector.normalizePgTypeName(null));
        assertEquals("VARCHAR", PostgreSQLConnector.normalizePgTypeName("  "));
    }

    @Test
    public void testIsSimplePgDefault() {
        // 数字字面量
        assertTrue(PostgreSQLConnector.isSimplePgDefault("0"));
        assertTrue(PostgreSQLConnector.isSimplePgDefault("-1"));
        assertTrue(PostgreSQLConnector.isSimplePgDefault("3.14"));
        // 字符串字面量（information_schema 原样带引号返回）
        assertTrue(PostgreSQLConnector.isSimplePgDefault("'INSERT'"));
        // 带类型转换后缀的字符串字面量（PG 常见形式）
        assertTrue(PostgreSQLConnector.isSimplePgDefault("'INSERT'::character varying"));
        assertTrue(PostgreSQLConnector.isSimplePgDefault("'x'::text"));
        // 布尔
        assertTrue(PostgreSQLConnector.isSimplePgDefault("true"));
        assertTrue(PostgreSQLConnector.isSimplePgDefault("FALSE"));
        // 序列/表达式/函数：跳过
        assertFalse(PostgreSQLConnector.isSimplePgDefault("nextval('w102_gauss_id_seq'::regclass)"));
        assertFalse(PostgreSQLConnector.isSimplePgDefault("now()"));
        assertFalse(PostgreSQLConnector.isSimplePgDefault("CURRENT_TIMESTAMP"));
        // 含转义引号的复杂串：跳过
        assertFalse(PostgreSQLConnector.isSimplePgDefault("'a''b'"));
        // 空与 null
        assertFalse(PostgreSQLConnector.isSimplePgDefault(null));
        assertFalse(PostgreSQLConnector.isSimplePgDefault(""));
        assertFalse(PostgreSQLConnector.isSimplePgDefault("null"));
    }

    @Test
    public void testExtractPgStringDefault() {
        assertEquals("'INSERT'", PostgreSQLConnector.extractPgStringDefault("'INSERT'"));
        assertEquals("'INSERT'", PostgreSQLConnector.extractPgStringDefault("'INSERT'::character varying"));
        assertEquals("'x'", PostgreSQLConnector.extractPgStringDefault("'x'::text"));
        assertEquals("''", PostgreSQLConnector.extractPgStringDefault("''"));
        // 非字符串形式 / 复杂转义 / null
        assertEquals(null, PostgreSQLConnector.extractPgStringDefault("0"));
        assertEquals(null, PostgreSQLConnector.extractPgStringDefault("nextval('s')"));
        assertEquals(null, PostgreSQLConnector.extractPgStringDefault("'a''b'"));
        assertEquals(null, PostgreSQLConnector.extractPgStringDefault(null));
    }

    @Test
    public void testBuildColumnDefinitions() {
        List<Map<String, Object>> columns = new ArrayList<>();
        columns.add(column("id", "bigint", "NO", null, null, null, null));
        columns.add(column("name", "character varying", "NO", 60L, null, null, null));
        columns.add(column("amt", "numeric", "YES", null, 12L, 2L, null));
        columns.add(column("op", "character varying", "YES", 16L, null, null, "'INSERT'::character varying"));
        columns.add(column("flag", "boolean", "YES", null, null, null, "true"));
        columns.add(column("seq", "integer", "YES", null, null, null, "nextval('s1'::regclass)"));
        columns.add(column("ts", "timestamp without time zone", "YES", null, null, null, "now()"));

        String ddl = PostgreSQLConnector.buildPgColumnDefinitions(columns);
        assertEquals("id BIGINT NOT NULL"
                + ", name VARCHAR(60) NOT NULL"
                + ", amt DECIMAL(12,2)"
                + ", op VARCHAR(16) DEFAULT 'INSERT'"
                + ", flag BOOLEAN DEFAULT true"
                + ", seq INT"
                + ", ts TIMESTAMP", ddl);
    }

    @Test
    public void testBuildColumnDefinitionsEdge() {
        // 空列表 → 空串
        assertEquals("", PostgreSQLConnector.buildPgColumnDefinitions(new ArrayList<>()));
        // DECIMAL 无精度不输出括号；CHAR 带长度
        List<Map<String, Object>> cols = new ArrayList<>();
        cols.add(column("a", "numeric", "YES", null, 0L, 0L, null));
        cols.add(column("b", "character", "NO", 5L, null, null, null));
        assertEquals("a DECIMAL, b CHAR(5) NOT NULL", PostgreSQLConnector.buildPgColumnDefinitions(cols));
        // nullable 值大小写不敏感（'no' 也判 NOT NULL）
        List<Map<String, Object>> cols2 = new ArrayList<>();
        Map<String, Object> c = new HashMap<>();
        c.put("column_name", "x");
        c.put("data_type", "integer");
        c.put("is_nullable", "no");
        c.put("character_maximum_length", null);
        c.put("numeric_precision", null);
        c.put("numeric_scale", null);
        c.put("column_default", null);
        cols2.add(c);
        assertEquals("x INT NOT NULL", PostgreSQLConnector.buildPgColumnDefinitions(cols2));
        // 数字精度 scale 缺省（=0）只输出精度
        List<Map<String, Object>> cols3 = new ArrayList<>();
        cols3.add(column("p", "numeric", "YES", null, 10L, 0L, null));
        assertEquals("p DECIMAL(10)", PostgreSQLConnector.buildPgColumnDefinitions(cols3));
    }

    @Test
    public void testGuardEmptyParams() {
        PostgreSQLConnector connector = new PostgreSQLConnector();
        // null 实例 / 空表名：不触碰数据库即返回 EMPTY
        assertEquals(StringUtil.EMPTY, connector.getSourceTableDDL(null, "t"));
        assertEquals(StringUtil.EMPTY, connector.getSourceTableDDL((DatabaseConnectorInstance) null, ""));
    }
}
