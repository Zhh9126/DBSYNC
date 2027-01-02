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
 * Wave244：指标血缘视图服务（方向 E 深化——主题域过滤 + 查询执行标注）。
 *
 * <p>编排：MetricService.lineage（全量/子图血缘）→ 指标目录（主题域）→ 指标查询历史（最近执行摘要）→
 * MetricLineageViewRegistry.buildView（过滤 + 标注 + SVG + 摘要行）。只读——不写任何落盘文件。</p>
 *
 * @author DBDataSync
 * @version 2.4.0
 * @date 2027-01-02
 */
@Service("metricLineageViewService")
public class MetricLineageViewService {

    @Resource
    private MetricService metricService;

    @Resource
    private MetricQueryService metricQueryService;

    /**
     * 指标血缘视图图（只读）：metricName（可选——单指标子图）+ domain（可选——主题域过滤）。
     *
     * @param params metricName / domain（均可空）
     * @return MetricLineageViewRegistry.buildView 输出（含 svg / executedCount / domain / summaryLine）
     */
    public JSONObject lineageViewSvg(Map<String, String> params) {
        String metricName = trimToNull(params == null ? null : params.get("metricName"));
        String domain = trimToNull(params == null ? null : params.get("domain"));
        JSONObject lineage = metricService.lineage(metricName);
        List<JSONObject> runs = runList(metricQueryService.history(new LinkedHashMap<String, String>()));
        List<JSONObject> metrics = metricService.allMetrics();
        return MetricLineageViewRegistry.buildView(lineage, runs, metrics, domain);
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

    private static String trimToNull(String raw) {
        if (raw == null) {
            return null;
        }
        String t = raw.trim();
        return t.isEmpty() ? null : t;
    }
}
