/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.biz.scd;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Wave188：SCD2 拉链表（蜈蚣表）核心纯函数支撑（数仓分层：贴源层 ODS → DWD 清洗）。
 *
 * <p>SCD2（Slowly Changing Dimension Type 2）语义：源表每次变更在目标拉链表
 * 「封旧链 + 开新链」——历史版本完整保留（valid_from &lt; valid_to 区间），
 * is_current=1 的唯一当前链代表最新值。</p>
 *
 * <p>本类只做静态纯函数（DDL/SQL 模板构建 + 行 hash 变更识别 + 链区间校验），
 * 执行层（连接/事务/调度）由后续阶段的 Service 薄封装完成。</p>
 *
 * @author DBDataSync
 * @version 2.1.7
 * @date 2026-12-31
 */
public final class Scd2Support {

    private Scd2Support() {
    }

    /** 拉链三列（目标表追加）——生效时间 */
    public static final String VALID_FROM = "valid_from";

    /** 拉链三列——失效时间 */
    public static final String VALID_TO = "valid_to";

    /** 拉链三列——当前链标记 */
    public static final String IS_CURRENT = "is_current";

    /** 开链哨兵值（永久生效——is_current=1 的链 valid_to 恒为此值） */
    public static final String MAX_VALID_TO = "9999-12-31";

    /** 行 hash 字段分隔符（拼接定界防跨字段歧义） */
    static final String HASH_DELIMITER = "|";

    /** 拉链三列清单（顺序固定：追加 DDL/INSERT 用） */
    public static final List<String> SCD2_COLUMNS =
            Arrays.asList(VALID_FROM, VALID_TO, IS_CURRENT);

    /**
     * 拉链目标表 DDL 构建：源表列原样透传 + 拉链三列追加（蜈蚣形态）。
     * 三参兼容签名（无业务主键——Doris/StarRocks 走 Duplicate 明细模型回退）。
     *
     * @param connectorType 连接器类型（MySQL 族反引号、其他 ANSI 双引号）
     * @param targetTable   目标拉链表名
     * @param columnDefs    源列定义（如 ["id INT PRIMARY KEY", "name VARCHAR(20)"]）
     * @return CREATE TABLE DDL
     */
    static String buildScd2Ddl(String connectorType, String targetTable, List<String> columnDefs) {
        return buildScd2Ddl(connectorType, targetTable, columnDefs, null);
    }

    /**
     * Wave195：拉链目标表 DDL 构建（Doris/StarRocks 建表模型适配——数仓方向 A 分析型目标端）。
     *
     * <p>Doris/StarRocks 分支（MySQL 协议 9030——标识符不加引号）：
     * 主键列按序前置 + UNIQUE KEY(主键) + DISTRIBUTED BY HASH(首主键) BUCKETS 10——
     * Unique 模型 upsert 语义天然适配拉链 is_current 维护（重开链同主键覆盖旧链）；
     * 无主键回退 DUPLICATE KEY(首列) 明细模型（开链只追加语义成立）。</p>
     *
     * @param keyColumns 业务主键列名（Doris/StarRocks Unique Key 用——可空）
     */
    public static String buildScd2Ddl(String connectorType, String targetTable, List<String> columnDefs, List<String> keyColumns) {
        List<String> defs = new ArrayList<>();
        if (columnDefs != null) {
            for (String def : columnDefs) {
                if (def != null && !def.trim().isEmpty()) {
                    defs.add(def.trim());
                }
            }
        }
        List<String> keys = new ArrayList<>();
        if (keyColumns != null) {
            for (String k : keyColumns) {
                if (k != null && !k.trim().isEmpty()) {
                    keys.add(k.trim());
                }
            }
        }
        String type = connectorType == null ? "" : connectorType.toUpperCase();
        boolean analytic = type.contains("DORIS") || type.contains("STARROCKS") || type.contains("SELECTDB");
        if (analytic) {
            return buildAnalyticScd2Ddl(targetTable, defs, keys);
        }
        boolean mysql = type.contains("MYSQL");
        // Wave205：Oracle 无 VARCHAR 类型（ORA-00902）——拉链三列日期串类型按库分派
        boolean oracle = type.contains("ORACLE");
        String varcharType = oracle ? "VARCHAR2(32)" : "VARCHAR(32)";
        String q = mysql ? "`" : "\"";
        List<String> allDefs = new ArrayList<>(defs);
        allDefs.add(q + VALID_FROM + q + " " + varcharType);
        allDefs.add(q + VALID_TO + q + " " + varcharType);
        allDefs.add(q + IS_CURRENT + q + " INT");
        return "CREATE TABLE " + q + targetTable + q + " (" + String.join(", ", allDefs) + ")";
    }

