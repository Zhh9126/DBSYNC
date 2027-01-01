package org.dbdatasync.biz.warehouse;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 入仓告警通知 webhook 投递渠道（纯函数——Wave216）。
 *
 * 能力点：
 * ① 配置校验——url 必须 http/https；超时 1000~30000ms（缺省 5000）；重试 0~3 次（缺省 1）；
 *    types 为通知类型子集（NEW_ALERT / ONGOING_ALERT / RECOVERY——缺省全投）；secret 可选（请求头 X-Webhook-Secret）；
 * ② 投递载荷构造——事件条目摘要（type / taskName / level / message / consecutiveAlertRounds / notifyAt）+ 摘要行；
 * ③ 响应分类——2xx 为 SENT、其它状态码为 FAILED；
 * ④ 通知条目过滤（按配置 types）与投递结果回写（channel / sentAt / lastError——纯函数部分）。
 *
 * HTTP 实际投递由 IngestOpsService 承担（HttpURLConnection——无新依赖）。
 */
public final class WebhookRegistry {

    private WebhookRegistry() {
    }

    /** 投递成功渠道标记 */
    public static final String CHANNEL_WEBHOOK = "webhook";

    /** 缺省超时（毫秒） */
    public static final int DEFAULT_TIMEOUT_MS = 5000;

    /** 缺省重试次数 */
    public static final int DEFAULT_RETRY = 1;

    /** 最小超时（毫秒） */
    public static final int MIN_TIMEOUT_MS = 1000;

    /** 最大超时（毫秒） */
    public static final int MAX_TIMEOUT_MS = 30000;

    /** secret 头名 */
    public static final String SECRET_HEADER = "X-Webhook-Secret";

    /**
     * 配置归一与校验（纯函数，可单测）：url / timeoutMs / retry / types / secret → 规范化配置；
     * 非法输入抛 IllegalArgumentException（中文提示）。
     */
    public static JSONObject normalizeConfig(String rawUrl, String rawTimeout, String rawRetry,
                                             String rawTypes, String rawSecret) {
        String url = rawUrl == null ? "" : rawUrl.trim();
        if (url.isEmpty()) {
            throw new IllegalArgumentException("webhook URL 不能为空");
        }
        if (!url.toLowerCase(Locale.ROOT).startsWith("http://")
                && !url.toLowerCase(Locale.ROOT).startsWith("https://")) {
            throw new IllegalArgumentException("webhook URL 必须以 http:// 或 https:// 开头: " + url);
        }
        int timeout = DEFAULT_TIMEOUT_MS;
        if (rawTimeout != null && !rawTimeout.trim().isEmpty()) {
            try {
                timeout = Integer.parseInt(rawTimeout.trim());
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("超时毫秒必须为整数: " + rawTimeout);
            }
            if (timeout < MIN_TIMEOUT_MS || timeout > MAX_TIMEOUT_MS) {
                throw new IllegalArgumentException("超时毫秒须在 " + MIN_TIMEOUT_MS + "~" + MAX_TIMEOUT_MS + " 之间: " + timeout);
            }
        }
        int retry = DEFAULT_RETRY;
        if (rawRetry != null && !rawRetry.trim().isEmpty()) {
            try {
                retry = Integer.parseInt(rawRetry.trim());
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("重试次数必须为整数: " + rawRetry);
            }
            if (retry < 0 || retry > 3) {
                throw new IllegalArgumentException("重试次数须在 0~3 之间: " + retry);
            }
        }
        List<String> types = parseTypes(rawTypes);
        String secret = rawSecret == null ? "" : rawSecret.trim();
        JSONObject out = new JSONObject();
        out.put("url", url);
        out.put("timeoutMs", timeout);
        out.put("retry", retry);
        out.put("types", types);
        out.put("secret", secret);
        out.put("enabled", true);
        return out;
    }

    /**
     * 通知类型列表解析（纯函数，可单测）：逗号分隔、忽略大小写、去重保序；
     * 空值 → 全类型（NEW_ALERT / ONGOING_ALERT / RECOVERY）；非法类型拒绝。
     */
    public static List<String> parseTypes(String rawTypes) {
        List<String> out = new ArrayList<>();
        if (rawTypes == null || rawTypes.trim().isEmpty()) {
            out.addAll(IngestOpsRegistry.NOTIFY_TYPES);
            return out;
        }
        for (String part : rawTypes.split("[,，;；]")) {
            String t = part.trim().toUpperCase(Locale.ROOT);
            if (t.isEmpty()) {
                continue;
            }
            if (!IngestOpsRegistry.NOTIFY_TYPES.contains(t)) {
                throw new IllegalArgumentException("不支持的投递类型: " + t + "（可选 " + IngestOpsRegistry.NOTIFY_TYPES + "）");
            }
            if (!out.contains(t)) {
                out.add(t);
            }
        }
        if (out.isEmpty()) {
            out.addAll(IngestOpsRegistry.NOTIFY_TYPES);
        }
        return out;
    }

