package org.dbdatasync.biz.llm;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

/**
 * 用户报障修复单测：LLM 出站孤立代理对清洗（LlmGatewayService.sanitizeSurrogates 纯函数）。
 *
 * 报障：「Invalid JSON payload: str is not valid UTF-8: surrogates not allowed: line 1 column 1 (char 0)」
 * ——下游 Python 网关 json 解析拒绝含孤立代理对的字符串；出站清洗后不再触发。
 * 注：测试用 Unicode 转义构造代理对（避免源文件传输损坏表情字面量）。
 */
public class Wave244LlmSurrogateFixTest {

    @Test
    public void test01_loneHighSurrogateReplaced() {
        String raw = "用户提问\uD800内容";
        assertEquals("用户提问?内容", LlmGatewayService.sanitizeSurrogates(raw));
    }

    @Test
    public void test02_loneLowSurrogateReplaced() {
        String raw = "前缀\uDFFF后缀";
        assertEquals("前缀?后缀", LlmGatewayService.sanitizeSurrogates(raw));
    }

    @Test
    public void test03_validSurrogatePairKept() {
        // 合法代理对（\uD83D\uDE00 = 表情字符）——保留
        String raw = "正常\uD83D\uDE00表情";
        assertEquals(raw, LlmGatewayService.sanitizeSurrogates(raw));
    }

    @Test
    public void test04_consecutiveLoneSurrogates() {
        assertEquals("a??b", LlmGatewayService.sanitizeSurrogates("a\uD800\uD801b"));
        assertEquals("x?y", LlmGatewayService.sanitizeSurrogates("x\uDFFFy"));
    }

    @Test
    public void test05_nullAndEmptySafe() {
        assertEquals("", LlmGatewayService.sanitizeSurrogates(null));
        assertEquals("", LlmGatewayService.sanitizeSurrogates(""));
        assertEquals("纯中文正常", LlmGatewayService.sanitizeSurrogates("纯中文正常"));
    }

    @Test
    public void test06_onlyLoneSurrogates() {
        assertEquals("?", LlmGatewayService.sanitizeSurrogates("\uD800"));
        // 高 D800 + 低 DFFF 相邻即构成合法代理对（增补平面字符）——整体保留（码点数 1）
        String pair = "\uD800\uDFFF";
        assertEquals(pair, LlmGatewayService.sanitizeSurrogates(pair));
        assertEquals(1, LlmGatewayService.sanitizeSurrogates(pair).codePointCount(0, 2));
        assertEquals("问?", LlmGatewayService.sanitizeSurrogates("问\uD800"));
    }
}
