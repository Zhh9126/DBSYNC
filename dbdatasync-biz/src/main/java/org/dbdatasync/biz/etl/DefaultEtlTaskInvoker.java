package org.dbdatasync.biz.etl;

import org.dbdatasync.biz.MappingService;
import org.dbdatasync.biz.ValidateSyncService;
import org.dbdatasync.biz.sqlticket.SqlTicket;
import org.dbdatasync.biz.sqlticket.SqlTicketService;
import org.springframework.stereotype.Component;

import javax.annotation.Resource;

/**
 * 默认 ETL 节点执行器（Wave35）：复用现有同步、对比与 SQL 工单服务，不新增执行通道。
 */
@Component
public class DefaultEtlTaskInvoker implements EtlTaskInvoker {

    @Resource
    private MappingService mappingService;

    @Resource
    private ValidateSyncService validateSyncService;

    @Resource
    private SqlTicketService sqlTicketService;

    @Override
    public String startSync(String taskId) {
        return mappingService.start(taskId);
    }

    @Override
    public String startCompare(String taskId) {
        return validateSyncService.start(taskId);
    }

    @Override
    public String executeTicket(String ticketId, String operator, boolean canOperate) {
        SqlTicket ticket = sqlTicketService.execute(ticketId, operator, canOperate);
        String message = ticket.getExecuteMessage();
        return "工单 " + ticketId + " 状态 " + ticket.getStatus()
                + (message == null || message.trim().isEmpty() ? "" : "：" + message);
    }
}
