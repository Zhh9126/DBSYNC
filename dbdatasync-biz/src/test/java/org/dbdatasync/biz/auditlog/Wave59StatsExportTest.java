package org.dbdatasync.biz.auditlog;

import com.alibaba.fastjson2.JSONObject;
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
import static org.junit.Assert.fail;

/**
 * Wave59-A：审计统计摘要 CSV 导出与 days 参数（长表 BOM/表头/各分节行、筛选继承、days 1-90 校验、
 * 非法时间窗拒绝、空参数安全）。
 */
public class Wave59StatsExportTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private Path opLog;

    private AuditQueryService newService() throws Exception {
        File dir = tmp.newFolder();
        opLog = new File(dir, "operation-logs.json").toPath();
        AuditQueryService svc = new AuditQueryService(
                new File(dir, "no-runs.json").getPath(),
                new File(dir, "no-tickets.json").getPath(),
                opLog.toString());
        writeDefaultEntries();
        return svc;
    }

    private void writeDefaultEntries() throws Exception {
        String[] sources = {"LOGIN", "LOGIN", "CONFIG", "ROLLBACK", "LOGIN"};
        String[] operators = {"admin", "admin", "bob", "admin", "carol"};
        String[] statuses = {"SUCCESS", "FAILED", "SUCCESS", "SUCCESS", "SUCCESS"};
        String[] times = {
                "2026-12-25 01:00:00", "2026-12-26 02:00:00", "2026-12-26 03:00:00",
                "2026-12-27 04:00:00", "2026-12-27 05:00:00"
        };
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < sources.length; i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append("{\"id\":\"OP-").append(i).append("\",\"source\":\"").append(sources[i])
                    .append("\",\"operator\":\"").append(operators[i])
                    .append("\",\"action\":\"动作").append(i)
                    .append("\",\"targetName\":\"t").append(i)
                    .append("\",\"detail\":\"d").append(i)
                    .append("\",\"status\":\"").append(statuses[i])
                    .append("\",\"time\":\"").append(times[i]).append("\"}");
        }
        sb.append(']');
        Files.write(opLog, sb.toString().getBytes(StandardCharsets.UTF_8));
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
    public void exportStatsCsvContainsAllSections() throws Exception {
        AuditQueryService svc = newService();
        String csv = svc.exportStatsCsv(new HashMap<String, String>());

        assertTrue(csv.startsWith("\uFEFF"));
        String[] rows = lines(csv);
        assertEquals("分节,键,标签,数量", rows[0]);
        assertEquals(13, rows.length);
        assertTrue(csv, csv.contains("汇总,全部,全部,5\r\n"));
        assertTrue(csv, csv.contains("来源,LOGIN,登录,3\r\n"));
        assertTrue(csv, csv.contains("来源,CONFIG,配置,1\r\n"));
        assertTrue(csv, csv.contains("状态,SUCCESS,成功,4\r\n"));
        assertTrue(csv, csv.contains("状态,FAILED,失败,1\r\n"));
        assertTrue(csv, csv.contains("操作者,admin,,3\r\n"));
        assertTrue(csv, csv.contains("操作者,bob,,1\r\n"));
        assertTrue(csv, csv.contains("日期,2026-12-25,,1\r\n"));
        assertTrue(csv, csv.contains("日期,2026-12-27,,2\r\n"));
    }

    @Test
    public void exportStatsCsvInheritsFilters() throws Exception {
        AuditQueryService svc = newService();
        String csv = svc.exportStatsCsv(params("status", "FAILED"));
        assertTrue(csv, csv.contains("汇总,全部,全部,1\r\n"));
        assertTrue(csv, csv.contains("来源,LOGIN,登录,1\r\n"));
        assertTrue(csv, csv.contains("状态,FAILED,失败,1\r\n"));
        assertFalse(csv, csv.contains("SUCCESS"));
        assertEquals(6, lines(csv).length); // 表头 + 汇总 + 来源1 + 状态1 + 操作者1 + 日期1
    }

    @Test
    public void daysParameterControlsByDay() throws Exception {
        AuditQueryService svc = newService();
        JSONObject two = svc.stats(params("days", "2"));
        assertEquals(2, two.getJSONArray("byDay").size());
        assertEquals("2026-12-26", two.getJSONArray("byDay").getJSONObject(0).getString("date"));
        assertEquals("2026-12-27", two.getJSONArray("byDay").getJSONObject(1).getString("date"));

        for (String bad : new String[]{"0", "91", "abc"}) {
            try {
                svc.stats(params("days", bad));
                fail("should reject days=" + bad);
            } catch (IllegalArgumentException e) {
                assertTrue(e.getMessage(), e.getMessage().contains("days"));
            }
        }

        String csv = svc.exportStatsCsv(params("days", "1"));
        assertTrue(csv, csv.contains("日期,2026-12-27,,2\r\n"));
        assertFalse(csv, csv.contains("日期,2026-12-26"));
    }

    @Test
    public void invalidWindowRejectedAndNullSafe() throws Exception {
        AuditQueryService svc = newService();
        try {
            svc.exportStatsCsv(params("beginTime", "2026/12/25"));
            fail("invalid window should throw");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("yyyy-MM-dd HH:mm:ss"));
        }
        assertEquals(5, svc.stats(null).getIntValue("total"));
        assertTrue(svc.exportStatsCsv(null).contains("汇总,全部,全部,5"));
    }
}
