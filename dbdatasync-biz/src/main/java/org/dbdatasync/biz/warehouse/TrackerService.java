/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.biz.warehouse;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import org.apache.commons.io.FileUtils;
import org.dbdatasync.connector.base.ConnectorFactory;
import org.dbdatasync.parser.ProfileComponent;
import org.dbdatasync.parser.util.ConnectorServiceContextUtil;
import org.dbdatasync.sdk.connector.ConnectorInstance;
import org.dbdatasync.sdk.connector.DefaultConnectorServiceContext;
import org.dbdatasync.sdk.connector.database.DatabaseConnectorInstance;
import org.dbdatasync.sdk.model.ConnectorConfig;
import org.dbdatasync.sdk.spi.ConnectorService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import javax.annotation.Resource;
import java.io.File;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Wave218：表数据追踪服务（对标数据管理平台「数据追踪」——表级行数与结构变化审计）。
 *
 * <p>追踪目标落盘 warehouse-trackers.json（targets 数组 + snapshots 按目标键分组——原子写）；
 * 采集快照（JDBC COUNT + 列清单——Oracle user_tab_columns / 其他 information_schema）后与上一快照
 * 差异对比（行数 delta/变化率 + 列增删 + 类型变化 + NONE/MINOR/MAJOR 定级）；每目标环形保留 20 条。</p>
 *
 * <p>Wave219：追踪定时轮询——配置与轮次落盘 warehouse-tracker-schedule.json（enabled / intervalMinutes /
 * targetKeys / lastPollAt / roundSeq / rounds 环形 20 轮——原子写）；Scheduler pollTick 到期触发
 * 自动采集一轮（按目标键过滤 → 复用 collectInto 快照差异 → 轮次记录落盘）；手动可 schedule-run。</p>
 *
 * <p>Wave220：追踪变更通知联动——轮询采集后 MAJOR 重大变更接入通知箱（warehouse-tracker-notify.json：
 * enabled / cooldownRounds / states / notifications 环形 200 条 / lastReadAt——原子写），冷却抑制 + 连续升级 +
 * 消退恢复（TrackerNotifyRegistry 纯函数计划）；通知 webhook 投递复用 Wave216 渠道（独立配置
 * warehouse-tracker-webhook.json——HttpURLConnection 超时重试，投递结果回写通知条目）。</p>
 *
 * @author DBDataSync
 * @version 2.2.1
 * @date 2027-01-02
 */
@Service("trackerService")
public class TrackerService {

    private final Logger logger = LoggerFactory.getLogger(getClass());

    /** 追踪落盘文件（targets 数组 + snapshots 按目标键分组） */
    private static final File STORE = new File("/datasync/run-wave32/data/warehouse-trackers.json");

    /** Wave219：定时轮询配置与轮次落盘文件（enabled / intervalMinutes / targetKeys / lastPollAt / rounds） */
    private static final File SCHEDULE_STORE = new File("/datasync/run-wave32/data/warehouse-tracker-schedule.json");

    /** Wave220：追踪变更通知落盘文件（enabled / cooldownRounds / states / notifications / lastReadAt） */
    private static final File NOTIFY_STORE = new File("/datasync/run-wave32/data/warehouse-tracker-notify.json");

    /** Wave220：追踪变更通知 webhook 投递配置落盘文件 */
    private static final File NOTIFY_WEBHOOK_STORE = new File("/datasync/run-wave32/data/warehouse-tracker-webhook.json");
    /** Wave230：通知渠道统一配置落盘文件（NotifyChannelService 落盘——统一渠道生效时优先于独立配置） */
    private static final File UNIFIED_CHANNEL_STORE = new File("/datasync/run-wave32/data/warehouse-notify-channel.json");

    @Resource
    private ProfileComponent profileComponent;

    @Resource
    private ConnectorFactory connectorFactory;

    /**
     * 追踪目标列表（只读）：目标数组 + 每目标快照数与最近快照摘要。
     */
    public JSONObject list() {
        JSONObject root = loadRoot();
        List<JSONObject> targets = targetsOf(root);
        JSONObject snapshots = snapshotsOf(root);
        JSONArray out = new JSONArray();
        for (JSONObject t : targets) {
            if (t == null) {
                continue;
            }
            JSONObject copy = new JSONObject();
            copy.putAll(t);
            String key = t.getString("targetKey");
            List<JSONObject> snaps = snapsForKey(snapshots, key);
            copy.put("snapshotCount", snaps.size());
            copy.put("latestSnapshot", snaps.isEmpty() ? null : snaps.get(0));
            out.add(copy);
        }
        JSONObject result = new JSONObject();
        result.put("targets", out);
        result.put("total", out.size());
        return result;
    }

    /**
     * 添加追踪目标（写）：connectorId/schema/table 校验 + 目标键 upsert；不立即采集（采集走 snapshot）。
     */
    public synchronized JSONObject add(Map<String, String> params) {
        JSONObject p = params == null ? new JSONObject() : new JSONObject(params);
        String connectorId = trimToNull(p.getString("connectorId"));
        String schema = trimToNull(p.getString("schema"));
        String table = trimToNull(p.getString("table"));
        TrackerRegistry.validateTarget(connectorId, schema, table);
        String key = TrackerRegistry.targetKey(connectorId, schema, table);
        JSONObject root = loadRoot();
        List<JSONObject> targets = targetsOf(root);
        JSONObject found = null;
        for (JSONObject t : targets) {
            if (t != null && key.equals(t.getString("targetKey"))) {
                found = t;
                break;
            }
        }
        if (found == null) {
            found = new JSONObject();
            found.put("targetKey", key);
            found.put("createTime", System.currentTimeMillis());
            targets.add(found);
        }
        found.put("connectorId", connectorId);
        found.put("schema", schema == null ? "" : schema);
        found.put("table", table);
        found.put("updateTime", System.currentTimeMillis());
        root.put("targets", targets);
        persist(root);
        JSONObject out = new JSONObject();
        out.put("targetKey", key);
        out.put("added", true);
        return out;
    }

