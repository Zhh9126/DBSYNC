package org.dbdatasync.biz.text2sql;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import org.dbdatasync.biz.llm.LlmGatewayService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 自然语言生成 SELECT 语句模板（Wave44-B，对标 NineData 自然语言转 SQL；Wave46-A 接入可选 LLM）。
 *
 * <p>可选 LLM 路径：网关已配置且 available() 时优先请求模型生成（engine=llm、置信度 0.8），
 * 未配置 / 调用失败降级为中文词法模板法（engine=rule，降级原因记入 notes 首条）。
 * 规则路径正则识别表名 / 列 / 条件 / 排序 / 条数后拼装 SELECT 模板，不查询数据库
 * 元数据、不接外部模型、无状态无存储。识别不到的表名以 {@code <table>} 占位、列缺省 SELECT *，
 * 每处占位 / 不确定项在 notes 中逐条说明；置信度按（完整 0.9、缺列 0.7、缺条件 0.5、缺表 0.3）
 * 取最低者组合。已知局限：中文列名保留原词占位不翻译为英文标识符，条件运算符仅支持
 * 大于 / 小于 / 等于 / 为 / 是 / 包含（like）。
 */
@Component("text2SqlService")
public class Text2SqlService {

    private static final String TABLE_PLACEHOLDER = "<table>";

    private static final String LLM_SYSTEM_PROMPT = "把中文描述转成 SELECT 语句，只返回 SQL";

    private static final Pattern TABLE_FROM = Pattern.compile(
            "从\\s*([a-zA-Z_]\\w*)\\s*(?:表)?(?:中|里)?(?:查询|查找|搜索|获取|统计|取出|选出)?");
    private static final Pattern TABLE_QUERY = Pattern.compile("查询\\s*([a-zA-Z_]\\w*)\\s*表");
    private static final Pattern TABLE_FIND = Pattern.compile("(?:查找|搜索|查询)\\s*([a-zA-Z_]\\w*)\\s*(?:中|里|表)");
    private static final Pattern COLUMN = Pattern.compile("(?:查询|查找|的)\\s*(.+?)\\s*(?:字段|信息|数据|记录)");
    private static final Pattern CONDITION = Pattern.compile(
            "(\\S+?)\\s*(大于|小于|等于|为|是)\\s*([\\u4e00-\\u9fa5A-Za-z0-9_\\-]+)");
    private static final Pattern CONDITION_LIKE = Pattern.compile("(\\S+?)\\s*(?:包含|like)\\s*(\\S+)");
    private static final Pattern ORDER_DESC = Pattern.compile("按\\s*(\\S+?)\\s*(?:倒序|降序|从大到小)");
    private static final Pattern ORDER_ASC = Pattern.compile("按\\s*(\\S+?)\\s*(?:排序|升序|从小到大)");
    private static final Pattern LIMIT = Pattern.compile("(?:前|取)\\s*(\\d+)\\s*(?:条|个|行)");
    private static final Pattern NUMBER = Pattern.compile("-?\\d+(?:\\.\\d+)?");
    private static final Pattern IDENT = Pattern.compile("[\\u4e00-\\u9fa5A-Za-z0-9_]+");

    private static final String[] TOKEN_PREFIX = {"查询", "查找", "搜索", "获取", "统计", "取出", "选出", "过滤", "筛选", "找", "从", "把", "将"};
    private static final String[] TOKEN_SUFFIX = {"中", "里"};
    private static final String EDGE_PUNCT = "，。,.；;、！!？?";

    private final Logger logger = LoggerFactory.getLogger(getClass());

    private LlmGatewayService llmGateway;

    /** LLM 网关可选注入：未配置 bean 或 available()=false 时走本地规则路径。 */
    @Autowired(required = false)
    public void setLlmGateway(LlmGatewayService llmGateway) {
        this.llmGateway = llmGateway;
    }

