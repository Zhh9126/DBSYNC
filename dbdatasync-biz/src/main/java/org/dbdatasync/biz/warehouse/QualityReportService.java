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
import java.util.Locale;
import java.util.Map;

/**
 * Wave208：数仓质量规则报告服务（方向 D 收尾——定时执行对接巡检）。
 *
 * <p>runAll 按绑定分组逐模型执行 runForModel（连接信息取绑定回退——无人值守），
 * 一轮报告落盘 warehouse-quality-reports.json（环形保留 100 轮，mergeRounds 纯函数）；
 * history 供端点查询与巡检 0.8 段播报最近一轮摘要。</p>
 *
 * <p>Wave222：报告趋势与阈值告警——runAll 每轮落盘后按阈值评估告警（PASS_RATE_LOW /
 * CONSECUTIVE_FAIL / CONDITION_FAILED / CONDITION_RECOVERED）追加告警箱
 * warehouse-quality-alerts.json（环形 100 条）；trend 趋势分析 / alerts 告警查询 /
 * alertConfig·alertConfigSave 阈值配置 / alertsMarkRead 标记已读 / export CSV 导出。</p>
 *
 * @author DBDataSync
 * @version 2.2.1
 * @date 2027-01-02
 */
@Service("qualityReportService")
public class QualityReportService {

    private final Logger logger = LoggerFactory.getLogger(getClass());

    /** 报告历史落盘文件 */
    private static final File STORE = new File("/datasync/run-wave32/data/warehouse-quality-reports.json");

    /** Wave222：阈值告警落盘文件（config + alerts 环形 100 + lastReadAt） */
    private static final File ALERT_STORE = new File("/datasync/run-wave32/data/warehouse-quality-alerts.json");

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
        JSONObject alertEval = evaluateAndPersistAlerts(merged);
        round.put("alertCount", alertEval.getIntValue("alertCount"));
        round.put("alertLine", alertEval.getString("alertLine"));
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
     * Wave222：报告趋势分析（只读）：window 空 → 取落盘配置窗口（缺省 10 · 1~100）；
     * 返回 config + analysis（points 旧 → 新 / 平均·最低·最高·最近通过率 / 方向 / 连续失败）+ summaryLine。
     */
    public JSONObject trend(String windowRaw) {
        JSONObject root = loadAlertRoot();
        JSONObject config = root.getJSONObject("config");
        int window;
        if (windowRaw == null || windowRaw.trim().isEmpty()) {
            window = config.getIntValue("window");
            if (window <= 0) {
                window = QualityTrendRegistry.DEFAULT_TREND_WINDOW;
            }
        } else {
            window = QualityTrendRegistry.normalizeTrendWindow(windowRaw);
        }
        JSONObject analysis = QualityTrendRegistry.buildTrendSeries(load(), window);
        JSONObject out = new JSONObject();
        out.put("config", config);
        out.put("totalRounds", analysis.getIntValue("totalRounds"));
        out.put("analysis", analysis);
        out.put("summaryLine", analysis.getString("summaryLine"));
        return out;
    }

    /**
     * Wave222：阈值告警查询（只读）：type 过滤（PASS_RATE_LOW / CONSECUTIVE_FAIL / CONDITION_FAILED /
     * CONDITION_RECOVERED / ALL）+ limit（缺省 20 · 上限 100，新 → 旧）+ 类型计数 + 未读数 + 播报行。
     */
    public JSONObject alerts(Map<String, String> params) {
        JSONObject p = params == null ? new JSONObject() : new JSONObject(params);
        String typeRaw = p.getString("type");
        Integer limit = parseLimitOrNull(p.getString("limit"));
        JSONObject root = loadAlertRoot();
        List<JSONObject> all = alertListOf(root);
        List<JSONObject> list = QualityTrendRegistry.filterAlerts(all, typeRaw, limit);
        Long lastReadAt = parseLong(root.get("lastReadAt"));
        String type = typeRaw == null || typeRaw.trim().isEmpty() ? "ALL" : typeRaw.trim().toUpperCase(Locale.ROOT);
        JSONObject out = new JSONObject();
        out.put("type", type);
        out.put("total", all.size());
        out.put("returned", list.size());
        out.put("unread", IngestAlertRegistry.unreadCount(all, lastReadAt));
        out.put("types", QualityTrendRegistry.countAlertTypes(all));
        out.put("alerts", list);
        out.put("lastReadAt", lastReadAt);
        out.put("summaryLine", QualityTrendRegistry.formatAlertSummary(all, lastReadAt));
        return out;
    }

