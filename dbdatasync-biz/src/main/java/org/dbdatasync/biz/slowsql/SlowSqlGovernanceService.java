package org.dbdatasync.biz.slowsql;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.Comparator;

/**
 * 慢 SQL 治理状态跟踪（Wave47-C，对标 NineData 慢 SQL 治理闭环：甄别→定位→治理状态跟踪）。
 *
 * <p>在 Wave40-B"建议"按钮（跳 SQL 优化）的基础上补齐最后一环：每条慢 SQL 可标记
 * {@code PENDING / OPTIMIZED / IGNORED}，状态独立落盘（默认 data/slow-sql-governance.json，
 * 保留上限 2000 条，超限按 updatedAt 淘汰最旧），页面显示与过滤，形成治理闭环。
 * key 由调用方传入，通常为 SQL 文本去空白后的前 200 字符（与后端无强约束，仅限长 500）。</p>
 *
 * <p>存储结构 {@code {items:[{key, status, note, operator, updatedAt}]}}；
 * 原子写（tmp + ATOMIC_MOVE 降级 REPLACE_EXISTING）；文件不存在或损坏时容错为空列表，
 * 不影响采集主链路。只读角色（canOperate=false）调用 {@link #mark} 抛 {@link SecurityException}。</p>
 *
 * @author DBDataSync
 * @version 2.1.4
 * @date 2026-12-27
 */
@Component
public class SlowSqlGovernanceService {

    public static final String STATUS_PENDING = "PENDING";
    public static final String STATUS_OPTIMIZED = "OPTIMIZED";
    public static final String STATUS_IGNORED = "IGNORED";

    /** 保留上限：超限按 updatedAt 最旧淘汰（LRU 简单语义）。 */
    static final int MAX_ITEMS = 2000;
    /** key 长度上限。 */
    static final int MAX_KEY_CHARS = 500;

    private static final String[] STATUS_ALL = {STATUS_PENDING, STATUS_OPTIMIZED, STATUS_IGNORED};

    private final Logger logger = LoggerFactory.getLogger(getClass());
    private final Path filePath;
    private final Object lock = new Object();
    /** 懒加载的内存缓存（root: {items:[...]}），首次访问 load，之后全内存更新 + 落盘。 */
    private JSONObject cache;

    public SlowSqlGovernanceService(
            @Value("${dbdatasync.slowSql.governancePath:data/slow-sql-governance.json}") String governancePath) {
        String p = governancePath == null || governancePath.trim().isEmpty()
                ? "data/slow-sql-governance.json" : governancePath.trim();
        this.filePath = Paths.get(p).toAbsolutePath().normalize();
    }

    /**
     * 标记一条慢 SQL 的治理状态（更新或插入）。
     *
     * @param key       慢 SQL 指纹（调用方生成，非空且 ≤500 字符）
     * @param status    PENDING / OPTIMIZED / IGNORED
     * @param note      备注（可为空）
     * @param operator  操作人（空时记 unknown）
     * @param canOperate 只读角色为 false，此时抛 SecurityException
     * @return 标记后的当前项 {key, status, note, operator, updatedAt}
     */
    public JSONObject mark(String key, String status, String note, String operator, boolean canOperate) {
        requireOperate(canOperate);
        String k = key == null ? "" : key.trim();
        if (k.isEmpty()) {
            throw new IllegalArgumentException("key 不能为空");
        }
        if (k.length() > MAX_KEY_CHARS) {
            throw new IllegalArgumentException("key 长度超限（≤" + MAX_KEY_CHARS + "）");
        }
        if (!isValidStatus(status)) {
            throw new IllegalArgumentException("status 非法：" + status + "（允许 PENDING/OPTIMIZED/IGNORED）");
        }
        JSONObject item = new JSONObject();
        item.put("key", k);
        item.put("status", status);
        item.put("note", note == null ? "" : note.trim());
        item.put("operator", operator == null || operator.trim().isEmpty() ? "unknown" : operator.trim());
        item.put("updatedAt", System.currentTimeMillis());
        synchronized (lock) {
            JSONObject root = state();
            JSONArray items = root.getJSONArray("items");
            int index = indexOf(items, k);
            if (index >= 0) {
                items.set(index, item);
            } else {
                items.add(item);
            }
            evictIfNeeded(items);
            persist(root);
        }
        return item;
    }

