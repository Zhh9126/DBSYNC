/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.connector.h2;

import org.dbdatasync.common.util.StringUtil;
import org.dbdatasync.connector.h2.schema.H2SchemaResolver;
import org.dbdatasync.connector.h2.cdc.H2TriggerLogListener;
import org.dbdatasync.connector.h2.storage.H2StorageService;
import org.dbdatasync.connector.h2.validator.H2ConfigValidator;
import org.dbdatasync.sdk.config.DatabaseConfig;
import org.dbdatasync.sdk.config.SqlBuilderConfig;
import org.dbdatasync.sdk.connector.ConfigValidator;
import org.dbdatasync.sdk.connector.database.AbstractDatabaseConnector;
import org.dbdatasync.sdk.connector.database.Database;
import org.dbdatasync.sdk.connector.database.DatabaseConnectorInstance;
import org.dbdatasync.sdk.constant.DatabaseConstant;
import org.dbdatasync.sdk.enums.ListenerTypeEnum;
import org.dbdatasync.sdk.listener.DatabaseQuartzListener;
import org.dbdatasync.sdk.listener.Listener;
import org.dbdatasync.sdk.model.Field;
import org.dbdatasync.sdk.model.PageSql;
import org.dbdatasync.sdk.model.ValidateSyncTask;
import org.dbdatasync.sdk.plugin.ReaderContext;
import org.dbdatasync.sdk.schema.SchemaResolver;
import org.dbdatasync.sdk.storage.StorageService;
import org.dbdatasync.sdk.util.PrimaryKeyUtil;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * H2 内嵌数据库连接器
 *
 * @author 穿云
 * @version 1.0.0
 * @date 2021-11-22 23:55
 */
public final class H2Connector extends AbstractDatabaseConnector {

    private final String QUERY_SCHEMA = "SELECT SCHEMA_NAME FROM INFORMATION_SCHEMA.SCHEMATA WHERE SCHEMA_NAME NOT IN ('INFORMATION_SCHEMA')";

    private final H2ConfigValidator configValidator = new H2ConfigValidator();
    private final H2SchemaResolver schemaResolver = new H2SchemaResolver();

    @Override
    public String getConnectorType() {
        return "H2";
    }

    @Override
    public ConfigValidator getConfigValidator() {
        return configValidator;
    }

    @Override
    public String buildJdbcUrl(DatabaseConfig config, String database) {
        // jdbc:h2:file:./data/h2db
        return "jdbc:h2:file:" + database;
    }

    @Override
    public Listener getListener(String listenerType) {
        if (ListenerTypeEnum.isTiming(listenerType)) {
            return new DatabaseQuartzListener();
        }
        // Wave26/28：H2 无原生日志监听器，Trigger CDC 是唯一增量捕获路径
        if (ListenerTypeEnum.isTrigger(listenerType)) {
            return new H2TriggerLogListener();
        }
        return null;
    }

    @Override
    public StorageService getStorageService() {
        return new H2StorageService();
    }

    @Override
    public List<String> getDatabases(DatabaseConnectorInstance connectorInstance) {
        return connectorInstance.execute(databaseTemplate -> {
            try {
                String name = databaseTemplate.queryForObject("SELECT DATABASE()", String.class);
                if (StringUtil.isNotBlank(name)) {
                    return Collections.singletonList(name);
                }
            } catch (Exception ignored) {
                // fallback below
            }
            return Collections.singletonList("PUBLIC");
        });
    }

    @Override
    public List<String> getSchemas(DatabaseConnectorInstance connectorInstance, String catalog) {
        return connectorInstance.execute(databaseTemplate -> databaseTemplate.queryForList(QUERY_SCHEMA, String.class));
    }

    /**
     * Wave80：H2 默认（非 MySQL 兼容）模式不支持反引号标识符，INSERT/查询会报 bad SQL grammar；
     * 返回空串不加引号——H2 未加引号标识符统一大写，而元数据回读的表/列名本就是大写，
     * 生成 <code>INSERT INTO PUBLIC.T(ID,NAME) VALUES(?,?)</code> 形式合法且大小写天然匹配。
     */
    @Override
    public String buildSqlWithQuotation() {
        return StringUtil.EMPTY;
    }

