package org.dbdatasync.parser.convert;

import org.dbdatasync.parser.ParserException;
import org.dbdatasync.parser.enums.ConvertEnum;
import org.dbdatasync.parser.model.Convert;
import org.dbdatasync.parser.util.ConvertUtil;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class Wave32MaskConvertTest {

    private static Object apply(String code, String args, Object value) {
        return ConvertEnum.getHandler(code).handle(args, value);
    }

    @Test
    public void newMaskRulesRegistered() {
        List<String> codes = Arrays.asList("MASK_MOBILE", "MASK_ID_CARD", "MASK_NAME", "MASK_EMAIL",
                "MASK_BANK_CARD", "MASK_KEEP", "MASK_FIXED", "MASK_HASH", "MASK_ALL");
        for (String code : codes) {
            assertNotNull("handler missing: " + code, ConvertEnum.getHandler(code));
        }
        boolean found = false;
        for (ConvertEnum e : ConvertEnum.values()) {
            if ("MASK_MOBILE".equals(e.getCode())) {
                found = true;
                assertEquals(0, e.getArgNum());
                assertTrue(e.getName().startsWith("脱敏-"));
            }
        }
        assertTrue(found);
        assertEquals(1, ConvertEnum.MASK_KEEP.getArgNum());
    }

    @Test
    public void mobileMaskKeepsPrefixAndSuffix() {
        assertEquals("138****5678", apply("MASK_MOBILE", null, "13812345678"));
        assertEquals("138****5678", apply("MASK_MOBILE", null, 13812345678L));
        assertEquals("***", apply("MASK_MOBILE", null, "123"));
        assertEquals("", apply("MASK_MOBILE", null, ""));
        assertNull(apply("MASK_MOBILE", null, null));
    }

    @Test
    public void idCardMaskKeepsFirstSixAndLastFour() {
        assertEquals("110101********1234", apply("MASK_ID_CARD", null, "110101199001011234"));
        assertEquals("*****", apply("MASK_ID_CARD", null, "12345"));
        assertEquals("123456********5678", apply("MASK_ID_CARD", null, "123456789012345678"));
        assertNull(apply("MASK_ID_CARD", null, null));
    }

    @Test
    public void nameMaskKeepsFirstCharPerWord() {
        assertEquals("张*", apply("MASK_NAME", null, "张三"));
        assertEquals("欧***", apply("MASK_NAME", null, "欧阳娜娜"));
        assertEquals("J*** S****", apply("MASK_NAME", null, "John Smith"));
        assertEquals("阿***·买**", apply("MASK_NAME", null, "阿卜杜拉·买买提"));
        assertEquals("*", apply("MASK_NAME", null, "李"));
        assertEquals("", apply("MASK_NAME", null, ""));
        assertNull(apply("MASK_NAME", null, null));
    }

    @Test
    public void emailMaskKeepsFirstCharAndDomain() {
        assertEquals("z*******@example.com", apply("MASK_EMAIL", null, "zhangsan@example.com"));
        assertEquals("*@b.com", apply("MASK_EMAIL", null, "a@b.com"));
        assertEquals("z*******", apply("MASK_EMAIL", null, "zhangsan"));
        assertEquals("", apply("MASK_EMAIL", null, ""));
        assertNull(apply("MASK_EMAIL", null, null));
    }

    @Test
    public void bankCardMaskKeepsLastFour() {
        assertEquals("***************0123", apply("MASK_BANK_CARD", null, "6222021234567890123"));
        assertEquals("****", apply("MASK_BANK_CARD", null, "1234"));
        assertEquals("*2345", apply("MASK_BANK_CARD", null, "12345"));
        assertNull(apply("MASK_BANK_CARD", null, null));
    }

    @Test
    public void maskKeepSupportsPrefixSuffixAndCustomChar() {
        assertEquals("abc***gh", apply("MASK_KEEP", "3,2", "abcdefgh"));
        assertEquals("ab####gh", apply("MASK_KEEP", "2,2,#", "abcdefgh"));
        assertEquals("***", apply("MASK_KEEP", "0,0", "abc"));
        assertEquals("*******", apply("MASK_KEEP", "3,4", "1234567"));
        assertEquals("", apply("MASK_KEEP", "2,2", ""));
        assertNull(apply("MASK_KEEP", "2,2", null));
        assertInvalidArgs("MASK_KEEP", "x,2", "abc");
        assertInvalidArgs("MASK_KEEP", "1", "abc");
        assertInvalidArgs("MASK_KEEP", "-1,2", "abc");
        assertInvalidArgs("MASK_KEEP", null, "abc");
    }

    @Test
    public void maskFixedReplacesWholeValue() {
        assertEquals("******", apply("MASK_FIXED", "******", "13812345678"));
        assertEquals("N/A", apply("MASK_FIXED", "N/A", "13812345678"));
        assertNull(apply("MASK_FIXED", "N/A", null));
        assertInvalidArgs("MASK_FIXED", "", "abc");
    }

    @Test
    public void maskHashIsDeterministicWithSaltAndLength() {
        assertEquals("38aed9048140b0e437ea81461d9ea4524169f6795004da120bcf7d41894e4d15",
                apply("MASK_HASH", null, "13812345678"));
        assertEquals("772e3ea6c6c3140f7f1695b514eef9f44eeced62df2c73aa6073e8dbf3cb204e",
                apply("MASK_HASH", "pepper", "13812345678"));
        assertEquals("38aed9048140b0e4", apply("MASK_HASH", "|16", "13812345678"));
        assertNull(apply("MASK_HASH", "pepper", null));
        assertInvalidArgs("MASK_HASH", "salt|abc", "v");
        assertInvalidArgs("MASK_HASH", "|4", "v");
        assertInvalidArgs("MASK_HASH", "|65", "v");
    }

    @Test
    public void maskAllUsesMaskCharAndPreservesLength() {
        assertEquals("***", apply("MASK_ALL", null, "abc"));
        assertEquals("####", apply("MASK_ALL", "#", "abcd"));
        assertEquals("***", apply("MASK_ALL", "", 123));
        assertEquals("", apply("MASK_ALL", "#", ""));
        assertNull(apply("MASK_ALL", "#", null));
    }

    @Test
    public void convertUtilAppliesMaskRulesToRow() {
        List<Convert> converts = new ArrayList<>();
        converts.add(convert("mobile", "MASK_MOBILE", null));
        converts.add(convert("name", "MASK_NAME", null));
        converts.add(convert("email", "MASK_EMAIL", null));
        converts.add(convert("account", "MASK_KEEP", "3,2"));
        Map<String, Object> row = new HashMap<>();
        row.put("mobile", "13812345678");
        row.put("name", "张三");
        row.put("email", "zhangsan@example.com");
        row.put("account", "abc12345");
        row.put("other", "unchanged");
        ConvertUtil.convert(converts, row);
        assertEquals("138****5678", row.get("mobile"));
        assertEquals("张*", row.get("name"));
        assertEquals("z*******@example.com", row.get("email"));
        assertEquals("abc***45", row.get("account"));
        assertEquals("unchanged", row.get("other"));
    }

    private static Convert convert(String field, String code, String args) {
        Convert c = new Convert();
        c.setName(field);
        c.setConvertCode(code);
        c.setConvertName(code);
        c.setArgs(args);
        return c;
    }

    private static void assertInvalidArgs(String code, String args, Object value) {
        try {
            apply(code, args, value);
            fail("expected ParserException for " + code + " args=" + args);
        } catch (ParserException expected) {
            assertNotNull(expected.getMessage());
        }
    }
}
