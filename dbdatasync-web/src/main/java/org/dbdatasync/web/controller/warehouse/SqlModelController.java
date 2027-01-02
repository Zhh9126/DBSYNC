/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.web.controller.warehouse;

import org.dbdatasync.biz.vo.RestResult;
import org.dbdatasync.biz.warehouse.SqlModelScheduleService;
import org.dbdatasync.biz.warehouse.SqlModelService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import javax.annotation.Resource;
import javax.servlet.http.HttpServletRequest;
import java.util.Map;

/**
 * Wave203：dbt 风格 SQL 建模端点（方向 C——编译预览只读）。
 *
 * <p>Wave223：SQL 建模调度执行——模型登记（models/model-save/model-remove）+ 调度配置
 * （schedule/schedule-save/schedule-runs）+ 立即执行一轮（run）。</p>
 *
 * <p>POST /warehouse/sql-model/compile（只读白名单）：模型 SQL 的 ref 解析预览
 * + 依赖提取 + 物化策略判定——编译产物可复制到 ETL 管道 SQL 节点执行（整合而非另起炉灶）。</p>
 *
 * @author DBDataSync
 * @version 2.2.2
 * @date 2027-01-02
 */
@RestController
@RequestMapping("/warehouse/sql-model")
public class SqlModelController {

    private final Logger logger = LoggerFactory.getLogger(getClass());

    @Resource
    private SqlModelService sqlModelService;

    @Resource
    private SqlModelScheduleService sqlModelScheduleService;

    /**
     * 编译预览（只读）：modelSql 必填；incrementalWhere 可选（增量模型条件）。
     */
    @PostMapping("/compile")
    public RestResult compile(HttpServletRequest request) {
        try {
            return RestResult.restSuccess(sqlModelService.compilePreview(getParams(request)));
        } catch (Exception e) {
            logger.warn("SQL 建模编译失败: {}", e.getMessage());
            return RestResult.restFail(e.getMessage());
        }
    }

    /** Wave223：模型登记列表（只读——keyword 可选过滤 + 调度摘要行） */
    /** 列级血缘（只读白名单——Wave224：模型 SQL 启发式列级解析） */
    @PostMapping("/column-lineage")
    public RestResult columnLineage(HttpServletRequest request) {
        try {
            return RestResult.restSuccess(sqlModelScheduleService.columnLineage(getParams(request)));
        } catch (Exception e) {
            logger.warn("列级血缘查询失败: {}", e.getMessage());
            return RestResult.restFail(e.getMessage());
        }
    }

    /** Wave225：列级血缘影响分析（只读白名单——sourceModel 必填 + sourceColumn 缺省 * → 受影响下游列 + 血缘图） */
    @PostMapping("/column-lineage-impact")
    public RestResult columnLineageImpact(HttpServletRequest request) {
        try {
            return RestResult.restSuccess(sqlModelScheduleService.columnLineageImpact(getParams(request)));
        } catch (Exception e) {
            logger.warn("列级血缘影响分析失败: {}", e.getMessage());
            return RestResult.restFail(e.getMessage());
        }
    }

    /** Wave226：列级血缘图示（只读白名单——分层布局 + 可选影响高亮 + SVG 渲染） */
    @PostMapping("/column-lineage-graph")
    public RestResult columnLineageGraph(HttpServletRequest request) {
        try {
            return RestResult.restSuccess(sqlModelScheduleService.columnLineageGraph(getParams(request)));
        } catch (Exception e) {
            logger.warn("列级血缘图示查询失败: {}", e.getMessage());
            return RestResult.restFail(e.getMessage());
        }
    }

    /** Wave225：血缘快照与比对（只读白名单——落盘快照 vs 当前登记模型列级血缘） */
    @PostMapping("/lineage-snapshot")
    public RestResult lineageSnapshot() {
        try {
            return RestResult.restSuccess(sqlModelScheduleService.lineageSnapshot());
        } catch (Exception e) {
            logger.warn("血缘快照对比查询失败: {}", e.getMessage());
            return RestResult.restFail(e.getMessage());
        }
    }

