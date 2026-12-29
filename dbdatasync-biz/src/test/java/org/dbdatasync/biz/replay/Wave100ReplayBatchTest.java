/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.biz.replay;

import org.dbdatasync.biz.DataSyncService;
import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Wave100：服务端批量重推（ReplayBatchService）单测。
 *
 * <p>覆盖：参数校验（空列表/缺 metaId/缺 messageId）、批次执行与进度统计
 * （成功/失败混合计数、finished 状态、耗时字段）、执行中进度可见（Latch 阻塞
 * 验证 running + current）、批次 FIFO 淘汰（超过上限后旧批次进度不可查）、
 * 单线程串行执行顺序（提交顺序即执行顺序）。</p>
 *
 * @author DBDataSync
 * @version 2.1.6
 * @date 2026-12-29
 */
public class Wave100ReplayBatchTest {

    private StubDataSyncService dataSyncService;
    private ReplayBatchService service;

    @Before
    public void setUp() {
        dataSyncService = new StubDataSyncService();
        service = new ReplayBatchService();
        inject(service, "dataSyncService", dataSyncService);
    }

    /** 反射注入（沿用项目测试风格，避免为测试引入 setter） */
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
        fail("批次未在 " + timeoutMs + "ms 内完成");
    }

    @Test
    public void testParamValidation() {
        try {
            service.startBatch(null);
            fail("空列表应抛 IllegalArgumentException");
        } catch (IllegalArgumentException expected) {
            assertNotNull(expected.getMessage());
        }
        try {
            service.startBatch(new ArrayList<>());
            fail("空列表应抛 IllegalArgumentException");
        } catch (IllegalArgumentException expected) {
            assertNotNull(expected.getMessage());
        }
        // 缺 metaId
        List<Map<String, String>> noMeta = new ArrayList<>();
        Map<String, String> m1 = new HashMap<>();
        m1.put("messageId", "msg-1");
        noMeta.add(m1);
        try {
            service.startBatch(noMeta);
            fail("缺 metaId 应抛 IllegalArgumentException");
        } catch (IllegalArgumentException expected) {
            assertNotNull(expected.getMessage());
        }
        // 缺 messageId
        List<Map<String, String>> noMsg = new ArrayList<>();
        Map<String, String> m2 = new HashMap<>();
        m2.put("metaId", "meta-1");
        noMsg.add(m2);
        try {
            service.startBatch(noMsg);
            fail("缺 messageId 应抛 IllegalArgumentException");
        } catch (IllegalArgumentException expected) {
            assertNotNull(expected.getMessage());
        }
        // batchId 为空
        try {
            service.getProgress("");
            fail("空 batchId 应抛 IllegalArgumentException");
        } catch (IllegalArgumentException expected) {
            assertNotNull(expected.getMessage());
        }
        // batchId 不存在
        try {
            service.getProgress("not-exist");
            fail("不存在的 batchId 应抛 IllegalArgumentException");
        } catch (IllegalArgumentException expected) {
            assertTrue(String.valueOf(expected.getMessage()).contains("不存在"));
        }
    }

    @Test
    public void testMixedResultProgress() throws Exception {
        // 3 项：msg-1 成功 / msg-2 失败 / msg-3 成功
        dataSyncService.failMessageIds.add("msg-2");
        List<Map<String, String>> items = new ArrayList<>();
        items.add(item("meta-1", "msg-1"));
        items.add(item("meta-1", "msg-2"));
        items.add(item("meta-1", "msg-3"));
        String batchId = service.startBatch(items);
        assertNotNull(batchId);
        awaitFinished(service, batchId, 5000);

        Map<String, Object> progress = service.getProgress(batchId);
        assertEquals(3, progress.get("total"));
        assertEquals(3, progress.get("done"));
        assertEquals(2, progress.get("ok"));
        assertEquals(1, progress.get("failed"));
        assertEquals(Boolean.TRUE, progress.get("finished"));
        assertEquals(Boolean.FALSE, progress.get("running"));
        assertTrue((Long) progress.get("costMs") >= 0L);
        assertEquals("", progress.get("current"));
        // 失败摘要
        List<Map<String, String>> errors = (List<Map<String, String>>) progress.get("errors");
        assertEquals(1, errors.size());
        assertEquals("msg-2", errors.get(0).get("messageId"));
        assertEquals("模拟失败", errors.get(0).get("message"));
        // stub 收到完整参数（metaId/messageId/migration 原样透传给单行重推）
        assertEquals(3, dataSyncService.executedParams.size());
        assertEquals("meta-1", dataSyncService.executedParams.get(1).get("metaId"));
        assertEquals("msg-2", dataSyncService.executedParams.get(1).get("messageId"));
        assertEquals("1", dataSyncService.executedParams.get(1).get("migration"));
    }

    @Test
    public void testRunningProgressVisible() throws Exception {
        // 第一项用 Latch 阻塞执行线程，验证执行中进度的 running + current 可见
        CountDownLatch blocker = new CountDownLatch(1);
        dataSyncService.blocker = blocker;
        List<Map<String, String>> items = new ArrayList<>();
        items.add(item("meta-1", "msg-block"));
        items.add(item("meta-1", "msg-next"));
        String batchId = service.startBatch(items);
        // 等待第一项开始执行（stub 记录后阻塞）
        long deadline = System.currentTimeMillis() + 5000;
        while (dataSyncService.executedParams.isEmpty() && System.currentTimeMillis() < deadline) {
            Thread.sleep(10);
        }
        assertFalse(dataSyncService.executedParams.isEmpty());
        Map<String, Object> progress = service.getProgress(batchId);
        assertEquals(Boolean.TRUE, progress.get("running"));
        assertEquals(Boolean.FALSE, progress.get("finished"));
        assertEquals("msg-block", progress.get("current"));
        assertEquals(0, progress.get("done"));
        // 放行后批次应完成且两项均成功
        blocker.countDown();
        awaitFinished(service, batchId, 5000);
        progress = service.getProgress(batchId);
        assertEquals(2, progress.get("done"));
        assertEquals(2, progress.get("ok"));
        assertEquals(0, progress.get("failed"));
    }

    @Test
    public void testFifoEviction() throws Exception {
        // 连续提交超过 MAX_BATCHES（50）个批次，最早批次应被淘汰
        List<String> ids = new ArrayList<>();
        for (int i = 0; i < 55; i++) {
            ids.add(service.startBatch(java.util.Collections.singletonList(item("meta-1", "msg-" + i))));
        }
        // 首批已淘汰
        try {
            service.getProgress(ids.get(0));
            fail("首批应已被 FIFO 淘汰");
        } catch (IllegalArgumentException expected) {
            assertTrue(String.valueOf(expected.getMessage()).contains("不存在"));
        }
        // 最近批次仍在（执行可能尚未完成，只验证可查询）
        assertNotNull(service.getProgress(ids.get(54)));
        // 全部执行完毕后 stub 收到 55 项（单线程串行全部入列）
        long deadline = System.currentTimeMillis() + 10000;
        while (dataSyncService.executedParams.size() < 55 && System.currentTimeMillis() < deadline) {
            Thread.sleep(20);
        }
        assertEquals(55, dataSyncService.executedParams.size());
    }

    @Test
    public void testSerialExecutionOrder() throws Exception {
        // 单线程串行：提交顺序即执行顺序
        List<Map<String, String>> items = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            items.add(item("meta-1", "msg-" + i));
        }
        String batchId = service.startBatch(items);
        awaitFinished(service, batchId, 5000);
        assertEquals(10, dataSyncService.executedParams.size());
        for (int i = 0; i < 10; i++) {
            assertEquals("msg-" + i, dataSyncService.executedParams.get(i).get("messageId"));
        }
        assertNull(dataSyncService.exceptionSeen);
    }

    /** DataSyncService 桩：按 messageId 决定成败，支持 Latch 阻塞与执行记录 */
    private static class StubDataSyncService implements DataSyncService {

        final List<Map<String, String>> executedParams = Collections.synchronizedList(new ArrayList<>());
        final List<String> failMessageIds = new ArrayList<>();
        volatile CountDownLatch blocker;
        volatile RuntimeException exceptionSeen;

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
            CountDownLatch latch = blocker;
            if (latch != null) {
                try {
                    latch.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            if (failMessageIds.contains(params.get("messageId"))) {
                RuntimeException ex = new RuntimeException("模拟失败");
                exceptionSeen = ex;
                throw ex;
            }
            return params.get("messageId");
        }

        @Override
        public void syncBatch(org.dbdatasync.biz.model.DataSyncRequest request) {
            // 本测试不涉及
        }
    }
}
