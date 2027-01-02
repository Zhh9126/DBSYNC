package org.dbdatasync.biz.warehouse;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;
import org.apache.commons.io.FileUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.io.File;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Wave229：数仓通知渠道统一配置服务（webhook 渠道收敛——三源独立配置归一总览 + 统一渠道配置 + 连通测试）。
 *
 * <p>读取三源 webhook 独立配置落盘：入仓告警 warehouse-webhook.json · 表数据追踪 warehouse-tracker-webhook.json ·
 * 质量告警 warehouse-quality-notify.json 的 webhook 字段；统一渠道配置落盘 warehouse-notify-channel.json
 * （mode=INDEPENDENT/UNIFIED · channels · url · timeoutMs · retry · secret · enabled——原子写：先删目标再 move）。</p>
 *
 * <p>overview（只读）：三渠道视图 + 生效配置（UNIFIED / CHANNEL / NONE）+ 统一配置脱敏视图 + 汇总播报行；
 * unifiedSave / unifiedRemove（写）；test（写——真实 HTTP 投递测试载荷，复用 WebhookRegistry 纯函数）。</p>
 *
 * @author DBDataSync
 * @version 2.2.3
 * @date 2027-01-02
 */
@Service("notifyChannelService")
public class NotifyChannelService {

    private final Logger logger = LoggerFactory.getLogger(getClass());

    /** 数仓落盘目录 */
    private static final File DATA_DIR = new File("/datasync/run-wave32/data");

    /** 统一渠道配置落盘文件 */
    private static final File UNIFIED_STORE = new File(DATA_DIR, "warehouse-notify-channel.json");

    /** 入仓告警 webhook 配置（IngestOpsService 落盘） */
    private static final File INGEST_STORE = new File(DATA_DIR, "warehouse-webhook.json");

    /** 表数据追踪 webhook 配置（TrackerService 落盘） */
    private static final File TRACKER_STORE = new File(DATA_DIR, "warehouse-tracker-webhook.json");

    /** 质量告警通知文件（QualityReportService 落盘——webhook 为子键） */
    private static final File QUALITY_STORE = new File(DATA_DIR, "warehouse-quality-notify.json");

    /**
     * 渠道配置总览（只读）：三渠道视图 + 生效配置 + 统一配置视图 + 汇总播报行。
     */
    public JSONObject overview() {
        JSONObject unified = loadUnified();
        List<JSONObject> views = new ArrayList<>();
        List<JSONObject> effective = new ArrayList<>();
        for (String channel : NotifyChannelRegistry.CHANNELS) {
            JSONObject raw = loadChannelRaw(channel);
            views.add(NotifyChannelRegistry.channelView(channel, raw));
            effective.add(NotifyChannelRegistry.effectiveView(channel, unified, raw));
        }
        JSONObject summary = NotifyChannelRegistry.summarize(views, unified);
        JSONObject out = new JSONObject();
        out.put("channels", views);
        out.put("effective", effective);
        out.put("unified", NotifyChannelRegistry.unifiedView(unified));
        out.put("summary", summary);
        out.put("summaryLine", NotifyChannelRegistry.formatSummaryLine(views, unified));
        out.put("generatedAt", Long.valueOf(System.currentTimeMillis()));
        return out;
    }

    /**
     * 统一渠道配置保存（写）：归一校验 → 原子落盘 warehouse-notify-channel.json → 返回总览。
     */
    public synchronized JSONObject unifiedSave(Map<String, String> params) {
        JSONObject config = NotifyChannelRegistry.buildUnifiedConfig(params);
        persistUnified(config);
        return overview();
    }

    /**
     * 统一渠道配置删除（写）：移除落盘文件 → 返回总览。
     */
    public synchronized JSONObject unifiedRemove() {
        FileUtils.deleteQuietly(UNIFIED_STORE);
        return overview();
    }

    /**
     * 连通测试（写）：按生效配置（UNIFIED / CHANNEL）真实投递测试载荷 → 返回投递结果与播报行。
     */
    public JSONObject test(Map<String, String> params) {
        Map<String, String> p = params == null ? new LinkedHashMap<String, String>() : params;
        JSONObject unified = loadUnified();
        List<JSONObject> effective = new ArrayList<>();
        for (String channel : NotifyChannelRegistry.CHANNELS) {
            effective.add(NotifyChannelRegistry.effectiveView(channel, unified, loadChannelRaw(channel)));
        }
        String channel = NotifyChannelRegistry.pickTestChannel(p.get("channel"), effective);
        JSONObject raw = loadChannelRaw(channel);
        JSONObject resolved = NotifyChannelRegistry.resolveEffective(channel, unified, raw);
        String source = resolved.getString("source");
        if (NotifyChannelRegistry.SOURCE_NONE.equals(source)) {
            throw new IllegalArgumentException("渠道「" + NotifyChannelRegistry.channelText(channel)
                    + "」未配置 webhook（先保存该渠道 webhook 或启用统一渠道）");
        }
        if (!resolved.getBooleanValue("enabled")) {
            throw new IllegalArgumentException("渠道「" + NotifyChannelRegistry.channelText(channel)
                    + "」webhook 已停用——先启用再测试");
        }
        long now = System.currentTimeMillis();
        JSONObject payload = NotifyChannelRegistry.buildTestPayload(channel, now);
        JSONObject result = postJson(resolved, payload, now);
        result.put("channel", channel);
        result.put("channelText", NotifyChannelRegistry.channelText(channel));
        result.put("source", source);
        result.put("url", resolved.getString("url"));
        result.put("summaryLine", NotifyChannelRegistry.formatTestLine(channel, result));
        result.put("testedAt", Long.valueOf(now));
        return result;
    }

