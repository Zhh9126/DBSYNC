/**
 * DBDataSync Copyright 2020-2024 All Rights Reserved.
 */
package org.dbdatasync.web.controller.monitor;

import org.dbdatasync.biz.BizException;
import org.dbdatasync.biz.ConnectorService;
import org.dbdatasync.biz.DataSyncService;
import org.dbdatasync.biz.MappingService;
import org.dbdatasync.biz.MonitorService;
import org.dbdatasync.biz.enums.MetricEnum;
import org.dbdatasync.biz.model.AppReportMetric;
import org.dbdatasync.biz.model.MetricResponse;
import org.dbdatasync.biz.model.Sample;
import org.dbdatasync.biz.vo.CpuVO;
import org.dbdatasync.biz.vo.DiskSpaceVO;
import org.dbdatasync.biz.vo.HistoryStackVO;
import org.dbdatasync.biz.vo.MemoryVO;
import org.dbdatasync.biz.vo.MetaVO;
import org.dbdatasync.biz.vo.RestResult;
import org.dbdatasync.common.util.CollectionUtils;
import org.dbdatasync.common.util.DateFormatUtil;
import org.dbdatasync.common.util.StringUtil;
import org.dbdatasync.manager.impl.PreloadTemplate;
import org.dbdatasync.sdk.constant.ConfigConstant;
import org.dbdatasync.web.controller.BaseController;
import org.dbdatasync.web.controller.monitor.impl.CpuValueFormatter;
import org.dbdatasync.web.controller.monitor.impl.GBValueFormatter;
import org.dbdatasync.web.controller.monitor.impl.MemoryValueFormatter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.HealthComponent;
import org.springframework.boot.actuate.health.HealthEndpoint;
import org.springframework.boot.actuate.health.SystemHealth;
import org.springframework.boot.actuate.metrics.MetricsEndpoint;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Controller;
import org.springframework.ui.ModelMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import oshi.SystemInfo;
import oshi.hardware.CentralProcessor;
import oshi.hardware.GlobalMemory;

import javax.annotation.Resource;
import javax.servlet.http.HttpServletRequest;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;

@Controller
@RequestMapping("/monitor")
public class MonitorController extends BaseController {

    private final Logger logger = LoggerFactory.getLogger(getClass());

    private final SystemInfo systemInfo = new SystemInfo();
    private final CentralProcessor processor = systemInfo.getHardware().getProcessor();
    private final GlobalMemory globalMemory = systemInfo.getHardware().getMemory();
    private long[] prevTicks = processor.getSystemCpuLoadTicks();
    private final static int COUNT = 60;
    private final CpuVO cpu = new CpuVO();
    private final MemoryVO memory = new MemoryVO();
    private final DiskSpaceVO disk = new DiskSpaceVO();

    @Resource
    private MonitorService monitorService;

    @Resource
    private DataSyncService dataSyncService;

    /** Wave100：服务端批量重推编排（进度可查） */
    @Resource
    private org.dbdatasync.biz.replay.ReplayBatchService replayBatchService;

    @Resource
    private ConnectorService connectorService;

    @Resource
    private MappingService mappingService;

    @Resource
    private PreloadTemplate preloadTemplate;

    @Resource
    private MetricsEndpoint metricsEndpoint;

    @Resource
    private HealthEndpoint healthEndpoint;

    @Resource
    private CpuValueFormatter cpuValueFormatter;

    @Resource
    private MemoryValueFormatter memoryValueFormatter;

    @Resource
    private GBValueFormatter gbValueFormatter;

    @RequestMapping("")
    public String index(HttpServletRequest request, ModelMap model) {
        initEditionInfo(model);
        return "monitor/list.html";
    }

    @GetMapping("/page/retry")
    public String page(ModelMap model, String metaId, String messageId) {
        // Wave32：菜单/直接访问该页时没有 metaId，原实现 Assert.notNull 抛 500。
        // 改为返回带明确指引的页面，不再让缺少参数变成服务端错误。
        if (StringUtil.isBlank(metaId)) {
            model.put("invalidReason",
                    "缺少 metaId / messageId：请从「同步结果详情 → 查看事件明细」列表行的重试入口进入，不要直接访问本页。");
            return "monitor/retry.html";
        }
        MetaVO metaVo = monitorService.getMetaVo(metaId);
        model.put("meta", metaVo);
        model.put("mapping", mappingService.getMapping(metaVo.getTaskId()));
        model.put("message", dataSyncService.getMessageVo(metaId, messageId));
        return "monitor/retry.html";
    }

