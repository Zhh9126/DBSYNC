package org.dbdatasync.biz.sqlticket;

import java.util.ArrayList;
import java.util.List;

/**
 * SQL 工单（Wave33：提交 → 审核 → 审批 → 执行，全过程留痕）。
 */
public class SqlTicket {

    private String id;
    private String title;
    private String connectorId;
    private String connectorName;
    private String database;
    private String sqlText;
    private String sqlType;
    private String riskLevel;
    private String status;
    private String submitter;
    private String createdAt;
    private String updatedAt;
    private String reviewer;
    private String reviewComment;
    private String reviewedAt;
    private boolean selfApproved;
    private String executor;
    private String executedAt;
    private boolean executeSuccess;
    private String executeMessage;
    private List<SqlAuditIssue> issues = new ArrayList<SqlAuditIssue>();

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public String getConnectorId() {
        return connectorId;
    }

    public void setConnectorId(String connectorId) {
        this.connectorId = connectorId;
    }

    public String getConnectorName() {
        return connectorName;
    }

    public void setConnectorName(String connectorName) {
        this.connectorName = connectorName;
    }

    public String getDatabase() {
        return database;
    }

    public void setDatabase(String database) {
        this.database = database;
    }

    public String getSqlText() {
        return sqlText;
    }

    public void setSqlText(String sqlText) {
        this.sqlText = sqlText;
    }

    public String getSqlType() {
        return sqlType;
    }

    public void setSqlType(String sqlType) {
        this.sqlType = sqlType;
    }

    public String getRiskLevel() {
        return riskLevel;
    }

    public void setRiskLevel(String riskLevel) {
        this.riskLevel = riskLevel;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public String getSubmitter() {
        return submitter;
    }

    public void setSubmitter(String submitter) {
        this.submitter = submitter;
    }

    public String getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(String createdAt) {
        this.createdAt = createdAt;
    }

    public String getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(String updatedAt) {
        this.updatedAt = updatedAt;
    }

    public String getReviewer() {
        return reviewer;
    }

    public void setReviewer(String reviewer) {
        this.reviewer = reviewer;
    }

    public String getReviewComment() {
        return reviewComment;
    }

    public void setReviewComment(String reviewComment) {
        this.reviewComment = reviewComment;
    }

    public String getReviewedAt() {
        return reviewedAt;
    }

    public void setReviewedAt(String reviewedAt) {
        this.reviewedAt = reviewedAt;
    }

    public boolean isSelfApproved() {
        return selfApproved;
    }

    public void setSelfApproved(boolean selfApproved) {
        this.selfApproved = selfApproved;
    }

    public String getExecutor() {
        return executor;
    }

    public void setExecutor(String executor) {
        this.executor = executor;
    }

    public String getExecutedAt() {
        return executedAt;
    }

    public void setExecutedAt(String executedAt) {
        this.executedAt = executedAt;
    }

    public boolean isExecuteSuccess() {
        return executeSuccess;
    }

    public void setExecuteSuccess(boolean executeSuccess) {
        this.executeSuccess = executeSuccess;
    }

    public String getExecuteMessage() {
        return executeMessage;
    }

    public void setExecuteMessage(String executeMessage) {
        this.executeMessage = executeMessage;
    }

    public List<SqlAuditIssue> getIssues() {
        return issues;
    }

    public void setIssues(List<SqlAuditIssue> issues) {
        this.issues = issues;
    }
}
