/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.biz.comparefix;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import org.dbdatasync.biz.ValidateSyncService;
import org.dbdatasync.common.util.NumberUtil;
import org.dbdatasync.common.util.StringUtil;
import org.springframework.stereotype.Component;
import org.springframework.util.Assert;

import javax.annotation.Resource;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * 对比差异修复 SQL 生成（Wave44-C，对标 NineData 自动生成修复 SQL）。
 *
 * <p>读取对比任务（ValidateSyncService.listResultDetails）的差异明细行，
 * 按主键定位生成目标端修复语句（UPDATE / INSERT / DELETE）。
 * 只做语句预览与导出，不连接任何数据库、不执行任何 SQL。</p>
 *
 * <p>明细行结构（TaskDetailProfile 铺平后）：行级 type="rowData"，
 * data 载荷含 content 差异项列表；每个差异项含 msg（"目标缺失"/"数据不一致"/"目标多余"
 * 语义词）、targetTableName、details（field/source/target/pk）、pkFields 与组合 key（"|" 分隔）。</p>
 */
@Component("compareFixService")
public class CompareFixService {

    private static final int DEFAULT_LIMIT = 20;
    private static final int MAX_LIMIT = 100;
    private static final String DEFAULT_DETAIL_STATUS = "fail";
    private static final String ROW_DATA_TYPE = "rowData";
    private static final DateTimeFormatter GENERATED_AT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    @Resource
    private ValidateSyncService validateSyncService;

    /**
     * 生成修复 SQL 预览（只读，不执行）。
     *
     * @param params taskId 必填；detailStatus 可选（默认 fail 仅差异行，all 表示不筛选）；
     *               limit 可选（默认 20，上限 100，按生成语句条数截断）
     * @return {taskId, total, items:[{index, table, key, sql, note}], generatedAt}
     */
    public JSONObject buildFixSql(Map<String, String> params) {
        Map<String, String> safe = params == null ? Collections.emptyMap() : params;
        String taskId = StringUtil.trimToEmpty(safe.get("taskId"));
        Assert.hasText(taskId, "任务ID不能为空");
        String detailStatus = resolveDetailStatus(safe.get("detailStatus"));
        int limit = resolveLimit(safe.get("limit"));

        List<Map<String, Object>> rows = validateSyncService.listResultDetails(taskId, detailStatus, null);
        JSONArray items = new JSONArray();
        if (rows != null) {
            for (Map<String, Object> row : rows) {
                if (items.size() >= limit) {
                    break;
                }
                appendRow(items, limit, row);
            }
        }
        JSONObject result = new JSONObject();
        result.put("taskId", taskId);
        result.put("total", items.size());
        result.put("items", items);
        result.put("generatedAt", LocalDateTime.now().format(GENERATED_AT));
        return result;
    }

