package org.dbdatasync.biz.runtime;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import org.junit.Test;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;

import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Wave74：运行参数在线查看（RuntimeInfoService.view）。
 * 只收集白名单前缀配置并排序，敏感键脱敏为 ******，未列前缀不暴露，超量截断到 MAX_ITEMS。
 */
public class Wave74RuntimeInfoTest {

    private static RuntimeInfoService newService(Map<String, Object> props) {
        StandardEnvironment env = new StandardEnvironment();
        env.getPropertySources().addFirst(new MapPropertySource("wave74-test", props));
        return new RuntimeInfoService(env);
    }

    private static JSONObject byKey(JSONArray items, String key) {
        if (items == null) {
            return null;
        }
        for (int i = 0; i < items.size(); i++) {
            JSONObject o = items.getJSONObject(i);
            if (o != null && key.equals(o.getString("key"))) {
                return o;
            }
        }
        return null;
    }

    @Test
    public void viewExposesWhitelistedConfigSortedAndMasksSensitiveKeys() {
        Map<String, Object> props = new HashMap<String, Object>();
        props.put("server.port", "18686");
        props.put("server.servlet.context-path", "/");
        props.put("server.ssl.key-store-password", "s3cr3t");
        props.put("spring.profiles.active", "prod");
        props.put("logging.level.root", "info");
        props.put("dbdatasync.web.security.strict", "false");
        props.put("dbdatasync.llm.model", "mock-model");
        props.put("dbdatasync.llm.apiKey", "sk-wave74");
        props.put("other.unlisted", "should-not-appear");
        props.put("spring.mvc.static-path-pattern", "/**");

        JSONObject view = newService(props).view();
        JSONArray items = view.getJSONArray("items");
        assertNotNull(items);

        JSONObject port = byKey(items, "server.port");
        assertNotNull(port);
        assertEquals("18686", port.getString("value"));
        assertFalse(port.getBooleanValue("sensitive"));

        JSONObject strict = byKey(items, "dbdatasync.web.security.strict");
        assertNotNull(strict);
        assertEquals("false", strict.getString("value"));

        JSONObject model = byKey(items, "dbdatasync.llm.model");
        assertNotNull(model);
        assertEquals("mock-model", model.getString("value"));
        assertFalse(model.getBooleanValue("sensitive"));

        JSONObject pwd = byKey(items, "server.ssl.key-store-password");
        assertNotNull(pwd);
        assertEquals(RuntimeInfoService.MASK, pwd.getString("value"));
        assertTrue(pwd.getBooleanValue("sensitive"));

        JSONObject apiKey = byKey(items, "dbdatasync.llm.apiKey");
        assertNotNull(apiKey);
        assertEquals(RuntimeInfoService.MASK, apiKey.getString("value"));
        assertTrue(apiKey.getBooleanValue("sensitive"));

        assertNotNull(byKey(items, "logging.level.root"));
        assertNotNull(byKey(items, "spring.profiles.active"));
        // 非白名单前缀不暴露
        assertNull(byKey(items, "other.unlisted"));
        assertNull(byKey(items, "spring.mvc.static-path-pattern"));

        // key 字典序升序
        String prev = "";
        for (int i = 0; i < items.size(); i++) {
            String key = items.getJSONObject(i).getString("key");
            assertTrue("keys should be sorted: " + prev + " > " + key, prev.compareTo(key) < 0);
            prev = key;
        }
        assertFalse(view.getBooleanValue("truncated"));
        assertTrue(view.getIntValue("totalItems") >= 7);
        assertNotNull(view.getString("collectTime"));
        assertNotNull(view.getString("activeProfiles"));

        JSONObject runtime = view.getJSONObject("runtime");
        assertNotNull(runtime);
        assertNotNull(runtime.getString("javaVersion"));
        assertTrue(runtime.getIntValue("processors") >= 1);
        assertTrue(runtime.getLongValue("maxMemoryMb") > 0);
        assertTrue(runtime.getLongValue("usedMemoryMb") >= 0);
        assertTrue(runtime.getLongValue("uptimeSeconds") >= 0);
        assertNotNull(runtime.getString("osName"));
        assertNotNull(runtime.getString("startedAt"));
    }

    @Test
    public void viewTruncatesToMaxItemsAndReportsTotal() {
        Map<String, Object> props = new HashMap<String, Object>();
        props.put("server.port", "18686");
        for (int i = 0; i < 140; i++) {
            props.put("dbdatasync.llm.k" + (i < 10 ? "00" : (i < 100 ? "0" : "")) + i, "v" + i);
        }
        JSONObject view = newService(props).view();
        JSONArray items = view.getJSONArray("items");
        assertEquals(RuntimeInfoService.MAX_ITEMS, items.size());
        assertTrue(view.getBooleanValue("truncated"));
        assertEquals(141, view.getIntValue("totalItems"));
        assertEquals("******", RuntimeInfoService.MASK);
        // 截断后仍按字典序，server.port 排在 dbdatasync.* 之后故被截掉
        assertNull(byKey(items, "server.port"));
    }

    @Test
    public void isSensitiveDetectsSecretLikeKeys() {
        assertTrue(RuntimeInfoService.isSensitive("server.ssl.key-store-password"));
        assertTrue(RuntimeInfoService.isSensitive("dbdatasync.llm.apiKey"));
        assertTrue(RuntimeInfoService.isSensitive("dbdatasync.sso.client-secret"));
        assertTrue(RuntimeInfoService.isSensitive("some.TOKEN"));
        assertTrue(RuntimeInfoService.isSensitive("sso.credential"));
        assertTrue(RuntimeInfoService.isSensitive("rsa.privateKey"));
        assertFalse(RuntimeInfoService.isSensitive("server.port"));
        assertFalse(RuntimeInfoService.isSensitive("dbdatasync.web.security.strict"));
        assertFalse(RuntimeInfoService.isSensitive(null));
    }
}
