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
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Wave71：审计导出任务最大尝试次数（MAX_ATTEMPTS=3）——execute 每次递增 attempts；
 * attempts 达上限的 FAILED 任务单条重试抛 400 文案且批量重试跳过；未达上限的正常重试并成功。
 */
public class Wave71AttemptsLimitTest {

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

    private static JSONObject task(String id, String status, int attempts) {
        JSONObject t = new JSONObject();
        t.put("id", id);
        t.put("status", status);
        t.put("attempts", attempts);
        t.put("operator", "admin");
        t.put("createdAt", new SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(new Date()));
        if ("FAILED".equals(status)) {
            t.put("error", "boom");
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
    public void attemptsLimitBlocksRetryAndSkipsBatchRetry() throws Exception {
        AuditExportTaskService tasks = newTasks();
        try {
            JSONArray arr = new JSONArray();
            arr.add(task("AET-MAXED", "FAILED", AuditExportTaskService.MAX_ATTEMPTS));
            arr.add(task("AET-ONCE", "FAILED", 1));
            Files.write(taskPath, JSON.toJSONString(arr).getBytes(StandardCharsets.UTF_8));

            // 达上限任务单条重试被拒绝
            try {
                tasks.retry("AET-MAXED", true);
                fail("maxed task should not be retried");
            } catch (IllegalArgumentException e) {
                assertTrue(e.getMessage(), e.getMessage().contains("上限"));
            }

            // 批量重试只处理未达上限的失败任务
            assertEquals(1, tasks.retryAllFailed(true));
            JSONObject done = awaitDone(tasks, "AET-ONCE");
            assertEquals("SUCCESS", done.getString("status"));
            assertEquals(2, done.getIntValue("attempts"));
            assertEquals(2, done.getIntValue("rows"));
            assertEquals("FAILED", tasks.get("AET-MAXED").getString("status"));
            assertEquals(AuditExportTaskService.MAX_ATTEMPTS, tasks.get("AET-MAXED").getIntValue("attempts"));
            assertNotNull(done.getString("retriedAt"));
            assertEquals(AuditExportTaskService.MAX_ATTEMPTS, 3);
        } finally {
            tasks.shutdown();
        }
    }

    @Test
    public void singleRetryIncrementsAttemptOnExecute() throws Exception {
        AuditExportTaskService tasks = newTasks();
        try {
            JSONArray arr = new JSONArray();
            arr.add(task("AET-TWO", "FAILED", 2));
            Files.write(taskPath, JSON.toJSONString(arr).getBytes(StandardCharsets.UTF_8));

            JSONObject retried = tasks.retry("AET-TWO", true);
            assertEquals("PENDING", retried.getString("status"));

            JSONObject done = awaitDone(tasks, "AET-TWO");
            assertEquals("SUCCESS", done.getString("status"));
            assertEquals(3, done.getIntValue("attempts"));
            assertEquals(2, done.getIntValue("rows"));
            assertEquals(2, done.getIntValue("total"));
        } finally {
            tasks.shutdown();
        }
    }
}
