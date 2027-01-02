package org.dbdatasync.biz.warehouse;

import com.alibaba.fastjson2.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 通知渠道统一配置（纯函数——Wave229）。
 *
 * 能力点：
 * ① 模式归一——INDEPENDENT（各源独立 webhook 配置，缺省）/ UNIFIED（统一渠道——三源共用统一 webhook）；
 * ② 渠道归一——INGEST（入仓告警）/ TRACKER（表数据追踪）/ QUALITY（质量告警），逗号分隔去重保序，空回退全选；
 * ③ 渠道视图——三源独立配置归一为统一视图（configured / enabled / url / timeoutMs / retry / types / secretSet）；
 * ④ 统一配置构建——复用 WebhookRegistry.normalizeConfig 校验 URL / 超时 / 重试（+ enabled / mode / channels）；
 * ⑤ 生效配置解析——UNIFIED（统一渠道生效）/ CHANNEL（渠道独立配置）/ NONE（未配置）；
 * ⑥ 汇总统计与播报行 / 连通测试载荷与播报行；
 * ⑦ Wave230 投递生效配置解析——三源投递路径按统一配置优先（resolveDelivery：可投递判定 + 生效 url/超时/重试/secret + 渠道自身 types + 投递播报行）。
 */
public final class NotifyChannelRegistry {

    private NotifyChannelRegistry() {
    }

    /** 模式：各源独立配置（缺省） */
    public static final String MODE_INDEPENDENT = "INDEPENDENT";

    /** 模式：统一渠道 */
    public static final String MODE_UNIFIED = "UNIFIED";

    /** 渠道名 */
    public static final String CHANNEL_INGEST = "INGEST";
    public static final String CHANNEL_TRACKER = "TRACKER";
    public static final String CHANNEL_QUALITY = "QUALITY";

    /** 渠道清单（固定顺序） */
    public static final List<String> CHANNELS = Collections.unmodifiableList(
            Arrays.asList(CHANNEL_INGEST, CHANNEL_TRACKER, CHANNEL_QUALITY));

    /** 生效来源 */
    public static final String SOURCE_UNIFIED = "UNIFIED";
    public static final String SOURCE_CHANNEL = "CHANNEL";
    public static final String SOURCE_NONE = "NONE";

    /** 渠道中文名 */
    public static String channelText(String channel) {
        if (CHANNEL_INGEST.equals(channel)) {
            return "入仓告警";
        }
        if (CHANNEL_TRACKER.equals(channel)) {
            return "表数据追踪";
        }
        if (CHANNEL_QUALITY.equals(channel)) {
            return "质量告警";
        }
        return channel == null ? "" : channel;
    }

    /**
     * 模式归一：空 → INDEPENDENT；大小写不敏感；非法拒绝。
     */
    public static String normalizeMode(String raw) {
        String m = raw == null ? "" : raw.trim().toUpperCase(Locale.ROOT);
        if (m.isEmpty()) {
            return MODE_INDEPENDENT;
        }
        if (!MODE_INDEPENDENT.equals(m) && !MODE_UNIFIED.equals(m)) {
            throw new IllegalArgumentException("不支持的通知渠道模式: " + raw + "（可选 INDEPENDENT / UNIFIED）");
        }
        return m;
    }

    /**
     * 渠道集合归一：逗号 / 分号分隔，忽略大小写去重保序；空 → 全选三渠道；非法拒绝。
     */
    public static List<String> normalizeChannels(String raw) {
        List<String> out = new ArrayList<>();
        if (raw == null || raw.trim().isEmpty()) {
            out.addAll(CHANNELS);
            return out;
        }
        for (String part : raw.split("[,，;；]")) {
            String c = part.trim().toUpperCase(Locale.ROOT);
            if (c.isEmpty()) {
                continue;
            }
            if (!CHANNELS.contains(c)) {
                throw new IllegalArgumentException("不支持的渠道: " + c + "（可选 " + CHANNELS + "）");
            }
            if (!out.contains(c)) {
                out.add(c);
            }
        }
        if (out.isEmpty()) {
            out.addAll(CHANNELS);
        }
        return out;
    }

