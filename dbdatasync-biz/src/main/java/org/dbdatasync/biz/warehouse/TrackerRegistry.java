package org.dbdatasync.biz.warehouse;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 表数据追踪（纯函数——Wave218，对标数据管理平台「数据追踪」：表级行数与结构变化审计）。
 *
 * 能力点：
 * ① 追踪目标校验与快照构造——connectorId/schema/table 必填；快照含行数与列清单（NAME:TYPE 形式）；
 * ② 快照差异——行数变化（delta/变化率）+ 列增删 + 列类型变化；
 * ③ 变更定级——NONE（无变化）/ MINOR（行数变化率 < 1%）/ MAJOR（结构变化或行数变化率 ≥ 10%）；
 * ④ 快照历史——每目标环形保留（新 → 旧）+ 差异链（相邻快照差异序列）。
 *
 * Wave219 定时轮询纯函数：周期/开关归一（normalizePollInterval / normalizePollEnabled）、
 * 目标键清单解析与过滤（parseTargetKeys / filterTargetsByKeys / unknownKeys）、到期判定
 * （isPollDue / nextPollAt）、轮询轮次（buildPollRound / mergePollRounds / formatPollLine）、
 * 轮次筛选（filterPollRounds）与调度播报行（formatScheduleLine）。
 *
 * JDBC 采集（COUNT + 列清单）由 TrackerService 承担；定时触发由 TrackerScheduler 承担。
 */
public final class TrackerRegistry {

    private TrackerRegistry() {
    }

    /** 变更级别：无变化 */
    public static final String LEVEL_NONE = "NONE";
    /** 变更级别：轻微（行数变化率 < 1%，无结构变化） */
    public static final String LEVEL_MINOR = "MINOR";
    /** 变更级别：重大（结构变化或行数变化率 ≥ 10%） */
    public static final String LEVEL_MAJOR = "MAJOR";

    /** 行数轻微变化阈值（相对变化率） */
    public static final double MINOR_RATE = 0.01D;

    /** 行数重大变化阈值（相对变化率） */
    public static final double MAJOR_RATE = 0.10D;

    /** 每目标快照环形保留上限 */
    public static final int MAX_SNAPSHOTS = 20;

    /**
     * 目标键（纯函数，可单测）：connectorId + schema + table 归一小写拼接（追踪目标唯一标识）。
     */
    public static String targetKey(String connectorId, String schema, String table) {
        return (safe(connectorId) + "|" + safe(schema) + "|" + safe(table)).toLowerCase(Locale.ROOT);
    }

    /**
     * 追踪目标校验（纯函数，可单测）：connectorId / table 必填（schema 允许空——MySQL 类无 schema）。
     * 非法抛 IllegalArgumentException（中文提示）。
     */
    public static void validateTarget(String connectorId, String schema, String table) {
        if (safe(connectorId).isEmpty()) {
            throw new IllegalArgumentException("连接器 ID 不能为空");
        }
        if (safe(table).isEmpty()) {
            throw new IllegalArgumentException("追踪表名不能为空");
        }
        String raw = table == null ? "" : table;
        if (raw.contains(";") || raw.contains("'") || raw.contains("\"") || !raw.equals(raw.trim())) {
            throw new IllegalArgumentException("追踪表名格式非法: " + table);
        }
    }

    /**
     * 快照构造（纯函数，可单测）：行数 + 列清单（NAME:TYPE）+ 采集时间。
     */
    public static JSONObject buildSnapshot(String targetKey, String connectorId, String schema, String table,
                                           long rowCount, List<String> columns, long now) {
        JSONObject s = new JSONObject();
        s.put("targetKey", safe(targetKey));
        s.put("connectorId", safe(connectorId));
        s.put("schema", safe(schema));
        s.put("table", safe(table));
        s.put("rowCount", rowCount < 0 ? 0L : rowCount);
        s.put("columnCount", columns == null ? 0 : columns.size());
        s.put("columns", columns == null ? new ArrayList<String>() : columns);
        s.put("snapshotAt", now);
        return s;
    }

