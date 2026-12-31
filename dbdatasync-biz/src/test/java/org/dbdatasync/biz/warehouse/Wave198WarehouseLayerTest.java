/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.biz.warehouse;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Wave198：数仓分层注册纯函数测试（LayerRegistry——层归一/前缀/表名校验/层推断/模型校验）。
 *
 * @author DBDataSync
 * @version 2.1.7
 * @date 2026-12-31
 */
public class Wave198WarehouseLayerTest {

    @Test
    public void testLayerRegistryFixed() {
        assertEquals(4, WarehouseLayerRegistry.LAYERS.size());
        assertEquals("ODS", WarehouseLayerRegistry.LAYERS.get(0).get("code"));
        assertEquals("贴源层", WarehouseLayerRegistry.LAYERS.get(0).get("name"));
        assertEquals("ods_", WarehouseLayerRegistry.LAYERS.get(0).get("tablePrefix"));
        assertEquals("DWD", WarehouseLayerRegistry.LAYERS.get(1).get("code"));
        assertEquals("dws_", WarehouseLayerRegistry.LAYERS.get(2).get("tablePrefix"));
        assertEquals("ADS", WarehouseLayerRegistry.LAYERS.get(3).get("code"));
    }

    @Test
    public void testNormalizeLayerCode() {
        assertEquals("ODS", WarehouseLayerRegistry.normalizeLayerCode("ods"));
        assertEquals("DWD", WarehouseLayerRegistry.normalizeLayerCode(" dwd "));
        assertNull(WarehouseLayerRegistry.normalizeLayerCode(null));
        assertNull(WarehouseLayerRegistry.normalizeLayerCode("DM"));
        assertNull(WarehouseLayerRegistry.normalizeLayerCode(""));
    }

    @Test
    public void testTablePrefixOf() {
        assertEquals("ads_", WarehouseLayerRegistry.tablePrefixOf("ADS"));
        assertEquals("", WarehouseLayerRegistry.tablePrefixOf("INVALID"));
        assertEquals("", WarehouseLayerRegistry.tablePrefixOf(null));
    }

    @Test
    public void testIsValidTableNameForLayer() {
        assertTrue(WarehouseLayerRegistry.isValidTableNameForLayer("DWD", "dwd_user_scd"));
        // 大小写容错
        assertTrue(WarehouseLayerRegistry.isValidTableNameForLayer("ods", "ODS_ORDER"));
        assertFalse(WarehouseLayerRegistry.isValidTableNameForLayer("DWD", "ods_user"));
        assertFalse(WarehouseLayerRegistry.isValidTableNameForLayer("DWD", null));
        assertFalse(WarehouseLayerRegistry.isValidTableNameForLayer("INVALID", "dwd_user"));
    }

    @Test
    public void testInferLayerByTableName() {
        assertEquals("ODS", WarehouseLayerRegistry.inferLayerByTableName("ods_order"));
        assertEquals("DWD", WarehouseLayerRegistry.inferLayerByTableName("DWD_USER_SCD"));
        assertEquals("DWS", WarehouseLayerRegistry.inferLayerByTableName("dws_user_wide"));
        assertEquals("ADS", WarehouseLayerRegistry.inferLayerByTableName("ads_user_kpi"));
        assertNull(WarehouseLayerRegistry.inferLayerByTableName("t_user"));
        assertNull(WarehouseLayerRegistry.inferLayerByTableName(null));
    }

    @Test
    public void testValidateModelEntryOk() {
        assertEquals("", WarehouseLayerRegistry.validateModelEntry("用户拉链", "DWD", "dwd_user_scd"));
        assertEquals("", WarehouseLayerRegistry.validateModelEntry("订单宽表", "dws", "dws_order_wide"));
    }

    @Test
    public void testValidateModelEntryErrors() {
        assertEquals("模型名不能为空", WarehouseLayerRegistry.validateModelEntry(null, "DWD", "dwd_user"));
        assertEquals("层码无效（合法值 ODS/DWD/DWS/ADS）", WarehouseLayerRegistry.validateModelEntry("m", "DM", "dm_user"));
        assertEquals("模型表名不能为空", WarehouseLayerRegistry.validateModelEntry("m", "DWD", " "));
        String prefixError = WarehouseLayerRegistry.validateModelEntry("m", "DWD", "ods_user");
        assertTrue(prefixError.contains("不符合") && prefixError.contains("dwd_"));
    }

    @Test
    public void testLayerCodes() {
        assertEquals(java.util.Arrays.asList("ODS", "DWD", "DWS", "ADS"), WarehouseLayerRegistry.layerCodes());
    }
}
