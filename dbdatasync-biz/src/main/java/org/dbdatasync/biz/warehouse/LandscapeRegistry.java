package org.dbdatasync.biz.warehouse;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 数仓能力全景（纯函数——Wave217，数仓方向 F 收尾复盘）。
 *
 * 聚合数仓方向六域规模与最近状态（输入由 LandscapeService 读落盘 JSON 提供——纯函数不碰 IO）：
 * ① 分层建模（models——模型数 + 按层计数 + 最近更新时间）；
 * ② 质量规则（bindings——绑定数 + 最近一轮报告结论）；
 * ③ 指标管理（metrics——指标数 + 最近执行）；
 * ④ SCD2 拉链物化（materials——选项数 + 最近执行策略）；
 * ⑤ 入仓运维（monitors + runs——监控项数 + 最近巡检摘要 + 告警统计）；
 * ⑥ 告警通知箱（notifications——条数 + 类型分布）。
 *
 * 输出统一 landscape 结构（domains 列表——key/name/count/detail/latestAt）+ summaryLine 巡检播报行。
 */
public final class LandscapeRegistry {

    private LandscapeRegistry() {
    }

    /** 全景聚合键：分层建模 */
    public static final String KEY_MODELS = "models";
    /** 全景聚合键：质量规则 */
    public static final String KEY_QUALITY = "quality";
    /** 全景聚合键：指标管理 */
    public static final String KEY_METRICS = "metrics";
    /** 全景聚合键：SCD2 拉链物化 */
    public static final String KEY_SCD2 = "scd2";
    /** 全景聚合键：入仓运维 */
    public static final String KEY_INGEST = "ingest";
    /** 全景聚合键：告警通知箱 */
    public static final String KEY_NOTIFY = "notify";

    /**
     * 单域摘要构造（纯函数，可单测）：key/name/count/detail + 可选 latestAt（毫秒，null 为无记录）。
     */
    public static JSONObject domain(String key, String name, int count, String detail, Long latestAt) {
        JSONObject d = new JSONObject();
        d.put("key", key == null ? "" : key.trim());
        d.put("name", name == null ? "" : name.trim());
        d.put("count", Math.max(count, 0));
        d.put("detail", detail == null ? "" : detail.trim());
        d.put("latestAt", latestAt);
        return d;
    }

