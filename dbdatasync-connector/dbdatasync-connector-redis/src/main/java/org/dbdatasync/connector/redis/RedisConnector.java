/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.connector.redis;

import org.dbdatasync.common.model.Result;
import org.dbdatasync.common.util.CollectionUtils;
import org.dbdatasync.common.util.JsonUtil;
import org.dbdatasync.common.util.NumberUtil;
import org.dbdatasync.common.util.StringUtil;
import org.dbdatasync.connector.redis.cdc.RedisListener;
import org.dbdatasync.connector.redis.config.RedisConfig;
import org.dbdatasync.connector.redis.constant.RedisConstant;
import org.dbdatasync.connector.redis.schema.RedisSchemaResolver;
import org.dbdatasync.connector.redis.util.RedisUtil;
import org.dbdatasync.connector.redis.validator.RedisConfigValidator;
import org.dbdatasync.sdk.config.CommandConfig;
import org.dbdatasync.sdk.connector.AbstractConnector;
import org.dbdatasync.sdk.connector.ConfigValidator;
import org.dbdatasync.sdk.connector.ConnectorInstance;
import org.dbdatasync.sdk.connector.ConnectorServiceContext;
import org.dbdatasync.sdk.constant.ConnectorConstant;
import org.dbdatasync.sdk.enums.ListenerTypeEnum;
import org.dbdatasync.sdk.enums.TableTypeEnum;
import org.dbdatasync.sdk.listener.Listener;
import org.dbdatasync.sdk.model.Field;
import org.dbdatasync.sdk.model.MetaInfo;
import org.dbdatasync.sdk.model.Table;
import org.dbdatasync.sdk.plugin.MetaContext;
import org.dbdatasync.sdk.plugin.PluginContext;
import org.dbdatasync.sdk.plugin.ReaderContext;
import org.dbdatasync.sdk.schema.SchemaResolver;
import org.dbdatasync.sdk.spi.ConnectorService;
import org.dbdatasync.sdk.util.PrimaryKeyUtil;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import redis.clients.jedis.Jedis;
import redis.clients.jedis.params.SetParams;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Redis连接器实现
 *
 * @author 穿云
 * @version 1.0.0
 * @date 2026-05-29 23:20
 */
public class RedisConnector extends AbstractConnector implements ConnectorService<RedisConnectorInstance, RedisConfig> {

    private final Logger logger = LoggerFactory.getLogger(getClass());

    private final RedisConfigValidator configValidator = new RedisConfigValidator();
    private final RedisSchemaResolver schemaResolver = new RedisSchemaResolver();

    @Override
    public String getConnectorType() {
        return "Redis";
    }

    @Override
    public TableTypeEnum getExtendedTableType() {
        return TableTypeEnum.SEMI;
    }

    @Override
    public Class<RedisConfig> getConfigClass() {
        return RedisConfig.class;
    }

    @Override
    public ConnectorInstance connect(RedisConfig config, ConnectorServiceContext context) {
        return new RedisConnectorInstance(config);
    }

    @Override
    public ConfigValidator getConfigValidator() {
        return configValidator;
    }

    @Override
    public void disconnect(RedisConnectorInstance connectorInstance) {
        connectorInstance.close();
    }

    @Override
    public boolean isAlive(RedisConnectorInstance connectorInstance) {
        try {
            connectorInstance.ping();
            return true;
        } catch (Exception e) {
            logger.warn(e.getMessage(), e);
            throw new RedisException(e);
        }
    }

    @Override
    public List<String> getDatabases(RedisConnectorInstance connectorInstance) {
        List<String> list = new ArrayList<>();
        list.add("db" + connectorInstance.getConfig().getDatabase());
        return list;
    }

    @Override
    public List<Table> getTable(RedisConnectorInstance connectorInstance, ConnectorServiceContext context) {
        // Wave32：此前返回空表列表，Redis 无法作为同步源。这里把键值空间抽象为
        // 一张半结构化表 redis_kv（redis_key 为主键），供表映射与全量读取使用。
        Table table = new Table();
        table.setName("redis_kv");
        table.setType(TableTypeEnum.SEMI.getCode());
        table.setColumn(buildRedisKvColumns());
        List<Table> tables = new ArrayList<>();
        tables.add(table);
        return tables;
    }

