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
import java.text.SimpleDateFormat;
import java.util.Date;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Wave67：批量重试全部失败导出任务（FAILED 一次性重置 PENDING 并重新执行成功、SUCCESS/RUNNING 不受影响、
 * 无失败任务返回 0、只读角色拒绝）。
 */
public class Wave67BatchRetryTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private Path opLog;
    private Path taskPath;
    private Path exportDir;

    private AuditExportTaskService newTasks() throws Exception {
        File auditDir = tmp.newFolder();
        opLog = new File(auditDir, "operation-logs.json").toPath();
        String content = "["
                + "{\"id\":\"OP-1\",\"source\":\"LOGIN\",\"operator\":\"a\",\"action\":\"登录\",\"targetName\":\"t1\","
                + "\"detail\":\"d1\",\"status\":\"SUCCESS\",\"time\":\"2026-12-28 01:00:00\"},"
                + "{\"id\":\"OP-2\",\"source\":\"LOGIN\",\"operator\":\"b\",\"action\":\"登录\",\"targetName\":\"t2\","
                + "\"detail\":\"d2\",\"status\":\"SUCCESS\",\"time\":\"2026-12-28 02:00:00\"}"
                + "]";
        Files.write(opLog, content.getBytes(StandardCharsets.UTF_8));
        AuditQueryService audit = new AuditQueryService(
                new File(auditDir, "no-runs.json").getPath(),
                new File(auditDir, "no-tickets.json").getPath(),
                opLog.toString());
        File dir = tmp.newFolder();
        taskPath = new File(dir, "audit-export-tasks.json").toPath();
        exportDir = new File(dir, "audit-exports").toPath();
        Files.createDirectories(exportDir);
        return new AuditExportTaskService(audit, taskPath.toString(), exportDir.toString());
    }

    private static JSONObject task(String id, String status) {
        JSONObject t = new JSONObject();
        t.put("id", id);
        t.put("status", status);
        t.put("operator", "admin");
        t.put("createdAt", new SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(new Date()));
        if ("FAILED".equals(status)) {
            t.put("error", "boom");
        }
        if ("SUCCESS".equals(status)) {
            t.put("rows", 1);
        }
        JSONObject p = new JSONObject();
        p.put("operator", "");
        p.put("source", "LOGIN");
        p.put("beginTime", "");
        p.put("endTime", "");
        p.put("order", "desc");
        t.put("params", p);
        return t;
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
    public void retryAllFailedResetsAndRerunsFailedTasksOnly() throws Exception {
        AuditExportTaskService tasks = newTasks();
        try {
            JSONArray arr = new JSONArray();
            arr.add(task("AET-FAIL1", "FAILED"));
            arr.add(task("AET-FAIL2", "FAILED"));
            arr.add(task("AET-OK1", "SUCCESS"));
            arr.add(task("AET-RUN1", "RUNNING"));
            Files.write(taskPath, JSON.toJSONString(arr).getBytes(StandardCharsets.UTF_8));

            int retried = tasks.retryAllFailed(true);
            assertEquals(2, retried);

            JSONObject done1 = awaitDone(tasks, "AET-FAIL1");
            JSONObject done2 = awaitDone(tasks, "AET-FAIL2");
            assertEquals("SUCCESS", done1.getString("status"));
            assertEquals("SUCCESS", done2.getString("status"));
            assertEquals(2, done1.getIntValue("rows"));
            assertEquals(2, done2.getIntValue("total"));
            assertFalse(done1.containsKey("error"));
            assertTrue(done1.containsKey("retriedAt"));

            assertEquals("SUCCESS", tasks.get("AET-OK1").getString("status"));
            assertEquals("RUNNING", tasks.get("AET-RUN1").getString("status"));

            assertEquals(0, tasks.retryAllFailed(true));

            try {
                tasks.retryAllFailed(false);
                fail("viewer should be rejected");
            } catch (SecurityException e) {
                assertTrue(e.getMessage(), e.getMessage().contains("只读"));
            }
        } finally {
            tasks.shutdown();
        }
    }
}
