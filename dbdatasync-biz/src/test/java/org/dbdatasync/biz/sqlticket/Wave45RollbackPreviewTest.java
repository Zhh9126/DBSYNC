package org.dbdatasync.biz.sqlticket;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import org.dbdatasync.biz.dblink.DbLinkConnectionSource;
import org.junit.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.util.Collections;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Wave45-B：SQL 工单回滚预览 buildRollback 的行为测试（静态模板，不触库）。
 */
public class Wave45RollbackPreviewTest {

    @Test
    public void updateParseBuildsReverseUpdateAndSnapshot() throws Exception {
        SqlTicketService service = new SqlTicketService(new FakeDb(), newStorePath());
        SqlTicket t = service.submit("更新用户", "c1", "MySQL-主库", "dbsync",
                "UPDATE t_user SET status = 1, remark = '停用' WHERE id = 101", "alice", true);

        JSONObject preview = service.buildRollback(t.getId(), false);

        assertEquals(t.getId(), preview.getString("ticketId"));
        assertEquals(SqlTicketService.STATUS_PENDING, preview.getString("ticketStatus"));
        assertNotNull(preview.getString("generatedAt"));
        JSONArray items = preview.getJSONArray("items");
        assertEquals(1, items.size());
        JSONObject item = items.getJSONObject(0);
        assertEquals(1, item.getIntValue("index"));
        assertEquals("UPDATE", item.getString("type"));
        assertEquals("UPDATE t_user SET status = 1, remark = '停用' WHERE id = 101", item.getString("statement"));
        assertEquals("UPDATE t_user SET status = :old_status, remark = :old_remark WHERE id = 101",
                item.getString("rollbackSql"));
        assertEquals("SELECT * FROM t_user WHERE id = 101", item.getString("snapshotSql"));
        assertTrue(item.getString("note").contains("快照"));
    }

    @Test
    public void deleteParseBuildsSnapshotAndInsertTemplate() throws Exception {
        SqlTicketService service = new SqlTicketService(new FakeDb(), newStorePath());
        SqlTicket t = service.submit("清理日志", "c1", "MySQL-主库", "dbsync",
                "DELETE FROM t_log WHERE created_at < '2026-01-01'", "alice", true);

        JSONObject preview = service.buildRollback(t.getId());

        JSONArray items = preview.getJSONArray("items");
        assertEquals(1, items.size());
        JSONObject item = items.getJSONObject(0);
        assertEquals("DELETE", item.getString("type"));
        assertEquals("DELETE FROM t_log WHERE created_at < '2026-01-01'", item.getString("statement"));
        assertEquals("INSERT INTO t_log /* 列清单与值取自快照 */ VALUES (?)", item.getString("rollbackSql"));
        assertEquals("SELECT * FROM t_log WHERE created_at < '2026-01-01'", item.getString("snapshotSql"));
        assertTrue(item.getString("note").contains("快照"));
    }

    @Test
    public void mixedStatementsSkipNonDml() throws Exception {
        SqlTicketService service = serviceWithStoredTicket(
                "SELECT id FROM t_user WHERE id = 1; "
                        + "CREATE TABLE t_bak (id INT); "
                        + "DELETE FROM t_log WHERE day = '2026-01-01'");

        JSONObject preview = service.buildRollback("SQL-STORED-1");

        assertEquals("SQL-STORED-1", preview.getString("ticketId"));
        assertEquals(SqlTicketService.STATUS_EXECUTED, preview.getString("ticketStatus"));
        JSONArray items = preview.getJSONArray("items");
        assertEquals(3, items.size());

        JSONObject select = items.getJSONObject(0);
        assertEquals("SELECT", select.getString("type"));
        assertNull(select.getString("rollbackSql"));
        assertNull(select.getString("snapshotSql"));
        assertTrue(select.getString("note").contains("无需回滚"));

        JSONObject create = items.getJSONObject(1);
        assertEquals("CREATE", create.getString("type"));
        assertNull(create.getString("rollbackSql"));
        assertTrue(create.getString("note").contains("人工编写"));

        JSONObject delete = items.getJSONObject(2);
        assertEquals("DELETE", delete.getString("type"));
        assertEquals("INSERT INTO t_log /* 列清单与值取自快照 */ VALUES (?)", delete.getString("rollbackSql"));
        assertEquals("SELECT * FROM t_log WHERE day = '2026-01-01'", delete.getString("snapshotSql"));
    }

    @Test
    public void parseFailureDoesNotBreakOthers() throws Exception {
        SqlTicketService service = serviceWithStoredTicket(
                "UPDATE t_user SET status = 1; DELETE FROM t_order WHERE id = 9");

        JSONObject preview = service.buildRollback("SQL-STORED-1");

        JSONArray items = preview.getJSONArray("items");
        assertEquals(2, items.size());
        JSONObject broken = items.getJSONObject(0);
        assertEquals("UPDATE", broken.getString("type"));
        assertNull(broken.getString("rollbackSql"));
        assertNull(broken.getString("snapshotSql"));
        assertTrue(broken.getString("note").contains("无法解析"));
        assertTrue(broken.getString("note").contains("人工编写"));

        JSONObject ok = items.getJSONObject(1);
        assertEquals("DELETE", ok.getString("type"));
        assertEquals("SELECT * FROM t_order WHERE id = 9", ok.getString("snapshotSql"));
    }

    @Test
    public void ticketNotFoundThrows() throws Exception {
        SqlTicketService service = new SqlTicketService(new FakeDb(), newStorePath());
        try {
            service.buildRollback("SQL-NOT-EXISTS");
            fail("ticket must exist");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage().contains("工单不存在"));
        }
    }

    @Test
    public void semicolonInsideStringDoesNotSplit() throws Exception {
        SqlTicketService service = serviceWithStoredTicket(
                "UPDATE t_user SET remark = 'a;b' WHERE id = 1");

        JSONObject preview = service.buildRollback("SQL-STORED-1");

        JSONArray items = preview.getJSONArray("items");
        assertEquals(1, items.size());
        JSONObject item = items.getJSONObject(0);
        assertEquals("UPDATE", item.getString("type"));
        assertEquals("UPDATE t_user SET remark = :old_remark WHERE id = 1", item.getString("rollbackSql"));
        assertEquals("SELECT * FROM t_user WHERE id = 1", item.getString("snapshotSql"));
    }

    private static String newStorePath() throws IOException {
        Path dir = Files.createTempDirectory("wave45-rollback");
        return dir.resolve("tickets.json").toString();
    }

    private static SqlTicketService serviceWithStoredTicket(String sql) throws IOException {
        String storePath = newStorePath();
        SqlTicketStore store = new SqlTicketStore(storePath);
        SqlTicket ticket = new SqlTicket();
        ticket.setId("SQL-STORED-1");
        ticket.setStatus(SqlTicketService.STATUS_EXECUTED);
        ticket.setSqlText(sql);
        store.save(Collections.singletonList(ticket));
        return new SqlTicketService(new FakeDb(), storePath);
    }

    private static final class FakeDb implements DbLinkConnectionSource {
        @Override
        public Connection open(String connectorId) {
            throw new UnsupportedOperationException("rollback preview must not touch db");
        }
    }
}
