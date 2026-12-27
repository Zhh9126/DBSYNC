package org.dbdatasync.parser.convert.handler;

import org.dbdatasync.parser.convert.AbstractHandler;

/**
 * 转大写
 *
 * @author DBDataSync
 * @version 2.1.5
 */
public class UpperHandler extends AbstractHandler {

    @Override
    protected Object convert(String args, Object value) {
        return String.valueOf(value).toUpperCase(java.util.Locale.ROOT);
    }
}
