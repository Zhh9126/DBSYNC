package org.dbdatasync.biz.sqlticket;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * SQL 规范审核引擎（Wave33）：对 SQL 工单做静态审核，输出阻断/警告/提示三级问题。
 * 纯规则静态分析，不连接数据库、不改写 SQL。
 */
public class SqlAuditService {

    public static final String BLOCK = "BLOCK";
    public static final String WARN = "WARN";
    public static final String INFO = "INFO";

    public SqlAuditReport audit(String sql) {
        List<SqlAuditIssue> issues = new ArrayList<SqlAuditIssue>();
        String raw = sql == null ? "" : sql.trim();
        if (raw.isEmpty()) {
            add(issues, "SQL_EMPTY", "SQL 不能为空", BLOCK, "未输入 SQL 内容", "请输入一条可执行的 SQL 语句");
            return build("OTHER", issues);
        }
        ScanResult scan = scan(raw);
        if (scan.unclosed) {
            add(issues, "SQL_UNCLOSED", "引号或注释未闭合", BLOCK,
                    "SQL 中存在未闭合的字符串、引号或块注释", "补全引号/注释后重新提交");
        }
        if (scan.multiStatement) {
            add(issues, "MULTI_STATEMENT", "禁止多语句", BLOCK,
                    "一个工单只允许一条 SQL 语句", "请拆分为多个工单分别提交");
        }
        List<String> tokens = scan.tokens;
        String first = tokens.isEmpty() ? "" : tokens.get(0);
        String sqlType = classify(first, tokens);
        if (!scan.unclosed) {
            if ("UPDATE".equals(sqlType) || "DELETE".equals(sqlType)) {
                auditDml(sqlType, tokens, issues);
            }
            if ("SELECT".equals(sqlType)) {
                auditSelect(tokens, issues);
            }
            if ("INSERT".equals(sqlType)) {
                auditInsert(tokens, issues);
            }
            if ("DDL".equals(sqlType)) {
                auditDdl(first, tokens, issues);
            }
            if ("DCL".equals(sqlType)) {
                add(issues, "GRANT_REVOKE", "禁止权限变更", BLOCK,
                        "工单不允许包含 GRANT / REVOKE 等授权语句", "请由 DBA 通过独立流程处理权限变更");
            }
            auditCommon(tokens, issues);
        }
        return build(sqlType, issues);
    }

    private void auditDml(String sqlType, List<String> tokens, List<SqlAuditIssue> issues) {
        if (!topLevelHas(tokens, "WHERE")) {
            add(issues, "MISSING_WHERE", "缺少 WHERE 条件", BLOCK,
                    sqlType + " 语句缺少顶层 WHERE 条件，将影响整表数据", "补充明确的 WHERE 条件（按主键或索引列）");
        } else if (hasTautology(tokens)) {
            add(issues, "TAUTOLOGY_WHERE", "WHERE 条件恒真", BLOCK,
                    "WHERE 条件中存在 1=1、OR TRUE 等恒真条件，等价于全表变更", "移除恒真条件，使用可命中索引的过滤条件");
        }
        if (!topLevelHas(tokens, "LIMIT")) {
            add(issues, "DML_NO_LIMIT", "缺少 LIMIT 限制", WARN,
                    "UPDATE / DELETE 未限制影响行数", "建议按主键分批执行，或补充 LIMIT（MySQL/SQLite 等支持时）");
        }
    }

    private void auditSelect(List<String> tokens, List<SqlAuditIssue> issues) {
        if (topLevelHas(tokens, "INTO")) {
            add(issues, "SELECT_INTO", "禁止 SELECT INTO / 导出文件", BLOCK,
                    "SELECT INTO、INTO OUTFILE 或变量赋值不允许出现在工单中", "查询请使用 SQL 控制台，文件导出请使用导入导出工具");
        }
        if (isSelectStar(tokens)) {
            add(issues, "SELECT_STAR", "禁止 SELECT *", WARN,
                    "查询使用了 SELECT *，返回列不明确且可能放大网络与内存开销", "显式列出所需字段");
        }
        if (!topLevelHas(tokens, "LIMIT") && !containsAggregate(tokens)) {
            add(issues, "SELECT_NO_LIMIT", "查询未限制返回行数", WARN,
                    "SELECT 未使用 LIMIT，可能返回大量数据", "确认返回行数或补充 LIMIT");
        }
    }

