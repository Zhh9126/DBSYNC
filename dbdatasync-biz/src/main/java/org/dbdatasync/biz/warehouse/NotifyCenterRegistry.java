package org.dbdatasync.biz.warehouse;

import com.alibaba.fastjson2.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * 数仓统一通知中心（纯函数——Wave228：通知渠道收敛，质量/追踪/入仓三源通知一体化聚合）。
 *
 * <p>三源通知箱（入仓告警 warehouse-ingest-ops-notifications.json · 表数据追踪
 * warehouse-tracker-notify.json · 质量告警 warehouse-quality-notify.json）→ 统一通知条目
 * （source / sourceText / type / typeText / level / taskName / message / notifyAt / channel /
 * deliveryStatus / read）→ 合并倒序 → 来源/级别/仅未读过滤 → 截断 → 三源统计与播报行。</p>
 *
 * <p>未读口径与 IngestAlertRegistry.unreadCount 一致：通知时间（notifyAt 优先，回退 occurredAt）
 * 晚于已读时间戳（lastReadAt 为 null 视为全部未读；无时间戳视为已读）。</p>
 *
 * @author DBDataSync
 * @version 2.2.2
 * @date 2027-01-02
 */
public final class NotifyCenterRegistry {

    private NotifyCenterRegistry() {
    }

    /** 来源：入仓告警 */
    public static final String SOURCE_INGEST = "INGEST";
    /** 来源：表数据追踪 */
    public static final String SOURCE_TRACKER = "TRACKER";
    /** 来源：质量告警 */
    public static final String SOURCE_QUALITY = "QUALITY";
    /** 来源：全部（查询过滤通配） */
    public static final String SOURCE_ALL = "ALL";
    /** 三源列表（播报顺序） */
    public static final List<String> SOURCES = Collections.unmodifiableList(
            Arrays.asList(SOURCE_INGEST, SOURCE_TRACKER, SOURCE_QUALITY));

    /** 级别：全部（查询过滤通配） */
    public static final String LEVEL_ALL = "ALL";
    /** 级别列表（播报顺序） */
    public static final List<String> LEVELS = Collections.unmodifiableList(
            Arrays.asList("CRITICAL", "WARN", "INFO"));

    /** 缺省条数上限 */
    public static final int DEFAULT_LIMIT = 20;
    /** 最大条数上限 */
    public static final int MAX_LIMIT = 200;

