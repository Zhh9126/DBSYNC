package org.dbdatasync.web.controller.catalog;

import org.dbdatasync.biz.catalog.DataCatalogService;
import org.dbdatasync.biz.vo.RestResult;
import org.dbdatasync.web.controller.BaseController;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Controller;
import org.springframework.ui.ModelMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseBody;

import javax.annotation.Resource;
import javax.servlet.http.HttpServletRequest;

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
}
