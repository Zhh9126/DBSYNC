package org.dbdatasync.biz.chatdba;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import org.dbdatasync.biz.catalog.DataCatalogService;
import org.dbdatasync.biz.sqloptimize.SqlOptimizeService;
import org.junit.Test;

import java.lang.reflect.Field;

import static org.junit.Assert.*;

/**
 * Wave44-A：智能诊断问答（意图匹配、聚合容错、空问题校验）。
 */
public class Wave44ChatDbaTest {

    @Test
    public void taskStatusIntentAnswersWithCounts() throws Exception {
        JSONObject summary = new JSONObject();
        summary.put("mappingCount", 3);
        summary.put("runningCount", 1);
        summary.put("failedCount", 0);
        summary.put("lastSyncAt", "2026-12-27 10:00:00");
        ChatDbaService svc = service(fakeCatalog(summary), new FakeOptimizer(fakeSuggest(2)));
        JSONObject out = svc.ask("当前任务状态如何");
        assertEquals("TASK_STATUS", out.getString("intent"));
        assertTrue(out.getBooleanValue("answered"));
        String answer = out.getString("answer");
        assertTrue(answer.contains("3"));
        assertTrue(answer.contains("1"));
        assertEquals(3, out.getJSONObject("data").getIntValue("mappingCount"));
        assertNotNull(out.getString("answeredAt"));
    }

    @Test
    public void sqlOptimizeIntentReturnsSuggestData() throws Exception {
        ChatDbaService svc = service(fakeCatalog(null), new FakeOptimizer(fakeSuggest(2)));
        JSONObject out = svc.ask("帮我优化这条 select * from t_order where id = 1");
        assertEquals("SQL_OPTIMIZE", out.getString("intent"));
        assertTrue(out.getBooleanValue("answered"));
        assertEquals(2, out.getJSONObject("data").getJSONObject("summary").getIntValue("total"));
        assertTrue(out.getString("answer").contains("2"));
    }

    @Test
    public void slowQueryWithoutSqlAsksForSelect() throws Exception {
        ChatDbaService svc = service(fakeCatalog(null), new FakeOptimizer(fakeSuggest(2)));
        JSONObject out = svc.ask("慢查询怎么处理");
        assertEquals("SQL_OPTIMIZE", out.getString("intent"));
        assertFalse(out.getBooleanValue("answered"));
        assertTrue(out.getString("answer").contains("SELECT"));
    }

    @Test
    public void unknownIntentListsSupportedQuestions() throws Exception {
        ChatDbaService svc = service(fakeCatalog(null), new FakeOptimizer(fakeSuggest(0)));
        JSONObject out = svc.ask("今天天气如何");
        assertEquals("UNKNOWN", out.getString("intent"));
        assertFalse(out.getBooleanValue("answered"));
        assertTrue(out.getString("answer").contains("同步任务状态"));
    }

    @Test
    public void blankQuestionRejected() {
        ChatDbaService svc = new ChatDbaService();
        try {
            svc.ask("   ");
            fail("blank question must throw");
        } catch (IllegalArgumentException expected) {
            assertEquals("请输入问题", expected.getMessage());
        }
        try {
            svc.ask(null);
            fail("null question must throw");
        } catch (IllegalArgumentException expected) {
            assertEquals("请输入问题", expected.getMessage());
        }
    }

    @Test
    public void dependencyFailureKeepsAnsweredFalse() throws Exception {
        ChatDbaService svc = service(fakeCatalog(null), new FakeOptimizer(fakeSuggest(2)));
        JSONObject out = svc.ask("任务运行状态");
        assertEquals("TASK_STATUS", out.getString("intent"));
        assertFalse(out.getBooleanValue("answered"));
        assertTrue(out.getString("answer").contains("数据暂不可用"));
        assertTrue(out.getString("answer").contains("catalog down"));
    }

    /* ---------------- 构造与桩 ---------------- */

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
}
