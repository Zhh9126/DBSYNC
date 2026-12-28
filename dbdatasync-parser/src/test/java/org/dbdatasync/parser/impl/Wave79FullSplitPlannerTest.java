package org.dbdatasync.parser.impl;

import org.dbdatasync.parser.model.Mapping;
import org.dbdatasync.sdk.constant.ConfigConstant;
import org.dbdatasync.sdk.model.Field;
import org.dbdatasync.sdk.model.Table;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.sql.Types;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Wave79：整库迁移大表自动分片决策（FullSplitPlanner）。
 * 数值主键 → value 值域均分；非数值主键 → sample 采样均分；无主键 / 开关关闭 → 不分片（串行）；
 * 分片数默认 clamp(threadNum, 2, 8)，系统属性可覆盖（2~64）；applyFullSplit 幂等清理旧参数。
 */
public class Wave79FullSplitPlannerTest {

    @Before
    public void setUp() {
        System.clearProperty(FullSplitPlanner.SYSPROP_ENABLED);
        System.clearProperty(FullSplitPlanner.SYSPROP_SLICES);
    }

    @After
    public void tearDown() {
        System.clearProperty(FullSplitPlanner.SYSPROP_ENABLED);
        System.clearProperty(FullSplitPlanner.SYSPROP_SLICES);
    }

    private static Table tableOf(Field... columns) {
        Table table = new Table();
        java.util.List<Field> list = new java.util.ArrayList<Field>();
        for (Field f : columns) {
            list.add(f);
        }
        table.setColumn(list);
        return table;
    }

    @Test
    public void integerPrimaryKeyPlansValueMode() {
        Table table = tableOf(
                new Field("id", "BIGINT", Types.BIGINT, true),
                new Field("name", "VARCHAR", Types.VARCHAR, false));
        Map<String, String> plan = FullSplitPlanner.planParams(table, 5);
        assertNotNull(plan);
        assertEquals("id", plan.get(ConfigConstant.FULL_SPLIT_KEY));
        assertEquals("value", plan.get(ConfigConstant.FULL_SPLIT_MODE));
        assertEquals("5", plan.get(ConfigConstant.FULL_SPLIT_COUNT));
    }

    @Test
    public void stringPrimaryKeyPlansSampleMode() {
        Table table = tableOf(
                new Field("uuid", "VARCHAR", Types.VARCHAR, true),
                new Field("payload", "TEXT", Types.VARCHAR, false));
        Map<String, String> plan = FullSplitPlanner.planParams(table, 4);
        assertNotNull(plan);
        assertEquals("uuid", plan.get(ConfigConstant.FULL_SPLIT_KEY));
        assertEquals("sample", plan.get(ConfigConstant.FULL_SPLIT_MODE));
    }

    @Test
    public void integerTypeNameFallbackAlsoValueMode() {
        // JDBC type 编码非整型但类型名是 serial（自增）——类型名兜底识别为数值键
        Table table = tableOf(new Field("sid", "serial", Types.OTHER, true));
        Map<String, String> plan = FullSplitPlanner.planParams(table, 3);
        assertNotNull(plan);
        assertEquals("value", plan.get(ConfigConstant.FULL_SPLIT_MODE));
    }

    @Test
    public void noPrimaryKeyKeepsSerialPath() {
        Table table = tableOf(
                new Field("a", "INT", Types.INTEGER, false),
                new Field("b", "VARCHAR", Types.VARCHAR, false));
        assertNull(FullSplitPlanner.planParams(table, 5));
        // 空列同样不分片
        assertNull(FullSplitPlanner.planParams(tableOf(), 5));
        // 表为 null 不分片
        assertNull(FullSplitPlanner.planParams(null, 5));
    }

    @Test
    public void disabledSwitchDisablesPlanning() {
        Table table = tableOf(new Field("id", "BIGINT", Types.BIGINT, true));
        System.setProperty(FullSplitPlanner.SYSPROP_ENABLED, "false");
        assertNull(FullSplitPlanner.planParams(table, 5));
    }

