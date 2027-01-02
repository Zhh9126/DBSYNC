package org.dbdatasync.biz.llm;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/**
 * LLM 网关（Wave46-A）：OpenAI 兼容 chat/completions 风格的调用封装。
 *
 * <p>dbdatasync.llm.* 未配置时 {@link #available()} 为 false，上层服务
 * （ChatDbaService / Text2SqlService）据此降级走本地规则版，平台无外部强依赖。
 * 连接/读写网络异常不在本层捕获（直接外抛由调用方降级）；HTTP 非 2xx 与
 * 响应解析失败抛 IllegalStateException（含状态码与响应前 200 字符）。</p>
 *
 * <p>Wave47-B：可选注入 {@link LlmConfigService} 后，available()/chat() 的取值改为
 * 动态配置优先（enabled/apiUrl/apiKey/model/timeout 五项，动态文件有值用动态，
 * 否则用 @Value 静态值）；未注入时保持原有纯静态逻辑（回归兼容）。</p>
 */
@Component("llmGatewayService")
public class LlmGatewayService {

    private static final int DEFAULT_TIMEOUT_MILLIS = 15000;
    private static final int MAX_SNIPPET = 200;

    private final boolean enabled;
    private final String apiUrl;
    private final String apiKey;
    private final String model;
    private final int timeoutMillis;

    private LlmConfigService llmConfigService;

    @Autowired
    public LlmGatewayService(
            @Value("${dbdatasync.llm.enabled:false}") boolean enabled,
            @Value("${dbdatasync.llm.apiUrl:}") String apiUrl,
            @Value("${dbdatasync.llm.apiKey:}") String apiKey,
            @Value("${dbdatasync.llm.model:}") String model,
            @Value("${dbdatasync.llm.timeoutMillis:15000}") int timeoutMillis) {
        this.enabled = enabled;
        this.apiUrl = trim(apiUrl);
        this.apiKey = trim(apiKey);
        this.model = trim(model);
        this.timeoutMillis = timeoutMillis > 0 ? timeoutMillis : DEFAULT_TIMEOUT_MILLIS;
    }

    /** 测试便捷构造（enabled=true，超时缺省 15s）。 */
    public LlmGatewayService(String apiUrl, String apiKey, String model) {
        this(true, apiUrl, apiKey, model, DEFAULT_TIMEOUT_MILLIS);
    }

    /** Wave47-B：动态配置服务可选注入，未注入 bean 时保持 @Value 静态配置。 */
    @Autowired(required = false)
    public void setLlmConfigService(LlmConfigService llmConfigService) {
        this.llmConfigService = llmConfigService;
    }

    /** 是否已启用且 apiUrl/apiKey/model 三项齐备（动态配置优先，静态兜底）。 */
    public boolean available() {
        Effective cfg = current();
        return cfg.enabled && notBlank(cfg.apiUrl) && notBlank(cfg.apiKey) && notBlank(cfg.model);
    }

    /* ---------------- Wave69：LLM 用量统计（进程内累计） ---------------- */

    private static final AtomicLong CHAT_CALLS = new AtomicLong();
    private static final AtomicLong STREAM_CALLS = new AtomicLong();
    private static final AtomicLong SUCCESS_CALLS = new AtomicLong();
    private static final AtomicLong FAILED_CALLS = new AtomicLong();
    private static final AtomicLong TOTAL_LATENCY_MILLIS = new AtomicLong();
    private static final AtomicLong MAX_LATENCY_MILLIS = new AtomicLong();
    private static final AtomicReference<String> LAST_CALL_AT = new AtomicReference<String>("");
    private static final AtomicReference<String> LAST_ERROR = new AtomicReference<String>("");
    /** Wave70：按模型维度统计（model -> [calls, success, failed]）。 */
    private static final ConcurrentHashMap<String, long[]> MODEL_CALLS = new ConcurrentHashMap<String, long[]>();
    /** Wave71：按日用量统计（yyyy-MM-dd -> [calls, success, failed]）。 */
    private static final ConcurrentHashMap<String, long[]> DAILY_CALLS = new ConcurrentHashMap<String, long[]>();
    /** Wave73：按场景用量统计（scene -> [calls, success, failed]；默认 chat / stream，探针 probe，语句生成 text2sql）。 */
    private static final ConcurrentHashMap<String, long[]> SCENE_CALLS = new ConcurrentHashMap<String, long[]>();
    /** Wave73：线程内场景标记（调用方 setScene/clearScene 指定，未设置按 chat/stream 兜底）。 */
    private static final ThreadLocal<String> CURRENT_SCENE = new ThreadLocal<String>();

