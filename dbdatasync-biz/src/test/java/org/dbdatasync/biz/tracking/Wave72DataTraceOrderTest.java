package org.dbdatasync.biz.tracking;

import com.alibaba.fastjson2.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * Wave72：数据追踪排序方向（order=asc 时间升序、其余默认 desc 降序、忽略大小写），
 * 查询与 CSV 导出统一继承；旧 3 参 trace/exportCsv 保持默认降序兼容。
 */
public class Wave72DataTraceOrderTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private DataTraceService newService() throws Exception {
        File dir = tmp.newFolder();
        String tickets = "["
                + "{\"id\":\"W72T1\",\"title\":\"早\",\"sqlText\":\"UPDATE t_x SET a=1\",\"sqlType\":\"UPDATE\","
                + "\"status\":\"EXECUTED\",\"submitter\":\"a\",\"createdAt\":\"2026-12-28 01:00:00\"},"
                + "{\"id\":\"W72T2\",\"title\":\"晚\",\"sqlText\":\"DELETE FROM t_x\",\"sqlType\":\"DELETE\","
                + "\"status\":\"PENDING\",\"submitter\":\"b\",\"createdAt\":\"2026-12-28 03:00:00\"}"
                + "]";
        Files.write(new File(dir, "sql-tickets.json").toPath(), tickets.getBytes(StandardCharsets.UTF_8));
        return new DataTraceService(
                new File(dir, "sql-tickets.json").getAbsolutePath(),
                new File(dir, "no-runs.json").getAbsolutePath(),
                new File(dir, "no-logs.json").getAbsolutePath());
    }

    @Test
    public void traceOrderAscDescAndCaseInsensitive() throws Exception {
        DataTraceService svc = newService();

        JSONObject desc = svc.trace("", "", 100);
        assertEquals("desc", desc.getString("order"));
        assertEquals("2026-12-28 03:00:00", desc.getJSONArray("items").getJSONObject(0).getString("time"));
        assertEquals("2026-12-28 01:00:00", desc.getJSONArray("items").getJSONObject(1).getString("time"));

        JSONObject asc = svc.trace("", "", 100, "asc");
        assertEquals("asc", asc.getString("order"));
        assertEquals("2026-12-28 01:00:00", asc.getJSONArray("items").getJSONObject(0).getString("time"));
        assertEquals("2026-12-28 03:00:00", asc.getJSONArray("items").getJSONObject(1).getString("time"));

        JSONObject ascUpper = svc.trace("", "", 100, "ASC");
        assertEquals("asc", ascUpper.getString("order"));
        assertEquals("2026-12-28 01:00:00", ascUpper.getJSONArray("items").getJSONObject(0).getString("time"));

        JSONObject other = svc.trace("", "", 100, "whatever");
        assertEquals("desc", other.getString("order"));
        assertEquals("2026-12-28 03:00:00", other.getJSONArray("items").getJSONObject(0).getString("time"));
    }

    @Test
    public void exportCsvInheritsOrder() throws Exception {
        DataTraceService svc = newService();

        String ascCsv = svc.exportCsv("", "", 100, "asc");
        String[] ascRows = ascCsv.substring(1).split("\r\n");
        assertTrue(ascRows[1], ascRows[1].contains("2026-12-28 01:00:00"));
        assertTrue(ascRows[2], ascRows[2].contains("2026-12-28 03:00:00"));

        String descCsv = svc.exportCsv("", "", 100);
        String[] descRows = descCsv.substring(1).split("\r\n");
        assertTrue(descRows[1], descRows[1].contains("2026-12-28 03:00:00"));
        assertTrue(descRows[2], descRows[2].contains("2026-12-28 01:00:00"));
    }
}
