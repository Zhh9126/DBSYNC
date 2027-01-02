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
import org.dbdatasync.connector.base.ConnectorFactory;
import org.dbdatasync.parser.ProfileComponent;
import org.dbdatasync.parser.util.ConnectorServiceContextUtil;
import org.dbdatasync.sdk.connector.ConnectorInstance;
import org.dbdatasync.sdk.connector.DefaultConnectorServiceContext;
import org.dbdatasync.sdk.connector.database.DatabaseConnectorInstance;
import org.dbdatasync.sdk.model.ConnectorConfig;
import org.dbdatasync.sdk.spi.ConnectorService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import javax.annotation.Resource;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Wave223：SQL 建模调度执行服务（数仓方向 C 收口——模型 DAG 调度执行）。
 *
 * <p>模型登记落盘 warehouse-sql-models.json（modelName / layerCode / targetTable / connectorId /
 * modelSql / incrementalWhere——按模型名忽略大小写 upsert）；调度配置与轮次历史落盘
 * warehouse-sql-schedule.json（enabled / intervalMinutes / targetModels / lastRunAt / roundSeq /
 * rounds 环形 20 轮——原子写）；run 按 ref 依赖拓扑顺序编译（SqlModelCompiler）并在模型指定
 * 连接器上执行物化（FULL = DROP + CTAS，INCREMENTAL = INSERT INTO），上游失败下游跳过；
 * 定时触发由 SqlModelScheduleScheduler 调用 pollTick。</p>
 *
 * @author DBDataSync
 * @version 2.2.2
 * @date 2027-01-02
 */
@Service("sqlModelScheduleService")
public class SqlModelScheduleService {

    private final Logger logger = LoggerFactory.getLogger(getClass());

    /** SQL 建模模型登记落盘文件 */
    private static final File MODEL_STORE = new File("/datasync/run-wave32/data/warehouse-sql-models.json");

    /** SQL 建模调度配置与轮次历史落盘文件 */
    private static final File SCHEDULE_STORE = new File("/datasync/run-wave32/data/warehouse-sql-schedule.json");

    /** Wave225：列级血缘快照落盘文件 */
    private static final File LINEAGE_SNAPSHOT_STORE = new File("/datasync/run-wave32/data/warehouse-column-lineage.json");

    @Resource
    private ProfileComponent profileComponent;

    @Resource
    private ConnectorFactory connectorFactory;

    @Resource
    private Scd2BuildService scd2BuildService;

    @Resource
    private Scd2SyncService scd2SyncService;

    /**
     * 模型登记（写，upsert by 模型名忽略大小写）：模型名 + 层码（ODS/DWD/DWS/ADS）+ 目标表
     * （须符合层命名规范）+ 连接器 + 模型 SQL（SELECT/WITH，可含 {{ ref('模型名') }} 占位）。
     */
    public synchronized JSONObject saveModel(Map<String, String> params) {
        Map<String, String> p = params == null ? new LinkedHashMap<String, String>() : params;
        String modelName = trimToNull(p.get("modelName"));
        String layerCode = trimToNull(p.get("layerCode"));
        String targetTable = trimToNull(p.get("targetTable"));
        String connectorId = trimToNull(p.get("connectorId"));
        String modelSql = trimToNull(p.get("modelSql"));
        String error = SqlModelScheduleRegistry.validateModel(modelName, layerCode, targetTable, connectorId, modelSql);
        if (!error.isEmpty()) {
            throw new IllegalArgumentException(error);
        }
        assertConnectorExists(connectorId);
        String materialization = Scd2MaterialRegistry.resolveMaterialization(modelSql, p.get("materialization"));
        List<String> scd2Keys = new ArrayList<>();
        String scd2Strategy = null;
        if (Scd2MaterialRegistry.MAT_SCD2.equals(materialization)) {
            scd2Keys = Scd2ScheduleBridgeRegistry.resolveKeyColumns(modelSql, p.get("keyColumns"));
            String scd2Error = Scd2ScheduleBridgeRegistry.validateScd2Model(
                    WarehouseLayerRegistry.normalizeLayerCode(layerCode), targetTable, scd2Keys);
            if (!scd2Error.isEmpty()) {
                throw new IllegalArgumentException(scd2Error);
            }
            scd2Strategy = Scd2ScheduleBridgeRegistry.resolveStrategy(modelSql, p.get("scd2Strategy"));
        }
        List<JSONObject> models = loadModels();
        JSONObject entry = null;
        for (JSONObject m : models) {
            String name = trimToNull(m.getString("modelName"));
            if (name != null && name.equalsIgnoreCase(modelName)) {
                entry = m;
                break;
            }
        }
        long now = System.currentTimeMillis();
        if (entry == null) {
            entry = new JSONObject();
            entry.put("id", UUID.randomUUID().toString());
            entry.put("createTime", Long.valueOf(now));
            models.add(entry);
        }
        String stripped = Scd2MaterialRegistry.stripConfig(modelSql);
        entry.put("modelName", modelName);
        entry.put("layerCode", WarehouseLayerRegistry.normalizeLayerCode(layerCode));
        entry.put("targetTable", targetTable);
        entry.put("connectorId", connectorId);
        entry.put("modelSql", modelSql);
        entry.put("incrementalWhere", trimOrEmpty(p.get("incrementalWhere")));
        entry.put("description", trimOrEmpty(p.get("description")));
        entry.put("refs", SqlModelCompiler.extractRefs(stripped));
        entry.put("materialization", materialization);
        JSONArray scd2KeyArr = new JSONArray();
        scd2KeyArr.addAll(scd2Keys);
        entry.put("keyColumns", scd2KeyArr);
        if (scd2Strategy != null) {
            entry.put("scd2Strategy", scd2Strategy);
        } else {
            entry.remove("scd2Strategy");
        }
        entry.put("updateTime", Long.valueOf(now));
        persistModels(models);
        return entry;
    }

