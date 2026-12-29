/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
package org.dbdatasync.connector.redis.schema.support;

import org.dbdatasync.common.util.DateFormatUtil;
import org.dbdatasync.sdk.model.Field;
import org.dbdatasync.sdk.schema.support.StringType;

import java.sql.Date;
import java.sql.Timestamp;
import java.util.HashSet;
import java.util.Set;

/**
 * @Author 穿云
 * @Version 1.0.0
 * @Date 2026-01-11 22:21
 */
public final class RedisStringType extends StringType {

    @Override
    protected String merge(Object val, Field field) {
        if (val instanceof byte[]) {
            return new String((byte[]) val);
        }

        if (val instanceof Number) {
            Number number = (Number) val;
            return number.toString();
        }

        if (val instanceof Timestamp) {
            return DateFormatUtil.timestampToString((Timestamp) val);
        }

        if (val instanceof Date) {
            return DateFormatUtil.dateToString((Date) val);
        }

        if (val instanceof java.util.Date) {
            return DateFormatUtil.dateToString((java.util.Date) val);
        }
        return throwUnsupportedException(val, field);
    }

    @Override
    public Set<String> getSupportedTypeName() {
        Set<String> types = new HashSet<>();
        types.add(getType().name());
        // Wave97：redis_kv 半结构化列使用 varchar / text 类型名（见 RedisConnector.buildRedisKvColumns），
        // 整库迁移值转换按列 typeName 匹配 DataType——补齐文本族类型名（此前只注册 STRING，
        // redis_kv 列 merge 时找不到类型直接抛不支持）
        types.add("TEXT");
        types.add("VARCHAR");
        types.add("CHAR");
        types.add("CLOB");
        types.add("TINYTEXT");
        types.add("MEDIUMTEXT");
        types.add("LONGTEXT");
        return types;
    }
}
