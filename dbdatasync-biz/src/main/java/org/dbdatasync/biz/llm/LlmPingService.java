/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.biz.llm;

import com.alibaba.fastjson2.JSONObject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import javax.annotation.Resource;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * Wave162：LLM 网关轻量可达性探测（HTTP 层 ping——不消耗 token 的诊断分层）。
 *
 * <p>与 {@code POST /llm-config/test}（真实 chat 调用，消耗 token）互补：
 * <ul>
 * <li>ping 可达 + chat 失败 → 凭据/模型名/权限问题（服务本身在线）；</li>
 * <li>ping 不可达 → 网络不通或 LLM 服务未启动（先修基础设施再查凭据）。</li>
 * </ul>
 * 任何 HTTP 状态码（含 4xx/5xx）均视为服务在线（网关对 GET 探测常返回 405/404——
 * 说明服务进程存活）；连接失败/超时才判不可达。</p>
 *
 * @author DBDataSync
 * @version 2.1.7
 * @date 2026-12-30
 */
@Component("llmPingService")
public class LlmPingService {

    private static final Logger logger = LoggerFactory.getLogger(LlmPingService.class);

    /** 探测超时（毫秒）——轻量诊断不放长等 */
    private static final int PING_TIMEOUT_MILLIS = 3000;

    @Resource
    private LlmConfigService llmConfigService;

    /**
     * 按当前生效配置探测 LLM 网关可达性（只读，不消耗 token）。
     *
     * @return {reachable, latencyMillis, httpStatus, advice}——不抛异常
     */
    public JSONObject ping() {
        JSONObject merged = llmConfigService.merged();
        String apiUrl = merged == null ? null : merged.getString("apiUrl");
        boolean enabled = merged != null && merged.getBooleanValue("enabled");
        boolean hasKey = merged != null && apiUrl != null
                ? (merged.getString("apiKey") != null && !merged.getString("apiKey").trim().isEmpty())
                : false;

        JSONObject out = new JSONObject();
        long start = System.currentTimeMillis();
        boolean reachable = false;
        String httpStatus = "";
        try {
            URL url = new URL(normalizePingUrl(apiUrl));
            HttpURLConnection conn = (HttpURLConnection) url.openConnection();
            conn.setConnectTimeout(PING_TIMEOUT_MILLIS);
            conn.setReadTimeout(PING_TIMEOUT_MILLIS);
            conn.setRequestMethod("GET");
            // 探测请求头不带 Authorization（凭据无关的纯网络层探测）
            conn.setInstanceFollowRedirects(false);
            int code = conn.getResponseCode();
            httpStatus = String.valueOf(code);
            // 任何 HTTP 状态码（含 4xx/5xx）都代表服务在线
            reachable = code > 0;
            conn.disconnect();
        } catch (Exception e) {
            reachable = false;
            httpStatus = e.getClass().getSimpleName() + (e.getMessage() == null ? "" : ":" + brief(e.getMessage()));
            logger.debug("LLM 网关探测失败: {} -> {}", apiUrl, httpStatus);
        }
        out.put("apiUrl", apiUrl == null ? "" : apiUrl);
        out.put("reachable", reachable);
        out.put("latencyMillis", System.currentTimeMillis() - start);
        out.put("httpStatus", httpStatus);
        out.put("enabled", enabled);
        out.put("hasApiKey", hasKey);
        out.put("advice", buildPingAdvice(reachable, enabled, hasKey, httpStatus));
        return out;
    }

    /**
     * 探测 URL 规范化（静态纯函数，可单测）：空白返回 null（上层抛 URL 构造错）；
     * 尾部斜杠去除（网关根路径探测）。
     */
    static String normalizePingUrl(String raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        return trimmed.endsWith("/") ? trimmed.substring(0, trimmed.length() - 1) : trimmed;
    }

    /**
     * 诊断建议（静态纯函数，可单测）——按可达性/启停/凭据三维度给出下一步：
     * 不可达 → 网络或服务；可达无凭据 → 配置密钥；可达有凭据 → 指向 chat test。
     */
    static String buildPingAdvice(boolean reachable, boolean enabled, boolean hasKey, String httpStatus) {
        if (!reachable) {
            return "LLM 服务不可达（网络不通或服务未启动）——先确认网关地址与端口，再排查凭据";
        }
        if (!hasKey) {
            return "服务在线（HTTP " + (httpStatus == null ? "" : httpStatus) + "）但未配置 API Key——chat 调用会鉴权失败，请先保存密钥";
        }
        if (!enabled) {
            return "服务在线且凭据已配置，但 LLM 当前为停用状态——启用后可发起 chat 连接测试";
        }
        return "服务在线且凭据已配置——如 chat 连接测试仍失败，请检查模型名称与调用权限";
    }

    /** 简短错误信息（单行截断） */
    private static String brief(String message) {
        if (message == null) {
            return "";
        }
        String oneLine = message.split("\n")[0];
        return oneLine.length() > 120 ? oneLine.substring(0, 120) : oneLine;
    }
}
