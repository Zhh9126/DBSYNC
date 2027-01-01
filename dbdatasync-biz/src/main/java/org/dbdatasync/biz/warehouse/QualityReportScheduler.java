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
import java.util.LinkedHashMap;

/**
 * Wave208：数仓质量规则定时执行（方向 D 收尾——无人值守质量轮询）。
 *
 * <p>fixedDelay 可配 warehouse.quality.fixedDelayMs（默认 30 分钟）；开关
 * warehouse.quality.enabled（默认 true）；绑定清单为空时静默跳过（空跑无害）；
 * 单轮异常仅记日志不中断后续轮次（外部依赖中断期观察面语义）。</p>
 *
 * @author DBDataSync
 * @version 2.1.8
 * @date 2027-01-01
 */
@Component("qualityReportScheduler")
public class QualityReportScheduler {

    private final Logger logger = LoggerFactory.getLogger(getClass());

    @Value("${warehouse.quality.enabled:true}")
    private boolean enabled;

    @Resource
    private QualityRuleBindingService qualityRuleBindingService;

    @Resource
    private QualityReportService qualityReportService;

    /**
     * 定时质量轮询：initialDelay 2 分钟（等服务与目录就绪），fixedDelay 默认 30 分钟。
     */
    @Scheduled(initialDelay = 120_000L, fixedDelayString = "${warehouse.quality.fixedDelayMs:1800000}")
    public void runQualityRound() {
        if (!enabled) {
            return;
        }
        try {
            JSONObject list = qualityRuleBindingService.list(new LinkedHashMap<String, String>());
            int total = list == null ? 0 : (list.getIntValue("total") == 0 ? 0 : list.getIntValue("total"));
            if (total == 0) {
                logger.info("质量轮询跳过（未配置质量绑定）");
                return;
            }
            JSONObject round = qualityReportService.runAll();
            logger.info("质量轮询完成: 模型 {} 个 · 检查 {} 条 · 通过 {} · 失败 {} · allPass={}",
                    round.get("modelCount"), round.get("checkCount"),
                    round.get("passCount"), round.get("failCount"), round.get("allPass"));
        } catch (Exception e) {
            logger.warn("质量轮询异常（不影响下轮）: {}", e.getMessage());
        }
    }
}