    /**
     * 统一渠道配置构建（纯函数）：URL / 超时 / 重试复用 WebhookRegistry.normalizeConfig 校验；
     * 附 mode / channels / enabled。
     */
    public static JSONObject buildUnifiedConfig(Map<String, String> params) {
        Map<String, String> p = params == null ? new LinkedHashMap<String, String>() : params;
        String mode = normalizeMode(p.get("mode"));
        List<String> channels = normalizeChannels(p.get("channels"));
        JSONObject base = WebhookRegistry.normalizeConfig(p.get("url"), p.get("timeoutMs"), p.get("retry"), null, p.get("secret"));
        JSONObject out = new JSONObject();
        out.put("mode", mode);
        out.put("channels", channels);
        out.put("url", base.getString("url"));
        out.put("timeoutMs", base.getIntValue("timeoutMs"));
        out.put("retry", base.getIntValue("retry"));
        out.put("secret", base.getString("secret"));
        out.put("enabled", !"false".equalsIgnoreCase(trim(p.get("enabled"))));
        return out;
    }

    /**
     * 统一配置脱敏视图（secret 仅返回 secretSet / secretLength）。
     */
    public static JSONObject unifiedView(JSONObject unified) {
        JSONObject out = new JSONObject();
        if (unified == null) {
            out.put("configured", Boolean.FALSE);
            out.put("enabled", Boolean.FALSE);
            out.put("mode", MODE_INDEPENDENT);
            out.put("channels", new ArrayList<String>());
            return out;
        }
        out.put("configured", Boolean.TRUE);
        out.put("mode", normalizeModeSafe(unified.getString("mode")));
        out.put("enabled", Boolean.valueOf(!"false".equalsIgnoreCase(trim(String.valueOf(unified.get("enabled"))))));
        out.put("url", trim(unified.getString("url")));
        out.put("timeoutMs", Integer.valueOf(unified.getIntValue("timeoutMs")));
        out.put("retry", Integer.valueOf(unified.getIntValue("retry")));
        out.put("channels", channelsOf(unified));
        String secret = trim(unified.getString("secret"));
        out.put("secretSet", Boolean.valueOf(!secret.isEmpty()));
        out.put("secretLength", Integer.valueOf(secret.length()));
        return out;
    }

    /** 统一配置渠道清单（容错读取——无则空） */
    private static List<String> channelsOf(JSONObject unified) {
        List<String> out = new ArrayList<>();
        Object raw = unified.get("channels");
        if (raw instanceof List) {
            for (Object o : (List<?>) raw) {
                if (o != null) {
                    out.add(String.valueOf(o));
                }
            }
        }
        return out;
    }

    private static String normalizeModeSafe(String raw) {
        try {
            return normalizeMode(raw);
        } catch (IllegalArgumentException e) {
            return MODE_INDEPENDENT;
        }
    }

    /**
     * 渠道独立配置视图（三源归一）：raw 为各源 webhook 配置对象（可能为 null / 空）。
     */
    public static JSONObject channelView(String channel, JSONObject raw) {
        JSONObject out = new JSONObject();
        out.put("channel", channel);
        out.put("channelText", channelText(channel));
        String url = raw == null ? "" : trim(raw.getString("url"));
        boolean configured = !url.isEmpty();
        out.put("configured", Boolean.valueOf(configured));
        out.put("url", url);
        if (!configured) {
            out.put("enabled", Boolean.FALSE);
            out.put("timeoutMs", Integer.valueOf(WebhookRegistry.DEFAULT_TIMEOUT_MS));
            out.put("retry", Integer.valueOf(WebhookRegistry.DEFAULT_RETRY));
            out.put("types", new ArrayList<String>());
            out.put("secretSet", Boolean.FALSE);
            return out;
        }
        out.put("enabled", Boolean.valueOf(!"false".equalsIgnoreCase(trim(String.valueOf(raw.get("enabled"))))));
        int timeout = raw.getIntValue("timeoutMs");
        out.put("timeoutMs", Integer.valueOf(timeout > 0 ? timeout : WebhookRegistry.DEFAULT_TIMEOUT_MS));
        int retry = raw.getIntValue("retry");
        out.put("retry", Integer.valueOf(retry >= 0 ? retry : WebhookRegistry.DEFAULT_RETRY));
        out.put("types", raw.get("types") == null ? new ArrayList<String>() : raw.get("types"));
        String secret = trim(raw.getString("secret"));
        out.put("secretSet", Boolean.valueOf(!secret.isEmpty()));
        return out;
    }

