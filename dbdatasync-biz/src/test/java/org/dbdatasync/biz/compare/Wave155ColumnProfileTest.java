/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.biz.compare;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Wave155：特征列对比纯函数测试（buildProfileSql / buildProfileRow / featureEquals /
 * buildProfileCsv / parseTablePairs / parseColumns / joinFeatureNames）。
 *
 * <p>覆盖：MySQL 与非 MySQL 标识符包装、数值语义判等（9 与 9.0）、null 安全、
 * 不一致特征检出与中文名映射、CSV 表头与降级行、表对/列清单解析。</p>
 *
 * @author DBDataSync
 * @version 2.1.7
 * @date 2026-12-30
 */
public class Wave155ColumnProfileTest {

    @Test
    public void testBuildProfileSqlMysql() {
        String sql = ColumnProfileService.buildProfileSql("MySQL", "user_t", "balance");
        assertTrue(sql.contains("COUNT(`balance`) AS nn"));
        assertTrue(sql.contains("COUNT(DISTINCT `balance`) AS dis"));
        assertTrue(sql.contains("MIN(`balance`) AS mn"));
        assertTrue(sql.contains("MAX(`balance`) AS mx"));
        assertTrue(sql.contains("FROM `user_t`"));
    }

    @Test
    public void testBuildProfileSqlQuoted() {
        String sql = ColumnProfileService.buildProfileSql("GaussDB", "w151_t", "name");
        assertTrue(sql.contains("COUNT(\"name\") AS nn"));
        assertTrue(sql.contains("COUNT(DISTINCT \"name\") AS dis"));
        assertTrue(sql.contains("FROM \"w151_t\""));
    }

    @Test
    public void testFeatureEqualsNumericSemantics() {
        assertTrue(ColumnProfileService.featureEquals("9", "9.0"));
        assertTrue(ColumnProfileService.featureEquals(" 10 ", "10.00"));
        assertTrue(ColumnProfileService.featureEquals("0.1", "0.10"));
        assertFalse(ColumnProfileService.featureEquals("9", "10"));
    }

    @Test
    public void testFeatureEqualsNullSafety() {
        assertTrue(ColumnProfileService.featureEquals(null, null));
        assertFalse(ColumnProfileService.featureEquals(null, "1"));
        assertFalse(ColumnProfileService.featureEquals("1", null));
        assertTrue(ColumnProfileService.featureEquals("", ""));
        assertTrue(ColumnProfileService.featureEquals("abc", "abc"));
        assertFalse(ColumnProfileService.featureEquals("abc", "abd"));
    }

    @Test
    public void testBuildProfileRowEqual() {
        // 五特征全等（含数值格式差异 9 与 9.0）
        String[] src = {"2000", "1998", "150", "9", "2000"};
        String[] tgt = {"2000", "1998", "150", "9.0", "2000"};
        Map<String, Object> row = ColumnProfileService.buildProfileRow("s_t", "t_t", "id", src, tgt);
        assertEquals(Boolean.TRUE, row.get("equal"));
        assertEquals(Collections.emptyList(), row.get("mismatchFields"));
        assertEquals("", row.get("mismatchText"));
        Map<String, Object> source = (Map<String, Object>) row.get("source");
        assertEquals("2000", source.get("cnt"));
        assertEquals("1998", source.get("nn"));
        assertEquals("150", source.get("dis"));
        assertEquals("9", source.get("mn"));
        assertEquals("2000", source.get("mx"));
    }

    @Test
    public void testBuildProfileRowMismatch() {
        // 去重数与最小值差异——mismatchFields 按特征键检出
        String[] src = {"2000", "2000", "1500", "1", "2000"};
        String[] tgt = {"2000", "2000", "1480", "1", "1999"};
        Map<String, Object> row = ColumnProfileService.buildProfileRow("s_t", "t_t", "code", src, tgt);
        assertEquals(Boolean.FALSE, row.get("equal"));
        List<String> fields = (List<String>) row.get("mismatchFields");
        assertEquals(Arrays.asList("dis", "mx"), fields);
        assertEquals("去重/最大", row.get("mismatchText"));
    }

