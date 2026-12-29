/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.biz.impl;

import org.dbdatasync.sdk.model.Field;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Wave116：结构对比 0 列显式标记（buildSchemaDiff 的 sourceEmpty/targetEmpty）。
 *
 * <p>覆盖：两侧均有列（false/false）、仅源 0 列、仅目标 0 列、双侧 0 列
 * （表不存在或无列语义——避免 0/0 差异被误读为完全一致）。</p>
 *
 * @author DBDataSync
 * @version 2.1.6
 * @date 2026-12-29
 */
public class Wave116SchemaDiffEmptyTest {

    private static Field field(String name, String type) {
        Field f = new Field();
        f.setName(name);
        f.setTypeName(type);
        return f;
    }

    @Test
    public void testBothHaveColumns() {
        Map<String, Object> view = DatabaseSyncServiceImpl.buildSchemaDiff("s", "t",
                Arrays.asList(field("id", "BIGINT")), Arrays.asList(field("ID", "BIGINT")));
        assertEquals(Boolean.FALSE, view.get("sourceEmpty"));
        assertEquals(Boolean.FALSE, view.get("targetEmpty"));
    }

    @Test
    public void testSourceEmpty() {
        Map<String, Object> view = DatabaseSyncServiceImpl.buildSchemaDiff("s", "t",
                new ArrayList<Field>(), Arrays.asList(field("ID", "BIGINT")));
        assertEquals(Boolean.TRUE, view.get("sourceEmpty"));
        assertEquals(Boolean.FALSE, view.get("targetEmpty"));
    }

    @Test
    public void testTargetEmpty() {
        Map<String, Object> view = DatabaseSyncServiceImpl.buildSchemaDiff("s", "t",
                Arrays.asList(field("id", "BIGINT")), new ArrayList<Field>());
        assertEquals(Boolean.FALSE, view.get("sourceEmpty"));
        assertEquals(Boolean.TRUE, view.get("targetEmpty"));
    }

    @Test
    public void testBothEmpty() {
        Map<String, Object> view = DatabaseSyncServiceImpl.buildSchemaDiff("s", "t", null, null);
        assertEquals(Boolean.TRUE, view.get("sourceEmpty"));
        assertEquals(Boolean.TRUE, view.get("targetEmpty"));
        // 0 列语义下不应误报「完全一致 1 列」——sameCount 为 0
        assertEquals(0, view.get("sameCount"));
        List<String> same = (List<String>) view.get("sameColumns");
        assertTrue(same.isEmpty());
    }
}
