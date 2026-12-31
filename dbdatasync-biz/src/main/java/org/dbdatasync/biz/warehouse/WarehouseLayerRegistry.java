/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.biz.warehouse;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Wave198：数仓分层注册（LayerRegistry 纯函数——数仓方向 B 分层建模管理）。
 *
 * <p>四层标准（对标主流数仓建模规范）：ODS（贴源层）/ DWD（明细层——SCD2 拉链形态）/
 * DWS（汇总层）/ ADS（应用层）——每层带表名前缀约定（ods_/dwd_/dws_/ads_），
 * 模型目录按层归档 + 表命名规范校验。</p>
 *
 * @author DBDataSync
 * @version 2.1.7
 * @date 2026-12-31
 */
public final class WarehouseLayerRegistry {

    private WarehouseLayerRegistry() {
    }

    /** 层定义（层码/层名/表前缀/描述/顺序） */
    public static final List<Map<String, Object>> LAYERS = buildLayers();

    private static List<Map<String, Object>> buildLayers() {
        List<Map<String, Object>> layers = new ArrayList<>();
        layers.add(layer("ODS", "贴源层", "ods_", "原始业务数据 1:1 贴源接入（同步/迁移落地区——不加清洗逻辑）", 1));
        layers.add(layer("DWD", "明细层", "dwd_", "明细数据清洗与历史化（SCD2 拉链表标准形态——蜈蚣表）", 2));
        layers.add(layer("DWS", "汇总层", "dws_", "主题汇总与宽表（按主题域聚合——粒度提升）", 3));
        layers.add(layer("ADS", "应用层", "ads_", "面向应用与报表的指标结果（可直接对接 BI/看板）", 4));
        return layers;
    }

    private static Map<String, Object> layer(String code, String name, String prefix, String description, int order) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("code", code);
        m.put("name", name);
        m.put("tablePrefix", prefix);
        m.put("description", description);
        m.put("order", order);
        return m;
    }

    /**
     * 层码归一（静态纯函数，可单测）：大小写/前后空白容错；无效返回 null。
     */
    public static String normalizeLayerCode(String raw) {
        if (raw == null) {
            return null;
        }
        String code = raw.trim().toUpperCase(Locale.ROOT);
        for (Map<String, Object> layer : LAYERS) {
            if (code.equals(layer.get("code"))) {
                return code;
            }
        }
        return null;
    }

    /**
     * 按层取表前缀（静态纯函数，可单测）：无效层返回空串。
     */
    public static String tablePrefixOf(String layerCode) {
        String normalized = normalizeLayerCode(layerCode);
        if (normalized == null) {
            return "";
        }
        for (Map<String, Object> layer : LAYERS) {
            if (normalized.equals(layer.get("code"))) {
                return String.valueOf(layer.get("tablePrefix"));
            }
        }
        return "";
    }

    /**
     * 表名命名规范校验（静态纯函数，可单测）：表名须以层前缀开头（如 dwd_user_scd 属 DWD 层）。
     *
     * @param layerCode 层码（ODS/DWD/DWS/ADS）
     * @param tableName 表名
     * @return true=符合层命名规范
     */
    public static boolean isValidTableNameForLayer(String layerCode, String tableName) {
        String prefix = tablePrefixOf(layerCode);
        if (prefix.isEmpty() || tableName == null) {
            return false;
        }
        return tableName.trim().toLowerCase(Locale.ROOT).startsWith(prefix);
    }

    /**
     * 按表名推断层（静态纯函数，可单测）：前缀匹配（不匹配返回 null——自定义表不带层前缀）。
     */
    public static String inferLayerByTableName(String tableName) {
        if (tableName == null) {
            return null;
        }
        String lower = tableName.trim().toLowerCase(Locale.ROOT);
        for (Map<String, Object> layer : LAYERS) {
            if (lower.startsWith(String.valueOf(layer.get("tablePrefix")))) {
                return String.valueOf(layer.get("code"));
            }
        }
        return null;
    }

    /**
     * 模型目录条目校验（静态纯函数，可单测）：modelName 非空 + layer 有效 + tableName 命名规范。
     *
     * @return 错误信息（空串=合法）
     */
    public static String validateModelEntry(String modelName, String layerCode, String tableName) {
        if (modelName == null || modelName.trim().isEmpty()) {
            return "模型名不能为空";
        }
        if (normalizeLayerCode(layerCode) == null) {
            return "层码无效（合法值 ODS/DWD/DWS/ADS）";
        }
        if (tableName == null || tableName.trim().isEmpty()) {
            return "模型表名不能为空";
        }
        if (!isValidTableNameForLayer(layerCode, tableName)) {
            return "表名「" + tableName + "」不符合「" + normalizeLayerCode(layerCode) + "」层命名规范（前缀 "
                    + tablePrefixOf(layerCode) + "）";
        }
        return "";
    }

    /** 层码清单（顺序固定——下拉与校验提示用） */
    public static List<String> layerCodes() {
        return Arrays.asList("ODS", "DWD", "DWS", "ADS");
    }
}
