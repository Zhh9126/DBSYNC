package org.dbdatasync.biz.catalog;

import com.alibaba.fastjson2.JSONObject;
import org.dbdatasync.biz.LineageService;
import org.dbdatasync.biz.dblink.DbLinkConnectionSource;
import org.dbdatasync.biz.etl.EtlPipelineService;
import org.dbdatasync.sdk.model.LineageEdge;
import org.junit.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

import static org.junit.Assert.*;

/**
 * Wave42-B：资产目录血缘聚合。
 */
public class Wave42CatalogLineageTest {

    @Test
    public void lineageAggregatesNodesAndEdges() throws Exception {
        DataCatalogService svc = service(edges(3));
        JSONObject out = svc.lineage(50);
        assertEquals(3, out.getIntValue("total"));
        assertEquals(4, out.getJSONArray("nodes").size());
        // 度数排序：T2 出现在 3 条边（度 3）排第一
        JSONObject first = out.getJSONArray("nodes").getJSONObject(0);
        assertEquals("T9", first.getString("id"));
        assertEquals(3, first.getIntValue("degree"));
        assertEquals(3, out.getJSONArray("edges").size());
        assertTrue(out.getJSONArray("edges").getJSONObject(0).getString("source") != null);
    }

    @Test
    public void lineageFailureReturnsEmptyStructure() throws Exception {
        LineageService broken = (LineageService) Proxy.newProxyInstance(
                LineageService.class.getClassLoader(), new Class<?>[]{LineageService.class},
                (p, m, a) -> { throw new RuntimeException("lineage store down"); });
        DataCatalogService svc = service(broken);
        JSONObject out = svc.lineage(50);
        assertEquals(0, out.getIntValue("total"));
        assertTrue(out.getJSONArray("nodes").isEmpty());
        assertTrue(out.getJSONArray("edges").isEmpty());
    }

    @Test
    public void lineageLimitTruncatesNodes() throws Exception {
        DataCatalogService svc = service(edges(5));
        JSONObject out = svc.lineage(2);
        assertEquals(2, out.getJSONArray("nodes").size());
        assertEquals(5, out.getIntValue("total"));
    }

    private static List<LineageEdge> edges(int n) {
        List<LineageEdge> list = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            LineageEdge e = new LineageEdge();
            e.setSource("T" + i);
            e.setTarget("T9");
            e.setSourceType("TABLE");
            e.setTargetType("TABLE");
            e.setMappingName("任务" + i);
            list.add(e);
        }
        return list;
    }

    private static DataCatalogService service(final Object lineageSource) throws Exception {
        DataCatalogService svc = new DataCatalogService();
        // 三依赖置空（容错），血缘按参数注入
        Field f1 = DataCatalogService.class.getDeclaredField("mappingService");
        f1.setAccessible(true);
        f1.set(svc, null);
        Field f2 = DataCatalogService.class.getDeclaredField("validateSyncService");
        f2.setAccessible(true);
        f2.set(svc, null);
        Field f3 = DataCatalogService.class.getDeclaredField("etlPipelineService");
        f3.setAccessible(true);
        f3.set(svc, null);
        Field f4 = DataCatalogService.class.getDeclaredField("lineageService");
        f4.setAccessible(true);
        if (lineageSource instanceof LineageService) {
            f4.set(svc, lineageSource);
        } else {
            final List<LineageEdge> edges = (List<LineageEdge>) lineageSource;
            LineageService proxy = (LineageService) Proxy.newProxyInstance(
                    LineageService.class.getClassLoader(), new Class<?>[]{LineageService.class},
                    (p, m, a) -> "queryAll".equals(m.getName()) ? edges : null);
            f4.set(svc, proxy);
        }
        return svc;
    }
}
