package org.dbdatasync.biz.sqlconsole;

import org.dbdatasync.biz.dblink.ConnectionProvider;
import org.dbdatasync.biz.dblink.DbLinkConnectionSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.sql.Connection;
import java.sql.SQLException;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Date;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/**
 * SQL 控制台管理器（Wave32）：按连接器 ID 执行只读查询并保留最近执行历史。
 */
@Component("sqlConsoleManager")
public class SqlConsoleManager {

    public static final int MAX_HISTORY = 200;
    private static final int MAX_SQL_LENGTH = 2000;
    private static final int MAX_ERROR_LENGTH = 500;

    private DbLinkConnectionSource connectionSource;
    private final Deque<SqlConsoleHistory> history = new ArrayDeque<SqlConsoleHistory>();
    private final AtomicLong sequence = new AtomicLong();

    public SqlConsoleManager() {
    }

    public SqlConsoleManager(DbLinkConnectionSource connectionSource) {
        this.connectionSource = connectionSource;
    }

    @Autowired
    public void setConnectionSource(DbLinkConnectionSource connectionSource) {
        this.connectionSource = connectionSource;
    }

    public SqlConsoleResult execute(String connectorId, String sql, int maxRows, int timeoutSeconds, String operator) {
        if (connectorId == null || connectorId.trim().isEmpty()) {
            throw new IllegalArgumentException("connectorId 不能为空");
        }
        if (sql == null || sql.trim().isEmpty()) {
            throw new IllegalArgumentException("SQL 不能为空");
        }
        if (connectionSource == null) {
            throw new IllegalStateException("连接源未初始化");
        }
        final String cid = connectorId.trim();
        final String operatorName = operator == null || operator.trim().isEmpty() ? "anonymous" : operator.trim();
        long started = System.nanoTime();
        try {
            ConnectionProvider provider = new ConnectionProvider() {
                @Override
                public Connection get() throws SQLException {
                    return connectionSource.open(cid);
                }
            };
            SqlConsoleResult result = new SqlConsoleService(provider).execute(sql, maxRows, timeoutSeconds);
            record(operatorName, cid, sql, (System.nanoTime() - started) / 1_000_000L,
                    result.getRowCount(), true, null);
            return result;
        } catch (IllegalArgumentException e) {
            record(operatorName, cid, sql, (System.nanoTime() - started) / 1_000_000L,
                    0, false, e.getMessage());
            throw e;
        } catch (Exception e) {
            String message = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            record(operatorName, cid, sql, (System.nanoTime() - started) / 1_000_000L,
                    0, false, message);
            throw new RuntimeException("SQL 执行失败：" + message, e);
        }
    }

    public List<SqlConsoleHistory> history(int limit) {
        int max = limit <= 0 ? 20 : Math.min(limit, MAX_HISTORY);
        synchronized (this) {
            List<SqlConsoleHistory> snapshot = new ArrayList<SqlConsoleHistory>(history);
            if (snapshot.size() <= max) {
                return snapshot;
            }
            return new ArrayList<SqlConsoleHistory>(snapshot.subList(0, max));
        }
    }

    private void record(String operator, String connectorId, String sql, long elapsedMillis,
                        int rowCount, boolean success, String errorMessage) {
        String normalizedSql = sql == null ? "" : sql.trim();
        if (normalizedSql.length() > MAX_SQL_LENGTH) {
            normalizedSql = normalizedSql.substring(0, MAX_SQL_LENGTH) + "...";
        }
        String normalizedError = errorMessage;
        if (normalizedError != null && normalizedError.length() > MAX_ERROR_LENGTH) {
            normalizedError = normalizedError.substring(0, MAX_ERROR_LENGTH);
        }
        SqlConsoleHistory entry = new SqlConsoleHistory(
                "SC-" + sequence.incrementAndGet(),
                new SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(new Date()),
                operator, connectorId, normalizedSql, elapsedMillis, rowCount, success, normalizedError);
        synchronized (this) {
            history.addFirst(entry);
            while (history.size() > MAX_HISTORY) {
                history.removeLast();
            }
        }
    }
}