    /**
     * 生效配置解析：统一渠道启用且模式 UNIFIED 且渠道在统一清单内 → UNIFIED（统一 URL/超时/重试/secret）；
     * 否则渠道独立配置存在 → CHANNEL；否则 NONE。返回含 source / url / timeoutMs / retry / secret / enabled（含明文 secret —— 调用方输出前脱敏）。
     */

    public static JSONObject resolveEffective(String channel, JSONObject unified, JSONObject channelRaw) {
        JSONObject out = new JSONObject();
        if (unified != null) {
            boolean unifiedEnabled = !"false".equalsIgnoreCase(trim(String.valueOf(unified.get("enabled"))));
            boolean unifiedMode = MODE_UNIFIED.equals(normalizeModeSafe(unified.getString("mode")));
            String unifiedUrl = trim(unified.getString("url"));
            if (unifiedEnabled && unifiedMode && !unifiedUrl.isEmpty() && channelsOf(unified).contains(channel)) {
                String secret = trim(unified.getString("secret"));
                if (secret.isEmpty() && channelRaw != null) {
                    secret = trim(channelRaw.getString("secret"));
                }
                out.put("source", SOURCE_UNIFIED);
                out.put("enabled", Boolean.TRUE);
                out.put("url", unifiedUrl);
                out.put("timeoutMs", Integer.valueOf(unified.getIntValue("timeoutMs") > 0
                        ? unified.getIntValue("timeoutMs") : WebhookRegistry.DEFAULT_TIMEOUT_MS));
                out.put("retry", Integer.valueOf(unified.getIntValue("retry") >= 0
                        ? unified.getIntValue("retry") : WebhookRegistry.DEFAULT_RETRY));
                out.put("secret", secret);
                return out;
            }
        }
        JSONObject view = channelView(channel, channelRaw);
        if (view.getBooleanValue("configured")) {
            out.put("source", SOURCE_CHANNEL);
            out.put("enabled", view.get("enabled"));
            out.put("url", view.getString("url"));
            out.put("timeoutMs", view.get("timeoutMs"));
            out.put("retry", view.get("retry"));
            out.put("secret", channelRaw == null ? "" : trim(channelRaw.getString("secret")));
            return out;
        }
        out.put("source", SOURCE_NONE);
        out.put("enabled", Boolean.FALSE);
        out.put("url", "");
        out.put("timeoutMs", Integer.valueOf(WebhookRegistry.DEFAULT_TIMEOUT_MS));
        out.put("retry", Integer.valueOf(WebhookRegistry.DEFAULT_RETRY));
        out.put("secret", "");
        return out;
    }

    /**
     * 生效配置对外视图（去除明文 secret）。
     */
    public static JSONObject effectiveView(String channel, JSONObject unified, JSONObject channelRaw) {
        JSONObject effective = resolveEffective(channel, unified, channelRaw);
        JSONObject out = new JSONObject();
        out.put("channel", channel);
        out.put("channelText", channelText(channel));
        out.put("source", effective.getString("source"));
        out.put("sourceText", sourceText(effective.getString("source")));
        out.put("enabled", effective.get("enabled"));
        out.put("url", effective.getString("url"));
        out.put("timeoutMs", effective.get("timeoutMs"));
        out.put("retry", effective.get("retry"));
        out.put("secretSet", Boolean.valueOf(!trim(effective.getString("secret")).isEmpty()));
        return out;
    }

    /** 生效来源中文名 */
    public static String sourceText(String source) {
        if (SOURCE_UNIFIED.equals(source)) {
            return "统一渠道";
        }
        if (SOURCE_CHANNEL.equals(source)) {
            return "渠道独立";
        }
        return "未配置";
    }