    /**
     * 删除追踪目标（写）：目标与该键下快照一并移除。
     */
    public synchronized JSONObject remove(Map<String, String> params) {
        JSONObject p = params == null ? new JSONObject() : new JSONObject(params);
        String key = trimToNull(p.getString("targetKey"));
        if (key == null) {
            throw new IllegalArgumentException("targetKey 不能为空");
        }
        JSONObject root = loadRoot();
        List<JSONObject> targets = targetsOf(root);
        List<JSONObject> kept = new ArrayList<>();
        for (JSONObject t : targets) {
            if (t == null || !key.equals(t.getString("targetKey"))) {
                kept.add(t);
            }
        }
        JSONObject snapshots = snapshotsOf(root);
        snapshots.remove(key);
        root.put("targets", kept);
        root.put("snapshots", snapshots);
        persist(root);
        JSONObject out = new JSONObject();
        out.put("targetKey", key);
        out.put("removed", true);
        return out;
    }

    /**
     * 采集快照（写——单目标或全部）：JDBC COUNT + 列清单 → 快照入环形 → 与上一快照差异返回。
     */
    public synchronized JSONObject snapshot(Map<String, String> params) {
        JSONObject p = params == null ? new JSONObject() : new JSONObject(params);
        String key = trimToNull(p.getString("targetKey"));
        JSONObject root = loadRoot();
        List<JSONObject> targets = targetsOf(root);
        List<JSONObject> selected = new ArrayList<>();
        for (JSONObject t : targets) {
            if (t == null) {
                continue;
            }
            if (key != null && !key.equals(t.getString("targetKey"))) {
                continue;
            }
            selected.add(t);
        }
        List<JSONObject> collected = collectInto(root, selected);
        persist(root);
        JSONObject out = new JSONObject();
        out.put("collected", collected);
        out.put("collectedCount", collected.size());
        out.put("snapshotAt", System.currentTimeMillis());
        return out;
    }

    /**
     * Wave219：采集指定目标列表（JDBC COUNT + 列清单 → 快照入环形 → 与上一快照差异）——snapshot 与定时轮询共用。
     */
    private List<JSONObject> collectInto(JSONObject root, List<JSONObject> targets) {
        JSONObject snapshots = snapshotsOf(root);
        List<JSONObject> collected = new ArrayList<>();
        for (JSONObject t : targets) {
            if (t == null) {
                continue;
            }
            long now = System.currentTimeMillis();
            long rowCount = queryRowCount(t);
            List<String> columns = queryColumns(t);
            JSONObject snap = TrackerRegistry.buildSnapshot(t.getString("targetKey"),
                    t.getString("connectorId"), t.getString("schema"), t.getString("table"),
                    rowCount, columns, now);
            List<JSONObject> snaps = snapsForKey(snapshots, t.getString("targetKey"));
            JSONObject diff = snaps.isEmpty() ? null
                    : TrackerRegistry.diffSnapshot(snaps.get(0), snap);
            List<JSONObject> merged = TrackerRegistry.mergeSnapshots(snaps, snap, TrackerRegistry.MAX_SNAPSHOTS);
            snapshots.put(t.getString("targetKey"), merged);
            JSONObject item = new JSONObject();
            item.put("targetKey", t.getString("targetKey"));
            item.put("table", t.getString("table"));
            item.put("snapshot", snap);
            item.put("diff", diff);
            collected.add(item);
        }
        root.put("snapshots", snapshots);
        return collected;
    }

    /**
     * Wave219：定时轮询配置与最近轮次（只读）：enabled / intervalMinutes / targetKeys / lastPollAt /
     * nextPollAt / due / rounds（新 → 旧）+ latestRound + summaryLine。
     */
    public JSONObject schedule() {
        JSONObject root = loadScheduleRoot();
        int interval = root.getIntValue("intervalMinutes") <= 0
                ? TrackerRegistry.DEFAULT_POLL_INTERVAL_MINUTES : root.getIntValue("intervalMinutes");
        long lastPollAt = root.getLongValue("lastPollAt");
        long now = System.currentTimeMillis();
        List<JSONObject> rounds = roundsOf(root);
        JSONObject out = new JSONObject();
        out.put("enabled", root.getBooleanValue("enabled"));
        out.put("intervalMinutes", interval);
        out.put("targetKeys", root.getJSONArray("targetKeys") == null ? new JSONArray() : root.getJSONArray("targetKeys"));
        out.put("lastPollAt", lastPollAt);
        out.put("updateTime", root.getLongValue("updateTime"));
        out.put("nextPollAt", TrackerRegistry.nextPollAt(lastPollAt, interval));
        out.put("due", TrackerRegistry.isPollDue(now, lastPollAt, interval));
        out.put("rounds", rounds);
        out.put("roundCount", rounds.size());
        out.put("latestRound", rounds.isEmpty() ? null : rounds.get(0));
        out.put("summaryLine", TrackerRegistry.formatScheduleLine(out, rounds));
        return out;
    }

    /**
     * Wave219：保存定时轮询配置（写）：enabled / intervalMinutes（缺省 30 · 1~1440）/ targetKeys（空=全部）；
     * targetKeys 必须为已存在的追踪目标键（未知键拒绝）。
     */
    public synchronized JSONObject scheduleSave(Map<String, String> params) {
        JSONObject p = params == null ? new JSONObject() : new JSONObject(params);
        boolean enabled = TrackerRegistry.normalizePollEnabled(p.getString("enabled"));
        int interval = TrackerRegistry.normalizePollInterval(p.getString("intervalMinutes"));
        List<String> keys = TrackerRegistry.parseTargetKeys(p.getString("targetKeys"));
        List<String> unknown = TrackerRegistry.unknownKeys(targetsOf(loadRoot()), keys);
        if (!unknown.isEmpty()) {
            throw new IllegalArgumentException("目标键不存在（请先添加追踪目标）: " + String.join(", ", unknown));
        }
        JSONObject root = loadScheduleRoot();
        root.put("enabled", enabled);
        root.put("intervalMinutes", interval);
        JSONArray keyArr = new JSONArray();
        keyArr.addAll(keys);
        root.put("targetKeys", keyArr);
        root.put("updateTime", System.currentTimeMillis());
        persistSchedule(root);
        JSONObject out = new JSONObject();
        out.put("saved", true);
        out.put("enabled", enabled);
        out.put("intervalMinutes", interval);
        out.put("targetKeys", keyArr);
        out.put("nextPollAt", TrackerRegistry.nextPollAt(root.getLongValue("lastPollAt"), interval));
        out.put("summaryLine", TrackerRegistry.formatScheduleLine(root, roundsOf(root)));
        return out;
    }

