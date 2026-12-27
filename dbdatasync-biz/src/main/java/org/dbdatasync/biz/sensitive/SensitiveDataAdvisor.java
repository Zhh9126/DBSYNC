package org.dbdatasync.biz.sensitive;

import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 敏感字段识别与脱敏规则建议（Wave32）。
 * 根据列名 / 注释识别敏感数据类型、敏感级别，并给出可直接写入字段转换配置的
 * ConvertEnum 编码与参数。
 */
@Component("sensitiveDataAdvisor")
public class SensitiveDataAdvisor {

    private static final class TypeDef {
        final String type;
        final String typeName;
        final String level;
        final String convertCode;
        final String convertName;
        final String args;
        final String keywords;

        TypeDef(String type, String typeName, String level, String convertCode, String convertName,
                String args, String keywords) {
            this.type = type;
            this.typeName = typeName;
            this.level = level;
            this.convertCode = convertCode;
            this.convertName = convertName;
            this.args = args;
            this.keywords = keywords;
        }
    }

    private static final List<TypeDef> TYPES = Collections.unmodifiableList(Arrays.asList(
            new TypeDef("PASSWORD", "密码", "S5", "MASK_FIXED", "脱敏-固定值替换", "******",
                    "password, passwd, pwd, 密码, 口令, secret"),
            new TypeDef("ID_CARD", "身份证号", "S5", "MASK_ID_CARD", "脱敏-身份证(保留前6后4)", null,
                    "id_card, idcard, id_no, identity_no, 身份证, 证件号"),
            new TypeDef("BANK_CARD", "银行卡号", "S5", "MASK_BANK_CARD", "脱敏-银行卡(保留后4位)", null,
                    "bank_card, bankcard, bank_account, 银行卡, 卡号"),
            new TypeDef("PASSPORT", "护照号", "S5", "MASK_KEEP", "脱敏-保留前后位", "3,2",
                    "passport, 护照"),
            new TypeDef("MOBILE", "手机号", "S4", "MASK_MOBILE", "脱敏-手机号(保留前3后4)", null,
                    "mobile, phone, tel, 手机, 电话, 联系方式"),
            new TypeDef("EMAIL", "电子邮箱", "S4", "MASK_EMAIL", "脱敏-邮箱(保留首字符与域名)", null,
                    "email, e-mail, mail, 邮箱, 电子邮件"),
            new TypeDef("NAME", "姓名", "S3", "MASK_NAME", "脱敏-姓名(保留首字)", null,
                    "name, real_name, full_name, user_name, username, 姓名, 名字"),
            new TypeDef("ADDRESS", "地址", "S3", "MASK_KEEP", "脱敏-保留前后位", "6,0",
                    "address, addr, 地址, 住址, 居住地"),
            new TypeDef("BIRTHDAY", "出生日期", "S3", "MASK_FIXED", "脱敏-固定值替换", "****-**-**",
                    "birth, birthday, 生日, 出生日期, 出生年月"),
            new TypeDef("IP_ADDRESS", "IP 地址", "S2", "MASK_KEEP", "脱敏-保留前后位", "3,0",
                    "ip_address, ip_addr, client_ip, login_ip, remote_ip, ip 地址")
    ));

    private static final Set<String> PERSON_NAME_COLUMNS = new HashSet<String>(Arrays.asList(
            "name", "username", "realname", "fullname", "contactname", "personname",
            "customername", "employeename", "firstname", "lastname", "middlename",
            "membername", "nickname", "displayname"));

    public List<SensitiveSuggestion> suggest(List<SensitiveColumn> columns) {
        List<SensitiveSuggestion> result = new ArrayList<SensitiveSuggestion>();
        if (columns == null) {
            return result;
        }
        for (SensitiveColumn column : columns) {
            if (column == null || column.getName() == null || column.getName().trim().isEmpty()) {
                continue;
            }
            SensitiveSuggestion suggestion = match(column);
            if (suggestion != null) {
                result.add(suggestion);
            }
        }
        return result;
    }

    private SensitiveSuggestion match(SensitiveColumn column) {
        String name = normalize(column.getName());
        String comment = normalize(column.getComment());
        String combined = name + " " + comment;

        if (containsAny(combined, "password", "passwd", "密码", "口令", "secret")
                || "pwd".equals(name) || name.endsWith("pwd")) {
            return build(column, TYPES.get(0));
        }
        if (containsAny(combined, "idcard", "idno", "identityno", "身份证", "证件号")) {
            return build(column, TYPES.get(1));
        }
        if (containsAny(combined, "bankcard", "bankaccount", "银行卡", "卡号")) {
            return build(column, TYPES.get(2));
        }
        if (containsAny(combined, "passport", "护照")) {
            return build(column, TYPES.get(3));
        }
        if (containsAny(combined, "mobile", "phone", "手机", "电话", "联系方式")
                || "tel".equals(name) || "telno".equals(name) || name.endsWith("telno") || name.endsWith("telnum")) {
            return build(column, TYPES.get(4));
        }
        if (containsAny(combined, "email", "邮箱", "电子邮件") || name.endsWith("mail")) {
            return build(column, TYPES.get(5));
        }
        if (PERSON_NAME_COLUMNS.contains(name) || combined.contains("姓名") || name.contains("名字")) {
            return build(column, TYPES.get(6));
        }
        if (containsAny(combined, "address", "addr", "地址", "住址", "居住地")) {
            return build(column, TYPES.get(7));
        }
        if (containsAny(combined, "birth", "生日", "出生日期", "出生年月")) {
            return build(column, TYPES.get(8));
        }
        if ("ip".equals(name) || name.endsWith("ipaddr") || name.endsWith("ipaddress")
                || containsAny(name, "clientip", "loginip", "remoteip", "sourceip", "targetip", "hostip")
                || combined.contains("ip地址")) {
            return build(column, TYPES.get(9));
        }
        return null;
    }

    private static SensitiveSuggestion build(SensitiveColumn column, TypeDef def) {
        String args = def.args == null || def.args.isEmpty() ? null : def.args;
        return new SensitiveSuggestion(column.getName().trim(), column.getComment(), def.type, def.typeName,
                def.level, def.convertCode, def.convertName, args,
                "列名/注释命中敏感类型：" + def.typeName);
    }

    public List<Map<String, Object>> ruleCatalog() {
        List<Map<String, Object>> catalog = new ArrayList<Map<String, Object>>();
        for (TypeDef def : TYPES) {
            Map<String, Object> row = new LinkedHashMap<String, Object>();
            row.put("sensitiveType", def.type);
            row.put("sensitiveTypeName", def.typeName);
            row.put("sensitiveLevel", def.level);
            row.put("convertCode", def.convertCode);
            row.put("convertName", def.convertName);
            row.put("args", def.args);
            row.put("keywords", def.keywords);
            catalog.add(row);
        }
        return catalog;
    }

    private static String normalize(String raw) {
        if (raw == null) {
            return "";
        }
        return raw.trim().toLowerCase(Locale.ROOT).replace("_", "").replace("-", "").replace(" ", "");
    }

    private static boolean containsAny(String text, String... keywords) {
        for (String keyword : keywords) {
            if (text.contains(keyword)) {
                return true;
            }
        }
        return false;
    }
}
