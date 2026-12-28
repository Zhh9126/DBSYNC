package org.dbdatasync.connector.sqlite;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

/**
 * Wave84：SQLite 连接器方言修复（文件库对齐 H2 模式）：
 * ① buildCreateDatabaseSql 返回空串（SQLite 连接 / 首次建表时自动建库文件，executeDDL 跳过空 SQL）；
 * ② getTargetTableDDL 生成 CREATE TABLE IF NOT EXISTS（SQLite 可作自动建表目标）；
 * ③ buildDropTableSql 返回 DROP TABLE IF EXISTS（覆盖结构可用）；
 * ④ buildSqlWithQuotation 保持标准双引号（锁定既有行为）。
 * getSourceTableDDL（PRAGMA table_info）/ databaseExists（sqlite_master）依赖连接，真机验证。
 */
public class Wave84SQLiteDialectTest {

    @Test
    public void createDatabaseSqlIsBlankForFileDatabase() {
        assertEquals("", new SQLiteConnector().buildCreateDatabaseSql("/tmp/w84src", null));
    }

    @Test
    public void targetTableDdlUsesCreateIfNotExists() {
        String ddl = new SQLiteConnector().getTargetTableDDL(null, "T_SPLIT", "ID INTEGER NOT NULL, NAME TEXT, PRIMARY KEY (ID)");
        assertEquals("CREATE TABLE IF NOT EXISTS \"T_SPLIT\" (ID INTEGER NOT NULL, NAME TEXT, PRIMARY KEY (ID))", ddl);
    }

    @Test
    public void dropTableSqlUsesIfExists() {
        assertEquals("DROP TABLE IF EXISTS \"T_SPLIT\"", new SQLiteConnector().buildDropTableSql(null, "T_SPLIT"));
    }

    @Test
    public void quotationIsStandardDoubleQuote() {
        assertEquals("\"", new SQLiteConnector().buildSqlWithQuotation());
    }
}
