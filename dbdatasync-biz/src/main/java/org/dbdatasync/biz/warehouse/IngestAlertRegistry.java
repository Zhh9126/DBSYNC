package org.dbdatasync.biz.warehouse;

import com.alibaba.fastjson2.JSONObject;

import java.util.List;

/**
 * 入仓链路告警增值能力（纯函数——Wave215 增值，挂通知体系 IngestOpsRegistry.planNotifications）：
 *
 * ① 持续告警分级升级——ONGOING 告警 WARN 连续告警轮数达到阈值自动升级 CRITICAL（escalated 标记）；
 *    升级仅作用于通知与展示，不改评估层真实定级（delayLevel 保留原始判定）；
 * ② 通知箱未读管理——notifyAt 晚于已读时间戳的通知计数（供 /notifications unread 与 mark-read 使用）。
 *
 * 通知主体（类型三分 / 冷却 / 静默 / 自定义阈值 / 通知箱环形 200 条）由 IngestOpsRegistry 承担。
 */
public final class IngestAlertRegistry {

    private IngestAlertRegistry() {
    }

    /** 持续告警升级阈值（连续告警轮数达到即 WARN 升级 CRITICAL） */
    public static final int ESCALATION_ROUNDS = 3;

    /**
     * 持续告警升级判定（纯函数，可单测）：WARN 且连续告警轮数达到阈值 → 升级 CRITICAL。
     *
     * 返回输出键：level（升级后级别）/ escalated（是否升级）/ ongoingRounds（连续轮数）。
     */
    public static JSONObject escalateLevel(String level, int ongoingRounds) {
        String cur = level == null ? "" : level.trim();
        boolean escalated = IngestOpsRegistry.LEVEL_WARN.equals(cur) && ongoingRounds >= ESCALATION_ROUNDS;
        String outLevel = escalated ? IngestOpsRegistry.LEVEL_CRITICAL : cur;
        JSONObject out = new JSONObject();
        out.put("level", outLevel);
        out.put("escalated", escalated);
        out.put("ongoingRounds", Math.max(ongoingRounds, 0));
        return out;
    }

    /**
     * 通知条目批量升级（纯函数，可单测）：对 type 为 ONGOING_ALERT 且 level 为 WARN 且
     * consecutiveAlertRounds 达到阈值的通知条目——level 升级 CRITICAL + escalated 标记 +
     * message 追加升级说明（原地修改条目，返回升级条数）。
     *
     * 落盘前由 IngestOpsService.run 调用——升级结果持久化进通知箱。
     */
    public static int escalateOngoingNotifications(List<JSONObject> notifications) {
        if (notifications == null || notifications.isEmpty()) {
            return 0;
        }
        int escalatedCount = 0;
        for (JSONObject n : notifications) {
            if (n == null) {
                continue;
            }
            String type = safeText(n.getString("type"));
            if (!IngestOpsRegistry.NOTIFY_ONGOING_ALERT.equals(type)) {
                continue;
            }
            String level = safeText(n.getString("level"));
            if (!IngestOpsRegistry.LEVEL_WARN.equals(level)) {
                continue;
            }
            int rounds = n.getIntValue("consecutiveAlertRounds");
            if (rounds < ESCALATION_ROUNDS) {
                continue;
            }
            n.put("level", IngestOpsRegistry.LEVEL_CRITICAL);
            n.put("escalated", true);
            String message = safeText(n.getString("message"));
            n.put("message", message.isEmpty()
                    ? "持续告警第 " + rounds + " 轮，已升级 CRITICAL"
                    : message + "（第 " + rounds + " 轮已升级 CRITICAL）");
            escalatedCount++;
        }
        return escalatedCount;
    }

    /**
     * 通知未读计数（纯函数，可单测）：时间键（notifyAt 优先，兼容 occurredAt）晚于已读时间戳的条数；
     * lastReadAt 为 null 视为全部未读。
     */
    public static int unreadCount(List<JSONObject> notifications, Long lastReadAt) {
        if (notifications == null || notifications.isEmpty()) {
            return 0;
        }
        long readAt = lastReadAt == null ? 0L : lastReadAt.longValue();
        int count = 0;
        for (JSONObject n : notifications) {
            if (n == null) {
                continue;
            }
            Long at = parseLongValue(n.get("notifyAt"));
            if (at == null) {
                at = parseLongValue(n.get("occurredAt"));
            }
            if (at != null && at.longValue() > readAt) {
                count++;
            }
        }
        return count;
    }

    /** 安全取文本（null → 空串 + 去首尾空白） */
    private static String safeText(String raw) {
        return raw == null ? "" : raw.trim();
    }

    /** 宽松长整型解析（null / 非数值 → null） */
    private static Long parseLongValue(Object raw) {
        if (raw == null) {
            return null;
        }
        try {
            return Long.valueOf(String.valueOf(raw).trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
