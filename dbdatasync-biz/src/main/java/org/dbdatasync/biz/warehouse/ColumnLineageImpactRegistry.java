package org.dbdatasync.biz.warehouse;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * SQL 模型列级血缘影响分析（纯函数——Wave225，列级血缘深化：影响面反查 · 传递闭包 · 血缘快照比对）。
 *
 * <p>以 Wave224 {@link ColumnLineageRegistry#buildColumnLineage} 的列级解析结果为输入，
 * 构建「源列 → 目标列」有向边（节点 = 模型.列），支持：</p>
 * <ul>
 *   <li>影响面反查 {@link #impactOf}：给定源模型 + 源列（缺省 *），BFS 逐层沿血缘边向下游传递，
 *       输出受影响的下游列（direct 直接 / indirect 间接 + 跳数 + 路径链）；</li>
 *   <li>通配语义：星号列 * 匹配任意列（SELECT * 星号传递 / COUNT(*) 聚合全列）——查具体列可命中
 *       星号源边，星号节点可命中任意下游边；</li>
 *   <li>环安全：同一条边只处理一次 + 节点访问集合 + 深度上限 32——自引用 / 环血缘不死循环；</li>
 *   <li>血缘图 {@link #buildGraph}：节点（含 source/target 标记）+ 边——供前端图示化；</li>
 *   <li>快照 {@link #buildSnapshot} / 快照比对 {@link #diffSnapshots}：按模型名对比列数 / 血缘内容
 *       变化（新增 · 删除 · 变更 · 未变）+ 播报行。</li>
 * </ul>
 *
 * @author DBDataSync
 * @version 2.2.1
 * @date 2027-01-02
 */
public final class ColumnLineageImpactRegistry {

    private ColumnLineageImpactRegistry() {
    }

    /** 星号列（通配任意列） */
    private static final String STAR = "*";

    /** 影响传递深度上限（防御性——环血缘已被 usedEdges/visitedNodes 拦截） */
    private static final int MAX_DEPTH = 32;

    /** 播报行列出的受影响列数上限 */
    private static final int LINE_MAX_ITEMS = 8;

    // ---------------------------------------------------------------- 边构建

    /**
     * 列级血缘边构建（纯函数，可单测）：遍历各模型列级血缘的 columns[].sources[]，
     * 生成「源节点 model.column → 目标节点 model.target」有向边。
     *
     * <p>边结构：from / to（显示串）+ sourceModel / sourceColumn / targetModel / targetColumn / targetTable。</p>
     */
    public static JSONArray buildEdges(List<JSONObject> lineages) {
        JSONArray edges = new JSONArray();
        if (lineages == null) {
            return edges;
        }
        Set<String> seen = new LinkedHashSet<>();
        for (JSONObject lineage : lineages) {
            if (lineage == null) {
                continue;
            }
            String targetModel = safe(lineage.getString("model"));
            String targetTable = safe(lineage.getString("targetTable"));
            if (targetModel.isEmpty()) {
                continue;
            }
            JSONArray columns = lineage.getJSONArray("columns");
            if (columns == null) {
                continue;
            }
            for (int i = 0; i < columns.size(); i++) {
                JSONObject col = columns.getJSONObject(i);
                if (col == null) {
                    continue;
                }
                String targetColumn = safe(col.getString("target"));
                JSONArray sources = col.getJSONArray("sources");
                if (targetColumn.isEmpty() || sources == null) {
                    continue;
                }
                for (int j = 0; j < sources.size(); j++) {
                    JSONObject s = sources.getJSONObject(j);
                    if (s == null) {
                        continue;
                    }
                    String sourceModel = safe(s.getString("model"));
                    String sourceColumn = safe(s.getString("column"));
                    if (sourceModel.isEmpty() || sourceColumn.isEmpty()) {
                        continue;
                    }
                    String from = sourceModel + "." + sourceColumn;
                    String to = targetModel + "." + targetColumn;
                    String key = lower(from) + "->" + lower(to);
                    if (!seen.add(key)) {
                        continue;
                    }
                    JSONObject edge = new JSONObject();
                    edge.put("from", from);
                    edge.put("to", to);
                    edge.put("sourceModel", sourceModel);
                    edge.put("sourceColumn", sourceColumn);
                    edge.put("targetModel", targetModel);
                    edge.put("targetColumn", targetColumn);
                    edge.put("targetTable", targetTable);
                    edges.add(edge);
                }
            }
        }
        return edges;
    }

    // ---------------------------------------------------------------- 血缘图

    /**
     * 血缘图构建（纯函数，可单测）：节点去重（保留首次出现的大小写）+ 节点 source/target 标记 + 边。
     *
     * <p>输出：nodes[{id, model, column, source, target}] / nodeCount / edges / edgeCount。</p>
     */
    public static JSONObject buildGraph(List<JSONObject> lineages) {
        JSONArray edges = buildEdges(lineages);
        Map<String, JSONObject> nodes = new LinkedHashMap<>();
        for (int i = 0; i < edges.size(); i++) {
            JSONObject e = edges.getJSONObject(i);
            markNode(nodes, e.getString("from"), "source", true);
            markNode(nodes, e.getString("to"), "target", true);
        }
        JSONArray nodeArr = new JSONArray();
        nodeArr.addAll(nodes.values());
        JSONObject out = new JSONObject();
        out.put("nodes", nodeArr);
        out.put("nodeCount", Integer.valueOf(nodeArr.size()));
        out.put("edges", edges);
        out.put("edgeCount", Integer.valueOf(edges.size()));
        return out;
    }

    private static void markNode(Map<String, JSONObject> nodes, String id, String role, boolean value) {
        String key = lower(id);
        JSONObject node = nodes.get(key);
        if (node == null) {
            node = new JSONObject();
            int dot = id.indexOf('.');
            node.put("id", id);
            node.put("model", dot > 0 ? id.substring(0, dot) : id);
            node.put("column", dot > 0 ? id.substring(dot + 1) : STAR);
            node.put("source", Boolean.FALSE);
            node.put("target", Boolean.FALSE);
            nodes.put(key, node);
        }
        node.put(role, Boolean.valueOf(value));
    }

    // ---------------------------------------------------------------- 影响面反查

    /**
     * 影响面反查（纯函数，可单测）：源模型 + 源列（缺省 *）→ 受影响的下游列清单。
     *
     * <p>校验：源模型不能为空；源模型须出现在血缘图（作为某模型或某边源模型，忽略大小写），
     * 否则抛出 IllegalArgumentException。</p>
     *
     * <p>输出：source / sourceModel / sourceColumn / total / directCount / indirectCount /
     * impacted[{node, targetModel, targetColumn, depth, direct, path[]}] + summaryLine。</p>
     */
    public static JSONObject impactOf(List<JSONObject> lineages, String sourceModel, String sourceColumn) {
        String srcModel = safe(sourceModel);
        if (srcModel.isEmpty()) {
            throw new IllegalArgumentException("源模型不能为空");
        }
        String srcCol = safe(sourceColumn);
        if (srcCol.isEmpty()) {
            srcCol = STAR;
        }
        JSONArray edges = buildEdges(lineages);
        Set<String> knownModels = new LinkedHashSet<>();
        if (lineages != null) {
            for (JSONObject lineage : lineages) {
                if (lineage != null) {
                    String m = safe(lineage.getString("model"));
                    if (!m.isEmpty()) {
                        knownModels.add(lower(m));
                    }
                }
            }
        }
        for (int i = 0; i < edges.size(); i++) {
            JSONObject e = edges.getJSONObject(i);
            knownModels.add(lower(e.getString("sourceModel")));
            knownModels.add(lower(e.getString("targetModel")));
        }
        if (!knownModels.contains(lower(srcModel))) {
            throw new IllegalArgumentException("源模型不存在于列级血缘图: " + srcModel);
        }

        String source = srcModel + "." + srcCol;
        List<JSONObject> impacted = new ArrayList<>();
        Set<String> impactedKeys = new HashSet<>();
        Set<String> visitedNodes = new HashSet<>();
        Set<String> usedEdges = new HashSet<>();
        visitedNodes.add(lower(source));

        List<JSONObject> frontier = new ArrayList<>();
        JSONArray startPath = new JSONArray();
        startPath.add(source);
        JSONObject startNode = new JSONObject();
        startNode.put("model", srcModel);
        startNode.put("column", srcCol);
        startNode.put("path", startPath);
        frontier.add(startNode);

        int depth = 0;
        while (!frontier.isEmpty() && depth < MAX_DEPTH) {
            depth++;
            List<JSONObject> next = new ArrayList<>();
            for (int f = 0; f < frontier.size(); f++) {
                JSONObject node = frontier.get(f);
                String nm = node.getString("model");
                String nc = node.getString("column");
                for (int i = 0; i < edges.size(); i++) {
                    JSONObject e = edges.getJSONObject(i);
                    if (!matches(nm, nc, e.getString("sourceModel"), e.getString("sourceColumn"))) {
                        continue;
                    }
                    String edgeKey = lower(e.getString("from")) + "->" + lower(e.getString("to"));
                    if (!usedEdges.add(edgeKey)) {
                        continue;
                    }
                    String tModel = e.getString("targetModel");
                    String tCol = e.getString("targetColumn");
                    String targetNode = tModel + "." + tCol;
                    String tKey = lower(targetNode);
                    JSONArray path = new JSONArray();
                    path.addAll(node.getJSONArray("path"));
                    path.add(targetNode);
                    if (!impactedKeys.contains(tKey)) {
                        JSONObject hit = new JSONObject();
                        hit.put("node", targetNode);
                        hit.put("targetModel", tModel);
                        hit.put("targetColumn", tCol);
                        hit.put("depth", Integer.valueOf(depth));
                        hit.put("direct", Boolean.valueOf(depth == 1));
                        hit.put("path", path);
                        impactedKeys.add(tKey);
                        impacted.add(hit);
                    }
                    if (visitedNodes.add(tKey)) {
                        JSONObject n2 = new JSONObject();
                        n2.put("model", tModel);
                        n2.put("column", tCol);
                        n2.put("path", path);
                        next.add(n2);
                    }
                }
            }
            frontier = next;
        }

        int directCount = 0;
        int indirectCount = 0;
        for (JSONObject it : impacted) {
            if (it.getBooleanValue("direct")) {
                directCount++;
            } else {
                indirectCount++;
            }
        }
        JSONObject out = new JSONObject();
        out.put("source", source);
        out.put("sourceModel", srcModel);
        out.put("sourceColumn", srcCol);
        out.put("total", Integer.valueOf(impacted.size()));
        out.put("directCount", Integer.valueOf(directCount));
        out.put("indirectCount", Integer.valueOf(indirectCount));
        JSONArray arr = new JSONArray();
        arr.addAll(impacted);
        out.put("impacted", arr);
        out.put("summaryLine", formatImpactLine(out));
        return out;
    }

    /** 节点匹配（纯函数）：同模型（忽略大小写）且列匹配（任一为 * 通配，或列名相等忽略大小写） */
    static boolean matches(String nodeModel, String nodeColumn, String edgeSourceModel, String edgeSourceColumn) {
        if (!safe(nodeModel).equalsIgnoreCase(safe(edgeSourceModel))) {
            return false;
        }
        String a = safe(nodeColumn);
        String b = safe(edgeSourceColumn);
        return STAR.equals(a) || STAR.equals(b) || a.equalsIgnoreCase(b);
    }

    /** 影响分析播报行（纯函数）：影响分析 ODS_USER.ID → 受影响 2 列（直接 1 · 间接 1）: ... */
    public static String formatImpactLine(JSONObject impact) {
        if (impact == null) {
            return "影响分析 未执行";
        }
        String source = safe(impact.getString("source"));
        int total = impact.getIntValue("total");
        if (total == 0) {
            return "影响分析 " + source + " → 未找到受影响的下游列";
        }
        StringBuilder sb = new StringBuilder();
        sb.append("影响分析 ").append(source).append(" → 受影响 ").append(total).append(" 列");
        sb.append("（直接 ").append(impact.getIntValue("directCount"))
                .append(" · 间接 ").append(impact.getIntValue("indirectCount")).append("）: ");
        JSONArray arr = impact.getJSONArray("impacted");
        int limit = arr == null ? 0 : Math.min(arr.size(), LINE_MAX_ITEMS);
        for (int i = 0; i < limit; i++) {
            JSONObject it = arr.getJSONObject(i);
            if (i > 0) {
                sb.append(" / ");
            }
            sb.append(it.getString("node"));
            if (it.getBooleanValue("direct")) {
                sb.append("（直接）");
            } else {
                sb.append("（间接·").append(it.getIntValue("depth")).append(" 跳）");
            }
        }
        if (arr != null && arr.size() > limit) {
            sb.append(" 等 ").append(arr.size()).append(" 列");
        }
        return sb.toString();
    }

    // ---------------------------------------------------------------- 快照与比对

    /**
     * 血缘快照构建（纯函数，可单测）：模型数 / 列数 / 未解析数汇总 + 落盘时间。
     */
    public static JSONObject buildSnapshot(List<JSONObject> lineages, long now) {
        int modelCount = 0;
        int columnCount = 0;
        int unresolvedTotal = 0;
        JSONArray arr = new JSONArray();
        if (lineages != null) {
            for (JSONObject lineage : lineages) {
                if (lineage == null) {
                    continue;
                }
                modelCount++;
                columnCount += lineage.getIntValue("columnCount");
                JSONArray unresolved = lineage.getJSONArray("unresolved");
                unresolvedTotal += unresolved == null ? 0 : unresolved.size();
                arr.add(lineage);
            }
        }
        JSONObject out = new JSONObject();
        out.put("version", Integer.valueOf(1));
        out.put("savedAt", Long.valueOf(now));
        out.put("savedAtText", formatTime(now));
        out.put("modelCount", Integer.valueOf(modelCount));
        out.put("columnCount", Integer.valueOf(columnCount));
        out.put("unresolvedTotal", Integer.valueOf(unresolvedTotal));
        out.put("lineages", arr);
        return out;
    }

    /**
     * 快照比对（纯函数，可单测）：上一份快照（可为空=首次）vs 本轮列级血缘。
     *
     * <p>按模型名（忽略大小写）对比：新增 / 删除 / 变更（列数不同或血缘摘要不同）/ 未变。</p>
     */
    public static JSONObject diffSnapshots(List<JSONObject> prev, List<JSONObject> curr, long prevSavedAt) {
        Map<String, JSONObject> prevMap = indexByModel(prev);
        Map<String, JSONObject> currMap = indexByModel(curr);
        JSONArray added = new JSONArray();
        JSONArray removed = new JSONArray();
        JSONArray changed = new JSONArray();
        int unchanged = 0;
        for (Map.Entry<String, JSONObject> en : currMap.entrySet()) {
            String key = en.getKey();
            JSONObject c = en.getValue();
            JSONObject p = prevMap.get(key);
            if (p == null) {
                JSONObject item = new JSONObject();
                item.put("model", c.getString("model"));
                item.put("columnCount", Integer.valueOf(c.getIntValue("columnCount")));
                added.add(item);
                continue;
            }
            int pc = p.getIntValue("columnCount");
            int cc = c.getIntValue("columnCount");
            String ps = safe(p.getString("summaryLine"));
            String cs = safe(c.getString("summaryLine"));
            if (pc != cc) {
                JSONObject item = new JSONObject();
                item.put("model", c.getString("model"));
                item.put("prevColumnCount", Integer.valueOf(pc));
                item.put("currColumnCount", Integer.valueOf(cc));
                item.put("reason", "列数变化（" + pc + " → " + cc + "）");
                changed.add(item);
            } else if (!ps.isEmpty() && !cs.isEmpty() && !ps.equals(cs)) {
                JSONObject item = new JSONObject();
                item.put("model", c.getString("model"));
                item.put("prevColumnCount", Integer.valueOf(pc));
                item.put("currColumnCount", Integer.valueOf(cc));
                item.put("reason", "血缘内容变化");
                changed.add(item);
            } else {
                unchanged++;
            }
        }
        for (Map.Entry<String, JSONObject> en : prevMap.entrySet()) {
            if (!currMap.containsKey(en.getKey())) {
                JSONObject p = en.getValue();
                JSONObject item = new JSONObject();
                item.put("model", p.getString("model"));
                item.put("columnCount", Integer.valueOf(p.getIntValue("columnCount")));
                removed.add(item);
            }
        }
        int addedCount = added.size();
        int removedCount = removed.size();
        int changedCount = changed.size();
        int diffTotal = addedCount + removedCount + changedCount;
        JSONObject out = new JSONObject();
        out.put("prevExists", Boolean.valueOf(prevSavedAt > 0L || !prevMap.isEmpty()));
        out.put("prevSavedAt", Long.valueOf(prevSavedAt));
        out.put("prevSavedAtText", formatTime(prevSavedAt));
        out.put("added", added);
        out.put("removed", removed);
        out.put("changed", changed);
        out.put("addedCount", Integer.valueOf(addedCount));
        out.put("removedCount", Integer.valueOf(removedCount));
        out.put("changedCount", Integer.valueOf(changedCount));
        out.put("unchangedCount", Integer.valueOf(unchanged));
        out.put("diffTotal", Integer.valueOf(diffTotal));
        out.put("identical", Boolean.valueOf(diffTotal == 0));
        out.put("modelCount", Integer.valueOf(currMap.size()));
        out.put("summaryLine", formatSnapshotDiffLine(out));
        return out;
    }

    /** 快照比对播报行（纯函数） */
    public static String formatSnapshotDiffLine(JSONObject diff) {
        if (diff == null) {
            return "血缘快照对比 未执行";
        }
        StringBuilder sb = new StringBuilder();
        if (!diff.getBooleanValue("prevExists")) {
            sb.append("血缘快照对比 首次快照（无历史基线）· 共 ").append(diff.getIntValue("modelCount")).append(" 模型");
            return sb.toString();
        }
        sb.append("血缘快照对比（基线 ").append(safe(diff.getString("prevSavedAtText"))).append("）");
        sb.append("新增 ").append(diff.getIntValue("addedCount"));
        sb.append(" · 删除 ").append(diff.getIntValue("removedCount"));
        sb.append(" · 变更 ").append(diff.getIntValue("changedCount"));
        sb.append(" · 未变 ").append(diff.getIntValue("unchangedCount"));
        sb.append("（共 ").append(diff.getIntValue("modelCount")).append(" 模型）");
        if (diff.getBooleanValue("identical")) {
            sb.append(" · 与基线一致");
        }
        return sb.toString();
    }

    private static Map<String, JSONObject> indexByModel(List<JSONObject> lineages) {
        Map<String, JSONObject> map = new LinkedHashMap<>();
        if (lineages == null) {
            return map;
        }
        for (JSONObject lineage : lineages) {
            if (lineage == null) {
                continue;
            }
            String model = safe(lineage.getString("model"));
            if (!model.isEmpty()) {
                map.put(lower(model), lineage);
            }
        }
        return map;
    }

    /** 时间格式化（MM-dd HH:mm） */
    public static String formatTime(long ms) {
        if (ms <= 0L) {
            return "—";
        }
        return new SimpleDateFormat("MM-dd HH:mm", Locale.ROOT).format(new Date(ms));
    }

    private static String safe(String raw) {
        return raw == null ? "" : raw.trim();
    }

    private static String lower(String raw) {
        return safe(raw).toLowerCase(Locale.ROOT);
    }
}
