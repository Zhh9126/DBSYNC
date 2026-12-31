/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.biz.scd;

import com.alibaba.fastjson2.JSONObject;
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
import org.springframework.util.Assert;

import javax.annotation.Resource;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Wave191：SCD2 增量拉链执行（阶段 4——hash 变更识别 + 封开链）。
 *
 * <p>sync 语义：源当前快照 vs 目标当前链（is_current=1）按业务主键对比：
 * 新增行（源有目标无）→ 直接开链；变更行（rowHash 不等）→ 封旧链 + 开新链；
 * 源删除行默认不处理（SCD2 保留历史——仅计数提示）。删除封链语义可后续按需扩展。</p>
 *
 * @author DBDataSync
 * @version 2.1.7
 * @date 2026-12-31
 */
@Service("scd2SyncService")
public class Scd2SyncService {

    private final Logger logger = LoggerFactory.getLogger(Scd2SyncService.class);

    @Resource
    private ProfileComponent profileComponent;

    @Resource
    private ConnectorFactory connectorFactory;

    @Resource
    private org.dbdatasync.biz.LineageService lineageService;

    /**
     * 增量拉链同步（写链路）：变更识别 + 封开链。
     *
     * @param params sourceConnectorId/sourceDatabase/sourceSchema/sourceTable/targetConnectorId/
     *               targetDatabase/targetTable/keyColumns（逗号分隔业务主键列——必填）
     * @return {newCount, changedCount, removedCount, closedCount, openedCount, durationMillis}
     */
    public JSONObject sync(Map<String, String> params) {
        Assert.hasText(params.get("sourceConnectorId"), "源连接器不能为空");
        Assert.hasText(params.get("targetConnectorId"), "目标连接器不能为空");
        Assert.hasText(params.get("sourceTable"), "源表名不能为空");
        Assert.hasText(params.get("keyColumns"), "业务主键列不能为空（逗号分隔）");
        String targetTable = params.get("targetTable");
        if (targetTable == null || targetTable.trim().isEmpty()) {
            targetTable = params.get("sourceTable").trim() + "_scd";
        }
        List<String> keyColumns = new ArrayList<>();
        for (String k : params.get("keyColumns").split(",")) {
            if (k != null && !k.trim().isEmpty()) {
                keyColumns.add(k.trim());
            }
        }
        Assert.notEmpty(keyColumns, "业务主键列解析后为空");
        long start = System.currentTimeMillis();
        String now = String.format("%1$tY-%1$tm-%1$td", start);

        // 1) 源当前快照（列序对齐源表）
        List<String> columns = new ArrayList<>();
        List<List<Object>> sourceRows = readRows(params.get("sourceConnectorId"),
                params.get("sourceDatabase"), params.get("sourceSchema"),
                params.get("sourceTable").trim(), null, columns, false);
        // 2) 目标当前链（同列序——拉链三列排除）
        List<List<Object>> targetRows = readRows(params.get("targetConnectorId"),
                params.get("targetDatabase"), params.get("targetSchema"),
                targetTable, columns, null, true);
        // 3) 主键列索引解析 + 变更识别（纯函数）
        int[] keyIndexes = resolveKeyIndexes(columns, keyColumns);
        SyncPlan plan = classifyRows(sourceRows, targetRows, keyIndexes);
        // 4) 执行封开链
        long[] counts = applyPlan(params, targetTable, columns, plan, now);

        JSONObject out = new JSONObject();
        out.put("newCount", plan.newRows.size());
        out.put("changedCount", plan.changedRows.size());
        out.put("removedCount", plan.removedKeys.size());
        out.put("closedCount", counts[0]);
        out.put("openedCount", counts[1]);
        out.put("keyColumns", keyColumns);
        out.put("durationMillis", System.currentTimeMillis() - start);
        // Wave192：血缘补录（失败不阻断主链路——WARN 记录）
        try {
            lineageService.collectScd2(params.get("sourceConnectorId"), params.get("targetConnectorId"),
                    params.get("sourceTable").trim(), targetTable, "SCD2 增量拉链");
        } catch (Exception lineageEx) {
            logger.warn("SCD2 血缘补录失败（同步继续）: {}", lineageEx.getMessage());
        }
        return out;
    }

