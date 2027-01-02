/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.biz.warehouse;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 质量报告趋势与阈值告警（纯函数——Wave222：报告趋势 / CSV 导出 / 阈值告警）。
 *
 * 能力点：
 * ① 配置归一——通过率阈值（normalizePassRateThreshold 缺省 95.0 · 0~100）、连续失败轮数阈值
 *    （normalizeConsecutiveFailThreshold 缺省 3 · 1~20）、趋势窗口（normalizeTrendWindow 缺省 10 · 1~100）；
 * ② 趋势分析——passRateOf 通过率 / buildTrendPoint 趋势点 / buildTrendSeries 最近窗口序列
 *    （平均/最低/最高/失败轮数/连续失败/方向 IMPROVING · WORSENING · STABLE · NONE）；
 * ③ 阈值告警——evaluateAlerts：通过率低于阈值（PASS_RATE_LOW：低于阈值 → WARN · 低于阈值 10 个百分点以上 → CRITICAL）、
 *    连续失败轮数达到阈值（CONSECUTIVE_FAIL CRITICAL）、PASS → FAIL 转变（CONDITION_FAILED CRITICAL）、
 *    FAIL → PASS 恢复（CONDITION_RECOVERED INFO）；mergeAlerts 告警箱环形 100 条；
 * ④ 导出与播报——buildExport CSV（runAt/time/modelCount/checkCount/passCount/failCount/passRate/allPass）、
 *    filterAlerts 类型过滤 + limit、countAlertTypes 类型计数、formatTrendLine / formatAlertLine /
 *    formatAlertSummary 播报行；
 * ⑤ 规则维度趋势（Wave234）——collectRuleChecks 展平（models[].checks[] → 平面清单）、buildRuleTrend
 *    按 ruleCode 聚合最近窗口轮次（每规则 轮数/检查/通过/失败/通过率/连续失败/最近结论/points 序列——
 *    排序 failCount 降序 → passRate 升序 → ruleCode 升序，问题规则优先）、formatRuleTrendLine 播报行、
 *    buildRuleTrendExport 规则维度 CSV（每规则一行）。
 *
 * 落盘由 QualityReportService 承担（warehouse-quality-alerts.json 原子写）。
 */
public final class QualityTrendRegistry {

    private QualityTrendRegistry() {
    }

    /** 通过率阈值缺省（%） */
    public static final double DEFAULT_PASS_RATE_THRESHOLD = 95.0;
    /** 通过率阈值下限 */
    public static final double MIN_PASS_RATE_THRESHOLD = 0.0;
    /** 通过率阈值上限 */
    public static final double MAX_PASS_RATE_THRESHOLD = 100.0;
    /** 连续失败轮数阈值缺省 */
    public static final int DEFAULT_CONSECUTIVE_FAIL_THRESHOLD = 3;
    /** 连续失败轮数阈值上限 */
    public static final int MAX_CONSECUTIVE_FAIL_THRESHOLD = 20;
    /** 趋势窗口缺省（轮） */
    public static final int DEFAULT_TREND_WINDOW = 10;
    /** 趋势窗口上限（轮） */
    public static final int MAX_TREND_WINDOW = 100;
    /** 告警箱环形上限（条） */
    public static final int MAX_ALERTS = 100;
    /** 告警查询缺省条数 */
    public static final int DEFAULT_ALERT_LIMIT = 20;
    /** 告警查询上限条数 */
    public static final int MAX_ALERT_LIMIT = 100;
    /** 导出轮数上限 */
    public static final int MAX_EXPORT_ROUNDS = 100;
    /** 趋势稳定带（百分点——前后半窗均值差绝对值小于该值判定 STABLE） */
    public static final double STABLE_BAND = 1.0;
    /** 告警通过率劣化额外分级带宽（百分点——低于阈值超过该带宽判定 CRITICAL） */
    public static final double CRITICAL_BAND = 10.0;

    /** 告警类型：通过率低于阈值 */
    public static final String ALERT_PASS_RATE_LOW = "PASS_RATE_LOW";
    /** 告警类型：连续失败轮数达到阈值 */
    public static final String ALERT_CONSECUTIVE_FAIL = "CONSECUTIVE_FAIL";
    /** 告警类型：PASS → FAIL 转变 */
    public static final String ALERT_CONDITION_FAILED = "CONDITION_FAILED";
    /** 告警类型：FAIL → PASS 恢复 */
    public static final String ALERT_CONDITION_RECOVERED = "CONDITION_RECOVERED";
    /** 告警类型集合 */
    public static final List<String> ALERT_TYPES = Collections.unmodifiableList(
            Arrays.asList(ALERT_PASS_RATE_LOW, ALERT_CONSECUTIVE_FAIL, ALERT_CONDITION_FAILED, ALERT_CONDITION_RECOVERED));

