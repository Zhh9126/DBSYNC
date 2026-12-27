package org.dbdatasync.biz.archive;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.support.CronTrigger;
import org.springframework.scheduling.support.SimpleTriggerContext;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.text.SimpleDateFormat;
import java.util.Collections;
import java.util.Date;
import java.util.Map;

/**
 * 数据归档定时配置服务（Wave49-A，对标 NineData 定时归档）：
 * 配置落盘 {@code data/archive-schedule.json}：
 * <pre>
 *   enabled        是否启用定时归档（默认 false）
 *   cron           cron 表达式（5 段自动补秒为 6 段，启用时必填）
 *   days           归档天数（1-3650，默认 30）
 *   keepDays       清理保留天数（1-3650，默认 90，保存备用）
 *   lastRunAt      最近一次自动归档时间（yyyy-MM-dd HH:mm:ss）
 *   lastArchived   最近一次自动归档的条目总数
 *   lastSummary    最近一次自动归档各目标摘要（key=archived 以 " / " 连接）
 * </pre>
 * 写操作（{@link #save}）只读角色抛 {@link SecurityException}；文件损坏/缺省按默认值容错。
 * 实际周期执行由 {@link ArchiveScheduler} 60 秒对账注册到平台定时任务服务。
 */
@Component("archiveScheduleService")
public class ArchiveScheduleService {

    private static final int MIN_KEEP_DAYS = DataArchiveService.MIN_KEEP_DAYS;
    private static final int MAX_KEEP_DAYS = DataArchiveService.MAX_DAYS;
    private static final String TIME_PATTERN = "yyyy-MM-dd HH:mm:ss";

    private final Logger logger = LoggerFactory.getLogger(getClass());

    private final Path filePath;
    private final Object lock = new Object();

    @Autowired
    public ArchiveScheduleService(
            @Value("${dbdatasync.archive.schedulePath:data/archive-schedule.json}") String schedulePath) {
        String p = schedulePath == null || schedulePath.trim().isEmpty()
                ? "data/archive-schedule.json" : schedulePath.trim();
        this.filePath = Paths.get(p).toAbsolutePath().normalize();
    }

    /**
     * 读取定时归档配置（含默认值，文件不存在/损坏容错）。
     *
     * @return {enabled, cron, days, keepDays[, lastRunAt, lastArchived, lastSummary]}
     */
    public JSONObject load() {
        synchronized (lock) {
            return loadLocked();
        }
    }

    /**
     * 保存定时归档配置。
     *
     * @param params     enabled/cron/days/keepDays（缺省沿用当前值；首次默认 30/90）
     * @param canOperate 只读角色为 false，抛 SecurityException
     * @return 保存后的配置
     */
    public JSONObject save(Map<String, String> params, boolean canOperate) {
        if (!canOperate) {
            throw new SecurityException("当前账号为只读角色，无法修改定时归档配置");
        }
        Map<String, String> p = params == null ? Collections.<String, String>emptyMap() : params;
        synchronized (lock) {
            JSONObject current = loadLocked();
            boolean enabled = parseBoolean(p.get("enabled"), false);
            String rawCron = trimToNull(p.get("cron"));
            String cron = "";
            if (rawCron != null) {
                cron = normalizeCron(rawCron);
                validateCron(cron, rawCron);
            }
            if (enabled && cron.isEmpty()) {
                throw new IllegalArgumentException("启用定时归档需填写 cron 表达式");
            }
            int days = parseBoundedInt(p.get("days"), current.getIntValue("days"),
                    DataArchiveService.MIN_DAYS, DataArchiveService.MAX_DAYS, "归档天数");
            int keepDays = parseBoundedInt(p.get("keepDays"), current.getIntValue("keepDays"),
                    MIN_KEEP_DAYS, MAX_KEEP_DAYS, "保留天数");
            JSONObject cfg = new JSONObject();
            cfg.put("enabled", enabled);
            cfg.put("cron", cron);
            cfg.put("days", days);
            cfg.put("keepDays", keepDays);
            if (current.containsKey("lastRunAt")) {
                cfg.put("lastRunAt", current.get("lastRunAt"));
            }
            if (current.containsKey("lastArchived")) {
                cfg.put("lastArchived", current.get("lastArchived"));
            }
            if (current.containsKey("lastSummary")) {
                cfg.put("lastSummary", current.get("lastSummary"));
            }
            try {
                write(cfg);
            } catch (Exception e) {
                throw new IllegalStateException("定时归档配置保存失败：" + e.getMessage(), e);
            }
            return loadLocked();
        }
    }

