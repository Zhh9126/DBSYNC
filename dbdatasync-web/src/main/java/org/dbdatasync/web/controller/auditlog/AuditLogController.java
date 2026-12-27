package org.dbdatasync.web.controller.auditlog;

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

    /** 审计记录 CSV 导出（Wave50-A：遵循当前筛选条件，BOM 头 + 中文标签 + 字段转义，文件下载）。 */
    @PostMapping("/export")
    @ResponseBody
    public ResponseEntity<byte[]> export(HttpServletRequest request) throws UnsupportedEncodingException {
        Map<String, String> params = getParams(request);
        String csv = auditQueryService.exportCsv(params);
        String stamp = new SimpleDateFormat("yyyyMMddHHmmss").format(new Date());
        String encoded = URLEncoder.encode("审计记录-" + stamp + ".csv", "UTF-8").replace("+", "%20");
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.parseMediaType("text/csv;charset=UTF-8"));
        headers.set(HttpHeaders.CONTENT_DISPOSITION,
                "attachment; filename=\"audit-log-" + stamp + ".csv\"; filename*=UTF-8''" + encoded);
        return ResponseEntity.ok().headers(headers).body(csv.getBytes(StandardCharsets.UTF_8));
    }
}