    /**
     * 治理状态列表与汇总。
     *
     * @return {items:[{key, status, note, operator, updatedAt}], summary:{pending, optimized, ignored}}
     */
    public JSONObject list() {
        synchronized (lock) {
            JSONArray items = state().getJSONArray("items");
            JSONArray copyItems = new JSONArray();
            for (int i = 0; i < items.size(); i++) {
                copyItems.add(items.get(i));
            }
            JSONObject copy = new JSONObject();
            copy.put("items", copyItems);
            copy.put("summary", summarize(items));
            return copy;
        }
    }

    /**
     * 查询单条治理状态。
     *
     * @param key 慢 SQL 指纹
     * @return PENDING / OPTIMIZED / IGNORED；无记录返回 null（前端显示未标记）
     */
    public String statusOf(String key) {
        if (key == null || key.trim().isEmpty()) {
            return null;
        }
        String k = key.trim();
        synchronized (lock) {
            JSONArray items = state().getJSONArray("items");
            int index = indexOf(items, k);
            return index < 0 ? null : items.getJSONObject(index).getString("status");
        }
    }

    private void requireOperate(boolean canOperate) {
        if (!canOperate) {
            throw new SecurityException("当前账号为只读角色，无法执行治理标记");
        }
    }

    private static boolean isValidStatus(String status) {
        if (status == null) {
            return false;
        }
        for (String s : STATUS_ALL) {
            if (s.equals(status)) {
                return true;
            }
        }
        return false;
    }

    private static int indexOf(JSONArray items, String key) {
        for (int i = 0; i < items.size(); i++) {
            Object raw = items.get(i);
            if (raw instanceof JSONObject && key.equals(((JSONObject) raw).getString("key"))) {
                return i;
            }
        }
        return -1;
    }

    /** 超过保留上限时淘汰 updatedAt 最旧的条目（稳定排序，同刻按插入序）。 */
    private static void evictIfNeeded(JSONArray items) {
        if (items.size() <= MAX_ITEMS) {
            return;
        }
        items.sort(Comparator.comparingLong(o -> ((JSONObject) o).getLongValue("updatedAt")));
        while (items.size() > MAX_ITEMS) {
            items.remove(0);
        }
    }

    private static JSONObject summarize(JSONArray items) {
        long pending = 0L;
        long optimized = 0L;
        long ignored = 0L;
        for (int i = 0; i < items.size(); i++) {
            Object raw = items.get(i);
            if (!(raw instanceof JSONObject)) {
                continue;
            }
            String st = ((JSONObject) raw).getString("status");
            if (STATUS_PENDING.equals(st)) {
                pending++;
            } else if (STATUS_OPTIMIZED.equals(st)) {
                optimized++;
            } else if (STATUS_IGNORED.equals(st)) {
                ignored++;
            }
        }
        JSONObject summary = new JSONObject();
        summary.put("pending", pending);
        summary.put("optimized", optimized);
        summary.put("ignored", ignored);
        return summary;
    }

    /** 取内存状态；首次访问时从文件加载（不存在/空/损坏均容错为空列表）。 */
    private JSONObject state() {
        if (cache != null) {
            return cache;
        }
        cache = load();
        return cache;
    }

    private JSONObject load() {
        JSONObject root = new JSONObject();
        JSONArray items = new JSONArray();
        try {
            if (Files.exists(filePath)) {
                String text = new String(Files.readAllBytes(filePath), StandardCharsets.UTF_8).trim();
                if (!text.isEmpty()) {
                    JSONObject parsed = JSON.parseObject(text);
                    if (parsed != null && parsed.get("items") instanceof JSONArray) {
                        JSONArray arr = parsed.getJSONArray("items");
                        for (int i = 0; i < arr.size(); i++) {
                            Object raw = arr.get(i);
                            if (raw instanceof JSONObject && ((JSONObject) raw).getString("key") != null) {
                                items.add(raw);
                            }
                        }
                    }
                }
            }
        } catch (Exception e) {
            logger.warn("slow sql governance store unreadable: {}", e.getMessage());
        }
        root.put("items", items);
        return root;
    }

    private void persist(JSONObject root) {
        try {
            Path parent = filePath.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Path tmp = filePath.resolveSibling(filePath.getFileName().toString() + ".tmp");
            Files.write(tmp, JSON.toJSONString(root).getBytes(StandardCharsets.UTF_8));
            try {
                Files.move(tmp, filePath, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, filePath, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (Exception e) {
            logger.warn("slow sql governance store write failed: {}", e.getMessage());
        }
    }
}
