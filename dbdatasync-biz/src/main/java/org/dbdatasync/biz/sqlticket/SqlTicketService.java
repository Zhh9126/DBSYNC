package org.dbdatasync.biz.sqlticket;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import org.dbdatasync.biz.auditlog.OperationRecorder;
import org.dbdatasync.biz.dblink.DbLinkConnectionSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.Statement;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * SQL 工单服务（Wave33）：提交预审 → 审批/驳回 → 执行 → 留痕。
 * 状态机：PENDING → APPROVED → EXECUTED / FAILED（FAILED 可重试）；PENDING/APPROVED/FAILED 可取消。
 */
@Component("sqlTicketService")
public class SqlTicketService {

    public static final String STATUS_PENDING = "PENDING";
    public static final String STATUS_APPROVED = "APPROVED";
    public static final String STATUS_REJECTED = "REJECTED";
    public static final String STATUS_EXECUTED = "EXECUTED";
    public static final String STATUS_FAILED = "FAILED";
    public static final String STATUS_CANCELLED = "CANCELLED";

    private static final int MAX_SQL_LENGTH = 20000;
    private static final int MAX_COMMENT_LENGTH = 500;
    private static final int QUERY_TIMEOUT_SECONDS = 60;
    private static final int QUERY_COUNT_LIMIT = 1000;
    private static final int SNAPSHOT_TIMEOUT_SECONDS = 30;
    private static final int SNAPSHOT_ROW_LIMIT = 500;

    private static final String IDENT_PATTERN =
            "(?:`[^`]+`|\\[[^\\]]+\\]|\"[^\"]+\"|[A-Za-z_][\\w$]*)(?:\\s*\\.\\s*(?:`[^`]+`|\\[[^\\]]+\\]|\"[^\"]+\"|[A-Za-z_][\\w$]*))?";
    private static final Pattern UPDATE_PATTERN =
            Pattern.compile("(?is)^\\s*UPDATE\\s+(" + IDENT_PATTERN + ")\\s+SET\\s+(.+)$");
    private static final Pattern DELETE_PATTERN =
            Pattern.compile("(?is)^\\s*DELETE\\s+FROM\\s+(" + IDENT_PATTERN + ")\\s+(.+)$");
    private static final Pattern ASSIGN_PATTERN =
            Pattern.compile("(?is)^\\s*(" + IDENT_PATTERN + ")\\s*=\\s*.+$");
    private static final Pattern ROLLBACK_NUMBER_PATTERN =
            Pattern.compile("-?\\d+(?:\\.\\d+)?(?:[eE][+-]?\\d+)?");

    private final DbLinkConnectionSource connectionSource;
    private final SqlTicketStore store;
    private final Path snapshotDir;
    private final SqlAuditService auditService = new SqlAuditService();
    private final Object lock = new Object();
    private static final Logger logger = LoggerFactory.getLogger(SqlTicketService.class);

    /** Wave49-B：回滚执行审计记录器（可选注入，未注入时跳过审计写入）。 */
    private OperationRecorder operationRecorder;

    @Autowired(required = false)
    public void setOperationRecorder(OperationRecorder operationRecorder) {
        this.operationRecorder = operationRecorder;
    }

    @Autowired
    public SqlTicketService(DbLinkConnectionSource connectionSource,
                            @Value("${dbdatasync.sqlTicket.storePath:data/sql-tickets.json}") String storePath,
                            @Value("${dbdatasync.sqlTicket.snapshotPath:data/sql-snapshots}") String snapshotPath) {
        this.connectionSource = connectionSource;
        this.store = new SqlTicketStore(storePath);
        String p = snapshotPath == null || snapshotPath.trim().isEmpty()
                ? "data/sql-snapshots" : snapshotPath.trim();
        this.snapshotDir = Paths.get(p).toAbsolutePath().normalize();
    }

    public SqlTicketService(DbLinkConnectionSource connectionSource, String storePath) {
        this(connectionSource, storePath, "data/sql-snapshots");
    }

    public SqlAuditReport audit(String sql) {
        return auditService.audit(sql);
    }

    public SqlTicket submit(String title, String connectorId, String connectorName, String database,
                            String sql, String submitter, boolean canOperate) {
        requireOperate(canOperate);
        String cleanTitle = trimToNull(title);
        String cleanConnector = trimToNull(connectorId);
        if (cleanTitle == null) {
            throw new IllegalArgumentException("工单标题不能为空");
        }
        if (cleanTitle.length() > 100) {
            throw new IllegalArgumentException("工单标题不能超过 100 个字符");
        }
        if (cleanConnector == null) {
            throw new IllegalArgumentException("请选择数据源");
        }
        if (sql == null || sql.trim().isEmpty()) {
            throw new IllegalArgumentException("SQL 不能为空");
        }
        if (sql.length() > MAX_SQL_LENGTH) {
            throw new IllegalArgumentException("SQL 长度不能超过 " + MAX_SQL_LENGTH + " 字符");
        }
        SqlAuditReport report = auditService.audit(sql);
        if (!report.isPassed()) {
            throw new IllegalArgumentException("SQL 审核未通过，存在 " + report.getBlockCount()
                    + " 个阻断问题，请修正后再提交");
        }
        String submitterName = trimToNull(submitter) == null ? "unknown" : submitter.trim();
        synchronized (lock) {
            List<SqlTicket> all = store.load();
            String now = now();
            SqlTicket ticket = new SqlTicket();
            ticket.setId(nextId(all));
            ticket.setTitle(cleanTitle);
            ticket.setConnectorId(cleanConnector);
            ticket.setConnectorName(trimToNull(connectorName));
            ticket.setDatabase(trimToNull(database));
            ticket.setSqlText(sql.trim());
            ticket.setSqlType(report.getSqlType());
            ticket.setRiskLevel(report.getRiskLevel());
            ticket.setStatus(STATUS_PENDING);
            ticket.setSubmitter(submitterName);
            ticket.setCreatedAt(now);
            ticket.setUpdatedAt(now);
            ticket.setIssues(report.getIssues());
            all.add(ticket);
            store.save(all);
            return ticket;
        }
    }