    /**
     * 快照差异（纯函数，可单测）：
     * 行数 delta 与变化率（基线 0 时——绝对变化即视为重大）；列增删（名称维度）与类型变化（同名不同型）；
     * changeLevel——NONE / MINOR（仅行数轻微变化）/ MAJOR（结构变化或行数变化率 ≥ 10% 或基线 0 有数据）。
     */
    public static JSONObject diffSnapshot(JSONObject oldSnapshot, JSONObject newSnapshot) {
        JSONObject o = oldSnapshot == null ? new JSONObject() : oldSnapshot;
        JSONObject n = newSnapshot == null ? new JSONObject() : newSnapshot;
        long oldCount = o.getLongValue("rowCount");
        long newCount = n.getLongValue("rowCount");
        long delta = newCount - oldCount;
        double rate;
        if (oldCount <= 0L) {
            rate = newCount > 0L ? 1.0D : 0.0D;
        } else {
            rate = Math.abs((double) delta) / (double) oldCount;
        }
        List<String> oldCols = columnList(o);
        List<String> newCols = columnList(n);
        Map<String, String> oldMap = columnMap(oldCols);
        Map<String, String> newMap = columnMap(newCols);
        List<String> added = new ArrayList<>();
        List<String> removed = new ArrayList<>();
        List<String> typeChanged = new ArrayList<>();
        for (Map.Entry<String, String> e : newMap.entrySet()) {
            String oldType = oldMap.get(e.getKey());
            if (oldType == null) {
                added.add(e.getKey() + ":" + e.getValue());
            } else if (!oldType.equalsIgnoreCase(e.getValue())) {
                typeChanged.add(e.getKey() + ": " + oldType + " → " + e.getValue());
            }
        }
        for (Map.Entry<String, String> e : oldMap.entrySet()) {
            if (!newMap.containsKey(e.getKey())) {
                removed.add(e.getKey() + ":" + e.getValue());
            }
        }
        boolean structural = !added.isEmpty() || !removed.isEmpty() || !typeChanged.isEmpty();
        boolean rowCountChanged = delta != 0L;
        String level;
        if (structural) {
            level = LEVEL_MAJOR;
        } else if (!rowCountChanged) {
            level = LEVEL_NONE;
        } else if (rate < MINOR_RATE) {
            level = LEVEL_MINOR;
        } else {
            level = LEVEL_MAJOR;
        }
        JSONObject out = new JSONObject();
        out.put("rowCountDelta", Long.valueOf(delta));
        out.put("oldRowCount", Long.valueOf(oldCount));
        out.put("newRowCount", Long.valueOf(newCount));
        out.put("rowCountChangeRate", Double.valueOf(rate));
        out.put("addedColumns", added);
        out.put("removedColumns", removed);
        out.put("typeChangedColumns", typeChanged);
        out.put("structuralChange", structural);
        out.put("changeLevel", level);
        out.put("changeLevelText", levelText(level));
        out.put("summaryLine", formatDiffLine(out));
        return out;
    }

    /**
     * 差异播报行（纯函数，可单测）：
     * 「行数 20 → 25（+5 · 25.0%）· 新增列 1 · 删除列 0 · 类型变化 1 · 重大变更」。
     */
    public static String formatDiffLine(JSONObject diff) {
        if (diff == null) {
            return "无差异";
        }
        long oldCount = diff.getLongValue("oldRowCount");
        long newCount = diff.getLongValue("newRowCount");
        long delta = diff.getLongValue("rowCountDelta");
        double rate = diff.getDoubleValue("rowCountChangeRate");
        JSONObject d = diff;
        int added = d.getJSONArray("addedColumns") == null ? 0 : d.getJSONArray("addedColumns").size();
        int removed = d.getJSONArray("removedColumns") == null ? 0 : d.getJSONArray("removedColumns").size();
        int typeChanged = d.getJSONArray("typeChangedColumns") == null ? 0 : d.getJSONArray("typeChangedColumns").size();
        StringBuilder sb = new StringBuilder();
        sb.append("行数 ").append(oldCount).append(" → ").append(newCount)
                .append("（").append(delta >= 0 ? "+" : "").append(delta)
                .append(" · ").append(String.format(Locale.ROOT, "%.1f%%", rate * 100)).append("）");
        sb.append(" · 新增列 ").append(added).append(" · 删除列 ").append(removed).append(" · 类型变化 ").append(typeChanged);
        sb.append(" · ").append(levelText(d.getString("changeLevel")));
        return sb.toString();
    }

