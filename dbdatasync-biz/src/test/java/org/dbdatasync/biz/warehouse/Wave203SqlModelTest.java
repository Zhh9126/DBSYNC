/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.biz.warehouse;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * Wave203：dbt 风格 SQL 建模编译器纯函数测试（compile/extractRefs/detectCycle/materializationOf）。
 *
 * @author DBDataSync
 * @version 2.1.7
 * @date 2026-12-31
 */
public class Wave203SqlModelTest {

    private static Map<String, String> registry(String... pairs) {
        Map<String, String> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            m.put(pairs[i], pairs[i + 1]);
        }
        return m;
    }

    @Test
    public void testCompileSingleRef() {
        String sql = SqlModelCompiler.compile(
                "SELECT * FROM {{ ref('dwd_order') }}",
                registry("dwd_order", "dwd_order"),
                null);
        assertEquals("SELECT * FROM dwd_order", sql);
    }

    @Test
    public void testCompileQuotedAndSpaces() {
        String sql = SqlModelCompiler.compile(
                "SELECT o.id FROM {{  ref( \"dwd_user\" ) }} o",
                registry("dwd_user", "dwd_user_scd"),
                null);
        assertEquals("SELECT o.id FROM dwd_user_scd o", sql);
    }

    @Test
    public void testCompileCaseInsensitiveRegistry() {
        // 注册名大写/SQL 引用小写——大小写归一匹配
        String sql = SqlModelCompiler.compile(
                "SELECT * FROM {{ ref('DWD_ORDER') }}",
                registry("dwd_order", "dwd_order"),
                null);
        assertEquals("SELECT * FROM dwd_order", sql);
    }

    @Test
    public void testCompileIncrementalWhere() {
        String sql = SqlModelCompiler.compile(
                "SELECT * FROM {{ ref('dwd_order') }} WHERE {{ incremental_where() }}",
                registry("dwd_order", "dwd_order"),
                "o.dt > '2026-12-01'");
        assertEquals("SELECT * FROM dwd_order WHERE o.dt > '2026-12-01'", sql);
    }

    @Test
    public void testCompileIncrementalEmptyFallsBackFull() {
        // 增量条件空 = 全量重建（恒真替换——SQL 语法合法）
        String sql = SqlModelCompiler.compile(
                "SELECT * FROM {{ ref('dwd_order') }} WHERE {{ incremental_where() }}",
                registry("dwd_order", "dwd_order"),
                null);
        assertEquals("SELECT * FROM dwd_order WHERE 1 = 1", sql);
    }

    @Test(expected = IllegalArgumentException.class)
    public void testCompileUnregisteredRefRejected() {
        SqlModelCompiler.compile(
                "SELECT * FROM {{ ref('ghost_model') }}",
                registry("dwd_order", "dwd_order"),
                null);
    }

    @Test
    public void testCompileNullSql() {
        assertEquals("", SqlModelCompiler.compile(null, null, null));
    }

    @Test
    public void testExtractRefs() {
        List<String> refs = SqlModelCompiler.extractRefs(
                "SELECT * FROM {{ ref('a') }} x JOIN {{ ref('b') }} y ON x.id=y.id JOIN {{ ref('a') }} z");
        assertEquals(Arrays.asList("a", "b"), refs);
        assertTrue(SqlModelCompiler.extractRefs(null).isEmpty());
        assertTrue(SqlModelCompiler.extractRefs("SELECT 1").isEmpty());
    }

    @Test
    public void testDetectCycleLegal() {
        Map<String, List<String>> deps = new LinkedHashMap<>();
        deps.put("dwd_order", Arrays.asList("ods_order"));
        deps.put("dws_sum", Arrays.asList("dwd_order", "dwd_user"));
        deps.put("ods_order", new ArrayList<String>());
        assertTrue(SqlModelCompiler.detectCycle(deps).isEmpty());
        assertTrue(SqlModelCompiler.detectCycle(null).isEmpty());
    }

    @Test
    public void testDetectCycleFound() {
        // a -> b -> c -> a 环
        Map<String, List<String>> deps = new LinkedHashMap<>();
        deps.put("a", Arrays.asList("b"));
        deps.put("b", Arrays.asList("c"));
        deps.put("c", Arrays.asList("a"));
        List<String> cycle = SqlModelCompiler.detectCycle(deps);
        assertTrue(!cycle.isEmpty());
        assertTrue(cycle.contains("a"));
    }

    @Test
    public void testMaterialization() {
        assertEquals("INCREMENTAL", SqlModelCompiler.materializationOf(
                "SELECT * FROM t WHERE {{ incremental_where() }}"));
        assertEquals("FULL", SqlModelCompiler.materializationOf("SELECT * FROM t"));
        assertEquals("FULL", SqlModelCompiler.materializationOf(null));
    }
}
