package org.dbdatasync.connector.gaussdb;

import org.dbdatasync.connector.postgresql.PostgreSQLConnector;
import org.dbdatasync.sdk.listener.Listener;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Wave78：GaussDB 连接器——类型注册为 GaussDB、完整继承 PostgreSQL 能力（协议兼容），
 * log 增量未验证返回 null，仅 Timing 定时轮询可用。
 */
public class Wave78GaussDBConnectorTest {

    @Test
    public void typeAndInheritance() {
        GaussDBConnector connector = new GaussDBConnector();
        assertEquals("GaussDB", connector.getConnectorType());
        assertTrue("GaussDB 应完整复用 PostgreSQL 连接器能力", connector instanceof PostgreSQLConnector);
    }

    @Test
    public void listenerPolicy() {
        GaussDBConnector connector = new GaussDBConnector();
        Listener timing = connector.getListener("timing");
        assertNotNull("Timing 定时轮询增量应可用", timing);
        assertNull("log 增量未验证应返回 null", connector.getListener("log"));
        assertNull("未知名类型应返回 null", connector.getListener("not-exists"));
    }
}