    private void appendRow(JSONArray items, int limit, Map<String, Object> row) {
        if (row == null) {
            return;
        }
        String rowType = str(row.get("type"));
        if (!ROW_DATA_TYPE.equals(rowType)) {
            items.add(item(items.size() + 1, tableName(row, null), null, null,
                    "结构/索引类差异(type=" + (rowType == null ? "" : rowType) + ")，不支持行级修复 SQL 生成"));
            return;
        }
        List<Object> contentItems = extractItems(row.get("content"));
        if (contentItems.isEmpty()) {
            items.add(item(items.size() + 1, tableName(row, null), null, null, "差异明细 content 为空，跳过"));
            return;
        }
        for (Object contentItem : contentItems) {
            if (items.size() >= limit) {
                break;
            }
            if (!(contentItem instanceof Map)) {
                items.add(item(items.size() + 1, tableName(row, null), null, null, "差异项格式异常，跳过"));
                continue;
            }
            try {
                items.add(buildStatement(items.size() + 1, row, (Map<String, Object>) contentItem));
            } catch (Exception e) {
                items.add(item(items.size() + 1, tableName(row, null), null, null,
                        "生成异常: " + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage())));
            }
        }
    }

    private JSONObject buildStatement(int index, Map<String, Object> row, Map<String, Object> diffItem) {
        String table = tableName(row, diffItem);
        String msg = str(diffItem.get("msg"));
        List<Map<String, Object>> details = asMapList(diffItem.get("details"));
        StringBuilder note = new StringBuilder(msg == null ? "" : msg);
        String sql = null;
        String key = null;
        if (msg == null || msg.isEmpty()) {
            appendNote(note, "差异项缺少 msg 描述，未生成 SQL");
        } else if (msg.contains("目标缺失")) {
            sql = buildInsert(table, details, note);
        } else if (msg.contains("数据不一致")) {
            sql = buildUpdate(table, diffItem, details, note);
        } else if (msg.contains("目标多余")) {
            sql = buildDelete(table, diffItem, details, note);
        } else {
            appendNote(note, "差异类型无法识别，未生成 SQL");
        }
        if (sql != null) {
            key = primaryKeyDesc(diffItem, details);
        }
        return item(index, table, key, sql, note.length() == 0 ? null : note.toString());
    }

    private String buildInsert(String table, List<Map<String, Object>> details, StringBuilder note) {
        List<String> cols = new ArrayList<>();
        List<String> values = new ArrayList<>();
        for (Map<String, Object> d : details) {
            String field = str(d.get("field"));
            if (field == null || field.isEmpty()) {
                continue;
            }
            cols.add(field);
            values.add(formatValue(d.get("source"), note));
        }
        if (cols.isEmpty() || table == null || table.isEmpty()) {
            appendNote(note, "目标缺失差异缺少字段或表名，未生成 INSERT");
            return null;
        }
        return "INSERT INTO " + table + " (" + String.join(", ", cols) + ") VALUES ("
                + String.join(", ", values) + ")";
    }

    private String buildUpdate(String table, Map<String, Object> diffItem,
                               List<Map<String, Object>> details, StringBuilder note) {
        List<String> sets = new ArrayList<>();
        for (Map<String, Object> d : details) {
            if (Boolean.parseBoolean(String.valueOf(d.get("pk")))) {
                continue;
            }
            String field = str(d.get("field"));
            if (field == null || field.isEmpty()) {
                continue;
            }
            sets.add(field + " = " + formatValue(d.get("target"), note));
        }
        List<Object[]> pk = resolvePrimaryKey(diffItem, details, false);
        if (sets.isEmpty() || table == null || table.isEmpty()) {
            appendNote(note, "数据不一致差异缺少差异列或表名，未生成 UPDATE");
            return null;
        }
        if (pk.isEmpty()) {
            appendNote(note, "缺少主键定位(pkFields/key)，无法生成安全的 WHERE，已跳过该语句");
            return null;
        }
        return "UPDATE " + table + " SET " + String.join(", ", sets) + " WHERE " + whereClause(pk, note);
    }

    private String buildDelete(String table, Map<String, Object> diffItem,
                               List<Map<String, Object>> details, StringBuilder note) {
        List<Object[]> pk = resolvePrimaryKey(diffItem, details, false);
        if (pk.isEmpty()) {
            pk = resolvePrimaryKey(diffItem, details, true);
        }
        if (pk.isEmpty() || table == null || table.isEmpty()) {
            appendNote(note, "目标多余差异缺少主键定位或表名，未生成 DELETE");
            return null;
        }
        return "DELETE FROM " + table + " WHERE " + whereClause(pk, note);
    }

    /**
     * 解析主键定位：优先差异项 pkFields + 组合 key（"|" 分隔，纯数字串转数字裸值）；
     * fallback 取 details 中 pk=true 的 field（值 source 优先，无则 target），allFields 时取全部字段。
     */
    private List<Object[]> resolvePrimaryKey(Map<String, Object> diffItem,
                                             List<Map<String, Object>> details, boolean allFields) {
        List<Object[]> pk = new ArrayList<>();
        Object fields = diffItem.get("pkFields");
        String key = str(diffItem.get("key"));
        if (fields instanceof List && !((List<?>) fields).isEmpty() && StringUtil.isNotBlank(key)) {
            String[] vals = key.split("\\|", -1);
            int i = 0;
            for (Object field : (List<?>) fields) {
                String col = str(field);
                if (col == null || col.isEmpty()) {
                    continue;
                }
                pk.add(new Object[]{col, castKeyValue(i < vals.length ? vals[i] : null)});
                i++;
            }
            if (!pk.isEmpty()) {
                return pk;
            }
        }
        for (Map<String, Object> d : details) {
            boolean pkFlag = Boolean.parseBoolean(String.valueOf(d.get("pk")));
            if (!allFields && !pkFlag) {
                continue;
            }
            String col = str(d.get("field"));
            if (col == null || col.isEmpty()) {
                continue;
            }
            Object value = d.get("source");
            if (value == null) {
                value = d.get("target");
            }
            pk.add(new Object[]{col, value});
        }
        return pk;
    }

    private String primaryKeyDesc(Map<String, Object> diffItem, List<Map<String, Object>> details) {
        List<Object[]> pk = resolvePrimaryKey(diffItem, details, false);
        if (pk.isEmpty()) {
            pk = resolvePrimaryKey(diffItem, details, true);
        }
        if (pk.isEmpty()) {
            return str(diffItem.get("key"));
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < pk.size(); i++) {
            if (i > 0) {
                sb.append(" AND ");
            }
            sb.append(pk.get(i)[0]).append("=").append(pk.get(i)[1] == null ? "NULL" : String.valueOf(pk.get(i)[1]));
        }
        return sb.toString();
    }

    private String whereClause(List<Object[]> pk, StringBuilder note) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < pk.size(); i++) {
            if (i > 0) {
                sb.append(" AND ");
            }
            sb.append(pk.get(i)[0]).append(" = ").append(formatValue(pk.get(i)[1], note));
        }
        return sb.toString();
    }

    /**
     * 值转 SQL 字面量：null→NULL；数字/布尔裸值；字符串加单引号并把内部单引号转成 ''；
     * 未知类型默认按字符串加引号并 note 标注。
     */
    private String formatValue(Object value, StringBuilder note) {
        if (value == null) {
            return "NULL";
        }
        if (value instanceof Number || value instanceof Boolean) {
            return String.valueOf(value);
        }
        if (value instanceof String) {
            return quote((String) value);
        }
        appendNote(note, "未知类型 " + value.getClass().getSimpleName() + " 默认按字符串加引号处理");
        return quote(String.valueOf(value));
    }

    private String quote(String s) {
        return "'" + (s == null ? "" : s.replace("'", "''")) + "'";
    }

    private Object castKeyValue(String raw) {
        if (raw == null) {
            return null;
        }
        if (raw.matches("-?\\d+")) {
            try {
                return Long.parseLong(raw);
            } catch (NumberFormatException e) {
                return raw;
            }
        }
        return raw;
    }

    private String resolveDetailStatus(String raw) {
        String status = StringUtil.trimToEmpty(raw);
        if (status.isEmpty()) {
            return DEFAULT_DETAIL_STATUS;
        }
        if ("all".equalsIgnoreCase(status) || "全部".equals(status)) {
            return StringUtil.EMPTY;
        }
        return status;
    }

    private int resolveLimit(String raw) {
        int limit = NumberUtil.toInt(StringUtil.trimToEmpty(raw), DEFAULT_LIMIT);
        if (limit < 1) {
            return DEFAULT_LIMIT;
        }
        return Math.min(limit, MAX_LIMIT);
    }

    private String tableName(Map<String, Object> row, Map<String, Object> diffItem) {
        String name = diffItem == null ? null : str(diffItem.get("targetTableName"));
        if (name == null || name.isEmpty()) {
            name = str(row.get("targetTableName"));
        }
        if (name == null || name.isEmpty()) {
            name = str(row.get("targetTable"));
        }
        return name == null ? "" : name;
    }

    private List<Object> extractItems(Object content) {
        List<Object> out = new ArrayList<>();
        if (content == null) {
            return out;
        }
        if (content instanceof List) {
            for (Object o : (List<?>) content) {
                out.add(o);
            }
            return out;
        }
        if (content instanceof Map) {
            Object data = ((Map<?, ?>) content).get("data");
            if (data instanceof List) {
                for (Object o : (List<?>) data) {
                    out.add(o);
                }
            }
        }
        return out;
    }

    private List<Map<String, Object>> asMapList(Object raw) {
        List<Map<String, Object>> out = new ArrayList<>();
        if (raw instanceof List) {
            for (Object o : (List<?>) raw) {
                if (o instanceof Map) {
                    out.add((Map<String, Object>) o);
                }
            }
        }
        return out;
    }

    private JSONObject item(int index, String table, String key, String sql, String note) {
        JSONObject o = new JSONObject();
        o.put("index", index);
        o.put("table", table);
        o.put("key", key);
        o.put("sql", sql);
        o.put("note", note);
        return o;
    }

    private void appendNote(StringBuilder note, String extra) {
        if (note.length() > 0) {
            note.append("；");
        }
        note.append(extra);
    }

    private String str(Object o) {
        return o == null ? null : String.valueOf(o);
    }
}
