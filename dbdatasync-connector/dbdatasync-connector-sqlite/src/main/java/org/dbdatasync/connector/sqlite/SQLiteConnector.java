/**
 * DBDataSync Copyright 2020-2023 All Rights Reserved.
 */
package org.dbdatasync.connector.sqlite;

import org.dbdatasync.common.util.CollectionUtils;
import org.dbdatasync.common.util.StringUtil;
import org.dbdatasync.connector.sqlite.schema.SQLiteSchemaResolver;
import org.dbdatasync.connector.sqlite.storage.SqliteStorageService;
import org.dbdatasync.connector.sqlite.validator.SQLiteConfigValidator;
import org.dbdatasync.sdk.config.DatabaseConfig;
import org.dbdatasync.sdk.config.SqlBuilderConfig;
import org.dbdatasync.sdk.connector.ConfigValidator;
import org.dbdatasync.sdk.connector.ConnectorServiceContext;
import org.dbdatasync.sdk.connector.database.AbstractDatabaseConnector;
import org.dbdatasync.sdk.connector.database.Database;
import org.dbdatasync.sdk.connector.database.DatabaseConnectorInstance;
import org.dbdatasync.sdk.constant.DatabaseConstant;
import org.dbdatasync.sdk.enums.ListenerTypeEnum;
import org.dbdatasync.sdk.enums.TableTypeEnum;
import org.dbdatasync.sdk.listener.DatabaseQuartzListener;
import org.dbdatasync.sdk.listener.Listener;
import org.dbdatasync.sdk.model.Field;
import org.dbdatasync.sdk.model.PageSql;
import org.dbdatasync.sdk.model.Table;
import org.dbdatasync.sdk.model.ValidateSyncTask;
import org.dbdatasync.sdk.plugin.ReaderContext;
import org.dbdatasync.sdk.schema.SchemaResolver;
import org.dbdatasync.sdk.storage.StorageService;
import org.dbdatasync.sdk.util.PrimaryKeyUtil;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * SQLite连接器实现
 *
 * @Author bble
 * @Version 1.0.0
 * @Date 2023-11-28 16:22
 */
public final class SQLiteConnector extends AbstractDatabaseConnector {

    private final String QUERY_VIEW = "SELECT name FROM sqlite_master WHERE type = 'view'";
    private final String QUERY_TABLE = "SELECT name FROM sqlite_master WHERE type='table'";
    private final String QUERY_DATABASE = "PRAGMA database_list";

    private final SQLiteConfigValidator configValidator = new SQLiteConfigValidator();
    private final SQLiteSchemaResolver schemaResolver = new SQLiteSchemaResolver();

    @Override
    public String getConnectorType() {
        return "SQLite";
    }

    /**
     * Wave32：让 dbdatasync.storage.type=sqlite 真正使用 SQLite 元库。
     * 未覆盖时 ConnectorService 默认返回 null，StorageSupportConfiguration 会静默
     * 回落到 H2StorageService，出现「配置切了、其实还在写 H2 文件」的假象。
     */
    @Override
    public StorageService getStorageService() {
        return new SqliteStorageService();
    }

    @Override
    public ConfigValidator getConfigValidator() {
        return configValidator;
    }

    @Override
    public List<Table> getTable(DatabaseConnectorInstance connectorInstance, ConnectorServiceContext context) {
        List<Table> tables = getTables(connectorInstance, String.format(QUERY_TABLE, context.getSchema()), TableTypeEnum.TABLE);
        tables.addAll(getTables(connectorInstance, QUERY_VIEW, TableTypeEnum.VIEW));
        return tables;
    }

