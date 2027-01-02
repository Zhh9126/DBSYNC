/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.web.controller.warehouse;

import org.dbdatasync.biz.vo.RestResult;
import org.dbdatasync.biz.warehouse.QualityReportService;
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
 * Wave208：数仓质量报告端点（方向 D 收尾——报告历史与手动全量轮询）。
 *
 * <p>POST /warehouse/quality/reports（只读白名单——报告历史查询）+
 * POST /warehouse/quality/reports/run（只读白名单——手动触发全量质量轮询，
 * 与 /bindings/run 同语义：执行检查不改业务数据）。</p>
 *
 * <p>Wave222：报告趋势与阈值告警——/reports/trend（只读白名单）、/reports/alerts（只读白名单）、
 * /reports/alert-config（只读白名单）、/reports/export（只读白名单）、/reports/alert-save（写）、
 * /reports/alerts/mark-read（写）。</p>
 *
 * @author DBDataSync
 * @version 2.2.1
 * @date 2027-01-02
 */
@RestController
@RequestMapping("/warehouse/quality")
public class QualityReportController {

    private final Logger logger = LoggerFactory.getLogger(getClass());

    @Resource
    private QualityReportService qualityReportService;

    /** 报告历史（只读——limit 缺省 20，新 → 旧，附最近一轮 latest） */
    @PostMapping("/reports")
    public RestResult history(HttpServletRequest request) {
        try {
            Map<String, String> params = getParams(request);
            Integer limit = null;
            String raw = params.get("limit");
            if (raw != null && !raw.trim().isEmpty()) {
                try {
                    limit = Integer.parseInt(raw.trim());
                } catch (NumberFormatException e) {
                    limit = null;
                }
            }
            return RestResult.restSuccess(qualityReportService.history(limit));
        } catch (Exception e) {
            logger.warn("质量报告历史查询失败: {}", e.getMessage());
            return RestResult.restFail(e.getMessage());
        }
    }

    /** 手动全量质量轮询（只读执行——与定时调度同路径 runAll，巡检 0.8 段前置手动入口） */
    @PostMapping("/reports/run")
    public RestResult runAll(HttpServletRequest request) {
        try {
            return RestResult.restSuccess(qualityReportService.runAll());
        } catch (Exception e) {
            logger.warn("手动质量轮询失败: {}", e.getMessage());
            return RestResult.restFail(e.getMessage());
        }
    }

    /** Wave222：报告趋势分析（只读白名单——window 缺省取落盘配置 · 1~100） */
    @PostMapping("/reports/trend")
    public RestResult trend(HttpServletRequest request) {
        try {
            Map<String, String> params = getParams(request);
            return RestResult.restSuccess(qualityReportService.trend(params.get("window")));
        } catch (Exception e) {
            logger.warn("质量报告趋势分析失败: {}", e.getMessage());
            return RestResult.restFail(e.getMessage());
        }
    }

    /** Wave222：阈值告警查询（只读白名单——type 过滤 + limit 缺省 20 · 上限 100，新 → 旧） */
    @PostMapping("/reports/alerts")
    public RestResult alerts(HttpServletRequest request) {
        try {
            return RestResult.restSuccess(qualityReportService.alerts(getParams(request)));
        } catch (Exception e) {
            logger.warn("质量阈值告警查询失败: {}", e.getMessage());
            return RestResult.restFail(e.getMessage());
        }
    }

    /** Wave222：阈值告警配置与告警箱摘要（只读白名单） */
    @PostMapping("/reports/alert-config")
    public RestResult alertConfig() {
        try {
            return RestResult.restSuccess(qualityReportService.alertConfig());
        } catch (Exception e) {
            logger.warn("质量阈值告警配置查询失败: {}", e.getMessage());
            return RestResult.restFail(e.getMessage());
        }
    }

    /** Wave222：趋势 CSV 导出（只读白名单——limit 空 → 最近 100 轮 · 上限 100，旧 → 新时间升序） */
    @PostMapping("/reports/export")
    public RestResult export(HttpServletRequest request) {
        try {
            Map<String, String> params = getParams(request);
            return RestResult.restSuccess(qualityReportService.export(params.get("limit")));
        } catch (Exception e) {
            logger.warn("质量报告导出失败: {}", e.getMessage());
            return RestResult.restFail(e.getMessage());
        }
    }


    /** Wave234：规则维度趋势（只读白名单——ruleCode 可选过滤 + window 语义同 trend，按规则码聚合趋势） */
    @PostMapping("/reports/rule-trend")
    public RestResult ruleTrend(HttpServletRequest request) {
        try {
            Map<String, String> params = getParams(request);
            return RestResult.restSuccess(qualityReportService.ruleTrend(params.get("ruleCode"), params.get("window")));
        } catch (Exception e) {
            logger.warn("质量报告规则趋势查询失败: {}", e.getMessage());
            return RestResult.restFail(e.getMessage());
        }
    }

