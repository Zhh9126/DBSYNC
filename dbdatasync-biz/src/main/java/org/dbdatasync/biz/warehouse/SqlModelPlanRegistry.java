/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.biz.warehouse;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Wave238：SQL 建模执行计划预览纯函数层（数仓方向 F2 收尾——dry-run 预演）。
 *
 * <p>在不执行任何 DDL / DML 的前提下，对登记模型的 DAG 执行计划（依赖闭包 + 拓扑排序，复用
 * SqlModelScheduleRegistry.buildExecutionPlan）逐条预演：编译（ref 解析 + 增量条件展开）、
 * 物化语句预览（FULL = DROP + CTAS · INCREMENTAL = INSERT INTO · SCD2 = 中间表 CTAS + 拉链引擎
 * 入参）、依赖深度、DAG 文本行与播报行——预览结果与实际 run 执行口径一致（同一编译/物化/方言函数）。</p>
 *
 * <p>SCD2 策略预测（复用 Scd2ScheduleBridgeRegistry）：显式策略（fresh / rebuild / sync）原样；
 * auto 策略在探查开启（probe=true 缺省）且目标拉链表存在性已知时落地（存在 → sync · 不存在 → fresh），
 * 未探查时留空并给出策略说明。</p>
 *
 * @author DBDataSync
 * @version 2.3.0
 * @date 2027-01-02
 */
public final class SqlModelPlanRegistry {

    private SqlModelPlanRegistry() {
    }

    /** 探查开关缺省：开启（只读探查目标表存在性——预测 SCD2 auto 策略落地） */
    public static final boolean DEFAULT_PROBE = true;