    /** Wave225：血缘快照保存（写——当前登记模型列级血缘解析结果落盘，原子写） */
    @PostMapping("/lineage-snapshot-save")
    public RestResult lineageSnapshotSave() {
        try {
            return RestResult.restSuccess(sqlModelScheduleService.lineageSnapshotSave());
        } catch (Exception e) {
            logger.warn("血缘快照保存失败: {}", e.getMessage());
            return RestResult.restFail(e.getMessage());
        }
    }

    @PostMapping("/models")
    public RestResult models(HttpServletRequest request) {
        try {
            return RestResult.restSuccess(sqlModelScheduleService.listModels(getParams(request)));
        } catch (Exception e) {
            logger.warn("SQL 建模模型列表查询失败: {}", e.getMessage());
            return RestResult.restFail(e.getMessage());
        }
    }

    /** Wave223：保存模型登记（写——模型名/层码/目标表/连接器/模型 SQL，模型名 upsert） */
    @PostMapping("/model-save")
    public RestResult modelSave(HttpServletRequest request) {
        try {
            return RestResult.restSuccess(sqlModelScheduleService.saveModel(getParams(request)));
        } catch (Exception e) {
            logger.warn("SQL 建模模型登记失败: {}", e.getMessage());
            return RestResult.restFail(e.getMessage());
        }
    }

    /** Wave223：删除模型登记（写——by id） */
    @PostMapping("/model-remove")
    public RestResult modelRemove(HttpServletRequest request) {
        try {
            return RestResult.restSuccess(sqlModelScheduleService.removeModel(getParams(request)));
        } catch (Exception e) {
            logger.warn("SQL 建模模型删除失败: {}", e.getMessage());
            return RestResult.restFail(e.getMessage());
        }
    }

    /** Wave223：调度配置与最近轮次（只读——配置 + 到期判定 + 轮次摘要 + 播报行） */
    @PostMapping("/schedule")
    public RestResult schedule() {
        try {
            return RestResult.restSuccess(sqlModelScheduleService.schedule());
        } catch (Exception e) {
            logger.warn("SQL 建模调度配置查询失败: {}", e.getMessage());
            return RestResult.restFail(e.getMessage());
        }
    }

    /** Wave223：保存调度配置（写——enabled / intervalMinutes / targetModels） */
    @PostMapping("/schedule-save")
    public RestResult scheduleSave(HttpServletRequest request) {
        try {
            return RestResult.restSuccess(sqlModelScheduleService.scheduleSave(getParams(request)));
        } catch (Exception e) {
            logger.warn("SQL 建模调度配置保存失败: {}", e.getMessage());
            return RestResult.restFail(e.getMessage());
        }
    }

    /** Wave223：调度轮次历史（只读——onlyFailed 过滤 + limit） */
    @PostMapping("/schedule-runs")
    public RestResult scheduleRuns(HttpServletRequest request) {
        try {
            return RestResult.restSuccess(sqlModelScheduleService.scheduleRuns(getParams(request)));
        } catch (Exception e) {
            logger.warn("SQL 建模调度轮次历史查询失败: {}", e.getMessage());
            return RestResult.restFail(e.getMessage());
        }
    }

    /** Wave238：执行计划预览（只读白名单——dry-run：不执行 DDL/DML · DAG 拓扑/编译/物化语句/SCD2 策略预测） */
    @PostMapping("/plan-preview")
    public RestResult planPreview(HttpServletRequest request) {
        try {
            return RestResult.restSuccess(sqlModelScheduleService.planPreview(getParams(request)));
        } catch (Exception e) {
            logger.warn("SQL 建模执行计划预览失败: {}", e.getMessage());
            return RestResult.restFail(e.getMessage());
        }
    }

    /** Wave223：立即执行一轮调度（写——模型 DAG 拓扑顺序编译 + 物化执行） */
    @PostMapping("/run")
    public RestResult run() {
        try {
            return RestResult.restSuccess(sqlModelScheduleService.run("manual"));
        } catch (Exception e) {
            logger.warn("SQL 建模调度执行失败: {}", e.getMessage());
            return RestResult.restFail(e.getMessage());
        }
    }

    /** 请求参数提取 */
    private Map<String, String> getParams(HttpServletRequest request) {
        Map<String, String> params = new java.util.LinkedHashMap<>();
        request.getParameterMap().forEach((k, v) -> params.put(k, v != null && v.length > 0 ? v[0] : ""));
        return params;
    }
}
