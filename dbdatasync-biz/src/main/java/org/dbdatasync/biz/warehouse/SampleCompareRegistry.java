package org.dbdatasync.biz.warehouse;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 行级抽样比对（纯函数——Wave235，对标数据管理平台一致性校验「抽样比对」）。
 *
 * <p>同一批行（两侧同 key 有序取前 N——结构对比已保证主键一致前提）逐行逐列值比对：
 * 行缺失（missingInSource / missingInTarget）+ 列值不一致（valueMismatch——行键+列名+两侧值）+ 汇总统计。
 * 抽样 SQL 方言（ORDER BY key 取前 N）：Oracle FETCH FIRST / MySQL·PG LIMIT；
 * 行数据由 SampleCompareService 经 JDBC 取回后传入（纯函数不碰 IO）。</p>
 *
 * <p>Wave236 扩展：identical 一致判定 / summarizeByColumn 按列差异聚合 / resolveTable 分表名归一（源表与目标表名不同）/
 * buildDiffExport 差异明细 CSV 导出。</p>
 *
 * @author DBDataSync
 * @version 2.2.1
 * @date 2027-01-02
 */
public final class SampleCompareRegistry {

    private SampleCompareRegistry() {
    }

    /** 抽样行数缺省 */
    public static final int DEFAULT_SAMPLE_SIZE = 100;

    /** 抽样行数上限 */
    public static final int MAX_SAMPLE_SIZE = 10000;

    /**
     * 抽样行数归一（纯函数，可单测）：缺省 100 · 1~10000；非法拒绝。
     */
    public static int normalizeSampleSize(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return DEFAULT_SAMPLE_SIZE;
        }
        int v;
        try {
            v = Integer.parseInt(raw.trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("抽样行数必须为整数: " + raw);
        }
        if (v < 1 || v > MAX_SAMPLE_SIZE) {
            throw new IllegalArgumentException("抽样行数须在 1~" + MAX_SAMPLE_SIZE + " 之间: " + v);
        }
        return v;
    }

    /**
     * 比对列清单解析（纯函数，可单测）：逗号分隔去空白；空 → null（全部列参与比对）；
     * 列名含非法字符（引号/分号）拒绝——防注入。
     */
    public static List<String> parseColumns(String rawColumns) {
        if (rawColumns == null || rawColumns.trim().isEmpty()) {
            return null;
        }
        List<String> out = new ArrayList<>();
        for (String part : rawColumns.split(",")) {
            String c = part.trim();
            if (c.isEmpty()) {
                continue;
            }
            if (!c.matches("[A-Za-z0-9_]+")) {
                throw new IllegalArgumentException("列名格式非法（仅字母数字下划线）: " + c);
            }
            boolean dup = false;
            for (String existing : out) {
                if (existing.equalsIgnoreCase(c)) {
                    dup = true;
                    break;
                }
            }
            if (!dup) {
                out.add(c);
            }
        }
        return out.isEmpty() ? null : out;
    }

    /**
     * 抽样 SQL 构造（纯函数，可单测）：ORDER BY keyColumn 有序取前 N。
     * Oracle FETCH FIRST n ROWS ONLY / MySQL·PG LIMIT n；标识符已校验防注入。
     */
    public static String buildSampleSql(String connectorType, String table, String keyColumn,
                                        int sampleSize, List<String> columns) {
        String t = validateIdent(table, "表名");
        String key = validateIdent(keyColumn, "排序列");
        String colList = "*";
        if (columns != null && !columns.isEmpty()) {
            StringBuilder sb = new StringBuilder();
            for (String c : columns) {
                if (sb.length() > 0) {
                    sb.append(", ");
                }
                sb.append(validateIdent(c, "列名"));
            }
            colList = sb.toString();
        }
        int n = sampleSize < 1 ? DEFAULT_SAMPLE_SIZE : Math.min(sampleSize, MAX_SAMPLE_SIZE);
        boolean oracle = "Oracle".equalsIgnoreCase(connectorType == null ? "" : connectorType.trim());
        String limit = oracle ? " FETCH FIRST " + n + " ROWS ONLY" : " LIMIT " + n;
        return "SELECT " + colList + " FROM " + t + " ORDER BY " + key + limit;
    }

