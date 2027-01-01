package org.dbdatasync.biz.warehouse;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;

import java.util.ArrayList;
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
 * JDBC 采集（COUNT + 列清单）由 TrackerService 承担。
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
