/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.biz.warehouse;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Wave212：SCD2 物化选项整合（方向 F——SQL 建模物化策略与拉链引擎桥接·计划层纯函数）。
 *
 * <p>dbt 风格建模的物化策略（SqlModelCompiler.materializationOf——FULL/INCREMENTAL）扩展第三种：
 * <b>SCD2</b>——模型 SQL 先物化为源中间表（CTAS），再走拉链引擎
 * {@link org.dbdatasync.biz.scd.Scd2Support Scd2Support}（build/sync 封开链）。</p>
 *
 * <p>本类只做「计划生成」（纯函数——生成可审阅的执行步骤，执行层由后续交付消费）：</p>
 * <ul>
 *   <li>parseScd2Options——SCD2 物化选项解析（keyColumns/tableName 规范校验）</li>
 *   <li>buildScd2MaterializePlan——三步计划：CTAS 中间表 → scd2 build（keyColumns 透传）→ 中间表清理</li>
 *   <li>buildStagingSql——CTAS 中间表 SQL（Oracle 无引号/MySQL 反引号/其他双引号——与质量统计 SQL 同语义）</li>
 * </ul>
 *
 * @author DBDataSync
 * @version 2.1.7
 * @date 2027-01-01
 */
public final class Scd2MaterializeRegistry {

    private Scd2MaterializeRegistry() {
    }

    /** SCD2 物化标记（模型 SQL 末尾注释或 params.materialization=SCD2） */
    public static final String MATERIALIZATION_SCD2 = "SCD2";

    /** 中间表后缀约定（CTAS 产物，物化完成后清理） */
    public static final String STAGING_SUFFIX = "__stg";

    /**
     * SCD2 物化选项解析（静态纯函数，可单测）。
     *
     * @param materialization 物化策略（SCD2 不区分大小写）
     * @param keyColumns      业务主键列（逗号分隔——SCD2 必填）
     * @param stagingTable    中间表名（空则 null——计划生成时报错）
     * @return 错误信息（空串=合法）
     */
    public static String parseScd2Options(String materialization, String keyColumns, String stagingTable) {
        if (materialization == null || !MATERIALIZATION_SCD2.equalsIgnoreCase(materialization.trim())) {
            return "物化策略非 SCD2（当前仅支持 " + MATERIALIZATION_SCD2 + " 计划生成）";
        }
        if (keyColumns == null || keyColumns.trim().isEmpty()) {
            return "SCD2 物化需要业务主键列（keyColumns——逗号分隔）";
        }
        for (String k : keyColumns.split(",")) {
            if (k != null && !k.trim().isEmpty() && !isValidIdentifier(k.trim())) {
                return "业务主键列名非法: " + k.trim();
            }
        }
        if (stagingTable != null && !stagingTable.trim().isEmpty() && !isValidIdentifier(stagingTable.trim())) {
            return "中间表名非法: " + stagingTable.trim();
        }
        return "";
    }

    /**
     * 中间表 CTAS SQL 构建（静态纯函数，可单测）——模型 SQL 物化为源中间表。
     * Oracle 无引号（大写折叠）/ MySQL 反引号 / 其他双引号。
     */
    public static String buildStagingSql(String connectorType, String stagingTable, String modelSql) {
        String type = connectorType == null ? "" : connectorType.toUpperCase(Locale.ROOT);
        String q;
        if (type.contains("MYSQL")) {
            q = "`";
        } else if (type.contains("ORACLE")) {
            q = "";
        } else {
            q = "\"";
        }
        return "CREATE TABLE " + q + stagingTable + q + " AS " + modelSql;
    }

