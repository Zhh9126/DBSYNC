/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.biz.warehouse;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import org.apache.commons.io.FileUtils;
import org.dbdatasync.biz.warehouse.WarehouseModelService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import javax.annotation.Resource;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Wave207：数仓质量规则绑定模型目录（模型级规则配置——JSON 落盘模式与模型目录一致）。
 *
 * <p>绑定 = 模型 + 规则类型 + 列 + 阈值/枚举 + 连接信息（Wave208：connectorId/database/schema
 * 存入绑定——定时执行无人传参时按绑定回退）；runForModel 按绑定逐条执行
 * （绑定转参数复用 QualityCheckService.check）——模型级质量报告一次汇总。</p>
 *
 * @author DBDataSync
 * @version 2.1.8
 * @date 2027-01-01
 */
@Service("qualityRuleBindingService")
public class QualityRuleBindingService {

    private final Logger logger = LoggerFactory.getLogger(getClass());

    /** 绑定落盘文件 */
    private static final File STORE = new File("/datasync/run-wave32/data/warehouse-quality-rules.json");

    @Resource
    private QualityCheckService qualityCheckService;

    @Resource
    private WarehouseModelService warehouseModelService;

    /**
     * 绑定登记（upsert by id）：modelId + ruleCode 必填；column/enumValues/threshold 可选；
     * connectorId/database/schema 可选（Wave208——定时执行连接信息回退源）。
     */
    public synchronized JSONObject bind(Map<String, String> params) {
        String modelId = trimToNull(params.get("modelId"));
        String ruleCode = trimToNull(params.get("ruleCode"));
        if (modelId == null) {
            throw new IllegalArgumentException("模型 ID 不能为空");
        }
        if (ruleCode == null || QualityRuleRegistry.ruleCodes().indexOf(ruleCode) < 0) {
            throw new IllegalArgumentException("规则类型无效（合法值 " + QualityRuleRegistry.ruleCodes() + "）");
        }
        // Wave232：正则匹配 / 数值范围专属入参校验（非法拒绝，不落盘）
        String regexPattern = trimOrEmpty(params.get("regexPattern"));
        String minValue = trimOrEmpty(params.get("minValue"));
        String maxValue = trimOrEmpty(params.get("maxValue"));
        String distinctRange = trimOrEmpty(params.get("distinctRange"));
        String ruleInputErr = QualityRuleRegistry.validateRuleInputs(ruleCode,
                trimToNull(regexPattern), trimToNull(minValue), trimToNull(maxValue),
                trimToNull(distinctRange), trimToNull(params.get("threshold")));
        if (ruleInputErr != null) {
            throw new IllegalArgumentException(ruleInputErr);
        }
        // 模型存在性校验（目录联动——绑定必须指向已登记模型）
        JSONObject model = findModel(modelId);
        List<JSONObject> bindings = load();
        JSONObject entry = null;
        String id = trimToNull(params.get("id"));
        if (id != null) {
            for (JSONObject b : bindings) {
                if (id.equals(b.getString("id"))) {
                    entry = b;
                    break;
                }
            }
        }
        if (entry == null) {
            entry = new JSONObject();
            entry.put("id", UUID.randomUUID().toString());
            bindings.add(entry);
        }
        entry.put("modelId", modelId);
        entry.put("modelName", model == null ? "" : model.getString("modelName"));
        entry.put("tableName", model == null ? "" : model.getString("tableName"));
        entry.put("layerCode", model == null ? "" : model.getString("layerCode"));
        entry.put("ruleCode", ruleCode);
        entry.put("column", trimOrEmpty(params.get("column")));
        entry.put("threshold", trimOrEmpty(params.get("threshold")));
        entry.put("enumValues", trimOrEmpty(params.get("enumValues")));
        entry.put("baseline", trimOrEmpty(params.get("baseline")));
        entry.put("regexPattern", regexPattern);
        entry.put("minValue", minValue);
        entry.put("maxValue", maxValue);
        entry.put("distinctRange", distinctRange);
        entry.put("connectorId", trimOrEmpty(params.get("connectorId")));
        entry.put("database", trimOrEmpty(params.get("database")));
        entry.put("schema", trimOrEmpty(params.get("schema")));
        entry.put("updateTime", System.currentTimeMillis());
        persist(bindings);
        return entry;
    }

    /** 绑定清单（modelId 可选过滤） */
    public JSONObject list(Map<String, String> params) {
        String modelId = trimToNull(params.get("modelId"));
        List<JSONObject> all = load();
        List<JSONObject> matched = new ArrayList<>();
        for (JSONObject b : all) {
            if (modelId == null || modelId.equals(b.getString("modelId"))) {
                matched.add(b);
            }
        }
        JSONObject out = new JSONObject();
        out.put("total", matched.size());
        out.put("bindings", matched);
        return out;
    }

