package org.dbdatasync.connector.h2;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

/**
 * Wave85：H2 源 DDL 类型名归一（SQL 标准名 → 跨库通用名）。
 * H2 的 INFORMATION_SCHEMA.DATA_TYPE 返回 CHARACTER VARYING 等标准名，
 * MySQL/SQLite 等方言目标不识别（曾导致 H2→SQLite 值转换失败）。
 */
public class Wave85H2TypeNormalizeTest {

    @Test
    public void standardNamesNormalizeToCommonNames() {
        assertEquals("VARCHAR", H2Connector.normalizeH2TypeName("CHARACTER VARYING"));
        assertEquals("VARCHAR", H2Connector.normalizeH2TypeName("character varying"));
        assertEquals("VARCHAR", H2Connector.normalizeH2TypeName("CHAR VARYING"));
        assertEquals("CHAR", H2Connector.normalizeH2TypeName("CHARACTER"));
        assertEquals("DOUBLE", H2Connector.normalizeH2TypeName("DOUBLE PRECISION"));
        assertEquals("TIMESTAMP", H2Connector.normalizeH2TypeName("TIMESTAMP WITH TIME ZONE"));
        assertEquals("TIME", H2Connector.normalizeH2TypeName("TIME WITH TIME ZONE"));
    }

    @Test
    public void commonNamesPassThrough() {
        assertEquals("VARCHAR", H2Connector.normalizeH2TypeName("VARCHAR"));
        assertEquals("BIGINT", H2Connector.normalizeH2TypeName("bigint"));
        assertEquals("NUMERIC", H2Connector.normalizeH2TypeName("NUMERIC"));
        assertEquals("INT", H2Connector.normalizeH2TypeName(" INT "));
    }

    @Test
    public void blankFallsBackToVarchar() {
        assertEquals("VARCHAR", H2Connector.normalizeH2TypeName(null));
        assertEquals("VARCHAR", H2Connector.normalizeH2TypeName(""));
        assertEquals("VARCHAR", H2Connector.normalizeH2TypeName("   "));
    }
}
