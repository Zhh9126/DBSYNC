/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.biz.replay;

import com.alibaba.fastjson2.JSON;
import org.dbdatasync.biz.DataSyncService;
import org.dbdatasync.common.model.Paging;
import org.dbdatasync.common.util.StringUtil;
import org.dbdatasync.parser.ProfileComponent;
import org.dbdatasync.parser.model.SystemConfig;
import org.dbdatasync.sdk.constant.ConfigConstant;
import org.dbdatasync.sdk.enums.StorageEnum;
import org.dbdatasync.sdk.filter.Query;
import org.dbdatasync.sdk.storage.StorageService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.util.Assert;

import javax.annotation.Resource;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Wave100：服务端批量重推编排（进度可查）。
 *
 * <p>背景：Wave89 的一键批量重推在前端逐行串行调用 /monitor/sync——每行一个 HTTP
 * 往返、浏览器侧阻塞等待、关闭页面即丢失进度且无整体视图（对标 NineData 的任务
 * 进度实时反馈有差距）。本服务把批量重推移到服务端：一次提交全部失败行，服务端
 * 单线程串行重推（链路 Router 重放确认与迁移直写的连接时序均不宜并发），前端
 * 通过 getProgress 轮询批次进度（总数/已处理/成功/失败/当前项/耗时）。</p>
 *
 * <p>进度状态存内存（不落库）：批量重推是短时会话，批次按 FIFO 保留最近
 * {@link #MAX_BATCHES} 个（服务重启后进度会话失效属预期，重推本身幂等可重提）。</p>
 *
 * <p>Wave101：批次完成时把统计快照持久化到系统 LOG 存储（type=replay_batch），
 * 服务重启后仍可查历史批次（进度会话丢失但历史结果保留），对标 NineData 任务
 * 历史可审计。</p>
 *
 * @author DBDataSync
 * @version 2.1.6
 * @date 2026-12-29
 */
@Service("replayBatchService")
public class ReplayBatchService {

    private static final Logger logger = LoggerFactory.getLogger(ReplayBatchService.class);

    /** 最大保留批次数（FIFO 淘汰，防内存膨胀） */
    private static final int MAX_BATCHES = 50;

    /** 进度接口返回的失败明细错误摘要上限 */
    private static final int MAX_ERRORS = 10;

    /** 单条错误摘要截断长度（失败堆栈消息可能很长） */
    private static final int ERROR_MAX_LEN = 200;

    /** 批次历史在 LOG 存储中的类型标识（与连接器/驱动等系统日志区分） */
    private static final String LOG_TYPE_REPLAY_BATCH = "replay_batch";

    /**
     * Wave105：批次历史保留天数（超期历史在批次提交时惰性淘汰；
     * 手动「清空日志」仍即时全清，两者与日志清理语义联动）。
     * Wave107：改为系统配置 replayBatchHistoryRetentionDays 可调（默认 30、
     * 非法值兜底），未配置时回落该常量。
     */
    private static final long HISTORY_RETENTION_DAYS = 30;

    /** 历史清理分页扫描每页行数 */
    private static final int HISTORY_SCAN_PAGE_SIZE = 100;

    /** 历史清理分页扫描页数上限（兜底防死循环：极端量级下截断本轮清理） */
    private static final int HISTORY_SCAN_MAX_PAGES = 100;

    @Resource
    private DataSyncService dataSyncService;

    /** Wave101：批次历史持久化（LOG 存储，复用现有建表与清理机制） */
    @Resource
    private StorageService storageService;

    /** Wave107：系统配置读取（重推历史保留天数可调） */
    @Resource
    private ProfileComponent profileComponent;

    /** 批次表：batchId -&gt; 批次状态 */
    private final ConcurrentHashMap<String, ReplayBatch> batches = new ConcurrentHashMap<>();

    /** 批次创建顺序（FIFO 淘汰用） */
    private final ConcurrentLinkedQueue<String> order = new ConcurrentLinkedQueue<>();

    /** 批次自增序号（batchId 唯一性） */
    private final AtomicLong seq = new AtomicLong();

    /**
     * 批量重推执行线程：单线程串行。
     * 链路场景 Router 重放依赖写入确认时序、迁移场景直写复用连接，均不宜并发重放。
     */
    private final ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "replay-batch-worker");
        t.setDaemon(true);
        return t;
    });

    /**
     * 提交批量重推批次（立即返回批次 ID，重推在服务端异步串行执行）。
     *
     * @param items 重推项列表，每项必须包含 metaId / messageId，可含 migration
     * @return 批次 ID（用于进度查询）
     */
    public String startBatch(List<Map<String, String>> items) {
        Assert.notEmpty(items, "重推项列表为空");
        for (Map<String, String> item : items) {
            Assert.notNull(item, "重推项为空");
            Assert.hasText(item.get("metaId"), "重推项缺少 metaId");
            Assert.hasText(item.get("messageId"), "重推项缺少 messageId");
        }
        String batchId = System.currentTimeMillis() + "-" + seq.incrementAndGet();
        ReplayBatch batch = new ReplayBatch(batchId, items);
        batches.put(batchId, batch);
        order.offer(batchId);
        evict();
        // Wave105：惰性清理超期批次历史（失败只告警不阻断提交）
        evictExpiredHistory();
        executor.execute(() -> run(batch));
        logger.info("批量重推批次已提交: batchId={}, size={}", batchId, items.size());
        return batchId;
    }

    /**
     * 查询批次进度（批次不存在或已被 FIFO 淘汰时抛错）。
     *
     * @param batchId 批次 ID
     * @return 进度视图（total/done/ok/failed/running/finished/startTime/endTime/costMs/current/errors）
     */
    public Map<String, Object> getProgress(String batchId) {
        Assert.hasText(batchId, "The batchId is null.");
        ReplayBatch batch = batches.get(batchId);
        Assert.notNull(batch, "重推批次不存在或已过期（仅保留最近 " + MAX_BATCHES + " 批）");
        Map<String, Object> view = new HashMap<>(16);
        view.put("batchId", batch.batchId);
        view.put("total", batch.items.size());
        view.put("done", batch.done);
        view.put("ok", batch.ok);
        view.put("failed", batch.failed);
        view.put("running", !batch.finished);
        view.put("finished", batch.finished);
        view.put("current", batch.current == null ? "" : batch.current);
        view.put("startTime", batch.startTime);
        view.put("endTime", batch.finished ? batch.endTime : 0L);
        view.put("costMs", (batch.finished ? batch.endTime : System.currentTimeMillis()) - batch.startTime);
        // 失败明细错误摘要（上限截断，避免大批量失败时进度报文过大）
        List<Map<String, String>> errors = new ArrayList<>(Math.min(MAX_ERRORS, batch.errors.size()));
        synchronized (batch.errors) {
            for (int i = 0; i < batch.errors.size() && i < MAX_ERRORS; i++) {
                errors.add(batch.errors.get(i));
            }
        }
        view.put("errors", errors);
        return view;
    }

    /**
     * 批次执行主体：逐项调用单行重推（复用 DataSyncService.sync 全部既有语义——
     * 迁移直写/链路确认、成功删明细并自减 failTotal、失败保留明细），成败只计数。
     */
    private void run(ReplayBatch batch) {
        try {
            for (int i = 0; i < batch.items.size(); i++) {
                Map<String, String> item = batch.items.get(i);
                String messageId = item.get("messageId");
                batch.current = messageId;
                try {
                    dataSyncService.sync(item);
                    batch.ok++;
                } catch (Exception e) {
                    batch.failed++;
                    batch.addError(messageId, e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
                    logger.warn("批量重推单行失败: batchId={}, messageId={}, error={}",
                            batch.batchId, messageId, e.getMessage());
                }
                batch.done++;
            }
        } finally {
            batch.endTime = System.currentTimeMillis();
            batch.current = "";
            logger.info("批量重推批次完成: batchId={}, total={}, ok={}, failed={}",
                    batch.batchId, batch.items.size(), batch.ok, batch.failed);
            // Wave101：完成快照落 LOG 存储（失败不影响批次结果，只告警）
            persistBatch(batch);
            // Wave105：finished 必须最后置位——历史落库完成后才宣告批次完结，
            // 消除「调用方看到 finished 即查历史却尚未写入」的竞态窗口
            batch.finished = true;
        }
    }

    /**
     * Wave101：查询历史批次（分页，含重启前完成的批次）——从 LOG 存储按
     * type=replay_batch 过滤，JSON 快照反序列化为统计视图（batchId/total/ok/
     * failed/costMs/startTime/endTime/errors）。清空日志（clearLog）会连带清除。
     *
     * @param pageNum 页码（从 1 开始）
     * @param pageSize 每页条数
     * @return 历史批次分页
     */
    public Paging history(int pageNum, int pageSize) {
        Query query = new Query(pageNum < 1 ? 1 : pageNum, pageSize < 1 ? 20 : pageSize);
        query.addFilter(ConfigConstant.CONFIG_MODEL_TYPE, LOG_TYPE_REPLAY_BATCH);
        query.setType(StorageEnum.LOG);
        Paging paging = storageService.query(query);
        List<Map> rows = (List<Map>) paging.getData();
        List<Map<String, Object>> history = new ArrayList<>(rows == null ? 0 : rows.size());
        if (rows != null) {
            for (Map row : rows) {
                Object json = row.get(ConfigConstant.CONFIG_MODEL_JSON);
                Map<String, Object> snapshot = null;
                if (json != null && StringUtil.isNotBlank(String.valueOf(json))) {
                    try {
                        snapshot = JSON.parseObject(String.valueOf(json));
                    } catch (Exception e) {
                        logger.warn("历史批次快照解析失败: {}", e.getMessage());
                    }
                }
                if (snapshot == null) {
                    snapshot = new LinkedHashMap<>(4);
                }
                // 行主键与时间兜底（快照字段优先）
                snapshot.putIfAbsent("batchId", String.valueOf(row.get(ConfigConstant.CONFIG_MODEL_ID)));
                snapshot.putIfAbsent("createTime", row.get(ConfigConstant.CONFIG_MODEL_CREATE_TIME));
                history.add(snapshot);
            }
        }
        paging.setData(history);
        return paging;
    }

    /** 批次完成快照写入 LOG 存储（一行：ID=batchId / TYPE=replay_batch / JSON=统计+错误摘要） */
    private void persistBatch(ReplayBatch batch) {
        if (storageService == null) {
            return;
        }
        try {
            Map<String, Object> snapshot = new LinkedHashMap<>(12);
            snapshot.put("batchId", batch.batchId);
            snapshot.put("total", batch.items.size());
            snapshot.put("ok", batch.ok);
            snapshot.put("failed", batch.failed);
            snapshot.put("startTime", batch.startTime);
            snapshot.put("endTime", batch.endTime);
            snapshot.put("costMs", batch.endTime - batch.startTime);
            List<Map<String, String>> errors = new ArrayList<>(Math.min(MAX_ERRORS, batch.errors.size()));
            synchronized (batch.errors) {
                for (int i = 0; i < batch.errors.size() && i < MAX_ERRORS; i++) {
                    errors.add(batch.errors.get(i));
                }
            }
            snapshot.put("errors", errors);

            Map<String, Object> params = new HashMap<>(8);
            params.put(ConfigConstant.CONFIG_MODEL_ID, batch.batchId);
            params.put(ConfigConstant.CONFIG_MODEL_TYPE, LOG_TYPE_REPLAY_BATCH);
            params.put(ConfigConstant.CONFIG_MODEL_JSON, JSON.toJSONString(snapshot));
            params.put(ConfigConstant.CONFIG_MODEL_CREATE_TIME, batch.endTime);
            storageService.add(StorageEnum.LOG, params);
        } catch (Exception e) {
            logger.warn("批量重推批次历史写入失败（不影响批次执行结果）: batchId={}, error={}",
                    batch.batchId, e.getMessage());
        }
    }

    /**
     * Wave108：保留天数信息（前端历史批次弹窗联动提示用）——
     * 当前生效保留天数 + 是否使用默认值（未配置/非法回落）。
     */
    public Map<String, Object> retentionInfo() {
        long days = resolveRetentionDays();
        Map<String, Object> info = new HashMap<>(4);
        info.put("retentionDays", days);
        info.put("defaultDays", HISTORY_RETENTION_DAYS);
        info.put("usingDefault", days == HISTORY_RETENTION_DAYS);
        return info;
    }

    /**
     * Wave109：历史批次 CSV 导出（对标 NineData 历史导出）——分页遍历全部历史
     * 批次（最多 maxRows 行兜底防超大导出），UTF-8 BOM 头 + CSV 转义（逗号/
     * 引号/换行字段加引号包裹并双引号转义）。空历史返回仅表头。
     *
     * @param maxRows 导出上限（<=0 或超 5000 按 1000 兜底）
     * @return CSV 文本（含 BOM）
     */
    public String exportHistoryCsv(int maxRows) {
        return exportHistoryCsv(maxRows, null, null, false);
    }

    /**
     * Wave111：历史批次 CSV 导出筛选联动——完成时间窗 [startTime, endTime]（毫秒，
     * null 不限）+ onlyFailed（只导含失败的批次）；其余语义同无参版本。
     */
    public String exportHistoryCsv(int maxRows, Long startTime, Long endTime, boolean onlyFailed) {
        if (maxRows <= 0 || maxRows > 5000) {
            maxRows = 1000;
        }
        StringBuilder sb = new StringBuilder();
        // UTF-8 BOM：Excel 识别中文表头
        sb.append('\ufeff');
        sb.append("批次ID,总数,成功,失败,耗时(ms),开始时间,完成时间,失败摘要\r\n");
        int exported = 0;
        int pageNum = 1;
        while (exported < maxRows && pageNum <= HISTORY_SCAN_MAX_PAGES) {
            Query query = new Query(pageNum, HISTORY_SCAN_PAGE_SIZE);
            query.addFilter(ConfigConstant.CONFIG_MODEL_TYPE, LOG_TYPE_REPLAY_BATCH);
            query.setType(StorageEnum.LOG);
            Paging paging = storageService.query(query);
            List<Map> rows = (List<Map>) paging.getData();
            if (rows == null || rows.isEmpty()) {
                break;
            }
            for (Map row : rows) {
                if (exported >= maxRows) {
                    break;
                }
                Map<String, Object> snapshot = null;
                Object json = row.get(ConfigConstant.CONFIG_MODEL_JSON);
                if (json != null && StringUtil.isNotBlank(String.valueOf(json))) {
                    try {
                        snapshot = JSON.parseObject(String.valueOf(json));
                    } catch (Exception ignore) {
                        // 解析失败的行用原始字段兜底
                    }
                }
                if (snapshot == null) {
                    snapshot = new LinkedHashMap<>(2);
                    snapshot.put("batchId", String.valueOf(row.get(ConfigConstant.CONFIG_MODEL_ID)));
                }
                long endTimeMs = toLongV(snapshot.get("endTime"));
                // Wave111：完成时间窗过滤（无 endTime 的兜底行按 CREATE_TIME 判）
                long effectiveEnd = endTimeMs > 0 ? endTimeMs : toLongV(row.get(ConfigConstant.CONFIG_MODEL_CREATE_TIME));
                if (startTime != null && effectiveEnd < startTime) {
                    continue;
                }
                if (endTime != null && effectiveEnd > endTime) {
                    continue;
                }
                // Wave111：仅失败批次过滤
                if (onlyFailed && toLongV(snapshot.get("failed")) <= 0) {
                    continue;
                }
                long startTimeMs = toLongV(snapshot.get("startTime"));
                sb.append(csvCell(String.valueOf(snapshot.get("batchId")))).append(',')
                        .append(csvCell(String.valueOf(snapshot.get("total")))).append(',')
                        .append(csvCell(String.valueOf(snapshot.get("ok")))).append(',')
                        .append(csvCell(String.valueOf(snapshot.get("failed")))).append(',')
                        .append(csvCell(String.valueOf(snapshot.get("costMs")))).append(',')
                        .append(csvCell(startTimeMs > 0 ? formatCsvTime(startTimeMs) : "")).append(',')
                        .append(csvCell(endTimeMs > 0 ? formatCsvTime(endTimeMs) : "")).append(',')
                        .append(csvCell(joinErrors(snapshot.get("errors")))).append("\r\n");
                exported++;
            }
            pageNum++;
        }
        return sb.toString();
    }

    /** 失败摘要拼串（前 10 条：messageId：message；分隔） */
    private static String joinErrors(Object errors) {
        if (!(errors instanceof List) || ((List<?>) errors).isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (Object e : (List<?>) errors) {
            if (!(e instanceof Map)) {
                continue;
            }
            Map<?, ?> err = (Map<?, ?>) e;
            if (sb.length() > 0) {
                sb.append("；");
            }
            sb.append(String.valueOf(err.get("messageId"))).append("：")
                    .append(String.valueOf(err.get("message")));
        }
        return sb.toString();
    }

    /** 毫秒时间戳 → yyyy-MM-dd HH:mm:ss（CSV 展示用） */
    private static String formatCsvTime(long millis) {
        return new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(new java.util.Date(millis));
    }

    /** CSV 单元格转义：含逗号/引号/换行时引号包裹并把内部引号翻倍（换行合并为单空格） */
    static String csvCell(String value) {
        if (value == null) {
            return "";
        }
        String v = value.replaceAll("[\\r\\n]+", " ");
        if (v.indexOf(',') >= 0 || v.indexOf('"') >= 0) {
            return '"' + v.replace("\"", "\"\"") + '"';
        }
        return v;
    }

    /** 数值列值安全转 long（null/非法返回 0） */
    private static long toLongV(Object value) {
        if (value instanceof Number) {
            return ((Number) value).longValue();
        }
        try {
            return value == null ? 0L : Long.parseLong(String.valueOf(value).trim());
        } catch (NumberFormatException e) {
            return 0L;
        }
    }

    /**
     * Wave107：解析重推历史保留天数——系统配置 replayBatchHistoryRetentionDays
     * （默认 30），非法值（<=0）或未配置组件时回落默认；上限 365 防误配。
     */
    long resolveRetentionDays() {
        try {
            SystemConfig config = profileComponent == null ? null : profileComponent.getSystemConfig();
            if (config != null) {
                int days = config.getReplayBatchHistoryRetentionDays();
                if (days > 0) {
                    return Math.min(days, 365);
                }
            }
        } catch (Exception e) {
            logger.warn("读取重推历史保留配置失败（回落默认 {} 天）: {}", HISTORY_RETENTION_DAYS, e.getMessage());
        }
        return HISTORY_RETENTION_DAYS;
    }

    /**
     * Wave105：淘汰超期批次历史（保留 {@link #resolveRetentionDays()} 天）——
     * 在批次提交时惰性触发（批量重推频率低但足够及时，无需独立定时线程）。
     * 分页扫描 type=replay_batch 的 LOG 行，CREATE_TIME 早于截止时间的逐行删除；
     * 删除会使分页移位，故每删一页即重查第一页；无删除则翻页推进。
     * 手动「清空日志」（clearLog）不受影响（即时全清）。
     */
    private void evictExpiredHistory() {
        if (storageService == null) {
            return;
        }
        try {
            long deadline = System.currentTimeMillis() - resolveRetentionDays() * 24L * 3600L * 1000L;
            int pageNum = 1;
            while (pageNum <= HISTORY_SCAN_MAX_PAGES) {
                Query query = new Query(pageNum, HISTORY_SCAN_PAGE_SIZE);
                query.addFilter(ConfigConstant.CONFIG_MODEL_TYPE, LOG_TYPE_REPLAY_BATCH);
                query.setType(StorageEnum.LOG);
                Paging paging = storageService.query(query);
                List<Map> rows = (List<Map>) paging.getData();
                if (rows == null || rows.isEmpty()) {
                    return;
                }
                int removed = 0;
                for (Map row : rows) {
                    Object id = row.get(ConfigConstant.CONFIG_MODEL_ID);
                    long createTime = toLong(row.get(ConfigConstant.CONFIG_MODEL_CREATE_TIME));
                    if (id != null && createTime > 0 && createTime < deadline) {
                        storageService.remove(StorageEnum.LOG, String.valueOf(id));
                        removed++;
                    }
                }
                if (removed == 0) {
                    // 本页无超期行：翻页继续（后续页更旧或已到末尾）
                    pageNum++;
                }
                // 有删除时行集移位，重查当前页
            }
        } catch (Exception e) {
            logger.warn("批量重推历史保留期清理失败（不影响批次提交）: {}", e.getMessage());
        }
    }

    /** 数值/字符串安全转 long（null/非法返回 0） */
    private static long toLong(Object value) {
        if (value instanceof Number) {
            return ((Number) value).longValue();
        }
        try {
            return value == null ? 0L : Long.parseLong(String.valueOf(value).trim());
        } catch (NumberFormatException e) {
            return 0L;
        }
    }

    /** FIFO 淘汰旧批次（进度视图不可变快照，淘汰不影响已执行的重推结果） */
    private void evict() {
        while (order.size() > MAX_BATCHES) {
            String head = order.poll();
            if (head == null) {
                return;
            }
            batches.remove(head);
        }
    }

    /**
     * 批次状态（单写者多读者：done/ok/failed/current/finished 只在执行线程写、
     * 进度查询线程读，volatile 保证可见性即可；errors 用同步块保护）。
     */
    private static final class ReplayBatch {

        private final String batchId;
        private final List<Map<String, String>> items;
        private final long startTime = System.currentTimeMillis();
        private volatile int done;
        private volatile int ok;
        private volatile int failed;
        private volatile String current = "";
        private volatile boolean finished;
        private volatile long endTime;
        private final List<Map<String, String>> errors = Collections.synchronizedList(new ArrayList<>());

        private ReplayBatch(String batchId, List<Map<String, String>> items) {
            this.batchId = batchId;
            this.items = items;
        }

        private void addError(String messageId, String message) {
            Map<String, String> error = new HashMap<>(4);
            error.put("messageId", messageId == null ? "" : messageId);
            error.put("message", message.length() > ERROR_MAX_LEN ? message.substring(0, ERROR_MAX_LEN) : message);
            errors.add(error);
        }
    }
}