    /** redis_kv 半结构化表的固定列（redis_key 主键 / redis_type / redis_value 文本）。 */
    private static List<Field> buildRedisKvColumns() {
        List<Field> fields = new ArrayList<>();
        fields.add(new Field("redis_key", "varchar", 0, true));
        fields.add(new Field("redis_type", "varchar", 0, false));
        fields.add(new Field("redis_value", "text", 0, false));
        return fields;
    }

    @Override
    public List<MetaInfo> getMetaInfo(RedisConnectorInstance connectorInstance, ConnectorServiceContext context) {
        List<MetaInfo> metaInfos = new ArrayList<>();
        for (Table table : context.getTablePatterns()) {
            MetaInfo metaInfo = new MetaInfo();
            metaInfo.setTable(table.getName());
            metaInfo.setTableType(getExtendedTableType().getCode());
            // Wave97：无条件返回 redis_kv 固定列（与 getTable 一致）——此前回显 pattern
            // 的 column，整库迁移建组快照时 pattern 列为空导致「源表缺少字段元数据」
            metaInfo.setColumn(buildRedisKvColumns());
            metaInfo.setExtInfo(table.getExtInfo());
            metaInfos.add(metaInfo);
        }
        return metaInfos;
    }

    @Override
    public long getCount(RedisConnectorInstance connectorInstance, MetaContext metaContext) {
        Jedis jedis = null;
        try {
            jedis = connectorInstance.borrowJedis();
            return jedis.dbSize();
        } catch (Exception e) {
            throw new RedisException(e);
        } finally {
            RedisUtil.returnResource(connectorInstance.getConnection(), jedis);
        }
    }

    @Override
    public Result reader(RedisConnectorInstance connectorInstance, ReaderContext context) {
        // Wave32：实现零安装的全量读取（SCAN 游标 + 按类型取值），不再抛
        // "Redis暂不支持全量读取"。按 pageIndex/pageSize 分页，不支持游标断点，
        // 但不会把整个 keyspace 读进内存。
        int pageSize = Math.max(context.getPageSize(), 1);
        int pageIndex = Math.max(context.getPageIndex(), 1);
        int from = (pageIndex - 1) * pageSize;
        Map<String, String> command = context.getCommand();
        String keyPrefix = command == null ? null : command.get(RedisConstant.KEY_PREFIX);
        redis.clients.jedis.ScanParams params =
                new redis.clients.jedis.ScanParams().count(Math.max(pageSize * 10, 100));
        if (StringUtil.isNotBlank(keyPrefix)) {
            params.match(keyPrefix.endsWith("*") ? keyPrefix : keyPrefix + "*");
        }
        List<Map<String, Object>> rows = new ArrayList<>(pageSize);
        Jedis jedis = null;
        try {
            jedis = connectorInstance.borrowJedis();
            String cursor = "0";
            long seen = 0L;
            do {
                redis.clients.jedis.ScanResult<String> scan = jedis.scan(cursor, params);
                cursor = scan.getCursor();
                for (String key : scan.getResult()) {
                    if (seen++ < from) {
                        continue;
                    }
                    if (rows.size() >= pageSize) {
                        break;
                    }
                    Map<String, Object> row = new HashMap<>();
                    row.put("redis_key", key);
                    row.put("redis_type", jedis.type(key));
                    row.put("redis_value", readValue(jedis, key));
                    rows.add(row);
                }
            } while (!"0".equals(cursor) && rows.size() < pageSize);
            return new Result(rows);
        } catch (Exception e) {
            throw new RedisException(e);
        } finally {
            RedisUtil.returnResource(connectorInstance.getConnection(), jedis);
        }
    }

    /** 按 Redis 数据类型读取值；非 string 类型序列化为 JSON 文本，单 key 失败不影响整批。 */
    private String readValue(Jedis jedis, String key) {
        try {
            String type = jedis.type(key);
            if ("hash".equals(type)) {
                return JsonUtil.objToJson(jedis.hgetAll(key));
            }
            if ("list".equals(type)) {
                return JsonUtil.objToJson(jedis.lrange(key, 0, -1));
            }
            if ("set".equals(type)) {
                return JsonUtil.objToJson(jedis.smembers(key));
            }
            if ("zset".equals(type)) {
                return JsonUtil.objToJson(jedis.zrange(key, 0, -1));
            }
            return jedis.get(key);
        } catch (Exception e) {
            logger.warn("read redis value failed, key={}: {}", key, e.getMessage());
            return null;
        }
    }