    public List<SqlTicket> list(String status, String keyword) {
        List<SqlTicket> all = store.load();
        String statusFilter = trimToNull(status);
        String kw = keyword == null ? "" : keyword.trim().toLowerCase(Locale.ROOT);
        List<SqlTicket> result = new ArrayList<SqlTicket>();
        for (SqlTicket ticket : all) {
            if (statusFilter != null && !statusFilter.equals(ticket.getStatus())) {
                continue;
            }
            if (!kw.isEmpty()) {
                String haystack = (safe(ticket.getTitle()) + " " + safe(ticket.getConnectorName()) + " "
                        + safe(ticket.getSubmitter()) + " " + safe(ticket.getSqlText())).toLowerCase(Locale.ROOT);
                if (!haystack.contains(kw)) {
                    continue;
                }
            }
            result.add(ticket);
        }
        result.sort(new Comparator<SqlTicket>() {
            @Override
            public int compare(SqlTicket a, SqlTicket b) {
                int byTime = safe(b.getCreatedAt()).compareTo(safe(a.getCreatedAt()));
                if (byTime != 0) {
                    return byTime;
                }
                return safe(b.getId()).compareTo(safe(a.getId()));
            }
        });
        return result;
    }

    public SqlTicket get(String id) {
        return find(store.load(), id);
    }

    public SqlTicket approve(String id, String reviewer, String comment, boolean canApprove) {
        requireOperate(canApprove);
        String operator = normalizeOperator(reviewer);
        synchronized (lock) {
            List<SqlTicket> all = store.load();
            SqlTicket ticket = find(all, id);
            if (!STATUS_PENDING.equals(ticket.getStatus())) {
                throw new IllegalStateException("仅待审批工单可以审批，当前状态：" + ticket.getStatus());
            }
            ticket.setStatus(STATUS_APPROVED);
            ticket.setReviewer(operator);
            ticket.setReviewComment(truncate(trimToNull(comment), MAX_COMMENT_LENGTH));
            ticket.setReviewedAt(now());
            ticket.setUpdatedAt(ticket.getReviewedAt());
            ticket.setSelfApproved(operator.equals(ticket.getSubmitter()));
            store.save(all);
            return ticket;
        }
    }

    public SqlTicket reject(String id, String reviewer, String comment, boolean canApprove) {
        requireOperate(canApprove);
        String operator = normalizeOperator(reviewer);
        synchronized (lock) {
            List<SqlTicket> all = store.load();
            SqlTicket ticket = find(all, id);
            if (!STATUS_PENDING.equals(ticket.getStatus())) {
                throw new IllegalStateException("仅待审批工单可以驳回，当前状态：" + ticket.getStatus());
            }
            ticket.setStatus(STATUS_REJECTED);
            ticket.setReviewer(operator);
            ticket.setReviewComment(truncate(trimToNull(comment), MAX_COMMENT_LENGTH));
            ticket.setReviewedAt(now());
            ticket.setUpdatedAt(ticket.getReviewedAt());
            store.save(all);
            return ticket;
        }
    }

    public SqlTicket execute(String id, String executor, boolean canExecute) {
        requireOperate(canExecute);
        String operator = normalizeOperator(executor);
        synchronized (lock) {
            List<SqlTicket> all = store.load();
            SqlTicket ticket = find(all, id);
            if (!STATUS_APPROVED.equals(ticket.getStatus()) && !STATUS_FAILED.equals(ticket.getStatus())) {
                throw new IllegalStateException("仅已通过审批或执行失败的工单可以执行，当前状态：" + ticket.getStatus());
            }
            SqlAuditReport report = auditService.audit(ticket.getSqlText());
            String message;
            if (!report.isPassed()) {
                ticket.setStatus(STATUS_FAILED);
                ticket.setExecuteSuccess(false);
                message = "执行前复审未通过（阻断项 " + report.getBlockCount() + " 个），未执行 SQL";
            } else {
                try {
                    message = executeOnTarget(ticket.getId(), ticket.getConnectorId(), ticket.getSqlText());
                    ticket.setStatus(STATUS_EXECUTED);
                    ticket.setExecuteSuccess(true);
                } catch (Exception e) {
                    message = "执行失败：" + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
                    ticket.setStatus(STATUS_FAILED);
                    ticket.setExecuteSuccess(false);
                }
            }
            ticket.setExecutor(operator);
            ticket.setExecutedAt(now());
            ticket.setUpdatedAt(ticket.getExecutedAt());
            ticket.setExecuteMessage(truncate(message, MAX_COMMENT_LENGTH));
            store.save(all);
            return ticket;
        }
    }

