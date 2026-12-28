package org.dbdatasync.connector.h2;

import org.dbdatasync.sdk.config.SqlBuilderConfig;
import org.dbdatasync.sdk.model.Field;
import org.junit.Test;

import java.lang.reflect.Method;
import java.sql.Connection;
import java.sql.Types;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Wave80：H2 连接器方言修复（真机实测 H2→H2 分片迁移暴露的 6 项缺陷）：
 * ① buildSqlWithQuotation 不再返回反引号（H2 默认模式不支持）；
 * ② buildInsertSql 去掉 MySQL 的 INSERT IGNORE；
 * ③ buildUpsertSql 改标准 MERGE INTO ... KEY(...)（H2 不支持 ON DUPLICATE KEY UPDATE）；
 * ④ buildDropTableSql 返回 DROP TABLE IF EXISTS（覆盖结构可用）；
 * ⑤ buildCreateDatabaseSql 返回空串（文件库连接即建库，executeDDL 跳过空 SQL）；
 * ⑥ getCatalog 返回 null / getSchema 默认 PUBLIC（元数据检索不再被文件路径 catalog 干扰）。
 */
public class Wave80H2DialectTest {

    private static Field field(String name, String type, int code, boolean pk) {
        return new Field(name, type, code, pk);
    }

    private static SqlBuilderConfig configOf() {
        java.util.List<Field> fields = new java.util.ArrayList<Field>();
        fields.add(field("ID", "BIGINT", Types.BIGINT, true));
        fields.add(field("NAME", "VARCHAR", Types.VARCHAR, false));
        fields.add(field("AMOUNT", "NUMERIC", Types.NUMERIC, false));
        return new SqlBuilderConfig(new H2Connector(), "PUBLIC.", "T_SPLIT_DEMO",
                java.util.Collections.singletonList("ID"), fields, null);
    }

    @Test
    public void quotationIsBlankForH2DefaultMode() {
        assertEquals(String.class.cast("").length() == 0, new H2Connector().buildSqlWithQuotation().isEmpty());
    }

    @Test
    public void insertSqlIsStandardWithoutIgnore() {
        String sql = new H2Connector().buildInsertSql(configOf());
        assertTrue(sql, sql.contains("INSERT INTO PUBLIC.T_SPLIT_DEMO (ID,NAME,AMOUNT) VALUES (?,?,?)"));
        assertTrue(sql, !sql.toUpperCase().contains("IGNORE"));
    }

    @Test
    public void upsertSqlUsesMergeIntoWithKey() {
        String sql = new H2Connector().buildUpsertSql(null, configOf());
        assertTrue(sql, sql.contains("MERGE INTO PUBLIC.T_SPLIT_DEMO (ID,NAME,AMOUNT) KEY(ID) VALUES (?,?,?)"));
        assertTrue(sql, !sql.toUpperCase().contains("ON DUPLICATE"));
        assertTrue(sql, sql.endsWith(";"));
    }

    @Test
    public void dropTableSqlUsesIfExists() {
        String sql = new H2Connector().buildDropTableSql(null, "T_SPLIT_DEMO");
        assertEquals("DROP TABLE IF EXISTS T_SPLIT_DEMO", sql);
    }

    @Test
    public void createDatabaseSqlIsBlankForFileDatabase() {
        assertEquals("", new H2Connector().buildCreateDatabaseSql("/tmp/w80dst", "PUBLIC"));
    }

    @Test
    public void catalogIsIgnoredAndSchemaDefaultsToPublic() throws Exception {
        H2Connector connector = new H2Connector();
        Method getCatalog = AbstractDatabaseConnectorAccessor.catalogMethod();
        getCatalog.setAccessible(true);
        assertNull(getCatalog.invoke(connector, "/tmp/w80dst", (Connection) null));

        Method getSchema = AbstractDatabaseConnectorAccessor.schemaMethod();
        getSchema.setAccessible(true);
        assertEquals("PUBLIC", getSchema.invoke(connector, "", (Connection) null));
        assertEquals("PUBLIC", getSchema.invoke(connector, "PUBLIC", (Connection) null));
    }

    /** 反射访问父类 protected 方法（避免为测试扩大可见性） */
    private static final class AbstractDatabaseConnectorAccessor {
        static Method catalogMethod() throws Exception {
            return H2Connector.class.getSuperclass().getDeclaredMethod("getCatalog", String.class, Connection.class);
        }

        static Method schemaMethod() throws Exception {
            return H2Connector.class.getSuperclass().getDeclaredMethod("getSchema", String.class, Connection.class);
        }
    }
}