    /** 信息级（恢复通知） */
    public static final String LEVEL_INFO = "INFO";
    /** 趋势方向：向好 */
    public static final String DIRECTION_IMPROVING = "IMPROVING";
    /** 趋势方向：走弱 */
    public static final String DIRECTION_WORSENING = "WORSENING";
    /** 趋势方向：稳定 */
    public static final String DIRECTION_STABLE = "STABLE";
    /** 趋势方向：样本不足 */
    public static final String DIRECTION_NONE = "NONE";

    /**
     * 通过率阈值归一（纯函数，可单测）：空 → 缺省 95.0；非数值拒绝；0~100 超界拒绝。
     */
    public static double normalizePassRateThreshold(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return DEFAULT_PASS_RATE_THRESHOLD;
        }
        double value;
        try {
            value = Double.parseDouble(raw.trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("通过率阈值必须为数值（%）: " + raw);
        }
        if (Double.isNaN(value) || value < MIN_PASS_RATE_THRESHOLD || value > MAX_PASS_RATE_THRESHOLD) {
            throw new IllegalArgumentException("通过率阈值须在 0~100 之间: " + raw);
        }
        return value;
    }

    /**
     * 连续失败轮数阈值归一（纯函数，可单测）：空 → 缺省 3；非正整数拒绝；1~20 超界拒绝。
     */
    public static int normalizeConsecutiveFailThreshold(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return DEFAULT_CONSECUTIVE_FAIL_THRESHOLD;
        }
        int value;
        try {
            value = Integer.parseInt(raw.trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("连续失败轮数阈值必须为正整数: " + raw);
        }
        if (value < 1) {
            throw new IllegalArgumentException("连续失败轮数阈值必须为正整数: " + raw);
        }
        if (value > MAX_CONSECUTIVE_FAIL_THRESHOLD) {
            throw new IllegalArgumentException("连续失败轮数阈值须在 1~" + MAX_CONSECUTIVE_FAIL_THRESHOLD + " 之间: " + raw);
        }
        return value;
    }

    /**
     * 趋势窗口归一（纯函数，可单测）：空 → 缺省 10 轮；非正整数拒绝；1~100 超界拒绝。
     */
    public static int normalizeTrendWindow(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return DEFAULT_TREND_WINDOW;
        }
        int value;
        try {
            value = Integer.parseInt(raw.trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("趋势窗口必须为正整数: " + raw);
        }
        if (value < 1) {
            throw new IllegalArgumentException("趋势窗口必须为正整数: " + raw);
        }
        if (value > MAX_TREND_WINDOW) {
            throw new IllegalArgumentException("趋势窗口须在 1~" + MAX_TREND_WINDOW + " 之间: " + raw);
        }
        return value;
    }

    /**
     * 通过率计算（纯函数，可单测）：passCount / checkCount × 100 保留 1 位小数；
     * 无检查轮次（checkCount ≤ 0）—— allPass=true 视为 100.0 · allPass=false 视为 0.0；null → 0.0。
     */
    public static double passRateOf(JSONObject round) {
        if (round == null) {
            return 0.0;
        }
        int check = asInt(round.get("checkCount"));
        if (check <= 0) {
            return round.getBooleanValue("allPass") ? 100.0 : 0.0;
        }
        int pass = asInt(round.get("passCount"));
        return round1(pass * 100.0 / check);
    }

    /**
     * 通过率分级（纯函数，可单测）：通过率 ≥ 阈值 → OK；低于阈值但差距未超过 10 个百分点 → WARN；
     * 低于阈值 10 个百分点以上 → CRITICAL。
     */
    public static String classifyPassRate(double passRate, double threshold) {
        if (passRate >= threshold) {
            return IngestOpsRegistry.LEVEL_OK;
        }
        if (passRate >= threshold - CRITICAL_BAND) {
            return IngestOpsRegistry.LEVEL_WARN;
        }
        return IngestOpsRegistry.LEVEL_CRITICAL;
    }

    /**
     * 趋势点构造（纯函数，可单测）：runAt / modelCount / checkCount / passCount / failCount /
     * passRate / allPass / conclusion（PASS · FAIL）。
     */
    public static JSONObject buildTrendPoint(JSONObject round) {
        JSONObject p = new JSONObject();
        if (round == null) {
            return p;
        }
        boolean allPass = round.getBooleanValue("allPass");
        p.put("runAt", round.getLongValue("runAt"));
        p.put("modelCount", asInt(round.get("modelCount")));
        p.put("checkCount", asInt(round.get("checkCount")));
        p.put("passCount", asInt(round.get("passCount")));
        p.put("failCount", asInt(round.get("failCount")));
        p.put("passRate", passRateOf(round));
        p.put("allPass", allPass);
        p.put("conclusion", allPass ? "PASS" : "FAIL");
        return p;
    }

