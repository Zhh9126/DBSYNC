/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.biz.scd;

import java.util.ArrayList;
import java.util.List;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Wave195：SCD2 拉链 DDL 的 Doris/StarRocks 建表模型适配测试（数仓方向 A——分析型目标端）。
 *
 * <p>Doris/StarRocks Unique 模型：主键列前置 + UNIQUE KEY 子句 + DISTRIBUTED BY HASH——
 * upsert 语义天然适配拉链 is_current 维护。</p>
 *
 * @author DBDataSync
 * @version 2.1.7
 * @date 2026-12-31
 */
public class Wave195Scd2DorisTest {

    @Test
    public void testDorisUniqueKeyDdl() {
        String ddl = Scd2Support.buildScd2Ddl("Doris", "dwd_user_scd",
                new ArrayList<>(java.util.Arrays.asList("id INT", "name VARCHAR(20)", "val INT")),
                java.util.Collections.singletonList("id"));
        // Unique 模型：主键列前置 + UNIQUE KEY + DISTRIBUTED
        assertTrue(ddl.startsWith("CREATE TABLE dwd_user_scd (id INT,"));
        assertTrue(ddl.contains("UNIQUE KEY(id)"));
        assertTrue(ddl.contains("DISTRIBUTED BY HASH(id) BUCKETS 10"));
        // 拉链三列仍追加
        assertTrue(ddl.contains("valid_from VARCHAR(32)"));
        assertTrue(ddl.contains("valid_to VARCHAR(32)"));
        assertTrue(ddl.contains("is_current INT"));
        // Doris 标识符不使用引号（大小写不敏感协议层）
        assertFalse(ddl.contains("\""));
    }

    @Test
    public void testDorisCompositeKeyOrder() {
        // 复合主键：主键列按序前置（非主键列在后）
        String ddl = Scd2Support.buildScd2Ddl("Doris", "t",
                new ArrayList<>(java.util.Arrays.asList("name VARCHAR(20)", "id INT", "code INT", "val INT")),
                java.util.Arrays.asList("id", "code"));
        assertTrue(ddl.contains("id INT, code INT, name VARCHAR(20), val INT"));
        assertTrue(ddl.contains("UNIQUE KEY(id, code)"));
        assertTrue(ddl.contains("DISTRIBUTED BY HASH(id)"));
    }

    @Test
    public void testDorisNoKeyFallbackDuplicate() {
        // 无主键：回退 Duplicate 明细模型（明细拉链——开链只追加语义成立）
        String ddl = Scd2Support.buildScd2Ddl("Doris", "t",
                new ArrayList<>(java.util.Collections.singletonList("id INT")), null);
        assertTrue(ddl.contains("DUPLICATE KEY(id)"));
        assertFalse(ddl.contains("UNIQUE KEY"));
    }

    @Test
    public void testDorisKeyColumnMissingFromDefs() {
        // 主键列不在列定义中：忽略缺失键（有效键仍参与 Unique）
        String ddl = Scd2Support.buildScd2Ddl("Doris", "t",
                new ArrayList<>(java.util.Collections.singletonList("id INT")),
                java.util.Arrays.asList("id", "ghost"));
        assertTrue(ddl.contains("UNIQUE KEY(id)"));
        assertFalse(ddl.contains("ghost"));
    }

    @Test
    public void testStarRocksSameModel() {
        // StarRocks 与 Doris 同语法（MySQL 协议 9030——同一建表模型分支）
        String sr = Scd2Support.buildScd2Ddl("StarRocks", "t",
                new ArrayList<>(java.util.Collections.singletonList("id INT")),
                java.util.Collections.singletonList("id"));
        String doris = Scd2Support.buildScd2Ddl("Doris", "t",
                new ArrayList<>(java.util.Collections.singletonList("id INT")),
                java.util.Collections.singletonList("id"));
        assertEquals(doris, sr);
        assertTrue(sr.contains("UNIQUE KEY(id)"));
    }

    @Test
    public void testBackwardCompatibleThreeArgs() {
        // 三参签名向后兼容（无 keyColumns——非 Doris 逻辑不受影响）
        String ddl = Scd2Support.buildScd2Ddl("MySQL", "t",
                java.util.Collections.singletonList("id INT"));
        assertTrue(ddl.contains("CREATE TABLE `t` (id INT, `valid_from`"));
        // Doris 三参（无键）走 Duplicate 回退
        String doris3 = Scd2Support.buildScd2Ddl("Doris", "t",
                java.util.Collections.singletonList("id INT"));
        assertTrue(doris3.contains("DUPLICATE KEY(id)"));
    }
}
