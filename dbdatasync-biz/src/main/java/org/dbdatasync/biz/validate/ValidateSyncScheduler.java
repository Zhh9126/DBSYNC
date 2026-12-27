package org.dbdatasync.biz.validate;

import org.dbdatasync.biz.ValidateSyncService;
import org.dbdatasync.biz.vo.ValidateSyncTaskVO;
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
 * 数据对比任务周期调度器（Wave44-A，对标 NineData 自动化周期对比）：
 * cronEnabled 且配置了 cron 的对比任务注册到平台定时任务服务（key 前缀 validate-sync-），
 * job 触发时调用 {@link ValidateSyncService#start(String)} 执行一轮对比。
 * <p>刷新机制采用 60 秒轮询对账（不引入保存事件，侵入最小）：
 * 对比任务清单与已注册 key/cron 差异，新增/变更则注册、删除/禁用则注销；启动时重建。</p>
 */
@Component
public class ValidateSyncScheduler {

    private static final String KEY_PREFIX = "validate-sync-";

    private static final long RECONCILE_INTERVAL_MS = 60000L;

    private final Logger logger = LoggerFactory.getLogger(getClass());

    /** 已注册 key -> cron */
    private final Map<String, String> scheduled = new ConcurrentHashMap<>();

    @Resource
    private ValidateSyncService validateSyncService;

    @Resource
    private ScheduledTaskService scheduledTaskService;

    @Value("${dbdatasync.validateSync.scheduler.enabled:true}")
    private boolean enabled = true;

    @PostConstruct
    public void init() {
        if (!enabled) {
            return;
        }
        try {
            reconcile();
            logger.info("Validate sync scheduler initialized, scheduled={}", scheduled.size());
        } catch (Exception e) {
            logger.warn("Validate sync scheduler init failed: {}", e.getMessage());
        }
    }

    /**
     * 60 秒轮询对账：任务清单中 cronEnabled 且 cron 非空的任务需注册；
     * 已注册但清单中不再期望的（删除/禁用/表达式清空）注销；cron 表达式变更则重建。
     */
    @Scheduled(fixedDelay = RECONCILE_INTERVAL_MS)
    public synchronized void reconcile() {
        if (!enabled) {
            return;
        }
        Map<String, String> expect = new HashMap<String, String>();
        try {
            for (ValidateSyncTaskVO task : validateSyncService.getAll()) {
                if (task == null || task.getId() == null || task.getId().trim().isEmpty()) {
                    continue;
                }
                if (task.isCronEnabled()
                        && task.getCron() != null && !task.getCron().trim().isEmpty()) {
                    expect.put(KEY_PREFIX + task.getId().trim(), task.getCron().trim());
                }
            }
        } catch (Exception e) {
            logger.warn("Validate sync scheduler reconcile failed: {}", e.getMessage());
            return;
        }
        for (String key : scheduled.keySet()) {
            if (!expect.containsKey(key)) {
                unregister(key);
            }
        }
        for (Map.Entry<String, String> entry : expect.entrySet()) {
            String key = entry.getKey();
            String oldCron = scheduled.get(key);
            if (oldCron == null) {
                register(key, entry.getValue());
            } else if (!oldCron.equals(entry.getValue())) {
                unregister(key);
                register(key, entry.getValue());
            }
        }
    }

    private void register(String key, String cron) {
        String id = key.substring(KEY_PREFIX.length());
        try {
            scheduledTaskService.start(key, cron, () -> {
                try {
                    validateSyncService.start(id);
                } catch (Exception e) {
                    logger.warn("Validate sync task {} scheduled run skipped: {}", id, e.getMessage());
                }
            });
            scheduled.put(key, cron);
            logger.info("Validate sync task {} scheduled with cron {}", id, cron);
        } catch (Exception e) {
            logger.warn("Validate sync task {} schedule failed, cron={}: {}", id, cron, e.getMessage());
        }
    }

    private void unregister(String key) {
        scheduled.remove(key);
        try {
            scheduledTaskService.stop(key);
        } catch (Exception e) {
            logger.warn("Validate sync task {} stop failed: {}", key, e.getMessage());
        }
    }
}
