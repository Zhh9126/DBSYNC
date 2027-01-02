/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.biz.warehouse;

import com.alibaba.fastjson2.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Wave227：SCD2 物化与 SQL 建模调度整合纯函数层（数仓方向 F——DWD 层 SCD2 物化进入 DAG 调度）。
 *
 * <p>SQL 模型以 dbt 风格 config 块声明拉链物化：
 * <code>{{ config(materialized='scd2', unique_key='ID', scd2_strategy='auto') }}</code>——
 * 调度 run 按 DAG 拓扑顺序执行该模型时：模型 SQL 先物化为中间表（staging CTAS），
 * 再调用既有拉链引擎（fresh/rebuild → Scd2BuildService.build · sync → Scd2SyncService.sync），
 * 最后清理中间表。</p>
 *
 * <ul>
 *   <li>resolveStrategy——策略归一（显式参数 → config scd2_strategy → 缺省 auto；auto/fresh/rebuild/sync）</li>
 *   <li>resolveKeyColumns——业务主键列解析（显式参数 → config unique_key）</li>
 *   <li>validateScd2Model——SCD2 模型登记校验（限 DWD 层 + dwd_ 前缀 + 业务主键必填合法）</li>
 *   <li>stageTableOf——中间表名（目标表 + __stg · 标识符长度上限 128 截断）</li>
 *   <li>buildStagingStatements / buildDropStagingStatement——中间表 DDL（与拉链引擎方言一致：MySQL 反引号 · 其他双引号）</li>
 *   <li>effectiveStrategy——auto 策略落地（目标拉链表存在 → sync · 不存在 → fresh）</li>
 *   <li>buildEngineParams——拉链引擎入参翻译（source=staging · target=目标拉链表 · rebuild=1 仅 rebuild）</li>
 *   <li>summarize——SCD2 物化播报行</li>
 * </ul>
 *
 * @author DBDataSync
 * @version 2.2.3
 * @date 2027-01-02
 */
public final class Scd2ScheduleBridgeRegistry {

    private Scd2ScheduleBridgeRegistry() {
    }

    /** SCD2 调度策略：自动（目标拉链表存在 → sync，不存在 → fresh） */
    public static final String STRATEGY_AUTO = "auto";

    /** 调度策略清单（顺序固定） */
    public static final List<String> STRATEGIES = Collections.unmodifiableList(
            Arrays.asList(STRATEGY_AUTO, Scd2MaterialRegistry.STRATEGY_FRESH,
                    Scd2MaterialRegistry.STRATEGY_REBUILD, Scd2MaterialRegistry.STRATEGY_SYNC));

    /** 中间表后缀约定（staging CTAS 产物，物化完成后清理） */
    public static final String STAGING_SUFFIX = "__stg";

    /** 标识符长度上限（Oracle 12.2+ / 其他库统一上限） */
    public static final int MAX_IDENT_LENGTH = 128;

    /**
     * SCD2 调度策略归一（纯函数，可单测）：显式参数优先 → config scd2_strategy → 缺省 auto；
     * 合法值 auto / fresh / rebuild / sync（大小写容错）；其余拒绝。
     */
    public static String resolveStrategy(String modelSql, String explicit) {
        String raw = explicit == null ? "" : explicit.trim();
        if (raw.isEmpty()) {
            Map<String, String> cfg = Scd2MaterialRegistry.parseConfig(modelSql);
            String fromCfg = cfg.get("scd2_strategy");
            raw = fromCfg == null ? "" : fromCfg.trim();
        }
        if (raw.isEmpty()) {
            return STRATEGY_AUTO;
        }
        String v = raw.toLowerCase(Locale.ROOT);
        if (!STRATEGIES.contains(v)) {
            throw new IllegalArgumentException("不支持的 SCD2 物化策略: " + raw + "（合法值 auto / fresh / rebuild / sync）");
        }
        return v;
    }

