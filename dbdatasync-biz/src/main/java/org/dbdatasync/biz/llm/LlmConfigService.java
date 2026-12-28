package org.dbdatasync.biz.llm;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * LLM 动态配置（Wave47-B）：管理员免改配置文件即可启停/调整 LLM 网关参数。
 *
 * <p>配置落盘 {@code data/llm-config.json}（原子写）；{@link LlmGatewayService} 通过
 * {@link #merged()} 取动态值（动态优先、@Value 静态兜底），页面保存后即时生效。
 * 对外（get/save 返回值）apiKey 一律脱敏（前 4 后 4 中间 ****，空原样），
 * 明文仅存在于 {@link #merged()} 融合视图且仅供服务内部调用，禁止直接下发前端。
 * 文件损坏或缺失按默认空配置容错（等价于无动态配置，全部回退静态值）。</p>
 */
@Component("llmConfigService")
public class LlmConfigService {

    private static final int MIN_TIMEOUT_MILLIS = 3000;
    private static final int MAX_TIMEOUT_MILLIS = 60000;
    private static final int DEFAULT_TIMEOUT_MILLIS = 15000;
    private static final int MAX_API_URL = 500;
    private static final int MAX_API_KEY = 200;
    private static final int MAX_MODEL = 100;
    private static final String DEFAULT_PATH = "data/llm-config.json";
    private static final SimpleDateFormat TIME = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss");

    private final Path filePath;
    private final Object lock = new Object();

    public LlmConfigService(
            @Value("${dbdatasync.llm.configPath:data/llm-config.json}") String configPath) {
        String p = configPath == null || configPath.trim().isEmpty() ? DEFAULT_PATH : configPath.trim();
        this.filePath = Paths.get(p).toAbsolutePath().normalize();
    }

    /** 当前配置（apiKey 脱敏：前 4 后 4 中间 ****，空原样）；文件不存在或损坏返回默认空配置。 */
    public JSONObject get() {
        synchronized (lock) {
            JSONObject cfg = loadOrNull();
            return cfg == null ? defaults() : mask(cfg);
        }
    }

    /**
     * 保存配置：只读角色（canOperate=false）抛 {@link SecurityException}；
     * apiKey 空串即清空；超时范围 3000-60000（缺省 15000）；原子写；返回脱敏后的最新配置。
     */
    public JSONObject save(Map<String, String> params, boolean canOperate) {
        if (!canOperate) {
            throw new SecurityException("当前账号为只读角色，无法保存 LLM 配置");
        }
        Map<String, String> safe = params == null ? new HashMap<String, String>() : params;
        boolean enabled = parseBoolean(safe.get("enabled"));
        String apiUrl = bounded(safe.get("apiUrl"), MAX_API_URL, "API 地址");
        String apiKey = bounded(safe.get("apiKey"), MAX_API_KEY, "密钥");
        String model = bounded(safe.get("model"), MAX_MODEL, "模型名称");
        // Wave66：场景模型路由（留空回退主模型）
        String chatModel = bounded(safe.get("chatModel"), MAX_MODEL, "智能诊断模型");
        String text2SqlModel = bounded(safe.get("text2SqlModel"), MAX_MODEL, "语句生成模型");
        int timeoutMillis = parseTimeout(safe.get("timeoutMillis"));
        JSONObject cfg = new JSONObject();
        cfg.put("enabled", enabled);
        cfg.put("apiUrl", apiUrl);
        cfg.put("apiKey", apiKey);
        cfg.put("model", model);
        cfg.put("chatModel", chatModel);
        cfg.put("text2SqlModel", text2SqlModel);
        cfg.put("timeoutMillis", timeoutMillis);
        cfg.put("updatedAt", TIME.format(new Date()));
        synchronized (lock) {
            write(cfg);
        }
        return mask(cfg);
    }

    /**
     * 融合视图：仅包含动态文件中“有值”的项（enabled 只要文件存在即生效），供
     * {@link LlmGatewayService} 动态优先、@Value 静态兜底；文件缺失/损坏返回空对象
     * （等价全部走静态）。注意 apiKey 为明文，仅限服务内部使用。
     */
    public JSONObject merged() {
        synchronized (lock) {
            JSONObject cfg = loadOrNull();
            JSONObject out = new JSONObject();
            if (cfg == null) {
                return out;
            }
            out.put("enabled", cfg.getBooleanValue("enabled"));
            putIfNotBlank(out, "apiUrl", cfg.getString("apiUrl"));
            putIfNotBlank(out, "apiKey", cfg.getString("apiKey"));
            putIfNotBlank(out, "model", cfg.getString("model"));
            putIfNotBlank(out, "chatModel", cfg.getString("chatModel"));
            putIfNotBlank(out, "text2SqlModel", cfg.getString("text2SqlModel"));
            int timeout = cfg.getIntValue("timeoutMillis");
            if (timeout > 0) {
                out.put("timeoutMillis", timeout);
            }
            return out;
        }
    }

    /* ---------------- 内部 ---------------- */

    /** 读文件：不存在、空文件、损坏 JSON 均返回 null（按默认/无动态配置处理）。 */
    private JSONObject loadOrNull() {
        try {
            if (!Files.exists(filePath)) {
                return null;
            }
            String text = new String(Files.readAllBytes(filePath), StandardCharsets.UTF_8).trim();
            if (text.isEmpty()) {
                return null;
            }
            JSONObject cfg = JSON.parseObject(text);
            return cfg == null ? null : cfg;
        } catch (Exception corruptOrIo) {
            // 损坏文件容错：重置默认（等价无动态配置，静态兜底）
            return null;
        }
    }

    private void write(JSONObject cfg) {
        try {
            Path parent = filePath.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Path tmp = filePath.resolveSibling(filePath.getFileName().toString() + ".tmp");
            Files.write(tmp, JSON.toJSONString(cfg).getBytes(StandardCharsets.UTF_8));
            try {
                Files.move(tmp, filePath, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, filePath, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (Exception io) {
            throw new IllegalStateException("LLM 配置写入失败：" + io.getMessage());
        }
    }

    private static JSONObject defaults() {
        JSONObject cfg = new JSONObject();
        cfg.put("enabled", false);
        cfg.put("apiUrl", "");
        cfg.put("apiKey", "");
        cfg.put("model", "");
        cfg.put("chatModel", "");
        cfg.put("text2SqlModel", "");
        cfg.put("timeoutMillis", DEFAULT_TIMEOUT_MILLIS);
        cfg.put("updatedAt", "");
        return cfg;
    }

    private static JSONObject mask(JSONObject cfg) {
        JSONObject out = new JSONObject();
        out.put("enabled", cfg.getBooleanValue("enabled"));
        out.put("apiUrl", str(cfg.getString("apiUrl")));
        out.put("apiKey", maskKey(cfg.getString("apiKey")));
        out.put("model", str(cfg.getString("model")));
        out.put("chatModel", str(cfg.getString("chatModel")));
        out.put("text2SqlModel", str(cfg.getString("text2SqlModel")));
        int timeout = cfg.getIntValue("timeoutMillis");
        out.put("timeoutMillis", timeout > 0 ? timeout : DEFAULT_TIMEOUT_MILLIS);
        out.put("updatedAt", str(cfg.getString("updatedAt")));
        return out;
    }

    /** 脱敏：前 4 后 4 中间 ****；空原样；过短（≤8）全遮。 */
    static String maskKey(String apiKey) {
        String key = str(apiKey);
        if (key.isEmpty()) {
            return key;
        }
        if (key.length() <= 8) {
            return "****";
        }
        return key.substring(0, 4) + "****" + key.substring(key.length() - 4);
    }

    private static boolean parseBoolean(String raw) {
        String v = str(raw).toLowerCase(Locale.ROOT);
        return "true".equals(v) || "1".equals(v) || "on".equals(v) || "yes".equals(v);
    }

    private static String bounded(String raw, int max, String label) {
        String v = str(raw);
        if (v.length() > max) {
            throw new IllegalArgumentException(label + "不能超过 " + max + " 字符");
        }
        return v;
    }

    private static int parseTimeout(String raw) {
        String v = str(raw);
        if (v.isEmpty()) {
            return DEFAULT_TIMEOUT_MILLIS;
        }
        int value;
        try {
            value = Integer.parseInt(v);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("超时（毫秒）必须是 " + MIN_TIMEOUT_MILLIS + "-" + MAX_TIMEOUT_MILLIS + " 的整数");
        }
        if (value < MIN_TIMEOUT_MILLIS || value > MAX_TIMEOUT_MILLIS) {
            throw new IllegalArgumentException("超时（毫秒）必须是 " + MIN_TIMEOUT_MILLIS + "-" + MAX_TIMEOUT_MILLIS + " 的整数");
        }
        return value;
    }

    private static void putIfNotBlank(JSONObject out, String key, String value) {
        String v = str(value);
        if (!v.isEmpty()) {
            out.put(key, v);
        }
    }

    private static String str(String value) {
        return value == null ? "" : value.trim();
    }
}
