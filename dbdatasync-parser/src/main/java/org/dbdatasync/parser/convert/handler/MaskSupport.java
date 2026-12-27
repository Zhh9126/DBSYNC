package org.dbdatasync.parser.convert.handler;

public final class MaskSupport {

    private MaskSupport() {
    }

    public static String maskKeep(String raw, int prefix, int suffix, char maskChar) {
        if (raw == null) {
            return null;
        }
        int len = raw.length();
        if (len == 0) {
            return raw;
        }
        int p = Math.max(0, Math.min(prefix, len));
        int s = Math.max(0, Math.min(suffix, len - p));
        if (p + s >= len) {
            return repeat(maskChar, len);
        }
        return raw.substring(0, p) + repeat(maskChar, len - p - s) + raw.substring(len - s);
    }

    public static String repeat(char c, int n) {
        if (n <= 0) {
            return "";
        }
        StringBuilder sb = new StringBuilder(n);
        for (int i = 0; i < n; i++) {
            sb.append(c);
        }
        return sb.toString();
    }

    public static char maskChar(String args) {
        if (args == null || args.trim().isEmpty()) {
            return '*';
        }
        return args.trim().charAt(0);
    }
}