    /**
     * Wave69/Wave70：LLM 用量统计快照（进程内累计，静态以便覆盖所有实例与探针）：
     * {chatCalls, streamCalls, totalCalls, successCalls, failedCalls,
     * avgLatencyMillis, maxLatencyMillis, lastCallAt, lastError,
     * byModel:[{model, calls, success, failed}]（按 calls 降序）}。
     * 仅统计真正发起的 HTTP 调用（未启用/未配置的提前校验失败不计入）。
     */
    public static JSONObject usageStats() {
        long chat = CHAT_CALLS.get();
        long stream = STREAM_CALLS.get();
        long total = chat + stream;
        long totalLatency = TOTAL_LATENCY_MILLIS.get();
        JSONObject out = new JSONObject();
        out.put("chatCalls", chat);
        out.put("streamCalls", stream);
        out.put("totalCalls", total);
        out.put("successCalls", SUCCESS_CALLS.get());
        out.put("failedCalls", FAILED_CALLS.get());
        out.put("avgLatencyMillis", total > 0 ? totalLatency / total : 0L);
        out.put("maxLatencyMillis", MAX_LATENCY_MILLIS.get());
        out.put("lastCallAt", LAST_CALL_AT.get());
        out.put("lastError", LAST_ERROR.get());
        JSONArray byModel = new JSONArray();
        synchronized (MODEL_CALLS) {
            List<Map.Entry<String, long[]>> entries = new ArrayList<Map.Entry<String, long[]>>(
                    MODEL_CALLS.entrySet());
            entries.sort((a, b) -> Long.compare(b.getValue()[0], a.getValue()[0]));
            for (Map.Entry<String, long[]> e : entries) {
                JSONObject m = new JSONObject();
                m.put("model", e.getKey());
                m.put("calls", e.getValue()[0]);
                m.put("success", e.getValue()[1]);
                m.put("failed", e.getValue()[2]);
                byModel.add(m);
            }
        }
        out.put("byModel", byModel);
        // Wave71：按日用量分布（最近 7 个有数据的日期，按日期升序）
        JSONArray byDay = new JSONArray();
        synchronized (DAILY_CALLS) {
            List<Map.Entry<String, long[]>> dayEntries = new ArrayList<Map.Entry<String, long[]>>(
                    DAILY_CALLS.entrySet());
            dayEntries.sort((a, b) -> a.getKey().compareTo(b.getKey()));
            int startIdx = Math.max(0, dayEntries.size() - 7);
            for (int i = startIdx; i < dayEntries.size(); i++) {
                Map.Entry<String, long[]> e = dayEntries.get(i);
                JSONObject d = new JSONObject();
                d.put("date", e.getKey());
                d.put("calls", e.getValue()[0]);
                d.put("success", e.getValue()[1]);
                d.put("failed", e.getValue()[2]);
                byDay.add(d);
            }
        }
        out.put("byDay", byDay);
        // Wave73：按场景用量分布（按 calls 降序）
        JSONArray byScene = new JSONArray();
        synchronized (SCENE_CALLS) {
            List<Map.Entry<String, long[]>> sceneEntries = new ArrayList<Map.Entry<String, long[]>>(
                    SCENE_CALLS.entrySet());
            sceneEntries.sort((a, b) -> Long.compare(b.getValue()[0], a.getValue()[0]));
            for (Map.Entry<String, long[]> e : sceneEntries) {
                JSONObject sc = new JSONObject();
                sc.put("scene", e.getKey());
                sc.put("calls", e.getValue()[0]);
                sc.put("success", e.getValue()[1]);
                sc.put("failed", e.getValue()[2]);
                byScene.add(sc);
            }
        }
        out.put("byScene", byScene);
        return out;
    }

