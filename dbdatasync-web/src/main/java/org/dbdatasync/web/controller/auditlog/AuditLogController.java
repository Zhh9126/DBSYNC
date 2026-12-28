package org.dbdatasync.web.controller.auditlog;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;
import org.dbdatasync.biz.auditlog.AuditExportTaskService;
import org.dbdatasync.biz.auditlog.AuditQueryService;
import org.dbdatasync.biz.vo.RestResult;
import org.dbdatasync.web.config.RbacPolicy;
import org.dbdatasync.web.controller.BaseController;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Controller;
import org.springframework.ui.ModelMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseBody;

import javax.annotation.Resource;
import javax.servlet.http.HttpServletRequest;
import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Map;

/**
 * 操作审计查询中心（Wave38-C）：统一查询 ETL 运行与 SQL 工单操作记录；
 * Wave50-A 新增 CSV 导出；Wave51-B 导出分页与时间窗校验；Wave52-A 新增异步导出任务。
 */
@Controller
@RequestMapping("/audit-log")
public class AuditLogController extends BaseController {

    private final Logger logger = LoggerFactory.getLogger(getClass());

    @Resource
    private AuditQueryService auditQueryService;

    @Resource
    private AuditExportTaskService auditExportTaskService;

    @GetMapping({ "", "/list" })
    public String index(ModelMap model) {
        return "auditlog/index";
    }

    @PostMapping("/query") @ResponseBody
    public RestResult query(HttpServletRequest request) {
        try {
            Map<String, String> params = getParams(request);
            return RestResult.restSuccess(auditQueryService.query(params));
        } catch (Exception e) {
            logger.warn("操作审计查询失败：{}", e.getMessage());
            return RestResult.restFail("操作审计查询失败：" + e.getMessage());
        }
    }

    /** 审计统计摘要（Wave58-A：随当前筛选条件聚合 total / 来源 / 状态 / 操作者 Top10 / 最近 7 天日期分布，只读白名单端点）。 */
    @PostMapping("/stats")
    @ResponseBody
    public RestResult stats(HttpServletRequest request) {
        try {
            return RestResult.restSuccess(auditQueryService.stats(getParams(request)));
        } catch (IllegalArgumentException e) {
            return RestResult.restFail(e.getMessage(), 400);
        } catch (Exception e) {
            logger.error("操作审计统计失败", e);
            return RestResult.restFail("操作审计统计失败：" + e.getMessage());
        }
    }

