package org.dbdatasync.parser.convert.handler;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import org.dbdatasync.parser.convert.AbstractHandler;
import org.springframework.util.Assert;

/**
 * JSON 取值（参数：点分路径，支持数组下标，如 data.items.0.name；非 JSON 或路径缺失返回空串）
 *
 * @author DBDataSync
 * @version 2.1.5
 */
public class JsonValueHandler extends AbstractHandler {

    @Override
    protected Object convert(String args, Object value) {
        Assert.hasText(args, "缺少 JSON 路径参数.");
        Object node;
        try {
            node = JSON.parse(String.valueOf(value));
        } catch (Exception e) {
            return "";
        }
        if (node == null) {
            return "";
        }
        for (String part : args.trim().split("\\.")) {
            if (part.isEmpty()) {
                return "";
            }
            if (node instanceof JSONObject) {
                node = ((JSONObject) node).get(part);
            } else if (node instanceof JSONArray) {
                int index;
                try {
                    index = Integer.parseInt(part);
                } catch (NumberFormatException e) {
                    return "";
                }
                node = index >= 0 && index < ((JSONArray) node).size() ? ((JSONArray) node).get(index) : null;
            } else {
                return "";
            }
            if (node == null) {
                return "";
            }
        }
        return node instanceof String || node instanceof Number || node instanceof Boolean ? node : String.valueOf(node);
    }
}
