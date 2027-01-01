/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.biz.warehouse;

import com.alibaba.fastjson2.JSONObject;
import org.dbdatasync.biz.scd.Scd2Support;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Wave213：SCD2 物化选项纯函数层（数仓方向 F——SQL 建模物化策略与拉链引擎对接）。
 *
 * <p>SQL 模型内以 dbt 风格配置块声明拉链物化选项：
 * <code>{{ config(materialized='scd2', unique_key='ID', target_table='dwd_user_scd', scd2_strategy='sync') }}</code>
 * ——config 解析 / 剔除、物化策略三选一判定（FULL / INCREMENTAL / SCD2）、
 * DWD 层选项校验、拉链引擎调用计划（Scd2BuildService.build / Scd2SyncService.sync 入参翻译）、
 * DDL 骨架预览与执行历史环形筛选——全部静态纯函数（可单测）。</p>
 *
 * @author DBDataSync
 * @version 2.2.1
 * @date 2027-01-02
 */
public final class Scd2MaterialRegistry {

    private Scd2MaterialRegistry() {
    }

    /** 物化策略：全量重建 */
    public static final String MAT_FULL = "FULL";

    /** 物化策略：增量 */
    public static final String MAT_INCREMENTAL = "INCREMENTAL";

    /** 物化策略：SCD2 拉链（DWD 层） */
    public static final String MAT_SCD2 = "SCD2";

    /** 物化策略清单（顺序固定） */
    public static final List<String> MATERIALIZATIONS =
            Collections.unmodifiableList(Arrays.asList(MAT_FULL, MAT_INCREMENTAL, MAT_SCD2));

    /** SCD2 物化策略：首次全量构建（build rebuild=0） */
    public static final String STRATEGY_FRESH = "fresh";

    /** SCD2 物化策略：封全重开（build rebuild=1） */
    public static final String STRATEGY_REBUILD = "rebuild";

    /** SCD2 物化策略：增量封开链（sync） */
    public static final String STRATEGY_SYNC = "sync";

    /** SCD2 物化策略清单（顺序固定） */
    public static final List<String> SCD2_STRATEGIES =
            Collections.unmodifiableList(Arrays.asList(STRATEGY_FRESH, STRATEGY_REBUILD, STRATEGY_SYNC));

    /** config 配置块：{{ config(...) }}（容错空白与跨行） */
    static final Pattern CONFIG_PATTERN = Pattern.compile("\\{\\{\\s*config\\s*\\((.*?)\\)\\s*\\}\\}", Pattern.DOTALL);

    /** 增量条件占位：{{ incremental_where() }} */
    static final Pattern INCREMENTAL_PATTERN = Pattern.compile("\\{\\{\\s*incremental_where\\s*\\(\\s*\\)\\s*\\}\\}");

    /** 执行历史环形保留条数 */
    public static final int MAX_HISTORY = 50;

    /** 执行历史默认条数 */
    public static final int DEFAULT_HISTORY_LIMIT = 20;

    /**
     * 物化策略归一（静态纯函数，可单测）：大小写/空白容错；空或未知返回 null。
     */
    public static String normalizeMaterialization(String raw) {
        if (raw == null) {
            return null;
        }
        String v = raw.trim().toUpperCase(Locale.ROOT);
        return MATERIALIZATIONS.contains(v) ? v : null;
    }

    /**
     * config 配置块解析（静态纯函数，可单测）：{{ config(key='value', k2=v2) }} → 键小写 + 值去引号；
     * 引号内逗号不拆；多个 config 块依次合并（后出现覆盖）；无配置块返回空 map。
     */
    public static Map<String, String> parseConfig(String modelSql) {
        Map<String, String> cfg = new LinkedHashMap<>();
        if (modelSql == null) {
            return cfg;
        }
        Matcher m = CONFIG_PATTERN.matcher(modelSql);
        while (m.find()) {
            for (String pair : splitTopLevel(m.group(1))) {
                int eq = pair.indexOf('=');
                if (eq <= 0) {
                    continue;
                }
                String key = pair.substring(0, eq).trim().toLowerCase(Locale.ROOT);
                String value = unquote(pair.substring(eq + 1).trim());
                if (!key.isEmpty()) {
                    cfg.put(key, value);
                }
            }
        }
        return cfg;
    }

    /**
     * 剥离全部 config 块（静态纯函数，可单测）：编译前清理——得到纯 SQL（保留其余内容并 trim）。
     */
    public static String stripConfig(String modelSql) {
        if (modelSql == null) {
            return "";
        }
        return CONFIG_PATTERN.matcher(modelSql).replaceAll("").trim();
    }