    /**
     * 趋势序列（纯函数，可单测）：rounds 为旧 → 新报告历史；取最近 window 轮；
     * 输出 points（旧 → 新）/ pointCount / averagePassRate / latestPassRate / minPassRate / maxPassRate /
     * passRounds / failRounds / consecutiveFail / direction（IMPROVING · WORSENING · STABLE · NONE）/ summaryLine。
     */
    public static JSONObject buildTrendSeries(List<JSONObject> rounds, int window) {
        int win = window <= 0 ? DEFAULT_TREND_WINDOW : Math.min(window, MAX_TREND_WINDOW);
        List<JSONObject> all = rounds == null ? new ArrayList<>() : rounds;
        List<JSONObject> tail = new ArrayList<>();
        for (int i = Math.max(0, all.size() - win); i < all.size(); i++) {
            if (all.get(i) != null) {
                tail.add(all.get(i));
            }
        }
        JSONArray points = new JSONArray();
        double sum = 0.0;
        double min = 0.0;
        double max = 0.0;
        double latest = 0.0;
        int failRounds = 0;
        int passRounds = 0;
        for (int i = 0; i < tail.size(); i++) {
            JSONObject pt = buildTrendPoint(tail.get(i));
            points.add(pt);
            double rate = pt.getDoubleValue("passRate");
            sum += rate;
            if (i == 0 || rate < min) {
                min = rate;
            }
            if (i == 0 || rate > max) {
                max = rate;
            }
            if (pt.getBooleanValue("allPass")) {
                passRounds++;
            } else {
                failRounds++;
            }
            latest = rate;
        }
        double average = tail.isEmpty() ? 0.0 : round1(sum / tail.size());
        String direction = directionOf(tail);
        JSONObject out = new JSONObject();
        out.put("window", win);
        out.put("totalRounds", all.size());
        out.put("pointCount", tail.size());
        out.put("points", points);
        out.put("latestPassRate", round1(latest));
        out.put("averagePassRate", round1(average));
        out.put("minPassRate", round1(min));
        out.put("maxPassRate", round1(max));
        out.put("passRounds", passRounds);
        out.put("failRounds", failRounds);
        out.put("consecutiveFail", consecutiveFailRounds(all));
        out.put("direction", direction);
        out.put("summaryLine", formatTrendLine(out));
        return out;
    }

    /** 趋势方向（前后半窗平均通过率差——绝对值小于稳定带判定 STABLE；样本不足 2 轮 → NONE） */
    private static String directionOf(List<JSONObject> tail) {
        int size = tail.size();
        if (size < 2) {
            return DIRECTION_NONE;
        }
        int half = size / 2;
        int prevCount = size - half;
        double prevSum = 0.0;
        double recentSum = 0.0;
        for (int i = 0; i < size; i++) {
            double rate = passRateOf(tail.get(i));
            if (i < prevCount) {
                prevSum += rate;
            } else {
                recentSum += rate;
            }
        }
        double diff = recentSum / half - prevSum / prevCount;
        if (Math.abs(diff) < STABLE_BAND) {
            return DIRECTION_STABLE;
        }
        return diff > 0 ? DIRECTION_IMPROVING : DIRECTION_WORSENING;
    }

    /**
     * 连续失败轮数（纯函数，可单测）：从最新一轮往前数连续 allPass=false 的轮数。
     */
    public static int consecutiveFailRounds(List<JSONObject> rounds) {
        int count = 0;
        if (rounds == null) {
            return 0;
        }
        for (int i = rounds.size() - 1; i >= 0; i--) {
            JSONObject r = rounds.get(i);
            if (r != null && !r.getBooleanValue("allPass")) {
                count++;
            } else {
                break;
            }
        }
        return count;
    }