    /**
     * 汇总统计（三渠道视图 + 统一配置）：configuredCount / enabledCount / total / unifiedEnabled / unifiedMode。
     */
    public static JSONObject summarize(List<JSONObject> views, JSONObject unified) {
        int configured = 0;
        int enabled = 0;
        if (views != null) {
            for (JSONObject v : views) {
                if (v == null) {
                    continue;
                }
                if (v.getBooleanValue("configured")) {
                    configured++;
                    if (v.getBooleanValue("enabled")) {
                        enabled++;
                    }
                }
            }
        }
        JSONObject unifiedView = unifiedView(unified);
        JSONObject out = new JSONObject();
        out.put("configuredCount", Integer.valueOf(configured));
        out.put("enabledCount", Integer.valueOf(enabled));
        out.put("total", Integer.valueOf(CHANNELS.size()));
        out.put("unifiedConfigured", unifiedView.get("configured"));
        out.put("unifiedEnabled", unifiedView.get("enabled"));
        out.put("unifiedMode", unifiedView.getString("mode"));
        return out;
    }

    /**
     * 播报行：「通知渠道 独立配置 1/3 已配置（入仓告警 未配置 · 表数据追踪 未配置 · 质量告警 已配置停用）· 统一渠道 未启用（模式 独立）」
     */
    public static String formatSummaryLine(List<JSONObject> views, JSONObject unified) {
        JSONObject sum = summarize(views, unified);
        StringBuilder detail = new StringBuilder();
        if (views != null) {
            for (JSONObject v : views) {
                if (v == null) {
                    continue;
                }
                if (detail.length() > 0) {
                    detail.append(" · ");
                }
                detail.append(v.getString("channelText")).append(' ');
                if (!v.getBooleanValue("configured")) {
                    detail.append("未配置");
                } else if (v.getBooleanValue("enabled")) {
                    detail.append("已配置启用");
                } else {
                    detail.append("已配置停用");
                }
            }
        }
        boolean unifiedOn = sum.getBooleanValue("unifiedEnabled") && MODE_UNIFIED.equals(sum.getString("unifiedMode"));
        String modeText = MODE_UNIFIED.equals(sum.getString("unifiedMode")) ? "统一" : "独立";
        return "通知渠道 独立配置 " + sum.getIntValue("configuredCount") + "/" + sum.getIntValue("total") + " 已配置（"
                + detail + "）· 统一渠道 " + (unifiedOn ? "已启用" : "未启用") + "（模式 " + modeText + "）";
    }

    /**
     * 连通测试渠道选择：显式参数优先（归一后返回）；否则优先 UNIFIED 生效渠道 → 已配置启用渠道 → 已配置渠道 → INGEST。
     */
    public static String pickTestChannel(String raw, List<JSONObject> effectiveViews) {
        if (raw != null && !raw.trim().isEmpty()) {
            List<String> one = normalizeChannels(raw);
            return one.get(0);
        }
        if (effectiveViews != null) {
            for (JSONObject v : effectiveViews) {
                if (v != null && SOURCE_UNIFIED.equals(v.getString("source"))) {
                    return v.getString("channel");
                }
            }
            for (JSONObject v : effectiveViews) {
                if (v != null && SOURCE_CHANNEL.equals(v.getString("source")) && v.getBooleanValue("enabled")) {
                    return v.getString("channel");
                }
            }
            for (JSONObject v : effectiveViews) {
                if (v != null && SOURCE_CHANNEL.equals(v.getString("source"))) {
                    return v.getString("channel");
                }
            }
        }
        return CHANNEL_INGEST;
    }

    /**
     * 连通测试载荷：source=DBDataSync-notify-channel · channel / channelText / test=true / message / generatedAt。
     */
    public static JSONObject buildTestPayload(String channel, long now) {
        JSONObject out = new JSONObject();
        out.put("source", "DBDataSync-notify-channel");
        out.put("test", Boolean.TRUE);
        out.put("channel", channel);
        out.put("channelText", channelText(channel));
        out.put("message", "DBDataSync 通知渠道统一配置连通性测试（" + channelText(channel) + "）");
        out.put("generatedAt", Long.valueOf(now));
        out.put("summaryLine", "通知渠道连通测试 " + channelText(channel) + " 1 条");
        return out;
    }