    @Scheduled(fixedRate = 5000)
    public void recordHistoryStackMetric() {
        collectCpu();
        collectMemory();
        collectDiskSpace();
    }

    @Scheduled(fixedRate = 10000)
    public void refreshConnectorHealth() {
        if (preloadTemplate.isPreloadCompleted()) {
            connectorService.refreshHealth();
        }
    }

    @Scheduled(fixedRate = 30000)
    public void deleteExpiredDataAndLog() {
        if (preloadTemplate.isPreloadCompleted()) {
            monitorService.deleteExpiredDataAndLog();
        }
    }

    @PostMapping("/queryMeta")
    @ResponseBody
    public RestResult queryMeta(HttpServletRequest request) {
        try {
            Map<String, String> params = getParams(request);
            return RestResult.restSuccess(monitorService.queryMeta(params));
        } catch (Exception e) {
            logger.error(e.getLocalizedMessage(), e);
            return RestResult.restFail(e.getMessage());
        }
    }

    @PostMapping("/queryData")
    @ResponseBody
    public RestResult queryData(HttpServletRequest request) {
        try {
            Map<String, String> params = getParams(request);
            return RestResult.restSuccess(monitorService.queryData(params));
        } catch (Exception e) {
            logger.error(e.getLocalizedMessage(), e);
            return RestResult.restFail(e.getMessage());
        }
    }

    /**
     * 仪表盘下钻：跨驱动聚合的同步数据明细
     */
    @PostMapping("/queryAllData")
    @ResponseBody
    public RestResult queryAllData(HttpServletRequest request) {
        try {
            Map<String, String> params = getParams(request);
            return RestResult.restSuccess(monitorService.queryAllData(params));
        } catch (Exception e) {
            logger.error(e.getLocalizedMessage(), e);
            return RestResult.restFail(e.getMessage());
        }
    }

    /**
     * 全局同步数据明细页（仪表盘各统计卡片下钻目标）
     */
    @GetMapping("/page/data")
    public String pageData(ModelMap model,
                           @RequestParam(value = "status", required = false) String status,
                           @RequestParam(value = "event", required = false) String event) {
        model.put("drillStatus", status == null ? "" : status.trim());
        model.put("drillEvent", event == null ? "" : event.trim());
        return "monitor/data.html";
    }

    @PostMapping("/queryLog")
    @ResponseBody
    public RestResult queryLog(HttpServletRequest request) {
        try {
            Map<String, String> params = getParams(request);
            return RestResult.restSuccess(monitorService.queryLog(params));
        } catch (Exception e) {
            logger.error(e.getLocalizedMessage(), e);
            return RestResult.restFail(e.getMessage());
        }
    }

    @PostMapping("/sync")
    @ResponseBody
    public RestResult sync(HttpServletRequest request) {
        try {
            Map<String, String> params = getParams(request);
            return RestResult.restSuccess(dataSyncService.sync(params));
        } catch (Exception e) {
            logger.error(e.getLocalizedMessage(), e);
            return RestResult.restFail(e.getMessage());
        }
    }

    /**
     * Wave100：服务端批量重推——一次提交全部失败行，服务端单线程串行重推并返回
     * 批次 ID；进度走 /monitor/syncBatchProgress 轮询（替代 Wave89 前端逐行串行
     * HTTP 的模式：每行一个往返、关页即失进度、无整体视图）。
     * 参数：metaId=任务级 Meta ID（兜底）、messageIds=失败行 ID 逗号分隔、
     * rowMetaIds=行级 Meta ID 逗号分隔（与 messageIds 对齐，缺省用 metaId）、
     * migration=1 表示整库迁移直写场景。
     */
    @PostMapping("/syncBatch")
    @ResponseBody
    public RestResult syncBatch(HttpServletRequest request) {
        try {
            Map<String, String> params = getParams(request);
            List<Map<String, String>> items = buildReplayItems(params);
            return RestResult.restSuccess(replayBatchService.startBatch(items));
        } catch (Exception e) {
            logger.error(e.getLocalizedMessage(), e);
            return RestResult.restFail(e.getMessage());
        }
    }

