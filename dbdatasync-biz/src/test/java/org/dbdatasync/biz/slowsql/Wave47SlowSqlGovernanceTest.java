package org.dbdatasync.biz.slowsql;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * {@link SlowSqlGovernanceService} 治理状态跟踪单测（Wave47-C，纯逻辑，无 Spring 上下文）。
 *
 * @author DBDataSync
 * @version 2.1.4
 * @date 2026-12-27
 */
public class Wave47SlowSqlGovernanceTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private SlowSqlGovernanceService newService() throws Exception {
        return new SlowSqlGovernanceService(tmp.newFile("slow-sql-governance.json").getAbsolutePath());
    }

    @Test
    public void markListAndSummaryCounts() throws Exception {
        SlowSqlGovernanceService service = newService();
        JSONObject marked1 = service.mark("SELECT a", SlowSqlGovernanceService.STATUS_PENDING, "", "alice", true);
        assertEquals("PENDING", marked1.getString("status"));
        assertEquals("alice", marked1.getString("operator"));

        service.mark("SELECT b", SlowSqlGovernanceService.STATUS_OPTIMIZED, "added index", "bob", true);
        // 同 key 再标记 = 更新（仍是一条记录）
        service.mark("SELECT a", SlowSqlGovernanceService.STATUS_IGNORED, "", "alice", true);

        JSONObject list = service.list();
        JSONArray items = list.getJSONArray("items");
        assertEquals(2, items.size());
        JSONObject summary = list.getJSONObject("summary");
        assertEquals(0L, summary.getLongValue("pending"));
        assertEquals(1L, summary.getLongValue("optimized"));
        assertEquals(1L, summary.getLongValue("ignored"));

        assertEquals("IGNORED", service.statusOf("SELECT a"));
        assertEquals("OPTIMIZED", service.statusOf("SELECT b"));

        // 独立文件持久化：新实例（不同路径）互不影响
        SlowSqlGovernanceService other = new SlowSqlGovernanceService(
                tmp.newFile("other-governance.json").getAbsolutePath());
        assertNull(other.statusOf("SELECT a"));
    }

    @Test
    public void invalidStatusThrows() throws Exception {
        SlowSqlGovernanceService service = newService();
        try {
            service.mark("SELECT 1", "BAD_STATUS", "", "alice", true);
            fail("expected IllegalArgumentException");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().contains("BAD_STATUS"));
        }
        // 非法标记不落任何记录
        assertEquals(0, service.list().getJSONArray("items").size());
    }

    @Test
    public void statusOfMissingReturnsNull() throws Exception {
        SlowSqlGovernanceService service = newService();
        assertNull(service.statusOf("no-such-key"));
        // key 为空同样返回 null，不抛错
        assertNull(service.statusOf(null));
        assertEquals(0, service.list().getJSONArray("items").size());
        assertEquals(0L, service.list().getJSONObject("summary").getLongValue("pending"));
    }

    @Test
    public void viewerCannotMark() throws Exception {
        SlowSqlGovernanceService service = newService();
        try {
            service.mark("SELECT 1", SlowSqlGovernanceService.STATUS_PENDING, "", "viewer", false);
            fail("expected SecurityException");
        } catch (SecurityException expected) {
            assertTrue(expected.getMessage().contains("只读"));
        }
        assertEquals(0, service.list().getJSONArray("items").size());
    }

    @Test
    public void evictOver2000Items() throws Exception {
        File file = tmp.newFile("slow-sql-governance.json");
        SlowSqlGovernanceService service = new SlowSqlGovernanceService(file.getAbsolutePath());
        for (int i = 0; i < 2050; i++) {
            service.mark("key-" + String.format("%04d", i), SlowSqlGovernanceService.STATUS_PENDING, "", "bot", true);
        }
        JSONArray items = service.list().getJSONArray("items");
        assertEquals(SlowSqlGovernanceService.MAX_ITEMS, items.size());
        // 最旧（最先插入）的条目被 LRU 淘汰，最新仍在
        assertNull(service.statusOf("key-0000"));
        assertEquals("PENDING", service.statusOf("key-2049"));
        // 汇总只统计保留的 2000 条
        assertEquals(2000L, service.list().getJSONObject("summary").getLongValue("pending"));
    }

    @Test
    public void corruptStoreTolerated() throws Exception {
        File file = tmp.newFile("slow-sql-governance.json");
        Files.write(file.toPath(), "{not a valid json!!!".getBytes(StandardCharsets.UTF_8));
        SlowSqlGovernanceService service = new SlowSqlGovernanceService(file.getAbsolutePath());
        // 损坏容错：list 不抛错、返回空列表
        assertEquals(0, service.list().getJSONArray("items").size());
        assertNull(service.statusOf("SELECT 1"));
        // 损坏后仍可继续写入新标记（覆盖坏文件）
        service.mark("SELECT 1", SlowSqlGovernanceService.STATUS_PENDING, "after corrupt", "alice", true);
        assertEquals("PENDING", service.statusOf("SELECT 1"));
        assertEquals(1, service.list().getJSONArray("items").size());
    }
}
