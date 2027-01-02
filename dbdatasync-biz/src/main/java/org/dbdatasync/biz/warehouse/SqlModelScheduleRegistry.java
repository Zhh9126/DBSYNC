/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.biz.warehouse;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Wave223：SQL 建模调度纯函数支撑（数仓方向 C 收口——模型 DAG 调度执行）。
 *
 * <p>SQL 建模模型登记（模型名 / 层码 / 目标表 / 连接器 / 模型 SQL）后按 dbt 风格 ref 依赖
 * 构建 DAG 拓扑执行顺序：调度配置归一（开关 / 周期 / 目标模型）、依赖闭包与拓扑排序
 * （未登记上游 / 环拒绝）、物化语句生成（FULL = DROP + CTAS，INCREMENTAL = INSERT INTO）、
 * 上游失败下游跳过、轮次构造与环形历史、播报行。JDBC 执行由 SqlModelScheduleService 承担，
 * 定时触发由 SqlModelScheduleScheduler 承担。</p>
 *
 * @author DBDataSync
 * @version 2.2.2
 * @date 2027-01-02
 */
public final class SqlModelScheduleRegistry {

    private SqlModelScheduleRegistry() {
    }

    /** 模型执行状态：成功 */
    public static final String STATUS_SUCCESS = "SUCCESS";
    /** 模型执行状态：失败 */
    public static final String STATUS_FAILED = "FAILED";
    /** 模型执行状态：上游失败跳过 */
    public static final String STATUS_SKIPPED = "SKIPPED";

    /** 轮次历史环形保留上限 */
    public static final int MAX_ROUNDS = 20;
    /** 缺省调度周期（分钟） */
    public static final int DEFAULT_INTERVAL_MINUTES = 60;
    /** 调度周期上限（分钟） */
    public static final int MAX_INTERVAL_MINUTES = 1440;
    /** 历史查询缺省条数 */
    public static final int DEFAULT_HISTORY_LIMIT = 10;
    /** 历史查询上限条数 */
    public static final int MAX_HISTORY_LIMIT = 50;

    // ---------------------------------------------------------------- 配置归一

    /**
     * 调度开关归一（纯函数，可单测）：空 → 缺省停用；true/1/on/yes · false/0/off/no · 其余拒绝。
     */
    public static boolean normalizeEnabled(String raw) {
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
        throw new IllegalArgumentException("enabled 仅支持 true / false: " + raw);
    }

    /**
     * 调度周期归一（纯函数，可单测）：空 → 缺省 60 分钟；非正整数拒绝；1~1440 分钟超界拒绝。
     */
    public static int normalizeIntervalMinutes(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return DEFAULT_INTERVAL_MINUTES;
        }
        int value;
        try {
            value = Integer.parseInt(raw.trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("调度周期必须为正整数（分钟）: " + raw);
        }
        if (value <= 0) {
            throw new IllegalArgumentException("调度周期必须为正整数（分钟）: " + raw);
        }
        if (value > MAX_INTERVAL_MINUTES) {
            throw new IllegalArgumentException("调度周期须在 1~" + MAX_INTERVAL_MINUTES + " 分钟之间: " + raw);
        }
        return value;
    }

    /**
     * 目标模型清单解析（纯函数，可单测）：逗号/中文逗号/分号/空白分隔，去重保序（忽略大小写）；
     * 空 → 空列表（语义=全部已登记模型）。
     */
    public static List<String> parseTargetModels(String raw) {
        List<String> out = new ArrayList<>();
        if (raw == null || raw.trim().isEmpty()) {
            return out;
        }
        String[] parts = raw.trim().split("[,，;；\\s]+");
        List<String> seen = new ArrayList<>();
        for (String part : parts) {
            String name = part == null ? "" : part.trim();
            if (name.isEmpty()) {
                continue;
            }
            String key = name.toLowerCase(Locale.ROOT);
            if (!seen.contains(key)) {
                seen.add(key);
                out.add(name);
            }
        }
        return out;
    }

    /** 调度周期毫秒（纯函数，可单测）：分钟 → 毫秒（<=0 回退缺省周期） */
    public static long intervalMillis(int intervalMinutes) {
        int minutes = intervalMinutes <= 0 ? DEFAULT_INTERVAL_MINUTES : intervalMinutes;
        return minutes * 60_000L;
    }

