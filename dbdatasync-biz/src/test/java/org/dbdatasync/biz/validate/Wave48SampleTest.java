package org.dbdatasync.biz.validate;

import org.dbdatasync.biz.BizException;
import org.dbdatasync.biz.impl.ValidateSyncServiceImpl;
import org.dbdatasync.parser.impl.ValidateSyncExecutor;
import org.dbdatasync.sdk.model.ValidateSyncTask;
import org.junit.Test;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.*;

/**
 * Wave48-A：对比任务抽样比例（sampleRatio 0-100，0=全量默认，对标 NineData 按需抽样对比）。
 */
public class Wave48SampleTest {

    /* ① add/edit 透传: checkTask(add/edit 共用入口) 解析 params.sampleRatio set 到任务模型 */
    @Test
    public void saveTaskCarriesSampleRatio() throws Exception {
        ValidateSyncTask task = invokeCheckTask("T48", params("name", "抽样任务", "sampleRatio", "20"));
        assertEquals(20, task.getSampleRatio());
    }

    /* ② 非法值(-1/101/abc) 抛 BizException, 消息含"抽样比例" */
    @Test
    public void invalidSampleRatioRejected() {
        for (String bad : new String[]{"-1", "101", "abc"}) {
            try {
                invokeCheckTask("T48", params("name", "x", "sampleRatio", bad));
                fail("should reject sampleRatio=" + bad);
            } catch (InvocationTargetException e) {
                assertTrue("cause should be BizException: " + e.getCause(), e.getCause() instanceof BizException);
                assertTrue(String.valueOf(e.getCause().getMessage()).contains("抽样比例"));
            } catch (Exception e) {
                fail("unexpected: " + e);
            }
        }
    }

    /* ③ 执行器跳过逻辑: 10 行 fake 数据 sampleRatio=50 → ratioStep=2 命中 5 行; 20% → step 5 命中 2 行 */
    @Test
    public void executorSkipsNonSampledRows() {
        assertEquals(2, ValidateSyncExecutor.ratioStepOf(50));
        int compared = 0;
        for (long rowIndex = 0; rowIndex < 10; rowIndex++) {
            if (ValidateSyncExecutor.sampleRowHit(rowIndex, 2)) {
                compared++;
            }
        }
        assertEquals(5, compared);
        assertEquals(5, ValidateSyncExecutor.ratioStepOf(20));
        int compared20 = 0;
        for (long rowIndex = 0; rowIndex < 10; rowIndex++) {
            if (ValidateSyncExecutor.sampleRowHit(rowIndex, 5)) {
                compared20++;
            }
        }
        assertEquals(2, compared20);
        // 100% 抽样 = 逐行全比对
        assertEquals(1, ValidateSyncExecutor.ratioStepOf(100));
    }

    /* ④ 默认 0=全量: 模型默认值 + 步长 1 全命中 + params 未配置不覆盖 */
    @Test
    public void defaultZeroMeansFullCompare() throws Exception {
        assertEquals(0, new ValidateSyncTask().getSampleRatio());
        assertEquals(1, ValidateSyncExecutor.ratioStepOf(0));
        assertTrue(ValidateSyncExecutor.sampleRowHit(7, 1));
        ValidateSyncTask task = invokeCheckTask("T48", params("name", "全量任务"));
        assertEquals(0, task.getSampleRatio());
    }

    /* ---------------- 工具 ---------------- */

    private static Map<String, String> params(String... kv) {
        Map<String, String> m = new HashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            m.put(kv[i], kv[i + 1]);
        }
        return m;
    }

    private static ValidateSyncTask invokeCheckTask(String id, Map<String, String> params) throws Exception {
        ValidateSyncServiceImpl service = new ValidateSyncServiceImpl();
        ValidateSyncTask task = new ValidateSyncTask();
        task.setId(id);
        Method m = ValidateSyncServiceImpl.class.getDeclaredMethod("checkTask", ValidateSyncTask.class, Map.class);
        m.setAccessible(true);
        m.invoke(service, task, params);
        return task;
    }
}