    @Test
    public void testBuildProfileRowNullMin() {
        // 两侧 MIN 均为 null（全空列）判等
        String[] src = {"5", "0", "0", null, null};
        String[] tgt = {"5", "0", "0", null, null};
        Map<String, Object> row = ColumnProfileService.buildProfileRow("s_t", "t_t", "opt", src, tgt);
        assertEquals(Boolean.TRUE, row.get("equal"));
        Map<String, Object> source = (Map<String, Object>) row.get("source");
        assertNull(source.get("mn"));
    }

    @Test
    public void testJoinFeatureNames() {
        assertEquals("", ColumnProfileService.joinFeatureNames(new ArrayList<String>()));
        assertEquals("行数", ColumnProfileService.joinFeatureNames(Collections.singletonList("cnt")));
        assertEquals("非空/去重/最小/最大",
                ColumnProfileService.joinFeatureNames(Arrays.asList("nn", "dis", "mn", "mx")));
    }

    @Test
    public void testParseTablePairs() {
        List<String[]> pairs = ColumnProfileService.parseTablePairs("src_a|tgt_a\nsrc_b|tgt_b, src_c:tgt_c");
        assertEquals(3, pairs.size());
        assertEquals("src_a", pairs.get(0)[0]);
        assertEquals("tgt_a", pairs.get(0)[1]);
        assertEquals("src_c", pairs.get(2)[0]);
        assertEquals("tgt_c", pairs.get(2)[1]);
        assertTrue(ColumnProfileService.parseTablePairs(null).isEmpty());
        assertTrue(ColumnProfileService.parseTablePairs("  , \n ").isEmpty());
    }

    @Test
    public void testParseColumns() {
        List<String> columns = ColumnProfileService.parseColumns("id, name\n balance ,");
        assertEquals(Arrays.asList("id", "name", "balance"), columns);
        assertTrue(ColumnProfileService.parseColumns(null).isEmpty());
    }

    @Test
    public void testBuildProfileCsv() {
        String[] src = {"10", "9", "5", "1", "9"};
        String[] tgt = {"10", "9", "4", "1", "9"};
        Map<String, Object> row = ColumnProfileService.buildProfileRow("s_t", "t_t", "v", src, tgt);
        String csv = ColumnProfileService.buildProfileCsv(Collections.singletonList(row));
        assertTrue(csv.startsWith("\ufeff"));
        assertTrue(csv.contains("源表,目标表,列,源行数,目标行数,源非空,目标非空,源去重,目标去重,源最小,目标最小,源最大,目标最大,一致,不一致项,错误"));
        assertTrue(csv.contains("s_t,t_t,v,10,10,9,9,5,4,1,1,9,9,否,去重,"));
        // 一致行输出「是」
        Map<String, Object> okRow = ColumnProfileService.buildProfileRow("s2", "t2", "v", src, src);
        String csv2 = ColumnProfileService.buildProfileCsv(Collections.singletonList(okRow));
        assertTrue(csv2.contains("s2,t2,v,10,10,9,9,5,5,1,1,9,9,是,"));
    }

    @Test
    public void testBuildProfileCsvDegradedRow() {
        // 降级行（无 source/target 子 Map，error 有值）——CSV 各特征列输出空
        Map<String, Object> degraded = new java.util.LinkedHashMap<>();
        degraded.put("sourceTable", "s_t");
        degraded.put("targetTable", "t_t");
        degraded.put("column", "x");
        degraded.put("error", "连接失败");
        String csv = ColumnProfileService.buildProfileCsv(Collections.singletonList(degraded));
        assertTrue(csv.contains("s_t,t_t,x,,,,,,,,,,,否,,连接失败"));
    }

    @Test
    public void testCsvCellOf() {
        assertEquals("abc", ColumnProfileService.csvCellOf("abc"));
        assertEquals("\"a,b\"", ColumnProfileService.csvCellOf("a,b"));
        assertEquals("\"a\"\"b\"", ColumnProfileService.csvCellOf("a\"b"));
        assertEquals("", ColumnProfileService.csvCellOf(null));
        assertEquals("a  b", ColumnProfileService.csvCellOf("a\r\nb"));
    }
}
