package org.dbdatasync.web.controller.tracking;

import org.dbdatasync.biz.tracking.DataTraceService;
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
import java.util.Map;

/**
 * 数据追踪（Wave62，对标 NineData 数据变更追踪）：
 * {@code GET /data-tracking} 页面；{@code POST /data-tracking/trace} 按关键词与来源聚合
 * SQL 工单 / 回滚执行 / ETL 运行 的变更时间线（只读端点，加入 RBAC 白名单）。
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
            int limit = DataTraceService.DEFAULT_LIMIT;
            String rawLimit = p.get("limit");
            if (rawLimit != null && !rawLimit.trim().isEmpty()) {
                try {
                    limit = Integer.parseInt(rawLimit.trim());
                } catch (NumberFormatException ignore) {
                    limit = DataTraceService.DEFAULT_LIMIT;
                }
            }
            return RestResult.restSuccess(dataTraceService.trace(p.get("keyword"), p.get("source"), limit));
        } catch (IllegalArgumentException e) {
            return RestResult.restFail(e.getMessage(), 400);
        } catch (Exception e) {
            logger.error("数据追踪查询失败", e);
            return RestResult.restFail("数据追踪查询失败：" + e.getMessage());
        }
    }
}
