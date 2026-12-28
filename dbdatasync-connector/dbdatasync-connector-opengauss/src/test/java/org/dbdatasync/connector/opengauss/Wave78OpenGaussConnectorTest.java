package org.dbdatasync.connector.opengauss;

import org.dbdatasync.connector.postgresql.PostgreSQLConnector;
import org.dbdatasync.sdk.listener.Listener;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Wave78：openGauss 连接器——类型注册为 openGauss、完整继承 PostgreSQL 能力（协议兼容），
 * log 增量未验证返回 null，仅 Timing 定时轮询可用（与 TiDB 处理一致）。
 */
public class Wave78OpenGaussConnectorTest {

    @Test
    public void typeAndInheritance() {
        OpenGaussConnector connector = new OpenGaussConnector();
        assertEquals("openGauss", connector.getConnectorType());
        assertTrue("openGauss 应完整复用 PostgreSQL 连接器能力", connector instanceof PostgreSQLConnector);
    }

    @Test
    public void listenerPolicy() {
        OpenGaussConnector connector = new OpenGaussConnector();
        Listener timing = connector.getListener("timing");
        assertNotNull("Timing 定时轮询增量应可用", timing);
        assertNull("log 增量未验证应返回 null", connector.getListener("log"));
        assertNull("未知名类型应返回 null", connector.getListener("not-exists"));
    }
}
