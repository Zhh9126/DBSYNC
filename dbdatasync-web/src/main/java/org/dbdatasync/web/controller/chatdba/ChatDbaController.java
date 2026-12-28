package org.dbdatasync.web.controller.chatdba;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import org.dbdatasync.biz.chatdba.ChatDbaService;
import org.dbdatasync.biz.llm.LlmGatewayService;
import org.dbdatasync.biz.vo.RestResult;
import org.dbdatasync.web.controller.BaseController;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseBody;

import javax.annotation.Resource;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.io.PrintWriter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 智能诊断问答（Wave44-A 单轮；Wave48-C 多轮会话）：自然语言提问 + 可选历史 → 结构化答案。 */
@Controller
@RequestMapping("/chat-dba")
public class ChatDbaController extends BaseController {

    private final Logger logger = LoggerFactory.getLogger(getClass());

    @Resource
    private ChatDbaService chatDbaService;

    @Resource
    private LlmGatewayService llmGateway;

    @GetMapping({ "", "/index" })
    public String index() {
        return "chatdba/index";
    }

    @PostMapping("/ask") @ResponseBody
    public RestResult ask(HttpServletRequest request) {
        String question = request.getParameter("question");
        List<Map<String, String>> history = parseHistory(request.getParameter("history"));
        try {
            return RestResult.restSuccess(chatDbaService.ask(question, history));
        } catch (IllegalArgumentException e) {
            logger.warn("chat-dba invalid question: {}", e.getMessage());
            return RestResult.restFail(e.getMessage());
        }
    }

    /**
     * 流式诊断问答（Wave56-A）：SSE（text/event-stream），每个 data 行为一个 JSON 事件：
     * <ul>
     *   <li>{@code {"type":"delta","content":"..."}} 逐段增量（LLM 流式）</li>
     *   <li>{@code {"type":"done","engine":"llm","full":"完整答案"}} LLM 流式正常结束</li>
     *   <li>{@code {"type":"final","data":{...ask 结构...}}} 降级规则答案（LLM 未启用，或未输出任何增量前失败）</li>
     *   <li>{@code {"type":"error","message":"..."}} 问题为空或已输出增量后中断</li>
     * </ul>
     * 末尾统一以 {@code data: [DONE]} 收束。
     */
    @PostMapping(value = "/ask-stream", produces = "text/event-stream;charset=UTF-8")
    public void askStream(HttpServletRequest request, HttpServletResponse response) throws IOException {
        response.setContentType("text/event-stream;charset=UTF-8");
        response.setCharacterEncoding("UTF-8");
        response.setHeader("Cache-Control", "no-cache");
        response.setHeader("X-Accel-Buffering", "no");
        PrintWriter writer = response.getWriter();
        String question = request.getParameter("question");
        List<Map<String, String>> history = parseHistory(request.getParameter("history"));
        try {
            if (question == null || question.trim().isEmpty()) {
                writeEvent(writer, errorEvent("请输入问题"));
                writeEvent(writer, "[DONE]");
                return;
            }
            if (llmGateway != null && llmGateway.available()) {
                final StringBuilder full = new StringBuilder();
                try {
                    chatDbaService.askStream(question, history, delta -> {
                        full.append(delta);
                        writeEvent(writer, deltaEvent(delta));
                        if (writer.checkError()) {
                            // Wave65：客户端已断开 → 抛异常中断上游流式读取（网关会断开连接停止消费）
                            throw new IllegalStateException("客户端已断开");
                        }
                    });
                    JSONObject done = new JSONObject();
                    done.put("type", "done");
                    done.put("engine", "llm");
                    // Wave68：done 事件回显本次流式回答使用的场景模型
                    done.put("model", llmGateway != null ? llmGateway.chatModel() : "");
                    done.put("full", full.toString());
                    writeEvent(writer, done.toJSONString());
                    writeEvent(writer, "[DONE]");
                    return;
                } catch (Exception e) {
                    logger.warn("chat-dba stream llm failed: {}", briefMsg(e));
                    if (full.length() == 0) {
                        // 尚未输出任何增量：降级输出规则答案的 final 事件
                        JSONObject fallback = new JSONObject();
                        fallback.put("type", "final");
                        fallback.put("data", chatDbaService.ask(question, history));
                        writeEvent(writer, fallback.toJSONString());
                        writeEvent(writer, "[DONE]");
                        return;
                    }
                    writeEvent(writer, errorEvent("LLM 流式输出中断：" + briefMsg(e)));
                    writeEvent(writer, "[DONE]");
                    return;
                }
            }
            JSONObject fallback = new JSONObject();
            fallback.put("type", "final");
            fallback.put("data", chatDbaService.ask(question, history));
            writeEvent(writer, fallback.toJSONString());
            writeEvent(writer, "[DONE]");
        } catch (Exception e) {
            logger.warn("chat-dba stream failed: {}", briefMsg(e));
            try {
                writeEvent(writer, errorEvent("流式问答失败：" + briefMsg(e)));
                writeEvent(writer, "[DONE]");
            } catch (Exception ignore) {
                // 响应已中断忽略
            }
        } finally {
            try {
                writer.flush();
            } catch (Exception ignore) {
                // 忽略
            }
        }
    }

    private static void writeEvent(PrintWriter writer, String data) {
        writer.write("data: ");
        writer.write(data);
        writer.write("\n\n");
        writer.flush();
    }

    private static String deltaEvent(String delta) {
        JSONObject o = new JSONObject();
        o.put("type", "delta");
        o.put("content", delta);
        return o.toJSONString();
    }

    private static String errorEvent(String message) {
        JSONObject o = new JSONObject();
        o.put("type", "error");
        o.put("message", message);
        return o.toJSONString();
    }

    private static String briefMsg(Exception e) {
        String m = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
        return m.length() > 160 ? m.substring(0, 160) : m;
    }

    /** history 解析（Wave48-C）：JSON 数组 [{role,content}]，解析失败或为空按 null 处理。 */
    private List<Map<String, String>> parseHistory(String historyJson) {
        if (historyJson == null || historyJson.trim().isEmpty()) {
            return null;
        }
        try {
            JSONArray array = JSON.parseArray(historyJson);
            List<Map<String, String>> history = new ArrayList<Map<String, String>>();
            for (int i = 0; i < array.size(); i++) {
                JSONObject turn = array.getJSONObject(i);
                if (turn == null) {
                    continue;
                }
                String role = turn.getString("role");
                String content = turn.getString("content");
                if (role == null || content == null) {
                    continue;
                }
                Map<String, String> item = new HashMap<String, String>();
                item.put("role", role);
                item.put("content", content);
                history.add(item);
            }
            return history.isEmpty() ? null : history;
        } catch (Exception e) {
            logger.debug("chat-dba history ignored: {}", e.getMessage());
            return null;
        }
    }
}
