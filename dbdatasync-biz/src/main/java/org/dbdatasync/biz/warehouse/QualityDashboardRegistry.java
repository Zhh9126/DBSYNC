package org.dbdatasync.biz.warehouse;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * 质量看板聚合（纯函数——Wave240，方向 D 深化：趋势 + 告警箱 + 通知联动 + 规则绑定一屏总览）。
 *
 * <p>四块聚合（输入由 QualityReportService 从既有端点方法取——纯函数不碰 IO）：
 * ① 趋势块（trend() 输出：direction / 最新·平均·最低·最高通过率 / 点数 / 连续失败轮数）；
 * ② 告警块（alertConfig() 输出：total / unread / types 五计数 / latest 类型·级别·时间）；
 * ③ 通知联动块（notifyConfig() 输出：开关 / 冷却轮数 / 通知数 / 未读 / webhook 配置状态）；
 * ④ 规则绑定块（QualityRuleBindingService.list() 的 bindings 数组：总数 + 按规则码分布 + 涉及模型数）。
 * 输出统一 dashboard 结构 + 综合状态（HEALTHY / ATTENTION / UNKNOWN）+ 播报行。</p>
 *
 * @author DBDataSync
 * @version 2.2.1
 * @date 2027-01-02
 */
public final class QualityDashboardRegistry {

    private static final String STATUS_HEALTHY = "HEALTHY";
    private static final String STATUS_ATTENTION = "ATTENTION";
    private static final String STATUS_UNKNOWN = "UNKNOWN";

    private QualityDashboardRegistry() {
    }

    /**
     * 看板聚合（纯函数，可单测）：四块输入 → 统一看板。
     *
     * @param trend    trend() 输出（config / analysis / summaryLine）
     * @param alertBox alertConfig() 输出（total / unread / types / latest / summaryLine）
     * @param notify   notifyConfig() 输出（enabled / cooldownRounds / notifyCount / unread / webhook）
     * @param bindings 绑定列表（QualityRuleBindingService.list() 的 bindings 数组）
     * @return {status, passRateThreshold, trend, alerts, notify, bindings, summaryLine}
     */
    public static JSONObject buildDashboard(JSONObject trend, JSONObject alertBox, JSONObject notify,
                                            JSONArray bindings) {
        JSONObject out = new JSONObject();
        Double threshold = thresholdOf(trend);
        // ① 趋势块（提取关键摘要——不搬全量点）
        JSONObject trendBlock = new JSONObject();
        JSONObject analysis = trend == null ? null : trend.getJSONObject("analysis");
        if (analysis != null) {
            trendBlock.put("direction", analysis.getString("direction"));
            trendBlock.put("latestPassRate", analysis.get("latestPassRate"));
            trendBlock.put("averagePassRate", analysis.get("averagePassRate"));
            trendBlock.put("minPassRate", analysis.get("minPassRate"));
            trendBlock.put("maxPassRate", analysis.get("maxPassRate"));
            trendBlock.put("pointCount", intOf(analysis.get("pointCount")));
            trendBlock.put("totalRounds", intOf(analysis.get("totalRounds")));
            trendBlock.put("consecutiveFail", intOf(analysis.get("consecutiveFail")));
        }
        trendBlock.put("empty", analysis == null || intOf(analysis.get("pointCount")) == 0);
        trendBlock.put("summaryLine", trend == null ? "" : safe(trend.getString("summaryLine")));
        out.put("trend", trendBlock);
        // ② 告警块
        JSONObject alertBlock = new JSONObject();
        if (alertBox != null) {
            alertBlock.put("total", intOf(alertBox.get("total")));
            alertBlock.put("unread", intOf(alertBox.get("unread")));
            JSONObject types = alertBox.getJSONObject("types");
            if (types != null) {
                JSONObject t = new JSONObject();
                t.put("total", intOf(types.get("total")));
                t.put("passRateLow", intOf(types.get("passRateLow")));
                t.put("consecutiveFail", intOf(types.get("consecutiveFail")));
                t.put("conditionFailed", intOf(types.get("conditionFailed")));
                t.put("conditionRecovered", intOf(types.get("conditionRecovered")));
                alertBlock.put("types", t);
            }
            JSONObject latest = alertBox.getJSONObject("latest");
            if (latest != null) {
                alertBlock.put("latestType", latest.getString("type"));
                alertBlock.put("latestLevel", latest.getString("level"));
                alertBlock.put("latestAt", latest.get("notifyAt"));
            }
            alertBlock.put("summaryLine", safe(alertBox.getString("summaryLine")));
        }
        out.put("alerts", alertBlock);
        // ③ 通知联动块
        JSONObject notifyBlock = new JSONObject();
        if (notify != null) {
            notifyBlock.put("enabled", Boolean.valueOf(notify.getBooleanValue("enabled")));
            notifyBlock.put("cooldownRounds", intOf(notify.get("cooldownRounds")));
            notifyBlock.put("notifyCount", intOf(notify.get("notifyCount")));
            notifyBlock.put("unread", intOf(notify.get("unread")));
            JSONObject webhook = notify.getJSONObject("webhook");
            boolean configured = webhook != null && webhook.getBooleanValue("configured");
            boolean webhookEnabled = configured && webhook != null && webhook.getBooleanValue("enabled");
            notifyBlock.put("webhookConfigured", configured);
            notifyBlock.put("webhookEnabled", webhookEnabled);
        }
        out.put("notify", notifyBlock);
        // ④ 规则绑定块
        JSONObject bindBlock = new JSONObject();
        Map<String, Integer> byRule = new LinkedHashMap<>();
        Set<String> modelIds = new LinkedHashSet<>();
        int bindCount = 0;
        if (bindings != null) {
            for (int i = 0; i < bindings.size(); i++) {
                JSONObject b = bindings.getJSONObject(i);
                if (b == null) {
                    continue;
                }
                bindCount++;
                String rule = safe(b.getString("ruleCode"));
                if (rule.isEmpty()) {
                    rule = safe(b.getString("ruleType"));
                }
                if (rule.isEmpty()) {
                    rule = "UNKNOWN";
                }
                byRule.put(rule, Integer.valueOf(byRule.getOrDefault(rule, Integer.valueOf(0)).intValue() + 1));
                String modelId = safe(b.getString("modelId"));
                if (!modelId.isEmpty()) {
                    modelIds.add(modelId);
                }
            }
        }
        bindBlock.put("total", bindCount);
        bindBlock.put("modelCount", modelIds.size());
        bindBlock.put("byRuleCode", byRule);
        out.put("bindings", bindBlock);
        // 综合状态（按最新通过率对比阈值）
        out.put("passRateThreshold", threshold);
        out.put("status", statusOf(trendBlock, threshold.doubleValue()));
        out.put("summaryLine", formatLine(out));
        return out;
    }

