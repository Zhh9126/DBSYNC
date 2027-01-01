package org.dbdatasync.biz.warehouse;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Wave219 单测：追踪定时轮询（TrackerRegistry 轮询纯函数——轮询条目 / 环形历史 / 播报行 /
 * 周期开关归一 / 目标键解析过滤 / 到期判定 / 调度播报行 / 轮次筛选 / 端到端链路）。
 */
public class Wave219TrackerPollTest {

    private static JSONObject item(String level) {
        JSONObject diff = new JSONObject();
        diff.put("changeLevel", level);
        JSONObject i = new JSONObject();
        i.put("diff", diff);
        return i;
    }

    private static JSONObject baselineItem() {
        JSONObject i = new JSONObject();
        i.put("diff", null);
        return i;
    }

    @Test
    public void test01_buildPollRound_counts() {
        List<JSONObject> collected = new ArrayList<>();
        collected.add(item(TrackerRegistry.LEVEL_MAJOR));
        collected.add(item(TrackerRegistry.LEVEL_MINOR));
        collected.add(item(TrackerRegistry.LEVEL_NONE));
        collected.add(item(TrackerRegistry.LEVEL_NONE));
        collected.add(baselineItem());
        JSONObject round = TrackerRegistry.buildPollRound(collected, 1000L, 85L);
        assertEquals(5, round.getIntValue("collectedCount"));
        assertEquals(1, round.getIntValue("majorCount"));
        assertEquals(1, round.getIntValue("minorCount"));
        assertEquals(2, round.getIntValue("noneCount"));
        assertEquals(1, round.getIntValue("baselineCount"));
        assertEquals(1000L, round.getLongValue("pollAt"));
        assertEquals(85L, round.getLongValue("durationMs"));
        assertEquals("采集 5 目标 · 重大 1 · 轻微 1 · 无变化 2 · 基线 1 · 耗时 85ms", round.getString("summaryLine"));
    }

    @Test
    public void test02_buildPollRound_nullAndNegative() {
        JSONObject round = TrackerRegistry.buildPollRound(null, 1L, -5L);
        assertEquals(0, round.getIntValue("collectedCount"));
        assertEquals(0, round.getLongValue("durationMs"));
        assertEquals("采集 0 目标 · 重大 0 · 轻微 0 · 无变化 0 · 基线 0 · 耗时 0ms", round.getString("summaryLine"));
        // 空列表
        JSONObject empty = TrackerRegistry.buildPollRound(new ArrayList<JSONObject>(), 1L, 0L);
        assertEquals(0, empty.getIntValue("collectedCount"));
        // 未知级别计 none
        List<JSONObject> odd = new ArrayList<>();
        odd.add(item("WEIRD"));
        JSONObject r = TrackerRegistry.buildPollRound(odd, 1L, 0L);
        assertEquals(1, r.getIntValue("noneCount"));
    }

