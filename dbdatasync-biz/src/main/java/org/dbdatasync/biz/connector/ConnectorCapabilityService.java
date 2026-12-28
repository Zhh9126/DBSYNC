/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.biz.connector;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import org.dbdatasync.connector.base.ConnectorFactory;
import org.springframework.stereotype.Service;

import javax.annotation.Resource;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Wave78：数据库支持能力矩阵（对标 NineData 数据源支持页）。
 *
 * <p>向【连接管理】页面提供 24 个库型（22 个既有 SPI 连接器 + Wave78 新增 openGauss / GaussDB）
 * 的能力全景：是否可作源 / 目标、全量迁移、增量（CDC）、结构迁移，与分类说明。矩阵只声明
 * <b>已注册连接器的真实能力</b>——{@link #matrix(Collection)} 会与运行时 SPI 注册类型交叉校验，
 * 矩阵多报（matrixOnly）或注册缺矩阵（noMatrix）都会原样返回，供接口自检与单测拦截。</p>
 *
 * <p>能力判定依据：关系型 JDBC 连接器（继承 AbstractDatabaseConnector / MySQLConnector /
 * OracleConnector / PostgreSQLConnector）天然具备全量读写、结构迁移与数据对比；log 型
 * Listener（binlog / LogMiner / 逻辑复制 / Trigger / ChangeStream / 消息消费）计为增量 CDC，
 * 仅 Timing 定时轮询（TiDB / openGauss / GaussDB 等）不计。</p>
 */
@Service("connectorCapabilityService")
public class ConnectorCapabilityService {

    /** 分类白名单（顺序即展示顺序） */
    private static final List<String> CATEGORIES =
            Collections.unmodifiableList(Arrays.asList("关系型", "分析型", "NoSQL", "消息", "文件", "接口"));

    /**
     * 矩阵条目：{type, category, source, target, fullSync, cdc, schemaSync, note}（1=支持，0=不支持）。
     * 顺序：关系型 → 分析型 → NoSQL → 消息 → 文件 → 接口。
     */
    private static final String[][] MATRIX = {
            // ---------- 关系型（同构 / 异构互迁 + CDC） ----------
            {"MySQL", "关系型", "1", "1", "1", "1", "1", "binlog 实时增量；源/目标全能力"},
            {"TiDB", "关系型", "1", "1", "1", "0", "1", "MySQL 协议；增量仅定时轮询（TiCDC 通道未接）"},
            {"PostgreSQL", "关系型", "1", "1", "1", "1", "1", "逻辑复制实时增量；源/目标全能力"},
            {"openGauss", "关系型", "1", "1", "1", "0", "1", "Wave78 新增；PG 线协议兼容，增量仅定时轮询"},
            {"GaussDB", "关系型", "1", "1", "1", "0", "1", "Wave78 新增；华为 PG 系，增量仅定时轮询"},
            {"Kingbase", "关系型", "1", "1", "1", "1", "1", "人大金仓；日志实时增量"},
            {"Oracle", "关系型", "1", "1", "1", "1", "1", "LogMiner 实时增量；源/目标全能力"},
            {"SqlServer", "关系型", "1", "1", "1", "1", "1", "CDC 实时增量"},
            {"Dameng", "关系型", "1", "1", "1", "1", "1", "达梦；日志实时增量"},
            {"OceanBase", "关系型", "1", "1", "1", "1", "1", "MySQL 模式；binlog 兼容实时增量"},
            {"OceanBaseOracle", "关系型", "1", "1", "1", "0", "1", "Oracle 模式；增量仅定时轮询"},
            {"H2", "关系型", "1", "1", "1", "1", "1", "Trigger 型 CDC；嵌入式 / 元库"},
            {"SQLite", "关系型", "1", "1", "1", "1", "1", "Trigger 型 CDC；轻量单文件库"},
            // ---------- 分析型（全量入仓为主） ----------
            {"ClickHouse", "分析型", "1", "1", "1", "0", "0", "列存分析库；全量批量读写"},
            {"Doris", "分析型", "1", "1", "1", "0", "0", "MySQL 协议；分析型目标为主"},
            {"StarRocks", "分析型", "1", "1", "1", "0", "0", "MySQL 协议；分析型目标为主"},
            {"DuckDB", "分析型", "1", "1", "1", "0", "0", "嵌入式分析库；本地全量读写"},
            // ---------- NoSQL ----------
            {"MongoDB", "NoSQL", "1", "1", "1", "1", "0", "Change Stream 实时增量；文档模型"},
            {"Redis", "NoSQL", "1", "1", "1", "0", "0", "Wave32 起支持源端全量读取（SCAN 分页、键空间抽象为 redis_kv 半结构化表，无断点游标重跑整表重读）"},
            {"Elasticsearch", "NoSQL", "1", "1", "1", "0", "0", "REST / scroll 批量读写；索引写入为主"},
            // ---------- 消息 ----------
            {"Kafka", "消息", "1", "1", "0", "1", "0", "消息源 / 目标；消费即增量"},
            {"RocketMQ", "消息", "1", "1", "0", "1", "0", "消息源 / 目标；消费即增量"},
            // ---------- 文件 / 接口 ----------
            {"File", "文件", "1", "1", "1", "0", "0", "CSV 等文本文件读写"},
            {"Http", "接口", "1", "0", "1", "0", "0", "HTTP 拉取源（WebHook 目标未开放）"}
    };

    @Resource
    private ConnectorFactory connectorFactory;

    /**
     * 能力矩阵（运行时）：以 SPI 注册类型交叉校验。
     *
     * @return {items:[{type,category,source,target,fullSync,cdc,schemaSync,note}],
     * total, categorySummary:{类别:数量}, registeredTypes:[...],
     * matrixOnly:[虚报类型], noMatrix:[注册但矩阵缺失类型]}
     */
    public JSONObject matrix() {
        Set<String> registered = connectorFactory == null
                ? Collections.<String>emptySet()
                : connectorFactory.getConnectorTypeAll();
        return matrix(registered);
    }

    /**
     * 能力矩阵（静态逻辑，可单测）：matrixOnly 与 noMatrix 均应为空（矩阵与注册完全一致）。
     */
    public static JSONObject matrix(Collection<String> registeredTypes) {
        Set<String> registered = registeredTypes == null
                ? Collections.<String>emptySet() : new LinkedHashSet<String>(registeredTypes);

        JSONArray items = new JSONArray();
        Map<String, Integer> categorySummary = new LinkedHashMap<String, Integer>();
        for (String[] row : MATRIX) {
            JSONObject item = new JSONObject();
            item.put("type", row[0]);
            item.put("category", row[1]);
            item.put("source", "1".equals(row[2]));
            item.put("target", "1".equals(row[3]));
            item.put("fullSync", "1".equals(row[4]));
            item.put("cdc", "1".equals(row[5]));
            item.put("schemaSync", "1".equals(row[6]));
            item.put("note", row[7]);
            items.add(item);
            Integer cnt = categorySummary.get(row[1]);
            categorySummary.put(row[1], cnt == null ? 1 : cnt + 1);
        }

        JSONObject out = new JSONObject();
        out.put("items", items);
        out.put("total", items.size());
        out.put("categorySummary", categorySummary);
        out.put("registeredTypes", new JSONArray(new TreeSet<String>(registered)));
        out.put("matrixOnly", diff(matrixTypes(), registered));
        out.put("noMatrix", diff(registered, matrixTypes()));        return out;
    }

    /** 矩阵声明的全部类型（有序去重） */
    public static List<String> matrixTypes() {
        Set<String> types = new LinkedHashSet<String>();
        for (String[] row : MATRIX) {
            types.add(row[0]);
        }
        return new ArrayList<String>(types);
    }

    /** 分类白名单 */
    public static List<String> categories() {
        return CATEGORIES;
    }

    private static JSONArray diff(Collection<String> from, Collection<String> to) {
        JSONArray arr = new JSONArray();
        for (String t : new TreeSet<String>(from)) {
            if (!to.contains(t)) {
                arr.add(t);
            }
        }
        return arr;
    }
}
