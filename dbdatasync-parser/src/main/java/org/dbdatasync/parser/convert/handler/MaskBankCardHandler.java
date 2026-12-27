package org.dbdatasync.parser.convert.handler;

import org.dbdatasync.parser.convert.AbstractHandler;

public class MaskBankCardHandler extends AbstractHandler {

    @Override
    protected Object convert(String args, Object value) {
        return MaskSupport.maskKeep(String.valueOf(value), 0, 4, '*');
    }
}