    /**
     * 到期判定（纯函数，可单测）：从未执行（lastRunAt <= 0）→ 立即到期；
     * 否则距上次执行已满一个周期才到期。
     */
    public static boolean isRunDue(long now, long lastRunAt, int intervalMinutes) {
        if (lastRunAt <= 0L) {
            return true;
        }
        return now - lastRunAt >= intervalMillis(intervalMinutes);
    }

    /** 下次到期时间（纯函数，可单测）：从未执行 → 0（立即到期）；否则 lastRunAt + 周期毫秒 */
    public static long nextRunAt(long lastRunAt, int intervalMinutes) {
        if (lastRunAt <= 0L) {
            return 0L;
        }
        return lastRunAt + intervalMillis(intervalMinutes);
    }

    /** 调度时间格式（纯函数，可单测）：MM-dd HH:mm（<=0 回退占位符） */
    public static String formatRunTime(long ms) {
        if (ms <= 0L) {
            return "—";
        }
        return new SimpleDateFormat("MM-dd HH:mm", Locale.ROOT).format(new Date(ms));
    }

    // ---------------------------------------------------------------- 模型登记校验

    /**
     * 模型登记校验（纯函数，可单测）：模型名非空 + 层码有效 + 目标表符合层命名规范（复用
     * WarehouseLayerRegistry.validateModelEntry）+ 目标表标识符合法 + 连接器必填 + 模型 SQL 为 SELECT 查询。
     *
     * @return 错误信息（空串=合法）
     */
    public static String validateModel(String modelName, String layerCode, String targetTable,
                                       String connectorId, String modelSql) {
        String entryError = WarehouseLayerRegistry.validateModelEntry(modelName, layerCode, targetTable);
        if (!entryError.isEmpty()) {
            return entryError;
        }
        if (!isValidIdentifier(targetTable)) {
            return "目标表名非法: " + targetTable;
        }
        if (connectorId == null || connectorId.trim().isEmpty()) {
            return "连接器 ID 不能为空";
        }
        if (modelSql == null || modelSql.trim().isEmpty()) {
            return "模型 SQL 不能为空";
        }
        if (!isSelectSql(modelSql)) {
            return "模型 SQL 须为 SELECT / WITH 查询（可含 {{ ref('模型名') }} 占位）";
        }
        return "";
    }

