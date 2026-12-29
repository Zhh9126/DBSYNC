/**
 * DBDataSync Copyright 2020-2023 All Rights Reserved.
 */
package org.dbdatasync.connector.base;

import org.dbdatasync.common.model.Result;
import org.dbdatasync.common.util.CollectionUtils;
import org.dbdatasync.common.util.JsonUtil;
import org.dbdatasync.sdk.config.CommandConfig;
import org.dbdatasync.sdk.config.DDLConfig;
import org.dbdatasync.sdk.connector.AbstractConnector;
import org.dbdatasync.sdk.connector.ConnectorInstance;
import org.dbdatasync.sdk.connector.ConnectorServiceContext;
import org.dbdatasync.sdk.connector.DefaultConnectorServiceContext;
import org.dbdatasync.sdk.listener.Listener;
import org.dbdatasync.sdk.model.ConnectorConfig;
import org.dbdatasync.sdk.model.MetaInfo;
import org.dbdatasync.sdk.model.Table;
import org.dbdatasync.sdk.plugin.PluginContext;
import org.dbdatasync.sdk.plugin.ReaderContext;
import org.dbdatasync.sdk.spi.ConnectorService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.stereotype.Component;
import org.springframework.util.Assert;

import javax.annotation.PostConstruct;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.ServiceLoader;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 连接器工厂
 *
 * @Author AE86
 * @Version 1.0.0
 * @Date 2019-09-18 23:30
 */
@Component
public class ConnectorFactory implements DisposableBean {

    private final Logger logger = LoggerFactory.getLogger(getClass());

    private final Map<String, ConnectorInstance> pool = new ConcurrentHashMap<>();

    private final Map<String, ConnectorService> service = new ConcurrentHashMap<>();

    private final Set<String> connectorTypes = new HashSet<>();

    @PostConstruct
    private void init() {
        ServiceLoader<ConnectorService> services = ServiceLoader.load(ConnectorService.class, Thread.currentThread().getContextClassLoader());
        for (ConnectorService s : services) {
            service.putIfAbsent(s.getConnectorType(), s);
            connectorTypes.add(s.getConnectorType());
        }
    }

    @Override
    public void destroy() {
        pool.values().forEach(this::disconnect);
        pool.clear();
    }

    /**
     * 建立连接，返回缓存连接对象
     *
     * @param instanceId 实例ID
     * @param config 连接配置
     * @param catalog 目录
     * @param schema 模式
     */
    public ConnectorInstance connect(String instanceId, ConnectorConfig config, String catalog, String schema) {
        Assert.notNull(config, "ConnectorConfig can not be null.");
        ConnectorService connectorService = getConnectorService(config);

        DefaultConnectorServiceContext context = new DefaultConnectorServiceContext();
        context.setCatalog(catalog);
        context.setSchema(schema);
        // 创建新连接
        ConnectorInstance newInstance = connectorService.connect(config, context);
        if (newInstance == null) {
            throw new ConnectorException("连接配置异常：无法创建连接实例");
        }
        ConnectorInstance pooledInstance = pool.compute(instanceId, (k, v)-> {
            if (v != null) {
                disconnect(v);
            }
            return newInstance;
        });

        // 添加到连接池并返回克隆实例
        try {
            ConnectorInstance clone = (ConnectorInstance) pooledInstance.clone();
            clone.setConfig(config);
            return clone;
        } catch (CloneNotSupportedException e) {
            throw new ConnectorException(e);
        }
    }

    public ConnectorInstance connect(String instanceId) {
        ConnectorInstance instance = pool.get(instanceId);
        Assert.notNull(instance, "ConnectorInstance can not null");
        return instance;
    }

    /**
     * 获取监听器
     *
     * @param connectorType
     * @param listenerType
     * @return
     */
    public Listener getListener(String connectorType, String listenerType) {
        return getConnectorService(connectorType).getListener(listenerType);
    }

    /**
     * 检查连接配置是否可用
     *
     * @param instanceId
     * @param config
     * @return
     */
    public boolean isAlive(String instanceId, ConnectorConfig config) {
        Assert.hasText(instanceId, "ConnectorConfigId can not be null.");
        Assert.notNull(config, "ConnectorConfig can not be null.");
        ConnectorInstance instance = pool.get(instanceId);
        if (instance != null) {
            return getConnectorService(config).isAlive(instance);
        }
        // Wave97：池中无实例（dbdatasync.preload.enabled=false 启动不预热、连接器
        // 尚未被任何任务使用）时，临时建立连接做一次真实探测后立即关闭——
        // 此前直接返回 false 导致该场景下健康检查/连接测试全部误报失败
        ConnectorService service = getConnectorService(config);
        ConnectorInstance temp = null;
        try {
            temp = service.connect(config, new DefaultConnectorServiceContext());
            return temp != null && service.isAlive(temp);
        } catch (Exception e) {
            logger.warn("连接健康探测失败 {}: {}", instanceId, e.getMessage());
            return false;
        } finally {
            if (temp != null) {
                try {
                    service.disconnect(temp);
                } catch (Exception ignore) {
                    // 探测连接关闭失败可忽略
                }
            }
        }
    }

