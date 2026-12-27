package org.dbdatasync.parser.convert.handler;

import org.dbdatasync.parser.convert.AbstractHandler;

/**
 * 转小写
 *
 * @author DBDataSync
 * @version 2.1.5
 */
public class LowerHandler extends AbstractHandler {

    @Override
    protected Object convert(String args, Object value) {
        return String.valueOf(value).toLowerCase(java.util.Locale.ROOT);
    }
}
