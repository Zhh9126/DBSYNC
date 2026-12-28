/**
 * DBDataSync Copyright 2020-2024 All Rights Reserved.
 */
package org.dbdatasync.biz.impl;

import com.google.protobuf.InvalidProtocolBufferException;
import org.apache.lucene.index.IndexableField;
import org.dbdatasync.biz.DataSyncService;
import org.dbdatasync.biz.model.DataSyncEvent;
import org.dbdatasync.biz.model.DataSyncRequest;
import org.dbdatasync.biz.vo.BinlogColumnVO;
import org.dbdatasync.biz.vo.MessageVO;
import org.dbdatasync.common.binlog.proto.BinlogMap;
import org.dbdatasync.common.model.Paging;
import org.dbdatasync.common.util.CollectionUtils;
import org.dbdatasync.common.util.DateFormatUtil;
import org.dbdatasync.common.util.JsonUtil;
import org.dbdatasync.common.util.NumberUtil;
import org.dbdatasync.common.util.StringUtil;
import org.dbdatasync.connector.base.ConnectorFactory;
import org.dbdatasync.parser.ProfileComponent;
import org.dbdatasync.parser.model.Mapping;
import org.dbdatasync.parser.model.Meta;
import org.dbdatasync.parser.model.Picker;
import org.dbdatasync.parser.model.TableGroup;
import org.dbdatasync.parser.util.ConnectorInstanceUtil;
import org.dbdatasync.parser.TableGroupProfile;
import org.dbdatasync.parser.MetaProfile;
import org.dbdatasync.parser.impl.DatabaseSyncTaskRunner;
import org.dbdatasync.sdk.connector.ConnectorInstance;
import org.dbdatasync.sdk.constant.ConfigConstant;
import org.dbdatasync.sdk.constant.ConnectorConstant;
import org.dbdatasync.sdk.enums.StorageEnum;
import org.dbdatasync.sdk.filter.FieldResolver;
import org.dbdatasync.sdk.filter.Query;
import org.dbdatasync.sdk.listener.event.RowChangedEvent;
import org.dbdatasync.sdk.model.Field;
import org.dbdatasync.sdk.model.MetaIncrement;
import org.dbdatasync.sdk.schema.SchemaResolver;
import org.dbdatasync.sdk.spi.BufferActuatorRouterService;
import org.dbdatasync.sdk.spi.ConnectorService;
import org.dbdatasync.sdk.storage.StorageService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.util.Assert;

import javax.annotation.Resource;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * 数据同步服务
 *
 * @author AE86
 * @version 1.0.0
 * @date 2022/12/19 23:56
 */
@Service
public class DataSyncServiceImpl implements DataSyncService {

    private final Logger logger = LoggerFactory.getLogger(getClass());

    @Resource
    private BufferActuatorRouterService bufferActuatorRouter;

    @Resource
    private DatabaseSyncTaskRunner databaseSyncTaskRunner;

    @Resource
    private ProfileComponent profileComponent;

    @Resource
    private MetaProfile metaProfile;

    @Resource
    private TableGroupProfile tableGroupProfile;

    @Resource
    private StorageService storageService;

    @Resource
    private ConnectorFactory connectorFactory;

    @Override
    public MessageVO getMessageVo(String metaId, String messageId) {
        Assert.hasText(metaId, "The metaId is null.");
        Assert.hasText(messageId, "The messageId is null.");
        MessageVO messageVo = new MessageVO();
        try {
            Map row = getData(metaId, messageId);
            Map binlogData = getBinlogData(row, true);
            String tableGroupId = (String) row.get(ConfigConstant.DATA_TABLE_GROUP_ID);
            TableGroup tableGroup = tableGroupProfile.getTableGroup(tableGroupId);
            messageVo.setSourceTableName(tableGroup.getSourceTable().getName());
            messageVo.setTargetTableName(tableGroup.getTargetTable().getName());
            messageVo.setId(messageId);

            if (!CollectionUtils.isEmpty(binlogData)) {
                Map<String, String> columnMap = tableGroup.getTargetTable().getColumn().stream().collect(Collectors.toMap(Field::getName, Field::getTypeName));
                List<BinlogColumnVO> columns = new ArrayList<>();
                binlogData.forEach((k, v) -> columns.add(new BinlogColumnVO((String) k, v, columnMap.get(k))));
                messageVo.setColumns(columns);
            }
        } catch (Exception e) {
            logger.error(e.getLocalizedMessage());
        }
        return messageVo;
    }

