package org.dbdatasync.biz.sqlticket;

/**
 * SQL 规范审核命中项（Wave33）。
 */
public class SqlAuditIssue {

    private String code;
    private String name;
    private String level;
    private String message;
    private String suggestion;

    public SqlAuditIssue() {
    }

    public SqlAuditIssue(String code, String name, String level, String message, String suggestion) {
        this.code = code;
        this.name = name;
        this.level = level;
        this.message = message;
        this.suggestion = suggestion;
    }

    public String getCode() {
        return code;
    }

    public void setCode(String code) {
        this.code = code;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getLevel() {
        return level;
    }

    public void setLevel(String level) {
        this.level = level;
    }

    public String getMessage() {
        return message;
    }

    public void setMessage(String message) {
        this.message = message;
    }

    public String getSuggestion() {
        return suggestion;
    }

    public void setSuggestion(String suggestion) {
        this.suggestion = suggestion;
    }
}