    /**
     * 物化策略三选一判定（静态纯函数，可单测）：显式选项优先 → config materialized →
     * 增量占位（incremental_where）→ 缺省 FULL。非法策略抛 IllegalArgumentException。
     */
    public static String resolveMaterialization(String modelSql, String materializedOption) {
        String explicit = materializedOption == null ? "" : materializedOption.trim();
        if (!explicit.isEmpty()) {
            String norm = normalizeMaterialization(explicit);
            if (norm == null) {
                throw new IllegalArgumentException("不支持的物化策略: " + explicit + "（合法值 FULL / INCREMENTAL / SCD2）");
            }
            return norm;
        }
        Map<String, String> cfg = parseConfig(modelSql);
        String fromCfg = cfg.get("materialized");
        if (fromCfg != null && !fromCfg.trim().isEmpty()) {
            String norm = normalizeMaterialization(fromCfg);
            if (norm == null) {
                throw new IllegalArgumentException("不支持的物化策略: " + fromCfg + "（合法值 FULL / INCREMENTAL / SCD2）");
            }
            return norm;
        }
        if (modelSql != null && INCREMENTAL_PATTERN.matcher(modelSql).find()) {
            return MAT_INCREMENTAL;
        }
        return MAT_FULL;
    }

    /**
     * 业务主键列解析（静态纯函数，可单测）：逗号/顿号/分号分隔 → trim → 忽略大小写去重保序。
     */
    public static List<String> parseKeyColumns(String raw) {
        List<String> keys = new ArrayList<>();
        if (raw == null) {
            return keys;
        }
        for (String part : raw.split("[,，、;；]")) {
            String k = part == null ? "" : part.trim();
            if (k.isEmpty()) {
                continue;
            }
            boolean exists = false;
            for (String existing : keys) {
                if (existing.equalsIgnoreCase(k)) {
                    exists = true;
                    break;
                }
            }
            if (!exists) {
                keys.add(k);
            }
        }
        return keys;
    }