    /**
     * Wave85：xerial SQLite JDBC 的 getColumns 对不存在的表抛「Table not found」异常
     *（其它驱动返回空结果集）；目标表缺失是整库迁移的正常场景（targetMissing → 自动建表）——
     * 覆写为捕获该异常并返回空列 MetaInfo，与其它驱动行为对齐。
     */
    @Override
    public java.util.List<org.dbdatasync.sdk.model.MetaInfo> getMetaInfo(
            DatabaseConnectorInstance connectorInstance, ConnectorServiceContext context) {
        try {
            return super.getMetaInfo(connectorInstance, context);
        } catch (Exception e) {
            if (String.valueOf(e.getMessage()).toLowerCase(java.util.Locale.ROOT).contains("table not found")) {
                java.util.List<org.dbdatasync.sdk.model.MetaInfo> metas = new java.util.ArrayList<>();
                if (context != null && context.getTablePatterns() != null) {
                    for (Table table : context.getTablePatterns()) {
                        org.dbdatasync.sdk.model.MetaInfo metaInfo = new org.dbdatasync.sdk.model.MetaInfo();
                        metaInfo.setTable(table.getName());
                        metaInfo.setTableType(TableTypeEnum.TABLE.getCode());
                        metaInfo.setColumn(new java.util.ArrayList<>());
                        metas.add(metaInfo);
                    }
                }
                return metas;
            }
            throw e;
        }
    }

    @Override
    public String buildJdbcUrl(DatabaseConfig config, String database) {
        // jdbc:sqlite:C:/Users/example.db
        return "jdbc:sqlite:" + database;
    }

    @Override
    public Listener getListener(String listenerType) {
        if (ListenerTypeEnum.isTiming(listenerType)) {
            return new DatabaseQuartzListener();
        }
        // Wave24：Trigger CDC（早期 P1-6 设计项）在 SQLite 上落地为真实日志型监听器
        if (ListenerTypeEnum.isLog(listenerType)) {
            return new org.dbdatasync.connector.sqlite.cdc.TriggerLogListener();
        }
        // Wave28：显式 trigger 监听类型与 log 同一实现（SQLite 无原生日志）
        if (ListenerTypeEnum.isTrigger(listenerType)) {
            return new org.dbdatasync.connector.sqlite.cdc.TriggerLogListener();
        }
        return null;
    }

    @Override
    public List<String> getDatabases(DatabaseConnectorInstance connectorInstance) {
        return connectorInstance.execute(databaseTemplate -> {
            Map<String, Object> result = databaseTemplate.queryForMap(QUERY_DATABASE);
            List<String> list = new ArrayList<>();
            if (!CollectionUtils.isEmpty(result)) {
                list.add(String.valueOf(result.get("name")));
            }
            return list;
        });
    }

    @Override
    public String buildSqlWithQuotation() {
        return "\"";
    }

    /**
     * Wave84：SQLite 文件库无需显式建库 DDL（连接 / 首次建表时数据库文件自动创建）；
     * 返回空串由调用方跳过执行（DatabaseSyncTaskRunner.executeDDL 对空 SQL 直接 return）。
     */
    @Override
    public String buildCreateDatabaseSql(String databaseName, String schemaName) {
        return StringUtil.EMPTY;
    }

    /**
     * Wave84：SQLite 单文件库无独立「库」概念，连接可查询 sqlite_master 即视为存在
     *（查询异常按不存在处理，走降级路径不阻断任务）。
     */
    @Override
    public boolean databaseExists(DatabaseConnectorInstance connectorInstance, String databaseName, String schemaName) {
        return connectorInstance.execute(databaseTemplate -> {
            try {
                Integer cnt = databaseTemplate.queryForObject(
                        "SELECT COUNT(*) FROM sqlite_master", Integer.class);
                return cnt != null && cnt >= 0;
            } catch (Exception e) {
                return false;
            }
        });
    }

    /**
     * Wave84：SQLite 目标建表（配合 getSourceTableDDL 产出的列定义串）：
     * CREATE TABLE IF NOT EXISTS "table" (sourceDDL)。
     */
    @Override
    public String getTargetTableDDL(DatabaseConnectorInstance targetInstance, String tableName, String sourceDDL) {
        return "CREATE TABLE IF NOT EXISTS " + buildWithQuotation(tableName) + " (" + sourceDDL + ")";
    }

