package org.dbdatasync.biz.sqlticket;

import com.alibaba.fastjson2.JSON;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;

/**
 * SQL 工单文件存储（Wave33）：UTF-8 JSON 文件、临时文件原子替换、损坏文件自动备份。
 */
public class SqlTicketStore {

    private final Path filePath;

    public SqlTicketStore(String path) {
        String effective = path == null || path.trim().isEmpty() ? "data/sql-tickets.json" : path.trim();
        this.filePath = Paths.get(effective).toAbsolutePath().normalize();
    }

    public Path getFilePath() {
        return filePath;
    }

    public synchronized List<SqlTicket> load() {
        try {
            if (!Files.exists(filePath)) {
                return new ArrayList<SqlTicket>();
            }
            String text = new String(Files.readAllBytes(filePath), StandardCharsets.UTF_8).trim();
            if (text.isEmpty()) {
                return new ArrayList<SqlTicket>();
            }
            List<SqlTicket> list = JSON.parseArray(text, SqlTicket.class);
            return list == null ? new ArrayList<SqlTicket>() : new ArrayList<SqlTicket>(list);
        } catch (Exception e) {
            backupCorruptFile();
            return new ArrayList<SqlTicket>();
        }
    }

    public synchronized void save(List<SqlTicket> tickets) {
        try {
            Path parent = filePath.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            String text = JSON.toJSONString(tickets == null ? new ArrayList<SqlTicket>() : tickets);
            Path tmp = filePath.resolveSibling(filePath.getFileName().toString() + ".tmp");
            Files.write(tmp, text.getBytes(StandardCharsets.UTF_8));
            try {
                Files.move(tmp, filePath, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, filePath, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            throw new IllegalStateException("SQL 工单存储写入失败：" + e.getMessage(), e);
        }
    }

    private void backupCorruptFile() {
        try {
            Files.move(filePath, filePath.resolveSibling(filePath.getFileName().toString() + ".corrupt"),
                    StandardCopyOption.REPLACE_EXISTING);
        } catch (Exception ignore) {
            // ignore
        }
    }
}
