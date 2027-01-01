/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.biz.warehouse;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import org.apache.commons.io.FileUtils;
import org.dbdatasync.biz.scd.Scd2BuildService;
import org.dbdatasync.biz.scd.Scd2SyncService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import javax.annotation.Resource;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Wave213：SCD2 物化选项服务（数仓方向 F——DWD 层 SCD2 物化选项与拉链引擎对接）。
 *
 * <p>物化选项 = DWD 层模型的拉链物化声明（源表 / 目标拉链表 dwd_ 前缀 / 连接器 / 业务主键列 /
 * 策略 fresh·rebuild·sync / 可选 SQL 模型 config 块）；save 落盘 warehouse-scd2-materials.json
 * （原子写——先删目标再 move；模型名唯一忽略大小写 upsert）；plan 只读生成拉链引擎调用计划
 * （Scd2BuildService.build / Scd2SyncService.sync 入参 + DDL 骨架 + SQL 模型编译预览）；
 * execute 调用既有拉链引擎执行物化并落盘执行历史 warehouse-scd2-material-runs.json（环形 50 条）。</p>
 *
 * @author DBDataSync
 * @version 2.2.1
 * @date 2027-01-02
 */
@Service("scd2MaterialService")
public class Scd2MaterialService {

    private final Logger logger = LoggerFactory.getLogger(getClass());

    /** 物化选项落盘文件 */
    private static final File STORE = new File("/datasync/run-wave32/data/warehouse-scd2-materials.json");

    /** 物化执行历史落盘文件 */
    private static final File RUN_STORE = new File("/datasync/run-wave32/data/warehouse-scd2-material-runs.json");

    /** 选项字段清单（落盘合并与回退用） */
    private static final String[] OPTION_FIELDS = {
            "modelName", "layerCode", "targetTable", "sourceTable",
            "sourceConnectorId", "sourceDatabase", "sourceSchema",
            "targetConnectorId", "targetDatabase", "targetSchema",
            "strategy", "connectorType", "modelSql", "incrementalWhere"
    };

    @Resource
    private Scd2BuildService scd2BuildService;

    @Resource
    private Scd2SyncService scd2SyncService;

    @Resource
    private SqlModelService sqlModelService;

    /**
     * 保存 SCD2 物化选项（写，upsert by 模型名忽略大小写）：modelName + targetTable( dwd_ 前缀 ) +
     * sourceTable + sourceConnectorId + targetConnectorId 必填；modelSql 的 config 块提供缺省
     * （target_table / source_table / scd2_strategy / unique_key）。
     */
    public synchronized JSONObject save(Map<String, String> params) {
        Map<String, String> option = normalizeOption(params);
        String modelName = trimToNull(option.get("modelName"));
        if (modelName == null) {
            throw new IllegalArgumentException("模型名不能为空");
        }
        String strategy = Scd2MaterialRegistry.normalizeStrategy(option.get("strategy"));
        List<String> keys = Scd2MaterialRegistry.parseKeyColumns(option.get("keyColumns"));
        String error = Scd2MaterialRegistry.validateOption(option.get("layerCode"),
                trim(option.get("targetTable")), trim(option.get("sourceTable")),
                trim(option.get("sourceConnectorId")), trim(option.get("targetConnectorId")),
                strategy, keys);
        if (!error.isEmpty()) {
            throw new IllegalArgumentException(error);
        }
        List<JSONObject> materials = loadMaterials();
        JSONObject entry = null;
        String id = trimToNull(params.get("id"));
        if (id != null) {
            for (JSONObject m : materials) {
                if (id.equals(m.getString("id"))) {
                    entry = m;
                    break;
                }
            }
        } else {
            for (JSONObject m : materials) {
                if (modelName.equalsIgnoreCase(trim(m.getString("modelName")))) {
                    entry = m;
                    break;
                }
            }
        }
        if (entry == null) {
            entry = new JSONObject();
            entry.put("id", UUID.randomUUID().toString());
            entry.put("createTime", System.currentTimeMillis());
            materials.add(entry);
        }
        entry.put("modelName", modelName);
        entry.put("layerCode", "DWD");
        entry.put("materialized", Scd2MaterialRegistry.MAT_SCD2);
        entry.put("targetTable", trim(option.get("targetTable")));
        entry.put("sourceTable", trim(option.get("sourceTable")));
        entry.put("sourceConnectorId", trim(option.get("sourceConnectorId")));
        entry.put("sourceDatabase", trimOrEmpty(option.get("sourceDatabase")));
        entry.put("sourceSchema", trimOrEmpty(option.get("sourceSchema")));
        entry.put("targetConnectorId", trim(option.get("targetConnectorId")));
        entry.put("targetDatabase", trimOrEmpty(option.get("targetDatabase")));
        entry.put("targetSchema", trimOrEmpty(option.get("targetSchema")));
        entry.put("keyColumns", keys);
        entry.put("strategy", strategy);
        entry.put("connectorType", trimOrEmpty(option.get("connectorType")));
        entry.put("modelSql", trimOrEmpty(option.get("modelSql")));
        entry.put("updateTime", System.currentTimeMillis());
        persistMaterials(materials);
        return entry;
    }

