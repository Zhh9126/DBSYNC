/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.biz.replay;

import com.alibaba.fastjson2.JSON;
import org.dbdatasync.biz.DataSyncService;
import org.dbdatasync.common.model.Paging;
import org.dbdatasync.common.util.StringUtil;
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

    @Resource
    private DataSyncService dataSyncService;

    /** Wave101：批次历史持久化（LOG 存储，复用现有建表与清理机制） */
    @Resource
    private StorageService storageService;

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
            batch.finished = true;
            batch.endTime = System.currentTimeMillis();
            batch.current = "";
            logger.info("批量重推批次完成: batchId={}, total={}, ok={}, failed={}",
                    batch.batchId, batch.items.size(), batch.ok, batch.failed);
            // Wave101：完成快照落 LOG 存储（失败不影响批次结果，只告警）
            persistBatch(batch);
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
