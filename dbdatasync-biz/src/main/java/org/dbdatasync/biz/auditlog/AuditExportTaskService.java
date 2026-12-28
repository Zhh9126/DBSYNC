package org.dbdatasync.biz.auditlog;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import javax.annotation.PreDestroy;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;

/**
 * 审计异步导出任务服务（Wave52-A，对标 NineData 大数据量审计导出）：
 * 按筛选条件异步生成 CSV 文件（单线程执行器，最多 5000 条/任务），
 * 任务落盘 {@code data/audit-export-tasks.json}（保留最近 20 个），
 * CSV 落盘 {@code data/audit-exports/<taskId>.csv}（UTF-8 BOM，格式同同步导出）。
 *
 * <p>任务结构：{id, status(PENDING/RUNNING/SUCCESS/FAILED), operator, createdAt, startedAt, finishedAt,
 * params{operator,source,beginTime,endTime}, rows, total, size, note, error}。</p>
 */
@Component("auditExportTaskService")
public class AuditExportTaskService {

    public static final int MAX_TASKS = 20;
    public static final int MAX_ROWS = 5000;
    /** Wave62-A：已完成/失败任务的保留天数（超期在 list / create 时自动清理，同时删除 CSV）。 */
    public static final int TASK_TTL_DAYS = 7;
    /** Wave71：单个任务最大尝试次数（execute 每次递增 attempts；达到上限后单条/批量重试均拒绝）。 */
    public static final int MAX_ATTEMPTS = 3;

    /** Wave74：任务进度百分比（0 已创建待执行 / 30 执行中 / 80 数据已生成待写盘 / 100 已完成；失败归零）。 */
    public static final int PROGRESS_CREATED = 0;
    public static final int PROGRESS_RUNNING = 30;
    public static final int PROGRESS_GENERATED = 80;
    public static final int PROGRESS_DONE = 100;

    private static final String TIME_PATTERN = "yyyy-MM-dd HH:mm:ss";

    private final Logger logger = LoggerFactory.getLogger(getClass());

    private final AuditQueryService auditQueryService;
    private final Path taskPath;
    private final Path exportDir;
    private final Object lock = new Object();
    private final ExecutorService executor;

    @Autowired
    public AuditExportTaskService(AuditQueryService auditQueryService,
                                  @Value("${dbdatasync.audit.exportTaskPath:data/audit-export-tasks.json}") String taskPath,
                                  @Value("${dbdatasync.audit.exportDir:data/audit-exports}") String exportDir) {
        this.auditQueryService = auditQueryService;
        String tp = taskPath == null || taskPath.trim().isEmpty()
                ? "data/audit-export-tasks.json" : taskPath.trim();
        String ed = exportDir == null || exportDir.trim().isEmpty()
                ? "data/audit-exports" : exportDir.trim();
        this.taskPath = Paths.get(tp).toAbsolutePath().normalize();
        this.exportDir = Paths.get(ed).toAbsolutePath().normalize();
        this.executor = Executors.newSingleThreadExecutor(new ThreadFactory() {
            @Override
            public Thread newThread(Runnable r) {
                Thread t = new Thread(r, "audit-export-task");
                t.setDaemon(true);
                return t;
            }
        });
    }

    @PreDestroy
    public void shutdown() {
        executor.shutdownNow();
    }

    /**
     * 创建异步导出任务：只读角色抛 SecurityException；时间窗/筛选非法抛 IllegalArgumentException；
     * 任务落盘 PENDING 后提交单线程执行器，立即返回任务对象。
     */
    public JSONObject create(Map<String, String> params, String operator, boolean canOperate) {
        if (!canOperate) {
            throw new SecurityException("当前账号为只读角色，无法创建导出任务");
        }
        Map<String, String> p = params == null ? new HashMap<String, String>() : params;
        AuditQueryService.validateExportWindow(p.get("beginTime"), p.get("endTime"));
        JSONObject task = new JSONObject();
        String id = "AET-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12).toUpperCase(Locale.ROOT);
        task.put("id", id);
        task.put("status", "PENDING");
        task.put("progress", PROGRESS_CREATED);
        String op = trimToNull(operator);
        task.put("operator", op == null ? "unknown" : op);
        task.put("createdAt", now());
        task.put("params", filterSummary(p));
        synchronized (lock) {
            JSONArray arr = loadSafe();
            purgeExpired(arr);
            arr.add(task);
            trimAndWrite(arr);
        }
        final String taskId = id;
        executor.submit(new Runnable() {
            @Override
            public void run() {
                execute(taskId);
            }
        });
        return task;
    }

