package org.dbdatasync.web.controller.sensitive;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.dbdatasync.biz.sensitive.SensitiveColumn;
import org.dbdatasync.biz.sensitive.SensitiveDataAdvisor;
import org.dbdatasync.biz.sensitive.SensitiveSuggestRequest;
import org.dbdatasync.biz.vo.RestResult;
import org.dbdatasync.common.util.StringUtil;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 敏感字段识别与脱敏规则建议（Wave32）。
 */
@Controller
@RequestMapping("/sensitive")
public class SensitiveController extends BaseController {

    private final Logger logger = LoggerFactory.getLogger(getClass());
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Resource
    private SensitiveDataAdvisor sensitiveDataAdvisor;

    @PostMapping("/suggest")
    @ResponseBody
    public RestResult suggest(HttpServletRequest request) {
        try {
            Map<String, String> params = getParams(request);
            String columnNames = params.get("columnNames");
            String columnsParam = params.get("columns");
            List<SensitiveColumn> columns;
            if (StringUtil.isNotBlank(columnNames)) {
                columns = parseColumnNames(columnNames);
            } else if (StringUtil.isNotBlank(columnsParam)) {
                columns = objectMapper.readValue(columnsParam, new TypeReference<List<SensitiveColumn>>() {
                });
            } else {
                String body = readRequestBody(request);
                if (body == null || body.trim().isEmpty()) {
                    return RestResult.restFail("请提供 columnNames 参数或 JSON 列清单");
                }
                String trimmed = body.trim();
                if (trimmed.startsWith("[")) {
                    columns = objectMapper.readValue(trimmed, new TypeReference<List<SensitiveColumn>>() {
                    });
                } else {
                    SensitiveSuggestRequest req = objectMapper.readValue(trimmed, SensitiveSuggestRequest.class);
                    columns = req.getColumns();
                }
            }
            return RestResult.restSuccess(sensitiveDataAdvisor.suggest(columns));
        } catch (Exception e) {
            logger.error("sensitive suggest failed", e);
            return RestResult.restFail("敏感字段识别失败：" + e.getMessage());
        }
    }

    @GetMapping("/rules")
    @ResponseBody
    public RestResult rules() {
        return RestResult.restSuccess(sensitiveDataAdvisor.ruleCatalog());
    }

    private static List<SensitiveColumn> parseColumnNames(String columnNames) {
        List<SensitiveColumn> columns = new ArrayList<SensitiveColumn>();
        for (String raw : columnNames.split(",")) {
            String item = raw.trim();
            if (item.isEmpty()) {
                continue;
            }
            String name = item;
            String comment = null;
            int sep = item.indexOf('|');
            if (sep >= 0) {
                name = item.substring(0, sep).trim();
                comment = item.substring(sep + 1).trim();
            }
            columns.add(new SensitiveColumn(name, comment, null));
        }
        return columns;
    }
}