    /**
     * Wave222：阈值告警配置与告警箱摘要（只读）：config / total / unread / types / latest / summaryLine。
     */
    public JSONObject alertConfig() {
        JSONObject root = loadAlertRoot();
        List<JSONObject> all = alertListOf(root);
        Long lastReadAt = parseLong(root.get("lastReadAt"));
        JSONObject out = new JSONObject();
        out.put("config", root.getJSONObject("config"));
        out.put("total", all.size());
        out.put("unread", IngestAlertRegistry.unreadCount(all, lastReadAt));
        out.put("types", QualityTrendRegistry.countAlertTypes(all));
        out.put("latest", all.isEmpty() ? null : all.get(all.size() - 1));
        out.put("lastReadAt", lastReadAt);
        out.put("lastEvalAt", root.getLongValue("lastEvalAt"));
        out.put("summaryLine", QualityTrendRegistry.formatAlertSummary(all, lastReadAt));
        return out;
    }

    /**
     * Wave222：保存阈值告警配置（写）：passRateThreshold（缺省 95.0 · 0~100）/
     * consecutiveFailThreshold（缺省 3 · 1~20）/ window（缺省 10 · 1~100）——非法拒绝且不落盘。
     */
    public synchronized JSONObject alertConfigSave(Map<String, String> params) {
        JSONObject p = params == null ? new JSONObject() : new JSONObject(params);
        double passRateThreshold = QualityTrendRegistry.normalizePassRateThreshold(p.getString("passRateThreshold"));
        int consecutiveFailThreshold = QualityTrendRegistry.normalizeConsecutiveFailThreshold(p.getString("consecutiveFailThreshold"));
        int window = QualityTrendRegistry.normalizeTrendWindow(p.getString("window"));
        JSONObject root = loadAlertRoot();
        JSONObject config = root.getJSONObject("config");
        config.put("passRateThreshold", passRateThreshold);
        config.put("consecutiveFailThreshold", consecutiveFailThreshold);
        config.put("window", window);
        config.put("updateTime", System.currentTimeMillis());
        persistAlertRoot(root);
        JSONObject out = alertConfig();
        out.put("saved", true);
        return out;
    }

    /**
     * Wave222：标记质量告警全部已读（写——lastReadAt 落盘）。
     */
    public synchronized JSONObject alertsMarkRead() {
        JSONObject root = loadAlertRoot();
        List<JSONObject> all = alertListOf(root);
        long now = System.currentTimeMillis();
        root.put("lastReadAt", now);
        persistAlertRoot(root);
        JSONObject out = new JSONObject();
        out.put("total", all.size());
        out.put("unread", IngestAlertRegistry.unreadCount(all, Long.valueOf(now)));
        out.put("lastReadAt", now);
        out.put("summaryLine", QualityTrendRegistry.formatAlertSummary(all, Long.valueOf(now)));
        return out;
    }

