/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.biz.warehouse;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import org.apache.commons.io.FileUtils;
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
import java.io.File;
import java.nio.charset.StandardCharsets;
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
 * <p>Wave237：比对历史留痕（每次比对自动归档到 warehouse-sample-compare-history.json——窗口 100 条）
 * + 历史查询（关键词/仅差异/最近 N 条）+ 历史 CSV 导出。</p>
 *
 * @author DBDataSync
 * @version 2.3.0
 * @date 2027-01-02
 */
@Service("sampleCompareService")
public class SampleCompareService {

    /** 比对历史落盘文件（Wave237——留痕归档） */
    private static final File HISTORY_STORE =
            new File("/datasync/run-wave32/data/warehouse-sample-compare-history.json");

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
     *
     * <p>Wave237：比对完成后自动归档一条历史记录（落盘失败仅告警不阻断比对返回）。</p>
     */
    public JSONObject compare(Map<String, String> params) {
        JSONObject diff = doCompare(params);
        try {
            appendHistory(SampleCompareHistoryRegistry.buildRecord(diff, System.currentTimeMillis()));
        } catch (Exception e) {
            logger.warn("抽样比对历史留痕失败（忽略）: {}", e.getMessage());
        }
        return diff;
    }

    /** 抽样比对本体（不归档——compare 负责归档 / compareExport 复用避免重复留痕） */
    private JSONObject doCompare(Map<String, String> params) {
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
        JSONObject diff = doCompare(params);
        JSONObject export = SampleCompareRegistry.buildDiffExport(diff);
        export.put("sourceConnectorId", diff.getString("sourceConnectorId"));
        export.put("targetConnectorId", diff.getString("targetConnectorId"));
        export.put("sourceTable", diff.getString("sourceTable"));
        export.put("targetTable", diff.getString("targetTable"));
        export.put("sampleSize", diff.getIntValue("sampleSize"));
        return export;
    }

    /**
     * 比对历史查询（Wave237——只读）：keyword（表名/连接器/排序列/播报行忽略大小写包含）/
     * onlyDiff（true/1 → 仅保留有差异记录）/ limit（缺省 20·1~100）；结果 新 → 旧。
     */
    public JSONObject history(Map<String, String> params) {
        Map<String, String> p = params == null ? new LinkedHashMap<String, String>() : params;
        return SampleCompareHistoryRegistry.query(loadHistory(), p.get("keyword"),
                isTruthy(p.get("onlyDiff")), p.get("limit"));
    }

    /**
     * 比对历史 CSV 导出（Wave237——只读）：按 keyword / onlyDiff 过滤全量归档（新 → 旧）→ CSV 文本。
     */
    public JSONObject historyExport(Map<String, String> params) {
        Map<String, String> p = params == null ? new LinkedHashMap<String, String>() : params;
        List<JSONObject> all = loadHistory();
        JSONObject export = SampleCompareHistoryRegistry.buildHistoryExport(all, p.get("keyword"),
                isTruthy(p.get("onlyDiff")));
        export.put("total", all.size());
        return export;
    }

    /** 追加归档（窗口上限 SampleCompareHistoryRegistry.MAX_RECORDS——原子写） */
    private synchronized void appendHistory(JSONObject record) {
        List<JSONObject> history = loadHistory();
        List<JSONObject> next = SampleCompareHistoryRegistry.appendRecord(history, record,
                SampleCompareHistoryRegistry.MAX_RECORDS);
        persistHistory(next);
    }

    /** 读归档（空文件/缺失容错） */
    private List<JSONObject> loadHistory() {
        List<JSONObject> out = new ArrayList<>();
        try {
            if (!HISTORY_STORE.exists() || HISTORY_STORE.length() == 0) {
                return out;
            }
            JSONObject root = JSON.parseObject(FileUtils.readFileToString(HISTORY_STORE, StandardCharsets.UTF_8));
            if (root == null) {
                return out;
            }
            JSONArray arr = root.getJSONArray("records");
            if (arr != null) {
                for (int i = 0; i < arr.size(); i++) {
                    JSONObject h = arr.getJSONObject(i);
                    if (h != null) {
                        out.add(h);
                    }
                }
            }
            return out;
        } catch (Exception e) {
            logger.warn("抽样比对历史读取失败（回退空）: {}", e.getMessage());
            return out;
        }
    }

    /** 写归档（原子写——先删目标再 move，规避 Oracle 环境 moveFile Destination exists） */
    private void persistHistory(List<JSONObject> history) {
        try {
            HISTORY_STORE.getParentFile().mkdirs();
            JSONObject root = new JSONObject();
            JSONArray arr = new JSONArray();
            arr.addAll(history);
            root.put("records", arr);
            File tmp = new File(HISTORY_STORE.getAbsolutePath() + ".tmp");
            FileUtils.writeStringToFile(tmp, root.toJSONString(), StandardCharsets.UTF_8);
            if (HISTORY_STORE.exists()) {
                FileUtils.deleteQuietly(HISTORY_STORE);
            }
            FileUtils.moveFile(tmp, HISTORY_STORE);
        } catch (Exception e) {
            throw new IllegalArgumentException("抽样比对历史保存失败: " + e.getMessage());
        }
    }

    private static boolean isTruthy(String raw) {
        if (raw == null) {
            return false;
        }
        String v = raw.trim();
        return "true".equalsIgnoreCase(v) || "1".equals(v) || "yes".equalsIgnoreCase(v);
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
