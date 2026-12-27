package org.dbdatasync.biz.sensitive;

public class SensitiveSuggestion {

    private String column;
    private String comment;
    private String sensitiveType;
    private String sensitiveTypeName;
    private String sensitiveLevel;
    private String convertCode;
    private String convertName;
    private String args;
    private String reason;

    public SensitiveSuggestion() {
    }

    public SensitiveSuggestion(String column, String comment, String sensitiveType, String sensitiveTypeName,
                               String sensitiveLevel, String convertCode, String convertName, String args,
                               String reason) {
        this.column = column;
        this.comment = comment;
        this.sensitiveType = sensitiveType;
        this.sensitiveTypeName = sensitiveTypeName;
        this.sensitiveLevel = sensitiveLevel;
        this.convertCode = convertCode;
        this.convertName = convertName;
        this.args = args;
        this.reason = reason;
    }

    public String getColumn() {
        return column;
    }

    public void setColumn(String column) {
        this.column = column;
    }

    public String getComment() {
        return comment;
    }

    public void setComment(String comment) {
        this.comment = comment;
    }

    public String getSensitiveType() {
        return sensitiveType;
    }

    public void setSensitiveType(String sensitiveType) {
        this.sensitiveType = sensitiveType;
    }

    public String getSensitiveTypeName() {
        return sensitiveTypeName;
    }

    public void setSensitiveTypeName(String sensitiveTypeName) {
        this.sensitiveTypeName = sensitiveTypeName;
    }

    public String getSensitiveLevel() {
        return sensitiveLevel;
    }

    public void setSensitiveLevel(String sensitiveLevel) {
        this.sensitiveLevel = sensitiveLevel;
    }

    public String getConvertCode() {
        return convertCode;
    }

    public void setConvertCode(String convertCode) {
        this.convertCode = convertCode;
    }

    public String getConvertName() {
        return convertName;
    }

    public void setConvertName(String convertName) {
        this.convertName = convertName;
    }

    public String getArgs() {
        return args;
    }

    public void setArgs(String args) {
        this.args = args;
    }

    public String getReason() {
        return reason;
    }

    public void setReason(String reason) {
        this.reason = reason;
    }
}
