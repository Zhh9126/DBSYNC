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
 * Wave246：指标慢查询热点服务（方向 E 深化——查询历史聚合 + 平均耗时分档排行）。
 *
 * <p>编排：MetricQueryService.history（取最近 MAX_HISTORY 条查询历史）→
 * MetricHotspotRegistry.buildHotspots（聚合 + 排序 + TOP N + SVG 排行图 + 摘要行）。
 * 只读——不写任何落盘文件。</p>
 *
 * @author DBDataSync
 * @version 2.6.0
 * @date 2027-01-02
 */
@Service("metricHotspotService")
public class MetricHotspotService {

    @Resource
    private MetricQueryService metricQueryService;

    /**
     * 指标慢查询热点排行（只读）：limit（可选——展示条数，默认 10 · 上限 50）。
     *
     * @param params limit（可空）
     * @return MetricHotspotRegistry.buildHotspots 输出（含 items / svg / slowCount / summaryLine）
     */
    public JSONObject hotspots(Map<String, String> params) {
        String limitRaw = params == null ? null : params.get("limit");
        Map<String, String> query = new LinkedHashMap<String, String>();
        query.put("limit", String.valueOf(MetricQueryRegistry.MAX_HISTORY));
        List<JSONObject> runs = runList(metricQueryService.history(query));
        return MetricHotspotRegistry.buildHotspots(runs, MetricHotspotRegistry.parseLimit(limitRaw));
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