    /**
     * 批量执行工单（Wave41-C）：ids 逗号分隔，逐单复用 {@link #execute(String, String, boolean)}，
     * 单个工单失败不中断后续，逐条返回 {id, success, message}。
     */
    public List<JSONObject> executeBatch(String ids, String operator, boolean canOperate) {
        requireOperate(canOperate);
        List<String> targets = splitIds(ids);
        if (targets.isEmpty()) {
            throw new IllegalArgumentException("请选择要执行的工单");
        }
        List<JSONObject> results = new ArrayList<JSONObject>();
        for (String id : targets) {
            JSONObject item = new JSONObject();
            item.put("id", id);
            try {
                SqlTicket ticket = execute(id, operator, canOperate);
                if (STATUS_EXECUTED.equals(ticket.getStatus())) {
                    item.put("success", true);
                    item.put("message", "已执行");
                } else {
                    item.put("success", false);
                    item.put("message", ticket.getExecuteMessage() == null ? "执行失败" : ticket.getExecuteMessage());
                }
            } catch (Exception e) {
                item.put("success", false);
                item.put("message", e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
            }
            results.add(item);
        }
        return results;
    }

    private static List<String> splitIds(String ids) {
        List<String> targets = new ArrayList<String>();
        if (ids == null) {
            return targets;
        }
        for (String part : ids.split(",")) {
            String trimmed = part.trim();
            if (!trimmed.isEmpty()) {
                targets.add(trimmed);
            }
        }
        return targets;
    }

    /**
     * 回滚预览（Wave45-B）：对工单中的 UPDATE / DELETE 语句静态生成回滚模板（不执行、不查数据）。
     * 只读预览，不校验 canOperate（只读角色也可查看）；UPDATE 生成反向 UPDATE（SET 列以 :old_列 占位）
     * 与前置快照 SELECT，DELETE 生成前置快照 SELECT 与 INSERT 模板；其余语句或解析失败的语句以 note 说明，
     * 单条解析异常不中断整体预览。
     */
    public JSONObject buildRollback(String ticketId) {
        return buildRollback(ticketId, false);
    }

    public JSONObject buildRollback(String ticketId, boolean canOperate) {
        SqlTicket ticket = get(ticketId);
        JSONObject result = new JSONObject();
        result.put("ticketId", ticket.getId());
        result.put("ticketStatus", ticket.getStatus());
        List<JSONObject> items = new ArrayList<JSONObject>();
        List<String> statements = splitStatements(ticket.getSqlText());
        for (int i = 0; i < statements.size(); i++) {
            items.add(buildRollbackItem(i + 1, statements.get(i)));
        }
        result.put("items", items);
        result.put("generatedAt", now());
        return result;
    }

    private static JSONObject buildRollbackItem(int index, String statement) {
        JSONObject item = new JSONObject();
        item.put("index", index);
        item.put("statement", statement);
        String type = statementType(statement);
        item.put("type", type);
        try {
            if ("UPDATE".equals(type)) {
                buildUpdateRollback(item, statement);
            } else if ("DELETE".equals(type)) {
                buildDeleteRollback(item, statement);
            } else {
                item.put("note", skipNote(type));
            }
        } catch (Exception e) {
            item.put("note", "无法解析，人工编写回滚语句（" + safe(e.getMessage()) + "）");
        }
        return item;
    }

    private static void buildUpdateRollback(JSONObject item, String statement) {
        Matcher matcher = UPDATE_PATTERN.matcher(stripLeadingComments(statement));
        if (!matcher.find()) {
            throw new IllegalArgumentException("无法识别 UPDATE 的表名与 SET 子句");
        }
        String table = cleanIdentifier(matcher.group(1));
        String rest = matcher.group(2);
        int whereIndex = findTopLevelKeyword(rest, "WHERE");
        if (whereIndex < 0) {
            throw new IllegalArgumentException("UPDATE 缺少顶层 WHERE 条件，无法定位受影响行");
        }
        String setClause = rest.substring(0, whereIndex).trim();
        String whereClause = rest.substring(whereIndex + 5).trim();
        List<String> sets = new ArrayList<String>();
        for (String assignment : splitTopLevel(setClause, ',')) {
            String column = parseAssignColumn(assignment);
            sets.add(column + " = :old_" + column);
        }
        if (sets.isEmpty()) {
            throw new IllegalArgumentException("SET 子句为空");
        }
        item.put("rollbackSql", "UPDATE " + table + " SET " + String.join(", ", sets)
                + " WHERE " + whereClause);
        item.put("snapshotSql", "SELECT * FROM " + table + " WHERE " + whereClause);
        item.put("note", "模板语句：执行前先用快照语句保存受影响行，再用快照值替换 :old_ 前缀占位符后执行回滚");
    }

    private static void buildDeleteRollback(JSONObject item, String statement) {
        Matcher matcher = DELETE_PATTERN.matcher(stripLeadingComments(statement));
        if (!matcher.find()) {
            throw new IllegalArgumentException("无法识别 DELETE FROM 的表名");
        }
        String table = cleanIdentifier(matcher.group(1));
        String rest = matcher.group(2);
        int whereIndex = findTopLevelKeyword(rest, "WHERE");
        if (whereIndex < 0) {
            throw new IllegalArgumentException("DELETE 缺少顶层 WHERE 条件，无法定位受影响行");
        }
        String whereClause = rest.substring(whereIndex + 5).trim();
        item.put("rollbackSql", "INSERT INTO " + table + " /* 列清单与值取自快照 */ VALUES (?)");
        item.put("snapshotSql", "SELECT * FROM " + table + " WHERE " + whereClause);
        item.put("note", "模板语句：执行前先用快照语句保存受影响行，再按快照列改写 INSERT 的列清单与 VALUES 值");
    }

    private static String parseAssignColumn(String assignment) {
        Matcher matcher = ASSIGN_PATTERN.matcher(assignment);
        if (!matcher.find()) {
            throw new IllegalArgumentException("无法解析 SET 赋值列：" + assignment.trim());
        }
        String column = cleanIdentifier(matcher.group(1));
        int dot = column.lastIndexOf('.');
        if (dot >= 0) {
            column = column.substring(dot + 1).trim();
        }
        if (column.isEmpty()) {
            throw new IllegalArgumentException("无法解析 SET 赋值列：" + assignment.trim());
        }
        return column;
    }

    private static String statementType(String statement) {
        String s = stripLeadingComments(statement);
        int i = 0;
        while (i < s.length() && Character.isLetter(s.charAt(i))) {
            i++;
        }
        return s.substring(0, i).toUpperCase(Locale.ROOT);
    }

    private static String skipNote(String type) {
        if (type.isEmpty()) {
            return "空语句或仅注释，已跳过";
        }
        if ("SELECT".equals(type)) {
            return "SELECT 查询语句不产生数据变更，无需回滚";
        }
        if ("INSERT".equals(type)) {
            return "INSERT 新增语句的回滚需按主键删除，人工编写";
        }
        if ("MERGE".equals(type)) {
            return "MERGE 语句无法静态生成回滚，人工编写";
        }
        return type + " 语句无法静态生成回滚，人工编写";
    }

    private static List<String> splitStatements(String sql) {
        List<String> statements = new ArrayList<String>();
        if (sql == null) {
            return statements;
        }
        StringBuilder current = new StringBuilder();
        char quote = 0;
        boolean lineComment = false;
        boolean blockComment = false;
        for (int i = 0; i < sql.length(); i++) {
            char c = sql.charAt(i);
            char next = i + 1 < sql.length() ? sql.charAt(i + 1) : 0;
            if (lineComment) {
                current.append(c);
                if (c == '\n' || c == '\r') {
                    lineComment = false;
                }
                continue;
            }
            if (blockComment) {
                current.append(c);
                if (c == '*' && next == '/') {
                    current.append(next);
                    i++;
                    blockComment = false;
                }
                continue;
            }
            if (quote != 0) {
                current.append(c);
                if (c == quote) {
                    if (next == quote) {
                        current.append(next);
                        i++;
                    } else {
                        quote = 0;
                    }
                }
                continue;
            }
            if (c == '-' && next == '-') {
                lineComment = true;
                current.append(c);
                continue;
            }
            if (c == '/' && next == '*') {
                blockComment = true;
                current.append(c);
                continue;
            }
            if (c == '\'' || c == '"' || c == '`') {
                quote = c;
                current.append(c);
                continue;
            }
            if (c == ';') {
                String trimmed = current.toString().trim();
                if (!trimmed.isEmpty()) {
                    statements.add(trimmed);
                }
                current.setLength(0);
                continue;
            }
            current.append(c);
        }
        String tail = current.toString().trim();
        if (!tail.isEmpty()) {
            statements.add(tail);
        }
        return statements;
    }

    private static List<String> splitTopLevel(String text, char separator) {
        List<String> parts = new ArrayList<String>();
        if (text == null) {
            return parts;
        }
        StringBuilder current = new StringBuilder();
        int depth = 0;
        char quote = 0;
        boolean lineComment = false;
        boolean blockComment = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            char next = i + 1 < text.length() ? text.charAt(i + 1) : 0;
            if (lineComment) {
                current.append(c);
                if (c == '\n' || c == '\r') {
                    lineComment = false;
                }
                continue;
            }
            if (blockComment) {
                current.append(c);
                if (c == '*' && next == '/') {
                    current.append(next);
                    i++;
                    blockComment = false;
                }
                continue;
            }
            if (quote != 0) {
                current.append(c);
                if (c == quote) {
                    if (next == quote) {
                        current.append(next);
                        i++;
                    } else {
                        quote = 0;
                    }
                }
                continue;
            }
            if (c == '-' && next == '-') {
                lineComment = true;
                current.append(c);
                continue;
            }
            if (c == '/' && next == '*') {
                blockComment = true;
                current.append(c);
                continue;
            }
            if (c == '\'' || c == '"' || c == '`') {
                quote = c;
                current.append(c);
                continue;
            }
            if (c == '(') {
                depth++;
                current.append(c);
                continue;
            }
            if (c == ')') {
                if (depth > 0) {
                    depth--;
                }
                current.append(c);
                continue;
            }
            if (c == separator && depth == 0) {
                String trimmed = current.toString().trim();
                if (!trimmed.isEmpty()) {
                    parts.add(trimmed);
                }
                current.setLength(0);
                continue;
            }
            current.append(c);
        }
        String tail = current.toString().trim();
        if (!tail.isEmpty()) {
            parts.add(tail);
        }
        return parts;
    }