    /**
     * 连通测试播报行：「渠道连通测试 表数据追踪（统一渠道）→ SENT HTTP 200 · 耗时 9ms」
     */
    public static String formatTestLine(String channel, JSONObject result) {
        String status = result == null ? "FAILED" : trim(result.getString("status"));
        String source = result == null ? SOURCE_NONE : trim(result.getString("source"));
        StringBuilder sb = new StringBuilder();
        sb.append("渠道连通测试 ").append(channelText(channel))
                .append("（").append(sourceText(source)).append("）→ ").append(status.isEmpty() ? "FAILED" : status);
        if (result != null) {
            if (result.get("httpCode") != null) {
                sb.append(" HTTP ").append(result.get("httpCode"));
            } else if (!trim(result.getString("error")).isEmpty()) {
                sb.append(" · ").append(trim(result.getString("error")));
            }
            Integer attempts = result.getInteger("attempts");
            if (attempts != null) {
                sb.append(" · 尝试 ").append(attempts).append(" 次");
            }
            sb.append(" · 耗时 ").append(result.getLongValue("durationMs")).append("ms");
        }
        return sb.toString();
    }

    /**
     * 投递生效配置解析（Wave230——三源投递路径按统一配置优先）：
     * 复用 resolveEffective：UNIFIED → 统一 url / timeoutMs / retry / secret（统一 secret 空回退渠道自身 secret）；
     * CHANNEL → 渠道独立配置；NONE 或停用 → deliverable=false 并给出中文原因。
     * types 为渠道独立配置的订阅类型清单（统一配置不改变渠道订阅类型——空表示全类型）。
     * 返回含 channel / channelText / source / sourceText / enabled / deliverable / url / timeoutMs / retry / secret / types / reason（含明文 secret——调用方输出前脱敏）。
     */
    public static JSONObject resolveDelivery(String channel, JSONObject unified, JSONObject channelRaw) {
        JSONObject effective = resolveEffective(channel, unified, channelRaw);
        JSONObject out = new JSONObject();
        String source = effective.getString("source");
        boolean enabled = effective.getBooleanValue("enabled");
        boolean deliverable = !SOURCE_NONE.equals(source) && enabled;
        out.put("channel", channel);
        out.put("channelText", channelText(channel));
        out.put("source", source);
        out.put("sourceText", sourceText(source));
        out.put("enabled", Boolean.valueOf(enabled));
        out.put("deliverable", Boolean.valueOf(deliverable));
        out.put("url", effective.getString("url"));
        out.put("timeoutMs", effective.get("timeoutMs"));
        out.put("retry", effective.get("retry"));
        out.put("secret", effective.getString("secret"));
        out.put("types", typesOf(channelRaw));
        if (deliverable) {
            out.put("reason", "");
        } else {
            out.put("reason", SOURCE_NONE.equals(source) ? "未配置 webhook" : "webhook 已停用");
        }
        return out;
    }

    /** 渠道独立配置的订阅类型清单（容错读取——无则空 list，投递时表示全类型） */
    public static List<String> typesOf(JSONObject raw) {
        List<String> out = new ArrayList<>();
        Object t = raw == null ? null : raw.get("types");
        if (t instanceof List) {
            for (Object o : (List<?>) t) {
                if (o != null) {
                    out.add(String.valueOf(o));
                }
            }
        }
        return out;
    }

    /**
     * 投递播报行：「入仓告警 webhook 投递（统一渠道）→ SENT HTTP 200 · 投递 2 条」/「… → SKIPPED · 投递 0 条」。
     */
    public static String formatDeliveryLine(String channel, JSONObject delivery, JSONObject result, int count) {
        String status = result == null ? "SKIPPED" : trim(result.getString("status"));
        String source = delivery == null ? SOURCE_NONE : trim(delivery.getString("source"));
        StringBuilder sb = new StringBuilder();
        sb.append(channelText(channel)).append(" webhook 投递（").append(sourceText(source)).append("）→ ")
                .append(status.isEmpty() ? "SKIPPED" : status);
        if (result != null) {
            if (result.get("httpCode") != null) {
                sb.append(" HTTP ").append(result.get("httpCode"));
            } else if (!trim(result.getString("error")).isEmpty()) {
                sb.append(" · ").append(trim(result.getString("error")));
            }
        }
        sb.append(" · 投递 ").append(count).append(" 条");
        return sb.toString();
    }

    private static String trim(String raw) {
        return raw == null ? "" : raw.trim();
    }
}