    /**
     * 阈值告警评估（纯函数，可单测）：rounds 为旧 → 新报告历史，取最近一轮对比上一轮评估——
     * ① allPass=false 且通过率低于通过率阈值 → PASS_RATE_LOW（分级 WARN / CRITICAL）；
     * ② 连续失败轮数达到连续失败阈值 → CONSECUTIVE_FAIL（CRITICAL）；
     * ③ 上一轮 PASS 本轮 FAIL → CONDITION_FAILED（CRITICAL）；
     * ④ 上一轮 FAIL 本轮 PASS → CONDITION_RECOVERED（INFO）。
     */
    public static List<JSONObject> evaluateAlerts(List<JSONObject> rounds, double passRateThreshold,
                                                  int consecutiveFailThreshold, long now) {
        List<JSONObject> out = new ArrayList<>();
        if (rounds == null || rounds.isEmpty()) {
            return out;
        }
        JSONObject latest = rounds.get(rounds.size() - 1);
        if (latest == null) {
            return out;
        }
        JSONObject prev = rounds.size() >= 2 ? rounds.get(rounds.size() - 2) : null;
        boolean allPass = latest.getBooleanValue("allPass");
        double rate = passRateOf(latest);
        double threshold = passRateThreshold < MIN_PASS_RATE_THRESHOLD || passRateThreshold > MAX_PASS_RATE_THRESHOLD
                ? DEFAULT_PASS_RATE_THRESHOLD : passRateThreshold;
        int failThreshold = consecutiveFailThreshold < 1 ? DEFAULT_CONSECUTIVE_FAIL_THRESHOLD : consecutiveFailThreshold;
        int consecutiveFail = consecutiveFailRounds(rounds);
        long runAt = latest.getLongValue("runAt");
        if (!allPass) {
            if (rate < threshold) {
                String level = classifyPassRate(rate, threshold);
                String message = "质量通过率 " + fmt(rate) + "% 低于阈值 " + fmt(threshold) + "%（检查 "
                        + asInt(latest.get("checkCount")) + " · 通过 " + asInt(latest.get("passCount"))
                        + " · 失败 " + asInt(latest.get("failCount")) + "）";
                out.add(buildAlert(ALERT_PASS_RATE_LOW, level, runAt, now, latest, rate, threshold, consecutiveFail, message));
            }
            if (consecutiveFail >= failThreshold) {
                String message = "连续 " + consecutiveFail + " 轮质量轮询未通过（阈值 " + failThreshold
                        + " 轮）· 最近通过率 " + fmt(rate) + "%";
                out.add(buildAlert(ALERT_CONSECUTIVE_FAIL, IngestOpsRegistry.LEVEL_CRITICAL, runAt, now,
                        latest, rate, threshold, consecutiveFail, message));
            }
            if (prev != null && prev.getBooleanValue("allPass")) {
                String message = "质量轮询由 PASS 转为 FAIL（通过率 " + fmt(rate) + "%）";
                out.add(buildAlert(ALERT_CONDITION_FAILED, IngestOpsRegistry.LEVEL_CRITICAL, runAt, now,
                        latest, rate, threshold, consecutiveFail, message));
            }
        } else if (prev != null && !prev.getBooleanValue("allPass")) {
            String message = "质量轮询由 FAIL 恢复 PASS（通过率 " + fmt(rate) + "%）";
            out.add(buildAlert(ALERT_CONDITION_RECOVERED, LEVEL_INFO, runAt, now,
                    latest, rate, threshold, consecutiveFail, message));
        }
        return out;
    }

    /**
     * 告警条目构造（纯函数，可单测）：id = qa-{runAt}-{type}；notifyAt = 评估时间（未读计数依据）。
     */
    public static JSONObject buildAlert(String type, String level, long runAt, long now, JSONObject round,
                                        double passRate, double threshold, int consecutiveFail, String message) {
        JSONObject a = new JSONObject();
        a.put("id", "qa-" + runAt + "-" + type);
        a.put("type", type);
        a.put("level", level);
        a.put("message", message);
        a.put("runAt", runAt);
        a.put("notifyAt", now);
        a.put("passRate", round1(passRate));
        a.put("threshold", round1(threshold));
        a.put("checkCount", round == null ? 0 : asInt(round.get("checkCount")));
        a.put("passCount", round == null ? 0 : asInt(round.get("passCount")));
        a.put("failCount", round == null ? 0 : asInt(round.get("failCount")));
        a.put("consecutiveFail", Math.max(consecutiveFail, 0));
        a.put("channel", IngestOpsRegistry.CHANNEL_OUTBOX);
        a.put("status", "RECORDED");
        return a;
    }

    /**
     * 告警箱环形合并（纯函数，可单测）：追加新告警并淘汰超过上限的最老条目（保持旧 → 新）。
     */
    public static List<JSONObject> mergeAlerts(List<JSONObject> existing, List<JSONObject> fresh, int max) {
        List<JSONObject> out = new ArrayList<>(existing == null ? new ArrayList<>() : existing);
        if (fresh != null) {
            out.addAll(fresh);
        }
        int limit = max <= 0 ? MAX_ALERTS : max;
        while (out.size() > limit) {
            out.remove(0);
        }
        return out;
    }

