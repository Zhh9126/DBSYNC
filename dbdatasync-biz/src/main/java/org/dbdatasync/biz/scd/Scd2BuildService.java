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
 * Wave190：SCD2 全量构建执行（写链路——源全量 → 目标拉链表首批全开链）。
 *
 * <p>build 语义：目标表不存在则按蜈蚣 DDL 建表；rebuild=1 时先封全当前链（历史保留）
 * 再按源最新快照重开；批量 INSERT 开链（valid_from=构建时刻 / valid_to=9999-12-31 / is_current=1）。
 * 增量封开链（hash 变更识别）由后续阶段交付。</p>
 *
 * @author DBDataSync
 * @version 2.1.7
 * @date 2026-12-31
 */
@Service("scd2BuildService")
public class Scd2BuildService {

    private final Logger logger = LoggerFactory.getLogger(Scd2BuildService.class);

    /** 批量 INSERT 每批行数（防大事务） */
    private static final int BATCH_SIZE = 500;

    @Resource
    private ProfileComponent profileComponent;

    @Resource
    private ConnectorFactory connectorFactory;

    @Resource
    private org.dbdatasync.biz.LineageService lineageService;

    /**
     * 全量构建（写链路）：源全量 → 目标拉链表首批全开链。
     *
     * @param params sourceConnectorId/sourceDatabase/sourceSchema/sourceTable/targetConnectorId/
     *               targetDatabase/targetTable（可选默认 源表_scd）/rebuild（可选 1=封全重开）/
     *               keyColumns（可选逗号分隔业务主键——分析端 Doris/StarRocks Unique 建表模型用，
     *               Wave197 方向 A：透传给四参 buildScd2Ddl 生成 UNIQUE KEY 拉链表）
     * @return {targetTable, columns, insertRows, validFrom, rebuild, durationMillis}
     */
    public JSONObject build(Map<String, String> params) {
        String sourceConnectorId = params.get("sourceConnectorId");
        String targetConnectorId = params.get("targetConnectorId");
        Assert.hasText(sourceConnectorId, "源连接器不能为空");
        Assert.hasText(targetConnectorId, "目标连接器不能为空");
        Assert.hasText(params.get("sourceTable"), "源表名不能为空");
        String targetTable = params.get("targetTable");
        if (targetTable == null || targetTable.trim().isEmpty()) {
            targetTable = params.get("sourceTable").trim() + "_scd";
        }
        boolean rebuild = "1".equals(params.get("rebuild"));
        // Wave197：keyColumns 透传（分析端 Unique 建表）
        List<String> keyColumns = new ArrayList<>();
        for (String k : (params.get("keyColumns") == null ? "" : params.get("keyColumns")).split(",")) {
            if (k != null && !k.trim().isEmpty()) {
                keyColumns.add(k.trim());
            }
        }
        long start = System.currentTimeMillis();
        String now = String.format("%1$tY-%1$tm-%1$td", start);

        // 1) 源全量读取（列名 + 行值）
        SourceSnapshot snapshot = readSource(sourceConnectorId, params);
        // 2) 目标建表 + 封全链（rebuild）+ 批量开链（keyColumns 透传——分析端 UNIQUE KEY）
        long inserted = writeTarget(targetConnectorId, params, targetTable, snapshot, now, rebuild, keyColumns);

        JSONObject out = new JSONObject();
        out.put("targetTable", targetTable);
        out.put("columns", snapshot.columns);
        out.put("insertRows", inserted);
        out.put("validFrom", now);
        out.put("rebuild", rebuild);
        out.put("durationMillis", System.currentTimeMillis() - start);
        // Wave192：血缘补录（失败不阻断主链路——WARN 记录）
        try {
            lineageService.collectScd2(sourceConnectorId, targetConnectorId,
                    params.get("sourceTable").trim(), targetTable, "SCD2 全量构建");
        } catch (Exception lineageEx) {
            logger.warn("SCD2 血缘补录失败（构建继续）: {}", lineageEx.getMessage());
        }
        return out;
    }

    /**
     * 开链 INSERT 参数组装（静态纯函数，可单测）：源行值 + 拉链三列值
     * （validFrom / 9999-12-31 / 1）。
     */
    static Object[] buildInsertArgs(List<Object> rowValues, String now) {
        int n = rowValues == null ? 0 : rowValues.size();
        Object[] args = new Object[n + 3];
        for (int i = 0; i < n; i++) {
            args[i] = rowValues.get(i);
        }
        args[n] = now;
        args[n + 1] = Scd2Support.MAX_VALID_TO;
        args[n + 2] = 1;
        return args;
    }

    /** 源快照：列名清单 + 行值集合（LinkedHashMap 列序稳定） */
    private static class SourceSnapshot {
        final List<String> columns = new ArrayList<>();
        final List<List<Object>> rows = new ArrayList<>();
    }

