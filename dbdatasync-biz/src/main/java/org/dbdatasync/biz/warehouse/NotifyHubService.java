/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.biz.warehouse;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import org.apache.commons.io.FileUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Wave228：通知中心一体化聚合服务（通知渠道收敛第一步——聚合只读不动存量）。
 *
 * <p>三源通知箱（追踪变更 / 质量告警 / 入仓运维）独立保持——本服务只读聚合：
 * 统一新 → 旧列表（source 标记）+ 分源计数与未读 + 播报行；单源读取失败回退空（单源故障不影响聚合）。</p>
 *
 * @author DBDataSync
 * @version 2.2.1
 * @date 2027-01-02
 */
@Service("notifyHubService")
public class NotifyHubService {

    private final Logger logger = LoggerFactory.getLogger(getClass());

    /** 数据落盘目录 */
    private static final File DATA_DIR = new File("/datasync/run-wave32/data");

    /**
     * 通知中心聚合（只读）：三源聚合 + limit 截断 + 分源统计；limit 缺省 30 · 上限 100。
     */
    public JSONObject summary(Integer limit) {
        List<JSONObject> sources = new ArrayList<>();
        sources.add(trackerSource());
        sources.add(qualitySource());
        sources.add(ingestSource());
        JSONObject out = NotifyHubRegistry.aggregate(sources, limit);
        out.put("generatedAt", Long.valueOf(System.currentTimeMillis()));
        return out;
    }

    /** 追踪变更通知源（Wave220——warehouse-tracker-notify.json） */
    private JSONObject trackerSource() {
        return loadSource("warehouse-tracker-notify.json", "notifications",
                NotifyHubRegistry.SOURCE_TRACKER, "lastReadAt");
    }

    /** 质量告警通知源（Wave227——warehouse-quality-notify.json） */
    private JSONObject qualitySource() {
        return loadSource("warehouse-quality-notify.json", "notifications",
                NotifyHubRegistry.SOURCE_QUALITY, "lastReadAt");
    }

    /** 入仓运维告警通知箱源（Wave215——warehouse-ingest-ops-notifications.json） */
    private JSONObject ingestSource() {
        return loadSource("warehouse-ingest-ops-notifications.json", "notifications",
                NotifyHubRegistry.SOURCE_INGEST, "lastReadAt");
    }

    /** 源加载（文件缺失 / 解析失败回退空源——单源故障不影响聚合） */
    private JSONObject loadSource(String fileName, String arrayKey, String source, String readAtKey) {
        List<JSONObject> notifications = new ArrayList<>();
        Long lastReadAt = null;
        try {
            File store = new File(DATA_DIR, fileName);
            if (store.exists() && store.length() > 0) {
                JSONObject root = JSON.parseObject(FileUtils.readFileToString(store, StandardCharsets.UTF_8));
                JSONArray arr = root == null ? null : root.getJSONArray(arrayKey);
                if (arr != null) {
                    for (int i = 0; i < arr.size(); i++) {
                        JSONObject n = arr.getJSONObject(i);
                        if (n != null) {
                            notifications.add(n);
                        }
                    }
                }
                Object raw = root == null ? null : root.get(readAtKey);
                if (raw != null) {
                    try {
                        lastReadAt = Long.valueOf(String.valueOf(raw).trim());
                    } catch (NumberFormatException ignore) {
                        // 已读时间戳非数值视为未读
                    }
                }
            }
        } catch (Exception e) {
            logger.warn("通知源读取失败（{} 回退空）: {}", fileName, e.getMessage());
        }
        return NotifyHubRegistry.sourceOf(source, notifications, lastReadAt);
    }
}