    /**
     * 告警筛选（纯函数，可单测）：type 空 / ALL → 全部；否则必须在 ALERT_TYPES 内（忽略大小写）；
     * limit 缺省 20 · 上限 100；返回新 → 旧（带 limit 截断）。
     */
    public static List<JSONObject> filterAlerts(List<JSONObject> alerts, String type, Integer limit) {
        String wanted = type == null ? "" : type.trim().toUpperCase(Locale.ROOT);
        if (!wanted.isEmpty() && !"ALL".equals(wanted) && !ALERT_TYPES.contains(wanted)) {
            throw new IllegalArgumentException("不支持的质量告警类型: " + wanted + "（可选 " + ALERT_TYPES + "）");
        }
        int size = limit == null || limit <= 0 ? DEFAULT_ALERT_LIMIT : Math.min(limit, MAX_ALERT_LIMIT);
        List<JSONObject> out = new ArrayList<>();
        if (alerts == null) {
            return out;
        }
        for (int i = alerts.size() - 1; i >= 0 && out.size() < size; i--) {
            JSONObject a = alerts.get(i);
            if (a == null) {
                continue;
            }
            if (!wanted.isEmpty() && !"ALL".equals(wanted)) {
                String t = a.getString("type") == null ? "" : a.getString("type").trim().toUpperCase(Locale.ROOT);
                if (!wanted.equals(t)) {
                    continue;
                }
            }
            out.add(a);
        }
        return out;
    }

    /**
     * 告警类型计数（纯函数，可单测）：total / passRateLow / consecutiveFail / conditionFailed / conditionRecovered。
     */
    public static JSONObject countAlertTypes(List<JSONObject> alerts) {
        int total = 0;
        int passRateLow = 0;
        int consecutiveFail = 0;
        int conditionFailed = 0;
        int conditionRecovered = 0;
        if (alerts != null) {
            for (JSONObject a : alerts) {
                if (a == null) {
                    continue;
                }
                total++;
                String type = a.getString("type") == null ? "" : a.getString("type").trim();
                if (ALERT_PASS_RATE_LOW.equals(type)) {
                    passRateLow++;
                } else if (ALERT_CONSECUTIVE_FAIL.equals(type)) {
                    consecutiveFail++;
                } else if (ALERT_CONDITION_FAILED.equals(type)) {
                    conditionFailed++;
                } else if (ALERT_CONDITION_RECOVERED.equals(type)) {
                    conditionRecovered++;
                }
            }
        }
        JSONObject out = new JSONObject();
        out.put("total", total);
        out.put("passRateLow", passRateLow);
        out.put("consecutiveFail", consecutiveFail);
        out.put("conditionFailed", conditionFailed);
        out.put("conditionRecovered", conditionRecovered);
        return out;
    }

    /**
     * CSV 导出（纯函数，可单测）：取最近 limit 轮（缺省 100 · 上限 100，旧 → 新时间升序）；
     * 列：runAt,time,modelCount,checkCount,passCount,failCount,passRate,allPass。
     * 返回 {fileName, rowCount, total, csv}。
     */
    public static JSONObject buildExport(List<JSONObject> rounds, Integer limit) {
        int lim = limit == null || limit <= 0 ? MAX_EXPORT_ROUNDS : Math.min(limit, MAX_EXPORT_ROUNDS);
        List<JSONObject> all = rounds == null ? new ArrayList<>() : rounds;
        List<JSONObject> tail = new ArrayList<>();
        for (int i = Math.max(0, all.size() - lim); i < all.size(); i++) {
            if (all.get(i) != null) {
                tail.add(all.get(i));
            }
        }
        StringBuilder sb = new StringBuilder();
        sb.append("runAt,time,modelCount,checkCount,passCount,failCount,passRate,allPass\n");
        for (JSONObject r : tail) {
            JSONObject pt = buildTrendPoint(r);
            sb.append(pt.getLongValue("runAt")).append(',')
                    .append(csvField(formatCsvTime(pt.getLongValue("runAt")))).append(',')
                    .append(pt.getIntValue("modelCount")).append(',')
                    .append(pt.getIntValue("checkCount")).append(',')
                    .append(pt.getIntValue("passCount")).append(',')
                    .append(pt.getIntValue("failCount")).append(',')
                    .append(fmt(pt.getDoubleValue("passRate"))).append(',')
                    .append(pt.getBooleanValue("allPass") ? "PASS" : "FAIL").append('\n');
        }
        JSONObject out = new JSONObject();
        out.put("fileName", "warehouse-quality-trend-"
                + new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(new Date()) + ".csv");
        out.put("rowCount", tail.size());
        out.put("total", all.size());
        out.put("csv", sb.toString());
        return out;
    }


    // ==================== Wave234：规则维度趋势（按 ruleCode 聚合——对标 Great Expectations Validation Trends） ====================