    /**
     * SCD2 物化三步计划构建（静态纯函数，可单测）。
     *
     * <p>步骤：① CTAS 中间表（模型 SQL → staging）；② scd2 build（staging → 目标拉链表——
     * keyColumns 透传 UNIQUE 建模型/封开链主键）；③ 中间表清理（DROP）。</p>
     *
     * @param sourceConnectorId 源连接器（CTAS 与 build 同库时与目标一致）
     * @param targetConnectorId 目标连接器
     * @param stagingDatabase   中间表所在库
     * @param stagingSchema    中间表所在 schema（Oracle 忽略）
     * @param stagingTable     中间表名
     * @param targetTable      目标拉链表（一般 dwd_ 前缀）
     * @param keyColumns      业务主键列（逗号分隔）
     * @param modelSql        模型 SQL（SELECT ...）
     * @param connectorType   连接器类型（标识符语义）
     * @return 计划 {valid, error, steps:[{step, action, sql, params}]}
     */
    public static Map<String, Object> buildScd2MaterializePlan(String sourceConnectorId, String targetConnectorId,
                                                              String stagingDatabase, String stagingSchema,
                                                              String stagingTable, String targetTable,
                                                              String keyColumns, String modelSql, String connectorType) {
        Map<String, Object> plan = new LinkedHashMap<>();
        String error = parseScd2Options(MATERIALIZATION_SCD2, keyColumns, stagingTable);
        if (targetTable == null || targetTable.trim().isEmpty()) {
            error = "目标拉链表名不能为空";
        }
        if (!error.isEmpty()) {
            plan.put("valid", false);
            plan.put("error", error);
            plan.put("steps", new ArrayList<Map<String, Object>>());
            return plan;
        }
        List<String> keys = new ArrayList<>();
        for (String k : keyColumns.split(",")) {
            if (k != null && !k.trim().isEmpty()) {
                keys.add(k.trim());
            }
        }
        List<Map<String, Object>> steps = new ArrayList<>();
        // ① CTAS 中间表
        Map<String, Object> step1 = new LinkedHashMap<>();
        step1.put("step", 1);
        step1.put("action", "CTAS_STAGING");
        step1.put("description", "模型 SQL 物化为源中间表");
        step1.put("sql", buildStagingSql(connectorType, stagingTable, modelSql));
        Map<String, Object> step1Params = new LinkedHashMap<>();
        step1Params.put("connectorId", sourceConnectorId);
        step1Params.put("database", stagingDatabase == null ? "" : stagingDatabase);
        step1Params.put("schema", stagingSchema == null ? "" : stagingSchema);
        step1.put("params", step1Params);
        steps.add(step1);
        // ② scd2 build（keyColumns 透传）
        Map<String, Object> step2 = new LinkedHashMap<>();
        step2.put("step", 2);
        step2.put("action", "SCD2_BUILD");
        step2.put("description", "拉链引擎全量构建（keyColumns 透传——分析端 UNIQUE 建模型/关系端封开链主键）");
        Map<String, Object> step2Params = new LinkedHashMap<>();
        step2Params.put("sourceConnectorId", sourceConnectorId);
        step2Params.put("targetConnectorId", targetConnectorId);
        step2Params.put("sourceDatabase", stagingDatabase == null ? "" : stagingDatabase);
        step2Params.put("sourceSchema", stagingSchema == null ? "" : stagingSchema);
        step2Params.put("sourceTable", stagingTable);
        step2Params.put("targetTable", targetTable);
        step2Params.put("keyColumns", keyColumns);
        step2Params.put("endpoint", "/scd2/build");
        step2.put("params", step2Params);
        steps.add(step2);
        // ③ 中间表清理
        Map<String, Object> step3 = new LinkedHashMap<>();
        step3.put("step", 3);
        step3.put("action", "DROP_STAGING");
        step3.put("description", "物化完成清理中间表");
        String type = connectorType == null ? "" : connectorType.toUpperCase(Locale.ROOT);
        String q = type.contains("MYSQL") ? "`" : (type.contains("ORACLE") ? "" : "\"");
        step3.put("sql", "DROP TABLE " + q + stagingTable + q);
        steps.add(step3);
        plan.put("valid", true);
        plan.put("error", "");
        plan.put("materialization", MATERIALIZATION_SCD2);
        plan.put("stagingTable", stagingTable);
        plan.put("targetTable", targetTable);
        plan.put("keyColumns", keys);
        plan.put("steps", steps);
        return plan;
    }

    /** 标识符合法性（字母/数字/下划线开头，不含空白与引号） */
    static boolean isValidIdentifier(String name) {
        if (name == null || name.isEmpty()) {
            return false;
        }
        if (!Character.isLetter(name.charAt(0)) && name.charAt(0) != '_') {
            return false;
        }
        for (char ch : name.toCharArray()) {
            if (!Character.isLetterOrDigit(ch) && ch != '_') {
                return false;
            }
        }
        return true;
    }
}
