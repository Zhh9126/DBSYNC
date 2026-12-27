package org.dbdatasync.biz.auditlog;

import com.alibaba.fastjson2.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * Wave56-B：审计查询按动作筛选（action 忽略大小写模糊匹配、空=全部、与 status 组合、导出分页自动继承）。
 */
public class Wave56AuditActionFilterTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private AuditQueryService newService() throws Exception {
        File dir = tmp.newFolder();
        Path opLog = new File(dir, "operation-logs.json").toPath();
        String[] actions = {"登录", "登录失败", "回滚执行", "LoginOk", "配置导入"};
        String[] statuses = {"SUCCESS", "FAILED", "SUCCESS", "SUCCESS", "SUCCESS"};
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < actions.length; i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append("{\"id\":\"OP-").append(i).append("\",\"source\":\"LOGIN\",\"operator\":\"u").append(i)
                    .append("\",\"action\":\"").append(actions[i]).append("\",\"targetName\":\"t").append(i)
                    .append("\",\"detail\":\"d").append(i)
                    .append("\",\"status\":\"").append(statuses[i])
                    .append("\",\"time\":\"2026-12-28 01:00:0").append(i).append("\"}");
        }
        sb.append(']');
        Files.write(opLog, sb.toString().getBytes(StandardCharsets.UTF_8));
        return new AuditQueryService(
                new File(dir, "no-runs.json").getPath(),
                new File(dir, "no-tickets.json").getPath(),
                opLog.toString());
    }

    private static Map<String, String> params(String... kv) {
        Map<String, String> m = new HashMap<String, String>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            m.put(kv[i], kv[i + 1]);
        }
        return m;
    }

    @Test
    public void actionFuzzyCaseInsensitive() throws Exception {
        AuditQueryService svc = newService();

        List<JSONObject> login = svc.query(params("action", "登录"));
        assertEquals(2, login.size());
        for (JSONObject o : login) {
            assertTrue(o.getString("action").contains("登录"));
        }

        assertEquals(1, svc.query(params("action", "login")).size());
        assertEquals(1, svc.query(params("action", "失败")).size());
        assertEquals(5, svc.query(new HashMap<String, String>()).size());
        assertTrue(svc.query(params("action", "不存在的动作")).isEmpty());
    }

    @Test
    public void actionCombinesWithStatusAndExportInherits() throws Exception {
        AuditQueryService svc = newService();

        List<JSONObject> failedLogin = svc.query(params("action", "登录", "status", "FAILED"));
        assertEquals(1, failedLogin.size());
        assertEquals("登录失败", failedLogin.get(0).getString("action"));

        JSONObject page = svc.exportPage(params("action", "登录"));
        assertEquals(2, page.getIntValue("total"));
        assertEquals(2, page.getIntValue("rows"));

        JSONObject all = svc.exportAll(params("action", "login"), 100);
        assertEquals(1, all.getIntValue("total"));
    }
}
