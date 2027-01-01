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
 * Wave223：SQL 建模调度定时触发（参照 Wave219 追踪定时采集——无人值守模型 DAG 执行）。
 *
 * <p>tick 固定间隔（可配 warehouse.sqlmodel.tickMs，默认 60 秒）唤醒；实际调度周期由
 * warehouse-sql-schedule.json 的 intervalMinutes 决定（isRunDue 到期判定——改周期无需重启）；
 * 开关 warehouse.sqlmodel.enabled（默认 true）；配置停用 / 未到期 / 无模型时静默跳过；
 * 单轮异常仅记日志不中断后续轮次（外部依赖中断期观察面语义）。</p>
 *
 * @author DBDataSync
 * @version 2.2.2
 * @date 2027-01-02
 */
@Component("sqlModelScheduleScheduler")
public class SqlModelScheduleScheduler {

    private final Logger logger = LoggerFactory.getLogger(getClass());

    @Value("${warehouse.sqlmodel.enabled:true}")
    private boolean enabled;

    @Resource
    private SqlModelScheduleService sqlModelScheduleService;

    /**
     * 定时调度 tick：initialDelay 120 秒（等服务与目录就绪），fixedDelay 默认 60 秒。
     */
    @Scheduled(initialDelay = 120_000L, fixedDelayString = "${warehouse.sqlmodel.tickMs:60000}")
    public void pollTick() {
        if (!enabled) {
            return;
        }
        try {
            JSONObject result = sqlModelScheduleService.pollTick(System.currentTimeMillis());
            if (result != null && result.getBooleanValue("executed")) {
                logger.info("SQL 建模调度执行完成: 第 {} 轮 · {}", result.get("roundNo"), result.getString("summaryLine"));
            }
        } catch (Exception e) {
            logger.warn("SQL 建模调度异常（不影响下轮）: {}", e.getMessage());
        }
    }
}