    /**
     * 执行任务（异步线程调用；测试可同步直接调用）：PENDING/FAILED → RUNNING → 生成 CSV 落盘 → SUCCESS/FAILED。
     * 已 SUCCESS 的任务重复调用直接跳过。
     */
    public void execute(String taskId) {
        JSONObject task = findTask(taskId);
        if (task == null || "SUCCESS".equals(task.getString("status"))) {
            return;
        }
        task.put("attempts", task.getIntValue("attempts") + 1);
        task.put("status", "RUNNING");
        task.put("progress", PROGRESS_RUNNING);
        task.put("startedAt", now());
        updateTask(task);
        try {
            JSONObject export = auditQueryService.exportAll(paramsOf(task), MAX_ROWS);
            String csv = export.getString("csv");
            // Wave74：数据已生成，待写盘
            task.put("progress", PROGRESS_GENERATED);
            updateTask(task);
            Files.createDirectories(exportDir);
            Path file = exportDir.resolve(taskId + ".csv");
            Path tmp = file.resolveSibling(file.getFileName().toString() + ".tmp");
            Files.write(tmp, csv.getBytes(StandardCharsets.UTF_8));
            move(tmp, file);
            int rows = export.getIntValue("rows");
            int total = export.getIntValue("total");
            task.put("rows", rows);
            task.put("total", total);
            task.put("size", Files.size(file));
            if (total > rows) {
                task.put("note", "超过上限 " + MAX_ROWS + " 条，仅导出前 " + MAX_ROWS + " 条（共 " + total + " 条匹配）");
            }
            task.put("status", "SUCCESS");
            task.put("progress", PROGRESS_DONE);
        } catch (Exception e) {
            logger.warn("audit export task {} failed: {}", taskId, e.getMessage());
            task.put("status", "FAILED");
            task.put("progress", PROGRESS_CREATED);
            task.put("error", brief(e));
        }
        task.put("finishedAt", now());
        updateTask(task);
    }

    /** 任务列表（最新在前，最多 20 条；Wave62-A：查询前顺带清理超过 TTL 天的已结束任务）。 */
    public List<JSONObject> list() {
        synchronized (lock) {
            JSONArray arr = loadSafe();
            if (purgeExpired(arr) > 0) {
                trimAndWrite(arr);
            }
            List<JSONObject> out = new ArrayList<JSONObject>();
            for (int i = arr.size() - 1; i >= 0; i--) {
                JSONObject o = arr.getJSONObject(i);
                if (o != null) {
                    // Wave74：旧任务无 progress 字段时按状态推导（SUCCESS→100，RUNNING→50，其余 0）
                    if (!o.containsKey("progress")) {
                        o.put("progress", progressOf(o));
                    }
                    out.add(o);
                }
            }
            return out;
        }
    }

