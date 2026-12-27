package org.dbdatasync.web.controller.text2sql;

import org.dbdatasync.biz.text2sql.Text2SqlService;
import org.dbdatasync.biz.vo.RestResult;
import org.dbdatasync.web.controller.BaseController;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Controller;
import org.springframework.ui.ModelMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;

import javax.annotation.Resource;

/** 自然语言生成 SQL（Wave44-B）：中文描述 → SELECT 语句模板，本地词法规则、不依赖数据库元数据。 */
@Controller
@RequestMapping("/text2-sql")
public class Text2SqlController extends BaseController {

    private final Logger logger = LoggerFactory.getLogger(getClass());

    @Resource
    private Text2SqlService text2SqlService;

    @GetMapping({ "", "/index" })
    public String index(ModelMap model) {
        return "text2sql/index";
    }

    @PostMapping("/generate") @ResponseBody
    public RestResult generate(@RequestParam("description") String description) {
        try {
            return RestResult.restSuccess(text2SqlService.generate(description));
        } catch (IllegalArgumentException e) {
            return RestResult.restFail(e.getMessage(), 400);
        } catch (Exception e) {
            logger.error("text2sql generate error", e);
            return RestResult.restFail("语句生成失败");
        }
    }
}