    /** 综合状态判定（纯函数）：无数据点 → UNKNOWN；最新通过率 ≥ 阈值 → HEALTHY；否则 ATTENTION */
    public static String statusOf(JSONObject trendBlock, double threshold) {
        if (trendBlock == null || trendBlock.getBooleanValue("empty")
                || !(trendBlock.get("latestPassRate") instanceof Number)) {
            return STATUS_UNKNOWN;
        }
        double latest = ((Number) trendBlock.get("latestPassRate")).doubleValue();
        return latest + 0.0001 >= threshold ? STATUS_HEALTHY : STATUS_ATTENTION;
    }

    /** 阈值提取（trend.config.passRateThreshold；缺省 95.0） */
    public static Double thresholdOf(JSONObject trend) {
        JSONObject config = trend == null ? null : trend.getJSONObject("config");
        if (config != null && config.get("passRateThreshold") instanceof Number) {
            return Double.valueOf(((Number) config.get("passRateThreshold")).doubleValue());
        }
        return Double.valueOf(QualityTrendRegistry.DEFAULT_PASS_RATE_THRESHOLD);
    }

    /**
     * 看板播报行（纯函数，可单测）：
     * 「质量看板：趋势 IMPROVING（均 96.7% · 最近 100.0%）· 告警 16（未读 10）· 通知已启用 · 绑定 2（NULL_RATE 1 · UNIQUE_PK 1）」。
     */
    public static String formatLine(JSONObject dashboard) {
        if (dashboard == null) {
            return "质量看板无数据";
        }
        StringBuilder sb = new StringBuilder("质量看板：");
        JSONObject trend = dashboard.getJSONObject("trend");
        if (trend != null && trend.getString("direction") != null) {
            sb.append("趋势 ").append(trend.getString("direction"));
            sb.append("（均 ").append(pct(trend.get("averagePassRate")))
                    .append(" · 最近 ").append(pct(trend.get("latestPassRate"))).append("）");
        } else {
            sb.append("趋势 —");
        }
        JSONObject alerts = dashboard.getJSONObject("alerts");
        sb.append(" · 告警 ").append(alerts == null ? 0 : alerts.getIntValue("total"));
        if (alerts != null && alerts.get("unread") != null) {
            sb.append("（未读 ").append(alerts.getIntValue("unread")).append("）");
        }
        JSONObject notify = dashboard.getJSONObject("notify");
        if (notify != null && notify.get("enabled") != null) {
            sb.append(" · 通知").append(Boolean.TRUE.equals(notify.get("enabled")) ? "已启用" : "未启用");
        }
        JSONObject bind = dashboard.getJSONObject("bindings");
        if (bind != null) {
            sb.append(" · 绑定 ").append(bind.getIntValue("total"));
            Object raw = bind.get("byRuleCode");
            if (raw instanceof Map) {
                Map<?, ?> byRule = (Map<?, ?>) raw;
                if (!byRule.isEmpty()) {
                    sb.append("（");
                    boolean first = true;
                    int shown = 0;
                    for (Object k : byRule.keySet()) {
                        if (shown >= 3) {
                            sb.append(" · …");
                            break;
                        }
                        if (!first) {
                            sb.append(" · ");
                        }
                        sb.append(k).append(" ").append(byRule.get(k));
                        first = false;
                        shown++;
                    }
                    sb.append("）");
                }
            }
        }
        return sb.toString();
    }

    private static String pct(Object v) {
        if (!(v instanceof Number)) {
            return "—";
        }
        return ((Number) v).doubleValue() + "%";
    }

    private static int intOf(Object v) {
        return v instanceof Number ? ((Number) v).intValue() : 0;
    }

    private static String safe(String raw) {
        return raw == null ? "" : raw.trim();
    }
}
