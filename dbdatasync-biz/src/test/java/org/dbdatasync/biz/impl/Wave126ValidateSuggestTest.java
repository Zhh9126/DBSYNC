/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.biz.impl;

import org.junit.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * Wave126：校验模式建议规则（DatabaseSyncServiceImpl.buildValidateSuggestion）。
 *
 * <p>覆盖五态：单表错误 → none、结构 0 列 → none、行数不一致 → full、
 * 行数一致但结构差异 → sample、双维度全绿 → health。</p>
 *
 * @author DBDataSync
 * @version 2.1.6
 * @date 2026-12-30
 */
public class Wave126ValidateSuggestTest {

    private static Map<String, Object> item(String error, Boolean structureOk, Boolean rowsOk,
                                            Boolean sourceEmpty, Boolean targetEmpty) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("error", error == null ? "" : error);
        item.put("structureOk", structureOk);
        item.put("rowsOk", rowsOk);
        Map<String, Object> structure = new LinkedHashMap<>();
        structure.put("sourceEmpty", sourceEmpty);
        structure.put("targetEmpty", targetEmpty);
        item.put("structure", structure);
        return item;
    }

    @Test
    public void testErrorNone() {
        Map<String, Object> advice = DatabaseSyncServiceImpl.buildValidateSuggestion(
                item("no such table", null, null, null, null));
        assertEquals("none", advice.get("mode"));
        assertTrue(String.valueOf(advice.get("reason")).contains("先修复"));
    }

    @Test
    public void testEmptyStructureNone() {
        // 双侧 0 列（表不存在语义）——校验无意义
        Map<String, Object> advice = DatabaseSyncServiceImpl.buildValidateSuggestion(
                item("", true, true, true, true));
        assertEquals("none", advice.get("mode"));
        assertTrue(String.valueOf(advice.get("reason")).contains("结构未就绪"));
        // 仅源 0 列同样 none
        advice = DatabaseSyncServiceImpl.buildValidateSuggestion(
                item("", null, null, true, false));
        assertEquals("none", advice.get("mode"));
    }

    @Test
    public void testRowsMismatchFull() {
        Map<String, Object> advice = DatabaseSyncServiceImpl.buildValidateSuggestion(
                item("", true, false, false, false));
        assertEquals("full", advice.get("mode"));
        assertTrue(String.valueOf(advice.get("reason")).contains("全量逐行"));
    }

    @Test
    public void testStructureDiffSample() {
        // 行数一致 + 结构差异 → 抽样
        Map<String, Object> advice = DatabaseSyncServiceImpl.buildValidateSuggestion(
                item("", false, true, false, false));
        assertEquals("sample", advice.get("mode"));
        assertTrue(String.valueOf(advice.get("reason")).contains("抽样"));
    }

    @Test
    public void testAllOkHealth() {
        Map<String, Object> advice = DatabaseSyncServiceImpl.buildValidateSuggestion(
                item("", true, true, false, false));
        assertEquals("health", advice.get("mode"));
        assertTrue(String.valueOf(advice.get("reason")).contains("健康抽查"));
    }
}
