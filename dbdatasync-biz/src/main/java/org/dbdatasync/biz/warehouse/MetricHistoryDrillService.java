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
 * Wave247：指标查询历史明细下钻服务（方向 E 深化——单指标查询历史明细 + 耗时趋势折线 SVG）。
 *
 * <p>编排：MetricQueryService.history（取最近 MAX_HISTORY 条查询历史）→
 * MetricHistoryDrillRegistry.drill（按指标名筛选 + 统计 + 明细清单 + 趋势折线 SVG + 摘要行）。
 * 只读——不写任何落盘文件。</p>
 *
 * @author DBDataSync
 * @version 2.7.0
 * @date 2027-01-02
 */
@Service("metricHistoryDrillService")
public class MetricHistoryDrillService {

    @Resource
    private MetricQueryService metricQueryService;

    /**
     * 指标查询历史明细下钻（只读）：metricName（可选——忽略大小写 · 空 → 全部指标）+
     * limit（可选——明细条数，默认 20 · 上限 50）。
     *
     * @param params metricName / limit（均可空）
     * @return MetricHistoryDrillRegistry.drill 输出（含 items / svg / summaryLine）
     */
    public JSONObject historyDrill(Map<String, String> params) {
        String metricName = params == null ? null : params.get("metricName");
        String limitRaw = params == null ? null : params.get("limit");
        Map<String, String> query = new LinkedHashMap<String, String>();
        query.put("limit", String.valueOf(MetricQueryRegistry.MAX_HISTORY));
        List<JSONObject> runs = runList(metricQueryService.history(query));
        return MetricHistoryDrillRegistry.drill(runs, metricName, MetricHistoryDrillRegistry.parseLimit(limitRaw));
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
