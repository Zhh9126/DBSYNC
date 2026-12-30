/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.web.controller.database.sync;

import org.dbdatasync.biz.ValidateSyncService;
import org.dbdatasync.biz.DatabaseSyncService;
import org.dbdatasync.biz.compare.ColumnProfileService;
import org.dbdatasync.biz.vo.DatabaseSyncTaskVO;
import org.dbdatasync.biz.vo.RestResult;
import org.dbdatasync.common.enums.CommonTaskStatusEnum;
import org.dbdatasync.common.util.NumberUtil;
import org.dbdatasync.web.controller.BaseController;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Controller;
import org.springframework.ui.ModelMap;
import org.springframework.util.Assert;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;

import javax.annotation.Resource;
import javax.servlet.http.HttpServletRequest;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 整库迁移
 *
 * @author wuji
 * @version 1.0.0
 * @date 2026-05-22 00:00
 */
@Controller
@RequestMapping("/database-sync")
public class DatabaseSyncController extends BaseController {

    private final Logger logger = LoggerFactory.getLogger(getClass());

    @Resource
    private DatabaseSyncService databaseSyncService;

    @Resource
    private ColumnProfileService columnProfileService;

    @Resource
    private ValidateSyncService validateSyncService;

    @Resource
    private org.dbdatasync.biz.precheck.PreCheckService preCheckService;

    @Resource
    private org.dbdatasync.biz.service.DatabaseSyncPerfAdviceService databaseSyncPerfAdviceService;

    @RequestMapping("/list")
    public String list(ModelMap model) {
        initEditionInfo(model);
        return "database-sync/list";
    }

    /**
     * 添加任务页面
     */
    @GetMapping("/pageAdd")
    public String pageAdd(ModelMap model) {
        model.put("readOnly", false);
        return "database-sync/add";
    }

    /**
     * 任务子页面（与订正校验一致：/page/{page}?id=xxx）
     */
    @GetMapping("/page/{page}")
    public String page(ModelMap model, @PathVariable("page") String page, @RequestParam("id") String id,
                      @RequestParam(value = "detailStatus", required = false) String detailStatus,
                      @RequestParam(value = "detailType", required = false) String detailType) {
        if ("detail".equals(page)) {
            Assert.hasText(id, "任务 ID 不能为空");
            DatabaseSyncTaskVO task = databaseSyncService.get(id);
            model.put("taskId", id);
            model.put("taskName", task != null ? task.getName() : id);
            model.put("detailStatus", detailStatus == null ? "" : detailStatus.trim());
            model.put("detailType", detailType == null ? "" : detailType.trim());
        } else if ("edit".equals(page)) {
            Assert.hasText(id, "任务 ID 不能为空");
            DatabaseSyncTaskVO task = databaseSyncService.get(id);
            model.put("task", task);
            Integer metaState = task.getMetaState();
            model.put("readOnly", metaState != null && CommonTaskStatusEnum.isRunning(metaState));
        } else if ("perf".equals(page)) {
            Assert.hasText(id, "任务 ID 不能为空");
            model.put("taskId", id);
            DatabaseSyncTaskVO task = databaseSyncService.get(id);
            model.put("taskName", task != null ? task.getName() : id);
        }
        return "database-sync/" + page;
    }

    @PostMapping("/search")
    @ResponseBody
    public RestResult search(HttpServletRequest request) {
        try {
            return RestResult.restSuccess(databaseSyncService.search(getParams(request)));
        } catch (Exception e) {
            logger.error(e.getLocalizedMessage(), e);
            return RestResult.restFail(e.getMessage());
        }
    }

    @PostMapping("/add")
    @ResponseBody
    public RestResult add(HttpServletRequest request) {
        try {
            return RestResult.restSuccess(databaseSyncService.add(getParams(request)));
        } catch (Exception e) {
            logger.error(e.getLocalizedMessage(), e);
            return RestResult.restFail(e.getMessage());
        }
    }

    @PostMapping("/edit")
    @ResponseBody
    public RestResult edit(HttpServletRequest request) {
        try {
            return RestResult.restSuccess(databaseSyncService.edit(getParams(request)));
        } catch (Exception e) {
            logger.error(e.getLocalizedMessage(), e);
            return RestResult.restFail(e.getMessage());
        }
    }

