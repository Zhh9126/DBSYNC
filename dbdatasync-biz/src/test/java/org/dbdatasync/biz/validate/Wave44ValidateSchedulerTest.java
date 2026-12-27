package org.dbdatasync.biz.validate;

import org.dbdatasync.biz.ValidateSyncService;
import org.dbdatasync.biz.vo.ValidateSyncTaskVO;
import org.dbdatasync.common.scheduled.ScheduledTaskJob;
import org.dbdatasync.common.scheduled.ScheduledTaskService;
import org.junit.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;

/**
 * Wave44-A：对比任务周期调度（60s 对账注册/注销/变更重建）。
 */
public class Wave44ValidateSchedulerTest {

    @Test
    public void registersTasksWithCronAndCronEnabled() throws Exception {
        FakeTasks tasks = new FakeTasks();
        tasks.add(task("T1", "0 0 2 * * ?", true));
        tasks.add(task("T2", "0 0 3 * * ?", false)); // 开关关闭
        tasks.add(task("T3", null, true));            // 无表达式
        FakeScheduler scheduler = new FakeScheduler(tasks);
        scheduler.reconcile();
        assertEquals(1, scheduler.started.size());
        assertEquals("validate-sync-T1", scheduler.started.get(0));
        assertEquals("0 0 2 * * ?", scheduler.crons.get(0));
        assertNotNull(scheduler.jobs.get(0));
    }

    @Test
    public void jobTriggerStartsValidateTask() throws Exception {
        FakeTasks tasks = new FakeTasks();
        tasks.add(task("T1", "0 0 2 * * ?", true));
        FakeScheduler scheduler = new FakeScheduler(tasks);
        scheduler.reconcile();
        assertEquals(0, tasks.startedCount.get());
        scheduler.jobs.get(0).run();
        assertEquals(1, tasks.startedCount.get());
    }

    @Test
    public void removedOrDisabledTaskIsUnregistered() throws Exception {
        FakeTasks tasks = new FakeTasks();
        tasks.add(task("T1", "0 0 2 * * ?", true));
        FakeScheduler scheduler = new FakeScheduler(tasks);
        scheduler.reconcile();
        assertEquals(1, scheduler.started.size());
        // 任务被禁用 → 下一轮对账注销
        tasks.list.clear();
        tasks.add(task("T1", "0 0 2 * * ?", false));
        scheduler.reconcile();
        assertEquals(1, scheduler.stopped.size());
        assertEquals("validate-sync-T1", scheduler.stopped.get(0));
        assertEquals(1, scheduler.started.size());
    }

    @Test
    public void cronChangeRebuildsRegistration() throws Exception {
        FakeTasks tasks = new FakeTasks();
        tasks.add(task("T1", "0 0 2 * * ?", true));
        FakeScheduler scheduler = new FakeScheduler(tasks);
        scheduler.reconcile();
        tasks.list.clear();
        tasks.add(task("T1", "0 0 5 * * ?", true));
        scheduler.reconcile();
        assertEquals(2, scheduler.started.size());
        assertEquals(1, scheduler.stopped.size());
        assertEquals("0 0 5 * * ?", scheduler.crons.get(1));
    }

    /* ---------------- 桩与工具 ---------------- */

    private static ValidateSyncTaskVO task(String id, String cron, boolean enabled) {
        ValidateSyncTaskVO vo = new ValidateSyncTaskVO(null, null);
        vo.setId(id);
        vo.setCron(cron);
        vo.setCronEnabled(enabled);
        return vo;
    }

    private static final class FakeTasks {
        final List<ValidateSyncTaskVO> list = new ArrayList<>();
        final AtomicInteger startedCount = new AtomicInteger();

        void add(ValidateSyncTaskVO t) {
            list.add(t);
        }

        ValidateSyncService proxy() {
            return (ValidateSyncService) Proxy.newProxyInstance(ValidateSyncService.class.getClassLoader(),
                    new Class<?>[]{ValidateSyncService.class},
                    (p, m, a) -> {
                        if ("getAll".equals(m.getName())) {
                            return new ArrayList<>(list);
                        }
                        if ("start".equals(m.getName())) {
                            startedCount.incrementAndGet();
                            return "对比任务已启动";
                        }
                        return null;
                    });
        }
    }

    private static final class FakeScheduler {
        final List<String> started = new ArrayList<>();
        final List<String> crons = new ArrayList<>();
        final List<ScheduledTaskJob> jobs = new ArrayList<>();
        final List<String> stopped = new ArrayList<>();
        private final ValidateSyncScheduler target = new ValidateSyncScheduler();

        FakeScheduler(FakeTasks tasks) throws Exception {
            set("validateSyncService", tasks.proxy());
            set("scheduledTaskService", (ScheduledTaskService) Proxy.newProxyInstance(
                    ScheduledTaskService.class.getClassLoader(), new Class<?>[]{ScheduledTaskService.class},
                    (p, m, a) -> {
                        if ("start".equals(m.getName()) && a.length == 3 && a[2] instanceof ScheduledTaskJob) {
                            started.add((String) a[0]);
                            crons.add((String) a[1]);
                            jobs.add((ScheduledTaskJob) a[2]);
                        } else if ("stop".equals(m.getName())) {
                            stopped.add((String) a[0]);
                        }
                        return null;
                    }));
            Field f = ValidateSyncScheduler.class.getDeclaredField("enabled");
            f.setAccessible(true);
            f.setBoolean(target, true);
        }

        void set(String field, Object value) throws Exception {
            Field f = ValidateSyncScheduler.class.getDeclaredField(field);
            f.setAccessible(true);
            f.set(target, value);
        }

        void reconcile() {
            target.reconcile();
        }

        int restartedCount() {
            return started.size();
        }
    }
}
