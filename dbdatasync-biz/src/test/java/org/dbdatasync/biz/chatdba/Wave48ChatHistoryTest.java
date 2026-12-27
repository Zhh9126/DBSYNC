package org.dbdatasync.biz.chatdba;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import org.dbdatasync.biz.catalog.DataCatalogService;
import org.dbdatasync.biz.sqloptimize.SqlOptimizeService;
import org.junit.Test;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

/**
 * Wave48-C：ChatDBA 多轮会话上下文（短问指代消解、新问题不消解、超长 history 裁剪、单参回归）。
 */
public class Wave48ChatHistoryTest {

    @Test
    public void shortFollowUpResolvesPriorTaskStatusIntent() throws Exception {
        JSONObject summary = summary(3, 1, 0);
        ChatDbaService svc = service(fakeCatalog(summary), new FakeOptimizer(fakeSuggest(2)));
        JSONObject first = svc.ask("平台有多少个同步任务");
        assertEquals("TASK_STATUS", first.getString("intent"));
        assertTrue(first.getBooleanValue("answered"));

        List<Map<String, String>> history = new ArrayList<Map<String, String>>();
        history.add(turn("user", "平台有多少个同步任务"));
        history.add(turn("assistant", first.getString("answer")));

        JSONObject second = svc.ask("再看看", history);
        assertTrue(second.getBooleanValue("resolved"));
        assertEquals("TASK_STATUS", second.getString("intent"));
        assertTrue(second.getBooleanValue("answered"));
        assertTrue(second.getString("resolvedQuestion").contains("同步任务"));
    }

    @Test
    public void sqlFollowUpReusesPriorSqlAndIntent() throws Exception {
        ChatDbaService svc = service(fakeCatalog(null), new FakeOptimizer(fakeSuggest(2)));
        JSONObject first = svc.ask("帮我优化这条 select * from t_order where id = 1");
        assertEquals("SQL_OPTIMIZE", first.getString("intent"));
        assertTrue(first.getBooleanValue("answered"));

        List<Map<String, String>> history = new ArrayList<Map<String, String>>();
        history.add(turn("user", "帮我优化这条 select * from t_order where id = 1"));
        history.add(turn("assistant", first.getString("answer")));

        JSONObject second = svc.ask("再来一次", history);
        assertTrue(second.getBooleanValue("resolved"));
        assertEquals("SQL_OPTIMIZE", second.getString("intent"));
        assertTrue(second.getBooleanValue("answered"));
        assertEquals(2, second.getJSONObject("data").getJSONObject("summary").getIntValue("total"));
    }

    @Test
    public void freshQuestionWithoutFollowUpNotResolved() throws Exception {
        ChatDbaService svc = service(fakeCatalog(summary(3, 1, 0)), new FakeOptimizer(fakeSuggest(2)));
        List<Map<String, String>> history = new ArrayList<Map<String, String>>();
        history.add(turn("user", "平台有多少个同步任务"));
        history.add(turn("assistant", "当前共 3 个同步任务，运行中 1"));

        JSONObject out = svc.ask("今天天气如何", history);
        assertFalse(out.getBooleanValue("resolved"));
        assertEquals("UNKNOWN", out.getString("intent"));
        assertFalse(out.getBooleanValue("answered"));
        assertFalse(out.containsKey("resolvedQuestion"));
    }

    @Test
    public void oversizedHistoryOnlyKeepsLatestTwelve() throws Exception {
        ChatDbaService svc = service(fakeCatalog(summary(3, 1, 0)), new FakeOptimizer(fakeSuggest(2)));
        List<Map<String, String>> history = new ArrayList<Map<String, String>>();
        for (int i = 0; i < 10; i++) {
            history.add(turn("user", "第" + i + "轮：平台同步任务运行情况"));
            history.add(turn("assistant", "当前共 3 个同步任务，运行中 1"));
        }
        assertEquals(20, history.size());

        JSONObject out = svc.ask("当前任务状态", history);
        assertEquals("TASK_STATUS", out.getString("intent"));
        assertTrue(out.getBooleanValue("answered"));
        assertFalse(out.getBooleanValue("resolved"));
        assertEquals(3, out.getJSONObject("data").getIntValue("mappingCount"));
    }

    @Test
    public void singleArgAskRegressionUnaffected() throws Exception {
        ChatDbaService svc = service(fakeCatalog(summary(3, 1, 0)), new FakeOptimizer(fakeSuggest(2)));
        JSONObject out = svc.ask("当前任务状态如何");
        assertEquals("TASK_STATUS", out.getString("intent"));
        assertTrue(out.getBooleanValue("answered"));
        assertFalse(out.getBooleanValue("resolved"));
        assertNotNull(out.getString("answeredAt"));
        assertTrue(out.getString("answer").contains("3"));
    }

    /* ---------------- 构造与桩（模式参照 Wave44ChatDbaTest） ---------------- */

    private static ChatDbaService service(DataCatalogService catalog, SqlOptimizeService optimizer) throws Exception {
        ChatDbaService svc = new ChatDbaService();
        set(svc, "dataCatalogService", catalog);
        set(svc, "sqlOptimizeService", optimizer);
        return svc;
    }

    private static void set(Object target, String field, Object value) throws Exception {
        Field f = ChatDbaService.class.getDeclaredField(field);
        f.setAccessible(true);
        f.set(target, value);
    }

    /** catalog 桩：summary 为 null 时抛异常，模拟依赖不可用。 */
    private static DataCatalogService fakeCatalog(final JSONObject summary) {
        return new DataCatalogService() {
            @Override
            public JSONObject summary() {
                if (summary == null) {
                    throw new RuntimeException("catalog down");
                }
                return summary;
            }
        };
    }

    private static JSONObject summary(int mapping, int running, int failed) {
        JSONObject summary = new JSONObject();
        summary.put("mappingCount", mapping);
        summary.put("runningCount", running);
        summary.put("failedCount", failed);
        summary.put("compareCount", 2);
        summary.put("etlCount", 1);
        summary.put("lastSyncAt", "2026-12-27 10:00:00");
        return summary;
    }

    private static JSONObject fakeSuggest(int total) {
        JSONObject summary = new JSONObject();
        summary.put("total", total);
        summary.put("critical", 1);
        summary.put("warn", 1);
        summary.put("info", 0);
        summary.put("sqlType", "SELECT");
        JSONObject result = new JSONObject();
        result.put("summary", summary);
        result.put("suggestions", new JSONArray());
        return result;
    }

    /** 优化器桩：仅覆写 suggest()。 */
    private static final class FakeOptimizer extends SqlOptimizeService {
        private final JSONObject result;

        FakeOptimizer(JSONObject result) {
            this.result = result;
        }

        @Override
        public JSONObject suggest(String sql) {
            return result;
        }
    }

    private static Map<String, String> turn(String role, String content) {
        Map<String, String> item = new HashMap<String, String>();
        item.put("role", role);
        item.put("content", content);
        return item;
    }
}