    /**
     * 清理已结束任务（Wave62-A）：which=all（清 SUCCESS 与 FAILED）/ SUCCESS / FAILED（忽略大小写，空=all）；
     * PENDING / RUNNING 始终保留；同时删除对应 CSV 文件。返回删除数量。
     * 只读角色抛 SecurityException；which 非法抛 IllegalArgumentException。
     */
    public int clearFinished(String which, boolean canOperate) {
        if (!canOperate) {
            throw new SecurityException("当前账号为只读角色，无法清理导出任务");
        }
        String w = which == null ? "all" : which.trim();
        if (w.isEmpty()) {
            w = "all";
        }
        if (!"all".equalsIgnoreCase(w) && !"SUCCESS".equalsIgnoreCase(w) && !"FAILED".equalsIgnoreCase(w)) {
            throw new IllegalArgumentException("which 仅支持 all / SUCCESS / FAILED");
        }
        boolean clearSuccess = !"FAILED".equalsIgnoreCase(w);
        boolean clearFailed = !"SUCCESS".equalsIgnoreCase(w);
        int removed = 0;
        synchronized (lock) {
            JSONArray arr = loadSafe();
            for (int i = arr.size() - 1; i >= 0; i--) {
                JSONObject t = arr.getJSONObject(i);
                if (t == null) {
                    continue;
                }
                String st = t.getString("status");
                boolean isSuccess = st != null && "SUCCESS".equalsIgnoreCase(st);
                boolean isFailed = st != null && "FAILED".equalsIgnoreCase(st);
                if ((isSuccess && clearSuccess) || (isFailed && clearFailed)) {
                    String id = t.getString("id");
                    arr.remove(i);
                    removed++;
                    if (id != null && !id.isEmpty()) {
                        try {
                            Files.deleteIfExists(exportDir.resolve(id + ".csv"));
                        } catch (Exception ignore) {
                            // 清理文件失败忽略
                        }
                    }
                }
            }
            trimAndWrite(arr);
        }
        return removed;
    }

    /** 任务详情（不存在抛 IllegalArgumentException）。 */
    public JSONObject get(String taskId) {
        JSONObject task = findTask(trimToNull(taskId));
        if (task == null) {
            throw new IllegalArgumentException("导出任务不存在：" + taskId);
        }
        // Wave74：旧任务无 progress 字段时按状态推导
        if (!task.containsKey("progress")) {
            task.put("progress", progressOf(task));
        }
        return task;
    }

    /**
     * 失败任务重试（Wave60-A）：仅 FAILED 状态可重试（其它状态抛 IllegalArgumentException），
     * 重置为 PENDING 并清除上次执行痕迹（startedAt/finishedAt/rows/total/size/note/error），
     * 记录 retriedAt 后重新提交执行器并立即返回任务；只读角色抛 SecurityException。
     */
    public JSONObject retry(String taskId, boolean canOperate) {
        if (!canOperate) {
            throw new SecurityException("当前账号为只读角色，无法重试导出任务");
        }
        JSONObject task = get(taskId);
        if (!"FAILED".equals(task.getString("status"))) {
            throw new IllegalArgumentException("仅失败任务可重试（当前状态：" + task.getString("status") + "）");
        }
        if (task.getIntValue("attempts") >= MAX_ATTEMPTS) {
            throw new IllegalArgumentException("该任务重试次数已达上限（" + MAX_ATTEMPTS
                    + " 次），请重新创建导出任务");
        }
        task.put("status", "PENDING");
        task.put("progress", PROGRESS_CREATED);
        task.remove("startedAt");
        task.remove("finishedAt");
        task.remove("rows");
        task.remove("total");
        task.remove("size");
        task.remove("note");
        task.remove("error");
        task.put("retriedAt", now());
        updateTask(task);
        final String id = task.getString("id");
        executor.submit(new Runnable() {
            @Override
            public void run() {
                execute(id);
            }
        });
        return task;
    }

    /**
     * 批量重试所有失败任务（Wave67）：把所有 FAILED 状态任务一次性重置为 PENDING（清除上次执行痕迹、
     * 记录 retriedAt）后按顺序提交单线程执行器，返回本次重试数量；无失败任务返回 0；只读角色抛 SecurityException。
     */
    public int retryAllFailed(boolean canOperate) {
        if (!canOperate) {
            throw new SecurityException("当前账号为只读角色，无法重试导出任务");
        }
        final List<String> ids = new ArrayList<String>();
        synchronized (lock) {
            JSONArray arr = loadSafe();
            for (int i = 0; i < arr.size(); i++) {
                JSONObject task = arr.getJSONObject(i);
                if (task == null || !"FAILED".equals(task.getString("status"))) {
                    continue;
                }
                // Wave71：达到最大尝试次数的失败任务不参与批量重试
                if (task.getIntValue("attempts") >= MAX_ATTEMPTS) {
                    continue;
                }
                task.put("status", "PENDING");
                task.put("progress", PROGRESS_CREATED);
                task.remove("startedAt");
                task.remove("finishedAt");
                task.remove("rows");
                task.remove("total");
                task.remove("size");
                task.remove("note");
                task.remove("error");
                task.put("retriedAt", now());
                String id = task.getString("id");
                if (id != null && !id.isEmpty()) {
                    ids.add(id);
                }
            }
            if (!ids.isEmpty()) {
                trimAndWrite(arr);
            }
        }
        for (final String id : ids) {
            executor.submit(new Runnable() {
                @Override
                public void run() {
                    execute(id);
                }
            });
        }
        return ids.size();
    }

