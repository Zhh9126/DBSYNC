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

/**
 * Wave63-B：审计导出任务定时清理（scheduledPurge 清理超过 TTL 的已结束任务并删除 CSV，
 * 保留 RUNNING/PENDING 与新任务，返回清理数量，重复调用为 0）。
 */
public class Wave63TaskPurgeTest {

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

    @Test
    public void scheduledPurgeRemovesExpiredFinishedTasksOnly() throws Exception {
        AuditExportTaskService tasks = newTasks();
        try {
            JSONArray arr = new JSONArray();
            arr.add(task("AET-OLDSUCCESS", "SUCCESS", timeDaysAgo(8)));
            arr.add(task("AET-OLDFAILED", "FAILED", timeDaysAgo(8)));
            arr.add(task("AET-OLDRUNNING", "RUNNING", timeDaysAgo(8)));
            arr.add(task("AET-OLDPENDING", "PENDING", timeDaysAgo(8)));
            arr.add(task("AET-NEWSUCCESS", "SUCCESS", timeDaysAgo(0)));
            Files.write(taskPath, JSON.toJSONString(arr).getBytes(StandardCharsets.UTF_8));
            Files.write(exportDir.resolve("AET-OLDSUCCESS.csv"), "x".getBytes(StandardCharsets.UTF_8));
            Files.write(exportDir.resolve("AET-NEWSUCCESS.csv"), "x".getBytes(StandardCharsets.UTF_8));

            int purged = tasks.scheduledPurge();
            assertEquals(2, purged);

            Set<String> remain = new HashSet<String>();
            List<JSONObject> list = tasks.list();
            for (JSONObject o : list) {
                remain.add(o.getString("id"));
            }
            assertEquals(3, remain.size());
            assertTrue(remain.contains("AET-OLDRUNNING"));
            assertTrue(remain.contains("AET-OLDPENDING"));
            assertTrue(remain.contains("AET-NEWSUCCESS"));
            assertFalse(remain.contains("AET-OLDSUCCESS"));
            assertFalse(remain.contains("AET-OLDFAILED"));
            assertFalse(Files.exists(exportDir.resolve("AET-OLDSUCCESS.csv")));
            assertTrue(Files.exists(exportDir.resolve("AET-NEWSUCCESS.csv")));

            // 再次执行无可清理项
            assertEquals(0, tasks.scheduledPurge());
            assertEquals(3, tasks.list().size());
        } finally {
            tasks.shutdown();
        }
    }
}