    /**
     * 规则检查展平（纯函数，可单测）：round.models[].checks[] → 平面清单
     * （{modelId, modelName, ruleCode, column, pass}——error 模型跳过 · ruleCode 空跳过 · null 容错）。
     */
    public static List<JSONObject> collectRuleChecks(JSONObject round) {
        List<JSONObject> out = new ArrayList<>();
        if (round == null) {
            return out;
        }
        JSONArray models = round.getJSONArray("models");
        if (models == null) {
            return out;
        }
        for (int i = 0; i < models.size(); i++) {
            JSONObject model = models.getJSONObject(i);
            if (model == null) {
                continue;
            }
            String modelId = safeText(model.getString("modelId"));
            String modelName = safeText(model.getString("modelName"));
            JSONArray checks = model.getJSONArray("checks");
            if (checks == null) {
                continue;
            }
            for (int j = 0; j < checks.size(); j++) {
                JSONObject check = checks.getJSONObject(j);
                if (check == null) {
                    continue;
                }
                String ruleCode = safeText(check.getString("ruleCode"));
                if (ruleCode.isEmpty()) {
                    continue;
                }
                JSONObject one = new JSONObject();
                one.put("modelId", modelId);
                one.put("modelName", modelName);
                one.put("ruleCode", ruleCode);
                one.put("column", safeText(check.getString("column")));
                one.put("pass", check.getBooleanValue("pass"));
                out.add(one);
            }
        }
        return out;
    }

    /**
     * 规则维度趋势（纯函数，可单测）：rounds 旧 → 新；取最近 window 轮（空/<=0 → 缺省 10 · 上限 100）；
     * ruleCodeFilter 空 → 全部规则；非空 → 忽略大小写精确匹配单规则。
     * 轮内同规则码多条检查聚合为一个点（checkCount/passCount/failCount/passRate/conclusion）；
     * 每规则汇总 roundCount/checkCount/passCount/failCount/passRate/failRounds/consecutiveFail
     * （最近连续存在失败检查的轮数）/latestConclusion（PASS · FAIL）/firstAt/lastAt/points（旧 → 新）。
     * rules 排序：failCount 降序 → passRate 升序 → ruleCode 升序（问题规则优先展示）。
     */
    public static JSONObject buildRuleTrend(List<JSONObject> rounds, String ruleCodeFilter, int window) {
        int win = window <= 0 ? DEFAULT_TREND_WINDOW : Math.min(window, MAX_TREND_WINDOW);
        List<JSONObject> all = rounds == null ? new ArrayList<>() : rounds;
        String filterRaw = ruleCodeFilter == null ? "" : ruleCodeFilter.trim();
        String filter = filterRaw.toUpperCase(Locale.ROOT);
        List<JSONObject> tail = new ArrayList<>();
        for (int i = Math.max(0, all.size() - win); i < all.size(); i++) {
            if (all.get(i) != null) {
                tail.add(all.get(i));
            }
        }
        Map<String, List<JSONObject>> series = new LinkedHashMap<>();
        for (JSONObject round : tail) {
            long runAt = round.getLongValue("runAt");
            // 轮内按规则码聚合
            Map<String, int[]> agg = new LinkedHashMap<>();
            for (JSONObject c : collectRuleChecks(round)) {
                String code = c.getString("ruleCode");
                if (!filter.isEmpty() && !code.toUpperCase(Locale.ROOT).equals(filter)) {
                    continue;
                }
                int[] v = agg.get(code);
                if (v == null) {
                    v = new int[3];
                    agg.put(code, v);
                }
                v[0] += 1;
                if (c.getBooleanValue("pass")) {
                    v[1] += 1;
                } else {
                    v[2] += 1;
                }
            }
            for (Map.Entry<String, int[]> e : agg.entrySet()) {
                int[] v = e.getValue();
                JSONObject pt = new JSONObject();
                pt.put("runAt", runAt);
                pt.put("checkCount", v[0]);
                pt.put("passCount", v[1]);
                pt.put("failCount", v[2]);
                pt.put("passRate", round1(v[0] == 0 ? 0.0 : 100.0 * v[1] / v[0]));
                pt.put("conclusion", v[2] == 0 ? "PASS" : "FAIL");
                List<JSONObject> list = series.get(e.getKey());
                if (list == null) {
                    list = new ArrayList<>();
                    series.put(e.getKey(), list);
                }
                list.add(pt);
            }
        }
        List<JSONObject> sorted = new ArrayList<>();
        for (Map.Entry<String, List<JSONObject>> e : series.entrySet()) {
            List<JSONObject> points = e.getValue();
            int checkCount = 0;
            int passCount = 0;
            int failCount = 0;
            int failRounds = 0;
            for (JSONObject p : points) {
                checkCount += p.getIntValue("checkCount");
                passCount += p.getIntValue("passCount");
                failCount += p.getIntValue("failCount");
                if (p.getIntValue("failCount") > 0) {
                    failRounds++;
                }
            }
            int consecutiveFail = 0;
            for (int i = points.size() - 1; i >= 0; i--) {
                if (points.get(i).getIntValue("failCount") > 0) {
                    consecutiveFail++;
                } else {
                    break;
                }
            }
            JSONObject rule = new JSONObject();
            rule.put("ruleCode", e.getKey());
            rule.put("roundCount", points.size());
            rule.put("checkCount", checkCount);
            rule.put("passCount", passCount);
            rule.put("failCount", failCount);
            rule.put("passRate", round1(checkCount == 0 ? 0.0 : 100.0 * passCount / checkCount));
            rule.put("failRounds", failRounds);
            rule.put("consecutiveFail", consecutiveFail);
            rule.put("latestConclusion", points.get(points.size() - 1).getString("conclusion"));
            rule.put("firstAt", points.get(0).getLongValue("runAt"));
            rule.put("lastAt", points.get(points.size() - 1).getLongValue("runAt"));
            rule.put("points", points);
            sorted.add(rule);
        }
        sorted.sort((a, b) -> {
            int byFail = Integer.compare(b.getIntValue("failCount"), a.getIntValue("failCount"));
            if (byFail != 0) {
                return byFail;
            }
            int byRate = Double.compare(a.getDoubleValue("passRate"), b.getDoubleValue("passRate"));
            if (byRate != 0) {
                return byRate;
            }
            return a.getString("ruleCode").compareTo(b.getString("ruleCode"));
        });
        JSONArray rules = new JSONArray();
        rules.addAll(sorted);
        JSONObject out = new JSONObject();
        out.put("window", win);
        out.put("ruleCodeFilter", filterRaw);
        out.put("totalRounds", all.size());
        out.put("roundsInWindow", tail.size());
        out.put("ruleCount", rules.size());
        out.put("rules", rules);
        out.put("summaryLine", formatRuleTrendLine(out));
        return out;
    }