    /**
     * 物化选项目录（只读）：strategy / keyword 可选过滤 + 汇总（total + byStrategy）。
     */
    public JSONObject list(Map<String, String> params) {
        String strategy = trimToNull(params == null ? null : params.get("strategy"));
        String keyword = trimToNull(params == null ? null : params.get("keyword"));
        List<JSONObject> all = loadMaterials();
        List<JSONObject> matched = new ArrayList<>();
        String lower = keyword == null ? "" : keyword.toLowerCase(Locale.ROOT);
        for (JSONObject m : all) {
            if (strategy != null && !strategy.equalsIgnoreCase(trim(m.getString("strategy")))) {
                continue;
            }
            if (!lower.isEmpty()) {
                String blob = (trim(m.getString("modelName")) + " " + trim(m.getString("targetTable"))
                        + " " + trim(m.getString("sourceTable"))).toLowerCase(Locale.ROOT);
                if (!blob.contains(lower)) {
                    continue;
                }
            }
            matched.add(m);
        }
        JSONObject out = Scd2MaterialRegistry.summarize(matched);
        out.put("materials", matched);
        out.put("strategies", Scd2MaterialRegistry.SCD2_STRATEGIES);
        return out;
    }

    /** 物化选项删除（写，by id） */
    public synchronized JSONObject remove(String id) {
        if (id == null || id.trim().isEmpty()) {
            throw new IllegalArgumentException("物化选项 ID 不能为空");
        }
        List<JSONObject> materials = loadMaterials();
        boolean removed = materials.removeIf(m -> id.equals(m.getString("id")));
        if (!removed) {
            throw new IllegalArgumentException("物化选项不存在: " + id);
        }
        persistMaterials(materials);
        JSONObject out = new JSONObject();
        out.put("removed", id);
        out.put("total", materials.size());
        return out;
    }

    /**
     * 物化计划（只读）：选项（已落盘条目可缺省回退 + 显式参数覆盖 + SQL 模型 config 缺省）→
     * 拉链引擎调用计划（scd2Params / DDL 骨架 / 策略提示）；带 modelSql 时追加编译预览
     * （config 剥离 → ref 解析 → 依赖/环校验）。
     */
    public JSONObject plan(Map<String, String> params) {
        Map<String, String> option = mergeOption(params);
        JSONObject plan = Scd2MaterialRegistry.buildPlan(option);
        String modelSql = trimToNull(option.get("modelSql"));
        if (modelSql != null) {
            Map<String, String> compileParams = new LinkedHashMap<>();
            compileParams.put("modelSql", Scd2MaterialRegistry.stripConfig(modelSql));
            String incrementalWhere = trimToNull(option.get("incrementalWhere"));
            if (incrementalWhere != null) {
                compileParams.put("incrementalWhere", incrementalWhere);
            }
            JSONObject compiled = sqlModelService.compilePreview(compileParams);
            plan.put("compiledSql", compiled.get("compiledSql"));
            plan.put("refs", compiled.get("refs"));
            plan.put("cycleFree", compiled.get("cycleFree"));
        }
        return plan;
    }

