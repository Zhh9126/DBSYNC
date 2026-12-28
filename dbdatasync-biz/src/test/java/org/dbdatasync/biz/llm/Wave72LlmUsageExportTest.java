package org.dbdatasync.biz.llm;

import com.sun.net.httpserver.HttpServer;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Wave72：LLM 用量 CSV 导出（BOM/表头/汇总行/按模型（含逗号转义）/按日行；重置后仅表头 + 汇总 0 行）。
 */
public class Wave72LlmUsageExportTest {

    private HttpServer server;
    private String baseUrl;

    @Before
    public void setUp() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/chat", exchange -> {
            readAll(exchange.getRequestBody());
            byte[] b = "{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":\"OK\"}}]}"
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json; charset=utf-8");
            exchange.sendResponseHeaders(200, b.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(b);
            }
        });
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @After
    public void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    private static String[] lines(String csv) {
        String body = csv.startsWith("\uFEFF") ? csv.substring(1) : csv;
        return body.split("\r\n");
    }

    @Test
    public void usageExportCsvContainsSummaryModelAndDaySections() throws Exception {
        LlmGatewayService gw = new LlmGatewayService(true, baseUrl + "/chat", "k", "wave72-main", 3000);
        gw.chat("s", "u", "wave72,a");
        gw.chat("s", "u");

        String csv = LlmGatewayService.usageExportCsv();

        assertTrue(csv.startsWith("\uFEFF"));
        String[] rows = lines(csv);
        assertTrue(rows[0].startsWith("分节,键,调用次数,成功,失败"));
        assertTrue("summary row missing", csv.contains("汇总,全部,"));
        assertTrue("comma model should be quoted", csv.contains("按模型,\"wave72,a\",1,1,0"));
        assertTrue(csv.contains("按模型,wave72-main,"));
        String today = new SimpleDateFormat("yyyy-MM-dd").format(new Date());
        assertTrue("byDay row missing for " + today, csv.contains("按日," + today + ","));
    }

    @Test
    public void usageExportCsvAfterResetHasHeaderAndZeroSummary() {
        LlmGatewayService.resetUsageStats();

        String csv = LlmGatewayService.usageExportCsv();

        String[] rows = lines(csv);
        assertTrue(rows.length == 2);
        assertTrue(rows[0].startsWith("分节,键,调用次数,成功,失败"));
        assertTrue("zero summary missing", csv.contains("汇总,全部,0,0,0"));
        assertFalse(csv.contains("按模型,"));
        assertFalse(csv.contains("按日,"));
    }

    private static String readAll(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[1024];
        int n;
        while ((n = in.read(buf)) != -1) {
            out.write(buf, 0, n);
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }
}