    /** 解析批量重推参数为单行重推项列表（metaId/messageId/migration 原样透传） */
    private List<Map<String, String>> buildReplayItems(Map<String, String> params) {
        String metaId = params.get("metaId");
        if (StringUtil.isBlank(metaId)) {
            throw new BizException("The metaId is null.");
        }
        String messageIds = params.get("messageIds");
        if (StringUtil.isBlank(messageIds)) {
            throw new BizException("The messageIds is null.");
        }
        boolean migration = "1".equals(params.get("migration")) || "true".equalsIgnoreCase(params.get("migration"));
        String[] ids = messageIds.split(",");
        String rowMetaIds = params.get("rowMetaIds");
        String[] rows = StringUtil.isBlank(rowMetaIds) ? new String[0] : rowMetaIds.split(",");
        List<Map<String, String>> items = new ArrayList<>(ids.length);
        for (int i = 0; i < ids.length; i++) {
            String messageId = ids[i] == null ? "" : ids[i].trim();
            if (StringUtil.isBlank(messageId)) {
                continue;
            }
            Map<String, String> item = new java.util.HashMap<>(4);
            item.put("metaId", i < rows.length && StringUtil.isNotBlank(rows[i]) ? rows[i].trim() : metaId);
            item.put("messageId", messageId);
            item.put("migration", migration ? "1" : "0");
            items.add(item);
        }
        if (items.isEmpty()) {
            throw new BizException("messageIds 解析后为空");
        }
        return items;
    }

    /**
     * Wave100：批量重推进度查询（只读）——返回 total/done/ok/failed/running/
     * finished/current/startTime/endTime/costMs/errors（前 10 条失败摘要）。
     */
    @PostMapping("/syncBatchProgress")
    @ResponseBody
    public RestResult syncBatchProgress(HttpServletRequest request) {
        try {
            Map<String, String> params = getParams(request);
            return RestResult.restSuccess(replayBatchService.getProgress(params.get("batchId")));
        } catch (Exception e) {
            logger.error(e.getLocalizedMessage(), e);
            return RestResult.restFail(e.getMessage());
        }
    }

    /**
     * Wave101：批量重推历史批次分页查询（只读）——批次完成时统计快照已落 LOG 存储
     * （type=replay_batch），服务重启后仍可查；返回 batchId/total/ok/failed/costMs/
     * startTime/endTime/errors（前 10 条失败摘要）。清空日志会连带清除历史。
     */
    @PostMapping("/syncBatchHistory")
    @ResponseBody
    public RestResult syncBatchHistory(HttpServletRequest request) {
        try {
            Map<String, String> params = getParams(request);
            int pageNum = org.dbdatasync.common.util.NumberUtil.toInt(params.get("pageNum"), 1);
            int pageSize = org.dbdatasync.common.util.NumberUtil.toInt(params.get("pageSize"), 10);
            return RestResult.restSuccess(replayBatchService.history(pageNum, pageSize));
        } catch (Exception e) {
            logger.error(e.getLocalizedMessage(), e);
            return RestResult.restFail(e.getMessage());
        }
    }

    /**
     * Wave108：重推历史保留天数信息（只读）——历史批次弹窗联动提示用：
     * 返回当前生效保留天数 / 默认天数 / 是否使用默认值（未配置或非法回落）。
     */
    @PostMapping("/syncBatchRetentionDays")
    @ResponseBody
    public RestResult syncBatchRetentionDays() {
        try {
            return RestResult.restSuccess(replayBatchService.retentionInfo());
        } catch (Exception e) {
            logger.error(e.getLocalizedMessage(), e);
            return RestResult.restFail(e.getMessage());
        }
    }

