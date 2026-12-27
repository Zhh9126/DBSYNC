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
 * Wave52-A：审计异步导出任务（创建落盘 PENDING → 异步执行 SUCCESS/文件落盘/下载、
 * 筛选参数透传、只读拒绝、时间窗校验、不存在/未完成下载拒绝、最近 20 个任务淘汰）。
 */
public class Wave52AuditExportTaskTest {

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

    /** 生成 n 条 LOGIN 记录：时间 2026-12-28 01:00:00 起逐秒递增，operator=u<i>，i=0 最旧。 */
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
    public void createRunsAsyncAndDownloadCsv() throws Exception {
        AuditQueryService audit = newAudit();
        writeLoginEntries(30);
        AuditExportTaskService tasks = newTasks(audit);
        try {
            JSONObject created = tasks.create(new HashMap<String, String>(), "admin", true);
            String id = created.getString("id");
            assertTrue(id.startsWith("AET-"));
            assertEquals("PENDING", created.getString("status"));
            assertEquals("admin", created.getString("operator"));
            assertNotNull(created.getString("createdAt"));

            JSONObject done = awaitDone(tasks, id);
            assertEquals("SUCCESS", done.getString("status"));
            assertEquals(30, done.getIntValue("rows"));
            assertEquals(30, done.getIntValue("total"));
            assertTrue(done.getLongValue("size") > 0);
            assertNotNull(done.getString("finishedAt"));

            byte[] bytes = tasks.download(id);
            String csv = new String(bytes, StandardCharsets.UTF_8);
            assertTrue(csv.startsWith("\uFEFF"));
            String[] rows = csv.substring(1).split("\r\n");
            assertEquals(31, rows.length);
            assertEquals("时间,来源,操作者,动作,对象,状态,详情", rows[0]);
            assertTrue(rows[1], rows[1].contains("2026-12-28 01:00:29"));
            assertTrue(rows[30], rows[30].contains("2026-12-28 01:00:00"));

            List<JSONObject> list = tasks.list();
            assertEquals(1, list.size());
            assertEquals(id, list.get(0).getString("id"));
        } finally {
            tasks.shutdown();
        }
    }

    @Test
    public void filterParamsAppliedToTask() throws Exception {
        AuditQueryService audit = newAudit();
        writeLoginEntries(30);
        AuditExportTaskService tasks = newTasks(audit);
        try {
            JSONObject created = tasks.create(params(
                    "operator", "u1", "source", "LOGIN", "beginTime", "2026-12-28 01:00:10"), "admin", true);
            JSONObject done = awaitDone(tasks, created.getString("id"));
            assertEquals("SUCCESS", done.getString("status"));
            assertEquals(10, done.getIntValue("total"));
            assertEquals(10, done.getIntValue("rows"));
            assertEquals("u1", done.getJSONObject("params").getString("operator"));
            assertEquals("LOGIN", done.getJSONObject("params").getString("source"));

            String csv = new String(tasks.download(created.getString("id")), StandardCharsets.UTF_8);
            assertTrue(csv, csv.contains(",u19,"));
            assertTrue(csv, csv.contains(",u10,"));
            assertFalse(csv, csv.contains(",u1,"));
            assertFalse(csv, csv.contains(",u2,"));
        } finally {
            tasks.shutdown();
        }
    }

    @Test
    public void readonlyRejected() throws Exception {
        AuditExportTaskService tasks = newTasks(newAudit());
        try {
            tasks.create(new HashMap<String, String>(), "viewer", false);
            fail("viewer should not create export task");
        } catch (SecurityException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("只读"));
        }
        assertTrue(tasks.list().isEmpty());
    }

    @Test
    public void invalidTimeWindowRejected() throws Exception {
        AuditExportTaskService tasks = newTasks(newAudit());
        try {
            try {
                tasks.create(params("beginTime", "2026/12/28"), "admin", true);
                fail("bad time format should throw");
            } catch (IllegalArgumentException e) {
                assertTrue(e.getMessage(), e.getMessage().contains("yyyy-MM-dd HH:mm:ss"));
            }
            try {
                tasks.create(params("beginTime", "2026-12-28 02:00:00", "endTime", "2026-12-28 01:00:00"),
                        "admin", true);
                fail("begin > end should throw");
            } catch (IllegalArgumentException e) {
                assertTrue(e.getMessage(), e.getMessage().contains("开始时间"));
            }
            assertTrue(tasks.list().isEmpty());
        } finally {
            tasks.shutdown();
        }
    }

    @Test
    public void missingTaskAndIncompleteDownloadRejected() throws Exception {
        AuditExportTaskService tasks = newTasks(newAudit());
        try {
            try {
                tasks.get("AET-NOTFOUND");
                fail("missing task should throw");
            } catch (IllegalArgumentException e) {
                assertTrue(e.getMessage(), e.getMessage().contains("导出任务不存在"));
            }
            JSONArray arr = new JSONArray();
            JSONObject pending = new JSONObject();
            pending.put("id", "AET-PENDING1");
            pending.put("status", "PENDING");
            arr.add(pending);
            Files.write(taskPath, JSON.toJSONString(arr).getBytes(StandardCharsets.UTF_8));
            try {
                tasks.download("AET-PENDING1");
                fail("pending download should throw");
            } catch (IllegalArgumentException e) {
                assertTrue(e.getMessage(), e.getMessage().contains("尚未完成"));
            }
        } finally {
            tasks.shutdown();
        }
    }

    @Test
    public void keepsLatestTwentyTasks() throws Exception {
        AuditQueryService audit = newAudit();
        writeLoginEntries(5);
        AuditExportTaskService tasks = newTasks(audit);
        try {
            JSONArray seed = new JSONArray();
            for (int i = 0; i < 20; i++) {
                JSONObject t = new JSONObject();
                t.put("id", "AET-OLD" + i);
                t.put("status", "SUCCESS");
                t.put("operator", "seed");
                seed.add(t);
            }
            Files.write(taskPath, JSON.toJSONString(seed).getBytes(StandardCharsets.UTF_8));

            JSONObject created = tasks.create(new HashMap<String, String>(), "admin", true);
            JSONObject done = awaitDone(tasks, created.getString("id"));
            assertEquals("SUCCESS", done.getString("status"));

            List<JSONObject> list = tasks.list();
            assertEquals(AuditExportTaskService.MAX_TASKS, list.size());
            assertEquals(created.getString("id"), list.get(0).getString("id"));
            assertFalse("AET-OLD0".equals(list.get(list.size() - 1).getString("id")));
        } finally {
            tasks.shutdown();
        }
    }
}