    /**
     * 投递载荷构造（纯函数，可单测）：事件条目摘要列表 + 摘要行 + 生成时间。
     */
    public static JSONObject buildPayload(List<JSONObject> notifications, long now) {
        List<JSONObject> items = new ArrayList<>();
        int newAlert = 0;
        int ongoing = 0;
        int recovery = 0;
        if (notifications != null) {
            for (JSONObject n : notifications) {
                if (n == null) {
                    continue;
                }
                String type = safeText(n.getString("type"));
                if (IngestOpsRegistry.NOTIFY_NEW_ALERT.equals(type)) {
                    newAlert++;
                } else if (IngestOpsRegistry.NOTIFY_ONGOING_ALERT.equals(type)) {
                    ongoing++;
                } else if (IngestOpsRegistry.NOTIFY_RECOVERY.equals(type)) {
                    recovery++;
                }
                JSONObject item = new JSONObject();
                item.put("type", type);
                item.put("taskName", safeText(n.getString("taskName")));
                item.put("level", safeText(n.getString("level")));
                item.put("message", safeText(n.getString("message")));
                item.put("consecutiveAlertRounds", n.getIntValue("consecutiveAlertRounds"));
                item.put("notifyAt", n.getLong("notifyAt"));
                items.add(item);
            }
        }
        JSONObject out = new JSONObject();
        out.put("source", "DBDataSync-ingest-ops");
        out.put("eventCount", items.size());
        out.put("newAlert", newAlert);
        out.put("ongoingAlert", ongoing);
        out.put("recovery", recovery);
        out.put("summaryLine", "通知 " + items.size() + " 条（新增告警 " + newAlert + " · 持续告警 " + ongoing + " · 恢复 " + recovery + "）");
        out.put("events", items);
        out.put("generatedAt", now);
        return out;
    }

    /**
     * 响应分类（纯函数，可单测）：2xx → SENT；其它 → FAILED。
     */
    public static String classifyResponse(int statusCode) {
        return statusCode >= 200 && statusCode < 300 ? "SENT" : "FAILED";
    }

    /**
     * 按配置类型过滤待投递通知（纯函数，可单测）：配置 types 为空 → 全投。
     */
    public static List<JSONObject> filterByTypes(List<JSONObject> notifications, List<String> types) {
        List<JSONObject> out = new ArrayList<>();
        if (notifications == null) {
            return out;
        }
        boolean all = types == null || types.isEmpty();
        for (JSONObject n : notifications) {
            if (n == null) {
                continue;
            }
            if (all || types.contains(safeText(n.getString("type")))) {
                out.add(n);
            }
        }
        return out;
    }

    /**
     * 投递结果回写通知条目（纯函数，可单测——原地修改）：
     * SENT → channel=webhook + sentAt + deliveryStatus=SENT；
     * FAILED → channel 保持 outbox + deliveryStatus=FAILED + lastError。
     */
    public static void applyDeliveryResult(List<JSONObject> notifications, boolean sent, String lastError, long now) {
        if (notifications == null) {
            return;
        }
        for (JSONObject n : notifications) {
            if (n == null) {
                continue;
            }
            n.put("deliveryStatus", sent ? "SENT" : "FAILED");
            n.put("deliveredAt", sent ? Long.valueOf(now) : null);
            n.put("lastError", sent ? null : (lastError == null ? "" : lastError));
            if (sent) {
                n.put("channel", CHANNEL_WEBHOOK);
            }
        }
    }

    /** 安全取文本（null → 空串 + 去首尾空白） */
    private static String safeText(String raw) {
        return raw == null ? "" : raw.trim();
    }

    /** 通知条目类型数组（载荷构造辅助——供测试断言） */
    public static JSONArray typeArray(List<JSONObject> notifications) {
        JSONArray arr = new JSONArray();
        if (notifications != null) {
            for (JSONObject n : notifications) {
                if (n != null) {
                    arr.add(safeText(n.getString("type")));
                }
            }
        }
        return arr;
    }
}
