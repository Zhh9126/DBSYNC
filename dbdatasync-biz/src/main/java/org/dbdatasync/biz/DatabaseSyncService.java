/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.biz;

import org.dbdatasync.biz.vo.DatabaseMappingVO;
import org.dbdatasync.biz.vo.DatabaseSyncTaskVO;
import org.dbdatasync.biz.vo.TablePreviewVO;
import org.dbdatasync.common.model.Paging;

import java.util.List;
import java.util.Map;

/**
 * 整库迁移业务服务
 *
 * @author wuji
 * @version 1.0.0
 * @date 2026-05-22 00:00
 */
public interface DatabaseSyncService {

    /**
     * 获取任务详情
     *
     * @param id 任务 ID
     * @return 任务 VO
     */
    DatabaseSyncTaskVO get(String id);

    /**
     * 新增任务
     *
     * @param params 任务参数
     * @return 任务 ID
     */
    String add(Map<String, String> params);

    /**
     * 修改任务
     *
     * @param params 任务参数（含 id）
     * @return 任务 ID
     */
    String edit(Map<String, String> params);

    /**
     * 删除任务
     *
     * @param id 任务 ID
     * @return 操作结果提示
     */
    String delete(String id);

    /**
     * 启动任务
     *
     * @param id 任务 ID
     * @return 操作结果提示
     */
    String start(String id);

    /**
     * 停止任务
     *
     * @param id 任务 ID
     * @return 操作结果提示
     */
    String stop(String id);

    /**
     * 分页搜索任务列表
     *
     * @param params 查询参数（pageNum、pageSize、searchKey）
     * @return 分页结果
     */
    Paging<DatabaseSyncTaskVO> search(Map<String, String> params);

    /**
     * 预览连接器下表列表（滚动分页）
     *
     * @param params connectorId、database、schema、searchKey、offset、limit
     * @return 分页数据及类型统计
     */
    TablePreviewVO previewTables(Map<String, String> params);

    /**
     * 全部任务（详情页任务下拉）
     */
    List<DatabaseSyncTaskVO> getAll();

    /**
     * 一键接续增量：为整库迁移任务创建增量（CDC/定时）驱动。
     * 每组「源连接库 -> 目标连接库」生成一个库级增量驱动（模型=increment），
     * 表映射/字段映射/执行命令沿用迁移结果（目标表由全量阶段自动创建）。
     *
     * @param id        整库迁移任务 ID
     * @param autoStart 创建后是否立即启动增量驱动
     * @return 创建（并启动）的驱动 ID 列表
     */
    List<String> upgradeToIncrement(String id, boolean autoStart);

    /**
     * 实例级一键映射：按源连接器实例枚举全部业务库（内置系统库过滤），
     * 逐库生成「源库 -> 目标库」映射对（目标库同名，可选前缀 targetDatabasePrefix）。
     *
     * @return 库映射 VO 列表（供合并进新增任务的库映射）
     */
    List<DatabaseMappingVO> expandDatabases(Map<String, String> params);

    /**
     * 分页查询迁移结果明细
     */
    Paging searchResult(Map<String, String> params);

    /**
     * Wave83：任务分片进度（只读）：每表分片总数 / 已完成分片数 / 表级状态 / 断点页码游标。
     *
     * @param taskId 整库迁移任务 ID
     * @return 每表一项：{tableGroupId, sourceTable, targetTable, sliced, totalSlices, doneSlices, done, pageIndex, cursor}
     */
    java.util.List<java.util.Map<String, Object>> sliceProgress(String taskId);
    /**
     * Wave110：整库迁移任务级进度汇总（只读）——表级完成数 / 分片级进度 / 百分比与运行态。
     */
    java.util.Map<String, Object> taskProgress(String taskId);
    /**
     * Wave113：表结构对比（只读）——两侧列集合差异（仅源有/仅目标有/类型不一致/主键不一致/长度不一致）。
     */
    java.util.Map<String, Object> schemaDiff(java.util.Map<String, String> params);
    /**
     * Wave115：多表批量表结构对比（只读）——同侧连接器/库下一组表对（源表|目标表）的差异列表。
     */
    java.util.List<java.util.Map<String, Object>> schemaDiffBatch(java.util.Map<String, String> params);
    /**
     * Wave117：结构对比结果 CSV 导出（只读，批量对比逐表一行差异摘要）。
     */
    String exportSchemaDiffCsv(java.util.Map<String, String> params);
    /**
     * Wave118：任务表组生成结构对比表对（只读）——每表组一行「源表|目标表」。
     */
    java.util.List<String> schemaDiffTaskPairs(String taskId);
    /**
     * Wave119：两侧行数对比（只读）——批量表对逐表 COUNT(1) 一致性（轻量数据校验）。
     */
    java.util.List<java.util.Map<String, Object>> rowCountCompare(java.util.Map<String, String> params);
    /**
     * Wave120：行数对比结果 CSV 导出（只读，逐表行数一致性摘要）。
     */
    String exportRowCountCsv(java.util.Map<String, String> params);
    /**
     * Wave121：联合检查（只读）——批量表对结构差异 + 行数一致性双维度摘要（一次调用）。
     */
    java.util.Map<String, Object> unifiedCompare(java.util.Map<String, String> params);
    /**
     * Wave126：校验模式建议（只读）——联合检查结果驱动 validate-sync 模式推荐
     * （full 逐行 / sample 抽样 / health 健康抽查 / 不建议）。
     */
    java.util.List<java.util.Map<String, Object>> validateSuggest(java.util.Map<String, String> params);
    /**
     * Wave122：联合检查结果 CSV 导出（只读，双维度摘要逐表一行）。
     */
    String exportUnifiedCsv(java.util.Map<String, String> params);

    /**
     * Wave88：按表映射查询逐行失败明细（TASK_DETAIL IS_SUCCESS=FAIL 行，供详情页失败重推）。
     *
     * @param taskId       迁移任务 ID
     * @param tableGroupId 表映射 ID
     * @param limit        返回上限（1~1000）
     * @return 行列表 [{id, event, error, createTime}]（时间倒序）
     */
    java.util.List<java.util.Map<String, Object>> failRows(String taskId, String tableGroupId, int limit);

    /**
     * 迁移阶段推进：schedule → full → increment → validate → switchover。
     * <p>阶段持久化到任务级 Meta.SNAPSHOT（migrationStage），不随任务配置导出；
     * 到达 fswitchover 后再推进返回提示（链已完成）。</p>
     *
     * @param id 整库迁移任务 ID
     * @return 推进后的阶段 code（如 "increment"）
     */
    String advanceMigrationStage(String id);

    /**
     * 读取任务当前迁移阶段（无 meta 时返回配置默认 schedule）。
     *
     * @param id 整库迁移任务 ID
     * @return 阶段 code
     */
    String currentMigrationStage(String id);
}