    /**
     * 真实 HTTP POST（复用 Wave216 模式）：HttpURLConnection + JSON 载荷 + secret 头 + 超时 + 重试；
     * 返回 status（SENT/FAILED）/ httpCode / error / attempts / durationMs。
     */
    private JSONObject postJson(JSONObject config, JSONObject payload, long now) {
        String url = trim(config.getString("url"));
        int timeoutMs = config.getIntValue("timeoutMs") > 0 ? config.getIntValue("timeoutMs") : WebhookRegistry.DEFAULT_TIMEOUT_MS;
        int retry = Math.max(0, config.getIntValue("retry"));
        String secret = trim(config.getString("secret"));
        String body = payload.toJSONString();
        String lastError = "";
        Integer lastCode = null;
        for (int attempt = 0; attempt <= retry; attempt++) {
            HttpURLConnection conn = null;
            long begin = System.currentTimeMillis();
            try {
                conn = (HttpURLConnection) new URL(url).openConnection();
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
                try (OutputStream os = conn.getOutputStream()) {
                    os.write(bytes);
                    os.flush();
                }
                int code = conn.getResponseCode();
                lastCode = Integer.valueOf(code);
                if ("SENT".equals(WebhookRegistry.classifyResponse(code))) {
                    JSONObject out = new JSONObject();
                    out.put("status", "SENT");
                    out.put("httpCode", Integer.valueOf(code));
                    out.put("attempts", Integer.valueOf(attempt + 1));
                    out.put("durationMs", Long.valueOf(System.currentTimeMillis() - begin));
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
        out.put("attempts", Integer.valueOf(retry + 1));
        out.put("durationMs", Long.valueOf(System.currentTimeMillis() - now));
        return out;
    }

    /** 读渠道独立配置原文（单源失败回退 null） */
    private JSONObject loadChannelRaw(String channel) {
        if (NotifyChannelRegistry.CHANNEL_INGEST.equals(channel)) {
            return loadRoot(INGEST_STORE.getAbsolutePath());
        }
        if (NotifyChannelRegistry.CHANNEL_TRACKER.equals(channel)) {
            return loadRoot(TRACKER_STORE.getAbsolutePath());
        }
        if (NotifyChannelRegistry.CHANNEL_QUALITY.equals(channel)) {
            JSONObject root = loadRoot(QUALITY_STORE.getAbsolutePath());
            return root == null ? null : root.getJSONObject("webhook");
        }
        return null;
    }

    /** 读统一渠道配置（不存在返回 null） */
    private JSONObject loadUnified() {
        return loadRoot(UNIFIED_STORE.getAbsolutePath());
    }

    /** 读落盘 JSON 根对象（不存在 / 空文件 / 解析失败返回 null） */
    private JSONObject loadRoot(String path) {
        try {
            File store = new File(path);
            if (!store.exists() || store.length() == 0) {
                return null;
            }
            return JSON.parseObject(FileUtils.readFileToString(store, StandardCharsets.UTF_8));
        } catch (Exception e) {
            logger.warn("通知渠道配置读取失败（{} 回退未配置）: {}", path, e.getMessage());
            return null;
        }
    }

    /** 统一渠道配置落盘（原子写——先删目标再 move） */
    private void persistUnified(JSONObject config) {
        try {
            UNIFIED_STORE.getParentFile().mkdirs();
            File tmp = new File(UNIFIED_STORE.getAbsolutePath() + ".tmp");
            FileUtils.writeStringToFile(tmp, config.toJSONString(), StandardCharsets.UTF_8);
            if (UNIFIED_STORE.exists()) {
                FileUtils.deleteQuietly(UNIFIED_STORE);
            }
            FileUtils.moveFile(tmp, UNIFIED_STORE);
        } catch (Exception e) {
            throw new IllegalStateException("通知渠道统一配置保存失败: " + e.getMessage());
        }
    }

    private static String trim(String raw) {
        return raw == null ? "" : raw.trim();
    }
}