    /**
     * Wave84：从 PRAGMA table_info 生成源表列定义 DDL（SQLite 作为整库迁移 / 结构迁移源），
     * 返回「列定义串 [, PRIMARY KEY (...)]」：PRAGMA 的 pk>0 表示主键（值为主键顺序）。
     */
    @Override
    public String getSourceTableDDL(DatabaseConnectorInstance sourceInstance, String sourceTableName) {
        if (sourceInstance == null || StringUtil.isBlank(sourceTableName)) {
            return StringUtil.EMPTY;
        }
        final String table = sourceTableName.trim();
        return sourceInstance.execute(databaseTemplate -> {
            java.util.List<java.util.Map<String, Object>> columns = databaseTemplate.queryForList(
                    "PRAGMA table_info(" + buildWithQuotation(table) + ")");
            if (columns == null || columns.isEmpty()) {
                throw new SQLiteException("SQLite 源表不存在: " + sourceTableName);
            }
            StringBuilder sb = new StringBuilder();
            java.util.List<java.util.Map<String, Object>> pkRows = new java.util.ArrayList<>();
            for (java.util.Map<String, Object> col : columns) {
                if (sb.length() > 0) {
                    sb.append(", ");
                }
                // Wave84：PRAGMA 返回原样类型（如 NUMERIC(18,2)）；SQLite 按类型亲和存储，
                // 剥离精度括号输出裸类型（NUMERIC），保证目标端 SchemaResolver 按类型名精确匹配
                String rawType = String.valueOf(col.get("type")).trim();
                String bareType = rawType.replaceAll("\\s*\\(.*\\)$", "").trim();
                if (bareType.isEmpty()) {
                    bareType = "TEXT";
                }
                sb.append(String.valueOf(col.get("name"))).append(' ').append(bareType);
                if (String.valueOf(col.get("notnull")).equals("1")) {
                    sb.append(" NOT NULL");
                }
                Object pk = col.get("pk");
                if (pk != null && !"0".equals(String.valueOf(pk))) {
                    pkRows.add(col);
                }
            }
            if (!pkRows.isEmpty()) {
                pkRows.sort((a, b) -> Long.compare(toLong(a.get("pk")), toLong(b.get("pk"))));
                java.util.List<String> pkNames = new java.util.ArrayList<>(pkRows.size());
                for (java.util.Map<String, Object> row : pkRows) {
                    pkNames.add(String.valueOf(row.get("name")));
                }
                sb.append(", PRIMARY KEY (").append(String.join(", ", pkNames)).append(')');
            }
            return sb.toString();
        });
    }

    private static long toLong(Object v) {
        try {
            return v == null ? 0L : Long.parseLong(String.valueOf(v));
        } catch (NumberFormatException e) {
            return 0L;
        }
    }

    /**
     * Wave84：覆盖结构时删除目标表（IF EXISTS 容忍表不存在，配合自动重建）。
     */
    @Override
    public String buildDropTableSql(DatabaseConnectorInstance targetInstance, String tableName) {
        return "DROP TABLE IF EXISTS " + buildWithQuotation(tableName);
    }

    @Override
    public String getPageSql(PageSql config) {
        StringBuilder sql = new StringBuilder(config.getQuerySql());
        // 使用基类方法添加ORDER BY（按主键排序，保证分页一致性）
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
        // 不支持游标查询
        if (!PrimaryKeyUtil.isSupportedCursor(config.getFields())) {
            return StringUtil.EMPTY;
        }

        StringBuilder sql = new StringBuilder(config.getQuerySql());
        // 使用基类的公共方法构建WHERE条件和ORDER BY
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
        // 使用基类的公共方法构建游标条件参数
        Object[] cursorArgs = buildCursorArgs(cursors);
        if (cursorArgs == null) {
            return new Object[]{pageSize, 0};
        }

        // SQLite使用 LIMIT ? OFFSET ?，参数顺序为 [游标参数..., pageSize, 0]
        Object[] newCursors = new Object[cursorArgs.length + 2];
        System.arraycopy(cursorArgs, 0, newCursors, 0, cursorArgs.length);
        newCursors[cursorArgs.length] = pageSize; // LIMIT
        newCursors[cursorArgs.length + 1] = 0; // OFFSET
        return newCursors;
    }

    @Override
    public String buildModifyColumnsSql(DatabaseConnectorInstance targetInstance, ValidateSyncTask task, String targetTableName, List<Field> sourceDefinitions, List<String> targetColumnNames) {
        throw new SQLiteException("sqlLite暂时不支持该功能");
    }

    @Override
    public SchemaResolver getSchemaResolver() {
        return schemaResolver;
    }

