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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Wave209：数仓指标管理服务（方向 E——指标定义/目录/血缘，JSON 落盘模式与模型目录一致）。
 *
 * <p>指标 = 指标名 + 类型（原子/派生）+ 口径 SQL（只读）+ 维度清单 + 主题域/单位/描述；
 * 派生指标口径以 <code>{{ metric('指标名') }}</code> 引用其他指标——编译展开、环检测与
 * 血缘拓扑由 MetricRegistry 纯函数承担（本层只做校验 + 持久化 + 目录查询）。</p>
 *
 * @author DBDataSync
 * @version 2.1.9
 * @date 2027-01-01
 */
@Service("metricService")
public class MetricService {

    private final Logger logger = LoggerFactory.getLogger(getClass());

    /** 指标落盘文件 */
    private static final File STORE = new File("/datasync/run-wave32/data/warehouse-metrics.json");

    /**
     * 指标定义（upsert）：metricName + calibreSql 必填；metricType 缺省 ATOMIC；
     * dimensions 逗号分隔；domain/unit/sourceModel/description 可选。
     * id 缺省时按名称（忽略大小写）upsert——同名即更新。
     */
    public synchronized JSONObject define(Map<String, String> params) {
        String metricName = trimToNull(params.get("metricName"));
        String metricType = trimToNull(params.get("metricType"));
        String calibreSql = trimToNull(params.get("calibreSql"));
        String type = metricType == null ? MetricRegistry.TYPE_ATOMIC : metricType.toUpperCase(Locale.ROOT);
        String error = MetricRegistry.validate(metricName, type, calibreSql);
        if (error != null) {
            throw new IllegalArgumentException(error);
        }
        List<JSONObject> metrics = load();
        String id = trimToNull(params.get("id"));
        JSONObject entry = null;
        if (id != null) {
            for (JSONObject m : metrics) {
                if (id.equals(m.getString("id"))) {
                    entry = m;
                    break;
                }
            }
        } else {
            for (JSONObject m : metrics) {
                if (metricName.equalsIgnoreCase(m.getString("metricName"))) {
                    entry = m;
                    break;
                }
            }
        }
        // 名称唯一（忽略大小写——排除自身）
        for (JSONObject m : metrics) {
            if (m != entry && metricName.equalsIgnoreCase(m.getString("metricName"))) {
                throw new IllegalArgumentException("指标名已存在: " + metricName);
            }
        }
        if (entry == null) {
            entry = new JSONObject();
            entry.put("id", UUID.randomUUID().toString());
            entry.put("createTime", System.currentTimeMillis());
            metrics.add(entry);
        }
        entry.put("metricName", metricName);
        entry.put("metricType", type);
        entry.put("calibreSql", calibreSql);
        entry.put("dimensions", MetricRegistry.parseDimensions(params.get("dimensions")));
        entry.put("domain", trimOrEmpty(params.get("domain")));
        entry.put("unit", trimOrEmpty(params.get("unit")));
        entry.put("sourceModel", trimOrEmpty(params.get("sourceModel")));
        entry.put("description", trimOrEmpty(params.get("description")));
        entry.put("refs", MetricRegistry.extractMetricRefs(calibreSql));
        entry.put("updateTime", System.currentTimeMillis());
        persist(metrics);
        return entry;
    }

    /** 指标目录（domain/metricType/keyword 可选过滤 + 汇总：总数/原子/派生/维度清单） */
    public JSONObject list(Map<String, String> params) {
        String domain = trimToNull(params.get("domain"));
        String metricType = trimToNull(params.get("metricType"));
        String keyword = trimToNull(params.get("keyword"));
        List<JSONObject> all = load();
        List<JSONObject> matched = new ArrayList<>();
        for (JSONObject m : all) {
            if (domain != null && !domain.equalsIgnoreCase(trimOrEmpty(m.getString("domain")))) {
                continue;
            }
            if (metricType != null && !metricType.equalsIgnoreCase(trimOrEmpty(m.getString("metricType")))) {
                continue;
            }
            if (keyword != null && !trimOrEmpty(m.getString("metricName")).toLowerCase(Locale.ROOT)
                    .contains(keyword.toLowerCase(Locale.ROOT))) {
                continue;
            }
            matched.add(m);
        }
        JSONArray arr = new JSONArray();
        arr.addAll(matched);
        JSONObject out = MetricRegistry.summarize(arr);
        out.put("metrics", matched);
        out.put("types", MetricRegistry.TYPES);
        return out;
    }

    /** 指标删除（by id） */
    public synchronized JSONObject remove(String id) {
        if (id == null || id.trim().isEmpty()) {
            throw new IllegalArgumentException("指标 ID 不能为空");
        }
        List<JSONObject> metrics = load();
        boolean removed = metrics.removeIf(m -> id.equals(m.getString("id")));
        if (!removed) {
            throw new IllegalArgumentException("指标不存在: " + id);
        }
        persist(metrics);
        JSONObject out = new JSONObject();
        out.put("removed", id);
        out.put("total", metrics.size());
        return out;
    }

