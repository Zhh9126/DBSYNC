package org.dbdatasync.biz.warehouse;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 质量告警通知联动（纯函数——Wave227，复刻 Wave220 追踪变更通知模式）。
 *
 * <p>质量报告轮询的告警评估（QualityTrendRegistry.evaluateAlerts 输出 fresh 告警）→
 * 通知条目生成（type=QUALITY_ALERT）→ 冷却抑制（同键 N 轮——恢复类不冷却）→ 通知箱环形合并。
 * webhook 投递复用 WebhookRegistry 通用纯函数（filterByTypes/buildPayload/applyDeliveryResult）。</p>
 *
 * @author DBDataSync
 * @version 2.2.1
 * @date 2027-01-02
 */
public final class QualityNotifyRegistry {

    private QualityNotifyRegistry() {
    }

    /** 通知类型：质量告警 */
    public static final String TYPE_QUALITY_ALERT = "QUALITY_ALERT";

    /** 质量告警四类（透传 QualityTrendRegistry 语义） */
    public static final List<String> QUALITY_ALERT_TYPES = java.util.Collections.unmodifiableList(
            java.util.Arrays.asList("PASS_RATE_LOW", "CONSECUTIVE_FAIL", "CONDITION_FAILED", "CONDITION_RECOVERED"));

    /** 通知箱环形保留上限 */
    public static final int MAX_NOTIFICATIONS = 200;

    /** 冷却缺省轮数（同键连续告警抑制） */
    public static final int DEFAULT_COOLDOWN_ROUNDS = 3;

    /** 冷却上限 */
    public static final int MAX_COOLDOWN_ROUNDS = 20;

    /** 开关归一（缺省停用——与追踪通知一致） */
    public static boolean normalizeNotifyEnabled(String raw) {
        return raw != null && Boolean.parseBoolean(raw.trim());
    }

