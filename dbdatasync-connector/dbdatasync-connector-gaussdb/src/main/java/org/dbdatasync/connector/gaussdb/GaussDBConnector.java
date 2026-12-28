/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.connector.gaussdb;

import org.dbdatasync.connector.postgresql.PostgreSQLConnector;
import org.dbdatasync.sdk.enums.ListenerTypeEnum;
import org.dbdatasync.sdk.listener.DatabaseQuartzListener;
import org.dbdatasync.sdk.listener.Listener;

/**
 * GaussDB（华为）连接器（Wave78：兼容 PostgreSQL 线协议）。
 *
 * <p>GaussDB（OLTP 版本）兼容 PostgreSQL 协议，连接复用 org.postgresql 驱动（jdbc:postgresql:// 前缀），
 * 元数据 / 全量读写 / 结构迁移 / 数据对比能力与 PostgreSQL 连接器完全一致（直接继承复用）。</p>
 *
 * <p>增量通道：GaussDB 逻辑复制与 PostgreSQL 存在差异，log 增量未在本平台验证（返回 null 降级），
 * 仅提供定时轮询增量（{@link DatabaseQuartzListener}），与 TiDB / openGauss 连接器处理方式一致。</p>
 */
public class GaussDBConnector extends PostgreSQLConnector {

    @Override
    public String getConnectorType() {
        return "GaussDB";
    }

    /**
     * GaussDB 逻辑复制未验证，log 增量仅返回 null；Timing（定时轮询）增量可用。
     */
    @Override
    public Listener getListener(String listenerType) {
        if (ListenerTypeEnum.isTiming(listenerType)) {
            return new DatabaseQuartzListener();
        }
        return null;
    }
}