    /**
     * 模型登记列表（只读）：keyword（模型名 / 目标表模糊）可选过滤；返回 total / models + 调度摘要行。
     */
    /**
     * 列级血缘（只读——Wave224）：对登记模型的 SQL 做启发式列级解析（目标列 → 源列集合）。
     * modelName 可选（忽略大小写精确匹配——缺省全部模型）；启发式边界见 ColumnLineageRegistry。
     */
    public JSONObject columnLineage(Map<String, String> params) {
        String want = params == null ? null : params.get("modelName");
        String wantName = want == null ? "" : want.trim();
        List<JSONObject> models = loadModels();
        java.util.List<JSONObject> lineages = new java.util.ArrayList<>();
        int unresolvedTotal = 0;
        for (JSONObject m : models) {
            if (m == null) {
                continue;
            }
            String name = m.getString("modelName");
            if (!wantName.isEmpty() && name != null && !wantName.equalsIgnoreCase(name.trim())) {
                continue;
            }
            JSONObject lineage = ColumnLineageRegistry.buildColumnLineage(
                    m.getString("modelName"), m.getString("targetTable"), m.getString("modelSql"));
            lineages.add(lineage);
            unresolvedTotal += lineage.getJSONArray("unresolved") == null ? 0 : lineage.getJSONArray("unresolved").size();
        }
        JSONObject out = new JSONObject();
        out.put("lineages", lineages);
        out.put("total", lineages.size());
        out.put("unresolvedTotal", unresolvedTotal);
        return out;
    }

    /**
     * 列级血缘影响分析（只读——Wave225）：sourceModel 必填（模型名或血缘图中的上游表名）；
     * sourceColumn 可选（缺省 * = 整表）。返回受影响下游列（直接/间接 + 路径链）+ 血缘图摘要 + 播报行。
     */
    public JSONObject columnLineageImpact(Map<String, String> params) {
        String sourceModel = params == null ? null : params.get("sourceModel");
        String sourceColumn = params == null ? null : params.get("sourceColumn");
        List<JSONObject> lineages = currentLineages();
        JSONObject impact = ColumnLineageImpactRegistry.impactOf(lineages, sourceModel, sourceColumn);
        JSONObject graph = ColumnLineageImpactRegistry.buildGraph(lineages);
        JSONObject out = new JSONObject();
        out.putAll(impact);
        out.put("modelCount", Integer.valueOf(lineages.size()));
        out.put("graphNodeCount", graph.get("nodeCount"));
        out.put("graphEdgeCount", graph.get("edgeCount"));
        out.put("graph", graph);
        return out;
    }

    /**
     * 列级血缘图示（只读——Wave226）：当前登记模型列级血缘图 → 分层布局 + （可选）影响高亮 + SVG 渲染。
     * sourceModel 可选（填写则按 Wave225 影响分析规则高亮源节点与受影响节点；非法源模型拒绝）；
     * sourceColumn 可选（缺省 * 整表通配）。
     */
    public JSONObject columnLineageGraph(Map<String, String> params) {
        String sourceModel = params == null ? null : params.get("sourceModel");
        String sourceColumn = params == null ? null : params.get("sourceColumn");
        List<JSONObject> lineages = currentLineages();
        JSONObject graph = ColumnLineageImpactRegistry.buildGraph(lineages);
        JSONObject layout = ColumnLineageGraphRegistry.layout(graph);
        String source = "";
        boolean highlighted = false;
        if (sourceModel != null && !sourceModel.trim().isEmpty()) {
            JSONObject impact = ColumnLineageImpactRegistry.impactOf(lineages, sourceModel, sourceColumn);
            layout = ColumnLineageGraphRegistry.markHighlights(layout, impact);
            source = impact.getString("source");
            highlighted = true;
        }
        String svg = ColumnLineageGraphRegistry.renderSvg(layout);
        JSONObject out = new JSONObject();
        out.put("modelCount", Integer.valueOf(lineages.size()));
        out.put("nodeCount", layout.get("nodeCount"));
        out.put("edgeCount", layout.get("edgeCount"));
        out.put("layerCount", layout.get("layerCount"));
        out.put("width", layout.get("width"));
        out.put("height", layout.get("height"));
        out.put("highlighted", Boolean.valueOf(highlighted));
        out.put("source", source);
        out.put("sourceCount", layout.get("sourceCount"));
        out.put("highlightCount", layout.get("highlightCount"));
        out.put("svg", svg);
        out.put("layout", layout);
        out.put("summaryLine", ColumnLineageGraphRegistry.formatDiagramLine(layout));
        return out;
    }

    /**
     * 血缘快照保存（写——Wave225）：当前登记模型的列级血缘解析结果落盘
     * warehouse-column-lineage.json（原子写：先删目标再 move）。
     */
    public synchronized JSONObject lineageSnapshotSave() {
        JSONObject snapshot = ColumnLineageImpactRegistry.buildSnapshot(
                currentLineages(), System.currentTimeMillis());
        persistJson(LINEAGE_SNAPSHOT_STORE, snapshot, "列级血缘快照保存失败");
        JSONObject out = new JSONObject();
        out.put("saved", Boolean.TRUE);
        out.put("savedAt", snapshot.get("savedAt"));
        out.put("savedAtText", snapshot.getString("savedAtText"));
        out.put("modelCount", snapshot.get("modelCount"));
        out.put("columnCount", snapshot.get("columnCount"));
        out.put("unresolvedTotal", snapshot.get("unresolvedTotal"));
        out.put("summaryLine", "列级血缘快照已保存（" + snapshot.getString("savedAtText")
                + "）：模型 " + snapshot.get("modelCount") + " 个 · 列 " + snapshot.get("columnCount")
                + " · 未解析 " + snapshot.get("unresolvedTotal"));
        return out;
    }