    @PostMapping("/remove")
    @ResponseBody
    public RestResult remove(@RequestParam("id") String id) {
        try {
            return RestResult.restSuccess(databaseSyncService.delete(id));
        } catch (Exception e) {
            logger.error(e.getLocalizedMessage(), e);
            return RestResult.restFail(e.getMessage());
        }
    }

    @PostMapping("/start")
    @ResponseBody
    public RestResult start(@RequestParam("id") String id) {
        try {
            return RestResult.restSuccess(databaseSyncService.start(id));
        } catch (Exception e) {
            logger.error(e.getLocalizedMessage(), e);
            return RestResult.restFail(e.getMessage());
        }
    }

    @PostMapping("/stop")
    @ResponseBody
    public RestResult stop(@RequestParam("id") String id) {
        try {
            return RestResult.restSuccess(databaseSyncService.stop(id));
        } catch (Exception e) {
            logger.error(e.getLocalizedMessage(), e);
            return RestResult.restFail(e.getMessage());
        }
    }

    @PostMapping("/precheck")
    @ResponseBody
    public RestResult precheck(@RequestParam("id") String id) {
        try {
            return RestResult.restSuccess(preCheckService.preCheckDatabaseSync(id));
        } catch (Exception e) {
            logger.error(e.getLocalizedMessage(), e);
            return RestResult.restFail(e.getMessage());
        }
    }

    /**
     * 整库迁移性能适配报告（文档级建议，不自动执行 DDL）。
     */
    @PostMapping("/perfAdvice")
    @ResponseBody
    public RestResult perfAdvice(@RequestParam("id") String id) {
        try {
            return RestResult.restSuccess(databaseSyncPerfAdviceService.analyze(id));
        } catch (Exception e) {
            logger.error(e.getLocalizedMessage(), e);
            return RestResult.restFail(e.getMessage());
        }
    }

    /**
     * 迁移阶段推进：schedule → full → increment → validate → switchover。
     * 阶段持久化到任务级 Meta.SNAPSHOT（migrationStage），链完成后再次调用返回当前阶段。
     */
    @PostMapping("/advanceStage")
    @ResponseBody
    public RestResult advanceStage(@RequestParam("id") String id) {
        try {
            return RestResult.restSuccess(databaseSyncService.advanceMigrationStage(id));
        } catch (Exception e) {
            logger.error(e.getLocalizedMessage(), e);
            return RestResult.restFail(e.getMessage());
        }
    }

    /**
     * 一键接续增量：为整库迁移任务创建增量（CDC/定时）驱动（autoStart=true 时直接启动）。
     */
    @PostMapping("/upgrade")
    @ResponseBody
    public RestResult upgrade(@RequestParam("id") String id,
                              @RequestParam(value = "autoStart", required = false, defaultValue = "true") boolean autoStart) {
        try {
            return RestResult.restSuccess(databaseSyncService.upgradeToIncrement(id, autoStart));
        } catch (Exception e) {
            logger.error(e.getLocalizedMessage(), e);
            return RestResult.restFail(e.getMessage());
        }
    }

    /**
     * 实例级一键映射：枚举源连接器全部业务库，生成「源库 -> 目标库」映射对（同名库）。
     */
    @PostMapping("/expandDatabases")
    @ResponseBody
    public RestResult expandDatabases(HttpServletRequest request) {
        try {
            return RestResult.restSuccess(databaseSyncService.expandDatabases(getParams(request)));
        } catch (Exception e) {
            logger.error(e.getLocalizedMessage(), e);
            return RestResult.restFail(e.getMessage());
        }
    }