    /**
     * 行级差异（纯函数，可单测）：两侧行集（行=列名→值 Map 的列表）按 keyColumn 对齐 →
     * 逐行逐列比对（列清单空 → 全列）。值比较：null 均空视为等；数值字符串按字面比（不做数值归一——如实差异）。
     *
     * 输出：sampleSize / comparedRows / matchedRows / mismatchRows / missingInSource /
     * missingInTarget / valueMismatch（[{key, column, source, target}]）/ comparedColumns /
     * mismatchColumns / summaryLine。
     */
    public static JSONObject diffRows(List<Map<String, Object>> sourceRows, List<Map<String, Object>> targetRows,
                                      String keyColumn, List<String> columns) {
        String key = validateIdent(keyColumn, "排序列");
        Map<String, Map<String, Object>> sourceByKey = indexByKey(sourceRows, key);
        Map<String, Map<String, Object>> targetByKey = indexByKey(targetRows, key);
        List<JSONObject> missingInSource = new ArrayList<>();
        List<JSONObject> missingInTarget = new ArrayList<>();
        List<JSONObject> valueMismatch = new ArrayList<>();
        Set<String> comparedColumns = new LinkedHashSet<>();
        int mismatchRows = 0;
        // 行缺失
        for (Map.Entry<String, Map<String, Object>> e : targetByKey.entrySet()) {
            if (!sourceByKey.containsKey(e.getKey())) {
                JSONObject miss = new JSONObject();
                miss.put("key", e.getKey());
                miss.put("side", "SOURCE");
                missingInSource.add(miss);
            }
        }
        for (Map.Entry<String, Map<String, Object>> e : sourceByKey.entrySet()) {
            if (!targetByKey.containsKey(e.getKey())) {
                JSONObject miss = new JSONObject();
                miss.put("key", e.getKey());
                miss.put("side", "TARGET");
                missingInTarget.add(miss);
            }
        }
        // 列值比对（交集行）
        Set<String> mismatchColumns = new LinkedHashSet<>();
        for (Map.Entry<String, Map<String, Object>> e : sourceByKey.entrySet()) {
            Map<String, Object> src = e.getValue();
            Map<String, Object> tgt = targetByKey.get(e.getKey());
            if (tgt == null) {
                continue;
            }
            List<String> cols = columns;
            if (cols == null || cols.isEmpty()) {
                cols = unionKeys(src, tgt);
            }
            boolean rowMismatch = false;
            for (String col : cols) {
                if (col.equals(key)) {
                    continue;
                }
                comparedColumns.add(col);
                Object sv = src.get(col.toUpperCase(Locale.ROOT)) != null ? src.get(col.toUpperCase(Locale.ROOT)) : src.get(col);
                Object tv = tgt.get(col.toUpperCase(Locale.ROOT)) != null ? tgt.get(col.toUpperCase(Locale.ROOT)) : tgt.get(col);
                if (!valueEquals(sv, tv)) {
                    JSONObject mm = new JSONObject();
                    mm.put("key", e.getKey());
                    mm.put("column", col);
                    mm.put("source", sv == null ? null : String.valueOf(sv));
                    mm.put("target", tv == null ? null : String.valueOf(tv));
                    valueMismatch.add(mm);
                    mismatchColumns.add(col);
                    rowMismatch = true;
                }
            }
            if (rowMismatch) {
                mismatchRows++;
            }
        }
        int comparedRows = 0;
        for (String k : sourceByKey.keySet()) {
            if (targetByKey.containsKey(k)) {
                comparedRows++;
            }
        }
        JSONObject out = new JSONObject();
        out.put("keyColumn", key);
        out.put("comparedRows", comparedRows);
        out.put("matchedRows", comparedRows - mismatchRows);
        out.put("mismatchRows", mismatchRows);
        out.put("missingInSource", missingInSource);
        out.put("missingInTarget", missingInTarget);
        out.put("valueMismatch", valueMismatch);
        JSONArray colArr = new JSONArray();
        colArr.addAll(comparedColumns);
        out.put("comparedColumns", colArr);
        JSONArray mmColArr = new JSONArray();
        mmColArr.addAll(mismatchColumns);
        out.put("mismatchColumns", mmColArr);
        out.put("summaryLine", formatSummaryLine(out));
        out.put("identical", isIdentical(out));
        return out;
    }

    /**
     * 一致判定（纯函数，可单测）：无源缺失、无目标缺失、无值不一致且不一致行为 0 → true；
     * diff 为空 → false（无法判定）。
     */
    public static boolean isIdentical(JSONObject diff) {
        if (diff == null) {
            return false;
        }
        JSONArray missSrc = diff.getJSONArray("missingInSource");
        JSONArray missTgt = diff.getJSONArray("missingInTarget");
        JSONArray mm = diff.getJSONArray("valueMismatch");
        int missSrcN = missSrc == null ? 0 : missSrc.size();
        int missTgtN = missTgt == null ? 0 : missTgt.size();
        int mmN = mm == null ? 0 : mm.size();
        return missSrcN == 0 && missTgtN == 0 && mmN == 0 && diff.getIntValue("mismatchRows") == 0;
    }

