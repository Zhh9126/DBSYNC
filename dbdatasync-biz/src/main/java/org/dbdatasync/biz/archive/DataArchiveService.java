package org.dbdatasync.biz.archive;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 数据归档服务（Wave48-B，对标 NineData 数据归档：运行数据按天数归档与清理，防止主文件无限增长）。
 *
 * <p>内置目标清单（文件不存在则跳过）：
 * <pre>
 *   etl-runs            data/etl-pipeline-runs.json   startedAt
 *   operation-logs      data/operation-logs.json      time
 *   etl-notices         data/etl-notices.json         time
 *   slow-sql-governance data/slow-sql-governance.json updatedAt
 * </pre>
 * 条目时间按 {@code yyyy-MM-dd HH:mm:ss} 解析（数值型按毫秒时间戳兼容），
 * 解析失败的条目保留主文件不归档。到期条目（早于 now - days 天）写入
 * {@code <归档根>/<key>-<yyyyMMddHHmmss>.json}（原子写），主文件重写剩余条目。
 * 单目标异常容错记入 results，不影响其他目标。</p>
 *
 * <p>只读角色（canOperate=false）调用 {@link #archive} / {@link #cleanArchives}
 * 抛 {@link SecurityException}。归档根默认 {@code data/archive}。</p>
 *
 * @author DBDataSync
 * @version 2.1.4
 * @date 2026-12-27
 */
@Component("dataArchiveService")
public class DataArchiveService {

    /** 归档天数默认值。 */
    static final int DEFAULT_DAYS = 30;
    /** 归档天数下限/上限（约 10 年）。 */
    static final int MIN_DAYS = 1;
    static final int MAX_DAYS = 3650;
    /** 清理保留天数下限。 */
    static final int MIN_KEEP_DAYS = 1;
    /** 前端默认保留天数（Controller 空参兜底）。 */
    public static final int DEFAULT_KEEP_DAYS = 90;

    private static final String TIME_PATTERN = "yyyy-MM-dd HH:mm:ss";
    private static final long DAY_MILLIS = 86400_000L;

    /** 内置归档目标：{key, 相对运行工作目录的 path, timeField}。 */
    private static final List<String[]> TARGETS = Collections.unmodifiableList(Arrays.asList(
            new String[]{"etl-runs", "data/etl-pipeline-runs.json", "startedAt"},
            new String[]{"operation-logs", "data/operation-logs.json", "time"},
            new String[]{"etl-notices", "data/etl-notices.json", "time"},
            new String[]{"slow-sql-governance", "data/slow-sql-governance.json", "updatedAt"}));

    /** 归档文件名：key-yyyyMMddHHmmss.json（同秒冲突追加序号）。 */
    private static final Pattern ARCHIVE_FILE_NAME = Pattern.compile("^(.*)-(\\d{14})(?:-(\\d+))?\\.json$");

    private final Logger logger = LoggerFactory.getLogger(getClass());
    private final Path archiveRoot;
    private final String dataDir;

    @Autowired
    public DataArchiveService(
            @Value("${dbdatasync.archive.basePath:data/archive}") String archiveBasePath) {
        this(archiveBasePath, "data");
    }

    /** 测试构造器：归档根 + 数据根（目标 path 首段 data/ 替换为 dataDir，可传绝对路径）。 */
    public DataArchiveService(String archiveBasePath, String dataDir) {
        String base = archiveBasePath == null || archiveBasePath.trim().isEmpty()
                ? "data/archive" : archiveBasePath.trim();
        this.archiveRoot = Paths.get(base).toAbsolutePath().normalize();
        this.dataDir = dataDir == null || dataDir.trim().isEmpty() ? "data" : dataDir.trim();
    }

    /**
     * 执行归档：对每个目标把早于 now - days 天的条目移出到归档文件，主文件重写剩余条目。
     *
     * @param params     参数（days：默认 30，1-3650）
     * @param canOperate 只读角色为 false，此时抛 SecurityException
     * @return {days, targets:[{key, path, archived, kept, note}], archivedAt}
     */
    public JSONObject archive(Map<String, String> params, boolean canOperate) {
        requireOperate(canOperate);
        int days = parseDays(params == null ? null : params.get("days"));
        long cutoff = System.currentTimeMillis() - days * DAY_MILLIS;
        JSONArray results = new JSONArray();
        for (String[] target : TARGETS) {
            JSONObject item = new JSONObject();
            item.put("key", target[0]);
            item.put("path", target[1]);
            try {
                File mainFile = resolveDataFile(target[1]);
                if (mainFile == null || !mainFile.isFile()) {
                    item.put("archived", 0);
                    item.put("kept", 0);
                    item.put("note", "文件不存在，跳过");
                } else {
                    List<Object> entries = readEntries(mainFile);
                    if (entries == null) {
                        item.put("archived", 0);
                        item.put("kept", 0);
                        item.put("note", "JSON 数组解析失败，跳过");
                    } else {
                        archiveTarget(target, mainFile, entries, cutoff, item);
                    }
                }
            } catch (Exception e) {
                logger.warn("archive target {} failed: {}", target[0], e.getMessage());
                item.put("archived", 0);
                item.put("kept", 0);
                item.put("note", "失败：" + e.getMessage());
            }
            results.add(item);
        }
        JSONObject result = new JSONObject();
        result.put("days", days);
        result.put("targets", results);
        result.put("archivedAt", format(System.currentTimeMillis()));
        return result;
    }

    /**
     * 归档文件列表（按文件 mtime 降序）。
     *
     * @return [{key, file, size, count(可选，解析条数), lastModified, lastModifiedMillis}]
     */
    public List<JSONObject> listArchives() {
        List<JSONObject> list = new ArrayList<>();
        File[] files = archiveRoot.toFile()
                .listFiles((dir, name) -> name.endsWith(".json") && !name.endsWith(".tmp.json"));
        if (files == null) {
            return list;
        }
        for (File f : files) {
            JSONObject item = new JSONObject();
            item.put("key", keyOf(f.getName()));
            item.put("file", f.getName());
            item.put("size", f.length());
            Integer count = countOf(f);
            if (count != null) {
                item.put("count", count);
            }
            item.put("lastModified", format(f.lastModified()));
            item.put("lastModifiedMillis", f.lastModified());
            list.add(item);
        }
        list.sort(Comparator.comparingLong(o -> -o.getLongValue("lastModifiedMillis")));
        return list;
    }

    /**
     * 清理归档文件：删除归档根下 mtime 早于 keepDays 天的 json 文件。
     *
     * @param keepDays   保留天数（≥1）
     * @param canOperate 只读角色为 false，此时抛 SecurityException
     * @return {keepDays, deleted, cleanedAt}
     */
    public JSONObject cleanArchives(int keepDays, boolean canOperate) {
        requireOperate(canOperate);
        if (keepDays < MIN_KEEP_DAYS) {
            throw new IllegalArgumentException("保留天数须 ≥ " + MIN_KEEP_DAYS);
        }
        long cutoff = System.currentTimeMillis() - keepDays * DAY_MILLIS;
        File[] files = archiveRoot.toFile()
                .listFiles((dir, name) -> name.endsWith(".json") && !name.endsWith(".tmp.json"));
        int deleted = 0;
        if (files != null) {
            for (File f : files) {
                if (f.lastModified() < cutoff && f.delete()) {
                    deleted++;
                }
            }
        }
        JSONObject result = new JSONObject();
        result.put("keepDays", keepDays);
        result.put("deleted", deleted);
        result.put("cleanedAt", format(System.currentTimeMillis()));
        return result;
    }

    /** 单目标归档：解析时间、分流、写归档文件、重写主文件，结果填入 item。 */
    private void archiveTarget(String[] target, File mainFile, List<Object> entries, long cutoff, JSONObject item) throws Exception {
        JSONArray archived = new JSONArray();
        JSONArray kept = new JSONArray();
        int invalidTime = 0;
        for (Object raw : entries) {
            Long ts = raw instanceof JSONObject ? parseTime((JSONObject) raw, target[2]) : null;
            if (ts == null) {
                if (!(raw instanceof JSONObject) || ((JSONObject) raw).get(target[2]) != null) {
                    invalidTime++;
                }
                kept.add(raw);
            } else if (ts < cutoff) {
                archived.add(raw);
            } else {
                kept.add(raw);
            }
        }
        String prefix = invalidTime > 0 ? invalidTime + " 条时间非法保留主文件；" : "";
        if (archived.size() > 0) {
            Path archiveFile = writeArchiveFile(target[0], archived);
            atomicWrite(mainFile.toPath(), JSON.toJSONString(kept));
            item.put("archived", archived.size());
            item.put("kept", kept.size());
            item.put("note", prefix + "归档至 " + archiveFile.getFileName());
        } else {
            item.put("archived", 0);
            item.put("kept", kept.size());
            item.put("note", prefix + "无到期条目");
        }
    }

    /** days 参数解析：空 → 默认 30；非法/越界（1-3650）抛 IllegalArgumentException。 */
    private static int parseDays(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return DEFAULT_DAYS;
        }
        int days;
        try {
            days = Integer.parseInt(raw.trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("归档天数非法：" + raw);
        }
        if (days < MIN_DAYS || days > MAX_DAYS) {
            throw new IllegalArgumentException("归档天数须在 " + MIN_DAYS + "-" + MAX_DAYS + " 之间");
        }
        return days;
    }

    /** 条目时间解析：字符串按 yyyy-MM-dd HH:mm:ss（严格），数值按毫秒时间戳；失败返回 null。 */
    private static Long parseTime(JSONObject entry, String timeField) {
        Object raw = entry.get(timeField);
        if (raw instanceof Number) {
            return ((Number) raw).longValue();
        }
        if (raw == null) {
            return null;
        }
        String text = String.valueOf(raw).trim();
        if (text.isEmpty()) {
            return null;
        }
        try {
            SimpleDateFormat fmt = new SimpleDateFormat(TIME_PATTERN, Locale.CHINA);
            fmt.setLenient(false);
            return fmt.parse(text).getTime();
        } catch (Exception e) {
            return null;
        }
    }

    /** 读主文件 JSON 数组；非数组/损坏返回 null。 */
    private static List<Object> readEntries(File file) {
        try {
            String text = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8).trim();
            if (text.isEmpty()) {
                return new ArrayList<>();
            }
            JSONArray arr = JSON.parseArray(text);
            if (arr == null) {
                return null;
            }
            return new ArrayList<>(arr);
        } catch (Exception e) {
            return null;
        }
    }

    /** 写归档文件 <归档根>/<key>-<yyyyMMddHHmmss>.json（同秒冲突追加 -序号），原子写。 */
    private Path writeArchiveFile(String key, JSONArray archived) throws Exception {
        Files.createDirectories(archiveRoot);
        String stamp = new SimpleDateFormat("yyyyMMddHHmmss").format(new Date());
        String base = key + "-" + stamp;
        Path file = archiveRoot.resolve(base + ".json");
        int seq = 1;
        while (Files.exists(file)) {
            file = archiveRoot.resolve(base + "-" + (seq++) + ".json");
        }
        atomicWrite(file, JSON.toJSONString(archived));
        return file;
    }

    /** 目标 path 首段（数据根，默认 data）替换为 dataDir 解析。 */
    private File resolveDataFile(String relativePath) {
        Path p = Paths.get(relativePath.trim());
        if (p.getNameCount() > 1) {
            return Paths.get(dataDir).resolve(p.subpath(1, p.getNameCount())).normalize().toFile();
        }
        return Paths.get(dataDir).resolve(p).normalize().toFile();
    }

    /** 原子写：tmp + ATOMIC_MOVE（不支持时降级 REPLACE_EXISTING）。 */
    private static void atomicWrite(Path file, String text) throws Exception {
        Path tmp = file.resolveSibling(file.getFileName().toString() + ".tmp");
        Files.write(tmp, text.getBytes(StandardCharsets.UTF_8));
        try {
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    /** 归档文件名提取 key（匹配 key-时间戳.json，否则去掉 .json）。 */
    private static String keyOf(String fileName) {
        Matcher m = ARCHIVE_FILE_NAME.matcher(fileName);
        if (m.matches()) {
            return m.group(1);
        }
        return fileName.endsWith(".json") ? fileName.substring(0, fileName.length() - 5) : fileName;
    }

    /** 尝试解析归档文件条数（可选，失败返回 null）。 */
    private static Integer countOf(File file) {
        try {
            String text = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8).trim();
            if (text.isEmpty()) {
                return 0;
            }
            JSONArray arr = JSON.parseArray(text);
            return arr == null ? null : arr.size();
        } catch (Exception e) {
            return null;
        }
    }

    private static String format(long millis) {
        return new SimpleDateFormat(TIME_PATTERN).format(new Date(millis));
    }

    private static void requireOperate(boolean canOperate) {
        if (!canOperate) {
            throw new SecurityException("当前账号为只读角色，无法执行数据归档");
        }
    }
}