    /**
     * 从整库迁移任务一键创建数据对比任务。
     * <p>按迁移任务的每个同步映射(mappingId)关联生成订正校验任务
     * (自动复制源/目标连接器、库表与全部表组映射)，用于迁移/同步完成后的数据一致性对比。</p>
     *
     * @param id   整库迁移任务 ID
     * @param name 对比任务名称前缀(可选, 默认“任务名-数据对比”)
     * @return 创建的对比任务 ID 列表(与映射一一对应)
     */
    @PostMapping("/createValidateSync")
    @ResponseBody
    public RestResult createValidateSync(@RequestParam("id") String id,
                                         @RequestParam(value = "name", required = false) String name) {
        try {
            DatabaseSyncTaskVO task = databaseSyncService.get(id);
            Assert.notNull(task, "整库迁移任务不存在");
            Assert.notEmpty(task.getDatabaseMappings(), "该任务缺少库映射, 无法发起数据对比");
            String prefix = org.dbdatasync.common.util.StringUtil.isNotBlank(name) ? name
                    : task.getName() + "-数据对比";
            List<String> created = new ArrayList<>();
            for (int i = 0; i < task.getDatabaseMappings().size(); i++) {
                Map<String, String> params = new HashMap<>();
                params.put("databaseSyncTaskId", id);
                params.put("mappingIndex", String.valueOf(i));
                params.put("name", prefix);
                created.add(validateSyncService.add(params));
            }
            return RestResult.restSuccess(created);
        } catch (Exception e) {
            logger.error(e.getLocalizedMessage(), e);
            return RestResult.restFail(e.getMessage());
        }
    }

    /**
     * 预览连接器下表列表（新增页树形选择，滚动分页；offset/limit 由前端传入）
     */
    @PostMapping("/searchResult")
    @ResponseBody
    public RestResult searchResult(HttpServletRequest request) {
        try {
            return RestResult.restSuccess(databaseSyncService.searchResult(getParams(request)));
        } catch (Exception e) {
            logger.error(e.getLocalizedMessage(), e);
            return RestResult.restFail(e.getMessage());
        }
    }

    /**
     * Wave83：任务分片进度（只读，加入 RBAC 白名单）：每表分片总数 / 已完成分片数 / 表级状态 / 断点页码游标。
     * 数据与迁移执行侧 FullTableProgressUtil 同源（Meta.snapshot.tableProgress）。
     */
    @PostMapping("/sliceProgress")
    @ResponseBody
    public RestResult sliceProgress(HttpServletRequest request) {
        try {
            return RestResult.restSuccess(databaseSyncService.sliceProgress(getParams(request).get("taskId")));
        } catch (Exception e) {
            logger.error(e.getLocalizedMessage(), e);
            return RestResult.restFail(e.getMessage());
        }
    }

    /**
     * Wave110：整库迁移任务级进度汇总（只读）——表级完成数/分片级进度/百分比/运行态，
     * 详情页任务级进度条数据源。
     */
    @PostMapping("/taskProgress")
    @ResponseBody
    public RestResult taskProgress(HttpServletRequest request) {
        try {
            return RestResult.restSuccess(databaseSyncService.taskProgress(getParams(request).get("taskId")));
        } catch (Exception e) {
            logger.error(e.getLocalizedMessage(), e);
            return RestResult.restFail(e.getMessage());
        }
    }

    /**
     * Wave113：表结构对比（只读）——两侧列集合差异（仅源有/仅目标有/类型不一致/
     * 主键不一致/长度不一致/一致列），对标 NineData Schema 比对。
     */
    @PostMapping("/schemaDiff")
    @ResponseBody
    public RestResult schemaDiff(HttpServletRequest request) {
        try {
            return RestResult.restSuccess(databaseSyncService.schemaDiff(getParams(request)));
        } catch (Exception e) {
            logger.error(e.getLocalizedMessage(), e);
            return RestResult.restFail(e.getMessage());
        }
    }

    /**
     * Wave115：多表批量表结构对比（只读）——同侧连接器/库下一组表对
     * （tablePairs 每行「源表|目标表」）的差异列表；单表失败降级为错误项不影响整批。
     */
    @PostMapping("/schemaDiffBatch")
    @ResponseBody
    public RestResult schemaDiffBatch(HttpServletRequest request) {
        try {
            return RestResult.restSuccess(databaseSyncService.schemaDiffBatch(getParams(request)));
        } catch (Exception e) {
            logger.error(e.getLocalizedMessage(), e);
            return RestResult.restFail(e.getMessage());
        }
    }