    /**
     * 快照历史合并（纯函数，可单测）：新快照插入头部（新 → 旧），环形截断 maxKeep。
     */
    public static List<JSONObject> mergeSnapshots(List<JSONObject> snapshots, JSONObject newOne, int maxKeep) {
        List<JSONObject> out = new ArrayList<>();
        if (newOne != null) {
            out.add(newOne);
        }
        if (snapshots != null) {
            for (JSONObject s : snapshots) {
                if (s != null) {
                    out.add(s);
                }
            }
        }
        int keep = maxKeep <= 0 ? MAX_SNAPSHOTS : maxKeep;
        if (out.size() > keep) {
            out = new ArrayList<>(out.subList(0, keep));
        }
        return out;
    }

    /**
     * 差异链（纯函数，可单测）：相邻快照差异序列（新 → 旧——第 i 条为快照 i → i+1 的差异）。
     */
    public static List<JSONObject> diffChain(List<JSONObject> snapshots) {
        List<JSONObject> chain = new ArrayList<>();
        if (snapshots == null || snapshots.size() < 2) {
            return chain;
        }
        for (int i = 0; i + 1 < snapshots.size(); i++) {
            JSONObject newer = snapshots.get(i);
            JSONObject older = snapshots.get(i + 1);
            if (newer == null || older == null) {
                continue;
            }
            JSONObject diff = diffSnapshot(older, newer);
            diff.put("fromSnapshotAt", older.get("snapshotAt"));
            diff.put("toSnapshotAt", newer.get("snapshotAt"));
            chain.add(diff);
        }
        return chain;
    }

    /** 每目标轮询历史环形保留上限 */
    public static final int MAX_POLL_ROUNDS = 20;

    /** 轮询周期缺省（分钟） */
    public static final int DEFAULT_POLL_INTERVAL_MINUTES = 30;

    /** 轮询周期上限（分钟） */
    public static final int MAX_POLL_INTERVAL_MINUTES = 1440;

    /** 轮次筛选缺省条数 */
    public static final int DEFAULT_POLL_LIMIT = 10;

    /** 轮次筛选上限条数 */
    public static final int MAX_POLL_LIMIT = 50;

    /**
     * 轮询周期归一（纯函数，可单测）：空 → 缺省 30 分钟；非正整数拒绝；1~1440 分钟超界拒绝。
     */
    public static int normalizePollInterval(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return DEFAULT_POLL_INTERVAL_MINUTES;
        }
        int value;
        try {
            value = Integer.parseInt(raw.trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("轮询周期必须为正整数（分钟）: " + raw);
        }
        if (value <= 0) {
            throw new IllegalArgumentException("轮询周期必须为正整数（分钟）: " + raw);
        }
        if (value > MAX_POLL_INTERVAL_MINUTES) {
            throw new IllegalArgumentException("轮询周期须在 1~" + MAX_POLL_INTERVAL_MINUTES + " 分钟之间: " + raw);
        }
        return value;
    }

