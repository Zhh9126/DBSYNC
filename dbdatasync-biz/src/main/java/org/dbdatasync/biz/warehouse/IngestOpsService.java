/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.biz.warehouse;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import org.apache.commons.io.FileUtils;
import org.dbdatasync.biz.catalog.DataCatalogService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import javax.annotation.Resource;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Wave214：入仓链路运维服务（数仓方向 F——入仓任务延迟监控 / 告警 / 异常恢复对接巡检）。
 *
 * <p>入仓监控项落盘 warehouse-ingest-ops.json（原子写——先删目标再 move；任务ID优先、
 * 否则任务名忽略大小写 upsert）；status 只读评估（监控项 + 既有任务目录 DataCatalogService.tasks
 * 回退最近入仓时间 → 延迟定级 → 对照最近一轮历史判定新增/持续告警与异常恢复，不落盘）；
 * run 执行一轮入仓链路运维巡检并落盘 warehouse-ingest-ops-runs.json（环形保留 50 轮）；
 * Wave215：巡检告警通知中心——run 时把新增/持续/恢复事件化为通知落盘 warehouse-ingest-alerts.json（环形 100 条 + 已读时间戳）；持续告警 WARN 连续 3 轮自动升级 CRITICAL（escalated 标记）；
 * alerts 只读查询（type/level/limit + 未读计数）/ markRead 标记已读；
 * 巡检脚本 all_check.sh 0.85 段调用 status 播报摘要（不计入平台失败——与 0.8 段质量播报一致）。</p>
 *
 * @author DBDataSync
 * @version 2.2.1
 * @date 2027-01-02
 */
@Service("ingestOpsService")
public class IngestOpsService {

    private final Logger logger = LoggerFactory.getLogger(getClass());

    /** 入仓监控项落盘文件 */
    private static final File STORE = new File("/datasync/run-wave32/data/warehouse-ingest-ops.json");

    /** 入仓运维巡检历史落盘文件 */
    private static final File RUN_STORE = new File("/datasync/run-wave32/data/warehouse-ingest-ops-runs.json");

    /** Wave215：入仓告警通知记录落盘文件（站内通知箱——环形保留 200 条） */
    private static final File NOTIFY_STORE = new File("/datasync/run-wave32/data/warehouse-ingest-ops-notifications.json");

    @Resource
    private DataCatalogService dataCatalogService;

    /**
     * 保存入仓监控项（写，upsert by 任务ID优先 / 任务名忽略大小写）：
     * 任务名与任务ID至少一项；期望周期 1~1440 分钟（缺省 30）；enabled 缺省 true；
     * lastSuccessAt 支持 yyyy-MM-dd HH:mm:ss 或毫秒时间戳（空 = 未回填，评估时回退任务目录）。
     */
    public synchronized JSONObject save(Map<String, String> params) {
        Map<String, String> p = params == null ? new LinkedHashMap<String, String>() : params;
        String taskId = trimToNull(p.get("taskId"));
        String taskName = trimToNull(p.get("taskName"));
        String taskType = IngestOpsRegistry.normalizeType(p.get("taskType"));
        int intervalMinutes = IngestOpsRegistry.normalizeInterval(p.get("expectedIntervalMinutes"));
        boolean enabled = IngestOpsRegistry.normalizeEnabled(p.get("enabled"));
        String rawLast = trimToNull(p.get("lastSuccessAt"));
        Long lastSuccessAt = rawLast == null ? null : IngestOpsRegistry.parseTime(rawLast);
        if (rawLast != null && lastSuccessAt == null) {
            throw new IllegalArgumentException("最近成功入仓时间格式非法（支持 yyyy-MM-dd HH:mm:ss 或毫秒时间戳）: " + rawLast);
        }
        int[] thresholds = IngestOpsRegistry.normalizeThresholds(p.get("warnMinutes"), p.get("criticalMinutes"));
        String rawSnooze = trimToNull(p.get("snoozeUntil"));
        Long snoozeUntil = rawSnooze == null ? null : IngestOpsRegistry.parseTime(rawSnooze);
        if (rawSnooze != null && snoozeUntil == null) {
            throw new IllegalArgumentException("静默截止时间格式非法（支持 yyyy-MM-dd HH:mm:ss 或毫秒时间戳）: " + rawSnooze);
        }
        if (taskName == null && taskId != null) {
            JSONObject meta = taskIndex().get(taskId);
            if (meta != null) {
                taskName = trimToNull(meta.getString("name"));
            }
        }
        String error = IngestOpsRegistry.validateMonitor(taskName, taskId);
        if (!error.isEmpty()) {
            throw new IllegalArgumentException(error);
        }
        List<JSONObject> monitors = loadMonitors();
        JSONObject entry = null;
        String id = trimToNull(p.get("id"));
        if (id != null) {
            for (JSONObject m : monitors) {
                if (id.equals(m.getString("id"))) {
                    entry = m;
                    break;
                }
            }
        } else {
            for (JSONObject m : monitors) {
                boolean match;
                if (taskId != null) {
                    match = taskId.equals(trim(m.getString("taskId")));
                } else {
                    match = taskName.equalsIgnoreCase(trim(m.getString("taskName")));
                }
                if (match) {
                    entry = m;
                    break;
                }
            }
        }
        if (entry == null) {
            entry = new JSONObject();
            entry.put("id", UUID.randomUUID().toString());
            entry.put("createTime", System.currentTimeMillis());
            monitors.add(entry);
        }
        entry.put("taskId", taskId == null ? "" : taskId);
        entry.put("taskName", taskName == null ? "" : taskName);
        entry.put("taskType", taskType);
        entry.put("connectorId", trimOrEmpty(p.get("connectorId")));
        entry.put("targetTable", trimOrEmpty(p.get("targetTable")));
        entry.put("expectedIntervalMinutes", intervalMinutes);
        entry.put("lastSuccessAt", lastSuccessAt == null ? 0L : lastSuccessAt);
        entry.put("warnMinutes", thresholds == null ? 0 : thresholds[0]);
        entry.put("criticalMinutes", thresholds == null ? 0 : thresholds[1]);
        entry.put("snoozeUntil", snoozeUntil == null ? 0L : snoozeUntil);
        entry.put("enabled", enabled);
        entry.put("updateTime", System.currentTimeMillis());
        persistMonitors(monitors);
        return entry;
    }

