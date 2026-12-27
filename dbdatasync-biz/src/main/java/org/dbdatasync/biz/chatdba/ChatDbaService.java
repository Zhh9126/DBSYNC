package org.dbdatasync.biz.chatdba;

import com.alibaba.fastjson2.JSONObject;
import org.dbdatasync.biz.catalog.DataCatalogService;
import org.dbdatasync.biz.sqloptimize.SqlOptimizeService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import javax.annotation.Resource;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 智能诊断问答（Wave44-A，对标 NineData ChatDBA 的本地规则版）：
 * 自然语言提问 → 关键词意图匹配 → 聚合平台既有服务 → 结构化答案。
 * 无外部 LLM；依赖异常不外抛，降级为“数据暂不可用”。
 */
@Component("chatDbaService")
public class ChatDbaService {

    private static final Pattern SELECT_SQL = Pattern.compile("(?i)select\\b[^;]+");

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final Logger logger = LoggerFactory.getLogger(getClass());

    @Resource
    private DataCatalogService dataCatalogService;

    @Resource
    private SqlOptimizeService sqlOptimizeService;

    /** 问答入口：空问题抛 IllegalArgumentException，其余依赖异常内部降级不外抛。 */
    public JSONObject ask(String question) {
        if (question == null || question.trim().isEmpty()) {
            throw new IllegalArgumentException("请输入问题");
        }
        JSONObject out = new JSONObject();
        out.put("question", question);
        out.put("answeredAt", TIME.format(LocalDateTime.now()));
        String text = question.toLowerCase();
        if (containsAny(text, "任务", "同步状态", "运行")) {
            out.put("intent", "TASK_STATUS");
            answerTaskStatus(out);
        } else if (containsAny(text, "慢", "优化", "sql")) {
            out.put("intent", "SQL_OPTIMIZE");
            answerSqlOptimize(out, question);
        } else if (containsAny(text, "资产", "数据源", "血缘")) {
            out.put("intent", "ASSET");
            answerAsset(out);
        } else {
            out.put("intent", "UNKNOWN");
            out.put("answer", "暂未理解该问题，当前支持：1) 平台同步任务状态（如“当前任务运行情况”）；"
                    + "2) SQL 优化建议（粘贴 SELECT 语句）；3) 数据资产情况（数据源 / 血缘）。");
            out.put("data", null);
            out.put("answered", false);
        }
        return out;
    }

    /** 意图一：任务/同步状态 → catalog.summary() 计数模板。 */
    private void answerTaskStatus(JSONObject out) {
        try {
            JSONObject summary = dataCatalogService.summary();
            String lastSyncAt = summary.getString("lastSyncAt");
            out.put("answer", "当前共 " + summary.getIntValue("mappingCount") + " 个同步任务，运行中 "
                    + summary.getIntValue("runningCount") + "，失败 " + summary.getIntValue("failedCount")
                    + "；最近同步时间 " + (lastSyncAt == null || lastSyncAt.isEmpty() ? "暂无" : lastSyncAt));
            out.put("data", summary);
            out.put("answered", true);
        } catch (Exception e) {
            unavailable(out, e);
        }
    }

    /** 意图二：慢/优化/sql → 提取首个 SELECT 语句走规则审查。 */
    private void answerSqlOptimize(JSONObject out, String question) {
        Matcher matcher = SELECT_SQL.matcher(question);
        if (!matcher.find()) {
            out.put("answer", "未在问题中识别到 SELECT 语句，请粘贴 SELECT 语句后再试。");
            out.put("data", null);
            out.put("answered", false);
            return;
        }
        try {
            JSONObject result = sqlOptimizeService.suggest(matcher.group().trim());
            JSONObject summary = result.getJSONObject("summary");
            int total = summary == null ? 0 : summary.getIntValue("total");
            out.put("answer", "SQL 优化建议如下，共 " + total + " 条");
            out.put("data", result);
            out.put("answered", true);
        } catch (Exception e) {
            unavailable(out, e);
        }
    }

    /** 意图三：资产/数据源/血缘 → summary 概况 + 引导至资产目录页。 */
    private void answerAsset(JSONObject out) {
        try {
            JSONObject summary = dataCatalogService.summary();
            out.put("answer", "平台资产概况：同步任务 " + summary.getIntValue("mappingCount")
                    + " 个、对比任务 " + summary.getIntValue("compareCount")
                    + " 个、ETL 管道 " + summary.getIntValue("etlCount")
                    + " 个；详情请前往「数据资产」目录页查看。");
            out.put("data", summary);
            out.put("answered", true);
        } catch (Exception e) {
            unavailable(out, e);
        }
    }

    /** 依赖异常降级：answered=false，原因并入 answer。 */
    private void unavailable(JSONObject out, Exception e) {
        String reason = e.getMessage();
        if (reason == null || reason.trim().isEmpty()) {
            reason = e.getClass().getSimpleName();
        }
        out.put("answer", "数据暂不可用：" + reason);
        out.put("data", null);
        out.put("answered", false);
        logger.warn("chat-dba dependency failure: {}", reason);
    }

    private boolean containsAny(String text, String... keys) {
        for (String key : keys) {
            if (text.contains(key)) {
                return true;
            }
        }
        return false;
    }
}
