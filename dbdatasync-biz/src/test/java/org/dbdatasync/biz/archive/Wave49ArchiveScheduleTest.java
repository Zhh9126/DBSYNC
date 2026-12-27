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
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Wave49-A：数据归档定时化（ArchiveScheduleService 配置校验/持久化/执行结果回写 +
 * ArchiveScheduler 60 秒对账注册/注销/重建与定时触发归档）。
 */
public class Wave49ArchiveScheduleTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private File scheduleFile;

    private ArchiveScheduleService newSchedule() throws Exception {
        scheduleFile = new File(tmp.newFolder("cfg"), "archive-schedule.json");
        return new ArchiveScheduleService(scheduleFile.getAbsolutePath());
    }

    private static Map<String, String> params(String... kv) {
        Map<String, String> m = new HashMap<String, String>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            m.put(kv[i], kv[i + 1]);
        }
        return m;
    }

    /* ---------------- 配置服务 ---------------- */

    @Test
    public void defaultsWhenFileMissing() throws Exception {
        ArchiveScheduleService svc = newSchedule();
        JSONObject cfg = svc.load();
        assertFalse(cfg.getBooleanValue("enabled"));
        assertEquals("", cfg.getString("cron"));
        assertEquals(30, cfg.getIntValue("days"));
        assertEquals(90, cfg.getIntValue("keepDays"));
        assertFalse(cfg.containsKey("lastRunAt"));
    }

    @Test
    public void saveAndReloadSchedule() throws Exception {
        ArchiveScheduleService svc = newSchedule();
        JSONObject saved = svc.save(params("enabled", "true", "cron", "0 0 2 * * ?", "days", "7", "keepDays", "30"), true);
        assertTrue(saved.getBooleanValue("enabled"));
        assertEquals("0 0 2 * * ?", saved.getString("cron"));
        assertEquals(7, saved.getIntValue("days"));
        assertEquals(30, saved.getIntValue("keepDays"));

        JSONObject reloaded = svc.load();
        assertTrue(reloaded.getBooleanValue("enabled"));
        assertEquals("0 0 2 * * ?", reloaded.getString("cron"));
        assertEquals(7, reloaded.getIntValue("days"));
        assertEquals(30, reloaded.getIntValue("keepDays"));
    }

    @Test
    public void fiveFieldCronNormalizedWithSecondsPrefix() throws Exception {
        ArchiveScheduleService svc = newSchedule();
        JSONObject saved = svc.save(params("enabled", "true", "cron", "30 2 * * *"), true);
        assertEquals("0 30 2 * * *", saved.getString("cron"));
        assertEquals("0 30 2 * * *", ArchiveScheduleService.normalizeCron("30 2 * * *"));
        assertEquals("0 0 2 * * ?", ArchiveScheduleService.normalizeCron("0 0 2 * * ?"));
    }

    @Test
    public void invalidCronRejected() throws Exception {
        ArchiveScheduleService svc = newSchedule();
        for (String bad : new String[]{"bad cron", "0 0 2 * * ? * extra", "0 0 25 * * ?"}) {
            try {
                svc.save(params("enabled", "true", "cron", bad), true);
                fail("should reject cron=" + bad);
            } catch (IllegalArgumentException e) {
                assertTrue(e.getMessage(), e.getMessage().contains("cron"));
            }
        }
    }

    @Test
    public void enabledWithoutCronRejected() throws Exception {
        ArchiveScheduleService svc = newSchedule();
        try {
            svc.save(params("enabled", "true", "cron", "  "), true);
            fail("should require cron when enabled");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("cron"));
        }
    }

    @Test
    public void invalidDaysAndKeepDaysRejected() throws Exception {
        ArchiveScheduleService svc = newSchedule();
        for (String bad : new String[]{"0", "3651", "abc"}) {
            try {
                svc.save(params("days", bad), true);
                fail("should reject days=" + bad);
            } catch (IllegalArgumentException e) {
                assertTrue(e.getMessage(), e.getMessage().contains("归档天数"));
            }
        }
        try {
            svc.save(params("keepDays", "0"), true);
            fail("should reject keepDays=0");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("保留天数"));
        }
    }

    @Test
    public void readonlyRoleRejected() throws Exception {
        ArchiveScheduleService svc = newSchedule();
        try {
            svc.save(params("enabled", "true", "cron", "0 0 2 * * ?"), false);
            fail("viewer should not save schedule");
        } catch (SecurityException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("只读"));
        }
        assertFalse(svc.load().getBooleanValue("enabled"));
    }

    @Test
    public void recordRunUpdatesLastRunInfo() throws Exception {
        ArchiveScheduleService svc = newSchedule();
        svc.save(params("enabled", "true", "cron", "0 0 2 * * ?", "days", "10"), true);
        JSONObject result = new JSONObject();
        result.put("days", 10);
        result.put("archivedAt", "2026-12-27 23:00:00");
        JSONArray targets = new JSONArray();
        targets.add(target("operation-logs", 3));
        targets.add(target("etl-runs", 2));
        result.put("targets", targets);
        result.put("archivedAt", "2026-12-27 23:00:00");
        svc.recordRun(result);

        JSONObject cfg = svc.load();
        assertEquals("2026-12-27 23:00:00", cfg.getString("lastRunAt"));
        assertEquals(5, cfg.getIntValue("lastArchived"));
        assertEquals("operation-logs=3 / etl-runs=2", cfg.getString("lastSummary"));
        assertTrue(cfg.getBooleanValue("enabled"));
        assertEquals("0 0 2 * * ?", cfg.getString("cron"));
    }

    @Test
    public void corruptFileFallsBackToDefaults() throws Exception {
        ArchiveScheduleService svc = newSchedule();
        Files.write(scheduleFile.toPath(), "{not-json".getBytes(StandardCharsets.UTF_8));
        JSONObject cfg = svc.load();
        assertFalse(cfg.getBooleanValue("enabled"));
        assertEquals("", cfg.getString("cron"));
        assertEquals(30, cfg.getIntValue("days"));
        assertEquals(90, cfg.getIntValue("keepDays"));
    }

    /* ---------------- 调度器对账 ---------------- */

    @Test
    public void schedulerRegistersOnEnableUnregistersOnDisableAndRebuildsOnCronChange() throws Exception {
        ArchiveScheduleService schedule = newSchedule();
        FakeScheduled fake = new FakeScheduled();
        ArchiveScheduler scheduler = newScheduler(schedule, fake, newDataArchive());

        scheduler.reconcile();
        assertTrue(fake.started.isEmpty());

        schedule.save(params("enabled", "true", "cron", "0 0 2 * * ?", "days", "7"), true);
        scheduler.reconcile();
        assertEquals(1, fake.started.size());
        assertEquals(ArchiveScheduler.KEY, fake.started.get(0));
        assertEquals("0 0 2 * * ?", fake.crons.get(0));

        scheduler.reconcile();
        assertEquals(1, fake.started.size());

        schedule.save(params("enabled", "true", "cron", "0 0 5 * * ?"), true);
        scheduler.reconcile();
        assertEquals(2, fake.started.size());
        assertEquals(1, fake.stopped.size());
        assertEquals("0 0 5 * * ?", fake.crons.get(1));

        schedule.save(params("enabled", "false", "cron", "0 0 5 * * ?"), true);
        scheduler.reconcile();
        assertEquals(2, fake.stopped.size());
        assertEquals(ArchiveScheduler.KEY, fake.stopped.get(1));
    }

    @Test
    public void fiveFieldCronRegisteredNormalized() throws Exception {
        ArchiveScheduleService schedule = newSchedule();
        FakeScheduled fake = new FakeScheduled();
        ArchiveScheduler scheduler = newScheduler(schedule, fake, newDataArchive());
        schedule.save(params("enabled", "true", "cron", "30 2 * * *"), true);
        scheduler.reconcile();
        assertEquals(1, fake.started.size());
        assertEquals("0 30 2 * * *", fake.crons.get(0));
    }

    @Test
    public void scheduledJobArchivesOldEntriesAndRecordsRun() throws Exception {
        File dataDir = tmp.newFolder("data");
        File archiveDir = tmp.newFolder("archive");
        DataArchiveService dataService = new DataArchiveService(archiveDir.getAbsolutePath(), dataDir.getAbsolutePath());
        ArchiveScheduleService schedule = newSchedule();
        FakeScheduled fake = new FakeScheduled();
        ArchiveScheduler scheduler = newScheduler(schedule, fake, dataService);

        String old1 = timeDaysAgo(40);
        String old2 = timeDaysAgo(50);
        String recent = timeDaysAgo(1);
        String logs = "[{\"time\":\"" + old1 + "\",\"action\":\"old1\"},"
                + "{\"time\":\"" + old2 + "\",\"action\":\"old2\"},"
                + "{\"time\":\"" + recent + "\",\"action\":\"recent\"}]";
        Files.write(new File(dataDir, "operation-logs.json").toPath(), logs.getBytes(StandardCharsets.UTF_8));

        schedule.save(params("enabled", "true", "cron", "0 0 2 * * ?", "days", "30"), true);
        scheduler.reconcile();
        assertEquals(1, fake.jobs.size());
        fake.jobs.get(0).run();

        JSONObject cfg = schedule.load();
        assertNotNull(cfg.getString("lastRunAt"));
        assertEquals(2, cfg.getIntValue("lastArchived"));
        assertTrue(cfg.getString("lastSummary").contains("operation-logs=2"));

        String remain = new String(Files.readAllBytes(new File(dataDir, "operation-logs.json").toPath()),
                StandardCharsets.UTF_8);
        JSONArray arr = com.alibaba.fastjson2.JSON.parseArray(remain);
        assertEquals(1, arr.size());
        assertEquals("recent", arr.getJSONObject(0).getString("action"));
        File[] archived = archiveDir.listFiles((d, name) -> name.endsWith(".json"));
        assertNotNull(archived);
        assertEquals(1, archived.length);
    }

    /* ---------------- 工具与桩 ---------------- */

    private DataArchiveService newDataArchive() throws Exception {
        File dataDir = tmp.newFolder("empty-data");
        File archiveDir = tmp.newFolder("empty-archive");
        return new DataArchiveService(archiveDir.getAbsolutePath(), dataDir.getAbsolutePath());
    }

    private static JSONObject target(String key, int archived) {
        JSONObject t = new JSONObject();
        t.put("key", key);
        t.put("archived", archived);
        return t;
    }

    private static String timeDaysAgo(int days) {
        return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss")
                .format(new Date(System.currentTimeMillis() - days * 86400_000L));
    }

    private static ArchiveScheduler newScheduler(ArchiveScheduleService schedule, FakeScheduled fake,
                                                 DataArchiveService dataService) throws Exception {
        ArchiveScheduler scheduler = new ArchiveScheduler();
        setField(scheduler, "archiveScheduleService", schedule);
        setField(scheduler, "dataArchiveService", dataService);
        setField(scheduler, "scheduledTaskService", fake.proxy());
        setField(scheduler, "enabled", true);
        return scheduler;
    }

    private static void setField(Object target, String name, Object value) throws Exception {
        Field f = ArchiveScheduler.class.getDeclaredField(name);
        f.setAccessible(true);
        f.set(target, value);
    }

    private static final class FakeScheduled {
        final List<String> started = new ArrayList<String>();
        final List<String> crons = new ArrayList<String>();
        final List<ScheduledTaskJob> jobs = new ArrayList<ScheduledTaskJob>();
        final List<String> stopped = new ArrayList<String>();

        ScheduledTaskService proxy() {
            return (ScheduledTaskService) Proxy.newProxyInstance(ScheduledTaskService.class.getClassLoader(),
                    new Class<?>[]{ScheduledTaskService.class},
                    (p, m, a) -> {
                        if ("start".equals(m.getName()) && a.length == 3 && a[2] instanceof ScheduledTaskJob) {
                            started.add((String) a[0]);
                            crons.add((String) a[1]);
                            jobs.add((ScheduledTaskJob) a[2]);
                        } else if ("stop".equals(m.getName()) && a.length == 1) {
                            stopped.add((String) a[0]);
                        }
                        return null;
                    });
        }
    }
}