    @Override
    public Map getBinlogData(Map row, boolean prettyBytes) throws InvalidProtocolBufferException {
        String tableGroupId = (String) row.get(ConfigConstant.DATA_TABLE_GROUP_ID);
        // 1、获取配置信息
        final TableGroup tableGroup = tableGroupProfile.getTableGroup(tableGroupId);
        if (tableGroup == null) {
            return Collections.EMPTY_MAP;
        }
        // 2、获取记录的数据
        byte[] bytes = (byte[]) row.get(ConfigConstant.BINLOG_DATA);
        if (null == bytes) {
            if (prettyBytes) {
                String json = (String) row.get(ConfigConstant.CONFIG_MODEL_JSON);
                return JsonUtil.parseMap(json);
            }
            return Collections.EMPTY_MAP;
        }
        // 3、获取DDL
        Map<String, Object> target = new HashMap<>();
        BinlogMap message = BinlogMap.parseFrom(bytes);
        String event = (String) row.get(ConfigConstant.CONFIG_MODEL_TYPE);
        if (StringUtil.equals(event, ConnectorConstant.OPERTION_ALTER)) {
            message.getRowMap().forEach((k, v) -> target.put(k, v.toStringUtf8()));
            return target;
        }

        // 4、获取连接器服务（Wave90：整库迁移无真实 Mapping——getTask 会把任务行硬转伪 Mapping，
        // 其 targetConnectorId 为空；回退取表组的 targetConnectorId 与任务 ID，连接键
        // taskId|targetConnectorId|T 与 ensureMigrationConnections 重建的实例一致）
        Mapping mapping = profileComponent.getMapping(tableGroup.getTaskId());
        boolean realMapping = mapping != null && StringUtil.isNotBlank(mapping.getTargetConnectorId());
        String targetConnectorId = realMapping ? mapping.getTargetConnectorId() : tableGroup.getTargetConnectorId();
        String mappingKey = realMapping ? mapping.getId() : tableGroup.getTaskId();
        String targetInstanceId = ConnectorInstanceUtil.buildConnectorInstanceId(mappingKey, targetConnectorId, ConnectorInstanceUtil.TARGET_SUFFIX);
        ConnectorInstance connectorInstance = connectorFactory.connect(targetInstanceId);
        ConnectorService sourceConnector = connectorFactory.getConnectorService(connectorInstance.getConfig());
        SchemaResolver schemaResolver = sourceConnector.getSchemaResolver();
        if (schemaResolver == null) {
            // Wave90：H2 等连接器未实现 SchemaResolver 时按 UTF-8 字符串兜底反序列化
            // （数值/字符串字段可用，写端绑参隐式转换；此前直接返回空 Map 导致重推假成功）
            logger.warn("连接器未实现SchemaResolver，按字符串兜底反序列化: {}", targetConnectorId);
            final Picker fallbackPicker = new Picker(tableGroup);
            final Map<String, Field> fallbackFieldMap = fallbackPicker.getTargetFieldMap();
            if (fallbackFieldMap.isEmpty() && tableGroup.getSourceTable() != null
                    && !CollectionUtils.isEmpty(tableGroup.getSourceTable().getColumn())) {
                // Wave91：同上——fieldMapping 未持久化时按源表列兜底
                for (Field sourceField : tableGroup.getSourceTable().getColumn()) {
                    fallbackFieldMap.put(sourceField.getName(), sourceField);
                }
            }
            message.getRowMap().forEach((k, v) -> {
                if (fallbackFieldMap.containsKey(k)) {
                    target.put(k, v.toStringUtf8());
                }
            });
            return target;
        }
        // 5、反序列
        final Picker picker = new Picker(tableGroup);
        final Map<String, Field> fieldMap = picker.getTargetFieldMap();
        if (fieldMap.isEmpty() && tableGroup.getSourceTable() != null
                && !CollectionUtils.isEmpty(tableGroup.getSourceTable().getColumn())) {
            // Wave91：表组 fieldMapping 为运行期构建、未回写存储（持久化 JSON 中为空）——
            // 重推反序列化按源表列兜底（BinlogMap 的键即源数据行键 = 源列名，类型为源类型）
            for (Field sourceField : tableGroup.getSourceTable().getColumn()) {
                fieldMap.put(sourceField.getName(), sourceField);
            }
        }
        message.getRowMap().forEach((k, v) -> {
            if (fieldMap.containsKey(k)) {
                try {
                    Object val = schemaResolver.deserialize(v, fieldMap.get(k));
                    // 处理二进制对象显示
                    if (prettyBytes) {
                        if (val instanceof byte[]) {
                            byte[] b = (byte[]) val;
                            if (b.length > 128) {
                                target.put(k, String.format("byte[%d]", b.length));
                                return;
                            }
                            target.put(k, Arrays.toString(b));
                            return;
                        }
                    }
                    target.put(k, val);
                } catch (Exception e) {
                    logger.warn("解析Binlog数据类型异常：typeName=[{}], valueType=[{}], value=[{}]", fieldMap.get(k).getTypeName(), (v == null ? null : v.getClass().getName()), v);
                }
            }
        });
        return target;
    }