    /**
     * Wave75：LLM 用量按日趋势（最近 days 天连续日期序列，无数据日期补 0；days 仅支持 1-30，非法抛
     * IllegalArgumentException）。返回 {days, startDate, endDate, maxCalls, points:[{date, calls, success, failed}]}，
     * points 按日期升序（最早在前，今天在最后），供前端折线图与趋势导出使用。
     */
    public static JSONObject usageTrend(int days) {
        if (days < 1 || days > 30) {
            throw new IllegalArgumentException("days 仅支持 1-30");
        }
        SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd");
        Calendar cal = Calendar.getInstance();
        cal.set(Calendar.HOUR_OF_DAY, 0);
        cal.set(Calendar.MINUTE, 0);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        cal.add(Calendar.DAY_OF_MONTH, -(days - 1));
        JSONObject out = new JSONObject();
        out.put("days", days);
        JSONArray points = new JSONArray();
        long maxCalls = 0L;
        synchronized (DAILY_CALLS) {
            for (int i = 0; i < days; i++) {
                String date = fmt.format(cal.getTime());
                long[] stat = DAILY_CALLS.get(date);
                long calls = stat == null ? 0L : stat[0];
                JSONObject p = new JSONObject();
                p.put("date", date);
                p.put("calls", calls);
                p.put("success", stat == null ? 0L : stat[1]);
                p.put("failed", stat == null ? 0L : stat[2]);
                points.add(p);
                if (calls > maxCalls) {
                    maxCalls = calls;
                }
                cal.add(Calendar.DAY_OF_MONTH, 1);
            }
        }
        out.put("startDate", points.getJSONObject(0).getString("date"));
        out.put("endDate", points.getJSONObject(days - 1).getString("date"));
        out.put("maxCalls", maxCalls);
        out.put("points", points);
        return out;
    }

    /**
     * Wave77：LLM 用量按日趋势 CSV 导出（UTF-8 BOM）：表头「日期,调用次数,成功,失败」，
     * 逐行输出最近 days 天连续日期（无数据日补 0，日期升序），末尾追加「合计」汇总行。
     */
    public static String usageTrendCsv(int days) {
        JSONObject trend = usageTrend(days);
        JSONArray points = trend.getJSONArray("points");
        long totalCalls = 0L;
        long totalSuccess = 0L;
        long totalFailed = 0L;
        StringBuilder sb = new StringBuilder();
        sb.append('\uFEFF');
        sb.append("日期,调用次数,成功,失败\r\n");
        for (int i = 0; i < points.size(); i++) {
            JSONObject p = points.getJSONObject(i);
            long calls = p.getLongValue("calls");
            long success = p.getLongValue("success");
            long failed = p.getLongValue("failed");
            sb.append(csvField(p.getString("date"))).append(',')
                    .append(calls).append(',')
                    .append(success).append(',')
                    .append(failed).append("\r\n");
            totalCalls += calls;
            totalSuccess += success;
            totalFailed += failed;
        }
        sb.append("合计,").append(totalCalls).append(',')
                .append(totalSuccess).append(',')
                .append(totalFailed).append("\r\n");
        return sb.toString();
    }

    /**
     * Wave72：LLM 用量统计 CSV 导出（UTF-8 BOM，长表）：表头「分节,键,调用次数,成功,失败」，
     * 依次输出 汇总（全部）、按场景（byScene，Wave73 起）、按模型（byModel）、按日（byDay）各节；
     * 字段含逗号/引号/换行时双引号包裹并双写引号。
     */
    public static String usageExportCsv() {
        JSONObject st = usageStats();
        StringBuilder sb = new StringBuilder();
        sb.append('\uFEFF');
        sb.append("分节,键,调用次数,成功,失败\r\n");
        sb.append("汇总,全部,").append(st.getLongValue("totalCalls")).append(',')
                .append(st.getLongValue("successCalls")).append(',')
                .append(st.getLongValue("failedCalls")).append("\r\n");
        JSONArray scenes = st.getJSONArray("byScene");
        if (scenes != null) {
            for (int i = 0; i < scenes.size(); i++) {
                JSONObject sc = scenes.getJSONObject(i);
                if (sc == null) {
                    continue;
                }
                sb.append("按场景,").append(csvField(sc.getString("scene"))).append(',')
                        .append(sc.getLongValue("calls")).append(',')
                        .append(sc.getLongValue("success")).append(',')
                        .append(sc.getLongValue("failed")).append("\r\n");
            }
        }
        JSONArray models = st.getJSONArray("byModel");
        if (models != null) {
            for (int i = 0; i < models.size(); i++) {
                JSONObject m = models.getJSONObject(i);
                if (m == null) {
                    continue;
                }
                sb.append("按模型,").append(csvField(m.getString("model"))).append(',')
                        .append(m.getLongValue("calls")).append(',')
                        .append(m.getLongValue("success")).append(',')
                        .append(m.getLongValue("failed")).append("\r\n");
            }
        }
        JSONArray days = st.getJSONArray("byDay");
        if (days != null) {
            for (int i = 0; i < days.size(); i++) {
                JSONObject d = days.getJSONObject(i);
                if (d == null) {
                    continue;
                }
                sb.append("按日,").append(csvField(d.getString("date"))).append(',')
                        .append(d.getLongValue("calls")).append(',')
                        .append(d.getLongValue("success")).append(',')
                        .append(d.getLongValue("failed")).append("\r\n");
            }
        }
        return sb.toString();
    }

