package org.dbdatasync.biz.etl;

import org.dbdatasync.sdk.enums.NoticeChannelEnum;
import org.dbdatasync.sdk.enums.NoticeTypeEnum;
import org.dbdatasync.sdk.model.NoticeContent;
import org.dbdatasync.sdk.notice.MessageService;
import org.dbdatasync.sdk.notice.NoticeService;
import org.junit.Test;

import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.*;

/**
 * Wave42-A：渠道链通知发送器（落盘 + 邮件尝试）。
 */
public class Wave42ChainedNoticeTest {

    @Test
    public void chainedSendPersistsAndMailsOnce() throws Exception {
        RecordingDefault def = new RecordingDefault(tmp());
        RecordingMessageService ms = new RecordingMessageService();
        ChainedEtlNoticeSender chained = new ChainedEtlNoticeSender();
        inject(chained, "defaultSender", def);
        inject(chained, "messageService", ms);

        chained.send("同步完成", "订单汇总已生成", "ops-team");

        assertEquals(1, def.calls.size());
        assertArrayEquals(new String[]{"同步完成", "订单汇总已生成", "ops-team"}, def.calls.get(0));
        assertEquals(1, ms.titles.size());
        assertEquals("ETL 管道：同步完成：订单汇总已生成", ms.titles.get(0));
        assertEquals(NoticeTypeEnum.REPLICATION_HEALTH, ms.types.get(0));
    }

    @Test
    public void nullMessageServiceOnlyPersists() throws Exception {
        RecordingDefault def = new RecordingDefault(tmp());
        ChainedEtlNoticeSender chained = new ChainedEtlNoticeSender();
        inject(chained, "defaultSender", def);
        // messageService 保持 null（@Autowired(required=false) 场景）

        chained.send("仅落盘", "渠道不可用", null);

        assertEquals(1, def.calls.size());
        assertArrayEquals(new String[]{"仅落盘", "渠道不可用", null}, def.calls.get(0));
    }

    @Test
    public void mailFailureDoesNotAffectPersist() throws Exception {
        RecordingDefault def = new RecordingDefault(tmp());
        ChainedEtlNoticeSender chained = new ChainedEtlNoticeSender();
        inject(chained, "defaultSender", def);
        inject(chained, "messageService", new ThrowingMessageService());

        chained.send("渠道故障", "邮件服务宕机", "admin");

        assertEquals(1, def.calls.size());
        assertArrayEquals(new String[]{"渠道故障", "邮件服务宕机", "admin"}, def.calls.get(0));
    }

    @Test
    public void longTitleAndContentTruncatedTo80() throws Exception {
        RecordingDefault def = new RecordingDefault(tmp());
        RecordingMessageService ms = new RecordingMessageService();
        ChainedEtlNoticeSender chained = new ChainedEtlNoticeSender();
        inject(chained, "defaultSender", def);
        inject(chained, "messageService", ms);

        String longTitle = repeat('甲', 60);
        String longContent = repeat('乙', 100);
        chained.send(longTitle, longContent, "ops");

        assertEquals(1, def.calls.size());
        assertArrayEquals(new String[]{longTitle, longContent, "ops"}, def.calls.get(0));
        assertEquals(1, ms.titles.size());
        String mailTitle = ms.titles.get(0);
        assertEquals(80, mailTitle.length());
        assertTrue(mailTitle.startsWith("ETL 管道："));
        assertTrue(mailTitle.contains("甲"));
        assertTrue(mailTitle.endsWith(repeat('乙', 12)));
        assertFalse(mailTitle.contains(repeat('乙', 13)));
    }

    @Test
    public void nullContentKeepsTitleClean() throws Exception {
        RecordingDefault def = new RecordingDefault(tmp());
        RecordingMessageService ms = new RecordingMessageService();
        ChainedEtlNoticeSender chained = new ChainedEtlNoticeSender();
        inject(chained, "defaultSender", def);
        inject(chained, "messageService", ms);

        chained.send("无内容标题", null, null);

        assertEquals(1, def.calls.size());
        assertArrayEquals(new String[]{"无内容标题", null, null}, def.calls.get(0));
        assertEquals("ETL 管道：无内容标题", ms.titles.get(0));
    }

    private static String tmp() throws Exception {
        Path dir = Files.createTempDirectory("wave42-");
        return dir.resolve("etl-notices.json").toString();
    }

    private static void inject(Object target, String field, Object value) throws Exception {
        Field f = target.getClass().getDeclaredField(field);
        f.setAccessible(true);
        f.set(target, value);
    }

    private static String repeat(char c, int n) {
        StringBuilder sb = new StringBuilder(n);
        for (int i = 0; i < n; i++) {
            sb.append(c);
        }
        return sb.toString();
    }

    private static final class RecordingDefault extends DefaultEtlNoticeSender {
        final List<String[]> calls = new ArrayList<String[]>();

        RecordingDefault(String storePath) {
            super(storePath);
        }

        @Override
        public void send(String title, String content, String receiver) {
            calls.add(new String[]{title, content, receiver});
        }
    }

    private static final class RecordingMessageService implements MessageService {
        final List<String> titles = new ArrayList<String>();
        final List<NoticeTypeEnum> types = new ArrayList<NoticeTypeEnum>();

        @Override
        public void sendMessage(NoticeContent noticeContent) {
            titles.add(noticeContent.getTitle());
            types.add(noticeContent.getNoticeType());
        }

        @Override
        public String testSendMessage() {
            return "success";
        }

        @Override
        public void registerNotifyService(NoticeChannelEnum noticeChannelEnum, NoticeService notificationService) {
        }

        @Override
        public void removeNotifyService(NoticeChannelEnum noticeChannelEnum) {
        }
    }

    private static final class ThrowingMessageService implements MessageService {
        @Override
        public void sendMessage(NoticeContent noticeContent) {
            throw new IllegalStateException("smtp down");
        }

        @Override
        public String testSendMessage() {
            return "success";
        }

        @Override
        public void registerNotifyService(NoticeChannelEnum noticeChannelEnum, NoticeService notificationService) {
        }

        @Override
        public void removeNotifyService(NoticeChannelEnum noticeChannelEnum) {
        }
    }
}
