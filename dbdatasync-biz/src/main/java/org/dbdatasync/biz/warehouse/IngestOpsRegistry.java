/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.biz.warehouse;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Wave214：入仓链路运维纯函数层（数仓方向 F——入仓任务延迟监控 / 告警 / 异常恢复对接巡检）。
 *
 * <p>入仓链路运维监控项 = 一个入仓任务的运维声明（任务 ID / 任务名 / 任务类型 / 连接器 /
 * 入仓目标表 / 期望入仓周期 expectedIntervalMinutes / 最近成功入仓时间 lastSuccessAt / 启用开关）；
 * 评估时按延迟相对期望周期的倍数定级（≤ 周期 OK · ≤ 3 倍 WARN · 超过 3 倍 CRITICAL ·
 * 无入仓成功记录 UNKNOWN · 停用 DISABLED），并与上一轮巡检快照对照判定「新增告警 / 持续告警 /
 * 异常恢复」；巡检播报行对接 all_check.sh 0.85 段（仿 0.8 段质量播报风格）——
 * 全部静态纯函数（可单测）。</p>
 *
 * <p>Wave215 深化：自定义延迟阈值（warnMinutes / criticalMinutes）分级定级 + 监控项静默窗口
 * snoozeUntil + 告警连续性（consecutiveAlertRounds / alertSinceAt）+ 告警/恢复通知规划
 * （新增告警立即通知 · 持续告警按冷却轮数提醒 · 恢复通知 · 静默期内抑制——站内通知箱 outbox）。</p>
 *
 * @author DBDataSync
 * @version 2.2.1
 * @date 2027-01-02
 */
public final class IngestOpsRegistry {

    private IngestOpsRegistry() {
    }

    /** 延迟级别：正常（延迟 ≤ 期望入仓周期） */
    public static final String LEVEL_OK = "OK";

    /** 延迟级别：告警（期望周期 < 延迟 ≤ 3 倍周期） */
    public static final String LEVEL_WARN = "WARN";

    /** 延迟级别：严重（延迟 > 3 倍周期） */
    public static final String LEVEL_CRITICAL = "CRITICAL";

    /** 延迟级别：未知（无入仓成功记录——无 lastSuccessAt 且任务目录无更新时间） */
    public static final String LEVEL_UNKNOWN = "UNKNOWN";

    /** 延迟级别：停用（监控项 enabled=false——不参与告警） */
    public static final String LEVEL_DISABLED = "DISABLED";

    /** 延迟级别清单（顺序固定） */
    public static final List<String> LEVELS = Collections.unmodifiableList(
            Arrays.asList(LEVEL_OK, LEVEL_WARN, LEVEL_CRITICAL, LEVEL_UNKNOWN, LEVEL_DISABLED));

    /** 期望入仓周期默认值（分钟） */
    public static final int DEFAULT_INTERVAL_MINUTES = 30;

    /** 期望入仓周期下限（分钟） */
    public static final int MIN_INTERVAL_MINUTES = 1;

    /** 期望入仓周期上限（分钟） */
    public static final int MAX_INTERVAL_MINUTES = 1440;

    /** 严重级别倍数（延迟 > 期望周期 × 3 → CRITICAL） */
    public static final int CRITICAL_MULTIPLIER = 3;

    /** 最近成功入仓时间来源：监控项手工回填 */
    public static final String SOURCE_MANUAL = "manual";

    /** 最近成功入仓时间来源：任务目录（DataCatalogService.tasks updateTime 回退） */
    public static final String SOURCE_CATALOG = "task-catalog";

    /** 最近成功入仓时间来源：无 */
    public static final String SOURCE_NONE = "none";

    /** 任务类型清单（顺序固定） */
    public static final List<String> TASK_TYPES = Collections.unmodifiableList(
            Arrays.asList("SYNC", "COMPARE", "ETL"));

    /** 巡检历史环形保留轮数 */
    public static final int MAX_HISTORY = 50;

    /** 巡检历史默认条数 */
    public static final int DEFAULT_HISTORY_LIMIT = 20;

    /** Wave215：告警通知类型——新增告警 */
    public static final String NOTIFY_NEW_ALERT = "NEW_ALERT";

    /** Wave215：告警通知类型——持续告警提醒（冷却期外的重复提醒） */
    public static final String NOTIFY_ONGOING_ALERT = "ONGOING_ALERT";

    /** Wave215：告警通知类型——异常恢复 */
    public static final String NOTIFY_RECOVERY = "RECOVERY";
    /** 通知事件类型：追踪重大变更（Wave220——表数据追踪 MAJOR 变更联动） */
    public static final String NOTIFY_TRACKER_MAJOR = "TRACKER_MAJOR";

    /** Wave215：通知类型清单（顺序固定） */
    public static final List<String> NOTIFY_TYPES = Collections.unmodifiableList(
            Arrays.asList(NOTIFY_NEW_ALERT, NOTIFY_ONGOING_ALERT, NOTIFY_RECOVERY, NOTIFY_TRACKER_MAJOR));

    /** Wave215：持续告警冷却轮数（每 N 轮提醒一次——缺省 3） */
    public static final int DEFAULT_COOLDOWN_ROUNDS = 3;

    /** Wave215：通知历史环形保留条数 */
    public static final int MAX_NOTIFICATIONS = 200;