    /** 绑定删除（by id） */
    public synchronized JSONObject remove(String id) {
        if (id == null || id.trim().isEmpty()) {
            throw new IllegalArgumentException("绑定 ID 不能为空");
        }
        List<JSONObject> bindings = load();
        boolean removed = bindings.removeIf(b -> id.equals(b.getString("id")));
        if (!removed) {
            throw new IllegalArgumentException("绑定不存在: " + id);
        }
        persist(bindings);
        JSONObject out = new JSONObject();
        out.put("removed", id);
        out.put("total", bindings.size());
        return out;
    }

    /**
     * 模型级质量报告：按该模型全部绑定逐条执行（绑定转参数——复用 check）。
     *
     * <p>Wave208：连接信息回退——显式传参优先，未传（空）时取绑定组第一条非空 connectorId
     * 所在绑定的连接信息（定时执行 runAll 无人传参场景）。</p>
     *
     * @return {modelId, tableName, checks:[{bindingId, ruleCode, ...check 结果}], passCount, failCount, allPass}
     */
    public JSONObject runForModel(String modelId, String connectorId, String database, String schema) {
        if (modelId == null || modelId.trim().isEmpty()) {
            throw new IllegalArgumentException("模型 ID 不能为空");
        }
        JSONObject model = findModel(modelId);
        if (model == null) {
            throw new IllegalArgumentException("模型不存在: " + modelId);
        }
        String tableName = model.getString("tableName");
        List<JSONObject> all = load();
        List<JSONObject> modelBindings = new ArrayList<>();
        for (JSONObject b : all) {
            if (modelId.equals(b.getString("modelId"))) {
                modelBindings.add(b);
            }
        }
        Map<String, String> conn = resolveConnectorParams(modelBindings, connectorId, database, schema);
        String effectiveConnectorId = conn.get("connectorId");
        if (effectiveConnectorId == null || effectiveConnectorId.isEmpty()) {
            throw new IllegalArgumentException("连接器不能为空（绑定未存连接信息且未显式传入——Wave208 绑定可存 connectorId/database/schema）");
        }
        String effectiveDatabase = conn.get("database");
        String effectiveSchema = conn.get("schema");
        List<JSONObject> checks = new ArrayList<>();
        for (JSONObject b : modelBindings) {
            Map<String, String> checkParams = buildRuleParams(
                    effectiveConnectorId, effectiveDatabase, effectiveSchema, tableName, b);
            JSONObject result = qualityCheckService.check(checkParams);
            JSONObject wrapped = new JSONObject();
            wrapped.put("bindingId", b.getString("id"));
            wrapped.put("ruleCode", b.getString("ruleCode"));
            wrapped.put("column", b.getString("column"));
            wrapped.put("pass", result.get("allPass"));
            wrapped.put("rules", result.get("rules"));
            wrapped.put("passCount", result.get("passCount"));
            wrapped.put("failCount", result.get("failCount"));
            checks.add(wrapped);
        }
        int passCount = 0;
        for (JSONObject c : checks) {
            if (Boolean.TRUE.equals(c.get("pass"))) {
                passCount++;
            }
        }
        JSONObject out = new JSONObject();
        out.put("modelId", modelId);
        out.put("modelName", model.getString("modelName"));
        out.put("tableName", tableName);
        out.put("layerCode", model.getString("layerCode"));
        out.put("checks", checks);
        out.put("checkCount", checks.size());
        out.put("passCount", passCount);
        out.put("failCount", checks.size() - passCount);
        out.put("allPass", checks.isEmpty() || passCount == checks.size());
        return out;
    }

    /**
     * 绑定转检查参数（静态纯函数，可单测）——绑定字段映射 check 入参。
     */
    static Map<String, String> buildRuleParams(String connectorId, String database, String schema,
                                              String tableName, JSONObject binding) {
        Map<String, String> p = new LinkedHashMap<>();
        p.put("connectorId", connectorId == null ? "" : connectorId);
        p.put("database", database == null ? "" : database);
        p.put("schema", schema == null ? "" : schema);
        p.put("table", tableName == null ? "" : tableName);
        if (binding == null) {
            return p;
        }
        putIfNotBlank(p, "column", binding.getString("column"));
        putIfNotBlank(p, "enumValues", binding.getString("enumValues"));
        putIfNotBlank(p, "baseline", binding.getString("baseline"));
        putIfNotBlank(p, "regexPattern", binding.getString("regexPattern"));
        putIfNotBlank(p, "minValue", binding.getString("minValue"));
        putIfNotBlank(p, "maxValue", binding.getString("maxValue"));
        putIfNotBlank(p, "distinctRange", binding.getString("distinctRange"));
        String ruleCode = binding.getString("ruleCode");
        String threshold = binding.getString("threshold");
        if (threshold != null && !threshold.trim().isEmpty()) {
            if (QualityRuleRegistry.RULE_NULL_RATE.equals(ruleCode)) {
                p.put("nullThreshold", threshold);
            } else if (QualityRuleRegistry.RULE_ENUM_VALID.equals(ruleCode)) {
                p.put("invalidThreshold", threshold);
            } else if (QualityRuleRegistry.RULE_ROW_BASELINE.equals(ruleCode)) {
                p.put("driftPct", threshold);
            } else if (QualityRuleRegistry.RULE_REGEX_MATCH.equals(ruleCode)) {
                p.put("regexThreshold", threshold);
            } else if (QualityRuleRegistry.RULE_VALUE_RANGE.equals(ruleCode)) {
                p.put("rangeThreshold", threshold);
            } else if (QualityRuleRegistry.RULE_FRESHNESS.equals(ruleCode)) {
                p.put("freshnessMaxAgeHours", threshold);
            }
        }
        return p;
    }