    /**
     * 血缘快照与比对（只读——Wave225）：读取落盘快照与当前登记模型列级血缘对比
     * （新增 / 删除 / 变更 / 未变）+ 播报行；无快照时返回 exists=false + 首次快照对比行。
     */
    public JSONObject lineageSnapshot() {
        List<JSONObject> lineages = currentLineages();
        JSONObject saved = loadJson(LINEAGE_SNAPSHOT_STORE);
        boolean exists = saved != null;
        long savedAt = exists ? saved.getLongValue("savedAt") : 0L;
        List<JSONObject> prev = new ArrayList<>();
        if (exists) {
            JSONArray arr = saved.getJSONArray("lineages");
            if (arr != null) {
                for (int i = 0; i < arr.size(); i++) {
                    JSONObject item = arr.getJSONObject(i);
                    if (item != null) {
                        prev.add(item);
                    }
                }
            }
        }
        JSONObject diff = ColumnLineageImpactRegistry.diffSnapshots(prev, lineages, savedAt);
        diff.put("exists", Boolean.valueOf(exists));
        JSONObject out = new JSONObject();
        out.put("exists", Boolean.valueOf(exists));
        out.put("savedAt", Long.valueOf(savedAt));
        out.put("savedAtText", ColumnLineageImpactRegistry.formatTime(savedAt));
        out.put("snapshotModelCount", exists ? Integer.valueOf(prev.size()) : Integer.valueOf(0));
        out.put("currentModelCount", Integer.valueOf(lineages.size()));
        out.put("diff", diff);
        out.put("summaryLine", diff.getString("summaryLine"));
        return out;
    }

    /** 当前登记模型的列级血缘解析（Wave225 复用——逐模型 ColumnLineageRegistry.buildColumnLineage） */
    private List<JSONObject> currentLineages() {
        List<JSONObject> lineages = new ArrayList<>();
        for (JSONObject m : loadModels()) {
            if (m == null) {
                continue;
            }
            lineages.add(ColumnLineageRegistry.buildColumnLineage(
                    m.getString("modelName"), m.getString("targetTable"), m.getString("modelSql")));
        }
        return lineages;
    }

    /** 通用 JSON 落盘（原子写：先删目标再 move） */
    private void persistJson(File store, JSONObject root, String errorPrefix) {
        try {
            store.getParentFile().mkdirs();
            File tmp = new File(store.getAbsolutePath() + ".tmp");
            FileUtils.writeStringToFile(tmp, root.toJSONString(), StandardCharsets.UTF_8);
            if (store.exists()) {
                FileUtils.deleteQuietly(store);
            }
            FileUtils.moveFile(tmp, store);
        } catch (Exception e) {
            throw new IllegalStateException(errorPrefix + ": " + e.getMessage());
        }
    }

    /** 通用 JSON 读取（不存在 / 解析失败返回 null） */
    private JSONObject loadJson(File store) {
        try {
            if (!store.exists() || store.length() == 0) {
                return null;
            }
            return JSON.parseObject(FileUtils.readFileToString(store, StandardCharsets.UTF_8));
        } catch (Exception e) {
            logger.warn("JSON 落盘读取失败（回退空）: {} - {}", store.getName(), e.getMessage());
            return null;
        }
    }

    public JSONObject listModels(Map<String, String> params) {
        String keyword = trimToNull(params == null ? null : params.get("keyword"));
        String lower = keyword == null ? "" : keyword.toLowerCase(Locale.ROOT);
        List<JSONObject> matched = new ArrayList<>();
        for (JSONObject m : loadModels()) {
            if (m == null) {
                continue;
            }
            if (!lower.isEmpty()) {
                String blob = (trim(m.getString("modelName")) + " " + trim(m.getString("targetTable"))
                        + " " + trim(m.getString("description"))).toLowerCase(Locale.ROOT);
                if (!blob.contains(lower)) {
                    continue;
                }
            }
            matched.add(m);
        }
        JSONObject scheduleRoot = loadScheduleRoot();
        JSONObject out = new JSONObject();
        out.put("total", Integer.valueOf(matched.size()));
        out.put("models", matched);
        out.put("layers", WarehouseLayerRegistry.layerCodes());
        out.put("summaryLine", SqlModelScheduleRegistry.formatScheduleLine(scheduleRoot, roundsOf(scheduleRoot)));
        return out;
    }

    /** 模型登记删除（写，by id） */
    public synchronized JSONObject removeModel(Map<String, String> params) {
        String id = trimToNull(params == null ? null : params.get("id"));
        if (id == null) {
            throw new IllegalArgumentException("模型 ID 不能为空");
        }
        List<JSONObject> models = loadModels();
        boolean removed = models.removeIf(m -> id.equals(m.getString("id")));
        if (!removed) {
            throw new IllegalArgumentException("模型不存在: " + id);
        }
        persistModels(models);
        JSONObject out = new JSONObject();
        out.put("removed", id);
        out.put("total", Integer.valueOf(models.size()));
        return out;
    }