    @Override
    public Result writer(RedisConnectorInstance connectorInstance, PluginContext context) {
        List<Map> data = context.getTargetList();
        if (CollectionUtils.isEmpty(data)) {
            throw new RedisException("writer data can not be empty.");
        }

        Result result = new Result();
        final List<Field> pkFields = PrimaryKeyUtil.findExistPrimaryKeyFields(context.getTargetFields());
        String keyPrefix = context.getCommand().get(RedisConstant.KEY_PREFIX);
        String dataStructure = context.getCommand().get(RedisConstant.DATA_STRUCTURE);
        String keyJoiner = context.getCommand().get(RedisConstant.KEY_JOINER);
        String expireType = context.getCommand().get(RedisConstant.EXPIRE_TYPE);
        String expireSeconds = context.getCommand().get(RedisConstant.EXPIRE_SECONDS);
        String event = context.getEvent();
        Jedis jedis = null;
        try {
            jedis = connectorInstance.borrowJedis();
            for (Map row : data) {
                String redisKey = buildRedisKey(keyPrefix, keyJoiner, pkFields, row);
                if (StringUtil.equals(event, ConnectorConstant.OPERTION_DELETE)) {
                    jedis.del(redisKey);
                    continue;
                }
                String value = JsonUtil.objToJson(row);
                if (!StringUtil.equals(dataStructure, RedisConstant.DATA_TYPE_STRING)) {
                    throw new RedisException("暂不支持的数据结构: " + dataStructure);
                }
                if (StringUtil.equals(expireType, RedisConstant.EXPIRE)) {
                    long ttlSeconds = NumberUtil.toLong(expireSeconds);
                    jedis.set(redisKey, value, SetParams.setParams().ex(ttlSeconds));
                } else {
                    jedis.set(redisKey, value);
                }
            }
            result.addSuccessData(data);
        } catch (Exception e) {
            result.addFailData(data);
            result.getError().append(e.getMessage()).append(System.lineSeparator());
            logger.error(e.getMessage(), e);
        } finally {
            RedisUtil.returnResource(connectorInstance.getConnection(), jedis);
        }
        return result;
    }

    private String buildRedisKey(String keyPrefix, String keyJoiner, List<Field> pkFields, Map row) {
        List<String> parts = pkFields.stream()
                .map(f -> String.valueOf(row.get(f.getName())))
                .collect(Collectors.toList());
        String joiner = StringUtil.isBlank(keyJoiner) ? StringUtil.COLON : keyJoiner;
        String key = StringUtil.join(parts, joiner);
        if (StringUtil.isBlank(keyPrefix)) {
            return key;
        }
        return keyPrefix + StringUtil.COLON + key;
    }

    @Override
    public Map<String, String> getSourceCommand(CommandConfig commandConfig) {
        return new HashMap<>();
    }

    @Override
    public Map<String, String> getTargetCommand(CommandConfig commandConfig) {
        Map<String, String> cmd = new HashMap<>();
        Table table = commandConfig.getTable();
        String keyPrefix = table.getExtInfo().getProperty(RedisConstant.KEY_PREFIX);
        if (StringUtil.isBlank(keyPrefix)) {
            keyPrefix = table.getName();
        }
        cmd.put(RedisConstant.KEY_PREFIX, keyPrefix);
        String dataStructure = table.getExtInfo().getProperty(RedisConstant.DATA_STRUCTURE);
        cmd.put(RedisConstant.DATA_STRUCTURE, StringUtil.isBlank(dataStructure) ? RedisConstant.DATA_TYPE_STRING : dataStructure);
        String keyJoiner = table.getExtInfo().getProperty(RedisConstant.KEY_JOINER);
        cmd.put(RedisConstant.KEY_JOINER, StringUtil.isBlank(keyJoiner) ? StringUtil.COLON : keyJoiner);
        cmd.put(RedisConstant.EXPIRE_TYPE, table.getExtInfo().getProperty(RedisConstant.EXPIRE_TYPE, RedisConstant.EXPIRE_NEVER));
        String expireSeconds = table.getExtInfo().getProperty(RedisConstant.EXPIRE_SECONDS);
        if (StringUtil.isNotBlank(expireSeconds)) {
            cmd.put(RedisConstant.EXPIRE_SECONDS, expireSeconds);
        }
        return cmd;
    }

    @Override
    public Listener getListener(String listenerType) {
        if (ListenerTypeEnum.isLog(listenerType)) {
            return new RedisListener();
        }
        return null;
    }

    @Override
    public SchemaResolver getSchemaResolver() {
        return schemaResolver;
    }
}
