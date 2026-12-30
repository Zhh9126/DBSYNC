/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.biz.compare;

import org.dbdatasync.common.util.NumberUtil;
import org.dbdatasync.connector.base.ConnectorFactory;
import org.dbdatasync.parser.ProfileComponent;
import org.dbdatasync.parser.util.ConnectorServiceContextUtil;
import org.dbdatasync.sdk.connector.ConnectorInstance;
import org.dbdatasync.sdk.connector.DefaultConnectorServiceContext;
import org.dbdatasync.sdk.connector.database.DatabaseConnectorInstance;
import org.dbdatasync.sdk.model.ConnectorConfig;
import org.dbdatasync.sdk.spi.ConnectorService;
import org.springframework.stereotype.Service;
import org.springframework.util.Assert;

import javax.annotation.Resource;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Wave155：特征列对比（只读）——按列聚合特征核对源/目标，无需逐行比。
 *
 * <p>对标 NineData「快速对比」语义：大数据量场景下以列级聚合特征代替逐行核对。
 * 特征集五元组（全类型通用标准 SQL）：COUNT(*) / COUNT(col) / COUNT(DISTINCT col) / MIN(col) / MAX(col)。
 * 数值特征格式差异（如 9 与 9.0）按数值语义比较（BigDecimal），避免跨库型字面格式误报。</p>
 *
 * @author DBDataSync
 * @version 2.1.7
 * @date 2026-12-30
 */
@Service("columnProfileService")
public class ColumnProfileService {

    private final Logger logger = LoggerFactory.getLogger(getClass());

    /** 特征键顺序（与 SQL 投影顺序一致） */
    private static final String[] FEATURE_KEYS = {"cnt", "nn", "dis", "mn", "mx"};

    /** 特征中文名（导出与展示用） */
    private static final String[] FEATURE_NAMES = {"行数", "非空", "去重", "最小", "最大"};

    @Resource
    private ProfileComponent profileComponent;

    @Resource
    private ConnectorFactory connectorFactory;