    @Test
    public void test03_mergePollRounds_ringAndOrder() {
        List<JSONObject> old = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            JSONObject r = new JSONObject();
            r.put("pollAt", 1000L + i);
            old.add(r);
        }
        JSONObject fresh = new JSONObject();
        fresh.put("pollAt", 2000L);
        List<JSONObject> merged = TrackerRegistry.mergePollRounds(old, fresh, 5);
        assertEquals(5, merged.size());
        assertEquals(2000L, merged.get(0).getLongValue("pollAt"));
        assertEquals(1003L, merged.get(4).getLongValue("pollAt"));
        assertTrue(TrackerRegistry.mergePollRounds(null, null, 5).isEmpty());
        assertEquals(1, TrackerRegistry.mergePollRounds(null, fresh, 5).size());
    }

    @Test
    public void test04_formatPollLine_nullSafe() {
        assertEquals("无轮询记录", TrackerRegistry.formatPollLine(null));
        JSONObject round = TrackerRegistry.buildPollRound(null, 1L, 3L);
        assertEquals("采集 0 目标 · 重大 0 · 轻微 0 · 无变化 0 · 基线 0 · 耗时 3ms",
                TrackerRegistry.formatPollLine(round));
    }

    @Test
    public void test05_normalizePollInterval_defaultAndValid() {
        assertEquals(30, TrackerRegistry.normalizePollInterval(null));
        assertEquals(30, TrackerRegistry.normalizePollInterval(""));
        assertEquals(30, TrackerRegistry.normalizePollInterval("   "));
        assertEquals(1, TrackerRegistry.normalizePollInterval("1"));
        assertEquals(60, TrackerRegistry.normalizePollInterval(" 60 "));
        assertEquals(1440, TrackerRegistry.normalizePollInterval("1440"));
    }

    @Test
    public void test06_normalizePollInterval_invalid() {
        try {
            TrackerRegistry.normalizePollInterval("abc");
            fail("非整数应拒绝");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage().contains("轮询周期必须为正整数"));
        }
        try {
            TrackerRegistry.normalizePollInterval("0");
            fail("0 应拒绝");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage().contains("轮询周期必须为正整数"));
        }
        try {
            TrackerRegistry.normalizePollInterval("-5");
            fail("负数应拒绝");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage().contains("轮询周期必须为正整数"));
        }
        try {
            TrackerRegistry.normalizePollInterval("1441");
            fail("超过上限应拒绝");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage().contains("1~1440"));
        }
    }

    @Test
    public void test07_normalizePollEnabled() {
        assertTrue(TrackerRegistry.normalizePollEnabled(null));
        assertTrue(TrackerRegistry.normalizePollEnabled(""));
        assertTrue(TrackerRegistry.normalizePollEnabled("true"));
        assertTrue(TrackerRegistry.normalizePollEnabled("1"));
        assertTrue(TrackerRegistry.normalizePollEnabled("ON"));
        assertTrue(TrackerRegistry.normalizePollEnabled(" yes "));
        assertFalse(TrackerRegistry.normalizePollEnabled("false"));
        assertFalse(TrackerRegistry.normalizePollEnabled("0"));
        assertFalse(TrackerRegistry.normalizePollEnabled("off"));
        assertFalse(TrackerRegistry.normalizePollEnabled("NO"));
        try {
            TrackerRegistry.normalizePollEnabled("maybe");
            fail("非法开关应拒绝");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage().contains("enabled 仅支持 true / false"));
        }
    }

    @Test
    public void test08_parseTargetKeys_separatorsDedupeLowercase() {
        assertTrue(TrackerRegistry.parseTargetKeys(null).isEmpty());
        assertTrue(TrackerRegistry.parseTargetKeys("   ").isEmpty());
        List<String> keys = TrackerRegistry.parseTargetKeys("C1|S|T1, c1|s|t1；C2|S|T2;c3||t3  c4|s|t4");
        assertEquals(Arrays.asList("c1|s|t1", "c2|s|t2", "c3||t3", "c4|s|t4"), keys);
    }

    private static JSONObject target(String key) {
        JSONObject t = new JSONObject();
        t.put("targetKey", key);
        return t;
    }

    @Test
    public void test09_filterTargetsByKeys_emptyMeansAll() {
        List<JSONObject> targets = Arrays.asList(target("a|s|t1"), target("b|s|t2"), target("c|s|t3"));
        assertEquals(3, TrackerRegistry.filterTargetsByKeys(targets, null).size());
        assertEquals(3, TrackerRegistry.filterTargetsByKeys(targets, new ArrayList<String>()).size());
        List<JSONObject> picked = TrackerRegistry.filterTargetsByKeys(targets, Arrays.asList("C|S|T3", "a|s|t1"));
        assertEquals(2, picked.size());
        // 保持 targets 原顺序（a 在前）
        assertEquals("a|s|t1", picked.get(0).getString("targetKey"));
        assertEquals("c|s|t3", picked.get(1).getString("targetKey"));
        assertTrue(TrackerRegistry.filterTargetsByKeys(null, Arrays.asList("x")).isEmpty());
        assertTrue(TrackerRegistry.filterTargetsByKeys(targets, Arrays.asList("zzz")).isEmpty());
    }

    @Test
    public void test10_unknownKeys() {
        List<JSONObject> targets = Arrays.asList(target("a|s|t1"), target("b|s|t2"));
        assertTrue(TrackerRegistry.unknownKeys(targets, null).isEmpty());
        assertTrue(TrackerRegistry.unknownKeys(targets, Arrays.asList("A|S|T1", " b|s|t2 ")).isEmpty());
        List<String> unknown = TrackerRegistry.unknownKeys(targets, Arrays.asList("a|s|t1", "X|S|T9", "y|s|t8"));
        assertEquals(Arrays.asList("x|s|t9", "y|s|t8"), unknown);
        assertEquals(1, TrackerRegistry.unknownKeys(null, Arrays.asList("a|s|t1")).size());
    }

    @Test
    public void test11_isPollDue_andNextPollAt() {
        // 从未执行 → 立即到期 / nextPollAt = 0
        assertTrue(TrackerRegistry.isPollDue(1000L, 0L, 30));
        assertTrue(TrackerRegistry.isPollDue(1000L, -1L, 30));
        assertEquals(0L, TrackerRegistry.nextPollAt(0L, 30));
        // 一个周期 = 30 分钟
        long last = 1_000_000L;
        assertFalse(TrackerRegistry.isPollDue(last + 29 * 60_000L, last, 30));
        assertTrue(TrackerRegistry.isPollDue(last + 30 * 60_000L, last, 30));
        assertTrue(TrackerRegistry.isPollDue(last + 31 * 60_000L, last, 30));
        assertEquals(last + 30 * 60_000L, TrackerRegistry.nextPollAt(last, 30));
        // 非法周期回退缺省 30 分钟
        assertEquals(30 * 60_000L, TrackerRegistry.intervalMillis(0));
        assertEquals(1 * 60_000L, TrackerRegistry.intervalMillis(1));
        assertEquals(last + 30 * 60_000L, TrackerRegistry.nextPollAt(last, 0));
    }

    @Test
    public void test12_formatPollTime() {
        assertEquals("—", TrackerRegistry.formatPollTime(0L));
        assertEquals("—", TrackerRegistry.formatPollTime(-10L));
        String t = TrackerRegistry.formatPollTime(1_788_000_000_000L);
        assertTrue(t.matches("\\d{2}-\\d{2} \\d{2}:\\d{2}"));
    }

    private static JSONObject schedule(boolean enabled, int interval, String... keys) {
        JSONObject s = new JSONObject();
        s.put("enabled", enabled);
        s.put("intervalMinutes", interval);
        JSONArray arr = new JSONArray();
        arr.addAll(Arrays.asList(keys));
        s.put("targetKeys", arr);
        return s;
    }

    @Test
    public void test13_formatScheduleLine_variants() {
        assertEquals("定时采集 未配置", TrackerRegistry.formatScheduleLine(null, null));

        JSONObject cfg = schedule(true, 30);
        assertEquals("定时采集 启用 · 周期 30 分钟 · 目标 全部 · 尚无轮次",
                TrackerRegistry.formatScheduleLine(cfg, new ArrayList<JSONObject>()));
        assertEquals("定时采集 启用 · 周期 30 分钟 · 目标 全部 · 尚无轮次",
                TrackerRegistry.formatScheduleLine(cfg, null));

        List<JSONObject> collected = new ArrayList<>();
        collected.add(item(TrackerRegistry.LEVEL_MAJOR));
        collected.add(item(TrackerRegistry.LEVEL_MINOR));
        collected.add(item(TrackerRegistry.LEVEL_NONE));
        collected.add(item(TrackerRegistry.LEVEL_NONE));
        collected.add(baselineItem());
        JSONObject round = TrackerRegistry.buildPollRound(collected, 1_788_000_000_000L, 85L);
        List<JSONObject> rounds = new ArrayList<>();
        rounds.add(round);
        String line = TrackerRegistry.formatScheduleLine(cfg, rounds);
        assertTrue(line.startsWith("定时采集 启用 · 周期 30 分钟 · 目标 全部 · 最近 "
                + TrackerRegistry.formatPollTime(1_788_000_000_000L)));
        assertTrue(line.contains("采集 5 目标（重大 1 · 轻微 1 · 无变化 2 · 基线 1）"));
        assertTrue(line.endsWith("· 历史 1 轮"));

        JSONObject off = schedule(false, 0, "a|s|t1", "b|s|t2");
        String offLine = TrackerRegistry.formatScheduleLine(off, rounds);
        assertTrue(offLine.contains("定时采集 停用"));
        assertTrue(offLine.contains("周期 30 分钟"));
        assertTrue(offLine.contains("目标 2 个"));
    }

    @Test
    public void test14_filterPollRounds() {
        List<JSONObject> rounds = new ArrayList<>();
        // 新 → 旧：混合有变化与无变化
        int[] majors = {0, 2, 0, 1, 0, 0, 0, 3, 0, 0, 0, 1};
        for (int i = 0; i < majors.length; i++) {
            JSONObject r = new JSONObject();
            r.put("roundNo", majors.length - i);
            r.put("majorCount", majors[i]);
            r.put("minorCount", 0);
            rounds.add(r);
        }
        // onlyChanges=false：缺省 limit 10（10 < 12 截断为 10）
        List<JSONObject> def = TrackerRegistry.filterPollRounds(rounds, false, 0);
        assertEquals(TrackerRegistry.DEFAULT_POLL_LIMIT, def.size());
        assertEquals(12, def.get(0).getIntValue("roundNo"));
        // limit 上限 50
        List<JSONObject> capped = TrackerRegistry.filterPollRounds(rounds, false, 999);
        assertEquals(12, capped.size());
        // onlyChanges=true：仅有变化轮次（4 条：2 / 1 / 3 / 1），保序
        List<JSONObject> changed = TrackerRegistry.filterPollRounds(rounds, true, 50);
        assertEquals(4, changed.size());
        assertEquals(2, changed.get(0).getIntValue("majorCount"));
        assertEquals(1, changed.get(1).getIntValue("majorCount"));
        assertEquals(3, changed.get(2).getIntValue("majorCount"));
        assertEquals(1, changed.get(3).getIntValue("majorCount"));
        // onlyChanges + limit 2
        List<JSONObject> changed2 = TrackerRegistry.filterPollRounds(rounds, true, 2);
        assertEquals(2, changed2.size());
        // null 容错
        assertTrue(TrackerRegistry.filterPollRounds(null, true, 5).isEmpty());
    }

    @Test
    public void test15_endToEnd_pollPipeline() {
        // 目标过滤 → 采集计数 → 环形合并 → 调度播报行
        List<JSONObject> targets = Arrays.asList(target("c1|system|ods_user"), target("c1|system|t2"));
        List<String> keys = TrackerRegistry.parseTargetKeys("C1|SYSTEM|ODS_USER");
        List<JSONObject> selected = TrackerRegistry.filterTargetsByKeys(targets, keys);
        assertEquals(1, selected.size());
        assertTrue(TrackerRegistry.unknownKeys(targets, keys).isEmpty());

        List<JSONObject> collected = new ArrayList<>();
        collected.add(item(TrackerRegistry.LEVEL_MAJOR));
        JSONObject round1 = TrackerRegistry.buildPollRound(collected, 5000L, 40L);
        round1.put("roundNo", 1);
        round1.put("trigger", "manual");
        List<JSONObject> rounds = TrackerRegistry.mergePollRounds(new ArrayList<JSONObject>(), round1, 0);
        JSONObject round2 = TrackerRegistry.buildPollRound(new ArrayList<JSONObject>(), 6000L, 10L);
        round2.put("roundNo", 2);
        rounds = TrackerRegistry.mergePollRounds(rounds, round2, 0);
        assertEquals(2, rounds.size());
        assertEquals(2, rounds.get(0).getIntValue("roundNo"));
        assertEquals(1, rounds.get(1).getIntValue("roundNo"));

        JSONObject cfg = schedule(true, 15, "c1|system|ods_user");
        String line = TrackerRegistry.formatScheduleLine(cfg, rounds);
        assertTrue(line.contains("周期 15 分钟"));
        assertTrue(line.contains("目标 1 个"));
        assertTrue(line.contains("采集 0 目标（重大 0 · 轻微 0 · 无变化 0 · 基线 0）"));
        assertTrue(line.contains("历史 2 轮"));

        // 轮次筛选：仅变化轮次 → roundNo=1
        List<JSONObject> changed = TrackerRegistry.filterPollRounds(rounds, true, 10);
        assertEquals(1, changed.size());
        assertEquals(1, changed.get(0).getIntValue("roundNo"));
        assertEquals("manual", changed.get(0).getString("trigger"));
    }
}
