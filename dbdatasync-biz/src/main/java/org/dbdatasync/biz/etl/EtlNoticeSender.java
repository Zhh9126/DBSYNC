package org.dbdatasync.biz.etl;

/**
 * ETL 通知节点发送器（Wave40-C）：把管道通知投递到指定通道。
 *
 * <p>默认实现 {@link DefaultEtlNoticeSender} 落盘并记录日志；
 * 接入短信/邮件等外部通道时提供新实现并注册为 Spring Bean 即可。</p>
 */
public interface EtlNoticeSender {

    /**
     * 发送一条管道通知。
     *
     * @param title    通知标题
     * @param content  通知内容
     * @param receiver 接收人（可空，空=管理员/默认通道）
     */
    void send(String title, String content, String receiver);
}
