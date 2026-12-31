package org.dbdatasync.biz.catalog;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import org.dbdatasync.biz.MappingService;
import org.dbdatasync.biz.ValidateSyncService;
import org.dbdatasync.biz.etl.EtlPipelineService;
import org.dbdatasync.biz.vo.MappingVO;
import org.dbdatasync.biz.vo.ValidateSyncTaskVO;
import org.dbdatasync.common.model.Paging;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import javax.annotation.Resource;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Comparator;

/**
 * 数据资产目录（Wave37-C）：聚合数据源、同步任务、对比任务与 ETL 管道，只读。
 *
 * <p>单源异常容错：任一数据源（同步/对比/ETL）读取失败时该部分返回空集合，
 * 不阻塞其它资产统计。字段读取统一走 fastjson2 序列化（不依赖 VO getter 变动）。</p>
 */
@Component("dataCatalogService")
public class DataCatalogService {

    private static final int MAX_TASKS = 100;

    private final Logger logger = LoggerFactory.getLogger(getClass());

    @Resource
    private MappingService mappingService;

    @Resource
    private ValidateSyncService validateSyncService;

    @Resource
    private EtlPipelineService etlPipelineService;

    /** Wave42-B：血缘聚合（可选，容错） */
    @Resource
    private org.dbdatasync.biz.LineageService lineageService;

    /** Wave202：数仓模型目录（资产总览整合——分层建模统计） */
    @Resource
    private org.dbdatasync.biz.warehouse.WarehouseModelService warehouseModelService;

    /** 资产总览：任务计数、运行中计数与最近同步时间。 */
    public JSONObject summary() {
        JSONObject out = new JSONObject();
        List<JSONObject> mappings = mappingEntries();
        List<JSONObject> compares = compareEntries();
        List<JSONObject> pipelines = etlEntries();
        int running = 0;
        String lastSyncAt = null;
        long lastEnd = 0L;
        for (JSONObject m : mappings) {
            if (m.getIntValue("state") == 1) {
                running++;
            }
            long end = m.getLongValue("endTime");
            if (end > lastEnd) {
                lastEnd = end;
                lastSyncAt = formatTime(end);
            }
        }
        out.put("mappingCount", mappings.size());
        out.put("runningCount", running);
        out.put("compareCount", compares.size());
        out.put("etlCount", pipelines.size());
        out.put("lastSyncAt", lastSyncAt);
        // Wave202：数仓分层模型统计（资产总览整合——分层建模纳入资产面）
        try {
            org.dbdatasync.biz.warehouse.WarehouseLayerRegistry.LAYERS.forEach(layer -> {
                out.put("warehouse" + layer.get("code"), 0);
            });
            JSONObject wh = warehouseModelService.list(new java.util.HashMap<String, String>());
            Object models = wh == null ? null : wh.get("models");
            if (models instanceof List) {
                for (Object mo : (List<?>) models) {
                    if (mo instanceof JSONObject) {
                        String code = ((JSONObject) mo).getString("layerCode");
                        if (code != null) {
                            String key = "warehouse" + code;
                            out.put(key, ((Number) (out.get(key) == null ? 0 : out.get(key))).intValue() + 1);
                        }
                    }
                }
            }
            out.put("warehouseTotal", wh == null ? 0 : (wh.get("total") == null ? 0 : ((Number) wh.get("total")).intValue()));
        } catch (Exception ignore) {
            // 数仓模型目录未初始化时容错（资产总览不因此失败）
        }

        return out;
    }

    /** 数据源资产：按源/目标角色归并任务关联数。 */
    public List<JSONObject> sources() {
        Map<String, JSONObject> merged = new HashMap<>();
        mergeConnectors(mappingEntries(), merged);
        mergeConnectors(compareEntries(), merged);
        List<JSONObject> out = new ArrayList<>(merged.values());
        out.sort(Comparator.comparingInt((JSONObject s) -> s.getIntValue("taskCount")).reversed());
        return out;
    }

    /** 任务资产：同步/对比/ETL 合并，按更新时间降序，最多 100 条。 */
    public List<JSONObject> tasks() {
        List<JSONObject> out = new ArrayList<>();
        for (JSONObject m : mappingEntries()) {
            out.add(taskEntry(m.getString("id"), m.getString("name"), "SYNC", m.getIntValue("state"), m.getLongValue("endTime"), m.getLongValue("beginTime")));
        }
        for (JSONObject c : compareEntries()) {
            out.add(taskEntry(c.getString("id"), c.getString("name"), "COMPARE", c.getIntValue("state"), c.getLongValue("endTime"), c.getLongValue("beginTime")));
        }
        for (JSONObject p : etlEntries()) {
            out.add(taskEntry(p.getString("id"), p.getString("name"), "ETL", stateOf(p.getString("lastRunStatus")), 0L, 0L));
        }
        out.sort(Comparator.comparingLong((JSONObject t) -> t.getLongValue("sortTime")).reversed());
        for (JSONObject t : out) {
            t.remove("sortTime");
        }
        while (out.size() > MAX_TASKS) {
            out.remove(out.size() - 1);
        }
        return out;
    }

