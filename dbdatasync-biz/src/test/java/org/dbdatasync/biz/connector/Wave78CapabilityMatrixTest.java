package org.dbdatasync.biz.connector;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import org.dbdatasync.sdk.spi.ConnectorService;
import org.junit.Test;

import java.util.HashSet;
import java.util.ServiceLoader;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * Wave78：数据库支持能力矩阵。
 * ① SPI 真实加载的全部连接器类型与矩阵完全一致（不虚报、不遗漏，含新增 openGauss / GaussDB）；
 * ② 矩阵条目自身合法：type 唯一、分类在白名单内、至少支持源或目标之一、至少支持全量或增量之一、说明非空。
 */
public class Wave78CapabilityMatrixTest {

    private static Set<String> spiTypes() {
        Set<String> types = new HashSet<String>();
        ServiceLoader<ConnectorService> loader = ServiceLoader.load(ConnectorService.class,
                Wave78CapabilityMatrixTest.class.getClassLoader());
        for (ConnectorService s : loader) {
            types.add(s.getConnectorType());
        }
        return types;
    }

    @Test
    public void spiRegistersAllMatrixTypesWithoutGap() {
        Set<String> registered = spiTypes();
        assertTrue("openGauss 连接器应通过 SPI 注册", registered.contains("openGauss"));
        assertTrue("GaussDB 连接器应通过 SPI 注册", registered.contains("GaussDB"));

        JSONObject matrix = ConnectorCapabilityService.matrix(registered);
        JSONArray items = matrix.getJSONArray("items");
        assertNotNull(items);
        assertEquals(24, items.size());
        assertEquals(24, matrix.getIntValue("total"));
        assertEquals("矩阵多报了未注册类型：" + matrix.getJSONArray("matrixOnly"),
                0, matrix.getJSONArray("matrixOnly").size());
        assertEquals("SPI 注册类型缺矩阵条目：" + matrix.getJSONArray("noMatrix"),
                0, matrix.getJSONArray("noMatrix").size());
        assertEquals(registered.size(), matrix.getJSONArray("registeredTypes").size());

        // 分类摘要合计 = 总数
        JSONObject summary = matrix.getJSONObject("categorySummary");
        int sum = 0;
        for (String key : summary.keySet()) {
            sum += summary.getIntValue(key);
        }
        assertEquals(24, sum);
    }

    @Test
    public void matrixItemsAreSelfConsistent() {
        Set<String> seen = new HashSet<String>();
        for (String type : ConnectorCapabilityService.matrixTypes()) {
            assertFalse("矩阵类型重复：" + type, seen.contains(type));
            seen.add(type);
        }
        assertEquals(24, seen.size());

        JSONObject matrix = ConnectorCapabilityService.matrix(seen);
        JSONArray items = matrix.getJSONArray("items");
        for (int i = 0; i < items.size(); i++) {
            JSONObject item = items.getJSONObject(i);
            String type = item.getString("type");
            assertTrue("分类不合法：" + type + " -> " + item.getString("category"),
                    ConnectorCapabilityService.categories().contains(item.getString("category")));
            assertTrue(type + " 应至少支持源或目标", item.getBooleanValue("source") || item.getBooleanValue("target"));
            assertTrue(type + " 应至少支持全量或增量", item.getBooleanValue("fullSync") || item.getBooleanValue("cdc"));
            assertTrue(type + " 说明不能为空", item.getString("note") != null && !item.getString("note").isEmpty());
        }

        // 关键能力抽查
        JSONObject mysql = find(items, "MySQL");
        assertTrue(mysql.getBooleanValue("source") && mysql.getBooleanValue("target")
                && mysql.getBooleanValue("cdc") && mysql.getBooleanValue("schemaSync"));
        JSONObject og = find(items, "openGauss");
        assertTrue(og.getBooleanValue("source") && og.getBooleanValue("target")
                && og.getBooleanValue("fullSync") && !og.getBooleanValue("cdc"));
        JSONObject gauss = find(items, "GaussDB");
        assertTrue(gauss.getBooleanValue("target") && gauss.getBooleanValue("fullSync"));
        JSONObject redis = find(items, "Redis");
        assertTrue("Wave92 修正：Redis 源端读取已实现（SCAN 分页）", redis.getBooleanValue("source"));
        assertTrue(redis.getBooleanValue("target"));
        assertTrue(redis.getBooleanValue("fullSync"));
        assertFalse(redis.getBooleanValue("cdc"));
        JSONObject kafka = find(items, "Kafka");
        assertTrue(kafka.getBooleanValue("cdc") && !kafka.getBooleanValue("fullSync"));
    }

    private static JSONObject find(JSONArray items, String type) {
        for (int i = 0; i < items.size(); i++) {
            JSONObject o = items.getJSONObject(i);
            if (type.equals(o.getString("type"))) {
                return o;
            }
        }
        throw new AssertionError("矩阵缺少类型：" + type);
    }
}
