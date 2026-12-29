/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.biz.impl;

import org.dbdatasync.parser.model.Meta;
import org.junit.Test;

import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Wave130：校验任务执行摘要视图组装（ValidateSyncServiceImpl.buildTaskSummaryView）。
 *
 * <p>覆盖：执行完成态（total/diff/fixed 计数 + 已完成中文）、运行中态、
 * 未执行（Meta 为 null 计数归零 + executed=false）、Meta 存在但 state=0。</p>
 *
 * @author DBDataSync
 * @version 2.1.6
 * @date 2026-12-30
 */
public class Wave130TaskSummaryTest {

    private static Meta meta(int state, long total, long success, long fail, long diff, long fixed) {
        Meta m = new Meta();
        m.setState(state);
        m.setTotal(new AtomicLong(total));
        m.setSuccess(new AtomicLong(success));
        m.setFail(new AtomicLong(fail));
        m.setDiff(new AtomicLong(diff));
        m.setFixed(new AtomicLong(fixed));
        m.setBeginTime(1000L);
        m.setEndTime(2000L);
        return m;
    }

    @Test
    public void testDoneSummary() {
        Meta m = meta(3, 10, 8, 0, 2, 0);
        Map<String, Object> view = ValidateSyncServiceImpl.buildTaskSummaryView("任务A", "full", m);
        assertEquals("任务A", view.get("name"));
        assertEquals("full", view.get("compareMode"));
        assertEquals(3, view.get("state"));
        assertEquals("已完成", view.get("stateText"));
        assertEquals(Boolean.TRUE, view.get("executed"));
        assertEquals(10L, view.get("total"));
        assertEquals(8L, view.get("success"));
        assertEquals(2L, view.get("diff"));
        assertEquals(0L, view.get("fixed"));
        assertEquals(1000L, view.get("beginTime"));
        assertEquals(2000L, view.get("endTime"));
    }

    @Test
    public void testRunningSummary() {
        Meta m = meta(1, 5, 3, 0, 0, 0);
        Map<String, Object> view = ValidateSyncServiceImpl.buildTaskSummaryView("任务B", "sample", m);
        assertEquals("运行中", view.get("stateText"));
        assertEquals(Boolean.TRUE, view.get("executed"));
        assertEquals(5L, view.get("total"));
    }

    @Test
    public void testNullMetaNotExecuted() {
        Map<String, Object> view = ValidateSyncServiceImpl.buildTaskSummaryView("任务C", "health", null);
        assertEquals(0, view.get("state"));
        assertEquals("未运行", view.get("stateText"));
        assertEquals(Boolean.FALSE, view.get("executed"));
        assertEquals(0L, view.get("total"));
        assertEquals(0L, view.get("diff"));
        assertEquals(0L, view.get("fixed"));
        assertEquals("health", view.get("compareMode"));
    }

    @Test
    public void testZeroStateMeta() {
        // Meta 存在但 state=0（未执行）
        Meta m = meta(0, 0, 0, 0, 0, 0);
        Map<String, Object> view = ValidateSyncServiceImpl.buildTaskSummaryView("任务D", null, m);
        assertEquals("未运行", view.get("stateText"));
        assertEquals(Boolean.FALSE, view.get("executed"));
        assertEquals("", view.get("compareMode"));
    }
}
