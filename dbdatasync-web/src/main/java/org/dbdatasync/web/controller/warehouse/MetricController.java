/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.web.controller.warehouse;

import org.dbdatasync.biz.vo.RestResult;
import org.dbdatasync.biz.warehouse.MetricDomainArchiveService;
import org.dbdatasync.biz.warehouse.MetricDomainSummaryService;
import org.dbdatasync.biz.warehouse.MetricHistoryDrillService;
import org.dbdatasync.biz.warehouse.MetricHotspotDrillService;
import org.dbdatasync.biz.warehouse.MetricHotspotService;
import org.dbdatasync.biz.warehouse.MetricLineageViewService;
import org.dbdatasync.biz.warehouse.MetricQueryService;
import org.dbdatasync.biz.warehouse.MetricService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import javax.annotation.Resource;
import javax.servlet.http.HttpServletRequest;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Wave209：数仓指标管理端点（方向 E——指标定义/目录/血缘）。
 *
 * <p>POST /warehouse/metrics/list|preview|lineage（只读白名单——目录查询/口径编译预览/血缘图）+
 * /warehouse/metrics/save|remove（写——指标定义与删除）。</p>
 *
 * @author DBDataSync
 * @version 2.9.0
 * @date 2027-01-01
 */
@RestController
@RequestMapping("/warehouse/metrics")
public class MetricController {

    private final Logger logger = LoggerFactory.getLogger(getClass());

    @Resource
    private MetricService metricService;

    @Resource
    private MetricQueryService metricQueryService;

    @Resource
    private MetricLineageViewService metricLineageViewService;

    @Resource
    private MetricHotspotService metricHotspotService;

    @Resource
    private MetricHistoryDrillService metricHistoryDrillService;

    @Resource
    private MetricHotspotDrillService metricHotspotDrillService;

    @Resource
    private MetricDomainSummaryService metricDomainSummaryService;

    @Resource
    private MetricDomainArchiveService metricDomainArchiveService;

    /** 指标目录（只读——domain/metricType/keyword 可选过滤 + 汇总） */
    @PostMapping("/list")
    public RestResult list(HttpServletRequest request) {
        try {
            return RestResult.restSuccess(metricService.list(getParams(request)));
        } catch (Exception e) {
            logger.warn("指标目录查询失败: {}", e.getMessage());
            return RestResult.restFail(e.getMessage());
        }
    }

    /** 指标定义（写，upsert）：metricName + calibreSql 必填 */
    @PostMapping("/save")
    public RestResult save(HttpServletRequest request) {
        try {
            return RestResult.restSuccess(metricService.define(getParams(request)));
        } catch (Exception e) {
            logger.warn("指标定义失败: {}", e.getMessage());
            return RestResult.restFail(e.getMessage());
        }
    }

    /** 指标删除（写，by id） */
    @PostMapping("/remove")
    public RestResult remove(HttpServletRequest request) {
        try {
            return RestResult.restSuccess(metricService.remove(getParams(request).get("id")));
        } catch (Exception e) {
            logger.warn("指标删除失败: {}", e.getMessage());
            return RestResult.restFail(e.getMessage());
        }
    }

    /** 口径编译预览（只读——引用展开/环校验/维度解析） */
    @PostMapping("/preview")
    public RestResult preview(HttpServletRequest request) {
        try {
            return RestResult.restSuccess(metricService.preview(getParams(request)));
        } catch (Exception e) {
            logger.warn("指标口径编译预览失败: {}", e.getMessage());
            return RestResult.restFail(e.getMessage());
        }
    }

    /** 指标目录浏览（只读——Wave211 主题域分组 + 维度索引 + 汇总） */
    @PostMapping("/catalog")
    public RestResult catalog(HttpServletRequest request) {
        try {
            return RestResult.restSuccess(metricService.catalog());
        } catch (Exception e) {
            logger.warn("指标目录浏览失败: {}", e.getMessage());
            return RestResult.restFail(e.getMessage());
        }
    }

    /** 指标血缘（只读——全量或 metricName 单指标子图：节点/依赖边/上游链/深度/拓扑序） */
    @PostMapping("/lineage")
    public RestResult lineage(HttpServletRequest request) {
        try {
            return RestResult.restSuccess(metricService.lineage(getParams(request).get("metricName")));
        } catch (Exception e) {
            logger.warn("指标血缘查询失败: {}", e.getMessage());
            return RestResult.restFail(e.getMessage());
        }
    }

    /** 指标血缘图可视化（只读——Wave242：分层布局 SVG；节点/依赖边/环徽标/图例；metricName 可选） */
    @PostMapping("/lineage-svg")
    public RestResult lineageSvg(HttpServletRequest request) {
        try {
            return RestResult.restSuccess(metricService.lineageSvg(getParams(request).get("metricName")));
        } catch (Exception e) {
            logger.warn("指标血缘图生成失败: {}", e.getMessage());
            return RestResult.restFail(e.getMessage());
        }
    }