    /**
     * 入仓监控项目录（只读）：keyword 可选过滤（任务名 / 任务ID / 目标表 / 连接器ID）+ 汇总。
     */
    public JSONObject list(Map<String, String> params) {
        String keyword = trimToNull(params == null ? null : params.get("keyword"));
        List<JSONObject> all = loadMonitors();
        List<JSONObject> matched = filterMonitors(all, keyword);
        int disabledCount = 0;
        for (JSONObject m : matched) {
            if (Boolean.FALSE.equals(m.get("enabled"))) {
                disabledCount++;
            }
        }
        JSONObject out = new JSONObject();
        out.put("total", matched.size());
        out.put("monitors", matched);
        out.put("enabledCount", matched.size() - disabledCount);
        out.put("disabledCount", disabledCount);
        out.put("taskTypes", IngestOpsRegistry.TASK_TYPES);
        return out;
    }

    /** 入仓监控项删除（写，by id） */
    public synchronized JSONObject remove(String id) {
        if (id == null || id.trim().isEmpty()) {
            throw new IllegalArgumentException("监控项 ID 不能为空");
        }
        List<JSONObject> monitors = loadMonitors();
        boolean removed = monitors.removeIf(m -> id.equals(m.getString("id")));
        if (!removed) {
            throw new IllegalArgumentException("监控项不存在: " + id);
        }
        persistMonitors(monitors);
        JSONObject out = new JSONObject();
        out.put("removed", id);
        out.put("total", monitors.size());
        return out;
    }