    @Override
    public String sync(Map<String, String> params) throws InvalidProtocolBufferException {
        String metaId = params.get("metaId");
        String messageId = params.get("messageId");
        Assert.hasText(metaId, "The metaId is null.");
        Assert.hasText(messageId, "The messageId is null.");
        // Wave90：整库迁移场景（migration=1，metaId=任务级 Meta ID）——getBinlogData 反序列化
        // 也依赖源连接实例（任务结束后已销毁），须在取数前先按 stub 重建源/目标连接
        boolean migration = "1".equals(params.get("migration")) || "true".equalsIgnoreCase(params.get("migration"));

        // Wave90：迁移重推需全列（TABLE_GROUP_ID/TYPE/DATA）——getData 的 fieldResolver 只取 DATA 列
        Map row = migration ? getDataFull(metaId, messageId) : getData(metaId, messageId);
        String tableGroupId = row == null ? null : (String) row.get(ConfigConstant.DATA_TABLE_GROUP_ID);
        if (migration && StringUtil.isNotBlank(tableGroupId)) {
            databaseSyncTaskRunner.ensureMigrationConnections(metaId, tableGroupId);
        }
        Map binlogData = getBinlogData(row, false);
        if (CollectionUtils.isEmpty(binlogData)) {
            return messageId;
        }
        String event = (String) row.get(ConfigConstant.CONFIG_MODEL_TYPE);
        // 有修改同步值
        String retryDataParams = params.get("retryDataParams");
        if (StringUtil.isNotBlank(retryDataParams)) {
            JsonUtil.parseMap(retryDataParams).forEach((k, v) -> binlogData.put(k, convertValue(binlogData.get(k), (String) v)));
        }
        TableGroup tableGroup = tableGroupProfile.getTableGroup(tableGroupId);
        String sourceTableName = tableGroup.getSourceTable().getName();

        // Wave90：整库迁移场景不走 Router——整库迁移无 mapping 通道绑定，Router 落入
        // generalBufferActuator 且 pickers 为空被静默丢弃（写确认误报成功、删除先于写入
        // 造成丢数据）。改走 Runner.replayRow 直写（stub mapping + parserComponent.writeReplay
        // 同步单批写入），成败由 failData 判定（失败保留明细等待人工/下轮）
        if (migration) {
            boolean written = databaseSyncTaskRunner.replayRow(metaId, tableGroupId, binlogData);
            if (!written) {
                throw new IllegalStateException("重推写入失败，失败明细已保留，请检查目标库后重试");
            }
        } else {
            // 链路同步场景保持原 Router 重放路径（可确认写入）
            // 转换为源字段
            final Picker picker = new Picker(tableGroup);
            List<Object> changedRow = picker.pickSourceData(tableGroup.getSourceTable().getColumn(), binlogData);
            RowChangedEvent changedEvent = new RowChangedEvent(sourceTableName, event, changedRow, null, null);

            // Wave23：重放改为「可确认写入」。旧实现投递后无条件删除明细并自减 fail，
            // 写入再次失败时会永久丢数据，这里必须等写入链路回报明确成功。
            org.dbdatasync.sdk.replay.ReplayConfirmation.begin(metaId, messageId);
            changedEvent.getChangedOffset().setReplayId(messageId);
            boolean confirmed = false;
            try {
                bufferActuatorRouter.execute(metaId, changedEvent);
                confirmed = org.dbdatasync.sdk.replay.ReplayConfirmation.awaitSuccess(metaId, messageId);
            } finally {
                org.dbdatasync.sdk.replay.ReplayConfirmation.end(metaId, messageId);
            }
            if (!confirmed) {
                logger.warn("重放结果未确认，保留失败明细等待下一轮: metaId={}, messageId={}", metaId, messageId);
                throw new IllegalStateException("重放写入结果未确认，失败明细已保留，请稍后重试");
            }
        }
        // 明细分表：从该任务分表(DBDataSync_task_detail_{taskId})删除该条同步数据
        Meta meta = metaProfile.getMeta(metaId);
        Assert.notNull(meta, "Meta can not be null.");
        String shardId = StringUtil.isNotBlank(meta.getTaskId()) ? meta.getTaskId() : metaId;
        storageService.remove(StorageEnum.TASK_DETAIL, shardId, messageId);
        if (!StringUtil.equals(shardId, metaId)) {
            storageService.remove(StorageEnum.TASK_DETAIL, metaId, messageId);
        }
        // 更新失败数：fail 为库侧增量列，原子自减(同时刷新 updateTime)
        metaProfile.incrementMeta(MetaIncrement.of(metaId).fail(-1L));
        // Wave94：明细行 failTotal 的显示来源是表级 Meta 行的 FAIL 列（明细查询 join
        // dm.TASK_ID = TABLE_GROUP_ID AND dm.IS_TASK_DETAIL = 1），此前只减任务级行导致
        // 重推后明细失败数显示不刷新（后端数据层分裂）——同时自减表级 Meta 行
        if (StringUtil.isNotBlank(tableGroupId)) {
            String tableLevelMetaId = findTableLevelMetaId(tableGroupId);
            if (StringUtil.isNotBlank(tableLevelMetaId) && !StringUtil.equals(tableLevelMetaId, metaId)) {
                metaProfile.incrementMeta(MetaIncrement.of(tableLevelMetaId).fail(-1L));
            }
        }
        return messageId;
    }