    /**
     * Wave45-C：资产清单 CSV 导出（对标 NineData 资产清单导出）。
     *
     * <p>scope ∈ {tasks, sources, all}，空值视为 all，非法值抛 {@link IllegalArgumentException}。
     * 输出带 \uFEFF BOM 头（Excel 中文兼容），行尾 \r\n；字段含逗号/引号/换行时
     * 双引号包裹并双写内部引号；数据为空时仅输出表头。all 模式先任务段（首行
     * "# 任务资产"），空行分隔后接数据源段。</p>
     */
    public String exportCsv(String scope) {
        String normalized = scope == null ? "" : scope.trim();
        if (normalized.isEmpty()) {
            normalized = "all";
        }
        if (!"tasks".equals(normalized) && !"sources".equals(normalized) && !"all".equals(normalized)) {
            throw new IllegalArgumentException("unsupported scope: " + normalized);
        }
        StringBuilder sb = new StringBuilder();
        sb.append('\uFEFF');
        if ("tasks".equals(normalized) || "all".equals(normalized)) {
            if ("all".equals(normalized)) {
                sb.append("# 任务资产\r\n");
            }
            sb.append("类型,名称,状态,更新时间\r\n");
            for (JSONObject t : tasks()) {
                sb.append(csvField(t.getString("type"))).append(',')
                        .append(csvField(t.getString("name"))).append(',')
                        .append(csvField(stateText(t.getIntValue("state")))).append(',')
                        .append(csvField(t.getString("updateTime")))
                        .append("\r\n");
            }
        }
        if ("sources".equals(normalized) || "all".equals(normalized)) {
            if ("all".equals(normalized)) {
                sb.append("\r\n");
            }
            sb.append("角色,名称,任务数\r\n");
            for (JSONObject s : sources()) {
                sb.append(csvField(s.getString("role"))).append(',')
                        .append(csvField(s.getString("name"))).append(',')
                        .append(s.getIntValue("taskCount"))
                        .append("\r\n");
            }
        }
        return sb.toString();
    }

    private static final String[] CSV_STATE_TEXTS = { "待启动", "运行中", "已完成", "异常" };

    private static String stateText(int state) {
        if (state >= 0 && state < CSV_STATE_TEXTS.length) {
            return CSV_STATE_TEXTS[state];
        }
        return "未知";
    }

    private static String csvField(String value) {
        String v = value == null ? "" : value;
        if (v.indexOf(',') >= 0 || v.indexOf('"') >= 0 || v.indexOf('\n') >= 0 || v.indexOf('\r') >= 0) {
            return '"' + v.replace("\"", "\"\"") + '"';
        }
        return v;
    }

    /* ---------------- 内部：单源读取（容错） ---------------- */

    private List<JSONObject> mappingEntries() {
        try {
            Paging<MappingVO> page = mappingService.search(new HashMap<String, String>());
            List<JSONObject> out = new ArrayList<>();
            if (page != null && page.getData() != null) {
                for (MappingVO vo : page.getData()) {
                    JSONObject o = (JSONObject) JSON.toJSON(vo);
                    JSONObject meta = o.getJSONObject("meta");
                    out.add(entry(o.getString("id"), o.getString("name"),
                            meta == null ? 0 : meta.getIntValue("state"),
                            meta == null ? 0L : meta.getLongValue("endTime"),
                            meta == null ? 0L : meta.getLongValue("beginTime"),
                            o.getJSONObject("sourceConnector"), o.getJSONObject("targetConnector")));
                }
            }
            return out;
        } catch (Exception e) {
            logger.warn("catalog read mappings failed: {}", e.getMessage());
            return new ArrayList<>();
        }
    }

    private List<JSONObject> compareEntries() {
        try {
            List<ValidateSyncTaskVO> all = validateSyncService.getAll();
            List<JSONObject> out = new ArrayList<>();
            if (all != null) {
                for (ValidateSyncTaskVO vo : all) {
                    JSONObject o = (JSONObject) JSON.toJSON(vo);
                    out.add(entry(o.getString("id"), o.getString("name"),
                            o.getIntValue("metaState"), o.getLongValue("endTime"), o.getLongValue("beginTime"),
                            o.getJSONObject("sourceConnector"), o.getJSONObject("targetConnector")));
                }
            }
            return out;
        } catch (Exception e) {
            logger.warn("catalog read compares failed: {}", e.getMessage());
            return new ArrayList<>();
        }
    }