    /**
     * 调度配置与最近轮次（只读）：enabled / intervalMinutes / targetModels / lastRunAt /
     * nextRunAt / due / rounds（新 → 旧）+ latestRound + modelCount + summaryLine。
     */
    public JSONObject schedule() {
        JSONObject root = loadScheduleRoot();
        int interval = root.getIntValue("intervalMinutes") <= 0
                ? SqlModelScheduleRegistry.DEFAULT_INTERVAL_MINUTES : root.getIntValue("intervalMinutes");
        long lastRunAt = root.getLongValue("lastRunAt");
        long now = System.currentTimeMillis();
        List<JSONObject> rounds = roundsOf(root);
        JSONObject out = new JSONObject();
        out.put("enabled", Boolean.valueOf(root.getBooleanValue("enabled")));
        out.put("intervalMinutes", Integer.valueOf(interval));
        out.put("targetModels", root.getJSONArray("targetModels") == null
                ? new JSONArray() : root.getJSONArray("targetModels"));
        out.put("lastRunAt", Long.valueOf(lastRunAt));
        out.put("updateTime", Long.valueOf(root.getLongValue("updateTime")));
        out.put("nextRunAt", Long.valueOf(SqlModelScheduleRegistry.nextRunAt(lastRunAt, interval)));
        out.put("due", Boolean.valueOf(SqlModelScheduleRegistry.isRunDue(now, lastRunAt, interval)));
        out.put("modelCount", Integer.valueOf(loadModels().size()));
        out.put("rounds", rounds);
        out.put("roundCount", Integer.valueOf(rounds.size()));
        out.put("latestRound", rounds.isEmpty() ? null : rounds.get(0));
        out.put("summaryLine", SqlModelScheduleRegistry.formatScheduleLine(out, rounds));
        return out;
    }

    /**
     * 保存调度配置（写）：enabled（缺省 false）/ intervalMinutes（缺省 60 · 1~1440）/
     * targetModels（空=全部；未知模型拒绝）。
     */
    public synchronized JSONObject scheduleSave(Map<String, String> params) {
        Map<String, String> p = params == null ? new LinkedHashMap<String, String>() : params;
        boolean enabled = SqlModelScheduleRegistry.normalizeEnabled(p.get("enabled"));
        int interval = SqlModelScheduleRegistry.normalizeIntervalMinutes(p.get("intervalMinutes"));
        List<String> targets = SqlModelScheduleRegistry.parseTargetModels(p.get("targetModels"));
        List<String> known = new ArrayList<>();
        for (JSONObject m : loadModels()) {
            String name = trimToNull(m == null ? null : m.getString("modelName"));
            if (name != null) {
                known.add(name.toLowerCase(Locale.ROOT));
            }
        }
        List<String> unknown = new ArrayList<>();
        for (String t : targets) {
            String key = t.toLowerCase(Locale.ROOT);
            if (!known.contains(key) && !unknown.contains(key)) {
                unknown.add(t);
            }
        }
        if (!unknown.isEmpty()) {
            throw new IllegalArgumentException("目标模型不存在（请先登记模型）: " + String.join(", ", unknown));
        }
        JSONObject root = loadScheduleRoot();
        root.put("enabled", Boolean.valueOf(enabled));
        root.put("intervalMinutes", Integer.valueOf(interval));
        JSONArray targetArr = new JSONArray();
        targetArr.addAll(targets);
        root.put("targetModels", targetArr);
        root.put("updateTime", Long.valueOf(System.currentTimeMillis()));
        persistSchedule(root);
        JSONObject out = new JSONObject();
        out.put("saved", Boolean.TRUE);
        out.put("enabled", Boolean.valueOf(enabled));
        out.put("intervalMinutes", Integer.valueOf(interval));
        out.put("targetModels", targetArr);
        out.put("nextRunAt", Long.valueOf(SqlModelScheduleRegistry.nextRunAt(root.getLongValue("lastRunAt"), interval)));
        out.put("summaryLine", SqlModelScheduleRegistry.formatScheduleLine(root, roundsOf(root)));
        return out;
    }

    /**
     * 轮次历史（只读）：onlyFailed 仅保留有失败或跳过的轮次 + limit（缺省 10 · 上限 50）。
     */
    public JSONObject scheduleRuns(Map<String, String> params) {
        Map<String, String> p = params == null ? new LinkedHashMap<String, String>() : params;
        String only = trimToNull(p.get("onlyFailed"));
        boolean onlyFailed = "true".equalsIgnoreCase(only) || "1".equals(only) || "yes".equalsIgnoreCase(only);
        int limit = parseLimit(p.get("limit"));
        JSONObject root = loadScheduleRoot();
        List<JSONObject> rounds = roundsOf(root);
        List<JSONObject> filtered = SqlModelScheduleRegistry.filterRounds(rounds, onlyFailed, limit);
        JSONObject out = new JSONObject();
        out.put("total", Integer.valueOf(rounds.size()));
        out.put("returned", Integer.valueOf(filtered.size()));
        out.put("onlyFailed", Boolean.valueOf(onlyFailed));
        out.put("rounds", filtered);
        out.put("summaryLine", SqlModelScheduleRegistry.formatScheduleLine(root, rounds));
        return out;
    }

