/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.connector.opengauss;

import org.dbdatasync.connector.postgresql.PostgreSQLConnector;
import org.dbdatasync.sdk.enums.ListenerTypeEnum;
import org.dbdatasync.sdk.listener.DatabaseQuartzListener;
import org.dbdatasync.sdk.listener.Listener;

/**
 * openGauss 连接器（Wave78：兼容 PostgreSQL 线协议）。
 *
 * <p>openGauss 社区版兼容 PostgreSQL 协议，连接复用 org.postgresql 驱动（jdbc:postgresql:// 前缀），
 * 元数据 / 全量读写 / 结构迁移 / 数据对比能力与 PostgreSQL 连接器完全一致（直接继承复用）。</p>
 *
 * <p>增量通道：openGauss 的逻辑复制（pgoutput 行为差异）未在本平台验证，log 增量返回 null 降级，
 * 仅提供基于时间戳 / 自增列的定时轮询增量（{@link DatabaseQuartzListener}），处理方式与
 * TiDB 连接器一致（真实增量验证通过后可开放 PostgreSQLListener）。</p>
 */
public class OpenGaussConnector extends PostgreSQLConnector {

    @Override
    public String getConnectorType() {
        return "openGauss";
    }

    /**
     * Wave98：PG 系 catalog 过滤差异——实测 PG 驱动连 Kingbase/openGauss 系时
     * DatabaseMetaData.getColumns(catalog, ...) 按当前库名过滤返回 0 列（catalog 匹配失效），
     * 返回 null（不过滤）才正确返回列；与 Wave80 H2 的处理同策略。
     */
    @Override
    protected String getCatalog(String database, java.sql.Connection connection) throws java.sql.SQLException {
        return null;
    }

    /**
     * openGauss 逻辑复制与 PostgreSQL 存在差异，log 增量未验证仅返回 null；
     * Timing（定时轮询）增量可用。
     */
    @Override
    public Listener getListener(String listenerType) {
        if (ListenerTypeEnum.isTiming(listenerType)) {
            return new DatabaseQuartzListener();
        }
        return null;
    }
}