    /**
     * 入仓链路运维状态（只读）：监控项 + 任务目录（DataCatalogService.tasks 回退最近入仓时间）→
     * 延迟评估 → 对照最近一轮历史判定新增/持续告警与异常恢复；不落盘（巡检 0.85 段与页面
     * 「状态评估」共用）。
     */
    public JSONObject status(Map<String, String> params) {
        long now = System.currentTimeMillis();
        String keyword = trimToNull(params == null ? null : params.get("keyword"));
        List<JSONObject> matched = filterMonitors(loadMonitors(), keyword);
        Map<String, JSONObject> index = taskIndex();
        List<JSONObject> history = loadRuns();
        JSONObject previous = history.isEmpty() ? null : history.get(history.size() - 1);
        List<JSONObject> evaluations = IngestOpsRegistry.applyAlertContinuity(
                IngestOpsRegistry.evaluateAll(now, matched, index), previous, now);
        JSONObject summary = IngestOpsRegistry.summarize(evaluations);
        JSONObject alerts = IngestOpsRegistry.detectRecovery(previous, evaluations, now);
        int recoveredCount = alerts.getIntValue("recoveredCount");
        JSONObject planned = IngestOpsRegistry.planNotifications(evaluations, previous, now, history.size() + 1, null);
        JSONObject out = new JSONObject();
        out.put("now", now);
        out.put("monitors", matched);
        out.put("evaluations", evaluations);
        out.put("summary", summary);
        out.put("newAlerts", alerts.get("newAlerts"));
        out.put("ongoingAlerts", alerts.get("ongoingAlerts"));
        out.put("recoveries", alerts.get("recoveries"));
        out.put("recoveredCount", recoveredCount);
        out.put("newAlertCount", alerts.getIntValue("newAlertCount"));
        out.put("ongoingAlertCount", alerts.getIntValue("ongoingAlertCount"));
        out.put("plannedNotifications", planned.get("notifications"));
        out.put("plannedNotifyCount", planned.getIntValue("notifyCount"));
        out.put("plannedSuppressedCount", planned.getIntValue("suppressedCount"));
        out.put("cooldownRounds", planned.getIntValue("cooldownRounds"));
        out.put("notifySummaryLine", planned.getString("summaryLine"));
        out.put("historyTotal", history.size());
        out.put("latestRunAt", previous == null ? null : previous.get("runAt"));
        out.put("catalogTaskCount", index.size());
        out.put("summaryLine", IngestOpsRegistry.formatCheckLine(summary, recoveredCount, history.size()));
        return out;
    }

    /**
     * 执行一轮入仓链路运维巡检（写）：状态评估 → 告警/恢复判定（对照上一轮快照）→
     * 一轮快照落盘 warehouse-ingest-ops-runs.json（环形保留 50 轮）。
     */
    public synchronized JSONObject run() {
        long start = System.currentTimeMillis();
        List<JSONObject> monitors = loadMonitors();
        Map<String, JSONObject> index = taskIndex();
        List<JSONObject> history = loadRuns();
        JSONObject previous = history.isEmpty() ? null : history.get(history.size() - 1);
        int roundNo = history.size() + 1;
        List<JSONObject> evaluations = IngestOpsRegistry.applyAlertContinuity(
                IngestOpsRegistry.evaluateAll(start, monitors, index), previous, start);
        JSONObject summary = IngestOpsRegistry.summarize(evaluations);
        JSONObject alerts = IngestOpsRegistry.detectRecovery(previous, evaluations, start);
        int recoveredCount = alerts.getIntValue("recoveredCount");
        JSONObject planned = IngestOpsRegistry.planNotifications(evaluations, previous, start, roundNo, null);
        List<JSONObject> notifications = new ArrayList<>();
        JSONArray plannedArr = planned.getJSONArray("notifications");
        if (plannedArr != null) {
            for (int i = 0; i < plannedArr.size(); i++) {
                notifications.add(plannedArr.getJSONObject(i));
            }
        }
        // Wave215 增值：持续告警升级——ONGOING 且 WARN 连续轮数达阈值（3）自动升级 CRITICAL（escalated 标记）
        IngestAlertRegistry.escalateOngoingNotifications(notifications);
        if (!notifications.isEmpty()) {
            List<JSONObject> mergedNotifications = IngestOpsRegistry.mergeNotifications(
                    loadNotifications(), notifications, IngestOpsRegistry.MAX_NOTIFICATIONS);
            persistNotifications(mergedNotifications);
        }
        JSONObject round = new JSONObject();
        round.put("runId", UUID.randomUUID().toString());
        round.put("runAt", start);
        round.put("roundNo", roundNo);
        round.put("evaluations", evaluations);
        round.put("summary", summary);
        round.put("newAlerts", alerts.get("newAlerts"));
        round.put("ongoingAlerts", alerts.get("ongoingAlerts"));
        round.put("recoveries", alerts.get("recoveries"));
        round.put("recoveredCount", recoveredCount);
        round.put("newAlertCount", alerts.getIntValue("newAlertCount"));
        round.put("ongoingAlertCount", alerts.getIntValue("ongoingAlertCount"));
        round.put("notifications", notifications);
        round.put("notifyCount", notifications.size());
        round.put("suppressedCount", planned.getIntValue("suppressedCount"));
        round.put("notifySummaryLine", planned.getString("summaryLine"));
        round.put("summaryLine", IngestOpsRegistry.formatCheckLine(summary, recoveredCount, roundNo));
        round.put("durationMs", System.currentTimeMillis() - start);
        List<JSONObject> merged = IngestOpsRegistry.mergeHistory(history, round, IngestOpsRegistry.MAX_HISTORY);
        persistRuns(merged);
        return round;
    }

