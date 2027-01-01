/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.biz.warehouse;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import org.apache.commons.io.FileUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import javax.annotation.Resource;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Wave208：数仓质量规则报告服务（方向 D 收尾——定时执行对接巡检）。
 *
 * <p>runAll 按绑定分组逐模型执行 runForModel（连接信息取绑定回退——无人值守），
 * 一轮报告落盘 warehouse-quality-reports.json（环形保留 100 轮，mergeRounds 纯函数）；
 * history 供端点查询与巡检 0.8 段播报最近一轮摘要。</p>
 *
 * @author DBDataSync
 * @version 2.1.8
 * @date 2027-01-01
 */
@Service("qualityReportService")
public class QualityReportService {

    private final Logger logger = LoggerFactory.getLogger(getClass());

    /** 报告历史落盘文件 */
    private static final File STORE = new File("/datasync/run-wave32/data/warehouse-quality-reports.json");

    /** 环形保留轮数（超限淘汰最老一轮） */
    static final int MAX_ROUNDS = 100;

    @Resource
    private QualityRuleBindingService qualityRuleBindingService;

    /**
     * 全量质量轮询：按绑定 modelId 分组逐模型执行，一轮报告落盘并返回。
     *
     * <p>单模型执行失败（连接失败/模型缺失）记 error 条目不中断整轮——外部依赖
     * 中断期巡检观察面语义（与 0.9 段外部源一致）。</p>
     *
     * @return {runAt, durationMs, modelCount, checkCount, passCount, failCount, allPass, models:[...]}
     */
    public synchronized JSONObject runAll() {
        long start = System.currentTimeMillis();
        JSONObject round = new JSONObject();
        round.put("runAt", start);
        List<JSONObject> models = new ArrayList<>();
        JSONObject list = qualityRuleBindingService.list(new LinkedHashMap<String, String>());
        JSONArray bindings = list == null ? null : list.getJSONArray("bindings");
        Map<String, List<JSONObject>> groups = groupByModel(bindings);
        for (Map.Entry<String, List<JSONObject>> entry : groups.entrySet()) {
            String modelId = entry.getKey();
            List<JSONObject> group = entry.getValue();
            JSONObject first = group.isEmpty() ? null : group.get(0);
            JSONObject modelEntry = new JSONObject();
            modelEntry.put("modelId", modelId);
            modelEntry.put("modelName", first == null ? "" : first.getString("modelName"));
            modelEntry.put("tableName", first == null ? "" : first.getString("tableName"));
            try {
                JSONObject report = qualityRuleBindingService.runForModel(modelId, null, null, null);
                modelEntry.put("checkCount", report.get("checkCount"));
                modelEntry.put("passCount", report.get("passCount"));
                modelEntry.put("failCount", report.get("failCount"));
                modelEntry.put("allPass", report.get("allPass"));
                modelEntry.put("checks", report.get("checks"));
                modelEntry.put("error", "");
            } catch (Exception e) {
                modelEntry.put("checkCount", 0);
                modelEntry.put("passCount", 0);
                modelEntry.put("failCount", 0);
                modelEntry.put("allPass", false);
                modelEntry.put("checks", new JSONArray());
                modelEntry.put("error", brief(e.getMessage()));
                logger.warn("质量轮询模型失败: {} -> {}", modelId, e.getMessage());
            }
            models.add(modelEntry);
        }
        round.put("models", models);
        round.put("modelCount", models.size());
        summarizeRound(round);
        round.put("durationMs", System.currentTimeMillis() - start);
        List<JSONObject> merged = mergeRounds(load(), round, MAX_ROUNDS);
        persist(merged);
        return round;
    }

    /**
     * 报告历史（新 → 旧）：limit 缺省 20，上限 100。
     *
     * @return {total, rounds:[...], latest:{...}|null}
     */
    public JSONObject history(Integer limit) {
        int size = limit == null || limit <= 0 ? 20 : Math.min(limit, MAX_ROUNDS);
        List<JSONObject> all = load();
        List<JSONObject> out = new ArrayList<>();
        for (int i = all.size() - 1; i >= 0 && out.size() < size; i--) {
            out.add(all.get(i));
        }
        JSONObject result = new JSONObject();
        result.put("total", all.size());
        result.put("rounds", out);
        result.put("latest", all.isEmpty() ? null : all.get(all.size() - 1));
        return result;
    }