    /**
     * 业务主键列解析（纯函数，可单测）：显式参数优先 → config unique_key；逗号/顿号/分号分隔、
     * 忽略大小写去重保序。
     */
    public static List<String> resolveKeyColumns(String modelSql, String rawKeys) {
        String raw = rawKeys == null ? "" : rawKeys.trim();
        if (raw.isEmpty()) {
            Map<String, String> cfg = Scd2MaterialRegistry.parseConfig(modelSql);
            String fromCfg = cfg.get("unique_key");
            raw = fromCfg == null ? "" : fromCfg;
        }
        return Scd2MaterialRegistry.parseKeyColumns(raw);
    }

    /**
     * SCD2 模型登记校验（纯函数，可单测）：层必须 DWD + 目标表 dwd_ 前缀 + 业务主键必填 +
     * 主键列名为合法标识符。策略非法由 resolveStrategy 拒绝。
     *
     * @return 错误信息（空串=合法）
     */
    public static String validateScd2Model(String layerCode, String targetTable, List<String> keyColumns) {
        if (!"DWD".equals(WarehouseLayerRegistry.normalizeLayerCode(layerCode))) {
            return "SCD2 物化限 DWD 层模型（当前层: "
                    + (layerCode == null || layerCode.trim().isEmpty() ? "空" : layerCode.trim()) + "）";
        }
        if (targetTable == null || targetTable.trim().isEmpty()) {
            return "目标表名不能为空";
        }
        if (!WarehouseLayerRegistry.isValidTableNameForLayer("DWD", targetTable)) {
            return "目标表名「" + targetTable.trim() + "」须以 dwd_ 前缀开头（DWD 层命名规范）";
        }
        if (keyColumns == null || keyColumns.isEmpty()) {
            return "SCD2 物化需要业务主键列（keyColumns 或 config unique_key——逗号分隔）";
        }
        for (String key : keyColumns) {
            if (key != null && !key.trim().isEmpty() && !SqlModelScheduleRegistry.isValidIdentifier(key.trim())) {
                return "业务主键列名非法: " + key.trim();
            }
        }
        return "";
    }

    /**
     * 标识符引用（纯函数，可单测）：与拉链引擎 Scd2Support / Scd2BuildService / Scd2SyncService 方言一致——
     * MySQL 反引号，其他（含 Oracle）双引号。
     */
    public static String quoteScd2Ident(String connectorType, String name) {
        String type = connectorType == null ? "" : connectorType.toUpperCase(Locale.ROOT);
        String t = name == null ? "" : name.trim();
        if (type.contains("MYSQL")) {
            return "`" + t + "`";
        }
        return "\"" + t + "\"";
    }

    /**
     * 中间表名（纯函数，可单测）：目标拉链表 + __stg；目标表名非法抛 IllegalArgumentException；
     * 超长（> 128）截断目标前缀保持后缀。
     */
    public static String stageTableOf(String targetTable) {
        String target = targetTable == null ? "" : targetTable.trim();
        if (!SqlModelScheduleRegistry.isValidIdentifier(target)) {
            throw new IllegalArgumentException("目标表名非法: " + targetTable);
        }
        String staging = target + STAGING_SUFFIX;
        if (staging.length() > MAX_IDENT_LENGTH) {
            staging = target.substring(0, MAX_IDENT_LENGTH - STAGING_SUFFIX.length()) + STAGING_SUFFIX;
        }
        return staging;
    }

    /**
     * 中间表物化语句（纯函数，可单测）：[DROP TABLE staging（执行端忽略失败）, CREATE TABLE staging AS 编译SQL]
     * ——staging 与拉链引擎同方言双引号（Oracle 小写带引号），保证引擎读取源中间表名一致。
     */
    public static List<String> buildStagingStatements(String connectorType, String stagingTable, String compiledSql) {
        String staging = quoteScd2Ident(connectorType, stagingTable);
        String sql = compiledSql == null ? "" : compiledSql.trim();
        List<String> stmts = new ArrayList<>();
        stmts.add("DROP TABLE " + staging);
        stmts.add("CREATE TABLE " + staging + " AS " + sql);
        return stmts;
    }

