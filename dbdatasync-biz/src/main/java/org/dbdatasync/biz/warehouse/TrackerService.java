/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.biz.warehouse;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import org.apache.commons.io.FileUtils;
import org.dbdatasync.connector.base.ConnectorFactory;
import org.dbdatasync.parser.ProfileComponent;
import org.dbdatasync.parser.util.ConnectorServiceContextUtil;
import org.dbdatasync.sdk.connector.ConnectorInstance;
import org.dbdatasync.sdk.connector.DefaultConnectorServiceContext;
import org.dbdatasync.sdk.connector.database.DatabaseConnectorInstance;
import org.dbdatasync.sdk.model.ConnectorConfig;
import org.dbdatasync.sdk.spi.ConnectorService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import javax.annotation.Resource;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Wave218：表数据追踪服务（对标数据管理平台「数据追踪」——表级行数与结构变化审计）。
 *
 * <p>追踪目标落盘 warehouse-trackers.json（targets 数组 + snapshots 按目标键分组——原子写）；
 * 采集快照（JDBC COUNT + 列清单——Oracle user_tab_columns / 其他 information_schema）后与上一快照
 * 差异对比（行数 delta/变化率 + 列增删 + 类型变化 + NONE/MINOR/MAJOR 定级）；每目标环形保留 20 条。</p>
 *
 * @author DBDataSync
 * @version 2.2.1
 * @date 2027-01-02
 */
@Service("trackerService")
public class TrackerService {

    private final Logger logger = LoggerFactory.getLogger(getClass());

    /** 追踪落盘文件（targets 数组 + snapshots 按目标键分组） */
    private static final File STORE = new File("/datasync/run-wave32/data/warehouse-trackers.json");

    @Resource
    private ProfileComponent profileComponent;

    @Resource
    private ConnectorFactory connectorFactory;

    /**
     * 追踪目标列表（只读）：目标数组 + 每目标快照数与最近快照摘要。
     */
    public JSONObject list() {
        JSONObject root = loadRoot();
        List<JSONObject> targets = targetsOf(root);
        JSONObject snapshots = snapshotsOf(root);
        JSONArray out = new JSONArray();
        for (JSONObject t : targets) {
            if (t == null) {
                continue;
            }
            JSONObject copy = new JSONObject();
            copy.putAll(t);
            String key = t.getString("targetKey");
            List<JSONObject> snaps = snapsForKey(snapshots, key);
            copy.put("snapshotCount", snaps.size());
            copy.put("latestSnapshot", snaps.isEmpty() ? null : snaps.get(0));
            out.add(copy);
        }
        JSONObject result = new JSONObject();
        result.put("targets", out);
        result.put("total", out.size());
        return result;
    }

    /**
     * 添加追踪目标（写）：connectorId/schema/table 校验 + 目标键 upsert；不立即采集（采集走 snapshot）。
     */
    public synchronized JSONObject add(Map<String, String> params) {
        JSONObject p = params == null ? new JSONObject() : new JSONObject(params);
        String connectorId = trimToNull(p.getString("connectorId"));
        String schema = trimToNull(p.getString("schema"));
        String table = trimToNull(p.getString("table"));
        TrackerRegistry.validateTarget(connectorId, schema, table);
        String key = TrackerRegistry.targetKey(connectorId, schema, table);
        JSONObject root = loadRoot();
        List<JSONObject> targets = targetsOf(root);
        JSONObject found = null;
        for (JSONObject t : targets) {
            if (t != null && key.equals(t.getString("targetKey"))) {
                found = t;
                break;
            }
        }
        if (found == null) {
            found = new JSONObject();
            found.put("targetKey", key);
            found.put("createTime", System.currentTimeMillis());
            targets.add(found);
        }
        found.put("connectorId", connectorId);
        found.put("schema", schema == null ? "" : schema);
        found.put("table", table);
        found.put("updateTime", System.currentTimeMillis());
        root.put("targets", targets);
        persist(root);
        JSONObject out = new JSONObject();
        out.put("targetKey", key);
        out.put("added", true);
        return out;
    }

    /**
     * 删除追踪目标（写）：目标与该键下快照一并移除。
     */
    public synchronized JSONObject remove(Map<String, String> params) {
        JSONObject p = params == null ? new JSONObject() : new JSONObject(params);
        String key = trimToNull(p.getString("targetKey"));
        if (key == null) {
            throw new IllegalArgumentException("targetKey 不能为空");
        }
        JSONObject root = loadRoot();
        List<JSONObject> targets = targetsOf(root);
        List<JSONObject> kept = new ArrayList<>();
        for (JSONObject t : targets) {
            if (t == null || !key.equals(t.getString("targetKey"))) {
                kept.add(t);
            }
        }
        JSONObject snapshots = snapshotsOf(root);
        snapshots.remove(key);
        root.put("targets", kept);
        root.put("snapshots", snapshots);
        persist(root);
        JSONObject out = new JSONObject();
        out.put("targetKey", key);
        out.put("removed", true);
        return out;
    }

