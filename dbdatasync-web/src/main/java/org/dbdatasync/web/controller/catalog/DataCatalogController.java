package org.dbdatasync.web.controller.catalog;

import org.dbdatasync.biz.catalog.DataCatalogService;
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

/** 数据资产目录（Wave37-C）：只读聚合视图。 */
@Controller
@RequestMapping("/catalog")
public class DataCatalogController extends BaseController {

    private final Logger logger = LoggerFactory.getLogger(getClass());

    @Resource
    private DataCatalogService dataCatalogService;

    @GetMapping({ "", "/list" })
    public String index(ModelMap model) {
        return "catalog/index";
    }

    @PostMapping("/summary") @ResponseBody
    public RestResult summary() { return RestResult.restSuccess(dataCatalogService.summary()); }

    @PostMapping("/sources") @ResponseBody
    public RestResult sources() { return RestResult.restSuccess(dataCatalogService.sources()); }

    @PostMapping("/tasks") @ResponseBody
    public RestResult tasks() { return RestResult.restSuccess(dataCatalogService.tasks()); }

    @PostMapping("/lineage") @ResponseBody
    public RestResult lineage(HttpServletRequest request) {
        int limit = 50;
        String raw = request.getParameter("limit");
        if (raw != null && !raw.trim().isEmpty()) {
            try { limit = Integer.parseInt(raw.trim()); } catch (NumberFormatException ignore) { }
        }
        return RestResult.restSuccess(dataCatalogService.lineage(limit));
    }

    /** Wave45-C：资产清单 CSV 文件下载（不走 RestResult）。 */
    @PostMapping("/export") @ResponseBody
    public ResponseEntity<byte[]> export(HttpServletRequest request) throws UnsupportedEncodingException {
        String scope = request.getParameter("scope");
        String normalized = scope == null || scope.trim().isEmpty() ? "all" : scope.trim();
        String csv = dataCatalogService.exportCsv(normalized);
        String encoded = URLEncoder.encode("数据资产-" + normalized + ".csv", "UTF-8").replace("+", "%20");
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.parseMediaType("text/csv;charset=UTF-8"));
        headers.set(HttpHeaders.CONTENT_DISPOSITION,
                "attachment; filename=\"data-assets-" + normalized + ".csv\"; filename*=UTF-8''" + encoded);
        return ResponseEntity.ok().headers(headers).body(csv.getBytes(StandardCharsets.UTF_8));
    }
}
