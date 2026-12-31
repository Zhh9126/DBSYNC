/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.biz.impl;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

/**
 * Wave192：SCD2 血缘稳定 ID 纯函数测试（scd2LineageId——幂等键派生）。
 *
 * @author DBDataSync
 * @version 2.1.7
 * @date 2026-12-31
 */
public class Wave192Scd2LineageTest {

    @Test
    public void testScd2LineageIdStable() {
        assertEquals("scd2:dim_user_scd", LineageServiceImpl.scd2LineageId("dim_user_scd"));
        // trim 容错
        assertEquals("scd2:t", LineageServiceImpl.scd2LineageId(" t "));
    }

    @Test
    public void testScd2LineageIdCaseNormalized() {
        // 大小写归一（幂等键——同名不同写法共享边）
        assertEquals(LineageServiceImpl.scd2LineageId("T_SCD"), LineageServiceImpl.scd2LineageId("t_scd"));
    }

    @Test
    public void testScd2LineageIdNullSafe() {
        assertEquals("scd2:", LineageServiceImpl.scd2LineageId(null));
        assertEquals("scd2:", LineageServiceImpl.scd2LineageId("  "));
    }
}