    /**
     * Wave219：轮询轮次历史（只读）：onlyChanges 只保留有变化轮次 + limit（缺省 10 · 上限 50）。
     */
    public JSONObject scheduleRuns(Map<String, String> params) {
        JSONObject p = params == null ? new JSONObject() : new JSONObject(params);
        String only = trimToNull(p.getString("onlyChanges"));
        boolean onlyChanges = "true".equalsIgnoreCase(only) || "1".equals(only) || "yes".equalsIgnoreCase(only);
        int limit = parseLimit(p.getString("limit"));
        JSONObject root = loadScheduleRoot();
        List<JSONObject> rounds = roundsOf(root);
        List<JSONObject> filtered = TrackerRegistry.filterPollRounds(rounds, onlyChanges, limit);
        JSONObject out = new JSONObject();
        out.put("total", rounds.size());
        out.put("returned", filtered.size());
        out.put("onlyChanges", onlyChanges);
        out.put("rounds", filtered);
        out.put("summaryLine", TrackerRegistry.formatScheduleLine(root, rounds));
        return out;
    }

    /**
     * Wave219：执行一轮轮询采集（写——trigger=manual 手动 / schedule 定时）：
     * 按配置目标键过滤 → 快照差异采集落盘 → 轮次记录入环形（新 → 旧）→ lastPollAt 落盘。
     */
    public synchronized JSONObject scheduleRun(String trigger) {
        long startedAt = System.currentTimeMillis();
        JSONObject scheduleRoot = loadScheduleRoot();
        JSONObject trackersRoot = loadRoot();
        List<JSONObject> selected = TrackerRegistry.filterTargetsByKeys(targetsOf(trackersRoot),
                scheduleTargetKeys(scheduleRoot));
        if (selected.isEmpty()) {
            throw new IllegalArgumentException("没有可轮询的追踪目标（请先添加追踪目标）");
        }
        List<JSONObject> collected = collectInto(trackersRoot, selected);
        persist(trackersRoot);
        long now = System.currentTimeMillis();
        int roundNo = scheduleRoot.getIntValue("roundSeq") + 1;
        JSONObject round = TrackerRegistry.buildPollRound(collected, now, now - startedAt);
        round.put("roundNo", roundNo);
        round.put("trigger", trigger == null ? "manual" : trigger);
        // Wave220：追踪差异通知联动——MAJOR 变更接入通知箱（冷却抑制 + 连续升级 + 消退恢复）+ webhook 投递
        JSONObject notifyOutcome = notifyChanges(collected, roundNo, now);
        round.put("notifyCount", notifyOutcome.getIntValue("notifyCount"));
        round.put("notifySummaryLine", notifyOutcome.getString("summaryLine"));
        List<JSONObject> merged = TrackerRegistry.mergePollRounds(roundsOf(scheduleRoot), round,
                TrackerRegistry.MAX_POLL_ROUNDS);
        scheduleRoot.put("rounds", merged);
        scheduleRoot.put("lastPollAt", now);
        scheduleRoot.put("roundSeq", roundNo);
        persistSchedule(scheduleRoot);
        JSONObject out = new JSONObject();
        out.put("round", round);
        out.put("roundNo", roundNo);
        out.put("summaryLine", round.getString("summaryLine"));
        out.put("collected", collected);
        out.put("collectedCount", collected.size());
        out.put("changeNotifications", notifyOutcome.getJSONArray("notifications"));
        out.put("notifyCount", notifyOutcome.getIntValue("notifyCount"));
        out.put("suppressedCount", notifyOutcome.getIntValue("suppressedCount"));
        out.put("notifyLine", notifyOutcome.getString("summaryLine"));
        if (notifyOutcome.get("webhookDelivery") != null) {
            out.put("webhookDelivery", notifyOutcome.get("webhookDelivery"));
        }
        out.put("scheduleLine", TrackerRegistry.formatScheduleLine(scheduleRoot, merged));
        return out;
    }

    /**
     * Wave220：变更通知联动（scheduleRun 内调用——已由 scheduleRun synchronized 保护）：
     * 计划（冷却/升级/消退）→ 通知入环形 200 条 → webhook 投递回写 → 状态与通知箱原子落盘。
     * 通知停用时仅返回「本轮无变更通知」（不修改状态与通知箱）。
     */
    private JSONObject notifyChanges(List<JSONObject> collected, int roundNo, long now) {
        JSONObject root = loadNotifyRoot();
        JSONObject outcome = new JSONObject();
        outcome.put("notifications", new JSONArray());
        outcome.put("notifyCount", 0);
        outcome.put("suppressedCount", 0);
        outcome.put("summaryLine", "本轮无变更通知");
        if (!root.getBooleanValue("enabled")) {
            return outcome;
        }
        int cooldown = root.getIntValue("cooldownRounds");
        JSONObject planned = TrackerNotifyRegistry.planChangeNotifications(collected, root.getJSONObject("states"),
                roundNo, now, cooldown);
        root.put("states", planned.getJSONObject("states"));
        root.put("lastRoundNo", roundNo);
        root.put("lastPlanAt", now);
        List<JSONObject> added = new ArrayList<>();
        JSONArray arr = planned.getJSONArray("notifications");
        if (arr != null) {
            for (int i = 0; i < arr.size(); i++) {
                JSONObject n = arr.getJSONObject(i);
                if (n != null) {
                    added.add(n);
                }
            }
        }
        JSONObject webhookDelivery = null;
        if (!added.isEmpty()) {
            List<JSONObject> merged = IngestOpsRegistry.mergeNotifications(notifyListOf(root), added,
                    IngestOpsRegistry.MAX_NOTIFICATIONS);
            webhookDelivery = deliverViaNotifyWebhook(merged, added, now);
            root.put("notifications", merged);
            root.put("lastNotifyAt", now);
        }
        persistNotifyRoot(root);
        outcome.put("notifications", arr == null ? new JSONArray() : arr);
        outcome.put("notifyCount", added.size());
        outcome.put("suppressedCount", planned.getIntValue("suppressedCount"));
        outcome.put("summaryLine", planned.getString("summaryLine"));
        if (webhookDelivery != null) {
            outcome.put("webhookDelivery", webhookDelivery);
        }
        return outcome;
    }

