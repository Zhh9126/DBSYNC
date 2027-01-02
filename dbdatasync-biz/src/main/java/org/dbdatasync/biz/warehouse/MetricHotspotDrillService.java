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
 * Wave248：指标热点下钻联动服务（方向 E 深化——慢查询热点排行 → 单指标查询明细下钻）。
 *
 * <p>编排：MetricQueryService.history（取最近 MAX_HISTORY 条查询历史）→
 * MetricHotspotDrillRegistry.buildLink（热点排行定位第 rank 名 + 该指标查询明细下钻 + 趋势折线 SVG + 摘要行）。
 * 只读——不写任何落盘文件。</p>
 *
 * @author DBDataSync
 * @version 2.8.0
 * @date 2027-01-02
 */
@Service("metricHotspotDrillService")
public class MetricHotspotDrillService {

    @Resource
    private MetricQueryService metricQueryService;

    /**
     * 指标热点下钻联动（只读）：rank（可选——排行名次 1 基，默认 1 即最慢指标）+ drillLimit（可选——明细条数，默认 20 · 上限 50）。
     *
     * @param params rank / drillLimit（均可空）
     * @return MetricHotspotDrillRegistry.buildLink 输出（含 focus / drill / summaryLine）
     */
    public JSONObject hotspotDrill(Map<String, String> params) {
        String rankRaw = params == null ? null : params.get("rank");
        String drillLimitRaw = params == null ? null : params.get("drillLimit");
        Map<String, String> query = new LinkedHashMap<String, String>();
        query.put("limit", String.valueOf(MetricQueryRegistry.MAX_HISTORY));
        List<JSONObject> runs = runList(metricQueryService.history(query));
        return MetricHotspotDrillRegistry.buildLink(runs, rankRaw, drillLimitRaw);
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