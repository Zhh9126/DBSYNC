package org.dbdatasync.parser.convert.handler;

import org.dbdatasync.parser.convert.AbstractHandler;
import org.springframework.util.Assert;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

public class MaskHashHandler extends AbstractHandler {

    @Override
    protected Object convert(String args, Object value) throws Exception {
        String arg = args == null ? "" : args.trim();
        String salt = arg;
        int outLen = 64;
        int sep = arg.indexOf('|');
        if (sep >= 0) {
            salt = arg.substring(0, sep);
            outLen = parseLength(arg.substring(sep + 1));
        }
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        byte[] digest = md.digest((String.valueOf(value) + salt).getBytes(StandardCharsets.UTF_8));
        String hex = toHex(digest);
        return hex.length() > outLen ? hex.substring(0, outLen) : hex;
    }

    private static int parseLength(String raw) {
        int v;
        try {
            v = Integer.parseInt(raw.trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("哈希输出长度必须为正整数.");
        }
        Assert.isTrue(v >= 8 && v <= 64, "哈希输出长度范围为 8~64.");
        return v;
    }

    private static String toHex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            sb.append(Character.forDigit((b >> 4) & 0xF, 16));
            sb.append(Character.forDigit(b & 0xF, 16));
        }
        return sb.toString();
    }
}