    /**
     * Wave220：变更通知 webhook 投递（复用 Wave216 渠道模式）：按配置 types 过滤本轮新增通知 → 无匹配 skipped →
     * 真实投递（postJson 超时重试）→ 投递结果回写通知条目（SENT → channel=webhook / deliveredAt；FAILED → lastError）。
     */
    private JSONObject deliverViaNotifyWebhook(List<JSONObject> merged, List<JSONObject> added, long now) {
        JSONObject out = new JSONObject();
        // Wave230：投递生效配置——统一渠道优先（UNIFIED 生效 → 统一 url/超时/重试/secret）；回退渠道独立配置
        JSONObject config = NotifyChannelRegistry.resolveDelivery(NotifyChannelRegistry.CHANNEL_TRACKER,
                loadUnifiedChannelConfig(), loadNotifyWebhook());
        if (!config.getBooleanValue("deliverable")) {
            out.put("status", "SKIPPED");
            out.put("reason", "追踪通知 webhook 未配置或已停用");
            out.put("source", config.getString("source"));
            return out;
        }
        List<String> types = config.getList("types", String.class);
        List<JSONObject> matched = WebhookRegistry.filterByTypes(added, types);
        if (matched.isEmpty()) {
            out.put("status", "SKIPPED");
            out.put("reason", "本轮追踪通知无匹配投递类型");
            out.put("source", config.getString("source"));
            return out;
        }
        JSONObject payload = TrackerNotifyRegistry.buildPayload(matched, now);
        JSONObject result = postJson(config, payload, now);
        boolean sent = "SENT".equals(result.getString("status"));
        WebhookRegistry.applyDeliveryResult(matched, sent, result.getString("error"), now);
        out.put("status", result.getString("status"));
        out.put("httpCode", result.get("httpCode"));
        out.put("deliveredCount", matched.size());
        out.put("error", result.get("error"));
        out.put("durationMs", result.get("durationMs"));
        out.put("source", config.getString("source"));
        out.put("sourceText", config.getString("sourceText"));
        out.put("deliveryLine", NotifyChannelRegistry.formatDeliveryLine(NotifyChannelRegistry.CHANNEL_TRACKER, config, result, matched.size()));
        return out;
    }

    /**
     * Wave220：变更通知历史（只读）：type 过滤（DATA_CHANGE / CHANGE_SETTLED / ALL）+ limit（缺省 20 · 上限 100）；
     * 新 → 旧 + 类型计数 + 未读数 + 播报行。
     */
    public JSONObject notifyHistory(Map<String, String> params) {
        JSONObject p = params == null ? new JSONObject() : new JSONObject(params);
        String type = trimToNull(p.getString("type"));
        Integer limit = parseLimitOrNull(p.getString("limit"));
        JSONObject root = loadNotifyRoot();
        List<JSONObject> all = notifyListOf(root);
        List<JSONObject> list = IngestOpsRegistry.filterNotifications(all, type, limit);
        Long lastReadAt = parseLong(root.get("lastReadAt"));
        JSONObject out = new JSONObject();
        out.put("type", type == null ? "ALL" : type.toUpperCase(Locale.ROOT));
        out.put("total", all.size());
        out.put("returned", list.size());
        out.put("unread", IngestAlertRegistry.unreadCount(all, lastReadAt));
        out.put("types", TrackerNotifyRegistry.countTypes(all));
        out.put("notifications", list);
        out.put("summaryLine", TrackerNotifyRegistry.formatNotifyLine(root, all, lastReadAt));
        return out;
    }

    /**
     * Wave220：变更通知配置与最近通知（只读）：enabled / cooldownRounds / total / unread / types /
     * latest / webhook 视图 / summaryLine。
     */
    public JSONObject notifyConfig() {
        JSONObject root = loadNotifyRoot();
        List<JSONObject> list = notifyListOf(root);
        Long lastReadAt = parseLong(root.get("lastReadAt"));
        JSONObject out = new JSONObject();
        out.put("enabled", root.getBooleanValue("enabled"));
        out.put("cooldownRounds", root.getIntValue("cooldownRounds"));
        out.put("lastRoundNo", root.getIntValue("lastRoundNo"));
        out.put("lastPlanAt", root.getLongValue("lastPlanAt"));
        out.put("lastNotifyAt", root.getLongValue("lastNotifyAt"));
        out.put("lastReadAt", lastReadAt);
        out.put("total", list.size());
        out.put("unread", IngestAlertRegistry.unreadCount(list, lastReadAt));
        out.put("types", TrackerNotifyRegistry.countTypes(list));
        out.put("latest", list.isEmpty() ? null : list.get(list.size() - 1));
        out.put("webhook", notifyWebhookList());
        out.put("summaryLine", TrackerNotifyRegistry.formatNotifyLine(out, list, lastReadAt));
        return out;
    }

    /**
     * Wave220：保存变更通知配置（写）：enabled（缺省启用）/ cooldownRounds（缺省 3 · 0~20）。
     */
    public synchronized JSONObject notifySave(Map<String, String> params) {
        JSONObject p = params == null ? new JSONObject() : new JSONObject(params);
        boolean enabled = TrackerNotifyRegistry.normalizeNotifyEnabled(p.getString("enabled"));
        int cooldown = TrackerNotifyRegistry.normalizeCooldownRounds(p.getString("cooldownRounds"));
        JSONObject root = loadNotifyRoot();
        root.put("enabled", enabled);
        root.put("cooldownRounds", cooldown);
        root.put("updateTime", System.currentTimeMillis());
        persistNotifyRoot(root);
        JSONObject out = new JSONObject();
        out.put("saved", true);
        out.put("enabled", enabled);
        out.put("cooldownRounds", cooldown);
        out.put("summaryLine", TrackerNotifyRegistry.formatNotifyLine(root, notifyListOf(root),
                parseLong(root.get("lastReadAt"))));
        return out;
    }

