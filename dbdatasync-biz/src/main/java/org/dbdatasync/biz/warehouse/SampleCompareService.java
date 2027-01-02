/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.biz.warehouse;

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

import javax.annotation.Resource;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Wave235：行级抽样比对服务（对标一致性校验「抽样比对」——两侧同 key 有序取前 N 行逐行逐列比对）。
 *
 * <p>两侧临时连接执行抽样 SQL（ORDER BY key 取前 N——方言 FETCH/LIMIT）→ 行集（列名→值）→
 * SampleCompareRegistry.diffRows 差异（行缺失 + 列值不一致 + 汇总统计）。临时连接即用即断（复用既有连接套路）。</p>
 *
 * @author DBDataSync
 * @version 2.2.1
 * @date 2027-01-02
 */
@Service("sampleCompareService")
public class SampleCompareService {

    private final Logger logger = LoggerFactory.getLogger(getClass());

    @Resource
    private ProfileComponent profileComponent;

    @Resource
    private ConnectorFactory connectorFactory;

    /**
     * 抽样比对（只读——两侧 SELECT）：sourceConnectorId / targetConnectorId / table / keyColumn 必填；
     * sampleSize 缺省 100（1~10000）；columns 逗号分隔（空=全部列）。
     *
     * <p>Wave236：支持 sourceTable / targetTable 分别指定（两表名不同场景——如生产表与影子表/副本表比对；
     * 缺省回落 table——向后兼容）。结果追加 identical 一致判定与 columnSummary 按列差异聚合。</p>
     */
    public JSONObject compare(Map<String, String> params) {
        Map<String, String> p = params == null ? new LinkedHashMap<String, String>() : params;
        String sourceId = trimToNull(p.get("sourceConnectorId"));
        String targetId = trimToNull(p.get("targetConnectorId"));
        if (sourceId == null || targetId == null) {
            throw new IllegalArgumentException("源/目标连接器均不能为空");
        }
        String tableParam = trimToNull(p.get("table"));
        String sourceTable = SampleCompareRegistry.resolveTable(tableParam, p.get("sourceTable"));
        String targetTable = SampleCompareRegistry.resolveTable(tableParam, p.get("targetTable"));
        String keyColumn = trimToNull(p.get("keyColumn"));
        if (sourceTable.isEmpty() || targetTable.isEmpty()) {
            throw new IllegalArgumentException("表名不能为空");
        }
        if (keyColumn == null) {
            throw new IllegalArgumentException("排序列（keyColumn）不能为空");
        }
        int sampleSize = SampleCompareRegistry.normalizeSampleSize(p.get("sampleSize"));
        List<String> columns = SampleCompareRegistry.parseColumns(p.get("columns"));
        List<Map<String, Object>> sourceRows = fetchRows(sourceId, sourceTable, keyColumn, sampleSize, columns);
        List<Map<String, Object>> targetRows = fetchRows(targetId, targetTable, keyColumn, sampleSize, columns);
        JSONObject diff = SampleCompareRegistry.diffRows(sourceRows, targetRows, keyColumn, columns);
        diff.put("table", sourceTable);
        diff.put("sourceTable", sourceTable);
        diff.put("targetTable", targetTable);
        diff.put("sampleSize", sampleSize);
        diff.put("sourceConnectorId", sourceId);
        diff.put("targetConnectorId", targetId);
        diff.put("sourceRows", sourceRows.size());
        diff.put("targetRows", targetRows.size());
        diff.put("columnSummary", SampleCompareRegistry.summarizeByColumn(diff));
        return diff;
    }

    /**
     * 差异明细导出（Wave236——只读）：执行抽样比对后按 SampleCompareRegistry.buildDiffExport 输出 CSV；
     * 附源/目标表名 · 抽样行数 · 连接器 ID。
     */
    public JSONObject compareExport(Map<String, String> params) {
        JSONObject diff = compare(params);
        JSONObject export = SampleCompareRegistry.buildDiffExport(diff);
        export.put("sourceConnectorId", diff.getString("sourceConnectorId"));
        export.put("targetConnectorId", diff.getString("targetConnectorId"));
        export.put("sourceTable", diff.getString("sourceTable"));
        export.put("targetTable", diff.getString("targetTable"));
        export.put("sampleSize", diff.getIntValue("sampleSize"));
        return export;
    }

    /** 单侧抽样取行（临时连接——列名原样 / 大写两版都存以便键大小写容错） */
    private List<Map<String, Object>> fetchRows(String connectorId, String table, String keyColumn,
                                                int sampleSize, List<String> columns) {
        List<Map<String, Object>> rows = new ArrayList<>();
        String connectorType = connectorTypeOf(connectorId);
        String sql = SampleCompareRegistry.buildSampleSql(connectorType, table, keyColumn, sampleSize, columns);
        ConnectorConfig config = profileComponent.getConnector(connectorId).getConfig();
        DefaultConnectorServiceContext context = ConnectorServiceContextUtil.buildConnectorServiceContext(
                "sample-compare", connectorId, null, table, connectorId, null, table, false);
        ConnectorService service = connectorFactory.getConnectorService(config);
        ConnectorInstance temp = null;
        try {
            temp = service.connect(config, context);
            if (!(temp instanceof DatabaseConnectorInstance)) {
                throw new IllegalArgumentException("连接器类型不支持抽样比对: " + config.getConnectorType());
            }
            DatabaseConnectorInstance db = (DatabaseConnectorInstance) temp;
            Object outcome = db.execute(conn -> conn.query(sql, (ResultSet rs) -> {
                while (rs.next()) {
                    Map<String, Object> row = new LinkedHashMap<>();
                    int colCount = rs.getMetaData().getColumnCount();
                    for (int i = 1; i <= colCount; i++) {
                        String name = rs.getMetaData().getColumnLabel(i);
                        Object value = rs.getObject(i);
                        row.put(name, value);
                        row.put(name.toUpperCase(), value);
                    }
                    rows.add(row);
                }
                return rows;
            }));
            if (outcome instanceof List) {
                @SuppressWarnings("unchecked")
                List<Map<String, Object>> cast = (List<Map<String, Object>>) outcome;
                return cast;
            }
            return rows;
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("抽样取行失败（" + table + "）: " + e.getMessage());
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

    /** 连接器类型名（方言 SQL 分派） */
    private String connectorTypeOf(String connectorId) {
        try {
            ConnectorConfig config = profileComponent.getConnector(connectorId).getConfig();
            return config.getConnectorType();
        } catch (Exception e) {
            return "";
        }
    }

    private static String trimToNull(String raw) {
        if (raw == null) {
            return null;
        }
        String t = raw.trim();
        return t.isEmpty() ? null : t;
    }
}
