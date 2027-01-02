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
import org.springframework.util.Assert;

import javax.annotation.Resource;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Wave206：数仓数据质量检查执行层（方向 D——薄封装）。
 *
 * <p>一次统计查询（buildProfileStatSql）取 count/nn/dis/null_cnt/enum_invalid，
 * 四类规则（QualityRuleRegistry 纯函数）逐一评估——只读检查（不修改数据）。</p>
 *
 * @author DBDataSync
 * @version 2.1.7
 * @date 2027-01-01
 */
@Service("qualityCheckService")
public class QualityCheckService {

    private final Logger logger = LoggerFactory.getLogger(getClass());

    @Resource
    private ProfileComponent profileComponent;

    @Resource
    private ConnectorFactory connectorFactory;

    /**
     * 质量检查（只读）：表级四类规则一次执行。
     *
     * @param params connectorId/database/schema/table（必填）；column（目标列——NULL_RATE/UNIQUE_PK/ENUM_VALID/REGEX_MATCH/VALUE_RANGE 用）；
     *               enumValues（逗号分隔合法枚举）；nullThreshold（默认 5.0）；
     *               invalidThreshold（默认 1.0）；driftPct（默认 20.0）；baseline（行数基线——空则跳过 ROW_BASELINE）；
     *               regexPattern/regexThreshold（Wave232 正则匹配——缺省 1.0）；minValue/maxValue/rangeThreshold（Wave232 数值范围——缺省 1.0）
     * @return {stats, rules:[{code, pass, ...detail}], passCount, failCount, allPass, templates}
     */
    public JSONObject check(Map<String, String> params) {
        String connectorId = params.get("connectorId");
        Assert.hasText(connectorId, "连接器不能为空");
        Assert.hasText(params.get("table"), "表名不能为空");
        String column = trimToNull(params.get("column"));
        String table = params.get("table").trim();
        // 枚举值清单
        List<String> enumValues = new ArrayList<>();
        String rawEnums = params.get("enumValues");
        if (rawEnums != null) {
            for (String v : rawEnums.split(",")) {
                if (v != null && !v.trim().isEmpty()) {
                    enumValues.add(v.trim());
                }
            }
        }
        double nullThreshold = parseDouble(params.get("nullThreshold"), 5.0);
        double invalidThreshold = parseDouble(params.get("invalidThreshold"), 1.0);
        double driftPct = parseDouble(params.get("driftPct"), 20.0);
        Long baseline = parseLong(params.get("baseline"));
        // Wave232：正则匹配 / 数值范围参数（非法直接拒绝，不生成 SQL）
        String regexPattern = trimToNull(params.get("regexPattern"));
        String minValue = trimToNull(params.get("minValue"));
        String maxValue = trimToNull(params.get("maxValue"));
        double regexThreshold = parseDouble(params.get("regexThreshold"), 1.0);
        double rangeThreshold = parseDouble(params.get("rangeThreshold"), 1.0);
        if (regexPattern != null) {
            String err = QualityRuleRegistry.validateRegexPattern(regexPattern);
            if (err != null) {
                throw new IllegalArgumentException(err);
            }
        }
        if (minValue != null || maxValue != null) {
            String err = QualityRuleRegistry.validateRange(minValue, maxValue);
            if (err != null) {
                throw new IllegalArgumentException(err);
            }
        }
        // Wave233：去重计数 / 时效性参数（非法直接拒绝，不生成 SQL）
        String distinctRange = trimToNull(params.get("distinctRange"));
        String freshnessMaxAgeHours = trimToNull(params.get("freshnessMaxAgeHours"));
        if (distinctRange != null) {
            String err = QualityRuleRegistry.validateDistinctRange(distinctRange);
            if (err != null) {
                throw new IllegalArgumentException(err);
            }
        }
        if (freshnessMaxAgeHours != null) {
            String err = QualityRuleRegistry.validateFreshnessThreshold(freshnessMaxAgeHours);
            if (err != null) {
                throw new IllegalArgumentException(err);
            }
        }

        // 1) 统计查询（临时连接）
        ConnectorConfig config = profileComponent.getConnector(connectorId).getConfig();
        String sql = QualityRuleRegistry.buildProfileStatSql(config.getConnectorType(), table, column,
                enumValues, regexPattern, minValue, maxValue, freshnessMaxAgeHours);
        Map<String, Object> stats = executeStat(connectorId, params, sql);
        long cnt = asLong(stats.get("cnt"));
        Long nn = stats.containsKey("nn") ? asLong(stats.get("nn")) : null;
        Long dis = stats.containsKey("dis") ? asLong(stats.get("dis")) : null;
        Long nullCnt = stats.containsKey("null_cnt") ? asLong(stats.get("null_cnt")) : null;
        Long enumInvalid = stats.containsKey("enum_invalid") ? asLong(stats.get("enum_invalid")) : null;
        Long regexInvalid = stats.containsKey("regex_invalid") ? asLong(stats.get("regex_invalid")) : null;
        Long rangeInvalid = stats.containsKey("range_invalid") ? asLong(stats.get("range_invalid")) : null;
        Double freshnessAge = stats.containsKey("freshness_age") ? asDouble(stats.get("freshness_age")) : null;

        // 2) 规则评估（纯函数）
        List<JSONObject> rules = new ArrayList<>();
        if (column != null && nullCnt != null) {
            rules.add(wrap(QualityRuleRegistry.RULE_NULL_RATE,
                    QualityRuleRegistry.evaluateNullRate(nullCnt, cnt, nullThreshold)));
            if (dis != null) {
                rules.add(wrap(QualityRuleRegistry.RULE_UNIQUE_PK,
                        QualityRuleRegistry.evaluateUniquePk(nn == null ? cnt : nn, dis)));
            }
            if (enumInvalid != null) {
                rules.add(wrap(QualityRuleRegistry.RULE_ENUM_VALID,
                        QualityRuleRegistry.evaluateEnumValid(enumInvalid, cnt, invalidThreshold)));
            }
            if (regexInvalid != null) {
                rules.add(wrap(QualityRuleRegistry.RULE_REGEX_MATCH,
                        QualityRuleRegistry.evaluateRegexMatch(regexInvalid, cnt, regexThreshold)));
            }
            if (rangeInvalid != null) {
                rules.add(wrap(QualityRuleRegistry.RULE_VALUE_RANGE,
                        QualityRuleRegistry.evaluateValueRange(rangeInvalid, cnt, rangeThreshold)));
            }
            // Wave233：去重计数规则（dis 计数 落在 distinctRange 区间）
            if (distinctRange != null && dis != null) {
                Long[] range = QualityRuleRegistry.parseDistinctRange(distinctRange);
                rules.add(wrap(QualityRuleRegistry.RULE_DISTINCT_COUNT,
                        QualityRuleRegistry.evaluateDistinctCount(dis, cnt, range[0], range[1])));
            }
            // Wave233：时效性规则（列最大时间距今 ≤ freshnessMaxAgeHours 小时）
            if (freshnessMaxAgeHours != null) {
                rules.add(wrap(QualityRuleRegistry.RULE_FRESHNESS,
                        QualityRuleRegistry.evaluateFreshness(freshnessAge, Double.parseDouble(freshnessMaxAgeHours))));
            }
        }
        if (baseline != null) {
            rules.add(wrap(QualityRuleRegistry.RULE_ROW_BASELINE,
                    QualityRuleRegistry.evaluateRowBaseline(cnt, baseline, driftPct)));
        }

        int passCount = 0;
        for (JSONObject r : rules) {
            if (Boolean.TRUE.equals(r.get("pass"))) {
                passCount++;
            }
        }
        JSONObject out = new JSONObject();
        out.put("table", table);
        out.put("column", column == null ? "" : column);
        out.put("stats", stats);
        out.put("rules", rules);
        out.put("passCount", passCount);
        out.put("failCount", rules.size() - passCount);
        out.put("allPass", rules.isEmpty() || passCount == rules.size());
        out.put("templates", QualityRuleRegistry.TEMPLATES);
        return out;
    }

