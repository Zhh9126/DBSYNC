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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Wave189：SCD2 拉链表执行层薄封装（只读——预览与 DDL 生成）。
 *
 * <p>基于 Wave188 的 Scd2Support 纯函数：连接源表读元数据与样本行，
 * 生成拉链形态预览（首批全开链）与目标拉链表 DDL——写链路（构建/增量封开链）
 * 由后续阶段交付。</p>
 *
 * @author DBDataSync
 * @version 2.1.7
 * @date 2026-12-31
 */
@Service("scd2Service")
public class Scd2Service {

    private final Logger logger = LoggerFactory.getLogger(Scd2Service.class);

    /** 预览默认采样行数 */
    private static final int DEFAULT_PREVIEW_LIMIT = 10;

    @Resource
    private ProfileComponent profileComponent;

    @Resource
    private ConnectorFactory connectorFactory;

    /**
     * 拉链形态预览：源表样本行 + 模拟拉链三列（首批全开链）——只读。
     *
     * @param params connectorId/database/schema/table/limit（可选，默认 10）
     * @return {columns（含拉链三列）, previewRows（每行含拉链三列模拟值）, rowCount, validFrom}
     */
    public JSONObject preview(Map<String, String> params) {
        String connectorId = params.get("connectorId");
        Assert.hasText(connectorId, "连接器不能为空");
        Assert.hasText(params.get("table"), "表名不能为空");
        int limit = parseLimit(params.get("limit"));
        ConnectorConfig config = profileComponent.getConnector(connectorId).getConfig();
        String query = buildPreviewQuerySql(config.getConnectorType(), params.get("table"), limit);
        List<Map<String, Object>> rows = executeQuery(connectorId, params, query);
        String now = String.format("%1$tY-%1$tm-%1$td", System.currentTimeMillis());
        List<Map<String, Object>> previewRows = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            previewRows.add(buildPreviewRow(row, now));
        }
        JSONObject out = new JSONObject();
        List<String> columns = new ArrayList<>(rows.isEmpty() ? sampleColumns(params) : new ArrayList<>(rows.get(0).keySet()));
        columns.add(Scd2Support.VALID_FROM);
        columns.add(Scd2Support.VALID_TO);
        columns.add(Scd2Support.IS_CURRENT);
        out.put("columns", columns);
        out.put("previewRows", previewRows);
        out.put("rowCount", previewRows.size());
        out.put("validFrom", now);
        out.put("previewQuery", query);
        return out;
    }

    /**
     * 目标拉链表 DDL 生成：源表元数据列 → 蜈蚣形态 DDL——只读。
     *
     * @param params connectorId/database/schema/table/targetTable（可选，默认 表名+"_scd"）
     * @return {ddl, targetTable, scd2Columns}
     */
    public JSONObject ddl(Map<String, String> params) {
        String connectorId = params.get("connectorId");
        Assert.hasText(connectorId, "连接器不能为空");
        Assert.hasText(params.get("table"), "表名不能为空");
        String targetTable = params.get("targetTable");
        if (targetTable == null || targetTable.trim().isEmpty()) {
            targetTable = params.get("table").trim() + "_scd";
        }
        ConnectorConfig config = profileComponent.getConnector(connectorId).getConfig();
        List<String> columnDefs = columnDefsOf(connectorId, params, config);
        JSONObject out = new JSONObject();
        out.put("ddl", Scd2Support.buildScd2Ddl(config.getConnectorType(), targetTable, columnDefs));
        out.put("targetTable", targetTable);
        out.put("scd2Columns", Scd2Support.SCD2_COLUMNS);
        return out;
    }

    /**
     * 预览行组装（静态纯函数，可单测）：源行 + 拉链三列模拟值
     * （valid_from=构建时刻 / valid_to=9999-12-31 哨兵 / is_current=1——首批全开链形态）。
     */
    static Map<String, Object> buildPreviewRow(Map<String, Object> sourceRow, String now) {
        Map<String, Object> row = new LinkedHashMap<>();
        if (sourceRow != null) {
            row.putAll(sourceRow);
        }
        row.put(Scd2Support.VALID_FROM, now);
        row.put(Scd2Support.VALID_TO, Scd2Support.MAX_VALID_TO);
        row.put(Scd2Support.IS_CURRENT, 1);
        return row;
    }

    /**
     * 预览采样 SQL 构建（静态纯函数，可单测）：MySQL/PG 系 LIMIT、Oracle ROWNUM。
     */
    static String buildPreviewQuerySql(String connectorType, String table, int limit) {
        // 上限 200 与 parseLimit 语义一致——防大采样滥用
        int safeLimit = (limit > 0 && limit <= 200) ? limit : DEFAULT_PREVIEW_LIMIT;
        boolean mysql = connectorType != null && connectorType.toUpperCase(Locale.ROOT).contains("MYSQL");
        String q = mysql ? "`" : "\"";
        boolean oracle = connectorType != null && connectorType.toUpperCase(Locale.ROOT).contains("ORACLE");
        String quoted = "SELECT * FROM " + q + table + q;
        if (oracle) {
            return "SELECT * FROM (" + quoted + ") WHERE ROWNUM <= " + safeLimit;
        }
        return quoted + " LIMIT " + safeLimit;
    }

    /** 采样 limit 解析（非法/越界回默认——防注入与滥用） */
    private static int parseLimit(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return DEFAULT_PREVIEW_LIMIT;
        }
        try {
            int v = Integer.parseInt(raw.trim());
            return (v > 0 && v <= 200) ? v : DEFAULT_PREVIEW_LIMIT;
        } catch (NumberFormatException e) {
            return DEFAULT_PREVIEW_LIMIT;
        }
    }

    /** 源列定义（"列名 类型" 形态——DDL 透传用） */
    private List<String> columnDefsOf(String connectorId, Map<String, String> params, ConnectorConfig config) {
        List<Map<String, Object>> rows = executeQuery(connectorId, params,
                buildPreviewQuerySql(config.getConnectorType(), params.get("table"), 1));
        List<String> defs = new ArrayList<>();
        if (!rows.isEmpty()) {
            for (Map.Entry<String, Object> entry : rows.get(0).entrySet()) {
                defs.add(entry.getKey());
            }
        }
        if (defs.isEmpty()) {
            throw new IllegalArgumentException("源表元数据读取为空（表不存在或无权限）");
        }
        return defs;
    }

    /** 空结果时列名兜底（表存在但无数据——preview 返回单列提示） */
    private List<String> sampleColumns(Map<String, String> params) {
        List<String> cols = new ArrayList<>();
        cols.add(params.get("table"));
        return cols;
    }

    /** 执行只读查询（临时连接，用后即关——与 ColumnProfileService 同模式） */
    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> executeQuery(String connectorId, Map<String, String> params, String sql) {
        ConnectorConfig config = profileComponent.getConnector(connectorId).getConfig();
        DefaultConnectorServiceContext context = ConnectorServiceContextUtil.buildConnectorServiceContext(
                "scd2-preview", connectorId, params.get("database"), params.get("schema"),
                connectorId, params.get("database"), params.get("schema"), false);
        ConnectorService service = connectorFactory.getConnectorService(config);
        ConnectorInstance temp = null;
        try {
            temp = service.connect(config, context);
            if (!(temp instanceof DatabaseConnectorInstance)) {
                throw new IllegalArgumentException("连接器类型不支持 SCD2 预览: " + config.getConnectorType());
            }
            DatabaseConnectorInstance db = (DatabaseConnectorInstance) temp;
            Object outcome = db.execute(t -> t.query(sql, (rs) -> {
                List<Map<String, Object>> rows = new ArrayList<>();
                int colCount = rs.getMetaData().getColumnCount();
                while (rs.next()) {
                    Map<String, Object> row = new LinkedHashMap<>();
                    for (int i = 1; i <= colCount; i++) {
                        row.put(rs.getMetaData().getColumnLabel(i), rs.getObject(i));
                    }
                    rows.add(row);
                }
                return rows;
            }));
            return outcome instanceof List ? (List<Map<String, Object>>) outcome : new ArrayList<>();
        } catch (Exception e) {
            logger.warn("SCD2 预览查询失败: {} -> {}", sql, e.getMessage());
            throw new IllegalArgumentException("源表查询失败: " + brief(e.getMessage()));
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
