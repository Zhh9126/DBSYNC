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
    /** Wave227：质量告警通知联动落盘文件（enabled/cooldownRounds/notifications/lastReadAt/states/webhook） */
    private static final File NOTIFY_STORE = new File("/datasync/run-wave32/data/warehouse-quality-notify.json");
    /** Wave230：通知渠道统一配置落盘文件（NotifyChannelService 落盘——统一渠道生效时优先于独立配置） */
    private static final File UNIFIED_CHANNEL_STORE = new File("/datasync/run-wave32/data/warehouse-notify-channel.json");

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
        JSONObject notifyEval = alertEval.getJSONObject("notify");
        round.put("notifyCount", notifyEval == null ? 0 : notifyEval.getIntValue("notifyCount"));
        round.put("notifyLine", notifyEval == null ? "" : notifyEval.getString("summaryLine"));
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
     * Wave234：规则维度趋势（只读）：ruleCode 可选过滤（空 → 全部规则 · 非空忽略大小写）；
     * window 空 → 取落盘配置窗口（缺省 10 · 1~100）——语义同 trend。
     */
    public JSONObject ruleTrend(String ruleCode, String windowRaw) {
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
        return QualityTrendRegistry.buildRuleTrend(load(), ruleCode, window);
    }

    /**
     * Wave234：规则维度趋势 CSV 导出（只读）：limit 空 → 最近 100 轮（上限 100）；每规则一行。
     */
    public JSONObject ruleExport(String limitRaw) {
        Integer limit = parseLimitOrNull(limitRaw);
        return QualityTrendRegistry.buildRuleTrendExport(load(), limit);
    }

    /**
     * Wave239：规则维度趋势 SVG 图表（只读——可视化增强）：ruleCode / window 参数语义同 ruleTrend；
     * 阈值取落盘告警配置 passRateThreshold（缺省 95.0）画阈值虚线；返回 svg + 元信息 + 播报行。
     */
    public JSONObject ruleTrendSvg(String ruleCode, String windowRaw) {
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
        JSONObject ruleTrend = QualityTrendRegistry.buildRuleTrend(load(), ruleCode, window);
        return QualityTrendChartRegistry.buildRuleTrendSvg(ruleTrend, thresholdOf(config));
    }

    /**
     * Wave239：整体通过率趋势 SVG 图表（只读——可视化增强）：window 参数语义同 trend；阈值取落盘告警配置。
     */
    public JSONObject trendSvg(String windowRaw) {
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
        return QualityTrendChartRegistry.buildPassRateTrendSvg(analysis, thresholdOf(config));
    }

    /** 告警配置通过率阈值（null 配置 → 缺省 95.0） */
    private static Double thresholdOf(JSONObject config) {
        if (config == null || config.get("passRateThreshold") == null) {
            return Double.valueOf(QualityTrendRegistry.DEFAULT_PASS_RATE_THRESHOLD);
        }
        return Double.valueOf(config.getDoubleValue("passRateThreshold"));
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
        // Wave227：通知联动——fresh 告警按冷却计划生成通知 → 通知箱合并落盘 → webhook 配置启用时投递
        JSONObject notifyOutcome = notifyAlerts(fresh);
        JSONObject out = new JSONObject();
        out.put("alertCount", fresh.size());
        out.put("alerts", fresh);
        out.put("alertLine", QualityTrendRegistry.formatAlertSummary(alertListOf(root), parseLong(root.get("lastReadAt"))));
        out.put("notify", notifyOutcome);
        return out;
    }

    /**
     * 通知联动（Wave227）：开关关 → 跳过；fresh 告警 → 冷却计划 → 通知箱合并落盘 →
     * webhook 配置启用时按类型过滤真实投递（结果回写重新落盘）；返回通知摘要。
     * 轮次序号 roundSeq 独立递增（不受报告环形 100 轮上限影响——冷却按通知轮次序号计算）。
     */
    private JSONObject notifyAlerts(List<JSONObject> fresh) {
        JSONObject root = loadNotifyRoot();
        JSONObject outcome = new JSONObject();
        int roundNo = root.getIntValue("roundSeq") + 1;
        root.put("roundSeq", roundNo);
        if (!root.getBooleanValue("enabled")) {
            outcome.put("notifyCount", 0);
            outcome.put("summaryLine", "质量通知联动未启用");
            return outcome;
        }
        int cooldown = root.getIntValue("cooldownRounds");
        JSONObject planned = QualityNotifyRegistry.planQualityNotifications(fresh,
                root.getJSONObject("states"), roundNo, cooldown);
        root.put("states", planned.getJSONObject("states"));
        root.put("lastRoundNo", roundNo);
        List<JSONObject> added = new ArrayList<>();
        JSONArray arr = planned.getJSONArray("notifications");
        if (arr != null) {
            for (int i = 0; i < arr.size(); i++) {
                JSONObject n = arr.getJSONObject(i);
                if (n != null) {
                    added.add(n);
                }
            }
        }
        JSONObject webhookDelivery = null;
        if (!added.isEmpty()) {
            List<JSONObject> merged = QualityNotifyRegistry.mergeNotifications(notifyListOf(root), added,
                    QualityNotifyRegistry.MAX_NOTIFICATIONS);
            webhookDelivery = deliverQualityWebhook(merged, added, System.currentTimeMillis());
            JSONArray boxArr = new JSONArray();
            boxArr.addAll(merged);
            root.put("notifications", boxArr);
            root.put("lastNotifyAt", System.currentTimeMillis());
        }
        persistNotifyRoot(root);
        outcome.put("notifyCount", added.size());
        outcome.put("suppressedCount", planned.getIntValue("suppressedCount"));
        outcome.put("summaryLine", planned.getString("summaryLine"));
        if (webhookDelivery != null) {
            outcome.put("webhookDelivery", webhookDelivery);
        }
        return outcome;
    }

    /**
     * 质量看板聚合（只读——Wave240）：趋势 + 告警箱 + 通知联动 + 规则绑定四块一屏总览
     * （复用既有 trend()/alertConfig()/notifyConfig() 与绑定清单——聚合不重复计算）。
     */
    public JSONObject dashboard() {
        JSONObject trend = trend(null);
        JSONObject alertBox = alertConfig();
        JSONObject notify = notifyConfig();
        JSONArray bindings = bindingListForDashboard();
        JSONObject dashboard = QualityDashboardRegistry.buildDashboard(trend, alertBox, notify, bindings);
        // Wave241：内嵌整体通过率趋势 SVG（一屏图 + 摘要——复用 Wave239 图表生成）
        try {
            JSONObject svgOut = trendSvg(null);
            dashboard.put("trendSvg", svgOut == null ? null : svgOut.get("svg"));
        } catch (Exception e) {
            logger.warn("看板趋势 SVG 生成失败（看板降级不含图）: {}", e.getMessage());
        }
        // Wave243：内嵌规则维度趋势图（全规则多折线——看板一屏双图：整体趋势 + 规则维度）
        try {
            JSONObject ruleSvgOut = ruleTrendSvg(null, null);
            dashboard.put("ruleTrendSvg", ruleSvgOut == null ? null : ruleSvgOut.get("svg"));
        } catch (Exception e) {
            logger.warn("看板规则趋势 SVG 生成失败（看板降级不含规则图）: {}", e.getMessage());
        }
        return dashboard;
    }

    /** 绑定列表提取（只读——供看板聚合；QualityRuleBindingService.list() 的 bindings 数组，空容错） */
    private JSONArray bindingListForDashboard() {
        JSONArray out = new JSONArray();
        try {
            JSONObject listed = qualityRuleBindingService.list(new LinkedHashMap<String, String>());
            Object items = listed == null ? null : listed.get("bindings");
            if (items instanceof List) {
                out.addAll((List<?>) items);
            }
        } catch (Exception e) {
            logger.warn("看板绑定列表读取失败（回退空）: {}", e.getMessage());
        }
        return out;
    }

    /**
     * 通知配置查询（只读——Wave227）：开关/冷却/通知数/未读 + webhook 配置（secret 脱敏）。
     */
    public JSONObject notifyConfig() {
        JSONObject root = loadNotifyRoot();
        List<JSONObject> box = notifyListOf(root);
        JSONObject out = new JSONObject();
        out.put("enabled", root.getBooleanValue("enabled"));
        out.put("cooldownRounds", root.getIntValue("cooldownRounds"));
        out.put("notifyCount", box.size());
        out.put("unread", IngestAlertRegistry.unreadCount(box, parseLong(root.get("lastReadAt"))));
        JSONObject webhook = root.getJSONObject("webhook");
        JSONObject wh = new JSONObject();
        wh.put("configured", webhook != null && !webhook.getString("url").isEmpty());
        if (webhook != null) {
            wh.put("url", webhook.getString("url"));
            wh.put("timeoutMs", webhook.getIntValue("timeoutMs"));
            wh.put("retry", webhook.getIntValue("retry"));
            wh.put("enabled", !isFalse(webhook.get("enabled")));
        }
        out.put("webhook", wh);
        return out;
    }

    /**
     * 通知配置保存（写——Wave227）：开关 / 冷却轮数 / webhook 三参（url·超时·重试·类型）。
     */
    public synchronized JSONObject notifySave(Map<String, String> params) {
        JSONObject p = params == null ? new JSONObject() : new JSONObject(params);
        JSONObject root = loadNotifyRoot();
        if (p.containsKey("enabled")) {
            root.put("enabled", QualityNotifyRegistry.normalizeNotifyEnabled(p.getString("enabled")));
        }
        if (p.containsKey("cooldownRounds")) {
            root.put("cooldownRounds", QualityNotifyRegistry.normalizeCooldownRounds(p.getString("cooldownRounds")));
        }
        if (p.containsKey("webhookUrl")) {
            JSONObject webhook = new JSONObject();
            webhook.put("url", trimToEmpty(p.getString("webhookUrl")));
            if (webhook.getString("url").isEmpty()) {
                root.put("webhook", webhook);
            } else {
                if (!webhook.getString("url").toLowerCase(Locale.ROOT).startsWith("http")) {
                    throw new IllegalArgumentException("webhook URL 必须以 http 开头");
                }
                int timeout = WebhookRegistry.DEFAULT_TIMEOUT_MS;
                if (p.containsKey("webhookTimeoutMs")) {
                    timeout = Integer.parseInt(trimToEmpty(p.getString("webhookTimeoutMs")));
                    if (timeout < WebhookRegistry.MIN_TIMEOUT_MS || timeout > WebhookRegistry.MAX_TIMEOUT_MS) {
                        throw new IllegalArgumentException("超时毫秒须在 " + WebhookRegistry.MIN_TIMEOUT_MS + "~" + WebhookRegistry.MAX_TIMEOUT_MS + " 之间");
                    }
                }
                int retry = WebhookRegistry.DEFAULT_RETRY;
                if (p.containsKey("webhookRetry")) {
                    retry = Integer.parseInt(trimToEmpty(p.getString("webhookRetry")));
                    if (retry < 0 || retry > 3) {
                        throw new IllegalArgumentException("重试次数须在 0~3 之间");
                    }
                }
                webhook.put("timeoutMs", timeout);
                webhook.put("retry", retry);
                webhook.put("types", java.util.Collections.singletonList(QualityNotifyRegistry.TYPE_QUALITY_ALERT));
                webhook.put("enabled", !"false".equalsIgnoreCase(trimToEmpty(p.getString("webhookEnabled"))));
            }
            root.put("webhook", webhook);
        }
        persistNotifyRoot(root);
        return notifyConfig();
    }

    /**
     * 通知历史（只读——Wave227）：新 → 旧 + 未读 + 播报行。
     */
    public JSONObject notifyHistory(Integer limit) {
        JSONObject root = loadNotifyRoot();
        List<JSONObject> box = notifyListOf(root);
        int size = limit == null || limit <= 0 ? 20 : Math.min(limit, 100);
        List<JSONObject> out = new ArrayList<>();
        for (int i = 0; i < box.size() && out.size() < size; i++) {
            out.add(box.get(i));
        }
        JSONObject result = new JSONObject();
        result.put("total", box.size());
        result.put("notifications", out);
        result.put("unread", IngestAlertRegistry.unreadCount(box, parseLong(root.get("lastReadAt"))));
        result.put("lastReadAt", parseLong(root.get("lastReadAt")));
        return result;
    }

    /**
     * 标记通知已读（写——Wave227）：lastReadAt 落盘。
     */
    public synchronized JSONObject notifyMarkRead() {
        JSONObject root = loadNotifyRoot();
        long now = System.currentTimeMillis();
        root.put("lastReadAt", now);
        persistNotifyRoot(root);
        List<JSONObject> box = notifyListOf(root);
        JSONObject out = new JSONObject();
        out.put("lastReadAt", now);
        out.put("unread", IngestAlertRegistry.unreadCount(box, Long.valueOf(now)));
        out.put("total", box.size());
        return out;
    }

    /** 通知箱列表提取（空容错） */
    private static List<JSONObject> notifyListOf(JSONObject root) {
        List<JSONObject> out = new ArrayList<>();
        JSONArray arr = root == null ? null : root.getJSONArray("notifications");
        if (arr != null) {
            for (int i = 0; i < arr.size(); i++) {
                JSONObject n = arr.getJSONObject(i);
                if (n != null) {
                    out.add(n);
                }
            }
        }
        return out;
    }

    /** 通知根加载（缺省停用 + 冷却 3） */
    private JSONObject loadNotifyRoot() {
        try {
            if (!NOTIFY_STORE.exists() || NOTIFY_STORE.length() == 0) {
                return defaultNotifyRoot();
            }
            JSONObject root = JSON.parseObject(FileUtils.readFileToString(NOTIFY_STORE, StandardCharsets.UTF_8));
            if (root == null) {
                return defaultNotifyRoot();
            }
            if (!root.containsKey("enabled")) {
                root.put("enabled", false);
            }
            if (root.getIntValue("cooldownRounds") <= 0 && !root.containsKey("cooldownRounds")) {
                root.put("cooldownRounds", QualityNotifyRegistry.DEFAULT_COOLDOWN_ROUNDS);
            }
            return root;
        } catch (Exception e) {
            logger.warn("质量通知数据读取失败（回退默认）: {}", e.getMessage());
            return defaultNotifyRoot();
        }
    }

    private static JSONObject defaultNotifyRoot() {
        JSONObject root = new JSONObject();
        root.put("enabled", false);
        root.put("cooldownRounds", QualityNotifyRegistry.DEFAULT_COOLDOWN_ROUNDS);
        root.put("notifications", new ArrayList<JSONObject>());
        root.put("states", new JSONObject());
        return root;
    }

    /** 通知根落盘（原子写——先删目标再 move） */
    private void persistNotifyRoot(JSONObject root) {
        try {
            NOTIFY_STORE.getParentFile().mkdirs();
            File tmp = new File(NOTIFY_STORE.getAbsolutePath() + ".tmp");
            FileUtils.writeStringToFile(tmp, root.toJSONString(), StandardCharsets.UTF_8);
            if (NOTIFY_STORE.exists()) {
                FileUtils.deleteQuietly(NOTIFY_STORE);
            }
            FileUtils.moveFile(tmp, NOTIFY_STORE);
        } catch (Exception e) {
            logger.warn("质量通知保存失败: {}", e.getMessage());
        }
    }

    /** webhook 投递（Wave227——复用 WebhookRegistry 纯函数 + 轻量 postJson 副本；Wave230 接入通知渠道统一配置——统一渠道优先） */
    private JSONObject deliverQualityWebhook(List<JSONObject> merged, List<JSONObject> added, long now) {
        JSONObject out = new JSONObject();
        JSONObject webhook = loadNotifyRoot().getJSONObject("webhook");
        // Wave230：投递生效配置——统一渠道优先（UNIFIED 生效 → 统一 url/超时/重试/secret）；回退渠道独立配置
        JSONObject config = NotifyChannelRegistry.resolveDelivery(NotifyChannelRegistry.CHANNEL_QUALITY,
                loadUnifiedChannelConfig(), webhook);
        if (!config.getBooleanValue("deliverable")) {
            out.put("status", "SKIPPED");
            out.put("reason", "质量通知 webhook 未配置或已停用");
            out.put("source", config.getString("source"));
            return out;
        }
        List<String> types = config.getList("types", String.class);
        List<JSONObject> matched = WebhookRegistry.filterByTypes(added, types);
        if (matched.isEmpty()) {
            out.put("status", "SKIPPED");
            out.put("reason", "本轮无通知可投递");
            out.put("source", config.getString("source"));
            return out;
        }
        JSONObject payload = WebhookRegistry.buildPayload(matched, now);
        JSONObject result = postQualityJson(config, payload, now);
        boolean sent = "SENT".equals(result.getString("status"));
        WebhookRegistry.applyDeliveryResult(matched, sent, result.getString("error"), now);
        JSONArray boxArr = new JSONArray();
        boxArr.addAll(merged);
        JSONObject root = loadNotifyRoot();
        root.put("notifications", boxArr);
        persistNotifyRoot(root);
        out.put("status", result.getString("status"));
        out.put("httpCode", result.get("httpCode"));
        out.put("deliveredCount", matched.size());
        out.put("error", result.get("error"));
        out.put("durationMs", result.get("durationMs"));
        out.put("source", config.getString("source"));
        out.put("sourceText", config.getString("sourceText"));
        out.put("deliveryLine", NotifyChannelRegistry.formatDeliveryLine(NotifyChannelRegistry.CHANNEL_QUALITY, config, result, matched.size()));
        return out;
    }

    /** Wave230：读通知渠道统一配置（无文件/解析失败返回 null——统一渠道未配置） */
    private JSONObject loadUnifiedChannelConfig() {
        try {
            if (!UNIFIED_CHANNEL_STORE.exists() || UNIFIED_CHANNEL_STORE.length() == 0) {
                return null;
            }
            return JSON.parseObject(FileUtils.readFileToString(UNIFIED_CHANNEL_STORE, StandardCharsets.UTF_8));
        } catch (Exception e) {
            logger.warn("通知渠道统一配置读取失败（回退独立配置）: {}", e.getMessage());
            return null;
        }
    }

    /** 轻量 HTTP POST（Wave227——与追踪通知同模式：HttpURLConnection + JSON + 超时重试） */
    private JSONObject postQualityJson(JSONObject config, JSONObject payload, long now) {
        String url = config.getString("url");
        int timeoutMs = config.getIntValue("timeoutMs") > 0 ? config.getIntValue("timeoutMs") : WebhookRegistry.DEFAULT_TIMEOUT_MS;
        int retry = config.getIntValue("retry");
        // Wave230：secret 请求头（统一渠道 / 独立配置的 secret 生效——X-Webhook-Secret）
        String secret = config.getString("secret") == null ? "" : config.getString("secret").trim();
        String body = payload.toJSONString();
        String lastError = "";
        Integer lastCode = null;
        for (int attempt = 0; attempt <= retry; attempt++) {
            java.net.HttpURLConnection conn = null;
            long begin = System.currentTimeMillis();
            try {
                conn = (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
                conn.setRequestMethod("POST");
                conn.setConnectTimeout(timeoutMs);
                conn.setReadTimeout(timeoutMs);
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                if (!secret.isEmpty()) {
                    conn.setRequestProperty(WebhookRegistry.SECRET_HEADER, secret);
                }
                byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                conn.setFixedLengthStreamingMode(bytes.length);
                try (java.io.OutputStream os = conn.getOutputStream()) {
                    os.write(bytes);
                    os.flush();
                }
                int code = conn.getResponseCode();
                lastCode = code;
                if ("SENT".equals(WebhookRegistry.classifyResponse(code))) {
                    JSONObject out = new JSONObject();
                    out.put("status", "SENT");
                    out.put("httpCode", code);
                    out.put("attempt", attempt + 1);
                    out.put("durationMs", System.currentTimeMillis() - begin);
                    return out;
                }
                lastError = "HTTP " + code;
            } catch (Exception e) {
                lastError = e.getClass().getSimpleName() + ": " + e.getMessage();
            } finally {
                if (conn != null) {
                    conn.disconnect();
                }
            }
        }
        JSONObject out = new JSONObject();
        out.put("status", "FAILED");
        out.put("httpCode", lastCode);
        out.put("error", lastError);
        out.put("attempts", retry + 1);
        out.put("durationMs", System.currentTimeMillis() - now);
        return out;
    }

    private static boolean isFalse(Object raw) {
        if (raw == null) {
            return false;
        }
        if (raw instanceof Boolean) {
            return !((Boolean) raw).booleanValue();
        }
        return "false".equalsIgnoreCase(String.valueOf(raw).trim());
    }

    private static String trimToEmpty(String raw) {
        return raw == null ? "" : raw.trim();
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
