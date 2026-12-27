package org.dbdatasync.biz.archive;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import org.dbdatasync.common.scheduled.ScheduledTaskJob;
import org.dbdatasync.common.scheduled.ScheduledTaskService;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * Wave50-B：归档执行历史（ArchiveHistoryService 手动/定时记录、倒序、100 条上限、损坏容错；
 * ArchiveScheduler 定时触发后写入 SCHEDULED 历史）。
 */
public class Wave50ArchiveHistoryTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    @Test
    public void recordAndListNewestFirst() throws Exception {
        ArchiveHistoryService history = newHistory();
        JSONObject first = archiveResult("2026-12-28 01:00:00", 30,
                target("operation-logs", 2, 10), target("etl-runs", 0, 5));
        JSONObject entry = history.record(first, "MANUAL", "admin");
        assertTrue(entry.getString("id").startsWith("AH-"));
        assertEquals("MANUAL", entry.getString("trigger"));
        assertEquals("admin", entry.getString("operator"));
        assertEquals("2026-12-28 01:00:00", entry.getString("at"));
        assertEquals(30, entry.getIntValue("days"));
        assertEquals(2, entry.getIntValue("archived"));
        assertEquals(15, entry.getIntValue("kept"));
        assertEquals(2, entry.getJSONArray("targets").size());

        history.record(archiveResult("2026-12-28 02:00:00", 7, target("operation-logs", 1, 20)), "SCHEDULED", "scheduler");

        List<JSONObject> list = history.list();
        assertEquals(2, list.size());
        assertEquals("SCHEDULED", list.get(0).getString("trigger"));
        assertEquals("2026-12-28 02:00:00", list.get(0).getString("at"));
        assertEquals(1, list.get(0).getIntValue("archived"));
        assertEquals("MANUAL", list.get(1).getString("trigger"));
        assertEquals("admin", list.get(1).getString("operator"));
    }

    @Test
    public void keepsOnlyLatestHundredEntries() throws Exception {
        ArchiveHistoryService history = newHistory();
        for (int i = 0; i < 105; i++) {
            history.record(archiveResult("2026-12-28 01:00:" + String.format("%02d", i % 60), 30), "MANUAL", "u" + i);
        }
        List<JSONObject> list = history.list();
        assertEquals(100, list.size());
        assertEquals("u104", list.get(0).getString("operator"));
        assertEquals("u5", list.get(99).getString("operator"));
    }

    @Test
    public void corruptFileTreatedAsEmptyAndOverwritten() throws Exception {
        File file = new File(tmp.newFolder("bad"), "archive-history.json");
        Files.write(file.toPath(), "{not-json".getBytes(StandardCharsets.UTF_8));
        ArchiveHistoryService history = new ArchiveHistoryService(file.getAbsolutePath());
        assertTrue(history.list().isEmpty());

        history.record(archiveResult("2026-12-28 01:00:00", 30, target("operation-logs", 3, 7)), "MANUAL", "admin");
        List<JSONObject> list = history.list();
        assertEquals(1, list.size());
        assertEquals(3, list.get(0).getIntValue("archived"));
    }

    @Test
    public void defaultTriggerAndNullResultTolerated() throws Exception {
        ArchiveHistoryService history = newHistory();
        JSONObject entry = history.record(null, null, null);
        assertEquals("MANUAL", entry.getString("trigger"));
        assertEquals("unknown", entry.getString("operator"));
        assertNotNull(entry.getString("at"));
        assertEquals(0, entry.getIntValue("days"));
        assertEquals(0, entry.getIntValue("archived"));
        assertEquals(0, entry.getJSONArray("targets").size());
    }

    @Test
    public void scheduledJobRecordsScheduledHistory() throws Exception {
        File dataDir = tmp.newFolder("sched-data");
        File archiveDir = tmp.newFolder("sched-archive");
        File cfgDir = tmp.newFolder("sched-cfg");
        DataArchiveService dataService = new DataArchiveService(archiveDir.getAbsolutePath(), dataDir.getAbsolutePath());
        ArchiveScheduleService schedule = new ArchiveScheduleService(
                new File(cfgDir, "archive-schedule.json").getAbsolutePath());
        ArchiveHistoryService history = new ArchiveHistoryService(
                new File(cfgDir, "archive-history.json").getAbsolutePath());
        FakeScheduled fake = new FakeScheduled();
        ArchiveScheduler scheduler = new ArchiveScheduler();
        setField(scheduler, "archiveScheduleService", schedule);
        setField(scheduler, "dataArchiveService", dataService);
        setField(scheduler, "archiveHistoryService", history);
        setField(scheduler, "scheduledTaskService", fake.proxy());
        setField(scheduler, "enabled", true);

        String old1 = timeDaysAgo(40);
        String old2 = timeDaysAgo(50);
        String recent = timeDaysAgo(1);
        String logs = "[{\"time\":\"" + old1 + "\",\"action\":\"old1\"},"
                + "{\"time\":\"" + old2 + "\",\"action\":\"old2\"},"
                + "{\"time\":\"" + recent + "\",\"action\":\"recent\"}]";
        Files.write(new File(dataDir, "operation-logs.json").toPath(), logs.getBytes(StandardCharsets.UTF_8));

        Map<String, String> params = new HashMap<String, String>();
        params.put("enabled", "true");
        params.put("cron", "0 0 2 * * ?");
        params.put("days", "30");
        schedule.save(params, true);
        scheduler.reconcile();
        assertEquals(1, fake.jobs.size());
        fake.jobs.get(0).run();

        List<JSONObject> list = history.list();
        assertEquals(1, list.size());
        JSONObject entry = list.get(0);
        assertEquals("SCHEDULED", entry.getString("trigger"));
        assertEquals("scheduler", entry.getString("operator"));
        assertEquals(30, entry.getIntValue("days"));
        assertEquals(2, entry.getIntValue("archived"));
        assertNotNull(entry.getString("at"));
    }

    /* ---------------- 工具与桩 ---------------- */

    private ArchiveHistoryService newHistory() throws Exception {
        File dir = tmp.newFolder();
        return new ArchiveHistoryService(new File(dir, "archive-history.json").getAbsolutePath());
    }

    private static JSONObject target(String key, int archived, int kept) {
        JSONObject t = new JSONObject();
        t.put("key", key);
        t.put("archived", archived);
        t.put("kept", kept);
        return t;
    }

    private static JSONObject archiveResult(String at, int days, JSONObject... targets) {
        JSONObject r = new JSONObject();
        r.put("archivedAt", at);
        r.put("days", days);
        JSONArray arr = new JSONArray();
        for (JSONObject t : targets) {
            arr.add(t);
        }
        r.put("targets", arr);
        return r;
    }

    private static String timeDaysAgo(int days) {
        return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss")
                .format(new Date(System.currentTimeMillis() - days * 86400_000L));
    }

    private static void setField(Object target, String name, Object value) throws Exception {
        Field f = ArchiveScheduler.class.getDeclaredField(name);
        f.setAccessible(true);
        f.set(target, value);
    }

    private static final class FakeScheduled {
        final List<ScheduledTaskJob> jobs = new ArrayList<ScheduledTaskJob>();

        ScheduledTaskService proxy() {
            return (ScheduledTaskService) Proxy.newProxyInstance(ScheduledTaskService.class.getClassLoader(),
                    new Class<?>[]{ScheduledTaskService.class},
                    (p, m, a) -> {
                        if ("start".equals(m.getName()) && a.length == 3 && a[2] instanceof ScheduledTaskJob) {
                            jobs.add((ScheduledTaskJob) a[2]);
                        }
                        return null;
                    });
        }
    }
}
