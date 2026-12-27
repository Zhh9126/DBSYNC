package org.dbdatasync.parser.convert.handler;

import org.dbdatasync.parser.convert.AbstractHandler;
import org.springframework.util.Assert;

import java.util.regex.Pattern;

/**
 * 正则替换（参数：pattern,replacement，首个逗号分隔，替换串可含逗号与 $1 反向引用）
 *
 * @author DBDataSync
 * @version 2.1.5
 */
public class RegexReplaceHandler extends AbstractHandler {

    @Override
    protected Object convert(String args, Object value) {
        Assert.hasText(args, "缺少正则替换参数（pattern,replacement）.");
        int idx = args.indexOf(',');
        String pattern = idx < 0 ? args.trim() : args.substring(0, idx).trim();
        String replacement = idx < 0 ? "" : args.substring(idx + 1);
        Assert.hasText(pattern, "正则表达式不能为空.");
        return Pattern.compile(pattern).matcher(String.valueOf(value)).replaceAll(replacement);
    }
}
