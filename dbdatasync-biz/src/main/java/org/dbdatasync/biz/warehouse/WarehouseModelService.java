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
import java.util.UUID;

/**
 * Wave198：数仓模型目录（WarehouseModelService——JSON 落盘模式，与归档调度同风格）。
 *
 * <p>模型目录：模型（表）与数仓分层的登记关系（modelName/layer/tableName/description/topic
 * 主题域可选）——SCD2 拉链表登记为 DWD 层模型、同步落地表登记 ODS——为方向 B 后续
 * 分层血缘视图与建模任务提供目录元数据。</p>
 *
 * @author DBDataSync
 * @version 2.1.7
 * @date 2026-12-31
 */
@Service("warehouseModelService")
public class WarehouseModelService {

    private final Logger logger = LoggerFactory.getLogger(getClass());

    /** 模型目录落盘文件（run 目录 data/——与 llm-config/archive-schedule 同区） */
    private static final File STORE = new File("/datasync/run-wave32/data/warehouse-models.json");

    /**
     * 模型登记（upsert by id——id 空则新建）。
     *
     * @return 保存后的模型条目（含 id）
     */
    public synchronized JSONObject save(Map<String, String> params) {
        String modelName = trimToNull(params.get("modelName"));
        String layerCode = trimToNull(params.get("layerCode"));
        String tableName = trimToNull(params.get("tableName"));
        String description = trimToNull(params.get("description"));
        String topic = trimToNull(params.get("topic"));
        // 命名规范校验（Wave198 纯函数）
        String error = WarehouseLayerRegistry.validateModelEntry(modelName, layerCode, tableName);
        if (!error.isEmpty()) {
            throw new IllegalArgumentException(error);
        }
        List<JSONObject> models = loadModels();
        JSONObject entry = null;
        String id = trimToNull(params.get("id"));
        if (id != null) {
            for (JSONObject m : models) {
                if (id.equals(m.getString("id"))) {
                    entry = m;
                    break;
                }
            }
        }
        if (entry == null) {
            entry = new JSONObject();
            entry.put("id", UUID.randomUUID().toString());
            models.add(entry);
        }
        entry.put("modelName", modelName);
        entry.put("layerCode", WarehouseLayerRegistry.normalizeLayerCode(layerCode));
        entry.put("tableName", tableName);
        entry.put("description", description == null ? "" : description);
        entry.put("topic", topic == null ? "" : topic);
        entry.put("updateTime", System.currentTimeMillis());
        persist(models);
        return entry;
    }

    /**
     * 模型目录查询：可选 layerCode 过滤（层视图）与 searchKey（模型名/表名/主题域模糊）。
     */
    public JSONObject list(Map<String, String> params) {
        String layerCode = WarehouseLayerRegistry.normalizeLayerCode(params.get("layerCode"));
        String searchKey = trimToNull(params.get("searchKey"));
        List<JSONObject> all = loadModels();
        List<JSONObject> matched = new ArrayList<>();
        String lower = searchKey == null ? "" : searchKey.toLowerCase();
        for (JSONObject m : all) {
            if (layerCode != null && !layerCode.equals(m.getString("layerCode"))) {
                continue;
            }
            if (!lower.isEmpty()) {
                String blob = (m.getString("modelName") + " " + m.getString("tableName") + " "
                        + m.getString("topic")).toLowerCase();
                if (!blob.contains(lower)) {
                    continue;
                }
            }
            matched.add(m);
        }
        JSONObject out = new JSONObject();
        out.put("total", matched.size());
        out.put("models", matched);
        out.put("layers", WarehouseLayerRegistry.LAYERS);
        return out;
    }

    /** 模型删除（by id） */
    public synchronized JSONObject remove(String id) {
        if (id == null || id.trim().isEmpty()) {
            throw new IllegalArgumentException("模型 ID 不能为空");
        }
        List<JSONObject> models = loadModels();
        boolean removed = models.removeIf(m -> id.equals(m.getString("id")));
        if (!removed) {
            throw new IllegalArgumentException("模型不存在: " + id);
        }
        persist(models);
        JSONObject out = new JSONObject();
        out.put("removed", id);
        out.put("total", models.size());
        return out;
    }

    /** 层定义（只读——前端下拉/视图） */
    public List<Map<String, Object>> layers() {
        return WarehouseLayerRegistry.LAYERS;
    }

    /** 读目录（空文件容错返回空清单） */
    private List<JSONObject> loadModels() {
        try {
            if (!STORE.exists() || STORE.length() == 0) {
                return new ArrayList<>();
            }
            String json = FileUtils.readFileToString(STORE, StandardCharsets.UTF_8);
            JSONObject root = JSON.parseObject(json);
            JSONArray arr = root.getJSONArray("models");
            List<JSONObject> models = new ArrayList<>();
            if (arr != null) {
                for (int i = 0; i < arr.size(); i++) {
                    models.add(arr.getJSONObject(i));
                }
            }
            return models;
        } catch (Exception e) {
            logger.warn("模型目录读取失败（回退空目录）: {}", e.getMessage());
            return new ArrayList<>();
        }
    }

    /** 持久化（原子写——Wave207 修复：moveFile 目标已存在时报 Destination exists，先删目标再 move） */
    private void persist(List<JSONObject> models) {
        try {
            STORE.getParentFile().mkdirs();
            JSONObject root = new JSONObject();
            root.put("models", models);
            File tmp = new File(STORE.getAbsolutePath() + ".tmp");
            FileUtils.writeStringToFile(tmp, root.toJSONString(), StandardCharsets.UTF_8);
            if (STORE.exists()) {
                FileUtils.deleteQuietly(STORE);
            }
            FileUtils.moveFile(tmp, STORE);
        } catch (Exception e) {
            throw new IllegalArgumentException("模型目录保存失败: " + e.getMessage());
        }
    }

    private static String trimToNull(String raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
