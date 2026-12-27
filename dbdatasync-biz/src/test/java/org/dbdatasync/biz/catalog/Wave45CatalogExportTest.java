package org.dbdatasync.biz.catalog;

import com.alibaba.fastjson2.JSONObject;
import org.dbdatasync.biz.MappingService;
import org.dbdatasync.biz.ValidateSyncService;
import org.dbdatasync.biz.dblink.DbLinkConnectionSource;
import org.dbdatasync.biz.etl.EtlPipelineService;
import org.dbdatasync.biz.vo.MappingVO;
import org.dbdatasync.biz.vo.MetaVO;
import org.dbdatasync.common.model.Paging;
import org.dbdatasync.parser.model.Connector;
import org.junit.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.*;

/**
 * Wave45-C：数据资产 CSV 导出（表头/状态映射/两段拼接/非法 scope/转义）。
 */
public class Wave45CatalogExportTest {

    @Test
    public void tasksExportHasHeaderAndStateText() throws Exception {
        Paging<MappingVO> page = new Paging<>(1, 20);
        page.setData(Collections.singletonList(
                mapping("M-1", "订单同步", "mysql-src", "MySQL主库", "pg-tgt", "PG从库", 1)));
        FakeEtlService etl = new FakeEtlService(tmp());
        JSONObject p = new JSONObject();
        p.put("id", "PIPE-1");
        p.put("name", "管道一");
        p.put("lastRunStatus", "SUCCESS");
        etl.pipelines.add(p);
        DataCatalogService svc = service(page, null, etl);
        String csv = svc.exportCsv("tasks");
        assertTrue(csv.startsWith("\uFEFF类型,名称,状态,更新时间\r\n"));
        assertTrue(csv.contains("SYNC,订单同步,运行中,"));
        assertTrue(csv.contains("ETL,管道一,已完成,"));
        assertFalse(csv.contains("# 任务资产"));
        assertTrue(csv.endsWith("\r\n"));
    }

    @Test
    public void emptyTasksExportContainsHeaderOnly() throws Exception {
        DataCatalogService svc = service(null, null, new FakeEtlService(tmp()));
        assertEquals("\uFEFF类型,名称,状态,更新时间\r\n", svc.exportCsv("tasks"));
        assertEquals("\uFEFF角色,名称,任务数\r\n", svc.exportCsv("sources"));
    }

    @Test
    public void sourcesExportColumns() throws Exception {
        Paging<MappingVO> page = new Paging<>(1, 20);
        page.setData(Collections.singletonList(
                mapping("M-2", "库存同步", "src-db", "源库A", "tgt-db", "目标库B", 0)));
        DataCatalogService svc = service(page, null, new FakeEtlService(tmp()));
        String csv = svc.exportCsv("sources");
        assertTrue(csv.startsWith("\uFEFF角色,名称,任务数\r\n"));
        assertTrue(csv.contains("SOURCE,源库A,1"));
        assertTrue(csv.contains("TARGET,目标库B,1"));
        assertFalse(csv.contains("类型,名称"));
    }

    @Test
    public void allExportConcatenatesSections() throws Exception {
        Paging<MappingVO> page = new Paging<>(1, 20);
        page.setData(Collections.singletonList(
                mapping("M-9", "全量导出", "src-1", "源库C", "tgt-1", "目标库D", 2)));
        DataCatalogService svc = service(page, null, new FakeEtlService(tmp()));
        String csv = svc.exportCsv("all");
        assertTrue(csv.startsWith("\uFEFF# 任务资产\r\n类型,名称,状态,更新时间\r\n"));
        assertTrue(csv.contains("SYNC,全量导出,已完成,"));
        int sep = csv.indexOf("\r\n\r\n");
        assertTrue(sep > 0);
        String sourcesPart = csv.substring(sep + 4);
        assertTrue(sourcesPart.startsWith("角色,名称,任务数\r\n"));
        assertTrue(sourcesPart.contains("SOURCE,源库C,1"));
        assertTrue(sourcesPart.contains("TARGET,目标库D,1"));
        String byNull = svc.exportCsv(null);
        String byBlank = svc.exportCsv("   ");
        assertTrue(byNull.startsWith("\uFEFF# 任务资产\r\n"));
        assertTrue(byBlank.startsWith("\uFEFF# 任务资产\r\n"));
        assertEquals(csv, byNull);
        assertEquals(csv, byBlank);
    }

    @Test
    public void invalidScopeRejected() {
        DataCatalogService svc = new DataCatalogService();
        try {
            svc.exportCsv("everything");
            fail("expected IllegalArgumentException");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().contains("everything"));
        }
    }

    @Test
    public void csvEscapingForSpecialCharacters() throws Exception {
        FakeEtlService etl = new FakeEtlService(tmp());
        JSONObject p = new JSONObject();
        p.put("id", "PIPE-Q");
        p.put("name", "管道,含\"引号\"");
        p.put("lastRunStatus", "FAILED");
        etl.pipelines.add(p);
        DataCatalogService svc = service(null, null, etl);
        String csv = svc.exportCsv("tasks");
        assertTrue(csv.contains("ETL,\"管道,含\"\"引号\"\"\",异常,"));
    }

    /* ---------------- 构造与桩（参考 Wave37DataCatalogTest） ---------------- */

    private static DataCatalogService service(Paging<MappingVO> mappingPage,
                                              Class<? extends RuntimeException> compareFailure,
                                              EtlPipelineService etl) throws Exception {
        DataCatalogService svc = new DataCatalogService();
        Object mappingProxy = Proxy.newProxyInstance(MappingService.class.getClassLoader(),
                new Class<?>[]{MappingService.class}, (p, m, a) -> {
                    if ("search".equals(m.getName())) {
                        return mappingPage;
                    }
                    return null;
                });
        Field mf = DataCatalogService.class.getDeclaredField("mappingService");
        mf.setAccessible(true);
        mf.set(svc, mappingProxy);
        Object compareProxy = Proxy.newProxyInstance(ValidateSyncService.class.getClassLoader(),
                new Class<?>[]{ValidateSyncService.class}, (p, m, a) -> {
                    if (compareFailure != null) {
                        throw compareFailure.getDeclaredConstructor(String.class).newInstance("source down");
                    }
                    return null;
                });
        Field cf = DataCatalogService.class.getDeclaredField("validateSyncService");
        cf.setAccessible(true);
        cf.set(svc, compareProxy);
        Field f = DataCatalogService.class.getDeclaredField("etlPipelineService");
        f.setAccessible(true);
        f.set(svc, etl);
        return svc;
    }

    private static MappingVO mapping(String id, String name, String srcId, String srcName,
                                     String tgtId, String tgtName, int state) {
        Connector src = new Connector();
        src.setId(srcId);
        src.setName(srcName);
        Connector tgt = new Connector();
        tgt.setId(tgtId);
        tgt.setName(tgtName);
        MetaVO meta = new MetaVO("FULL", name);
        meta.setState(state);
        long ts = 1700000000000L;
        meta.setBeginTime(ts);
        meta.setEndTime(ts);
        MappingVO vo = new MappingVO(src, tgt, meta);
        vo.setId(id);
        vo.setName(name);
        return vo;
    }

    private static String tmp() throws Exception {
        return Files.createTempDirectory("wave45-catalog").resolve("etl.json").toString();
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
