package org.dbdatasync.biz.etl;

/**
 * ETL 管道非 SQL 节点执行器（Wave35）：把同步任务、数据对比与 SQL 工单接入管道 DAG。
 */
public interface EtlTaskInvoker {

    /** 启动数据同步任务（MappingService.start） */
    String startSync(String taskId);

    /** 启动数据对比任务（ValidateSyncService.start） */
    String startCompare(String taskId);

    /** 执行已审批的 SQL 工单（SqlTicketService.execute） */
    String executeTicket(String ticketId, String operator, boolean canOperate);
}