    /**
     * 变更识别（静态纯函数，可单测）：源行 vs 目标当前链按主键对比三分类。
     * 源删除行不处理（removedKeys 仅计数——SCD2 历史保留语义）。
     *
     * @param sourceRows  源行值（列序与 columns 对齐）
     * @param targetRows  目标当前链行值（同列序）
     * @param keyIndexes  主键列索引（列序中的位置）
     * @return SyncPlan{newRows（新增）, changedRows（变更——封+开）, removedKeys（源删除——仅计数）}
     */
    static SyncPlan classifyRows(List<List<Object>> sourceRows, List<List<Object>> targetRows, int[] keyIndexes) {
        Map<String, List<Object>> targetByPk = new LinkedHashMap<>();
        if (targetRows != null) {
            for (List<Object> row : targetRows) {
                targetByPk.put(pkKeyOf(row, keyIndexes), row);
            }
        }
        Map<String, List<Object>> sourceByPk = new LinkedHashMap<>();
        if (sourceRows != null) {
            for (List<Object> row : sourceRows) {
                sourceByPk.put(pkKeyOf(row, keyIndexes), row);
            }
        }
        SyncPlan plan = new SyncPlan();
        for (Map.Entry<String, List<Object>> e : sourceByPk.entrySet()) {
            List<Object> targetRow = targetByPk.get(e.getKey());
            if (targetRow == null) {
                plan.newRows.add(e.getValue());
            } else if (!Scd2Support.rowHash(stringify(e.getValue()))
                    .equals(Scd2Support.rowHash(stringify(targetRow)))) {
                plan.changedRows.add(e.getValue());
            }
        }
        for (String pk : targetByPk.keySet()) {
            if (!sourceByPk.containsKey(pk)) {
                plan.removedKeys.add(pk);
            }
        }
        return plan;
    }

    /** 主键值串（静态纯函数，可单测）：按 keyIndexes 取值拼接（复合键 "§" 定界） */
    static String pkKeyOf(List<Object> row, int[] keyIndexes) {
        if (row == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < keyIndexes.length; i++) {
            if (i > 0) {
                sb.append("§");
            }
            int idx = keyIndexes[i];
            Object v = idx >= 0 && idx < row.size() ? row.get(idx) : null;
            sb.append(v == null ? "" : String.valueOf(v));
        }
        return sb.toString();
    }

    /** 行值字符串化（rowHash 入参适配——null 保 null） */
    private static List<String> stringify(List<Object> row) {
        List<String> out = new ArrayList<>(row.size());
        for (Object v : row) {
            out.add(v == null ? null : String.valueOf(v));
        }
        return out;
    }

    /** 主键列索引解析（列序对齐——找不到抛异常） */
    private static int[] resolveKeyIndexes(List<String> columns, List<String> keyColumns) {
        int[] indexes = new int[keyColumns.size()];
        for (int i = 0; i < keyColumns.size(); i++) {
            String key = keyColumns.get(i).toLowerCase(Locale.ROOT);
            int found = -1;
            for (int c = 0; c < columns.size(); c++) {
                if (columns.get(c).toLowerCase(Locale.ROOT).equals(key)) {
                    found = c;
                    break;
                }
            }
            if (found < 0) {
                throw new IllegalArgumentException("业务主键列不存在于源列: " + keyColumns.get(i));
            }
            indexes[i] = found;
        }
        return indexes;
    }

    /** 变更计划（三分类结果——纯函数输出结构） */
    static class SyncPlan {
        final List<List<Object>> newRows = new ArrayList<>();
        final List<List<Object>> changedRows = new ArrayList<>();
        final List<String> removedKeys = new ArrayList<>();
    }

    /** 行读取（源全量 / 目标当前链 is_current=1——拉链三列排除） */
    private List<List<Object>> readRows(String connectorId, String database, String schema,
                                        String table, List<String> expectedColumns,
                                        List<String> outColumns, boolean currentOnly) {
        ConnectorConfig config = profileComponent.getConnector(connectorId).getConfig();
        boolean mysql = config.getConnectorType().toUpperCase(Locale.ROOT).contains("MYSQL");
        String q = mysql ? "`" : "\"";
        StringBuilder sql = new StringBuilder("SELECT ");
        if (expectedColumns == null || expectedColumns.isEmpty()) {
            sql.append("*");
        } else {
            List<String> quoted = new ArrayList<>();
            for (String c : expectedColumns) {
                quoted.add(q + c + q);
            }
            sql.append(String.join(", ", quoted));
        }
        sql.append(" FROM ").append(q).append(table).append(q);
        if (currentOnly) {
            sql.append(" WHERE ").append(q).append(Scd2Support.IS_CURRENT).append(q).append(" = 1");
        }
        List<List<Object>> rows = new ArrayList<>();
        withConnection(connectorId, database, schema, (db) -> {
            db.execute(t -> t.query(sql.toString(), (rs) -> {
                int colCount = rs.getMetaData().getColumnCount();
                if (outColumns != null && outColumns.isEmpty()) {
                    for (int i = 1; i <= colCount; i++) {
                        outColumns.add(rs.getMetaData().getColumnLabel(i));
                    }
                }
                while (rs.next()) {
                    List<Object> row = new ArrayList<>(colCount);
                    for (int i = 1; i <= colCount; i++) {
                        row.add(rs.getObject(i));
                    }
                    rows.add(row);
                }
                return null;
            }));
            return null;
        });
        return rows;
    }

