package org.dbdatasync.parser.convert.handler;

import org.dbdatasync.parser.convert.AbstractHandler;

public class MaskNameHandler extends AbstractHandler {

    @Override
    protected Object convert(String args, Object value) {
        String s = String.valueOf(value);
        if (s.isEmpty()) {
            return s;
        }
        StringBuilder out = new StringBuilder(s.length());
        boolean startOfWord = true;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (Character.isWhitespace(c) || c == '·' || c == '-') {
                out.append(c);
                startOfWord = true;
            } else if (startOfWord) {
                out.append(c);
                startOfWord = false;
            } else {
                out.append('*');
            }
        }
        String result = out.toString();
        return result.equals(s) ? "*" : result;
    }
}
