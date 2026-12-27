package org.dbdatasync.parser.convert.handler;

import org.dbdatasync.parser.convert.AbstractHandler;

public class MaskAllHandler extends AbstractHandler {

    @Override
    protected Object convert(String args, Object value) {
        String s = String.valueOf(value);
        if (s.isEmpty()) {
            return s;
        }
        char mask = MaskSupport.maskChar(args);
        return MaskSupport.repeat(mask, s.length());
    }
}
