package org.dbdatasync.biz.sqlconvert;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * SQL 方言智能转换（Wave44-B，对标 NineData 同构异构智能转化）。
 *
 * <p>纯规则引擎：大小写不敏感正则 + 词级替换，无状态、无存储、不接外部模型。
 * 转换前先把单引号字符串字面量提取为占位符（token 保护），避免规则误改字面量内部内容，
 * 转换后按占位符原样还原。
 *
 * <p>支持方言（源/目标同一白名单）：MySQL / PostgreSQL / Oracle / DM；SQL Server 等其他
 * 方言在入参白名单校验时直接拒绝（TOP 语法不支持）；源与目标相同时直接报错。
 *
 * <p>规则集：
 * <ul>
 * <li>分页：目标为 Oracle / DM 时 LIMIT n OFFSET m 与 LIMIT m, n 转为标准
 *     OFFSET m ROWS FETCH NEXT n ROWS ONLY（Oracle 12c+ / DM8+）；MySQL 与 PostgreSQL
 *     互转时 LIMIT/OFFSET 语法通用，保持不变。</li>
 * <li>函数映射（目标方言驱动，词级 \b 替换）：PostgreSQL 目标 IFNULL/ISNULL→COALESCE、
 *     NOW()/SYSDATE()→CURRENT_TIMESTAMP、CURDATE()→CURRENT_DATE、LENGTH(→CHAR_LENGTH(；
 *     Oracle 目标 IFNULL/ISNULL→NVL、NOW()/SYSDATE()→SYSDATE、CURDATE()→TRUNC(SYSDATE)；
 *     DM 目标 IFNULL/ISNULL→NVL。</li>
 * <li>引号标识符：MySQL 源的反引号标识符转 PostgreSQL / Oracle 目标的双引号标识符。</li>
 * <li>不安全自动映射项不动 SQL，仅输出 notes 提示人工确认：AUTO_INCREMENT（PG 用
 *     SERIAL/IDENTITY 列属性）、TYPE 关键字、SUBSTRING_INDEX。</li>
 * </ul>
 *
 * <p>输出：{convertedSql, sourceType, targetType, changes:[{rule, from, to, count}],
 * notes:[提示项], convertedAt}；每条规则记录替换次数，count=0 不进 changes。
 *
 * <p>已知局限：不剥离 SQL 注释（注释内含单引号可能影响字面量切分）；函数映射不校验
 * 参数个数与语义（CONCAT 多参→|| 未做）；ISNULL 在 MySQL 中为布尔判断函数，按任务口径
 * 与 IFNULL 一并映射为 NVL/COALESCE，语义差异请结合 notes 人工确认。
 */
@Component("sqlConvertService")
public class SqlConvertService {

    private static final int MAX_SQL_LENGTH = 100000;

    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private static final Map<String, String> SUPPORTED_DIALECTS = new HashMap<>();

    static {
        SUPPORTED_DIALECTS.put("mysql", "MySQL");
        SUPPORTED_DIALECTS.put("postgresql", "PostgreSQL");
        SUPPORTED_DIALECTS.put("oracle", "Oracle");
        SUPPORTED_DIALECTS.put("dm", "DM");
    }

    private static final Pattern STRING_LITERAL = Pattern.compile("'[^']*'");
    private static final Pattern LIMIT_OFFSET = Pattern.compile("\\blimit\\s+(\\d+)\\s+offset\\s+(\\d+)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern LIMIT_COMMA = Pattern.compile("\\blimit\\s+(\\d+)\\s*,\\s*(\\d+)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern BACKTICK_IDENT = Pattern.compile("`([^`]+)`");
    private static final Pattern AUTO_INCREMENT = Pattern.compile("\\bauto_increment\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern TYPE_OPTION = Pattern.compile("\\btype\\s*=", Pattern.CASE_INSENSITIVE);
    private static final Pattern SUBSTRING_INDEX_CALL = Pattern.compile("\\bsubstring_index\\s*\\(", Pattern.CASE_INSENSITIVE);

    private static final List<FunctionRule> PG_FUNCTION_RULES = Collections.unmodifiableList(Arrays.asList(
            new FunctionRule("\\bIFNULL\\b", "IFNULL", "COALESCE"),
            new FunctionRule("\\bISNULL\\b", "ISNULL", "COALESCE"),
            new FunctionRule("\\bNOW\\s*\\(\\s*\\)", "NOW()", "CURRENT_TIMESTAMP"),
            new FunctionRule("\\bSYSDATE\\s*\\(\\s*\\)", "SYSDATE()", "CURRENT_TIMESTAMP"),
            new FunctionRule("\\bCURDATE\\s*\\(\\s*\\)", "CURDATE()", "CURRENT_DATE"),
            new FunctionRule("\\bLENGTH\\s*\\(", "LENGTH(", "CHAR_LENGTH(")
    ));

    private static final List<FunctionRule> ORACLE_FUNCTION_RULES = Collections.unmodifiableList(Arrays.asList(
            new FunctionRule("\\bIFNULL\\b", "IFNULL", "NVL"),
            new FunctionRule("\\bISNULL\\b", "ISNULL", "NVL"),
            new FunctionRule("\\bNOW\\s*\\(\\s*\\)", "NOW()", "SYSDATE"),
            new FunctionRule("\\bSYSDATE\\s*\\(\\s*\\)", "SYSDATE()", "SYSDATE"),
            new FunctionRule("\\bCURDATE\\s*\\(\\s*\\)", "CURDATE()", "TRUNC(SYSDATE)")
    ));

    private static final List<FunctionRule> DM_FUNCTION_RULES = Collections.unmodifiableList(Arrays.asList(
            new FunctionRule("\\bIFNULL\\b", "IFNULL", "NVL"),
            new FunctionRule("\\bISNULL\\b", "ISNULL", "NVL")
    ));

    /**
     * 规则引擎转换入口：入参 sql（必填，≤{@value #MAX_SQL_LENGTH} 字符）、
     * sourceType / targetType（MySQL/PostgreSQL/Oracle/DM，大小写不敏感）。
     * 入参非法（空 SQL / 超长 / 方言不在白名单 / 源与目标相同）抛 IllegalArgumentException。
     */
    public JSONObject convert(Map<String, String> params) {
        Map<String, String> safe = params == null ? Collections.<String, String>emptyMap() : params;
        String source = normalizeDialect(safe.get("sourceType"), "sourceType");
        String target = normalizeDialect(safe.get("targetType"), "targetType");
        if (source.equals(target)) {
            throw new IllegalArgumentException("源与目标方言相同");
        }
        String sql = safe.get("sql");
        if (sql == null || sql.trim().isEmpty()) {
            throw new IllegalArgumentException("SQL 不能为空");
        }
        if (sql.length() > MAX_SQL_LENGTH) {
            throw new IllegalArgumentException("SQL 过长（超过 " + MAX_SQL_LENGTH + " 字符）");
        }

        LiteralGuard guard = LiteralGuard.extract(sql);
        String work = guard.masked;
        List<JSONObject> changes = new ArrayList<>();
        List<String> notes = new ArrayList<>();

        work = applyPagination(work, target, changes, notes);
        work = applyFunctionRules(work, target, changes);
        work = applyBacktickIdentifiers(work, source, target, changes);
        collectManualNotes(work, target, notes);

        JSONArray changeArr = new JSONArray();
        changeArr.addAll(changes);
        JSONArray noteArr = new JSONArray();
        noteArr.addAll(notes);

        JSONObject result = new JSONObject();
        result.put("convertedSql", guard.restore(work));
        result.put("sourceType", source);
        result.put("targetType", target);
        result.put("changes", changeArr);
        result.put("notes", noteArr);
        result.put("convertedAt", LocalDateTime.now().format(TIME_FORMAT));
        return result;
    }

    private static String applyPagination(String work, String target, List<JSONObject> changes, List<String> notes) {
        if (!"Oracle".equals(target) && !"DM".equals(target)) {
            return work;
        }
        int[] offsetCount = new int[1];
        work = replaceCount(work, LIMIT_OFFSET,
                m -> "OFFSET " + m.group(2) + " ROWS FETCH NEXT " + m.group(1) + " ROWS ONLY", offsetCount);
        if (offsetCount[0] > 0) {
            changes.add(change("pagination", "LIMIT n OFFSET m", "OFFSET m ROWS FETCH NEXT n ROWS ONLY", offsetCount[0]));
        }
        int[] commaCount = new int[1];
        work = replaceCount(work, LIMIT_COMMA,
                m -> "OFFSET " + m.group(1) + " ROWS FETCH NEXT " + m.group(2) + " ROWS ONLY", commaCount);
        if (commaCount[0] > 0) {
            changes.add(change("pagination", "LIMIT m, n", "OFFSET m ROWS FETCH NEXT n ROWS ONLY", commaCount[0]));
        }
        if (offsetCount[0] + commaCount[0] > 0) {
            notes.add("分页已转换为标准 OFFSET ... FETCH 语法，需目标库较新版本支持（Oracle 12c+ / DM8+），请确认版本");
        }
        return work;
    }

    private static String applyFunctionRules(String work, String target, List<JSONObject> changes) {
        List<FunctionRule> rules;
        if ("PostgreSQL".equals(target)) {
            rules = PG_FUNCTION_RULES;
        } else if ("Oracle".equals(target)) {
            rules = ORACLE_FUNCTION_RULES;
        } else if ("DM".equals(target)) {
            rules = DM_FUNCTION_RULES;
        } else {
            return work;
        }
        for (FunctionRule rule : rules) {
            int[] counter = new int[1];
            work = replaceCount(work, rule.pattern, m -> rule.to, counter);
            if (counter[0] > 0) {
                changes.add(change("functionMapping", rule.from, rule.to, counter[0]));
            }
        }
        return work;
    }

    private static String applyBacktickIdentifiers(String work, String source, String target, List<JSONObject> changes) {
        if (!"MySQL".equals(source) || (!"PostgreSQL".equals(target) && !"Oracle".equals(target))) {
            return work;
        }
        int[] counter = new int[1];
        work = replaceCount(work, BACKTICK_IDENT, m -> "\"" + m.group(1) + "\"", counter);
        if (counter[0] > 0) {
            changes.add(change("quoteIdentifier", "`标识符`", "\"标识符\"", counter[0]));
        }
        return work;
    }

    private static void collectManualNotes(String work, String target, List<String> notes) {
        if (AUTO_INCREMENT.matcher(work).find()) {
            if ("PostgreSQL".equals(target)) {
                notes.add("检测到 AUTO_INCREMENT：SQL 语句层不转换，PostgreSQL 使用 SERIAL / IDENTITY 列属性，请人工确认建表语句");
            } else if ("Oracle".equals(target)) {
                notes.add("检测到 AUTO_INCREMENT：SQL 语句层不转换，Oracle 使用 IDENTITY 列属性（12c+）或序列，请人工确认建表语句");
            } else if ("DM".equals(target)) {
                notes.add("检测到 AUTO_INCREMENT：SQL 语句层不转换，DM 使用 IDENTITY 列属性，请人工确认建表语句");
            }
        }
        if (TYPE_OPTION.matcher(work).find()) {
            notes.add("检测到 TYPE 关键字（MySQL 表选项 / 类型语法）：不做深度转换，请人工确认");
        }
        if (!"MySQL".equals(target) && SUBSTRING_INDEX_CALL.matcher(work).find()) {
            notes.add("检测到 SUBSTRING_INDEX 函数：" + target + " 无直接等价函数，请人工改写（如 PostgreSQL 可用 split_part）");
        }
    }

    private static String normalizeDialect(String raw, String field) {
        if (raw == null || raw.trim().isEmpty()) {
            throw new IllegalArgumentException("参数 " + field + " 不能为空（仅支持 MySQL/PostgreSQL/Oracle/DM）");
        }
        String normalized = SUPPORTED_DIALECTS.get(raw.trim().toLowerCase(Locale.ROOT));
        if (normalized == null) {
            throw new IllegalArgumentException("不支持的 SQL 方言：" + raw.trim() + "（仅支持 MySQL/PostgreSQL/Oracle/DM）");
        }
        return normalized;
    }

    private static JSONObject change(String rule, String from, String to, int count) {
        JSONObject c = new JSONObject();
        c.put("rule", rule);
        c.put("from", from);
        c.put("to", to);
        c.put("count", count);
        return c;
    }

    /** 计数替换：返回替换后文本，替换次数写入 counter[0]（0 表示未命中）。 */
    private static String replaceCount(String sql, Pattern pattern, MatchReplacer replacer, int[] counter) {
        Matcher m = pattern.matcher(sql);
        if (!m.find()) {
            counter[0] = 0;
            return sql;
        }
        StringBuffer sb = new StringBuffer();
        int count = 0;
        do {
            count++;
            m.appendReplacement(sb, Matcher.quoteReplacement(replacer.replacement(m)));
        } while (m.find());
        m.appendTail(sb);
        counter[0] = count;
        return sb.toString();
    }

    @FunctionalInterface
    private interface MatchReplacer {
        String replacement(Matcher m);
    }

    private static final class FunctionRule {
        private final Pattern pattern;
        private final String from;
        private final String to;

        private FunctionRule(String regex, String from, String to) {
            this.pattern = Pattern.compile(regex, Pattern.CASE_INSENSITIVE);
            this.from = from;
            this.to = to;
        }
    }

    /**
     * 单引号字符串字面量 token 保护：extract 时把 '...' 字面量依序替换为占位符
     * __LIT_n__（原文已含该前缀时自动加长前缀避免冲突），restore 恒等还原。
     */
    private static final class LiteralGuard {

        private final String masked;
        private final List<String> literals;
        private final Pattern tokenPattern;

        private LiteralGuard(String masked, List<String> literals, Pattern tokenPattern) {
            this.masked = masked;
            this.literals = literals;
            this.tokenPattern = tokenPattern;
        }

        static LiteralGuard extract(String sql) {
            String prefix = "__LIT_";
            while (sql.contains(prefix)) {
                prefix = "_" + prefix;
            }
            List<String> literals = new ArrayList<>();
            Matcher m = STRING_LITERAL.matcher(sql);
            StringBuilder sb = new StringBuilder();
            int last = 0;
            while (m.find()) {
                literals.add(m.group());
                sb.append(sql, last, m.start()).append(prefix).append(literals.size() - 1).append("__");
                last = m.end();
            }
            sb.append(sql, last, sql.length());
            Pattern tokenPattern = Pattern.compile(Pattern.quote(prefix) + "(\\d+)__");
            return new LiteralGuard(sb.toString(), literals, tokenPattern);
        }

        String restore(String work) {
            Matcher m = tokenPattern.matcher(work);
            StringBuffer sb = new StringBuffer();
            while (m.find()) {
                int idx = Integer.parseInt(m.group(1));
                String literal = idx >= 0 && idx < literals.size() ? literals.get(idx) : m.group();
                m.appendReplacement(sb, Matcher.quoteReplacement(literal));
            }
            m.appendTail(sb);
            return sb.toString();
        }
    }
}
