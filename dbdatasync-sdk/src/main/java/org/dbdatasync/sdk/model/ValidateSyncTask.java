/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.sdk.model;

import org.dbdatasync.common.enums.CommonTaskTriggerEnum;
import org.dbdatasync.common.model.ConfigModel;
import org.dbdatasync.sdk.constant.ConfigConstant;

import java.util.ArrayList;
import java.util.List;

/**
 * 订正校验任务配置（仅持久化配置到 {@code DBDataSync_task.JSON}）。
 * <p>表映射存 {@code DBDataSync_table_group}；运行进度与本轮完成态在 {@code DBDataSync_meta}。</p>
 * @author wuji
 */
public class ValidateSyncTask extends ConfigModel {

    public ValidateSyncTask() {
        super.setType(ConfigConstant.VALIDATE_SYNC);
    }

    // 数据源连接器ID
    private String sourceConnectorId;

    // 数据源库名称
    private String sourceDatabase;

    // 数据源库构架名
    private String sourceSchema;

    // 数据源库表列表
    private List<Table> sourceTable;

    // 目标源连接器ID
    private String targetConnectorId;

    // 目标源库名称
    private String targetDatabase;

    // 目标源库构架名
    private String targetSchema;

    // 目标源库表列表
    private List<Table> targetTable;

    // 数据源字段(公共字段)
    private List<Field> sourceColumn;

    // 过滤条件
    private List<Filter> filter = new ArrayList<>();

    /**
     * 触发方式
     */
    private String trigger = CommonTaskTriggerEnum.ONCE.getCode();

    /**
     * 定时表达式, 格式: [秒] [分] [小时] [日] [月] [周]
     */
    private String cron = "*/30 * * * * ?";

    /**
     * 是否启用周期调度(Wave44-A: cronEnabled 且 cron 非空的任务由 ValidateSyncScheduler 周期触发对比)
     */
    private boolean cronEnabled = false;

    /**
     * 校验不一致后是否同步目标库
     */
    private boolean enableSync = false;

    /**
     * 是否反向校验
     */
    private boolean enableReverseScan = false;

    /**
     * 对比模式: full=全量逐行(默认, 精确定位差异); sample=抽样对比(大表快速健康检查, 按 sampleStep 跳读, 不自动订正)
     */
    private String compareMode = "full";

    /**
     * 抽样步长: sample 模式下每 sampleStep 页取 1 页比对(>=1)
     */
    private int sampleStep = 10;

    /**
     * 抽样比例(百分比 0-100, 对标 NineData 按需抽样对比): >0 时行级抽样, 每 ratioStep 行比对 1 行(ratioStep=max(1, round(100/ratio))); 0=全量逐行(默认)
     */
    private int sampleRatio = 0;

    /**
     * 分片数: full 模式下单列主键且 fullSplitCount>1 时按主键值域分片并发校验(对标 Wave4 全量分片读); 默认 0=串行
     */
    private String fullSplitCount = "0";

    /**
     * 任务执行时是否自动删除目标库中源表不存在的多余行
     */
    private boolean enableReverseSync = false;

    /**
     * 表结构校验
     */
    private boolean enableSchema;

    /**
     * 校验范围（行数据）
     */
    private boolean enableRowData = true;

    /**
     * 校验范围（索引）
     */
    private boolean enableIndex = false;

    /**
     * 校验范围（触发器）
     */
    private boolean enableTrigger = false;

    /**
     * 校验范围（函数）
     */
    private boolean enableFunction = false;

    /**
     * 批量读取条数（与同步任务 Mapping 含义一致）
     */
    private int readNum = 10000;

    /**
     * 单次写入条数
     */
    private int batchNum = 1000;

    /**
     * 执行线程数
     */
    private int threadNum = 10;

    public String getSourceConnectorId() {
        return sourceConnectorId;
    }

    public void setSourceConnectorId(String sourceConnectorId) {
        this.sourceConnectorId = sourceConnectorId;
    }

    public String getSourceDatabase() {
        return sourceDatabase;
    }

    public void setSourceDatabase(String sourceDatabase) {
        this.sourceDatabase = sourceDatabase;
    }

    public String getSourceSchema() {
        return sourceSchema;
    }

