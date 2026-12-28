package org.dbdatasync.web.controller.tracking;

import com.alibaba.fastjson2.JSON;
import org.dbdatasync.biz.tracking.DataTraceService;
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
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Map;

/**
 * 数据追踪（Wave62，对标 NineData 数据变更追踪）：
 * {@code GET /data-tracking} 页面；{@code POST /data-tracking/trace} 按关键词与来源聚合
 * SQL 工单 / 回滚执行 / ETL 运行 的变更时间线（只读端点，加入 RBAC 白名单）；
 * Wave63-A 新增 {@code POST /data-tracking/export} 按当前筛选导出 CSV。
 */
@Controller
@RequestMapping("/data-tracking")
public class DataTraceController extends BaseController {

    private final Logger logger = LoggerFactory.getLogger(getClass());

    @Resource
    private DataTraceService dataTraceService;

    @GetMapping({ "", "/index" })
    public String index(ModelMap model) {
        return "datatrace/index";
    }

    /** 数据变更时间线（keyword 模糊、source 来源、limit 1-300 默认 100）。 */
    @PostMapping("/trace")
    @ResponseBody
    public RestResult trace(HttpServletRequest request) {
        try {
            Map<String, String> p = getParams(request);
            int limit = parseLimit(p.get("limit"));
            return RestResult.restSuccess(dataTraceService.trace(p.get("keyword"), p.get("source"), limit,
                    p.get("order")));
        } catch (IllegalArgumentException e) {
            return RestResult.restFail(e.getMessage(), 400);
        } catch (Exception e) {
            logger.error("数据追踪查询失败", e);
            return RestResult.restFail("数据追踪查询失败：" + e.getMessage());
        }
    }

    /**
     * 数据追踪 CSV 导出（Wave63-A）：遵循当前关键词 / 来源 / limit，UTF-8 BOM + 中文来源标签 + 字段转义，
     * text/csv 附件下载（RFC5987 中文文件名）；source 非法返回 400 JSON。
     */
    @PostMapping("/export")
    @ResponseBody
    public ResponseEntity<byte[]> export(HttpServletRequest request) {
        try {
            Map<String, String> p = getParams(request);
            String csv = dataTraceService.exportCsv(p.get("keyword"), p.get("source"),
                    parseLimit(p.get("limit")), p.get("order"));
            String stamp = new SimpleDateFormat("yyyyMMddHHmmss").format(new Date());
            String encoded = URLEncoder.encode("数据追踪-" + stamp + ".csv", "UTF-8").replace("+", "%20");
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.parseMediaType("text/csv;charset=UTF-8"));
            headers.set(HttpHeaders.CONTENT_DISPOSITION,
                    "attachment; filename=\"data-tracking-" + stamp + ".csv\"; filename*=UTF-8''" + encoded);
            return ResponseEntity.ok().headers(headers).body(csv.getBytes(StandardCharsets.UTF_8));
        } catch (IllegalArgumentException e) {
            return jsonError(400, RestResult.restFail(e.getMessage(), 400));
        } catch (Exception e) {
            logger.error("数据追踪导出失败", e);
            return jsonError(500, RestResult.restFail("数据追踪导出失败：" + e.getMessage()));
        }
    }

    private ResponseEntity<byte[]> jsonError(int status, RestResult result) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.parseMediaType("application/json;charset=UTF-8"));
        return ResponseEntity.status(status).headers(headers)
                .body(JSON.toJSONString(result).getBytes(StandardCharsets.UTF_8));
    }

    private static int parseLimit(String raw) {
        int limit = DataTraceService.DEFAULT_LIMIT;
        if (raw != null && !raw.trim().isEmpty()) {
            try {
                limit = Integer.parseInt(raw.trim());
            } catch (NumberFormatException ignore) {
                limit = DataTraceService.DEFAULT_LIMIT;
            }
        }
        return limit;
    }
}
