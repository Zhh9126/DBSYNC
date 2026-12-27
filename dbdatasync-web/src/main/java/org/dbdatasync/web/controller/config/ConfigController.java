/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.web.controller.config;

import org.dbdatasync.biz.ConfigExportService;
import org.dbdatasync.biz.SystemConfigService;
import org.dbdatasync.biz.vo.RestResult;
import org.dbdatasync.common.config.AppConfig;
import org.dbdatasync.common.model.VersionInfo;
import org.dbdatasync.parser.LogService;
import org.dbdatasync.parser.LogType;
import org.dbdatasync.storage.impl.SnowflakeIdWorker;
import org.dbdatasync.web.Version;

import org.apache.commons.io.FileUtils;
import org.apache.commons.io.IOUtils;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Controller;
import org.springframework.ui.ModelMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.multipart.MultipartFile;

import javax.annotation.Resource;
import javax.servlet.http.HttpServletResponse;

import java.io.File;
import java.io.OutputStream;
import java.time.Instant;

@Controller
@RequestMapping("/config")
public class ConfigController {

    /** Wave40-A：操作审计埋点（配置导入） */
    @Resource
    private org.dbdatasync.biz.auditlog.OperationRecorder operationRecorder;

    private final Logger logger = LoggerFactory.getLogger(getClass());

    @Resource
    private SystemConfigService systemConfigService;

    @Resource
    private ConfigExportService configExportService;

    @Resource
    private LogService logService;

    @Resource
    private AppConfig appConfig;

    @Resource
    private SnowflakeIdWorker snowflakeIdWorker;

    @RequestMapping("")
    public String index(ModelMap model) {
        model.put("config", systemConfigService.getConfigModelAll());
        model.put("fileSize", systemConfigService.estimateExportSize());
        return "config/list";
    }

    @PostMapping(value = "/upload")
    @ResponseBody
    public RestResult upload(MultipartFile[] files) {
        try {
            if (files != null) {
                for (MultipartFile file : files) {
                    if (file == null) {
                        continue;
                    }
                    String filename = file.getOriginalFilename();
                    systemConfigService.checkFileSuffix(filename);
                    String tmpdir = System.getProperty("java.io.tmpdir");
                    File dest = new File(tmpdir, filename);
                    FileUtils.deleteQuietly(dest);
                    FileUtils.copyInputStreamToFile(file.getInputStream(), dest);
                    systemConfigService.refreshConfig(dest);
                    String msg = String.format("导入配置文件%s", filename);
                    logger.info(msg);
                    logService.log(LogType.CacheLog.IMPORT, msg);
                    try {
                        String operator = "unknown";
                        org.springframework.security.core.Authentication auth =
                                org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
                        if (auth != null && auth.isAuthenticated()) {
                            operator = String.valueOf(auth.getPrincipal());
                        }
                        operationRecorder.record("CONFIG", operator, "导入配置", filename, msg, "SUCCESS");
                    } catch (Exception ignore) {
                    }
                }
            }
            return RestResult.restSuccess("ok");
        } catch (Exception e) {
            logger.error(e.getLocalizedMessage(), e);
            return RestResult.restFail(e.getMessage());
        }
    }

    @GetMapping("/download")
    public void download(HttpServletResponse response) {
        String fileName = String.format("%s-%s-%s.zip", appConfig.getName(), appConfig.getVersion(), snowflakeIdWorker.nextId());
        response.setHeader("content-type", "application/octet-stream");
        response.setHeader("Content-Disposition", String.format("attachment; filename=%s", fileName));
        response.setContentType("application/zip");
        OutputStream outputStream = null;
        try {
            outputStream = response.getOutputStream();
            VersionInfo info = new VersionInfo();
            info.setVersion(Version.CURRENT.getVersion());
            info.setAppName(appConfig.getName());
            info.setCreateTime(Instant.now().toEpochMilli());
            configExportService.exportZip(outputStream, info);
            String msg = String.format("导出配置文件%s", fileName);
            logger.info(msg);
            logService.log(LogType.CacheLog.EXPORT, msg);
            outputStream.flush();
        } catch (Exception e) {
            logger.error(e.getMessage(), e);
        } finally {
            IOUtils.closeQuietly(outputStream);
        }
    }
}
