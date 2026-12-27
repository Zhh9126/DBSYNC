package org.dbdatasync.biz.sqlticket;

import com.alibaba.fastjson2.JSONObject;
import org.dbdatasync.biz.dblink.DbLinkConnectionSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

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

    private final DbLinkConnectionSource connectionSource;
    private final SqlTicketStore store;
    private final SqlAuditService auditService = new SqlAuditService();
    private final Object lock = new Object();

    @Autowired
    public SqlTicketService(DbLinkConnectionSource connectionSource,
                            @Value("${dbdatasync.sqlTicket.storePath:data/sql-tickets.json}") String storePath) {
        this.connectionSource = connectionSource;
        this.store = new SqlTicketStore(storePath);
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
                    message = executeOnTarget(ticket.getConnectorId(), ticket.getSqlText());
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

    private String executeOnTarget(String connectorId, String sql) throws Exception {
        Connection connection = null;
        Statement statement = null;
        ResultSet resultSet = null;
        try {
            connection = connectionSource.open(connectorId);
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