    private void auditInsert(List<String> tokens, List<SqlAuditIssue> issues) {
        int into = tokens.indexOf("INTO");
        if (into < 0) {
            add(issues, "INSERT_NO_INTO", "INSERT 语法不完整", WARN, "未找到 INTO 关键字", "检查 INSERT INTO 语法");
            return;
        }
        int paren = -1;
        int values = -1;
        for (int i = into + 1; i < tokens.size(); i++) {
            String t = tokens.get(i);
            if ("(".equals(t) && paren < 0) {
                paren = i;
            }
            if (("VALUES".equals(t) || "SELECT".equals(t)) && values < 0) {
                values = i;
            }
        }
        if (paren < 0 || (values >= 0 && values < paren)) {
            add(issues, "INSERT_NO_COLUMNS", "INSERT 未指定列清单", WARN,
                    "INSERT 未显式列出目标列，易受表结构变更影响", "使用 INSERT INTO table(column1, column2) VALUES (...)");
        }
    }

    private void auditDdl(String first, List<String> tokens, List<SqlAuditIssue> issues) {
        if ("DROP".equals(first) && at(tokens, 1, "TABLE")) {
            add(issues, "DROP_TABLE", "DROP TABLE 高危", WARN,
                    "删除表结构及数据不可逆", "确认已备份，并在审批意见中说明回滚方案");
        }
        if ("CREATE".equals(first) && at(tokens, 1, "TABLE") && !containsSequence(tokens, "PRIMARY", "KEY")) {
            add(issues, "CREATE_TABLE_NO_PRIMARY_KEY", "建表缺少主键", WARN,
                    "新建表未声明 PRIMARY KEY，影响复制与数据定位", "为表显式指定主键或唯一非空索引");
        }
        if ("ALTER".equals(first) && at(tokens, 1, "TABLE") && containsSequence(tokens, "DROP", "COLUMN")) {
            add(issues, "ALTER_DROP_COLUMN", "删除列不可逆", WARN,
                    "ALTER TABLE ... DROP COLUMN 删除列及数据不可恢复", "确认应用已下线该列依赖并完成备份");
        }
    }

    private void auditCommon(List<String> tokens, List<SqlAuditIssue> issues) {
        if (containsSequence(tokens, "LOAD", "DATA") || containsTokenWithParen(tokens, "LOAD_FILE")) {
            add(issues, "LOAD_DATA", "禁止批量导入文件", BLOCK,
                    "LOAD DATA / LOAD_FILE 可读取服务器文件或批量写入数据", "请使用逻辑导入导出工具并走审批流程");
        }
        if (atAny(tokens, "OUTFILE") || atAny(tokens, "DUMPFILE")) {
            add(issues, "FILE_EXPORT", "禁止文件导出", BLOCK,
                    "SQL 中包含 INTO OUTFILE / DUMPFILE 文件写出操作", "请使用平台导出功能");
        }
        if (containsSequence(tokens, "DROP", "DATABASE") || containsSequence(tokens, "DROP", "SCHEMA")) {
            add(issues, "DROP_DATABASE", "禁止 DROP DATABASE / SCHEMA", BLOCK,
                    "删除库/模式影响范围不可控", "请拆分为表级变更并由 DBA 人工处理");
        }
        if (atAny(tokens, "TRUNCATE")) {
            add(issues, "TRUNCATE_TABLE", "TRUNCATE 高危", WARN,
                    "TRUNCATE 清空整表且多数数据库不可回滚", "确认已备份，优先考虑分批 DELETE 或归档");
        }
        if (containsSequence(tokens, "DROP", "USER") || containsSequence(tokens, "CREATE", "USER")
                || containsSequence(tokens, "ALTER", "USER")) {
            add(issues, "USER_PRIVILEGE", "禁止账号管理语句", BLOCK,
                    "工单不允许创建/修改/删除数据库账号", "请通过 DBA 账号管理流程处理");
        }
        if (containsTokenWithParen(tokens, "RAND")) {
            add(issues, "RAND_FUNCTION", "随机函数性能风险", WARN,
                    "RAND() 等随机函数通常导致全表扫描与排序", "避免在 ORDER BY 或大表过滤中使用随机函数");
        }
        if (containsSequence(tokens, "NOT", "IN") && hasSubqueryAfterNotIn(tokens)) {
            add(issues, "NOT_IN_SUBQUERY", "NOT IN 子查询提示", INFO,
                    "NOT IN 子查询在存在 NULL 时结果可能不符合预期，且性能通常弱于 NOT EXISTS", "确认 NULL 语义，必要时改写为 NOT EXISTS");
        }
    }

