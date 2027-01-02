package org.dbdatasync.biz.warehouse;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 通知中心一体化聚合（纯函数——Wave228，通知渠道收敛第一步：聚合视图不动存量）。
 *
 * <p>聚合三源通知（各源独立通知箱保持不动）：追踪变更通知（warehouse-tracker-notify.json）/
 * 质量告警通知（warehouse-quality-notify.json）/ 入仓运维告警通知箱（warehouse-ingest-ops-notifications.json）
 * → 统一新 → 旧列表（每条附 source 标记）+ 分源计数 + 分源未读（各箱 lastReadAt 分别对照——
 * 未读计数复用 IngestAlertRegistry.unreadCount）。IO 由 NotifyHubService 承担。</p>
 *
 * @author DBDataSync
 * @version 2.2.1
 * @date 2027-01-02
 */
public final class NotifyHubRegistry {

    private NotifyHubRegistry() {
    }

    /** 通知源：追踪变更（Wave220 体系） */
    public static final String SOURCE_TRACKER = "TRACKER";
    /** 通知源：质量告警（Wave227 体系） */
    public static final String SOURCE_QUALITY = "QUALITY";
    /** 通知源：入仓运维告警（Wave215/216 通知箱） */
    public static final String SOURCE_INGEST = "INGEST";

    /** 聚合缺省返回条数 */
    public static final int DEFAULT_LIMIT = 30;

    /** 聚合返回上限 */
    public static final int MAX_LIMIT = 100;

    /**
     * 单源聚合输入构造（纯函数）：源标记 + 通知列表（新 → 旧）+ 该源已读时间戳（null 全未读）。
     */
    public static JSONObject sourceOf(String source, List<JSONObject> notifications, Long lastReadAt) {
        JSONObject s = new JSONObject();
        s.put("source", source == null ? "" : source.trim());
        s.put("notifications", notifications == null ? new ArrayList<JSONObject>() : notifications);
        s.put("lastReadAt", lastReadAt);
        return s;
    }

    /**
     * 多源聚合（纯函数，可单测）：各源通知合并为统一新 → 旧列表（按 notifyAt 降序稳定归并），
     * 每条附 source 标记（不修改原条目——浅拷贝补 source 字段）；limit 截断（缺省 30 · 上限 100）。
     *
     * 输出：notifications / total（聚合前总数）/ returned / unread（分源未读之和）/
     * bySource（各源 total/unread 计数）+ summaryLine 播报行。
     */
    public static JSONObject aggregate(List<JSONObject> sources, Integer limit) {
        List<JSONObject> all = new ArrayList<>();
        int total = 0;
        int unreadTotal = 0;
        JSONObject bySource = new JSONObject();
        if (sources != null) {
            for (JSONObject src : sources) {
                if (src == null) {
                    continue;
                }
                String source = safeText(src.getString("source"));
                List<JSONObject> notifications = (List<JSONObject>) src.get("notifications");
                if (notifications == null) {
                    JSONArray arr = src.getJSONArray("notifications");
                    notifications = new ArrayList<>();
                    if (arr != null) {
                        for (int i = 0; i < arr.size(); i++) {
                            notifications.add(arr.getJSONObject(i));
                        }
                    }
                }
                Long lastReadAt = parseLong(src.get("lastReadAt"));
                int srcUnread = IngestAlertRegistry.unreadCount(notifications, lastReadAt);
                unreadTotal += srcUnread;
                total += notifications == null ? 0 : notifications.size();
                for (JSONObject n : notifications == null ? new ArrayList<JSONObject>() : notifications) {
                    if (n == null) {
                        continue;
                    }
                    // 浅拷贝补 source 标记（不改动存量通知条目）
                    JSONObject copy = new JSONObject();
                    copy.putAll(n);
                    copy.put("source", source);
                    all.add(copy);
                }
                JSONObject stat = new JSONObject();
                stat.put("total", notifications == null ? 0 : notifications.size());
                stat.put("unread", srcUnread);
                bySource.put(source, stat);
            }
        }
        // 新 → 旧归并排序（notifyAt 缺省 0——稳定排序保序）
        all.sort((a, b) -> Long.compare(b.getLongValue("notifyAt"), a.getLongValue("notifyAt")));
        int lim = limit == null ? DEFAULT_LIMIT : Math.max(Math.min(limit.intValue(), MAX_LIMIT), 1);
        List<JSONObject> shown = all.size() > lim ? new ArrayList<>(all.subList(0, lim)) : all;
        JSONObject out = new JSONObject();
        out.put("notifications", shown);
        out.put("total", total);
        out.put("returned", shown.size());
        out.put("unread", unreadTotal);
        out.put("bySource", bySource);
        out.put("summaryLine", formatLine(out));
        return out;
    }

    /**
     * 聚合播报行（纯函数，可单测）：
     * 「通知中心 3 源 12 条（追踪 5 · 质量 4 · 运维 3）· 未读 2——返回前 30 条」。
     */
    public static String formatLine(JSONObject aggregated) {
        if (aggregated == null) {
            return "通知中心无数据";
        }
        JSONObject bySource = aggregated.getJSONObject("bySource");
        int sourceCount = bySource == null ? 0 : bySource.size();
        if (sourceCount == 0 || aggregated.getIntValue("total") == 0) {
            return "通知中心 0 条";
        }
        StringBuilder sb = new StringBuilder();
        sb.append("通知中心 ").append(sourceCount).append(" 源 ").append(aggregated.getIntValue("total")).append(" 条");
        sb.append("（");
        boolean first = true;
        for (String key : bySource.keySet()) {
            if (!first) {
                sb.append(" · ");
            }
            sb.append(sourceText(key)).append(' ').append(bySource.getJSONObject(key).getIntValue("total"));
            first = false;
        }
        sb.append("）· 未读 ").append(aggregated.getIntValue("unread"));
        return sb.toString();
    }

    /** 源中文名（辅助） */
    private static String sourceText(String source) {
        if (SOURCE_TRACKER.equals(source)) {
            return "追踪";
        }
        if (SOURCE_QUALITY.equals(source)) {
            return "质量";
        }
        if (SOURCE_INGEST.equals(source)) {
            return "运维";
        }
        return source;
    }

    private static String safeText(String raw) {
        return raw == null ? "" : raw.trim();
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
}