    /**
     * 执行计划预览（只读——Wave238，方向 F2 收尾：不执行任何 DDL / DML 的 dry-run 预演）：
     * 目标模型过滤（参数 targetModels 覆盖 / 空取调度配置）→ 依赖闭包 + 拓扑排序（buildExecutionPlan）→
     * 逐模型编译预览 + 物化语句预览（FULL = DROP + CTAS · INCREMENTAL = INSERT INTO · SCD2 = 中间表 CTAS +
     * 拉链引擎入参）+ SCD2 策略预测（probe=true 缺省——对 auto 策略的 SCD2 模型探查目标拉链表存在性：
     * 存在 → sync · 不存在 → fresh；与 run 的 tableExists 口径一致）→ DAG 文本行 + 播报行。
     */
    public JSONObject planPreview(Map<String, String> params) {
        Map<String, String> p = params == null ? new LinkedHashMap<String, String>() : params;
        boolean probe = SqlModelPlanRegistry.normalizeProbe(p.get("probe"));
        JSONObject scheduleRoot = loadScheduleRoot();
        List<JSONObject> models = loadModels();
        String rawTargets = trimToNull(p.get("targetModels"));
        List<String> targets = rawTargets == null
                ? targetModelsOf(scheduleRoot)
                : SqlModelScheduleRegistry.parseTargetModels(rawTargets);
        List<JSONObject> plan = SqlModelScheduleRegistry.buildExecutionPlan(models, targets);
        Map<String, String> connectorTypes = new LinkedHashMap<>();
        Map<String, Boolean> targetExistsByKey = new LinkedHashMap<>();
        List<String> notes = new ArrayList<>();
        for (JSONObject item : plan) {
            String cid = trimOrEmpty(item.getString("connectorId"));
            String type = cid.isEmpty() ? "" : trimOrEmpty(connectorType(cid));
            connectorTypes.put(cid, type);
            if (!probe || !Scd2MaterialRegistry.MAT_SCD2.equals(item.getString("materialization"))) {
                continue;
            }
            String declared = item.getString("scd2Strategy");
            if (declared != null && !declared.trim().isEmpty()
                    && !Scd2ScheduleBridgeRegistry.STRATEGY_AUTO.equalsIgnoreCase(declared.trim())) {
                continue;
            }
            String table = trimOrEmpty(item.getString("targetTable"));
            String key = SqlModelPlanRegistry.probeKey(cid, table);
            if (key.isEmpty() || targetExistsByKey.containsKey(key)) {
                continue;
            }
            if (type.isEmpty()) {
                notes.add("连接器不可用（未找到或类型为空），跳过目标存在性探查: " + item.getString("modelName")
                        + "（连接器 " + cid + "）");
                continue;
            }
            targetExistsByKey.put(key, Boolean.valueOf(tableExists(cid, type, table)));
        }
        return SqlModelPlanRegistry.buildPreview(plan, models, connectorTypes, targetExistsByKey, probe, notes);
    }

    /**
     * 执行一轮（写——trigger=manual 手动 / schedule 定时）：目标模型过滤 → 依赖闭包 + 拓扑排序 →
     * 逐模型编译（ref 解析）+ 连接器物化执行（FULL = DROP + CTAS，INCREMENTAL = INSERT INTO）→
     * 上游失败下游跳过 → 轮次落盘（环形 20 轮）+ lastRunAt / roundSeq。
     */
    public synchronized JSONObject run(String trigger) {
        long startedAt = System.currentTimeMillis();
        JSONObject scheduleRoot = loadScheduleRoot();
        List<JSONObject> models = loadModels();
        List<JSONObject> plan = SqlModelScheduleRegistry.buildExecutionPlan(models, targetModelsOf(scheduleRoot));
        if (plan.isEmpty()) {
            throw new IllegalArgumentException("没有可执行的 SQL 模型（请先登记模型）");
        }
        Map<String, String> registry = new LinkedHashMap<>();
        Map<String, JSONObject> modelByLower = new LinkedHashMap<>();
        for (JSONObject m : models) {
            String name = trimToNull(m == null ? null : m.getString("modelName"));
            if (name == null) {
                continue;
            }
            registry.put(name, trim(m.getString("targetTable")));
            modelByLower.put(name.toLowerCase(Locale.ROOT), m);
        }
        Map<String, List<String>> depsOf = new LinkedHashMap<>();
        List<String> order = new ArrayList<>();
        for (JSONObject p : plan) {
            String name = p.getString("modelName");
            JSONArray refs = p.getJSONArray("refs");
            depsOf.put(name, refs == null ? new ArrayList<String>() : refs.toJavaList(String.class));
            order.add(name);
        }
        Set<String> failedLower = new HashSet<>();
        List<JSONObject> items = new ArrayList<>();
        for (JSONObject p : plan) {
            String name = p.getString("modelName");
            String targetTable = p.getString("targetTable");
            String materialization = p.getString("materialization");
            Set<String> blocked = SqlModelScheduleRegistry.blockedModels(order, depsOf, failedLower);
            if (blocked.contains(name.toLowerCase(Locale.ROOT))) {
                items.add(SqlModelScheduleRegistry.buildItemResult(name, SqlModelScheduleRegistry.STATUS_SKIPPED,
                        targetTable, materialization, 0L, null, blockedReason(name, depsOf, failedLower)));
                continue;
            }
            JSONObject model = modelByLower.get(name.toLowerCase(Locale.ROOT));
            long t0 = System.currentTimeMillis();
            try {
                String stripped = Scd2MaterialRegistry.stripConfig(model.getString("modelSql"));
                String compiled = SqlModelCompiler.compile(stripped, registry, trimToNull(model.getString("incrementalWhere")));
                if (!SqlModelScheduleRegistry.isSelectSql(compiled)) {
                    throw new IllegalArgumentException("编译后 SQL 非 SELECT / WITH 查询，拒绝执行");
                }
                String connectorId = p.getString("connectorId");
                String connectorType = connectorType(connectorId);
                if (Scd2MaterialRegistry.MAT_SCD2.equals(materialization)) {
                    JSONArray keyArr = p.getJSONArray("keyColumns");
                    List<String> keys = keyArr == null ? new ArrayList<String>() : keyArr.toJavaList(String.class);
                    JSONObject scd2 = executeScd2Materialize(connectorId, connectorType, targetTable, compiled,
                            keys, p.getString("scd2Strategy"));
                    JSONObject item = SqlModelScheduleRegistry.buildItemResult(name, SqlModelScheduleRegistry.STATUS_SUCCESS,
                            targetTable, materialization, System.currentTimeMillis() - t0,
                            Long.valueOf(scd2.getLongValue("rowCount")), "");
                    item.put("executedSql", "CREATE TABLE "
                            + Scd2ScheduleBridgeRegistry.quoteScd2Ident(connectorType, scd2.getString("stagingTable"))
                            + " AS " + compiled);
                    item.put("scd2Strategy", scd2.getString("declaredStrategy"));
                    item.put("effectiveStrategy", scd2.getString("effectiveStrategy"));
                    item.put("stagingTable", scd2.getString("stagingTable"));
                    item.put("scd2Summary", scd2.getString("summary"));
                    items.add(item);
                    continue;
                }
                List<String> statements = SqlModelScheduleRegistry.buildMaterializeStatements(
                        connectorType, targetTable, compiled, materialization);
                Long rowCount = executeMaterialize(connectorId, connectorType, statements, materialization, targetTable);
                JSONObject item = SqlModelScheduleRegistry.buildItemResult(name, SqlModelScheduleRegistry.STATUS_SUCCESS,
                        targetTable, materialization, System.currentTimeMillis() - t0, rowCount, "");
                item.put("executedSql", statements.get(statements.size() - 1));
                items.add(item);
            } catch (Exception e) {
                failedLower.add(name.toLowerCase(Locale.ROOT));
                logger.warn("SQL 建模模型执行失败（{}）: {}", name, e.getMessage());
                items.add(SqlModelScheduleRegistry.buildItemResult(name, SqlModelScheduleRegistry.STATUS_FAILED,
                        targetTable, materialization, System.currentTimeMillis() - t0, null, brief(e.getMessage())));
            }
        }
        long now = System.currentTimeMillis();
        int roundNo = scheduleRoot.getIntValue("roundSeq") + 1;
        JSONObject round = SqlModelScheduleRegistry.buildRunRound(items, now, now - startedAt);
        round.put("roundNo", Integer.valueOf(roundNo));
        round.put("trigger", trigger == null ? "manual" : trigger);
        List<JSONObject> merged = SqlModelScheduleRegistry.mergeRounds(roundsOf(scheduleRoot), round,
                SqlModelScheduleRegistry.MAX_ROUNDS);
        scheduleRoot.put("rounds", merged);
        scheduleRoot.put("lastRunAt", Long.valueOf(now));
        scheduleRoot.put("roundSeq", Integer.valueOf(roundNo));
        persistSchedule(scheduleRoot);
        JSONObject out = new JSONObject();
        out.put("round", round);
        out.put("roundNo", Integer.valueOf(roundNo));
        out.put("items", items);
        out.put("executedCount", Integer.valueOf(items.size()));
        out.put("successCount", round.get("successCount"));
        out.put("failedCount", round.get("failedCount"));
        out.put("skippedCount", round.get("skippedCount"));
        out.put("summaryLine", round.getString("summaryLine"));
        out.put("scheduleLine", SqlModelScheduleRegistry.formatScheduleLine(scheduleRoot, merged));
        return out;
    }