    /** 规则结果包装（code + detail） */
    private JSONObject wrap(String code, Map<String, Object> detail) {
        JSONObject r = new JSONObject();
        r.put("code", code);
        r.putAll(detail);
        return r;
    }

    /** 统计查询执行（临时连接，用后即关） */
    private Map<String, Object> executeStat(String connectorId, Map<String, String> params, String sql) {
        DefaultConnectorServiceContext context = ConnectorServiceContextUtil.buildConnectorServiceContext(
                "quality-check", connectorId, params.get("database"), params.get("schema"),
                connectorId, params.get("database"), params.get("schema"), false);
        ConnectorService service = connectorFactory.getConnectorService(
                profileComponent.getConnector(connectorId).getConfig());
        ConnectorInstance temp = null;
        try {
            temp = service.connect(profileComponent.getConnector(connectorId).getConfig(), context);
            if (!(temp instanceof DatabaseConnectorInstance)) {
                throw new IllegalArgumentException("连接器类型不支持质量检查");
            }
            DatabaseConnectorInstance db = (DatabaseConnectorInstance) temp;
            Object outcome = db.execute(t -> t.query(sql, rs -> {
                Map<String, Object> row = new java.util.LinkedHashMap<>();
                int n = rs.getMetaData().getColumnCount();
                if (rs.next()) {
                    for (int i = 1; i <= n; i++) {
                        row.put(rs.getMetaData().getColumnLabel(i).toLowerCase(Locale.ROOT), rs.getObject(i));
                    }
                }
                return row;
            }));
            @SuppressWarnings("unchecked")
            Map<String, Object> result = (Map<String, Object>) outcome;
            return result == null ? new java.util.LinkedHashMap<>() : result;
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            logger.warn("质量统计查询失败: {} -> {}", sql, e.getMessage());
            throw new IllegalArgumentException("质量统计查询失败: " + brief(e.getMessage()));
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

    /** 数值解析（默认值兜底） */
    private static double parseDouble(String raw, double def) {
        if (raw == null || raw.trim().isEmpty()) {
            return def;
        }
        try {
            return Double.parseDouble(raw.trim());
        } catch (NumberFormatException e) {
            return def;
        }
    }

    private static Long parseLong(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return null;
        }
        try {
            return Long.parseLong(raw.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static Double asDouble(Object v) {
        if (v == null) {
            return null;
        }
        if (v instanceof Number) {
            return ((Number) v).doubleValue();
        }
        try {
            return Double.valueOf(String.valueOf(v).trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static long asLong(Object v) {
        if (v instanceof Number) {
            return ((Number) v).longValue();
        }
        return 0L;
    }

    private static String trimToNull(String raw) {
        if (raw == null) {
            return null;
        }
        String t = raw.trim();
        return t.isEmpty() ? null : t;
    }

    private static String brief(String message) {
        if (message == null) {
            return "";
        }
        String oneLine = message.split("\n")[0];
        return oneLine.length() > 120 ? oneLine.substring(0, 120) : oneLine;
    }
}
