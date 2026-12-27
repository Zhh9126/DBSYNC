package org.dbdatasync.biz.sqlconsole;

import org.dbdatasync.biz.dblink.ConnectionProvider;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.Blob;
import java.sql.Clob;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;

/**
 * SQL 控制台只读查询执行服务（Wave32）。
 */
public class SqlConsoleService {

    public static final int DEFAULT_MAX_ROWS = 200;
    public static final int MAX_MAX_ROWS = 5000;
    public static final int DEFAULT_TIMEOUT_SECONDS = 15;
    public static final int MAX_TIMEOUT_SECONDS = 120;
    private static final int MAX_LOB_PREVIEW = 128;

    private final ConnectionProvider provider;

    public SqlConsoleService(ConnectionProvider provider) {
        if (provider == null) {
            throw new IllegalArgumentException("provider must not be null");
        }
        this.provider = provider;
    }

    public SqlConsoleResult execute(String sql, int maxRows, int timeoutSeconds) throws SQLException {
        String sqlText = sql == null ? "" : sql.trim();
        String guardError = SqlConsoleGuard.check(sqlText);
        if (guardError != null) {
            throw new IllegalArgumentException(guardError);
        }
        int limit = normalizeMaxRows(maxRows);
        int timeout = normalizeTimeoutSeconds(timeoutSeconds);
        String execSql = stripTrailingSemicolon(sqlText);
        Connection conn = null;
        Statement st = null;
        ResultSet rs = null;
        long start = System.nanoTime();
        try {
            conn = provider.get();
            st = conn.createStatement();
            st.setQueryTimeout(timeout);
            rs = st.executeQuery(execSql);
            ResultSetMetaData meta = rs.getMetaData();
            int colCount = meta.getColumnCount();
            List<String> columns = new ArrayList<String>(colCount);
            for (int c = 1; c <= colCount; c++) {
                columns.add(meta.getColumnLabel(c));
            }
            List<List<String>> rows = new ArrayList<List<String>>();
            boolean truncated = false;
            while (rs.next()) {
                if (rows.size() >= limit) {
                    truncated = true;
                    break;
                }
                List<String> row = new ArrayList<String>(colCount);
                for (int c = 1; c <= colCount; c++) {
                    row.add(readCell(rs, c));
                }
                rows.add(row);
            }
            long elapsed = (System.nanoTime() - start) / 1_000_000L;
            SqlConsoleResult result = new SqlConsoleResult();
            result.setSql(execSql);
            result.setColumns(columns);
            result.setRows(rows);
            result.setRowCount(rows.size());
            result.setTruncated(truncated);
            result.setElapsedMillis(elapsed);
            result.setExecutedAt(new SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(new Date()));
            return result;
        } finally {
            closeQuietly(rs);
            closeQuietly(st);
            closeQuietly(conn);
        }
    }

    public static int normalizeMaxRows(int requested) {
        if (requested <= 0) {
            return DEFAULT_MAX_ROWS;
        }
        return Math.min(requested, MAX_MAX_ROWS);
    }

    public static int normalizeTimeoutSeconds(int requested) {
        if (requested <= 0) {
            return DEFAULT_TIMEOUT_SECONDS;
        }
        return Math.min(Math.max(requested, 1), MAX_TIMEOUT_SECONDS);
    }

    static String stripTrailingSemicolon(String sql) {
        String s = sql == null ? "" : sql.trim();
        while (s.endsWith(";")) {
            s = s.substring(0, s.length() - 1).trim();
        }
        return s;
    }

    private static String readCell(ResultSet rs, int column) {
        Object value;
        try {
            value = rs.getObject(column);
        } catch (SQLException e) {
            try {
                return rs.getString(column);
            } catch (SQLException ex) {
                return null;
            }
        }
        return toCell(value);
    }

    private static String toCell(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof byte[]) {
            byte[] bytes = (byte[]) value;
            if (bytes.length > MAX_LOB_PREVIEW) {
                return "<BLOB " + bytes.length + " bytes>";
            }
            return "0x" + toHex(bytes);
        }
        if (value instanceof Blob) {
            try {
                Blob blob = (Blob) value;
                long len = blob.length();
                if (len > MAX_LOB_PREVIEW) {
                    return "<BLOB " + len + " bytes>";
                }
                return "0x" + toHex(blob.getBytes(1, (int) len));
            } catch (SQLException e) {
                return "<BLOB>";
            }
        }
        if (value instanceof Clob) {
            try {
                Clob clob = (Clob) value;
                long len = clob.length();
                int take = (int) Math.min(200L, len);
                String text = clob.getSubString(1, take);
                return len > take ? text + "..." : text;
            } catch (SQLException e) {
                return "<CLOB>";
            }
        }
        if (value instanceof BigDecimal) {
            return ((BigDecimal) value).toPlainString();
        }
        if (value instanceof byte[]) {
            return toCell((byte[]) value);
        }
        return String.valueOf(value);
    }

    private static String toHex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            sb.append(Character.forDigit((b >> 4) & 0xF, 16));
            sb.append(Character.forDigit(b & 0xF, 16));
        }
        return sb.toString();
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