    @Test
    public void slicesClampAndOverride() {
        // threadNum=1 → 最小 2 片；threadNum=20 → 上限 8 片
        assertEquals(2, FullSplitPlanner.resolveSlices(1));
        assertEquals(8, FullSplitPlanner.resolveSlices(20));
        assertEquals(5, FullSplitPlanner.resolveSlices(5));
        // 属性覆盖：16 有效；1（低于下限）回退默认；100 夹到 64 上限
        System.setProperty(FullSplitPlanner.SYSPROP_SLICES, "16");
        assertEquals(16, FullSplitPlanner.resolveSlices(5));
        System.setProperty(FullSplitPlanner.SYSPROP_SLICES, "100");
        assertEquals(64, FullSplitPlanner.resolveSlices(5));
        System.setProperty(FullSplitPlanner.SYSPROP_SLICES, "1");
        assertEquals(5, FullSplitPlanner.resolveSlices(5));
        // 覆盖也体现在决策结果里
        Table table = tableOf(new Field("id", "BIGINT", Types.BIGINT, true));
        System.setProperty(FullSplitPlanner.SYSPROP_SLICES, "16");
        Map<String, String> plan = FullSplitPlanner.planParams(table, 2);
        assertEquals("16", plan.get(ConfigConstant.FULL_SPLIT_COUNT));
    }

    @Test
    public void applyFullSplitIsIdempotentOnMapping() {
        Table table = tableOf(new Field("id", "BIGINT", Types.BIGINT, true));
        Mapping mapping = new Mapping();
        assertTrue("初始 params 应为空（getParams 懒初始化可能返回空 Map）",
                mapping.getParams() == null || mapping.getParams().isEmpty());

        FullSplitPlanner.applyFullSplit(mapping, table, 4);
        assertNotNull(mapping.getParams());
        assertEquals("id", mapping.getParams().get(ConfigConstant.FULL_SPLIT_KEY));
        assertEquals("4", mapping.getParams().get(ConfigConstant.FULL_SPLIT_COUNT));
        assertEquals("value", mapping.getParams().get(ConfigConstant.FULL_SPLIT_MODE));

        // 换无主键表再应用：旧分片参数被清理（幂等），不残留
        Table noPk = tableOf(new Field("a", "INT", Types.INTEGER, false));
        FullSplitPlanner.applyFullSplit(mapping, noPk, 4);
        assertNull(mapping.getParams().get(ConfigConstant.FULL_SPLIT_KEY));
        assertNull(mapping.getParams().get(ConfigConstant.FULL_SPLIT_COUNT));
        assertNull(mapping.getParams().get(ConfigConstant.FULL_SPLIT_MODE));

        // 关闭开关后应用：同样清理干净
        FullSplitPlanner.applyFullSplit(mapping, table, 4);
        assertNotNull(mapping.getParams().get(ConfigConstant.FULL_SPLIT_KEY));
        System.setProperty(FullSplitPlanner.SYSPROP_ENABLED, "false");
        FullSplitPlanner.applyFullSplit(mapping, table, 4);
        assertNull(mapping.getParams().get(ConfigConstant.FULL_SPLIT_KEY));
    }

    @Test
    public void paramsDoNotBreakExistingRateLimitKeys() {
        // 限速参数（Wave11）与分片参数共存于同一 params map
        Table table = tableOf(new Field("id", "BIGINT", Types.BIGINT, true));
        Mapping mapping = new Mapping();
        Map<String, String> params = new java.util.HashMap<String, String>();
        params.put(ConfigConstant.RATE_RECORDS_PER_SECOND, "1000");
        mapping.setParams(params);
        FullSplitPlanner.applyFullSplit(mapping, table, 3);
        assertEquals("1000", mapping.getParams().get(ConfigConstant.RATE_RECORDS_PER_SECOND));
        assertTrue(mapping.getParams().containsKey(ConfigConstant.FULL_SPLIT_KEY));
    }
}