    private static String csvField(String value) {
        String v = value == null ? "" : value;
        if (v.indexOf(',') >= 0 || v.indexOf('"') >= 0 || v.indexOf('\n') >= 0 || v.indexOf('\r') >= 0) {
            return "\"" + v.replace("\"", "\"\"") + "\"";
        }
        return v;
    }

    /** Wave70：重置 LLM 用量统计（全部计数器归零并清空按模型分布与最近错误）。 */
    public static void resetUsageStats() {
        CHAT_CALLS.set(0);
        STREAM_CALLS.set(0);
        SUCCESS_CALLS.set(0);
        FAILED_CALLS.set(0);
        TOTAL_LATENCY_MILLIS.set(0);
        MAX_LATENCY_MILLIS.set(0);
        LAST_CALL_AT.set("");
        LAST_ERROR.set("");
        synchronized (MODEL_CALLS) {
            MODEL_CALLS.clear();
        }
        synchronized (DAILY_CALLS) {
            DAILY_CALLS.clear();
        }
        synchronized (SCENE_CALLS) {
            SCENE_CALLS.clear();
        }
    }

    /** Wave73：设置当前线程的用量场景标记（调用方使用后须在 finally 中 clearScene）。 */
    public static void setScene(String scene) {
        if (scene == null || scene.trim().isEmpty()) {
            CURRENT_SCENE.remove();
        } else {
            CURRENT_SCENE.set(scene.trim().toLowerCase(java.util.Locale.ROOT));
        }
    }

    /** Wave73：清除当前线程的用量场景标记。 */
    public static void clearScene() {
        CURRENT_SCENE.remove();
    }

    private static String currentScene(String fallback) {
        String s = CURRENT_SCENE.get();
        if (s == null || s.trim().isEmpty()) {
            return fallback;
        }
        return s.trim().toLowerCase(java.util.Locale.ROOT);
    }

    private static void recordCall(boolean stream, long startAt, boolean ok, String error, String useModel,
                                   String scene) {
        if (stream) {
            STREAM_CALLS.incrementAndGet();
        } else {
            CHAT_CALLS.incrementAndGet();
        }
        if (ok) {
            SUCCESS_CALLS.incrementAndGet();
        } else {
            FAILED_CALLS.incrementAndGet();
            LAST_ERROR.set(error == null ? "" : error);
        }
        long cost = Math.max(0L, System.currentTimeMillis() - startAt);
        TOTAL_LATENCY_MILLIS.addAndGet(cost);
        long prev;
        do {
            prev = MAX_LATENCY_MILLIS.get();
            if (cost <= prev) {
                break;
            }
        } while (!MAX_LATENCY_MILLIS.compareAndSet(prev, cost));
        LAST_CALL_AT.set(new SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(new Date()));
        String modelKey = notBlank(useModel) ? useModel.trim() : "(default)";
        synchronized (MODEL_CALLS) {
            long[] stat = MODEL_CALLS.get(modelKey);
            if (stat == null) {
                stat = new long[3];
                MODEL_CALLS.put(modelKey, stat);
            }
            stat[0]++;
            if (ok) {
                stat[1]++;
            } else {
                stat[2]++;
            }
        }
        // Wave71：按日累计
        String dayKey = new SimpleDateFormat("yyyy-MM-dd").format(new Date());
        synchronized (DAILY_CALLS) {
            long[] dayStat = DAILY_CALLS.get(dayKey);
            if (dayStat == null) {
                dayStat = new long[3];
                DAILY_CALLS.put(dayKey, dayStat);
            }
            dayStat[0]++;
            if (ok) {
                dayStat[1]++;
            } else {
                dayStat[2]++;
            }
        }
        // Wave73：按场景累计
        String sceneKey = notBlank(scene) ? scene.trim().toLowerCase(java.util.Locale.ROOT)
                : (stream ? "stream" : "chat");
        synchronized (SCENE_CALLS) {
            long[] sceneStat = SCENE_CALLS.get(sceneKey);
            if (sceneStat == null) {
                sceneStat = new long[3];
                SCENE_CALLS.put(sceneKey, sceneStat);
            }
            sceneStat[0]++;
            if (ok) {
                sceneStat[1]++;
            } else {
                sceneStat[2]++;
            }
        }
    }

