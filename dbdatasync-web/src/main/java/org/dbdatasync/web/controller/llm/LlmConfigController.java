package org.dbdatasync.web.controller.llm;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;
import org.dbdatasync.biz.llm.LlmConfigService;
import org.dbdatasync.biz.llm.LlmGatewayService;
import org.dbdatasync.biz.vo.RestResult;
import org.dbdatasync.web.config.RbacPolicy;
import org.dbdatasync.web.controller.BaseController;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Controller;
import org.springframework.ui.ModelMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;

import javax.annotation.Resource;
import javax.servlet.http.HttpServletRequest;
import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Map;

/** LLM 配置管理（Wave47-B）：页面编辑动态配置 + 网关连接测试。 */
@Controller
@RequestMapping("/llm-config")
public class LlmConfigController extends BaseController {

    private static final int MAX_ERROR = 200;

    private final Logger logger = LoggerFactory.getLogger(getClass());

    @Resource
    private LlmConfigService llmConfigService;

    @Resource
    private LlmGatewayService llmGatewayService;

    @Resource
    private org.dbdatasync.biz.llm.LlmPingService llmPingService;

    @GetMapping({ "", "/index" })
    public String index(ModelMap model) {
        return "llmconfig/index";
    }

    @PostMapping("/get") @ResponseBody
    public RestResult get() {
        return run(() -> llmConfigService.get());
    }

    @PostMapping("/save") @ResponseBody
    public RestResult save(HttpServletRequest request) {
        Map<String, String> params = getParams(request);
        return run(() -> llmConfigService.save(params, canOperate()));
    }

    /**
     * Wave162：LLM 网关轻量可达性探测（HTTP 层 ping——不消耗 token 的诊断分层，只读白名单）。
     * 返回 {apiUrl, reachable, latencyMillis, httpStatus, enabled, hasApiKey, advice}：
     * 可达 + chat 失败 → 凭据/模型问题；不可达 → 网络或服务问题。
     */
    @PostMapping("/ping") @ResponseBody
    public RestResult ping() {
        return run(() -> llmPingService.ping());
    }

    /** 连接测试：按当前生效配置发起一次真实 chat 调用，返回 {ok, latencyMillis, error}。 */
    @PostMapping("/test") @ResponseBody
    public RestResult test() {
        return run(() -> {
            JSONObject out = new JSONObject();
            long start = System.currentTimeMillis();
            try {
                llmGatewayService.chat("你是连通性测试", "ping");
                out.put("ok", true);
                out.put("error", "");
            } catch (Exception e) {
                out.put("ok", false);
                out.put("error", brief(e));
            } finally {
                out.put("latencyMillis", System.currentTimeMillis() - start);
            }
            return out;
        });
    }

    /**
     * 流式能力探针（Wave65）：按当前生效配置发起短 SSE 流式调用，
     * 返回 {ok, deltas, chars, sample, latencyMillis, error}（不抛异常）。
     */
    @PostMapping("/test-stream") @ResponseBody
    public RestResult testStream() {
        return run(() -> llmGatewayService.probeStream());
    }

    /** LLM 用量统计（Wave69）：累计调用（问答 / 流式）/ 成功失败 / 平均与最大延迟 / 最近调用时间与错误（只读，白名单）。 */
    @PostMapping("/usage") @ResponseBody
    public RestResult usage() {
        return run(() -> LlmGatewayService.usageStats());
    }

    /**
     * LLM 用量按日趋势（Wave75：只读，加入 RBAC 白名单）：最近 days 天（1-30，默认 7）连续日期，
     * 无数据日期补 0，返回 {days, startDate, endDate, maxCalls, points:[{date, calls, success, failed}]}。
     */
    @PostMapping("/usage/trend") @ResponseBody
    public RestResult usageTrend(@RequestParam(value = "days", required = false, defaultValue = "7") int days) {
        return run(() -> LlmGatewayService.usageTrend(days));
    }

