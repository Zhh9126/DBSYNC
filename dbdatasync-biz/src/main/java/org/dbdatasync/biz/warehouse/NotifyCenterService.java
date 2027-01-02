package org.dbdatasync.biz.warehouse;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import org.apache.commons.io.FileUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import javax.annotation.Resource;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Wave228：数仓统一通知中心服务（通知渠道收敛——质量/追踪/入仓三源通知一体化聚合）。
 *
 * <p>读 run-wave32/data 下三源通知箱落盘 JSON（入仓告警 warehouse-ingest-ops-notifications.json ·
 * 表数据追踪 warehouse-tracker-notify.json · 质量告警 warehouse-quality-notify.json），交
 * NotifyCenterRegistry 纯函数归一 → 合并倒序 → 来源/级别/仅未读过滤 → 截断 → 三源统计与播报行。
 * 单读失败回退空列表（单源故障不影响通知中心可用性）。</p>
 *
 * <p>全部标记已读（写）：复用三个源 Service 各自的 markRead / notifyMarkRead（各自原子写与锁——
 * 三源 lastReadAt 一次落盘，不直接改写各自文件结构）。</p>
 *
 * @author DBDataSync
 * @version 2.2.2
 * @date 2027-01-02
 */
@Service("notifyCenterService")
public class NotifyCenterService {

    private final Logger logger = LoggerFactory.getLogger(getClass());

    /** 数仓落盘目录 */
    private static final File DATA_DIR = new File("/datasync/run-wave32/data");

    @Resource
    private IngestOpsService ingestOpsService;

    @Resource
    private TrackerService trackerService;

    @Resource
    private QualityReportService qualityReportService;

    /**
     * 通知中心总览（只读）：source / level / onlyUnread / limit 过滤 → 统一 feed + 三源统计 + 播报行。
     *
     * 过滤参数非法抛 IllegalArgumentException（中文提示，Controller 转 restFail）。
     */
    public JSONObject overview(Map<String, String> params) {
        Map<String, String> p = params == null ? new LinkedHashMap<String, String>() : params;
        String source = NotifyCenterRegistry.normalizeSource(p.get("source"));
        String level = NotifyCenterRegistry.normalizeLevel(p.get("level"));
        boolean onlyUnread = NotifyCenterRegistry.normalizeOnlyUnread(p.get("onlyUnread"));
        int limit = NotifyCenterRegistry.normalizeLimit(p.get("limit"));

        JSONObject ingestRoot = loadRoot("warehouse-ingest-ops-notifications.json");
        JSONObject trackerRoot = loadRoot("warehouse-tracker-notify.json");
        JSONObject qualityRoot = loadRoot("warehouse-quality-notify.json");
        List<JSONObject> ingestList = listOf(ingestRoot, "notifications");
        List<JSONObject> trackerList = listOf(trackerRoot, "notifications");
        List<JSONObject> qualityList = listOf(qualityRoot, "notifications");
        Long ingestReadAt = parseLong(ingestRoot == null ? null : ingestRoot.get("lastReadAt"));
        Long trackerReadAt = parseLong(trackerRoot == null ? null : trackerRoot.get("lastReadAt"));
        Long qualityReadAt = parseLong(qualityRoot == null ? null : qualityRoot.get("lastReadAt"));

        JSONObject summary = NotifyCenterRegistry.summarize(ingestList, ingestReadAt,
                trackerList, trackerReadAt, qualityList, qualityReadAt);

        List<JSONObject> all = new ArrayList<>();
        all.addAll(NotifyCenterRegistry.collect(NotifyCenterRegistry.SOURCE_INGEST, ingestList, ingestReadAt));
        all.addAll(NotifyCenterRegistry.collect(NotifyCenterRegistry.SOURCE_TRACKER, trackerList, trackerReadAt));
        all.addAll(NotifyCenterRegistry.collect(NotifyCenterRegistry.SOURCE_QUALITY, qualityList, qualityReadAt));
        List<JSONObject> merged = NotifyCenterRegistry.mergeFeed(all);
        List<JSONObject> filtered = NotifyCenterRegistry.filterFeed(merged, source, level, onlyUnread);
        List<JSONObject> feed = NotifyCenterRegistry.limitFeed(filtered, limit);

        JSONObject out = new JSONObject();
        out.put("source", source);
        out.put("level", level);
        out.put("onlyUnread", Boolean.valueOf(onlyUnread));
        out.put("limit", Integer.valueOf(limit));
        out.put("total", Integer.valueOf(filtered.size()));
        out.put("returned", Integer.valueOf(feed.size()));
        out.put("feed", feed);
        out.put("summary", summary);
        out.put("summaryLine", NotifyCenterRegistry.formatCenterLine(summary));
        out.put("generatedAt", Long.valueOf(System.currentTimeMillis()));
        return out;
    }

