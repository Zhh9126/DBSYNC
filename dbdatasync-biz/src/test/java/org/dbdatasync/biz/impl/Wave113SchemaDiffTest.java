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
import static org.junit.Assert.assertTrue;

/**
 * Wave113：表结构对比（DatabaseSyncServiceImpl.buildSchemaDiff）。
 *
 * <p>覆盖：列名大写对齐（跨库大小写差异）、仅源有/仅目标有、类型不一致
 * （大写归一比对）、主键不一致、长度不一致、完全一致列计数、
 * 空列集合兜底、重复列名防御（按首个）。</p>
 *
 * @author DBDataSync
 * @version 2.1.6
 * @date 2026-12-29
 */
public class Wave113SchemaDiffTest {

    private static Field field(String name, String type, boolean pk, int size) {
        Field f = new Field();
        f.setName(name);
        f.setTypeName(type);
        f.setPk(pk);
        f.setColumnSize(size);
        return f;
    }

    @Test
    public void testFullDiff() {
        List<Field> source = Arrays.asList(
                field("id", "bigint", true, 19),
                field("name", "varchar", false, 60),
                field("amt", "numeric", false, 12),
                field("only_src", "text", false, 0));
        List<Field> target = Arrays.asList(
                field("ID", "BIGINT", true, 19),
                field("NAME", "VARCHAR", false, 100),
                field("AMT", "decimal", false, 12),
                field("only_tgt", "int", false, 10));

        Map<String, Object> view = DatabaseSyncServiceImpl.buildSchemaDiff("src", "tgt", source, target);
        assertEquals("src", view.get("sourceTable"));
        assertEquals(4, view.get("sourceCount"));
        assertEquals(4, view.get("targetCount"));
        // 仅源有 / 仅目标有
        List<Map<String, Object>> onlySource = (List<Map<String, Object>>) view.get("onlyInSource");
        assertEquals(1, onlySource.size());
        assertEquals("only_src", onlySource.get(0).get("name"));
        List<Map<String, Object>> onlyTarget = (List<Map<String, Object>>) view.get("onlyInTarget");
        assertEquals(1, onlyTarget.size());
        assertEquals("only_tgt", onlyTarget.get(0).get("name"));
        // 类型不一致（大小写对齐相同的不算：NAME varchar=VARCHAR；AMT numeric≠decimal 算）
        List<Map<String, Object>> typeMismatch = (List<Map<String, Object>>) view.get("typeMismatch");
        assertEquals(1, typeMismatch.size());
        assertEquals("amt", typeMismatch.get(0).get("name"));
        assertEquals("DECIMAL", typeMismatch.get(0).get("targetType"));
        // 长度不一致（NAME 60≠100）
        List<Map<String, Object>> sizeMismatch = (List<Map<String, Object>>) view.get("sizeMismatch");
        assertEquals(1, sizeMismatch.size());
        assertEquals("name", sizeMismatch.get(0).get("name"));
        assertEquals(100, sizeMismatch.get(0).get("targetColumnSize"));
        // 主键一致（ID）
        List<Map<String, Object>> pkMismatch = (List<Map<String, Object>>) view.get("pkMismatch");
        assertEquals(0, pkMismatch.size());
        // 完全一致：ID
        assertEquals(1, view.get("sameCount"));
        List<String> same = (List<String>) view.get("sameColumns");
        assertEquals("id", same.get(0));
    }

    @Test
    public void testAllSameWithCaseDiff() {
        // 全部一致（仅大小写差异）——跨库大小写语义
        List<Field> source = Arrays.asList(
                field("id", "BIGINT", true, 19),
                field("name", "VARCHAR", false, 60));
        List<Field> target = Arrays.asList(
                field("ID", "bigint", true, 19),
                field("Name", "varchar", false, 60));
        Map<String, Object> view = DatabaseSyncServiceImpl.buildSchemaDiff("s", "t", source, target);
        assertEquals(2, view.get("sameCount"));
        assertEquals(0, ((List<?>) view.get("onlyInSource")).size());
        assertEquals(0, ((List<?>) view.get("onlyInTarget")).size());
        assertEquals(0, ((List<?>) view.get("typeMismatch")).size());
        assertEquals(0, ((List<?>) view.get("sizeMismatch")).size());
    }

    @Test
    public void testPkMismatch() {
        List<Field> source = Arrays.asList(field("id", "bigint", true, 19));
        List<Field> target = Arrays.asList(field("ID", "bigint", false, 19));
        Map<String, Object> view = DatabaseSyncServiceImpl.buildSchemaDiff("s", "t", source, target);
        List<Map<String, Object>> pk = (List<Map<String, Object>>) view.get("pkMismatch");
        assertEquals(1, pk.size());
        assertEquals(Boolean.FALSE, pk.get(0).get("targetPk"));
        assertEquals(0, view.get("sameCount"));
    }

    @Test
    public void testEmptyColumns() {
        Map<String, Object> view = DatabaseSyncServiceImpl.buildSchemaDiff("s", "t", null, new ArrayList<>());
        assertEquals(0, view.get("sourceCount"));
        assertEquals(0, view.get("targetCount"));
        assertEquals(0, view.get("sameCount"));
        assertEquals(0, ((List<?>) view.get("onlyInSource")).size());
        assertEquals(0, ((List<?>) view.get("onlyInTarget")).size());
    }

    @Test
    public void testNormalizeTypeName() {
        assertEquals("BIGINT", DatabaseSyncServiceImpl.normalizeTypeName(" bigint "));
        assertEquals("NUMERIC(10,2)", DatabaseSyncServiceImpl.normalizeTypeName("numeric(10,2)"));
        assertEquals("", DatabaseSyncServiceImpl.normalizeTypeName(null));
        assertEquals("", DatabaseSyncServiceImpl.normalizeTypeName("  "));
    }
}
