/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.biz.replay;

import org.dbdatasync.biz.DataSyncService;
import org.dbdatasync.common.model.Paging;
import org.dbdatasync.parser.ProfileComponent;
import org.dbdatasync.parser.model.SystemConfig;
import org.dbdatasync.sdk.constant.ConfigConstant;
import org.dbdatasync.sdk.enums.StorageEnum;
import org.dbdatasync.sdk.filter.Query;
import org.dbdatasync.sdk.storage.SqlQuery;
import org.dbdatasync.sdk.storage.StorageService;
import org.junit.Before;
import org.junit.Test;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * Wave107：重推历史保留天数系统配置化单测。
 *
 * <p>覆盖：默认 30 天（未注入配置组件/配置缺省）、配置值生效（7 天）、
 * 非法值（0/负数）兜底 30、超上限（400）钳到 365、配置读取异常回落默认、
 * 配置化后惰性清理按配置天数执行（7 天配置下 8 天前历史被删、6 天前保留）。</p>
 *
 * @author DBDataSync
 * @version 2.1.6
 * @date 2026-12-29
 */
public class Wave107ReplayRetentionConfigTest {

    private static final long DAY_MS = 24L * 3600L * 1000L;

    private StubDataSyncService dataSyncService;
    private StubStorageService storageService;
    private ReplayBatchService service;

    @Before
    public void setUp() {
        dataSyncService = new StubDataSyncService();
        storageService = new StubStorageService();
        service = new ReplayBatchService();
        inject(service, "dataSyncService", dataSyncService);
        inject(service, "storageService", storageService);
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

    /** ProfileComponent 是接口——用动态代理只实现 getSystemConfig（其余方法返回 null/默认） */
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

    private static Map<String, String> item(String metaId, String messageId) {
        Map<String, String> m = new HashMap<>();
        m.put("metaId", metaId);
        m.put("messageId", messageId);
        m.put("migration", "1");
        return m;
    }

    private void seedHistory(String id, long createTimeOffsetDays) {
        Map<String, Object> row = new HashMap<>();
        row.put(ConfigConstant.CONFIG_MODEL_ID, id);
        row.put(ConfigConstant.CONFIG_MODEL_TYPE, "replay_batch");
        row.put(ConfigConstant.CONFIG_MODEL_JSON, "{\"batchId\":\"" + id + "\"}");
        row.put(ConfigConstant.CONFIG_MODEL_CREATE_TIME, System.currentTimeMillis() + createTimeOffsetDays * DAY_MS);
        storageService.logRows.add(row);
    }

    private static void awaitFinished(ReplayBatchService service, String batchId, long timeoutMs) throws Exception {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            if (Boolean.TRUE.equals(service.getProgress(batchId).get("finished"))) {
                return;
            }
            Thread.sleep(20);
        }
        throw new AssertionError("批次未在 " + timeoutMs + "ms 内完成");
    }

    @Test
    public void testResolveRetentionDays() {
        // 未注入配置组件：默认 30
        assertEquals(30L, service.resolveRetentionDays());
        // 配置缺省（新 SystemConfig 默认 30）
        inject(service, "profileComponent", profileComponentWith(new SystemConfig()));
        assertEquals(30L, service.resolveRetentionDays());
        // 配置 7 天生效
        SystemConfig cfg = new SystemConfig();
        cfg.setReplayBatchHistoryRetentionDays(7);
        inject(service, "profileComponent", profileComponentWith(cfg));
        assertEquals(7L, service.resolveRetentionDays());
        // 非法值 0：兜底 30
        SystemConfig zero = new SystemConfig();
        zero.setReplayBatchHistoryRetentionDays(0);
        inject(service, "profileComponent", profileComponentWith(zero));
        assertEquals(30L, service.resolveRetentionDays());
        // 负数：兜底 30
        SystemConfig neg = new SystemConfig();
        neg.setReplayBatchHistoryRetentionDays(-5);
        inject(service, "profileComponent", profileComponentWith(neg));
        assertEquals(30L, service.resolveRetentionDays());
        // 超上限 400：钳到 365
        SystemConfig huge = new SystemConfig();
        huge.setReplayBatchHistoryRetentionDays(400);
        inject(service, "profileComponent", profileComponentWith(huge));
        assertEquals(365L, service.resolveRetentionDays());
        // 配置组件抛错：回落默认
        inject(service, "profileComponent", (ProfileComponent) Proxy.newProxyInstance(
                ProfileComponent.class.getClassLoader(),
                new Class<?>[]{ProfileComponent.class},
                (proxy, method, args) -> {
                    if ("getSystemConfig".equals(method.getName())) {
                        throw new IllegalStateException("配置读取失败");
                    }
                    return null;
                }));
        assertEquals(30L, service.resolveRetentionDays());
    }