    /**
     * Wave220：标记变更通知全部已读（写——lastReadAt 落盘）。
     */
    public synchronized JSONObject notifyMarkRead() {
        JSONObject root = loadNotifyRoot();
        List<JSONObject> all = notifyListOf(root);
        long now = System.currentTimeMillis();
        root.put("lastReadAt", now);
        persistNotifyRoot(root);
        JSONObject out = new JSONObject();
        out.put("total", all.size());
        out.put("unread", IngestAlertRegistry.unreadCount(all, Long.valueOf(now)));
        out.put("lastReadAt", now);
        return out;
    }

    /**
     * Wave220：追踪通知 webhook 配置查询（只读——secret 脱敏：仅返回是否已设置与长度）。
     */
    public JSONObject notifyWebhookList() {
        JSONObject config = loadNotifyWebhook();
        JSONObject out = new JSONObject();
        if (config == null) {
            out.put("configured", false);
            out.put("enabled", false);
            return out;
        }
        String secret = config.getString("secret") == null ? "" : config.getString("secret");
        out.put("configured", true);
        out.put("enabled", config.get("enabled") == null || !isFalse(config.get("enabled")));
        out.put("url", config.getString("url"));
        out.put("timeoutMs", config.getIntValue("timeoutMs"));
        out.put("retry", config.getIntValue("retry"));
        out.put("types", config.getJSONArray("types") == null ? new JSONArray() : config.getJSONArray("types"));
        out.put("secretSet", !secret.isEmpty());
        out.put("secretLength", secret.length());
        return out;
    }

    /**
     * Wave220：保存追踪通知 webhook 配置（写）：URL/超时/重试复用 WebhookRegistry 校验（超时 1~30s · 重试 0~3），
     * 投递类型使用追踪通知类型集合（DATA_CHANGE / CHANGE_SETTLED——parseTypes）；enabled 缺省启用。
     */
    public synchronized JSONObject notifyWebhookSave(Map<String, String> params) {
        JSONObject p = params == null ? new JSONObject() : new JSONObject(params);
        JSONObject config = WebhookRegistry.normalizeConfig(p.getString("url"), p.getString("timeoutMs"),
                p.getString("retry"), null, p.getString("secret"));
        config.put("types", TrackerNotifyRegistry.parseTypes(p.getString("types")));
        config.put("scope", "tracker");
        config.put("enabled", TrackerNotifyRegistry.normalizeNotifyEnabled(p.getString("enabled")));
        config.put("updateTime", System.currentTimeMillis());
        persistNotifyWebhook(config);
        return notifyWebhookList();
    }

    /**
     * Wave220：删除追踪通知 webhook 配置（写）：移除落盘文件；返回 configured=false。
     */
    public synchronized JSONObject notifyWebhookRemove() {
        FileUtils.deleteQuietly(NOTIFY_WEBHOOK_STORE);
        return notifyWebhookList();
    }

    /**
     * Wave220：追踪通知 webhook 投递测试（写）：向配置 URL 真实投递测试载荷（单条 DATA_CHANGE 事件——
     * 绕过 types 过滤，测试连通性）；返回投递结果（status / httpCode / durationMs / error）。
     */
    public JSONObject notifyWebhookTest() {
        // Wave230：按生效配置（统一渠道优先——NotifyChannelRegistry.resolveDelivery）解析投递目标
        JSONObject config = NotifyChannelRegistry.resolveDelivery(NotifyChannelRegistry.CHANNEL_TRACKER,
                loadUnifiedChannelConfig(), loadNotifyWebhook());
        if (NotifyChannelRegistry.SOURCE_NONE.equals(config.getString("source"))) {
            throw new IllegalArgumentException("追踪通知 webhook 未配置——先保存配置再测试");
        }
        if (!config.getBooleanValue("enabled")) {
            throw new IllegalArgumentException("追踪通知 webhook 已停用——先启用再测试");
        }
        long now = System.currentTimeMillis();
        JSONObject testEvent = new JSONObject();
        testEvent.put("id", "trk-test");
        testEvent.put("type", TrackerNotifyRegistry.TYPE_DATA_CHANGE);
        testEvent.put("level", IngestOpsRegistry.LEVEL_WARN);
        testEvent.put("targetKey", "test");
        testEvent.put("taskName", "追踪通知连通性测试");
        testEvent.put("roundNo", 0);
        testEvent.put("consecutiveRounds", 0);
        testEvent.put("message", "DBDataSync 表数据追踪变更通知 webhook 连通性测试");
        testEvent.put("notifyAt", now);
        JSONObject payload = TrackerNotifyRegistry.buildPayload(java.util.Collections.singletonList(testEvent), now);
        JSONObject result = postJson(config, payload, now);
        result.put("source", config.getString("source"));
        result.put("sourceText", config.getString("sourceText"));
        return result;
    }

    /**
     * Wave219：Scheduler 轮询 tick（定时触发入口）：停用 / 未到期 / 无目标 → 跳过；到期 → 执行一轮 schedule。
     */
    public synchronized JSONObject pollTick(long now) {
        JSONObject scheduleRoot = loadScheduleRoot();
        JSONObject out = new JSONObject();
        out.put("executed", false);
        if (!scheduleRoot.getBooleanValue("enabled")) {
            out.put("reason", "DISABLED");
            return out;
        }
        int interval = scheduleRoot.getIntValue("intervalMinutes") <= 0
                ? TrackerRegistry.DEFAULT_POLL_INTERVAL_MINUTES : scheduleRoot.getIntValue("intervalMinutes");
        long lastPollAt = scheduleRoot.getLongValue("lastPollAt");
        if (!TrackerRegistry.isPollDue(now, lastPollAt, interval)) {
            out.put("reason", "NOT_DUE");
            out.put("nextPollAt", TrackerRegistry.nextPollAt(lastPollAt, interval));
            return out;
        }
        List<JSONObject> selected = TrackerRegistry.filterTargetsByKeys(targetsOf(loadRoot()),
                scheduleTargetKeys(scheduleRoot));
        if (selected.isEmpty()) {
            out.put("reason", "NO_TARGET");
            return out;
        }
        JSONObject run = scheduleRun("schedule");
        out.put("executed", true);
        out.put("roundNo", run.get("roundNo"));
        out.put("summaryLine", run.getString("summaryLine"));
        out.put("round", run.getJSONObject("round"));
        return out;
    }