    /**
     * 特征列对比（批量表对 × 列清单）：每列源/目标五特征并列输出并判一致；单列失败降级行。
     *
     * @param params sourceConnectorId/targetConnectorId 必填；tablePairs（行/逗号，源|目标）；columns（逗号分隔列清单）
     * @return 每列一行：sourceTable/targetTable/column/source{五特征}/target{五特征}/equal/mismatchFields/error
     */
    public List<Map<String, Object>> columnProfileCompare(Map<String, String> params) {
        String sourceConnectorId = params.get("sourceConnectorId");
        String targetConnectorId = params.get("targetConnectorId");
        Assert.hasText(sourceConnectorId, "源连接器不能为空");
        Assert.hasText(targetConnectorId, "目标连接器不能为空");
        Assert.hasText(params.get("tablePairs"), "表对列表不能为空");
        Assert.hasText(params.get("columns"), "列清单不能为空");
        List<String[]> pairs = parseTablePairs(params.get("tablePairs"));
        Assert.notEmpty(pairs, "表对列表解析后为空");
        List<String> columns = parseColumns(params.get("columns"));
        Assert.notEmpty(columns, "列清单解析后为空");

        List<Map<String, Object>> rows = new ArrayList<>(pairs.size() * columns.size());
        for (String[] pair : pairs) {
            for (String column : columns) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("sourceTable", pair[0]);
                row.put("targetTable", pair[1]);
                row.put("column", column);
                try {
                    String[] sourceFeat = profileColumnOf(sourceConnectorId, params.get("sourceDatabase"),
                            params.get("sourceSchema"), pair[0], column);
                    String[] targetFeat = profileColumnOf(targetConnectorId, params.get("targetDatabase"),
                            params.get("targetSchema"), pair[1], column);
                    row.putAll(buildProfileRow(pair[0], pair[1], column, sourceFeat, targetFeat));
                } catch (Exception e) {
                    String message = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                    row.put("error", message);
                    logger.warn("特征列对比失败: {}.{} -> {}.{}: {}", pair[0], column, pair[1], column, message);
                }
                rows.add(row);
            }
        }
        return rows;
    }

    /**
     * 特征列对比 CSV 导出（只读）——批量表对 × 列清单特征一致性摘要。
     * UTF-8 BOM + 中文表头 + CRLF + 引号转义（与行数对比导出同模式）。
     */
    public String exportColumnProfileCsv(Map<String, String> params) {
        return buildProfileCsv(columnProfileCompare(params));
    }

    /**
     * Wave155：特征 SQL 构建（静态纯函数，可单测）——单次扫描取五特征；
     * MySQL 族反引号、其他双引号（与计数 SQL 的标识符包装语义一致）。
     */
    static String buildProfileSql(String connectorType, String table, String column) {
        String type = connectorType == null ? "" : connectorType.toUpperCase(Locale.ROOT);
        String quotedTable;
        String quotedColumn;
        if (type.contains("MYSQL")) {
            quotedTable = "`" + table + "`";
            quotedColumn = "`" + column + "`";
        } else {
            quotedTable = "\"" + table + "\"";
            quotedColumn = "\"" + column + "\"";
        }
        return "SELECT COUNT(1) AS cnt, COUNT(" + quotedColumn + ") AS nn, COUNT(DISTINCT " + quotedColumn
                + ") AS dis, MIN(" + quotedColumn + ") AS mn, MAX(" + quotedColumn + ") AS mx FROM " + quotedTable;
    }

    /**
     * Wave155：特征行组装与一致性判定（静态纯函数，可单测）——五特征逐一比较；
     * 数值语义比较（9 与 9.0 判等）；null 安全（两侧无值判等）。
     *
     * @return equal（五项全等）+ mismatchFields（不等特征键列表）+ source/target 特征子 Map
     */
    static Map<String, Object> buildProfileRow(String sourceTable, String targetTable, String column,
                                               String[] sourceFeat, String[] targetFeat) {
        Assert.notNull(sourceFeat, "源特征不能为空");
        Assert.notNull(targetFeat, "目标特征不能为空");
        Assert.isTrue(sourceFeat.length >= FEATURE_KEYS.length, "源特征维度不足");
        Assert.isTrue(targetFeat.length >= FEATURE_KEYS.length, "目标特征维度不足");
        Map<String, Object> source = new LinkedHashMap<>();
        Map<String, Object> target = new LinkedHashMap<>();
        List<String> mismatchFields = new ArrayList<>();
        for (int i = 0; i < FEATURE_KEYS.length; i++) {
            String key = FEATURE_KEYS[i];
            source.put(key, sourceFeat[i]);
            target.put(key, targetFeat[i]);
            if (!featureEquals(sourceFeat[i], targetFeat[i])) {
                mismatchFields.add(key);
            }
        }
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("sourceTable", sourceTable);
        row.put("targetTable", targetTable);
        row.put("column", column);
        row.put("source", source);
        row.put("target", target);
        row.put("equal", mismatchFields.isEmpty());
        row.put("mismatchFields", mismatchFields);
        row.put("mismatchText", joinFeatureNames(mismatchFields));
        row.put("error", "");
        return row;
    }

    /**
     * 特征值比较（静态纯函数，可单测）：null 安全 + 数值语义（BigDecimal）+ 字符串精确。
     */
    static boolean featureEquals(String a, String b) {
        if (a == null && b == null) {
            return true;
        }
        if (a == null || b == null) {
            return false;
        }
        String ta = a.trim();
        String tb = b.trim();
        if (ta.isEmpty() && tb.isEmpty()) {
            return true;
        }
        if (NumberUtil.isCreatable(ta) && NumberUtil.isCreatable(tb)) {
            try {
                return new BigDecimal(ta).compareTo(new BigDecimal(tb)) == 0;
            } catch (NumberFormatException ignore) {
                // 超大/异常数字串退化为字符串比较
            }
        }
        return ta.equals(tb);
    }

    /**
     * 特征列对比 CSV 构建（静态纯函数，可单测）。
     */
    static String buildProfileCsv(List<Map<String, Object>> rows) {
        StringBuilder sb = new StringBuilder();
        sb.append('\ufeff');
        sb.append("源表,目标表,列,源行数,目标行数,源非空,目标非空,源去重,目标去重,源最小,目标最小,源最大,目标最大,一致,不一致项,错误\r\n");
        if (rows != null) {
            for (Map<String, Object> row : rows) {
                Map<String, Object> source = (Map<String, Object>) row.get("source");
                Map<String, Object> target = (Map<String, Object>) row.get("target");
                sb.append(csvCellOf(String.valueOf(row.get("sourceTable")))).append(',')
                        .append(csvCellOf(String.valueOf(row.get("targetTable")))).append(',')
                        .append(csvCellOf(String.valueOf(row.get("column")))).append(',')
                        .append(featOf(source, 0)).append(',').append(featOf(target, 0)).append(',')
                        .append(featOf(source, 1)).append(',').append(featOf(target, 1)).append(',')
                        .append(featOf(source, 2)).append(',').append(featOf(target, 2)).append(',')
                        .append(featOf(source, 3)).append(',').append(featOf(target, 3)).append(',')
                        .append(featOf(source, 4)).append(',').append(featOf(target, 4)).append(',')
                        .append(Boolean.TRUE.equals(row.get("equal")) ? "是" : "否").append(',')
                        .append(csvCellOf(String.valueOf(row.get("mismatchText") == null ? "" : row.get("mismatchText")))).append(',')
                        .append(csvCellOf(String.valueOf(row.get("error") == null ? "" : row.get("error"))))
                        .append("\r\n");
            }
        }
        return sb.toString();
    }

    /** 不一致特征中文名拼接（空列表返回空串） */
    static String joinFeatureNames(List<String> keys) {
        if (keys == null || keys.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (String key : keys) {
            int idx = Arrays.asList(FEATURE_KEYS).indexOf(key);
            if (sb.length() > 0) {
                sb.append("/");
            }
            sb.append(idx >= 0 ? FEATURE_NAMES[idx] : key);
        }
        return sb.toString();
    }

    /** 表对解析（行/逗号分隔，源|目标，兼容冒号——与行数对比同语义） */
    static List<String[]> parseTablePairs(String tablePairs) {
        List<String[]> pairs = new ArrayList<>();
        if (tablePairs == null) {
            return pairs;
        }
        String normalized = tablePairs.replace("\r\n", "\n").replace("\r", "\n");
        String[] lines = normalized.split("\n|,");
        for (String line : lines) {
            if (line == null) {
                continue;
            }
            String trimmed = line.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            int split = trimmed.indexOf('|');
            if (split < 0) {
                split = trimmed.indexOf(':');
            }
            if (split <= 0 || split >= trimmed.length() - 1) {
                continue;
            }
            pairs.add(new String[]{trimmed.substring(0, split).trim(), trimmed.substring(split + 1).trim()});
        }
        return pairs;
    }

    /** 列清单解析（行/逗号分隔，逐项 trim） */
    static List<String> parseColumns(String columns) {
        List<String> result = new ArrayList<>();
        if (columns == null) {
            return result;
        }
        String normalized = columns.replace("\r\n", "\n").replace("\r", "\n");
        for (String item : normalized.split("\n|,")) {
            if (item != null) {
                String trimmed = item.trim();
                if (!trimmed.isEmpty()) {
                    result.add(trimmed);
                }
            }
        }
        return result;
    }

    /** 单列五特征执行（临时连接，用后即关） */
    private String[] profileColumnOf(String connectorId, String database, String schema, String table, String column) {
        ConnectorConfig config = profileComponent.getConnector(connectorId).getConfig();
        DefaultConnectorServiceContext context = ConnectorServiceContextUtil.buildConnectorServiceContext(
                "column-profile", connectorId, database, schema, connectorId, database, schema, false);
        ConnectorService service = connectorFactory.getConnectorService(config);
        ConnectorInstance temp = null;
        try {
            temp = service.connect(config, context);
            if (!(temp instanceof DatabaseConnectorInstance)) {
                throw new IllegalArgumentException("连接器类型不支持特征列对比: " + config.getConnectorType());
            }
            DatabaseConnectorInstance db = (DatabaseConnectorInstance) temp;
            String sql = buildProfileSql(config.getConnectorType(), table, column);
            Object outcome = db.execute(t -> t.query(sql, rs -> {
                if (rs.next()) {
                    return new String[]{
                            objectToString(rs.getObject(1)),
                            objectToString(rs.getObject(2)),
                            objectToString(rs.getObject(3)),
                            objectToString(rs.getObject(4)),
                            objectToString(rs.getObject(5)),
                    };
                }
                return new String[]{"0", "0", "0", null, null};
            }));
            return outcome instanceof String[] ? (String[]) outcome : new String[]{"0", "0", "0", null, null};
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

    /** 查询值字符串化（null 保持 null——特征比较做 null 安全） */
    private static String objectToString(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    /** 特征子 Map 取值（空安全——降级行无子 Map） */
    private static String featOf(Map<String, Object> featureMap, int index) {
        if (featureMap == null) {
            return "";
        }
        Object value = featureMap.get(FEATURE_KEYS[index]);
        return value == null ? "" : csvCellOf(String.valueOf(value));
    }

    /** CSV 单元格转义（含逗号/引号/换行时双引号包裹） */
    static String csvCellOf(String value) {
        if (value == null) {
            return "";
        }
        String v = value.replace("\r", " ").replace("\n", " ");
        if (v.contains(",") || v.contains("\"")) {
            return "\"" + v.replace("\"", "\"\"") + "\"";
        }
        return v;
    }
}
