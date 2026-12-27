package org.dbdatasync.biz.auditlog;

import com.alibaba.fastjson2.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * Wave38-C：操作审计查询中心。
 * ETL 运行（3 条）+ SQL 工单（2 条）聚合：合并降序、operator 模糊、source 过滤、
 * 时间窗（含边界）、limit 截断、文件缺失/损坏容错。
 */
public class Wave38AuditQueryTest {

    private Path dir;
    private Path runsFile;
    private Path ticketsFile;

    @Before
    public void setUp() throws Exception {
        dir = Files.createTempDirectory("wave38-audit");
        runsFile = dir.resolve("etl-pipeline-runs.json");
        ticketsFile = dir.resolve("sql-tickets.json");
        write(runsFile, "["
                + "{\"runId\":\"RUN-1\",\"pipelineId\":\"P-1\",\"pipelineName\":\"日结管道\",\"trigger\":\"MANUAL\","
                + "\"operator\":\"alice\",\"status\":\"SUCCESS\",\"startedAt\":\"2026-12-20 10:00:00\","
                + "\"finishedAt\":\"2026-12-20 10:00:02\",\"message\":\"全部步骤成功\"},"
                + "{\"runId\":\"RUN-2\",\"pipelineId\":\"P-2\",\"pipelineName\":\"汇总管道\",\"trigger\":\"SCHEDULE\","
                + "\"operator\":\"bob\",\"status\":\"SUCCESS\",\"startedAt\":\"2026-12-21 11:00:00\","
                + "\"finishedAt\":\"2026-12-21 11:00:03\",\"message\":\"全部步骤成功\"},"
                + "{\"runId\":\"RUN-3\",\"pipelineId\":\"P-1\",\"pipelineName\":\"日结管道\",\"trigger\":\"MANUAL\","
                + "\"operator\":\"alice\",\"status\":\"FAILED\",\"startedAt\":\"2026-12-22 09:30:00\","
                + "\"finishedAt\":\"2026-12-22 09:30:05\",\"message\":\"步骤 2 失败\"}"
                + "]");
        write(ticketsFile, "["
                + "{\"id\":\"SQL-2\",\"title\":\"修复手机号\",\"status\":\"EXECUTED\",\"sqlType\":\"UPDATE\","
                + "\"submitter\":\"eve\",\"createdAt\":\"2026-12-22 08:00:00\","
                + "\"reviewer\":\"carl\",\"reviewedAt\":\"2026-12-22 08:10:00\",\"reviewComment\":\"同意\","
                + "\"executor\":\"dave\",\"executedAt\":\"2026-12-22 08:20:00\",\"executeMessage\":\"影响 3 行\"},"
                + "{\"id\":\"SQL-1\",\"title\":\"清理日志\",\"status\":\"PENDING\",\"sqlType\":\"DELETE\","
                + "\"submitter\":\"carl\",\"createdAt\":\"2026-12-21 15:00:00\"}"
                + "]");
    }

    @After
    public void tearDown() throws Exception {
        deleteRecursively(dir);
    }

    private AuditQueryService service() {
        return new AuditQueryService(runsFile.toString(), ticketsFile.toString());
    }

    @Test
    public void mergeAllSourcesAndSortByTimeDesc() {
        List<JSONObject> all = service().query(new HashMap<String, String>());
        assertEquals(5, all.size());
        JSONObject first = all.get(0);
        assertEquals("RUN-3", first.getString("id"));
        assertEquals(AuditQueryService.SOURCE_ETL, first.getString("source"));
        assertEquals("alice", first.getString("operator"));
        assertEquals("运行", first.getString("action"));
        assertEquals("日结管道", first.getString("targetName"));
        assertEquals("2026-12-22 09:30:00", first.getString("time"));
        for (JSONObject entry : all) {
            for (String key : new String[]{"id", "source", "operator", "action", "status", "targetName", "time", "detail"}) {
                assertNotNull("条目缺少字段 " + key + "：" + entry, entry.get(key));
            }
        }
        // 工单条目：EXECUTED → 操作者取 executor、动作取执行
        JSONObject second = all.get(1);
        assertEquals("SQL-2", second.getString("id"));
        assertEquals(AuditQueryService.SOURCE_SQL_TICKET, second.getString("source"));
        assertEquals("dave", second.getString("operator"));
        assertEquals("执行", second.getString("action"));
        JSONObject third = all.get(2);
        assertEquals("SQL-1", third.getString("id"));
        assertEquals("carl", third.getString("operator"));
        assertEquals("提交", third.getString("action"));
        // 时间降序
        for (int i = 1; i < all.size(); i++) {
            assertTrue(all.get(i - 1).getString("time").compareTo(all.get(i).getString("time")) >= 0);
        }
    }