    /**
     * Wave94：查表级 Meta 行 ID（TASK_ID=tableGroupId 且 IS_TASK_DETAIL=1）。
     * 表级 Meta 行数 = 表映射数（可控规模），分页扫描每页 500 命中即止。
     */
    private String findTableLevelMetaId(String tableGroupId) {
        final String[] found = new String[]{null};
        metaProfile.pageScanMetas(1, 500, page -> {
            if (found[0] != null || page == null) {
                return;
            }
            for (Meta m : page) {
                if (m != null && tableGroupId != null
                        && tableGroupId.equals(m.getTaskId() == null ? null : String.valueOf(m.getTaskId()))) {
                    found[0] = m.getId();
                    return;
                }
            }
        });
        return found[0];
    }

    @Override
    public void syncBatch(DataSyncRequest request) {
        Mapping mapping = profileComponent.getMapping(request.getMappingId());
        Assert.notNull(mapping, "Mapping can not be null.");
        TableGroup tableGroup = tableGroupProfile.getTableGroup(request.getTableGroupId());
        Assert.notNull(tableGroup, "Meta can not be null.");
        Meta meta = metaProfile.getMeta(mapping.getMetaId());
        Assert.notNull(meta, "Meta can not be null.");
        List<DataSyncEvent> dataList = request.getDataList();
        Assert.notEmpty(dataList, "DataList can not be null.");

        for (DataSyncEvent changedData : dataList) {
            String sourceTableName = tableGroup.getSourceTable().getName();
            RowChangedEvent changedEvent = new RowChangedEvent(sourceTableName, changedData.getEvent(), changedData.getData(), null, null);
            // 执行同步是否成功
            bufferActuatorRouter.execute(meta.getId(), changedEvent);
        }
    }