    public JSONObject generate(String description) {
        if (description == null || description.trim().isEmpty()) {
            throw new IllegalArgumentException("请输入描述");
        }
        String text = description.trim();

        String fallbackNote = null;
        if (llmGateway != null && llmGateway.available()) {
            try {
                JSONObject result = new JSONObject();
                result.put("engine", "llm");
                // Wave73：标记用量统计场景为 text2sql（finally 清理线程标记）
                LlmGatewayService.setScene("text2sql");
                try {
                    result.put("sql", llmGateway.chat(LLM_SYSTEM_PROMPT, text, llmGateway.text2SqlModel()));
                } finally {
                    LlmGatewayService.clearScene();
                }
                // Wave68：回显本次生成使用的场景模型（text2SqlModel，空回退主模型）
                result.put("model", llmGateway.text2SqlModel());
                result.put("notes", new JSONArray());
                result.put("confidence", 0.8);
                return result;
            } catch (Exception e) {
                fallbackNote = "LLM 调用失败已降级：" + brief(e);
                logger.warn("text2sql llm fallback to rule: {}", brief(e));
            }
        }

        String table = findTable(text);
        List<String> columns = findColumns(text, table);
        JSONArray conditions = new JSONArray();
        findConditions(text, conditions);
        JSONObject orderBy = findOrderBy(text);
        Integer limit = findLimit(text);

        JSONArray notes = new JSONArray();
        if (table == null) {
            notes.add("未识别表名，使用 " + TABLE_PLACEHOLDER + " 占位，请替换为实际表名");
        }
        if (!columns.isEmpty()) {
            notes.add("列名请按实际表结构调整（中文列名保留原词占位，未翻译为英文标识符）");
        }

        double confidence = 0.9;
        List<String> missing = new ArrayList<String>();
        if (table == null) {
            confidence = Math.min(confidence, 0.3);
            missing.add("缺表名");
        }
        if (columns.isEmpty()) {
            confidence = Math.min(confidence, 0.7);
            missing.add("缺列（SELECT *）");
        }
        if (conditions.isEmpty()) {
            confidence = Math.min(confidence, 0.5);
            missing.add("缺条件");
        }
        notes.add(missing.isEmpty() ? "置信度 " + confidence + "：表名、列、条件均完整识别"
                : "置信度 " + confidence + "：" + String.join("、", missing));

        if (fallbackNote != null) {
            notes.add(0, fallbackNote);
        }

        JSONObject result = new JSONObject();
        result.put("sql", buildSql(table, columns, conditions, orderBy, limit));
        result.put("confidence", confidence);
        JSONArray tables = new JSONArray();
        tables.add(table == null ? TABLE_PLACEHOLDER : table);
        result.put("tables", tables);
        JSONArray columnArr = new JSONArray();
        columnArr.addAll(columns);
        result.put("columns", columnArr);
        result.put("conditions", conditions);
        if (orderBy != null) {
            result.put("orderBy", orderBy);
        }
        if (limit != null) {
            result.put("limit", limit);
        }
        result.put("notes", notes);
        result.put("engine", "rule");
        return result;
    }

    private String buildSql(String table, List<String> columns, JSONArray conditions, JSONObject orderBy, Integer limit) {
        StringBuilder sql = new StringBuilder();
        sql.append("SELECT ").append(columns.isEmpty() ? "*" : String.join(", ", columns));
        sql.append(" FROM ").append(table == null ? TABLE_PLACEHOLDER : table);
        if (!conditions.isEmpty()) {
            List<String> clauses = new ArrayList<String>();
            for (int i = 0; i < conditions.size(); i++) {
                clauses.add(conditions.getJSONObject(i).getString("clause"));
            }
            sql.append(" WHERE ").append(String.join(" AND ", clauses));
        }
        if (orderBy != null) {
            sql.append(" ORDER BY ").append(orderBy.getString("clause"));
        }
        if (limit != null) {
            sql.append(" LIMIT ").append(limit);
        }
        return sql.toString();
    }

    private String findTable(String text) {
        Matcher m = TABLE_FROM.matcher(text);
        if (m.find()) {
            return m.group(1);
        }
        m = TABLE_QUERY.matcher(text);
        if (m.find()) {
            return m.group(1);
        }
        m = TABLE_FIND.matcher(text);
        if (m.find()) {
            return m.group(1);
        }
        return null;
    }

    private List<String> findColumns(String text, String table) {
        List<String> columns = new ArrayList<String>();
        Matcher m = COLUMN.matcher(text);
        if (!m.find()) {
            return columns;
        }
        String raw = m.group(1);
        if (raw == null || raw.trim().isEmpty()) {
            return columns;
        }
        for (String part : raw.split("[、，,和]")) {
            String col = cleanToken(part);
            if (col.isEmpty() || !IDENT.matcher(col).matches() || col.contains("表") || col.equals(table)) {
                continue;
            }
            if (!columns.contains(col)) {
                columns.add(col);
            }
        }
        return columns;
    }