    /**
     * Doris/StarRocks/SelectDB 拉链 DDL（Wave195）：Unique/Duplicate 模型 + 分桶。
     */
    private static String buildAnalyticScd2Ddl(String targetTable, List<String> defs, List<String> keys) {
        // 主键列前置（Unique Key 语法要求——键列必须排最前）；仅使用实际匹配存在的键列
        List<String> keyDefs = new ArrayList<>();
        List<String> effectiveKeys = new ArrayList<>();
        List<String> otherDefs = new ArrayList<>(defs);
        if (!keys.isEmpty()) {
            for (String key : keys) {
                String matched = null;
                for (int i = 0; i < otherDefs.size(); i++) {
                    String def = otherDefs.get(i);
                    String name = def.split("\\s+")[0].trim();
                    if (key.equalsIgnoreCase(name)) {
                        matched = def;
                        otherDefs.remove(i);
                        break;
                    }
                }
                if (matched != null) {
                    keyDefs.add(stripPrimaryKeyClause(matched));
                    effectiveKeys.add(key);
                }
            }
        }
        List<String> allDefs = new ArrayList<>(keyDefs);
        allDefs.addAll(otherDefs);
        allDefs.add(VALID_FROM + " VARCHAR(32)");
        allDefs.add(VALID_TO + " VARCHAR(32)");
        allDefs.add(IS_CURRENT + " INT");
        StringBuilder sb = new StringBuilder("CREATE TABLE ").append(targetTable)
                .append(" (").append(String.join(", ", allDefs)).append(") ");
        if (effectiveKeys.isEmpty()) {
            // 无主键：Duplicate 明细模型（首列为排序键——空表回退 DUPLICATE KEY(拉链列)）
            String dupKey = defs.isEmpty() ? VALID_FROM : firstColumnName(defs.get(0));
            sb.append("DUPLICATE KEY(").append(dupKey).append(")");
        } else {
            sb.append("UNIQUE KEY(").append(String.join(", ", effectiveKeys)).append(")");
        }
        String hashKey = effectiveKeys.isEmpty() ? VALID_FROM : effectiveKeys.get(0);
        sb.append(" DISTRIBUTED BY HASH(").append(hashKey).append(") BUCKETS 10");
        return sb.toString();
    }

    /** 列定义去掉主键子句（Doris Unique Key 模型不兼容 PRIMARY KEY 列内联） */
    private static String stripPrimaryKeyClause(String columnDef) {
        return columnDef.replaceAll("(?i)\\s+PRIMARY\\s+KEY\\s*$", "").trim();
    }

    /** 取列名（列定义首 token） */
    private static String firstColumnName(String columnDef) {
        String[] parts = columnDef.split("\\s+");
        return parts.length > 0 ? parts[0].trim() : VALID_FROM;
    }

    /**
     * 开链 SQL 模板构建：INSERT 目标拉链表（源列 + 拉链三列）——首批构建/重建后重开用。
     * valid_from/valid_to/is_current 由执行层以占位参数填充（NOW-格式化 / 9999-12-31 / 1）。
     *
     * @param connectorType 连接器类型（标识符包装）
     * @param targetTable   目标拉链表
     * @param sourceColumns 源列清单（不含拉链三列）
     * @return INSERT SQL（占位符 ?, ?, ? 对应拉链三列）
     */
    static String buildOpenChainInsertSql(String connectorType, String targetTable, List<String> sourceColumns) {
        boolean mysql = connectorType != null && connectorType.toUpperCase().contains("MYSQL");
        String q = mysql ? "`" : "\"";
        List<String> cols = new ArrayList<>();
        if (sourceColumns != null) {
            for (String c : sourceColumns) {
                if (c != null && !c.trim().isEmpty()) {
                    cols.add(q + c.trim() + q);
                }
            }
        }
        cols.add(q + VALID_FROM + q);
        cols.add(q + VALID_TO + q);
        cols.add(q + IS_CURRENT + q);
        List<String> marks = new ArrayList<>();
        for (int i = 0; i < cols.size() - 3; i++) {
            marks.add("?");
        }
        marks.add("?");
        marks.add("?");
        marks.add("?");
        return "INSERT INTO " + q + targetTable + q + " (" + String.join(", ", cols) + ") VALUES ("
                + String.join(", ", marks) + ")";
    }