    /** 源全量读取（临时连接——Wave197：列名+类型元数据（DDL "列名 类型" 语法正确性）） */
    private SourceSnapshot readSource(String connectorId, Map<String, String> params) {
        ConnectorConfig config = profileComponent.getConnector(connectorId).getConfig();
        boolean mysql = config.getConnectorType().toUpperCase(Locale.ROOT).contains("MYSQL");
        String q = mysql ? "`" : "\"";
        String sql = "SELECT * FROM " + q + params.get("sourceTable").trim() + q;
        SourceSnapshot snapshot = new SourceSnapshot();
        List<String> columnTypes = new ArrayList<>();
        withConnection(connectorId, params.get("sourceDatabase"), params.get("sourceSchema"), (db) -> {
            db.execute(t -> t.query(sql, (rs) -> {
                int colCount = rs.getMetaData().getColumnCount();
                for (int i = 1; i <= colCount; i++) {
                    snapshot.columns.add(rs.getMetaData().getColumnLabel(i));
                    // Wave197：列类型（DDL 列定义 "列名 类型"——MySQL/GaussDB 等通用的宽松类型名透传）
                    columnTypes.add(rs.getMetaData().getColumnTypeName(i));
                }
                while (rs.next()) {
                    List<Object> row = new ArrayList<>(colCount);
                    for (int i = 1; i <= colCount; i++) {
                        row.add(rs.getObject(i));
                    }
                    snapshot.rows.add(row);
                }
                return null;
            }));
            return null;
        });
        if (snapshot.columns.isEmpty()) {
            throw new IllegalArgumentException("源表读取为空（表不存在或无权限）: " + params.get("sourceTable"));
        }
        // Wave197：列定义组装（列名 + 类型——修复 Wave190 只透传列名的 DDL 语法缺陷）
        this.columnDefs = buildColumnDefs(snapshot.columns, columnTypes);
        return snapshot;
    }

    /** 列定义清单（"列名 类型"——DDL 透传正确形态） */
    private List<String> columnDefs = new ArrayList<>();

    /** 列定义组装（列名引号包装 + 类型——静态纯函数可测；Wave205：Oracle VARCHAR→VARCHAR2 映射） */
    static List<String> buildColumnDefs(List<String> columns, List<String> types) {
        List<String> defs = new ArrayList<>();
        int n = columns == null ? 0 : columns.size();
        for (int i = 0; i < n; i++) {
            String name = columns.get(i);
            String type = (types != null && i < types.size() && types.get(i) != null && !types.get(i).trim().isEmpty())
                    ? types.get(i).trim() : "VARCHAR(255)";
            // Wave205：Oracle 源列 VARCHAR 映射 VARCHAR2（JDBC 元数据可能返回 VARCHAR）
            if ("VARCHAR".equalsIgnoreCase(type)) {
                type = "VARCHAR2";
            }
            // Wave205：变长类型无精度补默认长度（Oracle VARCHAR2 裸类型 ORA-00906/00907）
            if (("VARCHAR2".equalsIgnoreCase(type) || "VARCHAR".equalsIgnoreCase(type))
                    && !type.contains("(")) {
                type = type.toUpperCase(Locale.ROOT) + "(255)";
            }
            defs.add(name + " " + type);
        }
        return defs;
    }

    /** 目标写入：建表（keyColumns 透传——分析端 UNIQUE KEY）+ 封全（rebuild）+ 批量开链 */
    private long writeTarget(String connectorId, Map<String, String> params, String targetTable,
                             SourceSnapshot snapshot, String now, boolean rebuild, List<String> keyColumns) {
        ConnectorConfig config = profileComponent.getConnector(connectorId).getConfig();
        // Wave197：列定义（列名+类型）——DDL 语法正确；分析端 keyColumns 透传 UNIQUE KEY
        String ddl = Scd2Support.buildScd2Ddl(config.getConnectorType(), targetTable,
                this.columnDefs != null && !this.columnDefs.isEmpty() ? this.columnDefs : snapshot.columns, keyColumns);        String insertSql = Scd2Support.buildOpenChainInsertSql(config.getConnectorType(),
                targetTable, snapshot.columns);
        String closeAllSql = Scd2Support.buildCloseAllSql(config.getConnectorType(), targetTable);
        long[] inserted = {0};
        withConnection(connectorId, params.get("targetDatabase"), params.get("targetSchema"), (db) -> {
            // 1) 建表（已存在则报错——由用户先清理或传 rebuild 语义外的清理；容错「已存在」错误码）
            try {
                db.execute(t -> t.update(ddl));
            } catch (Exception e) {
                if (e.getMessage() == null || !e.getMessage().toLowerCase(Locale.ROOT).contains("exist")) {
                    throw e;
                }
                logger.info("目标拉链表已存在（复用）: {}", targetTable);
            }
            // 2) rebuild：封全当前链（历史保留）
            if (rebuild) {
                db.execute(t -> t.update(closeAllSql, now));
            }
            // 3) 批量开链（每批 BATCH_SIZE 行防大事务）
            for (int from = 0; from < snapshot.rows.size(); from += BATCH_SIZE) {
                int to = Math.min(from + BATCH_SIZE, snapshot.rows.size());
                List<Object[]> batch = new ArrayList<>(to - from);
                for (int i = from; i < to; i++) {
                    batch.add(buildInsertArgs(snapshot.rows.get(i), now));
                }
                db.execute(t -> {
                    t.batchUpdate(insertSql, batch);
                    return null;
                });
                inserted[0] += (to - from);
            }
            return null;
        });
        return inserted[0];
    }

    /** 连接回调（临时连接，用后即关——与 preview 同模式） */
    private <T> T withConnection(String connectorId, String database, String schema,
                                 java.util.function.Function<DatabaseConnectorInstance, T> body) {
        ConnectorConfig config = profileComponent.getConnector(connectorId).getConfig();
        DefaultConnectorServiceContext context = ConnectorServiceContextUtil.buildConnectorServiceContext(
                "scd2-build", connectorId, database, schema, connectorId, database, schema, false);
        ConnectorService service = connectorFactory.getConnectorService(config);
        ConnectorInstance temp = null;
        try {
            temp = service.connect(config, context);
            if (!(temp instanceof DatabaseConnectorInstance)) {
                throw new IllegalArgumentException("连接器类型不支持 SCD2 构建: " + config.getConnectorType());
            }
            return body.apply((DatabaseConnectorInstance) temp);
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            logger.warn("SCD2 构建失败: {}", e.getMessage());
            throw new IllegalArgumentException("目标写入失败: " + brief(e.getMessage()));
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
