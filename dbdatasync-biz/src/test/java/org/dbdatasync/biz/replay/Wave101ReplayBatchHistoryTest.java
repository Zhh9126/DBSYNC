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
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Wave101：批量重推批次历史持久化单测。
 *
 * <p>覆盖：批次完成后 LOG 快照落库（type=replay_batch，JSON 可解析回统计视图）、
 * 历史分页查询（含快照解析 + 行主键/时间兜底）、写入失败不阻断批次执行
 * （结果仍正确、仅缺历史）、其他类型日志不混入历史查询。</p>
 *
 * @author DBDataSync
 * @version 2.1.6
 * @date 2026-12-29
 */
public class Wave101ReplayBatchHistoryTest {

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
    public void testBatchPersistedAsLogRow() throws Exception {
        dataSyncService.failMessageIds.add("msg-2");
        List<Map<String, String>> items = new ArrayList<>();
        items.add(item("meta-1", "msg-1"));
        items.add(item("meta-1", "msg-2"));
        String batchId = service.startBatch(items);
        awaitFinished(service, batchId, 5000);

        // LOG 落库一行：ID=batchId / TYPE=replay_batch / JSON=统计快照
        assertEquals(1, storageService.logRows.size());
        Map<String, Object> row = storageService.logRows.get(0);
        assertEquals(batchId, String.valueOf(row.get(ConfigConstant.CONFIG_MODEL_ID)));
        assertEquals("replay_batch", String.valueOf(row.get(ConfigConstant.CONFIG_MODEL_TYPE)));
        assertNotNull(row.get(ConfigConstant.CONFIG_MODEL_CREATE_TIME));

        // 历史查询解析回统计视图
        Paging history = service.history(1, 10);
        assertEquals(1, history.getTotal());
        List<Map<String, Object>> data = (List<Map<String, Object>>) history.getData();
        assertEquals(1, data.size());
        Map<String, Object> snapshot = data.get(0);
        assertEquals(batchId, String.valueOf(snapshot.get("batchId")));
        assertEquals(2, ((Number) snapshot.get("total")).intValue());
        assertEquals(1, ((Number) snapshot.get("ok")).intValue());
        assertEquals(1, ((Number) snapshot.get("failed")).intValue());
        assertTrue(((Number) snapshot.get("costMs")).longValue() >= 0);
        List<Map<String, String>> errors = (List<Map<String, String>>) snapshot.get("errors");
        assertEquals(1, errors.size());
        assertEquals("msg-2", errors.get(0).get("messageId"));
    }

    @Test
    public void testHistoryPagingAndBailout() throws Exception {
        // 造 3 个批次
        for (int i = 0; i < 3; i++) {
            awaitFinished(service, service.startBatch(
                    Collections.singletonList(item("meta-1", "msg-" + i))), 5000);
        }
        // 另写一条其他类型日志（不应混入历史）
        Map<String, Object> other = new HashMap<>();
        other.put(ConfigConstant.CONFIG_MODEL_ID, "other-1");
        other.put(ConfigConstant.CONFIG_MODEL_TYPE, "connector");
        other.put(ConfigConstant.CONFIG_MODEL_JSON, "{\"x\":1}");
        other.put(ConfigConstant.CONFIG_MODEL_CREATE_TIME, 1L);
        storageService.logRows.add(other);

        Paging page1 = service.history(1, 2);
        assertEquals(3, page1.getTotal());
        assertEquals(2, ((List) page1.getData()).size());
        Paging page2 = service.history(2, 2);
        assertEquals(3, page2.getTotal());
        assertEquals(1, ((List) page2.getData()).size());
        // 非法分页参数兜底（页码/页大小最小化为 1/20）
        Paging page0 = service.history(0, 0);
        assertEquals(3, page0.getTotal());

        // JSON 解析失败的行：主键/时间兜底仍可返回
        Map<String, Object> broken = new HashMap<>();
        broken.put(ConfigConstant.CONFIG_MODEL_ID, "broken-1");
        broken.put(ConfigConstant.CONFIG_MODEL_TYPE, "replay_batch");
        broken.put(ConfigConstant.CONFIG_MODEL_JSON, "{not-json");
        broken.put(ConfigConstant.CONFIG_MODEL_CREATE_TIME, 2L);
        storageService.logRows.add(broken);
        Paging all = service.history(1, 10);
        assertEquals(4, all.getTotal());
        Map<String, Object> brokenView = null;
        for (Map<String, Object> m : (List<Map<String, Object>>) all.getData()) {
            if ("broken-1".equals(String.valueOf(m.get("batchId")))) {
                brokenView = m;
            }
        }
        assertNotNull(brokenView);
    }

    @Test
    public void testPersistFailureDoesNotBreakBatch() throws Exception {
        // 存储写入抛错：批次结果不受影响（进度查询正常、历史缺失仅告警）
        storageService.failOnAdd = true;
        String batchId = service.startBatch(Collections.singletonList(item("meta-1", "msg-1")));
        awaitFinished(service, batchId, 5000);
        Map<String, Object> progress = service.getProgress(batchId);
        assertEquals(Boolean.TRUE, progress.get("finished"));
        assertEquals(1, progress.get("ok"));
        assertEquals(0, progress.get("failed"));
        assertEquals(0, storageService.logRows.size());
        Paging history = service.history(1, 10);
        assertEquals(0, history.getTotal());
    }

    @Test
    public void testNullStorageSkipsPersist() throws Exception {
        // storageService 未注入（极端场景）：批次仍完整执行
        inject(service, "storageService", null);
        String batchId = service.startBatch(Collections.singletonList(item("meta-1", "msg-1")));
        awaitFinished(service, batchId, 5000);
        assertEquals(1, service.getProgress(batchId).get("ok"));
    }

    /** DataSyncService 桩 */
    private static class StubDataSyncService implements DataSyncService {

        final List<String> failMessageIds = new ArrayList<>();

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
            if (failMessageIds.contains(params.get("messageId"))) {
                throw new RuntimeException("模拟失败");
            }
            return params.get("messageId");
        }

        @Override
        public void syncBatch(org.dbdatasync.biz.model.DataSyncRequest request) {
        }
    }

    /** StorageService 内存桩：只实现 add 与 query（TYPE EQUAL 过滤 + 简单分页），其余空实现 */
    private static class StubStorageService implements StorageService {

        final List<Map<String, Object>> logRows = Collections.synchronizedList(new ArrayList<>());
        volatile boolean failOnAdd;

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
            if (failOnAdd) {
                throw new IllegalStateException("存储写入失败");
            }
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
        }

        @Override
        public void remove(StorageEnum type, String metaId, String id) {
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