    /** Wave66：智能诊断（含流式）场景生效模型（chatModel 为空回退主 model）。 */
    public String chatModel() {
        Effective cfg = current();
        return notBlank(cfg.chatModel) ? cfg.chatModel : cfg.model;
    }

    /** Wave66：语句生成场景生效模型（text2SqlModel 为空回退主 model）。 */
    public String text2SqlModel() {
        Effective cfg = current();
        return notBlank(cfg.text2SqlModel) ? cfg.text2SqlModel : cfg.model;
    }

    /**
     * 单轮问答：system + user 双消息、temperature=0.2，返回 choices[0].message.content。
     * 未启用或未配置抛 IllegalStateException；网络异常直接外抛由调用方降级。
     * 配置取值动态优先（Wave47-B），密钥为 merged() 返回的明文，仅内部使用不对外暴露。
     */
    public String chat(String systemPrompt, String userPrompt) throws IOException {
        Effective cfg = current();
        requireConfigured(cfg);
        return doChat(cfg, cfg.model, systemPrompt, userPrompt);
    }

    /**
     * Wave66：带场景模型覆盖的单轮问答。modelOverride 为空或与主模型一致时委托两参版本
     * （保证子类覆盖/统一校验路径）；仅当场景模型与主模型不同时才以覆盖模型发起调用。
     */
    public String chat(String systemPrompt, String userPrompt, String modelOverride) throws IOException {
        Effective cfg = current();
        String override = notBlank(modelOverride) ? modelOverride.trim() : "";
        if (override.isEmpty() || override.equals(cfg.model)) {
            return chat(systemPrompt, userPrompt);
        }
        requireConfigured(cfg);
        return doChat(cfg, override, systemPrompt, userPrompt);
    }

    private static void requireConfigured(Effective cfg) {
        if (!cfg.enabled || !notBlank(cfg.apiUrl) || !notBlank(cfg.apiKey) || !notBlank(cfg.model)) {
            throw new IllegalStateException("LLM 未启用或未配置");
        }
    }

    private String doChat(Effective cfg, String useModel, String systemPrompt, String userPrompt)
            throws IOException {
        long startAt = System.currentTimeMillis();
        HttpURLConnection conn = (HttpURLConnection) new URL(cfg.apiUrl).openConnection();
        try {
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(cfg.timeoutMillis);
            conn.setReadTimeout(cfg.timeoutMillis);
            conn.setDoOutput(true);
            conn.setRequestProperty("Authorization", "Bearer " + cfg.apiKey);
            conn.setRequestProperty("Content-Type", "application/json");
            byte[] payload = buildBody(useModel, systemPrompt, userPrompt).getBytes(StandardCharsets.UTF_8);
            conn.setFixedLengthStreamingMode(payload.length);
            try (OutputStream os = conn.getOutputStream()) {
                os.write(payload);
            }
            int status = conn.getResponseCode();
            String body = readStream(status >= 200 && status < 300 ? conn.getInputStream() : conn.getErrorStream());
            if (status < 200 || status >= 300) {
                throw new IllegalStateException("LLM 调用失败 HTTP " + status + "：" + snippet(body));
            }
            String content = extractContent(body);
            recordCall(false, startAt, true, null, useModel, currentScene("chat"));
            return content;
        } catch (IOException | RuntimeException e) {
            recordCall(false, startAt, false, brief(e), useModel, currentScene("chat"));
            throw e;
        } finally {
            conn.disconnect();
        }
    }

    /** Wave59-B：流式问答总时长上限默认值（毫秒，防慢速滴流无限占用连接/线程）。 */
    public static final long STREAM_MAX_DURATION_MILLIS = 60000L;