    /**
     * SCD2 物化执行（写——调用既有拉链引擎）：fresh/rebuild → Scd2BuildService.build；
     * sync → Scd2SyncService.sync；执行摘要落盘历史（环形保留 50 条）。
     */
    public synchronized JSONObject execute(Map<String, String> params) {
        Map<String, String> option = mergeOption(params);
        JSONObject plan = Scd2MaterialRegistry.buildPlan(option);
        String strategy = plan.getString("strategy");
        String engine = plan.getString("engine");
        JSONObject scd2ParamsJson = plan.getJSONObject("scd2Params");
        Map<String, String> engineParams = new LinkedHashMap<>();
        for (String key : scd2ParamsJson.keySet()) {
            Object value = scd2ParamsJson.get(key);
            engineParams.put(key, value == null ? "" : String.valueOf(value));
        }
        long start = System.currentTimeMillis();
        JSONObject result;
        if (Scd2MaterialRegistry.STRATEGY_SYNC.equals(strategy)) {
            result = scd2SyncService.sync(engineParams);
        } else {
            result = scd2BuildService.build(engineParams);
        }
        long duration = System.currentTimeMillis() - start;
        JSONObject run = new JSONObject();
        run.put("runId", UUID.randomUUID().toString());
        run.put("executedAt", System.currentTimeMillis());
        run.put("modelName", plan.getString("modelName"));
        run.put("targetTable", trim(option.get("targetTable")));
        run.put("sourceTable", trim(option.get("sourceTable")));
        run.put("strategy", strategy);
        run.put("engine", engine);
        run.put("sourceConnectorId", trim(option.get("sourceConnectorId")));
        run.put("targetConnectorId", trim(option.get("targetConnectorId")));
        run.put("keyColumns", plan.get("keyColumns"));
        run.put("durationMs", duration);
        if (Scd2MaterialRegistry.STRATEGY_SYNC.equals(strategy)) {
            run.put("newCount", result.get("newCount"));
            run.put("changedCount", result.get("changedCount"));
            run.put("removedCount", result.get("removedCount"));
            run.put("closedCount", result.get("closedCount"));
            run.put("openedCount", result.get("openedCount"));
        } else {
            run.put("insertRows", result.get("insertRows"));
            run.put("rebuild", result.get("rebuild"));
        }
        run.put("resultColumns", result.get("columns"));
        run.put("result", result);
        List<JSONObject> merged = Scd2MaterialRegistry.mergeRuns(loadRuns(), run,
                Scd2MaterialRegistry.MAX_HISTORY);
        persistRuns(merged);
        return run;
    }

    /**
     * 物化执行历史（只读）：新 → 旧；modelName 可选过滤（忽略大小写）；limit 缺省 20 / 上限 50。
     */
    public JSONObject history(Map<String, String> params) {
        String modelName = trimToNull(params == null ? null : params.get("modelName"));
        Integer limit = parseInt(params == null ? null : params.get("limit"));
        List<JSONObject> all = loadRuns();
        List<JSONObject> runs = Scd2MaterialRegistry.filterRuns(all, modelName, limit);
        JSONObject out = new JSONObject();
        out.put("total", Scd2MaterialRegistry.countRuns(all));
        out.put("runs", runs);
        out.put("latest", all.isEmpty() ? null : all.get(all.size() - 1));
        return out;
    }

    /**
     * 选项合并（plan/execute 共用）：已落盘条目（按 id 或模型名忽略大小写定位）作缺省 →
     * 显式参数覆盖 → normalizeOption（SQL 模型 config 缺省 + 层码缺省 DWD + 物化声明检查）。
     */
    private Map<String, String> mergeOption(Map<String, String> params) {
        Map<String, String> merged = new LinkedHashMap<>();
        Map<String, String> safeParams = params == null ? new LinkedHashMap<String, String>() : params;
        String id = trimToNull(safeParams.get("id"));
        String modelName = trimToNull(safeParams.get("modelName"));
        JSONObject saved = null;
        for (JSONObject m : loadMaterials()) {
            if (id != null && id.equals(m.getString("id"))) {
                saved = m;
                break;
            }
            if (saved == null && id == null && modelName != null
                    && modelName.equalsIgnoreCase(trim(m.getString("modelName")))) {
                saved = m;
            }
        }
        if (saved != null) {
            for (String field : OPTION_FIELDS) {
                String value = saved.getString(field);
                if (value != null && !value.trim().isEmpty()) {
                    merged.put(field, value);
                }
            }
            JSONArray keys = saved.getJSONArray("keyColumns");
            if (keys != null && !keys.isEmpty()) {
                merged.put("keyColumns", String.join(",", keys.toJavaList(String.class)));
            }
        }
        for (Map.Entry<String, String> e : safeParams.entrySet()) {
            if (e.getValue() != null && !e.getValue().trim().isEmpty()) {
                merged.put(e.getKey(), e.getValue());
            }
        }
        return normalizeOption(merged);
    }

