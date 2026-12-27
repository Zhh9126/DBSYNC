package org.dbdatasync.biz.archive;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * {@link DataArchiveService} 数据归档单测（Wave48-B，纯逻辑，无 Spring 上下文）。
 *
 * @author DBDataSync
 * @version 2.1.4
 * @date 2026-12-27
 */
public class Wave48ArchiveTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private File dataDir;
    private File archiveDir;

    private DataArchiveService newService() throws Exception {
        dataDir = tmp.newFolder("data");
        archiveDir = tmp.newFolder("archive");
        return new DataArchiveService(archiveDir.getAbsolutePath(), dataDir.getAbsolutePath());
    }

    private static String timeDaysAgo(int days) {
        return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss")
                .format(new Date(System.currentTimeMillis() - days * 86400_000L));
    }

    private static String timeNow() {
        return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(new Date());
    }

    private static Map<String, String> params(String days) {
        Map<String, String> params = new HashMap<>();
        params.put("days", days);
        return params;
    }

    private static void writeJson(File file, String json) throws Exception {
        Files.write(file.toPath(), json.getBytes(StandardCharsets.UTF_8));
    }

    private static JSONArray readJsonArray(File file) throws Exception {
        return JSON.parseArray(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8));
    }

    private static File[] jsonFiles(File dir) {
        File[] files = dir.listFiles((d, name) -> name.endsWith(".json"));
        return files == null ? new File[0] : files;
    }

    private static JSONObject targetOf(JSONArray targets, String key) {
        for (int i = 0; i < targets.size(); i++) {
            JSONObject t = targets.getJSONObject(i);
            if (key.equals(t.getString("key"))) {
                return t;
            }
        }
        return null;
    }

    @Test
    public void archiveMovesExpiredEntriesToArchiveFile() throws Exception {
        DataArchiveService service = newService();
        File main = new File(dataDir, "etl-pipeline-runs.json");
        writeJson(main, "[{\"id\":\"r1\",\"startedAt\":\"" + timeDaysAgo(40) + "\"},"
                + "{\"id\":\"r2\",\"startedAt\":\"" + timeDaysAgo(45) + "\"},"
                + "{\"id\":\"r3\",\"startedAt\":\"" + timeNow() + "\"}]");

        JSONObject result = service.archive(params("30"), true);

        assertEquals(30, result.getIntValue("days"));
        assertNotNull(result.getString("archivedAt"));
        JSONArray targets = result.getJSONArray("targets");
        assertEquals(4, targets.size());
        JSONObject etlRuns = targetOf(targets, "etl-runs");
        assertNotNull(etlRuns);
        assertEquals(2, etlRuns.getIntValue("archived"));
        assertEquals(1, etlRuns.getIntValue("kept"));

        // 主文件剩 1 条新记录
        JSONArray rest = readJsonArray(main);
        assertEquals(1, rest.size());
        assertEquals("r3", rest.getJSONObject(0).getString("id"));

        // 归档文件含 2 条旧记录
        File[] archives = jsonFiles(archiveDir);
        assertEquals(1, archives.length);
        assertTrue(archives[0].getName().startsWith("etl-runs-"));
        assertTrue(archives[0].getName().endsWith(".json"));
        assertEquals(2, readJsonArray(archives[0]).size());

        // 其余目标文件不存在 → 容错跳过
        JSONObject missing = targetOf(targets, "operation-logs");
        assertNotNull(missing);
        assertEquals(0, missing.getIntValue("archived"));
        assertTrue(missing.getString("note").contains("文件不存在"));
    }

    @Test
    public void listArchivesContainsArchivedFileSortedDesc() throws Exception {
        DataArchiveService service = newService();

        // 第一批：etl-notices 归档文件 mtime 置为 10 天前
        File notices = new File(dataDir, "etl-notices.json");
        writeJson(notices, "[{\"id\":\"n1\",\"time\":\"" + timeDaysAgo(60) + "\"}]");
        service.archive(params("30"), true);
        File[] first = jsonFiles(archiveDir);
        assertEquals(1, first.length);
        first[0].setLastModified(System.currentTimeMillis() - 10 * 86400_000L);

        // 第二批：operation-logs 当前归档（mtime 最新）
        File logs = new File(dataDir, "operation-logs.json");
        writeJson(logs, "[{\"id\":\"o1\",\"time\":\"" + timeDaysAgo(50) + "\"},"
                + "{\"id\":\"o2\",\"time\":\"" + timeDaysAgo(70) + "\"}]");
        service.archive(params("30"), true);

        List<JSONObject> list = service.listArchives();
        assertEquals(2, list.size());
        // 降序：最新 mtime 在前
        for (int i = 1; i < list.size(); i++) {
            assertTrue(list.get(i - 1).getLongValue("lastModifiedMillis")
                    >= list.get(i).getLongValue("lastModifiedMillis"));
        }
        // 最新的是第二批（operation-logs，2 条）
        JSONObject top = list.get(0);
        assertTrue(top.getString("file").startsWith("operation-logs-"));
        assertEquals("operation-logs", top.getString("key"));
        assertEquals(2, top.getIntValue("count"));
        assertTrue(top.getLongValue("size") > 0);
        // 第二个是第一批（etl-notices，1 条）
        JSONObject second = list.get(1);
        assertTrue(second.getString("file").startsWith("etl-notices-"));
        assertEquals(1, second.getIntValue("count"));
    }

    @Test
    public void cleanArchivesDeletesExpiredFilesByMtime() throws Exception {
        DataArchiveService service = newService();
        long now = System.currentTimeMillis();
        File old1 = new File(archiveDir, "etl-runs-20200101000000.json");
        File old2 = new File(archiveDir, "operation-logs-20200101000001.json");
        File recent = new File(archiveDir, "slow-sql-governance-20261227000000.json");
        writeJson(old1, "[]");
        writeJson(old2, "[]");
        writeJson(recent, "[]");
        old1.setLastModified(now - 100 * 86400_000L);
        old2.setLastModified(now - 200 * 86400_000L);
        recent.setLastModified(now);

        JSONObject result = service.cleanArchives(90, true);

        assertEquals(2, result.getIntValue("deleted"));
        assertEquals(90, result.getIntValue("keepDays"));
        assertFalse(old1.exists());
        assertFalse(old2.exists());
        assertTrue(recent.exists());

        // keepDays 非法
        try {
            service.cleanArchives(0, true);
            fail("expected IllegalArgumentException");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().contains("保留天数"));
        }
    }

    @Test
    public void invalidDaysAndReadOnlyRejected() throws Exception {
        DataArchiveService service = newService();
        for (String bad : new String[]{"0", "4000", "abc", "-5"}) {
            try {
                service.archive(params(bad), true);
                fail("expected IllegalArgumentException for days=" + bad);
            } catch (IllegalArgumentException expected) {
                assertTrue(expected.getMessage().contains("归档天数"));
            }
        }
        // days 缺省 → 默认 30（空参数可用）
        JSONObject defaulted = service.archive(new HashMap<String, String>(), true);
        assertEquals(30, defaulted.getIntValue("days"));
        // 只读角色
        try {
            service.archive(params("30"), false);
            fail("expected SecurityException");
        } catch (SecurityException expected) {
            assertTrue(expected.getMessage().contains("只读"));
        }
        try {
            service.cleanArchives(90, false);
            fail("expected SecurityException");
        } catch (SecurityException expected) {
            assertTrue(expected.getMessage().contains("只读"));
        }
    }

    @Test
    public void unparsableTimeEntriesKeptInMainFile() throws Exception {
        DataArchiveService service = newService();
        File main = new File(dataDir, "etl-notices.json");
        writeJson(main, "[{\"id\":\"n1\",\"time\":\"not-a-date\"},"
                + "{\"id\":\"n2\",\"time\":\"" + timeDaysAgo(60) + "\"},"
                + "{\"id\":\"n3\",\"time\":\"" + timeNow() + "\"}]");

        JSONObject result = service.archive(params("40"), true);

        JSONObject notices = targetOf(result.getJSONArray("targets"), "etl-notices");
        assertNotNull(notices);
        assertEquals(1, notices.getIntValue("archived"));
        assertEquals(2, notices.getIntValue("kept"));
        assertTrue(notices.getString("note").contains("时间非法"));
        // 解析失败条目保留主文件
        JSONArray rest = readJsonArray(main);
        assertEquals(2, rest.size());
        assertEquals("n1", rest.getJSONObject(0).getString("id"));
        assertEquals("n3", rest.getJSONObject(1).getString("id"));
        // 归档文件只含 n2
        File[] archives = jsonFiles(archiveDir);
        assertEquals(1, archives.length);
        JSONArray archived = readJsonArray(archives[0]);
        assertEquals(1, archived.size());
        assertEquals("n2", archived.getJSONObject(0).getString("id"));
    }
}