    /**
     * Wave80：H2 无 catalog 概念（单文件库，JDBC catalog 与 database（文件路径）不对应），
     * 元数据检索忽略 catalog（返回 null，JDBC getColumns 以 null 表示不过滤），
     * 避免把连接 database（文件路径）当 catalog 导致列元数据查不到。
     */
    @Override
    protected String getCatalog(String database, java.sql.Connection connection) throws java.sql.SQLException {
        return null;
    }

    /**
     * Wave80：H2 未显式指定 schema 时按 PUBLIC（文件库默认 schema），
     * 避免驱动 getSchema() 返回 null 时元数据检索漏列。
     */
    @Override
    protected String getSchema(String schema, java.sql.Connection connection) throws java.sql.SQLException {
        return StringUtil.isNotBlank(schema) ? schema : "PUBLIC";
    }

    /**
     * Wave80：H2 文件库无需显式建库 DDL（连接 / 首次建表时数据库文件自动创建）；
     * 返回空串由调用方跳过执行（DatabaseSyncTaskRunner.executeDDL 对空 SQL 直接 return）。
     */
    @Override
    public String buildCreateDatabaseSql(String databaseName, String schemaName) {
        return StringUtil.EMPTY;
    }

    /**
     * Wave80：H2 按库名 / Schema 查 INFORMATION_SCHEMA.SCHEMATA 判断存在性
     * （未指定 schema 时默认 PUBLIC，H2 文件库连接即存在）。
     */
    @Override
    public boolean databaseExists(DatabaseConnectorInstance connectorInstance, String databaseName, String schemaName) {
        return connectorInstance.execute(databaseTemplate -> {
            String name = StringUtil.isNotBlank(schemaName) ? schemaName.trim() : "PUBLIC";
            Integer cnt = databaseTemplate.queryForObject(
                    "SELECT COUNT(*) FROM INFORMATION_SCHEMA.SCHEMATA WHERE UPPER(SCHEMA_NAME) = ?",
                    Integer.class, name.toUpperCase(java.util.Locale.ROOT));
            return cnt != null && cnt > 0;
        });
    }

    @Override
    public String getTargetTableDDL(DatabaseConnectorInstance targetInstance, String tableName, String sourceDDL) {
        return "CREATE TABLE IF NOT EXISTS " + tableName + " (" + sourceDDL + ")";
    }