    /**
     * Wave222：趋势 CSV 导出（只读）：limit 空 → 最近 100 轮（上限 100）；返回 fileName / rowCount / total / csv。
     */
    public JSONObject export(String limitRaw) {
        Integer limit = parseLimitOrNull(limitRaw);
        return QualityTrendRegistry.buildExport(load(), limit);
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

    /** Wave222：读阈值告警箱（空文件/非法容错 → 缺省配置） */
    private JSONObject loadAlertRoot() {
        JSONObject root = null;
        try {
            if (ALERT_STORE.exists() && ALERT_STORE.length() > 0) {
                root = JSON.parseObject(FileUtils.readFileToString(ALERT_STORE, StandardCharsets.UTF_8));
            }
        } catch (Exception e) {
            logger.warn("质量阈值告警读取失败（回退默认）: {}", e.getMessage());
        }
        if (root == null) {
            root = new JSONObject();
        }
        JSONObject config = root.getJSONObject("config");
        if (config == null) {
            config = new JSONObject();
            root.put("config", config);
        }
        if (config.get("passRateThreshold") == null) {
            config.put("passRateThreshold", QualityTrendRegistry.DEFAULT_PASS_RATE_THRESHOLD);
        }
        if (config.get("consecutiveFailThreshold") == null) {
            config.put("consecutiveFailThreshold", QualityTrendRegistry.DEFAULT_CONSECUTIVE_FAIL_THRESHOLD);
        }
        if (config.get("window") == null) {
            config.put("window", QualityTrendRegistry.DEFAULT_TREND_WINDOW);
        }
        if (root.get("alerts") == null) {
            root.put("alerts", new JSONArray());
        }
        if (root.get("lastReadAt") == null) {
            root.put("lastReadAt", 0L);
        }
        return root;
    }

    /** Wave222：阈值告警箱原子写（先删目标再 move） */
    private void persistAlertRoot(JSONObject root) {
        try {
            ALERT_STORE.getParentFile().mkdirs();
            File tmp = new File(ALERT_STORE.getAbsolutePath() + ".tmp");
            FileUtils.writeStringToFile(tmp, root.toJSONString(), StandardCharsets.UTF_8);
            if (ALERT_STORE.exists()) {
                FileUtils.deleteQuietly(ALERT_STORE);
            }
            FileUtils.moveFile(tmp, ALERT_STORE);
        } catch (Exception e) {
            throw new IllegalStateException("质量阈值告警保存失败: " + e.getMessage());
        }
    }

    /** Wave222：告警评估与落盘（runAll 每轮调用——新告警追加告警箱环形 100，lastEvalAt 落盘） */
    private JSONObject evaluateAndPersistAlerts(List<JSONObject> rounds) {
        JSONObject root = loadAlertRoot();
        JSONObject config = root.getJSONObject("config");
        double threshold = config.getDoubleValue("passRateThreshold");
        int failThreshold = config.getIntValue("consecutiveFailThreshold");
        long now = System.currentTimeMillis();
        List<JSONObject> fresh = QualityTrendRegistry.evaluateAlerts(rounds, threshold, failThreshold, now);
        root.put("lastEvalAt", now);
        if (!fresh.isEmpty()) {
            List<JSONObject> merged = QualityTrendRegistry.mergeAlerts(alertListOf(root), fresh,
                    QualityTrendRegistry.MAX_ALERTS);
            JSONArray arr = new JSONArray();
            arr.addAll(merged);
            root.put("alerts", arr);
            root.put("lastAlertAt", now);
        }
        persistAlertRoot(root);
        JSONObject out = new JSONObject();
        out.put("alertCount", fresh.size());
        out.put("alerts", fresh);
        out.put("alertLine", QualityTrendRegistry.formatAlertSummary(alertListOf(root), parseLong(root.get("lastReadAt"))));
        return out;
    }

    /** 告警箱列表提取（空容错） */
    private static List<JSONObject> alertListOf(JSONObject root) {
        List<JSONObject> out = new ArrayList<>();
        JSONArray arr = root == null ? null : root.getJSONArray("alerts");
        if (arr != null) {
            for (int i = 0; i < arr.size(); i++) {
                JSONObject a = arr.getJSONObject(i);
                if (a != null) {
                    out.add(a);
                }
            }
        }
        return out;
    }

    /** 可选 limit 参数（空 → null 缺省；非正整数拒绝） */
    private static Integer parseLimitOrNull(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return null;
        }
        int value;
        try {
            value = Integer.parseInt(raw.trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("limit 必须为正整数: " + raw);
        }
        if (value <= 0) {
            throw new IllegalArgumentException("limit 必须为正整数: " + raw);
        }
        return Integer.valueOf(value);
    }

    /** 宽松长整型解析（null / 非数值 → 0） */
    private static Long parseLong(Object raw) {
        if (raw == null) {
            return 0L;
        }
        try {
            return Long.valueOf(String.valueOf(raw).trim());
        } catch (NumberFormatException e) {
            return 0L;
        }
    }
}
