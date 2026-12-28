/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.sdk.spi;

import org.dbdatasync.common.model.Paging;

import java.util.Map;

/**
 * 整库迁移任务明细 SPI（终态结果落库，运行进度见任务快照）。
 * <p>表级生命周期见 {@code meta.STATE}；类型级状态见 {@code DATA.status}；{@code IS_SUCCESS} 仅成败。
 *
 * @author wuji
 * @version 1.0.0
 * @date 2026-05-29 13:46
 */
public interface DatabaseSyncDetailService {

    /**
     * 查询迁移明细列表（按更新时间倒序）。
     *
     * @param params 请求参数
     * @return 分页结果
     */
    Paging result(Map<String, String> params);

    /**
     * Wave88：按表映射查询逐行失败明细（TASK_DETAIL 中 IS_SUCCESS=FAIL 的行）。
     * <p>可重试级与死信级失败行统一来源；行 id 即 {@code dataSyncService.sync(metaId=tableGroupId, messageId=id)}
     * 的重推入参。供迁移详情页失败重推弹窗使用。</p>
     *
     * @param taskId       迁移任务 ID（明细分表键）
     * @param tableGroupId 表映射 ID（过滤列 TABLE_GROUP_ID）
     * @param limit        返回上限（1~1000，越界取边界）
     * @return 行列表 [{id, event, error, createTime}]（按时间倒序）
     */
    java.util.List<java.util.Map<String, Object>> failRows(String taskId, String tableGroupId, int limit);

    /**
     * 按任务表映射对齐明细行（每种开启的迁移类型一行）：缺则预建、重复则去重、孤儿则删除。
     * <p>默认状态为未运行（READY）。
     *
     * @param taskId 迁移任务ID
     */
    void syncTaskTableMetaDetails(String taskId);

    /**
     * 整轮重跑前：重置全部明细状态为未运行，并清空差异载荷（不删行）。
     *
     * @param taskId 迁移任务ID
     */
    void resetTaskDetailsForNewRound(String taskId);

    /**
     * 任务整轮完成后：收尾残留运行中状态（DATA.status + 表明细 Meta.STATE）。
     *
     * @param taskId 迁移任务ID
     */
    void markRunningDetailsDone(String taskId);
}