    private static boolean hasTautology(List<String> tokens) {
        for (int i = 0; i < tokens.size(); i++) {
            if (i + 2 < tokens.size() && "1".equals(tokens.get(i)) && "=".equals(tokens.get(i + 1))
                    && "1".equals(tokens.get(i + 2))) {
                return true;
            }
            if (i + 1 < tokens.size() && "OR".equals(tokens.get(i)) && "TRUE".equals(tokens.get(i + 1))) {
                return true;
            }
            if (i + 3 < tokens.size() && "OR".equals(tokens.get(i)) && "__LITERAL__".equals(tokens.get(i + 1))
                    && "=".equals(tokens.get(i + 2)) && "__LITERAL__".equals(tokens.get(i + 3))) {
                return true;
            }
        }
        return false;
    }

    private static boolean isSelectStar(List<String> tokens) {
        if (tokens.size() < 2 || !"SELECT".equals(tokens.get(0))) {
            return false;
        }
        if ("*".equals(tokens.get(1))) {
            return true;
        }
        return tokens.size() > 2 && ("DISTINCT".equals(tokens.get(1)) || "ALL".equals(tokens.get(1)))
                && "*".equals(tokens.get(2));
    }

    private static boolean containsAggregate(List<String> tokens) {
        for (String t : tokens) {
            if ("COUNT".equals(t) || "SUM".equals(t) || "AVG".equals(t) || "MIN".equals(t) || "MAX".equals(t)) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasSubqueryAfterNotIn(List<String> tokens) {
        for (int i = 0; i + 3 < tokens.size(); i++) {
            if ("NOT".equals(tokens.get(i)) && "IN".equals(tokens.get(i + 1))
                    && "(".equals(tokens.get(i + 2))
                    && ("SELECT".equals(tokens.get(i + 3)) || "WITH".equals(tokens.get(i + 3)))) {
                return true;
            }
        }
        return false;
    }

    private static boolean topLevelHas(List<String> tokens, String target) {
        int depth = 0;
        for (String t : tokens) {
            if ("(".equals(t)) {
                depth++;
            } else if (")".equals(t)) {
                if (depth > 0) {
                    depth--;
                }
            } else if (depth == 0 && target.equals(t)) {
                return true;
            }
        }
        return false;
    }

    private static String topLevelKeyword(List<String> tokens, String... candidates) {
        int depth = 0;
        for (String t : tokens) {
            if ("(".equals(t)) {
                depth++;
            } else if (")".equals(t)) {
                if (depth > 0) {
                    depth--;
                }
            } else if (depth == 0) {
                for (String candidate : candidates) {
                    if (candidate.equals(t)) {
                        return candidate;
                    }
                }
            }
        }
        return null;
    }

    private static String classify(String first, List<String> tokens) {
        if ("WITH".equals(first)) {
            String dml = topLevelKeyword(tokens, "UPDATE", "DELETE", "INSERT", "SELECT");
            if ("UPDATE".equals(dml)) {
                return "UPDATE";
            }
            if ("DELETE".equals(dml)) {
                return "DELETE";
            }
            if ("INSERT".equals(dml)) {
                return "INSERT";
            }
            return "SELECT";
        }
        if ("SELECT".equals(first)) {
            return "SELECT";
        }
        if ("INSERT".equals(first) || "REPLACE".equals(first)) {
            return "INSERT";
        }
        if ("UPDATE".equals(first)) {
            return "UPDATE";
        }
        if ("DELETE".equals(first)) {
            return "DELETE";
        }
        if ("CREATE".equals(first) || "ALTER".equals(first) || "DROP".equals(first)
                || "TRUNCATE".equals(first) || "RENAME".equals(first)) {
            return "DDL";
        }
        if ("GRANT".equals(first) || "REVOKE".equals(first)) {
            return "DCL";
        }
        return "OTHER";
    }

    private static boolean at(List<String> tokens, int index, String value) {
        return index < tokens.size() && value.equals(tokens.get(index));
    }

    private static boolean atAny(List<String> tokens, String value) {
        return tokens.contains(value);
    }

    private static boolean containsSequence(List<String> tokens, String a, String b) {
        for (int i = 0; i + 1 < tokens.size(); i++) {
            if (a.equals(tokens.get(i)) && b.equals(tokens.get(i + 1))) {
                return true;
            }
        }
        return false;
    }

    private static boolean containsTokenWithParen(List<String> tokens, String token) {
        for (int i = 0; i + 1 < tokens.size(); i++) {
            if (token.equals(tokens.get(i)) && "(".equals(tokens.get(i + 1))) {
                return true;
            }
        }
        return false;
    }

    private static void add(List<SqlAuditIssue> issues, String code, String name, String level,
                            String message, String suggestion) {
        issues.add(new SqlAuditIssue(code, name, level, message, suggestion));
    }

    private static SqlAuditReport build(String sqlType, List<SqlAuditIssue> issues) {
        SqlAuditReport report = new SqlAuditReport();
        int block = 0;
        int warn = 0;
        int info = 0;
        boolean highDdl = false;
        for (SqlAuditIssue issue : issues) {
            if (BLOCK.equals(issue.getLevel())) {
                block++;
            } else if (WARN.equals(issue.getLevel())) {
                warn++;
            } else {
                info++;
            }
            if ("DROP_TABLE".equals(issue.getCode()) || "TRUNCATE_TABLE".equals(issue.getCode())
                    || "ALTER_DROP_COLUMN".equals(issue.getCode())) {
                highDdl = true;
            }
        }
        report.setPassed(block == 0);
        report.setSqlType(sqlType);
        report.setBlockCount(block);
        report.setWarnCount(warn);
        report.setInfoCount(info);
        report.setIssues(issues);
        if (block > 0) {
            report.setRiskLevel("HIGH");
        } else if (warn > 0) {
            report.setRiskLevel(highDdl ? "HIGH" : "MEDIUM");
        } else {
            report.setRiskLevel("LOW");
        }
        return report;
    }

    private static final class ScanResult {
        final List<String> tokens = new ArrayList<String>();
        boolean multiStatement;
        boolean unclosed;
    }

    private static ScanResult scan(String sql) {
        ScanResult result = new ScanResult();
        int n = sql.length();
        int i = 0;
        boolean semicolonSeen = false;
        while (i < n) {
            char c = sql.charAt(i);
            if (Character.isWhitespace(c)) {
                i++;
                continue;
            }
            if (c == '-' && i + 1 < n && sql.charAt(i + 1) == '-') {
                i += 2;
                while (i < n && sql.charAt(i) != '\n' && sql.charAt(i) != '\r') {
                    i++;
                }
                continue;
            }
            if (c == '#') {
                i++;
                while (i < n && sql.charAt(i) != '\n' && sql.charAt(i) != '\r') {
                    i++;
                }
                continue;
            }
            if (c == '/' && i + 1 < n && sql.charAt(i + 1) == '*') {
                int end = sql.indexOf("*/", i + 2);
                if (end < 0) {
                    result.unclosed = true;
                    break;
                }
                i = end + 2;
                continue;
            }
            if (c == ';') {
                if (semicolonSeen) {
                    result.multiStatement = true;
                }
                semicolonSeen = true;
                i++;
                continue;
            }
            if (semicolonSeen) {
                result.multiStatement = true;
            }
            if (c == '\'' || c == '"' || c == '`') {
                char quote = c;
                i++;
                boolean closed = false;
                while (i < n) {
                    char q = sql.charAt(i);
                    if (q == '\\' && quote != '`') {
                        i += 2;
                        continue;
                    }
                    if (q == quote) {
                        if (i + 1 < n && sql.charAt(i + 1) == quote) {
                            i += 2;
                            continue;
                        }
                        closed = true;
                        i++;
                        break;
                    }
                    i++;
                }
                if (!closed) {
                    result.unclosed = true;
                    break;
                }
                result.tokens.add("__LITERAL__");
                continue;
            }
            if (c == '$') {
                int tagEnd = dollarTagEnd(sql, i);
                if (tagEnd > 0) {
                    String tag = sql.substring(i, tagEnd);
                    int close = sql.indexOf(tag, tagEnd);
                    if (close < 0) {
                        result.unclosed = true;
                        break;
                    }
                    i = close + tag.length();
                    result.tokens.add("__LITERAL__");
                    continue;
                }
            }
            if (Character.isLetterOrDigit(c) || c == '_' || c == '$' || c == '#') {
                int start = i;
                while (i < n) {
                    char q = sql.charAt(i);
                    if (Character.isLetterOrDigit(q) || q == '_' || q == '$' || q == '#') {
                        i++;
                    } else {
                        break;
                    }
                }
                result.tokens.add(sql.substring(start, i).toUpperCase(Locale.ROOT));
                continue;
            }
            result.tokens.add(String.valueOf(c));
            i++;
        }
        return result;
    }

    private static int dollarTagEnd(String sql, int start) {
        int j = start + 1;
        while (j < sql.length()) {
            char c = sql.charAt(j);
            if (c == '$') {
                return j + 1;
            }
            if (!(Character.isLetterOrDigit(c) || c == '_')) {
                return -1;
            }
            j++;
        }
        return -1;
    }
}