    /**
     * Wave80：从 INFORMATION_SCHEMA.COLUMNS / INDEXES 生成源表列定义 DDL（H2 作为整库迁移 / 结构迁移源），
     * 返回「列定义串 [, PRIMARY KEY (...)]」（配合 {@link #getTargetTableDDL} 拼 CREATE TABLE IF NOT EXISTS）。
     */
    @Override
    public String getSourceTableDDL(DatabaseConnectorInstance sourceInstance, String sourceTableName) {
        if (sourceInstance == null || StringUtil.isBlank(sourceTableName)) {
            return StringUtil.EMPTY;
        }
        final String tableUpper = sourceTableName.trim().toUpperCase(java.util.Locale.ROOT);
        return sourceInstance.execute(databaseTemplate -> {
            java.util.List<java.util.Map<String, Object>> columns = databaseTemplate.queryForList(
                    "SELECT COLUMN_NAME, DATA_TYPE AS TYPE_NAME, IS_NULLABLE, CHARACTER_MAXIMUM_LENGTH, NUMERIC_PRECISION, NUMERIC_SCALE "
                            + "FROM INFORMATION_SCHEMA.COLUMNS WHERE UPPER(TABLE_NAME) = ? ORDER BY ORDINAL_POSITION",
                    tableUpper);
            if (columns == null || columns.isEmpty()) {
                throw new H2Exception("H2 源表不存在: " + sourceTableName);
            }
            StringBuilder sb = new StringBuilder();
            for (java.util.Map<String, Object> col : columns) {
                if (sb.length() > 0) {
                    sb.append(", ");
                }
                String name = String.valueOf(col.get("COLUMN_NAME"));
                // Wave85：H2 的 DATA_TYPE 返回 SQL 标准名（CHARACTER VARYING 等），
                // 归一为跨库通用名（VARCHAR），保证任何目标库（SQLite/MySQL 等）类型可识别
                String type = normalizeH2TypeName(String.valueOf(col.get("TYPE_NAME")));
                sb.append(name).append(' ').append(type);
                Object charLen = col.get("CHARACTER_MAXIMUM_LENGTH");
                if (charLen != null && ((Number) charLen).longValue() > 0
                        && ("VARCHAR".equals(type) || "CHAR".equals(type))) {
                    sb.append('(').append(((Number) charLen).longValue()).append(')');
                }
                if ("NO".equalsIgnoreCase(String.valueOf(col.get("IS_NULLABLE")))) {
                    sb.append(" NOT NULL");
                }
            }
            try {
                // Wave80：主键用 JDBC DatabaseMetaData.getPrimaryKeys（H2 2.x INFORMATION_SCHEMA.INDEXES
                // 的 PRIMARY_KEY 列不可靠，实测查不到）；schema 取当前连接默认（文件库为 PUBLIC）
                java.sql.Connection conn = databaseTemplate.getSimpleConnection().getConnection();
                String pkSchema = conn.getSchema();
                java.util.List<String> pkColumns = new java.util.ArrayList<>();
                try (java.sql.ResultSet pkRs = conn.getMetaData().getPrimaryKeys(null, pkSchema, tableUpper)) {
                    while (pkRs.next()) {
                        String pkCol = pkRs.getString("COLUMN_NAME");
                        if (StringUtil.isNotBlank(pkCol)) {
                            pkColumns.add(pkCol);
                        }
                    }
                }
                if (!pkColumns.isEmpty()) {
                    sb.append(", PRIMARY KEY (").append(String.join(", ", pkColumns)).append(')');
                }
            } catch (Exception ignore) {
                // 主键信息获取失败时按无主键建表（不影响全量数据迁移）
            }
            return sb.toString();
        });
    }

