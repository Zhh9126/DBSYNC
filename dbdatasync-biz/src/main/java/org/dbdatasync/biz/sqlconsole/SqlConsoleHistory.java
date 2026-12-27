package org.dbdatasync.biz.sqlconsole;

public class SqlConsoleHistory {

    private String id;
    private String executedAt;
    private String operator;
    private String connectorId;
    private String sql;
    private long elapsedMillis;
    private int rowCount;
    private boolean success;
    private String errorMessage;

    public SqlConsoleHistory() {
    }

    public SqlConsoleHistory(String id, String executedAt, String operator, String connectorId, String sql,
                             long elapsedMillis, int rowCount, boolean success, String errorMessage) {
        this.id = id;
        this.executedAt = executedAt;
        this.operator = operator;
        this.connectorId = connectorId;
        this.sql = sql;
        this.elapsedMillis = elapsedMillis;
        this.rowCount = rowCount;
        this.success = success;
        this.errorMessage = errorMessage;
    }

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getExecutedAt() {
        return executedAt;
    }

    public void setExecutedAt(String executedAt) {
        this.executedAt = executedAt;
    }

    public String getOperator() {
        return operator;
    }

    public void setOperator(String operator) {
        this.operator = operator;
    }

    public String getConnectorId() {
        return connectorId;
    }

    public void setConnectorId(String connectorId) {
        this.connectorId = connectorId;
    }

    public String getSql() {
        return sql;
    }

    public void setSql(String sql) {
        this.sql = sql;
    }

    public long getElapsedMillis() {
        return elapsedMillis;
    }

    public void setElapsedMillis(long elapsedMillis) {
        this.elapsedMillis = elapsedMillis;
    }

    public int getRowCount() {
        return rowCount;
    }

    public void setRowCount(int rowCount) {
        this.rowCount = rowCount;
    }

    public boolean isSuccess() {
        return success;
    }

    public void setSuccess(boolean success) {
        this.success = success;
    }

    public String getErrorMessage() {
        return errorMessage;
    }

    public void setErrorMessage(String errorMessage) {
        this.errorMessage = errorMessage;
    }
}