    /**
     * 记录一次定时归档执行结果（lastRunAt / lastArchived / lastSummary 回写，异常不向调度线程外抛）。
     */
    public void recordRun(JSONObject result) {
        if (result == null) {
            return;
        }
        synchronized (lock) {
            try {
                JSONObject cfg = loadLocked();
                String at = trimToNull(result.getString("archivedAt"));
                cfg.put("lastRunAt", at == null ? new SimpleDateFormat(TIME_PATTERN).format(new Date()) : at);
                int archived = 0;
                StringBuilder summary = new StringBuilder();
                JSONArray targets = result.getJSONArray("targets");
                if (targets != null) {
                    for (int i = 0; i < targets.size(); i++) {
                        JSONObject t = targets.getJSONObject(i);
                        if (t == null) {
                            continue;
                        }
                        int n = t.getIntValue("archived");
                        archived += n;
                        if (summary.length() > 0) {
                            summary.append(" / ");
                        }
                        summary.append(t.getString("key")).append('=').append(n);
                    }
                }
                cfg.put("lastArchived", archived);
                cfg.put("lastSummary", summary.toString());
                write(cfg);
            } catch (Exception e) {
                logger.warn("定时归档执行结果记录失败：{}", e.getMessage());
            }
        }
    }

    /**
     * cron 规范化：5 段（分 时 日 月 周）自动补秒前缀 "0 "，6 段原样，空返回空串，其余抛 IllegalArgumentException。
     */
    public static String normalizeCron(String raw) {
        String v = trimToNull(raw);
        if (v == null) {
            return "";
        }
        String[] parts = v.split("\\s+");
        if (parts.length == 5) {
            return "0 " + v;
        }
        if (parts.length == 6) {
            return v;
        }
        throw new IllegalArgumentException("cron 表达式须为 5 段（分 时 日 月 周）或 6 段（含秒）");
    }

    private JSONObject loadLocked() {
        JSONObject cfg = defaults();
        try {
            if (!Files.exists(filePath)) {
                return cfg;
            }
            String text = new String(Files.readAllBytes(filePath), StandardCharsets.UTF_8).trim();
            if (text.isEmpty()) {
                return cfg;
            }
            JSONObject raw = JSON.parseObject(text);
            if (raw == null) {
                return cfg;
            }
            cfg.put("enabled", raw.getBooleanValue("enabled"));
            String cron = trimToNull(raw.getString("cron"));
            cfg.put("cron", cron == null ? "" : cron);
            int days = raw.getIntValue("days");
            if (days >= DataArchiveService.MIN_DAYS && days <= DataArchiveService.MAX_DAYS) {
                cfg.put("days", days);
            }
            int keep = raw.getIntValue("keepDays");
            if (keep >= MIN_KEEP_DAYS && keep <= MAX_KEEP_DAYS) {
                cfg.put("keepDays", keep);
            }
            String lastRunAt = trimToNull(raw.getString("lastRunAt"));
            if (lastRunAt != null) {
                cfg.put("lastRunAt", lastRunAt);
            }
            if (raw.containsKey("lastArchived")) {
                cfg.put("lastArchived", raw.getIntValue("lastArchived"));
            }
            String lastSummary = trimToNull(raw.getString("lastSummary"));
            if (lastSummary != null) {
                cfg.put("lastSummary", lastSummary);
            }
        } catch (Exception e) {
            logger.warn("定时归档配置解析失败，使用默认值：{}", e.getMessage());
        }
        return cfg;
    }

    private static JSONObject defaults() {
        JSONObject cfg = new JSONObject();
        cfg.put("enabled", false);
        cfg.put("cron", "");
        cfg.put("days", DataArchiveService.DEFAULT_DAYS);
        cfg.put("keepDays", DataArchiveService.DEFAULT_KEEP_DAYS);
        return cfg;
    }

    private static void validateCron(String normalized, String raw) {
        try {
            new CronTrigger(normalized).nextExecutionTime(new SimpleTriggerContext());
        } catch (Exception e) {
            throw new IllegalArgumentException("cron 表达式非法：" + raw);
        }
    }

    private static boolean parseBoolean(String raw, boolean fallback) {
        String v = trimToNull(raw);
        if (v == null) {
            return fallback;
        }
        if ("true".equalsIgnoreCase(v) || "1".equals(v) || "yes".equalsIgnoreCase(v) || "on".equalsIgnoreCase(v)) {
            return true;
        }
        if ("false".equalsIgnoreCase(v) || "0".equals(v) || "no".equalsIgnoreCase(v) || "off".equalsIgnoreCase(v)) {
            return false;
        }
        throw new IllegalArgumentException("enabled 参数非法：" + raw);
    }

    private static int parseBoundedInt(String raw, int fallback, int min, int max, String label) {
        if (raw == null || raw.trim().isEmpty()) {
            return fallback;
        }
        int value;
        try {
            value = Integer.parseInt(raw.trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(label + "须在 " + min + "-" + max + " 之间");
        }
        if (value < min || value > max) {
            throw new IllegalArgumentException(label + "须在 " + min + "-" + max + " 之间");
        }
        return value;
    }

    private void write(JSONObject cfg) throws Exception {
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
    }

    private static String trimToNull(String s) {
        if (s == null) {
            return null;
        }
        String v = s.trim();
        return v.isEmpty() ? null : v;
    }
}
