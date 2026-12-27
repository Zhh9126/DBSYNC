package org.dbdatasync.biz.llm;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * LLM 网关（Wave46-A）：OpenAI 兼容 chat/completions 风格的调用封装。
 *
 * <p>dbdatasync.llm.* 未配置时 {@link #available()} 为 false，上层服务
 * （ChatDbaService / Text2SqlService）据此降级走本地规则版，平台无外部强依赖。
 * 连接/读写网络异常不在本层捕获（直接外抛由调用方降级）；HTTP 非 2xx 与
 * 响应解析失败抛 IllegalStateException（含状态码与响应前 200 字符）。</p>
 */
@Component("llmGatewayService")
public class LlmGatewayService {

    private static final int DEFAULT_TIMEOUT_MILLIS = 15000;
    private static final int MAX_SNIPPET = 200;

    private final boolean enabled;
    private final String apiUrl;
    private final String apiKey;
    private final String model;
    private final int timeoutMillis;

    @Autowired
    public LlmGatewayService(
            @Value("${dbdatasync.llm.enabled:false}") boolean enabled,
            @Value("${dbdatasync.llm.apiUrl:}") String apiUrl,
            @Value("${dbdatasync.llm.apiKey:}") String apiKey,
            @Value("${dbdatasync.llm.model:}") String model,
            @Value("${dbdatasync.llm.timeoutMillis:15000}") int timeoutMillis) {
        this.enabled = enabled;
        this.apiUrl = trim(apiUrl);
        this.apiKey = trim(apiKey);
        this.model = trim(model);
        this.timeoutMillis = timeoutMillis > 0 ? timeoutMillis : DEFAULT_TIMEOUT_MILLIS;
    }

    /** 测试便捷构造（enabled=true，超时缺省 15s）。 */
    public LlmGatewayService(String apiUrl, String apiKey, String model) {
        this(true, apiUrl, apiKey, model, DEFAULT_TIMEOUT_MILLIS);
    }

    /** 是否已启用且 apiUrl/apiKey/model 三项齐备。 */
    public boolean available() {
        return enabled && notBlank(apiUrl) && notBlank(apiKey) && notBlank(model);
    }

    /**
     * 单轮问答：system + user 双消息、temperature=0.2，返回 choices[0].message.content。
     * 未启用或未配置抛 IllegalStateException；网络异常直接外抛由调用方降级。
     */
    public String chat(String systemPrompt, String userPrompt) throws IOException {
        if (!available()) {
            throw new IllegalStateException("LLM 未启用或未配置");
        }
        HttpURLConnection conn = (HttpURLConnection) new URL(apiUrl).openConnection();
        try {
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(timeoutMillis);
            conn.setReadTimeout(timeoutMillis);
            conn.setDoOutput(true);
            conn.setRequestProperty("Authorization", "Bearer " + apiKey);
            conn.setRequestProperty("Content-Type", "application/json");
            byte[] payload = buildBody(systemPrompt, userPrompt).getBytes(StandardCharsets.UTF_8);
            conn.setFixedLengthStreamingMode(payload.length);
            try (OutputStream os = conn.getOutputStream()) {
                os.write(payload);
            }
            int status = conn.getResponseCode();
            String body = readStream(status >= 200 && status < 300 ? conn.getInputStream() : conn.getErrorStream());
            if (status < 200 || status >= 300) {
                throw new IllegalStateException("LLM 调用失败 HTTP " + status + "：" + snippet(body));
            }
            return extractContent(body);
        } finally {
            conn.disconnect();
        }
    }

    private String buildBody(String systemPrompt, String userPrompt) {
        JSONObject body = new JSONObject();
        body.put("model", model);
        JSONArray messages = new JSONArray();
        JSONObject system = new JSONObject();
        system.put("role", "system");
        system.put("content", systemPrompt == null ? "" : systemPrompt);
        messages.add(system);
        JSONObject user = new JSONObject();
        user.put("role", "user");
        user.put("content", userPrompt == null ? "" : userPrompt);
        messages.add(user);
        body.put("messages", messages);
        body.put("temperature", 0.2);
        return JSON.toJSONString(body);
    }

    private String extractContent(String body) {
        try {
            JSONObject json = JSON.parseObject(body);
            String content = json.getJSONArray("choices").getJSONObject(0)
                    .getJSONObject("message").getString("content");
            if (content != null && !content.isEmpty()) {
                return content;
            }
        } catch (Exception parseOrAccess) {
            // 统一转为下方同款异常
        }
        throw new IllegalStateException("LLM 响应解析失败：" + snippet(body));
    }

    private String readStream(InputStream in) throws IOException {
        if (in == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                sb.append(line);
            }
        }
        return sb.toString();
    }

    private static String snippet(String body) {
        String text = body == null ? "" : body;
        return text.length() > MAX_SNIPPET ? text.substring(0, MAX_SNIPPET) : text;
    }

    private static String trim(String value) {
        return value == null ? "" : value.trim();
    }

    private static boolean notBlank(String value) {
        return value != null && !value.isEmpty();
    }
}
