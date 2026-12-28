package org.dbdatasync.biz.tracking;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Wave63-A：数据追踪 CSV 导出（BOM/表头/中文来源标签/时间降序首行、筛选与 limit 继承、
 * 特殊字符转义、空数据仅表头、非法 source 拒绝）。
 */
public class Wave63TraceExportTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private File dir;

    private DataTraceService newService() throws Exception {
        dir = tmp.newFolder();
        writeData();
        return new DataTraceService(
                new File(dir, "sql-tickets.json").getAbsolutePath(),
                new File(dir, "etl-pipeline-runs.json").getAbsolutePath(),
                new File(dir, "operation-logs.json").getAbsolutePath());
    }

    private void writeData() throws Exception {
        String tickets = "["
                + "{\"id\":\"T1\",\"title\":\"更新用户状态\",\"sqlText\":\"UPDATE t_user SET status=1 WHERE id=101\","
                + "\"sqlType\":\"UPDATE\",\"status\":\"EXECUTED\",\"submitter\":\"alice\",\"executor\":\"bob\","
                + "\"createdAt\":\"2026-12-28 08:00:00\",\"executedAt\":\"2026-12-28 08:10:00\"},"
                + "{\"id\":\"T2\",\"title\":\"订单修复\",\"sqlText\":\"DELETE FROM t_order WHERE id=9\","
                + "\"sqlType\":\"DELETE\",\"status\":\"PENDING\",\"submitter\":\"carol\","
                + "\"createdAt\":\"2026-12-28 09:00:00\"}"
                + "]";
        Files.write(new File(dir, "sql-tickets.json").toPath(), tickets.getBytes(StandardCharsets.UTF_8));
        String runs = "["
                + "{\"runId\":\"RUN-AAA\",\"pipelineId\":\"P1\",\"pipelineName\":\"t_user_sync\",\"trigger\":\"MANUAL\","
                + "\"operator\":\"admin\",\"status\":\"SUCCESS\",\"startedAt\":\"2026-12-28 07:00:00\","
                + "\"message\":\"同步完成\"},"
                + "{\"runId\":\"RUN-BBB\",\"pipelineId\":\"P2\",\"pipelineName\":\"order_sync\",\"trigger\":\"CRON\","
                + "\"operator\":\"system\",\"status\":\"FAILED\",\"startedAt\":\"2026-12-28 06:00:00\","
                + "\"message\":\"连接失败\"}"
                + "]";
        Files.write(new File(dir, "etl-pipeline-runs.json").toPath(), runs.getBytes(StandardCharsets.UTF_8));
        String logs = "["
                + "{\"id\":\"OP-1\",\"source\":\"ROLLBACK\",\"operator\":\"bob\",\"action\":\"回滚执行\","
                + "\"targetName\":\"T1\",\"detail\":\"回滚 SQL 共 2 条：成功 2\",\"status\":\"SUCCESS\","
                + "\"time\":\"2026-12-28 08:30:00\"},"
                + "{\"id\":\"OP-2\",\"source\":\"ROLLBACK\",\"operator\":\"dave\",\"action\":\"回滚执行\","
                + "\"targetName\":\"T9\",\"detail\":\"回滚 SQL 共 1 条：成功 1\",\"status\":\"SUCCESS\","
                + "\"time\":\"2026-12-28 05:00:00\"},"
                + "{\"id\":\"OP-3\",\"source\":\"LOGIN\",\"operator\":\"admin\",\"action\":\"登录\","
                + "\"targetName\":\"控制台\",\"detail\":\"登录成功\",\"status\":\"SUCCESS\","
                + "\"time\":\"2026-12-28 08:40:00\"}"
                + "]";
        Files.write(new File(dir, "operation-logs.json").toPath(), logs.getBytes(StandardCharsets.UTF_8));
    }

    private static String[] lines(String csv) {
        String body = csv.startsWith("\uFEFF") ? csv.substring(1) : csv;
        String[] parts = body.split("\r\n", -1);
        int len = parts.length;
        while (len > 0 && parts[len - 1].isEmpty()) {
            len--;
        }
        return java.util.Arrays.copyOf(parts, len);
    }

    @Test
    public void exportCsvContainsBomHeaderChineseSourcesAndTimeDescRows() throws Exception {
        DataTraceService svc = newService();
        String csv = svc.exportCsv("", "", 100);

        assertTrue(csv.startsWith("\uFEFF"));
        String[] rows = lines(csv);
        assertEquals("时间,来源,操作者,对象,动作,状态,详情", rows[0]);
        assertEquals(7, rows.length); // 表头 + 6 条（2 工单 + 2 回滚 + 2 ETL）
        assertTrue(rows[1], rows[1].startsWith("2026-12-28 09:00:00,SQL 工单,"));
        assertTrue(csv, csv.contains(",回滚执行,"));
        assertTrue(csv, csv.contains(",ETL 运行,"));
        assertTrue(csv, csv.contains("t_user_sync"));
        assertTrue(csv, csv.contains("UPDATE t_user SET status=1"));
    }

    @Test
    public void exportCsvInheritsFiltersAndLimit() throws Exception {
        DataTraceService svc = newService();

        String byKeyword = svc.exportCsv("T_USER", "", 100);
        assertEquals(4, lines(byKeyword).length); // 表头 + 3（工单 + 关联回滚 + ETL）

        String rollbackOnly = svc.exportCsv("", "rollback", 100);
        assertEquals(3, lines(rollbackOnly).length); // 表头 + 2 条回滚
        String[] rbRows = lines(rollbackOnly);
        assertTrue(rbRows[1], rbRows[1].contains(",回滚执行,"));
        assertTrue(rbRows[2], rbRows[2].contains(",回滚执行,"));

        String limited = svc.exportCsv("", "", 2);
        assertEquals(3, lines(limited).length); // 表头 + 截断 2 条

        try {
            svc.exportCsv("", "BAD", 10);
            fail("bad source should throw");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("source"));
        }
    }

    @Test
    public void exportCsvEscapesSpecialCharsAndEmptyDataOnlyHeader() throws Exception {
        File d = tmp.newFolder();
        String tickets = "[{\"id\":\"T9\",\"title\":\"t\",\"sqlText\":\"SELECT \\\"a,b\\\" FROM t_x\","
                + "\"sqlType\":\"SELECT\",\"status\":\"PENDING\",\"submitter\":\"u\","
                + "\"createdAt\":\"2026-12-28 01:00:00\"}]";
        Files.write(new File(d, "sql-tickets.json").toPath(), tickets.getBytes(StandardCharsets.UTF_8));
        DataTraceService svc = new DataTraceService(
                new File(d, "sql-tickets.json").getAbsolutePath(),
                new File(d, "no-runs.json").getAbsolutePath(),
                new File(d, "no-logs.json").getAbsolutePath());
        String csv = svc.exportCsv("", "", 100);
        assertTrue(csv, csv.contains("\"SELECT \"\"a,b\"\" FROM t_x\""));

        File e = tmp.newFolder();
        DataTraceService empty = new DataTraceService(
                new File(e, "none-tickets.json").getAbsolutePath(),
                new File(e, "none-runs.json").getAbsolutePath(),
                new File(e, "none-logs.json").getAbsolutePath());
        String headerOnly = empty.exportCsv("", "", 100);
        assertEquals(1, lines(headerOnly).length);
        assertEquals("时间,来源,操作者,对象,动作,状态,详情", lines(headerOnly)[0]);
    }
}
