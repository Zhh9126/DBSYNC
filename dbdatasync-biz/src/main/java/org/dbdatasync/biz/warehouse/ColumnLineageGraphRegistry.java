package org.dbdatasync.biz.warehouse;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * SQL 模型列级血缘图示化（纯函数——Wave226：节点-边分层布局 · 影响高亮 · SVG 渲染）。
 *
 * <p>以 Wave225 {@link ColumnLineageImpactRegistry#buildGraph} 的列级血缘图为输入，支持：</p>
 * <ul>
 *   <li>分层布局 {@link #layout}：最长路径分层（源节点层 0，目标节点层 = 源层 + 1 的最大值；
 *       同层按节点首次出现顺序自上而下排布），输出每节点 layer/row/x/y/w/h 坐标 + 画布宽高；
 *       环安全：松弛迭代上限（节点数 + 1 与 64 取小）+ 自引用跳过，回边（目标层 ≤ 源层）标记 back；</li>
 *   <li>影响高亮 {@link #markHighlights}：按 Wave225 影响分析结果标记节点 hl（0 普通 / 1 源 / 2 受影响），
 *       源节点匹配忽略大小写，源列 * 通配该模型全部节点；高亮边 = 源节点出发边或指向受影响节点的传递边；</li>
 *   <li>SVG 渲染 {@link #renderSvg}：viewBox 画布 + 箭头 marker（普通 / 高亮）+ 边三次贝塞尔曲线
 *       （回边自节点底部绕行）+ 节点圆角矩形按高亮着色 + 文本截断 —— 全部文本经 XML 转义；</li>
 *   <li>播报行 {@link #formatDiagramLine}。</li>
 * </ul>
 *
 * @author DBDataSync
 * @version 2.2.2
 * @date 2027-01-02
 */
public final class ColumnLineageGraphRegistry {

    private ColumnLineageGraphRegistry() {
    }

    /** 节点宽（像素） */
    public static final int NODE_WIDTH = 220;

    /** 节点高（像素） */
    public static final int NODE_HEIGHT = 38;

    /** 层间水平间距（像素） */
    public static final int LAYER_GAP = 90;

    /** 同层节点垂直间距（像素） */
    public static final int ROW_GAP = 20;

    /** 画布内边距（像素） */
    public static final int PADDING = 24;

    /** 节点标签最大字符数（超出截断加省略号） */
    public static final int LABEL_MAX = 28;

    /** 高亮级别：普通节点 */
    public static final int HL_NONE = 0;

    /** 高亮级别：源节点 */
    public static final int HL_SOURCE = 1;

    /** 高亮级别：受影响节点 */
    public static final int HL_IMPACTED = 2;

    /** 分层松弛迭代上限（环安全——层数不超过该值） */
    private static final int MAX_DEPTH = 64;

    /** 画布最小宽（像素） */
    private static final int MIN_WIDTH = 360;

    /** 画布最小高（像素） */
    private static final int MIN_HEIGHT = 96;

    /** 星号列（通配任意列） */
    private static final String STAR = "*";

    // ---------------------------------------------------------------- 分层布局

    /**
     * 分层布局（纯函数，可单测）：列级血缘图（nodes / edges）→ 每节点坐标 + 画布宽高。
     *
     * <p>输出：nodes[{id, model, column, source, target, layer, row, x, y, w, h, hl}] /
     * edges[{..., hl, back}] / layers（每层节点 id 列表）/ nodeCount / edgeCount / layerCount /
     * width / height / sourceCount / highlightCount。空图返回 nodeCount=0 + width=height=0。</p>
     */
    public static JSONObject layout(JSONObject graph) {
        JSONArray nodesIn = graph == null ? null : graph.getJSONArray("nodes");
        JSONArray edgesIn = graph == null ? null : graph.getJSONArray("edges");
        JSONArray edges = edgesIn == null ? new JSONArray() : edgesIn;
        JSONObject out = new JSONObject();
        if (nodesIn == null || nodesIn.isEmpty()) {
            out.put("nodes", new JSONArray());
            out.put("edges", new JSONArray());
            out.put("layers", new JSONArray());
            out.put("nodeCount", Integer.valueOf(0));
            out.put("edgeCount", Integer.valueOf(0));
            out.put("layerCount", Integer.valueOf(0));
            out.put("highlightCount", Integer.valueOf(0));
            out.put("sourceCount", Integer.valueOf(0));
            out.put("width", Integer.valueOf(0));
            out.put("height", Integer.valueOf(0));
            return out;
        }

        Map<String, JSONObject> nodeMap = new LinkedHashMap<>();
        List<String> order = new ArrayList<>();
        for (int i = 0; i < nodesIn.size(); i++) {
            JSONObject n = nodesIn.getJSONObject(i);
            if (n == null) {
                continue;
            }
            String id = safe(n.getString("id"));
            if (id.isEmpty()) {
                continue;
            }
            String key = lower(id);
            if (nodeMap.containsKey(key)) {
                continue;
            }
            JSONObject copy = new JSONObject();
            copy.putAll(n);
            copy.put("id", id);
            copy.put("layer", Integer.valueOf(0));
            copy.put("row", Integer.valueOf(0));
            copy.put("x", Integer.valueOf(0));
            copy.put("y", Integer.valueOf(0));
            copy.put("w", Integer.valueOf(NODE_WIDTH));
            copy.put("h", Integer.valueOf(NODE_HEIGHT));
            copy.put("hl", Integer.valueOf(HL_NONE));
            nodeMap.put(key, copy);
            order.add(key);
        }
        if (order.isEmpty()) {
            out.put("nodes", new JSONArray());
            out.put("edges", new JSONArray());
            out.put("layers", new JSONArray());
            out.put("nodeCount", Integer.valueOf(0));
            out.put("edgeCount", Integer.valueOf(0));
            out.put("layerCount", Integer.valueOf(0));
            out.put("highlightCount", Integer.valueOf(0));
            out.put("sourceCount", Integer.valueOf(0));
            out.put("width", Integer.valueOf(0));
            out.put("height", Integer.valueOf(0));
            return out;
        }

        Map<String, Integer> layers = new LinkedHashMap<>();
        for (String key : order) {
            layers.put(key, Integer.valueOf(0));
        }
        int maxIter = Math.min(order.size() + 1, MAX_DEPTH);
        boolean changed = true;
        int iter = 0;
        while (changed && iter < maxIter) {
            changed = false;
            iter++;
            for (int i = 0; i < edges.size(); i++) {
                JSONObject e = edges.getJSONObject(i);
                if (e == null) {
                    continue;
                }
                String f = lower(e.getString("from"));
                String t = lower(e.getString("to"));
                if (f.equals(t) || !layers.containsKey(f) || !layers.containsKey(t)) {
                    continue;
                }
                int cand = layers.get(f).intValue() + 1;
                if (cand > layers.get(t).intValue() && cand < MAX_DEPTH) {
                    layers.put(t, Integer.valueOf(cand));
                    changed = true;
                }
            }
        }

        int maxLayer = 0;
        for (Integer v : layers.values()) {
            if (v.intValue() > maxLayer) {
                maxLayer = v.intValue();
            }
        }
        int layerCount = maxLayer + 1;
        int[] rows = new int[layerCount];
        int maxRows = 0;
        for (String key : order) {
            int layer = layers.get(key).intValue();
            int row = rows[layer]++;
            JSONObject n = nodeMap.get(key);
            n.put("layer", Integer.valueOf(layer));
            n.put("row", Integer.valueOf(row));
            n.put("x", Integer.valueOf(PADDING + layer * (NODE_WIDTH + LAYER_GAP)));
            n.put("y", Integer.valueOf(PADDING + row * (NODE_HEIGHT + ROW_GAP)));
            if (rows[layer] > maxRows) {
                maxRows = rows[layer];
            }
        }
        int width = Math.max(MIN_WIDTH, PADDING * 2 + layerCount * NODE_WIDTH + (layerCount - 1) * LAYER_GAP);
        int height = Math.max(MIN_HEIGHT, PADDING * 2 + maxRows * NODE_HEIGHT + (maxRows - 1) * ROW_GAP);

        JSONArray edgeOut = new JSONArray();
        for (int i = 0; i < edges.size(); i++) {
            JSONObject e = edges.getJSONObject(i);
            if (e == null) {
                continue;
            }
            String f = lower(e.getString("from"));
            String t = lower(e.getString("to"));
            if (!nodeMap.containsKey(f) || !nodeMap.containsKey(t)) {
                continue;
            }
            JSONObject ce = new JSONObject();
            ce.putAll(e);
            ce.put("hl", Boolean.FALSE);
            ce.put("back", Boolean.valueOf(isBackEdge(nodeMap.get(f), nodeMap.get(t))));
            edgeOut.add(ce);
        }

        JSONArray nodeOut = new JSONArray();
        for (String key : order) {
            nodeOut.add(nodeMap.get(key));
        }
        out.put("nodes", nodeOut);
        out.put("edges", edgeOut);
        out.put("layers", layerIds(order, nodeMap, layerCount));
        out.put("nodeCount", Integer.valueOf(nodeOut.size()));
        out.put("edgeCount", Integer.valueOf(edgeOut.size()));
        out.put("layerCount", Integer.valueOf(layerCount));
        out.put("highlightCount", Integer.valueOf(0));
        out.put("sourceCount", Integer.valueOf(0));
        out.put("width", Integer.valueOf(width));
        out.put("height", Integer.valueOf(height));
        return out;
    }

    private static boolean isBackEdge(JSONObject src, JSONObject tgt) {
        return src.getIntValue("x") >= tgt.getIntValue("x");
    }

    private static JSONArray layerIds(List<String> order, Map<String, JSONObject> nodeMap, int layerCount) {
        List<JSONArray> buckets = new ArrayList<>();
        for (int i = 0; i < layerCount; i++) {
            buckets.add(new JSONArray());
        }
        for (String key : order) {
            JSONObject n = nodeMap.get(key);
            int layer = n.getIntValue("layer");
            if (layer >= 0 && layer < layerCount) {
                buckets.get(layer).add(n.getString("id"));
            }
        }
        JSONArray out = new JSONArray();
        out.addAll(buckets);
        return out;
    }

    // ---------------------------------------------------------------- 影响高亮

    /**
     * 影响高亮标记（纯函数，可单测）：按 Wave225 影响分析结果（sourceModel / sourceColumn / impacted[]）
     * 标记节点高亮级别与高亮边。
     *
     * <p>节点：源节点（模型匹配忽略大小写；源列 * 通配该模型全部节点，否则列匹配或节点为 * 通配）→ hl=1；
     * 受影响节点（impacted[].node 忽略大小写匹配）→ hl=2；其余 hl=0。
     * 边：源节点出发且目标为源/受影响 → 高亮；目标为受影响节点 → 高亮（传递路径）。</p>
     */
    public static JSONObject markHighlights(JSONObject layout, JSONObject impact) {
        if (layout == null || impact == null) {
            return layout;
        }
        String srcModel = safe(impact.getString("sourceModel"));
        String srcCol = safe(impact.getString("sourceColumn"));
        if (srcCol.isEmpty()) {
            srcCol = STAR;
        }
        Set<String> impactedKeys = new LinkedHashSet<>();
        JSONArray impacted = impact.getJSONArray("impacted");
        if (impacted != null) {
            for (int i = 0; i < impacted.size(); i++) {
                JSONObject it = impacted.getJSONObject(i);
                if (it != null) {
                    String node = safe(it.getString("node"));
                    if (!node.isEmpty()) {
                        impactedKeys.add(lower(node));
                    }
                }
            }
        }
        JSONArray nodesIn = layout.getJSONArray("nodes");
        JSONArray nodeOut = new JSONArray();
        Map<String, Integer> hlByKey = new LinkedHashMap<>();
        int sourceCount = 0;
        int highlightCount = 0;
        for (int i = 0; nodesIn != null && i < nodesIn.size(); i++) {
            JSONObject n = nodesIn.getJSONObject(i);
            if (n == null) {
                continue;
            }
            JSONObject copy = new JSONObject();
            copy.putAll(n);
            String key = lower(n.getString("id"));
            int hl = HL_NONE;
            if (!srcModel.isEmpty() && isSourceNode(n, srcModel, srcCol)) {
                hl = HL_SOURCE;
            } else if (impactedKeys.contains(key)) {
                hl = HL_IMPACTED;
            }
            copy.put("hl", Integer.valueOf(hl));
            hlByKey.put(key, Integer.valueOf(hl));
            if (hl == HL_SOURCE) {
                sourceCount++;
            } else if (hl == HL_IMPACTED) {
                highlightCount++;
            }
            nodeOut.add(copy);
        }
        JSONArray edgesIn = layout.getJSONArray("edges");
        JSONArray edgeOut = new JSONArray();
        for (int i = 0; edgesIn != null && i < edgesIn.size(); i++) {
            JSONObject e = edgesIn.getJSONObject(i);
            if (e == null) {
                continue;
            }
            JSONObject copy = new JSONObject();
            copy.putAll(e);
            Integer shl = hlByKey.get(lower(e.getString("from")));
            Integer thl = hlByKey.get(lower(e.getString("to")));
            int s = shl == null ? HL_NONE : shl.intValue();
            int t = thl == null ? HL_NONE : thl.intValue();
            boolean hlEdge = (s == HL_SOURCE && t > 0) || (s > 0 && t == HL_IMPACTED);
            copy.put("hl", Boolean.valueOf(hlEdge));
            edgeOut.add(copy);
        }
        JSONObject out = new JSONObject();
        out.putAll(layout);
        out.put("nodes", nodeOut);
        out.put("edges", edgeOut);
        out.put("nodeCount", Integer.valueOf(nodeOut.size()));
        out.put("edgeCount", Integer.valueOf(edgeOut.size()));
        out.put("sourceCount", Integer.valueOf(sourceCount));
        out.put("highlightCount", Integer.valueOf(highlightCount));
        return out;
    }

    private static boolean isSourceNode(JSONObject node, String srcModel, String srcCol) {
        String model = safe(node.getString("model"));
        String column = safe(node.getString("column"));
        if (model.isEmpty() || !model.equalsIgnoreCase(srcModel)) {
            return false;
        }
        if (STAR.equals(srcCol)) {
            return true;
        }
        return STAR.equals(column) || column.equalsIgnoreCase(srcCol);
    }

    // ---------------------------------------------------------------- SVG 渲染

    /**
     * SVG 渲染（纯函数，可单测）：布局结果 → 完整 SVG 字符串（节点圆角矩形 + 文本 + 边曲线 + 箭头）。
     * 空布局返回空串；所有文本 / 属性经 XML 转义。
     */
    public static String renderSvg(JSONObject layout) {
        if (layout == null) {
            return "";
        }
        JSONArray nodes = layout.getJSONArray("nodes");
        if (nodes == null || nodes.isEmpty()) {
            return "";
        }
        int width = layout.getIntValue("width");
        int height = layout.getIntValue("height");
        Map<String, JSONObject> nodeMap = new LinkedHashMap<>();
        for (int i = 0; i < nodes.size(); i++) {
            JSONObject n = nodes.getJSONObject(i);
            if (n != null) {
                nodeMap.put(lower(n.getString("id")), n);
            }
        }
        StringBuilder sb = new StringBuilder();
        sb.append("<svg xmlns=\"http://www.w3.org/2000/svg\" role=\"img\" viewBox=\"0 0 ")
                .append(width).append(' ').append(height).append("\" width=\"").append(width)
                .append("\" height=\"").append(height).append("\" class=\"wh-lineage-svg\">");
        sb.append("<title>").append(escapeXml("列级血缘图示（节点 " + nodeMap.size()
                + " · 边 " + layout.getIntValue("edgeCount") + "）")).append("</title>");
        sb.append("<defs>");
        sb.append(arrowMarker("whLineageArrow", "#8c959f"));
        sb.append(arrowMarker("whLineageArrowHl", "#dc2626"));
        sb.append("</defs>");

        sb.append("<g class=\"wh-lineage-edges\" fill=\"none\" stroke-width=\"1.6\">");
        JSONArray edges = layout.getJSONArray("edges");
        for (int i = 0; edges != null && i < edges.size(); i++) {
            JSONObject e = edges.getJSONObject(i);
            if (e == null) {
                continue;
            }
            JSONObject s = nodeMap.get(lower(e.getString("from")));
            JSONObject t = nodeMap.get(lower(e.getString("to")));
            if (s == null || t == null) {
                continue;
            }
            boolean hl = e.getBooleanValue("hl");
            boolean back = e.getBooleanValue("back");
            String d = back ? backPath(s, t) : forwardPath(s, t);
            sb.append("<path class=\"wh-lineage-edge").append(hl ? " hl" : "")
                    .append("\" d=\"").append(d).append("\" stroke=\"")
                    .append(hl ? "#dc2626" : "#8c959f").append("\" marker-end=\"url(#")
                    .append(hl ? "whLineageArrowHl" : "whLineageArrow")
                    .append(")\" data-from=\"").append(escapeXml(safe(e.getString("from"))))
                    .append("\" data-to=\"").append(escapeXml(safe(e.getString("to"))))
                    .append("\"/>");
        }
        sb.append("</g>");

        sb.append("<g class=\"wh-lineage-nodes\" font-family=\"Segoe UI, Arial, sans-serif\" font-size=\"12\">");
        for (int i = 0; i < nodes.size(); i++) {
            JSONObject n = nodes.getJSONObject(i);
            if (n == null) {
                continue;
            }
            int hl = n.getIntValue("hl");
            String fill = hl == HL_SOURCE ? "#dbeafe" : (hl == HL_IMPACTED ? "#fee2e2" : "#f6f8fa");
            String stroke = hl == HL_SOURCE ? "#2563eb" : (hl == HL_IMPACTED ? "#dc2626" : "#d0d7de");
            String textColor = hl == HL_SOURCE ? "#1e3a8a" : (hl == HL_IMPACTED ? "#7f1d1d" : "#24292f");
            int x = n.getIntValue("x");
            int y = n.getIntValue("y");
            int w = n.getIntValue("w");
            int h = n.getIntValue("h");
            String id = safe(n.getString("id"));
            sb.append("<g class=\"wh-lineage-node")
                    .append(hl == HL_SOURCE ? " hl-source" : (hl == HL_IMPACTED ? " hl-impacted" : ""))
                    .append("\" data-id=\"").append(escapeXml(id)).append("\">");
            sb.append("<rect x=\"").append(x).append("\" y=\"").append(y)
                    .append("\" width=\"").append(w).append("\" height=\"").append(h)
                    .append("\" rx=\"8\" ry=\"8\" fill=\"").append(fill)
                    .append("\" stroke=\"").append(stroke).append("\" stroke-width=\"")
                    .append(hl > HL_NONE ? "1.6" : "1").append("\"/>");
            sb.append("<text x=\"").append(x + 10).append("\" y=\"").append(y + h / 2 + 4)
                    .append("\" fill=\"").append(textColor).append("\">")
                    .append(escapeXml(truncate(id))).append("</text>");
            sb.append("</g>");
        }
        sb.append("</g>");
        sb.append("</svg>");
        return sb.toString();
    }

    private static String arrowMarker(String id, String color) {
        return "<marker id=\"" + id + "\" viewBox=\"0 0 10 10\" refX=\"9\" refY=\"5\" markerWidth=\"7\" markerHeight=\"7\" orient=\"auto-start-reverse\">"
                + "<path d=\"M 0 0 L 10 5 L 0 10 z\" fill=\"" + color + "\"/></marker>";
    }

    private static String forwardPath(JSONObject s, JSONObject t) {
        int sx = s.getIntValue("x") + s.getIntValue("w");
        int sy = s.getIntValue("y") + s.getIntValue("h") / 2;
        int tx = t.getIntValue("x");
        int ty = t.getIntValue("y") + t.getIntValue("h") / 2;
        int dx = (tx - sx) / 2;
        return "M " + sx + "," + sy + " C " + (sx + dx) + "," + sy + " " + (tx - dx) + "," + ty + " " + tx + "," + ty;
    }

    private static String backPath(JSONObject s, JSONObject t) {
        int sx = s.getIntValue("x") + s.getIntValue("w") / 2;
        int sy = s.getIntValue("y") + s.getIntValue("h");
        int tx = t.getIntValue("x") + t.getIntValue("w") / 2;
        int ty = t.getIntValue("y") + t.getIntValue("h");
        int midY = Math.max(sy, ty) + 24;
        return "M " + sx + "," + sy + " C " + sx + "," + midY + " " + tx + "," + midY + " " + tx + "," + ty;
    }

    /** XML 转义（元素文本与属性值通用） */
    public static String escapeXml(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder(raw.length() + 16);
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            switch (c) {
                case '&':
                    sb.append("&amp;");
                    break;
                case '<':
                    sb.append("&lt;");
                    break;
                case '>':
                    sb.append("&gt;");
                    break;
                case '"':
                    sb.append("&quot;");
                    break;
                case '\'':
                    sb.append("&#39;");
                    break;
                default:
                    sb.append(c);
            }
        }
        return sb.toString();
    }

    /** 标签截断（超长取前 LABEL_MAX - 1 字符 + 省略号） */
    public static String truncate(String label) {
        String s = safe(label);
        if (s.length() <= LABEL_MAX) {
            return s;
        }
        return s.substring(0, LABEL_MAX - 1) + "…";
    }

    // ---------------------------------------------------------------- 播报行

    /** 图示播报行（纯函数）：列级血缘图示 节点 5 · 边 3 · 分层 3 层 · 画布 856×140 · 高亮 源 1 · 受影响 2 节点 */
    public static String formatDiagramLine(JSONObject layout) {
        if (layout == null || layout.getIntValue("nodeCount") <= 0) {
            return "列级血缘图示 暂无列级血缘数据";
        }
        StringBuilder sb = new StringBuilder();
        sb.append("列级血缘图示 节点 ").append(layout.getIntValue("nodeCount"))
                .append(" · 边 ").append(layout.getIntValue("edgeCount"))
                .append(" · 分层 ").append(layout.getIntValue("layerCount")).append(" 层")
                .append(" · 画布 ").append(layout.getIntValue("width")).append("×")
                .append(layout.getIntValue("height"));
        int impacted = layout.getIntValue("highlightCount");
        int source = layout.getIntValue("sourceCount");
        if (impacted > 0 || source > 0) {
            sb.append(" · 高亮 源 ").append(source).append(" · 受影响 ").append(impacted).append(" 节点");
        }
        return sb.toString();
    }

    private static String safe(String raw) {
        return raw == null ? "" : raw.trim();
    }

    private static String lower(String raw) {
        return safe(raw).toLowerCase(Locale.ROOT);
    }
}
