package org.dbdatasync.biz.sqlticket;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public class Wave33SqlAuditServiceTest {

    private final SqlAuditService audit = new SqlAuditService();

    private static boolean has(List<SqlAuditIssue> issues, String code) {
        for (SqlAuditIssue issue : issues) {
            if (code.equals(issue.getCode())) {
                return true;
            }
        }
        return false;
    }

    @Test
    public void emptySqlBlocked() {
        SqlAuditReport r = audit.audit("   ");
        assertFalse(r.isPassed());
        assertEquals("HIGH", r.getRiskLevel());
        assertEquals(1, r.getBlockCount());
        assertTrue(has(r.getIssues(), "SQL_EMPTY"));
        assertFalse(audit.audit(null).isPassed());
    }

    @Test
    public void multiStatementBlockedButTrailingSemicolonAllowed() {
        assertFalse(audit.audit("SELECT 1; DELETE FROM t").isPassed());
        assertTrue(has(audit.audit("SELECT 1; DELETE FROM t").getIssues(), "MULTI_STATEMENT"));
        SqlAuditReport trailing = audit.audit("SELECT a FROM t LIMIT 1;");
        assertTrue(trailing.isPassed());
        assertFalse(has(trailing.getIssues(), "MULTI_STATEMENT"));
        SqlAuditReport literal = audit.audit("UPDATE t SET name = 'a;b' WHERE id = 1");
        assertTrue(literal.isPassed());
        assertFalse(has(literal.getIssues(), "MULTI_STATEMENT"));
    }

    @Test
    public void updateAndDeleteRequireTopLevelWhere() {
        SqlAuditReport update = audit.audit("UPDATE t_user SET phone = '13800000000'");
        assertFalse(update.isPassed());
        assertEquals("UPDATE", update.getSqlType());
        assertEquals("HIGH", update.getRiskLevel());
        assertTrue(has(update.getIssues(), "MISSING_WHERE"));

        SqlAuditReport delete = audit.audit("DELETE FROM t_user");
        assertFalse(delete.isPassed());
        assertTrue(has(delete.getIssues(), "MISSING_WHERE"));

        SqlAuditReport safe = audit.audit("UPDATE t_user SET phone = '13800000000' WHERE id = 1");
        assertTrue(safe.isPassed());
        assertEquals("MEDIUM", safe.getRiskLevel());
        assertTrue(has(safe.getIssues(), "DML_NO_LIMIT"));

        SqlAuditReport withLimit = audit.audit("DELETE FROM t_user WHERE id = 1 LIMIT 1");
        assertTrue(withLimit.isPassed());
        assertFalse(has(withLimit.getIssues(), "DML_NO_LIMIT"));
    }

    @Test
    public void subqueryWhereDoesNotCountAsMainWhere() {
        SqlAuditReport r = audit.audit("DELETE FROM t_user WHERE_NOT_USED (SELECT id FROM t_user WHERE id = 1)");
        assertFalse(r.isPassed());
    }

    @Test
    public void tautologyWhereBlocked() {
        String[] sqls = {
                "UPDATE t_user SET status = 0 WHERE 1 = 1",
                "DELETE FROM t_user WHERE id > 0 OR 1 = 1",
                "DELETE FROM t_user WHERE id > 0 OR TRUE",
                "DELETE FROM t_user WHERE id > 0 OR 'a' = 'a'"
        };
        for (String sql : sqls) {
            SqlAuditReport r = audit.audit(sql);
            assertFalse("should block: " + sql, r.isPassed());
            assertTrue("TAUTOLOGY_WHERE missing: " + sql, has(r.getIssues(), "TAUTOLOGY_WHERE"));
        }
    }

    @Test
    public void selectRules() {
        SqlAuditReport star = audit.audit("SELECT * FROM t_user");
        assertTrue(star.isPassed());
        assertEquals("SELECT", star.getSqlType());
        assertEquals("MEDIUM", star.getRiskLevel());
        assertTrue(has(star.getIssues(), "SELECT_STAR"));
        assertTrue(has(star.getIssues(), "SELECT_NO_LIMIT"));

        SqlAuditReport starLimit = audit.audit("SELECT * FROM t_user LIMIT 10");
        assertTrue(has(starLimit.getIssues(), "SELECT_STAR"));
        assertFalse(has(starLimit.getIssues(), "SELECT_NO_LIMIT"));

        SqlAuditReport explicit = audit.audit("SELECT id, name FROM t_user LIMIT 5");
        assertTrue(explicit.isPassed());
        assertEquals("LOW", explicit.getRiskLevel());
        assertTrue(explicit.getIssues().isEmpty());

        SqlAuditReport noLimit = audit.audit("SELECT id, name FROM t_user");
        assertTrue(has(noLimit.getIssues(), "SELECT_NO_LIMIT"));

        SqlAuditReport aggregate = audit.audit("SELECT COUNT(*) FROM t_user");
        assertFalse(has(aggregate.getIssues(), "SELECT_NO_LIMIT"));
        assertFalse(has(aggregate.getIssues(), "SELECT_STAR"));
    }

    @Test
    public void insertRules() {
        SqlAuditReport values = audit.audit("INSERT INTO t_user VALUES (1, 'a')");
        assertTrue(values.isPassed());
        assertTrue(has(values.getIssues(), "INSERT_NO_COLUMNS"));

        SqlAuditReport selectInsert = audit.audit("INSERT INTO t_user SELECT * FROM backup_user");
        assertTrue(has(selectInsert.getIssues(), "INSERT_NO_COLUMNS"));

        SqlAuditReport columns = audit.audit("INSERT INTO t_user (id, name) VALUES (1, 'a')");
        assertTrue(columns.isPassed());
        assertFalse(has(columns.getIssues(), "INSERT_NO_COLUMNS"));
    }

    @Test
    public void ddlRules() {
        SqlAuditReport dropTable = audit.audit("DROP TABLE old_user");
        assertTrue(dropTable.isPassed());
        assertEquals("HIGH", dropTable.getRiskLevel());
        assertTrue(has(dropTable.getIssues(), "DROP_TABLE"));

        SqlAuditReport dropDb = audit.audit("DROP DATABASE prod");
        assertFalse(dropDb.isPassed());
        assertTrue(has(dropDb.getIssues(), "DROP_DATABASE"));

        SqlAuditReport truncate = audit.audit("TRUNCATE TABLE t_user");
        assertEquals("HIGH", truncate.getRiskLevel());
        assertTrue(has(truncate.getIssues(), "TRUNCATE_TABLE"));

        SqlAuditReport createNoPk = audit.audit("CREATE TABLE t_new (id bigint, name varchar(64))");
        assertTrue(createNoPk.isPassed());
        assertEquals("MEDIUM", createNoPk.getRiskLevel());
        assertTrue(has(createNoPk.getIssues(), "CREATE_TABLE_NO_PRIMARY_KEY"));

        SqlAuditReport createWithPk = audit.audit("CREATE TABLE t_new (id bigint PRIMARY KEY, name varchar(64))");
        assertTrue(createWithPk.isPassed());
        assertFalse(has(createWithPk.getIssues(), "CREATE_TABLE_NO_PRIMARY_KEY"));

        SqlAuditReport alterDrop = audit.audit("ALTER TABLE t_user DROP COLUMN legacy");
        assertEquals("HIGH", alterDrop.getRiskLevel());
        assertTrue(has(alterDrop.getIssues(), "ALTER_DROP_COLUMN"));
        assertTrue(has(alterDrop.getIssues(), "SELECT_NO_LIMIT") == false);
    }

    @Test
    public void dangerousStatementsBlocked() {
        String[] blocked = {
                "SELECT * FROM t_user INTO OUTFILE '/tmp/a'",
                "LOAD DATA INFILE '/tmp/a' INTO TABLE t_user",
                "GRANT ALL ON *.* TO 'u'@'%'",
                "REVOKE SELECT ON db.* FROM 'u'@'%'",
                "DROP SCHEMA prod",
                "SELECT LOAD_FILE('/etc/passwd')",
                "CREATE USER 'x'@'%'",
                "ALTER USER 'x'@'%'"
        };
        for (String sql : blocked) {
            SqlAuditReport r = audit.audit(sql);
            assertFalse("should block: " + sql, r.isPassed());
            assertEquals("HIGH", r.getRiskLevel());
            assertTrue(has(r.getIssues(), "MULTI_STATEMENT") == false);
        }
    }

    @Test
    public void infoAndWarningRules() {
        SqlAuditReport notIn = audit.audit("SELECT a FROM t_user WHERE a NOT IN (SELECT b FROM t_other) LIMIT 10");
        assertTrue(notIn.isPassed());
        assertTrue(has(notIn.getIssues(), "NOT_IN_SUBQUERY"));
        SqlAuditIssue info = null;
        for (SqlAuditIssue issue : notIn.getIssues()) {
            if ("NOT_IN_SUBQUERY".equals(issue.getCode())) {
                info = issue;
            }
        }
        assertNotNull(info);
        assertEquals("INFO", info.getLevel());

        SqlAuditReport rand = audit.audit("SELECT a FROM t_user ORDER BY RAND() LIMIT 10");
        assertTrue(rand.isPassed());
        assertTrue(has(rand.getIssues(), "RAND_FUNCTION"));
    }

    @Test
    public void stringsAndCommentsAreNotTreatedAsSqlKeywords() {
        SqlAuditReport r = audit.audit("SELECT 'DROP TABLE x; DELETE' AS note FROM t_user LIMIT 1");
        assertTrue(r.isPassed());
        assertFalse(has(r.getIssues(), "DROP_TABLE"));
        assertFalse(has(r.getIssues(), "MULTI_STATEMENT"));

        SqlAuditReport comment = audit.audit("SELECT a FROM t_user /* DELETE FROM t_user */ LIMIT 1");
        assertTrue(comment.isPassed());
        assertFalse(has(comment.getIssues(), "MULTI_STATEMENT"));

        SqlAuditReport lineComment = audit.audit("UPDATE t_user SET a = 1 WHERE id = 2 -- comment");
        assertTrue(lineComment.isPassed());
    }

    @Test
    public void cteSelectAndDmlAreClassified() {
        SqlAuditReport cteSelect = audit.audit("WITH x AS (SELECT 1) SELECT a FROM x LIMIT 5");
        assertTrue(cteSelect.isPassed());
        assertEquals("SELECT", cteSelect.getSqlType());

        SqlAuditReport cteDelete = audit.audit("WITH x AS (SELECT id FROM t_user) DELETE FROM t_user");
        assertEquals("DELETE", cteDelete.getSqlType());
        assertFalse(cteDelete.isPassed());
        assertTrue(has(cteDelete.getIssues(), "MISSING_WHERE"));

        SqlAuditReport cteUpdate = audit.audit("WITH x AS (SELECT id FROM t_user) UPDATE t_user SET a = 1 WHERE id = 2");
        assertEquals("UPDATE", cteUpdate.getSqlType());
        assertTrue(cteUpdate.isPassed());
    }

    @Test
    public void unclosedQuoteOrCommentBlocked() {
        SqlAuditReport quote = audit.audit("UPDATE t_user SET name = 'abc WHERE id = 1");
        assertFalse(quote.isPassed());
        assertTrue(has(quote.getIssues(), "SQL_UNCLOSED"));

        SqlAuditReport comment = audit.audit("SELECT a FROM t_user /* comment");
        assertFalse(comment.isPassed());
        assertTrue(has(comment.getIssues(), "SQL_UNCLOSED"));
    }
}
