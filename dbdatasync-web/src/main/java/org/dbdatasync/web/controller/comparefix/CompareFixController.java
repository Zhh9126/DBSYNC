/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.web.controller.comparefix;

import org.dbdatasync.biz.comparefix.CompareFixService;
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
 * 对比差异修复 SQL 生成（Wave44-C）：读取对比任务差异明细，生成目标端修复语句预览与导出，
 * 不直接执行任何 SQL。
 */
@Controller
@RequestMapping("/compare-fix")
public class CompareFixController extends BaseController {

    private final Logger logger = LoggerFactory.getLogger(getClass());

    @Resource
    private CompareFixService compareFixService;

    @GetMapping({ "", "/index" })
    public String index(ModelMap model) {
        return "comparefix/index";
    }

    @PostMapping("/build") @ResponseBody
    public RestResult build(HttpServletRequest request) {
        Map<String, String> params = getParams(request);
        return run(() -> compareFixService.buildFixSql(params));
    }

    private interface Action { Object exec(); }

    private RestResult run(Action a) {
        try {
            return RestResult.restSuccess(a.exec());
        } catch (IllegalArgumentException | IllegalStateException e) {
            return RestResult.restFail(e.getMessage(), 400);
        } catch (Exception e) {
            logger.error("compare fix sql build error", e);
            return RestResult.restFail(e.getMessage() == null ? "修复 SQL 生成失败" : e.getMessage());
        }
    }
}
