package org.dbdatasync.biz.warehouse;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 抽样比对历史留痕（纯函数——Wave237，对标数据管理平台一致性校验「校验报告留档/趋势追溯」）。
 *
 * <p>每次抽样比对（/warehouse/sample-compare/run）的结果自动归档一条历史记录：
 * 两侧连接器/表名、排序列、抽样行数、对齐/一致/不一致行数、源缺失/目标缺失/值不一致计数、
 * 一致判定、差异列清单、按列差异汇总与播报行——落盘由 SampleCompareService 承担（纯函数不碰 IO）。
 * 查询支持关键词（表名/连接器/排序列/播报行，忽略大小写包含）+ 仅差异（onlyDiff）+ 最近 N 条（新 → 旧）。</p>
 *
 * @author DBDataSync
 * @version 2.3.0
 * @date 2027-01-02
 */
public final class SampleCompareHistoryRegistry {

    private SampleCompareHistoryRegistry() {
    }

    /** 历史记录上限（超出裁剪最旧） */
    public static final int MAX_RECORDS = 100;

    /** 查询缺省条数 */
    public static final int DEFAULT_LIMIT = 20;

    /**
     * 历史记录构造（纯函数，可单测）：从抽样比对 diff 结果提取归档字段。
     * diff 为空拒绝；缺省字段按 0 / false / 空串容错。
     *
     * <p>输出：id / at / atText / sourceConnectorId / targetConnectorId / sourceTable / targetTable /
     * keyColumn / sampleSize / comparedRows / matchedRows / mismatchRows / missingInSourceCount /
     * missingInTargetCount / valueMismatchCount / identical / mismatchColumns / columnSummary /
     * summaryLine。</p>
     */
    public static JSONObject buildRecord(JSONObject diff, long at) {
        if (diff == null) {
            throw new IllegalArgumentException("比对结果为空，无法生成历史记录");
        }
        JSONArray missSrc = diff.getJSONArray("missingInSource");
        JSONArray missTgt = diff.getJSONArray("missingInTarget");
        JSONArray mm = diff.getJSONArray("valueMismatch");
        JSONArray mmCols = diff.getJSONArray("mismatchColumns");
        JSONArray colSummary = diff.getJSONArray("columnSummary");
        JSONObject rec = new JSONObject();
        rec.put("id", String.valueOf(at));
        rec.put("at", at);
        rec.put("atText", formatTime(at));
        rec.put("sourceConnectorId", str(diff.getString("sourceConnectorId")));
        rec.put("targetConnectorId", str(diff.getString("targetConnectorId")));
        rec.put("sourceTable", str(diff.getString("sourceTable")));
        rec.put("targetTable", str(diff.getString("targetTable")));
        rec.put("table", str(diff.getString("table")));
        rec.put("keyColumn", str(diff.getString("keyColumn")));
        rec.put("sampleSize", diff.getIntValue("sampleSize"));
        rec.put("comparedRows", diff.getIntValue("comparedRows"));
        rec.put("matchedRows", diff.getIntValue("matchedRows"));
        rec.put("mismatchRows", diff.getIntValue("mismatchRows"));
        rec.put("missingInSourceCount", missSrc == null ? 0 : missSrc.size());
        rec.put("missingInTargetCount", missTgt == null ? 0 : missTgt.size());
        rec.put("valueMismatchCount", mm == null ? 0 : mm.size());
        rec.put("identical", diff.getBooleanValue("identical"));
        JSONArray mmColCopy = new JSONArray();
        if (mmCols != null) {
            for (int i = 0; i < mmCols.size(); i++) {
                mmColCopy.add(mmCols.get(i));
            }
        }
        JSONArray colSumCopy = new JSONArray();
        if (colSummary != null) {
            for (int i = 0; i < colSummary.size(); i++) {
                colSumCopy.add(colSummary.get(i));
            }
        }
        rec.put("mismatchColumns", mmColCopy);
        rec.put("columnSummary", colSumCopy);
        rec.put("summaryLine", str(diff.getString("summaryLine")));
        return rec;
    }

    /**
     * 追加归档（纯函数，可单测）：历史为空/null 容错；record 为空不追加；
     * maxRecords 小于等于 0 → 缺省 MAX_RECORDS；超出上限裁剪最旧（保留最新 maxRecords 条，旧 → 新）。
     */
    public static List<JSONObject> appendRecord(List<JSONObject> history, JSONObject record, int maxRecords) {
        int cap = maxRecords <= 0 ? MAX_RECORDS : Math.min(maxRecords, MAX_RECORDS);
        List<JSONObject> out = new ArrayList<>();
        if (history != null) {
            for (JSONObject h : history) {
                if (h != null) {
                    out.add(h);
                }
            }
        }
        if (record != null) {
            out.add(record);
        }
        if (out.size() > cap) {
            out = new ArrayList<>(out.subList(out.size() - cap, out.size()));
        }
        return out;
    }

