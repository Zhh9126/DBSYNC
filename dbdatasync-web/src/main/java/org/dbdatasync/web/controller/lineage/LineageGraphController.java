package org.dbdatasync.web.controller.lineage;

import org.dbdatasync.web.controller.BaseController;
import org.springframework.stereotype.Controller;
import org.springframework.ui.ModelMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;

/** 数据血缘图形化画布（Wave43-A）：血缘 DAG 分层渲染，数据复用 POST /catalog/lineage。 */
@Controller
@RequestMapping("/lineage-graph")
public class LineageGraphController extends BaseController {

    @GetMapping({ "", "/index" })
    public String index(ModelMap model) {
        return "lineagegraph/index";
    }
}
