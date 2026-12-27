package org.dbdatasync.biz.archive;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * 归档执行历史服务（Wave50-B）：记录每次归档执行（手动 MANUAL / 定时 SCHEDULED），
 * 落盘 {@code data/archive-history.json}（保留最近 100 条，原子写，异常不向调用方传播）。
 *
 * <p>条目结构：{id, trigger, operator, at, days, archived, kept,
 * targets:[{key, archived, kept}]}；{@link #list()} 返回最新在前。</p>
 */
@Component("archiveHistoryService")
public class ArchiveHistoryService {

    private static final int MAX_ENTRIES = 100;
    private static final String TIME_PATTERN = "yyyy-MM-dd HH:mm:ss";

    private final Logger logger = LoggerFactory.getLogger(getClass());

    private final Path filePath;
    private final Object lock = new Object();

    @Autowired
    public ArchiveHistoryService(
            @Value("${dbdatasync.archive.historyPath:data/archive-history.json}") String historyPath) {
        String p = historyPath == null || historyPath.trim().isEmpty()
                ? "data/archive-history.json" : historyPath.trim();
        this.filePath = Paths.get(p).toAbsolutePath().normalize();
    }

    /**
     * 记录一次归档执行结果（trigger：MANUAL/SCHEDULED，缺省 MANUAL；写入异常仅告警不抛出）。
     *
     * @param result   DataArchiveService.archive 的返回（含 days/targets/archivedAt）
     * @param trigger  触发方式
     * @param operator 操作者（定时为 scheduler）
     * @return 写入的历史条目
     */
    public JSONObject record(JSONObject result, String trigger, String operator) {
        JSONObject entry = new JSONObject();
        entry.put("id", "AH-" + UUID.randomUUID().toString().replace("-", "").substring(0, 10).toUpperCase(Locale.ROOT));
        String trig = trimToNull(trigger);
        entry.put("trigger", trig == null ? "MANUAL" : trig.toUpperCase(Locale.ROOT));
        String op = trimToNull(operator);
        entry.put("operator", op == null ? "unknown" : op);
        String at = result == null ? null : trimToNull(result.getString("archivedAt"));
        entry.put("at", at == null ? new SimpleDateFormat(TIME_PATTERN).format(new Date()) : at);
        entry.put("days", result == null ? 0 : result.getIntValue("days"));
        int archived = 0;
        int kept = 0;
        JSONArray targets = new JSONArray();
        JSONArray raw = result == null ? null : result.getJSONArray("targets");
        if (raw != null) {
            for (int i = 0; i < raw.size(); i++) {
                JSONObject t = raw.getJSONObject(i);
                if (t == null) {
                    continue;
                }
                int a = t.getIntValue("archived");
                int k = t.getIntValue("kept");
                archived += a;
                kept += k;
                JSONObject item = new JSONObject();
                item.put("key", t.getString("key"));
                item.put("archived", a);
                item.put("kept", k);
                targets.add(item);
            }
        }
        entry.put("archived", archived);
        entry.put("kept", kept);
        entry.put("targets", targets);
        synchronized (lock) {
            try {
                JSONArray arr = loadSafe();
                arr.add(entry);
                while (arr.size() > MAX_ENTRIES) {
                    arr.remove(0);
                }
                write(arr);
            } catch (Exception e) {
                logger.warn("归档执行历史写入失败：{}", e.getMessage());
            }
        }
        return entry;
    }

    /**
     * 查询执行历史（最新在前，最多 100 条；文件不存在/损坏返回空列表）。
     */
    public List<JSONObject> list() {
        synchronized (lock) {
            JSONArray arr = loadSafe();
            List<JSONObject> out = new ArrayList<JSONObject>();
            for (int i = arr.size() - 1; i >= 0; i--) {
                JSONObject o = arr.getJSONObject(i);
                if (o != null) {
                    out.add(o);
                }
            }
            return out;
        }
    }

    private JSONArray loadSafe() {
        try {
            if (!Files.exists(filePath)) {
                return new JSONArray();
            }
            String text = new String(Files.readAllBytes(filePath), StandardCharsets.UTF_8).trim();
            if (text.isEmpty()) {
                return new JSONArray();
            }
            JSONArray arr = JSON.parseArray(text);
            return arr == null ? new JSONArray() : arr;
        } catch (Exception e) {
            logger.warn("归档执行历史解析失败，按空处理：{}", e.getMessage());
            return new JSONArray();
        }
    }

    private void write(JSONArray arr) throws Exception {
        Path parent = filePath.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        Path tmp = filePath.resolveSibling(filePath.getFileName().toString() + ".tmp");
        Files.write(tmp, JSON.toJSONString(arr).getBytes(StandardCharsets.UTF_8));
        try {
            Files.move(tmp, filePath, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(tmp, filePath, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static String trimToNull(String s) {
        if (s == null) {
            return null;
        }
        String v = s.trim();
        return v.isEmpty() ? null : v;
    }
}
