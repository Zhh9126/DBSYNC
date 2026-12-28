/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.parser.impl;

import org.dbdatasync.parser.model.Mapping;
import org.dbdatasync.sdk.constant.ConfigConstant;
import org.dbdatasync.sdk.model.Field;
import org.dbdatasync.sdk.model.Table;

import java.sql.Types;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Wave79：整库迁移大表自动分片并发读决策器。
 *
 * <p>此前整库迁移（DatabaseSyncTaskRunner）刻意不写 fullSplitKey/fullSplitCount（见 buildStubMapping
 * 注释），大表只能单线程游标读全量；表级 mapping 通道虽有完整的分片并发读实现
 * （value 值域均分 / sample 采样均分，ParserComponentImpl.executeSliced），整库迁移却用不上。
 * 本决策器按源表主键自动选择分片策略，把既有分片能力带入整库迁移：</p>
 *
 * <ul>
 *     <li>数值（整型）主键 → {@code fullSplitMode=value} 值域算术均分（MIN/MAX 等宽切）；</li>
 *     <li>非数值主键（字符串 / 日期等）→ {@code fullSplitMode=sample} 采样均分（按行均分抗倾斜）；</li>
 *     <li>无主键 → 不写分片参数，保持原串行路径（存量任务零影响）。</li>
 * </ul>
 *
 * <p>分片数默认跟随任务 {@code threadNum} 并夹紧到 [2, 8]（与表级并发叠加时不至于连接爆炸），
 * 可用系统属性 {@value #SYSPROP_SLICES} 覆盖（2~64）；总开关 {@value #SYSPROP_ENABLED}
 * （默认 true）可在异常场景一键关闭回退全串行。空表 / 值域不足时由 ParserComponentImpl
 * 自动降级串行（buildValueIntervals 返回 null），无需在此处理。</p>
 */
public final class FullSplitPlanner {

    /** 总开关（默认开启）：false 时所有表均保持串行全量读 */
    public static final String SYSPROP_ENABLED = "dbdatasync.fullsplit.enabled";
    /** 分片数覆盖（默认 0 = 跟随 threadNum 并夹紧 [2,8]；允许 2~64） */
    public static final String SYSPROP_SLICES = "dbdatasync.fullsplit.slices";

    /** 数值主键判定：java.sql.Types 整型族（BIGINT / INTEGER / SMALLINT / TINYINT） */
    private static final int[] INTEGER_TYPES = {Types.BIGINT, Types.INTEGER, Types.SMALLINT, Types.TINYINT};

    /** 数值主键判定：常见整型类型名兜底（含自增序列 serial / bigserial） */
    private static final String[] INTEGER_TYPE_NAMES = {
            "int", "integer", "bigint", "smallint", "tinyint", "mediumint", "serial", "bigserial", "int8", "int4", "int2"
    };

    /** 单表默认分片数上限（与表级并发叠加时的保守上限） */
    static final int MAX_DEFAULT_SLICES = 8;
    /** 单表默认分片数下限 */
    static final int MIN_SLICES = 2;
    /** 属性覆盖时的硬上限（ParserComponentImpl.normalizeSplitCount 另有 1024 兜底） */
    static final int MAX_OVERRIDE_SLICES = 64;

    private FullSplitPlanner() {
    }

    /**
     * 决策结果（null = 不分片，保持串行）：{fullSplitKey, fullSplitCount, fullSplitMode}。
     *
     * @param sourceTable 源表元数据（含列与主键标记）
     * @param threadNum   任务表级并发数（分片数默认来源）
     */
    public static Map<String, String> planParams(Table sourceTable, int threadNum) {
        if (!enabled() || sourceTable == null || sourceTable.getColumn() == null) {
            return null;
        }
        Field pk = firstPrimaryKey(sourceTable);
        if (pk == null || pk.getName() == null || pk.getName().trim().isEmpty()) {
            return null;
        }
        String mode = isIntegerKey(pk) ? "value" : "sample";
        Map<String, String> params = new HashMap<String, String>();
        params.put(ConfigConstant.FULL_SPLIT_KEY, pk.getName());
        params.put(ConfigConstant.FULL_SPLIT_COUNT, String.valueOf(resolveSlices(threadNum)));
        params.put(ConfigConstant.FULL_SPLIT_MODE, mode);
        return params;
    }

    /**
     * 应用到映射（幂等：先移除旧分片参数再写入；决策为 null 时仅清理）。
     */
    public static void applyFullSplit(Mapping mapping, Table sourceTable, int threadNum) {
        if (mapping == null) {
            return;
        }
        Map<String, String> plan = planParams(sourceTable, threadNum);
        Map<String, String> params = mapping.getParams();
        if (params == null) {
            params = new HashMap<String, String>();
            mapping.setParams(params);
        }
        params.remove(ConfigConstant.FULL_SPLIT_KEY);
        params.remove(ConfigConstant.FULL_SPLIT_COUNT);
        params.remove(ConfigConstant.FULL_SPLIT_MODE);
        if (plan != null) {
            params.putAll(plan);
        }
    }

    private static boolean enabled() {
        return Boolean.parseBoolean(System.getProperty(SYSPROP_ENABLED, "true"));
    }

    private static Field firstPrimaryKey(Table table) {
        for (Field f : table.getColumn()) {
            if (f != null && f.isPk()) {
                return f;
            }
        }
        return null;
    }

    /** 整型主键判定：JDBC 类型编码优先，类型名兜底（各驱动编码不一致时仍能识别） */
    static boolean isIntegerKey(Field field) {
        for (int t : INTEGER_TYPES) {
            if (field.getType() == t) {
                return true;
            }
        }
        String name = field.getTypeName() == null ? "" : field.getTypeName().trim().toLowerCase(Locale.ROOT);
        for (String candidate : INTEGER_TYPE_NAMES) {
            if (candidate.equals(name)) {
                return true;
            }
        }
        return false;
    }

    /** 分片数：属性覆盖（2~64）优先；默认 clamp(threadNum, 2, 8) */
    static int resolveSlices(int threadNum) {
        String raw = System.getProperty(SYSPROP_SLICES);
        if (raw != null && raw.trim().matches("\\d+")) {
            try {
                long v = Long.parseLong(raw.trim());
                if (v >= MIN_SLICES) {
                    return (int) Math.min(v, MAX_OVERRIDE_SLICES);
                }
            } catch (NumberFormatException ignore) {
                // 回退默认
            }
        }
        int base = Math.max(1, threadNum);
        return Math.max(MIN_SLICES, Math.min(base, MAX_DEFAULT_SLICES));
    }
}
