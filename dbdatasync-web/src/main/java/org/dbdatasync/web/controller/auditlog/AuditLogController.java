package org.dbdatasync.web.controller.auditlog;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;
import org.dbdatasync.biz.auditlog.AuditQueryService;
import org.dbdatasync.biz.vo.RestResult;
import org.dbdatasync.web.controller.BaseController;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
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

/** 操作审计查询中心（Wave38-C）：统一查询 ETL 运行与 SQL 工单操作记录；Wave50-A 新增 CSV 导出。 */
@Controller
@RequestMapping("/audit-log")
public class AuditLogController extends BaseController {

    private final Logger logger = LoggerFactory.getLogger(getClass());

    @Resource
    private AuditQueryService auditQueryService;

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
}
