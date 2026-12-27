package org.dbdatasync.web.controller.chatdba;

import org.dbdatasync.biz.chatdba.ChatDbaService;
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

/** 智能诊断问答（Wave44-A）：自然语言提问 → 结构化答案。 */
@Controller
@RequestMapping("/chat-dba")
public class ChatDbaController extends BaseController {

    private final Logger logger = LoggerFactory.getLogger(getClass());

    @Resource
    private ChatDbaService chatDbaService;

    @GetMapping({ "", "/index" })
    public String index() {
        return "chatdba/index";
    }

    @PostMapping("/ask") @ResponseBody
    public RestResult ask(HttpServletRequest request) {
        String question = request.getParameter("question");
        try {
            return RestResult.restSuccess(chatDbaService.ask(question));
        } catch (IllegalArgumentException e) {
            logger.warn("chat-dba invalid question: {}", e.getMessage());
            return RestResult.restFail(e.getMessage());
        }
    }
}