    /**
     * 规则趋势播报行（纯函数，可单测）：「规则趋势 近 N 轮 · 规则 R 个 · 失败规则 F 个 · 最差 X（通过率 y%）」；
     * 空 → 「规则趋势 尚无报告」。
     */
    public static String formatRuleTrendLine(JSONObject out) {
        if (out == null) {
            return "规则趋势 尚无报告";
        }
        JSONArray rules = out.getJSONArray("rules");
        if (rules == null || rules.isEmpty()) {
            return "规则趋势 尚无报告";
        }
        int failRules = 0;
        JSONObject worst = null;
        for (int i = 0; i < rules.size(); i++) {
            JSONObject r = rules.getJSONObject(i);
            if (r.getIntValue("failCount") > 0) {
                failRules++;
            }
            if (worst == null || r.getDoubleValue("passRate") < worst.getDoubleValue("passRate")) {
                worst = r;
            }
        }
        StringBuilder sb = new StringBuilder();
        sb.append("规则趋势 近 ").append(out.getIntValue("roundsInWindow")).append(" 轮 · 规则 ")
                .append(rules.size()).append(" 个 · 失败规则 ").append(failRules).append(" 个");
        if (worst != null) {
            sb.append(" · 最差 ").append(worst.getString("ruleCode"))
                    .append("（通过率 ").append(fmt(worst.getDoubleValue("passRate"))).append("%）");
        }
        return sb.toString();
    }