    /**
     * Wave85：H2 源 DDL 类型名归一（SQL 标准名 → 跨库通用名）——
     * CHARACTER VARYING/CHAR VARYING→VARCHAR、CHARACTER→CHAR、DOUBLE PRECISION→DOUBLE、
     * TIMESTAMP/TIME WITH TIME ZONE→TIMESTAMP/TIME（MySQL/SQLite 等方言不认识标准名）。
     */
    static String normalizeH2TypeName(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return "VARCHAR";
        }
        String t = raw.trim().toUpperCase(java.util.Locale.ROOT);
        if ("CHARACTER VARYING".equals(t) || "CHAR VARYING".equals(t)) {
            return "VARCHAR";
        }
        if ("CHARACTER".equals(t)) {
            return "CHAR";
        }
        if ("DOUBLE PRECISION".equals(t)) {
            return "DOUBLE";
        }
        if ("TIMESTAMP WITH TIME ZONE".equals(t)) {
            return "TIMESTAMP";
        }
        if ("TIME WITH TIME ZONE".equals(t)) {
            return "TIME";
        }
        return t;
    }

    /**
     * Wave85：H2 覆盖结构时删除目标表（IF EXISTS 容忍表不存在，配合自动重建）。
     */
    @Override
    public String buildDropTableSql(DatabaseConnectorInstance targetInstance, String tableName) {
        return "DROP TABLE IF EXISTS " + buildWithQuotation(tableName);
    }

    @Override
    public String getPageSql(PageSql config) {
        StringBuilder sql = new StringBuilder(config.getQuerySql());
        appendOrderByPrimaryKeys(sql, config);
        sql.append(DatabaseConstant.SQLITE_PAGE_SQL);
        return sql.toString();
    }

    @Override
    public Object[] getPageArgs(ReaderContext context) {
        int pageIndex = context.getPageIndex();
        int pageSize = context.getPageSize();
        return new Object[]{pageSize, (pageIndex - 1) * pageSize};
    }

    @Override
    public String getPageCursorSql(PageSql config) {
        if (!PrimaryKeyUtil.isSupportedCursor(config.getFields())) {
            return StringUtil.EMPTY;
        }
        StringBuilder sql = new StringBuilder(config.getQuerySql());
        buildCursorConditionAndOrderBy(sql, config);
        sql.append(DatabaseConstant.SQLITE_PAGE_SQL);
        return sql.toString();
    }

    @Override
    public Object[] getPageCursorArgs(ReaderContext context) {
        int pageSize = context.getPageSize();
        Object[] cursors = context.getCursors();
        if (null == cursors || cursors.length == 0) {
            return new Object[]{pageSize, 0};
        }
        Object[] cursorArgs = buildCursorArgs(cursors);
        if (cursorArgs == null) {
            return new Object[]{pageSize, 0};
        }
        Object[] newCursors = new Object[cursorArgs.length + 2];
        System.arraycopy(cursorArgs, 0, newCursors, 0, cursorArgs.length);
        newCursors[cursorArgs.length] = pageSize;
        newCursors[cursorArgs.length + 1] = 0;
        return newCursors;
    }

    @Override
    public String buildModifyColumnsSql(DatabaseConnectorInstance targetInstance, ValidateSyncTask task, String targetTableName,
                                        List<Field> sourceDefinitions, List<String> targetColumnNames) {
        throw new H2Exception("H2 暂时不支持该功能");
    }

    @Override
    public String generateUniqueCode() {
        return DatabaseConstant.DBS_UNIQUE_CODE;
    }

    @Override
    public String buildUpsertSql(DatabaseConnectorInstance connectorInstance, SqlBuilderConfig config) {
        Database database = config.getDatabase();
        List<String> fieldNames = new ArrayList<>();
        List<String> valuePlaceholders = new ArrayList<>();
        List<String> keyNames = new ArrayList<>();
        config.getFields().forEach(f -> {
            String name = database.buildWithQuotation(f.getName());
            fieldNames.add(name);
            valuePlaceholders.add("?");
            if (f.isPk()) {
                keyNames.add(name);
            }
        });

        String uniqueCode = database.generateUniqueCode();
        StringBuilder table = buildTableName(config);
        // Wave80：H2 不支持 MySQL 的 ON DUPLICATE KEY UPDATE，覆盖写（upsert）改用标准
        // MERGE INTO ... KEY(...)；VALUES 占位符顺序与字段一致，写通道绑参不变。
        if (keyNames.isEmpty()) {
            // 无主键退化普通 INSERT（MERGE 必须有 KEY 列）
            return String.format("%sINSERT INTO %s (%s) VALUES (%s);", uniqueCode, table,
                    StringUtil.join(fieldNames, StringUtil.COMMA), StringUtil.join(valuePlaceholders, StringUtil.COMMA));
        }
        return String.format("%sMERGE INTO %s (%s) KEY(%s) VALUES (%s);", uniqueCode, table,
                StringUtil.join(fieldNames, StringUtil.COMMA), StringUtil.join(keyNames, StringUtil.COMMA),
                StringUtil.join(valuePlaceholders, StringUtil.COMMA));
    }

    /**
     * Wave80：H2 不支持 MySQL 的 INSERT IGNORE（此前普通写入同样 bad SQL grammar），
     * 生成标准 INSERT INTO。
     */
    @Override
    public String buildInsertSql(SqlBuilderConfig config) {
        Database database = config.getDatabase();
        List<String> fieldNames = new ArrayList<>();
        List<String> valuePlaceholders = new ArrayList<>();
        config.getFields().forEach(f -> {
            fieldNames.add(database.buildWithQuotation(f.getName()));
            valuePlaceholders.add("?");
        });

        String uniqueCode = database.generateUniqueCode();
        StringBuilder table = buildTableName(config);
        return String.format("%sINSERT INTO %s (%s) VALUES (%s)", uniqueCode, table,
                StringUtil.join(fieldNames, StringUtil.COMMA), StringUtil.join(valuePlaceholders, StringUtil.COMMA));
    }

    private StringBuilder buildTableName(SqlBuilderConfig config) {
        Database database = config.getDatabase();
        StringBuilder table = new StringBuilder();
        table.append(config.getSchema());
        table.append(database.buildWithQuotation(config.getTableName()));
        return table;
    }

    @Override
    public SchemaResolver getSchemaResolver() {
        return schemaResolver;
    }
}
