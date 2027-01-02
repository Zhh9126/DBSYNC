package org.dbdatasync.biz.warehouse;

import com.alibaba.fastjson2.JSONObject;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * Wave228 单测：通知中心一体化聚合（NotifyHubRegistry 纯函数——三源归并 / 未读 / 空源容错）。
 */
public class Wave228NotifyHubTest {

    private static JSONObject notify(String type, long at) {
        JSONObject n = new JSONObject();
        n.put("type", type);
        n.put("notifyAt", at);
        return n;
    }

    @Test
    public void test01_aggregate_mergesByTimeDesc() {
        List<JSONObject> sources = new ArrayList<>();
        List<JSONObject> tracker = new ArrayList<>();
        tracker.add(notify("DATA_CHANGE", 3000L));
        tracker.add(notify("DATA_CHANGE", 1000L));
        sources.add(NotifyHubRegistry.sourceOf(NotifyHubRegistry.SOURCE_TRACKER, tracker, 2500L));
        List<JSONObject> quality = new ArrayList<>();
        quality.add(notify("QUALITY_ALERT", 2000L));
        sources.add(NotifyHubRegistry.sourceOf(NotifyHubRegistry.SOURCE_QUALITY, quality, null));
        JSONObject out = NotifyHubRegistry.aggregate(sources, null);
        assertEquals(3, out.getIntValue("total"));
        assertEquals(3, out.getIntValue("returned"));
        List<JSONObject> ns = (List<JSONObject>) out.get("notifications");
        // 降序：3000 → 2000 → 1000
        assertEquals(3000L, ns.get(0).getLongValue("notifyAt"));
        assertEquals(2000L, ns.get(1).getLongValue("notifyAt"));
        assertEquals(1000L, ns.get(2).getLongValue("notifyAt"));
        // source 标记
        assertEquals(NotifyHubRegistry.SOURCE_TRACKER, ns.get(0).getString("source"));
        assertEquals(NotifyHubRegistry.SOURCE_QUALITY, ns.get(1).getString("source"));
    }

    @Test
    public void test02_aggregate_unreadPerSource() {
        List<JSONObject> sources = new ArrayList<>();
        List<JSONObject> tracker = new ArrayList<>();
        tracker.add(notify("T", 3000L));
        tracker.add(notify("T", 2000L));
        // 追踪源已读到 2500 → 未读 1
        sources.add(NotifyHubRegistry.sourceOf(NotifyHubRegistry.SOURCE_TRACKER, tracker, 2500L));
        List<JSONObject> quality = new ArrayList<>();
        quality.add(notify("Q", 1000L));
        // 质量源未读时间戳 null → 全部未读 1
        sources.add(NotifyHubRegistry.sourceOf(NotifyHubRegistry.SOURCE_QUALITY, quality, null));
        JSONObject out = NotifyHubRegistry.aggregate(sources, null);
        assertEquals(2, out.getIntValue("unread"));
        JSONObject bySource = out.getJSONObject("bySource");
        assertEquals(1, bySource.getJSONObject(NotifyHubRegistry.SOURCE_TRACKER).getIntValue("unread"));
        assertEquals(1, bySource.getJSONObject(NotifyHubRegistry.SOURCE_QUALITY).getIntValue("unread"));
    }

    @Test
    public void test03_aggregate_limitClamp() {
        List<JSONObject> sources = new ArrayList<>();
        List<JSONObject> big = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            big.add(notify("T", 1000L + i));
        }
        sources.add(NotifyHubRegistry.sourceOf(NotifyHubRegistry.SOURCE_TRACKER, big, null));
        assertEquals(30, NotifyHubRegistry.aggregate(sources, null).getIntValue("returned"));
        assertEquals(40, NotifyHubRegistry.aggregate(sources, null).getIntValue("total"));
        assertEquals(5, NotifyHubRegistry.aggregate(sources, 5).getIntValue("returned"));
        assertEquals(40, NotifyHubRegistry.aggregate(sources, 500).getIntValue("returned"));
        assertEquals(1, NotifyHubRegistry.aggregate(sources, 0).getIntValue("returned"));
    }

    @Test
    public void test04_aggregate_emptyAndNull() {
        JSONObject out = NotifyHubRegistry.aggregate(null, null);
        assertEquals(0, out.getIntValue("total"));
        assertEquals("通知中心 0 条", out.getString("summaryLine"));
        // 空源列表
        assertEquals(0, NotifyHubRegistry.aggregate(new ArrayList<JSONObject>(), null).getIntValue("total"));
        // 空通知源（0 条不计入播报）
        List<JSONObject> sources = new ArrayList<>();
        sources.add(NotifyHubRegistry.sourceOf(NotifyHubRegistry.SOURCE_TRACKER, new ArrayList<JSONObject>(), null));
        JSONObject out2 = NotifyHubRegistry.aggregate(sources, null);
        assertEquals(0, out2.getIntValue("total"));
    }

    @Test
    public void test05_formatLine() {
        List<JSONObject> sources = new ArrayList<>();
        List<JSONObject> tracker = new ArrayList<>();
        tracker.add(notify("T", 1L));
        tracker.add(notify("T", 2L));
        sources.add(NotifyHubRegistry.sourceOf(NotifyHubRegistry.SOURCE_TRACKER, tracker, null));
        List<JSONObject> quality = new ArrayList<>();
        quality.add(notify("Q", 3L));
        sources.add(NotifyHubRegistry.sourceOf(NotifyHubRegistry.SOURCE_QUALITY, quality, 9L));
        JSONObject out = NotifyHubRegistry.aggregate(sources, null);
        assertEquals("通知中心 2 源 3 条（追踪 2 · 质量 1）· 未读 2", out.getString("summaryLine"));
        assertEquals("通知中心无数据", NotifyHubRegistry.formatLine(null));
    }

    @Test
    public void test06_sourceImmutable() {
        List<JSONObject> tracker = new ArrayList<>();
        JSONObject raw = notify("T", 1L);
        tracker.add(raw);
        List<JSONObject> sources = new ArrayList<>();
        sources.add(NotifyHubRegistry.sourceOf(NotifyHubRegistry.SOURCE_TRACKER, tracker, null));
        NotifyHubRegistry.aggregate(sources, null);
        // 原条目不携带 source 字段（聚合浅拷贝不改动存量）
        assertTrue(raw.get("source") == null);
    }
}