    /** 下载任务 CSV（任务须 SUCCESS 且文件存在，否则抛 IllegalArgumentException）。 */
    public byte[] download(String taskId) {
        JSONObject task = get(taskId);
        if (!"SUCCESS".equals(task.getString("status"))) {
            throw new IllegalArgumentException("导出任务尚未完成（当前状态：" + task.getString("status") + "）");
        }
        Path file = exportDir.resolve(task.getString("id") + ".csv");
        if (!Files.isRegularFile(file)) {
            throw new IllegalArgumentException("导出文件不存在或已被清理");
        }
        try {
            return Files.readAllBytes(file);
        } catch (IOException e) {
            throw new IllegalStateException("导出文件读取失败：" + e.getMessage());
        }
    }

    /* ---------------- 内部 ---------------- */

    /** Wave74：按状态推导进度百分比（旧任务缺 progress 字段时兜底；SUCCESS→100，RUNNING→50，其余 0）。 */
    private static int progressOf(JSONObject task) {
        String status = task == null ? null : task.getString("status");
        if ("SUCCESS".equals(status)) {
            return PROGRESS_DONE;
        }
        if ("RUNNING".equals(status)) {
            return 50;
        }
        return PROGRESS_CREATED;
    }

    private JSONObject findTask(String taskId) {
        if (taskId == null || taskId.trim().isEmpty()) {
            return null;
        }
        synchronized (lock) {
            JSONArray arr = loadSafe();
            for (int i = 0; i < arr.size(); i++) {
                JSONObject o = arr.getJSONObject(i);
                if (o != null && taskId.trim().equals(o.getString("id"))) {
                    return o;
                }
            }
        }
        return null;
    }

    private void updateTask(JSONObject task) {
        String id = task.getString("id");
        synchronized (lock) {
            JSONArray arr = loadSafe();
            for (int i = 0; i < arr.size(); i++) {
                JSONObject o = arr.getJSONObject(i);
                if (o != null && id != null && id.equals(o.getString("id"))) {
                    arr.set(i, task);
                    break;
                }
            }
            trimAndWrite(arr);
        }
    }

    /**
     * 定时清理过期任务（Wave63-B）：每小时触发一次（应用已启用 @EnableScheduling），
     * 清理 createdAt 超过 TASK_TTL_DAYS 天的 SUCCESS/FAILED 任务并删除对应 CSV；返回本次清理数量（供测试同步调用）。
     */
    @Scheduled(fixedDelay = 3600000L)
    public int scheduledPurge() {
        synchronized (lock) {
            JSONArray arr = loadSafe();
            int removed = purgeExpired(arr);
            if (removed > 0) {
                trimAndWrite(arr);
                logger.info("audit export task scheduled purge removed {}", removed);
            }
            return removed;
        }
    }

    /**
     * 清理超期任务（Wave62-A；Wave63-B 改为返回清理数量，须在 lock 内调用）：createdAt 早于 TASK_TTL_DAYS 天且状态为
     * SUCCESS / FAILED 的任务移除并删除对应 CSV；PENDING / RUNNING 与 createdAt 无法解析的任务保留。
     */
    private int purgeExpired(JSONArray arr) {
        if (arr == null || arr.isEmpty()) {
            return 0;
        }
        long cutoff = System.currentTimeMillis() - TASK_TTL_DAYS * 86400000L;
        int removed = 0;
        for (int i = arr.size() - 1; i >= 0; i--) {
            JSONObject t = arr.getJSONObject(i);
            if (t == null) {
                arr.remove(i);
                removed++;
                continue;
            }
            String st = t.getString("status");
            if (!"SUCCESS".equalsIgnoreCase(st) && !"FAILED".equalsIgnoreCase(st)) {
                continue;
            }
            Long created = parseTime(t.getString("createdAt"));
            if (created != null && created < cutoff) {
                String id = t.getString("id");
                arr.remove(i);
                removed++;
                if (id != null && !id.isEmpty()) {
                    try {
                        Files.deleteIfExists(exportDir.resolve(id + ".csv"));
                    } catch (Exception ignore) {
                        // 清理文件失败忽略
                    }
                }
            }
        }
        return removed;
    }