    /** Wave215：通知历史筛选默认条数 */
    public static final int DEFAULT_NOTIFY_LIMIT = 20;

    /** Wave215：通知历史筛选上限条数 */
    public static final int MAX_NOTIFY_FILTER = 100;

    /** Wave215：通知渠道——站内通知箱（本地落盘，不外发） */
    public static final String CHANNEL_OUTBOX = "outbox";

    /** Wave215：自定义延迟阈值上限（分钟——7 天） */
    public static final int MAX_THRESHOLD_MINUTES = 10080;

    /** 时间格式：yyyy-MM-dd HH:mm:ss */
    private static final Pattern DATETIME = Pattern.compile("^\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}$");

    /** 纯数字串（毫秒时间戳） */
    private static final Pattern DIGITS = Pattern.compile("^\\d+$");

    /**
     * 期望入仓周期归一（静态纯函数，可单测）：空 → 默认 30 分钟；
     * 非数字 → 拒绝「期望入仓周期必须为正整数（分钟）」；超出 1~1440 → 拒绝。
     */
    public static int normalizeInterval(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return DEFAULT_INTERVAL_MINUTES;
        }
        int v;
        try {
            v = Integer.parseInt(raw.trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("期望入仓周期必须为正整数（分钟）: " + raw);
        }
        if (v < MIN_INTERVAL_MINUTES || v > MAX_INTERVAL_MINUTES) {
            throw new IllegalArgumentException("期望入仓周期须在 1~1440 分钟之间: " + raw);
        }
        return v;
    }

    /**
     * Wave215：自定义延迟阈值归一（静态纯函数，可单测）：空 → null（未配置——按期望周期倍数定级）；
     * 非数字 → 拒绝；须在 1~MAX_THRESHOLD_MINUTES 分钟之间。
     */
    public static Integer normalizeThreshold(String raw, String label) {
        if (raw == null || raw.trim().isEmpty()) {
            return null;
        }
        int v;
        try {
            v = Integer.parseInt(raw.trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(label + "必须为正整数（分钟）: " + raw);
        }
        if (v < MIN_INTERVAL_MINUTES || v > MAX_THRESHOLD_MINUTES) {
            throw new IllegalArgumentException(label + "须在 1~" + MAX_THRESHOLD_MINUTES + " 分钟之间: " + raw);
        }
        return Integer.valueOf(v);
    }

    /**
     * Wave215：阈值对归一（静态纯函数，可单测）：二者皆空 → null（不启用自定义阈值）；
     * 仅填一个 → 拒绝「须成对填写」；严重阈值必须大于告警阈值。
     *
     * @return int[]{warnMinutes, criticalMinutes} 或 null
     */
    public static int[] normalizeThresholds(String warnRaw, String critRaw) {
        Integer warn = normalizeThreshold(warnRaw, "告警阈值（warnMinutes）");
        Integer crit = normalizeThreshold(critRaw, "严重阈值（criticalMinutes）");
        if (warn == null && crit == null) {
            return null;
        }
        if (warn == null || crit == null) {
            throw new IllegalArgumentException("告警阈值（warnMinutes）与严重阈值（criticalMinutes）须成对填写");
        }
        if (crit.intValue() <= warn.intValue()) {
            throw new IllegalArgumentException("严重阈值（criticalMinutes）必须大于告警阈值（warnMinutes）: "
                    + warn + " / " + crit);
        }
        return new int[]{warn.intValue(), crit.intValue()};
    }

    /**
     * Wave215：阈值分级定级（静态纯函数，可单测）：自定义阈值成对生效时——
     * 延迟 ≤ 告警阈值 → OK；告警阈值 < 延迟 ≤ 严重阈值 → WARN；延迟 > 严重阈值 → CRITICAL；
     * 无记录 → UNKNOWN；未配置自定义阈值 → 回退既有 delayLevel（按期望周期倍数定级）。
     */
    public static String resolveLevel(Long delayMs, long intervalMs, Integer warnMinutes, Integer criticalMinutes) {
        if (delayMs == null) {
            return LEVEL_UNKNOWN;
        }
        if (warnMinutes != null && criticalMinutes != null) {
            long warnMs = warnMinutes.longValue() * 60000L;
            long critMs = criticalMinutes.longValue() * 60000L;
            if (delayMs.longValue() <= warnMs) {
                return LEVEL_OK;
            }
            if (delayMs.longValue() <= critMs) {
                return LEVEL_WARN;
            }
            return LEVEL_CRITICAL;
        }
        return delayLevel(delayMs, intervalMs);
    }

    /**
     * 启用开关归一（静态纯函数，可单测）：空 → true；true/1/on/yes → true；
     * false/0/off/no → false；其余拒绝。
     */
    public static boolean normalizeEnabled(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return true;
        }
        String v = raw.trim().toLowerCase(Locale.ROOT);
        if ("true".equals(v) || "1".equals(v) || "on".equals(v) || "yes".equals(v)) {
            return true;
        }
        if ("false".equals(v) || "0".equals(v) || "off".equals(v) || "no".equals(v)) {
            return false;
        }
        throw new IllegalArgumentException("enabled 仅支持 true / false: " + raw);
    }