    /**
     * 选项归一：SQL 模型 config 块提供缺省（target_table / source_table / scd2_strategy / unique_key /
     * materialized，显式参数优先）；层码缺省 DWD；config 明确声明非 SCD2 物化时拒绝。
     */
    private Map<String, String> normalizeOption(Map<String, String> params) {
        Map<String, String> out = new LinkedHashMap<>();
        if (params != null) {
            for (Map.Entry<String, String> e : params.entrySet()) {
                if (e.getValue() != null) {
                    out.put(e.getKey(), e.getValue());
                }
            }
        }
        Map<String, String> cfg = Scd2MaterialRegistry.parseConfig(out.get("modelSql"));
        fillIfEmpty(out, "targetTable", cfg.get("target_table"));
        fillIfEmpty(out, "sourceTable", cfg.get("source_table"));
        fillIfEmpty(out, "strategy", cfg.get("scd2_strategy"));
        fillIfEmpty(out, "keyColumns", cfg.get("unique_key"));
        String layer = trimToNull(out.get("layerCode"));
        if (layer == null) {
            out.put("layerCode", "DWD");
        }
        String materialized = trimToNull(cfg.get("materialized"));
        if (materialized != null && !Scd2MaterialRegistry.MAT_SCD2.equals(
                Scd2MaterialRegistry.normalizeMaterialization(materialized))) {
            throw new IllegalArgumentException("SQL 模型 config 物化策略为 " + materialized
                    + "，非 SCD2——请使用 FULL/INCREMENTAL SQL 建模或声明 materialized='scd2'");
        }
        return out;
    }

    private static void fillIfEmpty(Map<String, String> out, String key, String fallback) {
        String cur = out.get(key);
        if ((cur == null || cur.trim().isEmpty()) && fallback != null && !fallback.trim().isEmpty()) {
            out.put(key, fallback);
        }
    }

    /** 读物化选项（空文件容错） */
    private List<JSONObject> loadMaterials() {
        return loadList(STORE, "materials");
    }

    /** 读执行历史（空文件容错） */
    private List<JSONObject> loadRuns() {
        return loadList(RUN_STORE, "runs");
    }

    private List<JSONObject> loadList(File store, String arrayKey) {
        try {
            if (!store.exists() || store.length() == 0) {
                return new ArrayList<>();
            }
            JSONObject root = JSON.parseObject(FileUtils.readFileToString(store, StandardCharsets.UTF_8));
            JSONArray arr = root == null ? null : root.getJSONArray(arrayKey);
            List<JSONObject> out = new ArrayList<>();
            if (arr != null) {
                for (int i = 0; i < arr.size(); i++) {
                    out.add(arr.getJSONObject(i));
                }
            }
            return out;
        } catch (Exception e) {
            logger.warn("SCD2 物化数据读取失败（回退空）: {}", e.getMessage());
            return new ArrayList<>();
        }
    }

    private void persistMaterials(List<JSONObject> materials) {
        persistList(STORE, "materials", materials, "SCD2 物化选项保存失败");
    }

    private void persistRuns(List<JSONObject> runs) {
        persistList(RUN_STORE, "runs", runs, "SCD2 物化执行历史保存失败");
    }

    /** 持久化（原子写——先删目标再 move，模式与 Wave209/210 落盘一致） */
    private void persistList(File store, String arrayKey, List<JSONObject> list, String errorPrefix) {
        try {
            store.getParentFile().mkdirs();
            JSONObject root = new JSONObject();
            root.put(arrayKey, list);
            File tmp = new File(store.getAbsolutePath() + ".tmp");
            FileUtils.writeStringToFile(tmp, root.toJSONString(), StandardCharsets.UTF_8);
            if (store.exists()) {
                FileUtils.deleteQuietly(store);
            }
            FileUtils.moveFile(tmp, store);
        } catch (Exception e) {
            throw new IllegalArgumentException(errorPrefix + ": " + e.getMessage());
        }
    }

    private static Integer parseInt(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return null;
        }
        try {
            return Integer.parseInt(raw.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String trimToNull(String raw) {
        if (raw == null) {
            return null;
        }
        String t = raw.trim();
        return t.isEmpty() ? null : t;
    }

    private static String trimOrEmpty(String raw) {
        return raw == null ? "" : raw.trim();
    }

    private static String trim(String raw) {
        return raw == null ? "" : raw.trim();
    }
}
