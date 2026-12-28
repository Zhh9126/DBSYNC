package org.dbdatasync.biz.chatdba;

import com.alibaba.fastjson2.JSONObject;
import org.dbdatasync.biz.catalog.DataCatalogService;
import org.dbdatasync.biz.llm.LlmGatewayService;
import org.dbdatasync.biz.sqloptimize.SqlOptimizeService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import javax.annotation.Resource;
import java.io.IOException;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 智能诊断问答（Wave44-A，对标 NineData ChatDBA；Wave46-A 接入可选 LLM；Wave48-C 多轮会话）：
 * 自然语言提问 → 可选 LLM 直答，未配置 / 调用失败降级为关键词意图匹配 →
 * 聚合平台既有服务 → 结构化答案（engine=llm/rule 标记来源）。
 * Wave48-C 多轮模式 ask(question, history)：history 为 [{role,content}]，最多取最近 6 轮（12 条）防膨胀；
 * 短问句（≤8 字符）先做指代消解（resolved 标记是否命中），LLM 路径历史轮拼入 prompt。
 * 无外部 LLM 强依赖；依赖异常不外抛，降级为“数据暂不可用”。
 */
@Component("chatDbaService")
public class ChatDbaService {

    private static final Pattern SELECT_SQL = Pattern.compile("(?i)select\\b[^;]+");

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private static final int MAX_HISTORY_MESSAGES = 12;

    private static final String LLM_SYSTEM_PROMPT = "你是 DBDataSync 数据同步平台的智能运维诊断助手。"
            + "平台能力清单：1) 数据同步任务（任务数量、运行中、失败计数与最近同步时间）；"
            + "2) SQL 优化建议（对 SELECT 语句做规则审查并给出建议）；"
            + "3) 数据资产（数据源、表、血缘与映射概况）。"
            + "请用简洁中文回答用户问题，不确定时给出排查建议。";

    private final Logger logger = LoggerFactory.getLogger(getClass());

    @Resource
    private DataCatalogService dataCatalogService;

    @Resource
    private SqlOptimizeService sqlOptimizeService;

    private LlmGatewayService llmGateway;

    /** LLM 网关可选注入：未配置 bean 或 available()=false 时走本地规则路径。 */
    @Autowired(required = false)
    public void setLlmGateway(LlmGatewayService llmGateway) {
        this.llmGateway = llmGateway;
    }

    /** 单轮入口（Wave44 原签名）：无历史上下文，委托多轮入口（history=null）。 */
    public JSONObject ask(String question) {
        return ask(question, null);
    }

    /**
     * 多轮会话入口（Wave48-C）：history 为 [{role:"user"|"assistant", content:...}]，
     * 超过 12 条只取最近 12 条；短问句先指代消解（resolveQuestion）再走原 ask 主流程；
     * 返回结构增加 resolved（是否发生指代消解），命中时附带 resolvedQuestion 便于排查。
     * 空问题抛 IllegalArgumentException，其余依赖异常内部降级不外抛。
     */
    public JSONObject ask(String question, List<Map<String, String>> history) {
        if (question == null || question.trim().isEmpty()) {
            throw new IllegalArgumentException("请输入问题");
        }
        List<Map<String, String>> recent = recentHistory(history);
        String resolvedQuestion = resolveQuestion(question, recent);
        boolean resolved = !resolvedQuestion.equals(question);
        JSONObject out = new JSONObject();
        out.put("question", question);
        out.put("answeredAt", TIME.format(LocalDateTime.now()));
        out.put("resolved", resolved);
        if (resolved) {
            out.put("resolvedQuestion", resolvedQuestion);
        }
        String fallbackNote = null;
        if (llmGateway != null && llmGateway.available()) {
            try {
                out.put("engine", "llm");
                out.put("intent", "LLM");
                out.put("answer", llmGateway.chat(LLM_SYSTEM_PROMPT, llmUserPrompt(resolvedQuestion, recent),
                        llmGateway.chatModel()));
                // Wave68：回显本次 LLM 回答使用的场景模型（chatModel，空回退主模型）
                out.put("model", llmGateway.chatModel());
                out.put("data", null);
                out.put("answered", true);
                return out;
            } catch (Exception e) {
                fallbackNote = "LLM 调用失败已降级：" + brief(e);
                logger.warn("chat-dba llm fallback to rule: {}", brief(e));
            }
        }
        out.put("engine", "rule");
        routeIntent(out, resolvedQuestion);
        if (fallbackNote != null) {
            out.put("answer", fallbackNote + out.getString("answer"));
        }
        return out;
    }

