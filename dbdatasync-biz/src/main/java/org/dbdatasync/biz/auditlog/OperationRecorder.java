package org.dbdatasync.biz.auditlog;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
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
import java.util.UUID;
import java.util.Locale;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/**
 * 操作记录器（Wave39-A）：登录、配置与连接器变更的统一埋点写入。
 *
 * <p>条目写入 data/operation-logs.json（保留最近 500 条，原子写）；
 * 查询侧由 {@link AuditQueryService} 以 source=LOGIN 等值合并。</p>
 */
@Component("operationRecorder")
public class OperationRecorder {

    private static final int MAX_ENTRIES = 500;
    private static final Set<String> SOURCES = new HashSet<>(Arrays.asList("LOGIN", "CONFIG", "CONNECTOR", "ROLLBACK"));

    private final Path filePath;
    private final Object lock = new Object();

    public OperationRecorder(
            @Value("${dbdatasync.audit.operationLogPath:data/operation-logs.json}") String operationLogPath) {
        String p = operationLogPath == null || operationLogPath.trim().isEmpty()
                ? "data/operation-logs.json" : operationLogPath.trim();
        this.filePath = Paths.get(p).toAbsolutePath().normalize();
    }

    /**
     * 记录一条操作（source 限 LOGIN/CONFIG/CONNECTOR/ROLLBACK；异常不向调用方传播由调用方决定是否捕获）。
     */
    public void record(String source, String operator, String action, String target, String detail, String status) {
        String src = trim(source);
        if (src == null || !SOURCES.contains(src)) {
            throw new IllegalArgumentException("不支持的审计来源：" + source);
        }
        JSONObject entry = new JSONObject();
        entry.put("id", "OP-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12).toUpperCase(Locale.ROOT));
        entry.put("source", src);
        entry.put("operator", trim(operator) == null ? "unknown" : operator.trim());
        entry.put("action", trim(action) == null ? "操作" : action.trim());
        entry.put("targetName", trim(target) == null ? "" : target.trim());
        entry.put("detail", trim(detail) == null ? "" : detail.trim());
        entry.put("status", trim(status) == null ? "SUCCESS" : status.trim());
        entry.put("time", new SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(new Date()));
        synchronized (lock) {
            try {
                JSONArray arr = load();
                arr.add(entry);
                while (arr.size() > MAX_ENTRIES) {
                    arr.remove(0);
                }
                write(arr);
            } catch (Exception ignore) {
                // 埋点失败不阻断业务
            }
        }
    }

    private JSONArray load() throws Exception {
        if (!Files.exists(filePath)) {
            return new JSONArray();
        }
        String text = new String(Files.readAllBytes(filePath), StandardCharsets.UTF_8).trim();
        if (text.isEmpty()) {
            return new JSONArray();
        }
        JSONArray arr = JSON.parseArray(text);
        return arr == null ? new JSONArray() : arr;
    }

    private void write(JSONArray arr) throws Exception {
        Path parent = filePath.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        Path tmp = filePath.resolveSibling(filePath.getFileName().toString() + ".tmp");
        Files.write(tmp, JSON.toJSONString(arr).getBytes(StandardCharsets.UTF_8));
        try {
            Files.move(tmp, filePath, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(tmp, filePath, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static String trim(String v) {
        if (v == null) {
            return null;
        }
        String t = v.trim();
        return t.isEmpty() ? null : t;
    }
}
