package org.dbdatasync.biz.etl;

import com.alibaba.fastjson2.JSONObject;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;

import static org.junit.Assert.*;

/**
 * Wave41-A：ETL 通知查询服务（list 倒序/过滤/limit、clear 权限与容错）。
 */
public class Wave41NoticeQueryTest {

    @Test
    public void listReturnsNewestFirst() throws Exception {
        String store = store();
        DefaultEtlNoticeSender sender = new DefaultEtlNoticeSender(store);
        sender.send("管道启动", "准备工作完成", "admin");
        sender.send("管道完成", "订单汇总已完成", "admin");
        sender.send("管道告警", "节点执行失败", "admin");
        EtlNoticeQueryService service = new EtlNoticeQueryService(store);
        List<JSONObject> list = service.list(null, 50);
        assertEquals(3, list.size());
        assertEquals("管道告警", list.get(0).getString("title"));
        assertEquals("管道完成", list.get(1).getString("title"));
        assertEquals("管道启动", list.get(2).getString("title"));
        assertNotNull(list.get(0).getString("time"));
        assertNotNull(list.get(0).getString("id"));
    }

    @Test
    public void listFiltersByReceiver() throws Exception {
        String store = store();
        DefaultEtlNoticeSender sender = new DefaultEtlNoticeSender(store);
        sender.send("通知一", "给管理员的", "admin");
        sender.send("通知二", "给运维的", "ops");
        sender.send("通知三", "又给管理员的", "admin");
        EtlNoticeQueryService service = new EtlNoticeQueryService(store);
        List<JSONObject> admins = service.list("admin", 50);
        assertEquals(2, admins.size());
        assertEquals("通知三", admins.get(0).getString("title"));
        for (JSONObject n : admins) {
            assertEquals("admin", n.getString("receiver"));
        }
        List<JSONObject> ops = service.list("ops", 50);
        assertEquals(1, ops.size());
        assertEquals("通知二", ops.get(0).getString("title"));
        assertTrue(service.list("nobody", 50).isEmpty());
    }

    @Test
    public void listTruncatesByLimit() throws Exception {
        String store = store();
        DefaultEtlNoticeSender sender = new DefaultEtlNoticeSender(store);
        for (int i = 1; i <= 5; i++) {
            sender.send("通知" + i, "内容" + i, "admin");
        }
        EtlNoticeQueryService service = new EtlNoticeQueryService(store);
        List<JSONObject> top2 = service.list(null, 2);
        assertEquals(2, top2.size());
        assertEquals("通知5", top2.get(0).getString("title"));
        assertEquals("通知4", top2.get(1).getString("title"));
        assertEquals(5, service.list(null, 0).size());
        assertEquals(5, service.list(null, 999).size());
    }

    @Test
    public void clearRemovesAllAndRejectsViewer() throws Exception {
        String store = store();
        DefaultEtlNoticeSender sender = new DefaultEtlNoticeSender(store);
        sender.send("通知一", "内容一", "admin");
        sender.send("通知二", "内容二", "admin");
        sender.send("通知三", "内容三", "admin");
        EtlNoticeQueryService service = new EtlNoticeQueryService(store);
        try {
            service.clear(false);
            fail("只读角色应抛 SecurityException");
        } catch (SecurityException e) {
            assertTrue(e.getMessage().contains("只读"));
        }
        assertEquals(3, service.list(null, 50).size());
        assertEquals(3, service.clear(true));
        assertTrue(service.list(null, 50).isEmpty());
        assertEquals("[]", new String(Files.readAllBytes(Paths.get(store)), StandardCharsets.UTF_8).trim());
    }

    @Test
    public void missingOrCorruptedStoreReturnsEmpty() throws Exception {
        EtlNoticeQueryService missing = new EtlNoticeQueryService(store());
        assertTrue(missing.list(null, 50).isEmpty());
        assertEquals(0, missing.clear(true));
        String store = store();
        Files.write(Paths.get(store), "{corrupted!!".getBytes(StandardCharsets.UTF_8));
        EtlNoticeQueryService corrupted = new EtlNoticeQueryService(store);
        assertTrue(corrupted.list(null, 50).isEmpty());
        assertTrue(corrupted.list("admin", 50).isEmpty());
    }

    private static String store() throws Exception {
        Path dir = Files.createTempDirectory("w41a");
        return dir.resolve("etl-notices.json").toString();
    }
}
