/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.biz.warehouse;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Wave210：数仓指标查询执行纯函数层（方向 E 第二步——指标口径编译后取数）。
 *
 * <p>行数限制归一、按库分派分页 SQL 包装（Oracle ROWNUM / 其他 LIMIT）、
 * 结果列名规范化、单元格值格式化、结果摘要与查询历史环形保留——
 * 全部静态纯函数（可单测）；连接执行与落盘由 MetricQueryService 薄封装。</p>
 *
 * @author DBDataSync
 * @version 2.2.0
 * @date 2027-01-01
 */
public final class MetricQueryRegistry {

    private MetricQueryRegistry() {
    }

    /** 默认返回行数上限 */
    public static final int DEFAULT_LIMIT = 100;

    /** 最大返回行数上限 */
    public static final int MAX_LIMIT = 1000;

    /** 查询历史环形保留条数 */
    public static final int MAX_HISTORY = 50;

    /** 历史摘要预览行数 */
    public static final int PREVIEW_ROWS = 5;

    /** 历史查询默认条数 */
    public static final int DEFAULT_HISTORY_LIMIT = 20;

    /** LOB/BLOB 预览阈值（字节/字符） */
    static final int MAX_LOB_PREVIEW = 128;

    /**
     * 行数限制归一（静态纯函数）：空/<=0 → 默认 100；超上限 → 1000。
     */
    static int normalizeLimit(Integer requested) {
        if (requested == null || requested <= 0) {
            return DEFAULT_LIMIT;
        }
        return Math.min(requested, MAX_LIMIT);
    }

    /**
     * 分页包装（静态纯函数，可单测）：按连接器类型分派——
     * Oracle：SELECT * FROM ( sql ) WHERE ROWNUM <= n；
     * MySQL/Kingbase/PostgreSQL/其他：SELECT * FROM ( sql ) t LIMIT n。
     * 编译后口径 SQL 尾随分号剥离；limit 经 normalizeLimit 归一。
     *
     * @param connectorType 连接器类型（如 Oracle / MySQL / Kingbase）
     * @param sql           编译后口径 SQL（只读 SELECT/WITH）
     * @param limit         行数限制
     * @return 可执行分页包装 SQL
     */
    static String wrapPagingSql(String connectorType, String sql, int limit) {
        String s = sql == null ? "" : sql.trim();
        while (s.endsWith(";")) {
            s = s.substring(0, s.length() - 1).trim();
        }
        int n = normalizeLimit(limit);
        String type = connectorType == null ? "" : connectorType.trim().toUpperCase(Locale.ROOT);
        if (type.contains("ORACLE")) {
            return "SELECT * FROM (" + s + ") WHERE ROWNUM <= " + n;
        }
        return "SELECT * FROM (" + s + ") t LIMIT " + n;
    }

    /**
     * 结果列名规范化（静态纯函数，可单测）：转小写 → 去重（重复列加 _2/_3 后缀）→ 空列名 colN。
     */
    static List<String> normalizeColumns(List<String> raw) {
        List<String> out = new ArrayList<>();
        if (raw == null) {
            return out;
        }
        Set<String> used = new LinkedHashSet<>();
        for (int i = 0; i < raw.size(); i++) {
            String name = raw.get(i) == null ? "" : raw.get(i).trim().toLowerCase(Locale.ROOT);
            if (name.isEmpty()) {
                name = "col" + (i + 1);
            }
            String candidate = name;
            int seq = 2;
            while (used.contains(candidate)) {
                candidate = name + "_" + seq;
                seq++;
            }
            used.add(candidate);
            out.add(candidate);
        }
        return out;
    }

    /**
     * 单元格值格式化（静态纯函数，可单测）：null 保持 null；byte[] → 0x 十六进制（超阈值摘要）；
     * Clob/Blob 截断预览；其余 String.valueOf。
     */
    static String formatCell(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof byte[]) {
            byte[] bytes = (byte[]) value;
            if (bytes.length > MAX_LOB_PREVIEW) {
                return "<BLOB " + bytes.length + " bytes>";
            }
            StringBuilder sb = new StringBuilder("0x");
            for (byte b : bytes) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        }
        if (value instanceof java.sql.Clob) {
            try {
                java.sql.Clob clob = (java.sql.Clob) value;
                long len = clob.length();
                String s = clob.getSubString(1, (int) Math.min(len, (long) MAX_LOB_PREVIEW));
                return len > MAX_LOB_PREVIEW ? s + "…(" + len + " chars)" : s;
            } catch (Exception e) {
                return "<CLOB>";
            }
        }
        if (value instanceof java.sql.Blob) {
            try {
                long len = ((java.sql.Blob) value).length();
                return "<BLOB " + len + " bytes>";
            } catch (Exception e) {
                return "<BLOB>";
            }
        }
        return String.valueOf(value);
    }

    /**
     * 历史摘要预览行（静态纯函数，可单测）：取前 maxRows 行（深拷贝为 JSONObject 列表）。
     */
    static List<JSONObject> previewRows(JSONArray rows, int maxRows) {
        List<JSONObject> out = new ArrayList<>();
        if (rows == null || maxRows <= 0) {
            return out;
        }
        for (int i = 0; i < rows.size() && out.size() < maxRows; i++) {
            JSONObject row = rows.getJSONObject(i);
            if (row != null) {
                out.add(new JSONObject(row));
            }
        }
        return out;
    }

    /**
     * 查询历史环形合并（静态纯函数，可单测）：追加一条新记录并淘汰超限最老记录。
     */
    static List<JSONObject> mergeRuns(List<JSONObject> history, JSONObject newRun, int maxKeep) {
        List<JSONObject> out = new ArrayList<>(history == null ? new ArrayList<JSONObject>() : history);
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
     * 查询历史筛选（静态纯函数，可单测）：新 → 旧；metricName 可选过滤（忽略大小写）；
     * limit 缺省 20、上限 MAX_HISTORY。
     */
    static List<JSONObject> filterHistory(List<JSONObject> runs, String metricName, Integer limit) {
        int size = limit == null || limit <= 0
                ? DEFAULT_HISTORY_LIMIT : Math.min(limit, MAX_HISTORY);
        List<JSONObject> out = new ArrayList<>();
        if (runs == null) {
            return out;
        }
        String filter = metricName == null ? "" : metricName.trim();
        for (int i = runs.size() - 1; i >= 0 && out.size() < size; i--) {
            JSONObject run = runs.get(i);
            if (run == null) {
                continue;
            }
            if (!filter.isEmpty() && !filter.equalsIgnoreCase(trimOrEmpty(run.getString("metricName")))) {
                continue;
            }
            out.add(run);
        }
        return out;
    }

    /**
     * 查询历史总数（静态纯函数）：全量条数。
     */
    static int countHistory(List<JSONObject> runs) {
        return runs == null ? 0 : runs.size();
    }

    private static String trimOrEmpty(String raw) {
        return raw == null ? "" : raw.trim();
    }
}