    /**
     * 全部标记已读（写）：三源各自 lastReadAt 一次落盘（复用各源 Service 的 markRead /
     * notifyMarkRead——各自原子写与锁），返回三源已读结果与播报行。
     */
    public synchronized JSONObject markAllRead() {
        JSONObject ingestAfter = ingestOpsService.markRead();
        JSONObject trackerAfter = trackerService.notifyMarkRead();
        JSONObject qualityAfter = qualityReportService.notifyMarkRead();
        int ingestTotal = ingestAfter.getIntValue("total");
        int ingestUnread = ingestAfter.getIntValue("unread");
        int trackerTotal = trackerAfter.getIntValue("total");
        int trackerUnread = trackerAfter.getIntValue("unread");
        int qualityTotal = qualityAfter.getIntValue("total");
        int qualityUnread = qualityAfter.getIntValue("unread");
        JSONObject sources = new JSONObject();
        sources.put(NotifyCenterRegistry.SOURCE_INGEST, sourceResult(ingestTotal, ingestUnread, ingestAfter.getLongValue("lastReadAt")));
        sources.put(NotifyCenterRegistry.SOURCE_TRACKER, sourceResult(trackerTotal, trackerUnread, trackerAfter.getLongValue("lastReadAt")));
        sources.put(NotifyCenterRegistry.SOURCE_QUALITY, sourceResult(qualityTotal, qualityUnread, qualityAfter.getLongValue("lastReadAt")));
        JSONObject out = new JSONObject();
        out.put("markedAt", Long.valueOf(System.currentTimeMillis()));
        out.put("sources", sources);
        out.put("summaryLine", NotifyCenterRegistry.formatMarkAllLine(ingestTotal, ingestUnread,
                trackerTotal, trackerUnread, qualityTotal, qualityUnread));
        return out;
    }

    /** 单源已读结果（total / unread / lastReadAt） */
    private static JSONObject sourceResult(int total, int unread, long lastReadAt) {
        JSONObject out = new JSONObject();
        out.put("total", Integer.valueOf(total));
        out.put("unread", Integer.valueOf(unread));
        out.put("lastReadAt", Long.valueOf(lastReadAt));
        return out;
    }

    /** 读落盘 JSON 根对象（不存在 / 空文件 / 解析失败返回 null——单源故障回退） */
    private JSONObject loadRoot(String fileName) {
        try {
            File store = new File(DATA_DIR, fileName);
            if (!store.exists() || store.length() == 0) {
                return null;
            }
            return JSON.parseObject(FileUtils.readFileToString(store, StandardCharsets.UTF_8));
        } catch (Exception e) {
            logger.warn("通知中心读取失败（{} 回退空）: {}", fileName, e.getMessage());
            return null;
        }
    }

    /** 根对象取通知数组（空容错） */
    private static List<JSONObject> listOf(JSONObject root, String arrayKey) {
        List<JSONObject> out = new ArrayList<>();
        JSONArray arr = root == null ? null : root.getJSONArray(arrayKey);
        if (arr != null) {
            for (int i = 0; i < arr.size(); i++) {
                JSONObject item = arr.getJSONObject(i);
                if (item != null) {
                    out.add(item);
                }
            }
        }
        return out;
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
