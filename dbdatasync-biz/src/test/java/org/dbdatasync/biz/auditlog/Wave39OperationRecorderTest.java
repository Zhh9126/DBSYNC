package org.dbdatasync.biz.auditlog;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.Assert.*;

/**
 * Wave39-A：操作记录器与审计源扩展（LOGIN）。
 */
public class Wave39OperationRecorderTest {

    private static String tmp() throws Exception {
        return Files.createTempDirectory("wave39-rec").resolve("op-logs.json").toString();
    }

    @Test
    public void recordWritesUnifiedEntry() throws Exception {
        String path = tmp();
        OperationRecorder rec = new OperationRecorder(path);
        rec.record("LOGIN", "alice", "登录", "控制台", "登录成功", "SUCCESS");
        rec.record("CONFIG", "bob", "修改配置", "严格安全模式", "开启", "SUCCESS");
        JSONArray arr = JSON.parseArray(new String(Files.readAllBytes(Paths.get(path)), StandardCharsets.UTF_8));
        assertEquals(2, arr.size());
        JSONObject first = arr.getJSONObject(0);
        assertTrue(first.getString("id").startsWith("OP-"));
        assertEquals("LOGIN", first.getString("source"));
        assertEquals("alice", first.getString("operator"));
        assertEquals("登录", first.getString("action"));
        assertNotNull(first.getString("time"));
        JSONObject second = arr.getJSONObject(1);
        assertEquals("CONFIG", second.getString("source"));
        assertEquals("修改配置", second.getString("action"));
    }

    @Test
    public void invalidSourceRejectedAndDefaultsApplied() throws Exception {
        OperationRecorder rec = new OperationRecorder(tmp() + ".missing");
        try {
            rec.record("DDL", "a", "b", "c", "d", "e");
            fail("非法 source 应抛错");
        } catch (IllegalArgumentException expected) {
        }
        // null 参数默认值安全
        rec.record("LOGIN", null, null, null, null, null);
    }

    @Test
    public void keepsLatestFiveHundredEntries() throws Exception {
        String path = tmp();
        OperationRecorder rec = new OperationRecorder(path);
        for (int i = 0; i < 520; i++) {
            rec.record("LOGIN", "user" + i, "登录", "控制台", "第" + i + "次", "SUCCESS");
        }
        JSONArray arr = JSON.parseArray(new String(Files.readAllBytes(Paths.get(path)), StandardCharsets.UTF_8));
        assertEquals(500, arr.size());
        assertEquals("user20", arr.getJSONObject(0).getString("operator"));
        assertEquals("user519", arr.getJSONObject(499).getString("operator"));
    }

    @Test
    public void auditQueryMergesLoginSourceWithFiltering() throws Exception {
        String dir = Files.createTempDirectory("wave39-q").toString();
        String etlPath = dir + "/etl-runs.json";
        String opPath = dir + "/operation-logs.json";
        Files.write(Paths.get(etlPath), ("[{\"runId\":\"RUN-1\",\"pipelineId\":\"P1\",\"pipelineName\":\"管道1\",\"trigger\":\"MANUAL\","
                + "\"operator\":\"alice\",\"status\":\"SUCCESS\",\"startedAt\":\"2026-12-27 10:00:00\","
                + "\"finishedAt\":\"2026-12-27 10:00:05\",\"elapsedMillis\":5,\"message\":\"ok\",\"results\":[]}]").getBytes(StandardCharsets.UTF_8));
        OperationRecorder rec = new OperationRecorder(opPath);
        rec.record("LOGIN", "bob", "登录", "控制台", "登录成功", "SUCCESS");
        rec.record("LOGIN", "alice", "登录", "控制台", "登录成功", "SUCCESS");
        AuditQueryService svc = new AuditQueryService(etlPath, dir + "/tickets-missing.json", opPath);
        List<JSONObject> all = svc.query(new java.util.HashMap<String, String>());
        assertEquals(3, all.size());
        // 时间降序（登录在 ETL 之后写入）
        assertEquals("LOGIN", all.get(0).getString("source"));
        // source 过滤
        java.util.Map<String, String> f = new java.util.HashMap<String, String>();
        f.put("source", "LOGIN");
        List<JSONObject> logins = svc.query(f);
        assertEquals(2, logins.size());
        for (JSONObject l : logins) {
            assertEquals("LOGIN", l.getString("source"));
        }
        // operator 过滤
        java.util.Map<String, String> o = new java.util.HashMap<String, String>();
        o.put("operator", "bob");
        assertEquals(1, svc.query(o).size());
    }

    @Test
    public void concurrentRecordLosesNothing() throws Exception {
        final String path = tmp();
        final OperationRecorder rec = new OperationRecorder(path);
        Set<Thread> threads = new HashSet<>();
        for (int t = 0; t < 2; t++) {
            final int base = t * 50;
            Thread th = new Thread(() -> {
                for (int i = 0; i < 50; i++) {
                    rec.record("LOGIN", "u" + (base + i), "登录", "控制台", "批量", "SUCCESS");
                }
            });
            th.start();
            threads.add(th);
        }
        for (Thread th : threads) {
            th.join();
        }
        JSONArray arr = JSON.parseArray(new String(Files.readAllBytes(Paths.get(path)), StandardCharsets.UTF_8));
        assertEquals(100, arr.size());
    }
}
