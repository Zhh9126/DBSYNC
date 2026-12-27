package org.dbdatasync.web.controller.archive;

import com.alibaba.fastjson2.JSONObject;
import org.dbdatasync.biz.archive.ArchiveHistoryService;
import org.dbdatasync.biz.archive.ArchiveScheduleService;
import org.dbdatasync.biz.archive.DataArchiveService;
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
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseBody;

import javax.annotation.Resource;
import javax.servlet.http.HttpServletRequest;
import java.util.Map;

/**
 * 数据归档（Wave48-B，对标 NineData 数据归档：运行数据按天数归档与清理）。
 *
 * <p>{@code GET /data-archive} 功能页面；
 * {@code POST /data-archive/run} 按 days 归档运行数据；
 * {@code POST /data-archive/list} 归档文件列表（mtime 降序）；
 * {@code POST /data-archive/clean} 按 keepDays 清理过期归档文件；
 * {@code POST /data-archive/schedule/get} 定时归档配置查询（Wave49-A 只读端点）；
 * {@code POST /data-archive/schedule/save} 定时归档配置保存（Wave49-A，启用 cron 周期自动归档）；
 * {@code POST /data-archive/history} 归档执行历史（Wave50-B 只读端点，最新在前，最多 100 条）。
 * 写操作要求非只读角色（canOperate）。</p>
 *
 * @author DBDataSync
 * @version 2.1.4
 * @date 2026-12-27
 */
@Controller
@RequestMapping("/data-archive")
public class DataArchiveController extends BaseController {

    private final Logger logger = LoggerFactory.getLogger(getClass());

    @Resource
    private DataArchiveService dataArchiveService;

    @Resource
    private ArchiveScheduleService archiveScheduleService;

    @Resource
    private ArchiveHistoryService archiveHistoryService;

    /** 功能页面 */
    @GetMapping({ "", "/index" })
    public String index(ModelMap model) {
        return "dataarchive/index";
    }

    /** 执行归档（days：默认 30，1-3650） */
    @PostMapping("/run")
    @ResponseBody
    public RestResult run(HttpServletRequest request) {
        try {
            JSONObject result = dataArchiveService.archive(getParams(request), canOperate());
            archiveHistoryService.record(result, "MANUAL", currentOperator());
            return RestResult.restSuccess(result);
        } catch (SecurityException e) {
            return RestResult.restFail(e.getMessage(), 403);
        } catch (IllegalArgumentException e) {
            return RestResult.restFail(e.getMessage(), 400);
        } catch (Exception e) {
            logger.error("data archive run failed", e);
            return RestResult.restFail("数据归档执行失败：" + e.getMessage());
        }
    }

    /** 归档文件列表（按文件 mtime 降序） */
    @PostMapping("/list")
    @ResponseBody
    public RestResult list() {
        try {
            return RestResult.restSuccess(dataArchiveService.listArchives());
        } catch (Exception e) {
            logger.error("data archive list failed", e);
            return RestResult.restFail("归档文件列表查询失败：" + e.getMessage());
        }
    }

    /** 清理归档（days：保留天数，默认 90，≥1） */
    @PostMapping("/clean")
    @ResponseBody
    public RestResult clean(HttpServletRequest request) {
        try {
            Map<String, String> params = getParams(request);
            String raw = params.get("days");
            int days = DataArchiveService.DEFAULT_KEEP_DAYS;
            if (raw != null && !raw.trim().isEmpty()) {
                days = Integer.parseInt(raw.trim());
            }
            return RestResult.restSuccess(dataArchiveService.cleanArchives(days, canOperate()));
        } catch (NumberFormatException e) {
            return RestResult.restFail("保留天数格式非法", 400);
        } catch (SecurityException e) {
            return RestResult.restFail(e.getMessage(), 403);
        } catch (IllegalArgumentException e) {
            return RestResult.restFail(e.getMessage(), 400);
        } catch (Exception e) {
            logger.error("data archive clean failed", e);
            return RestResult.restFail("归档清理失败：" + e.getMessage());
        }
    }

    /** 定时归档配置查询（Wave49-A：enabled/cron/days/keepDays/最近执行信息） */
    @PostMapping("/schedule/get")
    @ResponseBody
    public RestResult scheduleGet() {
        try {
            return RestResult.restSuccess(archiveScheduleService.load());
        } catch (Exception e) {
            logger.error("data archive schedule get failed", e);
            return RestResult.restFail("定时归档配置查询失败：" + e.getMessage());
        }
    }

    /** 定时归档配置保存（Wave49-A：enabled/cron/days/keepDays，写操作需非只读角色） */
    @PostMapping("/schedule/save")
    @ResponseBody
    public RestResult scheduleSave(HttpServletRequest request) {
        try {
            return RestResult.restSuccess(archiveScheduleService.save(getParams(request), canOperate()));
        } catch (SecurityException e) {
            return RestResult.restFail(e.getMessage(), 403);
        } catch (IllegalArgumentException e) {
            return RestResult.restFail(e.getMessage(), 400);
        } catch (Exception e) {
            logger.error("data archive schedule save failed", e);
            return RestResult.restFail("定时归档配置保存失败：" + e.getMessage());
        }
    }

    /** 归档执行历史（Wave50-B：手动与定时归档执行记录，最新在前，最多 100 条） */
    @PostMapping("/history")
    @ResponseBody
    public RestResult history() {
        try {
            return RestResult.restSuccess(archiveHistoryService.list());
        } catch (Exception e) {
            logger.error("data archive history failed", e);
            return RestResult.restFail("归档执行历史查询失败：" + e.getMessage());
        }
    }

    private String currentOperator() {
        try {
            Authentication a = SecurityContextHolder.getContext().getAuthentication();
            if (a != null && a.isAuthenticated()) {
                return a.getName();
            }
        } catch (Exception ignore) {
            // fall through
        }
        return "unknown";
    }

    private boolean canOperate() {
        return !RbacPolicy.ROLE_VIEWER.equals(role());
    }

    private String role() {
        Authentication a = SecurityContextHolder.getContext().getAuthentication();
        if (a == null) {
            return RbacPolicy.ROLE_VIEWER;
        }
        boolean viewer = false;
        for (GrantedAuthority g : a.getAuthorities()) {
            String r = RbacPolicy.normalizeRole(g.getAuthority());
            if (RbacPolicy.ROLE_ADMIN.equals(r)) {
                return RbacPolicy.ROLE_ADMIN;
            }
            if (RbacPolicy.ROLE_VIEWER.equals(r)) {
                viewer = true;
            }
        }
        return viewer ? RbacPolicy.ROLE_VIEWER : RbacPolicy.ROLE_OPERATOR;
    }
}
