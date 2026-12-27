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
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.UUID;
import java.util.Locale;

/**
 * 默认通知发送器（Wave40-C）：记录日志并落盘 data/etl-notices.json（保留最近 200 条）。
 */
@Component("etlNoticeSender")
public class DefaultEtlNoticeSender implements EtlNoticeSender {

    private static final int MAX_NOTICES = 200;
    private final Logger logger = LoggerFactory.getLogger(getClass());
    private final Path filePath;
    private final Object lock = new Object();

    public DefaultEtlNoticeSender(
            @Value("${dbdatasync.etlNotice.storePath:data/etl-notices.json}") String storePath) {
        String p = storePath == null || storePath.trim().isEmpty() ? "data/etl-notices.json" : storePath.trim();
        this.filePath = Paths.get(p).toAbsolutePath().normalize();
    }

    @Override
    public void send(String title, String content, String receiver) {
        JSONObject notice = new JSONObject();
        notice.put("id", "NTC-" + UUID.randomUUID().toString().replace("-", "").substring(0, 10).toUpperCase(Locale.ROOT));
        notice.put("title", title == null ? "" : title);
        notice.put("content", content == null ? "" : content);
        notice.put("receiver", receiver == null || receiver.trim().isEmpty() ? "admin" : receiver.trim());
        notice.put("time", new SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(new Date()));
        logger.info("ETL notice -> [{}] receiver={} content={}", title, notice.getString("receiver"), content);
        synchronized (lock) {
            try {
                JSONArray arr = load();
                arr.add(notice);
                while (arr.size() > MAX_NOTICES) {
                    arr.remove(0);
                }
                write(arr);
            } catch (Exception e) {
                logger.warn("ETL notice persist failed: {}", e.getMessage());
            }
        }
    }

    private JSONArray load() throws Exception {
        if (!Files.exists(filePath)) {
            return new JSONArray();
        }
        String text = new String(Files.readAllBytes(filePath), StandardCharsets.UTF_8).trim();
        if (text.isEmpty()) {
            return new JSONArray();
        }
        JSONArray arr = JSON.parseArray(text);
        return arr == null ? new JSONArray() : arr;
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