    /**
     * 按列差异聚合（纯函数，可单测）：valueMismatch 按 column 计数 → [{column, mismatchCount}]；
     * 排序 mismatchCount 降序 → column 升序（忽略大小写）；空/null 容错；column 空跳过。
     */
    public static JSONArray summarizeByColumn(JSONObject diff) {
        JSONArray out = new JSONArray();
        if (diff == null) {
            return out;
        }
        JSONArray mm = diff.getJSONArray("valueMismatch");
        if (mm == null || mm.isEmpty()) {
            return out;
        }
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (int i = 0; i < mm.size(); i++) {
            JSONObject item = mm.getJSONObject(i);
            if (item == null) {
                continue;
            }
            String col = item.getString("column");
            if (col == null || col.trim().isEmpty()) {
                continue;
            }
            String c = col.trim();
            Integer old = counts.get(c);
            counts.put(c, old == null ? 1 : old + 1);
        }
        List<Map.Entry<String, Integer>> list = new ArrayList<>(counts.entrySet());
        list.sort((a, b) -> {
            int c = Integer.compare(b.getValue(), a.getValue());
            return c != 0 ? c : a.getKey().compareToIgnoreCase(b.getKey());
        });
        for (Map.Entry<String, Integer> e : list) {
            JSONObject o = new JSONObject();
            o.put("column", e.getKey());
            o.put("mismatchCount", e.getValue());
            out.add(o);
        }
        return out;
    }

    /**
     * 分表名归一（纯函数，可单测）：sideTable 非空 → 使用 sideTable（去空白）；
     * 否则回落 table（两侧同表名·向后兼容 Wave235 语义）。
     */
    public static String resolveTable(String table, String sideTable) {
        String side = sideTable == null ? "" : sideTable.trim();
        if (!side.isEmpty()) {
            return side;
        }
        return table == null ? "" : table.trim();
    }

    /**
     * 差异导出播报行（纯函数，可单测）：
     * 「差异导出：明细 3 行（源缺失 1 · 目标缺失 1 · 值不一致 1）· 文件 warehouse-sample-diff-时间戳.csv」。
     */
    public static String formatDiffExportLine(int missingInSource, int missingInTarget, int valueMismatch,
                                              String fileName) {
        int total = missingInSource + missingInTarget + valueMismatch;
        return "差异导出：明细 " + total + " 行（源缺失 " + missingInSource + " · 目标缺失 " + missingInTarget
                + " · 值不一致 " + valueMismatch + "）· 文件 " + (fileName == null ? "" : fileName);
    }

    /**
     * 差异明细 CSV 导出（纯函数，可单测）：表头 type,key,column,source,target；
     * 行顺序——MISSING_IN_SOURCE（源缺失：目标有源无）→ MISSING_IN_TARGET（目标缺失：源有目标无）→
     * VALUE_MISMATCH（值不一致：key/column/source/target）；null 值输出空字段；CSV 字段按需引号转义。
     *
     * <p>输出：fileName（warehouse-sample-diff-时间戳.csv）/ rowCount / missingInSourceCount /
     * missingInTargetCount / valueMismatchCount / identical / csv / summaryLine / compareLine / table。</p>
     */
    public static JSONObject buildDiffExport(JSONObject diff) {
        StringBuilder sb = new StringBuilder();
        sb.append("type,key,column,source,target\n");
        int missingSource = 0;
        int missingTarget = 0;
        int mismatch = 0;
        JSONArray missSrc = diff == null ? null : diff.getJSONArray("missingInSource");
        if (missSrc != null) {
            for (int i = 0; i < missSrc.size(); i++) {
                JSONObject m = missSrc.getJSONObject(i);
                String key = m == null ? "" : m.getString("key");
                sb.append("MISSING_IN_SOURCE,").append(csvField(key)).append(",,,\n");
                missingSource++;
            }
        }
        JSONArray missTgt = diff == null ? null : diff.getJSONArray("missingInTarget");
        if (missTgt != null) {
            for (int i = 0; i < missTgt.size(); i++) {
                JSONObject m = missTgt.getJSONObject(i);
                String key = m == null ? "" : m.getString("key");
                sb.append("MISSING_IN_TARGET,").append(csvField(key)).append(",,,\n");
                missingTarget++;
            }
        }
        JSONArray mm = diff == null ? null : diff.getJSONArray("valueMismatch");
        if (mm != null) {
            for (int i = 0; i < mm.size(); i++) {
                JSONObject it = mm.getJSONObject(i);
                if (it == null) {
                    continue;
                }
                sb.append("VALUE_MISMATCH,")
                        .append(csvField(it.getString("key"))).append(',')
                        .append(csvField(it.getString("column"))).append(',')
                        .append(csvField(it.getString("source"))).append(',')
                        .append(csvField(it.getString("target"))).append('\n');
                mismatch++;
            }
        }
        String fileName = "warehouse-sample-diff-"
                + new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(new Date()) + ".csv";
        JSONObject out = new JSONObject();
        out.put("fileName", fileName);
        out.put("rowCount", missingSource + missingTarget + mismatch);
        out.put("missingInSourceCount", missingSource);
        out.put("missingInTargetCount", missingTarget);
        out.put("valueMismatchCount", mismatch);
        out.put("identical", isIdentical(diff));
        out.put("csv", sb.toString());
        out.put("summaryLine", formatDiffExportLine(missingSource, missingTarget, mismatch, fileName));
        if (diff != null) {
            out.put("compareLine", diff.getString("summaryLine"));
            out.put("table", diff.getString("table"));
        }
        return out;
    }

