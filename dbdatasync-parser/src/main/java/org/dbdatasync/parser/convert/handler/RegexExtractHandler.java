package org.dbdatasync.parser.convert.handler;

import org.dbdatasync.parser.convert.AbstractHandler;
import org.springframework.util.Assert;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 正则提取（参数：pattern，取第 1 个捕获组；无组取整体匹配；不匹配返回空串）
 *
 * @author DBDataSync
 * @version 2.1.5
 */
public class RegexExtractHandler extends AbstractHandler {

    @Override
    protected Object convert(String args, Object value) {
        Assert.hasText(args, "缺少正则提取参数（pattern）.");
        Matcher matcher = Pattern.compile(args.trim()).matcher(String.valueOf(value));
        if (!matcher.find()) {
            return "";
        }
        return matcher.groupCount() >= 1 ? matcher.group(1) : matcher.group();
    }
}
