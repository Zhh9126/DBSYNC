package org.dbdatasync.biz.etl;

import com.alibaba.fastjson2.JSONObject;
import org.dbdatasync.common.scheduled.ScheduledTaskService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import javax.annotation.PostConstruct;
import javax.annotation.Resource;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * ETL 管道定时调度器（Wave35）：启用且配置了 cron 的管道注册到平台定时任务服务，
 * 保存/删除后即时刷新，启动时按持久化定义重建。
 */
@Component
public class EtlPipelineScheduler {

    private static final String KEY_PREFIX = "etl-pipeline-";
    private final Logger logger = LoggerFactory.getLogger(getClass());
    private final Set<String> scheduled = ConcurrentHashMap.newKeySet();

    @Resource
    private EtlPipelineService etlPipelineService;

    @Resource
    private ScheduledTaskService scheduledTaskService;

    @Value("${dbdatasync.etlPipeline.scheduler.enabled:true}")
    private boolean enabled;

    @PostConstruct
    public void init() {
        if (!enabled) {
            return;
        }
        try {
            for (JSONObject pipeline : etlPipelineService.list()) {
                refreshOne(pipeline.getString("id"));
            }
            logger.info("ETL pipeline scheduler initialized, scheduled={}", scheduled.size());
        } catch (Exception e) {
            logger.warn("ETL pipeline scheduler init failed: {}", e.getMessage());
        }
    }

    @EventListener
    public void onChanged(EtlPipelineChangedEvent event) {
        if (!enabled || event == null) {
            return;
        }
        refreshOne(event.getPipelineId());
    }

    public synchronized void refreshOne(String pipelineId) {
        if (pipelineId == null || pipelineId.trim().isEmpty()) {
            return;
        }
        String id = pipelineId.trim();
        String key = KEY_PREFIX + id;
        if (scheduled.remove(key)) {
            scheduledTaskService.stop(key);
        }
        JSONObject pipeline = etlPipelineService.find(id);
        if (pipeline == null) {
            return;
        }
        boolean cronEnabled = pipeline.getBooleanValue("enabled")
                && pipeline.getString("cron") != null && !pipeline.getString("cron").trim().isEmpty();
        if (!cronEnabled) {
            return;
        }
        try {
            scheduledTaskService.start(key, pipeline.getString("cron"), () -> {
                try {
                    etlPipelineService.runScheduled(id);
                } catch (Exception e) {
                    logger.warn("ETL pipeline {} scheduled run skipped: {}", id, e.getMessage());
                }
            });
            scheduled.add(key);
            logger.info("ETL pipeline {} scheduled with cron {}", id, pipeline.getString("cron"));
        } catch (Exception e) {
            logger.warn("ETL pipeline {} schedule failed: {}", id, e.getMessage());
        }
    }
}
