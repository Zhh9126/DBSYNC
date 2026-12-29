/**
 * DBDataSync Copyright 2020-2023 All Rights Reserved.
 */
package org.dbdatasync.connector.postgresql;

import org.dbdatasync.common.util.CollectionUtils;
import org.dbdatasync.common.util.StringUtil;
import org.dbdatasync.connector.postgresql.cdc.PostgreSQLListener;
import org.dbdatasync.connector.postgresql.cdc.trigger.PostgreSQLTriggerLogListener;
import org.dbdatasync.connector.postgresql.schema.PostgreSQLSchemaResolver;
import org.dbdatasync.connector.postgresql.validator.PostgreSQLConfigValidator;
import org.dbdatasync.sdk.config.DatabaseConfig;
import org.dbdatasync.sdk.config.SqlBuilderConfig;
import org.dbdatasync.sdk.connector.ConfigValidator;
import org.dbdatasync.sdk.connector.ConnectorInstance;
import org.dbdatasync.sdk.connector.ConnectorServiceContext;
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
import org.dbdatasync.sdk.util.PrimaryKeyUtil;

import java.sql.Connection;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Properties;

/**
 * PostgreSQL连接器实现
 *
 * @author AE86
 * @version 1.0.0
 * @date 2022-05-22 22:56
 */
public class PostgreSQLConnector extends AbstractDatabaseConnector {

    private final String QUERY_DATABASE = "SELECT datname FROM pg_database WHERE datistemplate = FALSE order by datname";
    private final String QUERY_SCHEMA = "SELECT schema_name FROM information_schema.schemata WHERE schema_name NOT LIKE 'pg_%' AND schema_name NOT IN ('information_schema') ORDER BY schema_name";

    private final PostgreSQLConfigValidator configValidator = new PostgreSQLConfigValidator();
    private final PostgreSQLSchemaResolver schemaResolver = new PostgreSQLSchemaResolver();

    @Override
    public String getConnectorType() {
        return "PostgreSQL";
    }

    @Override
    public ConfigValidator getConfigValidator() {
        return configValidator;
    }

    @Override
    public Listener getListener(String listenerType) {
        if (ListenerTypeEnum.isTiming(listenerType)) {
            return new DatabaseQuartzListener();
        }

        if (ListenerTypeEnum.isLog(listenerType)) {
            return new PostgreSQLListener();
        }

        // Wave28: Trigger CDC fallback capture (no native logical replication/binlog required)
        if (ListenerTypeEnum.isTrigger(listenerType)) {
            return new PostgreSQLTriggerLogListener();
        }
        return null;
    }

    @Override
    public ConnectorInstance connect(DatabaseConfig config, ConnectorServiceContext context) {
        String catalog = context.getCatalog();
        if (StringUtil.isNotBlank(catalog)) {
            DatabaseConfig effectiveConfig = copyDatabaseConfig(config);
            effectiveConfig.setUrl(buildJdbcUrl(config, catalog));
            effectiveConfig.setDatabase(catalog);
            return new DatabaseConnectorInstance(effectiveConfig, catalog, context.getSchema());
        }
        return super.connect(config, context);
    }

    @Override
    public List<String> getDatabases(DatabaseConnectorInstance connectorInstance) {
        return connectorInstance.execute(databaseTemplate -> databaseTemplate.queryForList(QUERY_DATABASE, String.class));
    }

    @Override
    public List<String> getSchemas(DatabaseConnectorInstance connectorInstance, String catalog) {
        if (StringUtil.isBlank(catalog)) {
            return connectorInstance.execute(databaseTemplate -> databaseTemplate.queryForList(QUERY_SCHEMA, String.class));
        }
        DatabaseConfig effectiveConfig = copyDatabaseConfig(connectorInstance.getConfig());
        effectiveConfig.setUrl(buildJdbcUrl(connectorInstance.getConfig(), catalog));
        effectiveConfig.setDatabase(catalog);
        DatabaseConnectorInstance catalogInstance = new DatabaseConnectorInstance(effectiveConfig, catalog, null);
        try {
            return catalogInstance.execute(databaseTemplate -> databaseTemplate.queryForList(QUERY_SCHEMA, String.class));
        } finally {
            catalogInstance.close();
        }
    }