    /**
     * Scheduler tick（定时触发入口）：停用 / 未到期 / 无模型 → 跳过；到期 → 执行一轮 schedule。
     */
    public synchronized JSONObject pollTick(long now) {
        JSONObject root = loadScheduleRoot();
        JSONObject out = new JSONObject();
        out.put("executed", Boolean.FALSE);
        if (!root.getBooleanValue("enabled")) {
            out.put("reason", "DISABLED");
            return out;
        }
        int interval = root.getIntValue("intervalMinutes") <= 0
                ? SqlModelScheduleRegistry.DEFAULT_INTERVAL_MINUTES : root.getIntValue("intervalMinutes");
        long lastRunAt = root.getLongValue("lastRunAt");
        if (!SqlModelScheduleRegistry.isRunDue(now, lastRunAt, interval)) {
            out.put("reason", "NOT_DUE");
            out.put("nextRunAt", Long.valueOf(SqlModelScheduleRegistry.nextRunAt(lastRunAt, interval)));
            return out;
        }
        if (loadModels().isEmpty()) {
            out.put("reason", "NO_MODEL");
            return out;
        }
        try {
            JSONObject run = run("schedule");
            out.put("executed", Boolean.TRUE);
            out.put("roundNo", run.get("roundNo"));
            out.put("summaryLine", run.getString("summaryLine"));
            out.put("round", run.getJSONObject("round"));
            return out;
        } catch (IllegalArgumentException e) {
            out.put("reason", "INVALID");
            out.put("message", e.getMessage());
            return out;
        }
    }

    /**
     * SCD2 物化执行（Wave227——config materialized='scd2' 的 DWD 模型）：中间表 CTAS（模型编译 SQL）→
     * 目标拉链表存在性探查 → auto 策略落地（存在 sync / 不存在 fresh）→ 拉链引擎（fresh/rebuild=build · sync=sync）
     * → 目标拉链表行数统计 → 中间表清理（finally，失败忽略）。
     */
    private JSONObject executeScd2Materialize(String connectorId, String connectorType, String targetTable,
                                              String compiledSql, List<String> keyColumns, String declaredStrategy) {
        String stagingTable = Scd2ScheduleBridgeRegistry.stageTableOf(targetTable);
        String strategy = Scd2ScheduleBridgeRegistry.resolveStrategy(null, declaredStrategy);
        List<String> stagingStatements = Scd2ScheduleBridgeRegistry.buildStagingStatements(
                connectorType, stagingTable, compiledSql);
        try {
            executeDdlQuiet(connectorId, stagingStatements.get(0));
            executeDdl(connectorId, stagingStatements.get(1));
            boolean targetExists = tableExists(connectorId, connectorType, targetTable);
            String effective = Scd2ScheduleBridgeRegistry.effectiveStrategy(strategy, targetExists);
            Map<String, String> engineParams = Scd2ScheduleBridgeRegistry.buildEngineParams(
                    connectorId, stagingTable, targetTable, effective, keyColumns);
            JSONObject result;
            if (Scd2MaterialRegistry.STRATEGY_SYNC.equals(effective)) {
                result = scd2SyncService.sync(engineParams);
            } else {
                result = scd2BuildService.build(engineParams);
            }
            Long rowCount = countRows(connectorId, connectorType, targetTable);
            JSONObject out = new JSONObject();
            out.put("stagingTable", stagingTable);
            out.put("declaredStrategy", strategy);
            out.put("effectiveStrategy", effective);
            out.put("rowCount", rowCount == null ? Long.valueOf(0L) : rowCount);
            out.put("result", result);
            out.put("summary", Scd2ScheduleBridgeRegistry.summarize(strategy, effective, result));
            return out;
        } finally {
            try {
                executeDdl(connectorId, Scd2ScheduleBridgeRegistry.buildDropStagingStatement(connectorType, stagingTable));
            } catch (Exception ignore) {
                // 中间表清理失败不阻断主链路
            }
        }
    }