    /**
     * 轮询开关归一（纯函数，可单测）：空 → 缺省启用；true/1/on/yes · false/0/off/no · 其余拒绝。
     */
    public static boolean normalizePollEnabled(String raw) {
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
     * 目标键清单解析（纯函数，可单测）：逗号/中文逗号/分号/空白分隔，小写归一，去重保序；
     * 空 → 空列表（语义=全部追踪目标）。
     */
    public static List<String> parseTargetKeys(String raw) {
        List<String> out = new ArrayList<>();
        if (raw == null || raw.trim().isEmpty()) {
            return out;
        }
        String[] parts = raw.trim().split("[,，;；\\s]+");
        for (String part : parts) {
            String key = part == null ? "" : part.trim().toLowerCase(Locale.ROOT);
            if (!key.isEmpty() && !out.contains(key)) {
                out.add(key);
            }
        }
        return out;
    }

    /**
     * 按目标键清单过滤追踪目标（纯函数，可单测）：keys 空 → 全部目标；否则按 targetKey 忽略大小写匹配，
     * 保持 targets 原顺序。
     */
    public static List<JSONObject> filterTargetsByKeys(List<JSONObject> targets, List<String> keys) {
        List<JSONObject> out = new ArrayList<>();
        if (targets == null) {
            return out;
        }
        List<String> normalized = new ArrayList<>();
        if (keys != null) {
            for (String k : keys) {
                String key = k == null ? "" : k.trim().toLowerCase(Locale.ROOT);
                if (!key.isEmpty()) {
                    normalized.add(key);
                }
            }
        }
        for (JSONObject t : targets) {
            if (t == null) {
                continue;
            }
            if (normalized.isEmpty()) {
                out.add(t);
                continue;
            }
            String key = t.getString("targetKey");
            if (key != null && normalized.contains(key.trim().toLowerCase(Locale.ROOT))) {
                out.add(t);
            }
        }
        return out;
    }

    /**
     * 未知目标键（纯函数，可单测）：返回 keys 中不存在于 targets 的项（保序）——save 校验用。
     */
    public static List<String> unknownKeys(List<JSONObject> targets, List<String> keys) {
        List<String> unknown = new ArrayList<>();
        if (keys == null || keys.isEmpty()) {
            return unknown;
        }
        List<String> existing = new ArrayList<>();
        if (targets != null) {
            for (JSONObject t : targets) {
                if (t != null) {
                    String key = t.getString("targetKey");
                    if (key != null) {
                        existing.add(key.trim().toLowerCase(Locale.ROOT));
                    }
                }
            }
        }
        for (String k : keys) {
            String key = k == null ? "" : k.trim().toLowerCase(Locale.ROOT);
            if (!key.isEmpty() && !existing.contains(key)) {
                unknown.add(key);
            }
        }
        return unknown;
    }

    /**
     * 轮询周期毫秒（纯函数，可单测）：分钟 → 毫秒（<=0 回退缺省周期）。
     */
    public static long intervalMillis(int intervalMinutes) {
        int minutes = intervalMinutes <= 0 ? DEFAULT_POLL_INTERVAL_MINUTES : intervalMinutes;
        return minutes * 60_000L;
    }

    /**
     * 到期判定（纯函数，可单测）：从未执行（lastPollAt <= 0）→ 立即到期；
     * 否则距上次轮询已满一个周期才到期。
     */
    public static boolean isPollDue(long now, long lastPollAt, int intervalMinutes) {
        if (lastPollAt <= 0L) {
            return true;
        }
        return now - lastPollAt >= intervalMillis(intervalMinutes);
    }

    /**
     * 下次到期时间（纯函数，可单测）：从未执行 → 0（立即到期）；否则 lastPollAt + 周期毫秒。
     */
    public static long nextPollAt(long lastPollAt, int intervalMinutes) {
        if (lastPollAt <= 0L) {
            return 0L;
        }
        return lastPollAt + intervalMillis(intervalMinutes);
    }

    /**
     * 轮询时间格式（纯函数，可单测）：MM-dd HH:mm（<=0 回退占位符）。
     */
    public static String formatPollTime(long ms) {
        if (ms <= 0L) {
            return "—";
        }
        return new SimpleDateFormat("MM-dd HH:mm", Locale.ROOT).format(new Date(ms));
    }

    /**
     * 调度播报行（纯函数，可单测）：
     * 「定时采集 启用 · 周期 30 分钟 · 目标 全部 · 最近 01-02 04:30 采集 1 目标（重大 0 · 轻微 0 · 无变化 1 · 基线 0）· 历史 3 轮」。
     */
    public static String formatScheduleLine(JSONObject schedule, List<JSONObject> rounds) {
        if (schedule == null) {
            return "定时采集 未配置";
        }
        boolean enabled = schedule.getBooleanValue("enabled");
        int interval = schedule.getIntValue("intervalMinutes");
        JSONArray keys = schedule.getJSONArray("targetKeys");
        int keyCount = keys == null ? 0 : keys.size();
        StringBuilder sb = new StringBuilder();
        sb.append("定时采集 ").append(enabled ? "启用" : "停用");
        sb.append(" · 周期 ").append(interval <= 0 ? DEFAULT_POLL_INTERVAL_MINUTES : interval).append(" 分钟");
        sb.append(" · 目标 ").append(keyCount == 0 ? "全部" : keyCount + " 个");
        int roundCount = rounds == null ? 0 : rounds.size();
        if (roundCount == 0) {
            sb.append(" · 尚无轮次");
            return sb.toString();
        }
        JSONObject latest = rounds.get(0);
        if (latest == null) {
            sb.append(" · 尚无轮次");
            return sb.toString();
        }
        sb.append(" · 最近 ").append(formatPollTime(latest.getLongValue("pollAt")));
        sb.append(" 采集 ").append(latest.getIntValue("collectedCount")).append(" 目标");
        sb.append("（重大 ").append(latest.getIntValue("majorCount"))
                .append(" · 轻微 ").append(latest.getIntValue("minorCount"))
                .append(" · 无变化 ").append(latest.getIntValue("noneCount"))
                .append(" · 基线 ").append(latest.getIntValue("baselineCount")).append("）");
        sb.append(" · 历史 ").append(roundCount).append(" 轮");
        return sb.toString();
    }

    /**
     * 轮次筛选（纯函数，可单测）：新 → 旧；onlyChanges=true 仅保留有变化轮次（重大或轻微 > 0）；
     * limit 缺省 10 / 上限 50。
     */
    public static List<JSONObject> filterPollRounds(List<JSONObject> rounds, boolean onlyChanges, int limit) {
        List<JSONObject> out = new ArrayList<>();
        if (rounds == null) {
            return out;
        }
        int keep = limit <= 0 ? DEFAULT_POLL_LIMIT : Math.min(limit, MAX_POLL_LIMIT);
        for (JSONObject r : rounds) {
            if (r == null) {
                continue;
            }
            if (onlyChanges && r.getIntValue("majorCount") + r.getIntValue("minorCount") <= 0) {
                continue;
            }
            out.add(r);
            if (out.size() >= keep) {
                break;
            }
        }
        return out;
    }

    /**
     * 轮询条目构造（纯函数，可单测）：collected 为 snapshot 输出的采集项列表
     * （item.diff.changeLevel 取 NONE/MINOR/MAJOR 计数；diff 为 null 计入 baseline）。
     */
    public static JSONObject buildPollRound(List<JSONObject> collected, long now, long durationMs) {
        int total = 0;
        int major = 0;
        int minor = 0;
        int none = 0;
        int baseline = 0;
        if (collected != null) {
            for (JSONObject item : collected) {
                if (item == null) {
                    continue;
                }
                total++;
                JSONObject diff = item.getJSONObject("diff");
                if (diff == null) {
                    baseline++;
                    continue;
                }
                String level = diff.getString("changeLevel");
                if (LEVEL_MAJOR.equals(level)) {
                    major++;
                } else if (LEVEL_MINOR.equals(level)) {
                    minor++;
                } else {
                    none++;
                }
            }
        }
        JSONObject round = new JSONObject();
        round.put("pollAt", now);
        round.put("collectedCount", total);
        round.put("majorCount", major);
        round.put("minorCount", minor);
        round.put("noneCount", none);
        round.put("baselineCount", baseline);
        round.put("durationMs", Math.max(durationMs, 0L));
        round.put("summaryLine", formatPollLine(round));
        return round;
    }

    /**
     * 轮询历史合并（纯函数，可单测）：新条目插头部（新 → 旧），环形截断 maxKeep。
     */
    public static List<JSONObject> mergePollRounds(List<JSONObject> rounds,
                                                   JSONObject newRound, int maxKeep) {
        List<JSONObject> out = new ArrayList<>();
        if (newRound != null) {
            out.add(newRound);
        }
        if (rounds != null) {
            for (JSONObject r : rounds) {
                if (r != null) {
                    out.add(r);
                }
            }
        }
        int keep = maxKeep <= 0 ? MAX_POLL_ROUNDS : maxKeep;
        if (out.size() > keep) {
            out = new ArrayList<>(out.subList(0, keep));
        }
        return out;
    }

    /**
     * 轮询播报行（纯函数，可单测）：
     * 「采集 4 目标 · 重大 1 · 轻微 0 · 无变化 2 · 基线 1 · 耗时 85ms」。
     */
    public static String formatPollLine(JSONObject round) {
        if (round == null) {
            return "无轮询记录";
        }
        return "采集 " + round.getIntValue("collectedCount") + " 目标"
                + " · 重大 " + round.getIntValue("majorCount")
                + " · 轻微 " + round.getIntValue("minorCount")
                + " · 无变化 " + round.getIntValue("noneCount")
                + " · 基线 " + round.getIntValue("baselineCount")
                + " · 耗时 " + round.getLongValue("durationMs") + "ms";
    }

    /**
     * 追踪 MAJOR 变更通知生成（纯函数，可单测——Wave220 通知联动）：
     * collected 采集项中 diff.changeLevel 为 MAJOR 的项 → 通知条目
     * （type=TRACKER_MAJOR / level=CRITICAL / taskName=目标表 / message=差异播报行 /
     * notifyAt / roundNo / channel=outbox / status=RECORDED——字段与通知箱条目兼容）。
     */
    public static java.util.List<JSONObject> buildTrackerNotifications(java.util.List<JSONObject> collected,
                                                                       int roundNo, long now) {
        java.util.List<JSONObject> out = new ArrayList<>();
        if (collected == null) {
            return out;
        }
        for (JSONObject item : collected) {
            if (item == null) {
                continue;
            }
            JSONObject diff = item.getJSONObject("diff");
            if (diff == null || !LEVEL_MAJOR.equals(diff.getString("changeLevel"))) {
                continue;
            }
            JSONObject snap = item.getJSONObject("snapshot");
            String table = snap == null ? "" : safeTextOf(snap.getString("table"));
            String schema = snap == null ? "" : safeTextOf(snap.getString("schema"));
            String target = schema.isEmpty() ? table : schema + "." + table;
            JSONObject n = new JSONObject();
            n.put("id", java.util.UUID.randomUUID().toString());
            n.put("type", IngestOpsRegistry.NOTIFY_TRACKER_MAJOR);
            n.put("level", "CRITICAL");
            n.put("delayLevel", "CRITICAL");
            n.put("delayText", "");
            n.put("taskName", target);
            n.put("taskType", "TRACKER");
            n.put("message", "表 " + target + " 追踪重大变更：" + safeTextOf(diff.getString("summaryLine")));
            n.put("notifyAt", Long.valueOf(now));
            n.put("roundNo", Integer.valueOf(Math.max(roundNo, 0)));
            n.put("channel", IngestOpsRegistry.CHANNEL_OUTBOX);
            n.put("status", "RECORDED");
            out.add(n);
        }
        return out;
    }

    /** 文本安全化（null → 空串 + 去首尾空白——通知构造辅助） */
    private static String safeTextOf(String raw) {
        return raw == null ? "" : raw.trim();
    }

    /** 变更级别中文 */
    private static String levelText(String level) {
        if (LEVEL_MAJOR.equals(level)) {
            return "重大变更";
        }
        if (LEVEL_MINOR.equals(level)) {
            return "轻微变更";
        }
        return "无变化";
    }

    /** 列清单读取（JSONArray → List<String>） */
    private static List<String> columnList(JSONObject snapshot) {
        List<String> out = new ArrayList<>();
        JSONArray arr = snapshot.getJSONArray("columns");
        if (arr != null) {
            for (int i = 0; i < arr.size(); i++) {
                String c = String.valueOf(arr.get(i));
                if (c != null && !c.trim().isEmpty()) {
                    out.add(c.trim());
                }
            }
        }
        return out;
    }

    /** 列清单 → 名称 → 类型映射（NAME:TYPE 形式解析） */
    private static Map<String, String> columnMap(List<String> columns) {
        Map<String, String> out = new LinkedHashMap<>();
        for (String c : columns) {
            int idx = c.indexOf(':');
            if (idx <= 0) {
                out.put(c.toUpperCase(Locale.ROOT), "");
            } else {
                out.put(c.substring(0, idx).trim().toUpperCase(Locale.ROOT), c.substring(idx + 1).trim());
            }
        }
        return out;
    }

    /** 安全取文本（null → 空串 + 去首尾空白） */
    private static String safe(String raw) {
        return raw == null ? "" : raw.trim();
    }
}
