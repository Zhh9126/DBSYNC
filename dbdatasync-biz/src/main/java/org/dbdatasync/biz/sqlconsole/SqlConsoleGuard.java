package org.dbdatasync.biz.sqlconsole;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * SQL 控制台只读守卫（Wave32）。
 * 仅放行单条 SELECT / WITH / SHOW / DESC / DESCRIBE / EXPLAIN 查询，拒绝写操作、
 * 多语句、SELECT INTO、加锁查询、高风险函数与可执行注释。
 */
public final class SqlConsoleGuard {

    private static final Set<String> ALLOWED_FIRST = new HashSet<String>(Arrays.asList(
            "SELECT", "WITH", "SHOW", "DESC", "DESCRIBE", "EXPLAIN"));

    private static final Set<String> FORBIDDEN_TOKENS = new HashSet<String>(Arrays.asList(
            "INSERT", "UPDATE", "DELETE", "MERGE", "TRUNCATE", "DROP", "ALTER", "CREATE", "RENAME",
            "GRANT", "REVOKE", "EXEC", "EXECUTE", "CALL", "LOCK", "UNLOCK", "COPY",
            "ATTACH", "DETACH", "PRAGMA", "VACUUM", "REINDEX", "ANALYZE",
            "INTO", "OUTFILE", "DUMPFILE", "HANDLER", "PREPARE", "DEALLOCATE",
            "DISCARD", "FLUSH", "KILL", "SHUTDOWN", "DO"));

    private static final Set<String> DANGEROUS_FUNCTIONS = new HashSet<String>(Arrays.asList(
            "SLEEP", "BENCHMARK", "PG_SLEEP", "LOAD_FILE", "DBMS_LOCK", "UTL_HTTP", "UTL_FILE",
            "XP_CMDSHELL", "XP_REGREAD", "SYS_EXEC"));

    private SqlConsoleGuard() {
    }

    /**
     * 校验 SQL 是否为允许的只读查询。
     *
     * @param sql 待校验 SQL
     * @return null 表示合法；否则返回拒绝原因
     */
    public static String check(String sql) {
        if (sql == null || sql.trim().isEmpty()) {
            return "SQL 不能为空";
        }
        List<String> tokens = new ArrayList<String>();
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
            if (c == '/' && i + 1 < n && sql.charAt(i + 1) == '*') {
                if (i + 2 < n && sql.charAt(i + 2) == '!') {
                    return "不支持 MySQL 可执行版本注释（/*! ... */）";
                }
                int end = sql.indexOf("*/", i + 2);
                if (end < 0) {
                    return "块注释未闭合";
                }
                i = end + 2;
                continue;
            }
            if (c == ';') {
                if (semicolonSeen) {
                    return "仅支持单条只读语句，禁止多语句执行";
                }
                semicolonSeen = true;
                i++;
                continue;
            }
            if (semicolonSeen) {
                return "仅支持单条只读语句，禁止多语句执行";
            }
            if (c == '\'' || c == '"' || c == '`') {
                char quote = c;
                i++;
                boolean closed = false;
                while (i < n) {
                    char q = sql.charAt(i);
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
                    return "SQL 字符串或引号未闭合";
                }
                tokens.add("__LITERAL__");
                continue;
            }
            if (c == '$') {
                int tagEnd = dollarTagEnd(sql, i);
                if (tagEnd > 0) {
                    String tag = sql.substring(i, tagEnd);
                    int close = sql.indexOf(tag, tagEnd);
                    if (close < 0) {
                        return "SQL $ 引号未闭合";
                    }
                    i = close + tag.length();
                    tokens.add("__LITERAL__");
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
                tokens.add(sql.substring(start, i).toUpperCase(Locale.ROOT));
                continue;
            }
            tokens.add(String.valueOf(c));
            i++;
        }
        if (tokens.isEmpty()) {
            return "SQL 不能为空";
        }
        String first = tokens.get(0);
        if (!ALLOWED_FIRST.contains(first)) {
            return "仅支持只读查询（SELECT/WITH/SHOW/DESC/DESCRIBE/EXPLAIN），拒绝执行：" + first;
        }
        if ("EXPLAIN".equals(first) && tokens.size() > 1 && "ANALYZE".equals(tokens.get(1))) {
            return "禁止 EXPLAIN ANALYZE（会真实执行语句）";
        }
        for (int idx = 0; idx < tokens.size(); idx++) {
            String t = tokens.get(idx);
            if ("FOR".equals(t) && idx + 1 < tokens.size()
                    && ("UPDATE".equals(tokens.get(idx + 1)) || "SHARE".equals(tokens.get(idx + 1)))) {
                return "禁止执行加锁查询（FOR UPDATE / FOR SHARE）";
            }
            if ("CREATE".equals(t) && "SHOW".equals(first)) {
                continue;
            }
            if (FORBIDDEN_TOKENS.contains(t)) {
                return "只读查询中不允许出现写操作或敏感关键字：" + t;
            }
            if (idx + 1 < tokens.size() && "(".equals(tokens.get(idx + 1))
                    && DANGEROUS_FUNCTIONS.contains(t)) {
                return "禁止调用高风险函数：" + t;
            }
        }
        return null;
    }

    public static boolean isReadOnlyQuery(String sql) {
        return check(sql) == null;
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