    @Test
    public void testEvictionUsesConfiguredDays() throws Exception {
        // 配置 7 天：8 天前历史被删、6 天前保留（证明配置真实生效于清理逻辑）
        SystemConfig cfg = new SystemConfig();
        cfg.setReplayBatchHistoryRetentionDays(7);
        inject(service, "profileComponent", profileComponentWith(cfg));
        seedHistory("old-8d", -8);
        seedHistory("keep-6d", -6);
        String batchId = service.startBatch(Collections.singletonList(item("meta-1", "msg-1")));
        awaitFinished(service, batchId, 5000);
        int old = 0;
        int keep = 0;
        for (Map<String, Object> row : storageService.logRows) {
            String id = String.valueOf(row.get(ConfigConstant.CONFIG_MODEL_ID));
            if ("old-8d".equals(id)) {
                old++;
            }
            if ("keep-6d".equals(id)) {
                keep++;
            }
        }
        assertEquals(0, old);
        assertEquals(1, keep);
        // 批次本身完整执行
        assertEquals(1, service.getProgress(batchId).get("ok"));
        assertTrue(dataSyncService.executedParams.size() == 1);
    }

    /** DataSyncService 桩 */
    private static class StubDataSyncService implements DataSyncService {

        final List<Map<String, String>> executedParams = Collections.synchronizedList(new ArrayList<>());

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
            executedParams.add(params);
            return params.get("messageId");
        }

        @Override
        public void syncBatch(org.dbdatasync.biz.model.DataSyncRequest request) {
        }
    }

    /** StorageService 内存桩（query/add/remove 真实语义） */
    private static class StubStorageService implements StorageService {

        final List<Map<String, Object>> logRows = Collections.synchronizedList(new ArrayList<>());

        @Override
        public void init(Properties properties) {
        }

        @Override
        public Paging query(Query query) {
            List<Map> all = new ArrayList<>();
            synchronized (logRows) {
                for (Map<String, Object> row : logRows) {
                    Object type = row.get(ConfigConstant.CONFIG_MODEL_TYPE);
                    if (query.getType() == StorageEnum.LOG && "replay_batch".equals(type)) {
                        all.add(new HashMap<>(row));
                    }
                }
            }
            all.sort((a, b) -> Long.compare(toLongV(b.get(ConfigConstant.CONFIG_MODEL_CREATE_TIME)),
                    toLongV(a.get(ConfigConstant.CONFIG_MODEL_CREATE_TIME))));
            int total = all.size();
            int pageNum = query.getPageNum() < 1 ? 1 : query.getPageNum();
            int pageSize = query.getPageSize() < 1 ? 20 : query.getPageSize();
            int from = Math.min((pageNum - 1) * pageSize, total);
            int to = Math.min(from + pageSize, total);
            Paging<Map> paging = new Paging<>(pageNum, pageSize);
            paging.setTotal(total);
            paging.setData(all.subList(from, to));
            return paging;
        }

        private static long toLongV(Object v) {
            if (v instanceof Number) {
                return ((Number) v).longValue();
            }
            try {
                return v == null ? 0L : Long.parseLong(String.valueOf(v).trim());
            } catch (Exception e) {
                return 0L;
            }
        }

        @Override
        public void delete(Query query) {
        }

        @Override
        public void clear(StorageEnum type, String metaId) {
        }

        @Override
        public void ensure(StorageEnum type, String metaId) {
        }

        @Override
        public void add(StorageEnum type, Map params) {
            logRows.add(new HashMap<>(params));
        }

        @Override
        public void add(StorageEnum type, String metaId, Map params) {
            add(type, params);
        }

        @Override
        public void addBatch(StorageEnum type, String metaId, List<Map> list) {
        }

        @Override
        public void edit(StorageEnum type, Map params) {
        }

        @Override
        public void edit(StorageEnum type, String metaId, Map params) {
        }

        @Override
        public void editBatch(StorageEnum type, String metaId, List<Map> list) {
        }

        @Override
        public void remove(StorageEnum type, String id) {
            synchronized (logRows) {
                for (int i = 0; i < logRows.size(); i++) {
                    if (id.equals(String.valueOf(logRows.get(i).get(ConfigConstant.CONFIG_MODEL_ID)))) {
                        logRows.remove(i);
                        return;
                    }
                }
            }
        }

        @Override
        public void remove(StorageEnum type, String metaId, String id) {
            remove(type, id);
        }

        @Override
        public void removeBatch(StorageEnum type, String metaId, List<String> ids) {
        }

        @Override
        public void increment(StorageEnum type, String id, Map<String, Long> deltas) {
        }

        @Override
        public List<Map<String, Object>> queryList(SqlQuery query) {
            return new ArrayList<>();
        }
    }
}