    /** 指标血缘视图图（只读——Wave244：主题域过滤 + 查询执行标注 SVG；metricName/domain 可选） */
    @PostMapping("/lineage-view-svg")
    public RestResult lineageViewSvg(HttpServletRequest request) {
        try {
            return RestResult.restSuccess(metricLineageViewService.lineageViewSvg(getParams(request)));
        } catch (Exception e) {
            logger.warn("指标血缘视图图生成失败: {}", e.getMessage());
            return RestResult.restFail(e.getMessage());
        }
    }

    /** 指标慢查询热点排行（只读——Wave246：查询历史聚合 + 平均耗时分档 + 排行条形图 SVG；limit 可选） */
    @PostMapping("/hotspots")
    public RestResult hotspots(HttpServletRequest request) {
        try {
            return RestResult.restSuccess(metricHotspotService.hotspots(getParams(request)));
        } catch (Exception e) {
            logger.warn("指标慢查询热点排行生成失败: {}", e.getMessage());
            return RestResult.restFail(e.getMessage());
        }
    }

    /** 指标查询历史明细下钻（只读——Wave247：单指标筛选 + 统计 + 明细清单 + 耗时趋势折线 SVG；metricName/limit 可选） */
    @PostMapping("/history-drill")
    public RestResult historyDrill(HttpServletRequest request) {
        try {
            return RestResult.restSuccess(metricHistoryDrillService.historyDrill(getParams(request)));
        } catch (Exception e) {
            logger.warn("指标查询明细下钻失败: {}", e.getMessage());
            return RestResult.restFail(e.getMessage());
        }
    }

    /** 指标热点下钻联动（只读——Wave248：热点排行第 rank 名 → 该指标查询明细 + 趋势折线 SVG；rank / drillLimit 可选） */
    @PostMapping("/hotspot-drill")
    public RestResult hotspotDrill(HttpServletRequest request) {
        try {
            return RestResult.restSuccess(metricHotspotDrillService.hotspotDrill(getParams(request)));
        } catch (Exception e) {
            logger.warn("指标热点下钻联动失败: {}", e.getMessage());
            return RestResult.restFail(e.getMessage());
        }
    }

    /** 指标域能力总览与活力自检（只读——Wave249：目录/查询/血缘汇总 + 能力编目就绪状态 + 健康度 + 摘要行） */
    @PostMapping("/domain-summary")
    public RestResult domainSummary() {
        try {
            return RestResult.restSuccess(metricDomainSummaryService.domainSummary());
        } catch (Exception e) {
            logger.warn("指标域总览查询失败: {}", e.getMessage());
            return RestResult.restFail(e.getMessage());
        }
    }

    /** 指标域总览归档快照（写——Wave250：当期总览归档 + 同指纹刷新时间 + 环形保留 + 对比上次 + 趋势折线；maxKeep 可选） */
    @PostMapping("/domain-archive")
    public RestResult domainArchive(HttpServletRequest request) {
        try {
            return RestResult.restSuccess(metricDomainArchiveService.archive(getParams(request)));
        } catch (Exception e) {
            logger.warn("指标域归档失败: {}", e.getMessage());
            return RestResult.restFail(e.getMessage());
        }
    }

    /** 指标域归档查看（只读——Wave250：最新 / 上次 / 对比 / 趋势折线 SVG，不写落盘） */
    @PostMapping("/domain-archive-view")
    public RestResult domainArchiveView(HttpServletRequest request) {
        try {
            return RestResult.restSuccess(metricDomainArchiveService.archiveView(getParams(request)));
        } catch (Exception e) {
            logger.warn("指标域归档查看失败: {}", e.getMessage());
            return RestResult.restFail(e.getMessage());
        }
    }

    /** 指标查询执行（只读——口径 SQL 编译后在目标库执行取数，限制行数 + 结果历史落盘） */
    @PostMapping("/execute")
    public RestResult execute(HttpServletRequest request) {
        try {
            return RestResult.restSuccess(metricQueryService.execute(getParams(request)));
        } catch (Exception e) {
            logger.warn("指标查询执行失败: {}", e.getMessage());
            return RestResult.restFail(e.getMessage());
        }
    }

    /** 指标查询历史（只读——新 → 旧 + metricName 可选过滤） */
    @PostMapping("/history")
    public RestResult history(HttpServletRequest request) {
        try {
            return RestResult.restSuccess(metricQueryService.history(getParams(request)));
        } catch (Exception e) {
            logger.warn("指标查询历史查询失败: {}", e.getMessage());
            return RestResult.restFail(e.getMessage());
        }
    }

    /** 请求参数提取 */
    private Map<String, String> getParams(HttpServletRequest request) {
        Map<String, String> params = new LinkedHashMap<>();
        request.getParameterMap().forEach((k, v) -> params.put(k, v != null && v.length > 0 ? v[0] : ""));
        return params;
    }
}