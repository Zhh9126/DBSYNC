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
 * Wave109：重推历史批次 CSV 导出（exportHistoryCsv）单测。
 *
 * <p>覆盖：BOM 头与中文表头、行内容组装（批次统计 + 时间格式化 + 失败摘要拼串）、
 * CSV 单元格转义（含逗号/引号/换行）、空历史仅表头、maxRows 截断与非法值兜底、
 * JSON 解析失败行用主键兜底。</p>
 *
 * @author DBDataSync
 * @version 2.1.6
 * @date 2026-12-29
 */
public class Wave109ReplayHistoryExportTest {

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

    /** 造一行历史（JSON 快照形式，与 persistBatch 写入一致） */
    private void seedSnapshot(String batchId, int total, int ok, int failed, long startOffsetMs) {
        Map<String, Object> snapshot = new LinkedHashMap<>();
        snapshot.put("batchId", batchId);
        snapshot.put("total", total);
        snapshot.put("ok", ok);
        snapshot.put("failed", failed);
        snapshot.put("startTime", System.currentTimeMillis() - startOffsetMs);
        snapshot.put("endTime", System.currentTimeMillis() - startOffsetMs + 500);
        snapshot.put("costMs", 500);
        List<Map<String, String>> errors = new ArrayList<>();
        Map<String, String> e = new LinkedHashMap<>();
        e.put("messageId", "msg-1");
        e.put("message", "模拟失败, 含逗号");
        errors.add(e);
        snapshot.put("errors", errors);

        Map<String, Object> row = new HashMap<>();
        row.put(ConfigConstant.CONFIG_MODEL_ID, batchId);
        row.put(ConfigConstant.CONFIG_MODEL_TYPE, "replay_batch");
        row.put(ConfigConstant.CONFIG_MODEL_CREATE_TIME, System.currentTimeMillis() - startOffsetMs);
        row.put(ConfigConstant.CONFIG_MODEL_JSON, com.alibaba.fastjson2.JSON.toJSONString(snapshot));
        storageService.logRows.add(row);
    }

    @Test
    public void testExportCsvContent() {
        seedSnapshot("b-1", 2, 1, 1, 3600_000L);
        String csv = service.exportHistoryCsv(100);
        // BOM 头 + 中文表头
        assertTrue(csv.startsWith("\ufeff"));
        assertTrue(csv.contains("批次ID,总数,成功,失败,耗时(ms),开始时间,完成时间,失败摘要"));
        // 行内容：统计 + 失败摘要（含逗号字段被引号包裹转义）
        assertTrue(csv.contains("b-1,2,1,1,500,"));
        // 失败摘要单元格：msg-1：模拟失败, 含逗号 → 含逗号需引号包裹
        assertTrue(csv.contains("\"msg-1：模拟失败, 含逗号\""));
        // 时间列非空（yyyy-MM-dd HH:mm:ss 格式 19 位）
        int lines = csv.split("\r\n").length;
        assertEquals(2, lines); // 表头 + 1 行
    }

    @Test
    public void testExportEmptyAndBailout() {
        // 空历史：仅表头
        String csv = service.exportHistoryCsv(100);
        String[] lines = csv.split("\r\n");
        assertEquals(1, lines.length);
        // 非法 maxRows（0/负/超 5000）：按 1000 兜底不抛错
        service.exportHistoryCsv(0);
        service.exportHistoryCsv(-5);
        service.exportHistoryCsv(9999);
    }

    @Test
    public void testExportMaxRowsTruncate() {
        // 3 行历史（时间差拉开保证降序稳定：t-3 最新 → t-2 → t-1 最老）+ maxRows=2：
        // 只导出 2 行（最老的 t-1 被截断）
        seedSnapshot("t-1", 1, 1, 0, 7200_000L);
        seedSnapshot("t-2", 1, 1, 0, 3600_000L);
        seedSnapshot("t-3", 1, 1, 0, 1000_000L);
        String csv = service.exportHistoryCsv(2);
        String[] lines = csv.split("\r\n");
        assertEquals(3, lines.length); // 表头 + 2 行
        assertTrue(csv.contains("t-2"));
        assertTrue(csv.contains("t-3"));
        assertFalse(csv.contains("t-1"));
    }

    @Test
    public void testExportBrokenJsonFallback() {
        // JSON 解析失败的行：主键兜底（batchId 列 = 行 ID，其余列为 null 文本）
        Map<String, Object> row = new HashMap<>();
        row.put(ConfigConstant.CONFIG_MODEL_ID, "broken-1");
        row.put(ConfigConstant.CONFIG_MODEL_TYPE, "replay_batch");
        row.put(ConfigConstant.CONFIG_MODEL_CREATE_TIME, System.currentTimeMillis());
        row.put(ConfigConstant.CONFIG_MODEL_JSON, "{not-json");
        storageService.logRows.add(row);
        String csv = service.exportHistoryCsv(100);
        assertTrue(csv.contains("broken-1"));
        String[] lines = csv.split("\r\n");
        assertEquals(2, lines.length);
    }

    @Test
    public void testCsvCellEscape() {
        assertEquals("plain", ReplayBatchService.csvCell("plain"));
        assertEquals("\"a,b\"", ReplayBatchService.csvCell("a,b"));
        assertEquals("\"a\"\"b\"", ReplayBatchService.csvCell("a\"b"));
        // 换行合并为单空格（避免破坏行结构）
        assertEquals("a b", ReplayBatchService.csvCell("a\r\nb"));
        assertEquals("a b", ReplayBatchService.csvCell("a\r\r\n\nb"));
        assertEquals("", ReplayBatchService.csvCell(null));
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