    /**
     * 流式入口（Wave56-A）：沿用 ask 的提示词与历史拼接（最近 12 条 + 短问句指代消解），
     * 通过 LLM 网关的 stream=true SSE 逐段回调 onDelta；未启用抛 IllegalStateException，
     * 空白问题抛 IllegalArgumentException，网络/读超时按 IOException 外抛（由控制层决定降级或报错）。
     */
    public void askStream(String question, List<Map<String, String>> history, Consumer<String> onDelta)
            throws IOException {
        if (question == null || question.trim().isEmpty()) {
            throw new IllegalArgumentException("请输入问题");
        }
        if (llmGateway == null || !llmGateway.available()) {
            throw new IllegalStateException("LLM 未启用或未配置");
        }
        List<Map<String, String>> recent = recentHistory(history);
        String resolvedQuestion = resolveQuestion(question, recent);
        llmGateway.chatStream(LLM_SYSTEM_PROMPT, llmUserPrompt(resolvedQuestion, recent), onDelta,
                LlmGatewayService.STREAM_MAX_DURATION_MILLIS, llmGateway.chatModel());
    }

    /** history 裁剪：null/空安全，超过 12 条只保留最近 12 条（6 轮）。 */
    private List<Map<String, String>> recentHistory(List<Map<String, String>> history) {
        if (history == null || history.isEmpty()) {
            return null;
        }
        if (history.size() <= MAX_HISTORY_MESSAGES) {
            return history;
        }
        return new ArrayList<Map<String, String>>(history.subList(history.size() - MAX_HISTORY_MESSAGES, history.size()));
    }

    /**
     * 指代消解（规则模式简单版，Wave48-C）：本轮为短问句（≤8 字符）且上轮意图可识别
     * （上轮问题 + 上轮回答含意图关键词）时，若本轮含续问词（再/继续/还有/刷新/看看等）
     * 或为纯 SELECT 语句，则拼接上轮问题构成完整问题（复用上轮意图与 SQL）；未命中返回原 question。
     */
    private String resolveQuestion(String question, List<Map<String, String>> history) {
        if (history == null || history.isEmpty()) {
            return question;
        }
        String q = question.trim();
        if (q.length() > 8) {
            return question;
        }
        String lastUser = null;
        String lastAssistant = null;
        for (int i = history.size() - 1; i >= 0 && (lastUser == null || lastAssistant == null); i--) {
            Map<String, String> turn = history.get(i);
            if (turn == null || turn.get("role") == null || turn.get("content") == null) {
                continue;
            }
            if ("user".equals(turn.get("role")) && lastUser == null) {
                lastUser = turn.get("content");
            } else if ("assistant".equals(turn.get("role")) && lastAssistant == null) {
                lastAssistant = turn.get("content");
            }
        }
        if (lastUser == null) {
            return question;
        }
        String priorIntent = detectIntent(lastUser + " " + (lastAssistant == null ? "" : lastAssistant));
        if (priorIntent == null) {
            return question;
        }
        boolean followUp = containsAny(q, "再", "继续", "还有", "又", "还", "刷新", "看看");
        boolean bareSql = q.toLowerCase().startsWith("select");
        if (followUp || bareSql) {
            return (lastUser + " " + q).trim();
        }
        return question;
    }

    /** 与 routeIntent 关键词一致的上轮意图探测：返回 TASK_STATUS/SQL_OPTIMIZE/ASSET，无法识别返回 null。 */
    private String detectIntent(String text) {
        String lower = text == null ? "" : text.toLowerCase();
        if (containsAny(lower, "任务", "同步状态", "运行")) {
            return "TASK_STATUS";
        }
        if (containsAny(lower, "慢", "优化", "sql")) {
            return "SQL_OPTIMIZE";
        }
        if (containsAny(lower, "资产", "数据源", "血缘")) {
            return "ASSET";
        }
        return null;
    }

    /**
     * LLM 路径历史拼接（Wave48-C）：网关 chat 为 system + user 双消息接口，
     * 历史轮以“用户：/助手：”对话记录并入 user 消息，实现 system + history 交替 + 当前问题。
     */
    private String llmUserPrompt(String question, List<Map<String, String>> history) {
        if (history == null || history.isEmpty()) {
            return question;
        }
        StringBuilder sb = new StringBuilder("历史会话：\n");
        for (Map<String, String> turn : history) {
            if (turn == null || turn.get("role") == null || turn.get("content") == null) {
                continue;
            }
            sb.append("user".equals(turn.get("role")) ? "用户：" : "助手：").append(turn.get("content")).append('\n');
        }
        sb.append("当前问题：").append(question);
        return sb.toString();
    }

    /** 规则路径意图路由（Wave44 原逻辑）。 */
    private void routeIntent(JSONObject out, String question) {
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

    private String brief(Exception e) {
        String msg = e.getMessage();
        if (msg == null || msg.trim().isEmpty()) {
            msg = e.getClass().getSimpleName();
        }
        return msg.length() > 80 ? msg.substring(0, 80) : msg;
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