    /**
     * 审计统计摘要 CSV 导出（Wave59-A）：长表 CSV（分节,键,标签,数量），遵循当前筛选与 days 参数（1-90，默认 7）；
     * 时间窗格式非法 / days 非法返回 400 JSON。
     */
    @PostMapping("/stats/export")
    @ResponseBody
    public ResponseEntity<byte[]> statsExport(HttpServletRequest request) {
        try {
            String csv = auditQueryService.exportStatsCsv(getParams(request));
            String stamp = new SimpleDateFormat("yyyyMMddHHmmss").format(new Date());
            String encoded = URLEncoder.encode("审计统计-" + stamp + ".csv", "UTF-8").replace("+", "%20");
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.parseMediaType("text/csv;charset=UTF-8"));
            headers.set(HttpHeaders.CONTENT_DISPOSITION,
                    "attachment; filename=\"audit-stats-" + stamp + ".csv\"; filename*=UTF-8''" + encoded);
            return ResponseEntity.ok().headers(headers).body(csv.getBytes(StandardCharsets.UTF_8));
        } catch (IllegalArgumentException e) {
            return jsonError(400, RestResult.restFail(e.getMessage(), 400));
        } catch (Exception e) {
            logger.error("操作审计统计导出失败", e);
            return jsonError(500, RestResult.restFail("操作审计统计导出失败：" + e.getMessage()));
        }
    }

    /**
     * 审计记录 CSV 导出（Wave50-A；Wave51-B 增强）：遵循当前筛选条件，BOM 头 + 中文标签 + 字段转义，
     * 文件下载；新增时间窗格式校验与 page/pageSize 分页（非法参数返回 400 JSON），
     * 响应头 X-Export-Total / X-Export-Page / X-Export-Page-Size / X-Export-Rows 暴露分页元信息。
     */
    @PostMapping("/export")
    @ResponseBody
    public ResponseEntity<byte[]> export(HttpServletRequest request) throws UnsupportedEncodingException {
        Map<String, String> params = getParams(request);
        JSONObject page;
        try {
            page = auditQueryService.exportPage(params);
        } catch (IllegalArgumentException e) {
            HttpHeaders errorHeaders = new HttpHeaders();
            errorHeaders.setContentType(MediaType.parseMediaType("application/json;charset=UTF-8"));
            byte[] body = JSON.toJSONString(RestResult.restFail(e.getMessage(), 400))
                    .getBytes(StandardCharsets.UTF_8);
            return ResponseEntity.status(400).headers(errorHeaders).body(body);
        }
        String csv = page.getString("csv");
        String stamp = new SimpleDateFormat("yyyyMMddHHmmss").format(new Date());
        String encoded = URLEncoder.encode("审计记录-" + stamp + ".csv", "UTF-8").replace("+", "%20");
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.parseMediaType("text/csv;charset=UTF-8"));
        headers.set(HttpHeaders.CONTENT_DISPOSITION,
                "attachment; filename=\"audit-log-" + stamp + ".csv\"; filename*=UTF-8''" + encoded);
        headers.set("X-Export-Total", String.valueOf(page.getIntValue("total")));
        headers.set("X-Export-Page", String.valueOf(page.getIntValue("page")));
        headers.set("X-Export-Page-Size", String.valueOf(page.getIntValue("pageSize")));
        headers.set("X-Export-Rows", String.valueOf(page.getIntValue("rows")));
        return ResponseEntity.ok().headers(headers).body(csv.getBytes(StandardCharsets.UTF_8));
    }

    /* ---------------- Wave52-A 异步导出任务 ---------------- */

    /** 创建异步导出任务（只读角色 403；时间窗非法 400；异步生成 CSV 最多 5000 条）。 */
    @PostMapping("/export-task-create")
    @ResponseBody
    public RestResult exportTaskCreate(HttpServletRequest request) {
        try {
            Map<String, String> params = getParams(request);
            return RestResult.restSuccess(
                    auditExportTaskService.create(params, currentOperator(), canOperate()));
        } catch (SecurityException e) {
            return RestResult.restFail(e.getMessage(), 403);
        } catch (IllegalArgumentException e) {
            return RestResult.restFail(e.getMessage(), 400);
        } catch (Exception e) {
            logger.error("audit export task create failed", e);
            return RestResult.restFail("创建导出任务失败：" + e.getMessage());
        }
    }

    /** 异步导出任务列表（最新在前，最多 20 条）。 */
    @PostMapping("/export-task-list")
    @ResponseBody
    public RestResult exportTaskList() {
        try {
            return RestResult.restSuccess(auditExportTaskService.list());
        } catch (Exception e) {
            logger.error("audit export task list failed", e);
            return RestResult.restFail("导出任务列表查询失败：" + e.getMessage());
        }
    }

    /** 失败导出任务重试（Wave60-A：仅 FAILED 可重试，只读角色 403，状态/任务非法 400）。 */
    @PostMapping("/export-task-retry")
    @ResponseBody
    public RestResult exportTaskRetry(HttpServletRequest request) {
        try {
            return RestResult.restSuccess(
                    auditExportTaskService.retry(getParams(request).get("id"), canOperate()));
        } catch (SecurityException e) {
            return RestResult.restFail(e.getMessage(), 403);
        } catch (IllegalArgumentException e) {
            return RestResult.restFail(e.getMessage(), 400);
        } catch (Exception e) {
            logger.error("audit export task retry failed", e);
            return RestResult.restFail("重试导出任务失败：" + e.getMessage());
        }
    }

    /** 批量重试全部失败导出任务（Wave67：只读角色 403；返回 {retried: 数量}）。 */
    @PostMapping("/export-task-retry-all")
    @ResponseBody
    public RestResult exportTaskRetryAll() {
        try {
            int retried = auditExportTaskService.retryAllFailed(canOperate());
            JSONObject out = new JSONObject();
            out.put("retried", retried);
            return RestResult.restSuccess(out);
        } catch (SecurityException e) {
            return RestResult.restFail(e.getMessage(), 403);
        } catch (Exception e) {
            logger.error("audit export task retry-all failed", e);
            return RestResult.restFail("批量重试导出任务失败：" + e.getMessage());
        }
    }

    /**
     * 清理已结束的导出任务（Wave62-A）：which=all（默认）/ SUCCESS / FAILED；
     * PENDING/RUNNING 始终保留；只读角色 403，which 非法 400；返回 {removed: 数量}。
     */
    @PostMapping("/export-task-clear")
    @ResponseBody
    public RestResult exportTaskClear(HttpServletRequest request) {
        try {
            int removed = auditExportTaskService.clearFinished(getParams(request).get("which"), canOperate());
            JSONObject out = new JSONObject();
            out.put("removed", removed);
            return RestResult.restSuccess(out);
        } catch (SecurityException e) {
            return RestResult.restFail(e.getMessage(), 403);
        } catch (IllegalArgumentException e) {
            return RestResult.restFail(e.getMessage(), 400);
        } catch (Exception e) {
            logger.error("audit export task clear failed", e);
            return RestResult.restFail("清理导出任务失败：" + e.getMessage());
        }
    }

    /** 异步导出任务详情。 */
    @PostMapping("/export-task-get")
    @ResponseBody
    public RestResult exportTaskGet(HttpServletRequest request) {
        try {
            return RestResult.restSuccess(auditExportTaskService.get(getParams(request).get("id")));
        } catch (IllegalArgumentException e) {
            return RestResult.restFail(e.getMessage(), 400);
        } catch (Exception e) {
            logger.error("audit export task get failed", e);
            return RestResult.restFail("导出任务查询失败：" + e.getMessage());
        }
    }

    /** 下载异步导出任务 CSV（任务须 SUCCESS；未完成/不存在返回 400 JSON）。 */
    @PostMapping("/export-task-download")
    @ResponseBody
    public ResponseEntity<byte[]> exportTaskDownload(HttpServletRequest request) {
        try {
            String id = getParams(request).get("id");
            JSONObject task = auditExportTaskService.get(id);
            byte[] bytes = auditExportTaskService.download(id);
            String taskId = task.getString("id");
            String encoded = URLEncoder.encode("审计导出-" + taskId + ".csv", "UTF-8").replace("+", "%20");
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.parseMediaType("text/csv;charset=UTF-8"));
            headers.set(HttpHeaders.CONTENT_DISPOSITION,
                    "attachment; filename=\"audit-export-" + taskId + ".csv\"; filename*=UTF-8''" + encoded);
            return ResponseEntity.ok().headers(headers).body(bytes);
        } catch (IllegalArgumentException e) {
            return jsonError(400, RestResult.restFail(e.getMessage(), 400));
        } catch (Exception e) {
            logger.error("audit export task download failed", e);
            return jsonError(500, RestResult.restFail("导出文件下载失败：" + e.getMessage()));
        }
    }

    private ResponseEntity<byte[]> jsonError(int status, RestResult result) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.parseMediaType("application/json;charset=UTF-8"));
        return ResponseEntity.status(status).headers(headers)
                .body(JSON.toJSONString(result).getBytes(StandardCharsets.UTF_8));
    }

    private boolean canOperate() {
        return !RbacPolicy.ROLE_VIEWER.equals(role());
    }

    private String currentOperator() {
        try {
            Authentication a = SecurityContextHolder.getContext().getAuthentication();
            if (a != null && a.isAuthenticated()) {
                return a.getName();
            }
        } catch (Exception ignore) {
            // fall through
        }
        return "unknown";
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
