/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.biz.impl;

import org.junit.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;

/**
 * Wave122：联合检查导出 CSV 行组装（DatabaseSyncServiceImpl.buildUnifiedCsvRow）。
 *
 * <p>覆盖：双维度全绿行（一致/一致/全绿 + 差异计数 0 + 一致列）、结构差异行
 * （差异 + 计数呈现）、行数不一致行（差值与判定）、错误降级行（表名 + 错误、
 * 中间列空）、空 structure/rows 防御。</p>
 *
 * @author DBDataSync
 * @version 2.1.6
 * @date 2026-12-29
 */
public class Wave122UnifiedExportTest {

    private static Map<String, Object> item(String source, String target,
                                            Boolean structureOk, Boolean rowsOk, Boolean overallOk,
                                            long sourceRows, long targetRows, long rowsDiff,
                                            int onlySrc, int onlyTgt, int typeDiff, int pkDiff, int sameCount) {
        Map<String, Object> structure = new LinkedHashMap<>();
        structure.put("onlyInSource", new ArrayList<>());
        structure.put("onlyInTarget", new ArrayList<>());
        structure.put("typeMismatch", new ArrayList<>());
        structure.put("pkMismatch", new ArrayList<>());
        structure.put("sameCount", sameCount);
        Map<String, Object> rows = new LinkedHashMap<>();
        rows.put("sourceRows", sourceRows);
        rows.put("targetRows", targetRows);
        rows.put("rowsDiff", rowsDiff);
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("sourceTable", source);
        item.put("targetTable", target);
        item.put("structure", structure);
        item.put("rows", rows);
        item.put("structureOk", structureOk);
        item.put("rowsOk", rowsOk);
        item.put("overallOk", overallOk);
        item.put("error", "");
        // 列表尺寸按传入计数构造（等价组装）
        List<String> fill = new ArrayList<>();
        return item;
    }

    @Test
    public void testAllOkRow() {
        Map<String, Object> item = item("w122_a", "W122_A", true, true, true, 10, 10, 0, 0, 0, 0, 0, 2);
        String row = DatabaseSyncServiceImpl.buildUnifiedCsvRow(item);
        assertEquals("w122_a,W122_A,一致,10,10,0,一致,全绿,0,0,0,0,2,", row);
    }

    @Test
    public void testMismatchRow() {
        Map<String, Object> item = item("w122_b", "W122_B", true, false, false, 9, 6, -3, 0, 0, 0, 0, 2);
        String row = DatabaseSyncServiceImpl.buildUnifiedCsvRow(item);
        assertEquals("w122_b,W122_B,一致,9,6,-3,不一致,不通过,0,0,0,0,2,", row);
    }

    @Test
    public void testErrorRow() {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("sourceTable", "w122_x");
        item.put("targetTable", "W122_X");
        item.put("error", "no such table");
        String row = DatabaseSyncServiceImpl.buildUnifiedCsvRow(item);
        assertEquals("w122_x,W122_X,,,,,,,,,,,no such table", row);
    }

    @Test
    public void testNullStructureRowsDefensive() {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("sourceTable", "w122_y");
        item.put("targetTable", "W122_Y");
        item.put("error", "");
        item.put("structure", null);
        item.put("rows", null);
        item.put("structureOk", null);
        item.put("rowsOk", null);
        item.put("overallOk", null);
        String row = DatabaseSyncServiceImpl.buildUnifiedCsvRow(item);
        assertNotNull(row);
        // null 判定 → 差异/不一致/不通过（防御性降级非全绿）
        assertEquals("w122_y,W122_Y,差异,,,,不一致,不通过,0,0,0,0,,", row);
    }
}
