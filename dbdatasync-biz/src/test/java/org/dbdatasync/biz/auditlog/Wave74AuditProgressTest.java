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
import java.util.HashMap;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * Wave74：审计导出任务进度百分比。
 * 创建即 0%；完成后 100%；写盘失败归零；旧任务无 progress 字段按状态推导（SUCCESS→100 / RUNNING→50 / 其余 0）；
 * 失败重试后重置为 0%。
 */
public class Wave74AuditProgressTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private Path opLog;
    private Path taskPath;
    private Path exportDir;
    private File auditDir;

    private AuditQueryService newAuditQuery() throws Exception {
        auditDir = tmp.newFolder();
        opLog = new File(auditDir, "operation-logs.json").toPath();
        String content = "["
                + "{\"id\":\"OP-1\",\"source\":\"LOGIN\",\"operator\":\"a\",\"action\":\"登录\",\"targetName\":\"t1\","
                + "\"detail\":\"d1\",\"status\":\"SUCCESS\",\"time\":\"2026-12-28 01:00:00\"},"
                + "{\"id\":\"OP-2\",\"source\":\"LOGIN\",\"operator\":\"b\",\"action\":\"登录\",\"targetName\":\"t2\","
                + "\"detail\":\"d2\",\"status\":\"SUCCESS\",\"time\":\"2026-12-28 02:00:00\"}"
                + "]";
        Files.write(opLog, content.getBytes(StandardCharsets.UTF_8));
        return new AuditQueryService(
                new File(auditDir, "no-runs.json").getPath(),
                new File(auditDir, "no-tickets.json").getPath(),
                opLog.toString());
    }

    private AuditExportTaskService newTasks() throws Exception {
        AuditQueryService audit = newAuditQuery();
        File dir = tmp.newFolder();
        taskPath = new File(dir, "audit-export-tasks.json").toPath();
        exportDir = new File(dir, "audit-exports").toPath();
        Files.createDirectories(exportDir);
        return new AuditExportTaskService(audit, taskPath.toString(), exportDir.toString());
    }

    private static JSONObject legacyTask(String id, String status) {
        JSONObject t = new JSONObject();
        t.put("id", id);
        t.put("status", status);
        t.put("attempts", 1);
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
    public void createdTaskStartsAtZeroAndCompletesAtHundred() throws Exception {
        AuditExportTaskService tasks = newTasks();
        try {
            JSONObject created = tasks.create(new HashMap<String, String>(), "admin", true);
            assertNotNull(created);
            assertEquals("PENDING", created.getString("status"));
            assertEquals(AuditExportTaskService.PROGRESS_CREATED, created.getIntValue("progress"));
            assertEquals(0, created.getIntValue("progress"));

            JSONObject done = awaitDone(tasks, created.getString("id"));
            assertEquals("SUCCESS", done.getString("status"));
            assertEquals(AuditExportTaskService.PROGRESS_DONE, done.getIntValue("progress"));
            assertEquals(100, done.getIntValue("progress"));
            assertEquals(2, done.getIntValue("rows"));

            // 列表中的已完成任务也带 100%
            List<JSONObject> list = tasks.list();
            assertNotNull(list);
            boolean found = false;
            for (JSONObject o : list) {
                if (created.getString("id").equals(o.getString("id"))) {
                    assertEquals(100, o.getIntValue("progress"));
                    found = true;
                }
            }
            assertTrue(found);
        } finally {
            tasks.shutdown();
        }
    }

    @Test
    public void failedTaskResetsProgressToZero() throws Exception {
        AuditQueryService audit = newAuditQuery();
        File dir = tmp.newFolder();
        taskPath = new File(dir, "audit-export-tasks.json").toPath();
        // 把导出目录指向一个已存在的普通文件，使写盘阶段必然失败
        File blocked = new File(dir, "blocked-export-dir");
        Files.write(blocked.toPath(), "not-a-dir".getBytes(StandardCharsets.UTF_8));
        AuditExportTaskService tasks = new AuditExportTaskService(audit, taskPath.toString(), blocked.getPath());
        try {
            JSONObject created = tasks.create(new HashMap<String, String>(), "admin", true);
            assertEquals(0, created.getIntValue("progress"));
            JSONObject done = awaitDone(tasks, created.getString("id"));
            assertEquals("FAILED", done.getString("status"));
            assertEquals(AuditExportTaskService.PROGRESS_CREATED, done.getIntValue("progress"));
            assertEquals(0, done.getIntValue("progress"));
            assertNotNull(done.getString("error"));
        } finally {
            tasks.shutdown();
        }
    }

    @Test
    public void legacyTasksDeriveProgressAndRetryResetsIt() throws Exception {
        AuditExportTaskService tasks = newTasks();
        try {
            JSONArray arr = new JSONArray();
            arr.add(legacyTask("AET-OLD-OK", "SUCCESS"));
            arr.add(legacyTask("AET-OLD-RUN", "RUNNING"));
            arr.add(legacyTask("AET-OLD-FAIL", "FAILED"));
            arr.add(legacyTask("AET-OLD-WAIT", "PENDING"));
            Files.write(taskPath, JSON.toJSONString(arr).getBytes(StandardCharsets.UTF_8));

            assertEquals(100, tasks.get("AET-OLD-OK").getIntValue("progress"));
            assertEquals(50, tasks.get("AET-OLD-RUN").getIntValue("progress"));
            assertEquals(0, tasks.get("AET-OLD-FAIL").getIntValue("progress"));
            assertEquals(0, tasks.get("AET-OLD-WAIT").getIntValue("progress"));

            List<JSONObject> list = tasks.list();
            assertEquals(4, list.size());
            for (JSONObject o : list) {
                assertTrue("legacy task " + o.getString("id") + " should carry progress", o.containsKey("progress"));
                String id = o.getString("id");
                if ("AET-OLD-OK".equals(id)) {
                    assertEquals(100, o.getIntValue("progress"));
                } else if ("AET-OLD-RUN".equals(id)) {
                    assertEquals(50, o.getIntValue("progress"));
                } else {
                    assertEquals(0, o.getIntValue("progress"));
                }
            }

            // 重试后重置为 0%，执行完成后回到 100%
            JSONObject retried = tasks.retry("AET-OLD-FAIL", true);
            assertEquals("PENDING", retried.getString("status"));
            assertEquals(0, retried.getIntValue("progress"));
            JSONObject done = awaitDone(tasks, "AET-OLD-FAIL");
            assertEquals("SUCCESS", done.getString("status"));
            assertEquals(100, done.getIntValue("progress"));
        } finally {
            tasks.shutdown();
        }
    }

    @Test
    public void retryAllFailedResetsProgressOfEveryTask() throws Exception {
        AuditExportTaskService tasks = newTasks();
        try {
            JSONArray arr = new JSONArray();
            arr.add(legacyTask("AET-F1", "FAILED"));
            arr.add(legacyTask("AET-F2", "FAILED"));
            Files.write(taskPath, JSON.toJSONString(arr).getBytes(StandardCharsets.UTF_8));

            int retried = tasks.retryAllFailed(true);
            assertEquals(2, retried);
            JSONObject done1 = awaitDone(tasks, "AET-F1");
            JSONObject done2 = awaitDone(tasks, "AET-F2");
            assertEquals("SUCCESS", done1.getString("status"));
            assertEquals(100, done1.getIntValue("progress"));
            assertEquals("SUCCESS", done2.getString("status"));
            assertEquals(100, done2.getIntValue("progress"));
        } finally {
            tasks.shutdown();
        }
    }
}