    /**
     * 口径编译预览（只读）：引用提取 + 子查询展开 + 环校验 + 注册表联动。
     *
     * @param params calibreSql（必填）/metricName（可选——已登记同名则以本预览为准做环校验）/metricType（可选）
     * @return {compiledSql, refs, readOnly, cycle, cycleFree, registeredMetrics, dimensions}
     */
    public JSONObject preview(Map<String, String> params) {
        String calibreSql = trimToNull(params.get("calibreSql"));
        String metricName = trimToNull(params.get("metricName"));
        String metricType = trimToNull(params.get("metricType"));
        String displayName = metricName == null ? "预览指标" : metricName;
        String type = metricType == null ? MetricRegistry.TYPE_ATOMIC : metricType.toUpperCase(Locale.ROOT);
        String error = MetricRegistry.validate(displayName, type, calibreSql);
        if (error != null) {
            throw new IllegalArgumentException(error);
        }
        List<JSONObject> all = load();
        // 1) 注册表（指标名 → 口径 SQL）+ 依赖图（全量登记指标）
        Map<String, String> sqlByMetric = new LinkedHashMap<>();
        Map<String, List<String>> depsOf = new LinkedHashMap<>();
        for (JSONObject m : all) {
            String name = m.getString("metricName");
            if (name == null || name.trim().isEmpty()) {
                continue;
            }
            sqlByMetric.put(name.trim(), m.getString("calibreSql"));
            depsOf.put(name.trim(), MetricRegistry.extractMetricRefs(m.getString("calibreSql")));
        }
        // 2) 预览指标参与注册表（同名覆盖——自引用即环）
        sqlByMetric.put(displayName, calibreSql);
        List<String> refs = MetricRegistry.extractMetricRefs(calibreSql);
        depsOf.put(displayName, refs);
        // 3) 编译（未登记引用拒绝）+ 环校验
        String compiled = MetricRegistry.compileSql(calibreSql, sqlByMetric);
        List<String> cycle = MetricRegistry.detectCycle(depsOf);
        JSONObject out = new JSONObject();
        out.put("metricName", displayName);
        out.put("metricType", type);
        out.put("compiledSql", compiled);
        out.put("refs", refs);
        out.put("dimensions", MetricRegistry.parseDimensions(params.get("dimensions")));
        out.put("readOnly", true);
        out.put("cycle", cycle);
        out.put("cycleFree", cycle.isEmpty());
        out.put("registeredMetrics", sqlByMetric.size());
        return out;
    }

    /** 指标目录浏览（只读——Wave211 主题域分组 + 维度索引 + 汇总） */
    public JSONObject catalog() {
        List<JSONObject> all = load();
        JSONArray arr = new JSONArray();
        arr.addAll(all);
        JSONObject out = new JSONObject();
        out.put("domains", new JSONArray(new ArrayList<>(MetricCatalogRegistry.groupByDomain(arr).values())));
        JSONObject dimensions = new JSONObject();
        dimensions.putAll(MetricCatalogRegistry.dimensionIndex(arr));
        out.put("dimensions", dimensions);
        out.put("summary", MetricRegistry.summarize(arr));
        return out;
    }

    /** 指标血缘（只读）：全量血缘图（节点/依赖边/环/拓扑序 + 汇总） */
    public JSONObject lineage() {
        return lineage(null);
    }

    /** 指标血缘（只读，Wave211 重载）：metricName 空 → 全量；非空 → 单指标血缘子图（上游链/深度/相关边/拓扑序） */
    public JSONObject lineage(String metricName) {
        String want = metricName == null ? null : metricName.trim();
        List<JSONObject> all = load();
        JSONArray arr = new JSONArray();
        arr.addAll(all);
        if (want == null || want.isEmpty()) {
            JSONObject out = MetricRegistry.lineage(arr);
            out.put("summary", MetricRegistry.summarize(arr));
            return out;
        }
        JSONObject out = MetricCatalogRegistry.lineageOfMetric(arr, want);
        if (out == null) {
            throw new IllegalArgumentException("指标不存在: " + want);
        }
        return out;
    }

    /** 指标血缘图 SVG（只读——Wave242：复用 lineage 全量/子图输出 → 分层布局 SVG 可视化） */
    public JSONObject lineageSvg(String metricName) {
        return MetricLineageSvgRegistry.buildLineageSvg(lineage(metricName));
    }

    /** 全量指标目录（只读——供 Wave210 指标查询执行等联动） */
    public List<JSONObject> allMetrics() {
        return load();
    }

    /** 读指标（空文件容错） */
    private List<JSONObject> load() {
        try {
            if (!STORE.exists() || STORE.length() == 0) {
                return new ArrayList<>();
            }
            JSONObject root = JSON.parseObject(FileUtils.readFileToString(STORE, StandardCharsets.UTF_8));
            JSONArray arr = root.getJSONArray("metrics");
            List<JSONObject> out = new ArrayList<>();
            if (arr != null) {
                for (int i = 0; i < arr.size(); i++) {
                    out.add(arr.getJSONObject(i));
                }
            }
            return out;
        } catch (Exception e) {
            logger.warn("指标目录读取失败（回退空）: {}", e.getMessage());
            return new ArrayList<>();
        }
    }

    /** 持久化（原子写——先删目标再 move，规避 Oracle 环境 moveFile Destination exists） */
    private void persist(List<JSONObject> metrics) {
        try {
            STORE.getParentFile().mkdirs();
            JSONObject root = new JSONObject();
            root.put("metrics", metrics);
            File tmp = new File(STORE.getAbsolutePath() + ".tmp");
            FileUtils.writeStringToFile(tmp, root.toJSONString(), StandardCharsets.UTF_8);
            if (STORE.exists()) {
                FileUtils.deleteQuietly(STORE);
            }
            FileUtils.moveFile(tmp, STORE);
        } catch (Exception e) {
            throw new IllegalArgumentException("指标保存失败: " + e.getMessage());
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
}