    /**
     * 时间解析（静态纯函数，可单测）：yyyy-MM-dd HH:mm:ss（本地时区）或纯数字毫秒时间戳；
     * 空 / 非法返回 null。
     */
    public static Long parseTime(String raw) {
        if (raw == null) {
            return null;
        }
        String v = raw.trim();
        if (v.isEmpty()) {
            return null;
        }
        if (DIGITS.matcher(v).matches()) {
            try {
                return Long.valueOf(v);
            } catch (NumberFormatException e) {
                return null;
            }
        }
        if (!DATETIME.matcher(v).matches()) {
            return null;
        }
        try {
            SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss");
            fmt.setLenient(false);
            Date d = fmt.parse(v);
            return d == null ? null : Long.valueOf(d.getTime());
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 任务类型归一（静态纯函数，可单测）：空 → SYNC；mapping / DATABASE_SYNC / SYNC → SYNC；
     * validate_sync → COMPARE；其余去空白转大写保留。
     */
    public static String normalizeType(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return "SYNC";
        }
        String v = raw.trim().toUpperCase(Locale.ROOT);
        if ("MAPPING".equals(v) || "DATABASE_SYNC".equals(v) || "SYNC".equals(v)) {
            return "SYNC";
        }
        if ("COMPARE".equals(v) || "VALIDATE_SYNC".equals(v)) {
            return "COMPARE";
        }
        return v;
    }

    /**
     * 监控项校验（静态纯函数，可单测）：任务名与任务 ID 至少填写一项。
     *
     * @return 错误信息（空串=合法）
     */
    public static String validateMonitor(String taskName, String taskId) {
        String name = trim(taskName);
        String id = trim(taskId);
        if (name.isEmpty() && id.isEmpty()) {
            return "任务名或任务ID至少填写一项（入仓监控项）";
        }
        return "";
    }

    /**
     * 入仓延迟计算（静态纯函数，可单测）：无最近成功时间 → null；时钟偏差（上次时间在未来）归零。
     */
    public static Long computeDelayMs(long now, Long lastSuccessAt) {
        if (lastSuccessAt == null) {
            return null;
        }
        long diff = now - lastSuccessAt.longValue();
        return diff < 0 ? Long.valueOf(0L) : Long.valueOf(diff);
    }

    /**
     * 延迟定级（静态纯函数，可单测）：null → UNKNOWN；≤ 期望周期 → OK；
     * ≤ 期望周期 × 3 → WARN；超过 → CRITICAL。
     */
    public static String delayLevel(Long delayMs, long intervalMs) {
        if (delayMs == null) {
            return LEVEL_UNKNOWN;
        }
        if (intervalMs <= 0) {
            return LEVEL_CRITICAL;
        }
        if (delayMs.longValue() <= intervalMs) {
            return LEVEL_OK;
        }
        if (delayMs.longValue() <= intervalMs * CRITICAL_MULTIPLIER) {
            return LEVEL_WARN;
        }
        return LEVEL_CRITICAL;
    }

    /**
     * 延迟文本（静态纯函数，可单测）：< 1 分钟 → 秒（45s）；< 1 小时 → 分（12m）；
     * < 1 天 → 时+分（3h20m）；≥ 1 天 → 天+时（2d5h）。
     */
    public static String formatDelay(long delayMs) {
        long ms = delayMs < 0 ? 0L : delayMs;
        long sec = ms / 1000L;
        if (sec < 60L) {
            return sec + "s";
        }
        long min = ms / 60000L;
        if (min < 60L) {
            return min + "m";
        }
        long hour = min / 60L;
        if (hour < 24L) {
            long m = min % 60L;
            return m == 0L ? hour + "h" : hour + "h" + m + "m";
        }
        long day = hour / 24L;
        long h = hour % 24L;
        return h == 0L ? day + "d" : day + "d" + h + "h";
    }

    /**
     * 单监控项评估（静态纯函数，可单测）：
     * monitor（监控项：id / taskId / taskName / taskType / connectorId / targetTable /
     * expectedIntervalMinutes / lastSuccessAt / enabled）+ taskMeta（任务目录条目，可 null）。
     *
     * <p>最近成功时间：监控项手工回填优先（source=manual）→ 任务目录 updateTime 回退
     * （source=task-catalog）→ 无（source=none，UNKNOWN）；enabled=false 恒为 DISABLED。</p>
     */
    public static JSONObject evaluate(long now, JSONObject monitor, JSONObject taskMeta) {
        JSONObject m = monitor == null ? new JSONObject() : monitor;
        JSONObject t = taskMeta == null ? new JSONObject() : taskMeta;
        String taskId = trim(m.getString("taskId"));
        String taskName = trim(m.getString("taskName"));
        if (taskName.isEmpty()) {
            taskName = trim(t.getString("name"));
        }
        String taskType = normalizeType(firstNonEmpty(m.getString("taskType"), t.getString("type")));
        int intervalMinutes = parseIntDefault(m.get("expectedIntervalMinutes"), DEFAULT_INTERVAL_MINUTES);
        Integer warnMinutes = parseThreshold(m.get("warnMinutes"));
        Integer criticalMinutes = parseThreshold(m.get("criticalMinutes"));
        Long snoozeUntil = parseLongValue(m.get("snoozeUntil"));
        if (snoozeUntil != null && snoozeUntil.longValue() <= 0L) {
            snoozeUntil = null;
        }
        boolean enabled = !isFalse(m.get("enabled"));
        String source = SOURCE_NONE;
        Long lastSuccessAt = parseLongValue(m.get("lastSuccessAt"));
        if (lastSuccessAt != null && lastSuccessAt.longValue() > 0L) {
            source = SOURCE_MANUAL;
        } else {
            Long catalogTime = parseTime(trim(t.getString("updateTime")));
            if (catalogTime != null && catalogTime.longValue() > 0L) {
                lastSuccessAt = catalogTime;
                source = SOURCE_CATALOG;
            } else {
                lastSuccessAt = null;
            }
        }
        long intervalMs = intervalMinutes * 60000L;
        Long delayMs = enabled ? computeDelayMs(now, lastSuccessAt) : null;
        String level = enabled ? resolveLevel(delayMs, intervalMs, warnMinutes, criticalMinutes) : LEVEL_DISABLED;
        JSONObject out = new JSONObject();
        out.put("monitorId", trim(m.getString("id")));
        out.put("taskId", taskId);
        out.put("taskName", taskName);
        out.put("taskType", taskType);
        out.put("connectorId", trim(m.getString("connectorId")));
        out.put("targetTable", trim(m.getString("targetTable")));
        out.put("expectedIntervalMinutes", intervalMinutes);
        out.put("lastSuccessAt", lastSuccessAt);
        out.put("lastSuccessSource", source);
        out.put("delayMs", delayMs);
        out.put("delayText", delayMs == null ? "" : formatDelay(delayMs.longValue()));
        out.put("delayLevel", level);
        out.put("warnMinutes", warnMinutes);
        out.put("criticalMinutes", criticalMinutes);
        out.put("snoozeUntil", snoozeUntil);
        out.put("enabled", enabled);
        out.put("alert", LEVEL_WARN.equals(level) || LEVEL_CRITICAL.equals(level));
        out.put("inCatalog", !t.isEmpty());
        return out;
    }

    /**
     * 批量评估（静态纯函数，可单测）：按 taskId 从任务目录索引（可 null/缺省）取元数据回退。
     */
    public static List<JSONObject> evaluateAll(long now, List<JSONObject> monitors,
                                               Map<String, JSONObject> taskIndex) {
        List<JSONObject> out = new ArrayList<>();
        if (monitors == null) {
            return out;
        }
        for (JSONObject m : monitors) {
            if (m == null) {
                continue;
            }
            String taskId = trim(m.getString("taskId"));
            JSONObject meta = taskId.isEmpty() || taskIndex == null ? null : taskIndex.get(taskId);
            out.add(evaluate(now, m, meta));
        }
        return out;
    }

    /**
     * 告警与异常恢复判定（静态纯函数，可单测）：对照上一轮快照（previousRound.evaluations）：
     * 恢复 = 上一轮 WARN / CRITICAL / UNKNOWN → 本轮 OK；
     * 新增告警 = 本轮 WARN / CRITICAL 且上一轮非告警（无记录 / OK / DISABLED）；
     * 持续告警 = 上一轮与本轮均为告警。
     */
    public static JSONObject detectRecovery(JSONObject previousRound, List<JSONObject> evaluations, long now) {
        Map<String, String> prevLevels = new LinkedHashMap<>();
        if (previousRound != null) {
            JSONArray arr = previousRound.getJSONArray("evaluations");
            if (arr != null) {
                for (int i = 0; i < arr.size(); i++) {
                    JSONObject e = arr.getJSONObject(i);
                    if (e == null) {
                        continue;
                    }
                    String key = firstNonEmpty(e.getString("monitorId"), e.getString("taskName"));
                    if (!key.isEmpty()) {
                        prevLevels.put(key, trim(e.getString("delayLevel")));
                    }
                }
            }
        }
        List<JSONObject> recoveries = new ArrayList<>();
        List<JSONObject> newAlerts = new ArrayList<>();
        List<JSONObject> ongoingAlerts = new ArrayList<>();
        if (evaluations != null) {
            for (JSONObject e : evaluations) {
                if (e == null) {
                    continue;
                }
                String key = firstNonEmpty(e.getString("monitorId"), e.getString("taskName"));
                String prev = prevLevels.get(key);
                String cur = trim(e.getString("delayLevel"));
                boolean curAlert = LEVEL_WARN.equals(cur) || LEVEL_CRITICAL.equals(cur);
                boolean prevAlert = LEVEL_WARN.equals(prev) || LEVEL_CRITICAL.equals(prev);
                boolean prevBad = prevAlert || LEVEL_UNKNOWN.equals(prev);
                if (LEVEL_OK.equals(cur) && prevBad) {
                    JSONObject ev = new JSONObject();
                    ev.put("monitorId", e.getString("monitorId"));
                    ev.put("taskName", e.getString("taskName"));
                    ev.put("fromLevel", prev);
                    ev.put("toLevel", cur);
                    ev.put("delayText", e.getString("delayText"));
                    ev.put("recoveredAt", now);
                    recoveries.add(ev);
                }
                if (curAlert) {
                    JSONObject a = new JSONObject();
                    a.put("monitorId", e.getString("monitorId"));
                    a.put("taskName", e.getString("taskName"));
                    a.put("level", cur);
                    a.put("delayText", e.getString("delayText"));
                    a.put("expectedIntervalMinutes", parseIntDefault(e.get("expectedIntervalMinutes"),
                            DEFAULT_INTERVAL_MINUTES));
                    if (prevAlert) {
                        ongoingAlerts.add(a);
                    } else {
                        newAlerts.add(a);
                    }
                }
            }
        }
        JSONObject out = new JSONObject();
        out.put("recoveries", recoveries);
        out.put("newAlerts", newAlerts);
        out.put("ongoingAlerts", ongoingAlerts);
        out.put("recoveredCount", recoveries.size());
        out.put("newAlertCount", newAlerts.size());
        out.put("ongoingAlertCount", ongoingAlerts.size());
        return out;
    }

    /**
     * Wave215：告警连续性标记（静态纯函数，可单测）：为本轮评估副本写入连续告警轮数
     * consecutiveAlertRounds 与首次告警时间 alertSinceAt（对照上一轮快照 evaluations 的连续性延续；
     * 本轮非告警 → 0 / null；上一轮同 key 告警 → 上一轮轮数 + 1 且继承首次告警时间）。
     */
    public static List<JSONObject> applyAlertContinuity(List<JSONObject> evaluations,
                                                        JSONObject previousRound, long now) {
        Map<String, Integer> prevConsecutive = new LinkedHashMap<>();
        Map<String, Long> prevSince = new LinkedHashMap<>();
        if (previousRound != null) {
            JSONArray arr = previousRound.getJSONArray("evaluations");
            if (arr != null) {
                for (int i = 0; i < arr.size(); i++) {
                    JSONObject e = arr.getJSONObject(i);
                    if (e == null) {
                        continue;
                    }
                    String key = monitorKey(e);
                    if (key.isEmpty()) {
                        continue;
                    }
                    int c = parseIntDefault(e.get("consecutiveAlertRounds"), 0);
                    if (c > 0) {
                        prevConsecutive.put(key, Integer.valueOf(c));
                        Long since = parseLongValue(e.get("alertSinceAt"));
                        if (since != null && since.longValue() > 0L) {
                            prevSince.put(key, since);
                        }
                    }
                }
            }
        }
        List<JSONObject> out = new ArrayList<>();
        if (evaluations == null) {
            return out;
        }
        for (JSONObject e : evaluations) {
            if (e == null) {
                continue;
            }
            JSONObject copy = new JSONObject();
            copy.putAll(e);
            String key = monitorKey(e);
            String level = trim(e.getString("delayLevel"));
            boolean alert = LEVEL_WARN.equals(level) || LEVEL_CRITICAL.equals(level);
            if (alert) {
                Integer prev = key.isEmpty() ? null : prevConsecutive.get(key);
                int consecutive = (prev == null ? 0 : prev.intValue()) + 1;
                copy.put("consecutiveAlertRounds", consecutive);
                Long since = key.isEmpty() ? null : prevSince.get(key);
                copy.put("alertSinceAt", Long.valueOf(since != null ? since.longValue() : now));
            } else {
                copy.put("consecutiveAlertRounds", 0);
                copy.remove("alertSinceAt");
            }
            out.add(copy);
        }
        return out;
    }

    /**
     * Wave215：告警/恢复通知规划（静态纯函数，可单测）——对照上一轮快照 evaluations：
     * ① 本轮告警（WARN / CRITICAL）：静默期内（snoozeUntil > now）抑制；连续告警第 1 轮 → 新增告警通知；
     *    连续告警第 n 轮且 (n - 1) 为冷却轮数 cooldown 的整数倍 → 持续告警提醒；其余冷却期内抑制；
     * ② 本轮 OK 且上一轮 WARN / CRITICAL / UNKNOWN → 异常恢复通知（静默不影响恢复通知）；
     * ③ 其余（UNKNOWN / DISABLED）不通知。
     *
     * @return {notifications, notifyCount, newAlertNotifyCount, ongoingAlertNotifyCount,
     *          recoveryNotifyCount, suppressedCount, cooldownRounds, summaryLine}
     */
    public static JSONObject planNotifications(List<JSONObject> evaluations, JSONObject previousRound,
                                               long now, int roundNo, Integer cooldownRounds) {
        int cooldown = cooldownRounds == null || cooldownRounds.intValue() <= 0
                ? DEFAULT_COOLDOWN_ROUNDS : cooldownRounds.intValue();
        Map<String, String> prevLevels = new LinkedHashMap<>();
        if (previousRound != null) {
            JSONArray arr = previousRound.getJSONArray("evaluations");
            if (arr != null) {
                for (int i = 0; i < arr.size(); i++) {
                    JSONObject e = arr.getJSONObject(i);
                    if (e == null) {
                        continue;
                    }
                    String key = monitorKey(e);
                    if (!key.isEmpty()) {
                        prevLevels.put(key, trim(e.getString("delayLevel")));
                    }
                }
            }
        }
        List<JSONObject> notifications = new ArrayList<>();
        int suppressed = 0;
        int newAlertNotify = 0;
        int ongoingNotify = 0;
        int recoveryNotify = 0;
        if (evaluations != null) {
            for (JSONObject e : evaluations) {
                if (e == null) {
                    continue;
                }
                String key = monitorKey(e);
                String level = trim(e.getString("delayLevel"));
                String prev = key.isEmpty() ? null : prevLevels.get(key);
                boolean prevAlert = LEVEL_WARN.equals(prev) || LEVEL_CRITICAL.equals(prev);
                boolean prevBad = prevAlert || LEVEL_UNKNOWN.equals(prev);
                boolean alert = LEVEL_WARN.equals(level) || LEVEL_CRITICAL.equals(level);
                if (alert) {
                    int consecutive = parseIntDefault(e.get("consecutiveAlertRounds"), 1);
                    if (consecutive <= 0) {
                        consecutive = 1;
                    }
                    Long snoozeUntil = parseLongValue(e.get("snoozeUntil"));
                    if (snoozeUntil != null && snoozeUntil.longValue() > now) {
                        suppressed++;
                        continue;
                    }
                    String type;
                    if (consecutive <= 1) {
                        type = NOTIFY_NEW_ALERT;
                        newAlertNotify++;
                    } else if ((consecutive - 1) % cooldown == 0) {
                        type = NOTIFY_ONGOING_ALERT;
                        ongoingNotify++;
                    } else {
                        suppressed++;
                        continue;
                    }
                    notifications.add(buildNotification(e, type, level, consecutive, "", now, roundNo));
                } else if (LEVEL_OK.equals(level) && prevBad) {
                    recoveryNotify++;
                    notifications.add(buildNotification(e, NOTIFY_RECOVERY, "INFO", 0, prev, now, roundNo));
                }
            }
        }
        JSONObject out = new JSONObject();
        out.put("notifications", notifications);
        out.put("notifyCount", notifications.size());
        out.put("newAlertNotifyCount", newAlertNotify);
        out.put("ongoingAlertNotifyCount", ongoingNotify);
        out.put("recoveryNotifyCount", recoveryNotify);
        out.put("suppressedCount", suppressed);
        out.put("cooldownRounds", cooldown);
        out.put("summaryLine", formatNotifySummary(notifications, suppressed));
        return out;
    }

    /** Wave215：通知构造（字段 + 渲染消息；channel=outbox 站内通知箱，status=RECORDED） */
    private static JSONObject buildNotification(JSONObject e, String type, String level, int consecutive,
                                                String fromLevel, long now, int roundNo) {
        int intervalMinutes = parseIntDefault(e.get("expectedIntervalMinutes"), DEFAULT_INTERVAL_MINUTES);
        String taskName = trim(e.getString("taskName"));
        String delayText = trim(e.getString("delayText"));
        JSONObject n = new JSONObject();
        n.put("id", UUID.randomUUID().toString());
        n.put("monitorId", trim(e.getString("monitorId")));
        n.put("taskId", trim(e.getString("taskId")));
        n.put("taskName", taskName);
        n.put("taskType", trim(e.getString("taskType")));
        n.put("type", type);
        n.put("level", level);
        n.put("delayLevel", trim(e.getString("delayLevel")));
        n.put("delayText", delayText);
        n.put("expectedIntervalMinutes", intervalMinutes);
        n.put("consecutiveAlertRounds", consecutive);
        n.put("fromLevel", fromLevel == null ? "" : fromLevel);
        n.put("notifyAt", now);
        n.put("roundNo", roundNo);
        n.put("channel", CHANNEL_OUTBOX);
        n.put("status", "RECORDED");
        n.put("message", renderNotifyMessage(type, taskName, level, delayText, intervalMinutes, fromLevel));
        return n;
    }

    /**
     * Wave215：延迟级别中文标签（静态纯函数，可单测）：OK 正常 / WARN 延迟告警 /
     * CRITICAL 严重延迟 / UNKNOWN 无入仓记录 / DISABLED 已停用。
     */
    public static String levelLabel(String level) {
        String l = trim(level).toUpperCase(Locale.ROOT);
        if (LEVEL_OK.equals(l)) {
            return "正常";
        }
        if (LEVEL_WARN.equals(l)) {
            return "延迟告警";
        }
        if (LEVEL_CRITICAL.equals(l)) {
            return "严重延迟";
        }
        if (LEVEL_UNKNOWN.equals(l)) {
            return "无入仓记录";
        }
        if (LEVEL_DISABLED.equals(l)) {
            return "已停用";
        }
        return trim(level);
    }

    /**
     * Wave215：通知消息模板渲染（静态纯函数，可单测）：
     * 新增告警「【延迟告警】入仓任务「x」延迟 1h30m（期望周期 15 分钟）——请及时处理」；
     * 持续提醒「【持续严重延迟】入仓任务「x」仍延迟 2h（期望周期 15 分钟）——告警尚未恢复」；
     * 恢复「【告警恢复】入仓任务「x」已恢复正常（前值 严重延迟 · 当前延迟 1m）」。
     */
    public static String renderNotifyMessage(String type, String taskName, String level, String delayText,
                                             int expectedIntervalMinutes, String fromLevel) {
        String name = trim(taskName);
        String delay = trim(delayText);
        if (delay.isEmpty()) {
            delay = "—";
        }
        if (NOTIFY_RECOVERY.equals(type)) {
            String from = trim(fromLevel);
            return "【告警恢复】入仓任务「" + name + "」已恢复正常（前值 "
                    + (from.isEmpty() ? "—" : levelLabel(from)) + " · 当前延迟 " + delay + "）";
        }
        if (NOTIFY_ONGOING_ALERT.equals(type)) {
            return "【持续" + levelLabel(level) + "】入仓任务「" + name + "」仍延迟 " + delay
                    + "（期望周期 " + expectedIntervalMinutes + " 分钟）——告警尚未恢复";
        }
        return "【" + levelLabel(level) + "】入仓任务「" + name + "」延迟 " + delay
                + "（期望周期 " + expectedIntervalMinutes + " 分钟）——请及时处理";
    }

    /**
     * Wave215：通知汇总行（静态纯函数，可单测）：
     * 「通知 2 条（新增 1 · 持续提醒 0 · 恢复 1）· 冷却/静默抑制 1 条」。
     */
    public static String formatNotifySummary(List<JSONObject> notifications, int suppressedCount) {
        int n = 0;
        int newAlert = 0;
        int ongoing = 0;
        int recovery = 0;
        if (notifications != null) {
            for (JSONObject x : notifications) {
                if (x == null) {
                    continue;
                }
                n++;
                String t = trim(x.getString("type"));
                if (NOTIFY_NEW_ALERT.equals(t)) {
                    newAlert++;
                } else if (NOTIFY_ONGOING_ALERT.equals(t)) {
                    ongoing++;
                } else if (NOTIFY_RECOVERY.equals(t)) {
                    recovery++;
                }
            }
        }
        return "通知 " + n + " 条（新增 " + newAlert + " · 持续提醒 " + ongoing + " · 恢复 " + recovery
                + "）· 冷却/静默抑制 " + suppressedCount + " 条";
    }

    /**
     * Wave215：通知历史环形合并（静态纯函数，可单测）：追加本轮通知并淘汰超限最老条（默认保留 MAX_NOTIFICATIONS）。
     */
    public static List<JSONObject> mergeNotifications(List<JSONObject> history, List<JSONObject> additions,
                                                      int maxKeep) {
        List<JSONObject> out = new ArrayList<JSONObject>(history == null ? new ArrayList<JSONObject>() : history);
        if (additions != null) {
            for (JSONObject n : additions) {
                if (n != null) {
                    out.add(n);
                }
            }
        }
        int limit = maxKeep <= 0 ? MAX_NOTIFICATIONS : maxKeep;
        while (out.size() > limit) {
            out.remove(0);
        }
        return out;
    }

    /**
     * Wave215：通知历史筛选（静态纯函数，可单测）：新 → 旧；type 可选过滤（忽略大小写，ALL / 空 = 不过滤）；
     * limit 缺省 DEFAULT_NOTIFY_LIMIT、上限 MAX_NOTIFY_FILTER。
     */
    public static List<JSONObject> filterNotifications(List<JSONObject> history, String type, Integer limit) {
        int size = limit == null || limit.intValue() <= 0
                ? DEFAULT_NOTIFY_LIMIT : Math.min(limit.intValue(), MAX_NOTIFY_FILTER);
        List<JSONObject> out = new ArrayList<>();
        if (history == null) {
            return out;
        }
        String filter = trim(type);
        boolean all = filter.isEmpty() || "ALL".equalsIgnoreCase(filter);
        for (int i = history.size() - 1; i >= 0 && out.size() < size; i--) {
            JSONObject n = history.get(i);
            if (n == null) {
                continue;
            }
            if (!all && !filter.equalsIgnoreCase(trim(n.getString("type")))) {
                continue;
            }
            out.add(n);
        }
        return out;
    }

    /** Wave215：通知历史总数（静态纯函数）：全量条数 */
    public static int countNotifications(List<JSONObject> history) {
        return history == null ? 0 : history.size();
    }

    /** 评估条目关联键（monitorId 优先，落空回退 taskName——与 detectRecovery 一致） */
    private static String monitorKey(JSONObject e) {
        return firstNonEmpty(e.getString("monitorId"), e.getString("taskName"));
    }

    /** 阈值字段解析（0 / 空 / 非法 → null——未配置） */
    private static Integer parseThreshold(Object raw) {
        if (raw == null) {
            return null;
        }
        int v;
        if (raw instanceof Number) {
            v = ((Number) raw).intValue();
        } else {
            String s = String.valueOf(raw).trim();
            if (s.isEmpty()) {
                return null;
            }
            try {
                v = Integer.parseInt(s);
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return v > 0 ? Integer.valueOf(v) : null;
    }

    /**
     * 评估汇总（静态纯函数，可单测）：total / ok / warn / critical / unknown / disabled +
     * alertCount（warn + critical）+ maxDelayMs / avgDelayMs（无延迟样本为 null）。
     */
    public static JSONObject summarize(List<JSONObject> evaluations) {
        int total = 0;
        int ok = 0;
        int warn = 0;
        int critical = 0;
        int unknown = 0;
        int disabled = 0;
        long delaySum = 0L;
        long maxDelay = -1L;
        int delayCount = 0;
        if (evaluations != null) {
            for (JSONObject e : evaluations) {
                if (e == null) {
                    continue;
                }
                total++;
                String level = trim(e.getString("delayLevel"));
                if (LEVEL_OK.equals(level)) {
                    ok++;
                } else if (LEVEL_WARN.equals(level)) {
                    warn++;
                } else if (LEVEL_CRITICAL.equals(level)) {
                    critical++;
                } else if (LEVEL_UNKNOWN.equals(level)) {
                    unknown++;
                } else if (LEVEL_DISABLED.equals(level)) {
                    disabled++;
                }
                Long d = parseLongValue(e.get("delayMs"));
                if (d != null) {
                    delaySum += d.longValue();
                    delayCount++;
                    if (d.longValue() > maxDelay) {
                        maxDelay = d.longValue();
                    }
                }
            }
        }
        JSONObject out = new JSONObject();
        out.put("total", total);
        out.put("ok", ok);
        out.put("warn", warn);
        out.put("critical", critical);
        out.put("unknown", unknown);
        out.put("disabled", disabled);
        out.put("alertCount", warn + critical);
        out.put("maxDelayMs", delayCount == 0 ? null : Long.valueOf(maxDelay));
        out.put("avgDelayMs", delayCount == 0 ? null : Long.valueOf(Math.round((double) delaySum / delayCount)));
        return out;
    }

    /**
     * 巡检播报行（静态纯函数，可单测——仿 0.8 段质量播报风格）：
     * 「监控 3 项 · 正常 1 · 延迟 1 · 严重 1 · 未知 0 · 恢复 1（历史 5 轮）」；
     * 无监控项 → 「未配置入仓监控项（历史 N 轮）」。
     */
    public static String formatCheckLine(JSONObject summary, int recoveredCount, int historyTotal) {
        int history = historyTotal < 0 ? 0 : historyTotal;
        if (summary == null || summary.getIntValue("total") <= 0) {
            return "未配置入仓监控项（历史 " + history + " 轮）";
        }
        return "监控 " + summary.getIntValue("total") + " 项"
                + " · 正常 " + summary.getIntValue("ok")
                + " · 延迟 " + summary.getIntValue("warn")
                + " · 严重 " + summary.getIntValue("critical")
                + " · 未知 " + summary.getIntValue("unknown")
                + " · 恢复 " + recoveredCount
                + "（历史 " + history + " 轮）";
    }

    /**
     * 巡检历史环形合并（静态纯函数，可单测）：追加新轮次并淘汰超限最老轮次（默认保留 MAX_HISTORY 轮）。
     */
    public static List<JSONObject> mergeHistory(List<JSONObject> history, JSONObject newRound, int maxKeep) {
        List<JSONObject> out = new ArrayList<JSONObject>(history == null ? new ArrayList<JSONObject>() : history);
        if (newRound != null) {
            out.add(newRound);
        }
        int limit = maxKeep <= 0 ? MAX_HISTORY : maxKeep;
        while (out.size() > limit) {
            out.remove(0);
        }
        return out;
    }

    /**
     * 巡检历史筛选（静态纯函数，可单测）：新 → 旧；taskName 可选过滤（轮次 evaluations 中
     * 任一 taskName 忽略大小写匹配即命中）；limit 缺省 DEFAULT_HISTORY_LIMIT、上限 MAX_HISTORY。
     */
    public static List<JSONObject> filterHistory(List<JSONObject> history, String taskName, Integer limit) {
        int size = limit == null || limit <= 0
                ? DEFAULT_HISTORY_LIMIT : Math.min(limit, MAX_HISTORY);
        List<JSONObject> out = new ArrayList<>();
        if (history == null) {
            return out;
        }
        String filter = trim(taskName);
        for (int i = history.size() - 1; i >= 0 && out.size() < size; i--) {
            JSONObject round = history.get(i);
            if (round == null) {
                continue;
            }
            if (!filter.isEmpty() && !roundHasTask(round, filter)) {
                continue;
            }
            out.add(round);
        }
        return out;
    }

    /** 巡检历史总数（静态纯函数）：全量轮数 */
    public static int countHistory(List<JSONObject> history) {
        return history == null ? 0 : history.size();
    }

    /** 轮次 evaluations 中是否存在指定 taskName（忽略大小写） */
    private static boolean roundHasTask(JSONObject round, String taskName) {
        JSONArray arr = round.getJSONArray("evaluations");
        if (arr == null) {
            return false;
        }
        for (int i = 0; i < arr.size(); i++) {
            JSONObject e = arr.getJSONObject(i);
            if (e != null && taskName.equalsIgnoreCase(trim(e.getString("taskName")))) {
                return true;
            }
        }
        return false;
    }

    private static Long parseLongValue(Object raw) {
        if (raw == null) {
            return null;
        }
        if (raw instanceof Number) {
            return Long.valueOf(((Number) raw).longValue());
        }
        return parseTime(String.valueOf(raw));
    }

    private static int parseIntDefault(Object raw, int fallback) {
        if (raw == null) {
            return fallback;
        }
        if (raw instanceof Number) {
            int v = ((Number) raw).intValue();
            return v >= MIN_INTERVAL_MINUTES && v <= MAX_INTERVAL_MINUTES ? v : fallback;
        }
        String s = String.valueOf(raw).trim();
        if (s.isEmpty()) {
            return fallback;
        }
        try {
            int v = Integer.parseInt(s);
            return v >= MIN_INTERVAL_MINUTES && v <= MAX_INTERVAL_MINUTES ? v : fallback;
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static boolean isFalse(Object raw) {
        if (raw == null) {
            return false;
        }
        if (raw instanceof Boolean) {
            return !((Boolean) raw).booleanValue();
        }
        String s = String.valueOf(raw).trim().toLowerCase(Locale.ROOT);
        return "false".equals(s) || "0".equals(s) || "off".equals(s) || "no".equals(s);
    }

    private static String firstNonEmpty(String a, String b) {
        String x = trim(a);
        if (!x.isEmpty()) {
            return x;
        }
        return trim(b);
    }

    private static String trim(String raw) {
        return raw == null ? "" : raw.trim();
    }
}