    private static int findTopLevelKeyword(String text, String keyword) {
        if (text == null) {
            return -1;
        }
        int depth = 0;
        char quote = 0;
        boolean lineComment = false;
        boolean blockComment = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            char next = i + 1 < text.length() ? text.charAt(i + 1) : 0;
            if (lineComment) {
                if (c == '\n' || c == '\r') {
                    lineComment = false;
                }
                continue;
            }
            if (blockComment) {
                if (c == '*' && next == '/') {
                    blockComment = false;
                    i++;
                }
                continue;
            }
            if (quote != 0) {
                if (c == quote) {
                    if (next == quote) {
                        i++;
                    } else {
                        quote = 0;
                    }
                }
                continue;
            }
            if (c == '-' && next == '-') {
                lineComment = true;
                i++;
                continue;
            }
            if (c == '/' && next == '*') {
                blockComment = true;
                i++;
                continue;
            }
            if (c == '\'' || c == '"' || c == '`') {
                quote = c;
                continue;
            }
            if (c == '(') {
                depth++;
                continue;
            }
            if (c == ')') {
                if (depth > 0) {
                    depth--;
                }
                continue;
            }
            if (depth != 0) {
                continue;
            }
            if ((i == 0 || !isWordChar(text.charAt(i - 1)))
                    && text.regionMatches(true, i, keyword, 0, keyword.length())
                    && (i + keyword.length() >= text.length()
                        || !isWordChar(text.charAt(i + keyword.length())))) {
                return i;
            }
        }
        return -1;
    }

    private static boolean isWordChar(char c) {
        return Character.isLetterOrDigit(c) || c == '_' || c == '$';
    }

    private static String cleanIdentifier(String name) {
        String s = name == null ? "" : name.trim();
        if (s.length() >= 2 && s.startsWith("`") && s.endsWith("`")) {
            return s.substring(1, s.length() - 1).trim();
        }
        if (s.length() >= 2 && s.startsWith("[") && s.endsWith("]")) {
            return s.substring(1, s.length() - 1).trim();
        }
        if (s.length() >= 2 && s.startsWith("\"") && s.endsWith("\"")) {
            return s.substring(1, s.length() - 1).trim();
        }
        return s;
    }

    private static String stripLeadingComments(String statement) {
        String s = statement == null ? "" : statement.trim();
        boolean changed = true;
        while (changed) {
            changed = false;
            if (s.startsWith("--")) {
                int nl = s.indexOf('\n');
                int cr = s.indexOf('\r');
                int cut = nl < 0 ? cr : (cr < 0 ? nl : Math.min(nl, cr));
                s = cut < 0 ? "" : s.substring(cut).trim();
                changed = true;
            } else if (s.startsWith("/*")) {
                int end = s.indexOf("*/", 2);
                s = end < 0 ? "" : s.substring(end + 2).trim();
                changed = true;
            }
        }
        return s;
    }

    public SqlTicket cancel(String id, String operator, boolean isAdmin, boolean canOperate) {
        requireOperate(canOperate);
        String current = normalizeOperator(operator);
        synchronized (lock) {
            List<SqlTicket> all = store.load();
            SqlTicket ticket = find(all, id);
            if (!isAdmin && !current.equals(ticket.getSubmitter())) {
                throw new SecurityException("仅提交人本人或管理员可以取消该工单");
            }
            String status = ticket.getStatus();
            if (!STATUS_PENDING.equals(status) && !STATUS_APPROVED.equals(status) && !STATUS_FAILED.equals(status)) {
                throw new IllegalStateException("当前状态不允许取消：" + status);
            }
            ticket.setStatus(STATUS_CANCELLED);
            ticket.setUpdatedAt(now());
            store.save(all);
            return ticket;
        }
    }

    private String executeOnTarget(String ticketId, String connectorId, String sql) throws Exception {
        Connection connection = null;
        Statement statement = null;
        ResultSet resultSet = null;
        try {
            connection = connectionSource.open(connectorId);
            snapshotBeforeExecute(ticketId, sql, connection);
            statement = connection.createStatement();
            statement.setQueryTimeout(QUERY_TIMEOUT_SECONDS);
            boolean hasResultSet = statement.execute(sql);
            if (hasResultSet) {
                resultSet = statement.getResultSet();
                int count = 0;
                while (resultSet.next() && count < QUERY_COUNT_LIMIT) {
                    count++;
                }
                return "执行成功：查询返回 " + count
                        + (count >= QUERY_COUNT_LIMIT ? "+ 行（统计上限 " + QUERY_COUNT_LIMIT + " 行）" : " 行");
            }
            return "执行成功：影响 " + statement.getUpdateCount() + " 行";
        } finally {
            closeQuietly(resultSet);
            closeQuietly(statement);
            closeQuietly(connection);
        }
    }

    /**
     * 执行前快照（Wave46-B）：对工单中的 UPDATE / DELETE 语句在真正执行前用同一连接执行
     * SELECT * FROM &lt;表&gt; WHERE &lt;原 WHERE&gt;，把命中行落盘到 data/sql-snapshots/&lt;ticketId&gt;.json
     * （每语句最多 500 行），供事后回滚参考。全程吞异常：快照失败仅记 warn 日志与 note，
     * 不影响工单执行；纯查询工单不产生快照文件。
     */
    private JSONObject snapshotBeforeExecute(String ticketId, String sql, Connection connection) {
        JSONObject result = new JSONObject();
        result.put("ticketId", ticketId);
        result.put("snapshotAt", now());
        List<JSONObject> statements = new ArrayList<JSONObject>();
        try {
            List<String> parts = splitStatements(sql);
            for (int i = 0; i < parts.size(); i++) {
                String statement = parts.get(i);
                String type = statementType(statement);
                if (!"UPDATE".equals(type) && !"DELETE".equals(type)) {
                    continue;
                }
                JSONObject item = new JSONObject();
                item.put("index", i + 1);
                item.put("statement", statement);
                try {
                    String[] target = parseSnapshotTarget(statement, type);
                    if (target == null) {
                        item.put("note", "无法解析表名或 WHERE 条件，该语句未生成快照");
                    } else {
                        item.put("table", target[0]);
                        snapshotQuery(connection, item, target[0], target[1]);
                    }
                } catch (Exception e) {
                    item.put("note", "快照查询失败已跳过（" + safe(e.getMessage()) + "）");
                }
                statements.add(item);
            }
            result.put("statements", statements);
            if (!statements.isEmpty()) {
                writeSnapshotFile(ticketId, result);
            }
        } catch (Exception e) {
            logger.warn("sql ticket snapshot failed, ticketId={}, error={}", ticketId, String.valueOf(e.getMessage()));
            result.put("note", "快照生成失败（" + safe(e.getMessage()) + "），不影响工单执行");
            if (!statements.isEmpty()) {
                result.put("statements", statements);
            }
        }
        return result;
    }

    /**
     * 读取工单执行前快照（Wave46-B）：文件不存在或 id 非法时抛 IllegalArgumentException。
     */
    public JSONObject getSnapshot(String ticketId) {
        Path file = snapshotFile(ticketId);
        if (!Files.exists(file)) {
            throw new IllegalArgumentException("快照不存在：" + safe(ticketId));
        }
        try {
            String text = new String(Files.readAllBytes(file), StandardCharsets.UTF_8).trim();
            JSONObject snapshot = JSON.parseObject(text);
            return snapshot == null ? new JSONObject() : snapshot;
        } catch (Exception e) {
            throw new IllegalStateException("快照文件读取失败：" + e.getMessage(), e);
        }
    }

    /**
     * 按快照一键回滚执行（Wave47-A，对标 NineData 自动化回滚闭环）：读取工单执行前快照，
     * 对每条语句按原始类型在内存中生成回滚 SQL 后立即到工单目标连接上逐条执行——
     * UPDATE 按快照行反向 UPDATE（columns 首列视为近似主键，WHERE 用首列值匹配）；
     * DELETE 按快照行 INSERT 回插；无行数据的语句跳过。需 canOperate 且 confirmed 双重防护；
     * 单条执行失败记录后继续；连接打开失败返回 executed=false。不落盘、不改工单状态，
     * 返回中带 operator/rolledBackAt；Wave49-B 执行结果经可选 OperationRecorder 写入审计（source=ROLLBACK）。
     */
    public JSONObject rollbackBySnapshot(String ticketId, String operator, boolean canOperate, boolean confirmed) {
        requireOperate(canOperate);
        if (!confirmed) {
            throw new IllegalArgumentException("需确认后才可执行回滚");
        }
        String current = normalizeOperator(operator);
        JSONObject snapshot = getSnapshot(ticketId);
        String connectorId;
        synchronized (lock) {
            SqlTicket ticket = find(store.load(), ticketId);
            connectorId = ticket.getConnectorId();
        }
        JSONObject result = new JSONObject();
        result.put("ticketId", ticketId);
        result.put("operator", current);
        result.put("rolledBackAt", now());
        Connection connection = null;
        try {
            connection = connectionSource.open(connectorId);
        } catch (Exception e) {
            result.put("executed", false);
            result.put("error", "回滚连接打开失败：" + safe(e.getMessage()));
            recordRollbackAudit(current, ticketId, result);
            return result;
        }
        List<JSONObject> stats = new ArrayList<JSONObject>();
        int totalSql = 0;
        int totalOk = 0;
        int totalFail = 0;
        int totalSkipped = 0;
        try {
            JSONArray statements = snapshot.getJSONArray("statements");
            if (statements == null) {
                statements = new JSONArray();
            }
            for (int i = 0; i < statements.size(); i++) {
                JSONObject item = statements.getJSONObject(i);
                JSONObject stat = new JSONObject();
                stat.put("index", item.containsKey("index") ? item.getIntValue("index") : i + 1);
                stat.put("table", item.getString("table"));
                stat.put("type", statementType(item.getString("statement")));
                List<String> sqls = buildRollbackSqls(item);
                if (sqls == null) {
                    stat.put("skipped", true);
                    stat.put("note", "快照无行数据，未生成回滚 SQL（" + safe(item.getString("note")) + "）");
                    totalSkipped++;
                    stats.add(stat);
                    continue;
                }
                int ok = 0;
                int fail = 0;
                String firstError = null;
                for (String sql : sqls) {
                    totalSql++;
                    try {
                        executeRollbackSql(connection, sql);
                        ok++;
                        totalOk++;
                    } catch (Exception e) {
                        fail++;
                        totalFail++;
                        if (firstError == null) {
                            firstError = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                        }
                    }
                }
                stat.put("sqlCount", sqls.size());
                stat.put("ok", ok);
                stat.put("fail", fail);
                stat.put("note", "按快照 " + sqls.size() + " 行生成回滚 SQL 并已执行（首列 "
                        + safe(firstColumn(item)) + " 为近似主键）");
                if (firstError != null) {
                    stat.put("firstError", firstError);
                }
                stats.add(stat);
            }
        } finally {
            closeQuietly(connection);
        }
        result.put("executed", true);
        result.put("statements", stats);
        result.put("totalSql", totalSql);
        result.put("totalOk", totalOk);
        result.put("totalFail", totalFail);
        result.put("totalSkipped", totalSkipped);
        recordRollbackAudit(current, ticketId, result);
        return result;
    }

    /** Wave49-B：回滚执行审计写入（source=ROLLBACK；未注入记录器时跳过，写入异常不影响回滚结果）。 */
    private void recordRollbackAudit(String operator, String ticketId, JSONObject result) {
        if (operationRecorder == null) {
            return;
        }
        try {
            boolean executed = result.getBooleanValue("executed");
            boolean hasFailure = !executed || result.getIntValue("totalFail") > 0;
            String status = hasFailure ? "FAILED" : "SUCCESS";
            String detail;
            if (!executed) {
                detail = "回滚连接打开失败：" + safe(result.getString("error"));
            } else {
                detail = "回滚 SQL 共 " + result.getIntValue("totalSql") + " 条：成功 " + result.getIntValue("totalOk")
                        + "，失败 " + result.getIntValue("totalFail")
                        + "，跳过语句 " + result.getIntValue("totalSkipped");
            }
            operationRecorder.record("ROLLBACK", operator, "回滚执行", ticketId, detail, status);
        } catch (Exception e) {
            logger.warn("回滚执行审计写入失败：{}", e.getMessage());
        }
    }

    private static String firstColumn(JSONObject item) {
        JSONArray columns = item.getJSONArray("columns");
        return columns == null || columns.isEmpty() ? null : String.valueOf(columns.get(0));
    }

    /**
     * 按快照语句生成回滚 SQL（只在内存生成，不落盘）：UPDATE → 每行
     * UPDATE 表 SET 全列=快照值 WHERE 首列=快照首列值（首列近似主键）；
     * DELETE → 每行 INSERT INTO 表 (全列) VALUES (快照值)；无 rows/columns 返回 null（跳过）。
     */
    private static List<String> buildRollbackSqls(JSONObject item) {
        String table = item.getString("table");
        JSONArray columns = item.getJSONArray("columns");
        JSONArray rows = item.getJSONArray("rows");
        if (table == null || table.trim().isEmpty() || columns == null || columns.isEmpty()
                || rows == null || rows.isEmpty()) {
            return null;
        }
        String type = statementType(item.getString("statement"));
        List<String> sqls = new ArrayList<String>();
        if ("UPDATE".equals(type)) {
            String pk = String.valueOf(columns.get(0));
            for (int r = 0; r < rows.size(); r++) {
                JSONArray row = rows.getJSONArray(r);
                StringBuilder sql = new StringBuilder("UPDATE ").append(table).append(" SET ");
                for (int c = 0; c < columns.size() && c < row.size(); c++) {
                    if (c > 0) {
                        sql.append(", ");
                    }
                    sql.append(columns.get(c)).append(" = ").append(rollbackValue(row.get(c)));
                }
                sql.append(" WHERE ").append(pk).append(" = ").append(rollbackValue(row.get(0)));
                sqls.add(sql.toString());
            }
        } else if ("DELETE".equals(type)) {
            for (int r = 0; r < rows.size(); r++) {
                JSONArray row = rows.getJSONArray(r);
                StringBuilder cols = new StringBuilder();
                StringBuilder vals = new StringBuilder();
                for (int c = 0; c < columns.size() && c < row.size(); c++) {
                    if (c > 0) {
                        cols.append(", ");
                        vals.append(", ");
                    }
                    cols.append(columns.get(c));
                    vals.append(rollbackValue(row.get(c)));
                }
                sqls.add("INSERT INTO " + table + " (" + cols + ") VALUES (" + vals + ")");
            }
        } else {
            return null;
        }
        return sqls;
    }

    private static void executeRollbackSql(Connection connection, String sql) throws Exception {
        Statement statement = null;
        try {
            statement = connection.createStatement();
            statement.setQueryTimeout(QUERY_TIMEOUT_SECONDS);
            statement.executeUpdate(sql);
        } finally {
            closeQuietly(statement);
        }
    }

    /**
     * 快照值转 SQL 字面量（风格与 CompareFixService 一致）：null→NULL；布尔/数字内容的
     * 字符串裸值；其余字符串加单引号并把内部单引号转成 ''。快照值统一存字符串，按内容近似判断类型。
     */
    private static String rollbackValue(Object value) {
        if (value == null) {
            return "NULL";
        }
        String s = String.valueOf(value);
        if ("true".equalsIgnoreCase(s) || "false".equalsIgnoreCase(s)) {
            return s;
        }
        if (ROLLBACK_NUMBER_PATTERN.matcher(s).matches()) {
            return s;
        }
        return "'" + s.replace("'", "''") + "'";
    }

    private static String[] parseSnapshotTarget(String statement, String type) {
        Matcher matcher = ("UPDATE".equals(type) ? UPDATE_PATTERN : DELETE_PATTERN)
                .matcher(stripLeadingComments(statement));
        if (!matcher.find()) {
            return null;
        }
        String table = cleanIdentifier(matcher.group(1));
        String rest = matcher.group(2);
        int whereIndex = findTopLevelKeyword(rest, "WHERE");
        if (whereIndex < 0) {
            return null;
        }
        String whereClause = rest.substring(whereIndex + 5).trim();
        if (table.isEmpty() || whereClause.isEmpty()) {
            return null;
        }
        return new String[]{table, whereClause};
    }

    private static void snapshotQuery(Connection connection, JSONObject item, String table, String whereClause)
            throws Exception {
        Statement statement = null;
        ResultSet resultSet = null;
        try {
            statement = connection.createStatement();
            statement.setQueryTimeout(SNAPSHOT_TIMEOUT_SECONDS);
            resultSet = statement.executeQuery("SELECT * FROM " + table + " WHERE " + whereClause);
            ResultSetMetaData metaData = resultSet.getMetaData();
            int columnCount = metaData.getColumnCount();
            List<String> columns = new ArrayList<String>();
            for (int i = 1; i <= columnCount; i++) {
                columns.add(metaData.getColumnLabel(i));
            }
            List<List<String>> rows = new ArrayList<List<String>>();
            int count = 0;
            while (resultSet.next() && count < SNAPSHOT_ROW_LIMIT) {
                count++;
                List<String> row = new ArrayList<String>();
                for (int i = 1; i <= columnCount; i++) {
                    Object value = resultSet.getObject(i);
                    row.add(value == null ? null : String.valueOf(value));
                }
                rows.add(row);
            }
            item.put("rowCount", count);
            item.put("columns", columns);
            item.put("rows", rows);
            item.put("note", count >= SNAPSHOT_ROW_LIMIT
                    ? "快照已保存（达到上限 " + SNAPSHOT_ROW_LIMIT + " 行，超出部分未记录），供回滚参考"
                    : "快照已保存，供回滚参考");
        } finally {
            closeQuietly(resultSet);
            closeQuietly(statement);
        }
    }

    private Path snapshotFile(String ticketId) {
        String id = trimToNull(ticketId);
        if (id == null || !id.matches("[A-Za-z0-9_-]+")) {
            throw new IllegalArgumentException("快照不存在：" + safe(ticketId));
        }
        return snapshotDir.resolve(id + ".json");
    }

    private void writeSnapshotFile(String ticketId, JSONObject snapshot) throws Exception {
        Path file = snapshotFile(ticketId);
        Path parent = file.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        Path tmp = file.resolveSibling(file.getFileName().toString() + ".tmp");
        Files.write(tmp, JSON.toJSONString(snapshot).getBytes(StandardCharsets.UTF_8));
        try {
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static void requireOperate(boolean canOperate) {
        if (!canOperate) {
            throw new SecurityException("当前账号为只读角色，无法执行该工单操作");
        }
    }

    private static SqlTicket find(List<SqlTicket> all, String id) {
        String target = trimToNull(id);
        if (target == null) {
            throw new IllegalArgumentException("工单 ID 不能为空");
        }
        for (SqlTicket ticket : all) {
            if (target.equals(ticket.getId())) {
                return ticket;
            }
        }
        throw new IllegalArgumentException("工单不存在：" + target);
    }

    private static String nextId(List<SqlTicket> all) {
        for (int i = 0; i < 5; i++) {
            String id = "SQL-" + UUID.randomUUID().toString().replace("-", "")
                    .substring(0, 10).toUpperCase(Locale.ROOT);
            boolean exists = false;
            for (SqlTicket ticket : all) {
                if (id.equals(ticket.getId())) {
                    exists = true;
                    break;
                }
            }
            if (!exists) {
                return id;
            }
        }
        return "SQL-" + System.currentTimeMillis();
    }

    private static String now() {
        return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(new Date());
    }

    private static String normalizeOperator(String operator) {
        return trimToNull(operator) == null ? "unknown" : operator.trim();
    }

    private static String safe(String value) {
        return value == null ? "" : value;
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static String truncate(String value, int max) {
        if (value == null || value.length() <= max) {
            return value;
        }
        return value.substring(0, max);
    }

    private static void closeQuietly(AutoCloseable closeable) {
        if (closeable != null) {
            try {
                closeable.close();
            } catch (Exception ignore) {
                // ignore
            }
        }
    }
}
