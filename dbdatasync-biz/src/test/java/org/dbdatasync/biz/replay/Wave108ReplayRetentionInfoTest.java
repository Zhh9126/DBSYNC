/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.biz.replay;

import org.dbdatasync.biz.DataSyncService;
import org.dbdatasync.parser.ProfileComponent;
import org.dbdatasync.parser.model.SystemConfig;
import org.junit.Before;
import org.junit.Test;

import java.lang.reflect.Proxy;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;

/**
 * Wave108：重推历史保留天数信息（retentionInfo，前端联动提示数据源）单测。
 *
 * <p>覆盖：默认配置（usingDefault=true）、自定义配置（7 天，usingDefault=false、
 * defaultDays=30）、未注入配置组件回落默认。</p>
 *
 * @author DBDataSync
 * @version 2.1.6
 * @date 2026-12-29
 */
public class Wave108ReplayRetentionInfoTest {

    private ReplayBatchService service;

    @Before
    public void setUp() {
        service = new ReplayBatchService();
        inject(service, "dataSyncService", new StubDataSyncService());
        inject(service, "storageService", new StubStorageService());
    }

    private static void inject(Object target, String field, Object value) {
        try {
            java.lang.reflect.Field f = target.getClass().getDeclaredField(field);
            f.setAccessible(true);
            f.set(target, value);
        } catch (Exception e) {
            throw new IllegalStateException("注入失败: " + field, e);
        }
    }

    /** ProfileComponent 接口动态代理（只实现 getSystemConfig） */
    private static ProfileComponent profileComponentWith(final SystemConfig config) {
        return (ProfileComponent) Proxy.newProxyInstance(
                ProfileComponent.class.getClassLoader(),
                new Class<?>[]{ProfileComponent.class},
                (proxy, method, args) -> {
                    if ("getSystemConfig".equals(method.getName())) {
                        return config;
                    }
                    Class<?> rt = method.getReturnType();
                    if (rt == boolean.class) {
                        return false;
                    }
                    if (rt.isPrimitive() && rt != void.class) {
                        return 0;
                    }
                    return null;
                });
    }

    @Test
    public void testRetentionInfoDefault() {
        // 未注入配置组件：默认 30 且 usingDefault=true
        Map<String, Object> info = service.retentionInfo();
        assertEquals(30L, info.get("retentionDays"));
        assertEquals(30L, info.get("defaultDays"));
        assertEquals(Boolean.TRUE, info.get("usingDefault"));
        // 配置缺省（新 SystemConfig 默认 30）：同上
        inject(service, "profileComponent", profileComponentWith(new SystemConfig()));
        info = service.retentionInfo();
        assertEquals(30L, info.get("retentionDays"));
        assertEquals(Boolean.TRUE, info.get("usingDefault"));
    }

    @Test
    public void testRetentionInfoCustom() {
        // 自定义 7 天：usingDefault=false、defaultDays=30
        SystemConfig cfg = new SystemConfig();
        cfg.setReplayBatchHistoryRetentionDays(7);
        inject(service, "profileComponent", profileComponentWith(cfg));
        Map<String, Object> info = service.retentionInfo();
        assertEquals(7L, info.get("retentionDays"));
        assertEquals(30L, info.get("defaultDays"));
        assertEquals(Boolean.FALSE, info.get("usingDefault"));
    }

    /** DataSyncService 空桩（retentionInfo 不触碰，仅为实例完整注入） */
    private static class StubDataSyncService implements DataSyncService {

        @Override
        public org.dbdatasync.biz.vo.MessageVO getMessageVo(String metaId, String messageId) {
            return null;
        }

        @Override
        public Map getBinlogData(Map row, boolean prettyBytes) {
            return new HashMap();
        }

        @Override
        public String sync(Map<String, String> params) {
            return params.get("messageId");
        }

        @Override
        public void syncBatch(org.dbdatasync.biz.model.DataSyncRequest request) {
        }
    }

    /** StorageService 空桩 */
    private static class StubStorageService implements org.dbdatasync.sdk.storage.StorageService {

        @Override
        public void init(java.util.Properties properties) {
        }

        @Override
        public org.dbdatasync.common.model.Paging query(org.dbdatasync.sdk.filter.Query query) {
            return new org.dbdatasync.common.model.Paging<>(1, 20);
        }

        @Override
        public void delete(org.dbdatasync.sdk.filter.Query query) {
        }

        @Override
        public void clear(org.dbdatasync.sdk.enums.StorageEnum type, String metaId) {
        }

        @Override
        public void ensure(org.dbdatasync.sdk.enums.StorageEnum type, String metaId) {
        }

        @Override
        public void add(org.dbdatasync.sdk.enums.StorageEnum type, Map params) {
        }

        @Override
        public void add(org.dbdatasync.sdk.enums.StorageEnum type, String metaId, Map params) {
        }

        @Override
        public void addBatch(org.dbdatasync.sdk.enums.StorageEnum type, String metaId, java.util.List<Map> list) {
        }

        @Override
        public void edit(org.dbdatasync.sdk.enums.StorageEnum type, Map params) {
        }

        @Override
        public void edit(org.dbdatasync.sdk.enums.StorageEnum type, String metaId, Map params) {
        }

        @Override
        public void editBatch(org.dbdatasync.sdk.enums.StorageEnum type, String metaId, java.util.List<Map> list) {
        }

        @Override
        public void remove(org.dbdatasync.sdk.enums.StorageEnum type, String id) {
        }

        @Override
        public void remove(org.dbdatasync.sdk.enums.StorageEnum type, String metaId, String id) {
        }

        @Override
        public void removeBatch(org.dbdatasync.sdk.enums.StorageEnum type, String metaId, java.util.List<String> ids) {
        }

        @Override
        public void increment(org.dbdatasync.sdk.enums.StorageEnum type, String id, Map<String, Long> deltas) {
        }

        @Override
        public java.util.List<Map<String, Object>> queryList(org.dbdatasync.sdk.storage.SqlQuery query) {
            return Collections.emptyList();
        }
    }
}