    /**
     * 流式问答（Wave56-A）：OpenAI 兼容 stream=true（SSE）。POST 请求体在 chat 结构上追加 stream=true，
     * 响应逐行读取 {@code data:} 负载，解析 choices[0].delta.content 回调 onDelta；{@code data: [DONE]} 结束。
     * 未启用或未配置抛 IllegalStateException；HTTP 非 2xx 抛 IllegalStateException（含状态与片段）；
     * 网络/读超时按 IOException 外抛由调用方降级。增量内容为空的 SSE 行（role/空 delta/心跳）自动跳过。
     * 总时长上限默认 {@link #STREAM_MAX_DURATION_MILLIS}。
     */
    public void chatStream(String systemPrompt, String userPrompt, Consumer<String> onDelta) throws IOException {
        chatStream(systemPrompt, userPrompt, onDelta, STREAM_MAX_DURATION_MILLIS);
    }

    /**
     * Wave59-B：带总时长上限的流式问答。除单行读超时（timeoutMillis）外，整个流式读取总耗时
     * 超过 maxDurationMillis（&gt;0 生效，&lt;=0 不限制）即抛 {@link java.net.SocketTimeoutException}
     * （IOException 子类），由调用方按既有 IOException 分支降级或发 error。
     */
    public void chatStream(String systemPrompt, String userPrompt, Consumer<String> onDelta,
                           long maxDurationMillis) throws IOException {
        Effective cfg = current();
        requireConfigured(cfg);
        doChatStream(cfg, cfg.model, systemPrompt, userPrompt, onDelta, maxDurationMillis);
    }

    /**
     * Wave66：带场景模型覆盖与总时长上限的流式问答。modelOverride 为空或与主模型一致时委托四参版本
     * （保证子类覆盖/统一校验路径）；仅当场景模型不同时以覆盖模型发起流式调用。
     */
    public void chatStream(String systemPrompt, String userPrompt, Consumer<String> onDelta,
                           long maxDurationMillis, String modelOverride) throws IOException {
        Effective cfg = current();
        String override = notBlank(modelOverride) ? modelOverride.trim() : "";
        if (override.isEmpty() || override.equals(cfg.model)) {
            chatStream(systemPrompt, userPrompt, onDelta, maxDurationMillis);
            return;
        }
        requireConfigured(cfg);
        doChatStream(cfg, override, systemPrompt, userPrompt, onDelta, maxDurationMillis);
    }

