package org.dbdatasync.biz.catalog;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import org.dbdatasync.biz.MappingService;
import org.dbdatasync.biz.ValidateSyncService;
import org.dbdatasync.biz.dblink.DbLinkConnectionSource;
import org.dbdatasync.biz.etl.EtlPipelineService;
import org.junit.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.*;

/**
 * Wave37-C：数据资产目录聚合（容错、计数、任务合并）。
 */
public class Wave37DataCatalogTest {

    @Test
    public void summaryEmptyWhenNoAssets() throws Exception {
        DataCatalogService svc = service(null, null, new FakeEtlService(tmp()));
        JSONObject s = svc.summary();
        assertEquals(0, s.getIntValue("mappingCount"));
        assertEquals(0, s.getIntValue("runningCount"));
        assertEquals(0, s.getIntValue("compareCount"));
        assertEquals(0, s.getIntValue("etlCount"));
        assertNull(s.getString("lastSyncAt"));
        assertTrue(svc.sources().isEmpty());
        assertTrue(svc.tasks().isEmpty());
    }

    @Test
    public void etlPipelinesCountedAndMergedIntoTasks() throws Exception {
        FakeEtlService etl = new FakeEtlService(tmp());
        JSONObject a = new JSONObject();
        a.put("id", "PIPE-A");
        a.put("name", "管道A");
        a.put("lastRunStatus", "SUCCESS");
        JSONObject b = new JSONObject();
        b.put("id", "PIPE-B");
        b.put("name", "管道B");
        b.put("lastRunStatus", "FAILED");
        etl.pipelines.add(a);
        etl.pipelines.add(b);
        DataCatalogService svc = service(null, null, etl);
        JSONObject s = svc.summary();
        assertEquals(2, s.getIntValue("etlCount"));
        List<JSONObject> tasks = svc.tasks();
        assertEquals(2, tasks.size());
        for (JSONObject t : tasks) {
            assertEquals("ETL", t.getString("type"));
            assertNotNull(t.getString("name"));
        }
    }

    @Test
    public void failingMappingSourceDoesNotBreakSummary() throws Exception {
        DataCatalogService svc = service(RuntimeException.class, null, new FakeEtlService(tmp()));
        JSONObject s = svc.summary();
        assertEquals(0, s.getIntValue("mappingCount"));
        assertEquals(0, s.getIntValue("compareCount"));
        assertNotNull(s);
        assertTrue(svc.sources().isEmpty());
    }

    @Test
    public void failingCompareSourceKeepsEtlAssets() throws Exception {
        FakeEtlService etl = new FakeEtlService(tmp());
        JSONObject a = new JSONObject();
        a.put("id", "PIPE-X");
        a.put("name", "管道X");
        etl.pipelines.add(a);
        DataCatalogService svc = service(null, RuntimeException.class, etl);
        JSONObject s = svc.summary();
        assertEquals(1, s.getIntValue("etlCount"));
        assertEquals(0, s.getIntValue("compareCount"));
    }

    /* ---------------- 构造与桩 ---------------- */

    private static DataCatalogService service(Class<? extends RuntimeException> mappingFailure,
                                              Class<? extends RuntimeException> compareFailure,
                                              EtlPipelineService etl) throws Exception {
        DataCatalogService svc = new DataCatalogService();
        set(svc, "mappingService", MappingService.class, mappingFailure);
        set(svc, "validateSyncService", ValidateSyncService.class, compareFailure);
        Field f = DataCatalogService.class.getDeclaredField("etlPipelineService");
        f.setAccessible(true);
        f.set(svc, etl);
        return svc;
    }

    private static void set(Object target, String field, Class<?> iface, Class<? extends RuntimeException> failure) throws Exception {
        Object proxy = Proxy.newProxyInstance(iface.getClassLoader(), new Class<?>[]{iface}, (p, m, a) -> {
            if (failure != null) {
                throw failure.getDeclaredConstructor(String.class).newInstance("source down");
            }
            return null;
        });
        Field f = DataCatalogService.class.getDeclaredField(field);
        f.setAccessible(true);
        f.set(target, proxy);
    }

    private static String tmp() throws Exception {
        return Files.createTempDirectory("wave37-catalog").resolve("etl.json").toString();
    }

    /** EtlPipelineService 桩：仅覆写 list()。 */
    private static final class FakeEtlService extends EtlPipelineService {
        final List<JSONObject> pipelines = new ArrayList<>();

        FakeEtlService(String storePath) {
            super(new FakeDb(), storePath);
        }

        @Override
        public List<JSONObject> list() {
            return new ArrayList<>(pipelines);
        }
    }

    private static final class FakeDb implements DbLinkConnectionSource {
        public java.sql.Connection open(String connectorId) {
            throw new UnsupportedOperationException("catalog test never opens connections");
        }
    }
}
