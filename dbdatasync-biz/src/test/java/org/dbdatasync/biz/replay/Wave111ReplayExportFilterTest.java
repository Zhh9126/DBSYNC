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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Wave111：历史批次 CSV 导出筛选联动（时间窗 + 仅失败批次）单测。
 *
 * <p>覆盖：完成时间窗过滤（窗内保留/窗前窗后剔除、无 endTime 兜底按行时间判）、
 * onlyFailed 过滤（含失败保留/全成功剔除）、组合筛选、无筛选等同全量导出。</p>
 *
 * @author DBDataSync
 * @version 2.1.6
 * @date 2026-12-29
 */
public class Wave111ReplayExportFilterTest {

    private static final long NOW = System.currentTimeMillis();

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

    /** 造一行历史（快照 JSON，与 persistBatch 写入格式一致） */
    private void seed(String batchId, int failed, long endTimeOffsetMs) {
        Map<String, Object> snapshot = new LinkedHashMap<>();
        snapshot.put("batchId", batchId);
        snapshot.put("total", 2);
        snapshot.put("ok", 2 - failed);
        snapshot.put("failed", failed);
        snapshot.put("startTime", NOW + endTimeOffsetMs - 500);
        snapshot.put("endTime", NOW + endTimeOffsetMs);
        snapshot.put("costMs", 500);
        snapshot.put("errors", new ArrayList<>());

        Map<String, Object> row = new HashMap<>();
        row.put(ConfigConstant.CONFIG_MODEL_ID, batchId);
        row.put(ConfigConstant.CONFIG_MODEL_TYPE, "replay_batch");
        row.put(ConfigConstant.CONFIG_MODEL_CREATE_TIME, NOW + endTimeOffsetMs);
        row.put(ConfigConstant.CONFIG_MODEL_JSON, com.alibaba.fastjson2.JSON.toJSONString(snapshot));
        storageService.logRows.add(row);
    }

    @Test
    public void testTimeWindowFilter() {
        seed("recent", 0, -3600_000L);   // 1 小时前
        seed("old-2d", 0, -2 * 86400_000L);  // 2 天前
        // 窗口：1.5 天前 ~ 当前
        long start = NOW - 86400_000L * 3 / 2;
        String csv = service.exportHistoryCsv(100, start, null, false);
        assertTrue(csv.contains("recent"));
        assertFalse(csv.contains("old-2d"));
        // 反向窗口：当前之后（不含任何行）→ 仅表头
        csv = service.exportHistoryCsv(100, NOW + 60000, null, false);
        assertEquals(1, csv.split("\r\n").length);
        // endTime 上界：只保留 1.5 天前之前
        csv = service.exportHistoryCsv(100, null, NOW - 86400_000L * 3 / 2, false);
        assertTrue(csv.contains("old-2d"));
        assertFalse(csv.contains("recent"));
    }

    @Test
    public void testOnlyFailedFilter() {
        seed("ok-1", 0, -1000_000L);
        seed("fail-1", 1, -2000_000L);
        // 全量：两行
        String all = service.exportHistoryCsv(100, null, null, false);
        assertTrue(all.contains("ok-1"));
        assertTrue(all.contains("fail-1"));
        // 仅失败：一行
        String failedOnly = service.exportHistoryCsv(100, null, null, true);
        assertFalse(failedOnly.contains("ok-1"));
        assertTrue(failedOnly.contains("fail-1"));
        assertEquals(2, failedOnly.split("\r\n").length); // 表头 + 1 行
    }

    @Test
    public void testCombinedFilter() {
        seed("old-ok", 0, -3 * 86400_000L);
        seed("old-fail", 2, -2 * 86400_000L);
        seed("new-fail", 1, -3600_000L);
        // 组合：1.5 天前之前 + 仅失败 → 只剩 old-fail
        String csv = service.exportHistoryCsv(100, null, NOW - 86400_000L * 3 / 2, true);
        assertTrue(csv.contains("old-fail"));
        assertFalse(csv.contains("new-fail"));
        assertFalse(csv.contains("old-ok"));
    }

    @Test
    public void testNoFilterEqualsFullExport() {
        seed("a", 0, -1000_000L);
        seed("b", 1, -2000_000L);
        String legacy = service.exportHistoryCsv(100);
        String full = service.exportHistoryCsv(100, null, null, false);
        assertEquals(legacy, full);
        assertEquals(3, full.split("\r\n").length);
    }

    /** DataSyncService 空桩 */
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

    /** StorageService 内存桩（query 按 CREATE_TIME 降序分页） */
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