    /**
     * Wave117：结构对比结果 CSV 导出（只读文件下载）——批量对比逐表差异摘要；
     * UTF-8 BOM + 中文表头；错误返回 JSON（与重推历史导出模式一致）。
     */
    /**
     * Wave118：任务表组生成结构对比表对（只读）——每表组「源表|目标表」，
     * 前端批量模式一键导入（迁移任务 → 结构检查联动）。
     */
    @PostMapping("/schemaDiffTaskPairs")
    @ResponseBody
    public RestResult schemaDiffTaskPairs(HttpServletRequest request) {
        try {
            return RestResult.restSuccess(databaseSyncService.schemaDiffTaskPairs(getParams(request).get("taskId")));
        } catch (Exception e) {
            logger.error(e.getLocalizedMessage(), e);
            return RestResult.restFail(e.getMessage());
        }
    }

    /**
     * Wave119：两侧行数对比（只读）——批量表对逐表 COUNT(1) 一致性（轻量数据校验，
     * 结构对比之后的自然验证层）。
     */
    @PostMapping("/rowCountCompare")
    @ResponseBody
    public RestResult rowCountCompare(HttpServletRequest request) {
        try {
            return RestResult.restSuccess(databaseSyncService.rowCountCompare(getParams(request)));
        } catch (Exception e) {
            logger.error(e.getLocalizedMessage(), e);
            return RestResult.restFail(e.getMessage());
        }
    }

    /**
     * Wave155：特征列对比（只读）——批量表对 × 列清单按列聚合特征核对源/目标
     * （COUNT(*)/COUNT(col)/COUNT(DISTINCT col)/MIN/MAX 五特征，数值语义判等）。
     */
    @PostMapping("/columnProfile")
    @ResponseBody
    public RestResult columnProfile(HttpServletRequest request) {
        try {
            return RestResult.restSuccess(columnProfileService.columnProfileCompare(getParams(request)));
        } catch (Exception e) {
            logger.error(e.getLocalizedMessage(), e);
            return RestResult.restFail(e.getMessage());
        }
    }

