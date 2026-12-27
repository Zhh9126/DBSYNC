package org.dbdatasync.parser.convert.handler;

import org.dbdatasync.parser.convert.AbstractHandler;

public class MaskEmailHandler extends AbstractHandler {

    @Override
    protected Object convert(String args, Object value) {
        String s = String.valueOf(value);
        int at = s.lastIndexOf('@');
        if (at <= 0) {
            return MaskSupport.maskKeep(s, 1, 0, '*');
        }
        String local = s.substring(0, at);
        String domain = s.substring(at);
        if (local.length() <= 1) {
            return "*" + domain;
        }
        return local.charAt(0) + MaskSupport.repeat('*', local.length() - 1) + domain;
    }
}
