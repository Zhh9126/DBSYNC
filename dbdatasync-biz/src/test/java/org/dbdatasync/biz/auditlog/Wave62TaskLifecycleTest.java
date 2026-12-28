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
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Wave62-A：审计导出任务生命周期（list 清理超过 TTL 天的已结束任务并删除 CSV；RUNNING/PENDING 保留；
 * clearFinished 按 which 清理并保留运行中任务；只读拒绝与非法 which 校验）。
 */
public class Wave62TaskLifecycleTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private Path taskPath;
    private Path exportDir;

    private AuditExportTaskService newTasks() throws Exception {
        File auditDir = tmp.newFolder();
        File dir = tmp.newFolder();
        taskPath = new File(dir, "audit-export-tasks.json").toPath();
        exportDir = new File(dir, "audit-exports").toPath();
        Files.createDirectories(exportDir);
        AuditQueryService audit = new AuditQueryService(
                new File(auditDir, "no-runs.json").getPath(),
                new File(auditDir, "no-tickets.json").getPath(),
                new File(auditDir, "no-logs.json").getPath());
        return new AuditExportTaskService(audit, taskPath.toString(), exportDir.toString());
    }

    private static JSONObject task(String id, String status, String createdAt) {
        JSONObject t = new JSONObject();
        t.put("id", id);
        t.put("status", status);
        t.put("operator", "admin");
        t.put("createdAt", createdAt);
        return t;
    }

    private static String timeDaysAgo(int days) {
        return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss")
                .format(new Date(System.currentTimeMillis() - days * 86400000L));
    }

    private void seed(JSONObject... tasks) throws Exception {
        JSONArray arr = new JSONArray();
        for (JSONObject t : tasks) {
            arr.add(t);
            if ("SUCCESS".equals(t.getString("status"))) {
                Files.write(exportDir.resolve(t.getString("id") + ".csv"), "x".getBytes(StandardCharsets.UTF_8));
            }
        }
        Files.write(taskPath, JSON.toJSONString(arr).getBytes(StandardCharsets.UTF_8));
    }

    private static Set<String> ids(List<JSONObject> list) {
        Set<String> out = new HashSet<String>();
        for (JSONObject o : list) {
            out.add(o.getString("id"));
        }
        return out;
    }

    @Test
    public void listPurgesExpiredFinishedTasksAndDeletesCsv() throws Exception {
        AuditExportTaskService tasks = newTasks();
        try {
            seed(task("AET-OLDSUCCESS", "SUCCESS", timeDaysAgo(8)),
                    task("AET-OLDFAILED", "FAILED", timeDaysAgo(8)),
                    task("AET-OLDRUNNING", "RUNNING", timeDaysAgo(8)),
                    task("AET-NEWSUCCESS", "SUCCESS", timeDaysAgo(1)),
                    task("AET-BADDATE", "SUCCESS", "not-a-date"));
            Files.write(exportDir.resolve("AET-OLDFAILED.csv"), "x".getBytes(StandardCharsets.UTF_8));

            List<JSONObject> list = tasks.list();

            Set<String> remain = ids(list);
            assertEquals(3, remain.size());
            assertTrue(remain.contains("AET-OLDRUNNING"));
            assertTrue(remain.contains("AET-NEWSUCCESS"));
            assertTrue(remain.contains("AET-BADDATE"));
            assertFalse(remain.contains("AET-OLDSUCCESS"));
            assertFalse(remain.contains("AET-OLDFAILED"));
            assertFalse(Files.exists(exportDir.resolve("AET-OLDSUCCESS.csv")));
            assertFalse(Files.exists(exportDir.resolve("AET-OLDFAILED.csv")));
            assertTrue(Files.exists(exportDir.resolve("AET-NEWSUCCESS.csv")));

            // 再次 list 仍稳定
            assertEquals(3, tasks.list().size());
        } finally {
            tasks.shutdown();
        }
    }

    @Test
    public void clearFinishedRespectsWhichAndKeepsRunning() throws Exception {
        AuditExportTaskService tasks = newTasks();
        try {
            seed(task("AET-S1", "SUCCESS", timeDaysAgo(0)),
                    task("AET-F1", "FAILED", timeDaysAgo(0)),
                    task("AET-R1", "RUNNING", timeDaysAgo(0)),
                    task("AET-P1", "PENDING", timeDaysAgo(0)));

            assertEquals(1, tasks.clearFinished("SUCCESS", true));
            Set<String> afterSuccess = ids(tasks.list());
            assertEquals(3, afterSuccess.size());
            assertFalse(afterSuccess.contains("AET-S1"));
            assertFalse(Files.exists(exportDir.resolve("AET-S1.csv")));

            assertEquals(1, tasks.clearFinished("failed", true));
            Set<String> afterFailed = ids(tasks.list());
            assertEquals(2, afterFailed.size());
            assertTrue(afterFailed.contains("AET-R1"));
            assertTrue(afterFailed.contains("AET-P1"));

            // all 也只能清理已结束状态；PENDING/RUNNING 保留
            assertEquals(0, tasks.clearFinished("all", true));
            assertEquals(2, tasks.list().size());

            try {
                tasks.clearFinished("SUCCESS", false);
                fail("viewer should be rejected");
            } catch (SecurityException e) {
                assertTrue(e.getMessage(), e.getMessage().contains("只读"));
            }
            try {
                tasks.clearFinished("weird", true);
                fail("bad which should throw");
            } catch (IllegalArgumentException e) {
                assertTrue(e.getMessage(), e.getMessage().contains("which"));
            }
        } finally {
            tasks.shutdown();
        }
    }
}
