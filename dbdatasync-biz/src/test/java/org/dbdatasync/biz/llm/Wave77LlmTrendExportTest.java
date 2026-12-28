package org.dbdatasync.biz.llm;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.lang.reflect.Field;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Wave77：LLM 用量趋势 CSV 导出（LlmGatewayService.usageTrendCsv）。
 * UTF-8 BOM + 表头「日期,调用次数,成功,失败」+ 连续日期逐行（无数据日补 0）+ 末尾合计行；
 * days 非法（0 / 31 / -1）抛 IllegalArgumentException；与 usageTrend 序列一致。
 */
public class Wave77LlmTrendExportTest {

    @Before
    public void setUp() {
        LlmGatewayService.resetUsageStats();
    }

    @After
    public void tearDown() {
        LlmGatewayService.resetUsageStats();
    }

    private static String dateOffset(int minusDays) {
        Calendar cal = Calendar.getInstance();
        cal.add(Calendar.DAY_OF_MONTH, -minusDays);
        return new SimpleDateFormat("yyyy-MM-dd").format(cal.getTime());
    }

    @SuppressWarnings("unchecked")
    private static ConcurrentHashMap<String, long[]> dailyMap() throws Exception {
        Field f = LlmGatewayService.class.getDeclaredField("DAILY_CALLS");
        f.setAccessible(true);
        return (ConcurrentHashMap<String, long[]>) f.get(null);
    }

    @Test
    public void emptyTrendCsvHasHeaderRowsAndTotal() throws Exception {
        String csv = LlmGatewayService.usageTrendCsv(7);
        assertTrue(csv, csv.startsWith("\uFEFF日期,调用次数,成功,失败\r\n"));
        String[] lines = csv.split("\r\n");
        // BOM + 表头 + 7 个日期行 + 合计行
        assertEquals(9, lines.length);
        assertEquals("日期,调用次数,成功,失败", lines[0].substring(1));
        for (int i = 1; i <= 7; i++) {
            assertEquals(dateOffset(7 - i) + ",0,0,0", lines[i]);
        }
        assertEquals("合计,0,0,0", lines[8]);
        assertTrue(csv.endsWith("\r\n"));
    }

    @Test
    public void trendCsvCarriesDailyDataAndTotal() throws Exception {
        dailyMap().put(dateOffset(0), new long[]{3L, 2L, 1L});
        dailyMap().put(dateOffset(3), new long[]{3L, 2L, 1L});
        // 窗口外不计入
        dailyMap().put(dateOffset(8), new long[]{9L, 9L, 0L});

        String csv = LlmGatewayService.usageTrendCsv(7);
        String[] lines = csv.split("\r\n");
        assertEquals(9, lines.length);
        assertEquals(dateOffset(0) + ",3,2,1", lines[7]);
        assertEquals(dateOffset(3) + ",3,2,1", lines[4]);
        assertEquals("合计,6,4,2", lines[8]);
        for (String line : lines) {
            assertTrue(line, line.indexOf(dateOffset(8)) < 0);
        }

        // 与 usageTrend 的 points 序列一致（日期与数值逐行对应）
        JSONObject trend = LlmGatewayService.usageTrend(7);
        JSONArray points = trend.getJSONArray("points");
        assertEquals(7, points.size());
        for (int i = 0; i < 7; i++) {
            JSONObject p = points.getJSONObject(i);
            assertEquals(p.getString("date") + ',' + p.getLongValue("calls")
                    + ',' + p.getLongValue("success") + ',' + p.getLongValue("failed"), lines[i + 1]);
        }
    }

    @Test
    public void daysRangeChangesRowCount() {
        String csv3 = LlmGatewayService.usageTrendCsv(3);
        String[] lines3 = csv3.split("\r\n");
        assertEquals(5, lines3.length);
        assertEquals(dateOffset(2) + ",0,0,0", lines3[1]);
        assertEquals(dateOffset(0) + ",0,0,0", lines3[3]);
        assertEquals("合计,0,0,0", lines3[4]);

        String csv30 = LlmGatewayService.usageTrendCsv(30);
        assertEquals(32, csv30.split("\r\n").length);
    }

    @Test
    public void invalidDaysRejected() {
        int[] bad = {0, -1, 31, 100};
        for (int days : bad) {
            try {
                LlmGatewayService.usageTrendCsv(days);
                fail("days=" + days + " should be rejected");
            } catch (IllegalArgumentException e) {
                assertTrue(e.getMessage(), e.getMessage().contains("1-30"));
            }
        }
    }
}
