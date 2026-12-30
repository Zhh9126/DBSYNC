/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.biz.llm;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

/**
 * Wave162：LLM 网关轻量可达性探测纯函数测试（normalizePingUrl / buildPingAdvice）。
 *
 * <p>覆盖：URL 规范化（空/null/尾斜杠）、诊断建议四态
 * （不可达/在线无凭据/在线停用/在线就绪）。</p>
 *
 * @author DBDataSync
 * @version 2.1.7
 * @date 2026-12-30
 */
public class Wave162LlmPingTest {

    @Test
    public void testNormalizePingUrl() {
        assertNull(LlmPingService.normalizePingUrl(null));
        assertNull(LlmPingService.normalizePingUrl(""));
        assertNull(LlmPingService.normalizePingUrl("   "));
        assertEquals("http://127.0.0.1:18996/v1/chat/completions",
                LlmPingService.normalizePingUrl("http://127.0.0.1:18996/v1/chat/completions"));
        assertEquals("http://127.0.0.1:18996",
                LlmPingService.normalizePingUrl("http://127.0.0.1:18996/"));
        assertEquals("http://127.0.0.1:18996",
                LlmPingService.normalizePingUrl("  http://127.0.0.1:18996  "));
        // 多重尾斜杠只去一层（网关根路径约定）
        assertEquals("http://127.0.0.1:18996/",
                LlmPingService.normalizePingUrl("http://127.0.0.1:18996//"));
    }

    @Test
    public void testAdviceUnreachable() {
        assertEquals("LLM 服务不可达（网络不通或服务未启动）——先确认网关地址与端口，再排查凭据",
                LlmPingService.buildPingAdvice(false, true, true, "ConnectException"));
        assertEquals("LLM 服务不可达（网络不通或服务未启动）——先确认网关地址与端口，再排查凭据",
                LlmPingService.buildPingAdvice(false, false, false, ""));
    }

    @Test
    public void testAdviceOnlineNoKey() {
        String advice = LlmPingService.buildPingAdvice(true, true, false, "404");
        assertEquals("服务在线（HTTP 404）但未配置 API Key——chat 调用会鉴权失败，请先保存密钥", advice);
    }

    @Test
    public void testAdviceOnlineDisabled() {
        String advice = LlmPingService.buildPingAdvice(true, false, true, "405");
        assertEquals("服务在线且凭据已配置，但 LLM 当前为停用状态——启用后可发起 chat 连接测试", advice);
    }

    @Test
    public void testAdviceOnlineReady() {
        assertEquals("服务在线且凭据已配置——如 chat 连接测试仍失败，请检查模型名称与调用权限",
                LlmPingService.buildPingAdvice(true, true, true, "200"));
    }

    @Test
    public void testAdviceOnlineNoKeyStatusNull() {
        // httpStatus null 时建议文案不抛 NPE
        String advice = LlmPingService.buildPingAdvice(true, true, false, null);
        assertEquals("服务在线（HTTP ）但未配置 API Key——chat 调用会鉴权失败，请先保存密钥", advice);
    }
}