    /** 冷却轮数归一（缺省 3 · 0~20） */
    public static int normalizeCooldownRounds(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return DEFAULT_COOLDOWN_ROUNDS;
        }
        try {
            int v = Integer.parseInt(raw.trim());
            return Math.max(Math.min(v, MAX_COOLDOWN_ROUNDS), 0);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("冷却轮数必须为整数: " + raw);
        }
    }

    /**
     * 通知条目构造（纯函数，可单测）：质量告警（type/level/model/summaryLine）→
     * 通知条目（type=QUALITY_ALERT · qualityType · level 原样 · taskName=质量报告 · message=告警播报行）。
     */
    public static JSONObject buildQualityNotification(JSONObject alert, int roundNo, long now) {
        if (alert == null) {
            throw new IllegalArgumentException("质量告警不能为空");
        }
        String qualityType = safeText(alert.getString("type"));
        if (!QUALITY_ALERT_TYPES.contains(qualityType)) {
            throw new IllegalArgumentException("不支持的告警类型: " + qualityType);
        }
        JSONObject n = new JSONObject();
        n.put("id", "qa-" + now + "-" + qualityType.toLowerCase(Locale.ROOT));
        n.put("type", TYPE_QUALITY_ALERT);
        n.put("qualityType", qualityType);
        n.put("level", safeText(alert.getString("level")));
        n.put("taskName", "质量报告");
        n.put("taskType", "QUALITY");
        String msg = safeText(alert.getString("summaryLine"));
        if (msg.isEmpty()) {
            msg = safeText(alert.getString("message"));
        }
        n.put("message", msg);
        n.put("notifyAt", Long.valueOf(now));
        n.put("roundNo", Integer.valueOf(Math.max(roundNo, 0)));
        n.put("channel", IngestOpsRegistry.CHANNEL_OUTBOX);
        n.put("status", "RECORDED");
        return n;
    }

    /**
     * 通知计划（纯函数，可单测）：fresh 告警 → 冷却抑制后的通知列表。
     *
     * 冷却键=qualityType（质量报告全局维度——非按模型）；states 记各键最近通知轮数；
     * 同键距上次通知不足 cooldown 轮则抑制；CONDITION_RECOVERED（恢复）不冷却——恢复必须通知。
     * 输出：notifications / suppressedCount / states（更新后）/ summaryLine。
     */
    public static JSONObject planQualityNotifications(List<JSONObject> alerts, JSONObject states,
                                                      int roundNo, int cooldown) {
        JSONObject out = new JSONObject();
        List<JSONObject> notifications = new ArrayList<>();
        int suppressed = 0;
        Map<String, Object> newStates = new LinkedHashMap<>();
        if (states != null) {
            newStates.putAll(states);
        }
        if (alerts != null) {
            for (JSONObject a : alerts) {
                if (a == null) {
                    continue;
                }
                String key = safeText(a.getString("type"));
                Object lastRaw = newStates.get(key);
                int lastRound = lastRaw instanceof Number ? ((Number) lastRaw).intValue() : Integer.MIN_VALUE;
                boolean recovered = "CONDITION_RECOVERED".equals(key);
                if (!recovered && cooldown > 0 && roundNo - lastRound <= cooldown && lastRound != Integer.MIN_VALUE) {
                    suppressed++;
                    continue;
                }
                notifications.add(buildQualityNotification(a, roundNo, a.getLongValue("notifyAt")));
                newStates.put(key, Integer.valueOf(roundNo));
            }
        }
        JSONObject stateOut = new JSONObject();
        stateOut.putAll(newStates);
        out.put("notifications", notifications);
        out.put("suppressedCount", suppressed);
        out.put("states", stateOut);
        out.put("summaryLine", formatNotifyLine(notifications, suppressed));
        return out;
    }

    /**
     * 通知箱合并（纯函数，可单测）：新通知在前 + 旧箱在后，环形截断 maxKeep（新 → 旧）。
     */
    public static List<JSONObject> mergeNotifications(List<JSONObject> box, List<JSONObject> added, int maxKeep) {
        List<JSONObject> out = new ArrayList<>();
        if (added != null) {
            for (JSONObject n : added) {
                if (n != null) {
                    out.add(n);
                }
            }
        }
        if (box != null) {
            for (JSONObject n : box) {
                if (n != null) {
                    out.add(n);
                }
            }
        }
        int keep = maxKeep <= 0 ? MAX_NOTIFICATIONS : maxKeep;
        if (out.size() > keep) {
            out = new ArrayList<>(out.subList(0, keep));
        }
        return out;
    }

    /** 通知播报行（纯函数）：「质量通知 2 条（通过率低 1 · 连续失败 1）· 抑制 1」 */
    public static String formatNotifyLine(List<JSONObject> notifications, int suppressed) {
        Map<String, Integer> byType = new LinkedHashMap<>();
        if (notifications != null) {
            for (JSONObject n : notifications) {
                if (n == null) {
                    continue;
                }
                String t = safeText(n.getString("qualityType"));
                byType.put(t, byType.getOrDefault(t, Integer.valueOf(0)).intValue() + 1);
            }
        }
        StringBuilder sb = new StringBuilder("质量通知 ").append(notifications == null ? 0 : notifications.size()).append(" 条");
        if (!byType.isEmpty()) {
            sb.append("（");
            boolean first = true;
            for (Map.Entry<String, Integer> e : byType.entrySet()) {
                if (!first) {
                    sb.append(" · ");
                }
                sb.append(typeText(e.getKey())).append(' ').append(e.getValue().intValue());
                first = false;
            }
            sb.append("）");
        }
        if (suppressed > 0) {
            sb.append(" · 抑制 ").append(suppressed);
        }
        return sb.toString();
    }

    /** 告警类型中文（辅助） */
    private static String typeText(String type) {
        if ("PASS_RATE_LOW".equals(type)) {
            return "通过率低";
        }
        if ("CONSECUTIVE_FAIL".equals(type)) {
            return "连续失败";
        }
        if ("CONDITION_FAILED".equals(type)) {
            return "条件失败";
        }
        if ("CONDITION_RECOVERED".equals(type)) {
            return "条件恢复";
        }
        return type;
    }

    private static String safeText(String raw) {
        return raw == null ? "" : raw.trim();
    }
}