    /**
     * 获取配置表
     *
     * @param connectorInstance
     * @param context
     * @return
     */
    public List<Table> getTables(ConnectorInstance connectorInstance, ConnectorServiceContext context) {
        Assert.notNull(connectorInstance, "ConnectorInstance can not be null.");
        List<Table> tableList = getConnectorService(connectorInstance.getConfig()).getTable(connectorInstance, context);
        // 按升序展示表
        Collections.sort(tableList, Comparator.comparing(Table::getName));
        return tableList;
    }

    /**
     * 获取配置表元信息
     *
     * @param connectorInstance
     * @param context
     * @return
     */
    public List<MetaInfo> getMetaInfo(ConnectorInstance connectorInstance, ConnectorServiceContext context) {
        Assert.notNull(connectorInstance, "ConnectorInstance can not be null.");
        return getConnectorService(connectorInstance.getConfig()).getMetaInfo(connectorInstance, context);
    }

    public Object getPosition(ConnectorInstance connectorInstance) {
        Assert.notNull(connectorInstance, "ConnectorInstance can not be null.");
        return getConnectorService(connectorInstance.getConfig()).getPosition(connectorInstance);
    }

    /**
     * 获取连接器同步参数
     *
     * @param sourceCommandConfig
     * @param targetCommandConfig
     * @return
     */
    public Map<String, String> getCommand(CommandConfig sourceCommandConfig, CommandConfig targetCommandConfig) {
        Assert.notNull(sourceCommandConfig, "SourceCommandConfig can not be null.");
        Assert.notNull(targetCommandConfig, "TargetCommandConfig can not be null.");
        Map<String, String> map = new HashMap<>();
        Map sCmd = getConnectorService(sourceCommandConfig.getConnectorType()).getSourceCommand(sourceCommandConfig);
        if (!CollectionUtils.isEmpty(sCmd)) {
            map.putAll(sCmd);
        }

        Map tCmd = getConnectorService(targetCommandConfig.getConnectorType()).getTargetCommand(targetCommandConfig);
        if (!CollectionUtils.isEmpty(tCmd)) {
            map.putAll(tCmd);
        }
        return map;
    }

    public Result reader(ReaderContext context) {
        ConnectorInstance connectorInstance = context.getSourceConnectorInstance();
        Assert.notNull(connectorInstance, "ConnectorInstance can not null");
        Assert.notNull(context, "ReaderContext can not null");
        Result result = getConnectorService(connectorInstance.getConfig()).reader(connectorInstance, context);
        Assert.notNull(result, "Connector reader result can not null");
        return result;
    }

    public Result writer(PluginContext context) {
        ConnectorInstance targetInstance = context.getTargetConnectorInstance();
        Assert.notNull(targetInstance, "targetConnectorInstance can not null");
        ConnectorService targetConnector = getConnectorService(targetInstance.getConfig());
        if (targetConnector instanceof AbstractConnector) {
            AbstractConnector conn = (AbstractConnector) targetConnector;
            try {
                conn.convertProcessBeforeWriter(context, targetConnector.getSchemaResolver());
            } catch (Exception e) {
                Result result = new Result();
                result.getError().append(e.getMessage());
                result.addFailData(context.getTargetList());
                if (context.isEnablePrintTraceInfo()) {
                    logger.error("traceId:{}, tableName:{}, event:{}, targetList:{}, result:{}", context.getTraceId(), context.getSourceTable().getName(), context.getEvent(), context
                            .getTargetList(), JsonUtil.objToJson(result));
                }
                return result;
            }
        }

        Result result = targetConnector.writer(targetInstance, context);
        if (context.isEnablePrintTraceInfo()) {
            logger.info("traceId:{}, tableName:{}, event:{}, result:{}", context.getTraceId(), context.getSourceTable().getName(), context.getEvent(), JsonUtil.objToJson(result));
        }
        Assert.notNull(result, "Connector writer batch result can not null");
        return result;
    }

    public Result writerDDL(ConnectorInstance connectorInstance, DDLConfig ddlConfig) {
        Assert.notNull(connectorInstance, "ConnectorInstance can not null");
        Result result = getConnectorService(connectorInstance.getConfig()).writerDDL(connectorInstance, ddlConfig);
        Assert.notNull(result, "Connector writer batch result can not null");
        return result;
    }

    public ConnectorService getConnectorService(ConnectorConfig connectorConfig) {
        Assert.notNull(connectorConfig, "ConnectorConfig can not null");
        return getConnectorService(connectorConfig.getConnectorType());
    }

    public ConnectorService getConnectorService(String connectorType) {
        ConnectorService connectorService = service.get(connectorType);
        if (connectorService == null) {
            Assert.isTrue(false, "Unsupported connector type:" + connectorType);
        }
        return connectorService;
    }

    public Set<String> getConnectorTypeAll() {
        return connectorTypes;
    }

    /**
     * 断开连接
     *
     * @param instanceId
     */
    public void disconnect(String instanceId) {
        ConnectorInstance instance = pool.get(instanceId);
        if (instance == null) {
            return;
        }
        // 原子性地移除实例，但不在回调中执行阻塞操作
        pool.computeIfPresent(instanceId, (k, v)->(v == instance) ? null : v);
        // 在锁外执行断开连接操作，避免阻塞其他线程
        disconnect(instance);
    }

    private void disconnect(ConnectorInstance connectorInstance) {
        Assert.notNull(connectorInstance, "ConnectorInstance can not be null.");
        getConnectorService(connectorInstance.getConfig()).disconnect(connectorInstance);
    }

}