    private void doChatStream(Effective cfg, String useModel, String systemPrompt, String userPrompt,
                              Consumer<String> onDelta, long maxDurationMillis) throws IOException {
        long startAt = System.currentTimeMillis();
        boolean ok = false;
        String err = null;
        HttpURLConnection conn = (HttpURLConnection) new URL(cfg.apiUrl).openConnection();
        try {
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(cfg.timeoutMillis);
            conn.setReadTimeout(cfg.timeoutMillis);
            conn.setDoOutput(true);
            conn.setRequestProperty("Authorization", "Bearer " + cfg.apiKey);
            conn.setRequestProperty("Content-Type", "application/json");
            conn.setRequestProperty("Accept", "text/event-stream");
            byte[] payload = buildStreamBody(useModel, systemPrompt, userPrompt).getBytes(StandardCharsets.UTF_8);
            conn.setFixedLengthStreamingMode(payload.length);
            try (OutputStream os = conn.getOutputStream()) {
                os.write(payload);
            }
            int status = conn.getResponseCode();
            if (status < 200 || status >= 300) {
                String body = readStream(conn.getErrorStream());
                throw new IllegalStateException("LLM 调用失败 HTTP " + status + "：" + snippet(body));
            }
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (maxDurationMillis > 0 && System.currentTimeMillis() - startAt > maxDurationMillis) {
                        throw new java.net.SocketTimeoutException(
                                "LLM 流式响应超过最大时长 " + maxDurationMillis + "ms");
                    }
                    String trimmed = line.trim();
                    if (trimmed.isEmpty() || !trimmed.startsWith("data:")) {
                        continue;
                    }
                    String data = trimmed.substring(5).trim();
                    if ("[DONE]".equals(data)) {
                        break;
                    }
                    String delta = extractDelta(data);
                    if (delta != null && !delta.isEmpty() && onDelta != null) {
                        onDelta.accept(delta);
                    }
                }
            }
            ok = true;
        } catch (IOException | RuntimeException e) {
            err = brief(e);
            throw e;
        } finally {
            recordCall(true, startAt, ok, err, useModel, currentScene("stream"));
            conn.disconnect();
        }
    }

    /** Wave65：流式探针默认总时长上限（毫秒）。 */
    public static final long STREAM_PROBE_MAX_DURATION_MILLIS = 5000L;

    /**
     * 流式能力探针（Wave65）：用当前生效配置发起一次短流式调用（system/user 固定测试提示词），
     * 验证网关是否支持 SSE stream=true 返回。不抛异常，返回
     * {ok, deltas, chars, sample(≤200 字), latencyMillis, error}：ok 仅当至少收到 1 段增量内容。
     */
    public JSONObject probeStream() {
        return probeStream(STREAM_PROBE_MAX_DURATION_MILLIS);
    }

    /** 带总时长上限的流式探针（maxDurationMillis ≤0 用默认 5000ms）。 */
    public JSONObject probeStream(long maxDurationMillis) {
        JSONObject out = new JSONObject();
        long start = System.currentTimeMillis();
        final int[] deltas = {0};
        final int[] chars = {0};
        final StringBuilder sample = new StringBuilder();
        // Wave67：探针使用智能诊断场景模型（chatModel，空回退主模型），验证真实流式路径
        final String sceneModel = chatModel();
        out.put("model", sceneModel);
        setScene("probe");
        try {
            long limit = maxDurationMillis <= 0 ? STREAM_PROBE_MAX_DURATION_MILLIS : maxDurationMillis;
            chatStream("你是连通性测试助手，请用非常简短的文字回答。", "请回复 OK", delta -> {
                deltas[0]++;
                chars[0] += delta.length();
                if (sample.length() < 200) {
                    int remain = 200 - sample.length();
                    sample.append(delta.length() > remain ? delta.substring(0, remain) : delta);
                }
            }, limit, sceneModel);
            out.put("ok", deltas[0] > 0);
            out.put("error", deltas[0] > 0 ? "" : "流式响应未收到任何增量内容（网关可能不支持 stream=true）");
        } catch (Exception e) {
            out.put("ok", false);
            out.put("error", brief(e));
        } finally {
            clearScene();
            out.put("deltas", deltas[0]);
            out.put("chars", chars[0]);
            out.put("sample", sample.toString());
            out.put("latencyMillis", System.currentTimeMillis() - start);
        }
        return out;
    }

    private static String brief(Exception e) {
        String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
        return msg.length() > 200 ? msg.substring(0, 200) : msg;
    }

    /** 流式请求体：复用 buildBody（system+user+temperature=0.2）并追加 stream=true。 */
    private String buildStreamBody(String model, String systemPrompt, String userPrompt) {
        JSONObject body = JSON.parseObject(buildBody(model, systemPrompt, userPrompt));
        body.put("stream", true);
        return JSON.toJSONString(body);
    }

    /** 解析单个 SSE 负载：choices[0].delta.content；空/非法/无内容返回 null（跳过不报错）。 */
    private String extractDelta(String data) {
        try {
            JSONObject obj = JSON.parseObject(data);
            JSONArray choices = obj == null ? null : obj.getJSONArray("choices");
            if (choices == null || choices.isEmpty()) {
                return null;
            }
            JSONObject choice = choices.getJSONObject(0);
            JSONObject delta = choice == null ? null : choice.getJSONObject("delta");
            return delta == null ? null : delta.getString("content");
        } catch (Exception e) {
            return null;
        }
    }

    /** 当前生效配置：动态文件有值用动态，否则用 @Value 静态值；未注入 configService 时纯静态。 */
    private Effective current() {
        JSONObject dyn = llmConfigService == null ? null : llmConfigService.merged();
        if (dyn == null || dyn.isEmpty()) {
            return new Effective(enabled, apiUrl, apiKey, model, timeoutMillis, "", "");
        }
        return new Effective(
                dyn.containsKey("enabled") ? dyn.getBooleanValue("enabled") : enabled,
                pick(dyn, "apiUrl", apiUrl),
                pick(dyn, "apiKey", apiKey),
                pick(dyn, "model", model),
                dyn.containsKey("timeoutMillis") ? dyn.getIntValue("timeoutMillis") : timeoutMillis,
                pick(dyn, "chatModel", ""),
                pick(dyn, "text2SqlModel", ""));
    }

    private static String pick(JSONObject dyn, String key, String fallback) {
        String v = dyn.getString(key);
        return v == null || v.trim().isEmpty() ? fallback : v.trim();
    }

    private String buildBody(String model, String systemPrompt, String userPrompt) {
        JSONObject body = new JSONObject();
        body.put("model", model);
        JSONArray messages = new JSONArray();
        JSONObject system = new JSONObject();
        system.put("role", "system");
        system.put("content", sanitizeSurrogates(systemPrompt));
        messages.add(system);
        JSONObject user = new JSONObject();
        user.put("role", "user");
        user.put("content", sanitizeSurrogates(userPrompt));
        messages.add(user);
        body.put("messages", messages);
        body.put("temperature", 0.2);
        return JSON.toJSONString(body);
    }

    /**
     * 孤立代理对清洗（用户报障修复——「Invalid JSON payload: str is not valid UTF-8: surrogates not allowed」）：
     * 出站提示词中未配对的高/低代理项（如粘贴文本带入 \uD800 孤立项——下游 Python 网关
     * json 解析「surrogates not allowed」直接拒绝）替换为「?」；合法代理对（完整增补平面字符）保留；
     * null → 空串。buildBody / buildStreamBody 统一出站前清洗。
     */
    static String sanitizeSurrogates(String raw) {
        if (raw == null) {
            return "";
        }
        if (raw.isEmpty()) {
            return raw;
        }
        StringBuilder out = null;
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (Character.isHighSurrogate(c)) {
                if (i + 1 < raw.length() && Character.isLowSurrogate(raw.charAt(i + 1))) {
                    if (out != null) {
                        out.append(c);
                        out.append(raw.charAt(i + 1));
                    }
                    i++; // 合法代理对——两个字符整体跳过（低代理不再进入孤立判定）
                    continue;
                }
                if (out == null) {
                    out = new StringBuilder(raw.length());
                    out.append(raw, 0, i);
                }
                out.append('?');
                continue;
            }
            if (Character.isLowSurrogate(c)) {
                // 孤立低代理（前一个字符不是高代理——上面合法分支已 continue）
                if (out == null) {
                    out = new StringBuilder(raw.length());
                    out.append(raw, 0, i);
                }
                out.append('?');
                continue;
            }
            if (out != null) {
                out.append(c);
            }
        }
        return out == null ? raw : out.toString();
    }

    private String extractContent(String body) {
        try {
            JSONObject json = JSON.parseObject(body);
            String content = json.getJSONArray("choices").getJSONObject(0)
                    .getJSONObject("message").getString("content");
            if (content != null && !content.isEmpty()) {
                return content;
            }
        } catch (Exception parseOrAccess) {
            // 统一转为下方同款异常
        }
        throw new IllegalStateException("LLM 响应解析失败：" + snippet(body));
    }

    private String readStream(InputStream in) throws IOException {
        if (in == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                sb.append(line);
            }
        }
        return sb.toString();
    }

    private static String snippet(String body) {
        String text = body == null ? "" : body;
        return text.length() > MAX_SNIPPET ? text.substring(0, MAX_SNIPPET) : text;
    }

    private static String trim(String value) {
        return value == null ? "" : value.trim();
    }

    private static boolean notBlank(String value) {
        return value != null && !value.isEmpty();
    }

    /** 内部生效配置快照（对外不可见，apiKey 仅限本次调用内部使用）。 */
    private static final class Effective {
        final boolean enabled;
        final String apiUrl;
        final String apiKey;
        final String model;
        final int timeoutMillis;
        /** Wave66：场景模型（为空表示回退主 model）。 */
        final String chatModel;
        final String text2SqlModel;

        Effective(boolean enabled, String apiUrl, String apiKey, String model, int timeoutMillis,
                  String chatModel, String text2SqlModel) {
            this.enabled = enabled;
            this.apiUrl = apiUrl;
            this.apiKey = apiKey;
            this.model = model;
            this.timeoutMillis = timeoutMillis;
            this.chatModel = chatModel == null ? "" : chatModel;
            this.text2SqlModel = text2SqlModel == null ? "" : text2SqlModel;
        }
    }
}