    /**
     * Wave155：特征列对比 CSV 导出（只读文件下载）——每列一行特征一致性摘要；
     * UTF-8 BOM + 中文表头 + X-Export-Rows（与其他导出模式一致）。
     */
    @PostMapping("/columnProfileExport")
    @ResponseBody
    public ResponseEntity<byte[]> columnProfileExport(HttpServletRequest request) {
        try {
            String csv = columnProfileService.exportColumnProfileCsv(getParams(request));
            String stamp = new java.text.SimpleDateFormat("yyyyMMddHHmmss").format(new java.util.Date());
            String encoded = java.net.URLEncoder.encode("特征列对比-" + stamp + ".csv", "UTF-8").replace("+", "%20");
            org.springframework.http.HttpHeaders headers = new org.springframework.http.HttpHeaders();
            headers.setContentType(org.springframework.http.MediaType.parseMediaType("text/csv;charset=UTF-8"));
            headers.set(org.springframework.http.HttpHeaders.CONTENT_DISPOSITION,
                    "attachment; filename=\"column-profile-" + stamp + ".csv\"; filename*=UTF-8''" + encoded);
            headers.set("X-Export-Rows", String.valueOf(countCsvDataRows(csv)));
            return ResponseEntity.ok().headers(headers).body(csv.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        } catch (Exception e) {
            logger.error("特征列对比 CSV 导出失败", e);
            org.springframework.http.HttpHeaders errorHeaders = new org.springframework.http.HttpHeaders();
            errorHeaders.setContentType(org.springframework.http.MediaType.parseMediaType("application/json;charset=UTF-8"));
            byte[] body = com.alibaba.fastjson2.JSON.toJSONString(RestResult.restFail("特征列对比 CSV 导出失败：" + e.getMessage()))
                    .getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return ResponseEntity.status(500).headers(errorHeaders).body(body);
        }
    }

    /**
     * Wave122：联合检查结果 CSV 导出（只读文件下载）——双维度摘要逐表一行；
     * UTF-8 BOM + 中文表头 + X-Export-Rows（与其他导出模式一致）。
     */
    @PostMapping("/unifiedExport")
    @ResponseBody
    public ResponseEntity<byte[]> unifiedExport(HttpServletRequest request) {
        try {
            String csv = databaseSyncService.exportUnifiedCsv(getParams(request));
            String stamp = new java.text.SimpleDateFormat("yyyyMMddHHmmss").format(new java.util.Date());
            String encoded = java.net.URLEncoder.encode("联合检查-" + stamp + ".csv", "UTF-8").replace("+", "%20");
            org.springframework.http.HttpHeaders headers = new org.springframework.http.HttpHeaders();
            headers.setContentType(org.springframework.http.MediaType.parseMediaType("text/csv;charset=UTF-8"));
            headers.set(org.springframework.http.HttpHeaders.CONTENT_DISPOSITION,
                    "attachment; filename=\"unified-" + stamp + ".csv\"; filename*=UTF-8''" + encoded);
            headers.set("X-Export-Rows", String.valueOf(countCsvDataRows(csv)));
            return ResponseEntity.ok().headers(headers).body(csv.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        } catch (Exception e) {
            logger.error("联合检查 CSV 导出失败", e);
            org.springframework.http.HttpHeaders errorHeaders = new org.springframework.http.HttpHeaders();
            errorHeaders.setContentType(org.springframework.http.MediaType.parseMediaType("application/json;charset=UTF-8"));
            byte[] body = com.alibaba.fastjson2.JSON.toJSONString(RestResult.restFail("联合检查 CSV 导出失败：" + e.getMessage()))
                    .getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return ResponseEntity.status(500).headers(errorHeaders).body(body);
        }
    }
    /**
     * Wave126：校验模式建议（只读）——联合检查结果驱动 validate-sync 模式推荐
     * （full 逐行 / sample 抽样 / health 健康抽查 / none 不建议——先修复）。
     */
    @PostMapping("/validateSuggest")
    @ResponseBody
    public RestResult validateSuggest(HttpServletRequest request) {
        try {
            return RestResult.restSuccess(databaseSyncService.validateSuggest(getParams(request)));
        } catch (Exception e) {
            logger.error(e.getLocalizedMessage(), e);
            return RestResult.restFail(e.getMessage());
        }
    }
    /**
     * Wave121：联合检查（只读）——批量表对「结构差异 + 行数一致性」双维度一次调用
     * （结构对比与行数对比的联合摘要，前端「联合检查」入口）。
     */
    @PostMapping("/unifiedCompare")
    @ResponseBody
    public RestResult unifiedCompare(HttpServletRequest request) {
        try {
            return RestResult.restSuccess(databaseSyncService.unifiedCompare(getParams(request)));
        } catch (Exception e) {
            logger.error(e.getLocalizedMessage(), e);
            return RestResult.restFail(e.getMessage());
        }
    }
    /**
     * Wave120：行数对比结果 CSV 导出（只读文件下载）——逐表行数一致性摘要；
     * UTF-8 BOM + 中文表头 + X-Export-Rows（与结构对比导出模式一致）。
     */
    @PostMapping("/rowCountExport")
    @ResponseBody
    public ResponseEntity<byte[]> rowCountExport(HttpServletRequest request) {
        try {
            String csv = databaseSyncService.exportRowCountCsv(getParams(request));
            String stamp = new java.text.SimpleDateFormat("yyyyMMddHHmmss").format(new java.util.Date());
            String encoded = java.net.URLEncoder.encode("行数对比-" + stamp + ".csv", "UTF-8").replace("+", "%20");
            org.springframework.http.HttpHeaders headers = new org.springframework.http.HttpHeaders();
            headers.setContentType(org.springframework.http.MediaType.parseMediaType("text/csv;charset=UTF-8"));
            headers.set(org.springframework.http.HttpHeaders.CONTENT_DISPOSITION,
                    "attachment; filename=\"row-count-" + stamp + ".csv\"; filename*=UTF-8''" + encoded);
            headers.set("X-Export-Rows", String.valueOf(countCsvDataRows(csv)));
            return ResponseEntity.ok().headers(headers).body(csv.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        } catch (Exception e) {
            logger.error("行数对比 CSV 导出失败", e);
            org.springframework.http.HttpHeaders errorHeaders = new org.springframework.http.HttpHeaders();
            errorHeaders.setContentType(org.springframework.http.MediaType.parseMediaType("application/json;charset=UTF-8"));
            byte[] body = com.alibaba.fastjson2.JSON.toJSONString(RestResult.restFail("行数对比 CSV 导出失败：" + e.getMessage()))
                    .getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return ResponseEntity.status(500).headers(errorHeaders).body(body);
        }
    }
    /**
     * Wave117：结构对比结果 CSV 导出（只读文件下载）——批量对比逐表差异摘要；
     * UTF-8 BOM + 中文表头；错误返回 JSON（与重推历史导出模式一致）。
     */
    @PostMapping("/schemaDiffExport")
    @ResponseBody
    public ResponseEntity<byte[]> schemaDiffExport(HttpServletRequest request) {
        try {
            String csv = databaseSyncService.exportSchemaDiffCsv(getParams(request));
            String stamp = new java.text.SimpleDateFormat("yyyyMMddHHmmss").format(new java.util.Date());
            String encoded = java.net.URLEncoder.encode("结构对比-" + stamp + ".csv", "UTF-8").replace("+", "%20");
            org.springframework.http.HttpHeaders headers = new org.springframework.http.HttpHeaders();
            headers.setContentType(org.springframework.http.MediaType.parseMediaType("text/csv;charset=UTF-8"));
            headers.set(org.springframework.http.HttpHeaders.CONTENT_DISPOSITION,
                    "attachment; filename=\"schema-diff-" + stamp + ".csv\"; filename*=UTF-8''" + encoded);
            headers.set("X-Export-Rows", String.valueOf(countCsvDataRows(csv)));
            return ResponseEntity.ok().headers(headers).body(csv.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        } catch (Exception e) {
            logger.error("结构对比 CSV 导出失败", e);
            org.springframework.http.HttpHeaders errorHeaders = new org.springframework.http.HttpHeaders();
            errorHeaders.setContentType(org.springframework.http.MediaType.parseMediaType("application/json;charset=UTF-8"));
            byte[] body = com.alibaba.fastjson2.JSON.toJSONString(RestResult.restFail("结构对比 CSV 导出失败：" + e.getMessage()))
                    .getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return ResponseEntity.status(500).headers(errorHeaders).body(body);
        }
    }

    /**
     * Wave88：按表映射查询逐行失败明细（只读，加入 RBAC 白名单）：TASK_DETAIL 中 IS_SUCCESS=FAIL
     * 的行（可重试级与死信级统一来源）；行 id 用于 POST /monitor/sync（metaId=tableGroupId）重推。
     */
    @PostMapping("/failRows")
    @ResponseBody
    public RestResult failRows(HttpServletRequest request) {
        try {
            Map<String, String> params = getParams(request);
            String taskId = params.get("taskId");
            String tableGroupId = params.get("tableGroupId");
            int limit = NumberUtil.toInt(params.get("limit"), 200);
            return RestResult.restSuccess(databaseSyncService.failRows(taskId, tableGroupId, limit));
        } catch (Exception e) {
            logger.error(e.getLocalizedMessage(), e);
            return RestResult.restFail(e.getMessage());
        }
    }

    @PostMapping("/previewTables")
    @ResponseBody
    public RestResult previewTables(HttpServletRequest request) {
        try {
            return RestResult.restSuccess(databaseSyncService.previewTables(getParams(request)));
        } catch (Exception e) {
            logger.error(e.getLocalizedMessage(), e);
            return RestResult.restFail(e.getMessage());
        }
    }

    /** Wave117：统计 CSV 数据行数（不含表头；BOM 前缀剥离 + CRLF 分行） */
    static int countCsvDataRows(String csv) {
        if (csv == null || csv.isEmpty()) {
            return 0;
        }
        String body = csv.startsWith("\ufeff") ? csv.substring(1) : csv;
        String[] lines = body.split("\r\n");
        return Math.max(0, lines.length - 1);
    }

}