    /**
     * 采集快照（写——单目标或全部）：JDBC COUNT + 列清单 → 快照入环形 → 与上一快照差异返回。
     */
    public synchronized JSONObject snapshot(Map<String, String> params) {
        JSONObject p = params == null ? new JSONObject() : new JSONObject(params);
        String key = trimToNull(p.getString("targetKey"));
        JSONObject root = loadRoot();
        List<JSONObject> targets = targetsOf(root);
        List<JSONObject> collected = new ArrayList<>();
        for (JSONObject t : targets) {
            if (t == null) {
                continue;
            }
            if (key != null && !key.equals(t.getString("targetKey"))) {
                continue;
            }
            long now = System.currentTimeMillis();
            long rowCount = queryRowCount(t);
            List<String> columns = queryColumns(t);
            JSONObject snap = TrackerRegistry.buildSnapshot(t.getString("targetKey"),
                    t.getString("connectorId"), t.getString("schema"), t.getString("table"),
                    rowCount, columns, now);
            List<JSONObject> snaps = snapsForKey(snapshotsOf(root), t.getString("targetKey"));
            JSONObject diff = snaps.isEmpty() ? null
                    : TrackerRegistry.diffSnapshot(snaps.get(0), snap);
            List<JSONObject> merged = TrackerRegistry.mergeSnapshots(snaps, snap, TrackerRegistry.MAX_SNAPSHOTS);
            JSONObject snapshots = snapshotsOf(root);
            snapshots.put(t.getString("targetKey"), merged);
            JSONObject item = new JSONObject();
            item.put("targetKey", t.getString("targetKey"));
            item.put("table", t.getString("table"));
            item.put("snapshot", snap);
            item.put("diff", diff);
            collected.add(item);
        }
        root.put("snapshots", snapshotsOf(root));
        persist(root);
        JSONObject out = new JSONObject();
        out.put("collected", collected);
        out.put("collectedCount", collected.size());
        out.put("snapshotAt", System.currentTimeMillis());
        return out;
    }

    /**
     * 快照历史（只读）：目标键过滤 + 快照列表（新 → 旧）+ 相邻差异链。
     */
    public JSONObject history(Map<String, String> params) {
        JSONObject p = params == null ? new JSONObject() : new JSONObject(params);
        String key = trimToNull(p.getString("targetKey"));
        JSONObject root = loadRoot();
        List<JSONObject> snaps = snapsForKey(snapshotsOf(root), key);
        JSONObject out = new JSONObject();
        out.put("targetKey", key);
        out.put("snapshots", snaps);
        out.put("snapshotCount", snaps.size());
        out.put("diffChain", TrackerRegistry.diffChain(snaps));
        return out;
    }

    /** 行数查询（JDBC COUNT(*)——全方言通用） */
    private long queryRowCount(JSONObject target) {
        String sql = "SELECT COUNT(*) FROM " + qualifiedName(target);
        Object value = queryScalar(target, sql, 1);
        try {
            return value == null ? 0L : Long.parseLong(String.valueOf(value).trim());
        } catch (NumberFormatException e) {
            return 0L;
        }
    }

    /** 列清单查询（Oracle user_tab_columns / 其他 information_schema——NAME:TYPE 形式） */
    private List<String> queryColumns(JSONObject target) {
        String connectorId = target.getString("connectorId");
        String schema = target.getString("schema");
        String table = target.getString("table");
        String type = connectorType(connectorId);
        String sql;
        String t = table.toUpperCase(Locale.ROOT);
        if ("Oracle".equalsIgnoreCase(type)) {
            sql = "SELECT column_name, data_type FROM user_tab_columns WHERE table_name = '"
                    + t.replace("'", "''") + "' ORDER BY column_id";
        } else {
            String s = schema == null || schema.isEmpty() ? "" : schema.replace("'", "''");
            sql = "SELECT column_name, data_type FROM information_schema.columns WHERE table_name = '"
                    + table.replace("'", "''") + "'"
                    + (s.isEmpty() ? "" : " AND table_schema = '" + s + "'")
                    + " ORDER BY ordinal_position";
        }
        List<String> columns = new ArrayList<>();
        try {
            ConnectorConfig config = profileComponent.getConnector(connectorId).getConfig();
            DefaultConnectorServiceContext context = ConnectorServiceContextUtil.buildConnectorServiceContext(
                    "table-tracker", connectorId, schema, table, connectorId, schema, table, false);
            ConnectorService service = connectorFactory.getConnectorService(config);
            ConnectorInstance temp = null;
            try {
                temp = service.connect(config, context);
                if (!(temp instanceof DatabaseConnectorInstance)) {
                    throw new IllegalArgumentException("连接器类型不支持表数据追踪: " + config.getConnectorType());
                }
                DatabaseConnectorInstance db = (DatabaseConnectorInstance) temp;
                Object outcome = db.execute(conn -> conn.query(sql, rs -> {
                    List<String> cols = new ArrayList<>();
                    while (rs.next()) {
                        String name = rs.getString(1);
                        String dataType = rs.getString(2);
                        cols.add((name == null ? "?" : name) + ":" + (dataType == null ? "?" : dataType));
                    }
                    return cols;
                }));
                if (outcome instanceof List) {
                    for (Object c : (List<?>) outcome) {
                        columns.add(String.valueOf(c));
                    }
                }
            } finally {
                if (temp != null) {
                    try {
                        service.disconnect(temp);
                    } catch (Exception ignore) {
                        // 临时连接关闭失败可忽略
                    }
                }
            }
        } catch (Exception e) {
            logger.warn("表数据追踪列清单查询失败（{}）: {}", table, e.getMessage());
        }
        return columns;
    }