    /** 配置目标键清单（空 = 全部目标） */
    private static List<String> scheduleTargetKeys(JSONObject scheduleRoot) {
        List<String> keys = new ArrayList<>();
        JSONArray keyArr = scheduleRoot.getJSONArray("targetKeys");
        if (keyArr != null) {
            for (int i = 0; i < keyArr.size(); i++) {
                Object v = keyArr.get(i);
                if (v != null) {
                    keys.add(String.valueOf(v));
                }
            }
        }
        return keys;
    }

    /** limit 参数解析（空 → 0 缺省；非正整数拒绝） */
    private static int parseLimit(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return 0;
        }
        try {
            int value = Integer.parseInt(raw.trim());
            if (value <= 0) {
                throw new IllegalArgumentException("limit 必须为正整数: " + raw);
            }
            return value;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("limit 必须为正整数: " + raw);
        }
    }

    /**
     * 快照历史（只读）：目标键过滤 + 快照列表（新 → 旧）+ 相邻差异链。
     */
    public JSONObject history(Map<String, String> params) {
        JSONObject p = params == null ? new JSONObject() : new JSONObject(params);
        String key = trimToNull(p.getString("targetKey"));
        JSONObject root = loadRoot();
        List<JSONObject> snaps = snapsForKey(snapshotsOf(root), key);
        JSONObject out = new JSONObject();
        out.put("targetKey", key);
        out.put("snapshots", snaps);
        out.put("snapshotCount", snaps.size());
        out.put("diffChain", TrackerRegistry.diffChain(snaps));
        return out;
    }

    /** 行数查询（JDBC COUNT(*)——全方言通用） */
    private long queryRowCount(JSONObject target) {
        String sql = "SELECT COUNT(*) FROM " + qualifiedName(target);
        Object value = queryScalar(target, sql, 1);
        try {
            return value == null ? 0L : Long.parseLong(String.valueOf(value).trim());
        } catch (NumberFormatException e) {
            return 0L;
        }
    }

    /** 列清单查询（Oracle user_tab_columns / 其他 information_schema——NAME:TYPE 形式） */
    private List<String> queryColumns(JSONObject target) {
        String connectorId = target.getString("connectorId");
        String schema = target.getString("schema");
        String table = target.getString("table");
        String type = connectorType(connectorId);
        String sql;
        String t = table.toUpperCase(Locale.ROOT);
        if ("Oracle".equalsIgnoreCase(type)) {
            sql = "SELECT column_name, data_type FROM user_tab_columns WHERE table_name = '"
                    + t.replace("'", "''") + "' ORDER BY column_id";
        } else {
            String s = schema == null || schema.isEmpty() ? "" : schema.replace("'", "''");
            sql = "SELECT column_name, data_type FROM information_schema.columns WHERE table_name = '"
                    + table.replace("'", "''") + "'"
                    + (s.isEmpty() ? "" : " AND table_schema = '" + s + "'")
                    + " ORDER BY ordinal_position";
        }
        List<String> columns = new ArrayList<>();
        try {
            ConnectorConfig config = profileComponent.getConnector(connectorId).getConfig();
            DefaultConnectorServiceContext context = ConnectorServiceContextUtil.buildConnectorServiceContext(
                    "table-tracker", connectorId, schema, table, connectorId, schema, table, false);
            ConnectorService service = connectorFactory.getConnectorService(config);
            ConnectorInstance temp = null;
            try {
                temp = service.connect(config, context);
                if (!(temp instanceof DatabaseConnectorInstance)) {
                    throw new IllegalArgumentException("连接器类型不支持表数据追踪: " + config.getConnectorType());
                }
                DatabaseConnectorInstance db = (DatabaseConnectorInstance) temp;
                Object outcome = db.execute(conn -> conn.query(sql, rs -> {
                    List<String> cols = new ArrayList<>();
                    while (rs.next()) {
                        String name = rs.getString(1);
                        String dataType = rs.getString(2);
                        cols.add((name == null ? "?" : name) + ":" + (dataType == null ? "?" : dataType));
                    }
                    return cols;
                }));
                if (outcome instanceof List) {
                    for (Object c : (List<?>) outcome) {
                        columns.add(String.valueOf(c));
                    }
                }
            } finally {
                if (temp != null) {
                    try {
                        service.disconnect(temp);
                    } catch (Exception ignore) {
                        // 临时连接关闭失败可忽略
                    }
                }
            }
        } catch (Exception e) {
            logger.warn("表数据追踪列清单查询失败（{}）: {}", table, e.getMessage());
        }
        return columns;
    }

    /** 标量查询辅助（列清单之外的简单查询——行数） */
    private Object queryScalar(JSONObject target, String sql, int columnIndex) {
        try {
            String connectorId = target.getString("connectorId");
            String schema = target.getString("schema");
            String table = target.getString("table");
            ConnectorConfig config = profileComponent.getConnector(connectorId).getConfig();
            DefaultConnectorServiceContext context = ConnectorServiceContextUtil.buildConnectorServiceContext(
                    "table-tracker", connectorId, schema, table, connectorId, schema, table, false);
            ConnectorService service = connectorFactory.getConnectorService(config);
            ConnectorInstance temp = null;
            try {
                temp = service.connect(config, context);
                if (!(temp instanceof DatabaseConnectorInstance)) {
                    throw new IllegalArgumentException("连接器类型不支持表数据追踪: " + config.getConnectorType());
                }
                DatabaseConnectorInstance db = (DatabaseConnectorInstance) temp;
                Object outcome = db.execute(conn -> conn.query(sql, rs -> {
                    if (rs.next()) {
                        return rs.getObject(columnIndex);
                    }
                    return null;
                }));
                return outcome;
            } finally {
                if (temp != null) {
                    try {
                        service.disconnect(temp);
                    } catch (Exception ignore) {
                        // 临时连接关闭失败可忽略
                    }
                }
            }
        } catch (Exception e) {
            throw new IllegalStateException("表数据追踪行数查询失败（" + target.getString("table") + "）: " + e.getMessage());
        }
    }

    /** 连接器类型名（大写表名适配用——Oracle user_tab_columns 大写折叠） */
    private String connectorType(String connectorId) {
        try {
            ConnectorConfig config = profileComponent.getConnector(connectorId).getConfig();
            return config.getConnectorType();
        } catch (Exception e) {
            return "";
        }
    }

    /** 限定表名（schema 非空时 schema.table） */
    private static String qualifiedName(JSONObject target) {
        String schema = target.getString("schema");
        String table = target.getString("table");
        return schema == null || schema.isEmpty() ? table : schema + "." + table;
    }

    /** 读落盘（targets + snapshots 双键——空文件容错） */
    private JSONObject loadRoot() {
        try {
            if (!STORE.exists() || STORE.length() == 0) {
                return newRoot();
            }
            JSONObject root = JSON.parseObject(FileUtils.readFileToString(STORE, StandardCharsets.UTF_8));
            return root == null ? newRoot() : root;
        } catch (Exception e) {
            logger.warn("表数据追踪数据读取失败（回退空）: {}", e.getMessage());
            return newRoot();
        }
    }

    private static JSONObject newRoot() {
        JSONObject root = new JSONObject();
        root.put("targets", new ArrayList<JSONObject>());
        root.put("snapshots", new JSONObject());
        return root;
    }

    private static List<JSONObject> targetsOf(JSONObject root) {
        List<JSONObject> out = new ArrayList<>();
        JSONArray arr = root.getJSONArray("targets");
        if (arr != null) {
            for (int i = 0; i < arr.size(); i++) {
                out.add(arr.getJSONObject(i));
            }
        }
        return out;
    }

    private static JSONObject snapshotsOf(JSONObject root) {
        JSONObject s = root.getJSONObject("snapshots");
        return s == null ? new JSONObject() : s;
    }

    private static List<JSONObject> snapsForKey(JSONObject snapshots, String key) {
        if (key == null || key.isEmpty()) {
            return new ArrayList<>();
        }
        List<JSONObject> out = new ArrayList<>();
        JSONArray arr = snapshots.getJSONArray(key);
        if (arr != null) {
            for (int i = 0; i < arr.size(); i++) {
                out.add(arr.getJSONObject(i));
            }
        }
        return out;
    }

    /** 落盘（原子写——先删目标再 move，模式与 Wave209/210/213 一致） */
    private void persist(JSONObject root) {
        try {
            STORE.getParentFile().mkdirs();
            File tmp = new File(STORE.getAbsolutePath() + ".tmp");
            FileUtils.writeStringToFile(tmp, root.toJSONString(), StandardCharsets.UTF_8);
            if (STORE.exists()) {
                FileUtils.deleteQuietly(STORE);
            }
            FileUtils.moveFile(tmp, STORE);
        } catch (Exception e) {
            throw new IllegalStateException("表数据追踪保存失败: " + e.getMessage());
        }
    }

    /** Wave219：定时轮询配置读取（无文件 / 读取失败 → 默认停用配置） */
    private JSONObject loadScheduleRoot() {
        JSONObject root = null;
        try {
            if (SCHEDULE_STORE.exists() && SCHEDULE_STORE.length() > 0) {
                root = JSON.parseObject(FileUtils.readFileToString(SCHEDULE_STORE, StandardCharsets.UTF_8));
            }
        } catch (Exception e) {
            logger.warn("追踪定时轮询配置读取失败（回退默认）: {}", e.getMessage());
        }
        if (root == null) {
            root = new JSONObject();
            root.put("enabled", false);
            root.put("intervalMinutes", TrackerRegistry.DEFAULT_POLL_INTERVAL_MINUTES);
            root.put("targetKeys", new JSONArray());
            root.put("lastPollAt", 0L);
            root.put("rounds", new JSONArray());
        }
        return root;
    }

    /** Wave219：轮次列表读取（新 → 旧） */
    private static List<JSONObject> roundsOf(JSONObject root) {
        List<JSONObject> out = new ArrayList<>();
        JSONArray arr = root.getJSONArray("rounds");
        if (arr != null) {
            for (int i = 0; i < arr.size(); i++) {
                JSONObject r = arr.getJSONObject(i);
                if (r != null) {
                    out.add(r);
                }
            }
        }
        return out;
    }

    /** Wave219：定时轮询配置落盘（原子写——先删目标再 move） */
    private void persistSchedule(JSONObject root) {
        try {
            SCHEDULE_STORE.getParentFile().mkdirs();
            File tmp = new File(SCHEDULE_STORE.getAbsolutePath() + ".tmp");
            FileUtils.writeStringToFile(tmp, root.toJSONString(), StandardCharsets.UTF_8);
            if (SCHEDULE_STORE.exists()) {
                FileUtils.deleteQuietly(SCHEDULE_STORE);
            }
            FileUtils.moveFile(tmp, SCHEDULE_STORE);
        } catch (Exception e) {
            throw new IllegalStateException("追踪定时轮询保存失败: " + e.getMessage());
        }
    }

    /** Wave220：变更通知落盘读取（无文件 / 读取失败 → 默认配置：启用 · 冷却 3 轮 · 空状态 · 空通知箱） */
    private JSONObject loadNotifyRoot() {
        JSONObject root = null;
        try {
            if (NOTIFY_STORE.exists() && NOTIFY_STORE.length() > 0) {
                root = JSON.parseObject(FileUtils.readFileToString(NOTIFY_STORE, StandardCharsets.UTF_8));
            }
        } catch (Exception e) {
            logger.warn("追踪变更通知读取失败（回退默认）: {}", e.getMessage());
        }
        if (root == null) {
            root = new JSONObject();
        }
        if (root.get("enabled") == null) {
            root.put("enabled", true);
        }
        if (root.get("cooldownRounds") == null) {
            root.put("cooldownRounds", TrackerNotifyRegistry.DEFAULT_COOLDOWN_ROUNDS);
        }
        if (root.get("states") == null) {
            root.put("states", new JSONObject());
        }
        if (root.get("notifications") == null) {
            root.put("notifications", new JSONArray());
        }
        return root;
    }

    /** Wave220：变更通知箱读取（旧 → 新） */
    private static List<JSONObject> notifyListOf(JSONObject root) {
        List<JSONObject> out = new ArrayList<>();
        JSONArray arr = root.getJSONArray("notifications");
        if (arr != null) {
            for (int i = 0; i < arr.size(); i++) {
                JSONObject n = arr.getJSONObject(i);
                if (n != null) {
                    out.add(n);
                }
            }
        }
        return out;
    }

    /** Wave220：变更通知落盘（原子写——先删目标再 move） */
    private void persistNotifyRoot(JSONObject root) {
        try {
            NOTIFY_STORE.getParentFile().mkdirs();
            File tmp = new File(NOTIFY_STORE.getAbsolutePath() + ".tmp");
            FileUtils.writeStringToFile(tmp, root.toJSONString(), StandardCharsets.UTF_8);
            if (NOTIFY_STORE.exists()) {
                FileUtils.deleteQuietly(NOTIFY_STORE);
            }
            FileUtils.moveFile(tmp, NOTIFY_STORE);
        } catch (Exception e) {
            throw new IllegalStateException("追踪变更通知保存失败: " + e.getMessage());
        }
    }

    /** Wave230：读通知渠道统一配置（无文件/解析失败返回 null——统一渠道未配置） */
    private JSONObject loadUnifiedChannelConfig() {
        try {
            if (!UNIFIED_CHANNEL_STORE.exists() || UNIFIED_CHANNEL_STORE.length() == 0) {
                return null;
            }
            return JSON.parseObject(FileUtils.readFileToString(UNIFIED_CHANNEL_STORE, StandardCharsets.UTF_8));
        } catch (Exception e) {
            logger.warn("通知渠道统一配置读取失败（回退独立配置）: {}", e.getMessage());
            return null;
        }
    }

    /** Wave220：追踪通知 webhook 配置读取（无文件返回 null） */
    private JSONObject loadNotifyWebhook() {
        try {
            if (!NOTIFY_WEBHOOK_STORE.exists() || NOTIFY_WEBHOOK_STORE.length() == 0) {
                return null;
            }
            return JSON.parseObject(FileUtils.readFileToString(NOTIFY_WEBHOOK_STORE, StandardCharsets.UTF_8));
        } catch (Exception e) {
            logger.warn("追踪通知 webhook 配置读取失败（回退未配置）: {}", e.getMessage());
            return null;
        }
    }

    /** Wave220：追踪通知 webhook 配置落盘（原子写——先删目标再 move） */
    private void persistNotifyWebhook(JSONObject config) {
        try {
            NOTIFY_WEBHOOK_STORE.getParentFile().mkdirs();
            File tmp = new File(NOTIFY_WEBHOOK_STORE.getAbsolutePath() + ".tmp");
            FileUtils.writeStringToFile(tmp, config.toJSONString(), StandardCharsets.UTF_8);
            if (NOTIFY_WEBHOOK_STORE.exists()) {
                FileUtils.deleteQuietly(NOTIFY_WEBHOOK_STORE);
            }
            FileUtils.moveFile(tmp, NOTIFY_WEBHOOK_STORE);
        } catch (Exception e) {
            throw new IllegalStateException("追踪通知 webhook 配置保存失败: " + e.getMessage());
        }
    }

    /**
     * Wave220：真实 HTTP POST（复用 Wave216 投递模式）：HttpURLConnection + JSON 载荷 + secret 头 + 超时 + 重试；
     * 返回 status（SENT/FAILED）/ httpCode / error / durationMs——纯 IO 无业务依赖。
     */
    private JSONObject postJson(JSONObject config, JSONObject payload, long now) {
        String url = trimToNull(config.getString("url")) == null ? "" : config.getString("url").trim();
        int timeoutMs = config.getIntValue("timeoutMs") > 0
                ? config.getIntValue("timeoutMs") : WebhookRegistry.DEFAULT_TIMEOUT_MS;
        int retry = config.getIntValue("retry");
        String secret = config.getString("secret") == null ? "" : config.getString("secret").trim();
        String body = payload.toJSONString();
        String lastError = "";
        Integer lastCode = null;
        for (int attempt = 0; attempt <= retry; attempt++) {
            HttpURLConnection conn = null;
            long begin = System.currentTimeMillis();
            try {
                conn = (HttpURLConnection) new URL(url).openConnection();
                conn.setRequestMethod("POST");
                conn.setConnectTimeout(timeoutMs);
                conn.setReadTimeout(timeoutMs);
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                if (!secret.isEmpty()) {
                    conn.setRequestProperty(WebhookRegistry.SECRET_HEADER, secret);
                }
                byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                conn.setFixedLengthStreamingMode(bytes.length);
                try (OutputStream os = conn.getOutputStream()) {
                    os.write(bytes);
                    os.flush();
                }
                int code = conn.getResponseCode();
                lastCode = code;
                if ("SENT".equals(WebhookRegistry.classifyResponse(code))) {
                    JSONObject out = new JSONObject();
                    out.put("status", "SENT");
                    out.put("httpCode", code);
                    out.put("attempt", attempt + 1);
                    out.put("durationMs", System.currentTimeMillis() - begin);
                    return out;
                }
                lastError = "HTTP " + code;
            } catch (Exception e) {
                lastError = e.getClass().getSimpleName() + ": " + e.getMessage();
            } finally {
                if (conn != null) {
                    conn.disconnect();
                }
            }
        }
        JSONObject out = new JSONObject();
        out.put("status", "FAILED");
        out.put("httpCode", lastCode);
        out.put("error", lastError);
        out.put("attempts", retry + 1);
        out.put("durationMs", System.currentTimeMillis() - now);
        return out;
    }

    /** 宽松布尔解析（false/0/off/no → false；null / 其他 → 非停用） */
    private static boolean isFalse(Object raw) {
        if (raw == null) {
            return false;
        }
        if (raw instanceof Boolean) {
            return !((Boolean) raw).booleanValue();
        }
        String s = String.valueOf(raw).trim().toLowerCase(Locale.ROOT);
        return "false".equals(s) || "0".equals(s) || "off".equals(s) || "no".equals(s);
    }

    /** 宽松长整型解析（null / 非数值 → null） */
    private static Long parseLong(Object raw) {
        if (raw == null) {
            return null;
        }
        try {
            return Long.valueOf(String.valueOf(raw).trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** 可选 limit 参数（空 → null 缺省；非正整数拒绝） */
    private static Integer parseLimitOrNull(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return null;
        }
        return Integer.valueOf(parseLimit(raw));
    }

    private static String trimToNull(String raw) {
        if (raw == null) {
            return null;
        }
        String t = raw.trim();
        return t.isEmpty() ? null : t;
    }
}
