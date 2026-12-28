package org.dbdatasync.biz.tracking;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Wave62：数据追踪服务（关键词聚合 SQL 工单 / 回滚执行（按工单号关联）/ ETL 运行、
 * 来源过滤、空关键词全量、limit 截断、非法来源与缺失文件容错）。
 */
public class Wave62DataTraceTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private File dir;

    private DataTraceService newService() throws Exception {
        dir = tmp.newFolder();
        writeData();
        return new DataTraceService(
                new File(dir, "sql-tickets.json").getAbsolutePath(),
                new File(dir, "etl-pipeline-runs.json").getAbsolutePath(),
                new File(dir, "operation-logs.json").getAbsolutePath());
    }

    private void writeData() throws Exception {
        String tickets = "["
                + "{\"id\":\"T1\",\"title\":\"更新用户状态\",\"sqlText\":\"UPDATE t_user SET status=1 WHERE id=101\","
                + "\"sqlType\":\"UPDATE\",\"status\":\"EXECUTED\",\"submitter\":\"alice\",\"executor\":\"bob\","
                + "\"createdAt\":\"2026-12-28 08:00:00\",\"executedAt\":\"2026-12-28 08:10:00\","
                + "\"executeMessage\":\"影响 2 行\"},"
                + "{\"id\":\"T2\",\"title\":\"订单修复\",\"sqlText\":\"DELETE FROM t_order WHERE id=9\","
                + "\"sqlType\":\"DELETE\",\"status\":\"PENDING\",\"submitter\":\"carol\","
                + "\"createdAt\":\"2026-12-28 09:00:00\"}"
                + "]";
        Files.write(new File(dir, "sql-tickets.json").toPath(), tickets.getBytes(StandardCharsets.UTF_8));
        String runs = "["
                + "{\"runId\":\"RUN-AAA\",\"pipelineId\":\"P1\",\"pipelineName\":\"t_user_sync\",\"trigger\":\"MANUAL\","
                + "\"operator\":\"admin\",\"status\":\"SUCCESS\",\"startedAt\":\"2026-12-28 07:00:00\","
                + "\"message\":\"同步完成\"},"
                + "{\"runId\":\"RUN-BBB\",\"pipelineId\":\"P2\",\"pipelineName\":\"order_sync\",\"trigger\":\"CRON\","
                + "\"operator\":\"system\",\"status\":\"FAILED\",\"startedAt\":\"2026-12-28 06:00:00\","
                + "\"message\":\"连接失败\"}"
                + "]";
        Files.write(new File(dir, "etl-pipeline-runs.json").toPath(), runs.getBytes(StandardCharsets.UTF_8));
        String logs = "["
                + "{\"id\":\"OP-1\",\"source\":\"ROLLBACK\",\"operator\":\"bob\",\"action\":\"回滚执行\","
                + "\"targetName\":\"T1\",\"detail\":\"回滚 SQL 共 2 条：成功 2，失败 0\",\"status\":\"SUCCESS\","
                + "\"time\":\"2026-12-28 08:30:00\"},"
                + "{\"id\":\"OP-2\",\"source\":\"ROLLBACK\",\"operator\":\"dave\",\"action\":\"回滚执行\","
                + "\"targetName\":\"T9\",\"detail\":\"回滚 SQL 共 1 条：成功 1\",\"status\":\"SUCCESS\","
                + "\"time\":\"2026-12-28 05:00:00\"},"
                + "{\"id\":\"OP-3\",\"source\":\"LOGIN\",\"operator\":\"admin\",\"action\":\"登录\","
                + "\"targetName\":\"控制台\",\"detail\":\"登录成功\",\"status\":\"SUCCESS\","
                + "\"time\":\"2026-12-28 08:40:00\"}"
                + "]";
        Files.write(new File(dir, "operation-logs.json").toPath(), logs.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    public void keywordAggregatesThreeSourcesInTimeDescOrder() throws Exception {
        DataTraceService svc = newService();
        JSONObject out = svc.trace("T_USER", "", 100);

        assertEquals(3, out.getIntValue("total"));
        JSONObject sources = out.getJSONObject("sources");
        assertEquals(1, sources.getIntValue("TICKET"));
        assertEquals(1, sources.getIntValue("ROLLBACK"));
        assertEquals(1, sources.getIntValue("ETL"));
        JSONArray items = out.getJSONArray("items");
        assertEquals(3, items.size());
        // 降序：回滚 08:30 → 工单 08:10 → ETL 07:00
        assertEquals("2026-12-28 08:30:00", items.getJSONObject(0).getString("time"));
        assertEquals("ROLLBACK", items.getJSONObject(0).getString("source"));
        assertEquals("T1", items.getJSONObject(0).getString("ref"));
        assertEquals("2026-12-28 08:10:00", items.getJSONObject(1).getString("time"));
        assertEquals("TICKET", items.getJSONObject(1).getString("source"));
        assertEquals("bob", items.getJSONObject(1).getString("operator"));
        assertTrue(items.getJSONObject(1).getString("detail").contains("UPDATE t_user"));
        assertTrue(items.getJSONObject(1).getString("detail").contains("影响 2 行"));
        assertTrue(items.getJSONObject(1).getString("action").contains("UPDATE"));
        assertEquals("ETL", items.getJSONObject(2).getString("source"));
        assertEquals("t_user_sync", items.getJSONObject(2).getString("ref"));
    }

    @Test
    public void sourceFilterEmptyKeywordLimitAndBadSource() throws Exception {
        DataTraceService svc = newService();
        // 空关键词=全部：2 工单 + 2 回滚 + 2 ETL（LOGIN 不计）
        JSONObject all = svc.trace("", "", 100);
        assertEquals(6, all.getIntValue("total"));
        assertEquals(2, all.getJSONObject("sources").getIntValue("TICKET"));
        assertEquals(2, all.getJSONObject("sources").getIntValue("ROLLBACK"));
        assertEquals(2, all.getJSONObject("sources").getIntValue("ETL"));

        JSONObject rollbackOnly = svc.trace("", "rollback", 100);
        assertEquals(2, rollbackOnly.getIntValue("total"));
        for (int i = 0; i < rollbackOnly.getJSONArray("items").size(); i++) {
            assertEquals("ROLLBACK", rollbackOnly.getJSONArray("items").getJSONObject(i).getString("source"));
        }

        JSONObject ticketOnly = svc.trace("", "TICKET", 100);
        assertEquals(2, ticketOnly.getIntValue("total"));
        assertEquals("T2", ticketOnly.getJSONArray("items").getJSONObject(0).getString("ref"));

        // limit 截断：total 仍为全量，count/items 为截断后
        JSONObject limited = svc.trace("", "", 2);
        assertEquals(6, limited.getIntValue("total"));
        assertEquals(2, limited.getIntValue("count"));
        assertEquals(2, limited.getJSONArray("items").size());
        assertEquals("T2", limited.getJSONArray("items").getJSONObject(0).getString("ref"));

        JSONObject byOrder = svc.trace("order", "", 100);
        assertEquals(2, byOrder.getIntValue("total"));
        assertEquals(1, byOrder.getJSONObject("sources").getIntValue("TICKET"));
        assertEquals(1, byOrder.getJSONObject("sources").getIntValue("ETL"));

        try {
            svc.trace("", "BAD", 10);
            fail("bad source should throw");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("source"));
        }
    }

    @Test
    public void missingOrCorruptFilesReturnEmpty() throws Exception {
        File d = tmp.newFolder();
        Files.write(new File(d, "sql-tickets.json").toPath(), "{not-json".getBytes(StandardCharsets.UTF_8));
        DataTraceService svc = new DataTraceService(
                new File(d, "sql-tickets.json").getAbsolutePath(),
                new File(d, "no-runs.json").getAbsolutePath(),
                new File(d, "no-logs.json").getAbsolutePath());
        JSONObject out = svc.trace("t_user", "", 100);
        assertEquals(0, out.getIntValue("total"));
        assertEquals(0, out.getJSONArray("items").size());
    }
}
