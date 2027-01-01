/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.biz.warehouse;

import com.alibaba.fastjson2.JSONObject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import javax.annotation.Resource;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Wave203：dbt 风格 SQL 建模服务（方向 C——模型 SQL 登记与编译，产物交既有 ETL 管道 SQL 节点执行）。
 *
 * <p>整合原则（用户意见「不要重复开发」）：模型登记复用数仓分层模型目录（WarehouseModelService
 * 持久化层），SQL 编译为独立纯函数（SqlModelCompiler），执行层未来直接挂 ETL 管道
 * TYPE_SQL 节点——本服务只做「登记 + 编译预览 + 依赖校验」。</p>
 *
 * @author DBDataSync
 * @version 2.1.7
 * @date 2026-12-31
 */
@Service("sqlModelService")
public class SqlModelService {

    private final Logger logger = LoggerFactory.getLogger(getClass());

    @Resource
    private WarehouseModelService warehouseModelService;

    /**
     * 编译预览（只读）：模型 SQL 的 ref 解析 + 增量条件展开 + 依赖/环校验。
     *
     * @param params modelSql（模型 SQL——必填）/incrementalWhere（增量条件——可选）
     * @return {compiledSql, materialization, refs, cycleFree}
     */
    public JSONObject compilePreview(Map<String, String> params) {
        String modelSql = params.get("modelSql");
        if (modelSql == null || modelSql.trim().isEmpty()) {
            throw new IllegalArgumentException("模型 SQL 不能为空");
        }
        String incrementalWhere = params.get("incrementalWhere");
        // 1) 上游注册表（数仓分层模型目录——模型名 → 表名）
        Map<String, String> registry = new LinkedHashMap<>();
        JSONObject list = warehouseModelService.list(new LinkedHashMap<String, String>());
        Object models = list == null ? null : list.get("models");
        if (models instanceof List) {
            for (Object mo : (List<?>) models) {
                if (mo instanceof JSONObject) {
                    JSONObject m = (JSONObject) mo;
                    String name = m.getString("modelName");
                    String table = m.getString("tableName");
                    if (name != null && table != null) {
                        registry.put(name, table);
                    }
                }
            }
        }
        // 2) 依赖提取 + 编译
        List<String> refs = SqlModelCompiler.extractRefs(modelSql);
        String compiled = SqlModelCompiler.compile(modelSql, registry, incrementalWhere);
        // 3) 物化策略
        String materialization = SqlModelCompiler.materializationOf(modelSql);
        JSONObject out = new JSONObject();
        out.put("compiledSql", compiled);
        out.put("materialization", materialization);
        out.put("refs", refs);
        out.put("registeredModels", registry.size());
        out.put("cycleFree", SqlModelCompiler.detectCycle(buildDepsOf(refs, registry)).isEmpty());
        out.put("exampleSql", SqlModelCompiler.exampleSql());
        return out;
    }

    /** 单模型依赖视图（本模型 → refs；上游无下游依赖——单层 DAG 检查） */
    private Map<String, List<String>> buildDepsOf(List<String> refs, Map<String, String> registry) {
        Map<String, List<String>> deps = new LinkedHashMap<>();
        deps.put("__self__", refs == null ? new ArrayList<String>() : refs);
        return deps;
    }
}
