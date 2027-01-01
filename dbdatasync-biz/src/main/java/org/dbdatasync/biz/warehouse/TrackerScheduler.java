/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.biz.warehouse;

import com.alibaba.fastjson2.JSONObject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import javax.annotation.Resource;

/**
 * Wave219：表数据追踪定时采集（参照 Wave208 质量报告轮询——无人值守追踪轮询）。
 *
 * <p>tick 固定间隔（可配 warehouse.tracker.tickMs，默认 60 秒）唤醒；实际轮询周期由
 * warehouse-tracker-schedule.json 的 intervalMinutes 决定（isPollDue 到期判定——改周期无需重启）；
 * 开关 warehouse.tracker.enabled（默认 true）；配置停用 / 未到期 / 无追踪目标时静默跳过；
 * 单轮异常仅记日志不中断后续轮次（外部依赖中断期观察面语义）。</p>
 *
 * @author DBDataSync
 * @version 2.2.1
 * @date 2027-01-02
 */
@Component("trackerScheduler")
public class TrackerScheduler {

    private final Logger logger = LoggerFactory.getLogger(getClass());

    @Value("${warehouse.tracker.enabled:true}")
    private boolean enabled;

    @Resource
    private TrackerService trackerService;

    /**
     * 定时轮询 tick：initialDelay 90 秒（等服务与目录就绪），fixedDelay 默认 60 秒。
     */
    @Scheduled(initialDelay = 90_000L, fixedDelayString = "${warehouse.tracker.tickMs:60000}")
    public void pollTick() {
        if (!enabled) {
            return;
        }
        try {
            JSONObject result = trackerService.pollTick(System.currentTimeMillis());
            if (result != null && result.getBooleanValue("executed")) {
                logger.info("追踪定时采集完成: 第 {} 轮 · {}", result.get("roundNo"), result.getString("summaryLine"));
            }
        } catch (Exception e) {
            logger.warn("追踪定时采集异常（不影响下轮）: {}", e.getMessage());
        }
    }
}
