package org.dbdatasync.biz.auditlog;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Wave50-A：审计记录 CSV 导出（BOM 头、中文来源/状态标签、字段转义、筛选透传、时间降序、空结果仅表头）。
 */
public class Wave50AuditExportTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private Path opLog;

    private AuditQueryService newService() throws Exception {
        File dir = tmp.newFolder();
        opLog = new File(dir, "operation-logs.json").toPath();
        return new AuditQueryService(
                new File(dir, "no-runs.json").getPath(),
                new File(dir, "no-tickets.json").getPath(),
                opLog.toString());
    }

    private static Map<String, String> params(String... kv) {
        Map<String, String> m = new HashMap<String, String>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            m.put(kv[i], kv[i + 1]);
        }
        return m;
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
    public void exportCsvHasBomHeaderAndChineseLabels() throws Exception {
        AuditQueryService svc = newService();
        OperationRecorder recorder = new OperationRecorder(opLog.toString());
        recorder.record("ROLLBACK", "bob", "回滚执行", "SQL-1", "回滚 SQL 共 2 条：成功 2，失败 0，跳过语句 0", "SUCCESS");
        recorder.record("LOGIN", "admin", "登录", "admin", "登录成功", "SUCCESS");

        String csv = svc.exportCsv(new HashMap<String, String>());

        assertTrue(csv.startsWith("\uFEFF"));
        String[] rows = lines(csv);
        assertEquals(3, rows.length);
        assertEquals("时间,来源,操作者,动作,对象,状态,详情", rows[0]);
        // 两条记录可能同秒，不假设先后顺序，按集合断言
        String all = rows[1] + "\n" + rows[2];
        assertTrue(all, all.contains(",登录,"));
        assertTrue(all, all.contains(",admin,"));
        assertTrue(all, all.contains(",成功,"));
        assertTrue(all, all.contains(",回滚执行,"));
        assertTrue(all, all.contains(",bob,"));
        assertTrue(all, all.contains("SQL-1"));
    }

    @Test
    public void sourceAndStatusLabelsCoverAllKnownValues() throws Exception {
        AuditQueryService svc = newService();
        String content = "[\n"
                + "{\"id\":\"OP-1\",\"source\":\"CONFIG\",\"operator\":\"a\",\"action\":\"配置\",\"targetName\":\"cfg\",\"detail\":\"d\",\"status\":\"SUCCESS\",\"time\":\"2026-12-28 01:00:00\"},\n"
                + "{\"id\":\"OP-2\",\"source\":\"CONNECTOR\",\"operator\":\"b\",\"action\":\"连接器\",\"targetName\":\"c1\",\"detail\":\"d\",\"status\":\"FAILED\",\"time\":\"2026-12-28 01:01:00\"},\n"
                + "{\"id\":\"OP-3\",\"source\":\"ROLLBACK\",\"operator\":\"c\",\"action\":\"回滚执行\",\"targetName\":\"SQL-9\",\"detail\":\"d\",\"status\":\"FAILED\",\"time\":\"2026-12-28 01:02:00\"}\n"
                + "]";
        Files.write(opLog, content.getBytes(StandardCharsets.UTF_8));

        String csv = svc.exportCsv(new HashMap<String, String>());
        String[] rows = lines(csv);
        assertEquals(4, rows.length);
        // 时间降序：01:02 在最前，01:00 在最后
        assertTrue(rows[1].contains("2026-12-28 01:02:00"));
        assertTrue(rows[1].contains(",回滚执行,"));
        assertTrue(rows[1].contains(",失败,"));
        assertTrue(rows[2].contains(",连接器,"));
        assertTrue(rows[3].contains(",配置,"));
        assertTrue(rows[3].contains(",成功,"));
    }

    @Test
    public void exportCsvRespectsFiltersAndIgnoresLimit() throws Exception {
        AuditQueryService svc = newService();
        OperationRecorder recorder = new OperationRecorder(opLog.toString());
        recorder.record("ROLLBACK", "bob", "回滚执行", "SQL-1", "x", "SUCCESS");
        recorder.record("LOGIN", "admin", "登录", "admin", "y", "SUCCESS");
        recorder.record("LOGIN", "bob", "登录", "bob", "z", "SUCCESS");

        String rollbackOnly = svc.exportCsv(params("source", "ROLLBACK"));
        assertEquals(2, lines(rollbackOnly).length);
        assertTrue(lines(rollbackOnly)[1].contains("SQL-1"));
        assertFalse(rollbackOnly.contains("登录成功"));

        String bobOnly = svc.exportCsv(params("operator", "bob"));
        assertEquals(3, lines(bobOnly).length);
        assertFalse(bobOnly.contains(",admin,"));

        // 导出固定上限 500，不受 limit=1 影响
        String limitIgnored = svc.exportCsv(params("limit", "1"));
        assertEquals(4, lines(limitIgnored).length);
    }

    @Test
    public void exportCsvEmptyReturnsHeaderOnly() throws Exception {
        AuditQueryService svc = newService();
        String csv = svc.exportCsv(null);
        assertTrue(csv.startsWith("\uFEFF"));
        String[] rows = lines(csv);
        assertEquals(1, rows.length);
        assertEquals("时间,来源,操作者,动作,对象,状态,详情", rows[0]);
    }

    @Test
    public void csvFieldEscapingForCommaQuoteAndNewline() throws Exception {
        AuditQueryService svc = newService();
        String content = "[{\"id\":\"OP-1\",\"source\":\"ROLLBACK\",\"operator\":\"bob\",\"action\":\"回滚执行\","
                + "\"targetName\":\"SQL-1\",\"detail\":\"a,b\\\"c\\nd\",\"status\":\"FAILED\",\"time\":\"2026-12-28 01:00:00\"}]";
        Files.write(opLog, content.getBytes(StandardCharsets.UTF_8));

        String csv = svc.exportCsv(new HashMap<String, String>());
        assertTrue("detail should be quoted and escaped: " + csv, csv.contains("\"a,b\"\"c\nd\""));
    }
}