    /**
     * 封链 SQL 模板构建：UPDATE 目标拉链表封旧链（is_current=1 → 0、valid_to=封链时刻）。
     *
     * @param connectorType 连接器类型（标识符包装）
     * @param targetTable   目标拉链表
     * @param keyColumns    业务主键列（匹配当前链）
     * @return UPDATE SQL（WHERE pk=? AND is_current=1；SET valid_to=? 首位占位）
     */
    static String buildCloseChainUpdateSql(String connectorType, String targetTable, List<String> keyColumns) {
        boolean mysql = connectorType != null && connectorType.toUpperCase().contains("MYSQL");
        String q = mysql ? "`" : "\"";
        List<String> where = new ArrayList<>();
        if (keyColumns != null) {
            for (String k : keyColumns) {
                if (k != null && !k.trim().isEmpty()) {
                    where.add(q + k.trim() + q + " = ?");
                }
            }
        }
        if (where.isEmpty()) {
            throw new IllegalArgumentException("封链 SQL 至少需要一个业务主键列");
        }
        where.add(q + IS_CURRENT + q + " = 1");
        return "UPDATE " + q + targetTable + q + " SET " + q + VALID_TO + q + " = ?, " + q + IS_CURRENT + q
                + " = 0 WHERE " + String.join(" AND ", where);
    }

    /**
     * 全量重建封链 SQL：封目标表全部当前链（重建模式第一步——封全后按最新快照重开）。
     *
     * @param connectorType 连接器类型
     * @param targetTable   目标拉链表
     * @return UPDATE SQL（WHERE is_current=1）
     */
    static String buildCloseAllSql(String connectorType, String targetTable) {
        boolean mysql = connectorType != null && connectorType.toUpperCase().contains("MYSQL");
        String q = mysql ? "`" : "\"";
        return "UPDATE " + q + targetTable + q + " SET " + q + VALID_TO + q + " = ?, " + q + IS_CURRENT + q
                + " = 0 WHERE " + q + IS_CURRENT + q + " = 1";
    }

    /**
     * 行 hash（变更识别）：字段值按序拼接（"|" 定界 + null 转哨兵 "\\N" 防 null/空串歧义）
     * 的 SHA-256 十六进制——源行 vs 目标当前链行 hash 不等即变更（触发封链+开链）。
     *
     * @param values 字段值（按列序——null 安全）
     * @return 64 位十六进制小写；空清单返回常量 hash（空输入稳定）
     */
    static String rowHash(List<String> values) {
        StringBuilder sb = new StringBuilder();
        if (values != null) {
            for (int i = 0; i < values.size(); i++) {
                if (i > 0) {
                    sb.append(HASH_DELIMITER);
                }
                sb.append(values.get(i) == null ? "\\N" : values.get(i));
            }
        }
        return sha256Hex(sb.toString());
    }

    /**
     * 目标列清单是否已含拉链三列（防重复追加——DDL 幂等检查）。
     */
    static boolean hasScd2Columns(List<String> columnNames) {
        if (columnNames == null) {
            return false;
        }
        for (String name : columnNames) {
            if (name == null) {
                continue;
            }
            String lower = name.trim().toLowerCase();
            if (VALID_FROM.equals(lower) || VALID_TO.equals(lower) || IS_CURRENT.equals(lower)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 链区间校验（拉链数据质量）：开链（is_current=1）valid_to 必须为哨兵值；
     * 闭链（is_current=0）valid_from &lt; valid_to；开链 valid_from 非空。
     *
     * @param validFrom 生效时间（字符串日期——兼容异构）
     * @param validTo   失效时间
     * @param isCurrent 当前链标记
     * @return true=合法链
     */
    static boolean isValidChainWindow(String validFrom, String validTo, boolean isCurrent) {
        if (validFrom == null || validFrom.trim().isEmpty()) {
            return false;
        }
        if (isCurrent) {
            return MAX_VALID_TO.equals(validTo == null ? "" : validTo.trim());
        }
        if (validTo == null || validTo.trim().isEmpty()) {
            return false;
        }
        return validFrom.trim().compareTo(validTo.trim()) < 0;
    }

    /** SHA-256 十六进制（小写） */
    private static String sha256Hex(String input) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] bytes = digest.digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : bytes) {
                sb.append(Character.forDigit((b >> 4) & 0xF, 16));
                sb.append(Character.forDigit(b & 0xF, 16));
            }
            return sb.toString();
        } catch (Exception e) {
            // SHA-256 为 JVM 内置算法——不可达防御
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }
}
