/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.biz.scd;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * Wave205：SCD2 Oracle 真机兼容修复测试（VARCHAR2 映射 + 拉链三列类型分派）。
 *
 * @author DBDataSync
 * @version 2.1.7
 * @date 2027-01-01
 */
public class Wave205Scd2OracleFixTest {

    @Test
    public void testOracleDdlUsesVarchar2() {
        // Oracle 无 VARCHAR（ORA-00902）——拉链三列必须 VARCHAR2
        String ddl = Scd2Support.buildScd2Ddl("Oracle", "ODS_USER_SCD",
                Arrays.asList("ID NUMBER", "NAME VARCHAR2"));
        assertTrue(ddl.contains("\"valid_from\" VARCHAR2(32)"));
        assertTrue(ddl.contains("\"valid_to\" VARCHAR2(32)"));
        assertTrue(ddl.contains("\"is_current\" INT"));
        assertTrue(!ddl.contains("VARCHAR(32)"));
    }

    @Test
    public void testNonOracleDdlKeepsVarchar() {
        String ddl = Scd2Support.buildScd2Ddl("GaussDB", "t",
                Arrays.asList("id INT"));
        assertTrue(ddl.contains("\"valid_from\" VARCHAR(32)"));
        String mysql = Scd2Support.buildScd2Ddl("MySQL", "t",
                Arrays.asList("id INT"));
        assertTrue(mysql.contains("`valid_from` VARCHAR(32)"));
    }

    @Test
    public void testBuildColumnDefsVarcharMapped() {
        // 源列 JDBC 类型 VARCHAR 映射 VARCHAR2（Oracle 元数据兼容）
        List<String> defs = Scd2BuildService.buildColumnDefs(
                Arrays.asList("ID", "NAME", "BAL"),
                Arrays.asList("NUMBER", "VARCHAR", "NUMBER"));
        assertEquals("NAME VARCHAR2(255)", defs.get(1));
        assertEquals("ID NUMBER", defs.get(0));
    }

    @Test
    public void testBuildColumnDefsVarchar2Unchanged() {
        List<String> defs = Scd2BuildService.buildColumnDefs(
                Arrays.asList("NAME"), Arrays.asList("VARCHAR2(20)"));
        assertEquals("NAME VARCHAR2(20)", defs.get(0));
    }

    @Test
    public void testBareVarchar2GetsLength() {
        // Oracle 元数据返回裸 VARCHAR2（无精度）——补 (255) 防 ORA-00906
        List<String> defs = Scd2BuildService.buildColumnDefs(
                Arrays.asList("NAME", "BAL"), Arrays.asList("VARCHAR2", "NUMBER"));
        assertEquals("NAME VARCHAR2(255)", defs.get(0));
        assertEquals("BAL NUMBER", defs.get(1));
    }

    @Test
    public void testDorisDdlUnaffected() {
        // 分析端分支不受影响（Duplicate/Unique 模型）
        String ddl = Scd2Support.buildScd2Ddl("Doris", "t",
                Arrays.asList("id INT"), Arrays.asList("id"));
        assertTrue(ddl.contains("valid_from VARCHAR(32)"));
        assertTrue(ddl.contains("UNIQUE KEY(id)"));
    }
}