    /** Wave234：规则维度趋势 CSV 导出（只读白名单——每规则一行，问题规则优先排序） */
    @PostMapping("/reports/rule-export")
    public RestResult ruleExport(HttpServletRequest request) {
        try {
            Map<String, String> params = getParams(request);
            return RestResult.restSuccess(qualityReportService.ruleExport(params.get("limit")));
        } catch (Exception e) {
            logger.warn("质量报告规则趋势导出失败: {}", e.getMessage());
            return RestResult.restFail(e.getMessage());
        }
    }

    /** Wave239：规则维度趋势 SVG 图表（只读白名单——ruleCode / window 语义同 rule-trend，阈值虚线取落盘告警配置） */
    @PostMapping("/reports/rule-trend-svg")
    public RestResult ruleTrendSvg(HttpServletRequest request) {
        try {
            Map<String, String> params = getParams(request);
            return RestResult.restSuccess(qualityReportService.ruleTrendSvg(params.get("ruleCode"), params.get("window")));
        } catch (Exception e) {
            logger.warn("质量报告规则趋势图表生成失败: {}", e.getMessage());
            return RestResult.restFail(e.getMessage());
        }
    }

    /** Wave239：整体通过率趋势 SVG 图表（只读白名单——window 语义同 trend） */
    @PostMapping("/reports/trend-svg")
    public RestResult trendSvg(HttpServletRequest request) {
        try {
            Map<String, String> params = getParams(request);
            return RestResult.restSuccess(qualityReportService.trendSvg(params.get("window")));
        } catch (Exception e) {
            logger.warn("质量报告通过率趋势图表生成失败: {}", e.getMessage());
            return RestResult.restFail(e.getMessage());
        }
    }

    /** Wave222：保存阈值告警配置（写——passRateThreshold / consecutiveFailThreshold / window） */
    @PostMapping("/reports/alert-save")
    public RestResult alertSave(HttpServletRequest request) {
        try {
            return RestResult.restSuccess(qualityReportService.alertConfigSave(getParams(request)));
        } catch (Exception e) {
            logger.warn("质量阈值告警配置保存失败: {}", e.getMessage());
            return RestResult.restFail(e.getMessage());
        }
    }

    /** Wave222：标记质量告警全部已读（写——lastReadAt 落盘） */
    @PostMapping("/reports/alerts/mark-read")
    public RestResult alertsMarkRead() {
        try {
            return RestResult.restSuccess(qualityReportService.alertsMarkRead());
        } catch (Exception e) {
            logger.warn("质量阈值告警标记已读失败: {}", e.getMessage());
            return RestResult.restFail(e.getMessage());
        }
    }

    /** 质量看板聚合（只读白名单——Wave240：趋势/告警箱/通知/绑定四块一屏总览 + 综合状态） */
    @PostMapping("/reports/dashboard")
    public RestResult dashboard() {
        try {
            return RestResult.restSuccess(qualityReportService.dashboard());
        } catch (Exception e) {
            logger.warn("质量看板聚合查询失败: {}", e.getMessage());
            return RestResult.restFail(e.getMessage());
        }
    }

    /** 通知联动配置查询（只读白名单——Wave227：开关/冷却/通知数/未读 + webhook 脱敏） */
    @PostMapping("/reports/notify-config")
    public RestResult notifyConfig() {
        try {
            return RestResult.restSuccess(qualityReportService.notifyConfig());
        } catch (Exception e) {
            logger.warn("质量通知配置查询失败: {}", e.getMessage());
            return RestResult.restFail(e.getMessage());
        }
    }

    /** 通知历史（只读白名单——Wave227：新 → 旧 + 未读） */
    @PostMapping("/reports/notify-history")
    public RestResult notifyHistory(HttpServletRequest request) {
        try {
            String limitRaw = request.getParameter("limit");
            Integer limit = limitRaw == null || limitRaw.trim().isEmpty() ? null : Integer.valueOf(limitRaw.trim());
            return RestResult.restSuccess(qualityReportService.notifyHistory(limit));
        } catch (Exception e) {
            logger.warn("质量通知历史查询失败: {}", e.getMessage());
            return RestResult.restFail(e.getMessage());
        }
    }

    /** 通知配置保存（写——Wave227：开关/冷却 + webhook 三参） */
    @PostMapping("/reports/notify-save")
    public RestResult notifySave(HttpServletRequest request) {
        try {
            return RestResult.restSuccess(qualityReportService.notifySave(getParams(request)));
        } catch (Exception e) {
            logger.warn("质量通知配置保存失败: {}", e.getMessage());
            return RestResult.restFail(e.getMessage());
        }
    }

    /** 标记通知已读（写——Wave227） */
    @PostMapping("/reports/notify-mark-read")
    public RestResult notifyMarkRead() {
        try {
            return RestResult.restSuccess(qualityReportService.notifyMarkRead());
        } catch (Exception e) {
            logger.warn("质量通知已读标记失败: {}", e.getMessage());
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
