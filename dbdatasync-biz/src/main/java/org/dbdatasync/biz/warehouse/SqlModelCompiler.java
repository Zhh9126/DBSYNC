/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.biz.warehouse;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Wave203：dbt 风格 SQL 建模纯函数支撑（数仓方向 C——在既有 ETL 管道基础上整合）。
 *
 * <p>模型 SQL 中的 <code>{{ ref('上游模型名') }}</code> 占位符解析为对上游模型表的
 * 物理表名引用（分层依赖按模型目录推导）；增量条件占位 <code>{{ incremental_where() }}</code>
 * 展开为合法 SQL 片段——编译产物可直接交给既有 ETL 管道的 SQL 节点执行（不另起炉灶）。</p>
 *
 * @author DBDataSync
 * @version 2.1.7
 * @date 2026-12-31
 */
public final class SqlModelCompiler {

    private SqlModelCompiler() {
    }

    /** ref 占位符模式：{{ ref('name') }} / {{ ref("name") }}（容错空白） */
    static final Pattern REF_PATTERN = Pattern.compile("\\{\\{\\s*ref\\s*\\(\\s*['\"]([^'\"]+)['\"]\\s*\\)\\s*\\}\\}");

    /** 增量条件占位符模式：{{ incremental_where() }} */
    static final Pattern INCREMENTAL_PATTERN = Pattern.compile("\\{\\{\\s*incremental_where\\s*\\(\\s*\\)\\s*\\}\\}");

    /**
     * 编译模型 SQL（静态纯函数，可单测）：ref 占位替换 + 增量条件展开。
     *
     * @param modelSql       模型 SQL（含占位符）
     * @param modelTableOf   模型名 → 物理表名映射（上游依赖注册表——通常来自数仓模型目录）
     * @param incrementalWhere 增量 WHERE 条件（null/空 = 全量重建——占位符替换为恒真 1=1）
     * @return 编译后可执行 SQL
     * @throws IllegalArgumentException 存在未注册上游模型（ref 名不在映射中）
     */
    static String compile(String modelSql, Map<String, String> modelTableOf, String incrementalWhere) {
        if (modelSql == null) {
            return "";
        }
        Map<String, String> registry = modelTableOf == null ? new LinkedHashMap<String, String>() : modelTableOf;
        // 1) ref 占位替换（大小写归一匹配模型名）
        Map<String, String> lowerRegistry = new LinkedHashMap<String, String>();
        for (Map.Entry<String, String> e : registry.entrySet()) {
            lowerRegistry.put(e.getKey() == null ? "" : e.getKey().toLowerCase(), e.getValue());
        }
        Matcher m = REF_PATTERN.matcher(modelSql);
        StringBuffer out = new StringBuffer();
        while (m.find()) {
            String refName = m.group(1);
            String table = lowerRegistry.get(refName.toLowerCase());
            if (table == null || table.trim().isEmpty()) {
                throw new IllegalArgumentException("未注册的上游模型: " + refName + "（请先在数仓分层登记该模型）");
            }
            m.appendReplacement(out, Matcher.quoteReplacement(table));
        }
        m.appendTail(out);
        // 2) 增量条件展开（空 = 全量重建恒真）
        String cond = incrementalWhere == null || incrementalWhere.trim().isEmpty()
                ? "1 = 1" : incrementalWhere.trim();
        return INCREMENTAL_PATTERN.matcher(out.toString()).replaceAll(Matcher.quoteReplacement(cond));
    }

    /**
     * 依赖解析（静态纯函数，可单测）：提取模型 SQL 的全部 ref 上游模型名（编译前依赖检查/DAG 拓扑用）。
     *
     * @return 上游模型名清单（出现顺序去重）
     */
    static List<String> extractRefs(String modelSql) {
        List<String> refs = new ArrayList<>();
        if (modelSql == null) {
            return refs;
        }
        Matcher m = REF_PATTERN.matcher(modelSql);
        while (m.find()) {
            String name = m.group(1);
            if (!refs.contains(name)) {
                refs.add(name);
            }
        }
        return refs;
    }

    /**
     * 拓扑校验（静态纯函数，可单测）：模型依赖表（模型名 → 上游清单）成环检测（dbt DAG 约束——环即拒绝编译）。
     *
     * @param depsOf 模型名 → 直接上游依赖清单
     * @return 环上模型名（空清单 = 无环合法）
     */
    static List<String> detectCycle(Map<String, List<String>> depsOf) {
        Map<String, List<String>> deps = depsOf == null ? new LinkedHashMap<String, List<String>>() : depsOf;
        Map<String, Integer> state = new LinkedHashMap<>(); // 0=未访问 1=访问中 2=完成
        List<String> cycle = new ArrayList<>();
        for (String node : deps.keySet()) {
            if (visit(node, deps, state, cycle)) {
                return cycle;
            }
        }
        return cycle;
    }

    /** DFS 访问（访问中遇回边即成环） */
    private static boolean visit(String node, Map<String, List<String>> deps, Map<String, Integer> state, List<String> cycle) {
        Integer s = state.get(node);
        if (s != null && s == 2) {
            return false;
        }
        if (s != null && s == 1) {
            cycle.add(node);
            return true;
        }
        state.put(node, 1);
        List<String> ups = deps.get(node);
        if (ups != null) {
            for (String up : ups) {
                if (visit(up, deps, state, cycle)) {
                    cycle.add(0, node);
                    return true;
                }
            }
        }
        state.put(node, 2);
        return false;
    }

    /**
     * 物化策略判定（静态纯函数，可单测）：SQL 含 incremental_where 占位 = 增量模型；
     * 否则全量重建（create or replace 语义）。
     */
    static String materializationOf(String modelSql) {
        if (modelSql != null && INCREMENTAL_PATTERN.matcher(modelSql).find()) {
            return "INCREMENTAL";
        }
        return "FULL";
    }

    /** 示例模板（登记页引导文案用——非执行） */
    static String exampleSql() {
        return "SELECT o.id, o.amount FROM {{ ref('dwd_order') }} o WHERE {{ incremental_where() }}";
    }
}
