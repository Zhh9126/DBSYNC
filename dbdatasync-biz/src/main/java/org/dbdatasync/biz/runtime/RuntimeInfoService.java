/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.biz.runtime;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.EnumerablePropertySource;
import org.springframework.core.env.Environment;
import org.springframework.core.env.PropertySource;
import org.springframework.stereotype.Component;

import java.lang.management.ManagementFactory;
import java.lang.management.RuntimeMXBean;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TreeSet;

/**
 * Wave74：运行参数在线查看（只读）。
 *
 * <p>供系统配置页（/system）“运行参数（只读）”卡片展示：JVM 指标（版本 / 操作系统 / 处理器数 /
 * 内存 / 运行时长 / 启动时间 / 工作目录）+ 白名单前缀的 Spring 配置项（按 key 字典序，最多 {@link #MAX_ITEMS} 项）。
 * 敏感键（password / passwd / secret / token / credential / private）一律脱敏为 {@link #MASK}，绝不返回明文。</p>
 *
 * <p>只收集以下前缀的配置，避免把 Spring / 操作系统环境变量全量暴露：
 * {@code server.}、{@code spring.servlet.}、{@code spring.profiles.}、{@code logging.level.}、
 * {@code dbdatasync.web.}、{@code dbdatasync.audit.}、{@code dbdatasync.llm.}、{@code dbdatasync.sso.}。</p>
 */
@Component("runtimeInfoService")
public class RuntimeInfoService {

    /** 配置项 key 白名单前缀 */
    private static final String[] PREFIXES = {
            "server.",
            "spring.servlet.",
            "spring.profiles.",
            "logging.level.",
            "dbdatasync.web.",
            "dbdatasync.audit.",
            "dbdatasync.llm.",
            "dbdatasync.sso."
    };

    /** 敏感键片段（key 小写包含任一即脱敏） */
    private static final String[] SENSITIVE_PARTS = {
            "password", "passwd", "secret", "token", "credential", "private", "apikey", "api-key"
    };

    public static final String MASK = "******";
    public static final int MAX_ITEMS = 120;

    private static final long MB = 1024L * 1024L;
    private static final String TIME_PATTERN = "yyyy-MM-dd HH:mm:ss";

    private final Environment environment;

    @Autowired
    public RuntimeInfoService(Environment environment) {
        this.environment = environment;
    }

    /**
     * 组装只读运行参数视图。
     *
     * @return {collectTime, activeProfiles, runtime{...}, items[{key, value, sensitive}], totalItems, truncated}
     */
    public JSONObject view() {
        JSONObject out = new JSONObject();
        out.put("collectTime", new SimpleDateFormat(TIME_PATTERN).format(new Date()));
        String[] profiles = environment == null ? new String[0] : environment.getActiveProfiles();
        out.put("activeProfiles", profiles == null || profiles.length == 0 ? "default" : String.join(",", profiles));

        JSONObject runtime = new JSONObject();
        Runtime rt = Runtime.getRuntime();
        runtime.put("javaVersion", safeSys("java.version"));
        runtime.put("javaVendor", safeSys("java.vendor"));
        runtime.put("osName", safeSys("os.name"));
        runtime.put("osArch", safeSys("os.arch"));
        runtime.put("processors", rt.availableProcessors());
        runtime.put("maxMemoryMb", rt.maxMemory() / MB);
        runtime.put("totalMemoryMb", rt.totalMemory() / MB);
        runtime.put("freeMemoryMb", rt.freeMemory() / MB);
        runtime.put("usedMemoryMb", (rt.totalMemory() - rt.freeMemory()) / MB);
        runtime.put("userDir", safeSys("user.dir"));
        try {
            RuntimeMXBean bean = ManagementFactory.getRuntimeMXBean();
            runtime.put("startedAt", new SimpleDateFormat(TIME_PATTERN).format(new Date(bean.getStartTime())));
            runtime.put("uptimeSeconds", bean.getUptime() / 1000L);
        } catch (Exception e) {
            runtime.put("startedAt", "");
            runtime.put("uptimeSeconds", 0L);
        }
        out.put("runtime", runtime);

        TreeSet<String> keys = collectKeys();
        JSONArray items = new JSONArray();
        int total = keys.size();
        int count = 0;
        for (String key : keys) {
            if (count >= MAX_ITEMS) {
                break;
            }
            boolean sensitive = isSensitive(key);
            String value = readProperty(key);
            JSONObject item = new JSONObject();
            item.put("key", key);
            item.put("value", sensitive && value != null && !value.isEmpty() ? MASK : (value == null ? "" : value));
            item.put("sensitive", sensitive);
            items.add(item);
            count++;
        }
        out.put("items", items);
        out.put("totalItems", total);
        out.put("truncated", total > MAX_ITEMS);
        return out;
    }

    private TreeSet<String> collectKeys() {
        TreeSet<String> keys = new TreeSet<String>();
        if (environment instanceof ConfigurableEnvironment) {
            for (PropertySource<?> source : ((ConfigurableEnvironment) environment).getPropertySources()) {
                if (!(source instanceof EnumerablePropertySource)) {
                    continue;
                }
                for (String name : ((EnumerablePropertySource<?>) source).getPropertyNames()) {
                    if (name != null && hit(name)) {
                        keys.add(name);
                    }
                }
            }
        } else if (environment != null) {
            // 非 ConfigurableEnvironment 兜底：仅尝试读取已知关键键
            for (String key : new String[]{"server.ip", "server.port", "server.servlet.context-path",
                    "server.servlet.session.timeout", "logging.level.root", "spring.profiles.active"}) {
                if (readProperty(key) != null) {
                    keys.add(key);
                }
            }
        }
        return keys;
    }

    private static boolean hit(String key) {
        for (String prefix : PREFIXES) {
            if (key.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    /** 敏感键判定（纯函数，可单测）：password / passwd / secret / token / credential / private */
    public static boolean isSensitive(String key) {
        if (key == null) {
            return false;
        }
        String lower = key.toLowerCase(Locale.ROOT);
        for (String part : SENSITIVE_PARTS) {
            if (lower.contains(part)) {
                return true;
            }
        }
        return false;
    }

    private String readProperty(String key) {
        try {
            return environment == null ? null : environment.getProperty(key);
        } catch (Exception e) {
            return null;
        }
    }

    private static String safeSys(String key) {
        try {
            String v = System.getProperty(key);
            return v == null ? "" : v;
        } catch (Exception e) {
            return "";
        }
    }
}