    private static void putIfNotBlank(Map<String, String> p, String key, String v) {
        if (v != null && !v.trim().isEmpty()) {
            p.put(key, v.trim());
        }
    }

    /**
     * 连接信息回退（Wave208 静态纯函数，可单测）：显式传参逐字段优先，
     * 空字段回退绑定组第一条非空 connectorId 所在绑定的 connectorId/database/schema。
     */
    static Map<String, String> resolveConnectorParams(List<JSONObject> modelBindings,
                                                      String explicitConnectorId,
                                                      String explicitDatabase,
                                                      String explicitSchema) {
        Map<String, String> out = new LinkedHashMap<>();
        String fallbackCid = "";
        String fallbackDb = "";
        String fallbackSchema = "";
        if (modelBindings != null) {
            for (JSONObject b : modelBindings) {
                String cid = b == null ? null : b.getString("connectorId");
                if (cid != null && !cid.trim().isEmpty()) {
                    fallbackCid = cid.trim();
                    String db = b.getString("database");
                    String sch = b.getString("schema");
                    fallbackDb = db == null ? "" : db.trim();
                    fallbackSchema = sch == null ? "" : sch.trim();
                    break;
                }
            }
        }
        out.put("connectorId", resolveField(explicitConnectorId, fallbackCid));
        out.put("database", resolveField(explicitDatabase, fallbackDb));
        out.put("schema", resolveField(explicitSchema, fallbackSchema));
        return out;
    }

    private static String resolveField(String explicit, String fallback) {
        if (explicit != null && !explicit.trim().isEmpty()) {
            return explicit.trim();
        }
        return fallback == null ? "" : fallback;
    }

    /** 模型查找（目录联动） */
    private JSONObject findModel(String modelId) {
        JSONObject list = warehouseModelService.list(new LinkedHashMap<String, String>());
        Object models = list == null ? null : list.get("models");
        if (models instanceof List) {
            for (Object mo : (List<?>) models) {
                if (mo instanceof JSONObject && modelId.equals(((JSONObject) mo).getString("id"))) {
                    return (JSONObject) mo;
                }
            }
        }
        return null;
    }

    /** 读绑定（空文件容错） */
    private List<JSONObject> load() {
        try {
            if (!STORE.exists() || STORE.length() == 0) {
                return new ArrayList<>();
            }
            JSONObject root = JSON.parseObject(FileUtils.readFileToString(STORE, StandardCharsets.UTF_8));
            JSONArray arr = root.getJSONArray("bindings");
            List<JSONObject> out = new ArrayList<>();
            if (arr != null) {
                for (int i = 0; i < arr.size(); i++) {
                    out.add(arr.getJSONObject(i));
                }
            }
            return out;
        } catch (Exception e) {
            logger.warn("质量规则绑定读取失败（回退空）: {}", e.getMessage());
            return new ArrayList<>();
        }
    }

    /** 持久化（原子写——Wave207 修复：moveFile 目标已存在时报 Destination exists，先删目标再 move） */
    private void persist(List<JSONObject> bindings) {
        try {
            STORE.getParentFile().mkdirs();
            JSONObject root = new JSONObject();
            root.put("bindings", bindings);
            File tmp = new File(STORE.getAbsolutePath() + ".tmp");
            FileUtils.writeStringToFile(tmp, root.toJSONString(), StandardCharsets.UTF_8);
            if (STORE.exists()) {
                FileUtils.deleteQuietly(STORE);
            }
            FileUtils.moveFile(tmp, STORE);
        } catch (Exception e) {
            throw new IllegalArgumentException("绑定保存失败: " + e.getMessage());
        }
    }

    private static String trimToNull(String raw) {
        if (raw == null) {
            return null;
        }
        String t = raw.trim();
        return t.isEmpty() ? null : t;
    }

    private static String trimOrEmpty(String raw) {
        return raw == null ? "" : raw.trim();
    }
}
