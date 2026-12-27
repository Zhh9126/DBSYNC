package org.dbdatasync.biz.transform;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import org.dbdatasync.biz.MappingService;
import org.dbdatasync.biz.dblink.DbLinkConnectionSource;
import org.dbdatasync.biz.vo.MappingCustomTableVO;
import org.dbdatasync.biz.vo.MappingVO;
import org.dbdatasync.parser.ProfileComponent;
import org.dbdatasync.parser.enums.ConvertEnum;
import org.dbdatasync.parser.model.Convert;
import org.dbdatasync.parser.model.Mapping;
import org.dbdatasync.sdk.model.Field;
import org.dbdatasync.sdk.model.Table;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 结构转换模板（Wave37-B）：持久化“源数据源类型 → 目标数据源类型”的字段类型映射
 * 与转换表达式（可填转换表达式或 ConvertEnum 编码），供迁移前复用，
 * 避免每次异构迁移重复维护类型对照表。
 *
 * <p>存储模式与 EtlPipelineService 一致：JSON 文件 + synchronized 锁 +
 * 临时文件原子落盘（tmp + ATOMIC_MOVE），文件损坏时自动重命名 .corrupt
 * 后按空列表重建，不影响服务可用性。</p>
 *
 * <p>另提供 {@link #preview(String, String)}：无需模板即可按源/目标数据源
 * 类型获取内置默认映射建议（当前内置 MySQL→PostgreSQL、MySQL→Oracle 两组，
 * 其它组合返回空数组）。</p>
 *
 * <p>Wave38-A 新增 {@link #apply(Map)}：按模板类型映射匹配指定同步任务的
 * 源表字段类型，生成 matched/unmatched 匹配报告。安全模式：只读，不修改任务
 * 数据，页面提示用户到字段转换页手动应用。</p>
 *
 * <p>Wave39-B 新增 {@link #applyCommit(Map, boolean)}：在匹配报告基础上确认
 * 写入——把 matched 字段的转换配置（模板 expression，形如 "CONVERT_CODE:参数"）
 * 合并进任务的字段转换列表（AbstractConfigModel.convert，List&lt;Convert&gt;）。
 * 写入走 ProfileComponent.getMapping + editConfigModel 轻量持久化（与
 * MappingServiceImpl.saveCustomTable 内部同款最小写入，不触发全量 edit 的
 * 清空运行数据/重新统计/血缘采集）；组件未注入或写入失败时降级返回
 * applied=false 与可粘贴的 export 配置，不抛出异常。</p>
 */
@Component("transformTemplateService")
public class TransformTemplateService {

    /** 类型映射条数上限。 */
    private static final int MAX_TYPE_MAPPINGS = 50;

    /** 内置默认类型映射建议表（key 为归一化后的 "source->target" 小写组合）。 */
    private static final Map<String, JSONArray> PRESETS = buildPresets();

    private final DbLinkConnectionSource connectionSource;
    private final Path filePath;
    private final Object lock = new Object();

    /** 任务字段结构读取入口（可选注入：apply 匹配报告需要，无注入时 apply 明确报错）。 */
    private MappingService mappingService;

    /** 任务配置读写入口（可选注入：applyCommit 写入字段转换需要，无注入时降级返回 export 配置）。 */
    private ProfileComponent profileComponent;

    public TransformTemplateService(DbLinkConnectionSource connectionSource,
                                     @Value("${dbdatasync.transformTemplate.storePath:data/transform-templates.json}") String storePath) {
        this.connectionSource = connectionSource;
        String p = storePath == null || storePath.trim().isEmpty() ? "data/transform-templates.json" : storePath.trim();
        this.filePath = Paths.get(p).toAbsolutePath().normalize();
    }

    /** MappingService 可选注入：读取同步任务字段结构（只读调用，不触发写方法）。 */
    @Autowired(required = false)
    public void setMappingService(MappingService mappingService) {
        this.mappingService = mappingService;
    }

    /** ProfileComponent 可选注入：applyCommit 确认写入时读取并持久化任务转换配置。 */
    @Autowired(required = false)
    public void setProfileComponent(ProfileComponent profileComponent) {
        this.profileComponent = profileComponent;
    }

    /** 全量列表，按 updatedAt 降序（最近更新在前）。 */
    public List<JSONObject> list() {
        List<JSONObject> all = load();
        all.sort((a, b) -> safe(b.getString("updatedAt")).compareTo(safe(a.getString("updatedAt"))));
        return all;
    }

    public JSONObject get(String id) {
        return find(load(), id);
    }

    /**
     * 新建或更新模板：id 匹配既有模板则更新，否则生成 "TT-" 前缀 10 位随机大写 id 新建。
     * name / sourceType / targetType 必填，typeMappings 逐条校验（条数、必填、长度、去重）。
     */
    public JSONObject save(Map<String, String> params, boolean canOperate) {
        requireOperate(canOperate);
        String name = trim(params.get("name"));
        String description = trim(params.get("description"));
        String sourceType = trim(params.get("sourceType"));
        String targetType = trim(params.get("targetType"));
        if (name == null || name.length() > 100) throw new IllegalArgumentException("模板名称不能为空且不超过 100 字符");
        if (description != null && description.length() > 200) throw new IllegalArgumentException("模板说明不能超过 200 字符");
        if (sourceType == null || sourceType.length() > 32) throw new IllegalArgumentException("源数据源类型不能为空且不超过 32 字符");
        if (targetType == null || targetType.length() > 32) throw new IllegalArgumentException("目标数据源类型不能为空且不超过 32 字符");
        JSONArray typeMappings = normalizeTypeMappings(params.get("typeMappings"));
        JSONObject saved;
        synchronized (lock) {
            List<JSONObject> all = load();
            String id = trim(params.get("id"));
            JSONObject t = id == null ? null : findOrNull(all, id);
            if (t == null) {
                t = new JSONObject();
                t.put("id", "TT-" + UUID.randomUUID().toString().replace("-", "").substring(0, 10).toUpperCase(Locale.ROOT));
                t.put("createdAt", now());
                all.add(t);
            }
            t.put("name", name);
            t.put("description", description);
            t.put("sourceType", sourceType);
            t.put("targetType", targetType);
            t.put("typeMappings", typeMappings);
            t.put("updatedAt", now());
            save(all);
            saved = t;
        }
        return saved;
    }

    public void remove(String id, boolean canOperate) {
        requireOperate(canOperate);
        synchronized (lock) {
            List<JSONObject> all = load();
            JSONObject t = find(all, id);
            all.remove(t);
            save(all);
        }
    }

    /**
     * 内置默认类型映射建议（无需模板）：按源/目标数据源类型返回推荐映射，
     * 每项形如 {sourceType, targetType, expression:null}。
     */
    public JSONObject preview(String sourceType, String targetType) {
        String src = trim(sourceType);
        String dst = trim(targetType);
        JSONArray suggestions = src == null || dst == null ? null : PRESETS.get(presetKey(src, dst));
        JSONObject result = new JSONObject();
        result.put("sourceType", src);
        result.put("targetType", dst);
        result.put("typeMappings", copyMappings(suggestions));
        return result;
    }

    /* ---------------- 模板应用到任务（Wave38-A：只读匹配报告） ---------------- */

    /**
     * 应用预览（匹配报告模式，不修改任务数据）：按模板 typeMappings 匹配指定
     * 同步任务的源表字段类型。匹配规则：字段类型归一化（去空白、大小写不敏感、
     * 忽略括号内长度/精度，如 VARCHAR(32)→varchar）等于模板 sourceType 的归一化值；
     * expression 非空时作为建议转换编码随报告返回。
     *
     * <p>报告结构：{templateId, mappingId,
     * matched:[{tableName,columnName,columnType,targetType,expression}],
     * unmatched:[{tableName,columnName,columnType}],
     * summary:{matchedCount,unmatchedCount}}。</p>
     */
    public JSONObject apply(Map<String, String> params) {
        Map<String, String> p = params == null ? new HashMap<String, String>() : params;
        String mappingId = trim(p.get("mappingId"));
        String templateId = trim(p.get("templateId"));
        if (mappingId == null) throw new IllegalArgumentException("mappingId 不能为空");
        if (templateId == null) throw new IllegalArgumentException("templateId 不能为空");
        JSONObject template = get(templateId);
        JSONArray columns = readMappingColumns(mappingId);
        JSONObject groups = matchColumns(columns, template.getJSONArray("typeMappings"));
        JSONObject report = new JSONObject();
        report.put("templateId", templateId);
        report.put("mappingId", mappingId);
        report.put("matched", groups.getJSONArray("matched"));
        report.put("unmatched", groups.getJSONArray("unmatched"));
        JSONObject summary = new JSONObject();
        summary.put("matchedCount", groups.getJSONArray("matched").size());
        summary.put("unmatchedCount", groups.getJSONArray("unmatched").size());
        report.put("summary", summary);
        return report;
    }

    /**
     * 读取任务（Mapping）源端字段清单：优先 MappingService.getMappingCustomTable(id, "source")
     * （mainTables + customTables），异常或为空时降级 getMapping(id) 的 sourceTable。
     * 两者均无法给出字段时抛 IllegalArgumentException("无法读取任务字段结构：" + 原因)。
     */
    private JSONArray readMappingColumns(String mappingId) {
        List<Table> tables = new ArrayList<>();
        String reason = null;
        if (mappingService != null) {
            try {
                MappingCustomTableVO vo = mappingService.getMappingCustomTable(mappingId, "source");
                if (vo != null) {
                    if (vo.getMainTables() != null) tables.addAll(vo.getMainTables());
                    if (vo.getCustomTables() != null) tables.addAll(vo.getCustomTables());
                } else {
                    reason = "任务不存在或已删除";
                }
            } catch (Exception e) {
                reason = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            }
        } else {
            reason = "MappingService 未注入";
        }
        if (tables.isEmpty() && mappingService != null) {
            // 降级：getMapping 的 sourceTable 表结构（typeMappings 拿不到自定义表时的兜底）
            try {
                MappingVO vo = mappingService.getMapping(mappingId);
                if (vo != null && vo.getSourceTable() != null) tables.addAll(vo.getSourceTable());
            } catch (Exception e) {
                String r = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                reason = reason == null ? r : reason + "；" + r;
            }
        }
        JSONArray columns = new JSONArray();
        for (Table t : tables) {
            if (t == null || t.getColumn() == null) continue;
            for (Field f : t.getColumn()) {
                if (f == null) continue;
                JSONObject c = new JSONObject();
                c.put("tableName", t.getName());
                c.put("columnName", f.getName());
                c.put("columnType", f.getTypeName());
                columns.add(c);
            }
        }
        if (columns.isEmpty()) {
            throw new IllegalArgumentException("无法读取任务字段结构：" + (reason == null ? "任务无字段信息" : reason));
        }
        return columns;
    }

    /** 字段类型归一化：去所有空白、转小写、忽略括号内长度/精度（VARCHAR(32)→varchar、DECIMAL(p,s)→decimal）。 */
    static String normalizeType(String raw) {
        if (raw == null) return "";
        String t = raw.trim().toLowerCase(Locale.ROOT);
        int lp = t.indexOf('(');
        if (lp >= 0) t = t.substring(0, lp);
        return t.replaceAll("\\s+", "");
    }

    /**
     * 按模板类型映射匹配字段清单（包级静态便于直测）：
     * columns 元素为 {tableName,columnName,columnType}；
     * 返回 {matched:[{tableName,columnName,columnType,targetType,expression}],
     * unmatched:[{tableName,columnName,columnType}]}，同一 sourceType 取首条映射。
     */
    static JSONObject matchColumns(JSONArray columns, JSONArray typeMappings) {
        Map<String, JSONObject> index = new HashMap<>();
        if (typeMappings != null) {
            for (int i = 0; i < typeMappings.size(); i++) {
                JSONObject m = typeMappings.getJSONObject(i);
                if (m == null) continue;
                String key = normalizeType(m.getString("sourceType"));
                if (!key.isEmpty() && !index.containsKey(key)) index.put(key, m);
            }
        }
        JSONArray matched = new JSONArray();
        JSONArray unmatched = new JSONArray();
        if (columns != null) {
            for (int i = 0; i < columns.size(); i++) {
                JSONObject c = columns.getJSONObject(i);
                if (c == null) continue;
                String columnType = c.getString("columnType");
                JSONObject m = index.get(normalizeType(columnType));
                if (m != null) {
                    JSONObject hit = new JSONObject();
                    hit.put("tableName", c.getString("tableName"));
                    hit.put("columnName", c.getString("columnName"));
                    hit.put("columnType", columnType);
                    hit.put("targetType", m.getString("targetType"));
                    hit.put("expression", m.getString("expression"));
                    matched.add(hit);
                } else {
                    JSONObject miss = new JSONObject();
                    miss.put("tableName", c.getString("tableName"));
                    miss.put("columnName", c.getString("columnName"));
                    miss.put("columnType", columnType);
                    unmatched.add(miss);
                }
            }
        }
        JSONObject groups = new JSONObject();
        groups.put("matched", matched);
        groups.put("unmatched", unmatched);
        return groups;
    }

    /* ---------------- 模板应用确认写入（Wave39-B） ---------------- */

    /**
     * 应用确认写入：复用 {@link #apply(Map)} 的匹配逻辑，把 matched 字段的
     * 转换配置写入任务的字段转换列表（List&lt;Convert&gt;）。写入规则：
     * <ul>
     * <li>模板映射的 expression 非空才写入，形如 "CONVERT_CODE" 或
     * "CONVERT_CODE:参数"（冒号前为 ConvertEnum 编码，冒号后为参数）；
     * expression 为空的字段跳过并记入 skipped；</li>
     * <li>同名字段已有转换条目则整体替换，否则追加，其余字段的既有转换保持原值；</li>
     * <li>写入走 ProfileComponent.getMapping + editConfigModel 最小持久化，
     * 不触发任务全量编辑（不清空运行数据、不重跑统计与血缘）；</li>
     * <li>ProfileComponent 未注入或写入异常时不抛错，返回 applied=false、
     * reason 与可粘贴的 export 配置（字段转换页手动应用）。</li>
     * </ul>
     *
     * <p>返回结构：{applied, mappingId, templateId,
     * updated:[{tableName,columnName,convert:{name,convertName,convertCode,args}}],
     * skipped:[{tableName,columnName,reason}], message,
     * reason/applied=false 时附带, export/applied=false 时附带}。</p>
     */
    public JSONObject applyCommit(Map<String, String> params, boolean canOperate) {
        requireOperate(canOperate);
        Map<String, String> p = params == null ? new HashMap<String, String>() : params;
        String mappingId = trim(p.get("mappingId"));
        String templateId = trim(p.get("templateId"));
        if (mappingId == null) throw new IllegalArgumentException("mappingId 不能为空");
        if (templateId == null) throw new IllegalArgumentException("templateId 不能为空");
        JSONObject template = get(templateId);
        JSONArray columns = readMappingColumns(mappingId);
        JSONObject groups = matchColumns(columns, template.getJSONArray("typeMappings"));
        JSONArray matched = groups.getJSONArray("matched");

        JSONObject result = new JSONObject();
        result.put("mappingId", mappingId);
        result.put("templateId", templateId);
        result.put("updated", new JSONArray());
        result.put("skipped", new JSONArray());

        if (matched.isEmpty()) {
            result.put("applied", false);
            result.put("reason", "模板未匹配到任何字段，无可写入的转换配置");
            result.put("message", "模板未匹配到任何字段，未修改任务数据");
            return result;
        }

        // 待写入条目：expression 非空才构造 convert，空则跳过
        JSONArray pending = new JSONArray();
        JSONArray skipped = new JSONArray();
        for (int i = 0; i < matched.size(); i++) {
            JSONObject m = matched.getJSONObject(i);
            String expression = trim(m.getString("expression"));
            if (expression == null) {
                JSONObject s = new JSONObject();
                s.put("tableName", m.getString("tableName"));
                s.put("columnName", m.getString("columnName"));
                s.put("reason", "模板映射未配置转换表达式");
                skipped.add(s);
                continue;
            }
            JSONObject entry = new JSONObject();
            entry.put("tableName", m.getString("tableName"));
            entry.put("columnName", m.getString("columnName"));
            entry.put("convert", buildConvert(m.getString("columnName"), expression));
            pending.add(entry);
        }
        result.put("skipped", skipped);

        if (pending.isEmpty()) {
            result.put("applied", false);
            result.put("reason", "匹配字段均未配置转换表达式，无可写入内容");
            result.put("message", "匹配到 " + matched.size() + " 个字段，但模板映射均未配置转换表达式，未修改任务数据");
            return result;
        }

        // 降级：未接入任务配置写入组件，返回可粘贴配置
        if (profileComponent == null) {
            result.put("applied", false);
            result.put("reason", "ProfileComponent 未注入，无法直接写入任务配置");
            result.put("message", "当前服务未接入任务配置写入组件，请复制 export 中的转换配置到任务字段转换页手动应用");
            result.put("export", pending);
            return result;
        }

        try {
            synchronized (lock) {
                Mapping mapping = profileComponent.getMapping(mappingId);
                if (mapping == null) {
                    throw new IllegalStateException("任务不存在或已删除：" + mappingId);
                }
                mapping.setConvert(mergeConvert(mapping.getConvert(), pending));
                profileComponent.editConfigModel(mapping);
            }
            result.put("applied", true);
            result.put("updated", pending);
            String message = "已写入 " + pending.size() + " 个字段的转换配置";
            if (!skipped.isEmpty()) {
                message += "，" + skipped.size() + " 个字段因模板未配置转换表达式跳过";
            }
            result.put("message", message);
        } catch (Exception e) {
            String reason = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            result.put("applied", false);
            result.put("reason", "写入任务配置失败：" + reason);
            result.put("message", "写入任务配置失败：" + reason + "，可复制 export 中的转换配置到任务字段转换页手动应用");
            result.put("export", pending);
        }
        return result;
    }

    /**
     * 合并转换列表：pending 元素形如 {columnName, convert:{...}}，同名字段
     * 替换既有条目，否则追加；其余字段的既有转换保持原值（浅拷贝原列表避免
     * 直接改动入参）。
     */
    static List<Convert> mergeConvert(List<Convert> current, JSONArray pending) {
        List<Convert> merged = current == null ? new ArrayList<Convert>() : new ArrayList<Convert>(current);
        if (pending == null) return merged;
        for (int i = 0; i < pending.size(); i++) {
            JSONObject entry = pending.getJSONObject(i);
            if (entry == null) continue;
            JSONObject c = entry.getJSONObject("convert");
            if (c == null) continue;
            String fieldName = c.getString("name");
            Convert item = new Convert();
            item.setName(fieldName);
            item.setConvertName(c.getString("convertName"));
            item.setConvertCode(c.getString("convertCode"));
            item.setArgs(c.getString("args"));
            boolean replaced = false;
            for (int j = 0; j < merged.size(); j++) {
                if (equalsValue(merged.get(j).getName(), fieldName)) {
                    merged.set(j, item);
                    replaced = true;
                    break;
                }
            }
            if (!replaced) merged.add(item);
        }
        return merged;
    }

    /** 解析 expression 为 Convert 配置：形如 "CONVERT_CODE" 或 "CONVERT_CODE:参数"，convertName 优先取 ConvertEnum 名称。 */
    static JSONObject buildConvert(String columnName, String expression) {
        int idx = expression.indexOf(':');
        String code = idx >= 0 ? expression.substring(0, idx).trim() : expression.trim();
        String args = idx >= 0 ? trim(expression.substring(idx + 1)) : null;
        JSONObject c = new JSONObject();
        c.put("name", columnName);
        c.put("convertCode", code);
        c.put("convertName", convertDisplayName(code));
        c.put("args", args);
        return c;
    }

    /** 转换显示名：ConvertEnum 内置编码取其名称，非内置（含自定义扩展）用编码本身。 */
    private static String convertDisplayName(String code) {
        for (ConvertEnum e : ConvertEnum.values()) {
            if (equalsValue(e.getCode(), code)) {
                return e.getName();
            }
        }
        return code;
    }

    private static boolean equalsValue(String a, String b) {
        return a == null ? b == null : a.equals(b);
    }

    /* ---------------- 类型映射解析与校验 ---------------- */

    /** 解析并校验 typeMappings JSON 字符串：非法 JSON 报解析失败；逐条校验必填、长度上限与 sourceType 去重。 */
    private static JSONArray normalizeTypeMappings(String text) {
        JSONArray raw = new JSONArray();
        if (text != null && !text.trim().isEmpty()) {
            try {
                raw = JSON.parseArray(text.trim());
            } catch (Exception e) {
                throw new IllegalArgumentException("类型映射 JSON 解析失败：" + e.getMessage());
            }
            if (raw == null) throw new IllegalArgumentException("类型映射 JSON 解析失败：必须是数组");
        }
        if (raw.size() > MAX_TYPE_MAPPINGS) {
            throw new IllegalArgumentException("类型映射不能超过 " + MAX_TYPE_MAPPINGS + " 条");
        }
        JSONArray out = new JSONArray();
        Set<String> seen = new LinkedHashSet<>();
        for (int i = 0; i < raw.size(); i++) {
            JSONObject in;
            try {
                in = raw.getJSONObject(i);
            } catch (Exception e) {
                throw new IllegalArgumentException("类型映射第 " + (i + 1) + " 条必须是对象");
            }
            int no = i + 1;
            if (in == null) throw new IllegalArgumentException("类型映射第 " + no + " 条不能为空");
            String srcType = trim(in.getString("sourceType"));
            String dstType = trim(in.getString("targetType"));
            if (srcType == null || srcType.length() > 64) {
                throw new IllegalArgumentException("类型映射第 " + no + " 条的源字段类型不能为空且不超过 64 字符");
            }
            if (dstType == null || dstType.length() > 64) {
                throw new IllegalArgumentException("类型映射第 " + no + " 条的目标字段类型不能为空且不超过 64 字符");
            }
            String expression = trim(in.getString("expression"));
            if (expression != null && expression.length() > 200) {
                throw new IllegalArgumentException("类型映射第 " + no + " 条的转换表达式不能超过 200 字符");
            }
            if (!seen.add(srcType.toUpperCase(Locale.ROOT))) {
                throw new IllegalArgumentException("源字段类型重复：" + srcType);
            }
            JSONObject m = new JSONObject();
            m.put("sourceType", srcType);
            m.put("targetType", dstType);
            m.put("expression", expression);
            out.add(m);
        }
        return out;
    }

    /* ---------------- 内置建议表 ---------------- */

    private static Map<String, JSONArray> buildPresets() {
        Map<String, JSONArray> map = new HashMap<>();
        // MySQL → PostgreSQL：数值统一走标准整型，时间用 TIMESTAMP，二进制用 BYTEA
        map.put(presetKey("MySQL", "PostgreSQL"), mappings(
                "TINYINT", "SMALLINT",
                "SMALLINT", "SMALLINT",
                "INT", "INTEGER",
                "BIGINT", "BIGINT",
                "VARCHAR(n)", "VARCHAR(n)",
                "TEXT", "TEXT",
                "DATETIME", "TIMESTAMP",
                "DECIMAL(p,s)", "NUMERIC(p,s)",
                "BLOB", "BYTEA"));
        // MySQL → Oracle：无独立整型，按精度走 NUMBER；大文本走 CLOB
        map.put(presetKey("MySQL", "Oracle"), mappings(
                "INT", "NUMBER(10)",
                "BIGINT", "NUMBER(19)",
                "VARCHAR(n)", "VARCHAR2(n)",
                "TEXT", "CLOB",
                "DATETIME", "DATE",
                "DECIMAL(p,s)", "NUMBER(p,s)",
                "BLOB", "BLOB"));
        return map;
    }

    /** 归一化建议表 key：源/目标数据源类型去空格转小写后拼接。 */
    private static String presetKey(String sourceType, String targetType) {
        return sourceType.trim().toLowerCase(Locale.ROOT) + "->" + targetType.trim().toLowerCase(Locale.ROOT);
    }

    /** 偶数位参数成对构造映射项（sourceType、targetType 交替）。 */
    private static JSONArray mappings(String... pairs) {
        JSONArray arr = new JSONArray();
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            JSONObject m = new JSONObject();
            m.put("sourceType", pairs[i]);
            m.put("targetType", pairs[i + 1]);
            m.put("expression", null);
            arr.add(m);
        }
        return arr;
    }

    /** 深拷贝建议映射，避免调用方修改污染内置静态表。 */
    private static JSONArray copyMappings(JSONArray src) {
        JSONArray out = new JSONArray();
        if (src == null) return out;
        for (int i = 0; i < src.size(); i++) {
            JSONObject m = src.getJSONObject(i);
            JSONObject c = new JSONObject();
            c.put("sourceType", m.getString("sourceType"));
            c.put("targetType", m.getString("targetType"));
            c.put("expression", m.getString("expression"));
            out.add(c);
        }
        return out;
    }

    /* ---------------- 文件读写（参照 EtlPipelineService：锁 + 原子写 + 损坏自愈） ---------------- */

    private List<JSONObject> load() {
        JSONArray arr = loadJsonArray(filePath);
        List<JSONObject> out = new ArrayList<>();
        for (int i = 0; i < arr.size(); i++) {
            JSONObject o = arr.getJSONObject(i);
            if (o != null) out.add(o);
        }
        return out;
    }

    private JSONArray loadJsonArray(Path path) {
        try {
            if (!Files.exists(path)) return new JSONArray();
            String text = new String(Files.readAllBytes(path), StandardCharsets.UTF_8).trim();
            if (text.isEmpty()) return new JSONArray();
            JSONArray arr = JSON.parseArray(text);
            return arr == null ? new JSONArray() : arr;
        } catch (Exception e) {
            // 损坏文件重命名 .corrupt 后按空列表重建，不阻断服务
            try {
                Files.move(path, path.resolveSibling(path.getFileName().toString() + ".corrupt"), StandardCopyOption.REPLACE_EXISTING);
            } catch (Exception ignore) {
            }
            return new JSONArray();
        }
    }

    private void save(List<JSONObject> all) {
        writeJson(filePath, all, "结构转换模板");
    }

    private void writeJson(Path path, Object value, String label) {
        try {
            Path parent = path.getParent();
            if (parent != null) Files.createDirectories(parent);
            Path tmp = path.resolveSibling(path.getFileName().toString() + ".tmp");
            Files.write(tmp, JSON.toJSONString(value).getBytes(StandardCharsets.UTF_8));
            try {
                Files.move(tmp, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, path, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (Exception e) {
            throw new IllegalStateException(label + "存储失败：" + e.getMessage(), e);
        }
    }

    private static JSONObject find(List<JSONObject> all, String id) {
        JSONObject t = findOrNull(all, id);
        if (t == null) throw new IllegalArgumentException("模板不存在：" + trim(id));
        return t;
    }

    private static JSONObject findOrNull(List<JSONObject> all, String id) {
        String target = trim(id);
        if (target == null) return null;
        for (JSONObject t : all) if (target.equals(t.getString("id"))) return t;
        return null;
    }

    private static void requireOperate(boolean canOperate) {
        if (!canOperate) throw new SecurityException("当前账号为只读角色，无法执行该结构转换模板操作");
    }

    private static String now() {
        return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(new Date());
    }

    private static String trim(String v) {
        if (v == null) return null;
        String t = v.trim();
        return t.isEmpty() ? null : t;
    }

    private static String safe(String v) {
        return v == null ? "" : v;
    }
}
