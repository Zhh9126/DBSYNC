package org.dbdatasync.biz.warehouse;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * 表数据追踪变更通知（纯函数——Wave220：追踪差异通知联动，复用 Wave215/216 通知箱与 webhook 渠道）。
 *
 * 能力点：
 * ① 配置归一——通知开关（normalizeNotifyEnabled）与冷却轮数（normalizeCooldownRounds 缺省 3 · 0~20）；
 * ② 通知计划——planChangeNotifications：MAJOR 重大变更生成 DATA_CHANGE 通知（冷却轮数内同目标抑制 + 连续轮数累计），
 *    重大变更消退（本轮 NONE/MINOR/基线）生成 CHANGE_SETTLED 恢复通知；
 * ③ 通知条目——buildNotification（结构变化 CRITICAL / 行数重大变化 WARN · 连续 3 轮 WARN 复用
 *    IngestAlertRegistry.escalateLevel 升级 CRITICAL）/ buildSettledNotification（INFO）；
 * ④ 渠道复用——buildPayload 追踪通知投递载荷（source=DBDataSync-tracker）、parseTypes 投递类型解析
 *    （DATA_CHANGE / CHANGE_SETTLED）、countTypes 类型计数、formatNotifyLine / formatPlanLine 播报行。
 *
 * 落盘与 HTTP 投递由 TrackerService 承担；通知箱合并与筛选复用 IngestOpsRegistry（环形 200 条）。
 */
public final class TrackerNotifyRegistry {

    private TrackerNotifyRegistry() {
    }

    /** 通知类型：重大变更 */
    public static final String TYPE_DATA_CHANGE = "DATA_CHANGE";
    /** 通知类型：重大变更消退（恢复） */
    public static final String TYPE_CHANGE_SETTLED = "CHANGE_SETTLED";
    /** 追踪通知类型集合 */
    public static final List<String> NOTIFY_TYPES = Collections.unmodifiableList(
            Arrays.asList(TYPE_DATA_CHANGE, TYPE_CHANGE_SETTLED));
    /** 消退通知级别 */
    public static final String LEVEL_INFO = "INFO";
    /** 冷却轮数缺省（同目标两次通知最小间隔轮数） */
    public static final int DEFAULT_COOLDOWN_ROUNDS = 3;
    /** 冷却轮数上限 */
    public static final int MAX_COOLDOWN_ROUNDS = 20;
    /** 变更级别：基线快照（无上一快照——不参与通知） */
    public static final String LEVEL_BASELINE = "BASELINE";