    private void findConditions(String text, JSONArray conditions) {
        Matcher m = CONDITION.matcher(text);
        while (m.find()) {
            String column = cleanToken(m.group(1));
            String value = m.group(3);
            if (column.isEmpty() || value == null || value.isEmpty()) {
                continue;
            }
            conditions.add(condition(column, mapOperator(m.group(2)), value));
        }
        Matcher like = CONDITION_LIKE.matcher(text);
        while (like.find()) {
            String column = cleanToken(like.group(1));
            String value = trimEdge(like.group(2));
            if (column.isEmpty() || value.isEmpty()) {
                continue;
            }
            conditions.add(likeCondition(column, value));
        }
    }

    private JSONObject condition(String column, String operator, String value) {
        JSONObject cond = new JSONObject();
        cond.put("column", column);
        cond.put("operator", operator);
        cond.put("value", value);
        cond.put("clause", column + " " + operator + " " + formatValue(value));
        return cond;
    }

    private JSONObject likeCondition(String column, String value) {
        JSONObject cond = new JSONObject();
        cond.put("column", column);
        cond.put("operator", "LIKE");
        cond.put("value", value);
        cond.put("clause", column + " LIKE " + quoteValue("%" + value + "%"));
        return cond;
    }

    private String mapOperator(String word) {
        if ("大于".equals(word)) {
            return ">";
        }
        if ("小于".equals(word)) {
            return "<";
        }
        return "=";
    }

    private String quoteValue(String value) {
        return "'" + value.replace("'", "''") + "'";
    }

    private String formatValue(String value) {
        return NUMBER.matcher(value).matches() ? value : quoteValue(value);
    }

    private JSONObject findOrderBy(String text) {
        Matcher desc = ORDER_DESC.matcher(text);
        if (desc.find()) {
            return orderBy(cleanToken(desc.group(1)), "DESC");
        }
        Matcher asc = ORDER_ASC.matcher(text);
        if (asc.find()) {
            return orderBy(cleanToken(asc.group(1)), "ASC");
        }
        return null;
    }

    private JSONObject orderBy(String column, String direction) {
        if (column == null || column.isEmpty()) {
            return null;
        }
        JSONObject order = new JSONObject();
        order.put("column", column);
        order.put("direction", direction);
        order.put("clause", column + " " + direction);
        return order;
    }

    private Integer findLimit(String text) {
        if (text.contains("全部")) {
            return null;
        }
        Matcher m = LIMIT.matcher(text);
        if (m.find()) {
            try {
                return Integer.valueOf(m.group(1));
            } catch (NumberFormatException ignore) {
                return null;
            }
        }
        return null;
    }

    private String cleanToken(String raw) {
        String token = raw == null ? "" : raw.trim();
        boolean changed = true;
        while (changed && token.length() > 1) {
            changed = false;
            while (token.length() > 1 && token.startsWith("的")) {
                token = token.substring(1);
                changed = true;
            }
            while (token.length() > 1 && token.endsWith("的")) {
                token = token.substring(0, token.length() - 1);
                changed = true;
            }
            for (String prefix : TOKEN_PREFIX) {
                if (token.length() > prefix.length() && token.startsWith(prefix)) {
                    token = token.substring(prefix.length());
                    changed = true;
                    break;
                }
            }
            for (String suffix : TOKEN_SUFFIX) {
                if (token.length() > suffix.length() && token.endsWith(suffix)) {
                    token = token.substring(0, token.length() - suffix.length());
                    changed = true;
                    break;
                }
            }
        }
        return token;
    }

    private String trimEdge(String raw) {
        String value = raw == null ? "" : raw.trim();
        while (value.length() > 1 && EDGE_PUNCT.indexOf(value.charAt(0)) >= 0) {
            value = value.substring(1);
        }
        while (value.length() > 1 && EDGE_PUNCT.indexOf(value.charAt(value.length() - 1)) >= 0) {
            value = value.substring(0, value.length() - 1);
        }
        return value;
    }

    private String brief(Exception e) {
        String msg = e.getMessage();
        if (msg == null || msg.trim().isEmpty()) {
            msg = e.getClass().getSimpleName();
        }
        return msg.length() > 80 ? msg.substring(0, 80) : msg;
    }
}
