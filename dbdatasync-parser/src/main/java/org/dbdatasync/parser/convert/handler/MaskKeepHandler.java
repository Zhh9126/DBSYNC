package org.dbdatasync.parser.convert.handler;

import org.dbdatasync.parser.convert.AbstractHandler;
import org.springframework.util.Assert;

public class MaskKeepHandler extends AbstractHandler {

    @Override
    protected Object convert(String args, Object value) {
        Assert.hasText(args, "缺少脱敏保留位参数（格式：前n,后m[,掩码字符]）.");
        String[] parts = args.split(",");
        Assert.isTrue(parts.length >= 2, "脱敏参数格式应为 前n,后m[,掩码字符].");
        int prefix = parseNonNegative(parts[0].trim(), "前保留位数");
        int suffix = parseNonNegative(parts[1].trim(), "后保留位数");
        char mask = '*';
        if (parts.length >= 3 && !parts[2].trim().isEmpty()) {
            mask = parts[2].trim().charAt(0);
        }
        return MaskSupport.maskKeep(String.valueOf(value), prefix, suffix, mask);
    }

    private static int parseNonNegative(String raw, String label) {
        try {
            int v = Integer.parseInt(raw);
            Assert.isTrue(v >= 0, label + "不能为负数.");
            return v;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(label + "必须为非负整数.");
        }
    }
}