    /**
     * 探查开关归一（纯函数，可单测）：空 → 缺省 true；true/1/on/yes · false/0/off/no · 其余拒绝。
     */
    public static boolean normalizeProbe(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return DEFAULT_PROBE;
        }
        String v = raw.trim().toLowerCase(Locale.ROOT);
        if ("true".equals(v) || "1".equals(v) || "on".equals(v) || "yes".equals(v)) {
            return true;
        }
        if ("false".equals(v) || "0".equals(v) || "off".equals(v) || "no".equals(v)) {
            return false;
        }
        throw new IllegalArgumentException("probe 仅支持 true / false: " + raw);
    }

    /**
     * 目标存在性探查键（纯函数，可单测）：连接器 ID + "|" + 目标表名小写；连接器 ID 空 → 空串（不探查）。
     */
    public static String probeKey(String connectorId, String targetTable) {
        String cid = connectorId == null ? "" : connectorId.trim();
        if (cid.isEmpty()) {
            return "";
        }
        String table = targetTable == null ? "" : targetTable.trim().toLowerCase(Locale.ROOT);
        return cid + "|" + table;
    }

    /**
     * 执行计划预览（纯函数，可单测）：plan 来自 SqlModelScheduleRegistry.buildExecutionPlan（拓扑序——
     * 上游在前）；models 为登记模型清单（按模型名忽略大小写取 modelSql / incrementalWhere）；
     * connectorTypes 连接器 ID → 连接器类型（方言标识符引用）；targetExistsByKey 目标存在性探查结果
     * （probeKey → 是否存在）；probe 探查开关；notes 外部提示（连接器不可用等——可为 null）。
     *
     * <p>输出：total / probe / models（条目清单）/ dagLines / fullCount / incrementalCount / scd2Count /
     * compiledCount / failedCount / maxDepth / scd2FreshCount / scd2SyncCount / scd2RebuildCount /
     * scd2UnknownCount / notes / summaryLine。</p>
     *
     * <p>条目字段：order / modelName / layerCode / targetTable / connectorId / materialization /
     * dependsOn / depth / compiled / compiledSql / compileError / previewStatements / statementCount /
     * executedSql / line；SCD2 条目附加 stagingTable / keyColumns / declaredStrategy / effectiveStrategy /
     * strategyNote / engineParams。单个模型编译失败不阻断预览（compiled=false + compileError）。</p>
     */
    public static JSONObject buildPreview(List<JSONObject> plan, List<JSONObject> models,
                                          Map<String, String> connectorTypes,
                                          Map<String, Boolean> targetExistsByKey,
                                          boolean probe, List<String> notes) {
        Map<String, String> types = connectorTypes == null ? new LinkedHashMap<String, String>() : connectorTypes;
        Map<String, Boolean> existsMap = targetExistsByKey == null
                ? new LinkedHashMap<String, Boolean>() : targetExistsByKey;
        Map<String, JSONObject> modelByLower = new LinkedHashMap<String, JSONObject>();
        Map<String, String> registry = new LinkedHashMap<String, String>();
        if (models != null) {
            for (JSONObject m : models) {
                if (m == null || m.getString("modelName") == null) {
                    continue;
                }
                String name = m.getString("modelName").trim();
                if (name.isEmpty()) {
                    continue;
                }
                modelByLower.put(name.toLowerCase(Locale.ROOT), m);
                registry.put(name, safe(m.getString("targetTable")));
            }
        }
        List<JSONObject> planItems = new ArrayList<JSONObject>();
        if (plan != null) {
            for (JSONObject p : plan) {
                if (p != null && p.getString("modelName") != null && !p.getString("modelName").trim().isEmpty()) {
                    planItems.add(p);
                }
            }
        }
        Map<String, Integer> depthByLower = new LinkedHashMap<String, Integer>();
        for (JSONObject p : planItems) {
            String key = p.getString("modelName").trim().toLowerCase(Locale.ROOT);
            int depth = 1;
            for (String ref : stringList(p.getJSONArray("refs"))) {
                Integer up = depthByLower.get(ref.toLowerCase(Locale.ROOT));
                if (up != null && up.intValue() + 1 > depth) {
                    depth = up.intValue() + 1;
                }
            }
            depthByLower.put(key, Integer.valueOf(depth));
        }
        int fullCount = 0;
        int incrementalCount = 0;
        int scd2Count = 0;
        int compiledCount = 0;
        int failedCount = 0;
        int maxDepth = 0;
        int scd2FreshCount = 0;
        int scd2SyncCount = 0;
        int scd2RebuildCount = 0;
        int scd2UnknownCount = 0;
        List<JSONObject> items = new ArrayList<JSONObject>();
        List<String> dagLines = new ArrayList<String>();
        List<String> allNotes = new ArrayList<String>();
        if (notes != null) {
            for (String n : notes) {
                if (n != null && !n.trim().isEmpty()) {
                    allNotes.add(n.trim());
                }
            }
        }
        int seq = 0;
        for (JSONObject p : planItems) {
            seq++;
            String name = p.getString("modelName").trim();
            String key = name.toLowerCase(Locale.ROOT);
            JSONObject model = modelByLower.get(key);
            String targetTable = safe(p.getString("targetTable"));
            String connectorId = safe(p.getString("connectorId"));
            String materialization = safe(p.getString("materialization"));
            if (materialization.isEmpty()) {
                materialization = Scd2MaterialRegistry.MAT_FULL;
            }
            String connectorType = types.get(connectorId);
            if (connectorType == null) {
                connectorType = "";
            }
            int order = p.getIntValue("order") > 0 ? p.getIntValue("order") : seq;
            int depth = depthByLower.containsKey(key) ? depthByLower.get(key).intValue() : 1;
            if (depth > maxDepth) {
                maxDepth = depth;
            }
            List<String> deps = stringList(p.getJSONArray("refs"));
            if (Scd2MaterialRegistry.MAT_SCD2.equals(materialization)) {
                scd2Count++;
            } else if (Scd2MaterialRegistry.MAT_INCREMENTAL.equals(materialization)) {
                incrementalCount++;
            } else {
                fullCount++;
            }
            boolean compiled = false;
            String compiledSql = "";
            String compileError = "";
            try {
                String rawSql = model == null ? "" : safe(model.getString("modelSql"));
                String stripped = Scd2MaterialRegistry.stripConfig(rawSql);
                String incWhere = model == null ? null : model.getString("incrementalWhere");
                String c = SqlModelCompiler.compile(stripped, registry, incWhere);
                if (!SqlModelScheduleRegistry.isSelectSql(c)) {
                    compileError = "编译后 SQL 非 SELECT / WITH 查询，拒绝执行";
                } else {
                    compiled = true;
                    compiledSql = c == null ? "" : c.trim();
                }
            } catch (Exception e) {
                compileError = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            }
            if (compiled) {
                compiledCount++;
            } else {
                failedCount++;
            }
            JSONArray stmts = new JSONArray();
            JSONArray keyArr = new JSONArray();
            String declared = "";
            String effective = "";
            String strategyNote = "";
            String stagingTable = "";
            List<String> keys = stringList(p.getJSONArray("keyColumns"));
            if (Scd2MaterialRegistry.MAT_SCD2.equals(materialization)) {
                declared = Scd2ScheduleBridgeRegistry.resolveStrategy(
                        model == null ? null : model.getString("modelSql"), p.getString("scd2Strategy"));
                keyArr.addAll(keys);
                try {
                    stagingTable = targetTable.isEmpty() ? "" : Scd2ScheduleBridgeRegistry.stageTableOf(targetTable);
                } catch (Exception e) {
                    strategyNote = e.getMessage() == null ? "中间表名生成失败" : e.getMessage();
                }
                if (compiled && !stagingTable.isEmpty()) {
                    for (String s : Scd2ScheduleBridgeRegistry.buildStagingStatements(
                            connectorType, stagingTable, compiledSql)) {
                        stmts.add(s);
                    }
                }
                if (Scd2ScheduleBridgeRegistry.STRATEGY_AUTO.equals(declared)) {
                    String pk = probeKey(connectorId, targetTable);
                    Boolean exists = pk.isEmpty() ? null : existsMap.get(pk);
                    if (probe && exists != null) {
                        effective = Scd2ScheduleBridgeRegistry.effectiveStrategy(declared, exists.booleanValue());
                    } else if (strategyNote.isEmpty()) {
                        strategyNote = probe
                                ? "未探查到目标拉链表存在性——执行时按目标是否存在落地（存在 → sync · 不存在 → fresh）"
                                : "未开启探查（probe=false）——auto 执行时按目标是否存在落地（存在 → sync · 不存在 → fresh）";
                    }
                } else {
                    effective = declared;
                }
                if (Scd2MaterialRegistry.STRATEGY_FRESH.equals(effective)) {
                    scd2FreshCount++;
                } else if (Scd2MaterialRegistry.STRATEGY_SYNC.equals(effective)) {
                    scd2SyncCount++;
                } else if (Scd2MaterialRegistry.STRATEGY_REBUILD.equals(effective)) {
                    scd2RebuildCount++;
                } else {
                    scd2UnknownCount++;
                }
            } else if (compiled) {
                for (String s : SqlModelScheduleRegistry.buildMaterializeStatements(
                        connectorType, targetTable, compiledSql, materialization)) {
                    stmts.add(s);
                }
            }
            JSONObject item = new JSONObject();
            item.put("order", Integer.valueOf(order));
            item.put("modelName", name);
            item.put("layerCode", safe(p.getString("layerCode")));
            item.put("targetTable", targetTable);
            item.put("connectorId", connectorId);
            item.put("materialization", materialization);
            JSONArray depArr = new JSONArray();
            depArr.addAll(deps);
            item.put("dependsOn", depArr);
            item.put("depth", Integer.valueOf(depth));
            item.put("compiled", Boolean.valueOf(compiled));
            item.put("compiledSql", compiledSql);
            item.put("compileError", compileError);
            item.put("previewStatements", stmts);
            item.put("statementCount", Integer.valueOf(stmts.size()));
            item.put("executedSql", stmts.isEmpty() ? "" : String.valueOf(stmts.get(stmts.size() - 1)));
            if (Scd2MaterialRegistry.MAT_SCD2.equals(materialization)) {
                item.put("stagingTable", stagingTable);
                item.put("keyColumns", keyArr);
                item.put("declaredStrategy", declared);
                item.put("effectiveStrategy", effective);
                item.put("strategyNote", strategyNote);
                if (!stagingTable.isEmpty()) {
                    Map<String, String> engineParams = Scd2ScheduleBridgeRegistry.buildEngineParams(
                            connectorId, stagingTable, targetTable,
                            effective.isEmpty() ? Scd2ScheduleBridgeRegistry.STRATEGY_AUTO : effective, keys);
                    JSONObject ep = new JSONObject();
                    ep.putAll(engineParams);
                    item.put("engineParams", ep);
                }
            }
            StringBuilder line = new StringBuilder();
            line.append("#").append(order).append(" ").append(name)
                    .append(" [").append(safe(p.getString("layerCode"))).append(" · ").append(materialization);
            if (Scd2MaterialRegistry.MAT_SCD2.equals(materialization)) {
                line.append(" ").append(declared).append("→").append(effective.isEmpty() ? "?" : effective);
            }
            line.append("] → ").append(targetTable);
            if (compiled) {
                line.append(" · 语句 ").append(stmts.size()).append(" 条");
            } else {
                line.append(" · 编译失败：").append(compileError);
            }
            if (!strategyNote.isEmpty()) {
                line.append(" · ").append(strategyNote);
            }
            item.put("line", line.toString());
            items.add(item);
            dagLines.add("L" + depth + " · " + name + " ← " + (deps.isEmpty() ? "源表" : join(deps, " + ")));
        }
        JSONObject out = new JSONObject();
        out.put("total", Integer.valueOf(items.size()));
        out.put("probe", Boolean.valueOf(probe));
        out.put("models", items);
        JSONArray dags = new JSONArray();
        dags.addAll(dagLines);
        out.put("dagLines", dags);
        out.put("fullCount", Integer.valueOf(fullCount));
        out.put("incrementalCount", Integer.valueOf(incrementalCount));
        out.put("scd2Count", Integer.valueOf(scd2Count));
        out.put("compiledCount", Integer.valueOf(compiledCount));
        out.put("failedCount", Integer.valueOf(failedCount));
        out.put("maxDepth", Integer.valueOf(maxDepth));
        out.put("scd2FreshCount", Integer.valueOf(scd2FreshCount));
        out.put("scd2SyncCount", Integer.valueOf(scd2SyncCount));
        out.put("scd2RebuildCount", Integer.valueOf(scd2RebuildCount));
        out.put("scd2UnknownCount", Integer.valueOf(scd2UnknownCount));
        JSONArray noteArr = new JSONArray();
        noteArr.addAll(allNotes);
        out.put("notes", noteArr);
        out.put("summaryLine", formatPreviewLine(out));
        return out;
    }

    /**
     * 预览播报行（纯函数，可单测）：「执行计划 2 模型 · FULL 2 · INCREMENTAL 0 · SCD2 0 · 编译 2/2 · 最大层级 2」；
     * 编译失败追加「· 编译失败 n」；含 SCD2 模型追加「· SCD2 预测 fresh a · sync b · rebuild c」（未定 > 0 追加
     * 「· 未定 u」）；空计划 → 「执行计划：尚无登记模型（请先登记模型）」。
     */
    public static String formatPreviewLine(JSONObject preview) {
        JSONObject p = preview == null ? new JSONObject() : preview;
        int total = p.getIntValue("total");
        if (total <= 0) {
            return "执行计划：尚无登记模型（请先登记模型）";
        }
        StringBuilder sb = new StringBuilder();
        sb.append("执行计划 ").append(total).append(" 模型")
                .append(" · FULL ").append(p.getIntValue("fullCount"))
                .append(" · INCREMENTAL ").append(p.getIntValue("incrementalCount"))
                .append(" · SCD2 ").append(p.getIntValue("scd2Count"))
                .append(" · 编译 ").append(p.getIntValue("compiledCount")).append("/").append(total)
                .append(" · 最大层级 ").append(p.getIntValue("maxDepth"));
        if (p.getIntValue("failedCount") > 0) {
            sb.append(" · 编译失败 ").append(p.getIntValue("failedCount"));
        }
        if (p.getIntValue("scd2Count") > 0) {
            sb.append(" · SCD2 预测 fresh ").append(p.getIntValue("scd2FreshCount"))
                    .append(" · sync ").append(p.getIntValue("scd2SyncCount"))
                    .append(" · rebuild ").append(p.getIntValue("scd2RebuildCount"));
            if (p.getIntValue("scd2UnknownCount") > 0) {
                sb.append(" · 未定 ").append(p.getIntValue("scd2UnknownCount"));
            }
        }
        return sb.toString();
    }

    /** JSONArray → 去空 trim 字符串列表 */
    private static List<String> stringList(JSONArray arr) {
        List<String> out = new ArrayList<String>();
        if (arr == null) {
            return out;
        }
        for (int i = 0; i < arr.size(); i++) {
            Object v = arr.get(i);
            if (v != null && !String.valueOf(v).trim().isEmpty()) {
                out.add(String.valueOf(v).trim());
            }
        }
        return out;
    }

    private static String safe(String raw) {
        return raw == null ? "" : raw.trim();
    }

    private static String join(List<String> list, String sep) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < list.size(); i++) {
            if (i > 0) {
                sb.append(sep);
            }
            sb.append(list.get(i));
        }
        return sb.toString();
    }
}