    /** CSV 字段转义（含逗号/引号/换行时双引号包裹 + 引号翻倍） */
    public static String csvField(String raw) {
        String v = raw == null ? "" : raw;
        if (v.indexOf(',') >= 0 || v.indexOf('"') >= 0 || v.indexOf('\n') >= 0 || v.indexOf('\r') >= 0) {
            return '"' + v.replace("\"", "\"\"") + '"';
        }
        return v;
    }

    /**
     * 播报行（纯函数，可单测）：
     * 「抽样比对：对齐 20 行 · 一致 18 · 不一致 2 · 源缺失 1 · 目标缺失 1 · 差异列 2（BAL/STATUS）」。
     */
    public static String formatSummaryLine(JSONObject diff) {
        if (diff == null) {
            return "抽样比对无数据";
        }
        StringBuilder sb = new StringBuilder();
        sb.append("抽样比对：对齐 ").append(diff.getIntValue("comparedRows")).append(" 行");
        sb.append(" · 一致 ").append(diff.getIntValue("matchedRows"));
        sb.append(" · 不一致 ").append(diff.getIntValue("mismatchRows"));
        JSONArray missSrc = diff.getJSONArray("missingInSource");
        JSONArray missTgt = diff.getJSONArray("missingInTarget");
        sb.append(" · 源缺失 ").append(missSrc == null ? 0 : missSrc.size());
        sb.append(" · 目标缺失 ").append(missTgt == null ? 0 : missTgt.size());
        JSONArray mmCols = diff.getJSONArray("mismatchColumns");
        if (mmCols != null && !mmCols.isEmpty()) {
            sb.append(" · 差异列 ").append(mmCols.size()).append("（").append(mmCols.getString(0));
            if (mmCols.size() > 1) {
                sb.append("/").append(mmCols.getString(1));
            }
            sb.append("）");
        }
        return sb.toString();
    }

    /** 行集按键索引（键值字符串化；空键跳过） */
    private static Map<String, Map<String, Object>> indexByKey(List<Map<String, Object>> rows, String key) {
        Map<String, Map<String, Object>> out = new LinkedHashMap<>();
        if (rows != null) {
            for (Map<String, Object> row : rows) {
                if (row == null) {
                    continue;
                }
                Object k = pickKey(row, key);
                if (k == null) {
                    continue;
                }
                out.put(String.valueOf(k), row);
            }
        }
        return out;
    }

    /** 键取值（大小写容错） */
    private static Object pickKey(Map<String, Object> row, String key) {
        if (row.containsKey(key)) {
            return row.get(key);
        }
        return row.get(key.toUpperCase(Locale.ROOT));
    }

    /** 两行列名并集（保序——源在前） */
    private static List<String> unionKeys(Map<String, Object> a, Map<String, Object> b) {
        Set<String> set = new LinkedHashSet<>();
        set.addAll(a.keySet());
        set.addAll(b.keySet());
        List<String> out = new ArrayList<>();
        for (String k : set) {
            if (k != null) {
                out.add(k);
            }
        }
        return out;
    }

    /** 值相等（null==null；字符串化比较——数字字面与字符串如实差异） */
    private static boolean valueEquals(Object a, Object b) {
        if (a == null && b == null) {
            return true;
        }
        if (a == null || b == null) {
            return false;
        }
        return String.valueOf(a).equals(String.valueOf(b));
    }

    /** 标识符校验（防注入——字母数字下划线） */
    private static String validateIdent(String ident, String label) {
        String v = ident == null ? "" : ident.trim();
        if (v.isEmpty()) {
            throw new IllegalArgumentException(label + "不能为空");
        }
        if (!v.matches("[A-Za-z0-9_]+")) {
            throw new IllegalArgumentException(label + "格式非法（仅字母数字下划线）: " + v);
        }
        return v;
    }
}
