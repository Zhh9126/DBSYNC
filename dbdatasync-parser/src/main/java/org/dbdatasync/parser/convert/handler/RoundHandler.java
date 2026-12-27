package org.dbdatasync.parser.convert.handler;

import org.dbdatasync.parser.convert.AbstractHandler;
import org.springframework.util.Assert;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * 数值四舍五入（参数：保留小数位 0-6，默认 0；非法数值返回原值）
 *
 * @author DBDataSync
 * @version 2.1.5
 */
public class RoundHandler extends AbstractHandler {

    private static final int MAX_SCALE = 6;

    @Override
    protected Object convert(String args, Object value) {
        int scale = 0;
        if (args != null && !args.trim().isEmpty()) {
            try {
                scale = Integer.parseInt(args.trim());
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("小数位参数必须为 0-6 的整数");
            }
        }
        Assert.isTrue(scale >= 0 && scale <= MAX_SCALE, "小数位参数必须为 0-6 的整数");
        try {
            return new BigDecimal(String.valueOf(value)).setScale(scale, RoundingMode.HALF_UP);
        } catch (NumberFormatException e) {
            return value;
        }
    }
}