    /**
     * 规则维度趋势 CSV 导出（纯函数，可单测）：limit 空 → 最近 100 轮（上限 100）；
     * 每规则一行（ruleCode/roundCount/checkCount/passCount/failCount/passRate/failRounds/
     * consecutiveFail/latestConclusion/firstAt/firstTime/lastAt/lastTime）。
     */
    public static JSONObject buildRuleTrendExport(List<JSONObject> rounds, Integer limit) {
        int lim = limit == null || limit <= 0 ? MAX_EXPORT_ROUNDS : Math.min(limit, MAX_EXPORT_ROUNDS);
        JSONObject trend = buildRuleTrend(rounds, null, lim);
        JSONArray rules = trend.getJSONArray("rules");
        StringBuilder sb = new StringBuilder();
        sb.append("ruleCode,roundCount,checkCount,passCount,failCount,passRate,failRounds,consecutiveFail,latestConclusion,firstAt,firstTime,lastAt,lastTime\n");
        for (int i = 0; i < rules.size(); i++) {
            JSONObject r = rules.getJSONObject(i);
            sb.append(csvField(r.getString("ruleCode"))).append(',')
                    .append(r.getIntValue("roundCount")).append(',')
                    .append(r.getIntValue("checkCount")).append(',')
                    .append(r.getIntValue("passCount")).append(',')
                    .append(r.getIntValue("failCount")).append(',')
                    .append(fmt(r.getDoubleValue("passRate"))).append(',')
                    .append(r.getIntValue("failRounds")).append(',')
                    .append(r.getIntValue("consecutiveFail")).append(',')
                    .append(csvField(r.getString("latestConclusion"))).append(',')
                    .append(r.getLongValue("firstAt")).append(',')
                    .append(csvField(formatCsvTime(r.getLongValue("firstAt")))).append(',')
                    .append(r.getLongValue("lastAt")).append(',')
                    .append(csvField(formatCsvTime(r.getLongValue("lastAt")))).append('\n');
        }
        JSONObject out = new JSONObject();
        out.put("fileName", "warehouse-quality-rule-trend-"
                + new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(new Date()) + ".csv");
        out.put("rowCount", rules.size());
        out.put("window", trend.getIntValue("window"));
        out.put("totalRounds", trend.getIntValue("totalRounds"));
        out.put("csv", sb.toString());
        return out;
    }

    /** CSV 字段转义（含逗号/引号/换行时双引号包裹 + 引号翻倍） */
    public static String csvField(String raw) {
        String v = raw == null ? "" : raw;
        if (v.indexOf(',') >= 0 || v.indexOf('"') >= 0 || v.indexOf('\n') >= 0 || v.indexOf('\r') >= 0) {
            return '"' + v.replace("\"", "\"\"") + '"';
        }
        return v;
    }

    /**
     * 趋势播报行（纯函数，可单测）：「趋势 近 N 轮 · 平均通过率 x% · 最近 y% · 最低 z% · 方向 X · 失败 N 轮」。
     */
    public static String formatTrendLine(JSONObject trend) {
        if (trend == null || trend.getIntValue("pointCount") == 0) {
            return "趋势 尚无报告";
        }
        return "趋势 近 " + trend.getIntValue("pointCount") + " 轮 · 平均通过率 "
                + fmt(trend.getDoubleValue("averagePassRate")) + "% · 最近 "
                + fmt(trend.getDoubleValue("latestPassRate")) + "% · 最低 "
                + fmt(trend.getDoubleValue("minPassRate")) + "% · 方向 "
                + directionText(trend.getString("direction")) + " · 失败 "
                + trend.getIntValue("failRounds") + " 轮";
    }

    /**
     * 告警播报行（纯函数，可单测）：「[级别] 类型 说明 · 通过率 x%」。
     */
    public static String formatAlertLine(JSONObject alert) {
        if (alert == null) {
            return "";
        }
        return "[" + safeText(alert.getString("level")) + "] " + safeText(alert.getString("type")) + " "
                + safeText(alert.getString("message")) + " · 通过率 " + fmt(alert.getDoubleValue("passRate")) + "%";
    }

    /**
     * 告警箱摘要播报行（纯函数，可单测）：告警 N 条 · 未读 U · 最近 [级别] 类型（最多含未读计数）；
     * 空箱 → 「尚无质量告警」。
     */
    public static String formatAlertSummary(List<JSONObject> alerts, Long lastReadAt) {
        if (alerts == null || alerts.isEmpty()) {
            return "尚无质量告警";
        }
        int unread = IngestAlertRegistry.unreadCount(alerts, lastReadAt);
        JSONObject latest = alerts.get(alerts.size() - 1);
        return "告警 " + alerts.size() + " 条 · 未读 " + unread + " · 最近 ["
                + safeText(latest.getString("level")) + "] " + safeText(latest.getString("type"));
    }

    private static String directionText(String direction) {
        if (DIRECTION_IMPROVING.equals(direction)) {
            return "向好";
        }
        if (DIRECTION_WORSENING.equals(direction)) {
            return "走弱";
        }
        if (DIRECTION_STABLE.equals(direction)) {
            return "稳定";
        }
        return "样本不足";
    }

    private static String formatCsvTime(long ms) {
        if (ms <= 0) {
            return "";
        }
        return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT).format(new Date(ms));
    }

    private static double round1(double v) {
        return Math.round(v * 10.0) / 10.0;
    }

    private static String fmt(double v) {
        return String.format(Locale.ROOT, "%.1f", v);
    }

    private static int asInt(Object v) {
        if (v instanceof Number) {
            return ((Number) v).intValue();
        }
        if (v == null) {
            return 0;
        }
        try {
            return Integer.parseInt(String.valueOf(v).trim());
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static String safeText(String raw) {
        return raw == null ? "" : raw.trim();
    }
}