    /**
     * 历史查询（纯函数，可单测）：keyword 非空 → 在 sourceTable/targetTable/keyColumn/
     * sourceConnectorId/targetConnectorId/summaryLine 中忽略大小写包含匹配；onlyDiff=true → 仅保留
     * identical=false 的记录；limit 缺省 DEFAULT_LIMIT（1~MAX_RECORDS，非法抛中文消息）；
     * 结果新 → 旧。
     *
     * <p>输出：total（归档总数）/ matched（过滤后条数）/ identicalCount / diffCount / returned /
     * records / totalIdentical / totalDiff / summaryLine。</p>
     */
    public static JSONObject query(List<JSONObject> history, String keyword, boolean onlyDiff, String limitRaw) {
        int limit = normalizeLimit(limitRaw);
        String kw = keyword == null ? "" : keyword.trim().toLowerCase(Locale.ROOT);
        List<JSONObject> all = new ArrayList<>();
        if (history != null) {
            for (JSONObject h : history) {
                if (h != null) {
                    all.add(h);
                }
            }
        }
        int totalIdentical = 0;
        int totalDiff = 0;
        for (JSONObject h : all) {
            if (h.getBooleanValue("identical")) {
                totalIdentical++;
            } else {
                totalDiff++;
            }
        }
        List<JSONObject> matched = new ArrayList<>();
        for (int i = all.size() - 1; i >= 0; i--) {
            JSONObject h = all.get(i);
            boolean identical = h.getBooleanValue("identical");
            if (onlyDiff && identical) {
                continue;
            }
            if (!kw.isEmpty() && !matchesKeyword(h, kw)) {
                continue;
            }
            matched.add(h);
        }
        int identicalCount = 0;
        int diffCount = 0;
        for (JSONObject h : matched) {
            if (h.getBooleanValue("identical")) {
                identicalCount++;
            } else {
                diffCount++;
            }
        }
        List<JSONObject> records = new ArrayList<>();
        for (int i = 0; i < matched.size() && i < limit; i++) {
            records.add(matched.get(i));
        }
        String latestAtText = matched.isEmpty() ? "" : str(matched.get(0).getString("atText"));
        JSONObject out = new JSONObject();
        out.put("total", all.size());
        out.put("matched", matched.size());
        out.put("identicalCount", identicalCount);
        out.put("diffCount", diffCount);
        out.put("totalIdentical", totalIdentical);
        out.put("totalDiff", totalDiff);
        out.put("limit", limit);
        out.put("returned", records.size());
        JSONArray arr = new JSONArray();
        arr.addAll(records);
        out.put("records", arr);
        out.put("summaryLine", formatHistoryLine(matched.size(), identicalCount, diffCount, latestAtText));
        return out;
    }

    /**
     * 历史播报行（纯函数，可单测）：
     * 「比对历史：命中 3 条（一致 1 · 有差异 2）· 最近 2027-01-02 14:40:00」；命中 0 → 「比对历史：尚无记录」。
     */
    public static String formatHistoryLine(int matched, int identicalCount, int diffCount, String latestAtText) {
        if (matched <= 0) {
            return "比对历史：尚无记录";
        }
        StringBuilder sb = new StringBuilder();
        sb.append("比对历史：命中 ").append(matched).append(" 条");
        sb.append("（一致 ").append(identicalCount).append(" · 有差异 ").append(diffCount).append("）");
        if (latestAtText != null && !latestAtText.trim().isEmpty()) {
            sb.append(" · 最近 ").append(latestAtText.trim());
        }
        return sb.toString();
    }