    /**
     * Wave90：全列明细行查询（迁移重推用——getData 的 fieldResolver 只取 DATA 列，
     * 取不到 TABLE_GROUP_ID / TYPE；DATA 列无 resolver 时返回原始 byte[]）。
     */
    private Map getDataFull(String metaId, String messageId) {
        Query query = new Query(1, 1);
        Meta meta = metaProfile.getMeta(metaId);
        String shardId = meta != null && StringUtil.isNotBlank(meta.getTaskId()) ? meta.getTaskId() : metaId;
        query.setMetaId(shardId);
        query.addFilter(ConfigConstant.CONFIG_MODEL_ID, messageId);
        query.setType(StorageEnum.TASK_DETAIL);
        Paging paging = storageService.query(query);
        if (!CollectionUtils.isEmpty(paging.getData())) {
            List<Map> data = (List<Map>) paging.getData();
            return data.get(0);
        }
        return Collections.EMPTY_MAP;
    }

    private Map getData(String metaId, String messageId) {
        Query query = new Query(1, 1);
        Map<String, FieldResolver> fieldResolvers = new ConcurrentHashMap<>();
        fieldResolvers.put(ConfigConstant.BINLOG_DATA, (FieldResolver<IndexableField>) field -> field.binaryValue().bytes);
        query.setFieldResolverMap(fieldResolvers);
        // 明细分表：定位到该任务分表(DBDataSync_task_detail_{taskId})，按 ID 命中同步数据
        Meta meta = metaProfile.getMeta(metaId);
        String shardId = meta != null && StringUtil.isNotBlank(meta.getTaskId()) ? meta.getTaskId() : metaId;
        query.setMetaId(shardId);
        query.addFilter(ConfigConstant.CONFIG_MODEL_ID, messageId);
        query.setType(StorageEnum.TASK_DETAIL);
        Paging paging = storageService.query(query);
        if (!CollectionUtils.isEmpty(paging.getData())) {
            List<Map> data = (List<Map>) paging.getData();
            return data.get(0);
        }
        // 兼容历史雪花主键分表
        if (!StringUtil.equals(shardId, metaId)) {
            query.setMetaId(metaId);
            paging = storageService.query(query);
            if (!CollectionUtils.isEmpty(paging.getData())) {
                List<Map> data = (List<Map>) paging.getData();
                return data.get(0);
            }
        }
        return Collections.EMPTY_MAP;
    }

    private Object convertValue(Object oldValue, String newValue) {
        if (oldValue == null) {
            return newValue;
        }

        Object newVal;
        String type = oldValue.getClass().getName();
        switch (type) {
            case "java.sql.Date":
                newVal = DateFormatUtil.stringToDate(newValue);
                break;
            case "java.sql.Timestamp":
                newVal = DateFormatUtil.stringToTimestamp(newValue);
                break;
            case "java.lang.Integer":
            case "java.lang.Short":
                newVal = NumberUtil.toInt(newValue);
                break;
            case "java.lang.Long":
                newVal = NumberUtil.toLong(newValue);
                break;
            case "java.lang.Float":
                newVal = Float.valueOf(newValue);
                break;
            case "java.lang.Double":
                newVal = Double.valueOf(newValue);
                break;
            case "[B":
                newVal = stringToBytes(newValue);
                break;
            default:
                newVal = newValue;
        }

        return newVal;
    }

    private byte[] stringToBytes(String s) {
        byte[] b = null;
        if (s.startsWith("[") && s.endsWith("]")) {
            s = StringUtil.substring(s, 1, s.length() - 1);
            String[] split = StringUtil.split(s, StringUtil.COMMA);
            int length = split.length;
            b = new byte[length];
            for (int i = 0; i < length; i++) {
                b[i] = Byte.valueOf(split[i].trim());
            }
        }
        return b;
    }

}