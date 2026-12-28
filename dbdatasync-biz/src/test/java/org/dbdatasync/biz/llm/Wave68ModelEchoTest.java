package org.dbdatasync.biz.llm;

import com.alibaba.fastjson2.JSONObject;
import org.dbdatasync.biz.chatdba.ChatDbaService;
import org.dbdatasync.biz.text2sql.Text2SqlService;
import org.junit.Test;

import java.lang.reflect.Field;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

/**
 * Wave68：LLM 回答回显实际使用的场景模型（ChatDBA → chatModel、Text2SQL → text2SqlModel；
 * 规则引擎路径不含 model 字段）。
 */
public class Wave68ModelEchoTest {

    private static void set(Object target, String name, Object value) throws Exception {
        Field f = target.getClass().getDeclaredField(name);
        f.setAccessible(true);
        f.set(target, value);
    }

    private static LlmGatewayService fakeGateway(final String reply, final String chatModel,
                                                 final String text2SqlModel) {
        return new LlmGatewayService("http://127.0.0.1:1/v1/chat/completions", "sk", "main") {
            @Override
            public boolean available() {
                return true;
            }

            @Override
            public String chat(String systemPrompt, String userPrompt) {
                return reply;
            }

            @Override
            public String chat(String systemPrompt, String userPrompt, String modelOverride) {
                return reply;
            }

            @Override
            public String chatModel() {
                return chatModel;
            }

            @Override
            public String text2SqlModel() {
                return text2SqlModel;
            }
        };
    }

    @Test
    public void chatDbaLlmAnswerEchoesSceneModel() throws Exception {
        ChatDbaService svc = new ChatDbaService();
        set(svc, "llmGateway", fakeGateway("LLM 答案", "chat-x", "sql-y"));

        JSONObject out = svc.ask("平台整体运行情况怎么样", null);

        assertEquals("llm", out.getString("engine"));
        assertEquals("chat-x", out.getString("model"));
        assertEquals("LLM 答案", out.getString("answer"));
    }

    @Test
    public void text2SqlLlmSqlEchoesSceneModel() throws Exception {
        Text2SqlService svc = new Text2SqlService();
        set(svc, "llmGateway", fakeGateway("SELECT 1", "chat-x", "sql-y"));

        JSONObject out = svc.generate("查询 t_user 表中状态为 1 的用户");

        assertEquals("llm", out.getString("engine"));
        assertEquals("sql-y", out.getString("model"));
        assertEquals("SELECT 1", out.getString("sql"));
    }

    @Test
    public void ruleEngineAnswersHaveNoModelField() {
        ChatDbaService chat = new ChatDbaService();
        JSONObject out = chat.ask("平台有多少个同步任务", null);
        assertEquals("rule", out.getString("engine"));
        assertFalse(out.containsKey("model"));

        Text2SqlService sql = new Text2SqlService();
        JSONObject g = sql.generate("查询 t_user 表中状态为 1 的用户");
        assertEquals("rule", g.getString("engine"));
        assertFalse(g.containsKey("model"));
    }
}
