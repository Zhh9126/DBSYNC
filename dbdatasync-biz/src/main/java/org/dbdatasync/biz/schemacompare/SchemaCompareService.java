/**
 * DBDataSync Copyright 2020-2024 All Rights Reserved.
 */
package org.dbdatasync.biz.schemacompare;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import org.dbdatasync.biz.MappingService;
import org.dbdatasync.common.model.Paging;
import org.dbdatasync.common.util.CollectionUtils;
import org.dbdatasync.common.util.StringUtil;
import org.dbdatasync.sdk.constant.ConfigConstant;
import org.dbdatasync.sdk.model.Field;
import org.dbdatasync.sdk.model.Table;
import org.springframework.stereotype.Component;
import org.springframework.util.Assert;

import javax.annotation.Resource;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * 结构对比（Wave45-A，对标 NineData 同构结构对比）：
 * 源/目标两端各选一个数据源连接器（可选库名），经 {@link MappingService#searchTables} 分页拉取两端表清单，
 * 比较表级与列级差异（表/列名归一化小写比较，类型归一化去空白比较），输出结构差异报告与 DDL 建议
 * （CREATE / DROP / ADD COLUMN / MODIFY COLUMN，MySQL 风格，执行前按方言调整）。
 * 纯内存计算无存储；单端表清单拉取失败时该端按空清单参与比较并以 notes 说明，不向前端抛 500。
 */
@Component("schemaCompareService")
public class SchemaCompareService {

    private static final int FETCH_PAGE_SIZE = 500;

    private static final int MAX_TABLES_PER_SIDE = 5000;

    private static final int MAX_PAGES_PER_SIDE = 100;

    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private static final String CATEGORY_MISSING_IN_TARGET = "MISSING_IN_TARGET";

    private static final String CATEGORY_MISSING_IN_SOURCE = "MISSING_IN_SOURCE";

    private static final String CATEGORY_COLUMN_DIFF = "COLUMN_DIFF";

    @Resource
    private MappingService mappingService;

    /**
     * 结构对比入口：params 支持 sourceConnectorId / targetConnectorId（必填且不可相同）、
     * database（可选，空=连接器默认库）。返回 {summary, items, notes, comparedAt}。
     */
    public JSONObject compare(Map<String, String> params) {
        Map<String, String> safe = params == null ? Collections.emptyMap() : params;
        String sourceConnectorId = StringUtil.trimToEmpty(safe.get("sourceConnectorId"));
        String targetConnectorId = StringUtil.trimToEmpty(safe.get("targetConnectorId"));
        String database = StringUtil.trimToEmpty(safe.get("database"));

        Assert.hasText(sourceConnectorId, "源数据源连接器不能为空.");
        Assert.hasText(targetConnectorId, "目标数据源连接器不能为空.");
        if (StringUtil.equals(sourceConnectorId, targetConnectorId)) {
            throw new IllegalArgumentException("源与目标数据源相同.");
        }

        JSONArray notes = new JSONArray();
        List<Table> sourceTables = fetchTables(sourceConnectorId, "source", database, notes, "源端");
        List<Table> targetTables = fetchTables(targetConnectorId, "target", database, notes, "目标端");

        TreeMap<String, Table> sourceMap = tableMap(sourceTables);
        TreeMap<String, Table> targetMap = tableMap(targetTables);

        int missingInTarget = 0;
        int missingInSource = 0;
        int columnDiff = 0;
        int sameTables = 0;
        JSONArray items = new JSONArray();

        for (Map.Entry<String, Table> entry : sourceMap.entrySet()) {
            if (!targetMap.containsKey(entry.getKey())) {
                missingInTarget++;
                items.add(buildMissingInTarget(entry.getValue()));
            }
        }
        for (Map.Entry<String, Table> entry : targetMap.entrySet()) {
            if (!sourceMap.containsKey(entry.getKey())) {
                missingInSource++;
                items.add(buildMissingInSource(entry.getValue()));
            }
        }
        for (Map.Entry<String, Table> entry : sourceMap.entrySet()) {
            Table target = targetMap.get(entry.getKey());
            if (target == null) {
                continue;
            }
            JSONObject item = compareColumns(entry.getValue(), target);
            if (item == null) {
                sameTables++;
            } else {
                columnDiff++;
                items.add(item);
            }
        }

        JSONObject summary = new JSONObject();
        summary.put("sourceTables", sourceMap.size());
        summary.put("targetTables", targetMap.size());
        summary.put("missingInTarget", missingInTarget);
        summary.put("missingInSource", missingInSource);
        summary.put("columnDiff", columnDiff);
        summary.put("sameTables", sameTables);

        JSONObject result = new JSONObject();
        result.put("summary", summary);
        result.put("items", items);
        result.put("notes", notes);
        result.put("comparedAt", LocalDateTime.now().format(TIME_FORMAT));
        return result;
    }

    private List<Table> fetchTables(String connectorId, String type, String database, JSONArray notes, String sideLabel) {
        List<Table> collected = new ArrayList<>();
        try {
            int pageNum = 1;
            while (collected.size() < MAX_TABLES_PER_SIDE && pageNum <= MAX_PAGES_PER_SIDE) {
                Map<String, String> p = new HashMap<>();
                p.put(ConfigConstant.CONFIG_MODEL_ID, connectorId);
                p.put(ConfigConstant.CONFIG_MODEL_TYPE, type);
                p.put("exclude", "1");
                p.put("pageNum", String.valueOf(pageNum));
                p.put("pageSize", String.valueOf(FETCH_PAGE_SIZE));
                if (StringUtil.isNotBlank(database)) {
                    p.put("database", database);
                }
                Paging<Table> page = mappingService.searchTables(p);
                if (page == null) {
                    break;
                }
                Collection<Table> data = page.getData();
                if (CollectionUtils.isEmpty(data)) {
                    break;
                }
                for (Table t : data) {
                    if (t == null || collected.size() >= MAX_TABLES_PER_SIDE) {
                        continue;
                    }
                    collected.add(t);
                }
                long total = page.getTotal();
                if (total > 0 && collected.size() >= total) {
                    break;
                }
                int pageSize = page.getPageSize() > 0 ? page.getPageSize() : FETCH_PAGE_SIZE;
                if (data.size() < pageSize) {
                    break;
                }
                pageNum++;
            }
        } catch (Exception e) {
            collected = new ArrayList<>();
            String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            notes.add(sideLabel + "表清单拉取失败（" + msg + "），已按空清单参与比较，结果仅供参考.");
        }
        return collected;
    }

    private TreeMap<String, Table> tableMap(List<Table> tables) {
        TreeMap<String, Table> map = new TreeMap<>();
        if (tables == null) {
            return map;
        }
        for (Table t : tables) {
            if (t == null || StringUtil.isBlank(t.getName())) {
                continue;
            }
            String key = normalizeName(t.getName());
            if (!map.containsKey(key)) {
                map.put(key, t);
            }
        }
        return map;
    }

    private TreeMap<String, Field> columnMap(Table table) {
        TreeMap<String, Field> map = new TreeMap<>();
        List<Field> columns = table == null ? null : table.getColumn();
        if (columns == null) {
            return map;
        }
        for (Field f : columns) {
            if (f == null || StringUtil.isBlank(f.getName())) {
                continue;
            }
            String key = normalizeName(f.getName());
            if (!map.containsKey(key)) {
                map.put(key, f);
            }
        }
        return map;
    }

    private JSONObject buildMissingInTarget(Table table) {
        StringBuilder ddl = new StringBuilder("CREATE TABLE ").append(table.getName()).append(" (");
        List<Field> columns = table.getColumn();
        boolean first = true;
        if (columns != null) {
            for (Field f : columns) {
                if (f == null || StringUtil.isBlank(f.getName())) {
                    continue;
                }
                if (!first) {
                    ddl.append(", ");
                }
                first = false;
                ddl.append(f.getName()).append(' ').append(typeName(f));
            }
        }
        ddl.append(");");

        JSONObject item = new JSONObject();
        item.put("table", table.getName());
        item.put("category", CATEGORY_MISSING_IN_TARGET);
        item.put("detail", new JSONArray());
        item.put("ddl", ddl.toString());
        item.put("note", "列定义仅含列名与类型骨架，主键/索引/默认值等请按实际补全.");
        return item;
    }

    private JSONObject buildMissingInSource(Table table) {
        JSONObject item = new JSONObject();
        item.put("table", table.getName());
        item.put("category", CATEGORY_MISSING_IN_SOURCE);
        item.put("detail", new JSONArray());
        item.put("ddl", "DROP TABLE " + table.getName() + ";");
        item.put("note", "DROP 将删除目标端整表数据，请谨慎执行.");
        return item;
    }

    private JSONObject compareColumns(Table source, Table target) {
        TreeMap<String, Field> sourceColumns = columnMap(source);
        TreeMap<String, Field> targetColumns = columnMap(target);
        JSONArray detail = new JSONArray();
        List<String> ddls = new ArrayList<>();
        boolean hasTypeChange = false;
        for (Map.Entry<String, Field> entry : sourceColumns.entrySet()) {
            Field sc = entry.getValue();
            Field tc = targetColumns.get(entry.getKey());
            if (tc == null) {
                JSONObject d = new JSONObject();
                d.put("column", sc.getName());
                d.put("sourceType", typeName(sc));
                d.put("targetType", null);
                detail.add(d);
                ddls.add("ALTER TABLE " + source.getName() + " ADD COLUMN " + sc.getName() + " " + typeName(sc) + ";");
            } else if (!normalizeType(sc).equals(normalizeType(tc))) {
                JSONObject d = new JSONObject();
                d.put("column", sc.getName());
                d.put("sourceType", typeName(sc));
                d.put("targetType", typeName(tc));
                detail.add(d);
                ddls.add("ALTER TABLE " + source.getName() + " MODIFY COLUMN " + sc.getName() + " " + typeName(tc) + ";");
                hasTypeChange = true;
            }
        }
        if (detail.isEmpty()) {
            return null;
        }
        JSONObject item = new JSONObject();
        item.put("table", source.getName());
        item.put("category", CATEGORY_COLUMN_DIFF);
        item.put("detail", detail);
        item.put("ddl", String.join("\n", ddls));
        item.put("note", hasTypeChange ? "类型变更语句为 MySQL 风格（MODIFY COLUMN），请按目标端方言调整后执行." : null);
        return item;
    }

    private String normalizeName(String name) {
        return name == null ? "" : name.trim().toLowerCase(Locale.ROOT);
    }

    private String typeName(Field field) {
        return field == null || field.getTypeName() == null ? "" : field.getTypeName().trim();
    }

    private String normalizeType(Field field) {
        String type = typeName(field);
        return type.replaceAll("\\s+", "");
    }
}
