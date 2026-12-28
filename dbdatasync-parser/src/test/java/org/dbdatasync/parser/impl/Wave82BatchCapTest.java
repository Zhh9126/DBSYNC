package org.dbdatasync.parser.impl;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

/**
 * Wave82：写端批大小按目标类型自适应上限。
 * SQL Server 每语句最多 2100 参数（batch 行数 × 列数），按 2000 预留余量自动下调批行数；
 * 非 SqlServer 或列数未知不限制；下调不改任务配置值（只影响本批切分粒度）。
 */
public class Wave82BatchCapTest {

    @Test
    public void sqlServerCapByColumnCount() {
        // 2 列（如 id+name）：2000/2 = 1000
        assertEquals(1000, ParserComponentImpl.capFor("SqlServer", 2));
        // 大小写不敏感
        assertEquals(1000, ParserComponentImpl.capFor("sqlserver", 2));
        assertEquals(1000, ParserComponentImpl.capFor("SQLSERVER", 2));
        // 宽表 100 列：20
        assertEquals(20, ParserComponentImpl.capFor("SqlServer", 100));
        // 2000 列以上向下取整为 0 → 兜底最小 1
        assertEquals(1, ParserComponentImpl.capFor("SqlServer", 2001));
        assertEquals(1, ParserComponentImpl.capFor("SqlServer", 5000));
    }

    @Test
    public void nonSqlServerTypesHaveNoCap() {
        assertEquals(0, ParserComponentImpl.capFor("MySQL", 2));
        assertEquals(0, ParserComponentImpl.capFor("PostgreSQL", 100));
        assertEquals(0, ParserComponentImpl.capFor("Oracle", 2));
        assertEquals(0, ParserComponentImpl.capFor(null, 2));
        assertEquals(0, ParserComponentImpl.capFor("", 2));
        // 列数未知 / 非法同样不限制（返回 0）
        assertEquals(0, ParserComponentImpl.capFor("SqlServer", 0));
        assertEquals(0, ParserComponentImpl.capFor("SqlServer", -1));
    }

    @Test
    public void effectiveBatchSizeDowngradesOnlyWhenOverCap() {
        // 超限自动下调
        assertEquals(1000, ParserComponentImpl.effectiveBatchSize(10000, "SqlServer", 2));
        assertEquals(20, ParserComponentImpl.effectiveBatchSize(1000, "SqlServer", 100));
        // 未超限保持配置值
        assertEquals(500, ParserComponentImpl.effectiveBatchSize(500, "SqlServer", 2));
        assertEquals(1, ParserComponentImpl.effectiveBatchSize(1, "SqlServer", 100));
        // 无上限类型原样返回
        assertEquals(10000, ParserComponentImpl.effectiveBatchSize(10000, "MySQL", 2));
        assertEquals(10000, ParserComponentImpl.effectiveBatchSize(10000, null, 0));
        // cap=1 极端宽表也至少 1（不产生 0 批）
        assertEquals(1, ParserComponentImpl.effectiveBatchSize(9999, "SqlServer", 2001));
    }
}