    /**
     * 来源过滤归一（纯函数，可单测）：空 / ALL → ALL；INGEST / TRACKER / QUALITY（忽略大小写）；
     * 其余拒绝（中文提示）。
     */
    public static String normalizeSource(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return SOURCE_ALL;
        }
        String v = raw.trim().toUpperCase(Locale.ROOT);
        if (SOURCE_ALL.equals(v)) {
            return SOURCE_ALL;
        }
        if (SOURCE_INGEST.equals(v)) {
            return SOURCE_INGEST;
        }
        if (SOURCE_TRACKER.equals(v)) {
            return SOURCE_TRACKER;
        }
        if (SOURCE_QUALITY.equals(v)) {
            return SOURCE_QUALITY;
        }
        throw new IllegalArgumentException("不支持的来源过滤: " + raw + "（可选 ALL / INGEST / TRACKER / QUALITY）");
    }

    /**
     * 级别过滤归一（纯函数，可单测）：空 / ALL → ALL；CRITICAL / WARN / INFO（忽略大小写）；其余拒绝。
     */
    public static String normalizeLevel(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return LEVEL_ALL;
        }
        String v = raw.trim().toUpperCase(Locale.ROOT);
        if (LEVEL_ALL.equals(v)) {
            return LEVEL_ALL;
        }
        if (LEVELS.contains(v)) {
            return v;
        }
        throw new IllegalArgumentException("不支持的级别过滤: " + raw + "（可选 ALL / CRITICAL / WARN / INFO）");
    }

    /**
     * 条数上限归一（纯函数，可单测）：空 → 缺省 20；非正整数拒绝；超过 200 夹取 200。
     */
    public static int normalizeLimit(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return DEFAULT_LIMIT;
        }
        int v;
        try {
            v = Integer.parseInt(raw.trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("limit 必须为正整数: " + raw);
        }
        if (v <= 0) {
            throw new IllegalArgumentException("limit 必须为正整数: " + raw);
        }
        return Math.min(v, MAX_LIMIT);
    }

    /**
     * 仅未读开关归一（纯函数，可单测）：空 → false；true/1/on/yes → true；false/0/off/no → false；其余拒绝。
     */
    public static boolean normalizeOnlyUnread(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return false;
        }
        String v = raw.trim().toLowerCase(Locale.ROOT);
        if ("true".equals(v) || "1".equals(v) || "on".equals(v) || "yes".equals(v)) {
            return true;
        }
        if ("false".equals(v) || "0".equals(v) || "off".equals(v) || "no".equals(v)) {
            return false;
        }
        throw new IllegalArgumentException("onlyUnread 仅支持 true / false: " + raw);
    }

    /** 来源中文（播报与展示用） */
    public static String sourceText(String source) {
        if (SOURCE_INGEST.equals(source)) {
            return "入仓告警";
        }
        if (SOURCE_TRACKER.equals(source)) {
            return "表数据追踪";
        }
        if (SOURCE_QUALITY.equals(source)) {
            return "质量告警";
        }
        return safeText(source);
    }

    /** 通知类型中文标签（按来源区分语义） */
    public static String typeText(String source, String type) {
        String t = safeText(type);
        if (SOURCE_INGEST.equals(source)) {
            if ("NEW_ALERT".equals(t)) {
                return "新增告警";
            }
            if ("ONGOING_ALERT".equals(t)) {
                return "持续告警";
            }
            if ("RECOVERY".equals(t)) {
                return "告警恢复";
            }
            return t;
        }
        if (SOURCE_TRACKER.equals(source)) {
            if ("DATA_CHANGE".equals(t)) {
                return "重大变更";
            }
            if ("CHANGE_SETTLED".equals(t)) {
                return "变化消退";
            }
            return t;
        }
        if (SOURCE_QUALITY.equals(source)) {
            if ("PASS_RATE_LOW".equals(t)) {
                return "通过率低";
            }
            if ("CONSECUTIVE_FAIL".equals(t)) {
                return "连续失败";
            }
            if ("CONDITION_FAILED".equals(t)) {
                return "条件失败";
            }
            if ("CONDITION_RECOVERED".equals(t)) {
                return "条件恢复";
            }
            return t;
        }
        return t;
    }

    /** 通知时间提取（notifyAt 优先，回退 occurredAt；均无 → null） */
    public static Long notifyTimeOf(JSONObject notification) {
        if (notification == null) {
            return null;
        }
        Long at = parseLongValue(notification.get("notifyAt"));
        if (at == null) {
            at = parseLongValue(notification.get("occurredAt"));
        }
        return at;
    }

    /**
     * 未读判定（纯函数，可单测）：通知时间晚于已读时间戳（lastReadAt 为 null 视为全部未读；
     * 无时间戳视为已读——与 IngestAlertRegistry.unreadCount 同口径）。
     */
    public static boolean isUnread(JSONObject notification, Long lastReadAt) {
        Long at = notifyTimeOf(notification);
        if (at == null) {
            return false;
        }
        long readAt = lastReadAt == null ? 0L : lastReadAt.longValue();
        return at.longValue() > readAt;
    }

    /**
     * 统一通知条目构造（纯函数，可单测）：三源通知 → 统一条目。
     *
     * 质量告警源 type 取 qualityType（原始 type 恒为 QUALITY_ALERT 无区分度，空则回退 type）；
     * source 不得为 ALL；通知为空返回 null。
     */
    public static JSONObject buildItem(String source, JSONObject notification, Long lastReadAt) {
        String src = normalizeSource(source);
        if (SOURCE_ALL.equals(src)) {
            throw new IllegalArgumentException("来源不能为 ALL: " + source);
        }
        if (notification == null) {
            return null;
        }
        String type = safeText(notification.getString("type"));
        if (SOURCE_QUALITY.equals(src)) {
            String qt = safeText(notification.getString("qualityType"));
            if (!qt.isEmpty()) {
                type = qt;
            }
        }
        Long at = notifyTimeOf(notification);
        JSONObject item = new JSONObject();
        item.put("source", src);
        item.put("sourceText", sourceText(src));
        item.put("id", safeText(notification.getString("id")));
        item.put("type", type);
        item.put("typeText", typeText(src, type));
        item.put("level", safeText(notification.getString("level")));
        item.put("taskName", safeText(notification.getString("taskName")));
        item.put("message", safeText(notification.getString("message")));
        item.put("notifyAt", at == null ? Long.valueOf(0L) : at);
        item.put("roundNo", notification.getIntValue("roundNo"));
        item.put("channel", safeText(notification.getString("channel")));
        item.put("deliveryStatus", safeText(notification.getString("deliveryStatus")));
        item.put("read", Boolean.valueOf(!isUnread(notification, lastReadAt)));
        return item;
    }

    /**
     * 单源通知收集（纯函数，可单测）：通知列表 + 已读时间戳 → 统一条目列表（跳过 null 条目）。
     */
    public static List<JSONObject> collect(String source, List<JSONObject> notifications, Long lastReadAt) {
        List<JSONObject> out = new ArrayList<>();
        if (notifications == null) {
            return out;
        }
        for (JSONObject n : notifications) {
            if (n == null) {
                continue;
            }
            out.add(buildItem(source, n, lastReadAt));
        }
        return out;
    }

    /**
     * 合并倒序（纯函数，可单测）：三源条目合并 → notifyAt 倒序（新 → 旧）；同时间稳定保持输入顺序。
     */
    public static List<JSONObject> mergeFeed(List<JSONObject> items) {
        List<JSONObject> out = new ArrayList<>();
        if (items != null) {
            for (JSONObject it : items) {
                if (it != null) {
                    out.add(it);
                }
            }
        }
        Collections.sort(out, new Comparator<JSONObject>() {
            @Override
            public int compare(JSONObject a, JSONObject b) {
                return Long.compare(b.getLongValue("notifyAt"), a.getLongValue("notifyAt"));
            }
        });
        return out;
    }

    /**
     * 通知流过滤（纯函数，可单测）：来源（ALL 通配）+ 级别（ALL 通配）+ 仅未读，保序。
     */
    public static List<JSONObject> filterFeed(List<JSONObject> items, String source, String level, boolean onlyUnread) {
        List<JSONObject> out = new ArrayList<>();
        if (items == null) {
            return out;
        }
        String src = source == null || source.trim().isEmpty() ? SOURCE_ALL : source.trim().toUpperCase(Locale.ROOT);
        String lv = level == null || level.trim().isEmpty() ? LEVEL_ALL : level.trim().toUpperCase(Locale.ROOT);
        for (JSONObject it : items) {
            if (it == null) {
                continue;
            }
            if (!SOURCE_ALL.equals(src) && !src.equals(safeText(it.getString("source")))) {
                continue;
            }
            if (!LEVEL_ALL.equals(lv) && !lv.equalsIgnoreCase(safeText(it.getString("level")))) {
                continue;
            }
            if (onlyUnread && it.getBooleanValue("read")) {
                continue;
            }
            out.add(it);
        }
        return out;
    }

    /** 条数截断（纯函数，可单测）：limit <= 0 用缺省 20；超过返回上限原样截断 */
    public static List<JSONObject> limitFeed(List<JSONObject> items, int limit) {
        List<JSONObject> out = new ArrayList<>();
        if (items == null) {
            return out;
        }
        int keep = limit <= 0 ? DEFAULT_LIMIT : limit;
        for (int i = 0; i < items.size() && out.size() < keep; i++) {
            out.add(items.get(i));
        }
        return out;
    }

    /**
     * 单源统计（纯函数，可单测）：total / unread / latestAt（最近通知时间——无 → 0）。
     */
    public static JSONObject summarizeSource(List<JSONObject> notifications, Long lastReadAt) {
        int total = 0;
        int unread = 0;
        long latest = 0L;
        if (notifications != null) {
            for (JSONObject n : notifications) {
                if (n == null) {
                    continue;
                }
                total++;
                if (isUnread(n, lastReadAt)) {
                    unread++;
                }
                Long at = notifyTimeOf(n);
                if (at != null && at.longValue() > latest) {
                    latest = at.longValue();
                }
            }
        }
        JSONObject out = new JSONObject();
        out.put("total", Integer.valueOf(total));
        out.put("unread", Integer.valueOf(unread));
        out.put("latestAt", Long.valueOf(latest));
        return out;
    }

    /**
     * 三源总览统计（纯函数，可单测）：total / unread / latestAt / sources（各源 total·unread·latestAt）/
     * byLevel（CRITICAL · WARN · INFO 计数，其余级别计入 other）。
     */
    public static JSONObject summarize(List<JSONObject> ingest, Long ingestReadAt,
                                       List<JSONObject> tracker, Long trackerReadAt,
                                       List<JSONObject> quality, Long qualityReadAt) {
        JSONObject srcIngest = summarizeSource(ingest, ingestReadAt);
        JSONObject srcTracker = summarizeSource(tracker, trackerReadAt);
        JSONObject srcQuality = summarizeSource(quality, qualityReadAt);
        JSONObject sources = new JSONObject();
        sources.put(SOURCE_INGEST, srcIngest);
        sources.put(SOURCE_TRACKER, srcTracker);
        sources.put(SOURCE_QUALITY, srcQuality);
        JSONObject byLevel = new JSONObject();
        for (String lv : LEVELS) {
            byLevel.put(lv, Integer.valueOf(0));
        }
        int other = 0;
        other += countLevels(ingest, byLevel);
        other += countLevels(tracker, byLevel);
        other += countLevels(quality, byLevel);
        byLevel.put("OTHER", Integer.valueOf(other));
        int total = srcIngest.getIntValue("total") + srcTracker.getIntValue("total") + srcQuality.getIntValue("total");
        int unread = srcIngest.getIntValue("unread") + srcTracker.getIntValue("unread") + srcQuality.getIntValue("unread");
        long latest = Math.max(srcIngest.getLongValue("latestAt"),
                Math.max(srcTracker.getLongValue("latestAt"), srcQuality.getLongValue("latestAt")));
        JSONObject out = new JSONObject();
        out.put("total", Integer.valueOf(total));
        out.put("unread", Integer.valueOf(unread));
        out.put("latestAt", Long.valueOf(latest));
        out.put("sources", sources);
        out.put("byLevel", byLevel);
        return out;
    }

    /**
     * 通知中心播报行（纯函数，可单测）：
     * 「通知中心 合计 13 条（未读 9）· 入仓告警 5（未读 1）· 表数据追踪 2（未读 0）· 质量告警 6（未读 8）· 最近 01-02 09:15」；
     * 合计 0 → 「通知中心 尚无通知」。
     */
    public static String formatCenterLine(JSONObject summary) {
        if (summary == null || summary.getIntValue("total") <= 0) {
            return "通知中心 尚无通知";
        }
        JSONObject sources = summary.getJSONObject("sources");
        StringBuilder sb = new StringBuilder();
        sb.append("通知中心 合计 ").append(summary.getIntValue("total")).append(" 条（未读 ")
                .append(summary.getIntValue("unread")).append("）");
        for (String src : SOURCES) {
            JSONObject s = sources == null ? null : sources.getJSONObject(src);
            int total = s == null ? 0 : s.getIntValue("total");
            int unread = s == null ? 0 : s.getIntValue("unread");
            sb.append(" · ").append(sourceText(src)).append(' ').append(total)
                    .append("（未读 ").append(unread).append("）");
        }
        sb.append(" · 最近 ").append(TrackerRegistry.formatPollTime(summary.getLongValue("latestAt")));
        return sb.toString();
    }

    /**
     * 全部标记已读播报行（纯函数，可单测）：
     * 「通知中心已全部标记已读 · 入仓告警 0/5 · 表数据追踪 0/2 · 质量告警 0/6」（未读/总数）。
     */
    public static String formatMarkAllLine(int ingestTotal, int ingestUnread,
                                           int trackerTotal, int trackerUnread,
                                           int qualityTotal, int qualityUnread) {
        return "通知中心已全部标记已读 · 入仓告警 " + ingestUnread + "/" + ingestTotal
                + " · 表数据追踪 " + trackerUnread + "/" + trackerTotal
                + " · 质量告警 " + qualityUnread + "/" + qualityTotal;
    }

    /** 级别计数（原地累加 byLevel；返回非 CRITICAL/WARN/INFO 的条目数） */
    private static int countLevels(List<JSONObject> notifications, JSONObject byLevel) {
        int other = 0;
        if (notifications == null) {
            return other;
        }
        for (JSONObject n : notifications) {
            if (n == null) {
                continue;
            }
            String lv = safeText(n.getString("level")).toUpperCase(Locale.ROOT);
            if (LEVELS.contains(lv)) {
                byLevel.put(lv, Integer.valueOf(byLevel.getIntValue(lv) + 1));
            } else {
                other++;
            }
        }
        return other;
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