    /**
     * LLM 用量趋势 CSV 导出（Wave77：只读，加入 RBAC 白名单）：最近 days 天（1-30，默认 7）
     * 连续日期逐行（无数据日补 0）+ 合计行，UTF-8 BOM，text/csv 附件（RFC5987 中文文件名）；
     * days 非法返回 400 JSON。
     */
    @PostMapping("/usage/trend/export")
    @ResponseBody
    public ResponseEntity<byte[]> usageTrendExport(
            @RequestParam(value = "days", required = false, defaultValue = "7") int days) {
        try {
            String csv = LlmGatewayService.usageTrendCsv(days);
            String stamp = new SimpleDateFormat("yyyyMMddHHmmss").format(new Date());
            String encoded = URLEncoder.encode("LLM用量趋势-" + days + "天-" + stamp + ".csv", "UTF-8")
                    .replace("+", "%20");
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.parseMediaType("text/csv;charset=UTF-8"));
            headers.set(HttpHeaders.CONTENT_DISPOSITION,
                    "attachment; filename=\"llm-usage-trend-" + days + "d-" + stamp + ".csv\"; filename*=UTF-8''" + encoded);
            return ResponseEntity.ok().headers(headers).body(csv.getBytes(StandardCharsets.UTF_8));
        } catch (IllegalArgumentException e) {
            return jsonError(400, RestResult.restFail(e.getMessage(), 400));
        } catch (Exception e) {
            logger.error("llm usage trend export error", e);
            return jsonError(500, RestResult.restFail("LLM 用量趋势导出失败：" + brief(e)));
        }
    }

    private ResponseEntity<byte[]> jsonError(int status, RestResult result) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.parseMediaType("application/json;charset=UTF-8"));
        return ResponseEntity.status(status).headers(headers)
                .body(JSON.toJSONString(result).getBytes(StandardCharsets.UTF_8));
    }

    /**
     * 重置 LLM 用量统计（Wave70：只读角色 403；清零调用次数 / 延迟 / 按模型分布与最近错误），
     * 返回重置后的统计。
     */
    @PostMapping("/usage/reset") @ResponseBody
    public RestResult resetUsage() {
        return run(() -> {
            if (!canOperate()) {
                throw new SecurityException("当前账号为只读角色，无法重置 LLM 用量统计");
            }
            LlmGatewayService.resetUsageStats();
            return LlmGatewayService.usageStats();
        });
    }

    /**
     * LLM 用量 CSV 导出（Wave72：只读，加入 RBAC 白名单）：汇总 / 按模型 / 按日长表，
     * UTF-8 BOM，text/csv 附件下载（RFC5987 中文文件名）。
     */
    @PostMapping("/usage/export")
    @ResponseBody
    public ResponseEntity<byte[]> usageExport() throws UnsupportedEncodingException {
        String csv = LlmGatewayService.usageExportCsv();
        String stamp = new SimpleDateFormat("yyyyMMddHHmmss").format(new Date());
        String encoded = URLEncoder.encode("LLM用量-" + stamp + ".csv", "UTF-8").replace("+", "%20");
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.parseMediaType("text/csv;charset=UTF-8"));
        headers.set(HttpHeaders.CONTENT_DISPOSITION,
                "attachment; filename=\"llm-usage-" + stamp + ".csv\"; filename*=UTF-8''" + encoded);
        return ResponseEntity.ok().headers(headers).body(csv.getBytes(StandardCharsets.UTF_8));
    }

    private String brief(Exception e) {
        String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
        return msg.length() > MAX_ERROR ? msg.substring(0, MAX_ERROR) : msg;
    }

    private interface Action { Object exec(); }

    private RestResult run(Action a) {
        try {
            return RestResult.restSuccess(a.exec());
        } catch (SecurityException e) {
            return RestResult.restFail(e.getMessage(), 403);
        } catch (IllegalArgumentException | IllegalStateException e) {
            return RestResult.restFail(e.getMessage(), 400);
        } catch (Exception e) {
            logger.error("llm config error", e);
            return RestResult.restFail(e.getMessage() == null ? "LLM 配置操作失败" : e.getMessage());
        }
    }

    private boolean canOperate() {
        return !RbacPolicy.ROLE_VIEWER.equals(role());
    }

    private String role() {
        Authentication a = SecurityContextHolder.getContext().getAuthentication();
        if (a == null) {
            return RbacPolicy.ROLE_VIEWER;
        }
        boolean viewer = false;
        for (GrantedAuthority g : a.getAuthorities()) {
            String r = RbacPolicy.normalizeRole(g.getAuthority());
            if (RbacPolicy.ROLE_ADMIN.equals(r)) {
                return RbacPolicy.ROLE_ADMIN;
            }
            if (RbacPolicy.ROLE_VIEWER.equals(r)) {
                viewer = true;
            }
        }
        return viewer ? RbacPolicy.ROLE_VIEWER : RbacPolicy.ROLE_OPERATOR;
    }
}
