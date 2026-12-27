package org.dbdatasync.biz.archive;

import com.alibaba.fastjson2.JSONObject;
import org.dbdatasync.common.scheduled.ScheduledTaskService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import javax.annotation.PostConstruct;
import javax.annotation.Resource;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 数据归档周期调度器（Wave49-A，对标 NineData 定时归档）：
 * 读取 {@link ArchiveScheduleService} 的配置，enabled=true 且 cron 非空时把
 * 自动归档任务（固定 key {@code data-archive-auto}）注册到平台定时任务服务，
 * job 触发时按当前配置的 days 调用 {@link DataArchiveService#archive} 并回写执行结果。
 * <p>刷新机制与 ValidateSyncScheduler 一致：60 秒轮询对账（新启用注册、禁用/清空注销、
 * cron 变更重建），启动时重建；cron 非法仅告警不注册。</p>
 */
@Component
public class ArchiveScheduler {

    /** 平台定时任务 key（固定单任务）。 */
    public static final String KEY = "data-archive-auto";

    private static final long RECONCILE_INTERVAL_MS = 60000L;

    private final Logger logger = LoggerFactory.getLogger(getClass());

    /** 已注册 key -> 规范化 cron。 */
    private final Map<String, String> scheduled = new ConcurrentHashMap<>();

    @Resource
    private ArchiveScheduleService archiveScheduleService;

    @Resource
    private DataArchiveService dataArchiveService;

    /** Wave50-B：归档执行历史（可选注入，未注入时跳过历史记录）。 */
    @Resource
    private ArchiveHistoryService archiveHistoryService;

    @Resource
    private ScheduledTaskService scheduledTaskService;

    @Value("${dbdatasync.archive.scheduler.enabled:true}")
    private boolean enabled = true;

    @PostConstruct
    public void init() {
        if (!enabled) {
            return;
        }
        try {
            reconcile();
            logger.info("Archive scheduler initialized, scheduled={}", scheduled.size());
        } catch (Exception e) {
            logger.warn("Archive scheduler init failed: {}", e.getMessage());
        }
    }

    /**
     * 60 秒轮询对账：配置启用且 cron 合法时注册（cron 变更则重建），否则注销。
     */
    @Scheduled(fixedDelay = RECONCILE_INTERVAL_MS)
    public synchronized void reconcile() {
        if (!enabled) {
            return;
        }
        JSONObject cfg;
        try {
            cfg = archiveScheduleService.load();
        } catch (Exception e) {
            logger.warn("Archive scheduler load failed: {}", e.getMessage());
            return;
        }
        String expect = null;
        if (cfg != null && cfg.getBooleanValue("enabled")) {
            String rawCron = cfg.getString("cron");
            if (rawCron != null && !rawCron.trim().isEmpty()) {
                try {
                    expect = ArchiveScheduleService.normalizeCron(rawCron);
                } catch (Exception e) {
                    logger.warn("Archive scheduler invalid cron skipped: {}", e.getMessage());
                }
            }
        }
        String current = scheduled.get(KEY);
        if (expect == null) {
            if (current != null) {
                unregister();
            }
            return;
        }
        if (expect.equals(current)) {
            return;
        }
        if (current != null) {
            unregister();
        }
        register(expect);
    }

    private void register(String cron) {
        try {
            scheduledTaskService.start(KEY, cron, () -> {
                try {
                    JSONObject cfg = archiveScheduleService.load();
                    Map<String, String> params = new HashMap<String, String>();
                    params.put("days", String.valueOf(cfg.getIntValue("days")));
                    JSONObject result = dataArchiveService.archive(params, true);
                    archiveScheduleService.recordRun(result);
                    if (archiveHistoryService != null) {
                        archiveHistoryService.record(result, "SCHEDULED", "scheduler");
                    }
                } catch (Exception e) {
                    logger.warn("Scheduled archive run skipped: {}", e.getMessage());
                }
            });
            scheduled.put(KEY, cron);
            logger.info("Data archive scheduled with cron {}", cron);
        } catch (Exception e) {
            logger.warn("Data archive schedule failed, cron={}: {}", cron, e.getMessage());
        }
    }

    private void unregister() {
        scheduled.remove(KEY);
        try {
            scheduledTaskService.stop(KEY);
        } catch (Exception e) {
            logger.warn("Data archive schedule stop failed: {}", e.getMessage());
        }
    }
}