    @Override
    public String buildSqlWithQuotation() {
        return "\"";
    }

    @Override
    public String buildCreateDatabaseSql(String databaseName, String schemaName) {
        if (StringUtil.isBlank(databaseName)) {
            return StringUtil.EMPTY;
        }
        return "CREATE DATABASE " + buildWithQuotation(databaseName);
    }

    @Override
    public boolean databaseExists(DatabaseConnectorInstance connectorInstance, String databaseName, String schemaName) {
        if (StringUtil.isBlank(databaseName)) {
            return false;
        }
        Integer count = connectorInstance.execute(databaseTemplate ->
                databaseTemplate.queryForObject("SELECT COUNT(1) FROM pg_database WHERE datname = ?", Integer.class, databaseName));
        return count != null && count > 0;
    }

    @Override
    public String getTargetTableDDL(DatabaseConnectorInstance targetInstance, String tableName, String sourceDDL) {
        String schema = targetInstance != null ? targetInstance.getSchema() : null;
        String qualifiedTable = qualifyTableName(schema, tableName);
        return "CREATE TABLE IF NOT EXISTS " + qualifiedTable + " (" + sourceDDL + ")";
    }

    /**
     * Wave103：从 information_schema 生成源表列定义 DDL（PG 系作为整库迁移/结构迁移源），
     * 返回「列定义串 [, PRIMARY KEY (...)]」（配合 {@link #getTargetTableDDL} 拼
     * CREATE TABLE IF NOT EXISTS）。类型名归一为跨库通用名（VARCHAR/DECIMAL/TIMESTAMP 等，
     * 与 Wave85 H2 的 normalizeH2TypeName 同策略），DEFAULT 仅保留简单字面量
     * （数字/字符串/布尔，序列 nextval 等表达式跳过——目标库不识别）。
     * 子类 OpenGauss/GaussDB/Kingbase 继承即得，补齐结构迁移（自动建表）短板。
     */
    @Override
    public String getSourceTableDDL(DatabaseConnectorInstance sourceInstance, String sourceTableName) {
        if (sourceInstance == null || StringUtil.isBlank(sourceTableName)) {
            return StringUtil.EMPTY;
        }
        final String table = sourceTableName.trim();
        return sourceInstance.execute(databaseTemplate -> {
            // 列定义：按 ordinal_position 顺序（表不在当前 schema 时返回空，由上层报「无法读取」）
            List<java.util.Map<String, Object>> columns = databaseTemplate.queryForList(
                    "SELECT column_name, data_type, is_nullable, character_maximum_length, numeric_precision, numeric_scale, column_default "
                            + "FROM information_schema.columns WHERE table_name = ? AND table_schema = current_schema() ORDER BY ordinal_position",
                    table);
            if (CollectionUtils.isEmpty(columns)) {
                return StringUtil.EMPTY;
            }
            StringBuilder sb = new StringBuilder(buildPgColumnDefinitions(columns));
            // 主键（table_constraints + key_column_usage，失败按无主键建表不影响数据迁移）
            try {
                List<String> pkColumns = new ArrayList<>();
                List<java.util.Map<String, Object>> pks = databaseTemplate.queryForList(
                        "SELECT kcu.column_name FROM information_schema.table_constraints tc "
                                + "JOIN information_schema.key_column_usage kcu "
                                + "ON tc.constraint_name = kcu.constraint_name AND tc.table_schema = kcu.table_schema "
                                + "WHERE tc.constraint_type = 'PRIMARY KEY' AND tc.table_name = ? "
                                + "AND tc.table_schema = current_schema() ORDER BY kcu.ordinal_position",
                        table);
                for (java.util.Map<String, Object> pk : pks) {
                    String pkCol = String.valueOf(pk.get("column_name"));
                    if (StringUtil.isNotBlank(pkCol)) {
                        pkColumns.add(pkCol);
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
     * Wave103：列定义串组装（纯函数便于单测）——类型归一 + 长度/精度 + 简单字面量
     * DEFAULT + NOT NULL（is_nullable=NO）。
     */
    static String buildPgColumnDefinitions(List<java.util.Map<String, Object>> columns) {
        StringBuilder sb = new StringBuilder();
        for (java.util.Map<String, Object> col : columns) {
            if (sb.length() > 0) {
                sb.append(", ");
            }
            String name = String.valueOf(col.get("column_name"));
            String type = normalizePgTypeName(String.valueOf(col.get("data_type")));
            sb.append(name).append(' ').append(type);
            long charLen = asLong(col.get("character_maximum_length"));
            long numPrec = asLong(col.get("numeric_precision"));
            long numScale = asLong(col.get("numeric_scale"));
            if (charLen > 0 && ("VARCHAR".equals(type) || "CHAR".equals(type))) {
                sb.append('(').append(charLen).append(')');
            } else if ("DECIMAL".equals(type) && numPrec > 0) {
                sb.append('(').append(numPrec).append(numScale > 0 ? "," + numScale : "").append(')');
            }
            Object defObj = col.get("column_default");
            String def = defObj == null ? null : String.valueOf(defObj).trim();
            String defLiteral = extractPgStringDefault(def);
            if (defLiteral != null) {
                // 'x' / 'x'::type —— PG 字符串字面量（去掉 ::cast 后缀保真默认值）
                sb.append(" DEFAULT ").append(defLiteral);
            } else if (isSimplePgDefault(def)) {
                sb.append(" DEFAULT ").append(def);
            }
            if ("NO".equalsIgnoreCase(String.valueOf(col.get("is_nullable")))) {
                sb.append(" NOT NULL");
            }
        }
        return sb.toString();
    }

    /**
     * Wave103：PG data_type 名归一为跨库通用名（information_schema 返回 SQL 标准名，
     * MySQL/SQLite 等目标方言不认识——与 Wave85 H2 归一同策略）。
     */
    static String normalizePgTypeName(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return "VARCHAR";
        }
        String t = raw.trim().toUpperCase(Locale.ROOT);
        if ("CHARACTER VARYING".equals(t) || "CHAR VARYING".equals(t)) {
            return "VARCHAR";
        }
        if ("CHARACTER".equals(t)) {
            return "CHAR";
        }
        if ("DOUBLE PRECISION".equals(t)) {
            return "DOUBLE";
        }
        if ("TIMESTAMP WITHOUT TIME ZONE".equals(t) || "TIMESTAMP WITH TIME ZONE".equals(t)) {
            return "TIMESTAMP";
        }
        if ("TIME WITHOUT TIME ZONE".equals(t) || "TIME WITH TIME ZONE".equals(t)) {
            return "TIME";
        }
        if ("NUMERIC".equals(t)) {
            return "DECIMAL";
        }
        if ("INTEGER".equals(t) || "INT".equals(t)) {
            return "INT";
        }
        return t;
    }

    /**
     * Wave103：DEFAULT 仅保留简单字面量（数字/带引号字符串/true/false），
     * 序列 nextval(...)::regclass、函数表达式等跳过（目标库不识别会建表失败）。
     */
    static boolean isSimplePgDefault(String def) {
        if (def == null || def.isEmpty() || "null".equalsIgnoreCase(def)) {
            return false;
        }
        if (extractPgStringDefault(def) != null) {
            return true;
        }
        return def.matches("-?\\d+(\\.\\d+)?") || "true".equalsIgnoreCase(def) || "false".equalsIgnoreCase(def);
    }

    /**
     * Wave103：提取 PG 字符串字面量默认值——'xxx' 或 'xxx'::type 形式
     * （information_schema 对带类型转换的默认值返回 'x'::character varying 等），
     * 返回 'xxx'（含引号）；非该形式返回 null。含转义引号或函数调用的复杂串不提取。
     */
    static String extractPgStringDefault(String def) {
        if (def == null || !def.startsWith("'")) {
            return null;
        }
        int end = def.indexOf('\'', 1);
        if (end <= 1) {
            // 空串 '' 或起始即闭合的异常形式（含转义引号场景按复杂串放弃）
            return end == 1 ? "''" : null;
        }
        String rest = def.substring(end + 1).trim();
        if (rest.isEmpty() || rest.startsWith("::")) {
            return def.substring(0, end + 1);
        }
        return null;
    }

    /** 数值列值安全转 long（null/非数值返回 0） */
    private static long asLong(Object value) {
        if (value instanceof Number) {
            return ((Number) value).longValue();
        }
        try {
            return value == null ? 0L : Long.parseLong(String.valueOf(value).trim());
        } catch (NumberFormatException e) {
            return 0L;
        }
    }

    @Override
    public String buildDropTableSql(DatabaseConnectorInstance targetInstance, String tableName) {
        String schema = targetInstance != null ? targetInstance.getSchema() : null;
        return "DROP TABLE IF EXISTS " + qualifyTableName(schema, tableName) + " CASCADE";
    }

    String qualifyTableName(String schema, String tableName) {
        String table = buildWithQuotation(tableName);
        if (StringUtil.isBlank(schema)) {
            return table;
        }
        return buildWithQuotation(schema) + "." + table;
    }

    private DatabaseConfig copyDatabaseConfig(DatabaseConfig source) {
        DatabaseConfig target = new DatabaseConfig();
        target.setConnectorType(source.getConnectorType());
        target.setDriverClassName(source.getDriverClassName());
        target.setHost(source.getHost());
        target.setPort(source.getPort());
        target.setUsername(source.getUsername());
        target.setPassword(source.getPassword());
        target.setMaxActive(source.getMaxActive());
        target.setKeepAlive(source.getKeepAlive());
        target.setDatabase(source.getDatabase());
        target.setServiceName(source.getServiceName());
        target.setUrl(source.getUrl());
        if (source.getProperties() != null) {
            Properties properties = new Properties();
            properties.putAll(source.getProperties());
            target.setProperties(properties);
        }
        if (source.getExtInfo() != null) {
            Properties extInfo = new Properties();
            extInfo.putAll(source.getExtInfo());
            target.setExtInfo(extInfo);
        }
        return target;
    }

    @Override
    public String getPageSql(PageSql config) {
        StringBuilder sql = new StringBuilder(config.getQuerySql());
        // 使用基类方法添加ORDER BY（按主键排序，保证分页一致性）
        appendOrderByPrimaryKeys(sql, config);
        sql.append(DatabaseConstant.POSTGRESQL_PAGE_SQL);
        return sql.toString();
    }

    @Override
    public Object[] getPageArgs(ReaderContext context) {
        int pageSize = context.getPageSize();
        int pageIndex = context.getPageIndex();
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
        sql.append(DatabaseConstant.POSTGRESQL_PAGE_SQL);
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

        // PostgreSQL使用 LIMIT ? OFFSET ?，参数顺序为 [游标参数..., pageSize, 0]
        Object[] newCursors = new Object[cursorArgs.length + 2];
        System.arraycopy(cursorArgs, 0, newCursors, 0, cursorArgs.length);
        newCursors[cursorArgs.length] = pageSize; // LIMIT
        newCursors[cursorArgs.length + 1] = 0; // OFFSET
        return newCursors;
    }

    @Override
    public String buildModifyColumnsSql(DatabaseConnectorInstance targetInstance, ValidateSyncTask task,
                                        String targetTableName, List<Field> sourceDefinitions,
                                        List<String> targetColumnNames) {
        if (CollectionUtils.isEmpty(sourceDefinitions) || CollectionUtils.isEmpty(targetColumnNames)) {
            return StringUtil.EMPTY;
        }
        int loopSize = Math.min(sourceDefinitions.size(), targetColumnNames.size());
        String qualifiedTable = qualifyTable(task, targetTableName);
        List<String> clauses = new ArrayList<>(loopSize);
        for (int i = 0; i < loopSize; i++) {
            Field sourceField = sourceDefinitions.get(i);
            String targetColumn = targetColumnNames.get(i);
            if (sourceField == null || StringUtil.isBlank(targetColumn)) {
                continue;
            }
            String col = buildWithQuotation(targetColumn);
            String type = formatPhysicalType(sourceField);
            String usingExpr = buildUsingExpr(col, type);
            clauses.add(String.format(Locale.ROOT, "ALTER COLUMN %s TYPE %s USING %s", col, type, usingExpr));
        }
        if (clauses.isEmpty()) {
            return StringUtil.EMPTY;
        }
        return String.format(Locale.ROOT, "ALTER TABLE %s %s", qualifiedTable, StringUtil.join(clauses, ", "));
    }

    private String qualifyTable(ValidateSyncTask task, String tableName) {
        String schema = StringUtil.isNotBlank(task.getTargetSchema()) ? task.getTargetSchema() : "public";
        return buildWithQuotation(schema) + "." + buildWithQuotation(tableName);
    }

    @Override
    public SchemaResolver getSchemaResolver() {
        return schemaResolver;
    }

    @Override
    protected String getSchema(String schema, Connection connection) {
        return StringUtil.isNotBlank(schema) ? schema : "public";
    }

    @Override
    public String buildJdbcUrl(DatabaseConfig config, String database) {
        // jdbc:postgresql://127.0.0.1:5432/postgres
        StringBuilder url = new StringBuilder();
        url.append("jdbc:postgresql://").append(config.getHost()).append(":").append(config.getPort()).append("/");
        if (StringUtil.isNotBlank(database)) {
            url.append(database);
        }
        return url.toString();
    }

    @Override
    public String buildInsertSql(SqlBuilderConfig config) {
        // PostgreSQL 使用 ON CONFLICT DO NOTHING 实现 INSERT IGNORE 效果
        UpsertContext context = buildUpsertContext(config);
        StringBuilder sql = new StringBuilder(config.getDatabase().generateUniqueCode());

        // 构建 INSERT INTO ... VALUES (...)
        buildInsertIntoClause(sql, config, context);

        // 构建 ON CONFLICT (...) DO NOTHING
        buildOnConflictClause(sql, context);
        sql.append(" DO NOTHING");

        return sql.toString();
    }

    @Override
    public String buildUpsertSql(DatabaseConnectorInstance connectorInstance, SqlBuilderConfig config) {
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
        sql.append("OVERRIDING SYSTEM VALUE VALUES (").append(StringUtil.join(context.valuePlaceholders, StringUtil.COMMA)).append(")");
    }

    /**
     * 构建 ON CONFLICT (...) 子句
     */
    private void buildOnConflictClause(StringBuilder sql, UpsertContext context) {
        sql.append(" ON CONFLICT (");
        sql.append(StringUtil.join(context.pkFieldNames, StringUtil.COMMA));
        sql.append(")");
    }

    private String buildUsingExpr(String col, String type) {
        String normalizedType = StringUtil.trim(type).toUpperCase(Locale.ROOT);
        if (isIntegerType(normalizedType)) {
            // 非整数字符串置为NULL，避免 timestamp/text -> int 直接报错中断整批DDL
            return String.format(Locale.ROOT,
                    "CASE WHEN %1$s IS NULL THEN NULL WHEN (%1$s)::text ~ '^-?[0-9]+$' THEN (%1$s)::text::%2$s ELSE NULL END",
                    col, type);
        }
        if (isDecimalType(normalizedType)) {
            // 小数目标类型同样做安全转换，无法解析时置为NULL
            return String.format(Locale.ROOT,
                    "CASE WHEN %1$s IS NULL THEN NULL WHEN (%1$s)::text ~ '^-?[0-9]+(\\.[0-9]+)?$' THEN (%1$s)::text::%2$s ELSE NULL END",
                    col, type);
        }
        return String.format(Locale.ROOT, "%s::text::%s", col, type);
    }

    private boolean isIntegerType(String type) {
        return "INT2".equals(type) || "INT4".equals(type) || "INT8".equals(type)
                || "SMALLINT".equals(type) || "INTEGER".equals(type) || "BIGINT".equals(type);
    }

    private boolean isDecimalType(String type) {
        return "REAL".equals(type) || "DOUBLE PRECISION".equals(type)
                || type.startsWith("NUMERIC") || type.startsWith("DECIMAL");
    }

    @Override
    public String formatPhysicalType(Field sourceDefinition) {
        if (sourceDefinition == null || StringUtil.isBlank(sourceDefinition.getTypeName())) {
            return super.formatPhysicalType(sourceDefinition);
        }
        String t = sourceDefinition.getTypeName().trim().toUpperCase(Locale.ROOT);
        String serialMapped = mapPostgreSqlSerialToInteger(t);
        if (serialMapped != null) {
            return serialMapped;
        }
        String floatMapped = mapPostgreSqlFloatAliases(t);
        if (floatMapped != null) {
            return floatMapped;
        }
        // 跨方言二进制类型统一落为 BYTEA：Oracle RAW/BLOB、MySQL BLOB/LONGBLOB 等。
        // 到达此处时 RAW 已被基类归一为 VARBINARY，BLOB 系列保持原名；PG/Kingbase 无 BLOB/BINARY 类型。
        if (t.contains("BLOB") || t.contains("BINARY") || t.contains("RAW")) {
            return "BYTEA";
        }
        return super.formatPhysicalType(sourceDefinition);
    }

    /**
     * ALTER TYPE 不能使用 SERIAL 伪类型，映射为底层整数类型。
     */
    private static String mapPostgreSqlSerialToInteger(String t) {
        if ("SERIAL".equals(t)) {
            return "INT4";
        }
        if ("BIGSERIAL".equals(t)) {
            return "INT8";
        }
        if ("SMALLSERIAL".equals(t)) {
            return "INT2";
        }
        if ("BYTEA".equals(t)) {
            return "BYTEA";
        }
        String rawTypeName = PostgreSQLSchemaResolver.normalizeTypeName(t);
        if (PostgreSQLSchemaResolver.isArrayType(rawTypeName)) {
            return t;
        }
        return null;
    }

    /**
     * FLOAT4/8 等与基类带精度拼接冲突时，改为 DDL 中的规范名称。
     */
    private static String mapPostgreSqlFloatAliases(String t) {
        if ("FLOAT4".equals(t) || "REAL".equals(t)) {
            return "REAL";
        }
        if ("FLOAT8".equals(t) || "DOUBLE PRECISION".equals(t)) {
            return "DOUBLE PRECISION";
        }
        return null;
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
                // 自定义值表达式（如 geometry 类型）
                context.valuePlaceholders.add(fieldVs.get(0));
            } else {
                context.valuePlaceholders.add("?");
            }

            if (f.isPk()) {
                context.pkFieldNames.add(fieldName);
            } else {
                // UPDATE SET fieldName = EXCLUDED.fieldName
                context.updateSets.add(String.format("%s = EXCLUDED.%s", fieldName, fieldName));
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

}
