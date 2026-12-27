package org.dbdatasync.biz.sensitive;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class Wave32SensitiveDataAdvisorTest {

    private final SensitiveDataAdvisor advisor = new SensitiveDataAdvisor();

    @Test
    public void detectsTenSensitiveTypes() {
        List<SensitiveColumn> columns = Arrays.asList(
                new SensitiveColumn("user_password", "登录密码", "varchar"),
                new SensitiveColumn("id_card_no", "身份证号", "varchar"),
                new SensitiveColumn("bank_card", null, "varchar"),
                new SensitiveColumn("passport_no", null, "varchar"),
                new SensitiveColumn("mobile", "手机号", "varchar"),
                new SensitiveColumn("email_address", null, "varchar"),
                new SensitiveColumn("name", "姓名", "varchar"),
                new SensitiveColumn("address", "住址", "varchar"),
                new SensitiveColumn("birthday", null, "date"),
                new SensitiveColumn("login_ip", null, "varchar")
        );
        List<SensitiveSuggestion> list = advisor.suggest(columns);
        assertEquals(10, list.size());

        assertSuggestion(list.get(0), "user_password", "PASSWORD", "S5", "MASK_FIXED", "******");
        assertSuggestion(list.get(1), "id_card_no", "ID_CARD", "S5", "MASK_ID_CARD", null);
        assertSuggestion(list.get(2), "bank_card", "BANK_CARD", "S5", "MASK_BANK_CARD", null);
        assertSuggestion(list.get(3), "passport_no", "PASSPORT", "S5", "MASK_KEEP", "3,2");
        assertSuggestion(list.get(4), "mobile", "MOBILE", "S4", "MASK_MOBILE", null);
        assertSuggestion(list.get(5), "email_address", "EMAIL", "S4", "MASK_EMAIL", null);
        assertSuggestion(list.get(6), "name", "NAME", "S3", "MASK_NAME", null);
        assertSuggestion(list.get(7), "address", "ADDRESS", "S3", "MASK_KEEP", "6,0");
        assertSuggestion(list.get(8), "birthday", "BIRTHDAY", "S3", "MASK_FIXED", "****-**-**");
        assertSuggestion(list.get(9), "login_ip", "IP_ADDRESS", "S2", "MASK_KEEP", "3,0");
        for (SensitiveSuggestion s : list) {
            assertNotNull(s.getConvertName());
            assertTrue(s.getConvertName().startsWith("脱敏-"));
            assertNotNull(s.getReason());
        }
    }

    @Test
    public void matchesChineseCommentsAndCommonAliases() {
        List<SensitiveColumn> columns = Arrays.asList(
                new SensitiveColumn("col1", "用户手机号码", null),
                new SensitiveColumn("col2", "身份证号码", null),
                new SensitiveColumn("col3", "联系邮箱", null),
                new SensitiveColumn("col4", "客户姓名", null),
                new SensitiveColumn("tel", null, null),
                new SensitiveColumn("pwd", null, null),
                new SensitiveColumn("ip", null, null),
                new SensitiveColumn("mailing_address", null, null)
        );
        List<SensitiveSuggestion> list = advisor.suggest(columns);
        assertEquals(8, list.size());
        assertEquals("MOBILE", list.get(0).getSensitiveType());
        assertEquals("ID_CARD", list.get(1).getSensitiveType());
        assertEquals("EMAIL", list.get(2).getSensitiveType());
        assertEquals("NAME", list.get(3).getSensitiveType());
        assertEquals("MOBILE", list.get(4).getSensitiveType());
        assertEquals("PASSWORD", list.get(5).getSensitiveType());
        assertEquals("IP_ADDRESS", list.get(6).getSensitiveType());
        assertEquals("ADDRESS", list.get(7).getSensitiveType());
    }

    @Test
    public void ignoresNonSensitiveNamesAndBlankColumns() {
        List<SensitiveColumn> columns = new ArrayList<SensitiveColumn>();
        columns.add(null);
        columns.add(new SensitiveColumn(" ", null, null));
        columns.add(new SensitiveColumn("table_name", "表名", null));
        columns.add(new SensitiveColumn("file_name", null, null));
        columns.add(new SensitiveColumn("host_name", null, null));
        columns.add(new SensitiveColumn("order_id", null, null));
        columns.add(new SensitiveColumn("amount", null, null));
        columns.add(new SensitiveColumn("created_at", null, null));
        columns.add(new SensitiveColumn("hotel", null, null));
        columns.add(new SensitiveColumn("zip_code", null, null));
        columns.add(new SensitiveColumn("update_time", null, null));
        assertTrue(advisor.suggest(columns).isEmpty());
        assertTrue(advisor.suggest(null).isEmpty());
        assertTrue(advisor.suggest(Collections.<SensitiveColumn>emptyList()).isEmpty());
    }

    @Test
    public void nullCommentIsHandledAndOrderIsPreserved() {
        List<SensitiveColumn> columns = Arrays.asList(
                new SensitiveColumn("email", null, null),
                new SensitiveColumn("order_id", null, null),
                new SensitiveColumn("phone", null, null)
        );
        List<SensitiveSuggestion> list = advisor.suggest(columns);
        assertEquals(2, list.size());
        assertEquals("email", list.get(0).getColumn());
        assertEquals("phone", list.get(1).getColumn());
        assertNull(list.get(0).getComment());
        assertNull(list.get(0).getArgs());
    }

    @Test
    public void ruleCatalogIsCompleteAndStable() {
        List<Map<String, Object>> rules = advisor.ruleCatalog();
        assertEquals(10, rules.size());
        assertEquals("PASSWORD", rules.get(0).get("sensitiveType"));
        assertEquals("S5", rules.get(0).get("sensitiveLevel"));
        assertEquals("MASK_FIXED", rules.get(0).get("convertCode"));
        assertEquals("******", rules.get(0).get("args"));
        assertNotNull(rules.get(0).get("keywords"));
        assertFalse(rules.isEmpty());
    }

    private static void assertSuggestion(SensitiveSuggestion s, String column, String type, String level,
                                         String convertCode, String args) {
        assertEquals(column, s.getColumn());
        assertEquals(type, s.getSensitiveType());
        assertEquals(level, s.getSensitiveLevel());
        assertEquals(convertCode, s.getConvertCode());
        assertEquals(args, s.getArgs());
    }
}
