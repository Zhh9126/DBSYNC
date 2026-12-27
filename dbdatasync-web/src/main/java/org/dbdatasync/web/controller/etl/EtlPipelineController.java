package org.dbdatasync.web.controller.etl;

import org.dbdatasync.biz.ConnectorService;
import org.dbdatasync.biz.etl.EtlPipelineService;
import org.dbdatasync.biz.vo.RestResult;
import org.dbdatasync.web.config.RbacPolicy;
import org.dbdatasync.web.controller.BaseController;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Controller;
import org.springframework.ui.ModelMap;
import org.springframework.web.bind.annotation.*;

import javax.annotation.Resource;
import javax.servlet.http.HttpServletRequest;
import java.util.Map;

/** ETL 管道编排（Wave34）：SQL 步骤 DAG、拓扑校验、顺序执行与结果留痕。 */
@Controller
@RequestMapping("/etl-pipeline")
public class EtlPipelineController extends BaseController {
    private final Logger logger = LoggerFactory.getLogger(getClass());
    @Resource private EtlPipelineService etlPipelineService;
    @Resource private ConnectorService connectorService;

    @GetMapping("")
    public String index(ModelMap model) {
        model.put("connectors", connectorService.getConnectorAll());
        return "etl-pipeline/index";
    }
    @PostMapping("/list") @ResponseBody
    public RestResult list() { return RestResult.restSuccess(etlPipelineService.list()); }
    @PostMapping("/get") @ResponseBody
    public RestResult get(HttpServletRequest request) { return run(() -> etlPipelineService.get(getParams(request).get("id"))); }
    @PostMapping("/save") @ResponseBody
    public RestResult save(HttpServletRequest request) { return run(() -> etlPipelineService.save(getParams(request), canOperate())); }
    @PostMapping("/run") @ResponseBody
    public RestResult runNow(HttpServletRequest request) { return run(() -> etlPipelineService.run(getParams(request).get("id"), currentOperator(), canOperate())); }
    @PostMapping("/rerun-node") @ResponseBody
    public RestResult rerunNode(HttpServletRequest request) {
        Map<String, String> params = getParams(request);
        return run(() -> etlPipelineService.rerunNode(params.get("id"), params.get("nodeId"), currentOperator(), canOperate()));
    }
    @PostMapping("/runs") @ResponseBody
    public RestResult runs(HttpServletRequest request) {
        return run(() -> {
            Map<String, String> params = getParams(request);
            int limit = 20;
            String raw = params.get("limit");
            if (raw != null && !raw.trim().isEmpty()) {
                try { limit = Integer.parseInt(raw.trim()); } catch (NumberFormatException ignore) { }
            }
            return etlPipelineService.listRuns(params.get("pipelineId"), limit);
        });
    }
    @PostMapping("/run-detail") @ResponseBody
    public RestResult runDetail(HttpServletRequest request) {
        return run(() -> etlPipelineService.getRun(getParams(request).get("runId")));
    }
    @PostMapping("/remove") @ResponseBody
    public RestResult remove(HttpServletRequest request) { return run(() -> { etlPipelineService.remove(getParams(request).get("id"), canOperate()); return "removed"; }); }
    @PostMapping("/export") @ResponseBody
    public RestResult exportPipeline(HttpServletRequest request) { return run(() -> etlPipelineService.export(getParams(request).get("id"))); }
    @PostMapping("/import") @ResponseBody
    public RestResult importPipeline(HttpServletRequest request) { return run(() -> etlPipelineService.importPipeline(getParams(request).get("json"), canOperate())); }
    @PostMapping("/clone") @ResponseBody
    public RestResult clonePipeline(HttpServletRequest request) { return run(() -> etlPipelineService.clone(getParams(request).get("id"), canOperate())); }

    private interface Action { Object exec(); }
    private RestResult run(Action a) {
        try { return RestResult.restSuccess(a.exec()); }
        catch (SecurityException e) { return RestResult.restFail(e.getMessage(), 403); }
        catch (IllegalArgumentException | IllegalStateException e) { return RestResult.restFail(e.getMessage(), 400); }
        catch (Exception e) { logger.error("etl pipeline error", e); return RestResult.restFail(e.getMessage() == null ? "ETL 管道操作失败" : e.getMessage()); }
    }
    private boolean canOperate() { return !RbacPolicy.ROLE_VIEWER.equals(role()); }
    private String role() {
        Authentication a = SecurityContextHolder.getContext().getAuthentication();
        if (a == null) return RbacPolicy.ROLE_VIEWER;
        boolean viewer = false;
        for (GrantedAuthority g : a.getAuthorities()) {
            String r = RbacPolicy.normalizeRole(g.getAuthority());
            if (RbacPolicy.ROLE_ADMIN.equals(r)) return RbacPolicy.ROLE_ADMIN;
            if (RbacPolicy.ROLE_VIEWER.equals(r)) viewer = true;
        }
        return viewer ? RbacPolicy.ROLE_VIEWER : RbacPolicy.ROLE_OPERATOR;
    }
    private String currentOperator() {
        Authentication a = SecurityContextHolder.getContext().getAuthentication();
        return a != null && a.isAuthenticated() ? a.getName() : "unknown";
    }
}