    public void setSourceSchema(String sourceSchema) {
        this.sourceSchema = sourceSchema;
    }

    public List<Table> getSourceTable() {
        return sourceTable;
    }

    public void setSourceTable(List<Table> sourceTable) {
        this.sourceTable = sourceTable;
    }

    public String getTargetConnectorId() {
        return targetConnectorId;
    }

    public void setTargetConnectorId(String targetConnectorId) {
        this.targetConnectorId = targetConnectorId;
    }

    public String getTargetDatabase() {
        return targetDatabase;
    }

    public void setTargetDatabase(String targetDatabase) {
        this.targetDatabase = targetDatabase;
    }

    public String getTargetSchema() {
        return targetSchema;
    }

    public void setTargetSchema(String targetSchema) {
        this.targetSchema = targetSchema;
    }

    public List<Table> getTargetTable() {
        return targetTable;
    }

    public void setTargetTable(List<Table> targetTable) {
        this.targetTable = targetTable;
    }

    public String getTrigger() {
        return trigger;
    }

    public List<Field> getSourceColumn() {
        return sourceColumn;
    }

    public void setSourceColumn(List<Field> sourceColumn) {
        this.sourceColumn = sourceColumn;
    }

    public List<Filter> getFilter() {
        return filter;
    }

    public void setFilter(List<Filter> filter) {
        this.filter = filter;
    }

    public void setTrigger(String trigger) {
        this.trigger = trigger;
    }

    public String getCron() {
        return cron;
    }

    public void setCron(String cron) {
        this.cron = cron;
    }

    public boolean isCronEnabled() {
        return cronEnabled;
    }

    public void setCronEnabled(boolean cronEnabled) {
        this.cronEnabled = cronEnabled;
    }

    public boolean isEnableSync() {
        return enableSync;
    }

    public void setEnableSync(boolean enableSync) {
        this.enableSync = enableSync;
    }

    public String getCompareMode() { return compareMode; }
    public void setCompareMode(String compareMode) { this.compareMode = compareMode; }
    public int getSampleStep() { return sampleStep; }
    public void setSampleStep(int sampleStep) { this.sampleStep = sampleStep; }
    public int getSampleRatio() { return sampleRatio; }
    public void setSampleRatio(int sampleRatio) { this.sampleRatio = sampleRatio; }
    public String getFullSplitCount() { return fullSplitCount; }
    public void setFullSplitCount(String fullSplitCount) { this.fullSplitCount = fullSplitCount; }

    public boolean isEnableReverseScan() {
        return enableReverseScan;
    }

    public void setEnableReverseScan(boolean enableReverseScan) {
        this.enableReverseScan = enableReverseScan;
    }

    public boolean isEnableReverseSync() {
        return enableReverseSync;
    }

    public void setEnableReverseSync(boolean enableReverseSync) {
        this.enableReverseSync = enableReverseSync;
    }

    public boolean isEnableRowData() {
        return enableRowData;
    }

    public void setEnableRowData(boolean enableRowData) {
        this.enableRowData = enableRowData;
    }

    public boolean isEnableIndex() {
        return enableIndex;
    }

    public void setEnableIndex(boolean enableIndex) {
        this.enableIndex = enableIndex;
    }

    public boolean isEnableTrigger() {
        return enableTrigger;
    }

    public void setEnableTrigger(boolean enableTrigger) {
        this.enableTrigger = enableTrigger;
    }

    public boolean isEnableFunction() {
        return enableFunction;
    }

    public void setEnableFunction(boolean enableFunction) {
        this.enableFunction = enableFunction;
    }

    public int getReadNum() {
        return readNum;
    }

    public void setReadNum(int readNum) {
        this.readNum = readNum;
    }

    public int getBatchNum() {
        return batchNum;
    }

    public void setBatchNum(int batchNum) {
        this.batchNum = batchNum;
    }

    public int getThreadNum() {
        return threadNum;
    }

    public void setThreadNum(int threadNum) {
        this.threadNum = threadNum;
    }

    public boolean isEnableSchema() {
        return enableSchema;
    }

    public void setEnableSchema(boolean enableSchema) {
        this.enableSchema = enableSchema;
    }
}