    /**
     * 入仓运维巡检历史（只读）：新 → 旧；taskName 可选过滤（忽略大小写）；limit 缺省 20 / 上限 50。
     */
    public JSONObject history(Map<String, String> params) {
        String taskName = trimToNull(params == null ? null : params.get("taskName"));
        Integer limit = parseInt(params == null ? null : params.get("limit"));
        List<JSONObject> all = loadRuns();
        List<JSONObject> runs = IngestOpsRegistry.filterHistory(all, taskName, limit);
        JSONObject out = new JSONObject();
        out.put("total", IngestOpsRegistry.countHistory(all));
        out.put("runs", runs);
        out.put("latest", all.isEmpty() ? null : all.get(all.size() - 1));
        Long notifyReadAt = loadNotifyReadAt();
        out.put("unread", IngestAlertRegistry.unreadCount(all, notifyReadAt));
        out.put("lastReadAt", notifyReadAt);
        return out;
    }

    /**
     * 标记全部通知已读（写——Wave215 增值：通知箱未读管理）：lastReadAt = 当前时间戳写入
     * 通知箱落盘文件（notifications 数组 + lastReadAt 双键）；返回新未读计数。
     */
    public synchronized JSONObject markRead() {
        long now = System.currentTimeMillis();
        List<JSONObject> all = loadNotifications();
        persistNotificationsWithReadAt(all, Long.valueOf(now));
        JSONObject out = new JSONObject();
        out.put("lastReadAt", now);
        out.put("unread", IngestAlertRegistry.unreadCount(all, Long.valueOf(now)));
        out.put("total", all.size());
        return out;
    }

    /**
     * Wave215：入仓告警通知记录（只读）：新 → 旧；type 可选过滤（NEW_ALERT / ONGOING_ALERT / RECOVERY /
     * ALL 或空=全部，忽略大小写）；limit 缺省 20 / 上限 100；附类型计数汇总与最新一条。
     */
    public JSONObject notifications(Map<String, String> params) {
        String type = trimToNull(params == null ? null : params.get("type"));
        Integer limit = parseInt(params == null ? null : params.get("limit"));
        List<JSONObject> all = loadNotifications();
        List<JSONObject> list = IngestOpsRegistry.filterNotifications(all, type, limit);
        int newAlert = 0;
        int ongoing = 0;
        int recovery = 0;
        for (JSONObject n : all) {
            if (n == null) {
                continue;
            }
            String t = trim(n.getString("type"));
            if (IngestOpsRegistry.NOTIFY_NEW_ALERT.equals(t)) {
                newAlert++;
            } else if (IngestOpsRegistry.NOTIFY_ONGOING_ALERT.equals(t)) {
                ongoing++;
            } else if (IngestOpsRegistry.NOTIFY_RECOVERY.equals(t)) {
                recovery++;
            }
        }
        JSONObject counts = new JSONObject();
        counts.put("newAlert", newAlert);
        counts.put("ongoingAlert", ongoing);
        counts.put("recovery", recovery);
        JSONObject out = new JSONObject();
        out.put("total", IngestOpsRegistry.countNotifications(all));
        out.put("notifications", list);
        out.put("counts", counts);
        out.put("latest", all.isEmpty() ? null : all.get(all.size() - 1));
        return out;
    }

    /** 任务目录索引（DataCatalogService.tasks——id → 任务条目；异常回退空 map） */
    private Map<String, JSONObject> taskIndex() {
        Map<String, JSONObject> index = new LinkedHashMap<>();
        try {
            List<JSONObject> tasks = dataCatalogService.tasks();
            if (tasks != null) {
                for (JSONObject t : tasks) {
                    if (t == null) {
                        continue;
                    }
                    String id = trimToNull(t.getString("id"));
                    if (id != null) {
                        index.put(id, t);
                    }
                }
            }
        } catch (Exception e) {
            logger.warn("入仓任务目录读取失败（回退空）: {}", e.getMessage());
        }
        return index;
    }

    private List<JSONObject> filterMonitors(List<JSONObject> all, String keyword) {
        List<JSONObject> matched = new ArrayList<>();
        String lower = keyword == null ? "" : keyword.toLowerCase(Locale.ROOT);
        for (JSONObject m : all) {
            if (!lower.isEmpty()) {
                String blob = (trim(m.getString("taskName")) + " " + trim(m.getString("taskId")) + " "
                        + trim(m.getString("targetTable")) + " " + trim(m.getString("connectorId")))
                        .toLowerCase(Locale.ROOT);
                if (!blob.contains(lower)) {
                    continue;
                }
            }
            matched.add(m);
        }
        return matched;
    }

