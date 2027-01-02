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
import java.util.regex.Pattern;

/**
 * Wave206：数仓数据质量规则引擎（方向 D——纯函数评估层）。
 *
 * <p>四类内置规则模板（对标主流数仓质量工具）：</p>
 * <ul>
 *   <li>NULL_RATE——列空值率阈值（nullCount/total ≤ threshold）</li>
 *   <li>UNIQUE_PK——主键唯一性（distinct == count）</li>
 *   <li>ENUM_VALID——枚举合法值比例（非法值占比 ≤ invalidThreshold）</li>
 *   <li>ROW_BASELINE——行数基线波动（|current-baseline|/baseline ≤ driftPct）</li>
 *   <li>REGEX_MATCH——Wave232：列值正则匹配（不匹配占比 ≤ 阈值）</li>
 *   <li>VALUE_RANGE——Wave232：数值范围（越界占比 ≤ 阈值）</li>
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
    /** Wave232：正则匹配（列值须匹配正则表达式——不匹配占比 ≤ 阈值） */
    public static final String RULE_REGEX_MATCH = "REGEX_MATCH";
    /** Wave232：数值范围（列值须落在 [minValue, maxValue]——越界占比 ≤ 阈值） */
    public static final String RULE_VALUE_RANGE = "VALUE_RANGE";
    /** Wave233：去重计数（distinct 计数须落在 [minDistinct, maxDistinct] 区间） */
    public static final String RULE_DISTINCT_COUNT = "DISTINCT_COUNT";
    /** Wave233：时效性（列最大时间距今须 ≤ threshold 小时） */
    public static final String RULE_FRESHNESS = "FRESHNESS";

    /** 规则模板清单（码/名/默认阈值/说明） */
    public static final List<Map<String, Object>> TEMPLATES = buildTemplates();

    private static List<Map<String, Object>> buildTemplates() {
        List<Map<String, Object>> list = new ArrayList<>();
        list.add(template(RULE_NULL_RATE, "空值率", 5.0, "列空值占比 %（nullCount/total×100 ≤ 阈值）——脏数据识别"));
        list.add(template(RULE_UNIQUE_PK, "主键唯一", 0, "主键 distinct=count（重复即失败）——数据一致性"));
        list.add(template(RULE_ENUM_VALID, "枚举合法", 1.0, "非法枚举值占比 % ≤ 阈值——域约束校验"));
        list.add(template(RULE_ROW_BASELINE, "行数波动", 20.0, "行数相对基线偏移 % ≤ 阈值——数据量异常检测"));
        list.add(template(RULE_REGEX_MATCH, "正则匹配", 1.0, "列值不匹配正则表达式占比 % ≤ 阈值——格式约束校验（需配 regexPattern）"));
        list.add(template(RULE_VALUE_RANGE, "数值范围", 1.0, "列值超出 [minValue, maxValue] 区间占比 % ≤ 阈值——值域约束校验（需配 minValue / maxValue）"));
        list.add(template(RULE_DISTINCT_COUNT, "去重计数", 0, "distinct 计数落在 [minDistinct, maxDistinct] 区间——数据丰满度/唯一值规模校验（需配 distinctRange）"));
        list.add(template(RULE_FRESHNESS, "时效性", 24.0, "列最大时间距今 ≤ 阈值小时数——数据新鲜度校验（需配 threshold 小时数 + 时间列）"));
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
     * Wave232：正则匹配评估（静态纯函数）：不匹配正则的非空值占比 % ≤ invalidThreshold。
     *
     * @param invalidCount 不匹配正则的非空值数量
     * @param total        总行数
     * @param invalidThreshold 不匹配占比阈值（%）
     * @return 结果 {pass, invalidRatePct, total, invalidCount, threshold}
     */
    public static Map<String, Object> evaluateRegexMatch(long invalidCount, long total, double invalidThreshold) {
        return evaluateRateRule(invalidCount, total, invalidThreshold);
    }

    /**
     * Wave232：数值范围评估（静态纯函数）：越界（< min 或 > max）非空值占比 % ≤ invalidThreshold。
     *
     * @param invalidCount 越界非空值数量
     * @param total        总行数
     * @param invalidThreshold 越界占比阈值（%）
     * @return 结果 {pass, invalidRatePct, total, invalidCount, threshold}
     */
    public static Map<String, Object> evaluateValueRange(long invalidCount, long total, double invalidThreshold) {
        return evaluateRateRule(invalidCount, total, invalidThreshold);
    }

    /** Wave232：占比阈值规则统一评估（非法/越界值占比 ≤ 阈值即通过；空表占比 0 通过） */
    private static Map<String, Object> evaluateRateRule(long invalidCount, long total, double threshold) {
        double rate = total > 0 ? 100.0 * invalidCount / total : 0.0;
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("pass", rate <= threshold);
        out.put("invalidRatePct", round2(rate));
        out.put("total", total);
        out.put("invalidCount", invalidCount);
        out.put("threshold", threshold);
        return out;
    }

    /**
     * Wave233：去重计数评估（静态纯函数）：distinct 计数落在 [minDistinct, maxDistinct] 区间即通过；
     * 单边缺省不限；空表（total=0）通过（与占比类规则空表语义一致）。
     *
     * @return 结果 {pass, distinctCount, total, minDistinct, maxDistinct}
     */
    public static Map<String, Object> evaluateDistinctCount(long distinctCount, long total, Long minDistinct, Long maxDistinct) {
        boolean pass = true;
        if (total > 0) {
            if (minDistinct != null && distinctCount < minDistinct) {
                pass = false;
            }
            if (maxDistinct != null && distinctCount > maxDistinct) {
                pass = false;
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("pass", pass);
        out.put("distinctCount", distinctCount);
        out.put("total", total);
        out.put("minDistinct", minDistinct);
        out.put("maxDistinct", maxDistinct);
        return out;
    }

    /**
     * Wave233：时效性评估（静态纯函数）：列最大时间距今小时数 ≤ maxAgeHours 即通过；
     * 无有效时间值（ageHours=null——空表或时间列全 NULL）失败。
     *
     * @return 结果 {pass, ageHours, threshold}
     */
    public static Map<String, Object> evaluateFreshness(Double ageHours, double maxAgeHours) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (ageHours == null) {
            out.put("pass", false);
            out.put("ageHours", null);
        } else {
            out.put("pass", ageHours <= maxAgeHours);
            out.put("ageHours", round2(ageHours));
        }
        out.put("threshold", maxAgeHours);
        return out;
    }

    /** Wave232：数值字面量合法性（允许负号与小数——防 SQL 注入） */
    static boolean isValidNumberLiteral(String raw) {
        if (raw == null) {
            return false;
        }
        String t = raw.trim();
        return !t.isEmpty() && t.matches("-?\\d+(\\.\\d+)?");
    }

    /**
     * Wave232：正则表达式校验（静态纯函数）：非空且可编译。
     *
     * @return 错误消息；null = 合法
     */
    public static String validateRegexPattern(String regexPattern) {
        if (regexPattern == null || regexPattern.trim().isEmpty()) {
            return "正则匹配规则须配置正则表达式（regexPattern）";
        }
        try {
            Pattern.compile(regexPattern.trim());
        } catch (Exception e) {
            return "正则表达式无效: " + regexPattern.trim();
        }
        return null;
    }

    /**
     * Wave232：数值范围参数校验（静态纯函数）：至少配 minValue / maxValue 之一，
     * 均为合法数字字面量，且 min ≤ max。
     *
     * @return 错误消息；null = 合法
     */
    public static String validateRange(String minValue, String maxValue) {
        String min = minValue == null ? "" : minValue.trim();
        String max = maxValue == null ? "" : maxValue.trim();
        if (min.isEmpty() && max.isEmpty()) {
            return "数值范围规则须配置最小值或最大值（minValue / maxValue）";
        }
        if (!min.isEmpty() && !isValidNumberLiteral(min)) {
            return "最小值必须为数字: " + min;
        }
        if (!max.isEmpty() && !isValidNumberLiteral(max)) {
            return "最大值必须为数字: " + max;
        }
        if (!min.isEmpty() && !max.isEmpty() && Double.parseDouble(min) > Double.parseDouble(max)) {
            return "最小值不能大于最大值: min=" + min + ", max=" + max;
        }
        return null;
    }

    /**
     * Wave233：去重数范围解析（静态纯函数）：格式 min,max（两侧均为非负整数，可留空一侧）。
     *
     * @return Long[2] {min, max}（缺省侧为 null）
     * @throws IllegalArgumentException 格式非法（中文消息）
     */
    public static Long[] parseDistinctRange(String raw) {
        String err = validateDistinctRange(raw);
        if (err != null) {
            throw new IllegalArgumentException(err);
        }
        String[] arr = raw.trim().split(",", -1);
        Long min = arr[0].trim().isEmpty() ? null : Long.valueOf(arr[0].trim());
        Long max = arr[1].trim().isEmpty() ? null : Long.valueOf(arr[1].trim());
        return new Long[]{min, max};
    }

    /**
     * Wave233：去重数范围校验（静态纯函数）：统一为「min,max」格式，非负整数，min ≤ max。
     *
     * @return 错误消息；null = 合法
     */
    public static String validateDistinctRange(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return "去重计数规则须配置去重数范围（distinctRange，格式 min,max）";
        }
        String t = raw.trim();
        int comma = t.indexOf(',');
        if (comma < 0 || t.indexOf(',', comma + 1) >= 0) {
            return "去重数范围格式无效: " + t + "（应为 min,max，如 1,100 或 ,100）";
        }
        String min = t.substring(0, comma).trim();
        String max = t.substring(comma + 1).trim();
        if (min.isEmpty() && max.isEmpty()) {
            return "去重计数规则须配置去重数范围（distinctRange，格式 min,max）";
        }
        if (!min.isEmpty() && !min.matches("\\d+")) {
            return "去重数必须为非负整数: " + min;
        }
        if (!max.isEmpty() && !max.matches("\\d+")) {
            return "去重数必须为非负整数: " + max;
        }
        if (!min.isEmpty() && !max.isEmpty() && Long.parseLong(min) > Long.parseLong(max)) {
            return "最小去重数不能大于最大去重数: min=" + min + ", max=" + max;
        }
        return null;
    }

    /**
     * Wave233：时效性阈值校验（静态纯函数）：非空正数（单位小时）。
     *
     * @return 错误消息；null = 合法
     */
    public static String validateFreshnessThreshold(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return "时效性规则须配置最大时效小时数（threshold）";
        }
        String t = raw.trim();
        if (!t.matches("\\d+(\\.\\d+)?") || Double.parseDouble(t) <= 0.0) {
            return "时效性阈值必须为正数: " + t;
        }
        return null;
    }

    /**
     * Wave232：规则入参校验分派（静态纯函数，可单测）——按规则类型校验专属参数；
     * 非新规则返回 null（沿用既有参数语义）。
     *
     * @return 错误消息；null = 合法
     */
    public static String validateRuleInputs(String ruleCode, String regexPattern, String minValue, String maxValue) {
        return validateRuleInputs(ruleCode, regexPattern, minValue, maxValue, null, null);
    }

    /**
     * Wave233：规则入参校验分派（六参重载——新增 DISTINCT_COUNT distinctRange / FRESHNESS threshold 小时数）。
     *
     * @return 错误消息；null = 合法
     */
    public static String validateRuleInputs(String ruleCode, String regexPattern, String minValue, String maxValue,
                                            String distinctRange, String threshold) {
        if (RULE_REGEX_MATCH.equals(ruleCode)) {
            return validateRegexPattern(regexPattern);
        }
        if (RULE_VALUE_RANGE.equals(ruleCode)) {
            return validateRange(minValue, maxValue);
        }
        if (RULE_DISTINCT_COUNT.equals(ruleCode)) {
            return validateDistinctRange(distinctRange);
        }
        if (RULE_FRESHNESS.equals(ruleCode)) {
            return validateFreshnessThreshold(threshold);
        }
        return null;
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
        return buildProfileStatSql(connectorType, table, column, enumValues, null, null, null, null);
    }

    /**
     * Wave232：统计 SQL 构建扩展（正则匹配 + 数值范围统计列）。
     * 正则方言：Oracle REGEXP_LIKE(col, 'pat') / MySQL col REGEXP 'pat' / 其它（PG 族）col ~ 'pat'；
     * 数值范围：col &lt; min OR col &gt; max（数字字面量先校验，非法拒绝）。
     *
     * @param regexPattern 正则表达式（REGEX_MATCH 用——空则不出 regex_invalid 列）
     * @param minValue     最小值（VALUE_RANGE 用）
     * @param maxValue     最大值（VALUE_RANGE 用）
     * @return 聚合统计 SQL
     * @throws IllegalArgumentException 数值范围参数非法（非数字）
     */
    public static String buildProfileStatSql(String connectorType, String table, String column, List<String> enumValues,
                                             String regexPattern, String minValue, String maxValue) {
        return buildProfileStatSql(connectorType, table, column, enumValues, regexPattern, minValue, maxValue, null);
    }

    /**
     * Wave233：统计 SQL 构建再扩展（时效性统计列）。
     * freshness_age：列最大时间距今小时数（Oracle (SYSDATE-CAST(MAX(col) AS DATE))*24 /
     * MySQL TIMESTAMPDIFF(MINUTE, MAX(col), NOW())/60 / 其它 PG 族 EXTRACT(EPOCH FROM (NOW()-MAX(col)))/3600）。
     *
     * @param freshnessMaxAgeHours 时效性小时数（非空且 column 非空则出 freshness_age 列）
     * @return 聚合统计 SQL
     */
    public static String buildProfileStatSql(String connectorType, String table, String column, List<String> enumValues,
                                             String regexPattern, String minValue, String maxValue,
                                             String freshnessMaxAgeHours) {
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
            // Wave232：正则匹配统计列（非空且不匹配正则计数）
            if (regexPattern != null && !regexPattern.trim().isEmpty()) {
                List<String> lit = new ArrayList<>();
                quotedImpl(lit, regexPattern.trim());
                String matchExpr;
                if (oracle) {
                    matchExpr = "REGEXP_LIKE(" + quotedColumn + ", " + lit.get(0) + ")";
                } else if (mysql) {
                    matchExpr = "(" + quotedColumn + " REGEXP " + lit.get(0) + ")";
                } else {
                    matchExpr = "(" + quotedColumn + " ~ " + lit.get(0) + ")";
                }
                sb.append(", SUM(CASE WHEN ").append(quotedColumn).append(" IS NOT NULL AND NOT ")
                        .append(matchExpr).append(" THEN 1 ELSE 0 END) AS regex_invalid");
            }
            // Wave232：数值范围统计列（非空且越界计数——数字字面量非法拒绝）
            String rmin = minValue == null ? "" : minValue.trim();
            String rmax = maxValue == null ? "" : maxValue.trim();
            if (!rmin.isEmpty() || !rmax.isEmpty()) {
                if (!rmin.isEmpty() && !isValidNumberLiteral(rmin)) {
                    throw new IllegalArgumentException("最小值必须为数字: " + rmin);
                }
                if (!rmax.isEmpty() && !isValidNumberLiteral(rmax)) {
                    throw new IllegalArgumentException("最大值必须为数字: " + rmax);
                }
                List<String> conds = new ArrayList<>();
                if (!rmin.isEmpty()) {
                    conds.add(quotedColumn + " < " + rmin);
                }
                if (!rmax.isEmpty()) {
                    conds.add(quotedColumn + " > " + rmax);
                }
                sb.append(", SUM(CASE WHEN ").append(quotedColumn).append(" IS NOT NULL AND (")
                        .append(String.join(" OR ", conds)).append(") THEN 1 ELSE 0 END) AS range_invalid");
            }
            // Wave233：时效性统计列（列最大时间距今小时数）
            if (freshnessMaxAgeHours != null && !freshnessMaxAgeHours.trim().isEmpty()) {
                String ageExpr;
                if (oracle) {
                    ageExpr = "ROUND((SYSDATE - CAST(MAX(" + quotedColumn + ") AS DATE)) * 24, 2)";
                } else if (mysql) {
                    ageExpr = "ROUND(TIMESTAMPDIFF(MINUTE, MAX(" + quotedColumn + "), NOW()) / 60, 2)";
                } else {
                    ageExpr = "ROUND(CAST(EXTRACT(EPOCH FROM (NOW() - MAX(" + quotedColumn + "))) / 3600 AS NUMERIC), 2)";
                }
                sb.append(", ").append(ageExpr).append(" AS freshness_age");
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
        return Arrays.asList(RULE_NULL_RATE, RULE_UNIQUE_PK, RULE_ENUM_VALID, RULE_ROW_BASELINE,
                RULE_REGEX_MATCH, RULE_VALUE_RANGE, RULE_DISTINCT_COUNT, RULE_FRESHNESS);
    }
}