    private List<JSONObject> etlEntries() {
        try {
            return etlPipelineService.list();
        } catch (Exception e) {
            logger.warn("catalog read etl pipelines failed: {}", e.getMessage());
            return new ArrayList<>();
        }
    }

    private void mergeConnectors(List<JSONObject> entries, Map<String, JSONObject> merged) {
        for (JSONObject e : entries) {
            JSONObject source = e.getJSONObject("sourceConnector");
            JSONObject target = e.getJSONObject("targetConnector");
            mergeOne(source, "SOURCE", merged);
            mergeOne(target, "TARGET", merged);
        }
    }

    private void mergeOne(JSONObject connector, String role, Map<String, JSONObject> merged) {
        if (connector == null) {
            return;
        }
        String id = connector.getString("id");
        String name = connector.getString("name");
        if (id == null || id.trim().isEmpty()) {
            return;
        }
        String key = role + ":" + id;
        JSONObject item = merged.get(key);
        if (item == null) {
            item = new JSONObject();
            item.put("id", id);
            item.put("name", name == null || name.trim().isEmpty() ? id : name);
            item.put("role", role);
            item.put("taskCount", 0);
            merged.put(key, item);
        }
        item.put("taskCount", item.getIntValue("taskCount") + 1);
    }

    private static JSONObject entry(String id, String name, int state, long endTime, long beginTime,
                                     JSONObject sourceConnector, JSONObject targetConnector) {
        JSONObject o = new JSONObject();
        o.put("id", id);
        o.put("name", name);
        o.put("state", state);
        o.put("endTime", endTime);
        o.put("beginTime", beginTime);
        o.put("sourceConnector", sourceConnector);
        o.put("targetConnector", targetConnector);
        return o;
    }

    private static JSONObject taskEntry(String id, String name, String type, int state, long endTime, long beginTime) {
        JSONObject o = new JSONObject();
        o.put("id", id);
        o.put("name", name);
        o.put("type", type);
        o.put("state", state);
        long updateTime = endTime > 0 ? endTime : beginTime;
        o.put("updateTime", updateTime > 0 ? formatTime(updateTime) : "");
        o.put("sortTime", updateTime);
        return o;
    }

    private static int stateOf(String lastRunStatus) {
        if ("SUCCESS".equals(lastRunStatus)) {
            return 2;
        }
        if ("FAILED".equals(lastRunStatus)) {
            return 3;
        }
        return 0;
    }

    private static String formatTime(long millis) {
        if (millis <= 0) {
            return null;
        }
        return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(new Date(millis));
    }

    /**
     * Wave42-B：数据血缘聚合（任务与表/库的依赖边），节点按度数排序取前 limit。
     * 血缘源异常时返回空结构不阻塞。
     */
    public JSONObject lineage(int limit) {
        int max = limit <= 0 ? 50 : Math.min(limit, 200);
        JSONObject out = new JSONObject();
        out.put("total", 0);
        out.put("nodes", new JSONArray());
        out.put("edges", new JSONArray());
        java.util.List<org.dbdatasync.sdk.model.LineageEdge> edges;
        try {
            edges = lineageService == null ? null : lineageService.queryAll();
        } catch (Exception e) {
            logger.warn("catalog read lineage failed: {}", e.getMessage());
            edges = null;
        }
        if (edges == null || edges.isEmpty()) {
            return out;
        }
        Map<String, Integer> degree = new HashMap<>();
        Map<String, String> nodeType = new HashMap<>();
        JSONArray edgeArray = new JSONArray();
        for (org.dbdatasync.sdk.model.LineageEdge edge : edges) {
            String source = edge.getSource();
            String target = edge.getTarget();
            if (source == null || target == null || source.equals(target)) {
                continue;
            }
            degree.put(source, degree.containsKey(source) ? degree.get(source) + 1 : 1);
            degree.put(target, degree.containsKey(target) ? degree.get(target) + 1 : 1);
            nodeType.put(source, edge.getSourceType() == null ? "TABLE" : edge.getSourceType());
            nodeType.put(target, edge.getTargetType() == null ? "TABLE" : edge.getTargetType());
            JSONObject e = new JSONObject();
            e.put("source", source);
            e.put("target", target);
            e.put("label", edge.getMappingName() == null ? "" : edge.getMappingName());
            edgeArray.add(e);
        }
        JSONArray nodes = new JSONArray();
        List<String> ordered = new ArrayList<>(degree.keySet());
        ordered.sort((a, b) -> degree.get(b) - degree.get(a));
        for (int i = 0; i < ordered.size() && i < max; i++) {
            String id = ordered.get(i);
            JSONObject n = new JSONObject();
            n.put("id", id);
            n.put("name", id);
            n.put("type", nodeType.get(id));
            n.put("degree", degree.get(id));
            nodes.add(n);
        }
        out.put("total", edgeArray.size());
        out.put("nodes", nodes);
        out.put("edges", edgeArray);
        return out;
    }
}