    /** 读监控项（空文件容错） */
    private List<JSONObject> loadMonitors() {
        return loadList(STORE, "monitors");
    }

    /** 读巡检历史（空文件容错） */
    private List<JSONObject> loadRuns() {
        return loadList(RUN_STORE, "runs");
    }

    /** Wave215：读通知记录（空文件容错） */
    private List<JSONObject> loadNotifications() {
        return loadList(NOTIFY_STORE, "notifications");
    }

    private List<JSONObject> loadList(File store, String arrayKey) {
        try {
            if (!store.exists() || store.length() == 0) {
                return new ArrayList<>();
            }
            JSONObject root = JSON.parseObject(FileUtils.readFileToString(store, StandardCharsets.UTF_8));
            JSONArray arr = root == null ? null : root.getJSONArray(arrayKey);
            List<JSONObject> out = new ArrayList<>();
            if (arr != null) {
                for (int i = 0; i < arr.size(); i++) {
                    out.add(arr.getJSONObject(i));
                }
            }
            return out;
        } catch (Exception e) {
            logger.warn("入仓运维数据读取失败（回退空）: {}", e.getMessage());
            return new ArrayList<>();
        }
    }

    private void persistMonitors(List<JSONObject> monitors) {
        persistList(STORE, "monitors", monitors, "入仓监控项保存失败");
    }

    private void persistRuns(List<JSONObject> runs) {
        persistList(RUN_STORE, "runs", runs, "入仓运维巡检历史保存失败");
    }

    /** Wave215：通知记录落盘（原子写——先删目标再 move） */
    private void persistNotifications(List<JSONObject> notifications) {
        persistList(NOTIFY_STORE, "notifications", notifications, "入仓告警通知记录保存失败");
    }

    /** 读通知箱已读时间戳（无文件/无值为 null——Wave215 增值） */
    private Long loadNotifyReadAt() {
        try {
            if (!NOTIFY_STORE.exists() || NOTIFY_STORE.length() == 0) {
                return null;
            }
            JSONObject root = JSON.parseObject(FileUtils.readFileToString(NOTIFY_STORE, StandardCharsets.UTF_8));
            Object raw = root == null ? null : root.get("lastReadAt");
            if (raw == null) {
                return null;
            }
            return Long.valueOf(String.valueOf(raw).trim());
        } catch (Exception e) {
            logger.warn("通知箱已读时间戳读取失败（回退未读）: {}", e.getMessage());
            return null;
        }
    }

    /** 通知箱落盘（notifications 数组 + lastReadAt 双键——Wave215 增值未读管理） */
    private void persistNotificationsWithReadAt(List<JSONObject> notifications, Long lastReadAt) {
        try {
            NOTIFY_STORE.getParentFile().mkdirs();
            JSONObject root = new JSONObject();
            root.put("notifications", notifications);
            root.put("lastReadAt", lastReadAt);
            File tmp = new File(NOTIFY_STORE.getAbsolutePath() + ".tmp");
            FileUtils.writeStringToFile(tmp, root.toJSONString(), StandardCharsets.UTF_8);
            if (NOTIFY_STORE.exists()) {
                FileUtils.deleteQuietly(NOTIFY_STORE);
            }
            FileUtils.moveFile(tmp, NOTIFY_STORE);
        } catch (Exception e) {
            logger.warn("通知箱保存失败: {}", e.getMessage());
        }
    }

    /** 持久化（原子写——先删目标再 move，模式与 Wave209/210/213 落盘一致） */
    private void persistList(File store, String arrayKey, List<JSONObject> list, String errorPrefix) {
        try {
            store.getParentFile().mkdirs();
            JSONObject root = new JSONObject();
            root.put(arrayKey, list);
            File tmp = new File(store.getAbsolutePath() + ".tmp");
            FileUtils.writeStringToFile(tmp, root.toJSONString(), StandardCharsets.UTF_8);
            if (store.exists()) {
                FileUtils.deleteQuietly(store);
            }
            FileUtils.moveFile(tmp, store);
        } catch (Exception e) {
            throw new IllegalArgumentException(errorPrefix + ": " + e.getMessage());
        }
    }

    private static Integer parseInt(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return null;
        }
        try {
            return Integer.parseInt(raw.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String trimToNull(String raw) {
        if (raw == null) {
            return null;
        }
        String t = raw.trim();
        return t.isEmpty() ? null : t;
    }

    private static String trimOrEmpty(String raw) {
        return raw == null ? "" : raw.trim();
    }

    private static String trim(String raw) {
        return raw == null ? "" : raw.trim();
    }
}