    private static Long parseTime(String text) {
        String v = trimToNull(text);
        if (v == null) {
            return null;
        }
        try {
            java.text.SimpleDateFormat fmt = new java.text.SimpleDateFormat(TIME_PATTERN);
            fmt.setLenient(false);
            return fmt.parse(v).getTime();
        } catch (Exception e) {
            return null;
        }
    }

    /** 仅保留最近 MAX_TASKS 条，超出的旧任务同步删除其 CSV 文件（须在 lock 内调用）。 */
    private void trimAndWrite(JSONArray arr) {
        while (arr.size() > MAX_TASKS) {
            JSONObject removed = arr.getJSONObject(0);
            arr.remove(0);
            if (removed != null && removed.getString("id") != null) {
                try {
                    Files.deleteIfExists(exportDir.resolve(removed.getString("id") + ".csv"));
                } catch (Exception ignore) {
                    // 清理旧文件失败忽略
                }
            }
        }
        try {
            Path parent = taskPath.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Path tmp = taskPath.resolveSibling(taskPath.getFileName().toString() + ".tmp");
            Files.write(tmp, JSON.toJSONString(arr).getBytes(StandardCharsets.UTF_8));
            move(tmp, taskPath);
        } catch (Exception e) {
            logger.warn("audit export task store write failed: {}", e.getMessage());
        }
    }

    private JSONArray loadSafe() {
        try {
            if (!Files.exists(taskPath)) {
                return new JSONArray();
            }
            String text = new String(Files.readAllBytes(taskPath), StandardCharsets.UTF_8).trim();
            if (text.isEmpty()) {
                return new JSONArray();
            }
            JSONArray arr = JSON.parseArray(text);
            return arr == null ? new JSONArray() : arr;
        } catch (Exception e) {
            logger.warn("audit export task store parse failed: {}", e.getMessage());
            return new JSONArray();
        }
    }

    /** 仅保留筛选四参（截断 200 字符），供任务重放与页面摘要。 */
    private static JSONObject filterSummary(Map<String, String> p) {
        JSONObject out = new JSONObject();
        out.put("operator", cut(p.get("operator")));
        out.put("source", cut(p.get("source")));
        out.put("beginTime", cut(p.get("beginTime")));
        out.put("endTime", cut(p.get("endTime")));
        out.put("order", "asc".equalsIgnoreCase(p.get("order")) ? "asc" : "desc");
        return out;
    }

    private static Map<String, String> paramsOf(JSONObject task) {
        Map<String, String> out = new HashMap<String, String>();
        JSONObject p = task.getJSONObject("params");
        if (p != null) {
            for (String key : p.keySet()) {
                String v = p.getString(key);
                if (v != null && !v.trim().isEmpty()) {
                    out.put(key, v.trim());
                }
            }
        }
        return out;
    }

    private static String cut(String v) {
        if (v == null) {
            return "";
        }
        String s = v.trim();
        return s.length() > 200 ? s.substring(0, 200) : s;
    }

    private static void move(Path tmp, Path file) throws IOException {
        try {
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static String now() {
        return new SimpleDateFormat(TIME_PATTERN).format(new Date());
    }

    private static String brief(Exception e) {
        String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
        return msg.length() > 200 ? msg.substring(0, 200) : msg;
    }

    private static String trimToNull(String s) {
        if (s == null) {
            return null;
        }
        String v = s.trim();
        return v.isEmpty() ? null : v;
    }
}