    /**
     * 通知开关归一（纯函数，可单测）：空 → 缺省启用；true/1/on/yes 开启 · false/0/off/no 关闭 · 其余拒绝。
     */
    public static boolean normalizeNotifyEnabled(String raw) {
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
     * 冷却轮数归一（纯函数，可单测）：空 → 缺省 3 轮；非非负整数拒绝；0~20 超界拒绝（0 = 不抑制）。
     */
    public static int normalizeCooldownRounds(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return DEFAULT_COOLDOWN_ROUNDS;
        }
        int value;
        try {
            value = Integer.parseInt(raw.trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("冷却轮数必须为非负整数（轮）: " + raw);
        }
        if (value < 0) {
            throw new IllegalArgumentException("冷却轮数必须为非负整数（轮）: " + raw);
        }
        if (value > MAX_COOLDOWN_ROUNDS) {
            throw new IllegalArgumentException("冷却轮数须在 0~" + MAX_COOLDOWN_ROUNDS + " 之间: " + raw);
        }
        return value;
    }

    /**
     * 追踪通知投递类型解析（纯函数，可单测）：逗号/中文逗号/分号分隔 · 忽略大小写去重 · 空 = 全部追踪通知类型；
     * 不在 DATA_CHANGE / CHANGE_SETTLED 内的类型拒绝。
     */
    public static List<String> parseTypes(String raw) {
        List<String> out = new ArrayList<>();
        if (raw == null || raw.trim().isEmpty()) {
            out.addAll(NOTIFY_TYPES);
            return out;
        }
        for (String part : raw.split("[,，;；]")) {
            String t = part.trim().toUpperCase(Locale.ROOT);
            if (t.isEmpty()) {
                continue;
            }
            if (!NOTIFY_TYPES.contains(t)) {
                throw new IllegalArgumentException("不支持的追踪通知投递类型: " + t + "（可选 " + NOTIFY_TYPES + "）");
            }
            if (!out.contains(t)) {
                out.add(t);
            }
        }
        if (out.isEmpty()) {
            out.addAll(NOTIFY_TYPES);
        }
        return out;
    }

    /**
     * 重大变更通知条目构造（纯函数，可单测）：
     * 结构变化 → CRITICAL；仅行数重大变化 → WARN（连续轮数达到阈值复用 IngestAlertRegistry 升级 CRITICAL）；
     * 消息含表名 + 差异播报行 + 连续轮数/升级说明。
     */
    public static JSONObject buildNotification(JSONObject item, int roundNo, int consecutiveRounds, long now) {
        JSONObject diff = item == null ? null : item.getJSONObject("diff");
        JSONObject snap = item == null ? null : item.getJSONObject("snapshot");
        boolean structural = diff != null && diff.getBooleanValue("structuralChange");
        String baseLevel = structural ? IngestOpsRegistry.LEVEL_CRITICAL : IngestOpsRegistry.LEVEL_WARN;
        int consecutive = Math.max(consecutiveRounds, 1);
        JSONObject escalation = IngestAlertRegistry.escalateLevel(baseLevel, consecutive);
        String level = escalation.getString("level");
        boolean escalated = escalation.getBooleanValue("escalated");
        String schema = snap == null ? "" : safeText(snap.getString("schema"));
        String table = item == null ? "" : safeText(item.getString("table"));
        String key = item == null ? "" : safeText(item.getString("targetKey"));
        String taskName = schema.isEmpty() ? table : schema + "." + table;
        String diffLine = diff == null ? "" : safeText(diff.getString("summaryLine"));
        StringBuilder msg = new StringBuilder();
        msg.append("表 ").append(taskName).append(" 重大变更: ").append(diffLine);
        if (consecutive > 1) {
            msg.append("（连续第 ").append(consecutive).append(" 轮重大变更）");
        }
        if (escalated) {
            msg.append("（已升级 CRITICAL）");
        }
        JSONObject n = new JSONObject();
        n.put("id", "trk-" + roundNo + "-" + key);
        n.put("type", TYPE_DATA_CHANGE);
        n.put("level", level);
        n.put("escalated", escalated);
        n.put("targetKey", key);
        n.put("taskName", taskName);
        n.put("table", table);
        n.put("schema", schema);
        n.put("roundNo", roundNo);
        n.put("consecutiveRounds", consecutive);
        n.put("message", msg.toString());
        n.put("diffSummaryLine", diffLine);
        n.put("notifyAt", now);
        n.put("channel", IngestOpsRegistry.CHANNEL_OUTBOX);
        n.put("status", "RECORDED");
        return n;
    }

    /**
     * 变更消退通知条目构造（纯函数，可单测）：此前处于重大变更状态的目标本轮回到 NONE/MINOR/基线 → INFO 级恢复通知。
     */
    public static JSONObject buildSettledNotification(JSONObject item, int roundNo, String currentLevel,
                                                     int previousConsecutive, long now) {
        JSONObject snap = item == null ? null : item.getJSONObject("snapshot");
        String schema = snap == null ? "" : safeText(snap.getString("schema"));
        String table = item == null ? "" : safeText(item.getString("table"));
        String key = item == null ? "" : safeText(item.getString("targetKey"));
        String taskName = schema.isEmpty() ? table : schema + "." + table;
        int prev = Math.max(previousConsecutive, 0);
        JSONObject n = new JSONObject();
        n.put("id", "trk-" + roundNo + "-" + key + "-settled");
        n.put("type", TYPE_CHANGE_SETTLED);
        n.put("level", LEVEL_INFO);
        n.put("escalated", false);
        n.put("targetKey", key);
        n.put("taskName", taskName);
        n.put("table", table);
        n.put("schema", schema);
        n.put("roundNo", roundNo);
        n.put("consecutiveRounds", 0);
        n.put("previousConsecutiveRounds", prev);
        n.put("message", "表 " + taskName + " 重大变更已消退（最近一轮: " + levelText(currentLevel)
                + "）· 此前连续 " + prev + " 轮重大变更");
        n.put("diffSummaryLine", "");
        n.put("notifyAt", now);
        n.put("channel", IngestOpsRegistry.CHANNEL_OUTBOX);
        n.put("status", "RECORDED");
        return n;
    }

    /**
     * 变更通知计划（纯函数，可单测）：collected 为本轮采集项（snapshot 输出——item.diff.changeLevel）；
     * 返回 notifications / notifyCount / suppressedCount / states（目标键 → 状态）/ summaryLine。
     *
     * 规则：
     * ① MAJOR → consecutiveMajorRounds + 1；距上次通知轮次 < cooldownRounds → 抑制（suppressedCount + 1，
     *    lastNotifyRound 不变）；否则生成 DATA_CHANGE 通知并记录 lastNotifyRound = roundNo；
     * ② 非 MAJOR 且上轮之前处于重大变更（consecutiveMajorRounds > 0）→ 生成 CHANGE_SETTLED 消退通知并归零；
     * ③ 其余状态仅更新 lastLevel / lastChangeAt；未参与本轮的目标状态原样保留。
     */
    public static JSONObject planChangeNotifications(List<JSONObject> collected, JSONObject previousStates,
                                                     int roundNo, long now, int cooldownRounds) {
        JSONObject states = new JSONObject();
        if (previousStates != null) {
            for (String k : previousStates.keySet()) {
                JSONObject s = previousStates.getJSONObject(k);
                JSONObject copy = new JSONObject();
                if (s != null) {
                    copy.putAll(s);
                }
                states.put(k, copy);
            }
        }
        List<JSONObject> notifications = new ArrayList<>();
        int suppressed = 0;
        int cooldown = cooldownRounds < 0 ? DEFAULT_COOLDOWN_ROUNDS : cooldownRounds;
        if (collected != null) {
            for (JSONObject item : collected) {
                if (item == null) {
                    continue;
                }
                String key = safeText(item.getString("targetKey"));
                if (key.isEmpty()) {
                    continue;
                }
                JSONObject diff = item.getJSONObject("diff");
                String level = diff == null ? null : diff.getString("changeLevel");
                String normLevel = level == null || level.trim().isEmpty() ? LEVEL_BASELINE : level.trim();
                JSONObject prev = states.getJSONObject(key);
                if (prev == null) {
                    prev = new JSONObject();
                }
                int prevConsecutive = prev.getIntValue("consecutiveMajorRounds");
                int prevLastNotifyRound = prev.getIntValue("lastNotifyRound");
                JSONObject state = new JSONObject();
                state.put("targetKey", key);
                state.put("table", safeText(item.getString("table")));
                state.put("lastLevel", normLevel);
                state.put("lastChangeAt", now);
                if (TrackerRegistry.LEVEL_MAJOR.equals(normLevel)) {
                    int consecutive = prevConsecutive + 1;
                    boolean withinCooldown = prevLastNotifyRound > 0 && roundNo - prevLastNotifyRound < cooldown;
                    state.put("consecutiveMajorRounds", consecutive);
                    state.put("lastMajorAt", now);
                    if (withinCooldown) {
                        suppressed++;
                        state.put("lastNotifyRound", prevLastNotifyRound);
                        state.put("lastNotifyAt", prev.getLong("lastNotifyAt"));
                    } else {
                        notifications.add(buildNotification(item, roundNo, consecutive, now));
                        state.put("lastNotifyRound", roundNo);
                        state.put("lastNotifyAt", now);
                    }
                } else if (prevConsecutive > 0) {
                    notifications.add(buildSettledNotification(item, roundNo, normLevel, prevConsecutive, now));
                    state.put("consecutiveMajorRounds", 0);
                    state.put("lastNotifyRound", prevLastNotifyRound);
                    state.put("lastNotifyAt", prev.getLong("lastNotifyAt"));
                    state.put("settledAt", now);
                } else {
                    state.put("consecutiveMajorRounds", 0);
                    state.put("lastNotifyRound", prevLastNotifyRound);
                    state.put("lastNotifyAt", prev.getLong("lastNotifyAt"));
                }
                states.put(key, state);
            }
        }
        JSONObject types = countTypes(notifications);
        JSONArray arr = new JSONArray();
        arr.addAll(notifications);
        JSONObject out = new JSONObject();
        out.put("notifications", arr);
        out.put("notifyCount", notifications.size());
        out.put("suppressedCount", suppressed);
        out.put("states", states);
        out.put("summaryLine", formatPlanLine(notifications.size(), types.getIntValue("dataChange"),
                types.getIntValue("changeSettled"), suppressed));
        return out;
    }

    /**
     * 追踪通知类型计数（纯函数，可单测）：total / dataChange / changeSettled。
     */
    public static JSONObject countTypes(List<JSONObject> notifications) {
        int total = 0;
        int dataChange = 0;
        int settled = 0;
        if (notifications != null) {
            for (JSONObject n : notifications) {
                if (n == null) {
                    continue;
                }
                total++;
                String type = safeText(n.getString("type"));
                if (TYPE_DATA_CHANGE.equals(type)) {
                    dataChange++;
                } else if (TYPE_CHANGE_SETTLED.equals(type)) {
                    settled++;
                }
            }
        }
        JSONObject out = new JSONObject();
        out.put("total", total);
        out.put("dataChange", dataChange);
        out.put("changeSettled", settled);
        return out;
    }

    /**
     * 投递载荷构造（纯函数，可单测）：issue 事件摘要列表 + 类型计数 + 摘要行 + 生成时间。
     */
    public static JSONObject buildPayload(List<JSONObject> notifications, long now) {
        List<JSONObject> events = new ArrayList<>();
        int dataChange = 0;
        int settled = 0;
        if (notifications != null) {
            for (JSONObject n : notifications) {
                if (n == null) {
                    continue;
                }
                String type = safeText(n.getString("type"));
                if (TYPE_DATA_CHANGE.equals(type)) {
                    dataChange++;
                } else if (TYPE_CHANGE_SETTLED.equals(type)) {
                    settled++;
                }
                JSONObject item = new JSONObject();
                item.put("type", type);
                item.put("level", safeText(n.getString("level")));
                item.put("targetKey", safeText(n.getString("targetKey")));
                item.put("taskName", safeText(n.getString("taskName")));
                item.put("roundNo", n.getIntValue("roundNo"));
                item.put("consecutiveRounds", n.getIntValue("consecutiveRounds"));
                item.put("message", safeText(n.getString("message")));
                item.put("notifyAt", n.getLong("notifyAt"));
                events.add(item);
            }
        }
        JSONObject out = new JSONObject();
        out.put("source", "DBDataSync-tracker");
        out.put("eventCount", events.size());
        out.put("dataChange", dataChange);
        out.put("changeSettled", settled);
        out.put("summaryLine", "追踪通知 " + events.size() + " 条（重大变更 " + dataChange
                + " · 变化消退 " + settled + "）");
        out.put("events", events);
        out.put("generatedAt", now);
        return out;
    }

    /**
     * 本轮计划播报行（纯函数，可单测）：
     * 「变更通知 2 条（重大变更 1 · 变化消退 1）· 抑制 1 条」/「本轮无变更通知」/「本轮无变更通知 · 抑制 2 条」。
     */
    public static String formatPlanLine(int notifyCount, int dataChange, int settled, int suppressedCount) {
        if (notifyCount <= 0) {
            return suppressedCount > 0 ? "本轮无变更通知 · 抑制 " + suppressedCount + " 条" : "本轮无变更通知";
        }
        String line = "变更通知 " + notifyCount + " 条（重大变更 " + dataChange + " · 变化消退 " + settled + "）";
        if (suppressedCount > 0) {
            line = line + " · 抑制 " + suppressedCount + " 条";
        }
        return line;
    }

    /**
     * 通知配置播报行（纯函数，可单测）：
     * 「变更通知 启用 · 冷却 3 轮 · 通知 2 条（重大变更 1 · 变化消退 1） · 未读 1 · 最近 01-02 05:10」。
     */
    public static String formatNotifyLine(JSONObject config, List<JSONObject> notifications, Long lastReadAt) {
        if (config == null) {
            return "变更通知 未配置";
        }
        boolean enabled = config.getBooleanValue("enabled");
        int cooldown = config.containsKey("cooldownRounds")
                ? config.getIntValue("cooldownRounds") : DEFAULT_COOLDOWN_ROUNDS;
        StringBuilder sb = new StringBuilder();
        sb.append("变更通知 ").append(enabled ? "启用" : "停用");
        sb.append(" · 冷却 ").append(cooldown).append(" 轮");
        int total = notifications == null ? 0 : notifications.size();
        if (total == 0) {
            sb.append(" · 尚无通知");
            return sb.toString();
        }
        JSONObject types = countTypes(notifications);
        sb.append(" · 通知 ").append(total).append(" 条（重大变更 ").append(types.getIntValue("dataChange"))
                .append(" · 变化消退 ").append(types.getIntValue("changeSettled")).append("）");
        sb.append(" · 未读 ").append(IngestAlertRegistry.unreadCount(notifications, lastReadAt));
        sb.append(" · 最近 ").append(TrackerRegistry.formatPollTime(latestNotifyAt(notifications)));
        return sb.toString();
    }

    /** 最近通知时间（遍历取最大 notifyAt——无 → 0） */
    private static long latestNotifyAt(List<JSONObject> notifications) {
        long latest = 0L;
        if (notifications != null) {
            for (JSONObject n : notifications) {
                if (n != null) {
                    long at = n.getLongValue("notifyAt");
                    if (at > latest) {
                        latest = at;
                    }
                }
            }
        }
        return latest;
    }

    /** 变更级别中文（消退通知文案） */
    private static String levelText(String level) {
        if (TrackerRegistry.LEVEL_NONE.equals(level)) {
            return "无变化";
        }
        if (TrackerRegistry.LEVEL_MINOR.equals(level)) {
            return "轻微变更";
        }
        if (TrackerRegistry.LEVEL_MAJOR.equals(level)) {
            return "重大变更";
        }
        return "基线快照";
    }

    /** 安全取文本（null → 空串 + 去首尾空白） */
    private static String safeText(String raw) {
        return raw == null ? "" : raw.trim();
    }
}
