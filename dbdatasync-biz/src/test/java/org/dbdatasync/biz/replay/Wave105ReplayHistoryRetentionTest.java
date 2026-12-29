/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.biz.replay;

import org.dbdatasync.biz.DataSyncService;
import org.dbdatasync.common.model.Paging;
import org.dbdatasync.sdk.constant.ConfigConstant;
import org.dbdatasync.sdk.enums.StorageEnum;
import org.dbdatasync.sdk.filter.Query;
import org.dbdatasync.sdk.storage.SqlQuery;
import org.dbdatasync.sdk.storage.StorageService;
import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * Wave105：批量重推历史保留期治理（惰性淘汰超期批次历史）单测。
 *
 * <p>覆盖：超期历史行被删除且未超期行保留、批次完成后当轮历史行不被误删、
 * 清理失败（存储 remove 抛错）不阻断批次提交、无存储依赖时批次仍完整执行。</p>
 *
 * @author DBDataSync
 * @version 2.1.6
 * @date 2026-12-29
 */
public class Wave105ReplayHistoryRetentionTest {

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
        row.put(ConfigConstant.CONFIG_MODEL_JSON, "{\"batchId\":\"" + id + "\",\"total\":1,\"ok\":1,\"failed\":0}");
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

    private int countRows(String... keepIds) {
        int n = 0;
        for (Map<String, Object> row : storageService.logRows) {
            for (String id : keepIds) {
                if (id.equals(String.valueOf(row.get(ConfigConstant.CONFIG_MODEL_ID)))) {
                    n++;
                }
            }
        }
        return n;
    }

    @Test
    public void testExpiredHistoryEvictedOnSubmit() throws Exception {
        // 预置：1 条 40 天前（超期）、1 条 10 天前（保留）、1 条 29 天前（保留，接近阈值）
        seedHistory("old-40d", -40);
        seedHistory("mid-10d", -10);
        seedHistory("edge-29d", -29);
        // 提交新批次触发惰性清理
        String batchId = service.startBatch(Collections.singletonList(item("meta-1", "msg-1")));
        awaitFinished(service, batchId, 5000);

        // 超期行被删，未超期行保留，当轮新批次行已写入
        assertEquals(0, countRows("old-40d"));
        assertEquals(1, countRows("mid-10d"));
        assertEquals(1, countRows("edge-29d"));
        assertEquals(1, countRows(batchId));
        // 历史查询可见 3 行（两条旧 + 当轮新）
        Paging history = service.history(1, 10);
        assertEquals(3, history.getTotal());
    }

    @Test
    public void testNoExpiredRowsNoSideEffect() throws Exception {
        // 全部未超期：清理零删除（翻页推进到空页返回）
        seedHistory("keep-1", -5);
        seedHistory("keep-2", -1);
        String batchId = service.startBatch(Collections.singletonList(item("meta-1", "msg-1")));
        awaitFinished(service, batchId, 5000);
        assertEquals(1, countRows("keep-1"));
        assertEquals(1, countRows("keep-2"));
        assertEquals(1, countRows(batchId));
    }

    @Test
    public void testEvictFailureDoesNotBlockSubmit() throws Exception {
        seedHistory("old-1", -60);
        storageService.failOnRemove = true;
        String batchId = service.startBatch(Collections.singletonList(item("meta-1", "msg-1")));
        awaitFinished(service, batchId, 5000);
        // 批次结果不受清理失败影响
        Map<String, Object> progress = service.getProgress(batchId);
        assertEquals(Boolean.TRUE, progress.get("finished"));
        assertEquals(1, progress.get("ok"));
        assertEquals(0, progress.get("failed"));
        assertNotNull(storageService.logRows);
    }

    @Test
    public void testNullStorageSkipsEviction() throws Exception {
        inject(service, "storageService", null);
        String batchId = service.startBatch(Collections.singletonList(item("meta-1", "msg-1")));
        awaitFinished(service, batchId, 5000);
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

    /** StorageService 内存桩：query（TYPE EQUAL + 分页）+ add + remove 真实语义，其余空实现 */
    private static class StubStorageService implements StorageService {

        final List<Map<String, Object>> logRows = Collections.synchronizedList(new ArrayList<>());
        volatile boolean failOnRemove;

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
            // 按 CREATE_TIME 降序（新批次在前，旧历史在后——模拟真实存储常见排序）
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
            if (failOnRemove) {
                throw new IllegalStateException("存储删除失败");
            }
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