    /**
     * 一轮汇总（Wave208 静态纯函数，可单测）：models 数组 → 汇总四字段
     * （modelCount/checkCount/passCount/failCount/allPass——error 条目计 failCount0 不放大失败）。
     */
    static void summarizeRound(JSONObject round) {
        List<JSONObject> models = modelsOf(round);
        int checkCount = 0;
        int passCount = 0;
        int failCount = 0;
        for (JSONObject m : models) {
            checkCount += asInt(m.get("checkCount"));
            passCount += asInt(m.get("passCount"));
            failCount += asInt(m.get("failCount"));
        }
        round.put("checkCount", checkCount);
        round.put("passCount", passCount);
        round.put("failCount", failCount);
        round.put("allPass", models.isEmpty() || (failCount == 0 && !hasError(models)));
    }

    /**
     * 报告环形合并（Wave208 静态纯函数，可单测）：追加新一轮并淘汰超限最老轮次。
     */
    static List<JSONObject> mergeRounds(List<JSONObject> history, JSONObject newRound, int maxRounds) {
        List<JSONObject> out = new ArrayList<>(history == null ? new ArrayList<>() : history);
        if (newRound != null) {
            out.add(newRound);
        }
        int limit = maxRounds <= 0 ? MAX_ROUNDS : maxRounds;
        while (out.size() > limit) {
            out.remove(0);
        }
        return out;
    }

    /**
     * 绑定按模型分组（Wave208 静态纯函数，可单测——LinkedHashMap 保登记顺序）。
     */
    static Map<String, List<JSONObject>> groupByModel(JSONArray bindings) {
        Map<String, List<JSONObject>> groups = new LinkedHashMap<>();
        if (bindings == null) {
            return groups;
        }
        for (int i = 0; i < bindings.size(); i++) {
            JSONObject b = bindings.getJSONObject(i);
            String modelId = b == null ? null : b.getString("modelId");
            if (modelId == null || modelId.isEmpty()) {
                continue;
            }
            List<JSONObject> group = groups.get(modelId);
            if (group == null) {
                group = new ArrayList<>();
                groups.put(modelId, group);
            }
            group.add(b);
        }
        return groups;
    }

    private static boolean hasError(List<JSONObject> models) {
        for (JSONObject m : models) {
            String error = m.getString("error");
            if (error != null && !error.isEmpty()) {
                return true;
            }
        }
        return false;
    }

    @SuppressWarnings("unchecked")
    private static List<JSONObject> modelsOf(JSONObject round) {
        Object models = round == null ? null : round.get("models");
        if (models instanceof List) {
            return (List<JSONObject>) models;
        }
        return new ArrayList<>();
    }

    private static int asInt(Object v) {
        if (v instanceof Number) {
            return ((Number) v).intValue();
        }
        return 0;
    }

    private static String brief(String message) {
        if (message == null) {
            return "";
        }
        String oneLine = message.split("\n")[0];
        return oneLine.length() > 120 ? oneLine.substring(0, 120) : oneLine;
    }

    /** 读报告历史（空文件容错） */
    private List<JSONObject> load() {
        try {
            if (!STORE.exists() || STORE.length() == 0) {
                return new ArrayList<>();
            }
            JSONObject root = JSON.parseObject(FileUtils.readFileToString(STORE, StandardCharsets.UTF_8));
            JSONArray arr = root.getJSONArray("rounds");
            List<JSONObject> out = new ArrayList<>();
            if (arr != null) {
                for (int i = 0; i < arr.size(); i++) {
                    out.add(arr.getJSONObject(i));
                }
            }
            return out;
        } catch (Exception e) {
            logger.warn("质量报告历史读取失败（回退空）: {}", e.getMessage());
            return new ArrayList<>();
        }
    }

    /** 持久化（原子写——先删目标再 move，模式与 Wave207 绑定落盘一致） */
    private void persist(List<JSONObject> rounds) {
        try {
            STORE.getParentFile().mkdirs();
            JSONObject root = new JSONObject();
            root.put("rounds", rounds);
            File tmp = new File(STORE.getAbsolutePath() + ".tmp");
            FileUtils.writeStringToFile(tmp, root.toJSONString(), StandardCharsets.UTF_8);
            if (STORE.exists()) {
                FileUtils.deleteQuietly(STORE);
            }
            FileUtils.moveFile(tmp, STORE);
        } catch (Exception e) {
            throw new IllegalArgumentException("质量报告保存失败: " + e.getMessage());
        }
    }
}
