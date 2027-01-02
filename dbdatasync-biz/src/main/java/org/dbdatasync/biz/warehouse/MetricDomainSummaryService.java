/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.biz.warehouse;

import com.alibaba.fastjson2.JSONObject;
import org.springframework.stereotype.Service;

import javax.annotation.Resource;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Wave249：指标域能力总览与活力自检服务（方向 E 收口复盘——Wave209~248 演进盘点）。
 *
 * <p>编排：MetricService.allMetrics（指标目录）→ MetricQueryService.history（最近 MAX_HISTORY 条查询历史）→
 * MetricService.lineage（全量血缘）→ MetricDomainSummaryRegistry.buildSummary（目录/查询/血缘汇总 +
 * 能力编目就绪状态 + 综合健康度 + 摘要行）。只读——不写任何落盘文件。</p>
 *
 * @author DBDataSync
 * @version 2.9.0
 * @date 2027-01-02
 */
@Service("metricDomainSummaryService")
public class MetricDomainSummaryService {

    @Resource
    private MetricService metricService;

    @Resource
    private MetricQueryService metricQueryService;

    /**
     * 指标域总览（只读、无参）。
     *
     * @return MetricDomainSummaryRegistry.buildSummary 输出（含 health / capabilities / summaryLine）
     */
    public JSONObject domainSummary() {
        List<JSONObject> metrics = metricService.allMetrics();
        Map<String, String> query = new LinkedHashMap<String, String>();
        query.put("limit", String.valueOf(MetricQueryRegistry.MAX_HISTORY));
        List<JSONObject> runs = runList(metricQueryService.history(query));
        JSONObject lineage = metricService.lineage();
        return MetricDomainSummaryRegistry.buildSummary(metrics, runs, lineage);
    }

    /** 查询历史 → 运行清单（List 兼容；null 安全） */
    private static List<JSONObject> runList(JSONObject history) {
        List<JSONObject> out = new ArrayList<JSONObject>();
        Object raw = history == null ? null : history.get("runs");
        if (raw instanceof List) {
            for (Object item : (List<?>) raw) {
                if (item instanceof JSONObject) {
                    out.add((JSONObject) item);
                }
            }
        }
        return out;
    }
}