    /**
     * 分层建模域摘要（纯函数，可单测）：模型数 + 按层计数（ODS/DWD/DWS/ADS + 其他）+ 最近更新时间。
     */
    public static JSONObject modelsDomain(List<JSONObject> models) {
        Map<String, Integer> layers = new LinkedHashMap<>();
        long latest = 0L;
        int count = 0;
        if (models != null) {
            for (JSONObject m : models) {
                if (m == null) {
                    continue;
                }
                count++;
                String layer = safeText(m.getString("layer")).toUpperCase(Locale.ROOT);
                if (layer.isEmpty()) {
                    layer = "未分层";
                }
                layers.put(layer, layers.getOrDefault(layer, Integer.valueOf(0)).intValue() + 1);
                Long at = parseLong(m.get("updateTime"));
                if (at == null) {
                    at = parseLong(m.get("createTime"));
                }
                if (at != null && at.longValue() > latest) {
                    latest = at.longValue();
                }
            }
        }
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, Integer> e : layers.entrySet()) {
            if (sb.length() > 0) {
                sb.append(" / ");
            }
            sb.append(e.getKey()).append(' ').append(e.getValue().intValue());
        }
        return domain(KEY_MODELS, "分层建模", count, sb.length() == 0 ? "无模型" : sb.toString(),
                latest == 0L ? null : Long.valueOf(latest));
    }

    /**
     * 质量规则域摘要（纯函数，可单测）：绑定数 + 最近一轮报告结论（rounds 新 → 旧约定取头部）。
     */
    public static JSONObject qualityDomain(List<JSONObject> bindings, List<JSONObject> rounds) {
        int count = bindings == null ? 0 : bindings.size();
        String detail;
        Long latestAt = null;
        if (rounds != null && !rounds.isEmpty()) {
            JSONObject latest = rounds.get(0) == null ? new JSONObject() : rounds.get(0);
            String verdict = safeText(latest.getString("verdict"));
            if (verdict.isEmpty()) {
                verdict = safeText(latest.getString("conclusion"));
            }
            int fail = latest.getIntValue("failCount");
            int pass = latest.getIntValue("passCount");
            if (verdict.isEmpty() && (pass > 0 || fail > 0)) {
                verdict = fail > 0 ? "FAIL" : "PASS";
            }
            detail = "最近报告 " + (verdict.isEmpty() ? "无结论" : verdict) + "（通过 " + pass + " · 失败 " + fail + "）";
            latestAt = parseLong(latest.get("runAt"));
        } else {
            detail = "无报告";
        }
        return domain(KEY_QUALITY, "质量规则", count, detail, latestAt);
    }

    /**
     * 指标域摘要（纯函数，可单测）：指标数 + 最近执行（runs 新 → 旧取头部——指标名 + 行数 + 耗时）。
     */
    public static JSONObject metricsDomain(List<JSONObject> metrics, List<JSONObject> runs) {
        int count = metrics == null ? 0 : metrics.size();
        String detail;
        Long latestAt = null;
        if (runs != null && !runs.isEmpty()) {
            JSONObject latest = runs.get(0) == null ? new JSONObject() : runs.get(0);
            String metricName = safeText(latest.getString("metricName"));
            if (metricName.isEmpty()) {
                metricName = safeText(latest.getString("name"));
            }
            int rows = latest.getIntValue("rows");
            long dur = latest.getLongValue("durationMillis");
            detail = "最近执行 " + (metricName.isEmpty() ? "—" : metricName) + "（rows " + rows + " · " + dur + "ms）";
            latestAt = parseLong(latest.get("executedAt"));
            if (latestAt == null) {
                latestAt = parseLong(latest.get("runAt"));
            }
        } else {
            detail = "无执行";
        }
        return domain(KEY_METRICS, "指标管理", count, detail, latestAt);
    }

    /**
     * SCD2 拉链物化域摘要（纯函数，可单测）：选项数 + 最近执行（runs 新 → 旧——模型 + 策略 + 行数）。
     */
    public static JSONObject scd2Domain(List<JSONObject> materials, List<JSONObject> runs) {
        int count = materials == null ? 0 : materials.size();
        String detail;
        Long latestAt = null;
        if (runs != null && !runs.isEmpty()) {
            JSONObject latest = runs.get(0) == null ? new JSONObject() : runs.get(0);
            String model = safeText(latest.getString("modelName"));
            String strategy = safeText(latest.getString("strategy"));
            int rows = latest.getIntValue("insertRows");
            detail = "最近执行 " + (model.isEmpty() ? "—" : model) + "（" + (strategy.isEmpty() ? "?" : strategy)
                    + " · rows " + rows + "）";
            latestAt = parseLong(latest.get("executedAt"));
        } else {
            detail = "无执行";
        }
        return domain(KEY_SCD2, "拉链物化", count, detail, latestAt);
    }

    /**
     * 入仓运维域摘要（纯函数，可单测）：监控项数 + 最近巡检 summaryLine + 告警/恢复计数。
     */
    public static JSONObject ingestDomain(List<JSONObject> monitors, List<JSONObject> runs) {
        int count = monitors == null ? 0 : monitors.size();
        String detail;
        Long latestAt = null;
        if (runs != null && !runs.isEmpty()) {
            JSONObject latest = runs.get(0) == null ? new JSONObject() : runs.get(0);
            String line = safeText(latest.getString("summaryLine"));
            detail = line.isEmpty() ? "最近巡检无摘要" : line;
            latestAt = parseLong(latest.get("runAt"));
        } else {
            detail = "无巡检历史";
        }
        return domain(KEY_INGEST, "入仓运维", count, detail, latestAt);
    }

    /**
     * 告警通知箱域摘要（纯函数，可单测）：通知条数 + 类型分布（新增/持续/恢复）。
     */
    public static JSONObject notifyDomain(List<JSONObject> notifications) {
        int count = 0;
        int newAlert = 0;
        int ongoing = 0;
        int recovery = 0;
        if (notifications != null) {
            for (JSONObject n : notifications) {
                if (n == null) {
                    continue;
                }
                count++;
                String t = safeText(n.getString("type"));
                if (IngestOpsRegistry.NOTIFY_NEW_ALERT.equals(t)) {
                    newAlert++;
                } else if (IngestOpsRegistry.NOTIFY_ONGOING_ALERT.equals(t)) {
                    ongoing++;
                } else if (IngestOpsRegistry.NOTIFY_RECOVERY.equals(t)) {
                    recovery++;
                }
            }
        }
        String detail = "通知 " + count + " 条（新增 " + newAlert + " · 持续 " + ongoing + " · 恢复 " + recovery + "）";
        return domain(KEY_NOTIFY, "告警通知", count, detail, null);
    }

    /**
     * 全景聚合（纯函数，可单测）：六域列表 + 总计 + summaryLine（巡检播报行）。
     *
     * sources 键：models/qualityBindings/qualityRounds/metrics/metricRuns/materials/materialRuns/
     * monitors/ingestRuns/notifications（缺省空列表容错）。
     */
    public static JSONObject buildLandscape(Map<String, List<JSONObject>> sources) {
        Map<String, List<JSONObject>> s = sources == null ? new LinkedHashMap<String, List<JSONObject>>() : sources;
        List<JSONObject> domains = new ArrayList<>();
        domains.add(modelsDomain(s.get("models")));
        domains.add(qualityDomain(s.get("qualityBindings"), s.get("qualityRounds")));
        domains.add(metricsDomain(s.get("metrics"), s.get("metricRuns")));
        domains.add(scd2Domain(s.get("materials"), s.get("materialRuns")));
        domains.add(ingestDomain(s.get("monitors"), s.get("ingestRuns")));
        domains.add(notifyDomain(s.get("notifications")));
        int total = 0;
        for (JSONObject d : domains) {
            if (d != null) {
                total += d.getIntValue("count");
            }
        }
        JSONObject out = new JSONObject();
        out.put("domains", domains);
        out.put("domainCount", domains.size());
        out.put("totalCount", total);
        out.put("summaryLine", formatLandscapeLine(out));
        return out;
    }

    /**
     * 全景播报行（纯函数，可单测）：
     * 「数仓全景：建模 3 · 质量 2 · 指标 4 · 拉链 1 · 入仓监控 4 · 通知 9（合计 23 项）」。
     */
    public static String formatLandscapeLine(JSONObject landscape) {
        JSONArray domains = landscape == null ? null : landscape.getJSONArray("domains");
        StringBuilder sb = new StringBuilder("数仓全景：");
        int total = 0;
        int n = 0;
        if (domains != null) {
            for (int i = 0; i < domains.size(); i++) {
                JSONObject d = domains.getJSONObject(i);
                if (d == null) {
                    continue;
                }
                if (sb.length() > 5) {
                    sb.append(" · ");
                }
                sb.append(safeText(d.getString("name"))).append(' ').append(d.getIntValue("count"));
                total += d.getIntValue("count");
                n++;
            }
        }
        if (n == 0) {
            return "数仓全景：暂无数据";
        }
        sb.append("（合计 ").append(total).append(" 项）");
        return sb.toString();
    }

    /** 安全取文本（null → 空串 + 去首尾空白） */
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
