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

import javax.annotation.Resource;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Wave250：指标域总览归档快照服务（方向 E 收口归档——Wave209~249 演进归档）。
 *
 * <p>archive（写）：MetricDomainSummaryService.domainSummary（当期总览）→ MetricDomainArchiveRegistry.archiveOf
 * （快照 + 归并/替换 + 对比上次 + 趋势折线）→ 原子写 warehouse-metric-domain-archive.json
 * （环形保留缺省 30 条 · 上限 100 · 同指纹刷新时间不增条）。
 * archiveView（只读）：读归档文件 → buildView（最新 / 上次 / 对比 / 趋势 / 播报行）——不写任何落盘文件。</p>
 *
 * @author DBDataSync
 * @version 3.0.0
 * @date 2027-01-02
 */
@Service("metricDomainArchiveService")
public class MetricDomainArchiveService {

    private final Logger logger = LoggerFactory.getLogger(getClass());

    /** 指标域归档落盘文件（旧 → 新升序存储） */
    private static final File STORE = new File("/datasync/run-wave32/data/warehouse-metric-domain-archive.json");

    @Resource
    private MetricDomainSummaryService metricDomainSummaryService;

    /**
     * 归档当期指标域总览（写）：maxKeep 可选（空 / 非数字 → 30 · 上限 100）。
     *
     * @return MetricDomainArchiveRegistry.archiveOf 输出（含 appended / replaced / dropped / total /
     *         snapshotId / latest / previous / diff / trend / summaryLine）
     */
    public synchronized JSONObject archive(Map<String, String> params) {
        int maxKeep = MetricDomainArchiveRegistry.parseMaxKeep(params == null ? null : params.get("maxKeep"));
        JSONObject summary = metricDomainSummaryService.domainSummary();
        JSONObject result = MetricDomainArchiveRegistry.archiveOf(load(), summary,
                System.currentTimeMillis(), maxKeep);
        Object merged = result.remove("mergedSnapshots");
        persist(asList(merged));
        return result;
    }

    /**
     * 归档查看（只读——不写任何落盘文件）：最新 / 上次 / 对比 / 趋势 / 播报行。
     *
     * @return MetricDomainArchiveRegistry.buildView 输出 + mode=VIEW
     */
    public JSONObject archiveView(Map<String, String> params) {
        JSONObject view = MetricDomainArchiveRegistry.buildView(load());
        view.put("mode", "VIEW");
        return view;
    }

    /** 读归档快照（空 / 损坏文件容错 → 空列表） */
    private List<JSONObject> load() {
        try {
            if (!STORE.exists() || STORE.length() == 0) {
                return new ArrayList<JSONObject>();
            }
            JSONObject root = JSON.parseObject(FileUtils.readFileToString(STORE, StandardCharsets.UTF_8));
            JSONArray arr = root == null ? null : root.getJSONArray("snapshots");
            List<JSONObject> out = new ArrayList<JSONObject>();
            if (arr != null) {
                for (int i = 0; i < arr.size(); i++) {
                    JSONObject s = arr.getJSONObject(i);
                    if (s != null) {
                        out.add(s);
                    }
                }
            }
            return out;
        } catch (Exception e) {
            logger.warn("指标域归档读取失败（回退空）: {}", e.getMessage());
            return new ArrayList<JSONObject>();
        }
    }

    /** 持久化（原子写——先删目标再 move，模式与 Wave209 指标目录 / Wave210 查询历史一致） */
    private void persist(List<JSONObject> snapshots) {
        try {
            STORE.getParentFile().mkdirs();
            JSONObject root = new JSONObject();
            JSONArray arr = new JSONArray();
            arr.addAll(snapshots);
            root.put("snapshots", arr);
            File tmp = new File(STORE.getAbsolutePath() + ".tmp");
            FileUtils.writeStringToFile(tmp, root.toJSONString(), StandardCharsets.UTF_8);
            if (STORE.exists()) {
                FileUtils.deleteQuietly(STORE);
            }
            FileUtils.moveFile(tmp, STORE);
        } catch (Exception e) {
            throw new IllegalArgumentException("指标域归档保存失败: " + e.getMessage());
        }
    }

    /** JSONArray → List&lt;JSONObject&gt;（null 安全） */
    private static List<JSONObject> asList(Object raw) {
        List<JSONObject> out = new ArrayList<JSONObject>();
        if (raw instanceof List) {
            for (Object item : (List<?>) raw) {
                if (item instanceof JSONObject) {
                    out.add((JSONObject) item);
                }
            }
        }
        return out;
    }
}