    /** DDL 执行（忽略失败——DROP 目标不存在等） */
    private void executeDdlQuiet(String connectorId, String sql) {
        try {
            executeDdl(connectorId, sql);
        } catch (Exception ignore) {
            // 忽略
        }
    }

    /** DDL 执行（临时连接，用后即关——失败上抛） */
    private void executeDdl(String connectorId, String sql) {
        ConnectorConfig config = profileComponent.getConnector(connectorId).getConfig();
        DefaultConnectorServiceContext context = ConnectorServiceContextUtil.buildConnectorServiceContext(
                "sql-model-scd2", connectorId, null, null, connectorId, null, null, false);
        ConnectorService service = connectorFactory.getConnectorService(config);
        ConnectorInstance temp = null;
        try {
            temp = service.connect(config, context);
            if (!(temp instanceof DatabaseConnectorInstance)) {
                throw new IllegalArgumentException("连接器类型不支持 SQL 建模调度执行: " + config.getConnectorType());
            }
            DatabaseConnectorInstance db = (DatabaseConnectorInstance) temp;
            db.execute(conn -> {
                conn.execute(sql);
                return null;
            });
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalArgumentException("SCD2 中间表执行失败: " + brief(e.getMessage()));
        } finally {
            if (temp != null) {
                try {
                    service.disconnect(temp);
                } catch (Exception ignore) {
                    // 临时连接关闭失败可忽略
                }
            }
        }
    }

    /** 目标拉链表存在性探查（COUNT 探查——异常=不存在） */
    private boolean tableExists(String connectorId, String connectorType, String table) {
        try {
            return countRows(connectorId, connectorType, table) != null;
        } catch (Exception e) {
            return false;
        }
    }

    /** 表行数（SELECT COUNT(*)——方言引号与拉链引擎一致；失败上抛） */
    private Long countRows(String connectorId, String connectorType, String table) {
        ConnectorConfig config = profileComponent.getConnector(connectorId).getConfig();
        DefaultConnectorServiceContext context = ConnectorServiceContextUtil.buildConnectorServiceContext(
                "sql-model-scd2", connectorId, null, null, connectorId, null, null, false);
        ConnectorService service = connectorFactory.getConnectorService(config);
        ConnectorInstance temp = null;
        try {
            temp = service.connect(config, context);
            if (!(temp instanceof DatabaseConnectorInstance)) {
                throw new IllegalArgumentException("连接器类型不支持 SQL 建模调度执行: " + config.getConnectorType());
            }
            DatabaseConnectorInstance db = (DatabaseConnectorInstance) temp;
            Object outcome = db.execute(conn -> conn.query(
                    "SELECT COUNT(*) FROM " + Scd2ScheduleBridgeRegistry.quoteScd2Ident(connectorType, table),
                    rs -> rs.next() ? Long.valueOf(rs.getLong(1)) : Long.valueOf(0L)));
            return outcome instanceof Number ? Long.valueOf(((Number) outcome).longValue()) : null;
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalArgumentException("SCD2 目标表行数查询失败: " + brief(e.getMessage()));
        } finally {
            if (temp != null) {
                try {
                    service.disconnect(temp);
                } catch (Exception ignore) {
                    // 临时连接关闭失败可忽略
                }
            }
        }
    }

    /** 物化执行（临时连接，用后即关）：FULL = DROP（失败忽略）+ CTAS + COUNT 行数；INCREMENTAL = INSERT 受影响行数 */
    private Long executeMaterialize(String connectorId, String connectorType, List<String> statements,
                                    String materialization, String targetTable) {
        ConnectorConfig config = profileComponent.getConnector(connectorId).getConfig();
        DefaultConnectorServiceContext context = ConnectorServiceContextUtil.buildConnectorServiceContext(
                "sql-model-schedule", connectorId, null, null, connectorId, null, null, false);
        ConnectorService service = connectorFactory.getConnectorService(config);
        ConnectorInstance temp = null;
        try {
            temp = service.connect(config, context);
            if (!(temp instanceof DatabaseConnectorInstance)) {
                throw new IllegalArgumentException("连接器类型不支持 SQL 建模调度执行: " + config.getConnectorType());
            }
            DatabaseConnectorInstance db = (DatabaseConnectorInstance) temp;
            Object outcome = db.execute(conn -> {
                if ("INCREMENTAL".equalsIgnoreCase(materialization)) {
                    int affected = conn.update(statements.get(0));
                    return Long.valueOf(affected);
                }
                try {
                    conn.execute(statements.get(0));
                } catch (Exception ignore) {
                    // 目标表不存在（首次物化）——DROP 失败可忽略，随后 CTAS 重建
                }
                conn.execute(statements.get(1));
                return conn.query("SELECT COUNT(*) FROM " + SqlModelScheduleRegistry.quoteIdent(connectorType, targetTable),
                        rs -> rs.next() ? Long.valueOf(rs.getLong(1)) : Long.valueOf(0L));
            });
            if (outcome instanceof Number) {
                return Long.valueOf(((Number) outcome).longValue());
            }
            return null;
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalArgumentException("模型物化执行失败: " + brief(e.getMessage()));
        } finally {
            if (temp != null) {
                try {
                    service.disconnect(temp);
                } catch (Exception ignore) {
                    // 临时连接关闭失败可忽略
                }
            }
        }
    }

