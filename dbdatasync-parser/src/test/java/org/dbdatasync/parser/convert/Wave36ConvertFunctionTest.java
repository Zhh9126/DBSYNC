package org.dbdatasync.parser.convert;

import org.dbdatasync.parser.ParserException;
import org.dbdatasync.parser.enums.ConvertEnum;
import org.junit.Test;

import java.math.BigDecimal;

import static org.junit.Assert.*;

/**
 * Wave36：ETL 转换函数库扩展（正则、JSON、字符串、数值）。
 */
public class Wave36ConvertFunctionTest {

    private static Object run(String code, String args, Object value) throws ParserException {
        return ConvertEnum.getHandler(code).handle(args, value);
    }

    @Test
    public void regexReplaceAndExtract() throws Exception {
        Object masked = run("REGEX_REPLACE", "(\\d{3})\\d{4}(\\d{4}),$1****$2", "13812345678");
        assertEquals("手机号正则替换", "138****5678", masked);
        assertEquals("分隔符替换", "a|b|c", run("REGEX_REPLACE", ";,|", "a;b;c"));
        assertEquals("提取第 1 组", "ABC-123", run("REGEX_EXTRACT", "([A-Z]+-\\d+)", "order ABC-123 shipped"));
        assertEquals("无匹配返回空串", "", run("REGEX_EXTRACT", "(\\d+)", "no digits"));
        assertEquals("无捕获组取整体", "abc", run("REGEX_EXTRACT", "abc", "xxabcxx"));
        try {
            run("REGEX_REPLACE", "", "x");
            fail("空参数应被拒绝");
        } catch (ParserException expected) {
        }
    }

    @Test
    public void jsonPathValue() throws Exception {
        Object v = run("JSON_VALUE", "data.items.0.name", "{\"data\":{\"items\":[{\"name\":\"DBSYNC\"}]}}");
        assertEquals("DBSYNC", v);
        assertEquals("取标量", 18, ((Number) run("JSON_VALUE", "user.age", "{\"user\":{\"age\":18}}")).intValue());
        assertEquals("非 JSON 返回空串", "", run("JSON_VALUE", "a", "not-json"));
        assertEquals("路径缺失返回空串", "", run("JSON_VALUE", "a.b.c", "{\"a\":{}}"));
        assertEquals("数组越界返回空串", "", run("JSON_VALUE", "list.5", "{\"list\":[1,2]}"));
        try {
            run("JSON_VALUE", " ", "{}");
            fail("空路径应被拒绝");
        } catch (ParserException expected) {
        }
    }

    @Test
    public void stringAndNumberHelpers() throws Exception {
        assertEquals("TRIM", "db", run("TRIM", null, "  db  "));
        assertEquals("UPPER", "DBSYNC", run("UPPER", null, "dbsync"));
        assertEquals("LOWER", "dbsync", run("LOWER", null, "DBSYNC"));
        assertEquals("默认 0 位", new BigDecimal("13"), run("ROUND", "", 12.56));
        assertEquals("指定 2 位", new BigDecimal("12.56"), run("ROUND", "2", 12.556));
        assertEquals("负数进位", new BigDecimal("-13"), run("ROUND", null, "-12.56"));
        assertEquals("非法数值原样返回", "abc", run("ROUND", "2", "abc"));
        try {
            run("ROUND", "9", "1.2");
            fail("越界小数位应被拒绝");
        } catch (ParserException expected) {
        }
    }

    @Test
    public void enumRegistryAndArgsCount() {
        assertNotNull(ConvertEnum.getHandler("REGEX_REPLACE"));
        assertNotNull(ConvertEnum.getHandler("REGEX_EXTRACT"));
        assertNotNull(ConvertEnum.getHandler("JSON_VALUE"));
        assertNotNull(ConvertEnum.getHandler("TRIM"));
        assertNotNull(ConvertEnum.getHandler("UPPER"));
        assertNotNull(ConvertEnum.getHandler("LOWER"));
        assertNotNull(ConvertEnum.getHandler("ROUND"));
        assertEquals(2, ConvertEnum.valueOf("REGEX_REPLACE").getArgNum());
        assertEquals(1, ConvertEnum.valueOf("REGEX_EXTRACT").getArgNum());
        assertEquals(1, ConvertEnum.valueOf("JSON_VALUE").getArgNum());
        assertEquals(0, ConvertEnum.valueOf("TRIM").getArgNum());
        assertEquals(0, ConvertEnum.valueOf("UPPER").getArgNum());
        assertEquals(0, ConvertEnum.valueOf("LOWER").getArgNum());
        assertEquals(1, ConvertEnum.valueOf("ROUND").getArgNum());
        try {
            ConvertEnum.getHandler("NOT_EXIST_CODE");
            fail("未知转换编码应抛出异常");
        } catch (ParserException expected) {
        }
    }
}
