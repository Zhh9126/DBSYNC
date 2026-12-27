package org.dbdatasync.biz.etl;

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
import java.util.ArrayList;
import java.util.List;

/**
 * ETL 通知查询服务（Wave41-A）：查询与清空 Wave40-C 通知节点落盘的发送记录。
 *
 * <p>与 {@link DefaultEtlNoticeSender} 共享同一存储文件
 * （默认 data/etl-notices.json，保留最近 200 条），按文件顺序倒序返回（最新在前）；
 * 存储文件不存在或损坏时容错返回空列表。</p>
 */
@Component("etlNoticeQueryService")
public class EtlNoticeQueryService {

    private static final int DEFAULT_LIMIT = 50;
    private static final int MAX_LIMIT = 200;

    private final Logger logger = LoggerFactory.getLogger(getClass());
    private final Path filePath;
    private final Object lock = new Object();

    public EtlNoticeQueryService(
            @Value("${dbdatasync.etlNotice.storePath:data/etl-notices.json}") String storePath) {
        String p = storePath == null || storePath.trim().isEmpty() ? "data/etl-notices.json" : storePath.trim();
        this.filePath = Paths.get(p).toAbsolutePath().normalize();
    }

    /**
     * 查询通知列表（最新在前）。
     *
     * @param receiver 接收人过滤（空=全部；非空时按条目 receiver 精确匹配）
     * @param limit    返回条数（非正数取默认 50，上限 200）
     * @return 通知列表；存储不存在或损坏时返回空列表
     */
    public List<JSONObject> list(String receiver, int limit) {
        String target = receiver == null ? "" : receiver.trim();
        int cap = normalizeLimit(limit);
        List<JSONObject> result = new ArrayList<>();
        synchronized (lock) {
            JSONArray arr = load();
            for (int i = arr.size() - 1; i >= 0 && result.size() < cap; i--) {
                Object raw = arr.get(i);
                if (!(raw instanceof JSONObject)) {
                    continue;
                }
                JSONObject item = (JSONObject) raw;
                if (!target.isEmpty() && !target.equals(item.getString("receiver"))) {
                    continue;
                }
                result.add(item);
            }
        }
        return result;
    }

    /**
     * 清空通知存储（写入空数组）。
     *
     * @param canOperate 当前账号是否具备操作角色（只读角色抛 {@link SecurityException}）
     * @return 清空前的条数
     */
    public int clear(boolean canOperate) {
        if (!canOperate) {
            throw new SecurityException("当前账号为只读角色，无法清空通知");
        }
        synchronized (lock) {
            int before = load().size();
            try {
                write(new JSONArray());
            } catch (Exception e) {
                throw new IllegalStateException("通知存储写入失败: " + e.getMessage(), e);
            }
            return before;
        }
    }

    private int normalizeLimit(int limit) {
        if (limit <= 0) {
            return DEFAULT_LIMIT;
        }
        return Math.min(limit, MAX_LIMIT);
    }

    private JSONArray load() {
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
            logger.warn("ETL notice store unreadable: {}", e.getMessage());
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
}
