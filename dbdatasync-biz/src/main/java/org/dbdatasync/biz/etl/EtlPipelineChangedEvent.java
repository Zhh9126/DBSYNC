package org.dbdatasync.biz.etl;

/**
 * ETL 管道定义变更事件（Wave35）：保存或删除后由调度器刷新定时任务。
 */
public class EtlPipelineChangedEvent {

    private final String pipelineId;

    public EtlPipelineChangedEvent(String pipelineId) {
        this.pipelineId = pipelineId;
    }

    public String getPipelineId() {
        return pipelineId;
    }
}
