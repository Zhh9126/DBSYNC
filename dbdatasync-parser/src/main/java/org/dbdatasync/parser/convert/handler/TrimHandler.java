package org.dbdatasync.parser.convert.handler;

import org.dbdatasync.parser.convert.AbstractHandler;

/**
 * 去除首尾空白
 *
 * @author DBDataSync
 * @version 2.1.5
 */
public class TrimHandler extends AbstractHandler {

    @Override
    protected Object convert(String args, Object value) {
        return String.valueOf(value).trim();
    }
}