    /**
     * 历史 CSV 导出（纯函数，可单测）：按 keyword/onlyDiff 过滤（全量过滤——不截断）；
     * 表头 17 列：at,atText,sourceConnectorId,targetConnectorId,sourceTable,targetTable,keyColumn,
     * sampleSize,comparedRows,matchedRows,mismatchRows,missingInSourceCount,missingInTargetCount,
     * valueMismatchCount,identical,mismatchColumns,summaryLine；行序 新 → 旧；CSV 字段按需引号转义。
     *
     * <p>输出：fileName（warehouse-sample-compare-history-时间戳.csv）/ rowCount / csv / summaryLine。</p>
     */
    public static JSONObject buildHistoryExport(List<JSONObject> history, String keyword, boolean onlyDiff) {
        String kw = keyword == null ? "" : keyword.trim().toLowerCase(Locale.ROOT);
        StringBuilder sb = new StringBuilder();
        sb.append("at,atText,sourceConnectorId,targetConnectorId,sourceTable,targetTable,keyColumn,"
                + "sampleSize,comparedRows,matchedRows,mismatchRows,missingInSourceCount,missingInTargetCount,"
                + "valueMismatchCount,identical,mismatchColumns,summaryLine\n");
        int rowCount = 0;
        if (history != null) {
            for (int i = history.size() - 1; i >= 0; i--) {
                JSONObject h = history.get(i);
                if (h == null) {
                    continue;
                }
                boolean identical = h.getBooleanValue("identical");
                if (onlyDiff && identical) {
                    continue;
                }
                if (!kw.isEmpty() && !matchesKeyword(h, kw)) {
                    continue;
                }
                sb.append(h.getLongValue("at")).append(',')
                        .append(SampleCompareRegistry.csvField(str(h.getString("atText")))).append(',')
                        .append(SampleCompareRegistry.csvField(str(h.getString("sourceConnectorId")))).append(',')
                        .append(SampleCompareRegistry.csvField(str(h.getString("targetConnectorId")))).append(',')
                        .append(SampleCompareRegistry.csvField(str(h.getString("sourceTable")))).append(',')
                        .append(SampleCompareRegistry.csvField(str(h.getString("targetTable")))).append(',')
                        .append(SampleCompareRegistry.csvField(str(h.getString("keyColumn")))).append(',')
                        .append(h.getIntValue("sampleSize")).append(',')
                        .append(h.getIntValue("comparedRows")).append(',')
                        .append(h.getIntValue("matchedRows")).append(',')
                        .append(h.getIntValue("mismatchRows")).append(',')
                        .append(h.getIntValue("missingInSourceCount")).append(',')
                        .append(h.getIntValue("missingInTargetCount")).append(',')
                        .append(h.getIntValue("valueMismatchCount")).append(',')
                        .append(identical).append(',')
                        .append(SampleCompareRegistry.csvField(joinArray(h.getJSONArray("mismatchColumns")))).append(',')
                        .append(SampleCompareRegistry.csvField(str(h.getString("summaryLine")))).append('\n');
                rowCount++;
            }
        }
        String fileName = "warehouse-sample-compare-history-"
                + new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(new Date()) + ".csv";
        JSONObject out = new JSONObject();
        out.put("fileName", fileName);
        out.put("rowCount", rowCount);
        out.put("csv", sb.toString());
        out.put("summaryLine", "比对历史导出：共 " + rowCount + " 条 · 文件 " + fileName);
        return out;
    }

    /** 查询条数归一（纯函数）：空 → DEFAULT_LIMIT；非整数/非正拒绝；上限 MAX_RECORDS */
    public static int normalizeLimit(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return DEFAULT_LIMIT;
        }
        int v;
        try {
            v = Integer.parseInt(raw.trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("历史条数必须为正整数: " + raw);
        }
        if (v < 1) {
            throw new IllegalArgumentException("历史条数必须为正整数: " + raw);
        }
        return Math.min(v, MAX_RECORDS);
    }

    /** 关键词匹配（忽略大小写包含——表名/连接器/排序列/播报行） */
    private static boolean matchesKeyword(JSONObject h, String kwLower) {
        String[] fields = {"sourceTable", "targetTable", "table", "keyColumn",
                "sourceConnectorId", "targetConnectorId", "summaryLine"};
        for (String f : fields) {
            String v = h.getString(f);
            if (v != null && v.toLowerCase(Locale.ROOT).contains(kwLower)) {
                return true;
            }
        }
        return false;
    }

    /** JSONArray 字符串化（逗号连接） */
    private static String joinArray(JSONArray arr) {
        if (arr == null || arr.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < arr.size(); i++) {
            Object v = arr.get(i);
            if (v == null) {
                continue;
            }
            String s = String.valueOf(v);
            if (s.trim().isEmpty()) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append(';');
            }
            sb.append(s);
        }
        return sb.toString();
    }

    /** 时间格式化 yyyy-MM-dd HH:mm:ss */
    private static String formatTime(long ms) {
        return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT).format(new Date(ms));
    }

    private static String str(String raw) {
        return raw == null ? "" : raw;
    }
}