    /** 标识符校验（纯函数，可单测）：字母/下划线开头，字母数字下划线 $ #，长度 1~128 */
    public static boolean isValidIdentifier(String raw) {
        if (raw == null) {
            return false;
        }
        String t = raw.trim();
        if (t.isEmpty() || t.length() > 128) {
            return false;
        }
        char first = t.charAt(0);
        if (!Character.isLetter(first) && first != '_') {
            return false;
        }
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            if (!(Character.isLetterOrDigit(c) || c == '_' || c == '$' || c == '#')) {
                return false;
            }
        }
        return true;
    }

    /** 模型 SQL 只读判定（纯函数，可单测）：剥离注释后以 SELECT / WITH 开头 */
    public static boolean isSelectSql(String modelSql) {
        if (modelSql == null) {
            return false;
        }
        String upper = stripSqlComments(modelSql).toUpperCase(Locale.ROOT).trim();
        if (upper.isEmpty()) {
            return false;
        }
        int kw;
        if (upper.startsWith("SELECT")) {
            kw = 6;
        } else if (upper.startsWith("WITH")) {
            kw = 4;
        } else {
            return false;
        }
        if (upper.length() == kw) {
            return true;
        }
        char next = upper.charAt(kw);
        return Character.isWhitespace(next) || next == '(' || next == '*';
    }

    /** SQL 注释剥离（-- 行注释与 /* *\/ 块注释） */
    static String stripSqlComments(String sql) {
        if (sql == null) {
            return "";
        }
        String noBlock = sql.replaceAll("(?s)/\\*.*?\\*/", " ");
        return noBlock.replaceAll("(?m)--[^\\n]*", " ");
    }

    // ---------------------------------------------------------------- DAG 编排

    /**
     * 依赖解析（纯函数，可单测）：模型名（原样保留）→ 上游 ref 清单（模型 SQL 剥离 config 块后提取）。
     */
    public static Map<String, List<String>> buildDepsOf(List<JSONObject> models) {
        Map<String, List<String>> deps = new LinkedHashMap<>();
        if (models == null) {
            return deps;
        }
        for (JSONObject m : models) {
            if (m == null) {
                continue;
            }
            String name = m.getString("modelName");
            if (name == null || name.trim().isEmpty()) {
                continue;
            }
            String sql = Scd2MaterialRegistry.stripConfig(m.getString("modelSql"));
            deps.put(name.trim(), SqlModelCompiler.extractRefs(sql));
        }
        return deps;
    }

    /**
     * 未登记上游（纯函数，可单测）：返回「引用方 → 未登记 ref」清单（保序去重）——非空即拒绝执行。
     */
    public static List<String> unknownRefs(Map<String, List<String>> depsOf) {
        List<String> unknown = new ArrayList<>();
        if (depsOf == null) {
            return unknown;
        }
        List<String> known = new ArrayList<>();
        for (String name : depsOf.keySet()) {
            known.add(name == null ? "" : name.trim().toLowerCase(Locale.ROOT));
        }
        for (Map.Entry<String, List<String>> e : depsOf.entrySet()) {
            if (e.getValue() == null) {
                continue;
            }
            for (String ref : e.getValue()) {
                if (ref == null || ref.trim().isEmpty()) {
                    continue;
                }
                if (!known.contains(ref.trim().toLowerCase(Locale.ROOT))) {
                    String item = e.getKey() + " → " + ref;
                    if (!unknown.contains(item)) {
                        unknown.add(item);
                    }
                }
            }
        }
        return unknown;
    }

    /**
     * 拓扑排序（纯函数，可单测）：Kahn 算法——同层按模型登记顺序稳定出队；
     * 未登记上游 / 依赖成环（复用 SqlModelCompiler.detectCycle）→ 抛 IllegalArgumentException。
     *
     * @param depsOf 模型名 → 直接上游 ref 清单
     * @return 执行顺序（上游在前）
     */
    public static List<String> topologicalOrder(Map<String, List<String>> depsOf) {
        Map<String, List<String>> deps = depsOf == null ? new LinkedHashMap<String, List<String>>() : depsOf;
        List<String> unknown = unknownRefs(deps);
        if (!unknown.isEmpty()) {
            throw new IllegalArgumentException("存在未登记的上游模型: " + String.join(", ", unknown));
        }
        List<String> cycle = SqlModelCompiler.detectCycle(deps);
        if (!cycle.isEmpty()) {
            throw new IllegalArgumentException("模型依赖存在环: " + String.join(" → ", cycle));
        }
        Map<String, String> nameByLower = new LinkedHashMap<>();
        for (String name : deps.keySet()) {
            nameByLower.put(name == null ? "" : name.trim().toLowerCase(Locale.ROOT), name);
        }
        Map<String, Integer> indegree = new LinkedHashMap<>();
        Map<String, List<String>> children = new LinkedHashMap<>();
        for (String name : deps.keySet()) {
            indegree.put(name, Integer.valueOf(0));
            children.put(name, new ArrayList<String>());
        }
        for (Map.Entry<String, List<String>> e : deps.entrySet()) {
            if (e.getValue() == null) {
                continue;
            }
            Set<String> parents = new LinkedHashSet<>();
            for (String ref : e.getValue()) {
                if (ref == null || ref.trim().isEmpty()) {
                    continue;
                }
                String parent = nameByLower.get(ref.trim().toLowerCase(Locale.ROOT));
                if (parent != null && !parent.equals(e.getKey())) {
                    parents.add(parent);
                }
            }
            for (String parent : parents) {
                indegree.put(e.getKey(), Integer.valueOf(indegree.get(e.getKey()).intValue() + 1));
                children.get(parent).add(e.getKey());
            }
        }
        List<String> order = new ArrayList<>();
        List<String> ready = new ArrayList<>();
        for (Map.Entry<String, Integer> e : indegree.entrySet()) {
            if (e.getValue().intValue() == 0) {
                ready.add(e.getKey());
            }
        }
        while (!ready.isEmpty()) {
            String cur = ready.remove(0);
            order.add(cur);
            for (String child : children.get(cur)) {
                int left = indegree.get(child).intValue() - 1;
                indegree.put(child, Integer.valueOf(left));
                if (left == 0) {
                    ready.add(child);
                }
            }
        }
        if (order.size() != deps.size()) {
            throw new IllegalArgumentException("模型依赖存在环，无法生成执行顺序");
        }
        return order;
    }

    /**
     * 按目标模型清单过滤登记模型（纯函数，可单测）：目标清单空 → 全部（保持登记顺序）；
     * 目标含未登记模型 → 抛 IllegalArgumentException。
     */
    public static List<JSONObject> selectModels(List<JSONObject> models, List<String> targetModels) {
        List<JSONObject> out = new ArrayList<>();
        if (models == null) {
            return out;
        }
        List<String> wanted = new ArrayList<>();
        if (targetModels != null) {
            for (String t : targetModels) {
                if (t != null && !t.trim().isEmpty()) {
                    wanted.add(t.trim().toLowerCase(Locale.ROOT));
                }
            }
        }
        List<String> known = new ArrayList<>();
        for (JSONObject m : models) {
            if (m != null && m.getString("modelName") != null) {
                known.add(m.getString("modelName").trim().toLowerCase(Locale.ROOT));
            }
        }
        List<String> unknown = new ArrayList<>();
        for (String w : wanted) {
            if (!known.contains(w) && !unknown.contains(w)) {
                unknown.add(w);
            }
        }
        if (!unknown.isEmpty()) {
            throw new IllegalArgumentException("目标模型不存在（请先登记模型）: " + String.join(", ", unknown));
        }
        for (JSONObject m : models) {
            if (m == null || m.getString("modelName") == null) {
                continue;
            }
            String key = m.getString("modelName").trim().toLowerCase(Locale.ROOT);
            if (wanted.isEmpty() || wanted.contains(key)) {
                out.add(m);
            }
        }
        return out;
    }

    /**
     * 执行计划（纯函数，可单测）：目标模型过滤 → 依赖闭包自动补齐上游（全量登记模型范围内）→
     * 拓扑排序 → 计划条目（order / modelName / layerCode / targetTable / connectorId /
     * materialization / refs / dependsOn）；未登记上游 / 环 / 未知目标拒绝。
     */
    public static List<JSONObject> buildExecutionPlan(List<JSONObject> models, List<String> targetModels) {
        List<JSONObject> selected = selectModels(models, targetModels);
        Map<String, List<String>> allDeps = buildDepsOf(models);
        List<String> unknown = unknownRefs(allDeps);
        if (!unknown.isEmpty()) {
            throw new IllegalArgumentException("存在未登记的上游模型: " + String.join(", ", unknown));
        }
        List<String> cycle = SqlModelCompiler.detectCycle(allDeps);
        if (!cycle.isEmpty()) {
            throw new IllegalArgumentException("模型依赖存在环: " + String.join(" → ", cycle));
        }
        Map<String, String> nameByLower = new LinkedHashMap<>();
        Map<String, JSONObject> modelByLower = new LinkedHashMap<>();
        for (JSONObject m : models) {
            if (m == null || m.getString("modelName") == null) {
                continue;
            }
            String key = m.getString("modelName").trim().toLowerCase(Locale.ROOT);
            nameByLower.put(key, m.getString("modelName").trim());
            modelByLower.put(key, m);
        }
        Map<String, List<String>> depsByLower = new LinkedHashMap<>();
        for (Map.Entry<String, List<String>> e : allDeps.entrySet()) {
            depsByLower.put(e.getKey().toLowerCase(Locale.ROOT), e.getValue());
        }
        Set<String> closure = new LinkedHashSet<>();
        List<String> queue = new ArrayList<>();
        for (JSONObject m : selected) {
            String key = m.getString("modelName").trim().toLowerCase(Locale.ROOT);
            if (!closure.contains(key)) {
                closure.add(key);
                queue.add(key);
            }
        }
        while (!queue.isEmpty()) {
            String cur = queue.remove(0);
            List<String> refs = depsByLower.get(cur);
            if (refs == null) {
                continue;
            }
            for (String ref : refs) {
                if (ref == null || ref.trim().isEmpty()) {
                    continue;
                }
                String up = ref.trim().toLowerCase(Locale.ROOT);
                if (nameByLower.containsKey(up) && !closure.contains(up)) {
                    closure.add(up);
                    queue.add(up);
                }
            }
        }
        Map<String, List<String>> subDeps = new LinkedHashMap<>();
        for (Map.Entry<String, List<String>> e : allDeps.entrySet()) {
            if (closure.contains(e.getKey().trim().toLowerCase(Locale.ROOT))) {
                subDeps.put(e.getKey(), e.getValue());
            }
        }
        List<String> order = topologicalOrder(subDeps);
        List<JSONObject> plan = new ArrayList<>();
        int seq = 1;
        for (String name : order) {
            JSONObject m = modelByLower.get(name.toLowerCase(Locale.ROOT));
            JSONObject item = new JSONObject();
            item.put("order", Integer.valueOf(seq++));
            item.put("modelName", name);
            item.put("layerCode", m == null ? "" : String.valueOf(m.getString("layerCode")));
            item.put("targetTable", m == null || m.getString("targetTable") == null ? "" : m.getString("targetTable").trim());
            item.put("connectorId", m == null || m.getString("connectorId") == null ? "" : m.getString("connectorId").trim());
            String modelSql = m == null ? null : m.getString("modelSql");
            String savedMat = m == null ? null : m.getString("materialization");
            String mat = savedMat == null || savedMat.trim().isEmpty()
                    ? Scd2MaterialRegistry.resolveMaterialization(modelSql, null)
                    : Scd2MaterialRegistry.resolveMaterialization(modelSql, savedMat);
            item.put("materialization", mat);
            if (Scd2MaterialRegistry.MAT_SCD2.equals(mat)) {
                String rawKeys = "";
                JSONArray savedKeys = m == null ? null : m.getJSONArray("keyColumns");
                if (savedKeys != null && !savedKeys.isEmpty()) {
                    rawKeys = String.join(",", savedKeys.toJavaList(String.class));
                }
                JSONArray keyArr = new JSONArray();
                keyArr.addAll(Scd2ScheduleBridgeRegistry.resolveKeyColumns(modelSql, rawKeys));
                item.put("keyColumns", keyArr);
                String savedStrategy = m == null ? null : m.getString("scd2Strategy");
                item.put("scd2Strategy", Scd2ScheduleBridgeRegistry.resolveStrategy(modelSql, savedStrategy));
            }
            JSONArray refs = new JSONArray();
            if (subDeps.get(name) != null) {
                refs.addAll(subDeps.get(name));
            }
            item.put("refs", refs);
            item.put("dependsOn", refs);
            plan.add(item);
        }
        return plan;
    }

    /**
     * 上游失败阻塞集合（纯函数，可单测）：按执行顺序扫描——任一上游在 failed 或已被阻塞 →
     * 本模型记入阻塞集合（小写模型名）；失败模型自身不记入阻塞（由执行端记 FAILED）。
     */
    public static Set<String> blockedModels(List<String> order, Map<String, List<String>> depsOf,
                                            Set<String> failedNames) {
        Set<String> failedLower = new HashSet<>();
        if (failedNames != null) {
            for (String f : failedNames) {
                if (f != null && !f.trim().isEmpty()) {
                    failedLower.add(f.trim().toLowerCase(Locale.ROOT));
                }
            }
        }
        Map<String, List<String>> depsByLower = new LinkedHashMap<>();
        if (depsOf != null) {
            for (Map.Entry<String, List<String>> e : depsOf.entrySet()) {
                depsByLower.put(e.getKey().trim().toLowerCase(Locale.ROOT), e.getValue());
            }
        }
        Set<String> blocked = new LinkedHashSet<>();
        if (order == null) {
            return blocked;
        }
        for (String name : order) {
            if (name == null || name.trim().isEmpty()) {
                continue;
            }
            String key = name.trim().toLowerCase(Locale.ROOT);
            if (failedLower.contains(key)) {
                continue;
            }
            List<String> refs = depsByLower.get(key);
            if (refs == null) {
                continue;
            }
            for (String ref : refs) {
                if (ref == null || ref.trim().isEmpty()) {
                    continue;
                }
                String up = ref.trim().toLowerCase(Locale.ROOT);
                if (failedLower.contains(up) || blocked.contains(up)) {
                    blocked.add(key);
                    break;
                }
            }
        }
        return blocked;
    }

    // ---------------------------------------------------------------- 物化语句

    /**
     * 标识符引用（纯函数，可单测）：Oracle 无引号（大写折叠）/ MySQL 反引号 / 其他双引号——与
     * Scd2MaterializeRegistry.buildStagingSql 方言一致。
     */
    public static String quoteIdent(String connectorType, String table) {
        String type = connectorType == null ? "" : connectorType.toUpperCase(Locale.ROOT);
        String t = table == null ? "" : table.trim();
        if (type.contains("ORACLE")) {
            return t;
        }
        if (type.contains("MYSQL")) {
            return "`" + t + "`";
        }
        return "\"" + t + "\"";
    }

    /**
     * 物化语句生成（纯函数，可单测）：FULL → [DROP TABLE 目标表, CREATE TABLE 目标表 AS 编译SQL]
     * （DROP 失败由执行端忽略——首次执行目标表尚不存在）；INCREMENTAL → [INSERT INTO 目标表 编译SQL]。
     */
    public static List<String> buildMaterializeStatements(String connectorType, String targetTable,
                                                          String compiledSql, String materialization) {
        List<String> stmts = new ArrayList<>();
        String target = quoteIdent(connectorType, targetTable);
        String sql = compiledSql == null ? "" : compiledSql.trim();
        if ("INCREMENTAL".equalsIgnoreCase(materialization == null ? "" : materialization.trim())) {
            stmts.add("INSERT INTO " + target + " " + sql);
            return stmts;
        }
        stmts.add("DROP TABLE " + target);
        stmts.add("CREATE TABLE " + target + " AS " + sql);
        return stmts;
    }

    // ---------------------------------------------------------------- 轮次与播报

    /** 模型执行条目（纯函数，可单测）：modelName / status / targetTable / materialization / durationMs / rowCount / error */
    public static JSONObject buildItemResult(String modelName, String status, String targetTable,
                                             String materialization, long durationMs, Long rowCount, String error) {
        JSONObject item = new JSONObject();
        item.put("modelName", safe(modelName));
        item.put("status", status == null ? STATUS_FAILED : status);
        item.put("targetTable", safe(targetTable));
        item.put("materialization", safe(materialization));
        item.put("durationMs", Long.valueOf(Math.max(durationMs, 0L)));
        item.put("rowCount", rowCount);
        item.put("error", error == null ? "" : error);
        return item;
    }

    /**
     * 轮次构造（纯函数，可单测）：items 为逐模型执行条目——统计成功 / 失败 / 跳过 + 执行顺序 + 播报行。
     */
    public static JSONObject buildRunRound(List<JSONObject> items, long now, long durationMs) {
        int total = 0;
        int success = 0;
        int failed = 0;
        int skipped = 0;
        List<String> order = new ArrayList<>();
        if (items != null) {
            for (JSONObject it : items) {
                if (it == null) {
                    continue;
                }
                total++;
                String status = it.getString("status");
                if (STATUS_SUCCESS.equals(status)) {
                    success++;
                } else if (STATUS_FAILED.equals(status)) {
                    failed++;
                } else {
                    skipped++;
                }
                order.add(safe(it.getString("modelName")));
            }
        }
        JSONObject round = new JSONObject();
        round.put("runAt", Long.valueOf(now));
        round.put("totalModels", Integer.valueOf(total));
        round.put("successCount", Integer.valueOf(success));
        round.put("failedCount", Integer.valueOf(failed));
        round.put("skippedCount", Integer.valueOf(skipped));
        round.put("durationMs", Long.valueOf(Math.max(durationMs, 0L)));
        round.put("order", order);
        round.put("items", items == null ? new ArrayList<JSONObject>() : items);
        round.put("allSuccess", Boolean.valueOf(failed == 0 && skipped == 0 && total > 0));
        round.put("summaryLine", formatRunLine(round));
        return round;
    }

    /**
     * 执行播报行（纯函数，可单测）：
     * 「执行 2 模型 · 成功 2 · 失败 0 · 跳过 0 · 耗时 185ms · 顺序 a → b」。
     */
    public static String formatRunLine(JSONObject round) {
        if (round == null) {
            return "无执行记录";
        }
        StringBuilder sb = new StringBuilder();
        sb.append("执行 ").append(round.getIntValue("totalModels")).append(" 模型");
        sb.append(" · 成功 ").append(round.getIntValue("successCount"));
        sb.append(" · 失败 ").append(round.getIntValue("failedCount"));
        sb.append(" · 跳过 ").append(round.getIntValue("skippedCount"));
        sb.append(" · 耗时 ").append(round.getLongValue("durationMs")).append("ms");
        JSONArray order = round.getJSONArray("order");
        if (order != null && !order.isEmpty()) {
            List<String> names = order.toJavaList(String.class);
            sb.append(" · 顺序 ").append(String.join(" → ", names));
        }
        return sb.toString();
    }

    /**
     * 轮次历史合并（纯函数，可单测）：新轮次插头部（新 → 旧），环形截断 maxKeep。
     */
    public static List<JSONObject> mergeRounds(List<JSONObject> rounds, JSONObject newRound, int maxKeep) {
        List<JSONObject> out = new ArrayList<>();
        if (newRound != null) {
            out.add(newRound);
        }
        if (rounds != null) {
            for (JSONObject r : rounds) {
                if (r != null) {
                    out.add(r);
                }
            }
        }
        int keep = maxKeep <= 0 ? MAX_ROUNDS : maxKeep;
        if (out.size() > keep) {
            out = new ArrayList<>(out.subList(0, keep));
        }
        return out;
    }

    /**
     * 轮次筛选（纯函数，可单测）：新 → 旧；onlyFailed=true 仅保留有失败或跳过的轮次；
     * limit 缺省 10 / 上限 50。
     */
    public static List<JSONObject> filterRounds(List<JSONObject> rounds, boolean onlyFailed, int limit) {
        List<JSONObject> out = new ArrayList<>();
        if (rounds == null) {
            return out;
        }
        int keep = limit <= 0 ? DEFAULT_HISTORY_LIMIT : Math.min(limit, MAX_HISTORY_LIMIT);
        for (JSONObject r : rounds) {
            if (r == null) {
                continue;
            }
            if (onlyFailed && r.getIntValue("failedCount") + r.getIntValue("skippedCount") <= 0) {
                continue;
            }
            out.add(r);
            if (out.size() >= keep) {
                break;
            }
        }
        return out;
    }

    /**
     * 调度播报行（纯函数，可单测）：
     * 「SQL 建模调度 启用 · 周期 60 分钟 · 目标 全部 · 最近 01-02 06:20 执行 2 模型（成功 2 · 失败 0 · 跳过 0）· 历史 1 轮」。
     */
    public static String formatScheduleLine(JSONObject schedule, List<JSONObject> rounds) {
        if (schedule == null) {
            return "SQL 建模调度 未配置";
        }
        boolean enabled = schedule.getBooleanValue("enabled");
        int interval = schedule.getIntValue("intervalMinutes");
        JSONArray targets = schedule.getJSONArray("targetModels");
        int targetCount = targets == null ? 0 : targets.size();
        StringBuilder sb = new StringBuilder();
        sb.append("SQL 建模调度 ").append(enabled ? "启用" : "停用");
        sb.append(" · 周期 ").append(interval <= 0 ? DEFAULT_INTERVAL_MINUTES : interval).append(" 分钟");
        sb.append(" · 目标 ").append(targetCount == 0 ? "全部" : targetCount + " 个");
        int roundCount = rounds == null ? 0 : rounds.size();
        if (roundCount == 0 || rounds.get(0) == null) {
            sb.append(" · 尚无轮次");
            return sb.toString();
        }
        JSONObject latest = rounds.get(0);
        sb.append(" · 最近 ").append(formatRunTime(latest.getLongValue("runAt")));
        sb.append(" 执行 ").append(latest.getIntValue("totalModels")).append(" 模型");
        sb.append("（成功 ").append(latest.getIntValue("successCount"))
                .append(" · 失败 ").append(latest.getIntValue("failedCount"))
                .append(" · 跳过 ").append(latest.getIntValue("skippedCount")).append("）");
        sb.append(" · 历史 ").append(roundCount).append(" 轮");
        return sb.toString();
    }

    private static String safe(String raw) {
        if (raw == null) {
            return "";
        }
        return raw.trim();
    }
}
