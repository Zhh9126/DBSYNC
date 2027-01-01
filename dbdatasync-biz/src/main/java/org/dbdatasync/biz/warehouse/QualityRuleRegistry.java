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
 * Wave206：数仓数据质量规则引擎（方向 D——纯函数评估层）。
 *
 * <p>四类内置规则模板（对标主流数仓质量工具）：</p>
 * <ul>
 *   <li>NULL_RATE——列空值率阈值（nullCount/total ≤ threshold）</li>
 *   <li>UNIQUE_PK——主键唯一性（distinct == count）</li>
 *   <li>ENUM_VALID——枚举合法值比例（非法值占比 ≤ invalidThreshold）</li>
 *   <li>ROW_BASELINE——行数基线波动（|current-baseline|/baseline ≤ driftPct）</li>
 * </ul>
 *
 * <p>评估为静态纯函数（可单测）；统计 SQL 由执行层生成（执行服务薄封装后续交付）。</p>
 *
 * @author DBDataSync
 * @version 2.1.7
 * @date 2027-01-01
 */
public final class QualityRuleRegistry {

    private QualityRuleRegistry() {
    }

    /** 规则类型码 */
    public static final String RULE_NULL_RATE = "NULL_RATE";
    public static final String RULE_UNIQUE_PK = "UNIQUE_PK";
    public static final String RULE_ENUM_VALID = "ENUM_VALID";
    public static final String RULE_ROW_BASELINE = "ROW_BASELINE";

    /** 规则模板清单（码/名/默认阈值/说明） */
    public static final List<Map<String, Object>> TEMPLATES = buildTemplates();

    private static List<Map<String, Object>> buildTemplates() {
        List<Map<String, Object>> list = new ArrayList<>();
        list.add(template(RULE_NULL_RATE, "空值率", 5.0, "列空值占比 %（nullCount/total×100 ≤ 阈值）——脏数据识别"));
        list.add(template(RULE_UNIQUE_PK, "主键唯一", 0, "主键 distinct=count（重复即失败）——数据一致性"));
        list.add(template(RULE_ENUM_VALID, "枚举合法", 1.0, "非法枚举值占比 % ≤ 阈值——域约束校验"));
        list.add(template(RULE_ROW_BASELINE, "行数波动", 20.0, "行数相对基线偏移 % ≤ 阈值——数据量异常检测"));
        return list;
    }

    private static Map<String, Object> template(String code, String name, double defaultThreshold, String description) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("code", code);
        m.put("name", name);
        m.put("defaultThreshold", defaultThreshold);
        m.put("description", description);
        return m;
    }

    /**
     * 空值率评估（静态纯函数）：nullCount/total 百分比 ≤ threshold 即通过。
     *
     * @return 结果 {pass, nullRatePct, total, nullCount, threshold}
     */
    public static Map<String, Object> evaluateNullRate(long nullCount, long total, double threshold) {
        double rate = total > 0 ? 100.0 * nullCount / total : 0.0;
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("pass", rate <= threshold);
        out.put("nullRatePct", round2(rate));
        out.put("total", total);
        out.put("nullCount", nullCount);
        out.put("threshold", threshold);
        return out;
    }

    /**
     * 主键唯一性评估（静态纯函数）：distinct == count。
     *
     * @return 结果 {pass, count, distinct, duplicateCount}
     */
    public static Map<String, Object> evaluateUniquePk(long count, long distinct) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("pass", count == distinct);
        out.put("count", count);
        out.put("distinct", distinct);
        out.put("duplicateCount", count - distinct);
        return out;
    }

    /**
     * 枚举合法评估（静态纯函数）：非法值占比 % ≤ invalidThreshold。
     *
     * @return 结果 {pass, invalidRatePct, total, invalidCount, threshold}
     */
    public static Map<String, Object> evaluateEnumValid(long invalidCount, long total, double invalidThreshold) {
        double rate = total > 0 ? 100.0 * invalidCount / total : 0.0;
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("pass", rate <= invalidThreshold);
        out.put("invalidRatePct", round2(rate));
        out.put("total", total);
        out.put("invalidCount", invalidCount);
        out.put("threshold", invalidThreshold);
        return out;
    }

    /**
     * 行数基线波动评估（静态纯函数）：|current-baseline|/baseline % ≤ driftPct。
     * baseline=0 时：current=0 通过（空对空）；否则失败（无法比基线）。
     *
     * @return 结果 {pass, driftPct, current, baseline, threshold}
     */
    public static Map<String, Object> evaluateRowBaseline(long current, long baseline, double driftPct) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("current", current);
        out.put("baseline", baseline);
        out.put("threshold", driftPct);
        if (baseline <= 0) {
            out.put("pass", current == 0);
            out.put("driftPct", current == 0 ? 0.0 : 100.0);
        } else {
            double drift = 100.0 * Math.abs(current - baseline) / baseline;
            out.put("pass", drift <= driftPct);
            out.put("driftPct", round2(drift));
        }
        return out;
    }

    /**
     * 统计 SQL 构建（静态纯函数，可单测）：一次查询取 count/distinct/某列 null 计数/枚举非法数。
     * MySQL 族反引号、Oracle/PG 双引号（与既有标识符语义一致）。
     *
     * @param column      目标列（NULL_RATE/ENUM_VALID 用）
     * @param enumValues  合法枚举值（ENUM_VALID 用——空则只查 null）
     * @return 聚合统计 SQL
     */
    public static String buildProfileStatSql(String connectorType, String table, String column, List<String> enumValues) {
        String type = connectorType == null ? "" : connectorType.toUpperCase(Locale.ROOT);
        boolean mysql = type.contains("MYSQL");
        // Wave207 修复：Oracle 标识符不带引号（Oracle 默认大写折叠——带引号小写表名 ORA-00942）
        boolean oracle = type.contains("ORACLE");
        String q = mysql ? "`" : (oracle ? "" : "\"");
        String quotedTable = q + table + q;
        String quotedColumn = q + column + q;
        StringBuilder sb = new StringBuilder("SELECT COUNT(1) AS cnt");
        if (column != null && !column.trim().isEmpty()) {
            sb.append(", COUNT(").append(quotedColumn).append(") AS nn");
            sb.append(", COUNT(DISTINCT ").append(quotedColumn).append(") AS dis");
            sb.append(", SUM(CASE WHEN ").append(quotedColumn).append(" IS NULL THEN 1 ELSE 0 END) AS null_cnt");
            if (enumValues != null && !enumValues.isEmpty()) {
                List<String> quoted = new ArrayList<>();
                for (String v : enumValues) {
                    quotedImpl(quoted, v);
                }
                sb.append(", SUM(CASE WHEN ").append(quotedColumn).append(" IS NOT NULL AND ")
                        .append(quotedColumn).append(" NOT IN (").append(String.join(", ", quoted))
                        .append(") THEN 1 ELSE 0 END) AS enum_invalid");
            }
        }
        sb.append(" FROM ").append(quotedTable);
        return sb.toString();
    }

    /** 枚举值 SQL 字面量转义（单引号包裹） */
    private static void quotedImpl(List<String> out, String v) {
        String safe = v == null ? "" : v.replace("'", "''");
        out.add("'" + safe + "'");
    }

    /** 保留两位小数 */
    private static double round2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }

    /** 规则类型清单（执行层分发用） */
    public static List<String> ruleCodes() {
        return Arrays.asList(RULE_NULL_RATE, RULE_UNIQUE_PK, RULE_ENUM_VALID, RULE_ROW_BASELINE);
    }
}
