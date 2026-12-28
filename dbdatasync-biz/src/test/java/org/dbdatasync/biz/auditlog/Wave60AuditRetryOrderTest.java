package org.dbdatasync.biz.auditlog;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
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
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Wave60：审计异步导出任务失败重试（FAILED 重置 PENDING 重跑成功、非失败/不存在/只读拒绝、参数保留）
 * 与审计查询排序（order=asc 升序、其余默认降序、导出分页/全量继承）。
 */
public class Wave60AuditRetryOrderTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private Path opLog;
    private Path taskPath;
    private Path exportDir;
    private AuditQueryService newAudit() throws Exception {
        File dir = tmp.newFolder();
        opLog = new File(dir, "operation-logs.json").toPath();
        return new AuditQueryService(
                new File(dir, "no-runs.json").getPath(),
                new File(dir, "no-tickets.json").getPath(),
                opLog.toString());
    }

    private AuditExportTaskService newTasks(AuditQueryService audit) throws Exception {
        File dir = tmp.newFolder();
        taskPath = new File(dir, "audit-export-tasks.json").toPath();
        exportDir = new File(dir, "audit-exports").toPath();
        return new AuditExportTaskService(audit, taskPath.toString(), exportDir.toString());
    }

    /** 写 3 条 LOGIN 记录：time 01/02/03（operator 分别为 a/b/c）。 */
    private void writeEntries() throws Exception {
        String content = "["
                + "{\"id\":\"OP-1\",\"source\":\"LOGIN\",\"operator\":\"a\",\"action\":\"登录\",\"targetName\":\"t1\","
                + "\"detail\":\"d1\",\"status\":\"SUCCESS\",\"time\":\"2026-12-28 01:00:00\"},"
                + "{\"id\":\"OP-2\",\"source\":\"LOGIN\",\"operator\":\"b\",\"action\":\"登录\",\"targetName\":\"t2\","
                + "\"detail\":\"d2\",\"status\":\"SUCCESS\",\"time\":\"2026-12-28 02:00:00\"},"
                + "{\"id\":\"OP-3\",\"source\":\"LOGIN\",\"operator\":\"c\",\"action\":\"登录\",\"targetName\":\"t3\","
                + "\"detail\":\"d3\",\"status\":\"SUCCESS\",\"time\":\"2026-12-28 03:00:00\"}]";
        Files.write(opLog, content.getBytes(StandardCharsets.UTF_8));
    }

    private static Map<String, String> params(String... kv) {
        Map<String, String> m = new HashMap<String, String>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            m.put(kv[i], kv[i + 1]);
        }
        return m;
    }

    private static JSONObject awaitDone(AuditExportTaskService tasks, String id) throws Exception {
        long deadline = System.currentTimeMillis() + 3000L;
        JSONObject t = tasks.get(id);
        while (!"SUCCESS".equals(t.getString("status")) && !"FAILED".equals(t.getString("status"))
                && System.currentTimeMillis() < deadline) {
            Thread.sleep(30L);
            t = tasks.get(id);
        }
        return t;
    }

    @Test
    public void retryFailedTaskRerunsAndSucceeds() throws Exception {
        AuditQueryService audit = newAudit();
        writeEntries();
        AuditExportTaskService tasks = newTasks(audit);
        try {
            JSONArray arr = new JSONArray();
            JSONObject failed = new JSONObject();
            failed.put("id", "AET-FAIL000001");
            failed.put("status", "FAILED");
            failed.put("operator", "admin");
            failed.put("createdAt", "2026-12-28 09:00:00");
            failed.put("finishedAt", "2026-12-28 09:00:01");
            failed.put("error", "磁盘满");
            JSONObject p = new JSONObject();
            p.put("operator", "");
            p.put("source", "LOGIN");
            p.put("beginTime", "");
            p.put("endTime", "");
            p.put("order", "asc");
            failed.put("params", p);
            arr.add(failed);
            Files.write(taskPath, JSON.toJSONString(arr).getBytes(StandardCharsets.UTF_8));

            JSONObject retried = tasks.retry("AET-FAIL000001", true);
            assertEquals("PENDING", retried.getString("status"));
            assertNotNull(retried.getString("retriedAt"));
            assertFalse(retried.containsKey("error"));
            assertFalse(retried.containsKey("finishedAt"));

            JSONObject done = awaitDone(tasks, "AET-FAIL000001");
            assertEquals("SUCCESS", done.getString("status"));
            assertEquals(3, done.getIntValue("rows"));
            assertEquals(3, done.getIntValue("total"));
            assertTrue(done.getLongValue("size") > 0);
            assertFalse(done.containsKey("error"));
            String csv = new String(tasks.download("AET-FAIL000001"), StandardCharsets.UTF_8);
            // 任务参数中的 order=asc 被保留：第一条为 01:00:00，最后一条为 03:00:00
            String[] rows = csv.substring(1).split("\r\n");
            assertTrue(rows[1], rows[1].contains("2026-12-28 01:00:00"));
            assertTrue(rows[3], rows[3].contains("2026-12-28 03:00:00"));
        } finally {
            tasks.shutdown();
        }
    }

    @Test
    public void retryRejectsNonFailedMissingAndReadonly() throws Exception {
        AuditQueryService audit = newAudit();
        writeEntries();
        AuditExportTaskService tasks = newTasks(audit);
        try {
            JSONObject created = tasks.create(params("source", "LOGIN"), "admin", true);
            JSONObject done = awaitDone(tasks, created.getString("id"));
            assertEquals("SUCCESS", done.getString("status"));
            try {
                tasks.retry(created.getString("id"), true);
                fail("success task should not be retried");
            } catch (IllegalArgumentException e) {
                assertTrue(e.getMessage(), e.getMessage().contains("仅失败任务可重试"));
            }
            try {
                tasks.retry("AET-NOPE", true);
                fail("missing task should throw");
            } catch (IllegalArgumentException e) {
                assertTrue(e.getMessage(), e.getMessage().contains("导出任务不存在"));
            }
            try {
                tasks.retry(created.getString("id"), false);
                fail("viewer should be rejected");
            } catch (SecurityException e) {
                assertTrue(e.getMessage(), e.getMessage().contains("只读"));
            }
        } finally {
            tasks.shutdown();
        }
    }

    @Test
    public void queryOrderAscDescAndExportsInherit() throws Exception {
        AuditQueryService svc = newAudit();
        writeEntries();

        List<JSONObject> desc = svc.query(new HashMap<String, String>());
        assertEquals("2026-12-28 03:00:00", desc.get(0).getString("time"));
        assertEquals("2026-12-28 01:00:00", desc.get(2).getString("time"));

        List<JSONObject> asc = svc.query(params("order", "asc"));
        assertEquals("2026-12-28 01:00:00", asc.get(0).getString("time"));
        assertEquals("2026-12-28 03:00:00", asc.get(2).getString("time"));

        List<JSONObject> ascUpper = svc.query(params("order", "ASC"));
        assertEquals("2026-12-28 01:00:00", ascUpper.get(0).getString("time"));

        List<JSONObject> other = svc.query(params("order", "whatever"));
        assertEquals("2026-12-28 03:00:00", other.get(0).getString("time"));

        JSONObject page = svc.exportPage(params("order", "asc", "pageSize", "2"));
        assertEquals(2, page.getIntValue("rows"));
        String csv = page.getString("csv");
        assertTrue(csv, csv.indexOf("2026-12-28 01:00:00") < csv.indexOf("2026-12-28 02:00:00"));

        JSONObject all = svc.exportAll(params("order", "asc"), 100);
        String allCsv = all.getString("csv");
        assertTrue(allCsv, allCsv.indexOf("2026-12-28 01:00:00") < allCsv.indexOf("2026-12-28 03:00:00"));
    }
}
