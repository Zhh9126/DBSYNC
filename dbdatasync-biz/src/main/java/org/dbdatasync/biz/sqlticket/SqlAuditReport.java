package org.dbdatasync.biz.sqlticket;

import java.util.ArrayList;
import java.util.List;

/**
 * SQL 规范审核报告（Wave33）。
 */
public class SqlAuditReport {

    private boolean passed;
    private String sqlType;
    private String riskLevel;
    private int blockCount;
    private int warnCount;
    private int infoCount;
    private List<SqlAuditIssue> issues = new ArrayList<SqlAuditIssue>();

    public boolean isPassed() {
        return passed;
    }

    public void setPassed(boolean passed) {
        this.passed = passed;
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

    public int getBlockCount() {
        return blockCount;
    }

    public void setBlockCount(int blockCount) {
        this.blockCount = blockCount;
    }

    public int getWarnCount() {
        return warnCount;
    }

    public void setWarnCount(int warnCount) {
        this.warnCount = warnCount;
    }

    public int getInfoCount() {
        return infoCount;
    }

    public void setInfoCount(int infoCount) {
        this.infoCount = infoCount;
    }

    public List<SqlAuditIssue> getIssues() {
        return issues;
    }

    public void setIssues(List<SqlAuditIssue> issues) {
        this.issues = issues;
    }
}
