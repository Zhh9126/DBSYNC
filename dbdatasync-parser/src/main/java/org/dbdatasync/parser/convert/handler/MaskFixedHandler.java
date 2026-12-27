package org.dbdatasync.parser.convert.handler;

import org.dbdatasync.parser.convert.AbstractHandler;
import org.springframework.util.Assert;

public class MaskFixedHandler extends AbstractHandler {

    @Override
    protected Object convert(String args, Object value) {
        Assert.hasText(args, "缺少固定替换值参数.");
        return args;
    }
}
