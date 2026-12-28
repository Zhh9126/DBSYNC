package org.dbdatasync.biz.auditlog;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Wave58-A：审计统计摘要（总条数、来源/状态分布排序与中文标签、操作者 Top10、最近 7 天日期分布、
 * 筛选条件组合继承、非法时间窗拒绝）。
 */
public class Wave58AuditStatsTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private Path opLog;

    private AuditQueryService newService() throws Exception {
        File dir = tmp.newFolder();
        opLog = new File(dir, "operation-logs.json").toPath();
        return new AuditQueryService(
                new File(dir, "no-runs.json").getPath(),
                new File(dir, "no-tickets.json").getPath(),
                opLog.toString());
    }

    private void writeDefaultEntries() throws Exception {
        String[] sources = {"LOGIN", "LOGIN", "CONFIG", "ROLLBACK", "LOGIN"};
        String[] operators = {"admin", "admin", "bob", "admin", "carol"};
        String[] statuses = {"SUCCESS", "FAILED", "SUCCESS", "SUCCESS", "SUCCESS"};
        String[] times = {
                "2026-12-25 01:00:00", "2026-12-26 02:00:00", "2026-12-26 03:00:00",
                "2026-12-27 04:00:00", "2026-12-27 05:00:00"
        };
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < sources.length; i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append("{\"id\":\"OP-").append(i).append("\",\"source\":\"").append(sources[i])
                    .append("\",\"operator\":\"").append(operators[i])
                    .append("\",\"action\":\"动作").append(i)
                    .append("\",\"targetName\":\"t").append(i)
                    .append("\",\"detail\":\"d").append(i)
                    .append("\",\"status\":\"").append(statuses[i])
                    .append("\",\"time\":\"").append(times[i]).append("\"}");
        }
        sb.append(']');
        Files.write(opLog, sb.toString().getBytes(StandardCharsets.UTF_8));
    }

    private static Map<String, String> params(String... kv) {
        Map<String, String> m = new HashMap<String, String>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            m.put(kv[i], kv[i + 1]);
        }
        return m;
    }

    private static boolean hasKey(JSONArray arr, String field, String key) {
        for (int i = 0; i < arr.size(); i++) {
            JSONObject o = arr.getJSONObject(i);
            if (o != null && key.equals(o.getString(field))) {
                return true;
            }
        }
        return false;
    }

    private static int countOf(JSONArray arr, String field, String key) {
        for (int i = 0; i < arr.size(); i++) {
            JSONObject o = arr.getJSONObject(i);
            if (o != null && key.equals(o.getString(field))) {
                return o.getIntValue("count");
            }
        }
        return -1;
    }

    @Test
    public void statsAggregatesSourcesStatusesOperatorsAndDays() throws Exception {
        AuditQueryService svc = newService();
        writeDefaultEntries();

        JSONObject st = svc.stats(new HashMap<String, String>());
        assertEquals(5, st.getIntValue("total"));

        JSONArray bySource = st.getJSONArray("bySource");
        assertEquals("LOGIN", bySource.getJSONObject(0).getString("key"));
        assertEquals(3, bySource.getJSONObject(0).getIntValue("count"));
        assertEquals("登录", bySource.getJSONObject(0).getString("label"));
        assertEquals(1, countOf(bySource, "key", "CONFIG"));
        assertEquals(1, countOf(bySource, "key", "ROLLBACK"));
        assertTrue(hasKey(bySource, "key", "CONFIG"));
        assertTrue(hasKey(bySource, "key", "ROLLBACK"));

        JSONArray byStatus = st.getJSONArray("byStatus");
        assertEquals("SUCCESS", byStatus.getJSONObject(0).getString("key"));
        assertEquals(4, byStatus.getJSONObject(0).getIntValue("count"));
        assertEquals("成功", byStatus.getJSONObject(0).getString("label"));
        assertEquals(1, countOf(byStatus, "key", "FAILED"));

        JSONArray topOps = st.getJSONArray("topOperators");
        assertEquals(3, topOps.size());
        assertEquals("admin", topOps.getJSONObject(0).getString("operator"));
        assertEquals(3, topOps.getJSONObject(0).getIntValue("count"));
        // 并列 1 次按名称升序：bob 在 carol 前
        assertEquals("bob", topOps.getJSONObject(1).getString("operator"));
        assertEquals("carol", topOps.getJSONObject(2).getString("operator"));

        JSONArray byDay = st.getJSONArray("byDay");
        assertEquals(3, byDay.size());
        assertEquals("2026-12-25", byDay.getJSONObject(0).getString("date"));
        assertEquals(1, byDay.getJSONObject(0).getIntValue("count"));
        assertEquals("2026-12-26", byDay.getJSONObject(1).getString("date"));
        assertEquals(2, byDay.getJSONObject(1).getIntValue("count"));
        assertEquals("2026-12-27", byDay.getJSONObject(2).getString("date"));
        assertEquals(2, byDay.getJSONObject(2).getIntValue("count"));
    }

    @Test
    public void statsInheritsFiltersAndRejectsInvalidWindow() throws Exception {
        AuditQueryService svc = newService();
        writeDefaultEntries();

        JSONObject failed = svc.stats(params("status", "FAILED"));
        assertEquals(1, failed.getIntValue("total"));
        assertEquals(1, countOf(failed.getJSONArray("bySource"), "key", "LOGIN"));
        assertEquals("admin", failed.getJSONArray("topOperators").getJSONObject(0).getString("operator"));

        JSONObject adminLogin = svc.stats(params("operator", "admin", "source", "LOGIN"));
        assertEquals(2, adminLogin.getIntValue("total"));

        JSONObject none = svc.stats(params("action", "不存在的动作"));
        assertEquals(0, none.getIntValue("total"));
        assertEquals(0, none.getJSONArray("bySource").size());
        assertEquals(0, none.getJSONArray("topOperators").size());

        try {
            svc.stats(params("beginTime", "2026/12/25"));
            fail("invalid window should throw");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("yyyy-MM-dd HH:mm:ss"));
        }
        // null 参数安全
        assertEquals(5, svc.stats(null).getIntValue("total"));
    }

    @Test
    public void statsLimitsTopOperatorsToTenAndDaysToRecentSeven() throws Exception {
        AuditQueryService svc = newService();
        // 12 个不同操作者、跨 9 天（2026-12-01 ~ 2026-12-09）
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < 12; i++) {
            if (i > 0) {
                sb.append(',');
            }
            String day = String.format("2026-12-%02d", 1 + (i % 9));
            sb.append("{\"id\":\"OP-").append(i).append("\",\"source\":\"LOGIN\",\"operator\":\"op")
                    .append(i).append("\",\"action\":\"登录\",\"targetName\":\"t\",\"detail\":\"d\",")
                    .append("\"status\":\"SUCCESS\",\"time\":\"").append(day).append(" 01:00:00\"}");
        }
        sb.append(']');
        Files.write(opLog, sb.toString().getBytes(StandardCharsets.UTF_8));

        JSONObject st = svc.stats(new HashMap<String, String>());
        assertEquals(12, st.getIntValue("total"));
        assertEquals(10, st.getJSONArray("topOperators").size());

        JSONArray byDay = st.getJSONArray("byDay");
        assertEquals(7, byDay.size());
        assertEquals("2026-12-03", byDay.getJSONObject(0).getString("date"));
        assertEquals("2026-12-09", byDay.getJSONObject(6).getString("date"));
    }
}
