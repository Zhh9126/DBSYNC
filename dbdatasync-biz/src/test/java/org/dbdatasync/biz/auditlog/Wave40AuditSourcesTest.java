package org.dbdatasync.biz.auditlog;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

/**
 * Wave40-A：CONFIG / CONNECTOR 审计源。
 */
public class Wave40AuditSourcesTest {

    private static String tmp() throws Exception {
        return Files.createTempDirectory("w40a").resolve("op.json").toString();
    }

    @Test
    public void configAndConnectorSourcesFilteredIndependently() throws Exception {
        String op = tmp();
        OperationRecorder rec = new OperationRecorder(op);
        rec.record("CONFIG", "admin", "用户管理", "alice", "新增用户", "SUCCESS");
        rec.record("CONNECTOR", "admin", "连接器变更", "MySQL-170", "编辑连接器", "SUCCESS");
        AuditQueryService svc = new AuditQueryService(tmp() + ".etl", tmp() + ".ticket", op);
        Map<String, String> f1 = new HashMap<>();
        f1.put("source", "CONFIG");
        List<JSONObject> configs = svc.query(f1);
        assertEquals(1, configs.size());
        assertEquals("CONFIG", configs.get(0).getString("source"));
        assertEquals("用户管理", configs.get(0).getString("action"));
        Map<String, String> f2 = new HashMap<>();
        f2.put("source", "CONNECTOR");
        List<JSONObject> conns = svc.query(f2);
        assertEquals(1, conns.size());
        assertEquals("MySQL-170", conns.get(0).getString("targetName"));
    }

    @Test
    public void allSourcesMergedWhenNoFilter() throws Exception {
        String op = tmp();
        OperationRecorder rec = new OperationRecorder(op);
        rec.record("CONFIG", "a", "用户管理", "u1", "删除用户", "SUCCESS");
        rec.record("CONNECTOR", "b", "连接器变更", "c1", "新增连接器", "SUCCESS");
        rec.record("LOGIN", "c", "登录", "控制台", "登录成功", "SUCCESS");
        AuditQueryService svc = new AuditQueryService(tmp() + ".etl", tmp() + ".ticket", op);
        List<JSONObject> all = svc.query(new HashMap<String, String>());
        assertEquals(3, all.size());
        assertEquals("LOGIN", all.get(2).getString("source"));
        assertEquals("CONNECTOR", all.get(1).getString("source"));
        assertEquals("CONFIG", all.get(0).getString("source"));
    }

    @Test
    public void ringBufferEvictsOldestAcrossSources() throws Exception {
        String op = tmp();
        OperationRecorder rec = new OperationRecorder(op);
        for (int i = 0; i < 550; i++) {
            rec.record("LOGIN", "u" + i, "登录", "控制台", "第" + i + "次", "SUCCESS");
        }
        for (int i = 0; i < 50; i++) {
            rec.record("CONFIG", "cfg" + i, "用户管理", "u", "批量", "SUCCESS");
        }
        JSONArray arr = JSON.parseArray(new String(Files.readAllBytes(Paths.get(op)), StandardCharsets.UTF_8));
        assertEquals(500, arr.size());
        assertEquals("CONFIG", arr.getJSONObject(499).getString("source"));
        assertEquals("cfg49", arr.getJSONObject(499).getString("operator"));
        // 最早的 LOGIN 已被淘汰（u0 不在文件中）
        String text = new String(Files.readAllBytes(Paths.get(op)), StandardCharsets.UTF_8);
        assertFalse(text.contains("\"u0\""));
        Path path = Paths.get(op);
        assertTrue(Files.exists(path));
    }
}