    /**
     * SCD2 策略归一（静态纯函数，可单测）：空 → fresh；大小写容错；未知抛 IllegalArgumentException。
     */
    public static String normalizeStrategy(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return STRATEGY_FRESH;
        }
        String s = raw.trim().toLowerCase(Locale.ROOT);
        if (!SCD2_STRATEGIES.contains(s)) {
            throw new IllegalArgumentException("不支持的 SCD2 物化策略: " + raw + "（合法值 fresh / rebuild / sync）");
        }
        return s;
    }

    /**
     * SCD2 物化选项校验（静态纯函数，可单测）：层必须 DWD + 目标表 dwd_ 前缀 + 源表必填 +
     * 源/目标连接器必填 + 策略合法 + sync 必须有业务主键列。
     *
     * @return 错误信息（空串=合法）
     */
    public static String validateOption(String layerCode, String targetTable, String sourceTable,
                                        String sourceConnectorId, String targetConnectorId,
                                        String strategy, List<String> keyColumns) {
        if (!"DWD".equals(WarehouseLayerRegistry.normalizeLayerCode(layerCode))) {
            return "SCD2 物化选项限 DWD 层模型（当前层: "
                    + (layerCode == null || layerCode.trim().isEmpty() ? "空" : layerCode.trim()) + "）";
        }
        if (targetTable == null || targetTable.trim().isEmpty()) {
            return "目标表名不能为空";
        }
        if (!WarehouseLayerRegistry.isValidTableNameForLayer("DWD", targetTable)) {
            return "目标表名「" + targetTable.trim() + "」须以 dwd_ 前缀开头（DWD 层命名规范）";
        }
        if (sourceTable == null || sourceTable.trim().isEmpty()) {
            return "源表名不能为空";
        }
        if (sourceConnectorId == null || sourceConnectorId.trim().isEmpty()) {
            return "源连接器不能为空";
        }
        if (targetConnectorId == null || targetConnectorId.trim().isEmpty()) {
            return "目标连接器不能为空";
        }
        String normalized;
        try {
            normalized = normalizeStrategy(strategy);
        } catch (IllegalArgumentException e) {
            return e.getMessage();
        }
        if (STRATEGY_SYNC.equals(normalized) && (keyColumns == null || keyColumns.isEmpty())) {
            return "增量封开链策略（sync）必须指定业务主键列 keyColumns";
        }
        return "";
    }

    /**
     * 拉链引擎调用计划（静态纯函数，可单测）：物化选项 → Scd2BuildService.build /
     * Scd2SyncService.sync 入参翻译（scd2Params）+ DDL 骨架 + 策略提示。
     *
     * <p>option 键：modelName / layerCode / targetTable / sourceTable / sourceConnectorId /
     * sourceDatabase / sourceSchema / targetConnectorId / targetDatabase / targetSchema /
     * strategy / keyColumns / connectorType（DDL 方言——缺省 ANSI 双引号）。</p>
     *
     * @return {modelName, layerCode, materialization, strategy, engine, rebuild, keyColumns, scd2Params, ddl, notes}
     * @throws IllegalArgumentException 校验不通过
     */
    public static JSONObject buildPlan(Map<String, String> option) {
        Map<String, String> opt = option == null ? new LinkedHashMap<String, String>() : option;
        String layerCode = opt.get("layerCode");
        String targetTable = trim(opt.get("targetTable"));
        String sourceTable = trim(opt.get("sourceTable"));
        String sourceConnectorId = trim(opt.get("sourceConnectorId"));
        String targetConnectorId = trim(opt.get("targetConnectorId"));
        String strategy = normalizeStrategy(opt.get("strategy"));
        List<String> keys = parseKeyColumns(opt.get("keyColumns"));
        String error = validateOption(layerCode, targetTable, sourceTable, sourceConnectorId,
                targetConnectorId, strategy, keys);
        if (!error.isEmpty()) {
            throw new IllegalArgumentException(error);
        }
        boolean sync = STRATEGY_SYNC.equals(strategy);
        boolean rebuild = STRATEGY_REBUILD.equals(strategy);
        JSONObject scd2Params = new JSONObject();
        scd2Params.put("sourceConnectorId", sourceConnectorId);
        putIfPresent(scd2Params, "sourceDatabase", opt.get("sourceDatabase"));
        putIfPresent(scd2Params, "sourceSchema", opt.get("sourceSchema"));
        scd2Params.put("sourceTable", sourceTable);
        scd2Params.put("targetConnectorId", targetConnectorId);
        putIfPresent(scd2Params, "targetDatabase", opt.get("targetDatabase"));
        putIfPresent(scd2Params, "targetSchema", opt.get("targetSchema"));
        scd2Params.put("targetTable", targetTable);
        if (!keys.isEmpty()) {
            scd2Params.put("keyColumns", String.join(",", keys));
        }
        if (!sync) {
            scd2Params.put("rebuild", rebuild ? "1" : "0");
        }
        JSONObject plan = new JSONObject();
        plan.put("modelName", trim(opt.get("modelName")));
        plan.put("layerCode", "DWD");
        plan.put("materialization", MAT_SCD2);
        plan.put("strategy", strategy);
        plan.put("engine", sync ? "Scd2SyncService.sync" : "Scd2BuildService.build");
        plan.put("rebuild", rebuild);
        plan.put("keyColumns", keys);
        plan.put("scd2Params", scd2Params);
        plan.put("ddl", previewDdl(opt.get("connectorType"), targetTable, keys));
        List<String> notes = new ArrayList<>();
        if (sync) {
            notes.add("sync：按业务主键对比源快照与目标当前链（is_current=1），变更行封旧链 + 开新链");
        } else if (rebuild) {
            notes.add("rebuild：先封全当前链（历史保留）再按源快照重开");
        } else {
            notes.add("fresh：源全量首批全开链（目标表不存在则按蜈蚣 DDL 建表）");
        }
        if (keys.isEmpty()) {
            notes.add("未指定业务主键列：仅支持 fresh / rebuild 全量构建（增量封开链需 keyColumns）");
        }
        plan.put("notes", notes);
        return plan;
    }

    /**
     * DDL 骨架预览（静态纯函数，可单测）：目标拉链表 DDL——业务主键列按方言映射类型
     * （Oracle VARCHAR2(64) / 其他 VARCHAR(64)）+ 拉链三列（复用 Scd2Support 蜈蚣 DDL，
     * 含分析端 Unique/Duplicate 模型适配）。
     */
    public static String previewDdl(String connectorType, String targetTable, List<String> keyColumns) {
        boolean oracle = connectorType != null && connectorType.toUpperCase(Locale.ROOT).contains("ORACLE");
        String keyType = oracle ? "VARCHAR2(64)" : "VARCHAR(64)";
        List<String> defs = new ArrayList<>();
        if (keyColumns != null) {
            for (String k : keyColumns) {
                if (k != null && !k.trim().isEmpty()) {
                    defs.add(k.trim() + " " + keyType);
                }
            }
        }
        return Scd2Support.buildScd2Ddl(connectorType, targetTable, defs, keyColumns);
    }

    /**
     * 物化选项汇总（静态纯函数，可单测）：total + byStrategy（fresh/rebuild/sync 计数，键序固定）。
     */
    public static JSONObject summarize(List<JSONObject> entries) {
        JSONObject out = new JSONObject();
        int total = 0;
        Map<String, Integer> byStrategy = new LinkedHashMap<>();
        for (String s : SCD2_STRATEGIES) {
            byStrategy.put(s, 0);
        }
        if (entries != null) {
            for (JSONObject e : entries) {
                if (e == null) {
                    continue;
                }
                total++;
                String st = e.getString("strategy");
                String key = st == null || st.trim().isEmpty() ? STRATEGY_FRESH : st.trim().toLowerCase(Locale.ROOT);
                Integer cur = byStrategy.get(key);
                byStrategy.put(key, cur == null ? 1 : cur + 1);
            }
        }
        out.put("total", total);
        out.put("byStrategy", byStrategy);
        return out;
    }

    /**
     * 执行历史环形合并（静态纯函数，可单测）：追加新记录并淘汰超限最老记录（默认保留 MAX_HISTORY 条）。
     */
    public static List<JSONObject> mergeRuns(List<JSONObject> history, JSONObject newRun, int maxKeep) {
        List<JSONObject> out = new ArrayList<JSONObject>(history == null ? new ArrayList<JSONObject>() : history);
        if (newRun != null) {
            out.add(newRun);
        }
        int limit = maxKeep <= 0 ? MAX_HISTORY : maxKeep;
        while (out.size() > limit) {
            out.remove(0);
        }
        return out;
    }

    /**
     * 执行历史筛选（静态纯函数，可单测）：新 → 旧；modelName 可选过滤（忽略大小写）；
     * limit 缺省 DEFAULT_HISTORY_LIMIT、上限 MAX_HISTORY。
     */
    public static List<JSONObject> filterRuns(List<JSONObject> runs, String modelName, Integer limit) {
        int size = limit == null || limit <= 0
                ? DEFAULT_HISTORY_LIMIT : Math.min(limit, MAX_HISTORY);
        List<JSONObject> out = new ArrayList<>();
        if (runs == null) {
            return out;
        }
        String filter = modelName == null ? "" : modelName.trim();
        for (int i = runs.size() - 1; i >= 0 && out.size() < size; i--) {
            JSONObject run = runs.get(i);
            if (run == null) {
                continue;
            }
            if (!filter.isEmpty() && !filter.equalsIgnoreCase(trim(run.getString("modelName")))) {
                continue;
            }
            out.add(run);
        }
        return out;
    }

    /** 执行历史总数（静态纯函数）：全量条数 */
    public static int countRuns(List<JSONObject> runs) {
        return runs == null ? 0 : runs.size();
    }

    /** 顶层逗号拆分（单/双引号内逗号不拆） */
    private static List<String> splitTopLevel(String body) {
        List<String> parts = new ArrayList<>();
        if (body == null) {
            return parts;
        }
        StringBuilder cur = new StringBuilder();
        char quote = 0;
        for (int i = 0; i < body.length(); i++) {
            char c = body.charAt(i);
            if (quote != 0) {
                cur.append(c);
                if (c == quote) {
                    quote = 0;
                }
            } else if (c == '\'' || c == '"') {
                quote = c;
                cur.append(c);
            } else if (c == ',') {
                parts.add(cur.toString().trim());
                cur.setLength(0);
            } else {
                cur.append(c);
            }
        }
        if (cur.length() > 0) {
            parts.add(cur.toString().trim());
        }
        return parts;
    }

    /** 去引号（成对单/双引号） */
    private static String unquote(String raw) {
        if (raw == null) {
            return "";
        }
        String s = raw.trim();
        if (s.length() >= 2) {
            char first = s.charAt(0);
            char last = s.charAt(s.length() - 1);
            if ((first == '\'' && last == '\'') || (first == '"' && last == '"')) {
                return s.substring(1, s.length() - 1).trim();
            }
        }
        return s;
    }

    private static void putIfPresent(JSONObject obj, String key, String raw) {
        String value = trim(raw);
        if (!value.isEmpty()) {
            obj.put(key, value);
        }
    }

    private static String trim(String raw) {
        return raw == null ? "" : raw.trim();
    }
}
