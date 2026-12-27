package org.dbdatasync.biz.etl;

import org.dbdatasync.sdk.enums.NoticeTypeEnum;
import org.dbdatasync.sdk.model.NoticeContent;
import org.dbdatasync.sdk.notice.MessageService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

import javax.annotation.Resource;

/**
 * 渠道链通知发送器（Wave42-A）：先落盘（委托 {@link DefaultEtlNoticeSender}），
 * 再尝试平台通知渠道（{@link MessageService}，邮件/短信按 /notice 页配置分发）。
 *
 * <p>落盘总是执行；平台渠道缺失（无 {@link MessageService} Bean）或发送失败仅记录
 * 告警日志，不影响管道链路。</p>
 *
 * <p>限制说明：{@link NoticeContent} 仅有 noticeType/title 两个字段，无内容字段也无
 * 接收内容入参，因此管道 title/content 拼入通知标题并整体截断 80 字符；receiver 无法
 * 通过该模型携带，由平台通知配置的接收人规则决定。noticeType 取
 * {@link NoticeTypeEnum#REPLICATION_HEALTH}（链路健康异常，与 ETL 管道通知语义最接
 * 近，且非 TEST_MESSAGE，会走通知决策引擎按平台配置分发）。</p>
 */
@Component("chainedEtlNoticeSender")
@Primary
public class ChainedEtlNoticeSender implements EtlNoticeSender {

    private static final int MAX_MAIL_TITLE = 80;

    private final Logger logger = LoggerFactory.getLogger(getClass());

    @Resource(name = "etlNoticeSender")
    private DefaultEtlNoticeSender defaultSender;

    @Autowired(required = false)
    private MessageService messageService;

    @Override
    public void send(String title, String content, String receiver) {
        defaultSender.send(title, content, receiver);
        MessageService ms = this.messageService;
        if (ms == null) {
            return;
        }
        try {
            NoticeContent notice = new NoticeContent() {
            };
            notice.setNoticeType(NoticeTypeEnum.REPLICATION_HEALTH);
            notice.setTitle(buildMailTitle(title, content));
            ms.sendMessage(notice);
        } catch (Exception e) {
            logger.warn("ETL notice channel dispatch failed: {}", e.getMessage());
        }
    }

    private String buildMailTitle(String title, String content) {
        String t = title == null ? "" : title.trim();
        String mailTitle = "ETL 管道：" + t;
        if (content != null && !content.trim().isEmpty()) {
            mailTitle = mailTitle + "：" + content.trim();
        }
        if (mailTitle.length() > MAX_MAIL_TITLE) {
            mailTitle = mailTitle.substring(0, MAX_MAIL_TITLE);
        }
        return mailTitle;
    }
}