    /** 执行封开链：变更行封旧链 + 新增/变更行开新链（返回 [closedCount, openedCount]） */
    private long[] applyPlan(Map<String, String> params, String targetTable, List<String> columns,
                             SyncPlan plan, String now) {
        ConnectorConfig config = profileComponent.getConnector(params.get("targetConnectorId")).getConfig();
        String closeSql = Scd2Support.buildCloseChainUpdateSql(config.getConnectorType(), targetTable,
                Arrays.asList(params.get("keyColumns").split(",")));
        String insertSql = Scd2Support.buildOpenChainInsertSql(config.getConnectorType(), targetTable, columns);
        long[] counts = {0, 0};
        withConnection(params.get("targetConnectorId"), params.get("targetDatabase"),
                params.get("targetSchema"), (db) -> {
                    // 1) 变更行封旧链（按主键逐行——每行一次 UPDATE 简单可靠）
                    for (List<Object> row : plan.changedRows) {
                        db.execute(t -> t.update(closeSql, closeArgs(row, params.get("keyColumns"), columns, now)));
                        counts[0]++;
                    }
                    // 2) 新增 + 变更行开新链（批量 500）
                    List<List<Object>> openRows = new ArrayList<>(plan.newRows.size() + plan.changedRows.size());
                    openRows.addAll(plan.newRows);
                    openRows.addAll(plan.changedRows);
                    for (int from = 0; from < openRows.size(); from += 500) {
                        int to = Math.min(from + 500, openRows.size());
                        List<Object[]> batch = new ArrayList<>(to - from);
                        for (int i = from; i < to; i++) {
                            batch.add(Scd2BuildService.buildInsertArgs(openRows.get(i), now));
                        }
                        db.execute(t -> {
                            t.batchUpdate(insertSql, batch);
                            return null;
                        });
                        counts[1] += (to - from);
                    }
                    return null;
                });
        return counts;
    }

    /** 封链参数：[封链时刻, 主键值们]（主键值按 keyColumns 列序从行取） */
    private static Object[] closeArgs(List<Object> row, String keyColumnsCsv, List<String> columns, String now) {
        List<String> keyColumns = new ArrayList<>();
        for (String k : keyColumnsCsv.split(",")) {
            if (k != null && !k.trim().isEmpty()) {
                keyColumns.add(k.trim());
            }
        }
        Object[] args = new Object[keyColumns.size() + 1];
        args[0] = now;
        for (int i = 0; i < keyColumns.size(); i++) {
            String key = keyColumns.get(i).toLowerCase(Locale.ROOT);
            Object value = null;
            for (int c = 0; c < columns.size(); c++) {
                if (columns.get(c).toLowerCase(Locale.ROOT).equals(key)) {
                    value = row.get(c);
                    break;
                }
            }
            args[i + 1] = value;
        }
        return args;
    }

    /** 连接回调（临时连接——与 build 同模式） */
    private <T> T withConnection(String connectorId, String database, String schema,
                                 java.util.function.Function<DatabaseConnectorInstance, T> body) {
        ConnectorConfig config = profileComponent.getConnector(connectorId).getConfig();
        DefaultConnectorServiceContext context = ConnectorServiceContextUtil.buildConnectorServiceContext(
                "scd2-sync", connectorId, database, schema, connectorId, database, schema, false);
        ConnectorService service = connectorFactory.getConnectorService(config);
        ConnectorInstance temp = null;
        try {
            temp = service.connect(config, context);
            if (!(temp instanceof DatabaseConnectorInstance)) {
                throw new IllegalArgumentException("连接器类型不支持 SCD2 增量: " + config.getConnectorType());
            }
            return body.apply((DatabaseConnectorInstance) temp);
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            logger.warn("SCD2 增量同步失败: {}", e.getMessage());
            throw new IllegalArgumentException("增量拉链执行失败: " + brief(e.getMessage()));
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

    /** 简短错误信息（单行截断） */
    private static String brief(String message) {
        if (message == null) {
            return "";
        }
        String oneLine = message.split("\n")[0];
        return oneLine.length() > 120 ? oneLine.substring(0, 120) : oneLine;
    }
}