    /** 连接器存在性校验（登记前置校验——未知连接器拒绝登记） */
    private void assertConnectorExists(String connectorId) {
        try {
            ConnectorConfig config = profileComponent.getConnector(connectorId).getConfig();
            if (config == null) {
                throw new IllegalArgumentException("连接器不存在: " + connectorId);
            }
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalArgumentException("连接器不存在: " + connectorId);
        }
    }

    /** 连接器类型名（方言标识符引用用） */
    private String connectorType(String connectorId) {
        try {
            return profileComponent.getConnector(connectorId).getConfig().getConnectorType();
        } catch (Exception e) {
            return "";
        }
    }

    /** 上游失败跳过原因（首个失败上游 + 传递跳过） */
    private static String blockedReason(String name, Map<String, List<String>> depsOf, Set<String> failedLower) {
        List<String> refs = depsOf.get(name);
        if (refs != null) {
            for (String ref : refs) {
                if (ref != null && failedLower.contains(ref.trim().toLowerCase(Locale.ROOT))) {
                    return "上游模型执行失败，跳过: " + ref;
                }
            }
        }
        return "上游模型执行失败（传递跳过）";
    }

    /** 调度目标模型清单（空 = 全部模型） */
    private static List<String> targetModelsOf(JSONObject scheduleRoot) {
        List<String> targets = new ArrayList<>();
        JSONArray arr = scheduleRoot == null ? null : scheduleRoot.getJSONArray("targetModels");
        if (arr != null) {
            for (int i = 0; i < arr.size(); i++) {
                Object v = arr.get(i);
                if (v != null && !String.valueOf(v).trim().isEmpty()) {
                    targets.add(String.valueOf(v).trim());
                }
            }
        }
        return targets;
    }

    /** 读模型登记（空文件容错） */
    private List<JSONObject> loadModels() {
        return loadList(MODEL_STORE, "models");
    }

    /** 读轮次列表（新 → 旧） */
    private static List<JSONObject> roundsOf(JSONObject root) {
        List<JSONObject> out = new ArrayList<>();
        JSONArray arr = root == null ? null : root.getJSONArray("rounds");
        if (arr != null) {
            for (int i = 0; i < arr.size(); i++) {
                JSONObject r = arr.getJSONObject(i);
                if (r != null) {
                    out.add(r);
                }
            }
        }
        return out;
    }

    /** 读调度配置与历史（无文件 / 读取失败 → 默认停用配置） */
    private JSONObject loadScheduleRoot() {
        JSONObject root = null;
        try {
            if (SCHEDULE_STORE.exists() && SCHEDULE_STORE.length() > 0) {
                root = JSON.parseObject(FileUtils.readFileToString(SCHEDULE_STORE, StandardCharsets.UTF_8));
            }
        } catch (Exception e) {
            logger.warn("SQL 建模调度配置读取失败（回退默认）: {}", e.getMessage());
        }
        if (root == null) {
            root = new JSONObject();
            root.put("enabled", Boolean.FALSE);
            root.put("intervalMinutes", Integer.valueOf(SqlModelScheduleRegistry.DEFAULT_INTERVAL_MINUTES));
            root.put("targetModels", new JSONArray());
            root.put("lastRunAt", Long.valueOf(0L));
            root.put("rounds", new JSONArray());
        }
        return root;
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
                    JSONObject item = arr.getJSONObject(i);
                    if (item != null) {
                        out.add(item);
                    }
                }
            }
            return out;
        } catch (Exception e) {
            logger.warn("SQL 建模模型登记读取失败（回退空）: {}", e.getMessage());
            return new ArrayList<>();
        }
    }

    private void persistModels(List<JSONObject> models) {
        persistList(MODEL_STORE, "models", models, "SQL 建模模型登记保存失败");
    }

    private void persistSchedule(JSONObject root) {
        try {
            SCHEDULE_STORE.getParentFile().mkdirs();
            File tmp = new File(SCHEDULE_STORE.getAbsolutePath() + ".tmp");
            FileUtils.writeStringToFile(tmp, root.toJSONString(), StandardCharsets.UTF_8);
            if (SCHEDULE_STORE.exists()) {
                FileUtils.deleteQuietly(SCHEDULE_STORE);
            }
            FileUtils.moveFile(tmp, SCHEDULE_STORE);
        } catch (Exception e) {
            throw new IllegalStateException("SQL 建模调度保存失败: " + e.getMessage());
        }
    }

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

    /** 历史 limit 解析：空 → 0（缺省）；非正整数拒绝 */
    private static int parseLimit(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return 0;
        }
        try {
            int value = Integer.parseInt(raw.trim());
            if (value <= 0) {
                throw new IllegalArgumentException("limit 必须为正整数: " + raw);
            }
            return value;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("limit 必须为正整数: " + raw);
        }
    }

    private static String brief(String message) {
        if (message == null) {
            return "";
        }
        String oneLine = message.replaceAll("\\s+", " ").trim();
        return oneLine.length() <= 300 ? oneLine : oneLine.substring(0, 300) + "…";
    }

    private static String trim(String raw) {
        return raw == null ? "" : raw.trim();
    }

    private static String trimOrEmpty(String raw) {
        return raw == null ? "" : raw.trim();
    }

    private static String trimToNull(String raw) {
        if (raw == null) {
            return null;
        }
        String t = raw.trim();
        return t.isEmpty() ? null : t;
    }
}