    /** 标量查询辅助（列清单之外的简单查询——行数） */
    private Object queryScalar(JSONObject target, String sql, int columnIndex) {
        try {
            String connectorId = target.getString("connectorId");
            String schema = target.getString("schema");
            String table = target.getString("table");
            ConnectorConfig config = profileComponent.getConnector(connectorId).getConfig();
            DefaultConnectorServiceContext context = ConnectorServiceContextUtil.buildConnectorServiceContext(
                    "table-tracker", connectorId, schema, table, connectorId, schema, table, false);
            ConnectorService service = connectorFactory.getConnectorService(config);
            ConnectorInstance temp = null;
            try {
                temp = service.connect(config, context);
                if (!(temp instanceof DatabaseConnectorInstance)) {
                    throw new IllegalArgumentException("连接器类型不支持表数据追踪: " + config.getConnectorType());
                }
                DatabaseConnectorInstance db = (DatabaseConnectorInstance) temp;
                Object outcome = db.execute(conn -> conn.query(sql, rs -> {
                    if (rs.next()) {
                        return rs.getObject(columnIndex);
                    }
                    return null;
                }));
                return outcome;
            } finally {
                if (temp != null) {
                    try {
                        service.disconnect(temp);
                    } catch (Exception ignore) {
                        // 临时连接关闭失败可忽略
                    }
                }
            }
        } catch (Exception e) {
            throw new IllegalStateException("表数据追踪行数查询失败（" + target.getString("table") + "）: " + e.getMessage());
        }
    }

    /** 连接器类型名（大写表名适配用——Oracle user_tab_columns 大写折叠） */
    private String connectorType(String connectorId) {
        try {
            ConnectorConfig config = profileComponent.getConnector(connectorId).getConfig();
            return config.getConnectorType();
        } catch (Exception e) {
            return "";
        }
    }

    /** 限定表名（schema 非空时 schema.table） */
    private static String qualifiedName(JSONObject target) {
        String schema = target.getString("schema");
        String table = target.getString("table");
        return schema == null || schema.isEmpty() ? table : schema + "." + table;
    }

    /** 读落盘（targets + snapshots 双键——空文件容错） */
    private JSONObject loadRoot() {
        try {
            if (!STORE.exists() || STORE.length() == 0) {
                return newRoot();
            }
            JSONObject root = JSON.parseObject(FileUtils.readFileToString(STORE, StandardCharsets.UTF_8));
            return root == null ? newRoot() : root;
        } catch (Exception e) {
            logger.warn("表数据追踪数据读取失败（回退空）: {}", e.getMessage());
            return newRoot();
        }
    }

    private static JSONObject newRoot() {
        JSONObject root = new JSONObject();
        root.put("targets", new ArrayList<JSONObject>());
        root.put("snapshots", new JSONObject());
        return root;
    }

    private static List<JSONObject> targetsOf(JSONObject root) {
        List<JSONObject> out = new ArrayList<>();
        JSONArray arr = root.getJSONArray("targets");
        if (arr != null) {
            for (int i = 0; i < arr.size(); i++) {
                out.add(arr.getJSONObject(i));
            }
        }
        return out;
    }

    private static JSONObject snapshotsOf(JSONObject root) {
        JSONObject s = root.getJSONObject("snapshots");
        return s == null ? new JSONObject() : s;
    }

    private static List<JSONObject> snapsForKey(JSONObject snapshots, String key) {
        if (key == null || key.isEmpty()) {
            return new ArrayList<>();
        }
        List<JSONObject> out = new ArrayList<>();
        JSONArray arr = snapshots.getJSONArray(key);
        if (arr != null) {
            for (int i = 0; i < arr.size(); i++) {
                out.add(arr.getJSONObject(i));
            }
        }
        return out;
    }

    /** 落盘（原子写——先删目标再 move，模式与 Wave209/210/213 一致） */
    private void persist(JSONObject root) {
        try {
            STORE.getParentFile().mkdirs();
            File tmp = new File(STORE.getAbsolutePath() + ".tmp");
            FileUtils.writeStringToFile(tmp, root.toJSONString(), StandardCharsets.UTF_8);
            if (STORE.exists()) {
                FileUtils.deleteQuietly(STORE);
            }
            FileUtils.moveFile(tmp, STORE);
        } catch (Exception e) {
            throw new IllegalStateException("表数据追踪保存失败: " + e.getMessage());
        }
    }

    private static String trimToNull(String raw) {
        if (raw == null) {
            return null;
        }
        String t = raw.trim();
        return t.isEmpty() ? null : t;
    }
}
