package org.dbdatasync.web.controller.sqlconvert;

import org.dbdatasync.biz.sqlconvert.SqlConvertService;
import org.dbdatasync.biz.vo.RestResult;
import org.dbdatasync.web.controller.BaseController;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseBody;

import javax.annotation.Resource;
import javax.servlet.http.HttpServletRequest;

/** SQL 方言智能转换（Wave44-B）：规则引擎同构/异构转换，纯内存计算无存储。 */
@Controller
@RequestMapping("/sql-convert")
public class SqlConvertController extends BaseController {

    private final Logger logger = LoggerFactory.getLogger(getClass());

    @Resource
    private SqlConvertService sqlConvertService;

    @GetMapping({ "", "/index" })
    public String index() {
        return "sqlconvert/index";
    }

    @PostMapping("/convert") @ResponseBody
    public RestResult convert(HttpServletRequest request) {
        return run(() -> sqlConvertService.convert(getParams(request)));
    }

    private interface Action { Object exec(); }

    private RestResult run(Action a) {
        try {
            return RestResult.restSuccess(a.exec());
        } catch (IllegalArgumentException | IllegalStateException e) {
            return RestResult.restFail(e.getMessage(), 400);
        } catch (Exception e) {
            logger.error("sql convert error", e);
            return RestResult.restFail(e.getMessage() == null ? "SQL 转换失败" : e.getMessage());
        }
    }
}