    @Test
    public void filterByOperatorFuzzyCaseInsensitive() {
        Map<String, String> p = new HashMap<>();
        p.put("operator", "ALI");
        List<JSONObject> out = service().query(p);
        assertEquals(2, out.size());
        for (JSONObject entry : out) {
            assertEquals("alice", entry.getString("operator"));
        }
    }

    @Test
    public void filterBySourceEtlOnly() {
        Map<String, String> p = new HashMap<>();
        p.put("source", "ETL");
        List<JSONObject> out = service().query(p);
        assertEquals(3, out.size());
        for (JSONObject entry : out) {
            assertEquals(AuditQueryService.SOURCE_ETL, entry.getString("source"));
        }
    }

    @Test
    public void filterByTimeWindowInclusiveBoundary() {
        Map<String, String> window = new HashMap<>();
        window.put("beginTime", "2026-12-21 00:00:00");
        window.put("endTime", "2026-12-21 23:59:59");
        List<JSONObject> out = service().query(window);
        assertEquals(2, out.size());
        assertEquals("SQL-1", out.get(0).getString("id"));
        assertEquals("RUN-2", out.get(1).getString("id"));
        // 闭区间：begin == end == 某条记录时间时该条包含
        Map<String, String> point = new HashMap<>();
        point.put("beginTime", "2026-12-20 10:00:00");
        point.put("endTime", "2026-12-20 10:00:00");
        List<JSONObject> single = service().query(point);
        assertEquals(1, single.size());
        assertEquals("RUN-1", single.get(0).getString("id"));
    }

    @Test
    public void limitTruncationAndMissingFiles() {
        Map<String, String> p = new HashMap<>();
        p.put("limit", "2");
        List<JSONObject> out = service().query(p);
        assertEquals(2, out.size());
        assertEquals("RUN-3", out.get(0).getString("id"));
        assertEquals("SQL-2", out.get(1).getString("id"));
        // 两个源文件都不存在 → 空列表
        Path missing = dir.resolve("missing");
        AuditQueryService empty = new AuditQueryService(
                missing.resolve("etl-pipeline-runs.json").toString(),
                missing.resolve("sql-tickets.json").toString());
        assertTrue(empty.query(new HashMap<String, String>()).isEmpty());
    }

    @Test
    public void corruptTicketsFileTolerated() throws Exception {
        write(ticketsFile, "{\"broken\": [not json");
        List<JSONObject> all = service().query(new HashMap<String, String>());
        assertEquals(3, all.size());
        for (JSONObject entry : all) {
            assertEquals(AuditQueryService.SOURCE_ETL, entry.getString("source"));
        }
        Map<String, String> p = new HashMap<>();
        p.put("source", "SQL_TICKET");
        assertTrue(service().query(p).isEmpty());
    }

    private static void write(Path file, String text) throws Exception {
        Files.write(file, text.getBytes(StandardCharsets.UTF_8));
    }

    private static void deleteRecursively(Path root) throws Exception {
        if (root == null || !Files.exists(root)) {
            return;
        }
        try (java.util.stream.Stream<Path> children = Files.walk(root)) {
            children.sorted(java.util.Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.delete(path);
                } catch (Exception ignore) {
                    // ignore
                }
            });
        }
    }
}
