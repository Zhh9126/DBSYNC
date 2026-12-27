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
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * Wave55-A：审计查询按状态筛选（status 忽略大小写精确匹配、与 operator 组合、未知状态空结果、
 * query 与 exportPage / exportAll / exportCsv 共用过滤逻辑自动继承）。
 */
public class Wave55AuditStatusFilterTest {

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

    /** 5 条 LOGIN：i=0..4；状态 SUCCESS/FAILED 交替；时间 2026-12-28 01:00:0i。 */
    private void writeMixedStatusEntries() throws Exception {
        String[] statuses = {"SUCCESS", "FAILED", "SUCCESS", "FAILED", "SUCCESS"};
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < statuses.length; i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append("{\"id\":\"OP-").append(i).append("\",\"source\":\"LOGIN\",\"operator\":\"u").append(i)
                    .append("\",\"action\":\"登录\",\"targetName\":\"t").append(i)
                    .append("\",\"detail\":\"d").append(i)
                    .append("\",\"status\":\"").append(statuses[i])
                    .append("\",\"time\":\"2026-12-28 01:00:0").append(i).append("\"}");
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
    public void queryFiltersByStatusCaseInsensitive() throws Exception {
        AuditQueryService svc = newService();
        writeMixedStatusEntries();

        List<JSONObject> failed = svc.query(params("status", "FAILED"));
        assertEquals(2, failed.size());
        for (JSONObject o : failed) {
            assertEquals("FAILED", o.getString("status"));
        }

        List<JSONObject> failedLower = svc.query(params("status", "failed"));
        assertEquals(2, failedLower.size());

        List<JSONObject> success = svc.query(params("status", "SUCCESS"));
        assertEquals(3, success.size());

        assertEquals(5, svc.query(new HashMap<String, String>()).size());
        assertEquals(0, svc.query(params("status", "PENDING")).size());
    }

    @Test
    public void statusCombinesWithOperatorFilter() throws Exception {
        AuditQueryService svc = newService();
        writeMixedStatusEntries();

        List<JSONObject> both = svc.query(params("status", "SUCCESS", "operator", "u0"));
        assertEquals(1, both.size());
        assertEquals("u0", both.get(0).getString("operator"));

        List<JSONObject> none = svc.query(params("status", "FAILED", "operator", "u0"));
        assertTrue(none.isEmpty());
    }

    @Test
    public void exportPageAndAllInheritStatusFilter() throws Exception {
        AuditQueryService svc = newService();
        writeMixedStatusEntries();

        JSONObject page = svc.exportPage(params("status", "FAILED"));
        assertEquals(2, page.getIntValue("total"));
        assertEquals(2, page.getIntValue("rows"));
        String[] rows = lines(page.getString("csv"));
        assertEquals(3, rows.length);
        assertTrue(rows[1], rows[1].contains(",失败,"));
        assertTrue(rows[2], rows[2].contains(",失败,"));

        JSONObject all = svc.exportAll(params("status", "FAILED"), 100);
        assertEquals(2, all.getIntValue("total"));
        assertEquals(2, all.getIntValue("rows"));

        String csv = svc.exportCsv(params("status", "SUCCESS"));
        assertEquals(4, lines(csv).length);
    }
}
