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
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Wave51-B：审计导出分页与时间窗校验（exportPage 分页切片/越界空页/时间格式与先后校验/
 * 非法分页参数/合法时间窗过滤/旧 exportCsv 兼容）。
 */
public class Wave51AuditExportPageTest {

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

    /** 生成 n 条 LOGIN 记录：时间 2026-12-28 01:00:00 起逐秒递增，i=0 最旧。 */
    private void writeLoginEntries(int n) throws Exception {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < n; i++) {
            if (i > 0) {
                sb.append(',');
            }
            String time = String.format("2026-12-28 01:%02d:%02d", i / 60, i % 60);
            sb.append("{\"id\":\"OP-").append(i).append("\",\"source\":\"LOGIN\",\"operator\":\"u").append(i)
                    .append("\",\"action\":\"登录\",\"targetName\":\"t").append(i)
                    .append("\",\"detail\":\"d").append(i)
                    .append("\",\"status\":\"SUCCESS\",\"time\":\"").append(time).append("\"}");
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
    public void exportPagePaginatesByTimeDesc() throws Exception {
        AuditQueryService svc = newService();
        writeLoginEntries(60);

        JSONObject page2 = svc.exportPage(params("page", "2", "pageSize", "20"));

        assertEquals(60, page2.getIntValue("total"));
        assertEquals(2, page2.getIntValue("page"));
        assertEquals(20, page2.getIntValue("pageSize"));
        assertEquals(20, page2.getIntValue("rows"));
        String[] rows = lines(page2.getString("csv"));
        assertEquals(21, rows.length);
        assertEquals("时间,来源,操作者,动作,对象,状态,详情", rows[0]);
        assertTrue(rows[1], rows[1].contains("2026-12-28 01:00:39"));
        assertTrue(rows[1], rows[1].contains(",u39,"));
        assertTrue(rows[20], rows[20].contains("2026-12-28 01:00:20"));
        assertTrue(rows[20], rows[20].contains(",u20,"));
    }

    @Test
    public void pageBeyondRangeReturnsHeaderOnly() throws Exception {
        AuditQueryService svc = newService();
        writeLoginEntries(60);

        JSONObject page = svc.exportPage(params("page", "9", "pageSize", "20"));

        assertEquals(60, page.getIntValue("total"));
        assertEquals(0, page.getIntValue("rows"));
        String[] rows = lines(page.getString("csv"));
        assertEquals(1, rows.length);
        assertEquals("时间,来源,操作者,动作,对象,状态,详情", rows[0]);
    }

    @Test
    public void invalidTimeFormatRejected() throws Exception {
        AuditQueryService svc = newService();
        writeLoginEntries(1);
        try {
            svc.exportPage(params("beginTime", "2026/12/28 01:00:00"));
            fail("bad format should throw");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("yyyy-MM-dd HH:mm:ss"));
        }
        try {
            svc.exportPage(params("endTime", "2026-13-28 01:00:00"));
            fail("invalid date should throw");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("结束时间"));
        }
    }

    @Test
    public void beginAfterEndRejected() throws Exception {
        AuditQueryService svc = newService();
        writeLoginEntries(1);
        try {
            svc.exportPage(params("beginTime", "2026-12-28 02:00:00", "endTime", "2026-12-28 01:00:00"));
            fail("begin > end should throw");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("开始时间不能晚于结束时间"));
        }
    }

    @Test
    public void invalidPageAndPageSizeRejected() throws Exception {
        AuditQueryService svc = newService();
        writeLoginEntries(1);
        String[][] bads = {{"page", "0"}, {"page", "abc"}, {"pageSize", "0"}, {"pageSize", "501"}, {"pageSize", "x"}};
        for (String[] bad : bads) {
            try {
                svc.exportPage(params(bad[0], bad[1]));
                fail("should reject " + bad[0] + "=" + bad[1]);
            } catch (IllegalArgumentException expected) {
                assertTrue(expected.getMessage() != null && !expected.getMessage().isEmpty());
            }
        }
    }

    @Test
    public void validWindowFiltersAndDefaultsToFirstPage() throws Exception {
        AuditQueryService svc = newService();
        writeLoginEntries(60);

        JSONObject page = svc.exportPage(params(
                "beginTime", "2026-12-28 01:00:10", "endTime", "2026-12-28 01:00:19"));

        assertEquals(10, page.getIntValue("total"));
        assertEquals(1, page.getIntValue("page"));
        assertEquals(500, page.getIntValue("pageSize"));
        assertEquals(10, page.getIntValue("rows"));
        String[] rows = lines(page.getString("csv"));
        assertEquals(11, rows.length);
        assertTrue(rows[1], rows[1].contains("01:00:19"));
        assertTrue(rows[10], rows[10].contains("01:00:10"));
    }

    @Test
    public void legacyExportCsvReturnsAllWithinDefaultPage() throws Exception {
        AuditQueryService svc = newService();
        writeLoginEntries(60);
        String csv = svc.exportCsv(new HashMap<String, String>());
        assertEquals(61, lines(csv).length);
    }
}
