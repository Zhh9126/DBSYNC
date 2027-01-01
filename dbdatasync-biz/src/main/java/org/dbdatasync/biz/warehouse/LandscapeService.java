package org.dbdatasync.biz.warehouse;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import org.apache.commons.io.FileUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 数仓能力全景服务（Wave217——数仓方向 F 收尾复盘）。
 *
 * 读 run-wave32/data 下数仓方向六域落盘 JSON（模型 / 质量绑定与报告 / 指标与执行 /
 * SCD2 物化与执行 / 入仓监控与巡检 / 告警通知箱），交 LandscapeRegistry 纯函数聚合为统一全景。
 * 单读失败回退空列表（单域故障不影响全景可用性）。
 */
@Service("landscapeService")
public class LandscapeService {

    private final Logger logger = LoggerFactory.getLogger(getClass());

    /** 数仓落盘目录 */
    private static final File DATA_DIR = new File("/datasync/run-wave32/data");

    /**
     * 数仓能力全景（只读）：六域规模 + 最近状态 + 播报行 + 生成时间。
     */
    public JSONObject landscape() {
        Map<String, List<JSONObject>> sources = new LinkedHashMap<>();
        sources.put("models", loadList("warehouse-models.json", "models"));
        sources.put("qualityBindings", loadList("warehouse-quality-rules.json", "bindings"));
        sources.put("qualityRounds", loadList("warehouse-quality-reports.json", "rounds"));
        sources.put("metrics", loadList("warehouse-metrics.json", "metrics"));
        sources.put("metricRuns", loadList("warehouse-metric-queries.json", "runs"));
        sources.put("materials", loadList("warehouse-scd2-materials.json", "materials"));
        sources.put("materialRuns", loadList("warehouse-scd2-material-runs.json", "runs"));
        sources.put("monitors", loadList("warehouse-ingest-ops.json", "monitors"));
        sources.put("ingestRuns", loadList("warehouse-ingest-ops-runs.json", "runs"));
        sources.put("notifications", loadList("warehouse-ingest-ops-notifications.json", "notifications"));
        JSONObject out = LandscapeRegistry.buildLandscape(sources);
        out.put("generatedAt", Long.valueOf(System.currentTimeMillis()));
        return out;
    }

    /** 读落盘数组（空文件 / 无文件 / 解析失败回退空列表） */
    private List<JSONObject> loadList(String fileName, String arrayKey) {
        List<JSONObject> out = new ArrayList<>();
        try {
            File store = new File(DATA_DIR, fileName);
            if (!store.exists() || store.length() == 0) {
                return out;
            }
            JSONObject root = JSON.parseObject(FileUtils.readFileToString(store, StandardCharsets.UTF_8));
            JSONArray arr = root == null ? null : root.getJSONArray(arrayKey);
            if (arr != null) {
                for (int i = 0; i < arr.size(); i++) {
                    out.add(arr.getJSONObject(i));
                }
            }
        } catch (Exception e) {
            logger.warn("全景数据读取失败（{} 回退空）: {}", fileName, e.getMessage());
        }
        return out;
    }
}