    @Override
    public String buildInsertSql(SqlBuilderConfig config) {
        // SQLite 使用 INSERT OR IGNORE 实现 INSERT IGNORE 效果
        UpsertContext context = buildUpsertContext(config);

        // 构建 INSERT OR IGNORE INTO ... VALUES (...)
        return config.getDatabase().generateUniqueCode() + "INSERT OR IGNORE INTO " + config.getSchema() + config.getDatabase().buildWithQuotation(config.getTableName()) + "("
                + StringUtil.join(context.fieldNames, StringUtil.COMMA) + ") " + "VALUES (" + StringUtil.join(context.valuePlaceholders, StringUtil.COMMA) + ")";
    }

    @Override
    public String buildUpsertSql(DatabaseConnectorInstance connectorInstance, SqlBuilderConfig config) {
        // SQLite 3.24.0+ 支持 ON CONFLICT DO UPDATE 语法
        UpsertContext context = buildUpsertContext(config);
        StringBuilder sql = new StringBuilder(config.getDatabase().generateUniqueCode());

        // 构建 INSERT INTO ... VALUES (...)
        buildInsertIntoClause(sql, config, context);

        // 构建 ON CONFLICT (...) DO UPDATE SET
        buildOnConflictClause(sql, context);
        sql.append(" DO UPDATE SET ");
        sql.append(StringUtil.join(context.updateSets, StringUtil.COMMA));

        return sql.toString();
    }

    /**
     * 构建 INSERT INTO ... VALUES (...) 子句
     */
    private void buildInsertIntoClause(StringBuilder sql, SqlBuilderConfig config, UpsertContext context) {
        sql.append("INSERT INTO ").append(config.getSchema());
        sql.append(config.getDatabase().buildWithQuotation(config.getTableName()));
        sql.append("(").append(StringUtil.join(context.fieldNames, StringUtil.COMMA)).append(") ");
        sql.append("VALUES (").append(StringUtil.join(context.valuePlaceholders, StringUtil.COMMA)).append(")");
    }

    /**
     * 构建 ON CONFLICT (...) 子句
     */
    private void buildOnConflictClause(StringBuilder sql, UpsertContext context) {
        sql.append(" ON CONFLICT (");
        sql.append(StringUtil.join(context.pkFieldNames, StringUtil.COMMA));
        sql.append(")");
    }

    /**
     * 构建 UPSERT 上下文（字段、主键等信息）
     */
    private UpsertContext buildUpsertContext(SqlBuilderConfig config) {
        Database database = config.getDatabase();
        UpsertContext context = new UpsertContext();

        config.getFields().forEach(f -> {
            String fieldName = database.buildWithQuotation(f.getName());
            context.fieldNames.add(fieldName);

            // 构建 VALUES 占位符
            List<String> fieldVs = new ArrayList<>();
            if (database.buildCustomValue(fieldVs, f)) {
                // 自定义值表达式（如特殊类型）
                context.valuePlaceholders.add(fieldVs.get(0));
            } else {
                context.valuePlaceholders.add("?");
            }

            if (f.isPk()) {
                context.pkFieldNames.add(fieldName);
            } else {
                // UPDATE SET fieldName = excluded.fieldName
                context.updateSets.add(String.format("%s = excluded.%s", fieldName, fieldName));
            }
        });

        return context;
    }

    /**
     * UPSERT 语句构建上下文
     */
    private static class UpsertContext {

        List<String> fieldNames = new ArrayList<>();
        List<String> valuePlaceholders = new ArrayList<>();
        List<String> pkFieldNames = new ArrayList<>();
        List<String> updateSets = new ArrayList<>();
    }

    private List<Table> getTables(DatabaseConnectorInstance connectorInstance, String sql, TableTypeEnum type) {
        List<String> tableNames = connectorInstance.execute(databaseTemplate -> databaseTemplate.queryForList(sql, String.class));
        if (!CollectionUtils.isEmpty(tableNames)) {
            return tableNames.stream().map(name -> {
                Table table = new Table();
                table.setName(name);
                table.setType(type.getCode());
                return table;
            }).collect(Collectors.toList());
        }
        return new ArrayList<>();
    }

}