    /**
     * Wave109：重推历史批次 CSV 导出（只读文件下载，对标 NineData 历史导出）——
     * UTF-8 BOM + CSV 转义（逗号/引号/换行），行上限 5000（非法值按 1000 兜底）；
     * 错误时返回 JSON（与 AuditLogController 导出模式一致）。
     */
    @PostMapping("/syncBatchHistoryExport")
    @ResponseBody
    public ResponseEntity<byte[]> syncBatchHistoryExport(HttpServletRequest request) {
        try {
            Map<String, String> params = getParams(request);
            int maxRows = org.dbdatasync.common.util.NumberUtil.toInt(params.get("maxRows"), 1000);
            // Wave111：导出筛选联动——完成时间窗 [startTime, endTime]（毫秒）+ 仅含失败批次
            Long startTime = parseNullableMillis(params.get("startTime"));
            Long endTime = parseNullableMillis(params.get("endTime"));
            boolean onlyFailed = "1".equals(params.get("onlyFailed")) || "true".equalsIgnoreCase(params.get("onlyFailed"));
            String csv = replayBatchService.exportHistoryCsv(maxRows, startTime, endTime, onlyFailed);
            String stamp = new java.text.SimpleDateFormat("yyyyMMddHHmmss").format(new java.util.Date());
            String encoded = java.net.URLEncoder.encode("重推历史-" + stamp + ".csv", "UTF-8").replace("+", "%20");
            org.springframework.http.HttpHeaders headers = new org.springframework.http.HttpHeaders();
            headers.setContentType(org.springframework.http.MediaType.parseMediaType("text/csv;charset=UTF-8"));
            headers.set(org.springframework.http.HttpHeaders.CONTENT_DISPOSITION,
                    "attachment; filename=\"replay-history-" + stamp + ".csv\"; filename*=UTF-8''" + encoded);
            // Wave112：导出行数元信息（数据行数，不含表头）——便于自动化消费免解析 CSV
            headers.set("X-Export-Rows", String.valueOf(countCsvDataRows(csv)));
            return ResponseEntity.ok().headers(headers).body(csv.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        } catch (Exception e) {
            logger.error("重推历史 CSV 导出失败", e);
            org.springframework.http.HttpHeaders errorHeaders = new org.springframework.http.HttpHeaders();
            errorHeaders.setContentType(org.springframework.http.MediaType.parseMediaType("application/json;charset=UTF-8"));
            byte[] body = com.alibaba.fastjson2.JSON.toJSONString(RestResult.restFail("重推历史 CSV 导出失败：" + e.getMessage()))
                    .getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return ResponseEntity.status(500).headers(errorHeaders).body(body);
        }
    }

    @PostMapping("/clearData")
    @ResponseBody
    public RestResult clearData(HttpServletRequest request) {
        try {
            Map<String, String> params = getParams(request);
            String id = params.get(ConfigConstant.CONFIG_MODEL_ID);
            if (StringUtil.isBlank(id)) {
                id = params.get("id");
            }
            String tableGroupId = params.get(ConfigConstant.DATA_TABLE_GROUP_ID);
            if (StringUtil.isBlank(tableGroupId)) {
                tableGroupId = params.get("tableGroupId");
            }
            return RestResult.restSuccess(monitorService.clearData(id, tableGroupId));
        } catch (Exception e) {
            logger.error(e.getLocalizedMessage(), e);
            return RestResult.restFail(e.getMessage());
        }
    }

    /**
     * 按需获取单条同步数据字段详情（不解列表 blob）
     */
    @PostMapping("/getDataDetail")
    @ResponseBody
    public RestResult getDataDetail(String metaId, String messageId) {
        try {
            return RestResult.restSuccess(dataSyncService.getMessageVo(metaId, messageId));
        } catch (Exception e) {
            logger.error(e.getLocalizedMessage(), e);
            return RestResult.restFail(e.getMessage());
        }
    }

    @PostMapping("/clearLog")
    @ResponseBody
    public RestResult clearLog() {
        try {
            return RestResult.restSuccess(monitorService.clearLog());
        } catch (Exception e) {
            logger.error(e.getLocalizedMessage(), e);
            return RestResult.restFail(e.getMessage());
        }
    }

    @ResponseBody
    @GetMapping("/metric")
    public RestResult metric() {
        try {
            AppReportMetric reportMetric = monitorService
                    .queryAppMetric(Stream.of(MetricEnum.THREADS_LIVE, MetricEnum.THREADS_PEAK).map(m->getMetricResponse(m.getCode())).collect(Collectors.toList()));
            reportMetric.setCpu(cpu);
            reportMetric.setMemory(memory);
            reportMetric.setDisk(disk);
            return RestResult.restSuccess(reportMetric);
        } catch (Exception e) {
            logger.error(e.getLocalizedMessage(), e);
            return RestResult.restFail(e.getMessage());
        }
    }

    @ResponseBody
    @GetMapping("/dashboard")
    public RestResult dashboard() {
        try {
            return RestResult.restSuccess(monitorService.queryDashboardMetric());
        } catch (Exception e) {
            logger.error(e.getLocalizedMessage(), e);
            return RestResult.restFail(e.getMessage());
        }
    }

    @ResponseBody
    @PostMapping("/queryActuator")
    public RestResult queryActuator(HttpServletRequest request) {
        try {
            Map<String, String> params = getParams(request);
            return RestResult.restSuccess(monitorService.queryActuator(params));
        } catch (Exception e) {
            logger.error(e.getLocalizedMessage(), e);
            return RestResult.restFail(e.getMessage());
        }
    }

    private void collectCpu() {
        collectStackMetric(MetricEnum.CPU_USAGE, cpu, cpuValueFormatter);
        // 采集瞬时数据
        long[] ticks = processor.getSystemCpuLoadTicks();
        if (prevTicks != null) {
            long user = ticks[CentralProcessor.TickType.USER.getIndex()] - prevTicks[CentralProcessor.TickType.USER.getIndex()];
            long nice = ticks[CentralProcessor.TickType.NICE.getIndex()] - prevTicks[CentralProcessor.TickType.NICE.getIndex()];
            long system = ticks[CentralProcessor.TickType.SYSTEM.getIndex()] - prevTicks[CentralProcessor.TickType.SYSTEM.getIndex()];
            long idle = ticks[CentralProcessor.TickType.IDLE.getIndex()] - prevTicks[CentralProcessor.TickType.IDLE.getIndex()];
            long total = user + nice + system + idle;

            // 防止除零错误：如果 total 为 0，说明 CPU tick 没有变化，使用默认值 0
            if (total == 0) {
                cpu.setUserPercent(BigDecimal.ZERO);
                cpu.setSysPercent(BigDecimal.ZERO);
                cpu.setTotalPercent(BigDecimal.ZERO);
            } else {
                // 用户态CPU使用率（user + nice）
                BigDecimal userCpuPercent = BigDecimal.valueOf(user + nice).divide(BigDecimal.valueOf(total), 6, RoundingMode.HALF_UP).multiply(BigDecimal.valueOf(100))
                        .setScale(2, RoundingMode.HALF_UP);
                cpu.setUserPercent(userCpuPercent);

                // 系统态CPU使用率
                BigDecimal systemCpuPercent = BigDecimal.valueOf(system).divide(BigDecimal.valueOf(total), 6, RoundingMode.HALF_UP).multiply(BigDecimal.valueOf(100)).setScale(2, RoundingMode.HALF_UP);
                cpu.setSysPercent(systemCpuPercent);

                // 总CPU使用率（非空闲时间）
                BigDecimal totalCpuPercent = BigDecimal.valueOf(total - idle).divide(BigDecimal.valueOf(total), 6, RoundingMode.HALF_UP).multiply(BigDecimal.valueOf(100))
                        .setScale(2, RoundingMode.HALF_UP);
                cpu.setTotalPercent(totalCpuPercent);
            }
            prevTicks = ticks;
        } else {
            cpu.setUserPercent(BigDecimal.ZERO);
            cpu.setSysPercent(BigDecimal.ZERO);
            cpu.setTotalPercent(BigDecimal.ZERO);
        }
    }

    private void collectMemory() {
        collectStackMetric(MetricEnum.MEMORY_USED, memory, memoryValueFormatter);
        // 系统 总内存
        memory.setSysTotal(gbValueFormatter.formatValue(globalMemory.getTotal()));
        // 系统 已使用
        memory.setSysUsed(gbValueFormatter.formatValue(globalMemory.getTotal() - globalMemory.getAvailable()));
        memory.setTotalPercent(formatPercent(memory.getSysUsed(), memory.getSysTotal()));
        // JVM 已使用
        memory.setJvmUsed(gbValueFormatter.formatValue(collectValue(MetricEnum.MEMORY_USED)));
        // JVM 总内存
        memory.setJvmTotal(gbValueFormatter.formatValue(collectValue(MetricEnum.MEMORY_MAX)));
    }

    private void collectDiskSpace() {
        SystemHealth health = (SystemHealth) healthEndpoint.health();
        Map<String, HealthComponent> details = health.getComponents();
        Health diskSpace = (Health) details.get("diskSpace");
        Map<String, Object> diskSpaceDetails = diskSpace.getDetails();
        // 总容量
        disk.setTotal(gbValueFormatter.formatValue(diskSpaceDetails.get("total")));
        // 剩余量
        disk.setFree(gbValueFormatter.formatValue(diskSpaceDetails.get("free")));
        // 已使用
        disk.setUsed(disk.getTotal().subtract(disk.getFree()));
        // 使用百分比
        disk.setUsedPercent(formatPercent(disk.getUsed(), disk.getTotal()));
    }

    private BigDecimal formatPercent(BigDecimal used, BigDecimal total) {
        if (total == null || total.compareTo(BigDecimal.ZERO) <= 0) {
            return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        }
        if (used == null) {
            return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        }
        BigDecimal percent = used.divide(total, 4, RoundingMode.HALF_UP).multiply(new BigDecimal("100"));
        return percent.setScale(2, RoundingMode.HALF_UP);
    }

    private MetricResponse getMetricResponse(String code) {
        MetricsEndpoint.MetricResponse metric = metricsEndpoint.metric(code, null);
        if (metric == null) {
            throw new IllegalArgumentException("不支持指标=" + code);
        }
        MetricResponse metricResponse = new MetricResponse();
        MetricEnum metricEnum = MetricEnum.getMetric(metric.getName());
        if (metricEnum == null) {
            throw new BizException(String.format("Metric code \"%s\" does not exist.", code));
        }
        metricResponse.setCode(metricEnum.getCode());
        metricResponse.setGroup(metricEnum.getGroup());
        metricResponse.setMetricName(metricEnum.getMetricName());
        if (!CollectionUtils.isEmpty(metric.getMeasurements())) {
            List<Sample> measurements = new ArrayList<>();
            metric.getMeasurements().forEach(s->measurements.add(new Sample(s.getStatistic().getTagValueRepresentation(), s.getValue())));
            metricResponse.setMeasurements(measurements);
        }
        return metricResponse;
    }

    private void collectStackMetric(MetricEnum metricEnum, HistoryStackVO stackVo, ValueFormatter<Object, Object> formatter) {
        MetricResponse metricResponse = getMetricResponse(metricEnum.getCode());
        List<Sample> measurements = metricResponse.getMeasurements();
        if (!CollectionUtils.isEmpty(measurements)) {
            stackVo.addValue(formatter.formatValue(measurements.get(0).getValue()));
            stackVo.addName(DateFormatUtil.getCurrentTime());
            optimizeStackOverflow(stackVo.getName());
            optimizeStackOverflow(stackVo.getValue());
        }
    }

    private Object collectValue(MetricEnum metricEnum) {
        MetricResponse metricResponse = getMetricResponse(metricEnum.getCode());
        List<Sample> measurements = metricResponse.getMeasurements();
        if (!CollectionUtils.isEmpty(measurements)) {
            return measurements.get(0).getValue();
        }
        return 0;
    }

    private void optimizeStackOverflow(List<Object> stack) {
        if (stack.size() >= COUNT) {
            stack.remove(0);
        }
    }


    /** Wave111：可空毫秒时间戳解析（空/非法返回 null——不限时间窗） */
    private static Long parseNullableMillis(String value) {
        if (value == null || value.trim().isEmpty()) {
            return null;
        }
        try {
            return Long.parseLong(value.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }


    /** Wave112：统计 CSV 数据行数（不含表头；与审计导出 X-Export 元信息模式一致） */
    static int countCsvDataRows(String csv) {
        if (csv == null || csv.isEmpty()) {
            return 0;
        }
        // BOM 后按 CRLF 分行；末行不带回车时也计入
        String body = csv.startsWith("\ufeff") ? csv.substring(1) : csv;
        String[] lines = body.split("\r\n");
        return Math.max(0, lines.length - 1);
    }

}