    /** 中间表清理语句（纯函数，可单测）：DROP TABLE staging */
    public static String buildDropStagingStatement(String connectorType, String stagingTable) {
        return "DROP TABLE " + quoteScd2Ident(connectorType, stagingTable);
    }

    /**
     * 策略落地（纯函数，可单测）：auto → 目标拉链表存在 ? sync : fresh；fresh/rebuild/sync 原样；
     * 空/未知拒绝。
     */
    public static String effectiveStrategy(String declaredStrategy, boolean targetExists) {
        String s = declaredStrategy == null ? "" : declaredStrategy.trim().toLowerCase(Locale.ROOT);
        if (s.isEmpty() || STRATEGY_AUTO.equals(s)) {
            return targetExists ? Scd2MaterialRegistry.STRATEGY_SYNC : Scd2MaterialRegistry.STRATEGY_FRESH;
        }
        if (!STRATEGIES.contains(s)) {
            throw new IllegalArgumentException("不支持的 SCD2 物化策略: " + declaredStrategy);
        }
        return s;
    }

    /**
     * 拉链引擎入参翻译（纯函数，可单测）：source=中间表（与目标同连接器）/ target=目标拉链表 /
     * keyColumns 逗号拼接 / rebuild=1 仅 rebuild 策略（sync 不传 rebuild）。
     */
    public static Map<String, String> buildEngineParams(String connectorId, String stagingTable, String targetTable,
                                                        String effectiveStrategy, List<String> keyColumns) {
        Map<String, String> params = new LinkedHashMap<>();
        String cid = connectorId == null ? "" : connectorId.trim();
        params.put("sourceConnectorId", cid);
        params.put("sourceTable", stagingTable == null ? "" : stagingTable.trim());
        params.put("targetConnectorId", cid);
        params.put("targetTable", targetTable == null ? "" : targetTable.trim());
        if (keyColumns != null && !keyColumns.isEmpty()) {
            params.put("keyColumns", String.join(",", keyColumns));
        }
        if (Scd2MaterialRegistry.STRATEGY_REBUILD.equals(effectiveStrategy)) {
            params.put("rebuild", "1");
        }
        return params;
    }

    /**
     * SCD2 物化播报行（纯函数，可单测）：
     * fresh → 「SCD2 物化 fresh · 开链 20 行」；rebuild → 「SCD2 物化 rebuild · 封全重开 20 行」；
     * sync → 「SCD2 物化 auto→sync · 新增 1 · 变更 1 · 关闭 1 · 新开 2」（auto 落地标注 auto→实际策略）。
     */
    public static String summarize(String declaredStrategy, String effectiveStrategy, JSONObject result) {
        String declared = declaredStrategy == null ? "" : declaredStrategy.trim().toLowerCase(Locale.ROOT);
        String eff = effectiveStrategy == null ? "" : effectiveStrategy.trim().toLowerCase(Locale.ROOT);
        JSONObject r = result == null ? new JSONObject() : result;
        StringBuilder sb = new StringBuilder("SCD2 物化 ");
        if (STRATEGY_AUTO.equals(declared) && !eff.isEmpty()) {
            sb.append(STRATEGY_AUTO).append("→").append(eff);
        } else {
            sb.append(eff.isEmpty() ? (declared.isEmpty() ? "?" : declared) : eff);
        }
        if (Scd2MaterialRegistry.STRATEGY_SYNC.equals(eff)) {
            sb.append(" · 新增 ").append(r.getIntValue("newCount"));
            sb.append(" · 变更 ").append(r.getIntValue("changedCount"));
            sb.append(" · 关闭 ").append(r.getIntValue("closedCount"));
            sb.append(" · 新开 ").append(r.getIntValue("openedCount"));
        } else if (Scd2MaterialRegistry.STRATEGY_REBUILD.equals(eff)) {
            sb.append(" · 封全重开 ").append(r.getIntValue("insertRows")).append(" 行");
        } else {
            sb.append(" · 开链 ").append(r.getIntValue("insertRows")).append(" 行");
        }
        return sb.toString();
    }
}