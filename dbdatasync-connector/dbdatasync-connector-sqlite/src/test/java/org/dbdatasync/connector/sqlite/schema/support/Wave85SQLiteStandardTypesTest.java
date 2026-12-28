package org.dbdatasync.connector.sqlite.schema.support;

import org.dbdatasync.connector.sqlite.schema.SQLiteSchemaResolver;
import org.dbdatasync.sdk.model.Field;
import org.junit.Test;

import java.sql.Types;

import static org.junit.Assert.assertEquals;

/**
 * Wave85：SQLite 字符串类型补注册 SQL 标准变体（CHARACTER VARYING / CHARACTER）——
 * H2/PG 等源库的标准类型名建到 SQLite 目标后值转换可识别（曾导致 H2→SQLite
 * NAME 列 CHARACTER VARYING 转换失败、分片大面积写失败）。
 */
public class Wave85SQLiteStandardTypesTest {

    private static final SQLiteSchemaResolver RESOLVER = new SQLiteSchemaResolver();

    @Test
    public void characterVaryingMergesAsString() {
        Field field = new Field("NAME", "CHARACTER VARYING", Types.VARCHAR, false);
        assertEquals("h-1", RESOLVER.merge("h-1", field));
    }

    @Test
    public void characterMergesAsString() {
        Field field = new Field("CODE", "CHARACTER", Types.CHAR, false);
        assertEquals("X", RESOLVER.merge("X", field));
    }

    @Test
    public void caseInsensitiveStillWorks() {
        Field field = new Field("NAME", "character varying", Types.VARCHAR, false);
        assertEquals("v", RESOLVER.merge("v", field));
    }
}
