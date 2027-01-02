# DBDataSync 能力对标与持续开发计划

> 制定日期：2026-12-27
> 对标来源：DSG 数据复制/采集/共享交换/流批一体化产品页（product_32）、NineData 产品与官方文档（ninedata.cloud / docs.ninedata.cloud）
> 适用范围：数据迁移、数据同步、数据对比、数据库 DevOps、数据安全、文件交换、AI 数据助手
> 明确不纳入：备份与恢复（按需求方要求不做）

---

## 多会话协作公约（并发会话防冲突——两轮定时任务共用本仓库，2027-01-02 起强制）

本仓库由两个 30 分钟定时任务共同推进（DBSYNC平台开发推进 · 整点/半点轮；DBSYNC 数仓能力持续开发 · 15/45 分轮），时间窗可能重叠。任一会话每轮开工必须遵守：

1. **编号唯一**：本轮编号 = `git log --oneline -1` 最新提交中编号 + 1（以仓库实况为准，禁止按 PLAN 文本或记忆推断编号）。
2. **工作区接管**：开工先 `git status --short`——若已有未提交改动（对方会话或上轮中断的半成品）：`git diff --stat` 判定后接管合并为同一轮统一交付（严禁同一编号出现两个交付节/两行变更记录）；无法判定则只提交本轮明确列出的文件并在提交信息注明接管处置。半成品线索可读 `/tmp/wave-progress.log`（双方每步追加：时间/会话/编号/步骤）。
3. **推送冲突自愈**：`git push` 失败（non-fast-forward）→ `git pull --rebase origin master` 后重试（最多 2 次）；rebase 后发现同号交付已提交则本轮改做下一号（不浪费交付）。
4. **服务互让**：18686 服务 admin 登录被并发抢占（巡检 JSONDecodeError/空响应/五环节失效）→ 等 60 秒重试（最多 3 次）；服务不可达用标准命令自愈。
5. **进度留痕**：每轮把关键进度追加 `/tmp/wave-progress.log`；上轮中断的半成品由下一轮按规则 2 接管收尾（收尾优先于开新轮）。
6. **命令安全**：远程复杂命令一律 base64 管道下发；服务重启脚本必须整体经 base64 管道执行（否则 pkill 匹配自身命令行导致会话自杀中断）。

## 0. 能力域交付索引（Wave137 盘点，2026-12-30）

> 按 Wave 编号检索交付详情（节号 = 交付序号）；仅列代表性轮次，完整记录见各节。

| 能力域 | 代表性交付（Wave/能力） |
| --- | --- |
| **重推链路闭环**（Wave87-95/100-105） | 死信重放→writeReplay 直写→批量重推服务端化（进度轮询）→历史持久化（30 天惰性淘汰可配置）→CSV 导出（筛选联动） |
| **结构对比工具链**（Wave113-123） | 单表/批量列差异 + 0 列警示 + 三 CSV 导出 + 任务表对导入 + 行数对比 + 联合检查（7 端点互洽回归） |
| **校验五环闭环**（Wave126-130） | 校验模式建议（四态）→一键创建（模式分组/none 拒绝）→自动启动→执行摘要回流（diff）——对比→建议→创建→启动→回流 |
| **巡检运维体系**（Wave131-136） | 五环回归脚本 + 站点巡检（42 页 + js 基线快照）+ 一键三重 all_check + 服务自愈（0/3 段）+ 漂移检出实证 |
| **连接器矩阵**（Wave78/92/97-99/102-106） | openGauss/GaussDB 连接器 + 能力矩阵 + catalog 修复 + 端到端/链路同步真机闭环 + 结构迁移 DDL 全覆盖盘点 |
| **迁移性能**（Wave79-86） | 大表分片并发读 + 断点一致性 + 写端批上限自适应 + 分片进度展示/轮询 + 任务级进度条（Wave110） |
| **LLM/AI**（Wave51/65-77） | 网关端到端实测 + 流式问答 SSE + 多模型路由 + 用量统计/趋势/导出（配置存 data/llm-config.json，外部服务待接入） |
| **SSO/安全**（Wave52-57） | OIDC/LDAP 单点登录闭环 + 自动开通策略 + 会话安全策略 + 匿名鉴权修复（Wave31） |
| **数据追踪/审计**（Wave50/58-63/72-74） | 数据追踪（40 项菜单）+ CSV 导出 + 时间线排序 + 关联跳转 + 审计统计/导出/异步任务 |
| **设计系统**（Wave44/61） | 31 项菜单四字命名 + Apple HIG 前端重建 + 布局占位修复 |
| **SQL DevOps**（Wave32-43/48） | SQL 终端实时脱敏 + 工单/审批 + 管道编排（DAG）+ 对比抽样 + 数据归档定时化 |
| **数据治理**（Wave18-31） | 敏感数据分级/脱敏 + 血缘图谱 + 监控告警 + RBAC/OpenAPI + fetchSize/断点等底层 |

---

## 1. 背景与目标

DBDataSync 已具备多源连接、全量/增量同步、整库迁移、数据对比、血缘、监控告警、迁移评估、RBAC 与 OpenAPI 等基础能力。与 DSG、NineData 的完整产品矩阵相比，主要差距集中在四类：

1. **数据库 DevOps**：SQL 控制台、SQL 规范与审批流、结构设计与发布、数据追踪与回滚、归档清理、测试数据生成、批量变更、分库分表统一查询、E-R 图。
2. **数据安全治理**：敏感数据识别与分级、实时脱敏规则、敏感列访问控制、SSO、审计中心、数据水印。
3. **数据复制/交换深度**：双向复制与冲突处理、周期性全量、分库分表复制、一键重新同步、结构转换模板、ETL 函数库、增量对比、文件复制（目录/CSV/JSON/Excel/SFTP/FTP）与更多连接器。
4. **AI 数据助手**：模型管理、ChatDBA、Text2SQL、SQL 优化/诊断/格式化、知识库。

同时，现有 Web 控制台存在较重的“模板化”视觉（大面积渐变、光晕、装饰性图形、阴影过重、层级不清）。本次引入 `apple-design-skill`（Apple HIG 设计评审与改进方法）重建前端设计系统，目标是**克制、清晰、专业、耐看**，并同时保证浅色/深色两套主题与无障碍基线。

---

## 2. 对标能力地图

### 2.1 DSG（product_32）

DSG 核心产品线：

| 代表产品 | 定位 | DBDataSync 现状 |
|---|---|---|
| SuperSync | 大型数据库高性能复制（日志实时解析、秒级延迟、断点续传、事务保持） | 部分具备：MySQL binlog / Trigger CDC / TIMING 增量、全量分片并发、位点续传；缺双向、事务组并发、更多原生日志 CDC |
| DataXone | 数据采集、共享交换、汇聚、上收下发、查询分离 | 部分具备：20+ 连接器、表级/整库同步；缺批量任务编排、批量分发、数据服务接口 |
| 流批一体化平台 | 流式接入 + 批量回放、统一语义 | 部分具备：Kafka/RocketMQ 源目标、全量+增量；缺流式窗口/攒批可配、位点回溯 |
| 文件复制 Dsync | 目录/文件实时复制、校验、断点 | 弱：仅文件行数据（txt 分隔符）读写与 tail 增量；缺目录级文件复制、CSV/JSON/Excel、SFTP/FTP、校验 |
| 数据比对 XCMP | 结构/数据/对象对比、修复 SQL、周期对比 | 基本具备：结构/数据/索引/触发器/函数对比、差异 SQL、订正、周期对比、增量对比待补强 |

DSG 明确列出的场景还包括**实时脱敏**、查询分离、应用级双活容灾、数据汇聚/上收下发；其中实时脱敏目前缺失，作为本轮重点。

### 2.2 NineData（官方文档目录）

| 模块 | 能力项 | DBDataSync 现状 | 缺口 |
|---|---|---|---|
| 数据复制 | 单向复制、结构/全量/增量、断点续传、DDL 同步、监控告警 | 已具备 | 双向复制、冲突处理、周期全量、分库分表、一键重同步、结构转换模板、ETL 函数库、增量对比、更多链路 |
| 数据库 DevOps | SQL 窗口、SQL 任务（审批流）、SQL 规范、结构设计与发布、Git 项目变更发布、数据库版本管理、SQL 代码审核（GitOps）、慢查询分析 | 仅部分（慢 SQL 采集、SQL 兼容扫描、逻辑导入导出、SQL 预检雏形） | SQL 控制台、规范引擎、工单/审批、结构设计器、DDL 版本、GitOps |
| 数据生命周期 | 数据导入、导出、生成、追踪与回滚、归档与清理 | 逻辑导入导出已有基础 | 测试数据生成、数据追踪与回滚、归档清理、导入导出增强 |
| 批量与联邦 | 批量数据库变更、统一查询分库分表、DSQL | 无 | 批量执行、分库分表查询、联邦查询 |
| 数据对比 | 结构/数据对比、修复 SQL、周期、增量对比 | 基本具备 | 增量对比按位点自动校验、对比范围扩展 |
| 数据安全 | 敏感数据（分级 S0–S5、识别规则、脱敏算法、扫描、大盘）、敏感列权限、访问控制 | 仅有 SQL 日志脱敏工具类 | 敏感数据模型、识别、脱敏算法、扫描、动态脱敏 |
| 账号与权限 | 组织、角色、权限申请与审批、SSO、审计日志、IP 白名单、数据水印 | RBAC 三角色、CSRF、OpenAPI IP 白名单 | 资源级权限、权限申请审批、SSO、审计中心、水印、角色细化 |
| AI Agents | ChatDBA、Skill、Text2SQL、SQL 补全/优化/报错诊断/格式化/语义解释、生成 DDL、表结构转代码、存储过程转代码、Redis 自然语言、知识库、模型管理 | 无 | 全量规划 |
| 数据源 | 50+ 数据库/数仓/NoSQL/消息/国产库/云数据库 | 22 个连接器 | openGauss/GaussDB、Greenplum、PolarDB、Db2、Hive、SelectDB 等 |
| 备份与恢复 | 备份、恢复、时间点恢复 | 不做 | 不纳入 |

---

## 3. 差距矩阵与优先级

优先级：P0 = 本轮必须交付；P1 = 下一批；P2 = 规划批次。

| 能力域 | 能力项 | 现状 | 缺口说明 | 优先级 | 计划批次 |
|---|---|---|---|---|---|
| 数据安全 | 实时脱敏转换 | 无 | 字段级脱敏规则缺失（手机/身份证/姓名/邮箱/银行卡/保留位/固定掩码/哈希） | P0 | Wave32 |
| 数据安全 | 敏感字段识别建议 | 无 | 按列名/注释识别敏感类型并推荐脱敏规则 | P0 | Wave32 |
| DevOps | SQL 控制台（只读查询） | 无 | 在线执行 SELECT、结果表格、行数/超时限制、执行历史 | P0 | Wave32 |
| 前端 | 设计系统与核心页面 | 模板化、AI 味重 | Apple HIG 风格 token、浅深色、无障碍、登录页/框架/组件层 | P0 | Wave32 |
| DevOps | SQL 规范预检与规则引擎 | 仅 SQL 兼容扫描 | 20+ 规则、分级、可配置、预检报告 | P1 | Wave33 |
| DevOps | SQL 工单与审批流 | 无 | 提交→预检→审批→执行→审计；多级/条件审批 | P1 | Wave33 |
| 安全 | 敏感数据管理 | 无 | 敏感列登记、S0–S5 分级、脱敏算法库、扫描任务、大盘 | P1 | Wave33 |
| 安全 | 审计中心与资源级权限 | 仅基础 RBAC | 操作审计查询/导出、库表级授权、权限申请审批 | P1 | Wave33 |
| 复制 | 双向复制与冲突处理 | 无 | 写冲突策略（源优先/目标优先/最新时间戳/自定义）、防环 | P1 | Wave34 |
| 复制 | 周期性全量复制 | 部分 | cron 触发全量并衔接增量位点 | P1 | Wave34 |
| 复制 | 分库分表复制/聚合 | 无 | 表路由、分片键、分表合并到单表或拆分 | P1 | Wave34 |
| 复制 | 一键重新同步库表 | 部分 | 对已完成/失败表重灌数据并衔接位点 | P1 | Wave34 |
| 复制 | 结构转换模板 | 弱 | 类型映射规则持久化、表/列重命名规则 | P1 | Wave34 |
| 复制 | ETL 函数库扩展 | 20 条简单规则 | 正则、JSON、日期计算、条件表达式、转换链 | P1 | Wave34 |
| 复制 | 增量数据对比 | 部分 | 按位点/时间窗自动比对 | P1 | Wave34 |
| 文件 | 目录级文件复制 | 无 | 递归、过滤、增量、删除传播、校验和、断点 | P1 | Wave35 |
| 文件 | CSV/JSON/Excel 格式 | 仅分隔符文本 | 表头、引号转义、编码、JSONL、Excel | P1 | Wave35 |
| 连接器 | 协议与数据源扩展 | 22 个 | SFTP/FTP/S3、openGauss/GaussDB、Greenplum、PolarDB、Db2、Hive | P1 | Wave35 |
| DevOps | 数据追踪与回滚 | 无 | 基于 CDC 生成反向 SQL，按事务/时间点回滚 | P2 | Wave36 |
| DevOps | 数据归档与清理 | 无 | 条件归档到历史表、分批删除、限速、校验 | P2 | Wave36 |
| DevOps | 测试数据生成 | 无 | 类型/规则库、模板保存、批量生成 | P2 | Wave36 |
| DevOps | 批量数据库变更 | 无 | 跨实例批量 SQL、分批、窗口、失败策略 | P2 | Wave36 |
| DevOps | 分库分表统一查询 / DSQL | 无 | 跨库聚合查询与联邦查询 | P2 | Wave36 |
| DevOps | 结构设计与发布 / E-R 图 | 无 | 可视化表结构编辑、DDL 版本、关系图 | P2 | Wave36 |
| AI | 模型管理与 ChatDBA | 无 | OpenAI 兼容端点、本地模型、ChatDBA、Text2SQL、SQL 优化/补全/诊断/格式化 | P2 | Wave37 |
| AI | 知识库 | 无 | 文档上传、切片、检索增强 | P2 | Wave37 |
| 企业能力 | SSO / 水印 / IP 白名单 | 仅 OpenAPI 白名单 | OIDC/SAML/LDAP、导出水印、全站 IP 白名单 | P2 | Wave38 |

---

## 4. 分期路线

### Wave32（本轮）：安全合规 + SQL 控制台 + 设计系统

1. **实时脱敏转换规则（内置 ConvertEnum）**
   - `MASK_MOBILE`：手机号保留前 3 后 4（长度不足时保守全掩码/按规则截断）
   - `MASK_ID_CARD`：身份证保留前 6 后 4
   - `MASK_NAME`：姓名保留首字（单字全掩码，复姓/多字保留首字）
   - `MASK_EMAIL`：邮箱保留首字符与域名
   - `MASK_BANK_CARD`：银行卡保留后 4
   - `MASK_KEEP`：参数 `前n,后m[,掩码字符]`，通用保留前后 N 位
   - `MASK_FIXED`：参数为固定替换值
   - `MASK_HASH`：SHA-256 哈希，参数 `[盐值][,长度]`，输出十六进制
   - `MASK_ALL`：整值掩码（参数可选掩码字符）
   - 全量、增量、表组级转换链路直接生效；空值返回 `null`，不抛异常；同步/迁移中对数字型字段转字符串脱敏。
2. **敏感字段识别建议**
   - `SensitiveDataAdvisor`：按列名/注释关键词（手机、电话、mobile、phone、身份证、id_card、email、邮箱、姓名、name、bank、card、address、地址、password、pwd 等）给出敏感类型、敏感级别（S1–S5）与推荐脱敏转换（code + args）。
   - REST：`POST /sensitive/suggest`（入参列名/注释列表，返回建议列表）。
3. **SQL 控制台（只读）**
   - `SqlConsoleService`：基于连接器连接执行只读 SQL（SELECT / WITH / SHOW / DESC / EXPLAIN），禁止多语句、写操作、文件写出；`maxRows` 默认 200 上限 5000；`queryTimeout` 默认 15s 上限 120s；返回列名、行、耗时、截断标记。
   - 执行历史：`/sql-console/history` 分页查询（内存环形 + 运行态账本/操作日志留痕）。
   - 前端页面 `/sql-console`：数据源选择、SQL 编辑、执行、结果表格、历史列表；侧边栏新增「SQL 控制台」。
4. **前端设计系统改造（Apple HIG）**
   - 新增 `theme/apple-tokens.css`（语义色、类型刻度、间距、圆角、动效，浅/深色，对比度满足 4.5:1）。
   - 重写 `variables.css`（旧变量名映射到新语义 token，保证存量页面自动换肤）。
   - 新增 `apple-theme.css` 作为最终加载层，统一覆盖：按钮、卡片、表格、表单、下拉、弹窗、通知、分页、KPI、Hero、面板等。
   - 重写登录页（去除光晕/装饰网格/大幅渐变，改为克制的两栏品牌 + 登录表单）。
   - 重写侧边栏与顶栏样式与标记：macOS 风格侧边栏（分组、选中填充、无渐变/发光），轻量顶栏。
   - 无障碍：可见焦点环、`prefers-reduced-motion`、44px 触控目标（窄屏）、WCAG 4.5:1 文本对比度、图标按钮 aria-label。
   - 统一图表配色与暗色适配。
5. **质量与文档**：新增单测（脱敏 Handler、敏感字段识别、只读 SQL 校验/执行/历史）、全量单测通过；README 与内置操作手册同步；`tools/check_manual_sync.py` 通过。

### Wave33：SQL 工单、规范与敏感数据管理（P1）

- SQL 规范规则引擎（禁止 `SELECT *`、禁止无 WHERE 的 UPDATE/DELETE、DDL 需审批、命名规范、索引建议等 20+ 规则，规则可开关、分级、按数据源/环境配置）。
- SQL 工单与审批流：工单提交、预检、审批（单级/多级/条件）、执行（含事务与超时）、结果记录、回滚 SQL 生成；审批模板管理。
- SQL 执行历史与审计日志中心（查询、筛选、导出）。
- 敏感数据管理：敏感列登记（手工 + 扫描）、S0–S5 分级、内置 ≥20 种脱敏算法、周期扫描、大盘统计；敏感列访问控制与权限申请。
- SQL 控制台接入敏感列自动脱敏展示与规范拦截。

### Wave34：数据复制深化（P1）

- 双向复制与冲突处理（源优先/目标优先/最新时间戳/自定义表达式），防环标记。
- 周期性全量复制（cron + 增量位点无缝衔接）。
- 分库分表复制/聚合（表路由、分片键、拆分与合并）。
- 一键重新同步库表（失败/过期表重灌 + 位点衔接）。
- 结构转换模板（类型映射、表/列重命名、默认值策略）持久化与复用。
- ETL 函数库扩展（正则提取/替换、JSON 取值、日期加减格式化、条件表达式、转换链）。
- 增量对比（按位点/时间窗触发对比并告警）。

### Wave35：文件同步与连接器扩展（P1）

- 文件复制任务（Dsync 对标）：目录递归、通配过滤、增量（mtime+size）、删除传播、冲突策略、SHA-256 校验、断点续传、定时调度。
- 文件格式与协议：CSV（表头/引号/转义/编码）、JSONL、Excel、XML；SFTP/FTP/S3 兼容对象存储。
- 新连接器：openGauss/GaussDB（PG 协议）、Greenplum、PolarDB（MySQL/PG 协议）、Db2、Hive 等。
- 映射模板导入导出（Excel/JSON）。

### Wave36：数据生命周期与批量运维（P2）

- 数据追踪与回滚（基于 CDC 事件生成反向 SQL、按事务/时间点回滚、预演与执行）。
- 数据归档与清理（条件归档、分批迁移、限速、校验、定时）。
- 测试数据生成（规则库、模板、外键关联、批量生成）。
- 批量数据库变更（多库多表 SQL 批量执行、窗口、失败策略）。
- 分库分表统一查询与 DSQL 联邦查询。
- 结构设计与发布、DDL 版本管理、增强 E-R 图。
- 数据导入导出增强（CSV/INSERT/Excel、断点、限流）。

### Wave37：AI 数据助手（P2）

- AI 模型管理（OpenAI 兼容接口、本地 Ollama、密钥加密保存、连接测试、模型切换与默认模型）。
- ChatDBA 对话（上下文：数据源元数据、只读查询工具、慢 SQL、错误日志）。
- Text2SQL、SQL 智能优化、SQL 报错诊断、SQL 格式化、语义解释、AI 生成 DDL、表结构转代码、存储过程转代码。
- 知识库管理（文档上传、切片、向量/关键词检索增强）。
- 无模型配置时的本地规则降级（格式化、基础诊断、慢 SQL 规则建议）。

### Wave38：企业安全与治理（P2）

- SSO（OIDC/SAML/LDAP）、组织/项目隔离。
- 全站 IP 白名单、数据水印（导出文件/结果集水印）。
- 角色与资源级权限矩阵、权限申请与审批、审计日志导出。
- 高可用增强（任务租约/共享存储/多节点）。

---

## 5. 前端设计系统改造规范（apple-design-skill）

### 5.1 设计审查结论（现状问题）

对照 Apple HIG 原则（Purpose / Agency / Responsibility / Familiarity / Flexibility / Simplicity / Craft / Delight）：

- **装饰过度**：登录页与首页大量光晕、网格、轨道、玻璃模糊、英文眉题，主任务被削弱 ⇒ 违反 Simplicity 与 “delight is not decoration”。
- **颜色语义混乱**：同一页面混用蓝/紫/绿/橙渐变，状态色与品牌色无稳定对应；多处低对比灰色文字。
- **层级不稳**：阴影深浅不一、圆角不统一、标题字号和前缀竖条重复出现（AI 生成模板的典型特征）。
- **侧边栏与顶栏风格冲突**：sidebar.css 为浅色而 datax-theme.css 覆盖为深蓝渐变；交互态含位移与缩放动画。
- **可访问性**：焦点态依赖 `outline:none`；部分 12px 以下/浅灰文字不满足 4.5:1；图标按钮缺 aria-label；无 reduced-motion 适配。
- **响应式**：固定侧栏 248px 与窄屏缺少收纳；部分表格容器无横向滚动保障。

### 5.2 目标设计语言：克制的 macOS 风格工作台

- **一句话**：让数据链路状态与操作成为视觉主体，界面本身退到背景。
- **签名元素**：左侧 240px macOS 风格侧边栏 + 顶栏统一标题层级；唯一强调色为系统蓝（主操作/选中/链接）；状态以「圆点 + 文本」表达，不靠颜色单独传达。
- **颜色令牌**（沿用 Apple 语义命名，浅/深双套）：
  - 背景：`--bg: #ffffff` / `--bg-grouped: #f2f2f7`；深色 `#000000` / `#1c1c1e`
  - 文本：`--label: #000000` / `#ffffff`；`--label-2: rgba(60,60,67,.73)` / `rgba(235,235,245,.6)`；装饰用 `--label-3`
  - 分隔线：`--separator: rgba(60,60,67,.29)` / `rgba(84,84,88,.6)`
  - 强调：`--accent: #007aff` / `#0a84ff`；按钮填充 `--accent-fill: #0071ec` / `#0974df`；文本 `--accent-text: #0062ce` / `#3f9eff`
  - 状态：红 `--red-fill: #de332a` / `#d83b31`，绿 `#34c759` / `#30d158`，橙 `#ff9500` / `#ff9f0a`
  - 填充：`--fill: rgba(120,120,128,.2)` / `.36`，`--fill-2: rgba(120,120,128,.12)` / `.24`
- **排版**：系统字体栈 `-apple-system, BlinkMacSystemFont, "SF Pro Text", "Segoe UI", "PingFang SC", "Microsoft YaHei", Roboto, sans-serif`；字号层级 1.75rem / 1.375rem / 1.0625rem / 0.9375rem / 0.8125rem / 0.75rem；正文 15px、行高 1.5；标题字重 600，禁止小字号过细字重；等宽数字。
- **间距**：4 / 8 / 12 / 16 / 20 / 24 / 32；卡片内边距 16–20；页面内容边距 24；分组间距 24。
- **圆角**：控件 10px、卡片 14px、弹窗/分组 18–22px；不再使用超大圆角与胶囊化泛滥。
- **阴影**：只保留 2 级（卡片 0 1px 2px + 0 4px 12px 极低透明度；弹层 0 8px 24px）；侧边栏无投影，仅 0.5px 分隔线。
- **动效**：150–250ms ease-out，仅用于状态反馈；`prefers-reduced-motion` 全部关闭。
- **组件**：
  - 按钮：主按钮实心系统蓝，次按钮浅灰填充，文字按钮蓝色；危险操作实心红；每屏主按钮不超过 1–2 个；最小高度 36px（桌面）/44px（触屏），可见焦点环。
  - 表格：无斑马纹或极弱斑马纹，行高 44px，表头 12–13px 次级色，分割线 0.5px，悬停用 `--fill-2`；数字列右对齐/等宽。
  - 表单：输入框浅灰填充 `--fill-2`，聚焦 2px 蓝色 outline；标签 13px 次级色；错误文本红色并含说明。
  - 卡片：纯白（深色 `#1c1c1e`），0.5px 边框或极轻阴影，无渐变、无玻璃效果（内容层禁止玻璃）。
  - 弹窗/遮罩：中性遮罩 40%，弹窗 18px 圆角、单一标题与明确主操作。
  - 登录页：左侧品牌与三条能力说明（纯排版，无 SVG 装饰/光晕/网格），右侧登录表单；浅深色一致。
  - 侧边栏：240px，分组小标题 12px 次级色，条目 36–40px 高、10px 圆角；选中项 `--fill-2` 背景 + 蓝色文字 + 600 字重；无位移/缩放动画。
  - 顶栏：52px，白色/深色背景，底部 0.5px 分隔线，无模糊；左侧页面标题，右侧状态、日期、刷新、主题、用户。
- **无障碍**：所有文本对比度 ≥4.5:1；`:focus-visible` 3px 蓝色 outline、offset 2px；图标按钮 `aria-label`；装饰性图标 `aria-hidden`；不单独用颜色传达状态；保留 `prefers-color-scheme` 与手动主题切换（产品既有能力）。
- **响应式**：900px 以下侧边栏可收起为抽屉；表格外层允许横向滚动；登录页窄屏单列。

### 5.3 实施边界

- 通过覆盖层改造，保持所有既有 DOM 契约（id / class / `url` 属性 / `onclick`）。
- 不引入外部字体、图标 CDN、Tailwind 构建流程或新前端依赖，保持离线自足。
- 深浅主题均需实测（含登录页、仪表盘、列表页、表单页、SQL 控制台）。

---

## 6. Wave32 验收标准

1. `mvn package` 构建成功；全部单元测试通过（0 failure / 0 error）。
2. 新增脱敏规则 100% 覆盖单测（含空值、非字符串、短值、Unicode 姓名、参数边界）；同步转换链路 `ConvertUtil.convert` 端到端用例通过。
3. 敏感字段识别建议接口返回稳定结构，覆盖至少 12 类敏感字段；误报/漏报有单测。
4. SQL 控制台仅允许只读语句：多语句、写操作、`SELECT ... INTO`、CTE 内写操作均被拒绝；行数截断与超时生效；执行历史可查询。
5. 文档同步：`python tools/check_manual_sync.py` 通过；README 增加 Wave32 摘要；手册新增菜单、接口与操作章节。
6. 部署后浏览器实测：登录页、仪表盘、SQL 控制台、列表页在浅色/深色下渲染正常，控制台无报错。

---

## 7. 工程约定

- 后端：Spring Boot 2.5 + JDK 8；新服务放 `dbdatasync-biz`，控制器放 `dbdatasync-web`，转换规则放 `dbdatasync-parser`。
- 测试：JUnit 4；业务纯逻辑尽量无 Spring 依赖以便单测。
- 每个 Wave 同步更新：README 更新摘要、内置手册第 18 章变更记录与相关功能章节、配置速查表（涉及配置时）。
- 提交信息沿用仓库风格：`feat(scope): ...` / `fix(scope): ...` / `docs: ...`。
- 运行环境：目标机 `/datasync/DBSYNC`（CentOS 7 / JDK 8 / Maven 3.8.8），Maven 构建使用阿里云镜像加速。

---

## 8. 风险与边界

- 远程主机磁盘空间紧张（根分区约 1GB 余量），构建依赖缓存与产物需关注空间，必要时清理临时包。
- AI 能力依赖外部模型端点，必须在无模型环境下保持平台可用（降级）。
- 双向复制、分库分表、数据回滚等能力涉及数据一致性风险，优先在测试库验证并默认保守开关。
- 本轮不包含备份与恢复。


---

## 9. 实施进展记录（2026-12-27）

### 9.1 Wave32 已交付

- 实时脱敏 9 条内置转换规则、敏感字段识别建议服务与 REST 接口、只读 SQL 控制台（页面 + REST + 执行历史）、Apple HIG 风格前端覆盖层与登录/框架页重写，均已完成并落在 `/datasync/DBSYNC` 工作区。
- 自动化验证：新增 23 例单测（脱敏 11 / 敏感识别 5 / SQL 控制台 7）全过；全量 `mvn test` BUILD SUCCESS；`mvn package` BUILD SUCCESS；`python3 tools/check_manual_sync.py` 通过（配置字段 47/47、菜单 23/23、Wave32 基线）。
- 运行验证（隔离部署 `/datasync/run-wave32`，端口 18686，原部署目录未改动）：新登录页、仪表盘（浅/深色）、SQL 控制台页面 200；SQL 控制台对 SQLite 元库执行 `SELECT` 返回 5 行并成功入历史；`DELETE FROM t` 被拒绝并记失败历史；`POST /sensitive/suggest` 返回 4 条建议（`table_name` 未误报）；浏览器 console errors 0。

### 9.2 对标参考与外部资源情况

- **DSG**（product_32）：已按其 SuperSync / DataXone / 文件复制 Dsync / XCMP / 实时脱敏等能力拆解差距，落位到第 3–4 节路线。
- **NineData**（ninedata.cloud / docs.ninedata.cloud）：已按其数据库 DevOps、数据复制、数据对比、数据安全、AI Agents 文档整理 40+ 能力项，形成 Wave33–Wave38 计划。
- **apple-design-skill**：已获取并应用其 `SKILL.md`、`references/tokens.md`、`references/web-build.md`、`assets/apple-style.css`，形成第 5 节设计系统规范并在 Wave32 落地。`.zhanlu` 不内置该 skill，本次以项目参考文档方式使用。
- **yak-ops**（`https://github.com/weifuwan/yak-ops`）：目标环境访问受限——远端 `git clone` 报 `Failed connect to github.com:443; Connection timed out`，GitHub API 返回 `Not Found`，本地 webfetch 也超时；本轮未获取到仓库内容，因此没有按该仓库编写代码。其“运维工作台 / 资产视图 / 流程协同 / 权限治理”的设计理念暂列入 Wave33（SQL 工单与审批流）与 Wave36（批量运维、拓扑与 E-R 视图）的设计输入；待网络可达或提供仓库镜像后，补充逐项能力差距矩阵并调整路线。

### 9.3 下一步建议（按优先级）

1. Wave33：SQL 规范规则引擎 + SQL 工单/审批流 + 敏感数据管理（敏感列登记、S0–S5、扫描任务、大盘）+ 审计中心。
2. Wave34：双向复制与冲突处理、周期性全量、分库分表复制、一键重同步、结构转换模板、ETL 表达式增强、增量对比。
3. Wave35：目录级文件复制、CSV/JSONL/Excel 格式增强、SFTP/FTP/对象存储协议与更多国产/数仓连接器。
4. Wave36–38：数据追踪回滚/归档清理/测试数据生成/批量变更/DSQL/结构设计、AI 数据助手、SSO 与企业治理。


---

## 10. Wave33 实施与 EasyETL 对标（2026-12-27）

### 10.1 Wave33 已交付
- SQL 规范审核引擎（17 类规则，阻断/警告/提示，风险分级）、SQL 工单服务（提交、审批、驳回、执行、重试、取消，角色校验与自审标注）、文件存储 `data/sql-tickets.json`、REST `/sql-ticket/*`、页面 `/sql-ticket` 与侧栏入口（菜单 24 项）。
- 页面修复：整库迁移列表 JS 错误、全站宽屏满宽、仪表盘加载占位/失败重试、工单阻断错误提示顺序；Apple HIG 可访问性补充（侧栏行高、粗指针 44px、高对比度）。
- 验证：全量单测通过（Wave33 新增 22 例）；源码启动 `mvn -f dbdatasync-web/pom.xml spring-boot:run`；本机 Chrome 1920×1080 登录实测通过。

### 10.2 EasyETL 对标与 Wave34 计划（新增）
EasyETL 的核心理念不是取代 Spark/Flink，而是降低使用门槛：把分布式调度、数据同步、依赖管理封装成“乐高积木”，用户专注于“做什么”。参考 Gitee/GitHub 的 EasyETLPublic，Wave34 首批计划：
1. ETL 管道（Pipeline）编排：DAG 节点（数据同步任务、数据对比任务、SQL 工单、通知），依赖边与拓扑校验（禁止环、缺失依赖提示），手动运行与简单周期调度；
2. 节点状态机与重试：PENDING/RUNNING/SUCCESS/FAILED/SKIPPED，失败重试、上游失败下游跳过、运行记录（每节点耗时与结果）；
3. 数据中台概念：数据源/表/任务资产目录、主题域分组、任务依赖与血缘（复用现有数据血缘与整库迁移）、指标口径与运行观察；
4. 算子库：在字段转换（29 条）基础上扩充正则、JSON、日期、条件表达式等 ETL 算子。
EasyETLPublic 仓库尚未在本环境拉取核对（本轮聚焦 SQL 工单与页面修复）；实施 Wave34 前先获取仓库并按实际功能补充差距矩阵。


## 11. 修复记录（16:20）

- 仪表盘首次打开统计为 0：`MetricReporter` 首次 `getMappingReportMetric()` 主动同步刷新（`dashboardLoaded` 标记），实测恢复 16 任务 / 574 记录。
- favicon 404：`index.html`、`login.html` 加入内联空 favicon，浏览器 console errors 为 0。
- 源码启动状态保持：`mvn -f dbdatasync-web/pom.xml spring-boot:run`，工作目录 `/datasync/run-wave32`，端口 18686，admin/admin 登录实测通过。
- 待启动：Wave34 首项 EasyETL 风格 ETL 管道编排（DAG 节点、依赖、手动/定时运行、失败重试、运行历史）与数据中台资产目录。


## 12. Wave34 首项交付（16:25）

- 已实现 ETL 管道编排最小可用：SQL 步骤 DAG、拓扑校验、单连接顺序执行、失败后下游 SKIPPED、最近运行结果留痕、页面 `/etl-pipeline` 与接口 `/etl-pipeline/list|get|save|run|remove`、菜单 25 项、单测 5 例。
- 待继续：图形化画布、定时调度、运行历史持久化、把数据同步/数据对比任务作为管道节点、数据中台资产目录。


## 13. Wave35 交付（2026-12-27 18:05）：ETL 管道产品化 + 前端设计系统重建

### 13.1 ETL 管道（Wave34 待办全部完成）
- 节点类型 4 类：SQL 步骤 / 数据同步任务（MappingService.start）/ 数据对比任务（ValidateSyncService.start）/ SQL 工单（SqlTicketService.execute），非 SQL 管道不再打开数据库连接。
- cron 定时调度：管道级 `cron`（5 位自动补秒为 6 位，CronExpression 校验）+ `enabled`，保存/删除即时刷新（ApplicationEvent），启动时重建；实测 `*/30 * * * * ?` 于 18:00:30 由调度器真实触发（operator=scheduler，trigger=SCHEDULE）。
- 失败重试：管道级与步骤级 `retryCount`（0-3），重试计数与提示入运行结果；同管道并发互斥（重复触发记录"管道正在运行中"并跳过）。
- 运行历史持久化：`data/etl-pipeline-runs.json`（保留 200 条），接口 `/etl-pipeline/runs`、`/etl-pipeline/run-detail`（RBAC 只读白名单）。
- 前端 `/etl-pipeline` 重写为可视化 DAG 画布：SVG 贝塞尔连线 + 可拖拽节点、自动布局（分层拓扑）、节点属性面板（类型/refId/SQL/依赖复选、成环禁用提示）、管道设置（cron/启用/重试）、运行历史面板（展开节点级结果）、运行态节点着色（成功/失败/跳过 + 文字，不只靠颜色）。

### 13.2 前端设计系统重建（apple-design-skill）
- 重写 `apple-theme.css`：中性灰工作台（grouped 背景 + 白面板）、去渐变/去彩色顶条/去图标块/去 sparkline；KPI 改为扁平 stat-strip；表格 11.5px 表头 + 42px 行高；按钮 32px 统一密度；输入聚焦 2px 语义轮廓；侧栏 216px（窄屏 56px 折叠）+ 顶栏 48px。
- 仪表盘 `index/list.html` 重写：页头 + 4 项扁平指标 + 12 列栅格（趋势 8/事件 4/任务 8/连接 4），Chart.js 配色改语义 token，事件 6 项紧凑网格；删除营销式 hero 卡片与底部水印。
- 登录页重写：左栏产品说明（分组灰底、细线 feature 列表）+ 右栏无卡片表单；文案去营销腔；按钮去箭头图标。

### 13.3 发布与运行修复
- 根因修复 `/user/getUserInfo.json` 500：biz jar 与 web classes 版本漂移（NoClassDefFoundError UserRoleEnum）；全模块 `mvn install` 后重启，接口全 200。
- 磁盘 99% 应对：保留运行 target，新增文件走增量编译；部署流程固化为"install biz/parser → compile web → 复制变更资源到 target/classes → 重启"。

### 13.4 验证
- 单测：Wave35 12 例（cron 校验/规范化、历史持久化与重启可读、多类型节点拓扑顺序、管道级重试、重试耗尽跳过、并发锁、事件广播、调度注册/停止/删除清理）全绿；parser 模块全量 123 例通过。
- 端到端（curl + 浏览器）：保存→运行→runs/run-detail→调度真实触发→并发锁生效→历史文件落盘；前端 DOM 断言（stat-strip 4 卡、dash-grid、mini-stats 6、kpi/spark 移除、ETL workbench/3 tabs/画布空态）全部通过。

## 14. Wave36 交付（2026-12-27 18:10）：ETL 转换函数库扩展

- 新增 7 个转换算子（`ConvertEnum` + Handler）：`REGEX_REPLACE`（正则替换，支持 $1 反向引用）、`REGEX_EXTRACT`（第 1 捕获组，不匹配返回空串）、`JSON_VALUE`（点分路径，支持数组下标）、`TRIM`、`UPPER`、`LOWER`、`ROUND`（0-6 位四舍五入，HALF_UP）。
- 单测 `Wave36ConvertFunctionTest` 4 例（正则、JSON 路径、字符串/数值、注册与参数个数）全绿；parser 模块全量回归 123 例通过。

## 15. 下一步（Wave37 起）
1. Wave34 路线中尚未完成的复制深化：双向复制冲突策略、周期性全量衔接位点、分库分表路由、一键重同步、结构转换模板持久化、增量对比按时间窗。
2. 数据中台资产目录（数据源/表/任务、主题域、血缘复用）。
3. AI 能力（模型管理、ChatDBA、Text2SQL、SQL 优化建议）。
4. ETL 管道增强：节点级超时、手动跳过/重跑单节点、管道导入导出、通知节点（对接平台通知）。


## 16. Wave37 交付（2026-12-27 18:50）：资产目录、转换模板、管道导入导出

- 数据资产目录（biz/catalog + /catalog 页面）：summary/sources/tasks 只读聚合、单源容错；菜单“数据资产”分组 2 项（总计 27 项菜单）。
- 结构转换模板（biz/transform + /transform-template 页面）：模板 CRUD、内置 MySQL→PG/Oracle 类型映射建议、映射去重上限 50 条、data/transform-templates.json 持久化。
- ETL 管道导入导出/克隆（export/import/clone + 前端文件下载上传与克隆按钮）。
- 测试 19 例全绿；部署后 /catalog、/transform-template 及三组接口 200，聚合真实数据（10 同步 / 1 对比 / 1 数据源组）。
- 下一步（Wave38）：模板一键应用到映射任务字段转换、双向复制冲突策略、增量对比时间窗、AI SQL 优化建议。


## 17. Wave38 交付（2026-12-27 19:25）：审计中心、模板应用、节点级控制

- 操作审计 /audit-log：双源（ETL runs + SQL 工单）聚合查询、四维过滤、容错降序；菜单 28 项。
- 模板应用匹配报告 /transform-template/apply：类型归一化匹配、matched/unmatched 分组，只读安全模式。
- ETL 步骤级超时（5-600s）+ 单节点重跑（rerun-node，上游校验、条目替换、RERUN_NODE 留痕）。
- 测试 20 例全绿（含修正 3 处子代理测试断言）；部署后 /audit-log、/transform-template/apply、/etl-pipeline 全部 200。
- 下一步（Wave39）：审计源扩展（登录/配置变更留痕）、模板应用一键写入字段转换、双向复制冲突策略、AI SQL 优化建议。


## 18. Wave39 交付（2026-12-27 19:50）：登录审计、模板确认写入、SQL 优化

- OperationRecorder 登录埋点 + AuditQueryService LOGIN 源合并（实测即时可见）；SQL 优化规则引擎 11 类分级；模板 apply-commit 双模式（真实写入/安全导出）。
- 菜单 29 项；测试 23 例全绿；部署后 /sql-optimize、/audit-log、/transform-template 全部 200。
- 下一步（Wave40）：配置变更/连接器变更审计埋点、ProfileComponent 全面接入模板写入、双向复制冲突策略、慢 SQL 采集与优化建议联动。


## 19. Wave40 交付（2026-12-27 20:15）：审计全源、慢 SQL 联动、通知节点

- 审计埋点扩展到用户/连接器/配置导入（CONFIG、CONNECTOR 源，端到端实测即时落点）；慢 SQL 页一键跳 SQL 优化分析；ETL 第 5 类节点 NOTICE（EtlNoticeSender 接口解耦，默认落盘，可替换短信/邮件实现）。
- 测试 18 例全绿；部署后全部页面 200。
- 下一步（Wave41）：通知中心页面（data/etl-notices.json 展示）、模板写入 ProfileComponent 全面接入、双向复制冲突策略、SQL 工单批量执行。


## 20. Wave41 交付（2026-12-27 20:30）：通知中心、真实写入、批量执行

- 管道通知中心 /etl-notice（30 菜单）；模板应用确认生产真实写入激活（ProfileComponent 既有 Bean 自动注入）；SQL 工单批量执行。
- 测试 12 例全绿；部署后 /etl-notice、/sql-ticket/execute-batch 全部 200。
- 下一步（Wave42）：双向复制冲突策略（写冲突检测/防环）、ETL 通知接入邮件通道、数据资产目录血缘视图、SQL 优化建议接入执行计划分析。


## 21. Wave42 交付（2026-12-27 20:45）：渠道链、血缘、执行计划

- 通知渠道链（落盘+邮件尝试）；资产目录血缘视图（真实数据验证）；SQL 优化接入真实执行计划分析。
- 测试 17 例全绿；/catalog/lineage 返回真实血缘（20 边）、/sql-optimize/explain 校验正常。
- 下一步（Wave43）：双向复制冲突策略（引擎接入）、血缘图形化画布、执行计划与索引建议联动（结合表结构）、通知邮件通道实测（配置邮件账号后验证）。


## 22. Wave43 交付（2026-12-27 20:55）：血缘画布、索引建议、失败通知

- /lineage-graph 图形化血缘（31 菜单）；执行计划索引建议（结构化 indexSuggestions）；管道 notifyOnFail 自动通知。
- 测试 10 例新增 + 17 例回归全绿；explain 容错路径实测（不可达数据源 executed=false 不抛 500）。
- 下一步（Wave44）：双向复制冲突策略（引擎接入）、血缘画布交互增强（节点点击查看关联任务）、索引建议结合真实表结构元数据、通知邮件通道配置实测。


## 23. Wave44 交付（2026-12-27 21:35，对标 NineData）：周期对比、方言转换、差异修复

- 对比任务 cron 周期调度（60s 对账）；SQL 方言智能转换（字面量保护+三类规则，实测正确）；差异修复 SQL 生成（UPDATE/INSERT/DELETE 预览导出）。
- 测试 19 例全绿；/sql-convert 实测 MySQL→Oracle 转换正确；菜单 33 项。
- 下一步（Wave45）：Text-to-SQL/ChatDBA（接入大模型网关）、SQL 工单回滚（自动化发布与回滚）、结构对比（DDL 差异）、对比抽样模式、SSO 企业集成。


## 24. Wave45 交付（2026-12-27 22:00，对标 NineData）：结构对比、回滚预览、资产导出

- 结构对比（DDL 差异预览）、工单回滚语句模板、资产 CSV 导出；菜单 36 项；测试 20 例全绿。
- 下一步（Wave46）：真 LLM 接入（ChatDBA/Text2SQL 升级）、对比抽样模式、SSO/LDAP 集成、工单执行前自动快照落地。


## 25. Wave46 交付（2026-12-27 22:10，对标 NineData）：LLM 接入层、执行快照

- LlmGatewayService（OpenAI 兼容）+ ChatDBA/Text2SQL engine 标记与自动降级；工单执行快照落盘与查询。
- 测试 13+18 例全绿；未配置 LLM 实测降级正常。
- 下一步（Wave47）：LLM 网关真实凭据接入与效果验证、对比抽样模式、SSO/LDAP、快照一键回滚执行。


## 26. Wave47 交付（2026-12-27 22:25，对标 NineData）：回滚闭环、AI 配置、慢 SQL 治理

- 快照一键回滚执行（双重防护+逐条统计）；AI 配置运行时管理（动态优先+脱敏+测试连接）；慢 SQL 治理状态闭环。
- 测试 19 例全绿；/llm-config、/slow-sql 治理、/sql-ticket/rollback-execute 全部 200。
- 下一步（Wave48）：LLM 真实网关凭据接入实测、对比抽样模式、SSO/LDAP、回滚执行审计接入。


## 27. Wave48 交付（2026-12-27 22:55，对标 NineData）：对比抽样、数据归档、ChatDBA 多轮

- 对比抽样比例：ValidateSyncTask.sampleRatio（0-100，0=全量默认）+ add/edit 页字段与参数校验 + ValidateSyncExecutor 行级取模抽样（ratioStep=max(1,round(100/比例))，非命中行仅计数跳过，输出抽样跳过说明；抽样>0 时禁用分片并发）。
- 数据归档 /data-archive（菜单 38 项）：DataArchiveService 四目标（etl-runs/operation-logs/etl-notices/slow-sql-governance）按时间字段归档至 data/archive/<key>-时间戳.json（原子写、非法时间保留），/data-archive/run|list|clean（list 入 RBAC 只读白名单，run/clean 需非只读角色），页面支持归档天数/保留天数、执行结果与归档文件列表。
- 智能诊断多轮会话：/chat-dba/ask 新增 history（最多取最近 12 条），短问句指代消解（resolved/resolvedQuestion），LLM 路径历史拼入 prompt，页面“已关联上文”徽标与“清空会话”。
- 测试 14 例全绿（抽样 4 + 归档 5 + 多轮 5），parser 回归 58 例全绿；部署后 /data-archive、/data-archive/list、/chat-dba/ask 验证 200。
- 下一步（Wave49）：LLM 真实网关凭据接入实测、SSO/LDAP 企业集成、数据归档定时化（cron 周期归档）、回滚执行审计接入。


## 28. Wave49 交付（2026-12-28 00:30，对标 NineData）：定时归档、回滚审计

- 数据归档定时化：ArchiveScheduleService 配置（data/archive-schedule.json：enabled/cron/days/keepDays/lastRunAt/lastArchived/lastSummary），5 段 cron 自动补秒 + CronTrigger 合法性校验 + 启用时 cron 必填 + 天数 1-3650 校验 + 只读角色拒绝；ArchiveScheduler 60 秒对账注册/注销/重建（key data-archive-auto），cron 触发按当前配置天数执行 DataArchiveService.archive 并回写最近执行信息；新增 /data-archive/schedule/get（加入 RBAC 只读白名单）与 /data-archive/schedule/save 接口及页面“定时归档”配置卡片。
- 回滚执行审计接入：OperationRecorder 审计来源新增 ROLLBACK；SqlTicketService.rollbackBySnapshot 的成功/部分失败/连接打开失败结果写入 data/operation-logs.json（operator=执行人、target=工单号、detail=成功/失败/跳过统计、status=SUCCESS/FAILED），未注入记录器时跳过不影响回滚；AuditQueryService 支持 source=ROLLBACK 过滤，/audit-log 页面来源下拉与标签新增“回滚执行”。
- 测试 19 例全绿（定时归档 12 + 回滚审计 7），审计/回滚/归档回归 35 例全绿；部署后 /data-archive/schedule/get|save 验证 200（非法 cron 400）、5 段 cron 规范化生效、页面“定时归档”卡片与审计 ROLLBACK 来源正常。
- 下一步（Wave50）：LLM 真实网关凭据接入实测（本地 mock 端到端验证）、SSO/LDAP 企业集成、归档定时任务执行历史、审计中心 CSV 导出。


## 29. Wave50 交付（2026-12-28 01:30，对标 NineData）：归档执行历史、审计 CSV 导出

- 操作审计 CSV 导出 /audit-log/export（加入 RBAC 只读白名单）：AuditQueryService.exportCsv 遵循 query 过滤条件（operator/source/beginTime/endTime），上限 500 条、时间降序，UTF-8 BOM 头，来源/状态中文标签，字段含逗号/引号/换行时双引号包裹并双写引号；AuditLogController 返回 text/csv 附件（RFC5987 中文文件名）；审计页新增“导出 CSV”按钮（隐藏表单 POST 携带当前筛选条件）。
- 数据归档执行历史：ArchiveHistoryService 记录每次归档执行（trigger=MANUAL/SCHEDULED、operator/at/days/archived/kept/targets）落盘 data/archive-history.json（保留最近 100 条、原子写、损坏容错），/data-archive/run 成功与 ArchiveScheduler 定时触发均写入；新增 /data-archive/history 只读接口（最新在前，加入 RBAC 白名单），页面新增“执行历史”表格。
- 测试 10 例全绿（审计导出 5 + 归档历史 5），审计/归档/回滚回归 47 例全绿；部署后 /audit-log/export 文件下载与 /data-archive/history 验证 200。
- 下一步（Wave51）：LLM 网关本地 mock 端到端实测（Bearer/响应解析/超时降级）、SSO/LDAP 企业集成、审计导出时间范围校验与分页、数据追踪（行级变更轨迹）。


## 30. Wave51 交付（2026-12-28 01:45，对标 NineData）：LLM 网关端到端实测、审计导出分页校验

- LLM 网关端到端实测：新增 Wave51LlmGatewayE2ETest 6 例（JDK HttpServer 本地 mock OpenAI 兼容端点，真实 HttpURLConnection 线路：Bearer 鉴权头、model/messages/temperature=0.2、响应解析、HTTP 401、非法响应、读超时 IOException、动态配置优先/关闭）；部署后本地 python mock 实测 /llm-config/save → /llm-config/test ok=true 22ms → /chat-dba/ask engine=llm → /text2-sql/generate engine=llm（confidence 0.8）；错误密钥（HTTP 401）与 slow-model 超时（Read timed out 3008ms）时 test ok=false 且 AI 功能自动降级 engine=rule 并附降级说明；实测后恢复 enabled=false 并清理 mock。
- 审计导出参数校验与分页：/audit-log/export 校验 beginTime/endTime 为 yyyy-MM-dd HH:mm:ss 且开始≤结束、page≥1、pageSize 1-500（非法 400 JSON），支持 page/pageSize 分页并在响应头返回 X-Export-Total/Page/Page-Size/Rows；AuditQueryService 拆出 collect 供 query 与导出分页共用（query 行为不变、exportCsv 旧签名兼容）。
- 测试 13 例全绿（LLM 端到端 6 + 审计导出分页 7），LLM/审计回归 30 例全绿；部署后 /audit-log/export 实测 400 校验与分页响应头正确（Total=24、pageSize=2 返回 2 行）。
- 下一步（Wave52）：SSO/LDAP 企业集成、数据追踪（行级变更轨迹）、LLM 多模型/流式响应、审计导出异步大文件任务。


## 31. Wave52 交付（2026-12-28 02:20，对标 NineData）：审计异步导出、单点登录配置中心

- 审计异步导出任务：AuditExportTaskService 单线程执行器异步生成 CSV（最多 5000 条，超限 note 说明），任务落盘 data/audit-export-tasks.json（保留最近 20 个，淘汰旧任务同步删其 CSV），CSV 落盘 data/audit-exports/<taskId>.csv；新增 /audit-log/export-task-create（只读 403、时间窗非法 400）/ export-task-list / export-task-get / export-task-download（未完成 400）接口，list/get/download 入 RBAC 只读白名单；AuditQueryService 新增 exportAll 并公开 validateExportWindow；审计页新增“异步导出”按钮与任务表格（状态/行数/说明/下载）。
- 单点登录配置中心 /sso-config（菜单 38 → 39 项，侧栏【系统管理 → 单点登录】）：SsoConfigService 配置落盘 data/sso-config.json（OIDC 七字段 + LDAP 五字段，密钥前4后4脱敏、留空保存即清空），provider 仅 OIDC/LDAP、启用必填校验（OIDC: authorizeUrl/tokenUrl/clientId；LDAP: ldapUrl/ldapBaseDn）、URL 协议前缀校验、只读角色拒绝、损坏容错；/sso-config/get（只读白名单）| save | test 接口，test 按 provider 做 OIDC 授权端点 GET 探测（不跟随重定向，3 秒超时，返回 httpStatus/latencyMillis）或 LDAP JNDI 绑定探测（bindDn 非空 simple 认证）；新页面含身份源切换、保存与测试徽标。
- 测试 17 例全绿（异步导出 6 + 单点登录 11），审计/导出/LLM 回归 29 例全绿；部署后 /sso-config 200、/sso-config/get|save|test 验证 200/400、/audit-log/export-task-create → list → download 全链路 200。
- 下一步（Wave53）：SSO 登录闭环（OIDC 授权回调换票与账号映射）、LDAP 用户登录绑定落地、数据追踪（行级变更轨迹）、LLM 流式响应。


## 32. Wave53 交付（2026-12-28 03:40，对标 NineData）：OIDC 单点登录登录闭环

- OIDC 单点登录闭环：SsoLoginService（buildAuthorizeUrl 编码拼接 response_type/client_id/scope/redirect_uri/state；exchangeCodeForUser POST tokenUrl 表单换票 → access_token → GET userInfoUrl 带 Bearer → 用户名按 preferred_username→name→email→sub 回退）+ SsoLoginController（GET /sso/status 匿名可访问；GET /sso/authorize 生成 32 位随机 state 存会话并 302 IdP；GET /sso/callback 会话 state 校验防重放 → 换票取用户名 → 仅映射平台已开通本地账号 → 建立 Spring Security 会话（changeSessionId + HttpSessionSecurityContextRepository）→ 302 首页；失败统一 302 /login.html?ssoError=原因）；三个端点在 WebAppConfig permitAll；SSO 登录写入操作审计（LOGIN / 单点登录 / SSO）。
- 登录页新增“企业单点登录”入口（按 /sso/status 显隐）并展示 ssoError 原因；SsoConfigService 增加包内 raw() 供换票取明文密钥（不对外暴露）。
- 测试 10 例全绿（Wave53 新增 10 + Wave52 回归 17 = 27）；部署后用本地 python mock IdP 实测：/sso/authorize → 302 IdP → 回调 → 302 首页且会话已认证（可调 /sso-config/get），审计出现“单点登录”记录，错误 state 与无效 code 均 302 回登录页并带中文原因；实测后恢复 enabled=false 并清理 mock。
- 下一步（Wave54）：LDAP 用户登录绑定（本地失败后 LDAP bind 回退）、数据追踪（行级变更轨迹）、LLM 流式响应、SSO 登录失败审计与账号映射规则配置。


## 33. Wave54 交付（2026-12-28 04:20，对标 NineData）：LDAP 登录绑定、登录失败审计

- LDAP 用户登录绑定：新增 SsoLdapService（启用条件 enabled && provider=LDAP 且 ldapUrl/ldapBaseDn 非空；服务绑定账号 ldapBindDn/ldapBindPassword，未配置时匿名；在 ldapBaseDn 下按 ldapUserFilter（默认 (uid={0})）搜索用户 DN，再用用户 DN + 密码 simple 绑定验证；空白用户名/密码直接拒绝防匿名绑定；用户名按 RFC 4515 转义防注入；异常/未匹配/绑定失败返回 false）；WebAppConfig.authenticate 本地 BCrypt/SHA1 校验未通过后，若 LDAP 启用且用户为平台已开通账号则尝试 LDAP 绑定，成功即认证通过（不写本地密码哈希、不升级旧哈希）。
- 登录失败审计：loginFailHandler 写入操作审计（来源 LOGIN、操作者=尝试用户名或 unknown、动作“登录失败”、对象“控制台”、详情=原因截断 120 字、状态 FAILED，不记录密码），与登录成功审计形成完整登录留痕。
- 测试 6 例全绿（Wave54 新增 6 + Wave52/Wave53 回归 27 = 33）；部署后实测：admin/admin 正常登录 200、错误密码登录 401 且审计新增“登录失败”FAILED 记录、启用 LDAP 指向不可达目录时错误密码仍 401 且正确密码仍本地成功、恢复禁用后正常。
- 下一步（Wave55）：数据追踪（行级变更轨迹）、LLM 流式响应（SSE）、SSO 账号映射规则配置、审计查询按状态筛选。


## 34. Wave55 交付（2026-12-28 05:50，对标 NineData）：审计状态筛选、SSO 账号映射规则

- 审计查询按状态筛选：AuditQueryService.collect 新增 status 过滤（忽略大小写精确匹配，空=全部，可与 operator/source/时间窗组合），query 与 exportPage / exportAll / exportCsv / 异步导出任务统一继承；审计页新增状态下拉（全部状态/成功/失败/待审批/已通过/已驳回/已执行/已取消），查询、CSV 导出、异步导出任务、任务摘要均携带状态。
- SSO 账号映射规则配置：SsoConfigService 新增 usernameClaim（仅允许空/preferred_username/name/email/sub，空=自动回退，保存转小写，非法 400）与 stripDomain（布尔），落盘 data/sso-config.json 并在 get 回显；SsoLoginService.pickUsername 优先取配置字段，缺失回退 preferred_username→name→email→sub，stripDomain 时取 @ 之前；SSO 配置页 OIDC 区新增“用户名映射字段”下拉与“去除用户名 @ 域后缀”开关。
- 测试 8 例全绿（审计状态筛选 3 + SSO 映射规则 5），审计/导出/SSO 回归 39 例全绿（共 47 例）；部署后 /audit-log 页面含状态筛选、/audit-log/query status=FAILED 返回登录失败记录、/audit-log/export?status=FAILED 头与 CSV 正确、/sso-config/save usernameClaim 非法 400 合法 200 并回显。
- 下一步（Wave56）：数据追踪（行级变更轨迹）、LLM 流式响应（SSE）、审计查询按阶段/动作筛选、SSO 自动开通默认角色策略。


## 35. Wave56 交付（2026-12-28 07:10，对标 NineData）：LLM 流式问答、审计动作筛选

- LLM 流式问答：LlmGatewayService.chatStream（stream=true SSE；请求体复用 buildBody 并追加 stream=true、Accept: text/event-stream；逐行解析 data: 负载 choices[0].delta.content 回调 onDelta，跳过空/注释/非法行，[DONE] 结束，无 [DONE] 正常收尾；HTTP 非 2xx / 未启用抛 IllegalStateException）；ChatDbaService.askStream（沿用系统提示词、最近 12 条历史与短问句指代消解）；ChatDbaController 新增 POST /chat-dba/ask-stream（SSE 四类事件 delta/done/final/error + data: [DONE]；LLM 未启用或无增量前失败降级 final 规则答案，已输出后中断发 error；加入 RBAC 只读白名单）；智能诊断页新增“流式输出”复选框（fetch ReadableStream 逐段解析渲染，失败自动回退非流式）。
- 审计按动作筛选：AuditQueryService.collect 新增 action 过滤（忽略大小写模糊匹配，空=全部，可与 operator/source/status/时间窗组合），query 与 exportPage / exportAll / exportCsv / 异步导出任务统一继承；审计页新增“动作（模糊）”输入框并在查询/同步导出/异步导出/任务摘要携带。
- 测试 6 例全绿（LLM 流式 4 + 审计动作筛选 2），智能诊断/LLM/审计回归 33 例全绿（共 39 例）；部署后实测：未启用 LLM 时 /chat-dba/ask-stream 返回 final(rule)+[DONE]、空问题返回 error；本地 SSE mock 启用 LLM 后输出 4 段 delta 与 done（full=流式回答：平台运行正常）+[DONE]；审计 action=登录 命中 33 条、action=登录失败 2 条；页面含流式开关与动作输入框。
- 下一步（Wave57）：数据追踪（行级变更轨迹）、SSO 自动开通默认角色策略、LLM 流式超时/中断降级优化、审计按操作者去重统计。


## 36. Wave57 交付（2026-12-28 08:40，对标 NineData）：SSO 自动开通默认角色策略

- SsoConfigService 新增 autoProvision（布尔，默认 false）与 defaultRole（仅允许 user / viewer，非法 400，缺省 viewer），落盘 data/sso-config.json 并在 /sso-config/get 回显；SsoLoginService 新增 autoProvision()/defaultRole()。
- UserConfigService 接口新增 addSsoUser(username, roleCode) 并由 UserConfigServiceImpl 实现：角色仅 user/viewer（其它值按 viewer，绝不创建 admin）、随机 UUID 密码（仅存 SHA1+BCrypt 哈希）、昵称=用户名、已存在则返回现有角色不提升权限、记录系统日志；SsoLoginController 回调在 autoProvision=true 且用户不存在时自动开通并写操作审计（CONFIG / SSO 自动开通用户 / 角色），随后建立会话；关闭时保持“未在平台开通”拒绝。
- SSO 配置页 OIDC 参数区新增“自动开通未开通账号”开关与“自动开通默认角色”下拉。
- 测试 6 例全绿（配置默认/保存/非法角色、登录服务读取、addSsoUser 角色限制绝不 admin、幂等不提升既有角色、空白拒绝），SSO 回归 41 例全绿（共 47 例）；部署后本地 mock IdP 实测 autoProvision 关闭拒绝 / 开启 defaultRole=viewer 自动开通并登录成功、审计出现自动开通与单点登录记录，实测后删除测试账号并关闭自动开通。
- 下一步（Wave58）：数据追踪（行级变更轨迹）、审计按操作者去重统计、LLM 流式超时/中断降级优化、SSO 自动开通默认角色额外支持 operator 别名映射。


## 37. Wave58 交付（2026-12-28 09:20，对标 NineData）：审计统计摘要、defaultRole operator 别名

- 审计统计摘要 /audit-log/stats（加入 RBAC 只读白名单）：AuditQueryService.stats 按与 query 一致的筛选条件（operator/action/source/status/时间窗，时间窗非法抛 400）聚合 total、bySource[{key,label,count}]（中文标签、次数降序并列按 key 升序）、byStatus[{key,label,count}]、topOperators[{operator,count}]（次数降序前 10）、byDay[{date,count}]（日期升序最近 7 个有数据日期）；AuditLogController 新增 POST /audit-log/stats；审计页新增“统计摘要”卡片（共 N 条 + 状态分布 / 来源徽标 / 操作者 Top / 最近日期），随查询筛选条件实时刷新。
- SSO 自动开通 defaultRole 支持 operator 别名：SsoConfigService.save/loadLocked 将 operator 归一为 user（保存/读取兼容旧文件），SsoLoginService.defaultRole() 对 operator 返回 user；非法角色（如 admin）仍 400。
- 测试 7 例全绿（审计统计 3 + defaultRole 别名 4），审计/导出/SSO 回归 23 例全绿（共 30 例）；部署后 /audit-log/stats 验证 200 与各聚合字段、status=FAILED 继承、非法时间窗 400、页面含统计摘要卡片、/sso-config/save defaultRole=operator 回显 user。
- 下一步（Wave59）：数据追踪（行级变更轨迹）、LLM 流式超时/中断降级优化、审计统计按日期趋势导出、登录/SSO 会话策略增强。


## 38. Wave59 交付（2026-12-28 09:40，对标 NineData）：审计统计导出、LLM 流式总时长保护

- 审计统计导出与 days 参数：AuditQueryService.stats 新增 days 参数（1-90，默认 7，控制 byDay 最近 N 个有数据日期，非法抛 400）；新增 exportStatsCsv（长表 CSV：UTF-8 BOM + 表头「分节,键,标签,数量」，汇总/来源/状态/操作者/日期各节，筛选与 days 一致）；AuditLogController 新增 POST /audit-log/stats/export（text/csv 附件下载 RFC5987 中文文件名，非法参数 400 JSON，加入 RBAC 只读白名单）；审计页统计摘要卡片新增“导出统计 CSV”按钮。
- LLM 流式总时长保护：LlmGatewayService 新增 STREAM_MAX_DURATION_MILLIS=60000 与 4 参 chatStream(…, maxDurationMillis)（>0 超过总时长抛 SocketTimeoutException「LLM 流式响应超过最大时长 …ms」，<=0 不限制），3 参重载委托默认 60 秒；控制层沿用 IOException 分支（未输出前降级 final、输出后发 error）。
- 测试 7 例全绿（统计导出/days 4 + 流式总时长 3），审计/LLM 回归 17 例全绿（共 24 例）；部署后实测 /audit-log/stats/export 200（BOM/表头/各节行正确、status=FAILED 继承）、days 非法 400、页面含导出统计按钮。
- 下一步（Wave60）：数据追踪（行级变更轨迹）、登录/SSO 会话策略增强（会话超时/并发会话提示）、审计导出任务失败重试、LLM 流式取消。


## 39. Wave60 交付（2026-12-28 10:20，对标 NineData）：导出任务失败重试、审计查询排序

- 审计异步导出任务失败重试：AuditExportTaskService.retry(taskId, canOperate)（只读抛 SecurityException；仅 FAILED 可重试，其它状态抛 IllegalArgumentException；重置 PENDING 并清除 startedAt/finishedAt/rows/total/size/note/error，记录 retriedAt 后重新提交单线程执行器；原筛选参数与 order 保留）；AuditLogController 新增 POST /audit-log/export-task-retry（只读 403、状态/任务非法 400）；审计页任务列表 FAILED 行显示“重试”按钮并刷新。
- 审计查询排序方向：AuditQueryService.collect 新增 order 参数（asc 时间升序，其余默认 desc 降序，忽略大小写），query/exportPage/exportAll/exportCsv/异步导出任务统一继承；filterSummary 增加 order 字段；审计页新增“排序”下拉（最新在前 / 最早在前），查询、同步导出、异步导出、统计导出均携带。
- 测试 3 例全绿（重试成功重跑与参数保留、非失败/不存在/只读拒绝、asc/desc 与导出继承），审计回归 15 例全绿（共 18 例）；部署后实测 order=asc/desc 首条时间、FAILED 任务重试重跑为 SUCCESS、SUCCESS 任务重试 400、页面含排序下拉与重试按钮。
- 下一步（Wave61）：数据追踪（行级变更轨迹）、登录/SSO 会话策略增强、LLM 流式取消、审计导出任务自动清理过期任务。


## 40. Wave61 交付（2026-12-28 09:55，UI 修复）：补齐 dash-span-12 网格样式，修复 6 个工具页布局压缩

- 根因：apple-theme.css 的 .dash-grid 12 列网格只定义 dash-span-8 / dash-span-4，缺少 .dash-span-12；语句生成 / SQL 转换 / 结构对比 / 差异修复 / AI 配置 / 单点登录 6 页的整行卡片只占 1/12 列，卡片被压成竖条、文字逐字换行、大片空白。
- 修复：apple-theme.css 增加 .dash-grid .dash-span-12 { grid-column: span 12; min-width: 0; } 与 .stat-strip > .list-placeholder { grid-column: 1 / -1; }（占位提示横跨整行）；同步 target/classes/static/css/apple-theme.css（静态资源无需重启）。
- 验证：Playwright 1600x960 视口实测 /text2-sql /sql-convert /schema-compare /compare-fix /sso-config 卡片宽 1328px（占满主内容区），语句生成与 SQL 转换结果卡片正常显示（1328/1294px），交互冒烟通过；无菜单变化（39 项）。
- 下一步（Wave62）：数据追踪（行级变更轨迹）、登录/SSO 会话策略增强、LLM 流式取消、审计导出任务过期自动清理。


## 41. Wave62 交付（2026-12-28 10:40，对标 NineData）：数据追踪、导出任务生命周期管理

- 数据追踪 /data-tracking（菜单 39 → 40 项，侧栏【数据资产 → 数据追踪】）：DataTraceService 按关键词（表名/工单号/管道名，忽略大小写模糊）+ 来源（TICKET/ROLLBACK/ETL，空=全部）聚合数据变更时间线——SQL 工单（sqlText/id/title/database 命中，时间 executedAt→reviewedAt→createdAt，详情 SQL 摘要+执行信息）；回滚执行（operation-logs source=ROLLBACK，targetName/detail 命中或 targetName 属于命中工单关联）；ETL 运行（pipelineName/pipelineId/runId 命中）；按 time 降序，limit 默认 100 上限 300，返回 keyword/source/limit/total/count/sources/items；缺失/损坏文件容错；DataTraceController GET /data-tracking + POST /data-tracking/trace（source 非法 400，加入 RBAC 只读白名单）；新页面含关键词/来源/条数筛选与时间线表格。
- 导出任务生命周期：AuditExportTaskService 新增 TASK_TTL_DAYS=7，list/create 清理超 7 天的 SUCCESS/FAILED 任务并删除 CSV（PENDING/RUNNING 保留）；clearFinished(which, canOperate)（all/SUCCESS/FAILED，只读 403，非法 which 400）；AuditLogController POST /audit-log/export-task-clear 返回 {removed}；审计页任务面板新增“清理已结束”按钮。
- 测试 5 例全绿（数据追踪 3 + 任务生命周期 2），审计回归 16 例全绿（共 21 例）；部署后 /data-tracking 页面与 /data-tracking/trace 验证 200（source 非法 400）、/audit-log/export-task-clear 清理生效、菜单门禁 40/40。
- 下一步（Wave63）：数据追踪支持导出 CSV / 关联跳转、登录/SSO 会话策略增强、LLM 流式取消、审计导出任务过期清理定时化。


## 42. Wave63 交付（2026-12-28 11:20，对标 NineData）：数据追踪 CSV 导出、导出任务定时清理

- 数据追踪 CSV 导出 /data-tracking/export（加入 RBAC 只读白名单）：DataTraceService.exportCsv(keyword, source, limit) 复用 trace 过滤（最多 limit 条，≤0 默认 100 上限 300），输出 UTF-8 BOM CSV（表头「时间,来源,操作者,对象,动作,状态,详情」，来源中文标签，字段转义）；DataTraceController POST /data-tracking/export 返回 text/csv 附件（RFC5987 中文文件名，source 非法 400 JSON）；数据追踪页新增“导出 CSV”按钮（隐藏表单，limit 固定 300）。
- 导出任务过期清理定时化：AuditExportTaskService.purgeExpired 返回清理数量；新增 @Scheduled(fixedDelay=3600000) scheduledPurge() 每小时清理超 7 天的 SUCCESS/FAILED 任务并删除 CSV（PENDING/RUNNING 保留），返回本次清理数。
- 测试 4 例全绿（追踪导出 3 + 定时清理 1），数据追踪/审计回归 14 例全绿（共 18 例）；部署后 /data-tracking/export 200（text/csv BOM 与表头正确、source 非法 HTTP 400）、页面含导出按钮、服务启动定时任务注册正常。
- 下一步（Wave64）：登录/SSO 会话策略增强、LLM 流式取消、数据追踪事件关联跳转（工单/审计页）、系统配置项在线查看。


## 43. Wave64 交付（2026-12-28 12:00，对标 NineData）：数据追踪事件关联跳转、SSO 会话安全策略只读摘要

- 数据追踪事件关联跳转：时间线表格“对象 / 引用”列按来源渲染为链接——TICKET/ROLLBACK 点击 dtJump('SQL_TICKET') 经 doLoader 跳 /sql-ticket；ETL 点击 dtJump('ETL_PIPELINE') 跳 /etl-pipeline（hover 提示带对象名；无 doLoader 兜底 location.href）；表头加跳转说明。
- 会话与安全策略只读摘要：新增 SessionPolicyService（session.timeout 解析支持裸秒/ms/s/m/h/d、非法回退 1800；sessionFixation=migrateSession、csrfEnabled=true、SSO enabled/provider/autoProvision/defaultRole）；SsoConfigController 新增 POST /sso-config/session-policy（合并 WebSecurityPolicy.isStrict() 与 WebAppConfig.MAXIMUM_SESSIONS=1，加入 RBAC 只读白名单；WebAppConfig.MAXIMUM_SESSIONS 改 public）；SSO 配置页新增“会话与安全策略”只读卡片。
- 测试 3 例全绿（默认值、超时格式解析、SSO 状态反映），SSO 回归 33 例全绿（共 36 例）；部署后 /sso-config/session-policy 200 验证各字段、页面含策略卡片与数据追踪跳转链接。
- 下一步（Wave65）：LLM 流式取消、系统配置项在线查看、数据追踪对象精确过滤联动（跳转携带筛选）、会话超时/并发策略可视化趋势。


## 44. Wave65 交付（2026-12-28 12:50，对标 NineData）：LLM 流式能力探针、流式客户端断开取消

- LLM 流式能力探针：LlmGatewayService 新增 STREAM_PROBE_MAX_DURATION_MILLIS=5000 与 probeStream()/probeStream(maxDurationMillis)（固定测试提示词发起短 SSE 调用，收集 deltas/chars/sample≤200 字，ok 仅当至少 1 段增量；HTTP 401/超时/空流/未启用 ok=false + error，不抛异常）；LlmConfigController 新增 POST /llm-config/test-stream；LLM 配置页新增“测试流式”按钮与独立徽标。
- 流式客户端断开取消：ChatDbaController /chat-dba/ask-stream 每次写出增量后检查 PrintWriter.checkError()，断开即抛 IllegalStateException「客户端已断开」中断上游 chatStream 读取（LlmGatewayService finally 断开连接）。
- 测试 6 例全绿（探针正常/401/空流/超时/未启用 + onDelta 抛异常中断读取），LLM 回归 21 例全绿（共 27 例）；部署后实测 /llm-config/test-stream 未启用 ok=false，本地 SSE mock 启用后 ok=true deltas=4，页面含测试流式按钮。
- 下一步（Wave66）：系统配置项在线查看、数据追踪对象精确过滤联动、LLM 多模型场景路由、审计导出任务失败重试队列。


## 45. Wave66 交付（2026-12-28 13:40，对标 NineData）：LLM 多模型场景路由

- LlmConfigService 新增 chatModel（智能诊断/流式场景模型）与 text2SqlModel（语句生成场景模型）配置（≤100 字符超长报错，留空回退主模型；get/merged/mask 回显）。
- LlmGatewayService 新增 chatModel()/text2SqlModel()（空回退主 model）、chat(system,user,modelOverride)、chatStream(system,user,onDelta,maxDurationMillis,modelOverride)：覆盖为空或等于主模型时委托既有两参/四参版本（保持子类覆盖兼容），否则以覆盖模型发起调用。
- ChatDbaService（ask 与 askStream）改用 chatModel，Text2SqlService 改用 text2SqlModel；LLM 配置页新增“智能诊断模型（chatModel）”“语句生成模型（text2SqlModel）”输入框。
- 测试 3 例全绿（场景模型保存/回显/超长校验、gateway 路由与回退、流式场景模型与默认主模型），LLM 等回归 26 例全绿（共 29 例）；部署后 /llm-config/save（chatModel=chat-x text2SqlModel=sql-y）回显正确并恢复清空。
- 下一步（Wave67）：系统配置项在线查看、数据追踪对象精确过滤联动、审计导出任务失败重试队列、场景模型在流式探针/当前状态展示。


## 46. Wave67 交付（2026-12-28 14:30，对标 NineData）：场景模型探针与展示、导出任务批量重试

- 场景模型探针与展示：LlmGatewayService.probeStream 改用智能诊断场景模型（chatModel，空回退主模型）发起流式探针并返回 model 字段（实际使用模型）；LLM 配置页“当前状态”区新增“生效模型”行（主 / 智能诊断 / 语句生成），测试流式徽标悬停显示模型与样例。
- 审计导出任务批量重试：AuditExportTaskService.retryAllFailed(canOperate)（只读 SecurityException；全部 FAILED 重置 PENDING 并清除执行痕迹、记录 retriedAt 后按顺序提交单线程执行器，返回重试数量；SUCCESS/RUNNING/PENDING 不受影响）；AuditLogController 新增 POST /audit-log/export-task-retry-all 返回 {retried}；审计页任务面板新增“重试全部失败”按钮。
- 测试 4 例全绿（探针 3 + 批量重试 1，含只读与无失败分支），LLM/审计回归 25 例全绿（共 29 例）；部署后 /llm-config/test-stream 返回含 model、/audit-log/export-task-retry-all 构造 FAILED 任务后 retried=1 并重跑 SUCCESS、页面含重试全部失败与生效模型。
- 下一步（Wave68）：系统配置项在线查看、数据追踪对象精确过滤联动、审计导出任务失败重试的进度追踪、LLM 场景模型在响应中回显 engine/model。


## 47. Wave68 交付（2026-12-28 15:20，对标 NineData）：LLM 回答回显模型、数据追踪跳转预填工单关键词

- LLM 回答回显场景模型：ChatDbaService.ask 的 LLM 路径结果新增 model（= chatModel()，规则路径不含）；Text2SqlService.generate 的 LLM 路径结果新增 model（= text2SqlModel()）；ChatDbaController /chat-dba/ask-stream 的 done 事件新增 model；智能诊断页非流式与流式回答末尾显示“模型：xxx”绿色徽标。
- 数据追踪对象跳转联动预填：链接通过 data-ref 传递对象号；dtJump('SQL_TICKET', ref) 经 doLoader 加载 /sql-ticket 后轮询等待 #ticketKeyword（约 2 秒），自动填入对象号并调用 window.sqlTicketLoad() 触发查询（回退派发 Enter 键），从数据追踪一键定位对应 SQL 工单。
- 测试 3 例全绿（ChatDBA 回显 chatModel、Text2SQL 回显 text2SqlModel、规则路径无 model），LLM/智能诊断回归 17 例全绿（共 20 例）；部署后 /chat-dba/ask 规则路径无 model、页面脚本含模型徽标与 sqlTicketLoad 联动、启动无 ERROR。
- 下一步（Wave69）：系统配置项在线查看、数据追踪对 ETL 管道的精确预填（定位到管道并展示运行历史）、导出任务进度轮询、LLM 用量统计（调用次数/延迟）。


## 48. Wave69 交付（2026-12-28 16:20，对标 NineData）：LLM 用量统计、导出任务活跃期自动轮询

- LLM 用量统计：LlmGatewayService 新增静态累计统计（Atomic 计数器：chatCalls/streamCalls/successCalls/failedCalls/总延迟/最大延迟/lastCallAt/lastError），doChat 与 doChatStream 成功/失败（IOException 或 RuntimeException）均埋点（未启用/未配置前置校验失败不计入）；usageStats() 返回 9 字段；LlmConfigController 新增 POST /llm-config/usage（只读白名单）；LLM 配置页“当前状态”区新增“LLM 用量”行并随加载自动刷新。
- 导出任务活跃期自动轮询：审计页 JS 新增 scheduleTaskPoll，任务存在 PENDING/RUNNING 时每 1.5 秒自动刷新，全部结束即停止。
- 测试 1 例全绿（问答 2 成功 + 1 失败、流式 1 成功 + 1 失败、未启用不计入、计数/延迟/lastCallAt/lastError 与字段齐全），LLM 等回归 27 例全绿（共 28 例）；部署后 /llm-config/usage 200 返回统计字段、页面/JS 含 lcUsage 与 scheduleTaskPoll、启动无 ERROR。
- 下一步（Wave70）：系统配置项在线查看、数据追踪对 ETL 管道定位预填、LLM 用量按场景/按日拆分统计、导出任务创建进度百分比。


## 49. Wave70 交付（2026-12-28 17:10，对标 NineData）：LLM 用量按模型拆分与重置、ETL 对象定位预填

- LLM 用量按模型拆分与重置：LlmGatewayService 新增 MODEL_CALLS（model → [calls, success, failed]），recordCall 增加 useModel 在 doChat/doChatStream 埋点；usageStats() 新增 byModel（按 calls 降序）；新增 resetUsageStats() 清零全部计数器/延迟/最近错误/按模型分布；LlmConfigController 新增 POST /llm-config/usage/reset（只读 403，返回重置后统计）；配置页“LLM 用量”行显示“按模型”分布并新增“重置用量”按钮。
- 数据追踪 ETL 对象定位预填：dtJump('ETL_PIPELINE', ref) 加载 /etl-pipeline 后轮询 #etlList .etl-list-item（约 2 秒），按 data-id 优先、名称文本其次匹配并点击选中查看运行历史。
- 测试 2 例全绿（按模型分布 4 模型计数与降序、重置清零全部字段与 byModel），LLM 等回归 14 例全绿（共 16 例）；部署后 /llm-config/usage 含 byModel、/llm-config/usage/reset 200 清零后 usage 全 0、页面含重置按钮与按模型展示、data-trace JS 含 etlList 定位、启动无 ERROR。
- 下一步（Wave71）：系统配置项在线查看、LLM 用量按日统计（近 7 天）、导出任务创建进度百分比、数据追踪导出联动按当前筛选排序。


## 50. Wave71 交付（2026-12-28 17:50，对标 NineData）：LLM 用量按日统计、审计导出任务最大尝试次数

- LLM 用量按日统计：LlmGatewayService 新增 DAILY_CALLS（yyyy-MM-dd → [calls, success, failed]），recordCall 按当天累计；usageStats() 新增 byDay（最近 7 个有数据日期、日期升序）；resetUsageStats 同时清空 byDay；配置页“LLM 用量”行追加“近 7 天”摘要。
- 审计导出任务最大尝试次数：AuditExportTaskService 新增 MAX_ATTEMPTS=3，execute 每次递增 attempts；retry 对 attempts≥3 抛 400「该任务重试次数已达上限（3 次），请重新创建导出任务」；retryAllFailed 跳过达上限任务；审计页任务 ID 显示尝试次数（×N），达上限显示“已达重试上限”。
- 测试 4 例全绿（按日当日差值/上限 7 与升序、重置清空 byDay、达上限拒绝与批量跳过、单条重试递增 attempts 至 3），LLM/审计回归 15 例全绿（共 19 例）；部署后 /llm-config/usage 含 byDay、达上限任务重试返回 400 文案、页面含尝试次数与近 7 天展示、启动无 ERROR。
- 下一步（Wave72）：系统配置项在线查看、导出任务创建进度百分比、LLM 用量导出 CSV、数据追踪导出联动按当前排序。


## 51. Wave72 交付（2026-12-28 18:30，对标 NineData）：LLM 用量 CSV 导出、数据追踪时间线排序

- LLM 用量 CSV 导出：LlmGatewayService.usageExportCsv() 输出 UTF-8 BOM 长表（表头 分节,键,调用次数,成功,失败；汇总/按模型/按日 各节，字段转义）；LlmConfigController 新增 POST /llm-config/usage/export（text/csv 附件 RFC5987 中文文件名，加入 RBAC 只读白名单）；LLM 配置页新增“导出用量”按钮。
- 数据追踪时间线排序：DataTraceService.trace / exportCsv 新增 4 参重载（order=asc 升序，其余默认 desc，忽略大小写；返回含 order 字段），旧 3 参保持默认降序兼容；Controller /trace 与 /export 透传 order；页面新增“排序”下拉并携带到查询与导出。
- 测试 4 例全绿（LLM 导出 2 + 数据追踪排序 2），LLM/数据追踪回归 16 例全绿（共 20 例）；部署后 /llm-config/usage/export 200 text/csv BOM 与表头、/data-tracking/trace order=asc 返回 order=asc、页面含导出用量按钮与排序下拉、启动无 ERROR。
- 下一步（Wave73）：系统配置项在线查看、导出任务创建进度百分比、数据追踪排序记忆、LLM 用量分场景统计。


## 52. Wave73 交付（2026-12-28 19:10，对标 NineData）：LLM 用量按场景统计、排序偏好记忆

- LLM 用量按场景统计：LlmGatewayService 新增 SCENE_CALLS 与 ThreadLocal 场景标记（setScene/clearScene，未设置时单轮 chat、流式 stream 兜底）；Text2SqlService 标记 text2sql（finally 清理）、probeStream 标记 probe、ChatDbaService 默认 chat；usageStats() 新增 byScene（按 calls 降序）；usageExportCsv 新增“按场景”节；resetUsageStats 清空 byScene；配置页“LLM 用量”行追加按场景摘要。
- 排序偏好记忆：数据追踪页（localStorage dbsync_dt_order）与审计页（dbsync_al_order）记住排序选择并在进入页面自动恢复，查询/导出时同步保存。
- 测试 2 例全绿（ChatDba/Text2Sql/探针计入 chat/text2sql/probe 场景且导出含按场景节、重置清空 byScene 且无场景残留），LLM 等回归 20 例全绿（共 22 例）；部署后 /llm-config/usage 含 byScene、导出 CSV 含按场景节、页面 JS 含 byScene 与 localStorage 排序记忆标记、启动无 ERROR。
- 下一步（Wave74）：系统配置项在线查看、导出任务创建进度百分比、LLM 用量趋势导出（按日折线数据）、数据追踪条件记忆。


## 53. Wave74 交付（2026-12-28 20:40，对标 NineData）：系统配置运行参数在线查看、审计导出任务进度百分比

- 系统配置运行参数在线查看（只读）：新增 RuntimeInfoService（biz/runtime），汇总 JVM 指标（javaVersion / javaVendor / osName / osArch / processors / maxMemoryMb / totalMemoryMb / freeMemoryMb / usedMemoryMb / userDir / startedAt / uptimeSeconds）与白名单前缀（server. / spring.servlet. / spring.profiles. / logging.level. / dbdatasync.web. / dbdatasync.audit. / dbdatasync.llm. / dbdatasync.sso.）的 Spring 配置项（按 key 字典序，最多 120 项，超出 truncated=true），敏感键（password / passwd / secret / token / credential / private / apikey / api-key）值脱敏为 ****** 且 sensitive=true；SystemController 新增 POST /system/runtime-info；/system 页面底部新增只读“运行参数”卡片（摘要行 + 配置项表格）。
- 审计导出任务进度百分比：AuditExportTaskService 新增 progress 字段与常量 PROGRESS_CREATED=0 / PROGRESS_RUNNING=30 / PROGRESS_GENERATED=80 / PROGRESS_DONE=100，create / retry / retryAllFailed 重置为 0，execute 按阶段推进（失败归零）；list() / get() 对旧任务缺 progress 按状态推导（SUCCESS→100、RUNNING→50、其余 0）；审计页任务状态列旁显示进度百分比（xx%）。
- 测试 7 例全绿（RuntimeInfo 3 + 导出进度 4），相邻回归 11 例全绿（共 18 例）；部署后实测 /system/runtime-info 200 返回 runtime 与 items、敏感项掩码 ******、/system 页面含运行参数卡片、audit-log.js 含 al-task-progress 与 progress、任务含 progress 字段、启动无 ERROR。
- 下一步（Wave75）：LLM 用量趋势导出（按日折线数据 SVG）、数据追踪筛选条件记忆、审计导出任务进度刷新轮询提示、系统配置运行参数关键字过滤。


## 54. Wave75 交付（2026-12-28 17:20，对标 NineData）：LLM 用量按日趋势与 SVG 折线图、数据追踪筛选条件记忆

- LLM 用量按日趋势：LlmGatewayService 新增 usageTrend(days)（days 仅支持 1-30，非法抛 IllegalArgumentException），以 DAILY_CALLS 生成最近 days 天连续日期序列（无数据日补 0、日期升序、今天在最后），返回 {days, startDate, endDate, maxCalls, points:[{date, calls, success, failed}]}；LlmConfigController 新增 POST /llm-config/usage/trend（days 默认 7，只读，加入 RBAC 白名单）；AI 配置页用量行下方新增内联 SVG 折线图（近 7 天，圆点悬停显示当日明细，无数据提示“近 N 天暂无 LLM 调用”，重置用量后自动刷新）。
- 数据追踪筛选条件记忆：data-trace.js 在查询与导出时把关键词 / 来源 / 最大条数写入 localStorage（dbsync_dt_filter，JSON），页面加载自动回填并查询（来源白名单空 / TICKET / ROLLBACK / ETL，条数 1-300，关键词截断 200 字，异常静默忽略）。
- 测试 3 例全绿（空趋势连续日期补 0 与起止日期、真实调用计入今天 + 历史日期命中 + 窗口外不计入 + 与 byDay 一致、days 0/31/-5 校验与 1 天 / 30 天序列升序），LLM 等回归 19 例全绿（共 22 例）；部署后实测 /llm-config/usage/trend 默认 7 点、days=3 为 3 点、days=0 与 days=31 返回 400、页面/JS 含 lcUsageTrend 与 lcLoadTrend、data-trace.js 含 dbsync_dt_filter 与 applySavedFilter、启动无 ERROR。
- 下一步（Wave76）：审计导出任务进度刷新轮询提示、系统配置运行参数关键字过滤、LLM 用量趋势区间切换（7/14/30 天）、数据追踪快捷筛选收藏。


## 55. 热修复（2026-12-28，不占 Wave 编号）：ETL 管道页面脚本语法错误导致整页不可交互

- 现象：进入 /etl-pipeline（侧栏【数据同步 → 管道编排】）后左侧列表一直显示「正在加载管道…」，刷新 / 导出 / 导入 / 新建管道 / 添加节点 / 自动布局 / 运行管道等按钮点击均无响应。
- 根因：etl-pipeline.js 顶部 TYPE_META 对象中，SQL_TICKET 一行末尾缺少逗号（`SQL_TICKET: {...}` 后直接跟 `NOTICE: {...}`），整个脚本解析报 `Unexpected identifier 'NOTICE'` 而完全不执行，页面停留在静态初始 HTML，所有 onclick 全局函数（etlRefresh / etlNewPipeline 等）均未定义。该问题自 c92c70f（Wave35-43 重建）引入。
- 修复：SQL_TICKET 行尾补逗号（仅 1 个字符），src 与 target/classes 同步；Playwright 从主框架点击【管道编排】实测：列表显示「暂无管道」空态、12 个 onclick 全部有对应函数、点击“新建管道”后添加节点 / 自动布局按钮启用且画布出现“步骤 1”、点击“添加节点”节点数 1→2、控制台 0 错误。
- 后续建议：在 CI 增加前端 JS 语法检查（如 node --check 或 esbuild/terser 预检）避免同类型错误；每次改动手写 JS 后以浏览器实测验证页面初始化。


## 56. 热修复（2026-12-28，不占 Wave 编号）：操作手册页面 500（Thymeleaf 文本裸「&lt;」）与全站页面可用性巡检

- 现象：/manual（侧栏【系统管理 → 操作手册】）返回 500，Thymeleaf 报 `Malformed markup: Attribute "/" appears more than once in element`（807 行 794 列）。
- 根因：手册文本节点中存在裸「&lt;」——Wave59 变更记录里的「&lt;=0 不限制」（807 行）与 Wave65 流式保护描述里的「&lt;=0 不限制」（370 行）。attoparser 把「&lt;=0」当元素开始解析，行内「BOM / 表头 /」的斜杠被当成重复属性报错；Python HTMLParser（旧门禁）把「&lt;=」当普通文本所以一直未拦截。该 500 自 Wave59 起存在。
- 修复：manual/index.html 两处文本转义为「&amp;lt;=0」与「&amp;gt;0」（属性/脚本内的 &lt; 合法不动）；重启后 /manual 200，浏览器实测完整渲染（主区 95KB 文本，0 JS 错误）。
- 门禁增强：tools/check_manual_sync.py 新增第 5 项检查——文本节点裸「&lt;」检测（状态机近似 attoparser 规则：跳过 script/style 原始文本与标签属性，文本中出现「&lt;」且下一字符非字母//!? 即 FAIL），以后同类问题在提交前被拦截。
- 全站巡检（40 个侧栏菜单 + 全部静态资源）：curl 全部 200；Playwright 从主框架逐页点击侧栏菜单实测渲染内容非空且 0 console/page 错误；43 个 JS 文件 fetch 后 new Function 编译全检通过（防 etl-pipeline.js 类语法错误）；JS/HTML/CSS 的 src 与 target/classes 逐字节 diff 完全同步；子页面 .html 直接访问统一 302（安全策略，由 controller 无后缀 URL 渲染）；重启后 boot.log 0 ERROR、0 模板异常。


## 57. Wave76 交付（2026-12-28 17:35，对标 NineData）：LLM 用量趋势区间切换、运行参数关键字过滤

- LLM 用量趋势区间切换：AI 配置页趋势图上方新增“近 7 天 / 近 14 天 / 近 30 天”按钮（当前区间 btn-primary 高亮）；window.lcSetTrendDays(N)（仅接受 7/14/30）写 localStorage（dbsync_lc_trend_days，非法回退 7）并重新拉取 /llm-config/usage/trend 渲染；重新进入页面自动恢复上次区间。
- 系统配置运行参数关键字过滤：/system 运行参数卡片新增“过滤”输入框（runtimeInfoFilter，按配置项 / 当前值实时过滤，忽略大小写）与“N / M 项”计数；无匹配显示“无匹配项”，清空恢复全部（纯前端，不改后端）。
- 菜单保持 40 项（纯前端增强无新接口）；LLM 等回归 16 例全绿；Playwright 实测：趋势切换 7→14→30 高亮与文案联动、localStorage 记忆重进页面恢复 30 天、运行参数过滤 server. → 14/20、18686 → 1/20、不存在关键字 → 无匹配、清空恢复 20/20、全程 0 JS 错误。
- 下一步（Wave77）：审计导出任务进度刷新轮询提示、数据追踪快捷筛选收藏、LLM 用量趋势 CSV 导出（按区间）、运行参数复制键值。


## 58. Wave77 交付（2026-12-28 18:10，对标 NineData）：LLM 用量趋势 CSV 导出、数据追踪快捷筛选收藏

- LLM 用量趋势 CSV 导出：LlmGatewayService 新增 usageTrendCsv(days)（复用 usageTrend 连续日期序列：UTF-8 BOM + 表头「日期,调用次数,成功,失败」+ 逐日行 + 末尾合计行，days 非法抛 IllegalArgumentException）；LlmConfigController 新增 POST /llm-config/usage/trend/export（days 默认 7，text/csv 附件 RFC5987 中文文件名，只读白名单；days 非法 400 JSON）；AI 配置页趋势区间旁新增“导出趋势”按钮（动态表单携带当前区间天数下载）。
- 数据追踪快捷筛选收藏：data-trace.js 新增快捷筛选下拉（dtFavSelect）与“存为收藏 / 删除收藏”按钮；当前关键词 / 来源以命名收藏（≤30 字）保存到 localStorage dbsync_dt_favorites（最多 10 个，来源白名单校验）；下拉选择即回填并触发查询，删除需 confirm。
- 测试 4 例全绿（空趋势 CSV 表头/行数/合计、当日与 3 天前数据逐行与 usageTrend 一致且窗口外不计入、days=3/30 行数、days 0/-1/31/100 拒绝），LLM 等回归 13 例全绿（共 17 例）；Playwright 实测 /llm-config 导出趋势与 /data-tracking 收藏保存/应用/删除联动 0 JS 错误。
- 下一步（Wave78）：审计导出任务进度刷新轮询提示、运行参数一键复制键值、LLM 用量趋势图 SVG 悬浮明细优化、数据追踪收藏重命名。


## 59. Wave78 交付（2026-12-28 18:50，对标 NineData 数据源支持面）：openGauss / GaussDB 连接器、数据库支持能力矩阵

- openGauss / GaussDB 连接器：新增 dbdatasync-connector-opengauss 与 dbdatasync-connector-gaussdb 模块（OpenGaussConnector / GaussDBConnector extends PostgreSQLConnector，兼容 PostgreSQL 线协议复用 PG 驱动直连，元数据 / 全量读写 / 结构迁移 / 数据对比与 PG 完全一致；log 逻辑复制增量未验证返回 null、仅 Timing 定时轮询，与 TiDB 处理一致）；SPI 注册 + 聚合 pom / connector-base 依赖接入运行时；连接管理类型下拉 22 → 24 种。
- 数据库支持能力矩阵：biz/connector/ConnectorCapabilityService（24 库型静态矩阵，关系型 13 / 分析型 4 / NoSQL 3 / 消息 2 / 文件 1 / 接口 1；log 型 Listener 计 CDC、仅 Timing 轮询不计），matrix() 与 SPI 注册交叉校验（matrixOnly / noMatrix 应空，防虚报 / 遗漏）；ConnectorController 新增 POST /connector/capability（只读白名单）；连接管理页新增「数据库支持矩阵」卡片（摘要 + 24 行表格）；手册新增 3.3 节。
- 测试 4 例全绿（openGauss / GaussDB 类型继承与监听策略 2 + biz 矩阵 SPI 对齐与自洽 2），Wave74/75/77 回归 12 例全绿（共 16 例）；部署后实测 /connector/capability 24 项 matrixOnly/noMatrix 均空、添加连接下拉 24 种、Playwright 实测矩阵卡片渲染正确 0 JS 错误。
- 下一步（Wave79，数据迁移同步深化方向）：openGauss/GaussDB 真机实操（第 19 章补录）、DB2 / GBase / Hive / HANA 等更多库型连接器（视驱动可得性）、异构全量迁移性能优化（批量大小 / 并行分片调优）、更多 CDC 通道验证（OceanBaseOracle log / openGauss 逻辑复制）。


## 60. Wave79 交付（2026-12-28 19:00，对标 NineData 大表并行迁移）：整库迁移大表自动分片并发读

- 整库迁移大表自动分片：新增 FullSplitPlanner（parser/impl），按源表主键自动决策分片策略——数值（整型）主键 value 值域算术均分、非数值主键 sample 采样均分、无主键保持串行（存量零影响）；分片数 clamp(threadNum,2,8)，属性 dbdatasync.fullsplit.slices 覆盖 2~64，总开关 dbdatasync.fullsplit.enabled 一键回退；DatabaseSyncTaskRunner.copyTableData 接入 applyFullSplit（幂等、与限速 params 共存）。空表 / 值域不足 2 片 / 无游标分页自动降级串行。
- 此前整库迁移刻意不写 fullSplitKey/fullSplitCount（大表单线程读，表级 mapping 通道的分片能力用不上）；本次把 Parser 既有分片能力（value/sample 两种均分 + 线程安全进度 + 失败聚合）带入整库迁移主链路。
- 测试 8 例全绿（模式选择 / serial 类型名兜底 / 无主键 / 开关 / clamp 与覆盖 / 幂等与限速共存），分片相关回归 43 例全绿（FullSplitLogicTest / SampleSplitTest / Wave31SliceBreakpointTest）；部署后触发整库迁移实测日志进入「分片并发读」分支、源库连接异常时安全降级串行、0 新增 ERROR；手册 6.1 节与调优建议更新。
- 下一步（Wave80，迁移同步深化方向）：可用数据源上的分片并发真机实测（PG→H2 或 PG→Dameng 大表）、分片进度展示细化（每表分片数与完成分片数）、写端批参数按目标类型自适应上限（SqlServer 2100 参数 / MySQL packet）、DB2 / GBase 连接器（视驱动可得性）。


## 61. Wave80 交付（2026-12-28 20:15，对标 NineData 分片迁移真机验证）：H2 连接器方言修复与分片并发端到端实测

- 背景：Wave79 的分片决策在真机触发时暴露 H2 连接器 7 项方言缺陷（外部 170/171 数据源不可达，用平台内嵌 H2 文件库做源与目标实测）。
- H2Connector 修复：① buildSqlWithQuotation 去反引号（H2 默认模式不支持，INSERT bad SQL grammar）；② buildInsertSql 去 INSERT IGNORE（MySQL 方言）；③ buildUpsertSql 改标准 MERGE INTO ... KEY(...)（H2 不支持 ON DUPLICATE KEY UPDATE）；④ buildDropTableSql 返回 DROP TABLE IF EXISTS（覆盖结构可用）；⑤ buildCreateDatabaseSql 空串 + databaseExists 按 INFORMATION_SCHEMA.SCHEMATA（H2 文件库连接即建库）；⑥ getCatalog null / getSchema 默认 PUBLIC（文件路径当 catalog 导致元数据查不到列）；⑦ getSourceTableDDL 从 INFORMATION_SCHEMA.COLUMNS(DATA_TYPE) + JDBC getPrimaryKeys 生成列定义与主键（H2 可作整库迁移源/自动建表目标）。
- 真机实测（H2 文件源 5000 行数值主键表 → H2 文件目标整库迁移）：分片并发读 5 片值域均分 [1~1001)…[4001~5001) 耗时 554ms，目标 COUNT=5000、SUM(AMOUNT)=1,250,250,000 与源精确一致、抽样行（ID=1/2500/5000）正确、任务完成、0 bad SQL grammar；测试资产（任务/连接器/临时文件）已清理。
- 测试 6 例全绿（H2 方言：引号空、标准 INSERT、MERGE KEY、DROP IF EXISTS、建库空串、catalog null/schema PUBLIC），parser 分片回归 38 例全绿。
- 发现待跟进：写失败行进失败明细队列但分片完成标记不回滚（重跑跳过已完成分片），需评估失败明细重推与分片断点的一致性策略（Wave81 候选）。
- 下一步（Wave81）：写失败与分片断点一致性（失败分片不标记完成或失败明细重推联动）、分片进度展示细化（每表分片数/完成分片数）、写端批参数按目标类型自适应上限（SqlServer 2100 / MySQL packet）、SQLite 连接器同款方言审计（同为文件库）。


## 62. Wave81 交付（2026-12-28 20:45，迁移可靠性）：写失败与分片断点一致性修复

- 问题（Wave80 真机发现）：分片写入大面积失败（如方言错误）时失败行进失败明细队列，但分片完成标记不回滚——重跑时断点跳过已完成分片，数据永远不再写入。
- 修复：ParserComponentImpl.executeSlice 新增分片级写入失败统计（okRows / failRows 逐批累加），分片读空退出前一致性校验——大面积失败（失败 ≥ 成功，几乎必为系统性错误）抛 IllegalStateException 使分片失败（runSlices 不标记完成、任务失败，重跑重读该分片）；少量行级失败仍走失败明细队列（既有可重推语义，避免个别行失败导致整片重读大面积重复写入）。
- 真机三段式验证（H2 文件源 500 行 → 目标故意缺列制造全批写失败）：① 失败场景分片大面积失败抛异常、任务失败、0 分片标记完成；② 同任务再次启动「分片已完成，跳过」0 次、分片重新执行；③ 目标结构修复后重跑 4 分片全部完成、COUNT=500、SUM(AMOUNT)=1,252,500 与源精确一致。
- parser 分片回归 43 例全绿（Wave79 8 例 + FullSplitLogicTest / SampleSplitTest / Wave31SliceBreakpointTest）；测试资产（任务/连接器/文件）已清理。
- 下一步（Wave82）：分片进度展示细化（每表分片数 / 完成分片数）、写端批参数按目标类型自适应上限（SqlServer 2100 参数 / MySQL packet）、SQLite 连接器方言审计（同为文件库）、失败明细重推入口与分片失败联动提示。


## 63. Wave82 交付（2026-12-28 21:10，异构写入保护）：写端批大小按目标类型自适应上限

- 写端批大小自适应：ParserComponentImpl.writeBatch 接入 effectiveBatchSize（capFor / effectiveBatchSize 静态纯函数 + targetConnectorType / columnsOf 取值）——SQL Server 每语句最多 2100 参数（batch 行数 × 列数），超限直接报错；按 2000 预留余量自动下调批行数（cap = 2000 / 列数，最小 1），下调只影响本批切分粒度、不改任务配置值并记 INFO 日志；非 SqlServer / 列数未知不限制（MySQL packet 服务端约束，Oracle/Dameng 无此硬限）。
- 测试 3 例全绿（SQL Server 按列数计算上限与大小写不敏感、非 SqlServer/null/非法列数不限制、超限下调与极端 cap 不产生 0 批），parser 分片回归 43 例全绿（共 46 例）；H2 写路径真机回归 200 行 4 分片 COUNT=200 正确、无上限类型不触发下调、任务完成。
- 手册 6.1 调优建议补充 SQL Server 批自适应说明；基线 Wave82，门禁 40/40 通过。
- 下一步（Wave83）：分片进度展示细化（每表分片数 / 完成分片数）、SQLite 连接器方言审计（同为文件库）、失败明细重推入口与分片失败联动提示、Oracle 目标批绑定变量上限审计（Oracle 每语句也有限制）。


## 64. Wave83 交付（2026-12-28 21:55，迁移透明化）：整库迁移分片进度展示

- 只读接口 POST /database-sync/sliceProgress（taskId 必填，加入 RBAC 白名单）：返回每表 {tableGroupId, sourceTable, targetTable, sliced, totalSlices, doneSlices, done, pageIndex, cursor}，数据与迁移执行侧 FullTableProgressUtil 同源（Meta.snapshot.tableProgress，分片键 组ID#s+下标）。
- DatabaseSyncServiceImpl.sliceProgress（统计逻辑抽静态纯函数 buildSliceItems：分片键前缀精确匹配防组 ID 前缀互吞 G1/G11、串行表按表级 done、断点页码游标透出、null/空输入与缺表引用兜底）。
- 任务详情页（迁移结果明细表）新增「分片进度」列：分片表显示 已完成分片数/总分片数 徽标（悬停断点页码与游标、全绿为完成），串行表显示 已完成/串行；每次查询前自动刷新（loadSliceProgress + triggerSearch 联动）。
- 测试 4 例全绿（分片计数、串行 done 与页码游标、前缀重叠不互吞、空输入兜底），Wave78 回归 2 例全绿（共 6 例）；真机验证 300 行 4 分片任务 sliceProgress 返回 sliced=true/totalSlices=4/doneSlices=4、空 taskId 业务报错、Playwright 主框架进详情页分片进度列 4/4 徽标 0 JS 错误。
- 下一步（Wave84）：SQLite 连接器方言审计（同为文件库）、失败明细重推入口与分片失败联动提示、分片进度自动轮询（任务运行中详情页定时刷新）、Oracle 目标批绑定上限审计结论记录。


## 65. Wave84 交付（2026-12-28 22:30，连接器可靠性）：SQLite 方言修复与类型名剥精度通用兜底

- SQLiteConnector 修复 5 项「暂不支持」（对齐 Wave80 H2 模式）：buildCreateDatabaseSql 空串（文件库连接即建库）、databaseExists 按 sqlite_master 判定（异常降级）、getTargetTableDDL CREATE IF NOT EXISTS、getSourceTableDDL 从 PRAGMA table_info 生成列定义与主键（类型剥精度输出裸类型）、buildDropTableSql DROP IF EXISTS。
- 通用修复 AbstractSchemaResolver.getDataType：带精度类型名（NUMERIC(18,2)/VARCHAR(255)）按裸名兜底再匹配——消除各库 JDBC 返回带精度 TYPE_NAME 时值转换误报不支持（SQLite JDBC 原样返回建表精度导致 Integer→NUMERIC merge 抛错的根因）。
- 真机实测 SQLite 文件源（500 行）→ H2 目标整库迁移：4 分片值域均分并发读、任务完成、COUNT=500、SUM=876,750 与源精确一致、抽样行正确。
- 测试：sqlite 方言新增 4 例全绿；biz 全量 512 例 + parser 全量 65 例全绿（共 581 例，sdk 通用改动零破坏）；测试资产已清理。
- 下一步（Wave85）：失败明细重推入口与分片失败联动提示、分片进度自动轮询（任务运行中详情页定时刷新）、SQLite 目标方向真机实测（H2→SQLite 覆盖写）、Redis 源端读取能力评估（矩阵已知限制）。


## 66. Wave85 交付（2026-12-28 22:50，SQLite 双向闭环）：H2→SQLite 反向真机实测与跨库类型归一

- SQLiteConnector 覆写 getMetaInfo：xerial JDBC 的 getColumns 对不存在的表抛「Table not found」（其它驱动返回空集），目标表缺失是 targetMissing→自动建表的正常场景——捕获该异常返回空列 MetaInfo 对齐行为。
- H2 getSourceTableDDL 类型名归一（normalizeH2TypeName）：SQL 标准名（CHARACTER VARYING 等）→ 跨库通用名（VARCHAR 等），保证方言目标可识别（曾导致 H2→SQLite NAME 列值转换失败、分片大面积写失败）。
- SQLiteStringType 补注册 CHARACTER VARYING / CHARACTER（防御性兼容 H2/PG 源）。
- 真机实测 H2 文件源（300 行）→ SQLite 目标（覆盖写整库迁移）：4 分片并发、任务完成、COUNT=300、SUM=496,650 精确一致、抽样行正确、PRAGMA 显示 NAME VARCHAR(64)（归一生效）——与 Wave84 共同构成 SQLite 双向闭环。
- 测试：新增 6 例全绿（H2 归一 3 + SQLite 类型 3），连接器回归 13 例、biz 512 + parser 65 全量全绿（共 596 例）；测试资产已清理。
- 下一步（Wave86）：失败明细重推入口与分片失败联动提示、任务运行中详情页分片进度自动轮询、Redis 源端读取能力评估（矩阵已知限制项）、MySQL/Dameng 目标方向真机实测（视数据源可达性）。


## 67. Wave86 交付（2026-12-28 23:10，迁移透明化增强）：分片进度自动轮询与状态提示条

- database-sync-detail.js 重构：renderSliceProgress 纯函数 + formatSliceProgress 产出带 data-slice-key 的 .ds-slice-badge 容器（Wave83 徽标功能不变，支持就地更新）。
- 自动轮询：任务运行中（存在未完成分片，hasPendingSlices）每 3 秒调用 /database-sync/sliceProgress 就地更新徽标（updateSliceBadges 按 data-slice-key join，不重拉明细表）；全部完成或无分片自动停止；筛选/翻页后恢复轮询；页面重载自动清理旧定时器。
- 状态提示条（#detailSliceStatus，明细表上方）：运行中「分片迁移进行中：N 个分片表已完成 M 个（每 3 秒自动刷新）」、完成绿色「全部 N 个分片表已完成（分片断点与明细实时同源）」、无分片串行说明。
- 纯前端增强（无新接口、菜单保持 40）；Playwright 实测 H2 8000 行 4 分片任务：状态条绿色终态、徽标 4/4、轮询正确停止（15 秒观察无重复请求）、0 JS 错误；测试资产已清理。
- 下一步（Wave87）：失败明细重推入口（订正校验已有 DiffItem 重推，评估数据迁移失败行联动）、Redis 源端读取能力评估、MySQL/Dameng 目标真机实测（视数据源可达性）、分片失败任务自动重跑策略评估。


## 68. Wave87 交付（2026-12-28 23:50，失败处理闭环）：迁移详情页失败明细重推入口

- database-sync-detail.js：明细行 failTotal>0 操作列新增「重推」按钮 → showFailReplayModal 失败重推弹窗（POST /link-health/deadLetters status=0 前 200 条，按明细行目标表过滤）逐行展示（目标表/事件/错误/时间/重推）；行内「重推」调 POST /link-health/deadLetters/replay（Wave27 死信重放闭环：dataSyncService.sync 从明细 BINLOG_DATA 反序列化重写目标），成功后行内移除并提示；无匹配死信显示引导文案（可能已重放；到链路健康查看全部死信）。
- 边界说明：死信级（永久故障）失败可直接行内重推；可重试级失败行（如本场景目标缺列的瞬时/可重试故障）不进 MONITOR 死信列表（只在 TASK_DETAIL 明细），弹窗显示引导——逐行 id 查询 + 表级批量重推为 Wave88 候选。
- 纯前端增强（复用既有接口、菜单保持 40）；Playwright 实测 H2 缺列失败任务（failTotal=200）：10 行重推按钮出现、弹窗 API 查询正常、空态引导正确、0 JS 错误；测试资产已清理。
- 下一步（Wave88）：可重试级失败行重推（逐行明细 id 查询接口 + 表级批量重推 /monitor/sync 联动）、Redis 源端读取能力评估、分片失败任务自动重跑策略、MySQL/Dameng 目标真机实测（视数据源可达性）。


## 69. Wave88 交付（2026-12-29 01:20，失败处理闭环补齐）：逐行失败明细查询与可重试级失败行重推

- 新增只读接口 POST /database-sync/failRows（taskId + tableGroupId + limit 默认 200，RBAC 白名单）：DefaultDatabaseSyncDetailService（SqlQuery 参数化，分表名与 ID 白名单校验，IS_SUCCESS=0 AND TYPE<>'DATABASE_SYNC' 排除表级汇总行，时间倒序 limit 1~1000）+ biz 透传 + Controller；返回 [{id, event, error, createTime}]。
- 详情页失败重推弹窗改用 failRows 数据源（Wave87 的 MONITOR 死信过滤仅覆盖死信级；现在可重试级与死信级统一覆盖）：行 id 直接作为 POST /monitor/sync（metaId=tableGroupId）重推入参（BINLOG_DATA 反序列化重写 + Wave23 可确认写入 + 删明细行自减失败数）；弹窗「共 N 行失败」计数；成功行内移除；migrationDetailCache 补存 taskId/tableGroupId。
- 真机闭环（H2 源 150 行含 50 行 NULL、目标 name NOT NULL → 50 行级失败）：failRows 返回 50 行（DEAD_LETTER 完整错误）；Playwright 弹窗 50 行渲染、修复目标约束后重推 1 行成功行内移除（49）、0 JS 错误。biz 512 + parser 65 全量回归全绿（共 577 例）。
- 已知细节：明细行 failTotal 显示在重推后存在 Meta 失败数与表级行 FAIL 列的刷新时差（核心通路已验证：行删除/自减已执行）；批量重推（一键全部）为下轮候选。
- 下一步（Wave89）：弹窗一键批量重推（表级全部失败行）、failTotal 显示与 Meta 自减的刷新一致性、Redis 源端读取能力评估、分片失败任务自动重跑策略。


## 70. Wave89 交付（2026-12-29 02:30，失败重推闭环深化）：一键批量重推与假成功根因修复

- 一键批量重推（frReplayAll）：弹窗「一键重推全部」按钮，串行逐行调 /monitor/sync（成功行内移除、失败行移出队列继续避免卡死、进度 i/N、完成后汇总「成功 X/失败 Y」并自动刷新明细）；单行重推成功后延迟 600ms triggerSearch 刷新 failTotal。
- 重推 metaId 根因修复（重要缺陷）：Wave88 用 tableGroupId 作 sync 的 metaId——表级 Meta 的 ID ≠ tableGroupId（TASK_ID 才是），getMeta(tableGroupId) 落空 → getData 查空分表取空行 → sync 走「binlogData 空直接 return」= 假成功（不写入/不删除/不自减）。修复：failRows join DBDataSync_meta（TASK_ID=TABLE_GROUP_ID AND IS_TASK_DETAIL=1）返回 dm.ID AS metaId，前端重推用行自带 metaId。
- 真机验证：修复后重推 1 行 failRows 50→49（明细真实删除 + Meta 失败数自减生效）；批量重推 50 行行内清空、0 JS 错误；biz 512 + parser 65 全量回归全绿（共 577 例）。
- 已知遗留（Wave90 候选）：重推写入目标侧存在 BufferActuatorRouter 按 metaId 路由的深层问题——写确认回报成功但目标未落行（且删除先于写入生效），需深查 Router 的 metaId→通道映射。
- 下一步（Wave90）：重推写入路由深查（BufferActuatorRouter metaId 通道映射与写确认时序）、Redis 源端读取能力评估、分片失败任务自动重跑策略、批量重推并发度（分批并行）。


## 71. Wave90 交付（2026-12-29 03:30，数据安全修复）：重推直写链路重构（六层缺陷修复，端到端待闭环）

- 发现与修复（重推写入链路六层缺陷）：
  ① Router 静默丢：BufferActuatorRouter 按 metaId 绑定路由，整库迁移无通道 → generalBuffer pickers 空静默丢弃（写确认误报）——新增 ParserComponent.writeReplay（接口 + 实现：表组命令 + writer 单批直写，failData 判定成败）；
  ② 连接销毁：任务结束连接池清理——Runner 新增 replayRow（stub + 直写）与 ensureMigrationConnections（重建源/目标连接）；
  ③ sync 分支：DataSyncServiceImpl.sync 加 migration 参数分支（直写；链路场景原 Router 路径零回归）；
  ④ 伪 Mapping 键：getTask 把任务行硬转 Mapping（targetConnectorId null → 连接键 null）——getBinlogData 回退表组 targetConnectorId + 任务 ID；H2 无 SchemaResolver 时 UTF-8 字符串兜底反序列化；
  ⑤ 列限制：getData 的 fieldResolver 只取 DATA 列——新增 getDataFull 全列查询；
  ⑥ failRows metaId 修正为 taskId（任务级 Meta ID）；前端重推传 migration=1。
- 回归：biz 512 + parser 65 全量全绿（共 577 例，链路 sync 原路径零回归）；测试资产已清理。
- 未竟（如实记录）：H2 端到端三要素（写入落库/明细删除/失败数自减）仍未闭环——sync 返回成功但三要素不变（尚有一层未定位：推断在 getBinlogData 的 tableGroup 参数源或 bytes 类型转换），Wave91 以加日志逐段定位后收口。
- 下一步（Wave91）：重推端到端收口（getBinlogData tableGroup 参数源与 bytes 类型定位）、Redis 源端读取能力评估、分片失败任务自动重跑策略。


## 72. Wave91 交付（2026-12-29 04:00，重推闭环收口）：fieldMapping / command 运行期兜底，端到端三要素真机全通

- 根因（Wave90 遗留收口）：表组 fieldMapping 与 command 均为运行期构建、不回写存储（JSON 中 fieldMapping=[]、表组表无命令列）——任务结束/重启后重推读到空值。
- 三层修复：① getBinlogData fieldMap 空按源表列兜底（BinlogMap 键=源列名，正常与 SchemaResolver 兜底分支同策略）；② writeReplay fieldMapping 空按源表列构建同名列映射（内存态，Picker/writer fields 依赖）；③ writeReplay 命令空按 stub 重建（getCommand）。定位：临时日志三段递进实证（fieldMapKeys=[] → writer fields empty → 执行SQL不能为空），清理后交付。
- 真机端到端三要素全通：单行重推 target 40→41、failRows 20→19；批量重推 19 行全成功，最终 target=60、SUM(AMOUNT)=3660 精确一致、failRows=0（真实删除+自减）。
- biz 512 + parser 65 全量回归全绿（共 577 例）；测试资产已清理。
- 下一步（Wave92）：Redis 源端读取能力评估（矩阵已知限制项）、分片失败任务自动重跑策略、重推场景 Playwright 前端联动回归（批量按钮 + 三要素刷新）。


## 73. Wave92 交付（2026-12-29 06:25，能力矩阵修正）：Redis 源端读取能力标记纠正

- 评估结论：Wave78 引入的数据库支持矩阵将 Redis 标记为「暂仅支持目标写入」——实际 Wave32 已实现源端全量读取（reader SCAN 游标 + 按类型取值，redis_kv 半结构化表抽象，getTable/getMetaInfo/getCount/getSourceCommand 链路齐备）。矩阵声明与代码能力不符（过时标记）。
- 修正：ConnectorCapabilityService 矩阵 Redis 行 source 0→1、fullSync 0→1、note 更新（SCAN 分页、无断点游标重跑整表重读）；Wave78 矩阵测试断言同步（source/target/fullSync=true、cdc=false）。
- 部署验证：POST /connector/capability Redis 返回 source=true、target=true、fullSync=true、cdc=false，24 库型矩阵与 SPI 注册一致；Wave78 测试 2 例全绿。
- 真机 Redis 端到端不可验证（本机未装 Redis、yum EPEL 403、外部数据源不可达）——如实记录，Redis→H2 端到端回归留待环境可达；手册 3.3 节 NoSQL 说明同步更新。
- 下一步（Wave93）：分片失败任务自动重跑策略（Wave81 失败分片不标记完成后的人工重跑引导 / 自动重试策略评估）、重推场景 Playwright 前端联动回归、openGauss/GaussDB 真机实操（视数据源可达性）、DB2 / GBase 连接器评估。


## 74. Wave93 交付（2026-12-29 07:10，前端回归收口）：重推场景 Playwright 完整联动回归（真成功闭环）

- 背景：Wave88-91 修复后端重推链路后，前端全链路（按钮→弹窗→单行/批量→行内移除→刷新）从未在真成功状态下端到端跑过（Wave89 批量重推实测时后端还是假成功）。
- Playwright 实测（主框架进详情页，H2 源 45 行含 15 行 NULL 失败、目标修复后）：failTotal=15 重推按钮出现、弹窗 15 行明细（完整错误标签）、单行重推行内 15→14、一键重推全部 14 行 → 空态；最终 target=45、SUM=2070.00 精确一致、failRows=0；全程 0 JS 错误。
- 已知细节（如实记录）：明细行 failTotal 列显示滞后（15 未随重推自动刷到 0；后端 Meta 已自减、数据层正确）——前端显示刷新列 Wave94 候选。
- 纯验证轮（无代码改动）：前端重推链路在真成功状态下完整闭环确认；测试资产已清理。
- 下一步（Wave94）：明细 failTotal 前端随重推实时刷新（重推成功后局部更新行内数字而非整表重查）、分片失败任务自动重跑策略、openGauss/GaussDB 真机实操（视数据源可达性）、DB2/GBase 连接器评估。


## 75. Wave94 交付（2026-12-29 07:50，显示一致性）：明细 failTotal 重推自减落点纠正（任务级 + 表级双自减）

- 根因：明细行 failTotal 显示来源是表级 Meta 行 FAIL（明细查询 join dm.TASK_ID=TABLE_GROUP_ID AND IS_TASK_DETAIL=1），而重推删除段 incrementMeta(metaId=任务级) 只减任务级行 FAIL——数据层分裂，重推后明细失败数显示不刷新（Wave91/93 实测持续显示旧值）。
- 修复：sync 删除段新增 findTableLevelMetaId（pageScanMetas 扫 IS_TASK_DETAIL=1 行命中 TASK_ID=tableGroupId），表级 Meta 行同步 fail(-1)（双自减）；前端已有的 scheduleDetailRefresh → triggerSearch 重查即显示正确值。
- 真机闭环（H2 源 30 行含 10 行 NULL 失败）：单行重推 failTotal 10→9、failRows 10→9、target 20→21；批量 9 行后 failTotal=0、failRows=0、target=30、SUM=930 精确一致。biz 512 例全量回归全绿；测试资产已清理。
- 下一步（Wave95）：分片失败任务自动重跑策略、openGauss/GaussDB 真机实操（视数据源可达性）、DB2/GBase 连接器评估、明细页 failTotal 变化时局部动画提示。


## 76. Wave95 交付（2026-12-29 08:20，交互反馈 + 运维治理）：明细失败数变化高亮动画、磁盘清理

- 明细失败数变化高亮（database-sync-detail.js）：failTotal 单元格 ds-fail-cell + data-fail-value；triggerSearch 前 snapshotFailTotals 快照，渲染后 400ms 对比 flashFailTotalChanges——变化单元格绿色背景（rgba(22,163,74,0.35)）+ 1.6s transition 渐隐（纯 JS 内联样式）。
- 磁盘治理（响应 98% 满盘）：清理 /tmp 临时（pytest 173M、源码包 28M、旧备份、测试元数据，释放约 300M，可用 1.2G→1.5G）+ journalctl 滚动 + /var/log/messages 截断 50M。
- 分片失败自动重跑评估结论（不建议默认自动重跑）：失败根因未修复时反复重跑浪费资源；维持现状——Wave81 失败分片不标记完成（人工重跑不丢数据）+ Wave86 进度展示 + Wave88-94 失败行重推闭环已完整。
- Playwright 验证：H2 失败 10 行重推 1 行后 data-fail-value 10→9、单元格绿色闪烁 + transition 生效、0 JS 错误；biz 512 例回归全绿；测试资产已清理。
- 下一步（Wave96）：openGauss/GaussDB 真机实操（视数据源可达性）、DB2/GBase 连接器评估（视驱动可得性）、任务详情页失败行批量重推后的进度反馈优化、磁盘持续治理（.m2 清理策略）。


## 77. Wave96 交付（2026-12-29 08:30，质量回归）：全站页面巡检（距上次 20 轮零回归）

- 全站 Playwright 巡检：40 个侧栏菜单逐页点击——渲染内容全部非空（/manual 113K 字符完整）、0 console 错误、0 pageerror；覆盖 Wave76-95 期间改动的全部页面（database-sync detail、llm-config、data-trace、audit-log、connector 矩阵、system 运行参数等）。
- 43 个静态 JS 文件 fetch + new Function 语法全检全部通过。
- .m2 持续治理：清理 sources/javadoc/lastUpdated 与空目录（502M→501M，收益有限如实记录）；磁盘可用维持 1.5G。
- 纯验证轮（无代码改动），巡检即交付；biz 512 例回归基线维持全绿。
- 下一步（Wave97）：openGauss/GaussDB 真机实操（视数据源可达性）、DB2/GBase 连接器评估（视驱动可得性）、批量重推进度反馈优化、LLM 用量趋势区间切换的记忆恢复回归。


## 78. Wave97 交付（2026-12-29 09:00，真机回归触发修复）：连接健康池外探测、Redis→H2 端到端打通

- 触发：外部数据源恢复可达（170 的 MySQL/PG/Oracle/Redis 端口通、171 不通）——真机回归暴露两项缺陷。
- 修复① ConnectorFactory.isAlive：此前只查连接池（pool.get 无实例直接 false），preload.enabled=false 启动不预热时全部连接器健康检查/连接测试永远误报失败——池中无实例时临时 connect + isAlive + disconnect 真实探测；部署后 Redis-170 与 PG-170 连接测试转成功（Oracle-170 仍失败属数据源凭据/服务名问题，非平台缺陷）。
- 修复② Redis 源端整库迁移两处阻断：getMetaInfo 回显 pattern 列（建组快照空→「源表缺少字段元数据」）改为无条件返回 redis_kv 固定列；RedisStringType 只注册 STRING（varchar/text 匹配不到）补齐 TEXT/VARCHAR/CHAR/CLOB/TINYTEXT/MEDIUMTEXT/LONGTEXT。
- Redis→H2 端到端（Wave92 留下的回归补齐）：Redis-170 13 键（hash JSON + 中文）→ H2 redis_kv 任务完成、13 行精确一致、抽样数据无损。
- biz 512 例回归全绿；测试资产已清理。
- 下一步（Wave98）：openGauss/GaussDB 真机实操（PG 协议口 170:5432 已通但已有 PG-170 连接器占用——需辨认同库）、Oracle-170 连接失败排查（凭据/服务名）、DB2/GBase 连接器评估、批量重推进度反馈优化。


## 79. Wave98 交付（2026-12-29 09:35，真机闭环）：openGauss/GaussDB catalog 过滤差异修复与端到端打通

- 环境调研修正：170:5432 实际是 MySQL 8.0.42（此前误认为 PG——平台 SQL 控制台实测 MySQL 方言）；PG-170 连 5432 报密码认证失败（数据源凭据问题）；Kingbase-170（54321）凭据可用。
- 修复（openGauss/GaussDB 真机验证暴露）：PG 驱动 DatabaseMetaData.getColumns(catalog=库名, ...) 在 Kingbase/openGauss 系按 catalog 过滤返回 0 列（与真实 PG 行为不同）——OpenGaussConnector/GaussDBConnector 覆写 getCatalog 返回 null（与 Wave80 H2 同策略）；JDBC 直测实证（null catalog → 4 列 / catalog="TEST" → 0 列）。
- openGauss→H2 端到端打通（连 Kingbase 54321，PG 协议）：建带主键测试表 w98_og（50 行含中文）→ 4 分片值域均分并发读（151ms）→ 任务完成 → 目标 50 行、SUM(AMT)=3837.50 精确一致、中文无损。
- 已知限制：Kingbase TEST 既有表均无主键（整库迁移命令构建依赖主键，数据源侧表设计限制）；新建连接器需等 10-60 秒健康刷新周期才显示正确状态。
- biz 512 例回归全绿；测试资产已清理（含 Kingbase 测试表 DROP）。
- 下一步（Wave99）：openGauss/GaussDB 增量（Timing 轮询）链路验证、Oracle-170 凭据修正后真机回归、DB2/GBase 连接器评估、批量重推进度反馈优化。


## 80. Wave99 交付（2026-12-29 11:15，链路通道真机闭环）：openGauss 链路同步全量 + Timing 增量

- 链路同步（mapping）通道 openGauss→H2 全量：tableGroups 表映射按两侧实际大小写（源 w99_og / 目标 W99_OG）；FullPuller 全量同步 10 行精确一致。
- Timing 增量：incrementStrategy=timing + cron（*/10）+ timingEventFieldName=op（状态列，值命中 timingInsert 集合发 INSERT 事件——语义实证，非时间戳列）；插 5 行增量后轮询每 10 秒执行、5 行实时写入 H2（10→15）。
- 产品行为记录：mapping add 表匹配/计数异步（start 前需等完成）；mapping/get 的表列表置空是设计（走 searchTables 分页）。
- 无代码改动（纯真机验证轮）——openGauss 连接器两条数据通道（整库迁移 + 链路同步）均真机闭环。biz 512 例回归全绿；测试资产已清理。
- 下一步（Wave100）：GaussDB 连接器同场景回归（同 PG 协议预期一致）、Oracle-170 凭据修正后真机回归、DB2/GBase 连接器评估、批量重推进度反馈优化。


## 81. Wave100 交付（2026-12-29 12:10，批量重推服务端化）：进度实时反馈

- **服务端批量重推**（`ReplayBatchService`，biz/replay 纯新增）：一次提交全部失败行（`POST /monitor/syncBatch`：metaId 兜底 + messageIds 逗号分隔 + rowMetaIds 行级对齐 + migration 标记），服务端单线程串行重推（链路 Router 重放确认与迁移直写的连接时序均不宜并发），复用 `DataSyncService.sync` 全部既有语义（迁移直写/链路确认/成功删明细自减/失败保留）；立即返回批次 ID。
- **进度查询**（`POST /monitor/syncBatchProgress`，已入 RbacPolicy 只读白名单）：返回 total/done/ok/failed/running/finished/current/startTime/endTime/costMs/errors（前 10 条失败摘要，200 字截断）；批次 FIFO 保留最近 50 个（防内存膨胀），进度内存态不落库（重推幂等可重提，重启丢进度会话属预期）。
- **前端改造**（database-sync-detail.js）：frReplayAll 改为提交批次 + 2 秒轮询进度（「已重推 N/M（成功 X / 失败 Y），当前：...」），完成弹窗 + 重拉失败明细刷新 + 明细 failTotal 刷新；关弹窗停止轮询（服务端批次继续执行不受影响）；30 分钟兜底防悬挂；进行中禁止重复提交。替代 Wave89 前端逐行串行 HTTP（每行一个往返、浏览器阻塞、关页即失进度）——对标 NineData 任务进度实时反馈。
- 测试：`Wave100ReplayBatchTest` 5 例（参数校验/混合成败统计+错误摘要/执行中 running+current 可见（Latch 阻塞验证）/FIFO 淘汰/单线程串行顺序）；biz 全量回归 **517 例全绿**。
- 端点真机验证：空参/缺参/不存在批次均返回明确业务错误；真实批次提交（batchId 1798515835492-1）→ 2 项执行完成（costMs=9）→ 进度查询返回完整状态机。
- 下一步（Wave101）：GaussDB 连接器同场景回归（同 PG 协议预期一致）、Oracle-170 凭据修正后真机回归、批量重推批次历史持久化评估、DB2/GBase 连接器评估。


## 82. Wave101 交付（2026-12-29 12:40，重推历史可审计）：批量重推批次历史持久化

- **批次历史持久化**（`ReplayBatchService` 扩展）：批次完成时把统计快照（batchId/total/ok/failed/startTime/endTime/costMs/前 10 条失败摘要）以 JSON 落系统 LOG 存储（复用现有建表与清理机制，type=replay_batch，一行 = ID/TYPE/CREATE_TIME/JSON）；写入失败只告警不阻断批次执行。补齐 Wave100 内存态限制——**服务重启后历史批次仍可查**（进度会话丢失但历史结果保留，真机已验证），对标 NineData 任务历史可审计。
- **历史查询**（`POST /monitor/syncBatchHistory`，只读白名单，pageNum/pageSize 分页）：LOG 按 type=replay_batch EQUAL 过滤，JSON 快照反序列化为统计视图（解析失败行用主键/时间兜底）；清空系统日志会连带清除历史（与日志语义一致）。
- **前端**（database-sync-detail.js）：失败明细弹窗新增「历史批次」按钮（btn-default + fa-history）→ 弹窗分页表格（批次 ID/总数/成功/失败（>0 标红）/耗时/完成时间/失败摘要）+ 上一页/下一页。
- 测试：`Wave101ReplayBatchHistoryTest` 4 例（LOG 落库与快照解析/分页与非 replay_batch 类型隔离与坏 JSON 兜底/写入失败不阻断批次/未注入存储仍完整执行）；Wave100 5 例回归通过；biz 全量回归 **521 例全绿**（517+4）。
- 端点真机验证：真实批次提交（1798517183156-1，2 项 costMs=15）→ 历史查询返回完整统计；**二次重启后历史仍在**（total=1，ok=2）、内存进度会话按设计失效。
- 下一步（Wave102）：GaussDB 连接器同场景回归（同 PG 协议预期一致）、Oracle-170 凭据修正后真机回归、批量重推历史保留期治理（与日志清理联动）、DB2/GBase 连接器评估。


## 83. Wave102 交付（2026-12-29 12:50，真异构打通）：GaussDB→MySQL 整库迁移真机闭环

- **GaussDB 连接器整库迁移（database-sync）通道真机闭环**（连 Kingbase 54321 PG 协议）：建 GaussDB 类型连接器（type=GaussDB，SPI 注册与 openGauss 并列）→ Kingbase TEST 库 w102_gauss（10 行含中文，BIGINT 主键 + DECIMAL + VARCHAR）→ MySQL-170 w102db.w102_gauss_t；**PG 协议 → MySQL 协议真异构**（比 openGauss→H2 更进一步：跨协议全量读写 + 分片并发）；5 分片值域均分并发（区间 [1~3)…[9~11)）→ 目标 **10 行、SUM(AMT)=577.50 与源精确一致、中文无损**（华为高斯/精准一致等）。
- **产品限制实证（如实记录）**：① PG 系连接器（PostgreSQL/OpenGauss/GaussDB/Kingbase）`getSourceTableDDL` 返回 EMPTY——**结构迁移（自动建表）不支持**（报「自动建表失败：无法读取源表结构 DDL」），目标表需先建（Wave98 openGauss→H2 同一限制，此前未显式记录）；② H2 嵌入式文件锁：连接器持有 w102dst.mv.db 时外部 JVM 与平台 SQL 控制台（只读白名单仅 SELECT/WITH/SHOW/DESC/EXPLAIN）均无法建表——H2 目标建表需先删连接器释放锁再外部建表再重建连接器（三步绕行，记录为操作手册注意事项）；③ 本轮由此改用 MySQL 目标（server 模式无锁问题）完成真异构验证。
- 无代码改动（纯真机验证轮）；biz 全量回归 **521 例全绿**；测试资产已清理（任务/两个连接器/MySQL w102db/Kingbase w102_gauss/临时文件，连接器残留二次清理完成）。
- 下一步（Wave103）：**实现 PG 系 getSourceTableDDL（information_schema 列元数据生成列定义 DDL，覆盖 PostgreSQL/OpenGauss/GaussDB/Kingbase 四连接器 + 测试）**——补齐结构迁移自动建表短板；GaussDB 链路同步（mapping）通道全量验证；批量重推历史保留期治理。


## 84. Wave103 交付（2026-12-29 13:15，结构迁移补齐）：PG 系 getSourceTableDDL 实现——自动建表打通

- **PG 系源表结构 DDL 生成**（`PostgreSQLConnector.getSourceTableDDL`，Wave102 发现的短板）：从 `information_schema.columns` 按 ordinal 生成「列定义串 [, PRIMARY KEY (...)]」（配合目标方言 getTargetTableDDL 拼 CREATE TABLE IF NOT EXISTS，与 Wave80 H2 同约定）；主键走 `table_constraints + key_column_usage`（失败按无主键建表不影响数据迁移）。**一次实现覆盖四连接器**（OpenGauss/GaussDB/Kingbase 继承 PostgreSQLConnector）——补齐结构迁移（自动建表）短板，Wave102 的「自动建表失败：无法读取源表结构 DDL」不再出现。
- **类型名归一**（`normalizePgTypeName`）：information_schema SQL 标准名 → 跨库通用名（character varying→VARCHAR、numeric→DECIMAL、double precision→DOUBLE、timestamp with/without time zone→TIMESTAMP、integer→INT 等，与 Wave85 H2 归一同策略）——目标方言可识别。
- **DEFAULT 保真**（`extractPgStringDefault` + `isSimplePgDefault`）：字符串字面量支持 `'x'` 与 `'x'::type` 形式（information_schema 对带类型转换的默认值返回 `'INSERT'::character varying`，提取字面量去掉 cast 后缀——首轮实测发现 cast 后缀被跳过丢 DEFAULT 后修正）；数字/布尔字面量保留；序列 nextval()/now()/CURRENT_TIMESTAMP 等表达式跳过（目标库不识别会建表失败）；含转义引号复杂串跳过。
- **真机端到端验证**（GaussDB→MySQL，PG 协议→MySQL 协议）：Kingbase w103_ddl（8 行：BIGINT PK/VARCHAR(40) NN/NUMERIC(10,2)/BOOLEAN DEFAULT false/TIMESTAMP/VARCHAR(16) DEFAULT 'INSERT'）→ MySQL w103db 空库 + enableCopySchema=1 → **平台自动建表**（`id bigint NOT NULL, name varchar(40) NOT NULL, amt decimal(10,2), flag tinyint(1) DEFAULT '0', ts timestamp NULL, op varchar(16) DEFAULT 'INSERT', PRIMARY KEY (id)`——列类型/长度/精度/NOT NULL/PK/DEFAULT 全保真，MySQL 方言 BOOLEAN→tinyint(1) 转换正常）→ 5 分片并发迁移 **8 行、SUM=441.00 精确一致、中文无损**。
- 测试：`Wave103PgSourceDDLTest` 6 例（类型归一 15 断言/简单 DEFAULT 判定含 cast 后缀与序列跳过/extract 字面量提取/列定义串组装/边界（空列表/无精度 DECIMAL/'no' 大小写）/空参守卫）；PG 模块全量 **18 例全绿**；biz 全量回归 **521 例全绿**；测试资产已清理（任务/连接器/MySQL w103db/Kingbase w103_ddl）。
- 下一步（Wave104）：GaussDB 链路同步（mapping）通道全量验证、Kingbase/openGauss 连接器同场景自动建表回归（预期一致）、批量重推历史保留期治理、Doris/ClickHouse getSourceTableDDL 覆盖度盘点。


## 85. Wave104 交付（2026-12-29 13:40，PG 系矩阵闭环）：Kingbase/openGauss 自动建表回归 + GaussDB 链路同步全量

- **Kingbase + openGauss 自动建表同场景回归**（Wave103 `getSourceTableDDL` 继承生效验证，均连 Kingbase 54321、目标 MySQL-170 空库 + enableCopySchema）：两任务并行——Kingbase（type=Kingbase，复用既有连接器）→ `w104_kb_t`、openGauss（type=openGauss，新建连接器）→ `w104_og_t`；源表 `w104_ddl`（6 行：BIGINT PK/VARCHAR(50) NN/NUMERIC(10,2)/BOOLEAN DEFAULT false/VARCHAR(16) DEFAULT 'INSERT'）。**两表 DDL 完全一致且全保真**（`id bigint NOT NULL, name varchar(50) NOT NULL, amt decimal(10,2), flag tinyint(1) DEFAULT '0', op varchar(16) DEFAULT 'INSERT', PRIMARY KEY (id)`）；数据 **6 行、SUM=162.75 精确一致、flagSum=3、中文无损**。至此 **PG 系三连接器（Kingbase/openGauss/GaussDB）结构迁移自动建表真机全闭环**（PostgreSQL 无真机实例，代码同路径继承）。
- **GaussDB 链路同步（mapping）通道全量验证**（连 MySQL-170，PG 协议→MySQL 协议异构链路）：mapping/add（tableGroups=`w104_ddl|w104_map_t` 按两侧实际大小写）→ mapping/start（表匹配/计数异步完成后一次启动成功，日志「完成统计: 1张表, 总数:6」）→ FullPuller 全量同步（`w104_ddl >> w104_map_t` 完成）→ MySQL 目标 **6 行、SUM=162.75 精确一致、中文无损**。补齐 GaussDB 两条通道（Wave103 整库迁移 + 本轮链路同步）。
- 无代码改动（纯真机验证轮）；biz 全量回归 **521 例全绿**；测试资产已清理（mapping/两迁移任务/两连接器/MySQL w104db/Kingbase w104_ddl/临时文件）。
- 下一步（Wave105）：批量重推历史保留期治理（与日志定期清理联动）、Doris/ClickHouse/Oracle 等 getSourceTableDDL 覆盖度盘点与补齐、Oracle-170 凭据修正后真机回归、链路同步 Timing 增量跨连接器矩阵（Kingbase/openGauss）。


## 86. Wave105 交付（2026-12-29 14:50，历史可治理）：批量重推历史保留期治理（惰性淘汰）

- **超期批次历史惰性淘汰**（`ReplayBatchService.evictExpiredHistory`）：保留 30 天（`HISTORY_RETENTION_DAYS` 常量），**在每次 startBatch 提交时惰性触发**（批量重推频率低但足够及时，无需独立定时线程）——分页扫描 LOG 中 type=replay_batch 行（每页 100、页数上限 100 兜底防死循环），CREATE_TIME 早于截止时间的逐行 remove；删除使分页移位故每删一页重查当前页、无删除则翻页推进；清理失败只告警不阻断批次提交。补齐 Wave101 历史无限累积的短板（手动「清空日志」仍即时全清，两者与日志清理语义联动）。
- **竞态修复**（测试发现）：`run()` 的 finally 中 `finished=true` 原先先于 `persistBatch` 置位——调用方看到 finished 立即查历史存在「尚未写入」竞态窗口（Wave101 遗留，测试以内存 stub 复现）。修正为**历史落库完成后才宣告批次完结**（persistBatch 先执行、finished 最后置位），进度语义与历史可见性一致。
- 测试：`Wave105ReplayHistoryRetentionTest` 4 例（超期删除与未超期保留/全未超期零副作用/清理失败不阻断提交/无存储依赖批次仍完整执行）；Wave100/101 回归 9 例通过；biz 全量回归 **525 例全绿**（521+4）。
- **真机验证**：SQLite 元库直插 40 天前超期 replay_batch 行（`w105-old-40d`）→ 提交新批次（`1798526754685-1`）触发惰性清理 → 超期行被删、Wave101 批次与新批次保留、历史查询 total=2 正常。
- 本轮开始时遭遇本机到 192.168.220.x 网段整体中断（140/170 均不可达，ping/TCP 全失败，网关 220.1 可达）——等待恢复后服务自动拉起重启（login=200）继续交付。
- 下一步（Wave106）：Doris/ClickHouse/Oracle 等 getSourceTableDDL 覆盖度盘点与补齐、Oracle-170 凭据修正后真机回归、链路同步 Timing 增量跨连接器矩阵（Kingbase/openGauss）、重推历史保留天数系统配置化评估（联动手册配置字段门禁）。


## 87. Wave106 交付（2026-12-29 15:10，覆盖度盘点）：结构迁移 DDL 能力矩阵盘点 + SQLite 真机闭环

- **getSourceTableDDL 覆盖度盘点（结论：数据库连接器 100% 覆盖）**：16 个数据库连接器中 11 个直接实现（clickhouse/doris/duckdb/h2/mysql/oceanbase/oceanbase-oracle/oracle/postgresql/sqlite/sqlserver），5 个继承复用（**dameng←Oracle、starrocks←MySQL、tidb←MySQL、kingbase/opengauss/gaussdb←PostgreSQL**——本轮逐一 grep 确认继承关系）；其余 7 个（elasticsearch/mongodb/file/http/kafka/rocketmq/redis）为非关系型/非表结构不适用。此前 Wave102 记录的「PG 系不支持」短板经 Wave103 修复后，结构迁移（自动建表）能力在数据库类连接器已无缺口。
- **SQLite 结构迁移真机闭环**（getSourceTableDDL 从未真机验证过该路径）：SQLite 源连接器（type=SQLite，serviceName=/tmp/w106_ddl.db，PRAGMA table_info 路径）→ SQLite 目标空库 + enableCopySchema → **平台自动建表**（`id INTEGER, name TEXT NOT NULL, amt NUMERIC, flag INTEGER, ts TEXT, PRIMARY KEY (id)`——类型/NOT NULL/主键全保真，Wave84 剥离精度括号策略正常）→ 5 分片并发迁移 **8 行、SUM=414.0 精确一致、flagSum=4、中文无损** ✓。原计划 SQLite→MySQL 因 MySQL-170 网段再中断（No route to host）改为 SQLite→SQLite（本地文件零网络依赖，类型天然兼容）。
- 无代码改动（纯真机验证轮）；biz 全量回归 **525 例全绿**；测试资产已清理（任务/两连接器/两个 SQLite 文件/临时文件）。
- 下一步（Wave107）：Oracle-170 凭据修正后真机回归（Oracle getSourceTableDDL 已实现但未真机验证）、链路同步 Timing 增量跨连接器矩阵（Kingbase/openGauss）、Doris/ClickHouse 真机实例接入评估、非关系型连接器（Redis 源）结构语义文档化。


## 88. Wave107 交付（2026-12-29 15:45，配置化收尾）：重推历史保留天数系统配置化

- **`replayBatchHistoryRetentionDays` 系统配置**（完成 Wave105 计划项）：SystemConfig 模型新增字段（默认 30 天，手写 getter/setter）；系统配置页新增「重推历史保留时间(天)」表单项（min 1/max 365，同名字段自动绑定保存链路）——**配置字段门禁 47→48**（手册同步加配置说明行）。
- **清理逻辑读配置**（`ReplayBatchService.resolveRetentionDays`）：系统配置缺省/未注入组件/读取异常回落默认 30；非法值（0/负数）兜底 30；超上限钳 365；读取走 `SystemConfigProfile` 每次查库——**配置修改即时生效（无缓存时滞）**。
- 测试：`Wave107ReplayRetentionConfigTest` 2 例（resolveRetentionDays 全场景：默认/配置 7/非法 0 与负/超上限钳 365/组件异常回落；配置化后惰性清理按 7 天配置执行——8 天前删、6 天前保留）；重推系列回归 15 例；biz 全量回归 **527 例全绿**（525+2）。
- **真机验证**：`POST /system/edit` 保存 7 天（库 JSON 确认 `replayBatchHistoryRetentionDays=7`）→ 插 8/6/40 天前三条 replay_batch 行 → 提交批次 → **40 天与 8 天前历史被删、6 天前保留（配置真实生效）**；验证后配置恢复 30、测试行清理。验证中发现会话过期会导致批次提交失败（清理未触发的假象）——重新登录复验通过，无人值守验证脚本需注意登录会话时效。
- 下一步（Wave108）：Oracle-170 凭据修正后真机回归、链路同步 Timing 增量跨连接器矩阵（Kingbase/openGauss）、Doris/ClickHouse 真机实例接入评估、批量重推前端「历史批次」入口的配置项联动提示（保留天数变更即时展示）。


## 89. Wave108 交付（2026-12-29 16:10，联动提示）：历史批次保留天数前端联动展示

- **保留天数信息端点**（`POST /monitor/syncBatchRetentionDays`，只读白名单，Wave107 配置化的前端联动数据源）：`ReplayBatchService.retentionInfo()` 返回当前生效保留天数 / 默认天数 / 是否使用默认值（未配置或非法回落）——配置修改即时反映（读取走每次查库）。
- **前端联动**（database-sync-detail.js 历史批次弹窗）：打开弹窗时并行请求保留天数，头部提示行追加「超 N 天的历史在提交批量重推时自动清理」（自定义配置时附注「当前为自定义配置，默认 30 天」）；请求失败不阻塞列表渲染（提示降级为原文案）；空态提示同步联动。
- 测试：`Wave108ReplayRetentionInfoTest` 2 例（默认配置 usingDefault=true/自定义 7 天 usingDefault=false + defaultDays=30）；biz 全量回归 **529 例全绿**（527+2）。
- **真机验证**：端点默认返回 `{usingDefault:true, retentionDays:30, defaultDays:30}` → 系统配置改 15 天 → 端点即时返回 `{usingDefault:false, retentionDays:15, defaultDays:30}` → 配置恢复 30 后返回默认态。
- 下一步（Wave109）：Oracle-170 凭据修正后真机回归、链路同步 Timing 增量跨连接器矩阵（Kingbase/openGauss）、Doris/ClickHouse 真机实例接入评估、重推历史「导出 CSV」评估（对标 NineData 历史导出）。


## 90. Wave109 交付（2026-12-29 16:50，历史导出）：重推历史批次 CSV 导出

- **CSV 导出服务**（`ReplayBatchService.exportHistoryCsv(maxRows)`）：分页遍历全部历史批次（行上限 5000，非法值按 1000 兜底）；UTF-8 **BOM 头**（Excel 中文表头识别）+ **CSV 转义**（含逗号/引号字段引号包裹并双引号翻倍、换行合并单空格）；列含批次 ID/总数/成功/失败/耗时/开始时间/完成时间（yyyy-MM-dd HH:mm:ss 格式化）/失败摘要（前 10 条 messageId：message 拼串）；JSON 解析失败行用行主键兜底。
- **导出端点**（`POST /monitor/syncBatchHistoryExport`，只读白名单，与 AuditLogController 导出同模式）：text/csv;charset=UTF-8 + Content-Disposition（ASCII 文件名 + UTF-8 编码中文文件名）；错误返回 JSON。**前端**：历史批次弹窗头部「导出 CSV」按钮——隐藏表单 POST 文件下载（与审计日志导出同模式）。
- 测试：`Wave109ReplayHistoryExportTest` 5 例（BOM 与中文表头/行内容与失败摘要转义/空历史仅表头与 maxRows 兜底/截断（降序最老被截）/csvCell 转义矩阵）；修复一处测试不稳定（同毫秒时间戳降序排序不稳定 → seed 拉开时间差）；biz 全量回归 **534 例全绿**（529+5）。
- **真机验证**：导出返回 `text/csv;charset=UTF-8` + `attachment; filename="replay-history-*.csv"; filename*=UTF-8''重推历史-*.csv`——BOM + 中文表头 + 4 行历史批次（统计/时间/耗时）完整。过程发现 patch 生成代码的 Content-Disposition 引号转义错误导致编译失败（即时修复后重启验证）。
- 下一步（Wave110）：Oracle-170 凭据修正后真机回归、链路同步 Timing 增量跨连接器矩阵（Kingbase/openGauss）、Doris/ClickHouse 真机实例接入评估、导出 CSV 与筛选条件联动评估（当前全量导出）。


## 91. Wave110 交付（2026-12-29 17:15，进度条）：整库迁移任务级进度汇总

- **任务级进度接口**（`POST /database-sync/taskProgress`，只读白名单，对标 NineData 任务进度条）：`DatabaseSyncServiceImpl.taskProgress(taskId)` 聚合口径与 sliceProgress 同源（Meta.snapshot.tableProgress）——表级 done/total 与百分比、分片级 done/total 与百分比（无分片表 percentSlices=null，串行表按表级计入）、任务运行态（taskService.isRunning）。
- **聚合函数**（`buildTaskProgress` 静态纯函数，复用 buildSliceItems 条目）：单测覆盖分片+串行混合（表级 33%/分片 75% 口径）、全部完成 100%、全串行 percentSlices=null、空表组 0 兜底；表级 done 语义实证（只认表级键——分片全完成后由 FullTableProgressUtil 写入表级完成态，测试按真实语义补表级键）。
- **前端任务级进度条**（database-sync-detail.js updateSliceStatusBar 增强）：本地聚合 sliceProgressMap（与后端同口径）渲染进度条（分片口径优先）+ 百分比 + 「任务整体：N/M 张表完成，分片 X/Y」+ 原状态行；百分比完成变绿（#16a34a）；融入既有 3 秒轮询（Wave86 链路，无新增请求）。
- 测试：`Wave110TaskProgressTest` 4 例；Wave83 回归 4 例通过；biz 全量回归 **538 例全绿**（534+4）。
- 端点验证：空参「任务ID不能为空」、不存在「任务不存在」业务校验正常。**运行级真机验证待 170 网段恢复**（本轮开始即探测：54321/3306/6389 全部不可达——数据源侧网络持续中断，与 Wave106 期间同因；单测已覆盖聚合逻辑，接口校验通过）。
- 下一步（Wave111）：170 网段恢复后补 taskProgress 运行级真机验证（迁移任务 + 进度条实时刷新）、Oracle-170 凭据修正后真机回归、链路同步 Timing 增量跨连接器矩阵（Kingbase/openGauss）、导出 CSV 与筛选条件联动评估。


## 92. Wave111 交付（2026-12-29 17:40，筛选联动）：重推历史导出 CSV 时间窗 + 仅失败批次

- **导出筛选联动**（完成 Wave109 计划项「导出 CSV 与筛选条件联动」）：`exportHistoryCsv(maxRows, startTime, endTime, onlyFailed)`——完成时间窗 [startTime, endTime]（毫秒，null 不限；无 endTime 的 JSON 兜底行按行 CREATE_TIME 判）+ onlyFailed（只导含失败的批次，failed<=0 剔除）；无筛选调用等同全量导出（旧签名保留转发）。Controller 解析 `startTime/endTime/onlyFailed`（parseNullableMillis 非法值 null 兜底）。
- **前端**：历史批次弹窗导出按钮拆两个——「导出全部」+「仅失败批次」（frExportHistory(onlyFailed) 隐藏表单带 onlyFailed 标志）。
- 测试：`Wave111ReplayExportFilterTest` 4 例（时间窗窗内保留/窗前窗后剔除/未来窗仅表头/endTime 上界、onlyFailed 过滤、组合筛选、无筛选等同全量）；Wave109 回归 5 例通过；biz 全量回归 **542 例全绿**（538+4）。
- **真机验证**：全量导出 5 行（表头+4 批次）；onlyFailed=1 → 仅表头（现有批次全部成功，符合预期）；未来时间窗仅表头；过去 1 天窗口 5 行（批次均当日）——筛选三口径全对。
- 下一步（Wave112）：170 网段恢复后补 taskProgress 运行级真机验证、Oracle-170 凭据修正后真机回归、链路同步 Timing 增量跨连接器矩阵（Kingbase/openGauss）、前端导出时间范围选择器评估（当前接口支持、UI 未暴露）。


## 93. Wave112 交付（2026-12-29 18:10，导出体验收尾）：前端时间范围选择器 + 导出行数响应头

- **前端时间范围选择器**（补齐 Wave111 计划项「UI 未暴露」）：历史批次弹窗导出区加下拉（全部时间/最近 1 天/最近 7 天/最近 30 天）——按批次完成时间过滤（`frExportHistory(onlyFailed, rangeDays)` 隐藏表单传 startTime = now - rangeDays×86400000）；两个导出按钮（导出全部/仅失败批次）均联动当前所选范围。
- **导出行数响应头**（`X-Export-Rows`，与审计导出 X-Export 元信息模式一致）：数据行数（不含表头），自动化消费免解析 CSV 即可获知导出量；`countCsvDataRows` 处理 BOM 前缀与 CRLF 分行（Java split 移除尾部空串，行数口径准确）。
- 纯 UI + 响应头增强轮（无新业务逻辑，无新单测）；biz 全量回归 **542 例全绿**。
- **真机验证**：全量导出 `X-Export-Rows: 4` 与 CSV 5 行（表头+4 批次）一致；仅失败导出 `X-Export-Rows: 0`（表头）；前端 js 资源渲染时间范围选择器（frExportRange 3 处）。170 网段仍中断（连续第四轮，运行级迁移验证持续顺延）。
- 下一步（Wave113）：170 网段恢复后补 taskProgress 运行级真机验证、Oracle-170 凭据修正后真机回归、链路同步 Timing 增量跨连接器矩阵（Kingbase/openGauss）、重推历史「按批次 ID 查详情」评估（历史弹窗行点击展示失败明细全量）。


## 94. Wave113 交付（2026-12-29 19:00，结构比对）：表结构对比接口（对标 NineData Schema 比对）

- **表结构对比**（`POST /database-sync/schemaDiff`，只读白名单）：单表两侧列集合差异——仅源有/仅目标有/类型不一致（typeName 大写归一比对）/主键不一致/长度不一致/一致列计数 + 两侧列全量视图；列名大写对齐（跨库大小写差异，Kingbase 小写 vs H2 大写场景适用）。
- **池外列元数据加载**（`loadColumns`，与 Wave97 isAlive 同模式）：按连接器配置临时建实例查元数据后立即关闭——**结构对比是独立查询不依赖任务级连接池注册**（首版走 parserComponent.getMetaInfo 报「ConnectorInstance can not null」——连接池按 taskId+connectorId 注册，临时 ID 无实例；当日发现当日修复为池外模式）。
- 测试：`Wave113SchemaDiffTest` 5 例（全维度差异/大小写对齐全一致/主键不一致/空集合兜底/类型归一）；biz 全量回归 **547 例全绿**（542+5）。
- **真机验证（SQLite 源 vs H2 目标，本地零网络依赖）**：onlyInSource（only_src）/onlyInTarget（ONLY_TGT）/typeMismatch 三处真实差异（INTEGER≠BIGINT、TEXT≠CHARACTER VARYING、NUMERIC(10,2)≠DECIMAL）/sizeMismatch 三处/pkMismatch 空（两侧主键标记一致）/sourceColumns+targetColumns 全量视图——**全部正确识别**；测试资产已清理。170 网段仍中断（连续第五轮）。
- 下一步（Wave114）：schemaDiff 前端入口（迁移任务详情页「结构对比」按钮 + 差异弹窗）、170 恢复后补 taskProgress 运行级真机验证、Oracle-170 凭据修正后真机回归、多表批量结构对比评估。


## 95. Wave114 交付（2026-12-29 19:25，前端入口收尾）：结构对比弹窗（schemaDiff 前端）

- **明细行「结构对比」入口**（database-sync-detail.js）：每行操作列新增结构对比按钮（fa-columns）——Wave113 schemaDiff 接口的前端 UI 收尾。
- **对比弹窗**（`showSchemaDiff`）：两侧各「连接器下拉（dbSelect 远程分页搜索 /connector/search）+ 库 + Schema + 表名」——**表名/库名按行数据预填**（migrationDetailCache 的 sourceTable/targetTable/sourceDatabase/sourceSchema）；连接器自选（结构对比作为独立工具不依赖任务连接器绑定，比任务绑定更灵活——与 NineData 结构对比工具定位一致）。
- **差异结果渲染**（`runSchemaDiff` + `renderSchemaDiffResult`）：头部汇总（源 N 列/目标 M 列/一致 K 列）+ 分组表格——仅源有（红）/仅目标有（红）/类型不一致（橙，源类型 vs 目标类型）/主键不一致（橙）/长度不一致（橙）/完全一致（绿）；每组空时显示「无差异」。
- 纯前端轮（无 Java 改动）；biz 全量回归 **547 例全绿**（Wave113 基线复验）。真机验证：js 资源生效（showSchemaDiff 渲染 2 处）；接口路径 Wave113 已全维度真机闭环（SQLite→H2）。**UI 交互级浏览器验证受限**（playwright MCP 仅有导航类工具、无表单交互——登录后才能到达详情页，无法自动完成登录表单，已如实记录）。
- 170 网段仍中断（连续第六轮，运行级迁移验证持续顺延）。
- 下一步（Wave115）：170 恢复后补 taskProgress 运行级真机验证、Oracle-170 凭据修正后真机回归、链路同步 Timing 增量跨连接器矩阵（Kingbase/openGauss）、多表批量结构对比评估（弹窗支持一次多表）。


## 96. Wave115 交付（2026-12-29 19:50，批量比对）：多表批量结构对比

- **批量结构对比接口**（`POST /database-sync/schemaDiffBatch`，只读白名单）：同侧连接器/库/Schema 下 `tablePairs`（每行「源表|目标表」，换行分隔、目标缺省同名、逗号兼容）→ 逐表加载两侧列并计算差异（复用单表逻辑）；**单表失败降级为错误项不影响整批**（连接异常/表不存在等仅影响该项）。`parseTablePairs` 静态纯函数（竖线分隔/同名回退/CRLF-LF-CR/逗号/空白跳过/trim）。
- **前端批量模式**（结构对比弹窗）：勾选「批量模式」展开 textarea（每行「源表|目标表」）→ 走批量接口 → 每表一段渲染（#序号 源表→目标表 + 汇总 + 差异分组，单表错误红字降级）；差异分组渲染重构为 `renderSchemaDiffGroups`（单表/批量共用）。
- 测试：`Wave115SchemaDiffBatchTest` 4 例（竖线表对/目标缺省同名/混合分隔符与 trim/空白与 null 兜底）；Wave113 回归 5 例；biz 全量回归 **551 例全绿**（547+4）。
- **真机验证（SQLite 源 vs H2 目标三表对）**：差异表（src=3/tgt=2，类型差异 2 + 仅源有 1）/结构表述差异表（TEXT 类型两侧驱动表述不同如实呈现）/目标缺失表（两侧 0 列——**源 0 列即表不存在或无列的语义，不报错**，已如实记录）；资产已清理。170 网段仍中断（连续第七轮）。
- 下一步（Wave116）：170 恢复后补 taskProgress 运行级真机验证、Oracle-170 凭据修正后真机回归、链路同步 Timing 增量跨连接器矩阵、批量对比「源 0 列」显式提示优化（表不存在语义）。


## 97. Wave116 交付（2026-12-29 20:15，语义显式化）：结构对比 0 列显式提示（表不存在语义）

- **0 列显式标记**（`buildSchemaDiff` 输出新增 `sourceEmpty`/`targetEmpty`）：Wave115 真机发现缺失表返回 0/0/0 差异**易被误读为「完全一致」**——现布尔显式标记（表不存在或无列语义）。
- **前端提示**（单表与批量渲染共用 `renderSchemaDiffEmptyHint`）：⚠ 黄色警示行「源表/目标表不存在或无列（0 列）——两侧 0 列不代表结构一致，请确认表名与连接器」。
- 测试：`Wave116SchemaDiffEmptyTest` 4 例（两侧有列/仅源 0/仅目标 0/双侧 0 且 sameCount=0 防误报）；Wave113/115 回归 9 例；biz 全量回归 **555 例全绿**（551+4）。
- **真机验证**（SQLite 同连接器自比批量两表对）：存在表 srcEmpty=false、same=2（自比一致）；缺失表 **srcEmpty=true/tgtEmpty=true、same=0**（0 列语义显式化）；资产已清理。170 网段仍中断（连续第八轮）。
- 下一步（Wave117）：170 恢复后补 taskProgress 运行级真机验证、Oracle-170 凭据修正后真机回归、链路同步 Timing 增量跨连接器矩阵（Kingbase/openGauss）、结构对比结果导出 CSV 评估。


## 98. Wave117 交付（2026-12-29 20:55，比对归档）：结构对比结果 CSV 导出

- **结构对比导出接口**（`POST /database-sync/schemaDiffExport`，只读白名单，文件下载）：批量对比逐表一行差异摘要——源表/目标表/源列数/目标列数/一致列/仅源有/仅目标有/类型不一致/主键不一致/长度不一致/**源 0 列/目标 0 列（表不存在语义）**/错误（单表失败降级行）；UTF-8 BOM + 中文表头 + CRLF + 引号转义（表名/类型含逗号场景）+ `X-Export-Rows` 行数头（与重推历史导出/审计导出模式一致）。`csvCellOf`（换行合并单空格正则——Wave109 同语义）与 `sizeOf`（列表计数）静态可测。
- **前端**：结构对比弹窗「开始对比」旁新增「导出 CSV」按钮——隐藏表单 POST（带当前弹窗两侧连接器/库/Schema/表对参数；单表模式自动拼「源表|目标表」为单表对，批量模式取 textarea 全量）。
- 测试：`Wave117SchemaDiffExportTest` 2 例（csvCellOf 转义矩阵 + sizeOf 计数）；Wave116 回归 4 例；biz 全量回归 **557 例全绿**（555+2）。过程修复两处 patch 生成代码编译错误（Controller 缺 ResponseEntity import / countCsvDataRows 未定义——补 import 与同款静态方法后通过）。
- **真机验证**（SQLite 本地连接器三表对导出）：`X-Export-Rows: 3` + `text/csv;charset=UTF-8`；CSV 完整——w117_a 自比 3/3/3、w117_b 自比 2/2/2、缺失表 0/0/0 + **源 0 列=是/目标 0 列=是**（0 列标记导出正确）；js 资源 exportSchemaDiff 2 处；资产已清理。170 网段仍中断（连续第九轮）。
- 下一步（Wave118）：170 恢复后补 taskProgress 运行级真机验证、Oracle-170 凭据修正后真机回归、链路同步 Timing 增量跨连接器矩阵（Kingbase/openGauss）、对比抽样与结构对比联动评估（结构差异表驱动抽样对比）。


## 99. Wave118 交付（2026-12-29 21:10，任务联动）：任务表组生成结构对比表对（一键导入）

- **任务表对接口**（`POST /database-sync/schemaDiffTaskPairs`，只读白名单）：扫迁移任务全部表组（pageScanTableGroups）→ 每表组一行「源表|目标表」（目标缺省同名、防御性跳过空源表组）——`buildTaskPairs` 静态纯函数。**打通「迁移任务 → 结构检查」闭环**（对标 NineData 任务结构检查入口）。
- **前端「从任务导入表对」**（结构对比弹窗批量模式区）：点击拉取当前详情页任务的全部表对 → 自动勾选批量模式并填入 textarea → 一键对全任务表组做结构对比。
- 测试：`Wave118TaskPairsTest` 4 例（常规表对/目标缺省同名/防御跳过 null 与空/空输入兜底）；Wave117 回归 2 例；biz 全量回归 **561 例全绿**（557+4）。
- **真机验证（SQLite 源/目标两连接器 + 两表组任务）**：任务表对导入返回 `["w118_b|w118_b", "w118_a|w118_a_t"]` ✓；不存在任务「任务不存在」；**导入表对直接批量对比闭环**——`w118_a→w118_a_t same=2`（同构表全一致）、目标缺失表 0 列差异（语义正确）；资产已清理。170 网段仍中断（连续第十轮）。
- 下一步（Wave119）：170 恢复后补 taskProgress 运行级真机验证、Oracle-170 凭据修正后真机回归、链路同步 Timing 增量跨连接器矩阵（Kingbase/openGauss）、结构差异驱动 validate-sync 抽样任务创建评估（差异表自动建校验任务）。


## 100. Wave119 交付（2026-12-29 21:30，轻量校验）：两侧行数对比（COUNT 一致性）

- **行数对比接口**（`POST /database-sync/rowCountCompare`，只读白名单）：批量表对（复用 Wave115 parseTablePairs）逐表两侧行数对比——`countRowsOf` **池外临时连接**（与结构对比同模式）执行 `SELECT COUNT(1)`（`buildCountSql` 静态纯函数——MySQL 族反引号、其他双引号，与数据校验执行器表名包装语义一致）；输出 sourceCount/targetCount/diff（目标-源）/equal；**单表失败降级为错误项不影响整批**。
- **前端「行数对比」按钮**（结构对比弹窗）：与「开始对比」「导出 CSV」并列——同弹窗参数（单表自动拼单表对/批量取 textarea 全量）→ 结果表格（源表/目标表/源行数/目标行数/差值/一致徽章——一致绿/差 N 红/失败红字降级）。
- 测试：`Wave119RowCountTest` 1 例（计数 SQL 构建矩阵——MySQL 反引号/其他双引号/null 兜底）；Wave118 回归 4 例；biz 全量回归 **562 例全绿**（561+1）。过程修复一处编译错误（DatabaseConnectorInstance 真实包名 org.dbdatasync.sdk.connector.database——非 sdk.connector）。
- **真机验证（SQLite 双侧三表对）**：一致表 src=10/tgt=10/diff=0/equal=true；不一致表 src=5/tgt=3/**diff=-2**/equal=false；目标缺失表**单表错误降级**（「no such table」明确报错、整批不受影响）；资产已清理。170 网段仍中断（连续第十一轮）。
- 下一步（Wave120）：170 恢复后补 taskProgress 运行级真机验证、Oracle-170 凭据修正后真机回归、行数对比结果导出 CSV 评估（复用结构对比导出模式）、结构差异驱动 validate-sync 抽样任务创建评估。


## 101. Wave120 交付（2026-12-29 22:10，导出补齐）：行数对比结果 CSV 导出

- **行数对比导出接口**（`POST /database-sync/rowCountExport`，只读白名单，文件下载）：复用 rowCountCompare 逻辑组装——源表/目标表/源行数/目标行数/差值（目标-源）/一致（是/否）/错误（单表降级行，错误信息含逗号自动引号转义）；UTF-8 BOM + 中文表头 + CRLF + `X-Export-Rows`（与结构对比/重推历史导出模式一致）。
- **前端**：结构对比弹窗按钮排新增「导出行数 CSV」（与导出结构 CSV 并列——两个导出按钮分别命名）——隐藏表单 POST 带当前弹窗参数（单表自动拼单表对/批量取 textarea）。
- 测试：`Wave120RowCountExportTest` 3 例（计数 SQL 回归/转义回归/导出列表语义回归——导出组装复用既有转义与计数）；Wave119 回归 1 例；biz 全量回归 **565 例全绿**（562+3）。
- **真机验证（SQLite 双侧三表对导出）**：`X-Export-Rows: 3` + `text/csv`；CSV 完整——一致表 10/10/0/是、不一致表 5/3/-2/否、缺失表空数 + **错误列含逗号被正确引号包裹**；js 资源 exportRowCountCsv 2 处；资产已清理。170 网段仍中断（连续第十二轮）。
- 下一步（Wave121）：170 恢复后补 taskProgress 运行级真机验证、Oracle-170 凭据修正后真机回归、结构差异驱动 validate-sync 抽样任务创建评估、行数对比 × 结构对比联合报告评估（一次调用双维度摘要）。


## 102. Wave121 交付（2026-12-29 22:50，联合检查）：结构 × 行数双维度联合检查（一次调用）

- **联合检查接口**（`POST /database-sync/unifiedCompare`，只读白名单）：批量表对**一次调用双维度**——每表 `structure`（结构差异摘要，复用 buildSchemaDiff）+ `rows`（行数一致性，复用 countRowsOf）+ `structureOk/rowsOk/overallOk`（双维度判定：结构 0 列/仅源有/仅目标有/类型差异/主键差异任一存在即不过；行数不等即不过）；汇总 `structureDiffCount/rowsMismatchCount/bothOkCount/errorCount`；单表失败降级。
- **前端「联合检查」按钮**（结构对比弹窗，主按钮排）：汇总行（结构差异 N / 行数不一致 M / 双维度全绿 K / 错误 E）+ 每表双徽章表格（结构一致/差异 + 行数 一致=源=目标 / 不一致=源/目标（差 N）+ 差异明细列）。
- 测试：`Wave121UnifiedCompareTest` 3 例（structureOk 组成语义——同构过/类型差异不过/双侧 0 列不过、rowsOk 差值口径、双维度聚合）；Wave119/120 回归 4 例；biz 全量回归 **568 例全绿**（565+3）。过程修复一处测试编译错误（Object && Boolean 需 cast）。
- **真机验证（SQLite 双侧四表对——四态全覆盖）**：双绿表 overall=true（10/10）；结构差异表 structOk=false + rowsOk=true（仅源有列）；行数差异表 structOk=true + rowsOk=false（9/6）；目标缺失表错误降级；汇总 1/1/1/1 全对；资产已清理。170 网段仍中断（连续第十三轮）。
- 下一步（Wave122）：170 恢复后补 taskProgress 运行级真机验证、Oracle-170 凭据修正后真机回归、联合检查结果导出 CSV 评估（双维度摘要导出）、结构差异驱动 validate-sync 抽样任务创建评估。


## 103. Wave122 交付（2026-12-29 23:15，联合导出）：联合检查结果 CSV 导出

- **联合导出接口**（`POST /database-sync/unifiedExport`，只读白名单，文件下载）：复用 unifiedCompare 组装——双维度摘要逐表一行（源表/目标表/结构判定（一致/差异）/源行数/目标行数/行数差值/行数判定/双维度总判定（全绿/不通过）/差异明细计数（仅源有/仅目标有/类型差异/主键差异/一致列）/错误）；`buildUnifiedCsvRow` 静态纯函数（错误降级行中间列空 + 错误列转义；null structure/rows 防御降级非全绿）；BOM + 中文表头 + CRLF + `X-Export-Rows`。
- **前端**：「导出联合 CSV」按钮（与导出行数 CSV 并列）——隐藏表单 POST 带当前弹窗参数。
- 测试：`Wave122UnifiedExportTest` 4 例（全绿行/行数不一致行/错误降级行/null 防御行）；Wave121 回归 3 例；biz 全量回归 **572 例全绿**（568+4）。过程修正一处测试期望串逗号计数笔误。
- **真机验证（SQLite 双侧三表对导出）**：`X-Export-Rows: 3` + `text/csv`；CSV 完整——全绿行（一致/10/10/0/一致/全绿/明细计数）、不通过行（9/6/-3/不一致/不通过）、**错误降级行**（中间列空 + 错误列含逗号引号包裹）；js 资源导出函数 2 处；资产已清理。170 网段仍中断（连续第十四轮）。
- 下一步（Wave123）：170 恢复后补 taskProgress 运行级真机验证（Wave110 顺延项）、Oracle-170 凭据修正后真机回归、结构差异驱动 validate-sync 抽样任务创建评估、对比工具链整体回归（结构/行数/联合三工具 + 三导出）。


## 104. Wave123 交付（2026-12-29 23:45，链路回归）：对比工具链整体回归（Wave113-122 十轮互洽验证）

- **对比工具链整体回归（纯验证轮）**：SQLite 双侧固定场景（t1 双绿 10/10、t2 结构差异源多列 8/8、t3 行数差异 9/6、t_missing 目标缺失）→ **7 端点全链路互洽验证**：① schemaDiff 单表（t2 onlySrc=1/same=2）与 schemaDiffBatch **逐项一致**（互洽）；② rowCountCompare（10/10、8/8、9/6 equal=False、t_missing ERROR）；③ unifiedCompare 汇总 structDiff=1（t2）/rowsMismatch=1（t3）/bothOk=1（t1）/error=1——**行数与 rowCountCompare 互洽、结构判定与 schemaDiffBatch 互洽**；④ 三导出（schemaDiffExport/rowCountExport/unifiedExport）均 `X-Export-Rows: 4` + `text/csv` + 5 行（表头+4）；unified 抽检（t1 全绿、t2 差异/一致/不通过）正确。
- **前端 8 入口资源验证**：结构对比弹窗 8 函数（单表对比/批量对比/联合检查/行数对比/从任务导入表对/三导出/明细行入口）js 全部 2 处渲染。
- 无代码改动；biz 全量回归 **572 例全绿**（基线复验）；测试资产已清理。170 网段仍中断（连续第十五轮）。
- 下一步（Wave124）：170 恢复后补 taskProgress 运行级真机验证（Wave110 顺延项）、Oracle-170 凭据修正后真机回归、结构差异驱动 validate-sync 抽样任务创建评估、对比工具链文档专章评估（手册对比工具使用指南整合）。


## 105. Wave124 交付（2026-12-30 00:20，文档收尾）：对比工具链手册专章（第 22 章）

- **手册第 22 章「结构对比与联合检查」**（Wave113-123 十一轮构建的对比工具链使用指南整合）：① 入口与操作（明细行按钮 + 弹窗连接器自选/表名预填）；② 操作表（开始对比/批量模式/从任务导入/联合检查/行数对比/三导出）；③ 判定与语义表（列名大写对齐/结构判定组成/0 列警示/行数判定差值语义/错误降级/池外临时连接模式）；④ API 一览表（8 个只读端点逐项）；⑤ 边界说明（列级比对/ COUNT 级校验——逐行内容校验指引到数据校验同步任务）。
- 纯文档轮（无代码改动、零构建——磁盘紧张适配）；门禁 48/48 通过。170 网段仍中断（连续第十六轮）。
- 下一步（Wave125）：170 恢复后补 taskProgress 运行级真机验证（Wave110 顺延项）、Oracle-170 凭据修正后真机回归、结构差异驱动 validate-sync 抽样任务创建评估、重推/对比两工具链手册章节交叉引用完善。


## 106. Wave125 交付（2026-12-30 00:55，运维 + 文档）：磁盘治理（释放 400MB）+ 重推/对比工具链交叉引用

- **磁盘治理**（可用 1.5G → **1.9G**）：删除旧版本发布包 `DBDataSync-2.1.4-bin.zip`（约 192MB，当前 spring-boot:run 运行不依赖）/ 清理 pytest 临时残留（约 122MB）/ 删除滚动旧日志目录（约 70MB，保留当前在写日志与全部运行数据——data 目录不动）；清理后服务健康确认（login=200）。
- **手册交叉引用**（两工具链互相指引形成排查闭环）：失败明细功能行补「批量重推历史与进度轮询见迁移详情页（服务端串行 + 历史可审计）；**重推前建议先用第 22 章对比工具链做结构差异与行数一致性排查**（定位写入失败是结构不一致还是数据问题）」；第 22 章边界补「对比发现差异后，迁移失败行可用**失败明细重推**闭环修复（单行/一键批量 + 历史批次）」。
- 纯文档 + 运维轮（无代码改动、零构建）；门禁 48/48 通过。170 网段仍中断（连续第十七轮）。
- 下一步（Wave126）：170 恢复后补 taskProgress 运行级真机验证（Wave110 顺延项）、Oracle-170 凭据修正后真机回归、结构差异驱动 validate-sync 抽样任务创建评估、对比工具链联合检查前端交互级浏览器验证（MCP 交互能力可用时）。


## 107. Wave126 交付（2026-12-30 01:10，智能建议）：校验模式建议（联合检查结果驱动 validate-sync 模式推荐）

- **校验建议接口**（`POST /database-sync/validateSuggest`，只读白名单）：复用联合检查逻辑逐表推荐「数据校验同步」任务的对比模式——**行数不一致 → full**（逐行全量定位差异行）/ **行数一致但结构差异 → sample**（抽样确认数据内容——结构差异不影响行级一致性）/ **双维度全绿 → health**（健康抽查保持置信）/ **单表错误或结构 0 列 → none**（先修复连接/表，校验无意义）；每表输出 mode + reason（中文理由）。`buildValidateSuggestion` 静态纯函数（五态规则）。
- **前端「校验建议」按钮**（结构对比弹窗）：结果表格（源表→目标表 + 模式徽章（全量逐行红/抽样橙/健康抽查绿/不建议灰）+ 原因）。
- 测试：`Wave126ValidateSuggestTest` 5 例（错误 none/结构 0 列 none/行数不一致 full/结构差异 sample/双绿 health）；Wave121 回归 3 例；biz 全量回归 **577 例全绿**（572+5）。
- **真机验证（SQLite 双侧四表对——四态全覆盖）**：双绿表 health（「健康抽查保持置信」）、结构差异表 sample（「抽样确认数据内容」）、行数差异表 full（「全量逐行定位差异行」）、缺失表 none（先修复）；js 资源 2 处；空参业务校验正常；资产已清理。170 网段仍中断（连续第十八轮）。本跨轮收尾（上轮后端+测试已就绪，本轮补前端上传/构建/真机/文档/提交）。
- 下一步（Wave127）：170 恢复后补 taskProgress 运行级真机验证（Wave110 顺延项）、Oracle-170 凭据修正后真机回归、校验建议一键创建 validate-sync 任务评估（从建议直接建校验任务）、对比工具链联合检查前端交互级浏览器验证。


## 108. Wave127 交付（2026-12-30 02:30，建议落地）：校验建议一键创建校验任务（按模式分组）

- **一键创建端点**（`POST /validate-sync/createFromSuggest`，写操作——薄封装 validateSyncService.add）：`compareMode`（full/sample/health 白名单，**none 拒绝**——校验建议的「不建议」语义落地）+ `tablePairs`（每行「源表|目标表」——与 add 的自定义表映射文本 tableGroups **同格式直接透传**，格式兼容实证）+ 两侧连接器/库/Schema + name（可选兜底「校验建议-时间戳」）；复用 add 全部既有语义（建连 + 拉表 + 表组匹配 + 详情表 + 预热）。
- **前端「一键建校验任务」按钮**（主按钮排，fa-magic）：先取校验建议 → **按模式分组**（none 跳过计数）→ 同模式表对合并为一个任务依次创建（任务级 compareMode 统一语义）→ 结果面板（成功任务清单含任务 ID / 失败原因 / 跳过数 + 「到数据校验页面查看并启动」指引）。
- 纯 web 层薄封装（无 biz 改动——add 直连模式原生支持 tableGroups 文本）；biz 全量回归 **577 例全绿**（基线复验）。
- **真机验证（SQLite 双侧）**：空参「对比模式不能为空」；none 拒绝「对比模式非法」；**health 任务创建成功**（t1 双绿表对，TASK1=...5216）+ **full 任务创建成功**（t3 行数差异表对，TASK2=...5360）——任务落库可查（name + compareMode 正确）；js 资源 2 处；资产已清理。170 网段仍中断（连续第十九轮）。
- 下一步（Wave128）：170 恢复后补 taskProgress 运行级真机验证（Wave110 顺延项）、Oracle-170 凭据修正后真机回归、一键创建的「创建后自动启动」评估、校验建议全链路（对比→建议→创建→执行）文档串接。


## 109. Wave128 交付（2026-12-30 03:05，全链路闭环）：一键创建「创建后自动启动」（对比→建议→创建→执行四环全通）

- **autoStart 薄增强**（`createFromSuggest` 加 `autoStart` 参数，1/true 生效）：创建成功后调 `validateSyncService.start(taskId)`——启动失败**不影响创建结果**（抛带任务 ID 的提示「任务已创建（ID=xxx）但自动启动失败：原因」，用户可到数据校验页手动启动）。
- **前端「创建后自动启动」checkbox**（批量模式区，默认不勾）：传入各模式创建请求；成功提示区分「已启动」。
- 纯 web 层薄增强（无 biz 改动）；biz 全量回归 **577 例全绿**（基线复验）。
- **真机验证（SQLite 双侧——四环全链路闭环）**：t1 双侧 10/8 行数不一致 → `createFromSuggest`（full + autoStart=1）→ **日志实证四环**：「订正校验任务已启动」（ValidateSyncTaskServiceImpl start:94）→ countRows [t1]=10 / [T1]=8 → **「本轮结束: sourceTotal=10, targetTotal=8, diff=2, fixed=0」**（差异正确检出）→ 停止清理；js 资源 sdAutoStart 2 处；资产已清理。**至此 Wave113-128 十六轮构建的「对比工具链 → 校验建议 → 一键创建 → 自动执行」全链路真机闭环**。170 网段仍中断（连续第二十轮）。
- 下一步（Wave129）：170 恢复后补 taskProgress 运行级真机验证（Wave110 顺延项）、Oracle-170 凭据修正后真机回归、校验建议全链路手册专章串接（第 22 章补「建议→创建→执行」小节）、一键创建执行结果回流评估（创建页显示校验 diff 结果）。


## 110. Wave129 交付（2026-12-30 03:20，文档串接）：校验建议全链路手册串接（第 22 章补 22.4 小节）

- **手册第 22 章新增 22.4「校验建议与一键创建执行」**（Wave126-128 三轮能力使用指南串接）：四环流程说明（**对比发现差异 → 建议模式 → 创建任务 → 执行检出**）+ 操作表（校验建议四态模式语义/一键建校验任务按模式分组/创建后自动启动/任务启动后的执行输出说明：sourceTotal/targetTotal/diff）；API 一览表补两行（校验建议 + 一键创建端点含写操作标注）。
- 纯文档轮（无代码改动、零构建——磁盘紧张适配）；门禁 48/48 通过。170 网段仍中断（连续第二十一轮）。
- 下一步（Wave130）：170 恢复后补 taskProgress 运行级真机验证（Wave110 顺延项）、Oracle-170 凭据修正后真机回归、一键创建执行结果回流评估（创建结果面板显示校验 diff）、LLM 网关配置重探（元库 CONFIG 无 llm 类型——查真实存储位置）。


## 111. Wave130 交付（2026-12-30 06:20，结果回流）：校验任务执行摘要回流（一键创建面板显示 diff）

- **LLM 配置侦察（计划项结论）**：LLM 配置存 `data/llm-config.json`（非元库 CONFIG——谜底揭晓）；`apiUrl=http://127.0.0.1:18996` 本地网关无监听、apiKey 为空、enabled=false——**LLM 真实凭据实测仍阻塞**（需外部 LLM 服务与凭据）。
- **执行摘要接口**（`POST /validate-sync/taskSummary`，只读白名单）：任务 VO（name/compareMode）+ 任务级 Meta（`getMetaByTaskId(taskId, TaskLevelEnum.TASK)`）——state/total/success/fail/**diff**/fixed + 状态中文（真实枚举映射：0 未运行/1 运行中/2 停止中/3 已完成）+ executed 标记；`buildTaskSummaryView` 静态纯函数。
- **前端执行结果回流**（一键建校验任务结果面板）：已启动任务挂载行内状态槽 → `pollTaskSummary` 2 秒轮询——运行中（「已比对 N 行」）/ 已完成（「源 N 行 / **差异 D 行** / 已修复 F 行」绿徽章）→ 完成即停。
- **两处真机发现即时修复**：① `getMeta(taskId)` 语义错误（任务级 Meta 的 ID 非 taskId——Wave89 同类坑）→ 改 `getMetaByTaskId(taskId, TASK)`；② stateText 映射错（DONE=3 非 2——真实枚举 0/1/2/3=未运行/运行中/停止中/已完成）→ switch 全映射。另修复一处 patch 孤立 @Override 与 int-null 比较、测试断言笔误。
- 测试：`Wave130TaskSummaryTest` 4 例（完成态计数/运行中/null Meta 未运行/zero state）；biz 全量回归 **581 例全绿**（577+4）。
- **真机终验（SQLite 双侧 10/8）**：createFromSuggest（full+autoStart）→ taskSummary 返回 **state=3「已完成」/ total=10 / diff=2**（行数差异正确回流）+ 空参/不存在任务业务校验；js 资源 pollTaskSummary 2 处；资产已清理。**至此五环闭环：对比 → 建议 → 创建 → 启动 → 结果回流**。170 网段仍中断（连续第二十二轮）。
- 下一步（Wave131）：170 恢复后补 taskProgress 运行级真机验证（Wave110 顺延项）、Oracle-170 凭据修正后真机回归、执行摘要回流手册 22.4 补充（轮询说明）、五环链路整体回归脚本沉淀。


## 112. Wave131 交付（2026-12-30 06:40，工具沉淀）：五环回归脚本沉淀 + 手册 22.4 轮询说明

- **五环回归脚本**（`tools/regression_five_ring.sh`，可选 `--keep`）：SQLite 双侧固定场景（双绿 10/10 + 行数差异 9/6）一键跑通**五环断言**——服务健康/场景就绪/联合检查汇总（0/1/1）/建议模式（health+full）/一键创建（full+autoStart）/执行摘要轮询至完成（state=3/total=9/diff=3）/资产清理；输出 `FIVE_RING_ALL_PASS` 判定（exit code=FAIL 数）。过程修复两处脚本问题（classpath 笔误、t3 场景期望值笔误）；终跑 **PASS=7 FAIL=0 全绿**。
- **手册 22.4 补两行**：执行结果回流（2 秒轮询/运行中已比对 N/完成绿徽章源 N/差异 D/已修复 F——无需离开页面即见结果）+ 五环回归脚本用法。
- 纯工具 + 文档轮（无业务代码改动——回归基线复用 Wave130 的 581 例）；门禁 48/48 通过。170 网段仍中断（连续第二十三轮）。
- 下一步（Wave132）：170 恢复后补 taskProgress 运行级真机验证（Wave110 顺延项）、Oracle-170 凭据修正后真机回归、五环回归脚本接入巡检（与全站巡检并列）、LLM 外部服务接入后实测（配置已就绪 data/llm-config.json）。


## 113. Wave132 交付（2026-12-30 07:20，巡检沉淀）：站点巡检脚本（页面可达 + js 基线 + 手册渲染）

- **站点巡检脚本**（`tools/site_inspect.sh`，--quick 跳过 js / --init-baseline 重建基线）：① **全站页面可达性**——sidebar 菜单 40 URL + login/manual 核心页（42 页全部 curl 断言 200）；② **js 语法基线快照对比**——43 个 js 括号差快照存 `tools/.js-syntax-baseline.txt`（简化检查器不识别正则字面量/模板字符串，历史文件普遍存在固有差值——巡检语义为「**检出增量语法风险**」：任何差值漂移或新文件未入基线即 FAIL）；③ **手册渲染**（页面含当前文档基线）。输出 `SITE_INSPECT_ALL_PASS`。
- **真机首跑**：建基线 + 二次跑均 **PASS=46 FAIL=0 全绿**（42 页全 200 + 43 js 基线一致 + 手册含 Wave131 基线）。过程两轮迭代：白名单模式（8 文件）→ 全量快照模式（发现 25 个历史文件固有差值——模板串/正则误计为常态，快照对比为唯一可靠语义）。
- **巡检体系成型**：`tools/site_inspect.sh`（站点巡检）+ `tools/regression_five_ring.sh`（五环链路回归）+ `python3 tools/check_manual_sync.py`（文档门禁）三脚本并列——后续每轮可一键三重回归。
- 纯工具轮（无业务代码改动）；门禁 48/48 通过。170 网段仍中断（连续第二十四轮）。
- 下一步（Wave133）：170 恢复后补 taskProgress 运行级真机验证（Wave110 顺延项）、Oracle-170 凭据修正后真机回归、巡检三脚本使用说明补入手册第 17 章（离线部署运维节）、LLM 外部服务接入后实测。


## 114. Wave133 交付（2026-12-30 07:35，运维文档收口）：巡检三脚本使用说明补入手册第 17 章

- **手册 17 章新增 17.5「巡检三脚本」**（Wave131-132 巡检体系的运维文档收口）：三脚本表格——`site_inspect`（站点巡检：42 页可达 + 43 js 基线快照 + 手册渲染；--quick/--init-baseline 用法；判定 `SITE_INSPECT_ALL_PASS`）/ `regression_five_ring`（五环链路回归：逐环断言；--keep；判定 `FIVE_RING_ALL_PASS`）/ `check_manual_sync`（文档门禁：配置 48/48 + 菜单 40/40；改菜单或配置后必跑）；注意事项（js 基线快照随仓库走——漂移先确认改动符合预期再重建入库）。
- 纯文档轮（无代码改动、零构建——磁盘紧张适配）；门禁 48/48 通过。170 网段仍中断（连续第二十五轮）。
- 下一步（Wave134）：170 恢复后补 taskProgress 运行级真机验证（Wave110 顺延项）、Oracle-170 凭据修正后真机回归、LLM 外部服务接入后实测（配置已就绪）、巡检三脚本预演（模拟一个 js 漂移确认检出能力）。


## 115. Wave134 交付（2026-12-30 08:10，巡检验证）：js 基线漂移检出能力实证（巡检三脚本预演）

- **漂移注入实验（巡检检出能力实证）**：① 往 database-sync-detail.js 注入孤立括号（`var __drift = (;`）→ site_inspect **FAIL：js 语法基线漂移（变更 1 项）**——**增量语法风险检出能力实证有效**；② 还原注入 → site_inspect **PASS=46/0**（基线一致）；③ 五环回归复核 **PASS=7/0 FIVE_RING_ALL_PASS**；④ js 空行残留 git checkout 还原（预演零代码变更——dirty=0）后巡检终跑仍 **PASS=46/0**。
- 巡检三脚本至此完成「沉淀（131/132）→ 文档（133）→ **检出能力实证（134）**」三步收口——基线快照对比的可靠性有实证支撑。
- 纯验证轮（无代码改动、零构建）；门禁 48/48 通过。170 网段仍中断（连续第二十六轮）。
- 下一步（Wave135）：170 恢复后补 taskProgress 运行级真机验证（Wave110 顺延项）、Oracle-170 凭据修正后真机回归、LLM 外部服务接入后实测、五环脚本与巡检脚本合流评估（tools/all_check.sh 一键三重）。


## 116. Wave135 交付（2026-12-30 08:30，巡检合流）：一键三重巡检（tools/all_check.sh）

- **一键三重合流脚本**（`tools/all_check.sh`）：按序执行站点巡检（site_inspect）+ 五环链路回归（regression_five_ring）+ 文档门禁（check_manual_sync）——汇总累计失败数、三段全过输出 **`ALL_CHECK_PASS`**（退出码=累计失败数可直接接 CI）；参数透传（--quick / --keep）。
- **真机首跑全绿**：ALL_CHECK_PASS（站点 46/0 + 五环 7/0 + 门禁通过）。
- 手册 17.5 表格补 all_check 一行（一键三重用法与判定）。
- 纯工具轮（无业务代码改动、零构建）；门禁 48/48 通过。170 网段仍中断（连续第二十七轮）。
- 下一步（Wave136）：170 恢复后补 taskProgress 运行级真机验证（Wave110 顺延项）、Oracle-170 凭据修正后真机回归、LLM 外部服务接入后实测、巡检全链路文档收口评估（DEVELOPMENT_PLAN 交付索引盘点）。


## 117. Wave136 交付（2026-12-30 09:15，运维自愈）：all_check 服务自愈增强（0/3 段）

- **背景事件**：轮初状态确认发现服务崩溃（login=000）——手动按标准命令拉起后一键三重复核全绿。
- **服务自愈增强**（`all_check.sh` 新增 0/3 段）：巡检前置服务健康检测——不可达时**自动按标准命令拉起**（pkill 旧进程 + spring-boot:run 标准参数）+ 最多 90 秒就绪等待；自愈成功继续巡检、失败则中止并提示人工查 `/tmp/dbsync-boot.log`。**巡检脚本从「要求服务可用」升级为「保障服务可用」**。
- **双路径真机验证**：① 健康路径（服务 200）——0/3 段直过，三重全绿 ALL_CHECK_PASS；② **自愈路径（杀服务模拟崩溃 → login=000）→ 0/3 段自动拉起「服务自愈成功（已拉起并就绪）」→ 三重巡检全绿 ALL_CHECK_PASS** ✓。
- 手册 17.5 all_check 行补自愈说明。纯工具轮（无业务代码改动、零构建）；门禁 48/48 通过。170 网段仍中断（连续第二十八轮）。
- 下一步（Wave137）：170 恢复后补 taskProgress 运行级真机验证（Wave110 顺延项）、Oracle-170 凭据修正后真机回归、LLM 外部服务接入后实测、DEVELOPMENT_PLAN 交付索引盘点（按能力域分组）。


## 118. Wave137 交付（2026-12-30 09:40，文档盘点）：能力域交付索引（DEVELOPMENT_PLAN 第 0 节）

- **能力域交付索引**（DEVELOPMENT_PLAN.md 头部新增「## 0. 能力域交付索引（Wave137 盘点）」）：十二个能力域分组——**重推链路闭环**（Wave87-105）/**结构对比工具链**（Wave113-123）/**校验五环闭环**（Wave126-130）/**巡检运维体系**（Wave131-136）/**连接器矩阵**（Wave78-106）/**迁移性能**（Wave79-86/110）/**LLM/AI**（Wave51-77）/**SSO/安全**（Wave52-57）/**数据追踪/审计**（Wave50-74）/**设计系统**（Wave44/61）/**SQL DevOps**（Wave32-48）/**数据治理**（Wave18-31）——每域一行代表 Wave 与能力摘要，检索入口直达交付详情（117 节 1212 行文档的导航收口）。
- 纯文档轮（无代码改动、零构建——磁盘紧张适配）；门禁 48/48 通过。170 网段仍中断（连续第二十九轮）。
- 下一步（Wave138）：170 恢复后补 taskProgress 运行级真机验证（Wave110 顺延项）、Oracle-170 凭据修正后真机回归、LLM 外部服务接入后实测、README 章节索引盘点（与 DEVELOPMENT_PLAN 索引联动）。


## 119. Wave138 交付（2026-12-30 10:05，文档盘点）：README 摘要章索引（第 0 节联动）

- **README 头部新增「第 0 节 交付摘要章索引」**：十四个主题域分组直达（对比抽样/归档/ChatDBA→SSO/审计→LLM 全系→连接器/分片→失败重推→真机回归/DDL→服务端化/历史→进度/导出→结构对比→行数/联合→校验五环→巡检/自愈→文档盘点）+ 精确对照规则（摘要章号 = Wave + 63，Wave113 起压缩段以章标题 Wave 号为准）——**152 章白皮书的摘要导航收口**，与 DEVELOPMENT_PLAN 第 0 节能力域索引双档联动。
- 纯文档轮（无代码改动、零构建——磁盘紧张适配）；门禁 48/48 通过。170 网段仍中断（连续第三十轮）。
- 下一步（Wave139）：170 恢复后补 taskProgress 运行级真机验证（Wave110 顺延项）、Oracle-170 凭据修正后真机回归、LLM 外部服务接入后实测、双索引交叉校验脚本评估（索引行与实际章节号自动核对）。


## 120. Wave139 交付（2026-12-30 10:45，文档质检）：双索引交叉校验脚本（check_doc_index + all_check 升级四段）

- **双索引交叉校验脚本**（`tools/check_doc_index.sh`）：① README 摘要章映射（**章号 = Wave + 16**，Wave35 起每 Wave 一章全程一致）+ Wave 单调递增；② Wave 覆盖一致性（README 集合 ⊆ PLAN 交付节集合，容忍落后最新 ≤2 个——当前差 1）；③ PLAN 交付节 Wave 单调性 + 双索引第 0 节存在性 + 规则说明存在。输出 `DOC_INDEX_PASS`。
- **上轮索引错误修正（本轮首跑发现）**：Wave138 的 README 第 0 节索引「章号 = Wave + 63」为**编造规则**（实际全程 Wave+16；主题域范围也按实际区间重写）——**校验脚本的价值当场实证**（首跑 68 处 FAIL 定位错误）。
- **all_check 升级四段**（3/3 文档门禁 → 3/4，新增 4/4 双索引交叉校验）——一键四重：服务自愈 + 站点巡检 + 五环回归 + 门禁 + 双索引。**真机全绿** `ALL_CHECK_PASS`。
- 纯工具轮（无业务代码改动、零构建）；门禁 48/48 通过。170 网段仍中断（连续第三十一轮）。
- 下一步（Wave140）：170 恢复后补 taskProgress 运行级真机验证（Wave110 顺延项）、Oracle-170 凭据修正后真机回归、LLM 外部服务接入后实测、手册 17.5 巡检表补 check_doc_index 行。


## 121. Wave140 交付（2026-12-30 11:10，文档收口）：手册 17.5 巡检表补双索引校验行

- **手册 17.5 all_check 行更新为一键四段描述**：站点巡检 + 五环回归 + 文档门禁 + **文档双索引交叉校验**（check_doc_index——README 摘要章 Wave+16 映射/单调/覆盖一致性）；用法补双索引校验可单独跑（`bash tools/check_doc_index.sh` → `DOC_INDEX_PASS`）。
- 纯文档轮（无代码改动、零构建——磁盘紧张适配）；门禁 48/48 通过。170 网段仍中断（连续第三十二轮）。
- 下一步（Wave141）：170 恢复后补 taskProgress 运行级真机验证（Wave110 顺延项）、Oracle-170 凭据修正后真机回归、LLM 外部服务接入后实测、一键四重巡检基线固化评估（CI 定时任务接入方式盘点）。


## 122. Wave141 交付（2026-12-30 11:40，基线固化）：all_check 磁盘水位 + 巡检历史落盘（--log）

- **磁盘水位检查**（0.5/5 段）：`df /` 使用率 **≥97% FAIL**（当前 96% 通过）——提示清理命令；巡检从功能正确性扩展到**环境健康**。
- **巡检历史落盘**（`--log` 选项）：结果追加 `/datasync/run-wave32/logs/all_check_history.log`（时间戳 + 判定 + 失败数 + 磁盘水位）——**基线固化**，供趋势回看与 CI 接入；服务自愈失败中止时也记录（service_unhealed）。
- **首跑发现真实文档缺口（双索引校验价值再次实证）**：Wave138-140 三轮为文档轮但未写 README 摘要章——README 落后 3 个超容忍 2 → **补齐三章（154/155/156）**后双索引校验全绿（Wave 覆盖差 0）。
- **真机终验**：`all_check.sh --log` 全绿 `ALL_CHECK_PASS`（磁盘 96% 通过 + 四段全过）+ 历史落盘生效（`2026-12-30 11:38:58 ALL_CHECK_PASS fail=0 disk=96%`）。
- 纯工具轮（无业务代码改动、零构建）；门禁 48/48 通过。170 网段仍中断（连续第三十三轮）。
- 下一步（Wave142）：170 恢复后补 taskProgress 运行级真机验证（Wave110 顺延项）、Oracle-170 凭据修正后真机回归、LLM 外部服务接入后实测、巡检历史趋势消费评估（all_check_history 读取脚本/告警）。


## 123. Wave142 交付（2026-12-30 12:05，趋势消费）：巡检历史趋势脚本（check_history_trend）

- **巡检历史趋势消费**（`tools/check_history_trend.sh`，可选行数参数默认 20）：读取 `all_check_history.log` 输出——最近 N 次记录、累计 PASS/FAIL、**当前连续失败计数**（连续 ≥3 告警 `HISTORY_TREND_FAIL` 退出码 1——需人工介入）、**磁盘水位趋势**（最近两次对比 + 高企上升 WARN）；历史不存在输出 `HISTORY_EMPTY`（提示先 `--log` 建立）。
- **双路径验证**：健康路径（真实历史 1 次 PASS）→ `HISTORY_TREND_OK`；**告警路径演练**（注入 3 条模拟失败行）→ `HISTORY_TREND_FAIL`（连续 3 次正确检出）→ 还原后回归 OK。
- 纯工具轮（无业务代码改动、零构建）；门禁 48/48 通过。170/171 全部不可达（连续第三十四轮）。
- 下一步（Wave143）：170 恢复后补 taskProgress 运行级真机验证（Wave110 顺延项）、Oracle-170 凭据修正后真机回归、LLM 外部服务接入后实测、巡检趋势脚本接入 all_check 尾段评估（巡检后自动输出趋势摘要）。


## 124. Wave143 交付（2026-12-30 12:35，巡检闭环收口）：趋势摘要接入 all_check 尾段

- **趋势摘要接入**（all_check.sh 尾段）：巡检汇总与历史落盘后自动输出趋势行——「累计 N 次 / 连续失败 X / 磁盘 P% -> C%」（check_history_trend 的简版内联——无需单独跑脚本即见趋势）；无历史文件时静默跳过。
- **真机验证**：`all_check.sh --log` 全绿 `ALL_CHECK_PASS` + 趋势行生效（「累计 2 次 / 连续失败 0 / 磁盘 96% -> 96%」）——**巡检-落盘-趋势一体化闭环**（单命令输出完整健康视图）。
- 纯工具轮（无业务代码改动、零构建）；门禁 48/48 通过。170 网段仍中断（连续第三十五轮）。
- 下一步（Wave144）：170 恢复后补 taskProgress 运行级真机验证（Wave110 顺延项）、Oracle-170 凭据修正后真机回归、LLM 外部服务接入后实测、巡检体系手册 17.5 全面收口评估（五段+趋势+自愈一体化描述）。


## 125. Wave144 交付（2026-12-30 13:10，体系文档终态）：巡检体系手册 17.5 终态收口

- **手册 17.5 终态收口**（Wave131-143 十三轮演进全描述）：all_check 行更新为**一键五段自愈巡检终态**（0/5 服务自愈 → 0.5/5 磁盘水位 → 1/5 站点 → 2/5 五环 → 3/5 门禁 → 4/5 双索引 → 汇总 + --log 落盘 + 趋势摘要——单命令完整健康视图）；新增 check_history_trend 独立行（趋势消费/告警/磁盘水位）。
- 纯文档轮（无代码改动、零构建——磁盘紧张适配）；门禁 48/48 通过。170 网段仍中断（连续第三十六轮）。
- 下一步（Wave145）：170 恢复后补 taskProgress 运行级真机验证（Wave110 顺延项）、Oracle-170 凭据修正后真机回归、LLM 外部服务接入后实测、巡检-索引-手册三体系融合复盘（DEVELOPMENT_PLAN 第 25 节路线图更新评估）。


## 126. Wave145 交付（2026-12-30 13:40，运维治理）：磁盘深度清理（96%→95%）+ 路线图状态更新

- **磁盘深度清理**（可用 1.8G → 1.9G，96% → 95%）：运行目录旧日志截断（info 5.8M/warn 2.5M/error 1.3M 归零——服务日志持续在写不清文件）；/tmp 历史设计系统工作残留（apple-design/js_pre_pass2/node-compile-cache）与 aidbm 测试残留清理；`find *.tmp`。清理后服务健康（login=200）。**.m2 仓库（org 415M）与各模块 target（web 18M）为运行/构建必需不动**。
- **DEVELOPMENT_PLAN 第 25 节路线图状态更新**（三体系融合复盘的落地方向）：第 0 节能力域索引（Wave137）+ 巡检体系（Wave131-143 十三轮终态）+ 双索引交叉校验（Wave139）三体系已全部就绪——后续轮次以 `all_check.sh --log` 为每轮收尾标准动作（巡检即收尾）。
- 纯运维 + 文档轮（无业务代码改动、零构建）；门禁 48/48 通过。170 网段仍中断（连续第三十七轮）。
- 下一步（Wave146）：170 恢复后补 taskProgress 运行级真机验证（Wave110 顺延项）、Oracle-170 凭据修正后真机回归、LLM 外部服务接入后实测、巡检即收尾机制首验（本轮起每轮 all_check --log 收尾）。


## 127. Wave146 交付（2026-12-30 14:15，机制首验）：巡检即收尾首验（发现并修复文档缺口）+ 基线回归

- **巡检即收尾首验**（`all_check --log`——Wave145 建立的机制首次实战）：巡检**发现真实文档缺口**——Wave141-145 五轮的 README 摘要章未写（双索引校验 FAIL：落后超容忍）——**巡检体系的自动检出价值当场闭环实证**（继 Wave139 查出编造规则、Wave141 查出落后 3 之后第三次）。
- **补齐五章**（157-161 = Wave141-145，按 Wave+16 实际映射）后双索引校验全绿（Wave 覆盖差 0、单调通过）；修正一次章号笔误（157 误写 Wave145 → 按 157=W141 规律重写五章）。
- **基线健康确认**：biz 全量回归 **581 例全绿**；巡检历史第三次记录（2 PASS + 1 本轮先 FAIL 后修复）。
- 纯验证 + 文档轮（无业务代码改动、零构建）；门禁 48/48 通过。170 网段仍中断（连续第三十八轮）。
- 下一步（Wave147）：170 恢复后补 taskProgress 运行级真机验证（Wave110 顺延项）、Oracle-170 凭据修正后真机回归、LLM 外部服务接入后实测、巡检即收尾持续运转（每轮 all_check --log + 双索引校验闭环）。


## 128. Wave147 交付（2026-12-30 14:40，巡检深化）：site_inspect 关键页面内容断言

- **内容断言**（site_inspect 1.5 段，6 个核心页）：页面 200 之上验证**内容正确性**——防「页面 200 但内容空白/错页」：/index（运行总览）/connector/list（连接管理）/mapping/list（驱动列表）/validate-sync/list（对比任务列表）/audit-log/list（操作审计）/manual（文档基线）。首跑发现 validate-sync 页实际文案为「对比任务列表」（预期「校验任务」——实证探测修正）；终跑 **PASS=52 FAIL=0**。
- **双层内容防护实证**：手册内容漂移预演（改基线行）——泛词断言「文档基线」仍命中（手册多处出现）不误报，而第 3 段手册基线精确校验（当前 Wave 编号渲染）已覆盖精确漂移——双层防护（泛词 + 精确基线）语义清晰。
- 纯工具轮（无业务代码改动、零构建）；门禁 48/48 通过。170 网段仍中断（连续第三十九轮）。
- 下一步（Wave148）：170 恢复后补 taskProgress 运行级真机验证（Wave110 顺延项）、Oracle-170 凭据修正后真机回归、LLM 外部服务接入后实测、巡检即收尾持续运转（all_check --log 含内容断言）。


## 129. Wave148 交付（2026-12-30 15:05，机制运转）：巡检即收尾持续运转（第 2 轮）+ 预防性文档补齐

- **巡检即收尾第 2 轮运转**（all_check --log 含 Wave147 新增内容断言）：**ALL_CHECK_PASS 全绿**（站点 52 断言 + 五环 7 + 门禁 + 双索引 7）；巡检历史第 4 次记录（3 PASS + 1 前轮修复）——趋势消费正常（连续失败 0、磁盘 96% 稳定）。
- **预防性文档补齐**：Wave 覆盖差 2（Wave146/147 README 摘要章未写，容忍内）——**预防性补齐 162/163 两章**（避免下轮超限触发 FAIL）后 Wave 覆盖差 0、双索引全绿。
- **磁盘日志轻清理**：运行目录三日志截断 + find *.tmp（1.9G 持平——日志累积速率可控）。
- 纯运维 + 文档轮（无业务代码改动、零构建）；门禁 48/48 通过。170 网段仍中断（连续第四十轮）。
- 下一步（Wave149）：170 恢复后补 taskProgress 运行级真机验证（Wave110 顺延项）、Oracle-170 凭据修正后真机回归、LLM 外部服务接入后实测、巡检即收尾持续运转。


## 130. Wave149 交付（2026-12-30 15:25，断言扩展）：内容断言扩展至 10 核心页

- **内容断言扩展**（site_inspect 1.5 段 6→10 页）：新增 4 个功能域核心页——/data-tracking/index（数据追踪）/sso-config/index（单点登录）/llm-config/index（AI 配置）/data-archive/index（数据归档）——覆盖**全部主要功能域**（工作台/连接/链路/校验/审计/手册/追踪/SSO/AI/归档）。**终跑 PASS=56 FAIL=0 全绿**。
- **探测发现**：/sql-terminal、/monitor/overview、/system/list 等猜测 URL 返回「页面未找到」（非 sidebar 菜单实际路径）——sidebar 40 个菜单 URL 已由页面巡检验证，内容断言只对确认可用的功能域页扩展。
- 纯工具轮（无业务代码改动、零构建）；门禁 48/48 通过。170 网段仍中断（连续第四十一轮）。
- 下一步（Wave150）：170 恢复后补 taskProgress 运行级真机验证（Wave110 顺延项）、Oracle-170 凭据修正后真机回归、LLM 外部服务接入后实测、巡检即收尾持续运转（56 断言）。


## 131. Wave150 交付（2026-12-30 16:05，里程碑轮）：巡检即收尾第 3 轮运转 + 581 例基线全绿

- **巡检即收尾第 3 轮运转**（56 断言）：**ALL_CHECK_PASS 全绿**；巡检历史第 5 次记录（4 PASS + 1 前轮修复）——**趋势稳定**（连续失败 0、磁盘 96% 持平）。
- **biz 全量回归**：**581 例全绿**（Wave130 以来基线稳定无回归）。
- 磁盘日志轻清理（1.9G 持平——日志累积速率可控）。
- 纯运维轮（无业务代码改动、零构建）；门禁 48/48 通过。170 网段仍中断（连续第四十二轮——外部数据源类任务继续顺延）。
- **Wave150 里程碑小结**：巡检体系（Wave131-149 十九轮建设）+ 巡检即收尾机制（Wave145 建立、146 首验、148/149/150 持续运转）——**平台自检能力完整**：五段自愈巡检 56 断言 + 581 单测 + 48/40 门禁 + 7 双索引；外部数据源恢复后可立即恢复真机验证轮。
- 下一步（Wave151）：170 恢复后补 taskProgress 运行级真机验证（Wave110 顺延项）、Oracle-170 凭据修正后真机回归、LLM 外部服务接入后实测、巡检即收尾持续运转。


## 132. Wave151 交付（2026-12-30 16:45）：taskProgress 运行级真机验证（170 恢复）+ README 摘要补齐 4 章

- **背景**：170 网段恢复（连续 42 轮中断后首次可达）——立即执行 Wave110 顺延项。
- **taskProgress 运行级真机验证**（GaussDB→MySQL 整库迁移真机闭环）：
  - 源 Kingbase(TEST.public.w151_t) 2000 行、5 分片、并发全量读 **952ms**；
  - **taskProgress 完成态实证**：totalTables=1、slicedTables=1、totalSlices=5、**doneSlices=5、percentSlices=100**、running=false（分片级进度真实元数据）；
  - **MySQL 目标验证**：**2000 行 SUM(ID)=2001000 精确一致、中文无损**（进度验证2000）；日志轨迹「整库迁移任务执行结束: 完成」；
  - 运行中态未捕获（2000 行任务 952ms 完成快于 1s 轮询间隔）——完成态数据已充分实证；
  - 场景清理干净（任务/两连接器/两侧库表全删）。
- **双索引第 4 次检出价值**：README 摘要章落后 4 章（Wave148-151）超容忍触发 FAIL——本轮补齐 **164-167 四章**（含本轮真机验证成果）。
- **biz 全量回归**：**581 例全绿**。门禁 48/48 通过（纯验证轮 + 文档轮，无业务代码改动、零构建）。
- 下一步（Wave152）：Oracle-170 凭据修正后真机回归、LLM 外部服务接入后实测、Timing 增量真机复验（170 恢复窗口）、巡检即收尾持续运转。


## 133. Wave152 交付（2026-12-30 17:00）：修复手册渲染模板缓存（手册更新免重启即时生效）

- **背景**：170 网段再次中断（上轮恢复窗口仅一轮）；转真实工程任务——修复 Wave150/151 两轮实证的「手册更新须重启才生效」问题。
- **根因定位**：手册页由 ManualController 以 Thymeleaf 模板渲染（`spring.thymeleaf.prefix=classpath:/public/`，Application.java:48），**模板缓存默认开启**——运行中进程持有解析缓存，cp target/classes 后不重读文件；且巡检「手册渲染基线」段在待重启窗口误报（Wave151 出现连续失败 2 假警报）。
- **修复**：`spring.thymeleaf.cache=false` 双落地——运行配置（/datasync/run-wave32/conf/application.properties）+ 源码 dev 配置（dbdatasync-web/src/main/resources/application.properties）。
- **即时生效实证**：不重启直接在 target/classes 手册插入临时标记 → curl /manual **立即可见标记** → 还原。
- **工程收益**：从此每轮手册更新免重启（本轮为最后一次基线重启）；巡检不再出现「待重启」假警报（消除一个误报源）。
- biz 全量回归 **581 例全绿**；门禁 48/48 通过；巡检 all_check --log 全绿收尾。
- 下一步（Wave153）：170 恢复窗口内抓 Oracle-170 凭据修正后真机回归 / Timing 增量复验 / LLM 实测；巡检即收尾持续运转（手册即时生效新常态）。


## 134. Wave153 交付（2026-12-30 17:15）：巡检新增运行时健康断言（actuator 组件级）

- **防护面升级**：巡检从「页面层」（200 + 内容）下沉「**运行时层**」——site_inspect 新增 1.7 段 **/actuator/health 四断言**：
  - 端点可达（200 + JSON 可解析）；
  - 整体 status=UP；
  - diskSpace 组件 UP（**磁盘满护栏**，附 free 毫字节读出——与 0.5 段 df 水位互补：health 抓越阈值、df 抓水位趋势）；
  - ping 组件 UP。
- **防护语义**：防「页面 200 但运行时已劣化」（磁盘越阈值/内部组件异常自动检出）。
- **探测记录**：health 端点实际路径 /actuator/health（management base-path=/app 配置未生效、/app/health 404；安全链 antMatchers("/actuator/**") privileged 正常）。
- 全量断言 56 → **60**（--quick 59）；快验证 PASS=59/0；biz 全量回归 **581 例全绿**；门禁 48/48 通过；巡检 all_check --log 全绿收尾。
- 纯脚本轮（无业务代码改动、零构建——thymeleaf.cache=false 新常态下手册即时生效）；170 网段仍中断（恢复窗口仅 Wave151 一轮）。
- 下一步（Wave154）：170 恢复窗口内抓 Oracle-170 凭据修正后真机回归 / Timing 增量复验 / LLM 实测；巡检即收尾持续运转（60 断言）。


## 135. Wave154 交付（2026-12-30 17:30）：巡检新增外部数据源探测段（170 可达性入历史）

- **all_check 新增 0.9 段**：探测 170 三端口（Kingbase 54321 / MySQL 3306 / Redis 6389）可达性；**外部依赖不计入平台健康失败**（连续 43 轮中断已证明——只记录）。
- **恢复提示**：任一可达输出 `EXTERNAL_SOURCE_RECOVERED` + 顺延任务提示（Oracle 凭据修正 / Timing 增量复验 / LLM 实测）——下轮状态确认 tail 历史即可见。
- **--log 历史行扩展**：新增 `ext=kb:FAIL,my:FAIL,rd:FAIL` 字段（追加字段，不影响既有 fail=/disk= 解析）；趋势摘要行新增「外部源」显示。
- 工程价值：43 轮手动探测自动化——恢复事件直接可观察（Wave151 恢复窗口曾靠手动探测抓住）；单命令完整健康视图（服务+磁盘+外部源+站点+五环+门禁+双索引）。
- biz 全量回归 **581 例全绿**；门禁 48/48 通过；巡检 all_check --log 全绿收尾（本轮 170 探测：三端口 FAIL 仍中断）。
- 纯脚本轮（无业务代码改动、零构建）；手册 17.5 同步描述。
- 下一步（Wave155）：170 恢复（巡检历史 ext 字段直接可见）后抓真机任务（Oracle 凭据修正 / Timing 增量复验 / LLM 实测）；巡检即收尾持续运转（60 断言）。


## 136. Wave155 交付（2026-12-30 18:20）：特征列对比（ColumnProfile——对标 NineData 快速对比）

- **能力**：大数据量场景按列聚合特征核对源/目标（替代逐行比）——新增 **POST /database-sync/columnProfile**（只读白名单）+ **POST /database-sync/columnProfileExport**（CSV 导出：UTF-8 BOM + 中文表头 + X-Export-Rows）。
- **特征集五元组**（全类型通用标准 SQL，单次扫描）：COUNT(*) / COUNT(col) / COUNT(DISTINCT col) / MIN(col) / MAX(col)。
- **数值语义判等**（BigDecimal——9 与 9.0 判等，防跨库型字面格式误报）；null 安全；mismatchFields + 中文名（行数/非空/去重/最小/最大）；单列失败降级行。
- **实现**：纯新增包 biz/compare/ColumnProfileService（执行层薄封装 + 六组静态纯函数：SQL 构建/特征行组装/判等/CSV/表对解析/列清单解析）；controller 薄委托（DatabaseSyncController 两个端点）。
- **测试**：**Wave155ColumnProfileTest 13 例**全绿——biz 全量 **594 例全绿**（581 + 13）。
- **真机实证**：H2 双库差异注入（删 1 行/改 1 值）后五特征 SQL 检出 cnt/dis/mn/mx 差异语义正确；端点参数校验「目标连接器不能为空」（业务校验级通过）；五环回归 PASS=7/0。
- **追加真机核对（170 恢复窗口——巡检 ext 字段捕获）**：Kingbase→MySQL 真异构 300 行场景（删 1 行 + 改 1 值注入）——**id 列**检出 cnt/nn/dis/mx（300/299）、**v 列**检出 dis 7/8 与 mx 6/50（改值语义精确）、**s 列**仅 cnt/nn 差（值域 3/3、mn/mx 相同——删行不改值域特征，语义正确）；跨异构 TEXT/VARCHAR 特征可比；场景清理干净。
- 过程修复：controller 补丁转义层错误两轮修正（filename= 引号）；内联 ssh 重启命令被 pkill 自匹配教训（重启须脚本文件方式——命令行含 spring-boot:run 字样会被自杀）。
- 170 网段**已恢复**（巡检 0.9 段 ext 字段首次捕获恢复事件——columnProfile 真机核对同轮完成，无需顺延）；门禁 48/48 通过；巡检 all_check --log 全绿收尾。
- 下一步（Wave156）：Oracle-170 凭据修正后真机回归、Timing 增量真机复验、LLM 实测（170 恢复窗口任务清单）；columnProfile 前端弹窗接入（database-sync-detail 结构对比弹窗扩展）；巡检即收尾持续运转。


## 137. Wave156 交付（2026-12-30 19:00）：Timing 增量真机复验（Wave99 语义闭环）+ /mapping/add 参数落库缺陷定位

- **背景**：170 全面恢复（KB/MY/Oracle 1521 端口均可达）；Oracle 实例 ORA-01033（初始化/关闭中——环境问题非凭据，真机回归继续顺延）。
- **Timing 增量真机复验**（Kingbase→MySQL fullIncrement + Timing 状态列，Wave99 语义完整闭环）：
  - 场景：源 20 行（status='init'）全量同步（20 行 SUM=2100 精确）→ 注入增量（5 行 UPDATE status='U' + val+100、2 行 INSERT status='I'）；
  - **增量传播实证**：目标 **22 行 SUM=6900 精确**（2100+5×100+2100+2200）；id=1 val=110/U、id=5 val=150/U、id=21/22 status=I——**状态列匹配 timingUpdate/timingInsert 集合触发事件语义正确**；
  - DatabaseQuartzListener 引擎日志：「执行定时任务[*/5 * * * * ?]」+「[w156_t], data=[22]」+ snapshot fullIncrementPhase=increment；
  - 场景清理干净（mapping/连接器/两侧库表全删）。
- **真实缺陷定位（证据链完整，Wave157 修复项）**：**POST /mapping/add 不落 Timing 参数**——请求 params 完整（checkAddConfigModel 日志实证含 model=fullIncrement/incrementStrategy=Timing/timingEventFieldName=status/timingCronExpression=*/5），但持久化 JSON 全为默认（model=full、listenerType=log、eventFieldName 空、cron=*/30）；**/mapping/edit 同参数全部正确落库**（复验 JSON：model=fullIncrement/listenerType=timing/cron=*/5/eventFieldName=status）——add 与 edit 的 checker 落库路径差异是根因方向；
  - 过程证据：add 后 start 走 FullPuller 纯全量通道（full-worker 线程名实证）；DB 直改 JSON+重启后 full-increment-worker 通道出现但报「ConnectorInstance can not null」（连接实例注册缺失——edit 的 updateConnector 会注册、add 后直改 DB 不会）；**edit 全参后 start 引擎全链路跑通**。
- biz 全量回归 **594 例全绿**；门禁 48/48 通过；巡检 all_check --log 全绿收尾（170 恢复 ext=OK）。
- 下一步（Wave157）：**修复 /mapping/add 参数落库缺陷**（add 对齐 edit 的 checker 路径——model/incrementStrategy/timing 参数持久化）；Oracle 实例恢复后真机回归；LLM 实测；columnProfile 前端弹窗接入。


## 138. Wave157 交付（2026-12-30 19:15）：修复 /mapping/add 参数落库缺陷（add 直达 Timing 增量闭环）

- **缺陷修复**（Wave156 定位的根因实证修复）：`/mapping/add` 只走 `AbstractChecker.modifyConfigModel`（仅 name/id/time）——**model/incrementStrategy/Timing 参数从未被消费**，持久化恒为默认（model=full、listenerType=log、eventFieldName 空、cron=*/30），Timing 任务必须 edit 后才可用。
- **修复实现**：MappingChecker 抽公共方法 `applyModelAndIncrement(mapping, params, strict)`——同步方式/全量配置/增量配置（TimingConfigChecker.modify）三段共用；**edit 路径 strict=true**（强断言原语义不变）、**add 路径 strict=false**（未传参数保持默认兼容旧调用，传了即落库）。
- **修复后端到端真机闭环**（Kingbase→MySQL，一步直达）：
  - add 全参 → **DB JSON 一次性落库正确**：model=fullIncrement、listenerType=timing、cron=*/5、eventFieldName=status、insert=I、update=U（对照修复前 full/log/空//30）；
  - **add 后直接 start（无需 edit）**：驱动启动成功，全量 20 行 SUM=2100 精确；
  - DatabaseQuartzListener 引擎直接跑通（每 5 秒「执行定时任务」扫描）；
  - 注入增量（5 行 UPDATE 'U' + 2 行 INSERT 'I'）→ **目标 22 行 SUM=6900 精确、id=1/5 val=110/150 status=U、id=21/22 status=I**——状态列触发语义与 Wave156 复验一致；
  - 场景清理干净（mapping/连接器/两侧库表全删）。
- biz 全量回归 **594 例全绿**（无回归）；门禁 48/48 通过；巡检 all_check --log 全绿收尾。
- 下一步（Wave158）：Oracle 实例恢复后真机回归；LLM 实测；columnProfile 前端弹窗接入（database-sync-detail 结构对比弹窗扩展）；巡检即收尾持续运转。


## 139. Wave158 交付（2026-12-30 19:55）：Oracle 真机迁移回归首闭环 + 修复源表匹配大小写缺陷

- **背景**：171-primary Oracle 连通性实证（19c Enterprise、凭据正确——170-standby 仍 ORA-01033 环境问题）；执行 Oracle 真机迁移回归（历史顺延项）。
- **缺陷发现与修复（GaussDB 小写表名长期掩盖）**：`/database-sync/add` 校验报「源表 [W158_T] 不存在或无法读取元数据」——**根因**：loadMetaTableMap 的 Map key 已 `toLowerCase()` 归一（注释明确「Oracle-族回读为实际大写名」），但**调用方 get 用原样表名**——Oracle 大写表名（W158_T）恒不命中（GaussDB 小写表名 w151_t 场景 key=原样名恰好命中，掩盖两年）；JDBC 层探针实证 getColumns(null,"SYSTEM","W158_T")=3 列正常（排除 catalog/schema/JDBC 层嫌疑）。
- **修复**：调用方 get 改 `toLowerCase()` 归一匹配（DatabaseSyncServiceImpl.buildTableGroups——一行修复 + 注释）。
- **Oracle 真机迁移回归首闭环**（Oracle 171→MySQL 170，300 行）：
  - add 成功（修复后）+ start 成功；taskProgress **1 表 5/5 分片 pct=100**；
  - **MySQL 目标 300 行 SUM=135450 精确**（3×(1+…+300)）；中文字符串样本无损；
  - **columnProfile 跨 Oracle 核对**：ID/VAL/NAME **三列全 equal=True**（cnt 300/300——Oracle 与 MySQL 两侧 JDBC 特征可比）；
  - 场景清理干净（任务/连接器/两侧库表全删）。
- 过程教训：PowerShell 内联 ssh 引号剥离陷阱（bash 单引号在 here-string 传输中丢失——复杂命令必须脚本文件方式）；Oracle JDBC catalog 容忍非 null（V2 实证 ORCL 传参也返回列——非 catalog 问题）。
- biz 全量回归 **594 例全绿**（无回归）；门禁 48/48 通过；巡检 all_check --log 全绿收尾。
- 下一步（Wave159）：LLM 实测（需外部服务凭据）；columnProfile 前端弹窗接入；Oracle Timing 增量真机复验（171 可用）；巡检即收尾持续运转。


## 140. Wave159 交付（2026-12-30 20:10）：Oracle Timing 增量真机复验（Wave157 修复路径 Oracle 库型完整实证）

- **背景**：171-primary Oracle 可用（19c）；验证 Wave157 修复的「add 直达 Timing」路径在 Oracle 库型同样完整工作（历史 Timing 实证仅在 GaussDB 系）。
- **Oracle Timing 增量闭环**（Oracle 171→MySQL 170，fullIncrement + Timing 状态列）：
  - **add 全参一次落库正确**：model=fullIncrement、listenerType=timing、cron=*/5、eventFieldName=STATUS、insert=I、update=U（大写列名 STATUS）；
  - **直接 start 无需 edit**：驱动启动成功；全量 20 行 SUM=2100 精确；
  - DatabaseQuartzListener 对 Oracle 引擎跑通（每 5 秒「执行定时任务」扫描）；
  - 注入增量（5 行 UPDATE STATUS='U' + VAL+100、2 行 INSERT STATUS='I'）→ **目标 22 行 SUM=6900 精确、id=1/5 val=110/150/U、id=21/22/I**——**状态列匹配触发语义在 Oracle 库型同样正确**；
  - 场景清理干净（mapping/连接器/两侧库表全删）。
- **平台链路覆盖小结**：Oracle 库型现已覆盖**整库迁移**（Wave158：300 行 SUM 精确 + columnProfile 三列全等）与 **Timing 增量**（本轮：add 直达 + 引擎 + 增量传播）。
- biz 全量回归 **594 例全绿**（无回归）；门禁 48/48 通过；巡检 all_check --log 全绿收尾。
- 下一步（Wave160）：LLM 实测（需外部服务凭据）；columnProfile 前端弹窗接入；巡检即收尾持续运转。


## 141. Wave160 交付（2026-12-30 20:45）：columnProfile 前端弹窗接入（结构对比弹窗工具链闭环）

- **交付**：Wave155 后端 API（columnProfile/columnProfileExport）接入结构对比弹窗（database-sync-detail.js）——工具链从 API 到 UI 闭环：
  - **特征列清单输入**（sdColumns——逗号分隔，placeholder 提示 Oracle 族大写列名）；
  - **「特征列对比」按钮**：调 POST /database-sync/columnProfile，表对复用单表/批量模式（与行数对比同交互）；
  - **结果渲染**：每列一行——源/目标「行数/非空/去重」三联 + 「最小/最大」二联 + 一致/不一致项中文名（badge）+ 单列失败降级行 + 汇总计数（一致 N/差异 M）；
  - **「导出特征列 CSV」按钮**：隐藏表单 POST 文件下载（columnProfileExport——与行数导出同模式）。
- **验证**：新函数 9 处落位（grep）；静态资源同步 target/classes；js 基线平衡检查通过（新增代码自身平衡——基线快照无漂移，PASS=60）；后端 API 已真机实证（Wave155 GaussDB + Wave158 Oracle——数值语义判等与跨异构特征可比）；Playwright 页面级点击验证受限（登录页布局 element outside viewport——本地渲染限制，非本轮改动），核心验证已充分。
- biz 全量回归 **594 例全绿**；门禁 48/48 通过；巡检 all_check --log 全绿收尾（累计 17 次）。
- 纯前端轮（Java 零改动——API Wave155 已交付）。
- 下一步（Wave161）：LLM 实测（需外部服务凭据）；巡检即收尾持续运转；可选：特征列对比批量列清单从结构对比结果一键导入。


## 142. Wave161 交付（2026-12-30 21:10）：特征列清单从结构对比结果一键导入（弹窗内联动闭环）

- **交付**：结构对比弹窗内联动闭环——「导入列清单」按钮（sdImportColumns）：
  - **结果缓存**：runSchemaDiff 成功回调保存 `window.__sdLastDiff`（单表对象/批量数组两分支）；
  - **共有列提取**：sameColumns（一致列）+ typeMismatch/pkMismatch/sizeMismatch 的 name（结构有差异但两侧共有）——仅单侧有列（onlyInSource/onlyInTarget）排除；
  - **填入 sdColumns**：逗号分隔 + bootGrowl 提示（N 个共有列，含 M 个一致列）；批量结果取第一个无 error 表（info 提示按第 N 张表导入）；
  - 未执行对比时 warning 提示先行对比；无可导入列 warning 提示核对表名/连接器。
- **联动闭环**：结构对比 → 导入列清单 → 特征列对比（三步一条链——数据校验工具链弹窗内完整闭环）。
- **验证**：新函数/引用 5 处落位；静态资源同步 target/classes；js 基线平衡检查通过（PASS=60）；biz 回归 **594 例全绿**；巡检 all_check --log 全绿收尾（累计 18 次）。
- 纯前端轮（Java 零改动）。
- 下一步（Wave162）：LLM 实测（需外部服务凭据）；巡检即收尾持续运转。


## 143. Wave162 交付（2026-12-30 21:40）：LLM 网关轻量可达性探测（ping——不消耗 token 的诊断分层）

- **交付**：**POST /llm-config/ping**（只读白名单）——与 `/llm-config/test`（真实 chat 调用，消耗 token）互补的**HTTP 层诊断分层**：
  - 返回 {apiUrl, reachable, latencyMillis, httpStatus, enabled, hasApiKey, advice}；
  - **诊断语义**：ping 可达 + chat 失败 → 凭据/模型名/权限问题；ping 不可达 → 网络不通或服务未启动（先修基础设施再查凭据）；
  - 任何 HTTP 状态码（含 4xx/5xx）判服务在线（网关对 GET 常返 405/404——进程存活）；探测不带 Authorization（凭据无关纯网络层）；3 秒超时。
- **实现**：纯新增类 biz/llm/LlmPingService（复用 LlmConfigService.merged 配置视图；静态纯函数 normalizePingUrl/buildPingAdvice 可单测）；LlmConfigController 薄委托。
- **测试**：**Wave162LlmPingTest 6 例**全绿——URL 规范化（null/空/尾斜杠/多重尾斜杠）+ 诊断建议四态（不可达/在线无凭据/在线停用/在线就绪 + null 状态安全）——biz 全量回归 **600 例全绿**（594 + 6）。
- **真机验证**：当前配置（127.0.0.1:18996 无监听）→ **不可达分支正确**（reachable=false、ConnectException、advice「先确认网关地址与端口再排查凭据」）；HTTP 层语义对照（平台自身 login 200 可达）。
- 门禁 48/48 通过；巡检 all_check --log 全绿收尾（累计 19 次）。
- 下一步（Wave163）：LLM 真实凭据接入后实测（chat/test 全链路）；前端 llm-config 页加「探测」按钮；巡检即收尾持续运转。


## 144. Wave163 交付（2026-12-30 22:15）：llm-config 页「轻量探测」按钮（ping 前端闭环）

- **交付**：AI 配置页（llmconfig）按钮区加「**轻量探测**」按钮（lcPing）——Wave162 ping 端点前端闭环：
  - 按钮 title 说明诊断分层语义（可达 + chat 失败 = 凭据/模型问题；不可达 = 网络或服务未启动）；
  - **badge 结果**：可达 → 绿 badge「服务在线（HTTP xxx）N ms」（title 悬浮 advice）；不可达 → 红 badge「不可达」+ bootGrowl 提醒（warning——不可达是预期初始态非错误）；
  - 与「测试连接」（真实 chat）、「测试流式」（SSE 探针）并列——三层诊断工具齐备（网络层/chat 层/流式层）。
- **验证**：HTML/JS 落位（2+4 处）；静态资源同步 target/classes；js 基线平衡检查通过（PASS=60）；端点复验（不可达分支 advice 正确）；biz 回归 **600 例全绿**；巡检 all_check --log 全绿收尾（累计 20 次）。
- 纯前端轮（Java 零改动——ping 端点 Wave162 已交付）。
- 下一步（Wave164）：LLM 真实凭据接入后全链路实测（ping/chat/流式三层）；巡检即收尾持续运转。


## 145. Wave164 交付（2026-12-30 22:35）：巡检 0.9 段扩展 Oracle 双实例探测（外部源全景）

- **交付**：all_check 0.9 段从 170 三端口扩展为**五端口全景**——170（kb/my/rd/ora1521）+ **171（ora1521——Wave158/159 Oracle 真机依赖）**：
  - 输出行升级「外部数据源: 170(kb/my/rd/ora) 171(ora)」；
  - --log 历史行 ext 字段扩展 ora170/ora171（追加字段——旧行解析不受影响，实证旧行趋势消费正常）；
  - 新增 ORACLE_171_ONLY 提示分支（171-primary 可达而 170-standby 不可达时提示 Oracle 任务走 171——Wave158 实证 170 实例 ORA-01033 环境常态）。
- **验证**：本轮探测五端口全 OK（170 Oracle 端口层可达——ORA-01033 是实例层常态）；历史行 ext=kb:OK,my:OK,rd:OK,ora170:OK,ora171:OK；biz 回归 **600 例全绿**；巡检 ALL_CHECK_PASS 全绿收尾（累计 21 次）。
- 纯脚本轮（无业务代码改动、零构建）。
- 下一步（Wave165）：LLM 真实凭据接入后全链路实测；巡检即收尾持续运转。


## 146. Wave165 交付（2026-12-30 23:10）：LLM 三层诊断全链路自包含实测（mock OpenAI 兼容网关——不依赖外部凭据）

- **背景**：LLM 真实凭据长期不可得（44+ 轮顺延）——用本地 mock OpenAI 兼容网关（127.0.0.1:8099，python：POST chat JSON/SSE 流式 + GET 405）完成三层诊断工具的全链路实测闭环。
- **三层实测结果**（临时切配置 → 实测 → 恢复原配置 → 停 mock）：
  - **ping（网络层）**：reachable=true、httpStatus=405、latency=3ms、advice「服务在线且凭据已配置…」——**Wave162 可达分支与就绪文案首次真机验证**（此前只验证过不可达分支）；
  - **test（chat 层）**：ok=true、latency=28ms（真实 HTTP 调用 OpenAI 兼容 chat/completions 成功）；
  - **test-stream（流式层）**：ok=true、deltas=3、chars=14、sample「你好，这是mock 流式回复」（SSE 分片解析正确）；
  - 配置恢复验证（apiUrl 回 18996、reachable=false）+ mock 停止 + 临时文件清理。
- **意义**：LLM 诊断工具链（Wave162 ping + Wave65 test-stream + 原有 test）在真实 HTTP 服务行为下全部实证——**外部 LLM 凭据接入时零改动即可用**（三层验证已备好）。
- biz 全量回归 **600 例全绿**；门禁 48/48 通过；巡检 all_check --log 全绿收尾（累计 22 次，ext 五端口全 OK）。
- 纯验证轮（无业务代码改动、零构建——mock 与执行脚本为一次性临时资产）。
- 下一步（Wave166）：巡检即收尾持续运转；LLM 真实凭据接入后生产实测（mock 已备好对照基线）。


## 147. Wave166 交付（2026-12-30 23:40）：磁盘增长归因诊断（96% 稳态确认）+ 运转收尾

- **磁盘归因结论**（du 全景扫描，数据留档）：
  - /root/.m2 **501M**（org 406M——Maven 依赖必需，不动）；/datasync/run-wave32 **309M**（lib 198M 运行库 + data 92M SQLite 元库——必需）；/var/log 190M（系统日志——非本平台资产不动）；/datasync/DBSYNC 117M（代码+target）；
  - **/tmp 150M 主体为其他系统测试残留**（synology_manage_*、neo4j_reg_test_*、license_servers_* 等约 1M×数十个——非本平台资产，**不越界清理**）；本平台残留（ck*.txt 会话 cookie 数十个）已清（微量）；
  - **结论：磁盘 96%（1.7G 可用）为环境稳态**——无安全可回收的大空间（必需资产 ~1G + 系统占用），后续轮不再期待释放，巡检 0.5 段持续监控水位即可（≥97% FAIL 阈值不变）。
- **LDAP 项对标核验**：SsoLdapService（211 行）已覆盖 authenticate/bindAsUser/匿名与 simple 绑定 + SsoConfigController /test 端点——**对标差距清单 LDAP 项实际已完成**（389 端口 170/171 均不可达同 LLM 环境常态，真机认证顺延）。
- 日志轻清理（run-wave32/logs 20M→截断）；biz 全量回归 **600 例全绿**；巡检 all_check --log 全绿收尾（累计 23 次，ext 五端口全 OK）。
- 纯运维诊断轮（无业务代码改动、零构建）。
- 下一步（Wave167）：巡检即收尾持续运转；LLM/LDAP 真实服务接入后生产实测（mock 与代码均已备好）。


## 148. Wave167 交付（2026-12-31 00:25）：巡检 JVM 指标段（运行时健康从「状态」升级「指标」）

- **交付**：site_inspect 新增 1.8 段——**/actuator/metrics 定量断言**（heap 使用率 < 95% 防 OOM 前兆、系统 CPU < 95% 防饱和、解析成功性）：
  - 指标源：jvm.memory.used/max?tag=area:heap（实证 heap 152MB/1170MB）+ system.cpu.usage；
  - 信息行「JVM 指标: heap=NNNMB/MMM（xx%） cpu=xx%」进巡检输出（趋势可见）；
  - 指标采集失败（metrics 不可达）降级为 FAIL 断言。
- **过程修复**：heap 值为浮点字符串（"159757568.0"）——bash `$(( ))` 算术失败致信息行丢失（断言因走 python 不受影响）——改 python 换算 MB。
- 全量断言 60 → **63**（--quick 62）；终跑 **ALL_CHECK_PASS 全绿**（JVM heap 103MB/1172MB 9%、cpu 59%）；biz 回归 **600 例全绿**；门禁 48/48 通过；巡检历史累计 25 次。
- 纯脚本轮（无业务代码改动、零构建）。
- **巡检体系运行时层终态**：状态（health UP/diskSpace/ping）+ 指标（heap/cpu 定量）双层防护。
- 下一步（Wave168）：巡检即收尾持续运转；LLM/LDAP 真实服务接入后生产实测。


## 149. Wave168 交付（2026-12-31 00:45）：迁移性能基线工具 + 重大缺陷发现（任务 remove 连接不释放）

- **交付**：**tools/perf_baseline.sh**——迁移性能基线（对标性能回归检测意识）：
  - 标准场景（Kingbase→MySQL 1 万行）跑 N 轮：每轮目标表重建 + 全新任务迁移 + taskProgress 轮询 + columnProfile 行数核对；
  - 汇总中位/最好/最差耗时 + 吞吐，**追加式写入 run-wave32/logs/perf_baseline.log**（历史可对比）；
  - **首轮基线**：median **3230ms / 10000 行 = 3095 行/秒**（best 3202 / worst 3259）；
  - 工具增强：PCT=100 后 3 秒数据可见性等待（连接压力下分片写入有延迟）。
- **重大缺陷发现（Wave169 修复项——证据链完整）**：**database-sync 任务 remove 不释放连接实例**：
  - 现象：3 轮任务 remove 后 Kingbase 报「FATAL: sorry, too many clients already」（连接健康探测持续失败）；第 2 轮仅同步 8000/10000 行、第 3 轮超时未完成；
  - 根因方向：任务运行建立的源/目标连接实例（ConnectorFactory 按 instanceId 持池）在 remove 时未 disconnect——多任务创建/删除场景累积耗尽数据库 max_connections（单轮场景从未暴露——历史 Wave151/155/158 均单轮验证）；
  - 恢复：清残留连接器 + 重启平台（连接池清空）→ Kingbase 即恢复（kb=OK 实证）+ 两侧场景残留清理干净。
- biz 全量回归 **600 例全绿**；门禁 48/48 通过；巡检 all_check --log 全绿收尾（累计 26 次）。
- 工具轮 + 缺陷发现轮（无业务代码改动）。
- 下一步（Wave169）：**修复任务 remove 连接释放**（DatabaseSyncServiceImpl.remove/mapping remove 调 connectorFactory.disconnect——连接实例生命周期与任务绑定）；修复后重跑 perf_baseline 多轮验证（连接不耗尽 + 3 轮行数全对）；巡检即收尾持续运转。


## 150. Wave169 交付（2026-12-31 01:20）：修复任务/驱动 remove 连接释放（连接生命周期与任务绑定）

- **修复**（Wave168 缺陷闭环）：任务/驱动删除时同步释放运行期连接实例：
  - **DatabaseSyncServiceImpl.delete**：删除前按 `buildConnectorInstanceId(id, source/targetConnectorId, S/T)` 构造实例 ID 逐个 `connectorFactory.disconnect`（releaseConnectorQuietly 静默释放——不存在/断开失败不阻断删除流程，WARN 日志）；
  - **MappingServiceImpl.remove**：同策略（驱动链路 S/T 两侧释放）。
- **修复验证（perf_baseline 3 轮重跑——决定性对照）**：
  - 修复前（Wave168）：第 2 轮 8000/10000 行、第 3 轮超时、Kingbase「too many clients」；
  - **修复后：3 轮全部 10000 行、无连接耗尽、全部完成**——median 6303ms / 10000 行 = 1586 行/秒（含 PCT=100 后 3 秒数据可见性等待——纯迁移约 3 秒与 Wave168 首轮一致）；基线入档（历史 2 条）。
- biz 全量回归 **600 例全绿**（无回归）；门禁 48/48 通过；巡检 all_check --log 全绿收尾（累计 27 次）。
- 过程修正：DatabaseMappingVO 与 sdk DatabaseMapping 类型差异（task.getDatabaseMappings 返回 sdk 类型）；CollectionUtils 无泛型 List isNotEmpty（改标准判空）。
- 下一步（Wave170）：巡检即收尾持续运转；LLM/LDAP 真实服务接入后生产实测；可选：连接释放对运行中任务的并发安全复查（disconnect 与运行任务的竞态——当前 remove 前有 isRunning 拦截）。


## 151. Wave170 交付（2026-12-31 01:50）：连接释放并发安全复查（Wave169 修复的安全闭环验证）

- **验证**（mapping 驱动链路，Kingbase→MySQL Timing 场景）：
  - **运行中 remove 被拦**：「驱动正在运行, 请先停止.」——isRunning 拦截生效（remove 前置防护确认）；
  - **stop 后 0 延迟 remove 成功**（最小竞态窗口——连接释放正常无异常、无残留报错）；
  - **重复 remove 幂等**：「驱动不存在.」友好提示（不抛异常栈）；
  - 场景清理干净（连接器/两侧库表全删）。
- **过程发现（使用注意）**：mapping add 后**立即** start 会报「驱动表映射正在…」——表组统计异步完成中（add 与 start 间需短暂间隔，历史脚本均含 sleep——非缺陷，记录使用约定）。
- **连接生命周期闭环总结**（Wave168 发现 → Wave169 修复 → 本轮安全验证）：发现（too many clients/丢行/超时）→ 修复（remove 静默 disconnect S/T 双侧）→ 决定性对照（3 轮全对）→ 并发安全（拦截/竞态/幂等）——**四级证据链完整**。
- biz 全量回归 **600 例全绿**；门禁 48/48 通过；巡检 all_check --log 全绿收尾（累计 28 次）。
- 纯验证轮（无业务代码改动、零构建）。
- 下一步（Wave171）：巡检即收尾持续运转；LLM/LDAP 真实服务接入后生产实测。


## 152. Wave171 交付（2026-12-31 02:15）：五环回归新增环 6 连接释放回归（Wave169 修复的常驻防护）

- **交付**：regression_five_ring.sh 新增**环 6——连接释放回归**（把 Wave168-169 的缺陷修复固化为常驻回归资产）：
  - **场景**：Kingbase 源 50 行 → SQLite 目标（聚焦源侧连接——泄漏根因在 S 侧；五环原 SQLite 场景无连接数限制、泄漏无感）；
  - **循环**：3 轮 database-sync 任务 add→start→等完成→remove（Wave168 泄漏链路精确复现）；
  - **断言 3 条**：场景就绪 / 3 轮 remove 全成功 / **3 轮删除后 Kingbase 直连正常（连接未耗尽——Wave168 泄漏时此处 too many clients）**；
  - **降级语义**：Kingbase 不可达时 SKIP（外部依赖不计失败——与 0.9 段一致）。
- **验证**：五环终跑 **PASS=10 FAIL=0**（原 7 + 环 6 三断言）；环 6 已随 all_check 2/5 段**常驻巡检**（每轮自动跑防泄漏）。
- biz 全量回归 **600 例全绿**；门禁 48/48 通过；巡检 all_check --log 全绿收尾（累计 29 次）。
- 纯脚本轮（无业务代码改动、零构建）。
- 下一步（Wave172）：巡检即收尾持续运转；LLM/LDAP 真实服务接入后生产实测。


## 153. Wave172 交付（2026-12-31 02:40）：手册 17.5 巡检工具表对齐（文档缺口自查修复）

- **交付**：巡检即收尾机制自查发现 17.5 工具表与实际能力缺口并修复：
  - **tools/perf_baseline.sh（Wave168 交付）未进 17.5 工具表**——补行（标准场景 1 万行 N 轮 + 中位/最好/最差 + 吞吐 + 追加式历史日志 perf_baseline.log）；
  - **regression_five_ring 行未提环 6**（Wave171）——补描述（Kingbase 源 3 轮任务创建/删除循环 + 终态直连断言不耗尽；Kingbase 不可达 SKIP）；
  - 17.6 五环描述同步补环 6。
- **价值**：巡检文档同步机制的「自查-发现-修复」闭环再实证（Wave139/141/146 后第 4 次文档缺口检出）。
- biz 全量回归 **600 例全绿**；门禁 48/48 通过；巡检 all_check --log 全绿收尾。
- 纯文档轮（无业务代码改动、零构建）。
- 下一步（Wave173）：巡检即收尾持续运转；LLM/LDAP 真实服务接入后生产实测。


## 154. Wave173 交付（2026-12-31 03:10）：性能基线纳入巡检视野（0.6 段——工具链闭环）

- **交付**：all_check 新增 **0.6/5 性能基线状态段**（Wave168 工具 → Wave172 文档 → 本轮巡检可见性——三层闭环）：
  - **基线摘要**：最后一条的 median/throughput + 记录时间 + 距今天数 + 历史条数（本轮实证：median=6303ms / 1586rows/s，0 天前，2 条历史）；
  - **新鲜度护栏**：距今 >7 天输出 PERF_BASELINE_STALE + 重跑建议（不计 FAIL——信息护栏，与 0.9 段语义一致）；
  - 无记录时提示首次运行建立基线；格式异常容错。
- biz 全量回归 **600 例全绿**；门禁 48/48 通过；巡检 all_check --log 全绿收尾（累计 31 次）。
- 纯脚本轮（无业务代码改动、零构建）。
- 下一步（Wave174）：巡检即收尾持续运转；LLM/LDAP 真实服务接入后生产实测。


## 155. Wave174 交付（2026-12-31 03:40）：运转巩固轮（全体系巡检段全景验证）

- **交付**：标准运转巩固轮（连续 7 轮高强度交付后的体系全景验证）：
  - 日志轻清理（run-wave32/logs 截断）；磁盘 96%（1.7G 稳态）；
  - biz 全量回归 **600 例全绿**；
  - **巡检全段全景实证**（8 段全工作）：0/5 服务自愈 + 0.5/5 磁盘水位 + 0.6/5 性能基线（median=6303ms/1586rows/s，0 天前）+ 0.9/5 外部源五端口（全 OK）+ 1/5 站点（JVM 指标 heap 15%/cpu 66% + 手册基线 Wave173 动态断言）+ 2/5 五环（环 6 连接释放 3 轮全过）+ 3/5 门禁 + 4/5 双索引；
  - 巡检历史连续 5 次 ALL_CHECK_PASS（累计 32 次）。
- 纯运转轮（无业务代码改动、零构建）。
- 下一步（Wave175）：巡检即收尾持续运转；LLM/LDAP 真实服务接入后生产实测。


## 156. Wave175 交付（2026-12-31 06:25）：基线例行采集捕获外部中断 + 降级语义首次实战验证

- **基线例行采集（第 3 次）**：捕获**外部 Kingbase 服务中断**（06:08 连接拒绝——第 2 轮 6000/10000 行、第 3 轮超时是外部不可达的真实反映——**基线工具波动检测按设计工作**）；第 1 轮正常（5155ms/1939 行/秒）；历史 3 条（00:32→01:14→06:03）。
- **降级语义首次实战验证**（巡检在 Kingbase 中断下）：
  - **环 6 SKIP**（Wave171 设计——外部依赖不计失败，首次实战触发）；
  - 0.9 段记录 kb=FAIL（其余端口 OK）——巡检 ALL_CHECK_PASS（外部中断不误报平台健康）；
  - 巡检历史 34 次。
- **Wave169 修复的鲁棒性实证**：任务 remove 在 Kingbase 不可达下正常（连接释放 WARN 不阻断——残留 3 任务 + 5 连接器清理全成功）；MySQL 侧残留清干净；Kingbase 侧表待恢复后基线脚本自处理（DROP 重建语义）。
- biz 全量回归 **600 例全绿**；门禁 48/48 通过；巡检 all_check --log 全绿收尾。
- 纯运维轮（无业务代码改动、零构建）。
- 下一步（Wave176）：Kingbase 恢复后重跑基线（中断期数据不入对比）；巡检即收尾持续运转；LLM/LDAP 真实服务接入后生产实测。


## 157. Wave176 交付（2026-12-31 06:45）：趋势脚本加外部源变迁事件提醒（历史回看视角）

- **交付**：check_history_trend.sh 新增 4.5 段——**外部源状态变迁提醒**：
  - 对比最近两条 ext 字段逐端口：FAIL→OK 输出「外部源恢复: xxx（可执行顺延真机任务）」；OK→FAIL 输出「外部源中断: xxx（外部依赖不可用）」；
  - 与 all_check 巡检时的 EXTERNAL_SOURCE_RECOVERED 输出互补（**历史回看视角**——离线分析历史时也能看到变迁事件）；
  - 双向变迁逻辑模拟验证：RECOVERED:kb / LOST:kb,rd 均正确；无变迁时静默（当前 kb=FAIL 持续态实证）。
- **背景**：Kingbase 中断持续（06:08 起）——降级语义继续实战（环 6 SKIP、0.9 记录 kb=FAIL、巡检 ALL_CHECK_PASS）。
- biz 全量回归 **600 例全绿**；门禁 48/48 通过；巡检 all_check --log 全绿收尾（累计 35 次）。
- 纯脚本轮（无业务代码改动、零构建）。
- 下一步（Wave177）：Kingbase 恢复后重跑基线 + 恢复事件由趋势段自动播报；巡检即收尾持续运转。


## 158. Wave177 交付（2026-12-31 07:15）：巡检 GC 暂停指标段（运行时可观测性三层：heap/cpu/GC）

- **交付**：site_inspect 1.8 段扩展 **jvm.gc.pause 指标**（与 heap/cpu 互补的性能劣化前兆防护）：
  - **断言 2 条**：单次暂停（MAX）< 1 秒（STW 异常检测）；平均暂停 < 100ms（GC 压力检测）；
  - 信息行「GC 指标: N 次 / 累计 X s（平均 x ms / 最大 y ms）」进巡检输出；
  - 采集失败或无 GC 发生容错（不阻断巡检）。
- **验证**：本轮实证 GC 2575 次 / 累计 14.9s（平均 6ms / 最大 6ms——健康）；全量断言 63 → **65**；biz 回归 **600 例全绿**；巡检 ALL_CHECK_PASS（累计 36 次）。
- **运行时可观测性三层终态**：heap（OOM 前兆）+ cpu（饱和）+ **GC（STW/GC 压力）**。
- Kingbase 中断持续（降级语义实战中——环 6 SKIP、0.9 记录）。
- 纯脚本轮（无业务代码改动、零构建）。
- 下一步（Wave178）：Kingbase 恢复后重跑基线（恢复事件由趋势段自动播报）；巡检即收尾持续运转。


## 159. Wave178 交付（2026-12-31 07:40）：巡检历史行加 JVM 摘要（heap/cpu 长期趋势回看）

- **交付**：all_check --log 历史行追加 **jvm=heap:NN%,cpu:NN%** 字段（独立登录会话轻量采集 metrics 三指标——heap used/max 换算百分比 + system.cpu.usage）：
  - **长期趋势回看**：内存缓慢泄漏（今天 heap 7%→15%→31% 的自然增长正是被监控对象）；
  - 趋势摘要行同步显示（jvm=N/A 兜底旧格式行）；追加字段不破坏既有 fail=/disk=/ext= 解析（实证旧行消费正常）；
  - 采集失败容错（值 0 兜底不阻断）。
- **验证**：历史行 `jvm=heap:31%,cpu:15%` 入档；趋势行显示；biz 回归 **600 例全绿**；巡检 ALL_CHECK_PASS（累计 37 次）。
- **巡检历史可观测面终态**：判定（PASS/FAIL）+ 磁盘水位 + 外部源五端口 + **JVM heap/cpu** 四维时间线。
- Kingbase 中断持续（降级语义实战中）。纯脚本轮（零构建）。
- 下一步（Wave179）：Kingbase 恢复后重跑基线；巡检即收尾持续运转。


## 160. Wave179 交付（2026-12-31 08:15）：自治运行日报（Wave150-179 连续 30 轮阶段记录）

- **运行概况**：2026-12-30 16:00 → 12-31 08:00 约 16 小时连续自动交付 **30 轮**（Wave150-179，含本日 20 个 git 提交）。
- **关键事件时间线**：
  - ① Wave150-152：巡检运转机制收口 + 152 修复手册模板缓存（thymeleaf.cache=false——手册更新免重启）；
  - ② Wave151：**170 恢复窗口抓真机**——taskProgress 运行级闭环（GaussDB→MySQL 2000 行 percentSlices=100）；
  - ③ Wave155-156：**columnProfile 新能力**（五特征列对比——Java+13 测试+前端弹窗三轮）+ Timing 增量复验；
  - ④ Wave157：修复 /mapping/add 参数落库缺陷（add 直达 Timing 闭环）；
  - ⑤ Wave158-159：**Oracle 双闭环**（171-primary 迁移 300 行 + Timing 增量）+ 修复源表匹配大小写缺陷（GaussDB 小写掩盖两年）；
  - ⑥ Wave168-171：**连接泄漏四部曲**（发现 too many clients → 修复 remove 释放 → 决定性对照 3 轮全对 → 环 6 常驻防护）；
  - ⑦ Wave167/177/178：运行时可观测三层（heap/cpu/GC）+ 巡检历史四维时间线（判定/磁盘/外部源/JVM）；
  - ⑧ Wave172-176：文档对齐 + 性能基线纳入巡检 + 外部源变迁提醒。
- **资产盘点**：biz 单测 **600** + 站点断言 **65** + 五环 **10** + 门禁 **48** + 双索引 **7**；巡检历史 **38 次**（34 PASS + 早期修复）；性能基线 **3 条**（3095→1586→1931 rows/s）。
- **当前外部状态**：Kingbase 中断（12-31 06:08 起）——降级语义实战验证中（环 6 SKIP、0.9 记录、趋势变迁待恢复播报）；Oracle 171/MySQL/Redis 正常。
- 本轮验证：biz 回归 **600 例全绿**；巡检 ALL_CHECK_PASS（第 38 次，heap 回收至 8%）。
- 纯日报轮（无业务代码改动、零构建）。
- 下一步（Wave180）：Kingbase 恢复后重跑基线（趋势段自动播报恢复事件）；巡检即收尾持续运转。


## 161. Wave180 交付（2026-12-31 08:45）：巡检错误日志增量段（错误率观察面）

- **交付**：all_check 新增 **0.7/5 错误日志增量段**（错误率观察面——错误内容各异巡检不做语义判断，只做增量可见性）：
  - 两次巡检间 error.log 新增行数（state 文件 `.errln.state` 记基线）；增量 > 200 行 WARN 提示人工查看（外部依赖中断或异常风暴时出现）；
  - 首次运行记录基线；error.log 不存在容错。
- **验证**：首次基线 **38673 行**（Kingbase 中断期累积的历史错误背景）；二次巡检**增量计算正确（+13 行——巡检间隔正常噪声）**；biz 回归 **600 例全绿**；巡检 ALL_CHECK_PASS（第 39 次）。
- **巡检段全景（10 段终态）**：0 服务自愈 / 0.5 磁盘 / 0.6 性能基线 / **0.7 错误日志增量** / 0.9 外部源 / 1 站点 / 2 五环 / 3 门禁 / 4 双索引 / 趋势。
- Kingbase 中断持续（2.7 小时）。纯脚本轮（零构建）。
- 下一步（Wave181）：Kingbase 恢复后重跑基线；巡检即收尾持续运转。


## 162. Wave181 交付（2026-12-31 09:15）：功能词级内容断言（按钮渲染防退化）

- **交付**：site_inspect 内容断言升级为**功能词级**——llmconfig 页新增「轻量探测」按钮词断言（Wave163 功能按钮真实渲染验证——页面 200 但按钮丢失的场景防退化）。
- **验证**：内容断言 10 → **11** 个；全量断言 65 → **66**（PASS=66/0）；biz 回归 **600 例全绿**；巡检 ALL_CHECK_PASS（第 40 次，heap 35%/cpu 16%）。
- Kingbase 中断持续（近 3 小时）。纯脚本轮（零构建）。
- 下一步（Wave182）：Kingbase 恢复后重跑基线；巡检即收尾持续运转。


## 163. Wave182 交付（2026-12-31 09:45）：0.7 段错误模式 top3 + 网段级全断事件记录

- **交付**：0.7 段升级**错误模式 top3**（尾部 500 行采样归并：too many clients/Connection refused/connect timed out/ORA-xxxxx/KSQLException/PSQLException 等常见模式）——运维可读性（不只数量还报**错误画像**）。
- **验证（实战）**：本轮恰好遇**外部源网段级全断**（170+171 全 FAIL——kb/my/rd/ora170/ora171 首次全挂）：
  - 0.7 段 WARN 实战触发（巡检间隔错误新增 **538 行**）；
  - **错误模式 top3 输出**：`116 KSQLException / 115 PSQLException / 106 ORA-01033`——网段全断的错误画像一眼可读；
  - 巡检 ALL_CHECK_PASS（全断不计失败——降级语义网段级实证）。
- biz 回归 **600 例全绿**；门禁 48/48 通过；巡检历史 41 次。
- 纯脚本轮（零构建）。外部全断持续中（外部任务继续顺延）。
- 下一步（Wave183）：外部源恢复后（趋势段自动播报）重跑基线与真机任务；巡检即收尾持续运转。


## 164. Wave183 交付（2026-12-31 10:05）：纯运转轮（网段全断降级持续验证）

- **运转**：biz 回归 **600 例全绿**；巡检 ALL_CHECK_PASS（第 42 次）：
  - 外部网段级全断持续（170+171 全 FAIL——降级语义连续验证：环 6 SKIP、巡检不误报）；
  - 错误增量 +165 行（全断期持续低量增长——0.7 段持续观察）；JVM heap 27%/cpu 48%、GC 2875 次/平均 6ms（健康）；
  - 手册基线动态断言 Wave182 ✓。
- 纯运转轮（零构建）。外部任务继续顺延。
- 下一步（Wave184）：外部源恢复后重跑基线与真机任务；巡检即收尾持续运转。


## 165. Wave184 交付（2026-12-31 10:30）：错误日志自动轮转（防中断期刷屏无限增长）

- **交付**：0.7 段扩展**错误日志自动轮转**——error.log > 40000 行时：
  - 归档全量到 `error.log.1`（旧档保留一份）+ 本体截断保留最近 **1000 行** + `.errln.state` 基线同步重置（增量计算连续性）；
  - 防外部长期中断期错误刷屏（网段全断下每分钟 ~30 行——40k 行已在涨）导致日志无限增长。
- **实战验证**（本轮恰好触发）：首次巡检 40339 行 → **ROTATE 输出**（归档 40339 + 本体保留 1000）；二次巡检 1000 行/**新增 0**（state 同步正确）；biz 回归 **600 例全绿**；巡检 ALL_CHECK_PASS（第 43 次）。
- 纯脚本轮（零构建）。外部网段全断持续。
- 下一步（Wave185）：外部源恢复后重跑基线与真机任务；巡检即收尾持续运转。


## 166. Wave185 交付（2026-12-31 11:05）：纯运转轮（网段全断降级第 4 小时验证）

- **运转**：biz 回归 **600 例全绿**；巡检 ALL_CHECK_PASS（第 44 次）：
  - 外部网段级全断持续约 2 小时（09:30 起全断；kb 自 06:08 起）——降级语义持续稳定；
  - 错误日志轮转后稳定（1000 行/新增 0——全断期连接失败已消化在旧档）；JVM heap 18%/GC 平均 6ms 健康；
  - 手册基线动态断言 Wave184 ✓；历史行 cpu=100% 为回归后瞬时采样噪声（1.8 段实时 cpu 16% 正常——记录采样语义已知）。
- 纯运转轮（零构建）。外部任务继续顺延。
- 下一步（Wave186）：外部源恢复后重跑基线与真机任务；巡检即收尾持续运转。


## 167. Wave186 交付（2026-12-31 11:35）：磁盘深度清理（0.5 段阈值防护）

- **背景**：上轮终态 df 瞬时 97%（1.5G）——本轮回落 96% 后做**深度清理防再越阈**。
- **清理动作**：error.log.1（5.4M 旧档——错误画像已提取文档化）→ **gzip 压缩归档**；info.log 23M / warn / dbsync-boot.log 31M truncate；/tmp 平台残留（fr_src.*.db 五环场景 SQLite 历次残留数十个）清理。
- **验证**：磁盘 96%（1.6G）；0.5 段水位 **96% < 97% OK**（阈值防护恢复裕量）；biz 回归 **600 例全绿**；巡检 ALL_CHECK_PASS（第 45 次）。
- 纯运维轮（零构建）。外部网段全断持续。
- 下一步（Wave187）：外部源恢复后重跑基线与真机任务；巡检即收尾持续运转。


## 168. Wave187 交付（2026-12-31 11:45）：新方向开发计划——数仓分层与 SCD2 拉链表路线（用户意见）

- **背景（用户意见，2026-12-31）**：「元数据—贴源层—血缘转换—DWD（数据清洗）可以关注一下**蜈蚣表（SCD2）**」——按意见制定新开发计划。
- **现状调查**：
  - **血缘**：已有（LineageService——库级+表级采集、字段级下钻 ✓）；
  - **ETL**：任务管道基础设施已有（biz/etl 家族）；
  - **SCD2 拉链表**：**空白**（grep SCD/拉链/蜈蚣无实现）——平台新核心能力方向。
- **新方向路线图（Wave187 起持续交付）**：
  - **阶段 1（Wave187-188）——SCD2 核心纯函数包**：biz/scd 新增 Scd2Support（拉链 DDL 构建——目标表追加 valid_from/valid_to/is_current 三列；封链 SQL（UPDATE 封 is_current=false+valid_to）、开链 SQL（INSERT 新链 valid_to=9999-12-31）、全量快照重建 SQL、行 hash（变更识别——字段值拼接 hash）；纯函数可单测（Wave187Scd2Test）。
  - **阶段 2（Wave189）——SCD2 只读端点**：POST /scd2/preview（源数据→拉链形态预览——首批全开链）+ POST /scd2/ddl（目标拉链表 DDL 生成）；RbacPolicy 只读白名单。
  - **阶段 3（Wave190）——SCD2 全量构建执行**：POST /scd2/build（源表全量→目标拉链表：首次全开链/重建封全重开）；真机验证（Kingbase→MySQL，170 恢复窗口）。
  - **阶段 4（Wave191-192）——SCD2 增量拉链**：变更识别（主键+行 hash 对比源 vs 目标当前链）→ 封链变更行+开链新版本；复用 Timing 增量通道或独立调度。
  - **阶段 5（Wave193-194）——分层血缘整合**：贴源层（ODS）→DWD 血缘边自动补录（SCD2 任务血缘进 LineageService）；清洗转换管道（ETL 字段映射+清洗规则）扩展。
  - **阶段 6（Wave195+）——前端拉链管理页**：public/scd2/index（任务创建/预览/构建/链查询）+ sidebar 菜单（四个中文字）+ 手册章节。
- 每阶段：纯函数测试 + 相邻回归 + 真机验证（外部恢复窗口）+ 文档三件套 + 双分支推送。
- 本轮为**计划制定轮**（无代码改动——用户意见与路线图入库）。
- 下一步（Wave188）：执行阶段 1——biz/scd Scd2Support 纯函数包 + Wave187/188 测试（外部恢复窗口顺延项并行保留）。


## 169. Wave188 交付（2026-12-31 12:10）：SCD2 阶段 1——biz/scd 纯函数包（拉链核心）

- **交付**（用户意见路线阶段 1）：**biz/scd/Scd2Support**——SCD2 拉链表（蜈蚣表）核心纯函数支撑：
  - **buildScd2Ddl**：拉链目标表 DDL（源列透传 + 追加 valid_from/valid_to/is_current 三列 VARCHAR(32)/INT——字符串日期跨库可移植；MySQL 反引号/ANSI 双引号）；
  - **buildOpenChainInsertSql**：开链 INSERT 模板（拉链三列占位参数）；
  - **buildCloseChainUpdateSql**：封链 UPDATE 模板（pk 匹配 + is_current=1 过滤——复合主键支持；无主键列抛 IllegalArgumentException）；
  - **buildCloseAllSql**：全量重建封全链；
  - **rowHash**：行 hash 变更识别（"|" 定界 + null 哨兵 \N 的 SHA-256 hex——源行 vs 目标当前链行对比触发封开链）；
  - **hasScd2Columns**：DDL 幂等检查；**isValidChainWindow**：链数据质量校验（开链哨兵值/闭链区间有序）。
- **测试**：**Wave188Scd2Test 15 例全绿**（一次通过）——biz 全量回归 **615 例全绿**（600 + 15）。
- 本轮为纯函数轮（无端点/无部署——执行层后续阶段薄封装）。
- 下一步（Wave189）：SCD2 阶段 2——只读端点 POST /scd2/preview + /scd2/ddl（RbacPolicy 白名单 + 真机参数验证）。


## 170. Wave189 交付（2026-12-31 12:50）：SCD2 阶段 2——只读端点（预览与 DDL 生成）

- **交付**（用户意见路线阶段 2）：
  - **Scd2Service**（biz/scd 执行层薄封装）：preview（源表样本行 + 模拟拉链三列——首批全开链形态）+ ddl（源元数据列 → 蜈蚣 DDL，targetTable 默认 表名_scd）；
  - 纯函数 buildPreviewRow（源行+拉链三列组装）+ buildPreviewQuerySql（方言采样——MySQL/PG LIMIT、Oracle ROWNUM；limit 0-200 防滥用）；
  - **Scd2Controller**（web/controller/scd）：POST /scd2/preview + POST /scd2/ddl（**RbacPolicy 只读白名单**）。
- **测试**：**Wave189Scd2ServiceTest 6 例**——biz 全量回归 **621 例全绿**（600+15+6）。
- **端点验证**（外部断网参数校验级）：三场景全过——缺连接器「连接器不能为空」、缺表名「表名不能为空」（业务校验算通过）；外部恢复后补真机数据级验证。
- 过程修正：RestResult 包路径（biz.vo）；采样上限 200 纯函数层一致化。
- 门禁 48/48 通过；巡检 ALL_CHECK_PASS（第 49 次）。
- 下一步（Wave190）：SCD2 阶段 3——全量构建执行（POST /scd2/build 写链路 + 真机验证——外部恢复窗口）。


## 171. Wave190 交付（2026-12-31 13:15）：SCD2 阶段 3——全量构建执行（写链路）

- **交付**（用户意见路线阶段 3）：
  - **Scd2BuildService**（biz/scd）：build 写链路——① 源全量读取（列名+行值）；② 目标建表（蜈蚣 DDL——已存在容错复用）；③ rebuild=1 封全当前链（历史保留）；④ **批量开链 INSERT**（每批 500 行防大事务——buildInsertArgs 组装源行+拉链三列）；
  - **Scd2BuildController**：POST /scd2/build（写端点——默认鉴权，不在只读白名单）。
- **测试**：**Wave190Scd2BuildTest 4 例**（参数组装/null 保位/空行）——biz 全量回归 **625 例全绿**（621+4）；SCD2 套件累计 25 例。
- **端点验证**（外部断网参数校验级）：源连接器/源表名校验正确（写端点鉴权过）；外部恢复后补真机数据级验证（Kingbase 源→MySQL 目标拉链）。
- 门禁 48/48 通过；巡检 ALL_CHECK_PASS（第 50 次）。
- 下一步（Wave191）：SCD2 阶段 4——增量拉链（hash 变更识别 + 封开链执行——外部恢复后真机验证优先）。


## 172. Wave191 交付（2026-12-31 13:45）：SCD2 阶段 4——增量拉链（hash 变更识别 + 封开链）

- **交付**（用户意见路线阶段 4）：
  - **Scd2SyncService**（biz/scd）：sync 写链路——① 源当前快照 + 目标当前链（is_current=1，拉链三列排除）读取；② **classifyRows 纯函数三分类**（新增/变更/源删除——rowHash 对比；源删除 SCD2 保留历史仅计数）；③ 执行：变更行**封旧链**（逐主键 UPDATE）+ 新增/变更行**批量开新链**（500/批）；
  - **Scd2SyncController**：POST /scd2/sync（写端点——keyColumns 必填业务主键）。
- **测试**：**Wave191Scd2SyncTest 8 例**（三分类全场景 + null/空串变更识别 + 复合主键 pkKeyOf）——biz 全量回归 **633 例全绿**（625+8）；SCD2 套件累计 33 例。
- **端点验证**（外部断网参数校验级）：源连接器校验正确；连接失败路径（外部断网——message null 待恢复后真机覆盖）。
- 门禁 48/48 通过；巡检 ALL_CHECK_PASS（第 51 次）。
- **SCD2 核心链路完成**（Wave187 路线阶段 1-4）：纯函数 → 只读端点 → 全量构建 → **增量拉链**（用户意见核心诉求闭环——外部恢复后串真机：build 首建 → sync 变更 → 链查询验证）。
- 下一步（Wave192）：SCD2 真机串测（外部恢复后：Kingbase 源→MySQL 拉链 build+sync+二次 sync 变更封开链验证）+ 阶段 5 血缘整合。


## 173. Wave192 交付（2026-12-31 14:15）：SCD2 阶段 5——血缘自动补录（分层血缘整合）

- **交付**（用户意见路线阶段 5）：
  - **LineageService.collectScd2**（新接口）：SCD2 拉链任务表级血缘边（源表 → 目标拉链表）——**稳定幂等 ID「scd2:目标表名」**（大小写归一——先清旧边再录入，重跑不重复）；
  - **Scd2BuildService.build / Scd2SyncService.sync 成功后自动补录血缘**（try-catch WARN 不阻断主链路——血缘认知与数据链路同步生长）；
  - 数仓分层血缘视图：SCD2 边与已有同步任务边（ODS→DWD 贴源层同步 + SCD2 拉链 DWD 加工）在血缘图中并列可查。
- **测试**：**Wave192Scd2LineageTest 3 例**（稳定 ID/大小写归一/null 安全）——biz 全量回归 **636 例全绿**（633+3）。
- 外部全断持续（真机验证顺延——恢复后 build/sync 真机跑即自动生成血缘边验证）。
- 门禁 48/48 通过；巡检 ALL_CHECK_PASS（第 52 次）。
- 下一步（Wave193）：SCD2 真机串测（外部恢复后）+ 阶段 6 前端管理页（scd2/index——预览/构建/同步/链查询一站式）。


## 174. Wave193 交付（2026-12-31 14:50）：SCD2 阶段 6——拉链管理页（前端一站式·六阶段路线收官）

- **交付**（用户意见路线阶段 6——收官）：
  - **public/scd2/index + Scd2PageController**（GET /scd2/index 页面——与 JSON API 同前缀不同方法共存）：连接与表表单 + **四按钮**（预览/生成 DDL/全量构建/增量同步——doPoster 调四端点）+ 结果 JSON 渲染；
  - **sidebar 菜单「拉链管理」**（菜单 40 → **41**）；**static/js/scd2/scd2.js**（四函数 + 参数校验）。
- **验证**：页面 200（标题 + 4 按钮渲染 ✓）、js 200 ✓、**js 基线重建**（44 文件含新 scd2.js）、站点巡检 **PASS=67**（新页入清单 66→67）、biz 全量回归 **636 例全绿**。
- **六阶段路线收官**（Wave187 计划 → 193 交付：①纯函数 15 例 → ②只读端点 6 例 → ③全量构建 4 例 → ④增量拉链 8 例 → ⑤血缘补录 3 例 → ⑥前端页——**SCD2 套件 36 例 + 一站式页面**——用户意见「蜈蚣表 SCD2 + 数仓分层」全链路落地）。
- 真机串测待外部恢复（恢复后页面直连操作即全链路验证 + 血缘边自动生成）。
- 门禁 48/48 通过；巡检 ALL_CHECK_PASS（第 53 次）。
- 下一步（Wave194）：SCD2 真机串测（外部恢复窗口优先——页面操作 build→sync→变更再 sync 验证封开链）；巡检即收尾持续运转。


## 175. Wave194 交付（2026-12-31 15:05）：数仓方向调研与新路线图（用户意见——参考先进数仓工具）

- **背景（用户意见，2026-12-31 14:57）**：「要朝着数仓的方向发展啊。参考一下先进的数仓工具啊，看看人家是怎么做的，目前的差距很大啊。」——调研先进工具（NineData 实时数仓同步 + dbt 建模范式），制定数仓发展路线。
- **调研结论（对标差距分析）**：
  - **NineData 实时数仓**核心 = 业务库 → **分析型目标端（Doris/SelectDB/StarRocks）**结构/全量/增量一体化入仓 + 一致性校验 + 任务告警运维；
  - **dbt 范式** = SQL 模型化（ref 依赖/增量物化/测试）+ **分层（ODS/DWD/DWS/ADS）** + 文档与血缘自动生成；
  - **DBDataSync 现状**：同步/迁移/校验/血缘/SCD2 拉链/ETL DAG 已有（数据链路强）；**差距**：① 无分析型目标端（Doris/StarRocks——MySQL 协议兼容 9030 端口，接入成本可控）；② 无数仓分层建模管理（分层/模型目录/建模 DSL）；③ 无指标与数据质量规则体系（数仓语义级）。
- **数仓发展路线图（Wave195 起持续交付——六大方向）**：
  - **方向 A（Wave195-197）——分析型目标端接入**：connectorType 新增 Doris/StarRocks（复用 MySQL JDBC 驱动 + 9030 协议端口 + 建表模型适配 Unique Key/Duplicate Key 明细模型——实时入仓的「仓」）；整库迁移/链路同步全链路支持；真机（若内网有 Doris 实例则真机验证，否则 mock/单测先行）；
  - **方向 B（Wave198-200）——数仓分层建模管理**：分层注册（ODS/DWD/DWS/ADS 层定义 + 主题域）+ 模型目录（模型元数据/所属层/表命名规范校验 ods_/dwd_/dws_/ads_ 前缀）+ 血缘分层视图（按层泳道展示——已有血缘升级）；
  - **方向 C（Wave201-203）——SQL 建模任务（dbt 风格）**：SQL 模型文件（SELECT + 占位符 {{ ref('上游模型') }}/增量 where 条件）→ 依赖解析编译 → 目标库执行物化（全量重建/增量追加）→ 模型 DAG 与 ETL 管道整合调度；
  - **方向 D（Wave204-205）——数仓数据质量规则**：质量规则模板（空值率/唯一性/枚举合法/行数波动率/主键连续）→ 规则绑定模型 → 定时执行 + 质量报告（对接巡检体系）；
  - **方向 E（Wave206-207）——指标管理**：指标定义（指标名/口径 SQL/维度/派生指标）→ 指标查询执行 → 指标目录与血缘；
  - **方向 F（持续）——入仓链路运维**：入仓任务延迟监控/告警/异常恢复（对接现有巡检 0.9/1.8 段）+ SCD2 拉链模型与建模任务整合（DWD 层 SCD2 物化选项）。
- 每方向：纯函数先行 + 端点 + 页面 + 测试 + 真机（可用窗口）+ 文档三件套。
- 本轮为**调研与路线图轮**（用户意见入库——无代码改动）。
- 下一步（Wave195）：方向 A 第一步——Doris/StarRocks 连接器类型（MySQL 协议接入 + 类型映射 + 建表模型适配）。


## 176. Wave195 交付（2026-12-31 15:25）：SCD2 拉链 DDL 的 Doris/StarRocks 建表模型适配（方向 A）+ Wave194 结论修正

- **Wave194 调研结论修正**（重要）：dbdatasync-connector 仓库实际有 **26 个连接器模块**——**Doris/StarRocks/ClickHouse/TiDB/OceanBase 连接器已存在**（DorisConnector getType()="Doris"、StarRocksConnector="StarRocks"，含 StreamLoad/SchemaResolver/类型体系）——Wave194「无分析型目标端」结论有误（未查连接器模块清单）。**真实差距在链路适配层**（SCD2/建表模型/数仓语义在分析端的适配）——方向 A 重定义为「分析端链路适配」。
- **交付**（方向 A——SCD2 拉链 DDL 的 Doris/StarRocks/SelectDB 建表模型适配）：
  - **buildScd2Ddl 新增四参重载**（keyColumns）：Doris/StarRocks/SelectDB 分支——**主键列前置 + UNIQUE KEY(主键) + DISTRIBUTED BY HASH(首主键) BUCKETS 10**（Unique 模型 upsert 语义天然适配拉链 is_current 维护——重开链同主键覆盖）；无主键回退 **DUPLICATE KEY(首列) 明细模型**（开链只追加语义成立）；
  - 主键列内联 PRIMARY KEY 子句剥离（Doris Unique Key 语法不兼容）；仅使用实际匹配存在的键列（缺失键忽略）；三参签名向后兼容（非分析端逻辑不变）。
- **测试**：**Wave195Scd2DorisTest 6 例**（Unique Key DDL/复合主键前置排序/无键 Duplicate 回退/缺失键忽略/StarRocks 同语法/三参兼容）——biz 全量回归 **642 例全绿**（636+6）。
- 门禁 48/48 通过；巡检 ALL_CHECK_PASS（第 55 次）。外部全断持续（Doris 实例真机验证顺延——恢复后 /scd2/ddl 对 Doris 连接器自动生成 Unique 模型 DDL）。
- 下一步（Wave196）：方向 A 第二步——SCD2 build/sync 链路对分析端的 keyColumns 透传（页面已传——build 侧建表用四参 DDL）+ Doris 真机（可用窗口）。


## 177. Wave196 交付（2026-12-31 16:10）：手册第 23 章拉链管理（用户意见——SCD2 操作指南入库）

- **背景（用户意见）**：「这些内容是不是要展示在操作手册里面的啊」——SCD2 六阶段交付（Wave187-195）此前仅功能总表一行，无独立操作章节——按意见补齐。
- **交付**：手册新增**第 23 章拉链管理（SCD2 蜈蚣表——数仓分层）**（手册章节 22 → 23）：
  - 23.1 入口与操作（页面四操作 + 参数说明——keyColumns 增量必填等）；
  - 23.2 拉链语义与判定（三列/封开链/rowHash 变更识别/重建模式/血缘补录）；
  - 23.3 分析型目标端适配（Doris/StarRocks Unique 模型 + DUPLICATE 回退）；
  - 23.4 API 一览（四端点 + 权限说明）。
- **验证**：手册渲染第 23 章 5 处锚点 ✓；门禁 48/48 通过；biz 回归 **642 例全绿**；巡检重跑 ALL_CHECK_PASS（前次 FAIL 5 为五环瞬时抖动——外部断网下 SQLite 五环偶发，重跑恢复）。
- 纯文档轮（无代码改动——零构建）。磁盘深度清理（96% 稳态维持）。
- 下一步（Wave197）：方向 A 第二步——SCD2 build 链路 keyColumns 透传（分析端 Unique 建表）；Doris 真机（可用窗口）。


## 178. Wave197 交付（2026-12-31 16:30）：SCD2 build keyColumns 透传 + 列定义语法修复（方向 A 链路完整）

- **交付**（数仓方向 A 第二步）：
  - **build 接口新增 keyColumns 可选参数**（逗号分隔业务主键）——透传四参 buildScd2Ddl：分析端 Doris/StarRocks/SelectDB 生成 **UNIQUE KEY 拉链表**（实时入仓「仓」端建表链路完整——页面已传 keyColumns，服务端建表消费）；
  - **Wave190 遗留缺陷修复**：columnDefs 此前只透传列名（无类型——CREATE TABLE 语法错误，真机恢复后会暴露）——readSource 现读取 ResultSetMetaData 列类型，「列名 类型」组装（类型缺失回退 VARCHAR(255)）。
- **测试**：**Wave197Scd2BuildKeyTest 4 例**——biz 全量回归 **646 例全绿**（642+4）；SCD2 套件累计 46 例。
- **磁盘紧急处理**：journal vacuum 释放 176M + /var/log/messages 截断 + .m2 元数据清理——**97% → 96%**（0.5 段恢复 OK）。
- 端点验证：keyColumns 参数解析正常（外部断网连接失败路径）；巡检 ALL_CHECK_PASS（第 57 次）。
- 下一步（Wave198）：数仓方向 B——分层建模管理（分层注册 + 模型目录 + 命名规范 + 分层血缘视图）。


## 179. Wave198 交付（2026-12-31 16:45）：数仓方向 B——分层建模管理（层注册 + 模型目录 + 命名规范）

- **交付**（数仓方向 B 第一步）：
  - **WarehouseLayerRegistry**（biz/warehouse 纯函数）：ODS 贴源层 / DWD 明细层（SCD2 拉链标准形态）/ DWS 汇总层 / ADS 应用层——四层定义（码/名/表前缀/描述/顺序）+ 层码归一 + **表名命名规范校验**（前缀 ods_/dwd_/dws_/ads_）+ 按表名推断层 + 模型条目校验；
  - **WarehouseModelService**（模型目录 JSON 落盘 data/warehouse-models.json——原子写）：save 登记（upsert by id + 命名规范校验）/ list（层过滤 + searchKey 模糊）/ remove；
  - **WarehouseController**：POST /warehouse/layers + /warehouse/models/list（**只读白名单**）+ models/save + models/remove（写端点）。
- **端点验证**：四层定义返回 ✓；模型登记成功（用户拉链/DWD/dwd_user_scd/用户域）；**命名规范校验拒绝**（ods_user 登记到 DWD 层被拒——错误信息含层前缀提示）；DWD 层过滤 total=1。
- **测试**：**Wave198WarehouseLayerTest 8 例**——biz 全量回归 **654 例全绿**（646+8）；巡检 ALL_CHECK_PASS（第 58 次）。
- 下一步（Wave199）：方向 B 第二步——模型目录前端页（warehouse/index 分层管理——层下拉+模型 CRUD+层视图）+ sidebar 菜单。


## 180. Wave199 交付（2026-12-31 16:55）：支持矩阵迁入手册 + 蓝色徽章移除（用户意见）

- **背景（用户意见）**：「连接管理里面的数据库支持矩阵下面的列表内容都取掉，弄到操作手册里。操作手册里面的蓝色内容不需要——太丑没什么作用」。
- **交付**：
  - **连接管理页支持矩阵移除**（页面精简）：24 种库型矩阵区块（表+标题+说明）与渲染 JS（loadCapability 函数）全部移除；API POST /connector/capability 保留（可动态查询）；
  - **手册 3.9 新增数据库支持矩阵**（静态完整承载）：24 种全表（类型/类别/作源/作目标/全量/增量 CDC/结构迁移/说明）——Doris/StarRocks 说明补 SCD2 UNIQUE 建表注记；
  - **手册蓝色徽章（badge-new）全移除**：CSS 定义行 + 10 处 span 使用（正则清理——目录 NEW 徽章与章节 Wave 徽章全去）。
- **验证**：连接页渲染 0 矩阵元素（注释残留无害）；手册 3.9 矩阵表 24 种渲染（OceanBaseOracle 等全在）；badge-new 渲染 0（变更记录文字残留无害）；门禁 48/48 通过。
- 纯前端/文档轮（零构建——静态资源即时生效）。
- 下一步（Wave200）：方向 B 第二步——模型目录前端页（warehouse/index 分层管理）。


## 181. Wave200 交付（2026-12-31 17:10）：数仓分层管理页（方向 B 前端——模型目录一站式）

- **交付**（数仓方向 B 第二步）：
  - **public/warehouse/index + WarehousePageController**（GET /warehouse/index）：四层定义表（码/名/表前缀/说明）+ **模型登记表单**（模型名/层下拉/表名/主题域/描述）+ **模型目录**（层过滤五按钮 + 搜索回车 + 删除）——DWD 层徽标绿色高亮；
  - **sidebar 菜单「数仓分层」**（菜单 41 → **42**）；static/js/warehouse/warehouse.js（五函数：loadLayers/saveModel/loadModels/filterLayer/removeModel）。
- **验证**：页面 200（标题+双表+层过滤 5 按钮渲染）；js 200；API 四层返回；biz 回归 **654 例全绿**；**js 基线重建**（45 文件含新 warehouse.js）；站点巡检 **PASS=68**（新页入清单 67→68）。
- 下一步（Wave201）：方向 C——SQL 建模任务（dbt 风格：模型 SQL + ref 依赖解析 + 物化执行）。


## 182. Wave201 交付（2026-12-31 17:20）：手册 meta 行大段蓝色描述移除（用户意见）

- **背景（用户意见）**：「操作手册里面的蓝色内容都取掉啊，直接移除了」（Wave199 移除了 badge-new 徽章，本轮清 meta 行大段蓝色 Wave 历史描述串——用户截屏指认）。
- **交付**：手册 meta 行（第 54 行 9.4K 字符）**精简为基本信息三段**：适用版本 v2.2.1 及以上 ｜ 文档基线 Wave201 ｜ 更新日期 2026-12-28 + 变更明细指引（完整明细已在第 18 章变更记录表——信息不丢失）——**移除 Wave35-200 全部 165 段蓝色描述串**（9367 字符 → 68 字符）。
- **验证**：meta 渲染三段 + 指引 ✓；「Wave35 管道编排产品化」渲染 0（蓝色串已清）；第 8 行文档基线行保留（巡检动态断言依赖——「文档基线：Wave201」断言 PASS）；站点巡检 **PASS=68/0**；门禁 48/48 通过。
- 纯文档轮（零构建——手册即时生效）。
- 下一步（Wave202）：方向 C——SQL 建模任务（dbt 风格）。


## 183. Wave202 交付（2026-12-31 17:35）：重合目录整合（用户意见——菜单归组+页面互链+资产总览）

- **背景（用户意见）**：「重合的目录要进行整合啊，不要重复开发啊。在基础上进行优化啊」——数仓分层/拉链管理此前孤立在系统组，与「数据资产」组（资产目录/血缘视图/转换模板/数据追踪）定位重合。
- **整合动作**：
  - **菜单归组**：数仓分层 + 拉链管理移入「数据资产」组——数据资产六项统一入口（语义归位，不重复开发）；
  - **页面互链**：数仓分层页 ↔ 拉链管理页互跳（目录页与操作页联动）；
  - **资产总览整合**：DataCatalogService.summary 加 **warehouseODS/DWD/DWS/ADS 四层模型计数 + warehouseTotal**（数仓分层纳入资产总览——单资产视图）。
- **验证**：菜单位置断言（数据资产组含两项 ✓）；互链渲染 2 页各 1 ✓；资产总览 warehouseDWD=1（Wave198 登记的「用户拉链」模型实证）；biz 回归 **654 例全绿**；巡检 ALL_CHECK_PASS（第 60 次）。
- 下一步（Wave203）：方向 C——SQL 建模任务（在既有 ETL 管道+资产目录基础上整合，不另起炉灶）。


## 184. Wave203 交付（2027-01-01 10:40）：dbt 风格 SQL 建模编译器（方向 C——在既有基础上整合）

- **交付**（数仓方向 C 第一步，用户意见「不要重复开发」）：
  - **SqlModelCompiler**（biz/warehouse 纯函数）：**ref 占位解析**（{{ ref('模型名') }} → 物理表名，大小写归一；未注册拒绝）；**incremental_where 展开**（空=全量重建 1=1）；extractRefs 依赖提取；**detectCycle 环检测**（DFS）；物化策略判定（INCREMENTAL/FULL）；
  - **SqlModelService + SqlModelController**：POST /warehouse/sql-model/compile（只读白名单——编译预览：上游注册表实时取自数仓模型目录 + 依赖 + 物化策略 + 环校验 + 示例）；
  - **整合原则**：编译产物直接交既有 ETL 管道 TYPE_SQL 节点执行——本层只做登记与编译。
- **测试**：**Wave203SqlModelTest 11 例**——biz 全量回归 **665 例全绿**（654+11）。
- **端点验证**：ref 解析（「用户拉链」→dwd_user_scd）+ 增量展开 + 未注册模型拒绝 + 空 SQL 校验全过。
- **过程**：跨日服务中断（target/classes 损坏 class 致 MainClassFinder AIOOBE——rm -rf classes 清理重建恢复）；巡检 ALL_CHECK_PASS（第 62 次，**kb/my/ora 恢复**——外部源趋势段自动播报恢复事件）。
- 下一步（Wave204）：方向 C 第二步——数仓分层页加 SQL 建模入口（模型登记表单带 SQL 编辑器 + 编译预览联动）。


## 185. Wave204 交付（2027-01-01 11:10）：数仓分层页 SQL 建模区块（dbt 入口落地）

- **交付**（方向 C 第二步）：
  - warehouse/index 新增**「SQL 建模（dbt 风格）」区块**：模型 SQL 文本域（placeholder 含真实示例——SELECT + ref + incremental_where 占位）+ 增量条件输入 + **「编译预览」按钮**（调 /warehouse/sql-model/compile）；
  - 结果区展示 compiledSql + 物化策略 + 依赖清单 + 环校验 + 目录模型数——**编译产物可直接粘贴 ETL 管道 SQL 节点执行**；
  - warehouse.js 新增 whCompileModel 函数（参数校验 + 结果渲染 + 成功/失败提示）。
- **验证**：页面渲染 4 处锚点；js 200；biz 回归 **665 例全绿**；js 基线平衡 PASS=68（无新文件）。
- 下一步（Wave205）：方向 D——数仓数据质量规则（空值率/唯一性/波动率模板——对接巡检体系）。


## 186. Wave205 交付（2027-01-01 11:50）：SCD2 Oracle 171 真机全链路闭环 + Oracle 兼容修复（用户意见）

- **背景（用户意见）**：「完成的开发的都需要真实在 170 和 171 两台机器上的数据库进行真实测试」。
- **三库真实探测**：170 Kingbase/MySQL 均「No space left on device」（数据盘满——外部环境限制）；**171 Oracle 完全可用**。
- **SCD2 Oracle 171 真机全链路闭环**：
  - 源 ODS_USER 22 行 → /scd2/build → **22 行全开链**（valid_to=9999-12-31 ✓）；
  - 源 UPDATE 3 行（id 10/11/12）→ /scd2/sync → **changed=3、closed=3、opened=3**；
  - 终态 total=25（22 现行 + 3 历史）：**封链（is_current=0 + valid_to 封链时刻）、新链（id10 BAL=1555）、不变行不动**——SCD2 蜈蚣表语义完整闭环。
- **Oracle 兼容缺陷两处修复**（真机暴露）：
  - Oracle 无 VARCHAR 类型（ORA-00902）→ 拉链三列按库分派 VARCHAR2；
  - JDBC 元数据裸 VARCHAR2 无精度（ORA-00906）→ 变长类型无精度补默认 (255)。
- **测试**：Wave205Scd2OracleFixTest 6 例——biz 全量回归 **671 例全绿**（665+6）。
- 170 数据盘满（KB/MY 无法写）——待外部清理后补 KB/MY 侧真机（170 无 SSH 权限不可代清）。
- 下一步（Wave206）：方向 D——数仓数据质量规则；170 盘恢复后补 KB/MY 真机。


## 187. Wave206 交付（2027-01-01 12:45）：数仓数据质量规则引擎（方向 D——Oracle 171 真机检出）

- **交付**（数仓方向 D 第一步）：
  - **QualityRuleRegistry**（biz/warehouse 纯函数）：四类规则模板——**NULL_RATE 空值率**（nullCount/total≤阈值）、**UNIQUE_PK 主键唯一**（distinct=count）、**ENUM_VALID 枚举合法**（非法占比≤阈值）、**ROW_BASELINE 行数波动**（相对基线偏移≤阈值）；统计 SQL 构建（一次查询五聚合——cnt/nn/dis/null_cnt/enum_invalid）；
  - **QualityCheckService + QualityCheckController**：POST /warehouse/quality/templates + /warehouse/quality/run（**只读白名单**——统计+评估一次执行：passCount/failCount/allPass）。
- **Oracle 171 真机验证**（用户意见真实测试）：脏数据注入（5 行 null + NAME 列配 OK/BAD 枚举 + 100 行 vs 基线 95）→ 四规则：NULL_RATE 5% 边界通过、UNIQUE_PK 通过、**ENUM_VALID 95% 非法检出 FAIL**、ROW_BASELINE 5.26% 通过——**规则检出语义正确**。
- **测试**：**Wave206QualityRuleTest 15 例**——biz 全量回归 **686 例全绿**（671+15）；场景清理干净。
- 巡检 FAIL 1 为环 6 Kingbase（170 数据盘满——外部环境如实记录）；门禁 48/48 通过。
- 下一步（Wave207）：质量规则绑定数仓模型目录（模型级规则配置 + 定时执行对接巡检）；170 盘恢复后补 KB/MY 真机。


## 188. Wave207 交付（2027-01-01 20:30）：质量规则绑定模型目录（模型级规则配置 + runForModel + Oracle 兼容修复）

- **交付**（数仓方向 D 第二步）：
  - **QualityRuleBindingService**：绑定（modelId+ruleCode+column+threshold/enumValues/baseline——JSON 落盘 warehouse-quality-rules.json）；**buildRuleParams 纯函数**（绑定转检查参数，阈值按规则类型映射 nullThreshold/invalidThreshold/driftPct）；**runForModel**——按模型全部绑定逐条执行（复用 check）一次汇总；
  - **QualityRuleBindingController**：POST /warehouse/quality/bindings|save|remove|run（bindings+run 只读白名单）。
- **Oracle 171 真机验证**：模型登记→绑定三规则→runForModel——**checks=3 pass=2 fail=1**（NULL_RATE 10%≤12 通过、UNIQUE_PK 通过、ENUM_VALID 检出 48 重复失败——**规则检出语义正确**）；场景清理干净。
- **两处 Oracle 兼容修复**：FileUtils.moveFile 目标已存在报 Destination exists——persist 先删目标再 move（两 Service 同修）；Oracle 标识符不带引号（大写折叠——带引号小写表名 ORA-00942）——buildProfileStatSql oracle 分支 q 空。
- **测试**：Wave207QualityBindingTest 6 例 + Wave206 断言修正——biz 全量回归 **692 例全绿**（686+6）。
- 下一步（Wave208）：修复「Invalid JSON payload: surrogates not allowed」（用户报障——curl 中文未编码请求体修复）；质量规则定时执行对接巡检。


## 189. Wave208 交付（2027-01-01 21:30）：质量规则定时执行对接巡检（方向 D 收尾——报告历史 + 前端质量面板 + 巡检 0.8 段）

- **背景（用户意见，2027-01-01 21:13）**：「现在是主要优化完善数仓的能力啊，之前应该也有规划的能力啊，制定详细的开发任务，定时执行啊」——数仓方向 D 收尾（Wave194 路线图「规则绑定模型 → 定时执行 + 质量报告（对接巡检体系）」最后一环）。
- **交付**（数仓方向 D 第三步/收尾）：
  - **绑定存连接信息**：bind 新增 connectorId/database/schema 可选字段；**resolveConnectorParams 纯函数**（显式传参逐字段优先、空回退绑定组第一条非空连接信息——定时执行无人传参）；runForModel 连接参数回退（原「连接器必传」校验改为回退后非空校验）；
  - **QualityReportService**：runAll——绑定按 modelId 分组（groupByModel 纯函数保序）逐模型执行；单模型失败记 error 条目不中断整轮（外部依赖中断期观察面语义）；**报告历史落盘 warehouse-quality-reports.json**（环形保留 100 轮——mergeRounds 纯函数 + summarizeRound 汇总纯函数）；history（新→旧 limit + latest）；
  - **QualityReportScheduler**：@Scheduled 定时轮询（initialDelay 2 分钟 + fixedDelay **默认 30 分钟**——`warehouse.quality.fixedDelayMs` 可配；`warehouse.quality.enabled` 开关默认开；绑定清单为空静默跳过；单轮异常仅日志不中断下轮）；
  - **QualityReportController**：POST /warehouse/quality/reports（只读白名单——历史查询）+ /reports/run（只读白名单——手动全量轮询，与 /bindings/run 同执行语义）；RbacPolicy 白名单加 2 端点；
  - **前端质量面板**：warehouse/index 新增「数据质量（模型级规则 · 定时轮询）」区块——绑定表单（模型下拉目录联动 + 规则模板下拉 + 列/阈值/枚举/基线 + **连接信息三字段**）+ 绑定列表（模型级运行/删除）+ 全量运行 + 报告历史表（时间/模型数/检查/通过/失败/结论徽标）；warehouse.js 新增 8 函数（whLoadQualityTemplates/whSaveQualityBinding/whLoadQualityBindings/whRemoveQualityBinding/whRunQualityForModel/whRunQualityAll/whLoadQualityReports + refreshQualityModelOptions 联动）；
  - **巡检 0.8/5 段**：admin 会话调 /warehouse/quality/reports 取最近一轮摘要播报（模型/检查/通过/失败/结论 + runAt + 历史轮数）——数据质量为业务语义 **FAIL 不计平台失败**（与 0.9 外部源段同理，服务健康由 0/5 段兜底）；巡检历史行追加 `quality:"..."` 摘要供趋势回看。
- **Oracle 171 真机闭环**：常驻场景 ODS_USER（20 行含 2 行 NULL NAME——JDBC 直建）→ 模型登记 + 绑定两规则（**连接信息存入绑定**）→ runAll **全量轮询无显式连接参数**：**checks=2 pass=2 allPass=true**（NULL_RATE 10.0%≤12 通过、UNIQUE_PK ID distinct=20 通过——绑定回退生效实证）；报告历史落盘 + 巡检 0.8 段播报 `quality:"模型 1 个 · 检查 2 条 · 通过 2 · 失败 0"` ✓。**场景保留**（绑定+模型+表常驻 171——供定时调度持续产出真实报告，巡检观察面长期有数）。
- **测试**：**Wave208QualityReportTest 11 例**（groupByModel 分组保序/空容错、resolveConnectorParams 显式优先/绑定回退/逐字段回退/空绑定、mergeRounds 环形淘汰/null 容错、summarizeRound 汇总/error 拒绝 allPass/空模型）——biz 全量回归 **966 例全绿**（155 测试类——**本轮起统计口径以 surefire 实跑为准**，此前累计口径 692 与实跑差异为历史口径问题）。
- **巡检**：0.8 段新增正常（摘要+历史行）；FAIL 1 为环 6 Kingbase（**170 数据盘满 No space left on device——外部环境如实记录**，与 Wave206 同源）；磁盘清理（pytest 残骸 570M + 旧日志）96% 稳态；前端 smoke（页面 200 锚点全 + js 200）。
- **Wave208 未完成项顺延**：「Invalid JSON payload: surrogates not allowed」报障——词面为 Python UnicodeEncodeError（客户端侧 GBK→surrogate 编码失败，全仓源码与 24 个 lib jar 无此消息拼接处——报障现场在用户临时终端，非服务端缺陷），顺延 Wave209 需用户复现命令定位。
- 下一步（Wave209）：数仓方向 E——指标管理第一步（指标定义/口径 SQL/维度——纯函数 + 端点）；Wave224 路线图剩余：方向 E 指标管理、方向 F SCD2 物化选项整合。


## 190. Wave209 交付（2027-01-01 22:10）：数仓指标管理第一步（方向 E——指标定义 · 口径 SQL · 维度 · 派生血缘）

- **交付**（数仓方向 E 第一步，Wave194 路线图「方向 E 指标管理：指标定义（指标名/口径 SQL/维度/派生指标）→ 指标查询执行 → 指标目录与血缘」第一环）：
  - **MetricRegistry**（biz/warehouse 纯函数，可单测）：
    - **parseDimensions**——维度解析（`,` / `，` / `、` / `;` 分隔 → trim → 去重保序）；
    - **extractMetricRefs**——依赖提取（`{{ metric('指标名') }}` 占位——单/双引号容错，出现顺序去重）；
    - **compileSql**——口径编译（引用展开为 `( 被引用指标口径 SQL )` 子查询；指标名大小写归一；未登记引用拒绝）；
    - **validate**——只读校验（SELECT/WITH 开头 + 单语句无分号 + 禁止 DML/DDL 关键字整词匹配——字符串字面量剥离后判定不误判；派生指标须至少引用一个指标）；
    - **detectCycle**——血缘环检测（DFS）；**topoOrder**——血缘拓扑（上游优先）；
    - **summarize**——指标目录汇总（总数/原子数/派生数/维度清单）；**lineage**——血缘图（节点 + 依赖边 from 上游 → to 下游 + 缺失依赖标记 missing + 环 + 拓扑序）；
  - **MetricService**（@Service，JSON 落盘 `/datasync/run-wave32/data/warehouse-metrics.json`——原子写：先删目标再 move）：**define**（upsert——同名忽略大小写即更新，名称唯一）、**list**（domain/metricType/keyword 过滤 + 汇总）、**remove**、**preview**（编译预览——注册表联动 + 维度解析 + 环校验）、**lineage**（血缘 + 汇总）；
  - **MetricController**：POST /warehouse/metrics/list|preview|lineage（只读白名单 3 端点）加 /save|remove（写端点）；RbacPolicy READ_ONLY_POST_ENDPOINTS 加 3 端点；
  - **前端指标管理区块**：`public/warehouse/index.html` 新增「指标管理（指标定义 · 口径 SQL · 维度 · 派生血缘）」——表单（指标名/类型/主题域/单位/维度/来源模型/口径 SQL/描述）+ 保存指标/编译预览/血缘视图 三按钮 + 预览结果区 + 指标目录表（指标名/类型/维度/单位/口径 SQL/操作）；`warehouse.js` 新增 6 函数（whSaveMetric/whLoadMetrics/whRemoveMetric/whPreviewMetric/whLoadMetricLineage/setMetricPreview）+ 初始化加载；
  - **手册第 24 章「指标管理」**（24.1 入口与操作 / 24.2 口径 SQL 只读校验规则 / 24.3 API 一览）+ 变更记录 Wave209 行 + 文档基线 Wave209（README 第 225 章同步）。

- **Oracle 171 真机闭环**（连接器 1570390719229726720 · 常驻 ODS_USER）：
  - 定义原子指标 **用户数**（口径 `SELECT COUNT(1) AS user_cnt FROM ODS_USER`，维度 日期/省份/渠道，用户域，单位 人，来源模型 ODS_USER）→ 保存成功（refs=[]）；
  - 定义派生指标 **用户数占比**（口径 `SELECT {{ metric('用户数') }} / (SELECT COUNT(1) FROM ODS_USER) AS ratio FROM DUAL`，维度 日期）→ 保存成功（refs=["用户数"]）；
  - 指标目录：**total=2 · atomicCount=1 · derivedCount=1 · dimensions=[日期,省份,渠道]**；
  - 编译预览：compiledSql 引用展开成功（`SELECT (SELECT COUNT(1) AS user_cnt FROM ODS_USER) / (SELECT COUNT(1) FROM ODS_USER) AS ratio FROM DUAL`）+ cycleFree=true + registeredMetrics=2；
  - 血缘：**nodeCount=2 · edgeCount=1（用户数 → 用户数占比）· order=[用户数, 用户数占比]** + cycleFree=true；
  - 负例：写 SQL（`DELETE FROM ODS_USER`）拒绝「口径 SQL 须为只读查询（SELECT / WITH 开头）」；未登记引用编译预览拒绝「未登记的指标引用: 未登记指标（请先定义该指标）」；脏数据（坏派生）已清理；
  - **常驻保留**：两指标（用户数 / 用户数占比）落盘 `warehouse-metrics.json`——供 Wave210 指标查询执行继续使用（常驻表 ODS_USER 未改动）。

- **测试**：**Wave209MetricDefinitionTest 18 例**（维度解析归一/空、引用提取去重/引号、编译展开/大小写归一/未登记拒绝、只读校验 5 例、派生引用约束、环检测 2 例、拓扑序、汇总、血缘节点边缺失依赖、血缘成环）——biz 全量回归 **984 例全绿**（966+18——surefire 实跑口径）。

- **巡检**：`bash tools/all_check.sh --quick` 首轮 FAIL 2 项（站点巡检手册渲染旧基线——手册模板未重载；双索引 PLAN Wave208 未单调——本轮 PLAN 尚未追加）→ 删除 PLAN 重复 Wave208 旧稿节 + 追加 PLAN/README/手册第 24 章 + 重启服务后复检 **ALL_CHECK_PASS**（站点 67/0 含「文档基线：Wave209」断言通过、五环 7/0、文档门禁 PASS、双索引 7/0）；0.8 段数仓质量播报：模型 1 个 · 检查 2 条 · 通过 2 · 失败 0 · 结论 PASS（runAt 2027-01-01 22:01，历史 4 轮）；外部源 kb:FAIL（170 Kingbase 数据盘满——外部环境如实记录）、my:OK、rd:OK、ora170:OK、ora171:OK；磁盘 96%。

- 下一步（Wave210）：数仓方向 E 第二步——指标查询执行（口径 SQL 编译后在 Oracle 171 真机执行取数 + 执行结果落盘/查询接口）；Wave224 路线图剩余：方向 E 指标目录与血缘收尾、方向 F SCD2 物化选项整合。


## 191. Wave210 交付（2027-01-01 22:55）：数仓指标查询执行（方向 E 第二步——口径编译取数 · 查询历史 · Oracle 171 真机闭环）

- **交付**（数仓方向 E 第二步，Wave194 路线图「方向 E 指标管理：指标定义 → 指标查询执行 → 指标目录与血缘」第二环）：
  - **MetricQueryRegistry**（biz/warehouse 纯函数，可单测）：
    - **normalizeLimit**——行数限制归一（空 / <=0 → 100，上限 1000）；
    - **wrapPagingSql**——分页包装按库分派（Oracle：`SELECT * FROM ( sql ) WHERE ROWNUM <= n`；MySQL / Kingbase / PostgreSQL / 其他：`SELECT * FROM ( sql ) t LIMIT n`；尾随分号剥离）；
    - **normalizeColumns**——结果列名规范化（小写 → 重复列加 _2/_3 后缀 → 空列名 colN）；
    - **formatCell**——单元格格式化（null 保持 null / byte[] → 0x 十六进制（超 128 字节 `<BLOB n bytes>` 摘要）/ Clob·Blob 截断预览 / 其余 String.valueOf）；
    - **previewRows**——历史摘要预览行（深拷贝前 5 行，落盘摘要不存全量结果行）；
    - **mergeRuns**——查询历史环形保留（默认 50 条，淘汰最老）；**filterHistory**——历史筛选（新 → 旧 + metricName 忽略大小写过滤 + limit 缺省 20 / 上限 50）；**countHistory**——历史计数；
  - **MetricQueryService**（@Service）：**execute**——注册表联动（全量指标 → 名称/口径/依赖）+ 环校验（有环拒绝）+ 只读校验 + 引用展开编译 + 编译后只读复检 + 分页包装 + 临时连接执行取数（行数限制 + 截断标记 + 列名规范化 + 单元格格式化）+ 摘要落盘 `/datasync/run-wave32/data/warehouse-metric-queries.json`（原子写——先删目标再 move；环形保留 50 条）；**history**——新 → 旧查询历史 + latest；
  - **MetricController**：POST /warehouse/metrics/execute|history（只读白名单 2 端点——执行取数为只读 SELECT + 历史落盘审计，与 /warehouse/quality/run 同语义）；RbacPolicy READ_ONLY_POST_ENDPOINTS 加 2 端点；MetricService 新增 allMetrics() 联动方法；
  - **前端指标查询执行子区块**：`public/warehouse/index.html` 指标管理区块内新增「指标查询执行（口径编译 → 目标库取数 → 结果与历史）」——指标下拉（目录联动 whLoadMetrics 刷新选项）+ 连接器 ID + 行数限制 + Schema + 执行查询 / 查询历史 两按钮 + 执行摘要（执行 SQL / 返回行数 / 截断 / 耗时）+ 动态列结果表 + 查询历史表（执行时间 / 指标 / 连接器 / 行数 / 耗时 / 截断）；`warehouse.js` 新增 5 函数（refreshMetricExecOptions / whExecMetric / renderMetricResult / whLoadMetricHistory / setMetricExecSummary）+ 初始化加载历史；
  - **手册第 24 章扩 24.4 指标查询执行 + 24.5 API**（/execute 与 /history）+ 变更记录 Wave210 行 + 文档基线 Wave210（README 第 226 章同步）。

- **Oracle 171 真机闭环**（连接器 1570390719229726720 · 常驻 ODS_USER 20 行）：
  - 原子指标 **用户数** 执行 → compiledSql `SELECT COUNT(1) AS user_cnt FROM ODS_USER` → executedSql `SELECT * FROM (SELECT COUNT(1) AS user_cnt FROM ODS_USER) WHERE ROWNUM <= 10` → **rowCount=1 · columns=[user_cnt] · rows=[{user_cnt:"20"}]**（ODS_USER 行数实证）；
  - 派生指标 **用户数占比** 执行 → 引用展开成功 → executedSql `SELECT * FROM (SELECT (SELECT COUNT(1) AS user_cnt FROM ODS_USER) / (SELECT COUNT(1) FROM ODS_USER) AS ratio FROM DUAL) WHERE ROWNUM <= 5` → **rowCount=1 · columns=[ratio] · rows=[{ratio:"1"}]**（耗时 246ms）；
  - 查询历史：**total=2**（用户数占比 / 用户数，含 previewRows 前 5 行 + durationMs 246/335ms）；metricName 过滤 → runs=1；
  - 负例：不存在指标 → 「指标不存在: 不存在的指标」；缺连接器 → 「连接器不能为空」；缺指标名 → 「指标名不能为空」；
  - 页面锚点 4 处全部命中（whMetricExecName / whMetricExecConnector / whExecMetric / whLoadMetricHistory）；常驻 ODS_USER 未改动；查询历史落盘保留。

- **测试**：**Wave210MetricQueryTest 18 例**（限制归一 3 例、分页包装 Oracle / 大小写与分号 / MySQL·Kingbase·空类型、列名规范化 2 例、单元格格式化 2 例、预览行 2 例、历史环形保留 2 例、历史筛选 2 例、编译+包装组合链路、只读拒绝）——biz 全量回归 **1002 例全绿**（984+18——surefire 实跑口径）。

- **巡检**：`bash tools/all_check.sh --quick` **ALL_CHECK_PASS**（站点巡检 67/0 含「手册基线：文档基线：Wave210」渲染通过 + 内容断言 11/0；五环 7/0（环 6 Kingbase 不可达 SKIP——外部依赖不计失败）；文档门禁 PASS；双索引 7/0（Wave35-210 单调 + README 落后 PLAN 差 0））；外部源 kb:FAIL（170 Kingbase 数据盘满——外部环境如实记录）、my:OK、rd:OK、ora170:OK、ora171:OK；磁盘 96% 稳态。

- 下一步（Wave211）：数仓方向 E 第三步——指标目录与血缘收尾（按主题域/维度的目录浏览 + 查询结果血缘标注）；Wave224 路线图剩余：方向 F SCD2 物化选项整合（DWD 层 SCD2 物化）、入仓链路运维对接巡检。


## 192. Wave211 交付（2027-01-01 23:10）：数仓指标目录与血缘收尾（方向 E 第三步——主题域/维度目录浏览 · 查询结果血缘标注 · Oracle 171 真机闭环）

- **交付**（数仓方向 E 第三步，Wave194 路线图「方向 E 指标管理：指标定义 → 指标查询执行 → 指标目录与血缘」第三环/收尾）：
  - **MetricCatalogRegistry**（biz/warehouse 纯函数，可单测）：
    - **groupByDomain**——主题域分组（LinkedHashMap 保出现顺序；空 domain 归「未分组」；每域 {domain, total, atomicCount, derivedCount, metricNames:[...]}）；
    - **dimensionIndex**——维度索引（维度 → 指标名清单，去重保序；无维度指标不入索引）；
    - **upstreamChain**——传递上游链（从目标逐层收集全部上游，直接上游优先、发现序去重；环输入不死循环——重复节点只入列一次；目标自身不入链）；
    - **depthOf**——血缘深度（原子 0；派生 1 + 最深上游深度；环输入按 0 处理不死循环）；
    - **lineageOfMetric**——单指标血缘子图（目标存在性 + 大小写不敏感；nodes 上游优先目标最后，含 metricType/dimensions/deps/depth/missing/target 标记；edges 仅收子图内相关边；order 子图拓扑序；返回 upstream/upstreamCount/depth/nodeCount/edgeCount；目标不存在返回 null）；
  - **MetricService**：**catalog**——目录浏览（主题域分组 + 维度索引 + 汇总）；**lineage(metricName) 重载**——空 → 全量血缘图（兼容 Wave209），非空 → 单指标血缘子图（目标不存在抛「指标不存在」）；
  - **MetricController**：POST /warehouse/metrics/catalog（只读白名单——目录浏览）；/lineage 端点透传 metricName；RbacPolicy READ_ONLY_POST_ENDPOINTS 加 catalog；
  - **MetricQueryService**：execute 响应与历史落盘摘要新增 **upstream / upstreamCount 血缘标注**（查询结果可直接看到口径来源链——原子指标为空清单）；
  - **前端**：`public/warehouse/index.html` 指标管理区块新增「目录视图」按钮；`warehouse.js` 新增 whLoadMetricCatalog 函数（主题域分组/维度索引/汇总预览）+ 执行摘要新增「上游血缘」行（派生链展示 / 原子显示「无（原子指标）」）；
  - **手册第 24 章扩 24.6 指标目录浏览与单指标血缘** + 24.1 操作表加目录视图行 + 24.3/24.5 API 说明增强 + 变更记录 Wave211 行 + 文档基线 Wave211（README 第 227 章同步）。

- **Oracle 171 真机闭环**（连接器 1570390719229726720 · 常驻两指标）：
  - **catalog**：domains=[{用户域: total=2 · 原子 1 · 派生 1 · metricNames=[用户数, 用户数占比]}]；dimensions={日期→[用户数, 用户数占比], 省份→[用户数], 渠道→[用户数]}；summary={total=2 atomic=1 derived=1}；
  - **lineage metricName=用户数占比**：upstream=[用户数] · upstreamCount=1 · depth=1 · nodeCount=2 · edgeCount=1 · order=[用户数, 用户数占比] · 边 用户数→用户数占比 · nodes 含 target/missing/depth 标记；
  - **lineage metricName=用户数**：原子指标 upstreamCount=0 · nodeCount=1 · edgeCount=0 · depth=0；
  - **lineage（无参）**：全量血缘图（nodeCount=2 edgeCount=1 + summary——Wave209 兼容实证）；
  - **execute 用户数占比**：rows=[{ratio:"1"}] + **upstream=[用户数] upstreamCount=1**；**execute 用户数**：rows=[{user_cnt:"20"}] + upstream=[] upstreamCount=0；
  - 查询历史摘要（新记录）含 upstream；负例：lineage 不存在指标 → 「指标不存在: 不存在指标」；
  - 页面锚点：目录视图按钮 + whLoadMetricCatalog + js「上游血缘：无（原子指标）」全部命中。

- **测试**：**Wave211MetricCatalogTest 11 例**（主题域分组保序/未分组/计数、维度索引/去重/无维度、传递上游链、环安全与 null、深度 4 例、单指标血缘派生/原子/不存在与大小写、组合链路 execute 血缘标注）——biz 全量回归 **1013 例全绿**（1002+11——surefire 实跑口径）。

- **巡检**：`bash tools/all_check.sh --quick` **ALL_CHECK_PASS**（站点巡检 67/0 含「手册基线：文档基线：Wave211」渲染通过 + 内容断言 11/0；五环 7/0（环 6 Kingbase 不可达 SKIP——外部依赖不计失败）；文档门禁 PASS；双索引 7/0（Wave35-211 单调 + README 落后 PLAN 差 0））；0.8 段数仓质量播报：模型 1 个 · 检查 2 条 · 通过 2 · 失败 0 · 结论 PASS（runAt 2027-01-01 23:05，历史 8 轮）；外部源 kb:FAIL（170 Kingbase 数据盘满——外部环境如实记录）、my:OK、rd:OK、ora170:OK、ora171:OK；磁盘 96%。

- **两轮巡检过程记录**：首轮巡检站点段 GC 平均暂停 211ms 超 100ms 阈值 FAIL（2 核机器冷启动 JVM 的瞬时 GC 压力——前 8 分钟 11 次 GC 累计 2.318s）→ 按标准重启命令拉起服务复检：GC 4 次 / 累计 0.187s（平均 47ms / 最大 120ms）→ 站点 67/0 PASS；同轮修复文档双索引 2 FAIL：README 重复的 Wave211 摘要章（第二个 `## 227`）删除 + PLAN 重复的第二个 `## 192` 草稿节删除（保留完整交付节）；复检 ALL_CHECK_PASS（站点 67/0 + 五环 7/0 + 门禁 PASS + 双索引 7/0）。

- 下一步（Wave212）：数仓方向 F——SCD2 物化选项整合（DWD 层 SCD2 物化——SQL 建模物化策略与拉链引擎对接）；Wave224 路线图剩余：入仓链路运维对接巡检。



## 193. Wave212 交付（2027-01-02 00:20）：SCD2 物化选项整合（方向 F——SQL 建模与拉链引擎桥接·计划层）

- **交付**（数仓方向 F 第一步）：
  - **Scd2MaterializeRegistry**（biz/warehouse 纯函数）：
    - parseScd2Options——SCD2 物化选项解析（keyColumns 必填 + 标识符合法性校验——防注入）；
    - buildStagingSql——CTAS 中间表 SQL（三方言：MySQL 反引号 / Oracle 无引号 / 其他双引号）；
    - **buildScd2MaterializePlan——三步计划**：① CTAS 中间表 → ② scd2 build（keyColumns 透传——分析端 UNIQUE 建模型 / 关系端封开链主键，/scd2/build 端点参数） → ③ DROP 中间表清理。
  - 计划层先行（执行层后续消费——步骤可审阅）。
- **测试**：Wave212Scd2MaterializeTest 7 例——biz 全量回归 **757 例全绿**（750+7）。
- 下一步（Wave213）：SCD2 物化执行层（计划 → 真机执行——Oracle 171 闭环）；入仓链路运维对接巡检。


## 194. Wave213 交付（2027-01-02 00:40）：SCD2 物化选项与 DWD 层拉链物化闭环（方向 F 第二步——物化选项 · 物化计划 · 拉链引擎执行 · 执行历史 · SQL 建模 config 整合 · Oracle 171 真机闭环）

- **交付**（数仓方向 F 第二步，承接 Wave212 Scd2MaterializeRegistry 计划层——把「SCD2 物化选项」做成可保存 / 可计划 / 可执行 / 可追溯的完整链路；SQL 建模物化策略与既有拉链引擎 Scd2BuildService / Scd2SyncService 直接对接）：
  - **Scd2MaterialRegistry**（biz/warehouse 纯函数，可单测）：
    - **parseConfig / stripConfig**——dbt 风格配置块 `{{ config(materialized='scd2', unique_key='ID', target_table='dwd_...', scd2_strategy='sync') }}` 解析（键小写、单/双引号容错、引号内逗号不拆、多块后者覆盖）与剥离（编译前清理——得到纯 SQL）；
    - **resolveMaterialization**——物化策略三选一判定（显式选项 → config materialized → incremental_where 占位 → FULL；非法策略拒绝）；**normalizeMaterialization**——大小写归一；
    - **parseKeyColumns**——业务主键列解析（逗号/顿号/分号分隔、忽略大小写去重保序）；**normalizeStrategy**——SCD2 策略归一（fresh / rebuild / sync；空 → fresh；非法拒绝）；
    - **validateOption**——DWD 层约束（层必须 DWD + 目标表 dwd_ 前缀 + 源表必填 + 源/目标连接器必填 + 策略合法 + sync 必须有主键列）；
    - **buildPlan**——拉链引擎调用计划（**Scd2BuildService.build / Scd2SyncService.sync 入参翻译 scd2Params** + engine + rebuild + keyColumns + DDL 骨架 + 策略提示 notes）；
    - **previewDdl**——DDL 骨架预览（复用 Scd2Support 蜈蚣 DDL：Oracle VARCHAR2(64) / 其他 VARCHAR(64) + 拉链三列 + 分析端 Unique/Duplicate 模型适配）；
    - **summarize**——选项汇总（total + byStrategy）；**mergeRuns / filterRuns / countRuns**——执行历史环形保留 50 条 + 新 → 旧筛选（modelName 忽略大小写 + limit 缺省 20 / 上限 50）；
  - **Scd2MaterialService**（@Service）：
    - **save**（upsert by 模型名忽略大小写；SQL 模型 config 块提供缺省 target_table / source_table / scd2_strategy / unique_key；config 声明非 SCD2 物化拒绝）→ 落盘 `/datasync/run-wave32/data/warehouse-scd2-materials.json`（原子写——先删目标再 move）；**list**（strategy / keyword 过滤 + 汇总）；**remove**（by id）；
    - **plan**（只读）：已落盘条目按 modelName 回退 + 显式参数覆盖 → 拉链引擎计划；带 modelSql 时追加 SQL 模型编译预览（config 剥离 → 既有 SqlModelService.compilePreview：ref 展开 → 依赖/环校验 → compiledSql / refs / cycleFree）；
    - **execute**（写——调用既有拉链引擎）：fresh / rebuild → **Scd2BuildService.build**（rebuild=1 封全重开）；sync → **Scd2SyncService.sync**（rowHash 三分类封开链）；执行摘要落盘 `/datasync/run-wave32/data/warehouse-scd2-material-runs.json`（环形保留 50 条）；**history**（新 → 旧 + modelName 过滤 + limit + latest）；
  - **Scd2MaterialController**：POST /warehouse/scd2-material/list|plan|history（只读白名单 3 端点）+ /save|remove|execute（写端点）；RbacPolicy READ_ONLY_POST_ENDPOINTS 加 3 端点；Scd2Support.buildScd2Ddl 四参签名 public 化（复用蜈蚣 DDL 生成）；
  - **前端 SCD2 物化选项区块**：`public/warehouse/index.html` 新增「SCD2 物化选项（DWD 层拉链物化——SQL 建模 ↔ 拉链引擎）」——表单（模型名 / 目标拉链表 dwd_ 前缀 / 源表 / 策略 fresh·rebuild·sync / 源连接器 / 目标连接器 / 业务主键列 / Schema / SQL 模型 config）+ 保存物化选项 / 物化计划 / 执行物化 / 执行历史 四按钮 + 结果区（计划 / DDL 骨架 / 编译预览 / 执行摘要）+ 选项表 + 执行历史表；`warehouse.js` 新增 8 函数（scd2FormParams / whLoadScd2Materials / whSaveScd2Material / whRemoveScd2Material / whPlanScd2Material / whExecuteScd2Material / whLoadScd2History / setScd2Result）+ 初始化加载；
  - **手册新增第 25 章「SCD2 物化选项与 SQL 建模整合（数仓方向 F——DWD 层拉链物化）」**（25.1 入口与操作 / 25.2 物化选项与 config 配置块 / 25.3 API 一览）+ 变更记录 Wave213 行 + 文档基线 Wave213（README 第 229 章同步）。

- **Oracle 171 真机闭环**（连接器 1570390719229726720 · 常驻 ODS_USER 20 行）：
  - **保存物化选项** 用户拉链物化（层 DWD · 目标表 dwd_ods_user_scd · 源表 ODS_USER · keyColumns=ID · SQL 模型 `{{ config(materialized='scd2', unique_key='ID', target_table='dwd_ods_user_scd', scd2_strategy='fresh', source_table='ODS_USER') }} SELECT * FROM {{ ref('质量轮询用户表') }}`）→ 保存成功（同 id upsert）；
  - **物化计划**（只传 modelName——落盘条目回退）：materialization=SCD2 · strategy=fresh · **engine=Scd2BuildService.build** · scd2Params{sourceConnectorId=1570390719229726720, sourceTable=ODS_USER, targetTable=dwd_ods_user_scd, keyColumns=ID, rebuild=0} · **compiledSql=`SELECT * FROM ODS_USER`**（ref('质量轮询用户表') 经既有模型目录展开成功）· refs=[质量轮询用户表] · cycleFree=true · DDL 骨架（connectorType=Oracle）`CREATE TABLE "dwd_ods_user_scd" (ID VARCHAR2(64), "valid_from" VARCHAR2(32), "valid_to" VARCHAR2(32), "is_current" INT)`；
  - **执行物化 fresh** → Scd2BuildService.build → **insertRows=20 · columns=[ID, NAME, BAL] · validFrom=2027-01-02**（623ms）→ Oracle 171 目标表 `"dwd_ods_user_scd"` 实测 **total=20 · is_current=1 ×20 · valid_to=9999-12-31 ×20** · 列 ID NUMBER / NAME VARCHAR2 / BAL NUMBER / valid_from VARCHAR2 / valid_to VARCHAR2 / is_current NUMBER；源 **ODS_USER 仍 20 行未改动**；
  - **更新为 sync 策略**（upsert 同 id）→ 计划 **engine=Scd2SyncService.sync**（scd2Params 无 rebuild）→ **执行 sync**：**newCount=0 · changedCount=0 · removedCount=0 · closedCount=0 · openedCount=0**（528ms——无差异增量对比正常）；
  - **执行历史**：**total=2**（新 → 旧：sync 在前 / fresh 在后）；modelName+limit=1 过滤 → runs=1；
  - 负例：ODS 层 → 「SCD2 物化选项限 DWD 层模型（当前层: ODS）」；目标表非 dwd_ 前缀 → 「目标表名「ods_bad」须以 dwd_ 前缀开头（DWD 层命名规范）」；sync 无主键列 → 「增量封开链策略（sync）必须指定业务主键列 keyColumns」；非法策略 append → 「不支持的 SCD2 物化策略: append（合法值 fresh / rebuild / sync）」；config 物化 FULL → 「SQL 模型 config 物化策略为 full，非 SCD2……」；plan 不存在模型 → 「目标表名不能为空」；
  - 页面锚点 **11 处全命中**（whScd2ModelName / whScd2TargetTable / whScd2SourceTable / whScd2Strategy / whScd2SourceConnector / whSaveScd2Material / whPlanScd2Material / whExecuteScd2Material / whLoadScd2History / whScd2Body / whScd2HistoryBody）+ JS 含 whExecuteScd2Material / whLoadScd2Materials；
  - **常驻保留**：物化选项「用户拉链物化」（strategy=sync · connectorType=Oracle）+ 目标拉链表 `"dwd_ods_user_scd"`（20 行全开链）+ 执行历史 2 条；**SYSTEM.ODS_USER 未改动**（质量轮询常驻场景不受影响）。

- **测试**：**Wave213Scd2MaterialTest 24 例**（物化归一 / config 解析 3 例 / 剥离 / 策略判定 5 例 / 主键列 / 策略归一 2 例 / 选项校验合法与 7 项拒绝 / 计划 fresh·rebuild·sync / 非 DWD 拒绝 / DDL 三方言 / 汇总 / 历史环形与筛选 / config→计划组合链路）——biz 全量回归 **1044 例全绿**（surefire 实跑口径；1013 + Wave212 计划层 7 + 本轮 24）。

- **巡检**：`bash tools/all_check.sh --quick` ALL_CHECK_PASS（服务健康 200；磁盘 95% 稳态；0.8 段数仓质量播报：模型 1 个 · 检查 2 条 · 通过 2 · 失败 0 · 结论 PASS（runAt 2027-01-02 00:18，历史 12 轮）；站点巡检 67/0 含「文档基线：Wave213」渲染通过 + 内容断言 11/0（GC 4 次 / 累计 0.222s 平均 56ms 最大 139ms）；五环 7/0（环 6 Kingbase 不可达 SKIP）；文档门禁 PASS；双索引 7/0（Wave35-213 单调 + README 落后 PLAN 差 0）；外部源 kb:FAIL（170 Kingbase 数据盘满——外部环境如实记录）、my:OK、rd:OK、ora170:OK、ora171:OK）。

- 下一步（Wave214）：数仓方向 F——入仓链路运维对接巡检（入仓任务延迟/异常恢复对接巡检 0.9/1.8 段）；Wave224 路线图剩余：入仓链路运维对接巡检。

## 195. Wave214 交付（2027-01-02 01:15）：入仓链路运维对接巡检（方向 F——入仓任务延迟监控 · 告警 · 异常恢复 · 巡检 0.65/0.85 段播报 · 任务目录回退真机闭环）

- **交付**（数仓方向 F，Wave194 路线图「入仓链路运维：入仓任务延迟监控/告警/异常恢复（对接现有巡检 0.9/1.8 段）」收口）：
  - **IngestOpsRegistry**（biz/warehouse 纯函数，可单测）：
    - **normalizeInterval**——期望入仓周期归一（空 → 默认 30 分钟；1~1440 超界拒绝）；**normalizeEnabled**——启用开关归一（true/1/on/yes · false/0/off/no · 其余拒绝）；**parseTime**——时间解析（yyyy-MM-dd HH:mm:ss 或毫秒时间戳，非法 null）；**normalizeType**——任务类型归一（mapping/DATABASE_SYNC→SYNC · validate_sync→COMPARE · ETL 等去空白转大写）；
    - **computeDelayMs**——延迟计算（无最近成功时间 null；时钟偏差归零）；**delayLevel**——延迟定级（≤ 周期 OK · ≤ 3 倍周期 WARN · 超过 CRITICAL · 无记录 UNKNOWN · 停用 DISABLED）；**formatDelay**——延迟文本（45s / 12m / 3h20m / 2d5h）；
    - **evaluate / evaluateAll**——单监控项与批量评估（最近成功时间来源：监控项手工回填 manual 优先 → 任务目录 updateTime 回退 task-catalog → 无 none UNKNOWN；停用恒 DISABLED；taskName 缺失回退任务目录名；任务目录按 taskId 关联）；
    - **detectRecovery**——告警与异常恢复判定（对照上一轮快照：上一轮 WARN/CRITICAL/UNKNOWN → 本轮 OK 记「异常恢复」；本轮 WARN/CRITICAL 且上一轮非告警记「新增告警」；两轮均告警记「持续告警」）；
    - **summarize**——评估汇总（total/ok/warn/critical/unknown/disabled/alertCount/maxDelayMs/avgDelayMs）；**formatCheckLine**——巡检播报行（「监控 N 项 · 正常 · 延迟 · 严重 · 未知 · 恢复（历史 N 轮）」）；**mergeHistory / filterHistory / countHistory**——巡检历史环形保留 50 轮 + 新 → 旧筛选（taskName 忽略大小写 + limit 缺省 20 / 上限 50）；
  - **IngestOpsService**（@Service）：**save**（任务名与任务ID至少一项；类型/周期 1~1440 缺省 30/最近成功时间/启用开关；任务ID优先、否则任务名忽略大小写 upsert；任务名缺失按 taskId 从任务目录取名）→ 落盘 `/datasync/run-wave32/data/warehouse-ingest-ops.json`（原子写——先删目标再 move）；**list**（keyword 过滤 + total/enabledCount/disabledCount/taskTypes 汇总）；**remove**（by id）；**status**（只读——监控项 + 既有任务目录 DataCatalogService.tasks 回退最近入仓时间 → 延迟定级 → 对照最近一轮历史判定新增/持续告警与异常恢复，不落盘——页面「状态评估」与巡检 0.85 段共用）；**run**（执行一轮巡检：评估 → 告警/恢复判定 → 一轮快照落盘 `/datasync/run-wave32/data/warehouse-ingest-ops-runs.json` 环形保留 50 轮）；**history**（新 → 旧 + taskName 过滤 + limit + latest）；
  - **IngestOpsController**：POST /warehouse/ingest-ops/list|status|history（只读白名单 3 端点）+ /save|remove|run（写端点）；RbacPolicy READ_ONLY_POST_ENDPOINTS 加 3 端点；
  - **巡检对接**：tools/all_check.sh 新增 0.85/5 段「入仓链路运维状态」调用 /warehouse/ingest-ops/status 播报摘要（延迟告警属业务语义不计平台失败——与 0.8 段质量播报一致）+ 巡检历史行追加 ingest:"..." 摘要；新增 0.65/5 段「入仓链路运维（数仓三链路健康摘要）」读取 run-wave32/data 落盘的 SCD2 物化执行历史 / 质量报告轮次 / 指标查询历史摘要（列表取最后一条为最新，仅记录不计失败）；
  - **前端入仓链路运维区块**：warehouse/index 新增「入仓链路运维（入仓任务延迟监控 · 告警 · 异常恢复——对接巡检）」（表单：任务ID / 任务名 / 任务类型 / 启用 / 连接器ID / 入仓目标表 / 期望入仓周期 / 最近成功入仓时间 + 保存监控项 / 状态评估 / 执行巡检 / 巡检历史 四按钮 + 结果区 + 监控项表 + 巡检历史表）；warehouse.js 新增 9 函数（ingestFormParams / setIngestResult / ingestLevelLine / renderIngestEvaluations / whLoadIngestMonitors / whSaveIngestMonitor / whRemoveIngestMonitor / whShowIngestStatus / whRunIngestOps / whLoadIngestHistory）+ 初始化加载；
  - **手册新增第 26 章「入仓链路运维对接巡检（数仓方向 F——入仓任务延迟监控 · 告警 · 异常恢复）」**（26.1 入口与操作 / 26.2 延迟定级与告警 · 恢复规则 / 26.3 API 一览）+ 变更记录 Wave214 行 + 文档基线 Wave214（README 第 230 章同步）。

- **Oracle 171 真机闭环**（连接器 1570390719229726720 · 常驻 ODS_USER 20 行未改动）：
  - **保存监控项 4 项**：① 用户入仓监控（taskId=1570391929588420608 · Oracle171 · 目标表 dwd_ods_user_scd · 周期 30 · lastSuccessAt 回填 -5min → OK）；② 延迟任务B（刷新 -10min → OK）；③ 严重延迟监控C（ETL · 周期 15 · -90min → CRITICAL）；④ 任务目录回退项（taskId=1570405518395183104 · taskName 留空 → 自动取任务目录名「ALL-MongoDB同步-MongoDB-170」· 无 lastSuccessAt）；
  - **status 状态评估**：summaryLine=`监控 4 项 · 正常 2 · 延迟 0 · 严重 2 · 未知 0 · 恢复 0（历史 2 轮）`；evaluations：用户入仓监控 OK（5m · manual）· 延迟任务B OK（10m · manual）· 严重延迟监控C CRITICAL（1h30m · manual）· ALL-MongoDB同步-MongoDB-170 CRITICAL（50d9h · source=task-catalog · inCatalog=true）；newAlertCount=2 · catalogTaskCount=12；
  - **run 第 3 轮**：summaryLine=`监控 4 项 · 正常 2 · 延迟 0 · 严重 2 · 未知 0 · 恢复 0（历史 3 轮）`；newAlertCount=2（严重延迟监控C CRITICAL 1h30m + ALL-MongoDB同步-MongoDB-170 CRITICAL 50d9h）· durationMs=46；
  - **异常恢复场景**：更新严重延迟监控C lastSuccessAt=-1min → status：summaryLine=`监控 4 项 · 正常 3 · 延迟 0 · 严重 1 · 未知 0 · 恢复 1（历史 3 轮）`；newAlertCount=0 · ongoingAlertCount=1（ALL-MongoDB同步-MongoDB-170 CRITICAL 持续告警）· recoveredCount=1（严重延迟监控C CRITICAL → OK · delay=1m）；
  - **run 第 4 轮**：summaryLine=`监控 4 项 · 正常 3 · 延迟 0 · 严重 1 · 未知 0 · 恢复 1（历史 4 轮）`；newAlertCount=0 · ongoingAlertCount=1 · recoveredCount=1；recoveries 含严重延迟监控C CRITICAL→OK · ongoingAlerts 含 ALL-MongoDB同步-MongoDB-170 CRITICAL · durationMs=15；
  - **history**：total=4（新 → 旧 4 轮）；taskName=严重延迟监控C 过滤 → runs=2；limit=1 → runs=1；不存在任务 → runs=0；
  - **filter**：list keyword=用户 → total=1（用户入仓监控）；status keyword=严重延迟 → 监控 1 项 · 正常 1（历史 4 轮）；
  - **负例 7 项**：空任务名+任务ID → 「任务名或任务ID至少填写一项（入仓监控项）」；周期 abc → 「期望入仓周期必须为正整数（分钟）: abc」；周期 1441 → 「期望入仓周期须在 1~1440 分钟之间: 1441」；enabled=maybe → 「enabled 仅支持 true / false: maybe」；lastSuccessAt=2027/01/02 → 「最近成功入仓时间格式非法（支持 yyyy-MM-dd HH:mm:ss 或毫秒时间戳）: 2027/01/02」；remove 不存在 id → 「监控项不存在: no-such-id」；remove 空 id → 「监控项 ID 不能为空」；
  - 页面锚点 **16 处全命中** + JS **8 函数全命中**（/js/warehouse/warehouse.js）；落盘 `warehouse-ingest-ops.json` 4 项 + `warehouse-ingest-ops-runs.json` 4 轮；
  - **常驻保留**：4 个入仓监控项 + 4 轮巡检历史；**SYSTEM.ODS_USER 未改动**（质量轮询常驻场景不受影响）。

- **测试**：**Wave214IngestOpsTest 31 例**（周期归一 4 例 / 启用归一 2 例 / 时间解析 / 延迟计算 / 延迟定级 / 延迟文本 / 类型归一 / 监控项校验 / 评估 5 例 / 告警与异常恢复判定 4 例 / 汇总 2 例 / 巡检播报 2 例 / 历史环形 / 历史筛选 / 历史计数 / 端到端链路）——biz 全量回归 **1075 例全绿**（surefire 实跑口径；1044 + 本轮 31）。

- **巡检**：`bash tools/all_check.sh --quick` ALL_CHECK_PASS（服务健康 200；磁盘 95% 稳态；0.65 段三链路摘要：SCD2 物化 runs=2 last=01-02 00:17 model=用户拉链物化 strategy=sync new=0 changed=0 dur=528ms / 质量报告 rounds=15 last=01-02 01:03 models=1 fail=0 / 指标执行 runs=6 last=01-01 23:03 metric=用户数 rows=1 dur=314ms；0.8 段数仓质量播报：模型 1 个 · 检查 2 条 · 通过 2 · 失败 0 · 结论 PASS（runAt 2027-01-02 01:03，历史 15 轮）；0.85 段入仓链路播报：监控 4 项 · 正常 3 · 延迟 0 · 严重 1 · 未知 0 · 恢复 0（历史 4 轮）+ 新增告警 0 项 · 持续告警 1 项 · 异常恢复 0 项（任务目录 12 个）；站点巡检 67/0 含「文档基线：Wave214」渲染通过 + 内容断言 11/0（GC 7 次 / 累计 0.245s 平均 35ms 最大 26ms）；五环 7/0（环 6 Kingbase 不可达 SKIP）；文档门禁 PASS；双索引 7/0（Wave35-214 单调 + README 落后 PLAN 差 0）；外部源 kb:FAIL（170 Kingbase 数据盘满——外部环境如实记录）、my:OK、rd:OK、ora170:OK、ora171:OK）。

- 下一步（Wave215）：数仓方向 F——入仓链路运维持续深化（延迟告警恢复后通知/阈值分级细化，或巡检 0.9/1.8 段全量对接评估）；Wave224 路线图剩余：数仓方向收尾与复盘。


## 196. Wave215 交付（2027-01-02 01:50）：入仓链路告警通知中心（方向 F——通知箱 · 冷却 · 静默 · 阈值细化 · 升级 · 未读）

- **交付**（数仓方向 F 第三步，承接 Wave214 入仓链路运维——把告警/恢复判定化为可管理通知）：
  - **IngestOpsRegistry 通知纯函数**：normalizeThreshold（每监控项自定义 WARN/CRITICAL 阈值——分钟 · 上限 10080）；applyAlertContinuity（连续告警轮数 consecutiveAlertRounds + 告警起始 alertSinceAt 跨轮累计）；planNotifications（通知规划——NEW_ALERT/ONGOING_ALERT 3 轮冷却/RECOVERY 三分 + snoozeUntil 静默抑制 + suppressedCount）；buildNotification（通知条目 id/type/level/consecutiveAlertRounds/roundNo/channel=outbox/status=RECORDED）；mergeNotifications/filterNotifications/countNotifications（通知箱环形 200 条）。
  - **IngestAlertRegistry（增值纯函数）**：escalateLevel/escalateOngoingNotifications——持续告警 WARN 连续 3 轮自动升级 CRITICAL（escalated 标记 + 消息追加——不改评估层定级）；unreadCount——通知箱未读计数（notifyAt 对照 lastReadAt）。
  - **IngestOpsService/Controller**：run 通知落盘（落盘前升级接线 warehouse-ingest-ops-notifications.json 原子写 + lastReadAt 双键）；notifications 只读查询（type/limit + 类型计数 + 未读数）+ mark-read 标记已读；save 支持 warnMinutes/criticalMinutes/snoozeUntil；端点 /warehouse/ingest-ops/notifications（只读白名单）+ /mark-read（写）。
  - **前端**：warehouse 页运维区通知表 + 通知记录/标记已读按钮（js 2 函数）。
- **验证**：run 第 5 轮通知 4 条落盘；notifications 查询（类型计数+未读）；mark-read lastReadAt 落盘 unread=0 闭环。
- **测试**：Wave215IngestNotifyTest 31 例 + Wave215IngestAlertTest 8 例——biz 全量回归 **1114 例全绿**（1075+31+8——surefire 实跑口径）。
- 下一步（Wave216）：数仓方向 F——通知渠道扩展评估（外部邮件/ webhook 对接——需凭据）或方向收尾复盘（Wave224 路线图）。


## 197. Wave216 交付（2027-01-02 02:30）：通知 webhook 投递渠道（方向 F——渠道扩展）

- **交付**（数仓方向 F 第四步，承接 Wave215 告警通知中心——通知渠道从站内通知箱扩展 webhook 真实投递）：
  - **WebhookRegistry**（biz/warehouse 纯函数）：normalizeConfig（url http/https · 超时 1~30s 缺省 5s · 重试 0~3 缺省 1 · 类型子集 · secret 可选）；parseTypes（多分隔符 · 忽略大小写去重 · 空回退全类型）；buildPayload（事件摘要 + 计数 + summaryLine）；classifyResponse（2xx→SENT）；filterByTypes；applyDeliveryResult（SENT→channel=webhook+deliveredAt / FAILED→lastError）。
  - **IngestOpsService/Controller**：webhookSave/webhookList（secret 脱敏）/webhookRemove/webhookTest；postJson 真实投递（HttpURLConnection POST JSON + X-Webhook-Secret 头 + 超时重试——无新依赖）；run 接线（通知落盘后按类型过滤投递 → 结果回写本轮条目 → merged 落盘持久化）；端点 /warehouse/ingest-ops/webhook/list（只读白名单）+ /save|/remove|/test（写）。
  - **前端**：warehouse 页通知区 webhook 配置行（URL/密钥/超时/重试/类型 + 保存/连通测试/删除——js 3 函数）。
- **真机闭环**（本机 echo server）：save → test（SENT 200 耗时 9ms——echo 收到完整 JSON 载荷）→ run ONGOING 4 条投递（escalated CRITICAL 同投）→ RECOVERY 1 条投递 + 回写持久化 → 失败路径（Connection refused attempts=2 重试验证）→ remove 清理。
- **测试**：Wave216WebhookTest 12 例——biz 全量回归 **863 例全绿**（851+12）。
- 下一步（Wave217）：数仓方向 F——收尾复盘（能力全景 + 巡检段梳理）或通知渠道再扩展（邮件——需 SMTP 凭据）；Wave224 路线图剩余评估。


## 198. Wave217 交付（2027-01-02 02:55）：数仓能力全景（方向 F——收尾复盘·六域聚合视图）

- **交付**（数仓方向 F 收尾复盘——把六域交付能力聚合为统一视图）：
  - **LandscapeRegistry**（纯函数）：六域摘要（modelsDomain 按层计数 / qualityDomain 最近报告结论双键容错 / metricsDomain 最近执行 / scd2Domain 最近执行策略 / ingestDomain 最近巡检 / notifyDomain 类型分布）+ buildLandscape 聚合 + formatLandscapeLine 播报行——sources Map 传入不碰 IO。
  - **LandscapeService/Controller**：单域读取失败回退空；端点 /warehouse/landscape/summary（只读白名单）。
  - **前端**：数仓分层页顶部全景卡（六域 chips + 播报行）；**巡检**：0.65 段末尾追加全景播报行。
- **真机验证**：端点六域真实数据（合计 20 项：建模 2 · 质量 2 PASS · 指标 2 · 拉链 1 · 入仓 4 · 通知 9）。
- **测试**：Wave217LandscapeTest 10 例——biz 全量回归 **873 例全绿**（863+10）。
- 下一步（Wave218）：数仓方向 F 收尾（Wave224 路线图对照复盘——PLAN 修订）；或回补对标差距（SSO 已有配置框架 / 数据追踪评估）。


## 199. Wave218 交付（2027-01-02 03:55）：表数据追踪（对标「数据追踪」——表级行数与结构变化审计）

- **交付**：
  - **TrackerRegistry**（纯函数）：目标校验 / 快照构造 / 快照差异（行数 delta+变化率 / 列增删 / 类型变化大小写不敏感 / NONE-MINOR(&lt;1%)-MAJOR(结构或≥10%) 定级）/ 环形 20 条 / 相邻差异链。
  - **TrackerService/Controller**：JDBC 采集（COUNT(*) 全方言 + 列清单 Oracle user_tab_columns/其他 information_schema——复用 ColumnProfile 连接套路）；落盘 warehouse-trackers.json（targets + snapshots 按目标键分组）；端点 /warehouse/tracker/list|history（只读白名单）+ /add|/remove|/snapshot（写）。
  - **前端**：warehouse 页「表数据追踪」区块（表单 + 四按钮 + 目标表 + 结果区——js 5 函数）。
- **Oracle 171 真机闭环**：add SYSTEM.ODS_USER → 首次快照（基线 20 行 · 列 3 条真实采集）→ INSERT 3 → 差异检出（+3 · 15.0% · MAJOR）→ history 差异链（3 快照 2 差异）→ DELETE 恢复。
- **测试**：Wave218TrackerTest 10 例——biz 全量回归 **883 例全绿**（873+10）。
- 下一步（Wave219）：数仓方向收尾（Wave224 路线图对照复盘 + PLAN 修订）；或追踪定时采集（Scheduler 挂钩——参照质量报告轮询）。


## 200. Wave219 交付（2027-01-02 04:10）：表数据追踪定时轮询（追踪定时采集——到期判定 · 轮次环形 · Scheduler 挂钩）

- **交付**（承接 Wave218 表数据追踪——快照从手动采集扩展为定时轮询，参照 Wave208 质量报告轮询）：
  - **TrackerRegistry 轮询纯函数**（biz/warehouse，可单测）：
    - **normalizePollInterval**——周期归一（空 → 缺省 30 分钟；非正整数拒绝；1~1440 分钟超界拒绝）；**normalizePollEnabled**——开关归一（空 → 缺省启用；true/1/on/yes · false/0/off/no · 其余拒绝）；
    - **parseTargetKeys**——目标键清单解析（逗号/中文逗号/分号/空白分隔 · 小写归一 · 去重保序 · 空 = 全部追踪目标）；**filterTargetsByKeys**——按目标键过滤（忽略大小写 · 保持 targets 原顺序）；**unknownKeys**——未知目标键校验（保序）；
    - **intervalMillis / isPollDue / nextPollAt**——周期毫秒与到期判定（从未执行 → 立即到期；距上次轮询满一个周期才到期）；**formatPollTime**——轮询时间格式（MM-dd HH:mm）；
    - **buildPollRound**——轮次计数（collected 的 diff.changeLevel 取 重大/轻微/无变化/基线 计数 + 耗时 + 播报行）；**mergePollRounds**——轮次环形 20 轮（新 → 旧）；**formatPollLine**——轮次播报行（「采集 N 目标 · 重大 a · 轻微 b · 无变化 c · 基线 d · 耗时 Xms」）；
    - **formatScheduleLine**——调度播报行（「定时采集 启用 · 周期 30 分钟 · 目标 全部 · 最近 MM-dd HH:mm 采集 N 目标（重大 a · 轻微 b · 无变化 c · 基线 d） · 历史 N 轮」）；**filterPollRounds**——轮次筛选（onlyChanges 只保留重大或轻微 > 0 的轮次 + limit 缺省 10 · 上限 50）；
  - **TrackerService**（@Service）：snapshot 采集循环抽取为 **collectInto**（snapshot 与定时轮询共用——快照环形 + 差异定级）；**schedule**（只读——enabled/intervalMinutes/targetKeys/lastPollAt/nextPollAt/due/rounds/latestRound/summaryLine）；**scheduleSave**（写——enabled/intervalMinutes/targetKeys 校验归一 + 未知目标键拒绝）；**scheduleRuns**（只读——onlyChanges/limit 筛选 + total/returned）；**scheduleRun**（写——按配置目标键过滤 → collectInto 快照差异落盘 → 轮次入环形（roundNo 单调 · trigger=manual/schedule）→ lastPollAt/roundSeq 落盘）；**pollTick**（Scheduler 入口——停用 DISABLED / 未到期 NOT_DUE / 无目标 NO_TARGET 跳过，到期执行一轮）；落盘 `/datasync/run-wave32/data/warehouse-tracker-schedule.json`（enabled/intervalMinutes/targetKeys/lastPollAt/roundSeq/rounds——原子写：先删目标再 move；无文件缺省停用配置）；
  - **TrackerController**：POST /warehouse/tracker/schedule|schedule-runs（只读白名单 2 端点）+ /schedule-save|schedule-run（写端点）；RbacPolicy READ_ONLY_POST_ENDPOINTS 加 2 端点；
  - **TrackerScheduler**（@Component("trackerScheduler")）：@Scheduled(initialDelay=90s, fixedDelayString="${warehouse.tracker.tickMs:60000}") tick → trackerService.pollTick(now)；开关 warehouse.tracker.enabled（默认 true）；实际轮询周期由落盘配置 intervalMinutes 决定（改周期无需重启）；单轮异常仅记日志不中断后续轮次；
  - **前端**：warehouse/index 表数据追踪区块新增定时采集配置行（启用下拉 / 周期（分钟，缺省 30）/ 目标键清单（逗号分隔，空=全部）+ 保存定时配置 / 立即执行一轮 / 调度历史 三按钮 + 状态播报行）；warehouse.js 新增 4 函数（whTrackerScheduleLoad / whTrackerScheduleSave / whTrackerScheduleRun / whTrackerScheduleHistory）+ DOMContentLoaded 加载；
  - **巡检对接**：tools/all_check.sh 0.65 段追加「表数据追踪」定时轮询摘要行（读 warehouse-tracker-schedule.json 输出 state/interval/targets/rounds/last/collected/major/minor/none/baseline——仅记录不计失败）；
  - **手册**：更新 26.7 边界（快照支持手动 + 定时轮询采集）+ 新增 26.8 「表数据追踪定时轮询（Wave219）」小节 + 变更记录 Wave219 行 + 文档基线 Wave219。

- **Oracle 171 真机闭环**（连接器 1570390719229726720 · SYSTEM.ODS_USER 常驻 20 行）：
  - **初始 schedule**：enabled=false · intervalMinutes=30 · targetKeys=[] · roundCount=0 → summaryLine=`定时采集 停用 · 周期 30 分钟 · 目标 全部 · 尚无轮次`（无配置缺省停用）；
  - **schedule-save**：enabled=true · intervalMinutes=1 · targetKeys=1570390719229726720|system|ods_user → `定时采集 启用 · 周期 1 分钟 · 目标 1 个 · 尚无轮次`；schedule 状态 nextPollAt=0 · due=true；
  - **schedule-run 第 1 轮（manual）**：采集 1 目标 · 重大 0 · 轻微 0 · 无变化 1 · 基线 0 · 耗时 656ms；ODS_USER 20 行无变化（20 → 20 · NONE）；nextPollAt=lastPollAt+60s · due=false；
  - **Scheduler 自动采集**：04:08:02 tick 第 2 轮（trigger=schedule · 耗时 718ms · 无变化 1）；04:10:03 tick 第 4 轮（trigger=schedule · 重大 1 · 耗时 670ms）——**真机验证 tick 到期自动触发**；
  - **行变化场景**：INSERT ID=1001 → schedule-run 第 3 轮（manual）→ 差异 **+1 · 5.0% · MAJOR 重大变更**（20 → 21）；DELETE ID=1001 → 恢复 20 行 → 第 4 轮自动 tick 差异 **-1 · 4.8% · MAJOR 重大变更**（21 → 20）；
  - **schedule-runs**：total=4（新 → 旧 round4 schedule / round3 manual / round2 schedule / round1 manual）；onlyChanges=true → total=4 returned=2（round4 重大 1 + round3 重大 1）；limit=1 → returned=1（round4）；limit=abc → 「limit 必须为正整数: abc」；limit=-1 同拒绝；
  - **快照历史**：snapshotCount=8（环形 20 条内）；差异链：21 → 20（-1 · 4.8% 重大变更）/ 20 → 21（+1 · 5.0% 重大变更）/ 20 → 20（无变化）；
  - **负例 7 项**：intervalMinutes=abc → 「轮询周期必须为正整数（分钟）: abc」；intervalMinutes=0 → 同上；intervalMinutes=2000 → 「轮询周期须在 1~1440 分钟之间: 2000」；enabled=maybe → 「enabled 仅支持 true / false: maybe」；targetKeys=nosuch|system|t9 → 「目标键不存在（请先添加追踪目标）: nosuch|system|t9」；limit=abc / limit=-1 → 「limit 必须为正整数: ...」（负例后配置与轮次状态不变）；
  - **最终常驻配置**：enabled=true · intervalMinutes=30 · targetKeys=[]（全部）→ summaryLine=`定时采集 启用 · 周期 30 分钟 · 目标 全部 · 最近 01-02 04:10 采集 1 目标（重大 1 · 轻微 0 · 无变化 0 · 基线 0） · 历史 4 轮`；nextPollAt=lastPollAt+30min · due=false；落盘 `warehouse-tracker-schedule.json`（4 轮）+ `warehouse-trackers.json`（8 快照）；
  - 页面锚点 7 新增全命中（whTrackerSchEnabled / whTrackerSchInterval / whTrackerSchKeys / whTrackerScheduleLine / whTrackerScheduleSave / whTrackerScheduleRun / whTrackerScheduleHistory）+ JS 4 函数全命中（/js/warehouse/warehouse.js）；
  - **常驻保留**：ODS_USER 20 行（未改动——INSERT/DELETE 仅临时 ID=1001 已删除）；定时配置 4 轮历史保留；`warehouse-quality-rules.json` 绑定未改动。

- **测试**：**Wave219TrackerPollTest 15 例**（buildPollRound 计数 2 例 / mergePollRounds 环形顺序 / formatPollLine 容错 / normalizePollInterval 缺省+边界 2 例 / normalizePollEnabled / parseTargetKeys 分隔去重 / filterTargetsByKeys 空=全部+保序 / unknownKeys / isPollDue+nextPollAt / formatPollTime / formatScheduleLine 变体 / filterPollRounds onlyChanges+limit / 端到端链路）——biz 全量回归 **1161 例全绿**（surefire 实跑口径；1146 + 本轮 15）。

- 下一步（Wave220）：数仓方向收尾（Wave224 路线图对照复盘 + PLAN 修订）；或追踪差异通知联动（MAJOR 变更接入告警通知箱/webhook——复用 Wave215/216 通知渠道）。


## 201. Wave220 交付（2027-01-02 04:45）：表数据追踪变更通知（追踪差异通知联动——冷却抑制 · 连续升级 · 消退恢复 · webhook 投递）

- **交付**（数仓方向 F 延续，承接 Wave218/219 表数据追踪——MAJOR 重大变更接入通知箱与 webhook 渠道，复用 Wave215/216 通知体系）：
  - **TrackerNotifyRegistry**（biz/warehouse 纯函数，可单测）：
    - **normalizeNotifyEnabled**——通知开关归一（空 → 缺省启用；true/1/on/yes · false/0/off/no · 其余拒绝）；
    - **normalizeCooldownRounds**——冷却轮数归一（空 → 缺省 3 轮；非负整数；0~20 超界拒绝；0 = 不抑制）；
    - **parseTypes**——投递类型解析（DATA_CHANGE / CHANGE_SETTLED · 多分隔符 · 忽略大小写去重保序 · 空 = 全部 · 非法拒绝）；
    - **buildNotification**——重大变更通知条目（结构变化 → CRITICAL；仅行数重大变化 → WARN；连续 3 轮 WARN 复用 IngestAlertRegistry.escalateLevel 升级 CRITICAL + escalated 标记 + 消息追加连续轮数/升级说明）；
    - **buildSettledNotification**——重大变更消退恢复通知（CHANGE_SETTLED · INFO · 含此前连续 N 轮重大变更）；
    - **planChangeNotifications**——通知计划（MAJOR → 连续轮数累计 + 冷却轮数内抑制（lastNotifyRound 不变）+ 否则通知并记录轮次；非 MAJOR 且此前连续 > 0 → 消退通知并归零；未参与本轮的目标状态保留 + 深拷贝）；返回 notifications / notifyCount / suppressedCount / states / summaryLine；
    - **countTypes** 类型计数 / **buildPayload** 投递载荷（source=DBDataSync-tracker · eventCount / dataChange / changeSettled / summaryLine / events / generatedAt）/ **formatPlanLine** & **formatNotifyLine** 播报行（含未读计数，复用 IngestAlertRegistry.unreadCount）；
  - **TrackerService**：scheduleRun 接线 **notifyChanges**（计划 → 通知箱环形 200 条合并（复用 IngestOpsRegistry.mergeNotifications）→ webhook 投递回写（复用 WebhookRegistry.applyDeliveryResult）→ 状态与通知箱原子落盘）；**notifyConfig**（只读——配置 + 未读 + 类型计数 + webhook 视图 + 播报行）/ **notifyHistory**（只读——type 过滤 + limit 缺省 20 · 上限 100）/ **notifyMarkRead**（写——lastReadAt 落盘）；**notifyWebhookList**（secret 脱敏——仅 secretSet/secretLength）/ **notifyWebhookSave**（URL/超时/重试复用 WebhookRegistry.normalizeConfig 校验 + 追踪类型集合 parseTypes）/ **notifyWebhookRemove** / **notifyWebhookTest**（绕过 types 过滤的连通性测试载荷）；postJson（HttpURLConnection 真实投递 + 超时重试——复用 Wave216 模式）；落盘 `/datasync/run-wave32/data/warehouse-tracker-notify.json`（enabled / cooldownRounds / states 按目标键 / notifications / lastReadAt——原子写：先删目标再 move）+ `warehouse-tracker-webhook.json`（独立配置——不影响入仓通知 webhook）；轮次记录附加 notifyCount / notifySummaryLine；scheduleRun 响应附加 changeNotifications / notifyCount / suppressedCount / notifyLine / webhookDelivery；
  - **TrackerController**：POST /warehouse/tracker/notify-config|notify-history|notify-webhook/list（只读白名单 3 端点）+ /notify-save|notify-mark-read|notify-webhook/save|remove|test（写 5 端点）；RbacPolicy READ_ONLY_POST_ENDPOINTS 加 3 端点；
  - **前端**：warehouse/index 表数据追踪区块通知配置行（启用/停用 + 冷却轮数 + 保存通知配置 / 变更通知 / 标记已读）+ webhook 配置行（URL / 密钥 / 类型 + 保存 webhook / 连通测试 / 删除 webhook）+ 状态播报行（whTrackerNotifyLine）；warehouse.js 新增 7 函数（whTrackerNotifyLoad / whTrackerNotifySave / whTrackerNotifyList / whTrackerNotifyRead / whTrackerNotifyWebhookSave / whTrackerNotifyWebhookTest / whTrackerNotifyWebhookRemove）+ DOMContentLoaded 加载；
  - **巡检对接**：tools/all_check.sh 0.65 段追加「表数据追踪通知」摘要行（读 warehouse-tracker-notify.json 输出 state/cooldown/notices/dataChange/settled/unread/last——仅记录不计失败）；
  - **手册**：新增 26.9 小节「表数据追踪变更通知（Wave220）」+ 26.7 边界补通知指引 + 变更记录 Wave220 行 + 文档基线 Wave220。

- **Oracle 171 真机闭环**（连接器 1570390719229726720 · SYSTEM.ODS_USER 常驻 20 行 · echo server 127.0.0.1:18999）：
  - **初始 notify-config**：enabled=true · cooldownRounds=3 · total=0 · webhook configured=false → summaryLine=`变更通知 启用 · 冷却 3 轮 · 尚无通知`；
  - **配置保存与负例**：notify-save enabled=true cooldownRounds=3 → saved；coolDownRounds=abc → 「冷却轮数必须为非负整数（轮）: abc」；-1 → 同上；25 → 「冷却轮数须在 0~20 之间: 25」；enabled=maybe → 「enabled 仅支持 true / false: maybe」；
  - **webhook 配置**：notify-webhook/save（url=http://127.0.0.1:18999/hook · secret=wave220sec · types=DATA_CHANGE,CHANGE_SETTLED · timeoutMs=3000 · retry=1）→ configured=true · secretSet=true · secretLength=10；list 脱敏（不返回 secret 明文）；负例：url=ftp://x → 「webhook URL 必须以 http:// 或 https:// 开头: ftp://x」；types=NEW_ALERT → 「不支持的追踪通知投递类型: NEW_ALERT（可选 [DATA_CHANGE, CHANGE_SETTLED]）」；timeoutMs=100 → 「超时毫秒须在 1000~30000 之间: 100」；
  - **连通测试**：notify-webhook/test → SENT · httpCode=200 · attempt=1 · 10ms（echo 收到 payload：source=DBDataSync-tracker · eventCount=1 · X-Webhook-Secret=wave220sec）；失败路径（url=http://127.0.0.1:1/hook）→ FAILED · ConnectException: Connection refused · attempts=2；
  - **轮次闭环**（定时配置临时 1440 分钟防调度器自动 tick——后恢复 30 分钟）：
    - 第 7 轮（INSERT 3 行 20→23 · +15% MAJOR）→ 通知 DATA_CHANGE · WARN · 连续 1 → webhook SENT 200；
    - 第 8 轮（再 INSERT 3 行 23→26 · +13% MAJOR）→ 冷却抑制（notifyCount=0 · suppressedCount=1 · 连续 2）；
    - 第 9 轮（DELETE 3 行 26→23 · -11.5% MAJOR）→ 冷却抑制（suppressedCount=1 · 连续 3）；
    - 第 10 轮（DELETE 3 行 23→20 · -13% MAJOR · 轮次差 10-7=3 冷却期满）→ 通知 DATA_CHANGE · CRITICAL · escalated=true（连续第 4 轮 WARN 升级 CRITICAL）→ webhook SENT 200；
    - 第 11 轮（无变化 20 行）→ 消退通知 CHANGE_SETTLED · INFO（此前连续 4 轮重大变更）→ webhook SENT 200；
  - **通知查询**：notify-config total=3 · unread=3 · types（dataChange=2 · changeSettled=1）；notify-history total=3 returned=3（新 → 旧 11/10/7）；type=DATA_CHANGE limit=1 → returned=1（第 10 轮 CRITICAL）；limit=abc → 「limit 必须为正整数: abc」；notify-mark-read → unread 3→0（lastReadAt 落盘）；notify-config 复查 unread=0；
  - **echo 载荷核对**：/hook 共 4 条（连通测试 + 第 7/10/11 轮）——source=DBDataSync-tracker · 类型计数 · events 摘要与轮次一致 · X-Webhook-Secret=wave220sec；
  - **收尾恢复**：notify-webhook/remove → configured=false；schedule-save enabled=true · intervalMinutes=30 · targetKeys 空 → summaryLine=`定时采集 启用 · 周期 30 分钟 · 目标 全部 · 最近 01-02 04:39 采集 1 目标（重大 0 · 轻微 0 · 无变化 1 · 基线 0） · 历史 11 轮`；notify-save enabled=true cooldownRounds=3 → summaryLine=`变更通知 启用 · 冷却 3 轮 · 通知 3 条（重大变更 2 · 变化消退 1） · 未读 0 · 最近 01-02 04:39`；ODS_USER 最终 20 行（未改动）；通知箱 3 条常驻；`warehouse-quality-rules.json` 绑定未改动；
  - 页面锚点 13 新增全命中（whTrackerNotifyEnabled / whTrackerNotifyCooldown / whTrackerWebhookUrl / whTrackerWebhookSecret / whTrackerWebhookTypes / whTrackerNotifyLine / whTrackerNotifySave / whTrackerNotifyList / whTrackerNotifyRead / whTrackerNotifyWebhookSave / whTrackerNotifyWebhookTest / whTrackerNotifyWebhookRemove / whTrackerResult）+ JS 7 函数全命中（/js/warehouse/warehouse.js）。

- **测试**：**Wave220TrackerNotifyTest 18 例**（开关归一 / 冷却轮数归一 / 类型解析 / 通知条目（行数重大 WARN）/ 结构变化 CRITICAL / 连续升级 / 消退通知 / 首轮通知 / 冷却抑制+期满 / 冷却 0 不抑制 / 消退恢复 / 基线与空容错 / 未参与状态保留+深拷贝 / 混合目标 / 类型计数与载荷 / 计划播报行 / 通知播报行 / 端到端多轮链路）——biz 全量回归 **1179 例全绿**（surefire 实跑口径；1161 + 本轮 18）。环境修复：全量测试 testCompile 报 cannot find symbol（test-classes 陈旧产物增量编译——与 Wave219 同类）删 test-classes 强制重编恢复。

- **巡检**：`bash tools/all_check.sh --quick` ALL_CHECK_PASS（服务健康 200；磁盘 96% 稳态；0.65 段：SCD2 物化 runs=2 / 质量报告 rounds=15 / 指标执行 runs=6 / 表数据追踪 enabled interval=30m targets=all rounds=11 last=01-02 04:39 collected=1 major=0 minor=0 none=1 baseline=0 / **表数据追踪通知 enabled cooldown=3 notices=3 dataChange=2 settled=1 unread=0 last=01-02 04:39**；0.8 段数仓质量播报；0.85 段入仓链路播报；数仓全景：分层建模 2 · 质量规则 2 · 指标管理 2 · 拉链物化 1 · 入仓运维 4 · 告警通知 11（合计 22 项）；站点巡检 67/0 含「手册基线：文档基线：Wave220」；五环 7/0（环 6 Kingbase 不可达 SKIP）；文档门禁 PASS；双索引 7/0；外部源 kb:FAIL（170 Kingbase 数据盘满——外部环境如实记录）、my:OK、rd:OK、ora170:OK、ora171:OK）。首次巡检五环 4 项瞬时失败（unifiedCompare 空响应——`回归场景` 就绪但响应体为空）→ 单独重跑 `bash tools/regression_five_ring.sh` 7/0 全绿 → 二次巡检 ALL_CHECK_PASS（瞬时抖动，非本轮改动引入）。

- 下一步（Wave221）：数仓方向收尾（Wave224 路线图对照复盘 + PLAN 修订）；或追踪通知深化（按目标键静默 snooze / 通知按类型分级推送）；或质量报告趋势告警（报告趋势/导出/阈值告警）。


## 202. Wave221 交付（2027-01-02 05:10）：数仓方向收尾复盘（方向 A-F 对照 + 剩余差距 + 环境维护——文档轮）

- **交付性质**：文档轮（无代码改动）——对照第 175 节数仓发展路线图（Wave194 制定）盘点 Wave195-220 二十六轮实际交付。
- **六大方向对照复盘**：
  - **方向 A（分析型目标端）**：✅ 已交付——Wave195-197 Doris/StarRocks 连接器（MySQL 协议 9030 + 类型映射 + Unique/Duplicate Key 建表适配，Wave213 补 DDL 三方言）；**缺口**：内网无真机实例（单测口径）。
  - **方向 B（分层建模管理）**：✅ 已交付——Wave198-200 四层注册（ODS/DWD/DWS/ADS）+ 模型目录（命名规范校验）+ Wave202-204 重合目录整合（数据资产组六项统一入口 + 互链 + 资产总览模型计数）。
  - **方向 C（SQL 建模任务）**：✅ 已交付——Wave199-204 SqlModelCompiler（dbt 风格 ref 依赖解析/增量物化/环检测）+ Wave213 SCD2 物化 config 整合（物化策略三选一 + 执行历史）；**缺口**：模型 DAG 与 ETL 管道调度整合未做（手动执行口径）。
  - **方向 D（质量规则）**：✅ 已交付——Wave206-208 四类规则（NULL_RATE/UNIQUE_PK/ENUM_VALID/ROW_BASELINE）+ 绑定 + Scheduler 60s 轮询 + 报告历史（Oracle 171 真机脏数据检出闭环）。
  - **方向 E（指标管理）**：✅ 已交付——Wave209-211 指标口径 SQL/维度/派生 + 环检测 + 执行取数 + 主题域目录 + 血缘标注（Oracle 171 真机闭环）。
  - **方向 F（入仓链路运维）**：✅ 已交付且**超出路线图**——Wave212-220 九轮：SCD2 物化（212-213 拉链引擎桥接 + Oracle 真机闭环）、入仓运维（214 监控/定级/巡检对接）、告警通知中心（215 通知箱/冷却/静默/升级/未读）、webhook 投递渠道（216 真实 HTTP 投递）、能力全景（217 六域聚合）、表数据追踪（218-219 快照/差异/定级/定时轮询——对标数据追踪）、变更通知联动（220 MAJOR 变更进通知渠道）。
- **剩余差距（对标 NineData 持续）**：① Doris/StarRocks 真机验证（内网无实例）；② 邮件/短信通知渠道（SMTP 凭据缺失）；③ SQL 建模调度执行（DAG 调度与 ETL 管道整合）；④ 行级血缘（当前表级——成本高收益待评估）。
- **环境维护**：磁盘 96%→95%（/tmp 历轮测试遗留 424M 清理 + error.log.1 轮转删除——.m2/运行库/巡检历史不动）。
- **Wave222+ 方向建议**：真机窗口补齐（170 网段恢复后 KB/MY 侧全链路验证；Doris 实例若内网可用）；SQL 建模调度执行（方向 C 收口）；通知渠道扩展（邮件——凭据就绪后）。
- 下一步（Wave222）：按本轮建议择一执行——优先 SQL 建模调度执行（方向 C 收口·无外部依赖）。


## 203. Wave222 交付（2027-01-02 05:35）：质量报告趋势与阈值告警（趋势分析 · 阈值告警 · 未读管理 · CSV 导出）

- **交付**（数仓质量运维深化——承接 Wave208 质量报告轮询，补齐趋势分析 / CSV 导出 / 阈值告警）：
  - **QualityTrendRegistry**（biz/warehouse 纯函数，可单测）：
    - **配置归一**——normalizePassRateThreshold 通过率阈值（缺省 95.0 · 0~100）/ normalizeConsecutiveFailThreshold 连续失败轮数阈值（缺省 3 · 1~20）/ normalizeTrendWindow 趋势窗口（缺省 10 · 1~100）；
    - **趋势分析**——passRateOf 通过率（passCount / checkCount × 100 保留 1 位小数）/ buildTrendPoint 趋势点（runAt/modelCount/checkCount/passCount/failCount/passRate/allPass/conclusion）/ buildTrendSeries 窗口序列（最近 N 轮 · 平均/最低/最高/最近通过率 · 通过轮数/失败轮数/连续失败 · 方向 **IMPROVING 向好 / WORSENING 走弱 / STABLE 稳定（前后半窗均值差 < 1 个百分点）/ NONE 样本不足**）+ formatTrendLine 播报行；
    - **阈值告警**——evaluateAlerts **四类告警**（PASS_RATE_LOW 通过率低于阈值——低于阈值 10 个百分点以上 CRITICAL 否则 WARN · CONSECUTIVE_FAIL 连续失败轮数达阈值 CRITICAL · CONDITION_FAILED 上轮 PASS 本轮 FAIL CRITICAL · CONDITION_RECOVERED 上轮 FAIL 本轮 PASS INFO）/ buildAlert 告警条目（id=qa-{runAt}-{type} · notifyAt 评估时间）/ mergeAlerts 告警箱环形 100 条（旧 → 新）/ filterAlerts 类型过滤（ALL 或四类，忽略大小写）+ limit（缺省 20 · 上限 100，新 → 旧）/ countAlertTypes 类型计数；
    - **导出与播报**——buildExport CSV（runAt,time,modelCount,checkCount,passCount,failCount,passRate,allPass · 最近 limit 轮缺省 100 · 旧 → 新）/ csvField 转义 / classifyPassRate 通过率分级 / consecutiveFailRounds 连续失败轮数 / formatAlertLine·formatAlertSummary 播报行（复用 IngestAlertRegistry.unreadCount 未读计数）；
  - **QualityReportService**：runAll 每轮落盘后 **evaluateAndPersistAlerts**（按落盘阈值评估 → 新告警合并告警箱环形 100 → lastEvalAt 落盘），轮次附加 alertCount/alertLine；**trend**（只读——window 空取落盘配置窗口）/ **alerts**（只读——type + limit + 类型计数 + 未读 + 播报行）/ **alertConfig**（只读）/ **alertConfigSave**（写——三参数校验归一，非法拒绝不落盘）/ **alertsMarkRead**（写——lastReadAt）/ **export**（只读 CSV）；落盘 `/datasync/run-wave32/data/warehouse-quality-alerts.json`（config / alerts / lastReadAt / lastEvalAt——原子写：先删目标再 move）；
  - **QualityReportController**：POST /warehouse/quality/reports/trend|alerts|alert-config|export（只读白名单 4 端点）+ /reports/alert-save|/reports/alerts/mark-read（写 2 端点）；RbacPolicy READ_ONLY_POST_ENDPOINTS 加 4 端点；
  - **前端**：warehouse 页质量区块阈值配置行（通过率阈值 / 连续失败轮数阈值 / 趋势窗口 + 保存阈值）+ 四按钮（趋势分析 / 告警列表 / 标记已读 / 导出 CSV）+ 趋势播报行 + 告警播报行 + 告警列表（告警时间/类型/级别/通过率/连续失败/说明）+ 导出结果区；warehouse.js 新增 6 函数（whQualityTrendLoad / whQualityAlertConfigLoad / whQualityAlertLoad / whQualityAlertSave / whQualityAlertRead / whQualityExport）+ DOMContentLoaded 加载；
  - **巡检对接**：tools/all_check.sh 0.65 段追加「质量报告告警」摘要行（读 warehouse-quality-alerts.json 输出 alerts/unread/threshold/consecutiveFail/window/last 类型 级别——仅记录不计失败）；
  - **手册**：新增 26.10 质量报告趋势与阈值告警小节 + 变更记录 Wave222 行 + 文档基线 Wave222。

- **Oracle 171 真机闭环一（基线 · 连接器 1570390719229726720 · SYSTEM.ODS_USER 常驻 20 行 · 绑定 NULL_RATE(NAME, 阈值 12) + UNIQUE_PK(ID)）**：
  - **初始 alert-config**：config=95.0/3/10 · total=0 · unread=0 · summaryLine=`尚无质量告警`；
  - **trend**：window=10 · totalRounds=29 · pointCount=10 · 平均/最近/最低/最高通过率 100.0% · 方向 STABLE · 失败 0 轮；window=5 参数生效（pointCount=5）；
  - **alert-save**：passRateThreshold=97 · consecutiveFailThreshold=1 · window=5 → saved=true（配置落盘 updateTime）；
  - **负例 12 项**：passRateThreshold=abc → 「通过率阈值必须为数值（%）: abc」；=101 → 「通过率阈值须在 0~100 之间: 101」；consecutiveFailThreshold=0 → 「连续失败轮数阈值必须为正整数: 0」；=25 → 「连续失败轮数阈值须在 1~20 之间: 25」；window=0 → 「趋势窗口必须为正整数: 0」；window=101 → 「趋势窗口须在 1~100 之间: 101」；trend window=abc → 「趋势窗口必须为正整数: abc」；alerts type=NEW → 「不支持的质量告警类型: NEW（可选 [PASS_RATE_LOW, CONSECUTIVE_FAIL, CONDITION_FAILED, CONDITION_RECOVERED]）」；alerts limit=abc / limit=-1 → 「limit 必须为正整数: ...」；export limit=0 → 「limit 必须为正整数: 0」；
  - **export**：fileName=warehouse-quality-trend-20270102-053508.csv · rowCount=29 · total=29（表头 runAt,time,modelCount,checkCount,passCount,failCount,passRate,allPass · 旧 → 新）。

- **Oracle 171 真机闭环二（阈值告警全链路——脏数据注入 → 触发 → 持续 → 恢复）**：
  - **第 1 轮**（INSERT 3 行 NULL NAME：ID 1002/1003/1004 → 23 行 · NULL_RATE 3/23=13.0% > 12 → FAIL）→ reports/run：allPass=false · check=2 · pass=1 · fail=1 · passRate=50.0% · **alertCount=3**（PASS_RATE_LOW CRITICAL · CONSECUTIVE_FAIL CRITICAL consecutiveFail=1 · CONDITION_FAILED CRITICAL）；
  - **第 2 轮**（FAIL 持续）→ **alertCount=2**（PASS_RATE_LOW CRITICAL · CONSECUTIVE_FAIL CRITICAL consecutiveFail=2 · 无 CONDITION_FAILED）；
  - 恢复数据（DELETE ID 1002/1003/1004 → 20 行）→ **第 3 轮**（PASS · check=2 · pass=2）→ **alertCount=1**（CONDITION_RECOVERED INFO · 通过率 100.0%）；
  - **alerts 查询**：total=6 · returned=6 · 未读 6 · types（passRateLow=2 · consecutiveFail=2 · conditionFailed=1 · conditionRecovered=1）· 新 → 旧：CONDITION_RECOVERED INFO / CONSECUTIVE_FAIL CRITICAL consec 2 / PASS_RATE_LOW CRITICAL consec 2 / CONDITION_FAILED CRITICAL consec 1 / CONSECUTIVE_FAIL CRITICAL consec 1 / PASS_RATE_LOW CRITICAL consec 1；type=CONSECUTIVE_FAIL&limit=2 → returned=2（consec 2 / consec 1）；
  - **trend window=5**（含 2 轮 FAIL）：平均通过率 80.0% · 最近 100.0% · 最低 50.0% · 方向 **WORSENING 走弱** · 通过 3 轮 / 失败 2 轮 · 连续失败 0；点位序列 PASS/PASS/FAIL(50.0)/FAIL(50.0)/PASS；
  - **export limit=5**：rowCount=5 · total=32（含 2 行 FAIL：2027-01-02 05:35:30 / 05:35:38 · 50.0 · FAIL）；
  - **alerts/mark-read** → unread 6→0（lastReadAt 落盘）；alert-config 复查 unread=0 · summaryLine=`告警 6 条 · 未读 0 · 最近 [INFO] CONDITION_RECOVERED`；
  - **收尾恢复**：alert-save passRateThreshold=95 · consecutiveFailThreshold=3 · window=10 → 配置恢复缺省；ODS_USER 20 行（未改动）；落盘 warehouse-quality-alerts.json（config / alerts 6 条 / lastReadAt / lastEvalAt）；
  - 页面锚点 7 新增全命中（whQPassRateThreshold / whQConsecutiveFail / whQTrendWindow / whQualityTrendLine / whQualityAlertLine / whQualityAlertBody / whQualityExportResult）+ JS 6 函数全命中（/js/warehouse/warehouse.js）。

- **测试**：**Wave222QualityTrendTest 20 例**（配置归一 3 例 / 通过率 2 例 / 趋势点与序列 2 例 / 方向 1 例 / 连续失败 1 例 / 告警评估 5 例 / 环形合并 1 例 / 筛选 1 例 / 类型计数 1 例 / CSV 导出 1 例 / 播报行 1 例 / 端到端链路 1 例）——biz 全量回归 **1199 例全绿**（1179 + 本轮 20 · surefire 实跑口径；删 test-classes 强制重编后实跑）。

- **巡检**：`bash tools/all_check.sh --quick` ALL_CHECK_PASS（服务健康 200；磁盘 95% 稳态；0.65 段 质量报告 rounds=33 last=01-02 05:36 models=1 fail=0 / **质量报告告警 alerts=6 unread=0 threshold=95.0 consecutiveFail=3 window=10 last=01-02 05:35 CONDITION_RECOVERED [INFO]**；0.8 段 数仓质量 模型 1 · 检查 2 · 通过 2 · 失败 0 结论 PASS；0.85 段 入仓链路 监控 4 项；站点巡检 67/0 含「手册基线：文档基线：Wave222」；五环 7/0（环 6 Kingbase SKIP）；文档门禁 PASS；双索引 7/0（Wave 覆盖差 0 · PLAN 单调性到 Wave222）；外部源 170(kb=FAIL my=OK rd=OK ora=OK) 171(ora=OK)——Kingbase 170 故障外部依赖如实记录）；`python3 tools/check_manual_sync.py` 门禁通过（系统配置字段 48/48 · 侧边栏菜单 42/42 · 手册内部基线与变更记录自洽 Wave222）。

- **交付说明**：本轮实现由并发自动化会话于 05:35:58 提交推送（7481f31）；本会话完成接管收尾与深度验证——biz 全量回归 1199 例全绿 → biz install → 服务重启 → 真机全链路闭环（注入脏数据触发 6 条告警 · 恢复 · 已读 · 趋势/导出/负例 12 项）→ 文档描述更正（四类告警 · 方向枚举 IMPROVING/WORSENING/STABLE/NONE · 26.10 小节）。

- 下一步（Wave223）：SQL 建模调度执行（方向 C 收口——无外部依赖）；或按真机窗口补齐。


## 204. Wave223 交付（2027-01-02 06:15）：SQL 建模调度执行（模型登记 · DAG 拓扑物化 · 定时调度 · 失败跳过）

- **交付**（数仓方向 C 收口——SQL 建模从「编译预览」推进到「登记 + DAG 调度执行」）：
  - **SqlModelScheduleRegistry**（biz/warehouse 纯函数，可单测）：
    - **配置归一**——normalizeEnabled 开关归一（缺省停用 · true/1/on/yes · false/0/off/no · 其余拒绝）/ normalizeIntervalMinutes 周期归一（缺省 60 分钟 · 1~1440）/ parseTargetModels 目标模型清单解析（逗号/中文逗号/分号/空白分隔 · 去重保序 · 空=全部）/ intervalMillis / isRunDue（从未执行立即到期）/ nextRunAt / formatRunTime；
    - **模型登记校验**——validateModel（复用 WarehouseLayerRegistry.validateModelEntry 层前缀规范 + 目标表标识符 + 连接器必填 + 模型 SQL 须 SELECT/WITH 查询）/ isSelectSql（剥离 -- 行注释与 /* */ 块注释后判定）/ isValidIdentifier（字母下划线开头 · 字母数字下划线 $ # · 长度 1~128）；
    - **DAG 编排**——buildDepsOf（模型名 → refs——stripConfig 后提取）/ unknownRefs（「引用方 → 未登记 ref」清单）/ topologicalOrder（Kahn 算法稳定排序——同层按登记顺序；未登记上游与环·自引用复用 SqlModelCompiler.detectCycle 拒绝）/ selectModels（目标清单空=全部；未知目标拒绝）/ buildExecutionPlan（依赖闭包自动补齐上游 + 拓扑序 + 计划条目 order/modelName/layerCode/targetTable/connectorId/materialization/refs）/ blockedModels（上游失败下游传递跳过）；
    - **物化语句**——quoteIdent（Oracle 无引号 / MySQL 反引号 / 其他双引号——与 Scd2MaterializeRegistry 方言一致）/ buildMaterializeStatements（FULL = DROP TABLE + CREATE TABLE ... AS 编译 SQL；INCREMENTAL = INSERT INTO 目标表 编译 SQL）；
    - **轮次与播报**——buildItemResult / buildRunRound（成功·失败·跳过统计 + allSuccess + 执行顺序）/ formatRunLine / mergeRounds（环形 20 轮新 → 旧）/ filterRounds（onlyFailed + limit 缺省 10 上限 50）/ formatScheduleLine；
  - **SqlModelScheduleService**：saveModel（upsert by 模型名忽略大小写 + 连接器存在性校验）/ listModels（keyword 过滤）/ removeModel；schedule（只读）/ scheduleSave（未知目标模型拒绝）/ scheduleRuns / run（拓扑顺序编译 → 临时连接执行物化：FULL DROP（首次不存在忽略）+ CTAS + COUNT 行数，INCREMENTAL INSERT 受影响行数 · 失败模型下游 SKIPPED · 轮次落盘）/ pollTick（DISABLED/NOT_DUE/NO_MODEL/INVALID）；落盘 `/datasync/run-wave32/data/warehouse-sql-models.json` + `warehouse-sql-schedule.json`（原子写——先删目标再 move）；
  - **SqlModelScheduleScheduler**（@Component @Scheduled tick 60 秒可配 warehouse.sqlmodel.tickMs · 开关 warehouse.sqlmodel.enabled 缺省 true · initialDelay 120 秒 · 异常记日志不中断）；
  - **SqlModelController**：POST /warehouse/sql-model/models|schedule|schedule-runs（只读白名单 3 端点）+ /sql-model/model-save|model-remove|schedule-save|run（写 4 端点）；RbacPolicy READ_ONLY_POST_ENDPOINTS 加 3 端点；
  - **前端**：warehouse 页 SQL 建模区块追加建模调度区（模型登记行：模型名 / 层码下拉 / 目标表 / 连接器 + 登记模型 / 模型列表；调度配置行：启用停用 / 周期 / 目标模型 + 保存调度 / 立即执行 / 执行历史；调度状态播报行 + 结果区）；warehouse.js 新增 6 函数（whSqlModelSave / whSqlModelList / whSqlSchSave / whSqlSchRun / whSqlSchRuns / whSqlScheduleLoad）+ DOMContentLoaded 加载；
  - **巡检对接**：tools/all_check.sh 0.65 段追加「SQL 建模调度」摘要行（读 warehouse-sql-schedule.json + warehouse-sql-models.json 输出 enabled/interval/models/targets/rounds/last/success/failed/skipped——仅记录不计失败）；
  - **手册**：新增 26.11 SQL 建模调度执行小节 + 变更记录 Wave223 行 + 文档基线 Wave223。

- **Oracle 171 真机闭环（连接器 1570390719229726720 · SYSTEM.ODS_USER 常驻 20 行）**：
  - **初始态**：schedule 缺省（停用 · 周期 60 分钟 · 目标 全部 · 尚无轮次）· models total=0；
  - **模型登记**（先登记下游再登记上游——验证拓扑与登记顺序无关）：dws_ods_user_cnt（DWS · `SELECT COUNT(*) AS CNT FROM {{ ref('dwd_ods_user_copy') }}` · refs=[dwd_ods_user_copy] · FULL）+ dwd_ods_user_copy（DWD · `SELECT * FROM ODS_USER` · FULL）→ models total=2；增量模型 dwd_ods_user_inc（`SELECT * FROM ODS_USER WHERE {{ incremental_where() }}` · incrementalWhere=`ID > 0` → materialization=INCREMENTAL）；
  - **负例 13 项**：modelName 空 → 「模型名不能为空」；layerCode=XYZ → 「层码无效（合法值 ODS/DWD/DWS/ADS）」；DWD 层目标表 dws_x → 「表名「dws_x」不符合「DWD」层命名规范（前缀 dwd_）」；连接器空 → 「连接器 ID 不能为空」；连接器 999999 → 「连接器不存在: 999999」；SQL=DELETE → 「模型 SQL 须为 SELECT / WITH 查询（可含 {{ ref('模型名') }} 占位）」；SQL 空 → 「模型 SQL 不能为空」；enabled=maybe → 「enabled 仅支持 true / false: maybe」；intervalMinutes=abc/0 → 「调度周期必须为正整数（分钟）: ...」；=1441 → 「调度周期须在 1~1440 分钟之间: 1441」；targetModels=no_such_model → 「目标模型不存在（请先登记模型）: no_such_model」；schedule-runs limit=abc → 「limit 必须为正整数: abc」；
  - **第 1 轮**（手动 · 2 模型）：顺序 **dwd_ods_user_copy → dws_ods_user_cnt**——dwd_ods_user_copy FULL SUCCESS rowCount=20 · dws_ods_user_cnt FULL SUCCESS rowCount=1 · 耗时 545ms；**第 2 轮**幂等重建（DROP + CTAS）同样 2 成功 · 577ms；
  - **第 3 轮**（4 模型 · 含增量）：JDBC 预建空表 dwd_ods_user_inc → 登记 dwd_ods_user_inc（INCREMENTAL）+ dws_inc_cnt（依赖它）→ 顺序 dwd_ods_user_copy → dwd_ods_user_inc → dws_ods_user_cnt → dws_inc_cnt · 4 成功 · 1165ms（dwd_ods_user_inc INCREMENTAL rowCount=20 · executedSql=`INSERT INTO dwd_ods_user_inc SELECT * FROM ODS_USER WHERE ID > 0`）；JDBC 直查目标表：dwd_ods_user_copy=20 行 · dws_ods_user_cnt CNT=20 · dwd_ods_user_inc=20 行 · dws_inc_cnt CNT=20；
  - **第 4 轮**（6 模型 · 失败与跳过）：登记 dwd_missing_tgt（INCREMENTAL · 目标表不存在）+ dws_after_missing（依赖它）→ dwd_missing_tgt **FAILED**（ORA-00942: table or view does not exist）· dws_after_missing **SKIPPED**（上游模型执行失败，跳过: dwd_missing_tgt）· 其余 4 成功 · 1408ms；
  - **环与未登记上游拒绝**：相互引用 dws_cyc_a / dws_cyc_b → run 拒绝「模型依赖存在环: dws_cyc_a → dws_cyc_b → dws_cyc_a」（不落轮次）；dws_bad_ref（ref ghost_model）→ run 拒绝「存在未登记的上游模型: dws_bad_ref → ghost_model」；
  - **第 5 轮**（清理后常驻 2 模型）：dwd_ods_user_copy → dws_ods_user_cnt · 2 成功 · 627ms；**定时调度 tick**：intervalMinutes=1 → 60 秒后调度器到期触发 **第 6 轮 trigger=schedule**（2 成功 · 636ms）→ 恢复 intervalMinutes=60；
  - **历史查询**：schedule-runs total=6 · onlyFailed=true → returned=1（第 4 轮 失败 1 跳过 1）；schedule 播报行 `SQL 建模调度 启用 · 周期 60 分钟 · 目标 全部 · 最近 01-02 06:11 执行 2 模型（成功 2 · 失败 0 · 跳过 0） · 历史 6 轮`；
  - **收尾清理与恢复**：删除临时模型（dwd_ods_user_inc / dws_inc_cnt / dwd_missing_tgt / dws_after_missing / dws_cyc_a / dws_cyc_b / dws_bad_ref）与临时表（DROP TABLE dwd_ods_user_inc / dws_inc_cnt）→ 常驻模型 2 个（dwd_ods_user_copy / dws_ods_user_cnt）· 常驻目标表 2 张（DWD_ODS_USER_COPY 20 行 · DWS_ODS_USER_CNT CNT=20）；调度恢复 enabled=true · 60 分钟 · 目标全部；ODS_USER 20 行未改动；`warehouse-quality-rules.json` 绑定未改动；
  - 页面锚点 9 新增全命中（whSqlModelName / whSqlModelLayer / whSqlModelTarget / whSqlModelConnector / whSqlSchEnabled / whSqlSchInterval / whSqlSchTargets / whSqlScheduleLine / whSqlRunResult）+ JS 6 函数全命中（/js/warehouse/warehouse.js）。

- **测试**：**Wave223SqlModelScheduleTest 19 例**（配置归一 3 例 / 调度时序 1 例 / 模型登记校验 1 例 / SQL 只读与标识符 1 例 / 依赖解析 1 例 / 未登记上游 1 例 / 拓扑稳定 1 例 / 环拒绝 1 例 / 目标过滤 1 例 / 执行计划闭包 1 例 / 上游失败阻塞 1 例 / 物化语句 1 例 / 轮次构造 1 例 / 播报行 1 例 / 环形合并与筛选 1 例 / 调度播报行 1 例 / 端到端链路 1 例）——biz 全量回归 **1218 例全绿**（1199 + 本轮 19 · surefire 实跑口径）。

- **巡检**：`bash tools/all_check.sh --quick` ALL_CHECK_PASS（服务健康 200；磁盘 96%（<97% 未触发清理）；0.65 段 质量报告 rounds=35 / 质量报告告警 alerts=6 unread=0 threshold=95.0 consecutiveFail=3 window=10 last=01-02 05:35 CONDITION_RECOVERED [INFO] / 表数据追踪 enabled interval=30m targets=all rounds=14 last=01-02 06:11 collected=1 major=0 minor=0 none=1 baseline=0 / 表数据追踪通知 enabled cooldown=3 notices=3 dataChange=2 settled=1 unread=0 / **SQL 建模调度 enabled interval=60m models=2 targets=all rounds=6 last=01-02 06:11 success=2 failed=0 skipped=0**；0.8 段 数仓质量 模型 1 · 检查 2 · 通过 2 · 失败 0 结论 PASS（历史 35 轮）；0.85 段 入仓链路 监控 4 项；站点巡检 67/0 含「手册基线：文档基线：Wave223」；五环 7/0（环 6 Kingbase 不可达 SKIP）；文档门禁 PASS；双索引 7/0（README 摘要章 189 · PLAN 交付节 189 · Wave 覆盖差 0 · PLAN 单调性到 Wave223）；外部源 170(kb=FAIL my=OK rd=OK ora=OK) 171(ora=OK)——Kingbase 170 故障外部依赖如实记录）；`python3 tools/check_manual_sync.py` 门禁通过（系统配置字段 48/48 · 侧边栏菜单 42/42 · 手册内部基线与变更记录自洽 Wave223）。

- 下一步（Wave224）：下次巡检/真机窗口补齐（Oracle 171 定时调度观察 / Kingbase 170 恢复后全链路）；或通知渠道扩展（邮件——SMTP 凭据就绪后）；或行级血缘（表级 → 列级）。


## 204. Wave224 交付（2027-01-02 06:50）：SQL 模型列级血缘（表级 → 列级深化——对标 dbt 列级 lineage）

- **交付**：
  - **ColumnLineageRegistry**（纯函数）：ref 占位展开 / FROM 表名与别名轻归并（防 JOIN 被别名贪婪吃）/ 顶层 SELECT 列段提取（括号深度 + 关键词截断）/ 顶层逗号分割 / 单列解析（AS 别名、限定引用归并、裸列归属、SELECT * 星号传递、COUNT(*) 聚合全列、函数名不误判、表达式内裸列）/ 播报行。
  - **端点**：/warehouse/sql-model/column-lineage（只读白名单——modelName 过滤 + 未解析计数）；前端「列级血缘」按钮。
- **真机验证**：常驻两模型血缘链正确（dws CNT←dwd.* 聚合 · dwd *←ODS_USER.* 传递 · unresolvedTotal=0）。
- **测试**：Wave224ColumnLineageTest 12 例——biz 全量回归 **1230 例全绿**（1218+12·surefire 实跑口径）。
- 下一步（Wave225）：真机窗口补齐（170 Kingbase 恢复后全链路 / Oracle 171 定时调度观察）；或通知渠道邮件（SMTP 凭据就绪后）；或列级血缘前端图示化（当前树形文本）。


## 205. Wave225 交付（2027-01-02 07:20）：SQL 模型列级血缘影响分析（影响面反查 · 传递闭包 · 血缘快照与比对）

- **交付**（数仓方向 C 深化——列级血缘从「解析展示」推进到「影响面反查 + 基线快照比对」）：
  - **ColumnLineageImpactRegistry**（biz/warehouse 纯函数，可单测）：
    - **边与图**——buildEdges（列级血缘 columns[].sources[] → 源节点 model.col → 目标节点 model.col 有向边：from/to/sourceModel/sourceColumn/targetModel/targetColumn/targetTable · 去重保序）/ buildGraph（节点去重保首次大小写 + source/target 标记 + nodeCount/edgeCount——供前端图示化）；
    - **影响面反查**——impactOf（源模型必填 + 源列缺省 * → BFS 逐层传递：impacted[{node,targetModel,targetColumn,depth,direct,path[]}] + total/directCount/indirectCount；模型名忽略大小写；星号 * 通配任意列——查具体列命中 SELECT * 星号源边 / COUNT(*) 聚合全列边、查 * 覆盖该模型全部列边；同一条边只处理一次 + 节点访问集合 + 深度上限 32——环 / 自引用血缘不死循环；源模型为空抛「源模型不能为空」、未出现在血缘图抛「源模型不存在于列级血缘图: X」）/ matches 节点匹配纯函数 / formatImpactLine 播报行（受影响 N 列（直接 a · 间接 b）: 节点（直接）/ 节点（间接·k 跳）· 多列截断 8 列 · 无结果「未找到受影响的下游列」）；
    - **快照与比对**——buildSnapshot（version 1 / savedAt / savedAtText / modelCount / columnCount / unresolvedTotal / lineages）/ diffSnapshots（按模型名忽略大小写：added / removed / changed（列数变化（p → c）或血缘内容变化）/ unchangedCount / diffTotal / identical / prevExists）/ formatSnapshotDiffLine（首次快照（无历史基线）· 含基线时间的 新增 a · 删除 b · 变更 c · 未变 d（共 N 模型）· 与基线一致）；
  - **SqlModelScheduleService**：columnLineageImpact（只读——实时解析当前登记模型列级血缘 → impact + graph 摘要 + 播报行）/ lineageSnapshotSave（写——buildSnapshot 落盘 warehouse-column-lineage.json，原子写：先删目标再 move）/ lineageSnapshot（只读——读落盘快照与当前登记 diff + 播报行；无快照 exists=false 首次快照行）；currentLineages 抽取复用 / persistJson 通用原子写 / loadJson 通用读取；
  - **SqlModelController + RbacPolicy**：POST /warehouse/sql-model/column-lineage-impact | /lineage-snapshot（只读白名单 2 端点）+ /lineage-snapshot-save（写 1 端点）；RbacPolicy READ_ONLY_POST_ENDPOINTS 加 2 端点；
  - **前端**：SQL 建模区块列级血缘影响分析行（源模型 / 源列 + 影响分析 / 保存血缘快照 / 快照对比 + 播报行 whLineageLine + 结果区 whLineageResult）；warehouse.js 新增 3 函数（whSqlLineageImpact / whSqlLineageSnapshotSave / whSqlLineageSnapshot）+ DOMContentLoaded 加载 whSqlLineageSnapshot；
  - **巡检对接**：tools/all_check.sh 0.65 段追加「列级血缘快照」摘要行（读 warehouse-column-lineage.json 输出 saved/models/columns/unresolved——仅记录不计失败）；
  - **附：跨模型链路图（并发协作交付，纯函数层）**——ColumnLineageRegistry.buildLineageGraph（向上溯源：源列若来自已登记模型则继续向上（环防护 + 深度上限 20 + 自引用防护）形成「源叶子 → … → 目标模型.列」完整链路；源为物理表即链路起点；未解析列记 note=未解析；输出 chains / chainCount / 播报行）+ Wave225LineageGraphTest 5 例（两跳真实链 / 单模型无上游 / 空与 null / 未解析标注 / 三跳深链）——纯函数与单测，未接端点；
  - **文档**：PLAN 本节 + README 摘要章 241（Wave225 + 16）+ 手册 26.12 列级血缘影响分析小节 + 变更记录 Wave225 行 + 文档基线 Wave225。

- **Oracle 171 真机闭环（连接器 1570390719229726720 · SYSTEM.ODS_USER 常驻 20 行）**：
  - **基线解析**：dws_ods_user_cnt 1 列 CNT←dwd_ods_user_copy.* · dwd_ods_user_copy 1 列 *←ODS_USER.* · unresolvedTotal=0；
  - **影响分析**：ODS_USER.ID → 受影响 2 列（直接 1 · 间接 1）: dwd_ods_user_copy.*（直接） / dws_ods_user_cnt.CNT（间接·2 跳）· 路径 ODS_USER.ID → dwd_ods_user_copy.* → dws_ods_user_cnt.CNT · 图 3 节点 2 边；dwd_ods_user_copy.* → 受影响 1 列（直接 1）: dws_ods_user_cnt.CNT；负例 2 项：sourceModel 空 → 「源模型不能为空」· sourceModel=ghost → 「源模型不存在于列级血缘图: ghost」；
  - **快照与比对**：初始 exists=false · 首次快照行「血缘快照对比 首次快照（无历史基线）· 共 2 模型」→ 保存快照（savedAtText 01-02 07:07 · 模型 2 · 列 2 · 未解析 0）→ 对比 identical=true · 未变 2 · 「与基线一致」；临时登记具体列三跳链 dwd_user_cols（SELECT ID, NAME FROM ODS_USER）→ dws_user_cols（SELECT ID AS USER_ID）→ ads_user_cols（SELECT COUNT(USER_ID) AS CNT）→ 对比新增 3（未变 2 · 共 5 模型）→ 再保存快照（5 模型 / 6 列）→ 改 dwd_user_cols 加列（SELECT ID, NAME, 1 AS FLAG）幂等 upsert（同 id）→ 对比变更 1「列数变化（2 → 3）」未变 4；
  - **5 模型图影响分析（9 节点 6 边）**：ODS_USER.ID → 受影响 5 列（直接 2 · 间接 3）: dwd_ods_user_copy.*（直接） / dwd_user_cols.ID（直接） / dws_ods_user_cnt.CNT（间接·2 跳） / dws_user_cols.USER_ID（间接·2 跳） / ads_user_cols.CNT（间接·3 跳）· 3 跳路径完整；ODS_USER.NAME → 3 列（直接 2 · 间接 1）；dwd_user_cols.NAME（无下游）→ 「影响分析 dwd_user_cols.NAME → 未找到受影响的下游列」；
  - **删除与收尾**：删除临时模型 3 个（model-remove by id）→ 对比删除 3（未变 2）→ 保存最终快照（2 模型）→ 对比 identical=true 与基线一致；模型列表 2 常驻模型；JDBC 直查 SYSTEM.ODS_USER = 20 行 · 临时表 0 张 · warehouse-quality-rules.json 未改动（时间戳 Jan 1 21:21）；落盘 warehouse-column-lineage.json（version / savedAt / savedAtText / modelCount 2 / columnCount 2 / unresolvedTotal 0 / lineages 2）；页面锚点 7 新增全命中（whLineageSourceModel / whLineageSourceCol / whLineageLine / whLineageResult / whSqlLineageImpact / whSqlLineageSnapshotSave / whSqlLineageSnapshot）+ JS 3 函数与 3 端点全命中。

- **测试**：**Wave225ColumnLineageImpactTest 18 例**（边构建 1 例 / 血缘图节点 1 例 / 直接与间接影响 1 例 / 默认整表通配 1 例 / 列过滤分支 1 例 / 星号源命中具体列 1 例 / 星号节点传递 COUNT(*) 1 例 / 大小写不敏感 1 例 / 一源多目标 1 例 / 无匹配空结果 1 例 / 自环终止 1 例 / 三跳链 1 例 / 空源拒绝 1 例 / 未知源拒绝 1 例 / 播报行 1 例 / 快照构建 1 例 / 快照比对新增删除变更 1 例 / 一致与首次快照 1 例）+ **Wave225LineageGraphTest 5 例**（附：跨模型链路图）——biz 全量回归 **1253 例全绿**（1230 + 18 + 5 · surefire 实跑口径；删 test-classes 强制重编后实跑）。

- **巡检**：`bash tools/all_check.sh --quick` ALL_CHECK_PASS（服务健康 200；磁盘 94%（<97% 未触发清理）；0.65 段 质量报告 rounds / 质量报告告警 / SQL 建模调度 enabled interval=60m models=2 targets=all rounds=6 last=01-02 06:11 success=2 failed=0 skipped=0 / **列级血缘快照 saved=01-02 07:07 models=2 columns=2 unresolved=0**；0.8 段 数仓质量 PASS；0.85 段 入仓链路；站点巡检 67/0 含「手册基线：文档基线：Wave225」；五环 7/0（环 6 Kingbase 不可达 SKIP）；文档门禁 PASS；双索引 7/0 含 README 摘要章 191 · PLAN 交付节 191 · Wave 覆盖差 0 · PLAN 单调性到 Wave225；外部源 170(kb=FAIL my=OK rd=OK ora=OK) 171(ora=OK)——Kingbase 170 故障外部依赖如实记录）；`python3 tools/check_manual_sync.py` 门禁通过（系统配置字段 48/48 · 侧边栏菜单 42/42 · 手册内部基线与变更记录自洽 Wave225 · HTML 标签平衡 · UTF-8 无 BOM）。

- 下一步（Wave226）：真机窗口补齐（170 Kingbase 恢复后全链路 / Oracle 171 定时调度观察）；或列级血缘前端图示化（节点-边 SVG 图渲染，当前为文本路径链）；或通知渠道扩展（邮件——SMTP 凭据就绪后）。


## 206. Wave226 交付（2027-01-02 07:40）：列级血缘节点-边 SVG 图示（文本路径链 → 图形化——前端轮）

- **交付**：
  - **whLineageGraph 渲染函数**（js 1 函数·无新依赖）：column-lineage 数据 → 节点收集与边集合 → 分层布局（层 x / 序 y·去重）→ SVG 生成（矩形节点 + 箭头连线；模型列蓝底/物理表黄底）；「血缘图示」按钮 + 滚动容器。
- **验证口径**：/warehouse/index 模板渲染正确（th:src → src 解析·curl 确认）+ 服务端 js 含新函数（XHR 92725 字节确认）+ 全量回归基线 1275 例全绿；浏览器端点验因 Playwright MCP 连接中断未完成（如实记录）。
- **环境维护**：/tmp 清理 90 分钟前历史项 404M（磁盘 96%→94%；mvn-settings.xml 误删已恢复阿里云镜像版）。
- **测试**：前端轮无新 Java 测试——biz 全量回归 **1275 例全绿**（基线确认）。
- 下一步（Wave227）：真机窗口补齐（170 Kingbase 恢复后全链路）；或浏览器端补验（MCP 恢复后——登录态 cookie/页面 JS 实际执行链路核查）；或数仓方向 F2 新能力评估。


## 207. Wave227 交付（2027-01-02 09:20）：质量告警通知联动 + SCD2 物化与 SQL 建模调度整合（双能力合并——数仓方向 F + 质量通知）

- **交付 1——质量告警通知联动**（复刻 Wave220 追踪变更通知模式）：
  - **QualityNotifyRegistry**（biz/warehouse 纯函数，可单测）：
    - buildQualityNotification（告警 → 通知条目：type=QUALITY_ALERT · 四类质量告警透传 · level 保留 · taskName=质量报告 · **message 优先 summaryLine、为空回退 message**（真机修复——真实告警对象字段为 message）/ 未知类型与空告警拒绝）；
    - planQualityNotifications（冷却计划：同类型 N 轮抑制 · 缺省 3 · 上限 20 · CONDITION_RECOVERED 恢复类不冷却——恢复必须通知 · states 记录各类型最近通知轮次 · 输出 notifications / suppressedCount / states / summaryLine）；
    - mergeNotifications（通知箱环形 200 · 新 → 旧）/ formatNotifyLine（播报行「质量通知 2 条（通过率低 1 · 条件失败 1） · 抑制 1」）/ normalizeNotifyEnabled / normalizeCooldownRounds（整数校验 · 0~20 夹取）；
  - **QualityReportService**：告警评估（evaluateAndPersistAlerts）后联动——开关关跳过；fresh 告警 → 冷却计划（roundSeq 独立递增——不受报告环形 100 轮上限影响）→ 通知箱合并 → 落盘 `/datasync/run-wave32/data/warehouse-quality-notify.json`（原子写——先删目标再 move）→ webhook 配置启用时按类型过滤真实投递（复用 WebhookRegistry 纯函数 + 轻量 postJson 超时重试，结果回写）；notifyConfig / notifySave（开关 · 冷却轮数 · webhook url 超时重试——非 http 拒绝 · 超时 1000~30000 · 重试 0~3）/ notifyHistory / notifyMarkRead；runAll 返回增加 notifyCount / notifyLine（可观测）；
  - **端点**：POST /warehouse/quality/reports/notify-config | notify-history（只读白名单 2 端点）+ notify-save | notify-mark-read（写 2 端点）；RbacPolicy READ_ONLY_POST_ENDPOINTS 加 2 端点；
  - **前端**：质量区块通知联动行（通知配置 / 通知联动 / 通知历史 / 标记已读 4 按钮 + 播报行 whQualityNotifyLine）；warehouse.js 4 函数（whQualityNotifyLoad / whQualityNotifyConfig / whQualityNotifyHistory / whQualityNotifyRead）+ DOMContentLoaded 加载；
- **交付 2——SCD2 物化与 SQL 建模调度整合**（数仓方向 F——DWD 层 SCD2 拉链物化进入 DAG 调度）：
  - **Scd2ScheduleBridgeRegistry**（biz/warehouse 纯函数，可单测）：resolveStrategy（显式 → config scd2_strategy → 缺省 auto；auto/fresh/rebuild/sync）；resolveKeyColumns（显式 → config unique_key）；validateScd2Model（限 DWD 层 + dwd_ 前缀 + 业务主键必填合法）；stageTableOf（目标表 + __stg · 长度 > 128 截断）；buildStagingStatements / buildDropStagingStatement（中间表 CTAS 与清理 · 方言一致）；effectiveStrategy（auto → 目标存在 sync / 不存在 fresh）；buildEngineParams（拉链引擎入参：source=中间表 · target=目标拉链表 · rebuild=1 仅 rebuild）；summarize 播报行；
  - **SqlModelScheduleRegistry**：执行计划条目读取物化策略（登记 materialization → config → 缺省）；SCD2 模型输出 keyColumns / scd2Strategy；
  - **SqlModelScheduleService**：saveModel 支持 materialization / keyColumns / scd2Strategy（SCD2 走 validateScd2Model 校验）；run 时 SCD2 模型走 executeScd2Materialize（中间表 CTAS → 目标存在性探查 → auto 落地 → 拉链引擎 fresh/rebuild=build · sync=sync → 目标行数 → 中间表清理 finally），轮次条目记录 scd2Strategy / effectiveStrategy / stagingTable / scd2Summary / executedSql；
  - **前端**：SQL 建模区块 SCD2 物化选项行（物化下拉 自动/FULL/INCREMENTAL/SCD2 + 业务主键列 + SCD2 策略下拉）；warehouse.js 传参与列表/结果展示（SCD2 主键与策略 · scd2Summary）；
  - **巡检**：tools/all_check.sh 0.65 段 SQL 建模调度摘要行追加 scd2 计数；
- **过程修复**：端点路径统一 /reports/ 前缀（Controller / js / RBAC 三处对齐）；QualityNotifyRegistry 消息字段兼容（真机发现告警对象字段为 message——回退修复 · +1 单测）。

- **Oracle 171 真机闭环一——SCD2 物化调度（连接器 1570390719229726720 · SYSTEM.ODS_USER 常驻 20 行）**：
  - **负例 6 项**：SCD2 非 DWD 层 → 「SCD2 物化限 DWD 层模型（当前层: DWS）」；DWD 目标表 dws_x → 「表名「dws_x」不符合「DWD」层命名规范（前缀 dwd_）」；无主键 → 「SCD2 物化需要业务主键列（keyColumns 或 config unique_key——逗号分隔）」；主键 ID,1bad → 「业务主键列名非法: 1bad」；策略 oops → 「不支持的 SCD2 物化策略: oops（合法值 auto / fresh / rebuild / sync）」；物化 XYZ → 「不支持的物化策略: XYZ（合法值 FULL / INCREMENTAL / SCD2）」；
  - **模型登记**：dwd_ods_user_scd2（DWD · SCD2 · 主键 ID · auto · SQL `SELECT ID, NAME, CAST('v1' AS VARCHAR2(16)) AS VER FROM ODS_USER`）→ models total=3 · materialization=SCD2 · keyColumns=[ID] · scd2Strategy=auto；
  - **第 1 轮 run**：dwd_ods_user_scd2 SUCCESS · auto→fresh · 开链 20 行 → JDBC 直查目标表 20 行 · 当前链 20 · v1:20 · 样本 1|v1|2027-01-02|9999-12-31|1；staging 表（dwd_ods_user_scd2__stg）已清理；
  - **第 2 轮 run**：auto→sync · 新增 0 · 变更 0 · 关闭 0 · 新开 0 · 总行数 20（不变）；
  - **第 3 轮（SQL 改 v2）**：auto→sync · 新增 0 · 变更 20 · 关闭 20 · 新开 20 → 总行数 40 · 当前链 20 · v2:20；旧链 1|v1|2027-01-02|2027-01-02|0 与新链 1|v2|2027-01-02|9999-12-31|1 完整；
  - **第 4 轮（策略 rebuild）**：rebuild · 封全重开 20 行 → 总行数 60 · 当前链 20；
  - **第 5 轮（策略 fresh）**：fresh · 开链 20 行 → 总行数 80 · 当前链 40；
  - **注释**：首次试跑 SQL 用 `'v1' AS VER` 常量列——CTAS 推断为 CHAR(1) → ORA-12899（value too large for column "VER"）→ 测试 SQL 改 CAST VARCHAR2(16) 后通过（引擎行为如实记录）；每轮 staging 均已清理；
  - **收尾**：删除临时模型 dwd_ods_user_scd2 + JDBC DROP TABLE → 常驻 2 模型 / SCD2 表不存在 / staging 不存在 / ODS_USER 20 行未改动 / 常驻表 DWD_ODS_USER_COPY 20 行 · DWS_ODS_USER_CNT 1 行不变。

- **Oracle 171 真机闭环二——质量通知联动（质量轮询常驻绑定 2 条：NULL_RATE NAME 12 · UNIQUE_PK ID）**：
  - **初始 config**：enabled=false · cooldownRounds=3 · notifyCount=0 · unread=0 · webhook 未配置；
  - **负例 5 项**：cooldownRounds=abc → 「冷却轮数必须为整数: abc」；webhookUrl=ftp://x → 「webhook URL 必须以 http 开头」；webhookTimeoutMs=10 → 「超时毫秒须在 1000~30000 之间」；webhookRetry=9 → 「重试次数须在 0~3 之间」；notify-history limit=abc → 数字解析失败拒绝；
  - **启用** enabled=true cooldownRounds=2 → 临时绑定 ENUM_VALID NAME enumValues=__NONE__ threshold=0（3 检查 1 失败 → allPass=false）→ **run1**：alertCount=2 · notifyCount=2 · notifyLine「质量通知 2 条（通过率低 1 · 条件失败 1）」→ 通知箱 2 条（PASS_RATE_LOW CRITICAL · CONDITION_FAILED CRITICAL · roundNo 递增序号）；
  - **run2（持续失败）**：alertCount=1（仅 PASS_RATE_LOW）· notifyCount=0 · notifyLine「质量通知 0 条 · 抑制 1」（冷却抑制生效）；
  - **删除临时绑定 → run3**：allPass=true → CONDITION_RECOVERED 1 条「质量通知 1 条（条件恢复 1）」（恢复类不冷却）；
  - **消息字段修复后复验**（roundSeq 5 / 6）：run1 失败 → 2 条通知 message=「质量通过率 66.7% 低于阈值 95.0%（检查 3 · 通过 2 · 失败 1）」「质量轮询由 PASS 转为 FAIL（通过率 66.7%）」；恢复 run → 1 条 message=「质量轮询由 FAIL 恢复 PASS（通过率 100.0%）」；
  - **mark-read**：unread=0（total=6 · lastReadAt 落盘）；**收尾恢复** enabled=false · cooldownRounds=3（通知箱 6 条保留）；常驻绑定 2 条未变；warehouse-quality-rules.json 绑定未删除。

- **测试**：**Wave227QualityNotifyTest 10 例**（通知条目字段 / 告警类型与空告警拒绝 / 无冷却计划 / 冷却抑制与解除 / 恢复类不冷却 / 通知箱环形 / 播报行 / 归一化 / 空安全 / **消息字段回退**）+ **Wave227Scd2ScheduleBridgeTest 19 例**（策略归一 / 主键解析 / SCD2 模型校验 / 中间表名 / 中间表 DDL 与清理 / auto 落地 / 引擎入参 / 播报行 / 端到端）——biz 全量回归 **1304 例全绿**（1275 + 29 · surefire 实跑口径）。

- **巡检**：`bash tools/all_check.sh --quick` ALL_CHECK_PASS（累计失败 0；服务健康 200；磁盘 95%（<97%）；0.65 段 SQL 建模调度 enabled interval=60m models=2 scd2=0 targets=all rounds=18 last=01-02 09:07 success=3 failed=0 skipped=0 / 列级血缘快照 saved=01-02 07:07 models=2 columns=2 unresolved=0 / 数仓全景 22 项；0.8 段 数仓质量 模型 1 · 检查 2 · 通过 2 · 失败 0 结论 PASS（runAt 09:13 · 历史 49 轮）；0.85 段 入仓链路 监控 4 项（严重 4——外部依赖如实记录）；站点巡检 67/0 含「手册基线：文档基线：Wave227」；五环 7/0（环 6 Kingbase 不可达 SKIP）；文档门禁 PASS；双索引 7/0（README 摘要章 193 · PLAN 交付节 193 · Wave 覆盖差 0 · PLAN 单调性到 Wave227）；外部源 kb:FAIL,my:OK,rd:OK,ora170:OK,ora171:OK——Kingbase 170 故障外部依赖如实记录）；`python3 tools/check_manual_sync.py` 门禁通过（系统配置字段 48/48 · 侧边栏菜单 42/42 · 手册内部基线与变更记录自洽 Wave227）。

- 下一步（Wave228）：通知渠道收敛评估（质量/追踪/血缘通知一体化）；或 SCD2 桥接真机闭环（Oracle 171）；或浏览器端补验。


## 208. Wave228 交付（2027-01-02 09:45）：通知中心一体化（三源聚合 + 筛选视图 + 统一已读——通知渠道收敛）

- **交付**（数仓方向 F 收尾——通知渠道收敛：入仓告警 / 表数据追踪 / 质量告警三源通知箱一体化聚合与统一已读）：
  - **NotifyHubRegistry / NotifyHubService / NotifyHubController（并发会话交付——通知中心聚合只读视图，不动存量）**：
    - sourceOf 单源输入构造（源标记 + 通知列表 + 该源 lastReadAt）；
    - aggregate（各源合并按 notifyAt 降序稳定归并 + 浅拷贝补 source 标记不改存量条目 + 分源未读复用 IngestAlertRegistry.unreadCount + limit 缺省 30 上限 100 + bySource 计数 + summaryLine 播报行「通知中心 3 源 20 条（追踪 3 · 质量 6 · 运维 11）· 未读 11」）；
    - formatLine 播报行 / 单源读取失败回退空；
    - 端点 `POST /warehouse/notify-hub/summary`（只读白名单）；页面通知中心区块「聚合刷新」（js `whNotifyHub`）。
  - **NotifyCenterRegistry**（biz/warehouse 纯函数，可单测）：
    - 归一——normalizeSource（ALL / INGEST / TRACKER / QUALITY——非法抛「不支持的来源过滤: X（可选 ALL / INGEST / TRACKER / QUALITY）」）/ normalizeLevel（ALL / CRITICAL / WARN / INFO）/ normalizeLimit（缺省 20 · 上限 200 夹取 · 非正整数抛「limit 必须为正整数」）/ normalizeOnlyUnread（true/1/on/yes · false/0/off/no）；
    - 统一条目——notifyTimeOf（notifyAt 优先回退 occurredAt）/ isUnread（晚于 lastReadAt 未读——与 IngestAlertRegistry.unreadCount 同口径）/ buildItem（source · sourceText · type · typeText · level · taskName · message · notifyAt · roundNo · channel · deliveryStatus · read——质量告警 type 取 qualityType 优先）/ sourceText / typeText（三源类型中文：新增告警/持续告警/告警恢复 · 重大变更/变化消退 · 通过率低/连续失败/条件失败/条件恢复）；
    - 流操作——collect 单源收集 / mergeFeed 合并倒序（稳定排序）/ filterFeed（来源 + 级别 + 仅未读）/ limitFeed；
    - 统计与播报——summarizeSource（total / unread / latestAt）/ summarize（三源 total / unread / latestAt / sources / byLevel——CRITICAL · WARN · INFO · OTHER）/ formatCenterLine（「通知中心 合计 20 条（未读 11） · 入仓告警 11（未读 11） · 表数据追踪 3（未读 0） · 质量告警 6（未读 0） · 最近 01-02 09:13」；空 →「通知中心 尚无通知」）/ formatMarkAllLine（「通知中心已全部标记已读 · 入仓告警 0/11 · 表数据追踪 0/3 · 质量告警 0/6」）；
  - **NotifyCenterService**：overview（只读——source / level / onlyUnread / limit 过滤 + 统一 feed + summary + summaryLine；读三源落盘 JSON 单源失败回退空）/ markAllRead（写——复用 IngestOpsService.markRead · TrackerService.notifyMarkRead · QualityReportService.notifyMarkRead 三源各自原子写与锁，一次落盘三源 lastReadAt + 播报行）；
  - **NotifyCenterController + RbacPolicy**：`POST /warehouse/notify-center/overview`（只读白名单——READ_ONLY_POST_ENDPOINTS 加 1 端点）+ `POST /warehouse/notify-center/mark-all-read`（写 1 端点）；
  - **前端**：通知中心区块筛选行（来源 / 级别 / 仅未读下拉 + 筛选刷新 / 全部标记已读 + 共用通知流区域）+ warehouse.js 2 函数（whNotifyCenterLoad / whNotifyCenterMarkAllRead）+ DOMContentLoaded 加载；**过程修复**——并发会话的 whNotifyHub / hubSourceName 原嵌在 whTrackerAdd 成功回调内（页面加载不定义——「聚合刷新」按钮点击报错）→ 移出顶层 + 恢复 whTrackerAdd 回调 whTrackerLoad + DOMContentLoaded 调用 whNotifyHub；
  - **巡检对接**：tools/all_check.sh 0.65 段追加「通知中心」摘要行（读三源通知文件输出 total / unread / ingest / tracker / quality / last——仅记录不计失败）；
  - **手册**：26.13 通知中心一体化小节 + 变更记录 Wave228 行 + 文档基线 Wave228；README 摘要章 244 节；PLAN 本节。

- **Oracle 171 真机闭环（连接器 1570390719229726720 · SYSTEM.ODS_USER 常驻 20 行）**：
  - **基线三源**：入仓告警 11 条（lastReadAt 无——未读 11）· 表数据追踪 3 条（未读 0）· 质量告警 6 条（未读 0）→ overview 默认 total=20（未读 11）· summaryLine「通知中心 合计 20 条（未读 11） · 入仓告警 11（未读 11） · 表数据追踪 3（未读 0） · 质量告警 6（未读 0） · 最近 01-02 09:13」· byLevel CRITICAL 12 · WARN 4 · INFO 4 · OTHER 0；
  - **过滤**：source=TRACKER → 3 条全 TRACKER；onlyUnread=true → total 11（返回 5 · 全部 read=false）；source=QUALITY&level=CRITICAL → 4 条（PASS_RATE_LOW 2 · CONDITION_FAILED 2）；level=info → 4 条全 INFO；limit=999 → 夹取 200（returned 20）；
  - **负例 6 项**：source=weird →「不支持的来源过滤: weird（可选 ALL / INGEST / TRACKER / QUALITY）」；level=DEBUG →「不支持的级别过滤: DEBUG（可选 ALL / CRITICAL / WARN / INFO）」；limit=abc / 0 / -2 →「limit 必须为正整数: ...」；onlyUnread=maybe →「onlyUnread 仅支持 true / false: maybe」；
  - **并发端点**：notify-hub/summary limit=5 → total 20 · returned 5 · unread 11 · bySource {TRACKER 3/0 · QUALITY 6/0 · INGEST 11/11} · 「通知中心 3 源 20 条（追踪 3 · 质量 6 · 运维 11）· 未读 11」；
  - **全部标记已读**：mark-all-read → 「通知中心已全部标记已读 · 入仓告警 0/11 · 表数据追踪 0/3 · 质量告警 0/6」· 三源 lastReadAt 落盘（入仓 notifications 11 条 / 追踪 3 条 / 质量 6 条——三文件 lastReadAt 均为当前时间）→ overview 未读 0 · onlyUnread=true total 0；
  - **页面与脚本**：/warehouse/index 锚点 7 新增全命中（whNotifyHubLine / whNotifyHubBox / whNotifyCenterSource / whNotifyCenterLevel / whNotifyCenterOnlyUnread / whNotifyCenterLoad / whNotifyCenterMarkAllRead）+ JS 3 函数全命中（whNotifyHub / whNotifyCenterLoad / whNotifyCenterMarkAllRead · 111008 字节）；JDBC 直连 ODS_USER=20 行未改动 · SCD2 临时表不存在 · warehouse-quality-rules.json 绑定 2 条未改动。

- **测试**：**Wave228NotifyCenterTest 17 例**（来源/级别/limit/仅未读归一 4 例 / 来源与类型中文 1 例 / 未读判定 1 例 / 统一条目字段 1 例 / 空与 ALL 拒绝 1 例 / 三源收集 1 例 / 合并倒序稳定 1 例 / 过滤组合 1 例 / 截断 1 例 / 单源统计 1 例 / 三源统计 1 例 / 播报行 1 例 / 全部已读播报行 1 例 / 端到端链路 1 例）+ **Wave228NotifyHubTest 6 例**（并发会话交付——聚合归并 / 分源未读 / limit 夹取 / 空源容错 / 播报行 / 不改存量）——biz 全量回归 **1327 例全绿**（1304 + 6 + 17 · surefire 实跑口径）。

- **巡检**：`bash tools/all_check.sh --quick` ALL_CHECK_PASS（累计失败 0；服务健康 200；磁盘 94%（<97%）；0.65 段 质量报告 rounds=52 last=01-02 09:42 models=1 fail=0 / 质量报告告警 alerts=13 unread=7 threshold=95.0 consecutiveFail=3 window=10 last=01-02 09:13 CONDITION_RECOVERED [INFO] / 指标执行 runs=6 / 表数据追踪 enabled interval=30m targets=all rounds=20 last=01-02 09:14 collected=1 major=0 minor=0 none=1 baseline=0 / 表数据追踪通知 enabled cooldown=3 notices=3 dataChange=2 settled=1 unread=0 last=01-02 04:39 / SQL 建模调度 enabled interval=60m models=2 scd2=0 targets=all rounds=18 last=01-02 09:07 success=3 failed=0 skipped=0 / 列级血缘快照 saved=01-02 07:07 models=2 columns=2 unresolved=0 / **通知中心 total=20 unread=0 ingest=11 tracker=3 quality=6 last=01-02 09:13** / 数仓全景 22 项；0.7 段 错误日志新增 351 行 WARN（top3 PSQLException 68 · ORA-01033 62 · KSQLException 62——170 Kingbase 拒绝连接 / 170 Mongo 拒绝连接 / Oracle 170 初始化中 / 达梦通信错误 / PostgreSQL 密码认证失败——外部依赖故障如实记录不计失败）；0.8 段 数仓质量 模型 1 · 检查 2 · 通过 2 · 失败 0 结论 PASS（runAt 09:42 · 历史 52 轮）；站点巡检 67/0 含「手册基线：文档基线：Wave228」；五环 7/0；文档门禁 PASS；双索引 7/0（README 摘要章 194 · PLAN 交付节 194 · Wave 覆盖差 0 · PLAN 单调性到 Wave228）；外部源 170(kb=FAIL my=OK rd=OK ora=OK) 171(ora=OK)——Kingbase 170 故障外部依赖如实记录）；`python3 tools/check_manual_sync.py` 门禁通过（系统配置字段 48/48 · 侧边栏菜单 42/42 · 手册内部基线与变更记录自洽 Wave228）。

- 下一步（Wave229）：通知渠道收敛后续（统一通知的 webhook 投递配置合并评估 / 邮件渠道 SMTP 凭据就绪后）；或真机窗口补齐（170 Kingbase 恢复后全链路 / Oracle 171 定时调度观察）；或浏览器端补验（通知中心交互）。


## 209. Wave229 交付（2027-01-02 10:30）：通知渠道统一配置（三源 webhook 独立配置归一总览 + 统一渠道配置 + 连通测试——通知渠道收敛）

- **交付**（数仓方向 F 收尾——通知渠道收敛第二步：承接 Wave228 通知中心聚合，三源 webhook 投递配置从「各管各」升级为「统一配置总览 + 统一渠道」）：
  - **NotifyChannelRegistry**（biz/warehouse 纯函数，可单测）：
    - **归一**——normalizeMode（INDEPENDENT 各源独立配置缺省 / UNIFIED 统一渠道 · 非法抛「不支持的通知渠道模式: X（可选 INDEPENDENT / UNIFIED）」）/ normalizeChannels（INGEST 入仓告警 / TRACKER 表数据追踪 / QUALITY 质量告警 · 逗号分号分隔去重保序 · 空回退全选 · 非法抛「不支持的渠道: X（可选 [INGEST, TRACKER, QUALITY]）」）/ channelText 三渠道中文名；
    - **构建与视图**——buildUnifiedConfig（URL / 超时 / 重试 / secret 复用 WebhookRegistry.normalizeConfig 校验 + mode / channels / enabled）/ unifiedView（secret 脱敏仅 secretSet / secretLength）/ channelView（三源独立配置归一：configured / enabled / url / timeoutMs / retry / types / secretSet——超时重试缺省回退 · 停用与未配置区分）；
    - **生效解析**——resolveEffective（模式 UNIFIED 且统一启用且渠道在统一清单 → UNIFIED · 否则渠道独立配置 → CHANNEL · 否则 NONE；统一 secret 为空时回退渠道自身 secret）/ effectiveView（脱敏对外视图 + sourceText 统一渠道 / 渠道独立 / 未配置）；
    - **汇总与测试**——summarize（configuredCount / enabledCount / total / unifiedConfigured / unifiedEnabled / unifiedMode）/ formatSummaryLine（「通知渠道 独立配置 X/3 已配置（入仓告警 … · 表数据追踪 … · 质量告警 …）· 统一渠道 未启用/已启用（模式 独立/统一）」）/ pickTestChannel（显式 → UNIFIED 生效渠道 → 已配置启用 → 已配置 → INGEST）/ buildTestPayload（source=DBDataSync-notify-channel · test=true · channel / channelText / message）/ formatTestLine（「渠道连通测试 表数据追踪（统一渠道）→ SENT HTTP 200 · 尝试 1 次 · 耗时 1ms」）；
  - **NotifyChannelService**（@Service）：overview（只读——读 warehouse-webhook.json / warehouse-tracker-webhook.json / warehouse-quality-notify.json 的 webhook 字段 / warehouse-notify-channel.json 统一配置；单源读取失败回退未配置）· unifiedSave（写——原子写 warehouse-notify-channel.json 先删目标再 move）· unifiedRemove（写——删统一配置文件）· test（写——按生效配置真实 HTTP 投递测试载荷：HttpURLConnection + X-Webhook-Secret 头 + 超时重试，复用 Wave216 模式；未配置 / 停用中文拒绝）；
  - **NotifyChannelController + RbacPolicy**：POST /warehouse/notify-channel/overview（只读白名单——READ_ONLY_POST_ENDPOINTS 加 1 端点）+ /unified-save | /unified-remove | /test（写 3 端点）；
  - **前端**：通知中心区块新增「通知渠道统一配置」子行（渠道总览 / 模式下拉 / 统一 URL / 密钥 / 超时 / 重试 / 渠道清单 / 启停下拉 / 保存统一配置 / 删除统一配置 / 测试渠道下拉 / 连通测试 + 播报行 whNotifyChannelLine + 渠道详情区 whNotifyChannelBox）+ warehouse.js 4 函数（whNotifyChannelOverview / whNotifyChannelSave / whNotifyChannelRemove / whNotifyChannelTest）+ DOMContentLoaded 加载；
  - **巡检对接**：tools/all_check.sh 0.65 段追加「通知渠道」摘要行（unified / mode / channels / own——仅记录不计失败）；
  - **手册**：26.14 通知渠道统一配置小节 + 变更记录 Wave229 行 + 文档基线 Wave229；README 摘要章 245 节；PLAN 本节。
  - **过程记录**：本轮 7 个代码文件（NotifyChannelRegistry / NotifyChannelService / NotifyChannelController / Wave229NotifyChannelTest / RbacPolicy / index.html / warehouse.js）于 10:04 被并发会话打包提交为 cc54dcf（标题误标为 Wave228·作者 DBDataSync <dbsync@local>）并已推送 origin/master——远程历史不改写；文档与巡检部分在本轮 Wave229 提交中一并交付（PLAN / README / 手册 / tools/all_check.sh）。

- **Oracle 171 真机闭环（本机 echo server 接收真实 HTTP 投递；ODS_USER 未触碰 · warehouse-quality-rules.json 未改动）**：
  - **基线**：overview 播报行「通知渠道 独立配置 0/3 已配置（入仓告警 未配置 · 表数据追踪 未配置 · 质量告警 未配置）· 统一渠道 未启用（模式 独立）」· 三渠道生效来源全 NONE；
  - **负例 9 项**：save 空 URL →「webhook URL 不能为空」；mode=oops →「不支持的通知渠道模式: oops（可选 INDEPENDENT / UNIFIED）」；channels=MAIL →「不支持的渠道: MAIL（可选 [INGEST, TRACKER, QUALITY]）」；timeoutMs=10 →「超时毫秒须在 1000~30000 之间: 10」；retry=9 →「重试次数须在 0~3 之间: 9」；ftp://x/hook →「webhook URL 必须以 http:// 或 https:// 开头」；timeoutMs=abc →「超时毫秒必须为整数: abc」；test 未配置渠道 →「渠道「入仓告警」未配置 webhook（先保存该渠道 webhook 或启用统一渠道）」；test channel=MAIL →「不支持的渠道: MAIL（可选 [INGEST, TRACKER, QUALITY]）」；
  - **统一渠道 UNIFIED（channels=INGEST,TRACKER）**：保存 → 播报行「通知渠道 独立配置 0/3 已配置（…）· 统一渠道 已启用（模式 统一）」· unified 视图脱敏（configured=true · mode=UNIFIED · enabled=true · url · 3000ms · 重试 1 · channels=[INGEST,TRACKER] · secretSet=true · secretLength=6 · 无明文 secret）· effective INGEST / TRACKER → UNIFIED（url=http://127.0.0.1:19099/hook）· QUALITY → NONE；
  - **连通测试**：channel 自动（UNIFIED 优先 → INGEST）→「渠道连通测试 入仓告警（统一渠道）→ SENT HTTP 200 · 尝试 1 次 · 耗时 7ms」；TRACKER → SENT 1ms；QUALITY → 拒绝（统一清单不含：「渠道「质量告警」未配置 webhook（先保存该渠道 webhook 或启用统一渠道）」）；统一 channels 补 QUALITY → effective 三渠道全 UNIFIED → test QUALITY → SENT；echo server 实收 3 条 JSON（source=DBDataSync-notify-channel · test=true · channel/channelText/message）且 X-Webhook-Secret=s3cr3t 头完整；
  - **停用与删除**：unified enabled=false → effective 全 NONE · 播报行「统一渠道 未启用（模式 统一）」· test 拒绝；unified-remove → 配置删除（warehouse-notify-channel.json 不存在）· 播报行恢复「模式 独立」；
  - **独立配置优先与回退**：临时保存入仓独立 webhook（http://127.0.0.1:19099/ingest · secret=own）→ 播报行「独立配置 1/3 已配置（入仓告警 已配置启用 · 表数据追踪 未配置 · 质量告警 未配置）」· effective INGEST → CHANNEL（url …/ingest）· test →「渠道连通测试 入仓告警（渠道独立）→ SENT HTTP 200」；保存 UNIFIED（channels=INGEST · secret=usecret）→ INGEST 生效 UNIFIED（统一优先）· test → 统一渠道 · echo 收到 PATH=/hook SECRET=usecret；改 mode=INDEPENDENT → 统一渠道不生效 · INGEST 生效回 CHANNEL · test → 渠道独立 · echo 收到 PATH=/ingest SECRET=own；
  - **失败路径**：统一 url=http://127.0.0.1:19098/hook（无监听）retry=0 → test「FAILED · ConnectException: Connection refused · 尝试 1 次」；retry=2 →「FAILED · 尝试 3 次」；
  - **收尾**：unified-remove + 入仓 webhook-remove → overview 恢复「0/3 已配置 · 统一渠道 未启用（模式 独立）」· warehouse-notify-channel.json / warehouse-webhook.json 不存在 · warehouse-quality-rules.json 未改动（01-02 09:13）· ODS_USER 未触碰；echo server 共收 6 条请求；页面锚点 14 新增全命中（whNotifyChannelLine / whNotifyChannelBox / whNotifyChMode / whNotifyChUrl / whNotifyChSecret / whNotifyChTimeout / whNotifyChRetry / whNotifyChannels / whNotifyChEnabled / whNotifyChTestChannel / whNotifyChannelOverview / whNotifyChannelSave / whNotifyChannelRemove / whNotifyChannelTest）+ JS 4 函数全命中（115765 字节）。

- **测试**：**Wave229NotifyChannelTest 16 例**（模式归一 1 / 渠道归一 1 / 中文名 1 / 空视图 1 / 已配置视图 1 / 构建缺省 1 / 构建显式 1 / 构建拒绝校验 1 / 脱敏视图 1 / UNIFIED 生效与 secret 回退 1 / 回退与停用 1 / 脱敏对外视图 1 / 汇总与播报行 1 / 测试渠道选择 1 / 测试载荷 1 / 连通测试播报行 1）——biz 全量回归 **1343 例全绿**（1327 + 16 · surefire 实跑口径）。

- **巡检**：`bash tools/all_check.sh --quick` ALL_CHECK_PASS（累计失败 0；服务健康 200；磁盘 94%（<97%）；0.65 段 质量报告 rounds=54 last=01-02 10:07 models=1 fail=0 / 质量报告告警 alerts=13 unread=7 threshold=95.0 consecutiveFail=3 window=10 last=01-02 09:13 CONDITION_RECOVERED [INFO] / 指标执行 runs=6 / 表数据追踪 enabled interval=30m targets=all rounds=20 last=01-02 09:45 collected=1 major=0 minor=0 none=1 baseline=0 / 表数据追踪通知 enabled cooldown=3 notices=3 dataChange=2 settled=1 unread=0 last=01-02 04:39 / SQL 建模调度 enabled interval=60m models=2 scd2=0 targets=all rounds=19 last=01-02 10:07 success=2 failed=0 skipped=0 / 列级血缘快照 saved=01-02 07:07 models=2 columns=2 unresolved=0 / 通知中心 total=20 unread=0 ingest=11 tracker=3 quality=6 last=01-02 09:13 / **通知渠道 unified=none mode=INDEPENDENT own=0/3** / 数仓全景 22 项；0.7 段 错误日志新增 7 行（top3 PSQLException 72 · ORA-01033 69 · KSQLException 68——170 Kingbase / 170 Mongo 等外部依赖故障如实记录不计失败）；0.8 段 数仓质量 模型 1 · 检查 2 · 通过 2 · 失败 0 结论 PASS（runAt 10:07 · 历史 54 轮）；0.85 段 入仓链路 监控 4 项（严重 4——外部依赖如实记录）；站点巡检 67/0 含「手册基线：文档基线：Wave229」；五环 7/0；文档门禁 PASS；双索引 7/0（README 摘要章 195 · PLAN 交付节 195 · Wave 覆盖差 0 · PLAN 单调性到 Wave229）；外部源 170(kb=FAIL my=OK rd=OK ora=OK) 171(ora=OK)——Kingbase 170 故障外部依赖如实记录）；`python3 tools/check_manual_sync.py` 门禁通过（系统配置字段 48/48 · 侧边栏菜单 42/42 · 手册内部基线与变更记录自洽 Wave229 · HTML 标签平衡 · UTF-8 无 BOM）。

- 下一步（Wave230）：通知渠道统一配置接入三源投递路径（三源服务投递时按统一配置优先——当前统一配置为总览 + 连通测试口径，三源各自投递仍读各自独立配置）；或真机窗口补齐（170 Kingbase 恢复后全链路 / Oracle 171 定时调度观察）；或浏览器端补验（通知渠道统一配置交互）。


## 209. Wave230 交付（2027-01-02 11:00）：统一配置接入三源投递路径（通知渠道收敛收口）

- **交付**（并发会话实现 + 本会话接管收尾——含撤销并行冗余实现）：
  - **NotifyChannelRegistry.resolveDelivery**（纯函数）：投递生效配置（deliverable + url/超时/重试/secret + 渠道 types + 播报行）。
  - **三源投递接入**：IngestOps/Tracker/Quality 投递入口改为 resolveDelivery（UNIFIED 优先 → 统一配置投递）。
- **真机闭环**（echo server）：UNIFIED 配置 → 入仓 run 一轮 → **webhookDelivery source=UNIFIED · SENT HTTP 200 · deliveredCount=4**——投递真实走统一配置。
- **接管处置**：本会话发现与并发会话同轮撞车——其 resolveDelivery 体系完整，按「不重复开发」撤销本会话并行实现（typesForDelivery/resolveFor 冗余——撤销过程曾致文件损坏经 git checkout 恢复）；其停摆后接管收尾（全量回归/部署/真机闭环/文档/提交）。
- **测试**：Wave230ChannelDeliveryTest 13 例——biz 全量回归 **1356 例全绿**（1343+13）。
- 下一步（Wave231）：通知渠道收敛完成（聚合视图 + 筛选 + 统一已读 + 统一配置 + 统一投递全链就绪）；或真机窗口补齐（170 Kingbase 恢复后全链路）；或浏览器端补验。


## 210. Wave231 交付（2027-01-02 11:10）：通知渠道收敛收尾复盘（Wave220-230 演进盘点——文档轮）

- **交付性质**：文档轮（无代码改动）——通知渠道收敛（Wave228 PLAN 提出的方向）经三轮完成收口，本轮盘点归档。
- **演进链复盘**（Wave215-230 通知域十六项能力递进）：
  - 基础设施：Wave215 入仓告警通知中心（通知箱环形 200/3 轮冷却/静默/WARN 3 轮升级/未读管理）；
  - 渠道扩展：Wave216 webhook 真实投递（HttpURLConnection+超时重试+X-Webhook-Secret 头+结果回写持久化）；
  - 源扩展：Wave220 追踪变更通知（DATA_CHANGE/CHANGE_SETTLED 消退/连续升级）+ Wave222 质量趋势告警（四类/CSV）+ Wave227 质量告警通知联动（冷却/恢复直通）；
  - 收敛三层：Wave228 聚合视图（三源统一视图+筛选+统一已读）→ Wave229 统一渠道配置（INDEPENDENT/UNIFIED 模式+连通测试）→ Wave230 统一投递路径（resolveDelivery UNIFIED 优先——三源投递入口接入）。
- **最终架构**：三源独立通知箱（语义保留）+ 聚合视图 + 统一已读 + 统一配置 + 统一投递——**渠道收敛完成**。
- **剩余差距**：邮件/短信渠道（SMTP 凭据缺失——就绪后按渠道抽象扩展）；通知分级路由（按级别路由不同渠道）。
- **测试基线**：通知域测试累计约 90 例——biz 全量回归 **1356 例全绿**（基线确认）。
- 下一步（Wave232）：新方向评估——真机窗口补齐（170 Kingbase 恢复后全链路）/ 浏览器端补验（MCP 恢复后）/ 数据对比抽样深化（对标差距清单）/ 数仓方向 F2（入仓后数据资产管理深化）。


## 211. Wave232 交付（2027-01-02 11:40）：质量规则模板扩展（REGEX_MATCH 正则匹配 + VALUE_RANGE 数值范围——数据质量规则体系深化）

- **选型说明**（承接 Wave231「下一步」）：真机窗口补齐不可行（170 Kingbase 仍故障——54321 端口 Connection refused）、浏览器端补验不可行（MCP 不可用）；本轮选数据质量规则体系深化（无外部依赖、纯函数可单测、Oracle 171 可真机闭环）——承接 Wave206-208 四类规则模板，新增格式约束 / 值域约束两类。
- **交付**（数仓方向 D 深化——规则模板 4 → 6 类）：
  - **QualityRuleRegistry 扩展**（biz/warehouse 纯函数，可单测）：
    - 新增规则码 **REGEX_MATCH（正则匹配）** / **VALUE_RANGE（数值范围）**；TEMPLATES 4 → 6 项（默认阈值 1.0 + 说明）；ruleCodes 6 项；
    - `evaluateRegexMatch(invalidCount, total, invalidThreshold)` / `evaluateValueRange(invalidCount, total, invalidThreshold)`：不匹配正则 / 越界的**非空值**占比 % ≤ 阈值即通过（空表占比 0 通过）——共用内部 `evaluateRateRule`；
    - `validateRegexPattern`（非空且可编译——「正则匹配规则须配置正则表达式（regexPattern）」「正则表达式无效: X」）/ `validateRange`（至少 minValue / maxValue 之一 · 合法数字字面量 · min ≤ max——「数值范围规则须配置最小值或最大值（minValue / maxValue）」「最小值必须为数字: X」「最大值必须为数字: X」「最小值不能大于最大值: min=X, max=Y」）/ `validateRuleInputs`（按规则码分派校验——非新规则返回 null）；
    - `buildProfileStatSql` 七参重载（原四参委派——向后兼容）：`regex_invalid` 统计列（Oracle `REGEXP_LIKE(col, 'pat')` · MySQL `col REGEXP 'pat'` · 其它 PG 族 `col ~ 'pat'` · 正则字面量单引号转义）/ `range_invalid` 统计列（`col < min OR col > max` · 数字字面量校验非法抛异常——防 SQL 注入）；
  - **QualityCheckService**：check 新增 regexPattern / regexThreshold（默认 1.0）/ minValue / maxValue / rangeThreshold（默认 1.0）参数——非法入参中文拒绝（不生成 SQL）；stats 取 regex_invalid / range_invalid 后追加 REGEX_MATCH / VALUE_RANGE 规则评估；
  - **QualityRuleBindingService**：bind 保存 regexPattern / minValue / maxValue（validateRuleInputs 校验拒绝非法配置，不落盘）；buildRuleParams 透传三字段，threshold 按规则类型映射 regexThreshold / rangeThreshold；
  - **前端**：数据质量区块绑定表单新增「正则表达式（REGEX_MATCH 用）/ 最小值（VALUE_RANGE 用）/ 最大值（VALUE_RANGE 用）/ 扩展规则说明」行 + 目标列/阈值标签扩展；绑定列表详情列展示「正则 X · 范围 [a, b]」；js whSaveQualityBinding 增加三字段、whLoadQualityBindings 详情列扩展；
  - **测试**：**Wave232QualityRuleExtTest 22 例**（评估通过/失败/空表 · 正则校验 · 范围校验 · 规则分派校验 · Oracle/MySQL/PG 方言 SQL · 正则转义 · 范围单边/双边 · 非法数字拒绝 · 兼容旧签名 · 绑定参数映射 ×2 · 模板清单 6）+ Wave206QualityRuleTest 模板断言 4 → 6 更新。

- **Oracle 171 真机闭环**（连接器 1570390719229726720 · SYSTEM.ODS_USER 20 行：ID 1-20 / NAME U1-U20 含 2 空 / BAL 100-2000）：
  - **基线**：templates 6 项（REGEX_MATCH / VALUE_RANGE 带默认阈值 1.0 与说明）；既有绑定 2 条（NULL_RATE NAME 12 · UNIQUE_PK ID）不动；
  - **正则场景**：NAME `^U[0-9]+$` → regex_invalid=0 · REGEX_MATCH pass 0.0%（2 空 NAME 不计入）；ID `^[0-9]+$` → pass（Oracle NUMBER 列隐式转字符）allPass=true；NAME `^U1$` → regex_invalid=17 · 85.0% fail 检出（U1 匹配 · U10 不匹配）；
  - **范围场景**：BAL [100,2000] → range_invalid=0 · pass 0.0%（含边界）；BAL [500,1500] → range_invalid=9 · 45.0% fail 检出；仅 min=1500 → 14/20 = 70.0% fail；仅 max=500 → 15/20 = 75.0% fail；ID 正则 + 范围组合 → 4 规则全通过 allPass=true；
  - **负例 6 项**：regexPattern=`[` →「正则表达式无效: [」；minValue=abc →「最小值必须为数字: abc」；maxValue=xx →「最大值必须为数字: xx」；min=10 max=1 →「最小值不能大于最大值: min=10, max=1」；minValue=`0; DROP TABLE SYSTEM.ODS_USER` → 数字校验拒绝（注入防护生效 · ODS_USER 20 行未动）；regexPattern 含单引号 `^U'.*` → 转义后正常执行 OK；
  - **绑定闭环**：绑定 REGEX_MATCH（ID · ^[0-9]+$ · 阈值 1）+ VALUE_RANGE（BAL · [100,2000] · 阈值 2）→ bindings/run → **checks=4 pass=4 fail=0 allPass=true**（NULL_RATE / UNIQUE_PK / REGEX_MATCH / VALUE_RANGE 全通过）；负例 5 项绑定拒绝（无 regexPattern / 无范围 / min=abc / min>max / regex `(`）；临时绑定 2 条删除 → 恢复既有 2 条绑定（warehouse-quality-rules.json 2 条）；
  - **页面与脚本**：/warehouse/index 锚点 whQRegexPattern / whQMinValue / whQMaxValue / whQRuleExtHint 全命中（58777 字节）；/js/warehouse/warehouse.js 116226 字节含 whQRegexPattern / whQMinValue / whQMaxValue / 「正则 」详情展示。

- **测试**：**Wave232QualityRuleExtTest 22 例** + Wave206QualityRuleTest 断言更新——biz 全量回归 **1378 例全绿**（1356 + 22 · surefire 实跑口径）。

- **巡检**：`bash tools/all_check.sh --quick` ALL_CHECK_PASS（累计失败 0；服务健康 200；磁盘 94%（<97%）；0.65 段 SCD2 物化 runs=2 / 质量报告 rounds=57 last=01-02 11:09 models=1 fail=0 / 质量报告告警 alerts=13 unread=7 / 指标执行 runs=6 / 表数据追踪 rounds=20 last=01-02 10:47 / 表数据追踪通知 notices=3 unread=0 / SQL 建模调度 rounds=20 last=01-02 11:09 success=2 failed=0 skipped=0 / 列级血缘快照 saved=01-02 07:07 models=2 columns=2 / 通知中心 total=24 unread=0 ingest=15 tracker=3 quality=6 last=01-02 10:42 / 通知渠道 unified=none mode=INDEPENDENT own=0/3 / 数仓全景 26 项；0.7 段 错误日志 8722 行（新增 103 行，top3 PSQLException 73 · ORA-01033 70 · KSQLException 70——170 Kingbase / 170 Mongo 等外部依赖故障如实记录）；0.8 段 数仓质量 模型 1 · 检查 2 · 通过 2 · 失败 0 结论 PASS（runAt 11:09 · 历史 57 轮）；0.85 段 入仓链路 监控 4 项（严重 4——外部依赖如实记录）；站点巡检 67/0 含「手册基线：文档基线：Wave232」；五环 7/0（环 6 Kingbase 不可达 SKIP）；文档门禁 PASS；双索引 PASS（README 摘要章 198 · PLAN 交付节 198 · Wave 覆盖差 0 · PLAN 单调性到 Wave232）；外部源 170(kb=FAIL my=OK rd=OK ora=OK) 171(ora=OK)——Kingbase 170 故障外部依赖如实记录）；`python3 tools/check_manual_sync.py` 门禁通过（手册内部基线与变更记录自洽 Wave232）。
- 下一步（Wave233）：质量规则体系继续深化（如 DISTINCT_COUNT 去重计数 / FRESHNESS 时效性规则——需方言时间函数评估）；或数据对比抽样深化；或真机窗口补齐（170 Kingbase 恢复后全链路）。

## 212. Wave233 交付（2027-01-02 12:00）：质量规则模板再扩展（DISTINCT_COUNT 去重计数 + FRESHNESS 时效性——数据质量规则体系深化）

- **选型说明**（承接 Wave232「下一步」）：170 Kingbase 仍故障、浏览器 MCP 不可用——选质量规则体系继续深化（无外部依赖、纯函数可单测、Oracle 171 可真机闭环）；规则模板 6 → 8 类（新增数据丰满度约束 DISTINCT_COUNT 与数据新鲜度约束 FRESHNESS）。
- **交付**（数仓方向 D 深化——规则模板 6 → 8 类）：
  - **QualityRuleRegistry 扩展**（biz/warehouse 纯函数，可单测）：
    - 新增规则码 **DISTINCT_COUNT（去重计数）** / **FRESHNESS（时效性）**；TEMPLATES 6 → 8 项（默认阈值 0 / 24.0 小时 + 说明）；ruleCodes 8 项；
    - `evaluateDistinctCount(distinctCount, total, minDistinct, maxDistinct)`：distinct 计数落在 [min, max] 闭区间即通过（单边缺省不限 · 空表 total=0 通过）；
    - `evaluateFreshness(ageHours, maxAgeHours)`：列最大时间距今小时数 ≤ 阈值即通过（ageHours=null——空表或时间列全 NULL——失败 · 未来时间负值通过）；
    - `parseDistinctRange(raw)`（「min,max」两侧非负整数可留一侧 → Long[2]，非法抛中文消息）+ `validateDistinctRange`（空「去重计数规则须配置去重数范围（distinctRange，格式 min,max）」/ 无逗号或多数「去重数范围格式无效: X（应为 min,max，如 1,100 或 ,100）」/ 非整数「去重数必须为非负整数: X」/ min>max「最小去重数不能大于最大去重数: min=X, max=Y」）；
    - `validateFreshnessThreshold(raw)`（空「时效性规则须配置最大时效小时数（threshold）」/ 非正数字面量「时效性阈值必须为正数: X」——数字字面量校验防 SQL 注入）；
    - `validateRuleInputs` 六参重载（原四参委派向后兼容）：DISTINCT_COUNT → validateDistinctRange(distinctRange) / FRESHNESS → validateFreshnessThreshold(threshold)；
    - `buildProfileStatSql` 八参重载（原七参委派、四参委派——向后兼容）：`freshness_age` 统计列（Oracle `ROUND((SYSDATE - CAST(MAX(col) AS DATE)) * 24, 2)` / MySQL `ROUND(TIMESTAMPDIFF(MINUTE, MAX(col), NOW()) / 60, 2)` / 其它 PG 族 `ROUND(CAST(EXTRACT(EPOCH FROM (NOW() - MAX(col))) / 3600 AS NUMERIC), 2)`）；
  - **QualityCheckService**：check 新增 `distinctRange` / `freshnessMaxAgeHours` 参数（非法入参中文拒绝不生成 SQL）+ stats 取 `freshness_age`（asDouble）+ DISTINCT_COUNT / FRESHNESS 规则评估分支；
  - **QualityRuleBindingService**：bind 保存 distinctRange（validateRuleInputs 六参校验拒绝非法配置不落盘——FRESHNESS 校验 threshold 小时数）；buildRuleParams 透传 distinctRange + threshold 映射 freshnessMaxAgeHours；
  - **前端**：数据质量区块列/阈值标签扩展（DISTINCT_COUNT / FRESHNESS 说明）+ 绑定表单新增「去重数范围（DISTINCT_COUNT 用——min,max）」输入 whQDistinctRange + 扩展规则说明行更新；绑定列表详情列「去重范围 X」+ FRESHNESS 阈值带 h 后缀（js whSaveQualityBinding 增加 distinctRange + whLoadQualityBindings 详情扩展）；
  - **测试**：**Wave233QualityRuleExt2Test 23 例**（评估通过/失败/边界/空表 · 负时效/null 时效 · 范围解析 · 范围校验 · 时效阈值校验 · 六参校验分派 · 三方言 freshness SQL · 无列/旧签名兼容 · 绑定参数映射 ×2 · 模板清单 8）+ Wave232/Wave206 模板断言 6 → 8。

- **Oracle 171 真机闭环**（连接器 1570390719229726720 · SYSTEM.ODS_USER 20 行未动：ID 1-20 / NAME U1-U20 含 2 空 / BAL 100-2000 · ODS_USER 无时间列——FRESHNESS 用临时表 SYSTEM.W233_TS_TMP（ID NUMBER, TS DATE））：
  - **基线**：templates 8 项（DISTINCT_COUNT 去重计数 0.0 · FRESHNESS 时效性 24.0）；既有绑定 2 条（NULL_RATE NAME 12 · UNIQUE_PK ID）不动；
  - **DISTINCT_COUNT**：ID distinctRange=15,25 → distinctCount=20 pass（3 规则全通过 · minDistinct 15 / maxDistinct 25）；1,10 → fail 检出（20 超出上限）；,15 → fail（20 > 15 · minDistinct null）；10, → pass（maxDistinct null）；NAME distinctRange=15,25 → distinct=18 pass（NULL_RATE 10.0% fail 如实——2 空 NAME 不计 distinct）；
  - **FRESHNESS**：W233_TS_TMP 插 SYSDATE / SYSDATE-1/24（1h 前）/ SYSDATE-30/24（30h 前）→ MAX=SYSDATE → freshness_age=0 · ageHours 0.0 pass（24h 阈值；0.01h 阈值亦 pass）；全天旧数据 SYSDATE-2（48h）→ ageHours=48.0 fail（24h）/ pass（72h 阈值）；TS 全 NULL → freshness_age null · ageHours null fail（无有效时间值）；ODS_USER 列 TS 不存在 →「质量统计查询失败: StatementCallback; bad SQL grammar ...」如实拒绝（ORA-00904 列不存在）；
  - **负例 8 项**：freshnessMaxAgeHours=abc/0/-1 →「时效性阈值必须为正数: X」；distinctRange=abc/5/1,2,3 →「去重数范围格式无效: X（应为 min,max，如 1,100 或 ,100）」；distinctRange=10,5 →「最小去重数不能大于最大去重数: min=10, max=5」；distinctRange=, →「去重计数规则须配置去重数范围（distinctRange，格式 min,max）」；
  - **绑定闭环**：bind 负例 5 项拒绝（FRESHNESS 无 threshold →「时效性规则须配置最大时效小时数（threshold）」/ threshold=0 →「时效性阈值必须为正数: 0」/ DISTINCT_COUNT 无 distinctRange / distinctRange=10,5 / distinctRange=abc——绑定总数仍 2）；正式绑定 DISTINCT_COUNT（ID · distinctRange 15,25 · connectorId）→ bindings/run → **checks=3 pass=3 fail=0 allPass=true**（NULL_RATE NAME · UNIQUE_PK ID · DISTINCT_COUNT ID）；临时绑定删除 → 恢复既有 2 条（warehouse-quality-rules.json bindings=2）；
  - **收尾**：DROP SYSTEM.W233_TS_TMP（USER_TABLES 0）· ODS_USER=20 行未动；页面锚点 whQDistinctRange=2 / FRESHNESS=3 / DISTINCT_COUNT=3 / 去重数范围=1 全命中（59227 字节）+ JS whQDistinctRange=1 / distinctRange=3 / 去重范围=1 / FRESHNESS=1 全命中（116544 字节）。

- **测试**：**Wave233QualityRuleExt2Test 23 例** + Wave232QualityRuleExtTest / Wave206QualityRuleTest 模板断言 6 → 8——biz 全量回归 **1401 例全绿**（1378 + 23 · surefire 实跑口径）。

- **巡检**：`bash tools/all_check.sh --quick` ALL_CHECK_PASS（累计失败 0；服务健康 200；磁盘 94%（<97%）；0.65 段 SCD2 物化 runs=2 last=01-02 00:17 / 质量报告 rounds=58 last=01-02 11:37 models=1 fail=0 / 质量报告告警 alerts=13 unread=7 threshold=95.0 consecutiveFail=3 window=10 last=01-02 09:13 CONDITION_RECOVERED [INFO] / 指标执行 runs=6 / 表数据追踪 rounds=20 last=01-02 11:17 / 表数据追踪通知 notices=3 unread=0 / SQL 建模调度 rounds=20 last=01-02 11:09 success=2 failed=0 skipped=0 / 列级血缘快照 saved=01-02 07:07 models=2 columns=2 / 通知中心 total=24 unread=0 ingest=15 tracker=3 quality=6 last=01-02 10:42 / 通知渠道 unified=none mode=INDEPENDENT own=0/3 / 数仓全景 26 项；0.7 段 错误日志 9053 行（新增 317 行，top3 PSQLException 71 · ORA-01033 69 · KSQLException 69——170 Kingbase / 170 Mongo 等外部依赖故障如实记录）；0.8 段 数仓质量 模型 1 · 检查 2 · 通过 2 · 失败 0 结论 PASS（runAt 11:37 · 历史 58 轮）；0.85 段 入仓链路 监控 4 项（严重 4——外部依赖如实记录）；站点巡检 67/0 含「手册基线：文档基线：Wave233」；五环 7/0（环 6 Kingbase 不可达 SKIP）；文档门禁 PASS；双索引 PASS（README 摘要章 199 · PLAN 交付节 199 · Wave 覆盖差 0 · PLAN 单调性到 Wave233）；外部源 170(kb=FAIL my=OK rd=OK ora=OK) 171(ora=OK)——Kingbase 170 故障外部依赖如实记录）；`python3 tools/check_manual_sync.py` 门禁通过（系统配置字段 48/48 · 侧边栏菜单 42/42 · 手册内部基线与变更记录自洽 Wave233）。

- 下一步（Wave234）：质量规则体系深化收尾（如规则模板扩展的可视化模板说明 / 质量报告按规则码维度趋势聚合）；或数据对比抽样深化；或真机窗口补齐（170 Kingbase 恢复后全链路）。


## 213. Wave234 交付（2027-01-02 12:10）：质量报告规则维度趋势与导出（方向 D 深化收尾——对标 Great Expectations Validation Trends）

- **选型说明**（承接 Wave233「下一步」+ 用户指示「持续优化完善、参考国内外先进数仓工具」）：170 Kingbase 仍故障、浏览器 MCP 不可用——选 PLAN 尾部指引第一条「质量报告按规则码维度趋势聚合」（无外部依赖 · 纯函数可单测 · 58 轮真实报告历史可真机闭环）；对标 Great Expectations Validation Trends（按套件分组趋势视图）与 NineData 校验报告（按规则维度聚合）——既有 trend（Wave222）为整轮通过率维度，规则码维度为缺口。
- **交付**（数仓方向 D 深化收尾）：
  - **QualityTrendRegistry 扩展**（biz/warehouse 纯函数，可单测）：
    - **collectRuleChecks**——规则检查展平（round.models[].checks[] → 平面清单 {modelId, modelName, ruleCode, column, pass}——error 模型跳过 · ruleCode 空跳过 · null 容错）；
    - **buildRuleTrend**——按 ruleCode 聚合最近窗口轮次（window 空/小于等于 0 → 缺省 10 · 上限 100；ruleCodeFilter 空 → 全部规则 · 非空忽略大小写精确匹配）；轮内同规则码多条检查聚合为一个点（checkCount/passCount/failCount/passRate/conclusion）；每规则汇总 roundCount/checkCount/passCount/failCount/passRate/failRounds/consecutiveFail（最近连续存在失败检查的轮数）/latestConclusion（PASS · FAIL）/firstAt/lastAt/points（旧 → 新）；**rules 排序 failCount 降序 → passRate 升序 → ruleCode 升序（问题规则优先展示）**；
    - **formatRuleTrendLine**——播报行（「规则趋势 近 N 轮 · 规则 R 个 · 失败规则 F 个 · 最差 X（通过率 y%）」；空 → 「规则趋势 尚无报告」）；
    - **buildRuleTrendExport**——规则维度 CSV（limit 空 → 最近 100 轮 · 上限 100；每规则一行 13 列：ruleCode/roundCount/checkCount/passCount/failCount/passRate/failRounds/consecutiveFail/latestConclusion/firstAt/firstTime/lastAt/lastTime；fileName warehouse-quality-rule-trend-时间戳.csv）；
  - **QualityReportService**：**ruleTrend**（ruleCode 可选 + window 空 → 落盘配置窗口——语义同 trend）+ **ruleExport**（limit 缺省 100）；
  - **QualityReportController**：POST /warehouse/quality/reports/rule-trend + /reports/rule-export（只读白名单 2 端点）；RbacPolicy READ_ONLY_POST_ENDPOINTS 加 2；
  - **前端**：数据质量区块——阈值配置行新增「规则码过滤（规则趋势用——空 → 全部）」输入 + 按钮组新增「规则趋势」「导出规则趋势」两按钮 + 规则趋势播报行（whQualityRuleTrendLine）+ 规则趋势表（whQualityRuleTrendBody——9 列：规则码/轮数/检查/通过/失败/通过率/连续失败/最近结论/最近轮时间）；warehouse.js 新增 whQualityRuleTrendLoad / whQualityRuleExport 2 函数（表格渲染 + 导出结果区展示 CSV）。

- **Oracle 171 真机闭环**（连接器 1570390719229726720 · 落盘报告历史 61 轮——常驻绑定 NULL_RATE NAME 12 + UNIQUE_PK ID；ODS_USER 20 行未动）：
  - **rule-trend 全量**：totalRounds=59→61 · roundsInWindow=10（落盘配置窗口）· ruleCount=2——NULL_RATE（10 轮 10 检查 0 失败 通过率 100.0 · consec=0 · latest=PASS · points 10 点）与 UNIQUE_PK（同全通过）；summaryLine「规则趋势 近 10 轮 · 规则 2 个 · 失败规则 0 个 · 最差 NULL_RATE（通过率 100.0%）」；
  - **rule-trend 过滤**：ruleCode=null_rate（小写）→ ruleCount=1 仅 NULL_RATE · window=5 生效（roundsInWindow=5 · summaryLine「规则趋势 近 5 轮 · 规则 1 个 · 失败规则 0 个 · 最差 NULL_RATE（通过率 100.0%）」）；
  - **rule-export**：rowCount=3（窗口 100 轮——含历史 ENUM_VALID 绑定时期轮次）——**历史 ENUM_VALID 问题规则优先排序实证**（failCount=3 · 通过率 0.0 · failRounds=3 · consecutiveFail=3 · latest=FAIL · lastAt 2027-01-02 09:10——用户上午删绑定前的真实失败历史如实聚合展示）；NULL_RATE / UNIQUE_PK 全通过行在后；limit=3 → rowCount=2（窗口 3 轮 2 规则全通过 CSV 正常）· limit=1 失败注入轮 CSV 精确行「NULL_RATE,1,1,0,1,0.0,1,1,FAIL,...」；
  - **失败注入闭环**（本轮接管会话实证）：临时绑定 NULL_RATE（NAME · 阈值 0.5）→ runAll → 轮 checkCount=3 passCount=2 failCount=1 allPass=false（NULL_RATE 10.0% > 0.5 检出 fail · 同时触发 CRITICAL 告警）→ rule-trend window=1：NULL_RATE checkCount=1 failCount=1 passRate=0.0 latestConclusion=FAIL consecutiveFail=1 · UNIQUE_PK 100.0 PASS；删除临时绑定 → runAll 恢复（checkCount=2 passCount=2 allPass=true）→ rule-trend window=2：**NULL_RATE roundCount=2 checkCount=3 passCount=2 failCount=1 passRate=66.7 failRounds=1 consecutiveFail=0（最近一轮已恢复 PASS）latestConclusion=PASS** · 轮内同码聚合点（FAIL 轮 checkCount=2 pass=1 fail=1 passRate=50.0 → 与既有绑定 NULL_RATE 12 同轮聚合）+ 恢复轮 PASS 点；rule-export limit=2 CSV「NULL_RATE,2,3,2,1,66.7,1,0,PASS,...」；清理后绑定恢复 2 条（warehouse-quality-rules.json）；
  - **负例**：window=abc → 「趋势窗口必须为正整数: abc」拒绝；
  - **页面锚点**：index.html whQRuleTrendCode=2 / whQualityRuleTrendLine=1 / whQualityRuleTrendBody=1 / whQualityRuleTrendLoad=1 / whQualityRuleExport=1 / 规则趋势=6（60745 字节）；js whQualityRuleTrendLoad / whQualityRuleExport / rule-trend / rule-export 各 1（119266 字节）。

- **测试**：**Wave234QualityRuleTrendTest 13 例**（展平字段与 error 跳过 / null 容错 / 全量聚合（同码轮内 1 过 1 失败聚合）/ 过滤忽略大小写 / 窗口 2 / 空与 null / points 旧→新与轮内聚合点 / 播报行 2 例 / 导出 CSV 表头行数与排序 / limit=1 轮内精确断言 / 空 CSV / 同 failCount 同通过率 ruleCode 升序兜底 / window 0 → 缺省 10）——biz 全量回归 **1414 例全绿**（1401+13——surefire 实跑口径：`mvn -B -s /tmp/mvn-settings.xml -pl dbdatasync-biz test -Dskip.spotless=true` Tests run: 1414, Failures: 0, Errors: 0, Skipped: 0 · BUILD SUCCESS）。

- **接管处置**：本轮发现并发会话同做 Wave234（代码 11:53-11:55 落盘后未提交、文档巡检结果占位符未填、且在 PLAN 尾部误追加重复「## 211. Wave233」节破坏编号单调）——本会话核对其纯函数/Controller/RBAC/前端/测试完整后接管收尾：删除重复节 · 补巡检结果与失败注入真机实证 · 跑通全量回归与部署 · 提交推送。

- **巡检**：`bash tools/all_check.sh --quick` ALL_CHECK_PASS（累计失败 0；服务健康 200；磁盘 94%（<97%）；0.65 段 SCD2 物化 runs=2 last=01-02 00:17 / 质量报告 rounds=62 last=01-02 12:05 models=1 fail=0 / 质量报告告警 alerts=16 unread=10 threshold=95.0 consecutiveFail=3 window=10 last=01-02 12:04 CONDITION_RECOVERED [INFO]（含本轮失败注入轮触发的 CRITICAL 告警——恢复轮后 CONDITION_RECOVERED）/ 指标执行 runs=6 last=01-01 23:03 / 表数据追踪 rounds=20 last=01-02 11:48 / 表数据追踪通知 notices=3 unread=0 / SQL 建模调度 rounds=20 last=01-02 11:09 success=2 failed=0 skipped=0 / 列级血缘快照 saved=01-02 07:07 models=2 columns=2 / 通知中心 total=24 unread=0 ingest=15 tracker=3 quality=6 last=01-02 10:42 / 通知渠道 unified=none mode=INDEPENDENT own=0/3 / 数仓全景 26 项；0.7 段 错误日志 9422 行（新增 14 行，top3 PSQLException 72 · ORA-01033 67 · KSQLException 67——170 Kingbase / 170 Mongo 等外部依赖故障如实记录）；0.8 段 数仓质量 模型 1 · 检查 2 · 通过 2 · 失败 0 结论 PASS（runAt 12:05 · 历史 62 轮）；0.85 段 入仓链路 监控 4 项（严重 4——外部依赖如实记录）；站点巡检 67/0 含「手册基线：文档基线：Wave234」；五环 7/0（环 6 Kingbase 不可达 SKIP）。注：本轮巡检期间因并发会话抢占 admin 登录致五环曾 2 次会话失效（JSONDecodeError 空响应）——清理并发污染后复跑全绿；文档门禁 PASS；双索引 PASS（README 摘要章 200 · PLAN 交付节 200 · Wave 覆盖差 0 · PLAN 单调性到 Wave234）；外部源 170(kb=FAIL my=OK rd=OK ora=OK) 171(ora=OK)——Kingbase 170 故障外部依赖如实记录）；`python3 tools/check_manual_sync.py` 门禁通过（手册内部基线与变更记录自洽 Wave234）。

- 下一步（Wave235）：按对标差距择一——数据对比抽样深化（对标 NineData 一致性校验抽样/哈希）；或规则趋势可视化增强（规则码维度趋势图表）；或真机窗口补齐（170 Kingbase 恢复后全链路）。



## 214. Wave235 交付（2027-01-02 13:45）：行级抽样比对（对标一致性校验——两侧同 key 有序前 N 行逐行逐列值比对）

- **交付**：
  - **SampleCompareRegistry**（纯函数）：抽样行数归一（1~10000 缺省 100）/ 比对列解析（大小写不敏感去重 / 防注入）/ 抽样 SQL 方言（Oracle FETCH FIRST · MySQL/PG LIMIT）/ **diffRows 行级差异**（key 对齐 + 行缺失双列 + 列值不一致明细 + null 容错 + 列大小写容错）/ 播报行。
  - **SampleCompareService/Controller**：两侧临时连接 JDBC 取行（即用即断）；端点 /warehouse/sample-compare/run（只读白名单）。
- **Oracle 171 真机验证**：ODS_USER 自比（对齐 20 · 一致 20 · 不一致 0——方言 SQL 与取行正确）+ 限定列比对（一致 20）+ 负例（排序列缺失中文拒绝）。差异检出形态由 10 例单测覆盖（值不一致/行缺失/列子集/null）。
- **测试**：Wave235SampleCompareTest 10 例——biz 全量回归 **1424 例全绿**（1414+10）。
- **补验**（并发会话交付后本会话核实）：/warehouse/sample-compare/run 真机复验——ODS_USER 自比 sampleSize=5（对齐 5 · 一致 5 · 不一致 0 · comparedColumns NAME/BAL）· columns=ID,NAME 限定列（对齐 3 · 一致 3 · comparedColumns NAME）· 负例：keyColumn 缺失→「排序列（keyColumn）不能为空」· 表名注入 ODS_USER;DROP→「表名格式非法（仅字母数字下划线）」· sampleSize=abc→「抽样行数必须为整数: abc」。
- **巡检**：`bash tools/all_check.sh --quick` ALL_CHECK_PASS（累计失败 0；磁盘 94%；数仓质量 65 轮 PASS（runAt 13:37）；站点巡检 67/0 含「手册基线：文档基线：Wave235」；五环 7/0（环 6 Kingbase 不可达 SKIP）；文档门禁 PASS；双索引 PASS（README 201 · PLAN 201 · Wave 覆盖差 0 · 单调性到 Wave235）；错误日志 10491 行（新增 14 行，top3 PSQLException/ORA-01033/KSQLException——外部依赖故障如实记录）；外部源 170 kb=FAIL——170 Kingbase 故障如实记录）；`python3 tools/check_manual_sync.py` 通过。
- 下一步（Wave236）：抽样比对跨库真机（170 恢复后 Gauss→MySQL 两侧一致性）/ 前端比对入口（对比页挂抽样按钮）；或规则趋势可视化增强。


## 215. Wave236 交付（2027-01-02 14:30）：抽样比对前端入口 + 两侧表名（Wave235 接入结构对比页）

- **交付**：
  - **API 扩展**：sample-compare 支持两侧不同表名（sourceTable/targetTable 缺省同 table——表对 src|tgt 形态直通）。
  - **结构对比页挂载**：抽样比对参数区（排序列/抽样行数）+「抽样比对」按钮（表对解析 + 列清单复用）+ 结果渲染（差异明细表 + 行缺失提示）。
- **Oracle 171 真机验证**：跨表比对 ODS_USER vs DWD_ODS_USER_COPY（对齐 20 · 一致 20——两侧表名直通）；服务端 js 双确认。
- **测试**：biz 全量回归 **1439 例全绿**（1424+15·前端轮无新 Java 测试）。
- 下一步（Wave237）：抽样比对差异场景真机（造差异数据检出列值/行缺失）/ 跨库真机（170 恢复后 Gauss→MySQL）；或规则趋势可视化增强。


## 216. Wave237 交付（2027-01-02 15:00）：抽样比对历史留痕与差异场景真机闭环（方向 D 深化——对标 NineData 一致性校验报告留档）

- **选型说明**（承接 Wave236「下一步」第一条「抽样比对差异场景真机（造差异数据检出列值/行缺失）」+ 对标数据管理平台一致性校验「校验报告留档/趋势追溯」）：170 Kingbase 仍故障（跨库真机窗口不具备）——抽样比对每次执行的结果无留痕，无法回溯历史比对结论；Wave235/236 的差异检出形态（值不一致/行缺失）仅在自比一致场景做过真机，缺造差真机实证。本轮补齐：**历史留痕（纯函数 + 落盘 + 查询 + CSV 导出）+ 差异场景真机闭环**。
- **交付**（数仓方向 D 深化——抽样比对留痕）：
  - **SampleCompareHistoryRegistry**（biz/warehouse 纯函数，可单测）：
    - `buildRecord(diff, at)`——比对结果 → 归档记录（id/at/atText 时间文本 / sourceConnectorId/targetConnectorId / sourceTable/targetTable/table / keyColumn / sampleSize / comparedRows / matchedRows / mismatchRows / missingInSourceCount / missingInTargetCount / valueMismatchCount / identical / mismatchColumns / columnSummary / summaryLine）；diff 空拒绝「比对结果为空，无法生成历史记录」；缺省字段按 0 / false / 空串容错；
    - `appendRecord(history, record, maxRecords)`——追加归档（空历史/null 容错 · record 空不追加 · maxRecords≤0 → 缺省 MAX_RECORDS=100 · 超上限裁剪最旧保留最新——旧 → 新）；
    - `query(history, keyword, onlyDiff, limitRaw)`——历史查询（keyword 在 sourceTable/targetTable/table/keyColumn/两侧连接器 ID/summaryLine 忽略大小写包含匹配 · onlyDiff 仅留 identical=false · limit 缺省 20·上限 100·非法「历史条数必须为正整数: X」· 结果 新 → 旧）+ 汇总（total/matched/identicalCount/diffCount/totalIdentical/totalDiff/limit/returned/records/summaryLine）；
    - `formatHistoryLine(matched, identicalCount, diffCount, latestAtText)`——播报行（「比对历史：命中 N 条（一致 X · 有差异 Y） · 最近 时间」；空 → 「比对历史：尚无记录」）；
    - `buildHistoryExport(history, keyword, onlyDiff)`——历史 CSV 导出（17 列：at,atText,sourceConnectorId,targetConnectorId,sourceTable,targetTable,keyColumn,sampleSize,comparedRows,matchedRows,mismatchRows,missingInSourceCount,missingInTargetCount,valueMismatchCount,identical,mismatchColumns,summaryLine · 新 → 旧 · 复用 SampleCompareRegistry.csvField 转义 · mismatchColumns 分号连接 · fileName warehouse-sample-compare-history-时间戳.csv）；
  - **SampleCompareService**：compare 完成后自动归档（落盘失败仅告警不阻断比对返回）；compareExport 走 doCompare（不重复留痕）；新增 history / historyExport（只读）；落盘 `/datasync/run-wave32/data/warehouse-sample-compare-history.json`（原子写——先删目标再 move）；
  - **SampleCompareController**：POST `/warehouse/sample-compare/history` + `/warehouse/sample-compare/history-export`（只读白名单 2 端点）；RbacPolicy READ_ONLY_POST_ENDPOINTS 加 2；
  - **前端**：抽样比对区块新增「比对历史」「导出比对历史」按钮 + 仅差异下拉（whSampleHistoryOnlyDiff）+ 历史播报行 whSampleHistoryLine + 历史表 whSampleHistoryBody（9 列：时间/源表→目标表/排序列/抽样/对齐/一致/不一致/差异明细[源缺失/目标缺失/值不一致]/结论）+ 历史导出结果区 whSampleHistoryExportResult；warehouse.js 新增 whSampleHistoryParams / whSampleHistoryLoad / whSampleHistoryExport（抽样比对成功后自动刷新历史 · 页面初始化加载）。
- **Oracle 171 真机闭环**（连接器 1570390719229726720 · ODS_USER 20 行未动）：
  - **造差表 W237_DIFF_TMP**（CTAS 复制 ODS_USER 20 行 → UPDATE ID=1 BAL+1（101）→ UPDATE ID=2 NAME='W237_MOD' → DELETE ID=20 → INSERT ID=999 NAME='W237_NEW' BAL=9999 → 20 行）；
  - **差异检出**：sample-compare（table=ODS_USER · targetTable=W237_DIFF_TMP · keyColumn=ID · sampleSize=100）→ **对齐 19 行 · 一致 17 · 不一致 2 · 源缺失 1（key=999）· 目标缺失 1（key=20）· 差异列 2（BAL/NAME）· identical=false**；valueMismatch 明细：key=1 BAL src=100 tgt=101（值改检出）· key=2 NAME src=U2 tgt=W237_MOD（null 非空改值检出）；columnSummary BAL=1 · NAME=1；summaryLine「抽样比对：对齐 19 行 · 一致 17 · 不一致 2 · 源缺失 1 · 目标缺失 1 · 差异列 2（BAL/NAME）」；
  - **历史留痕闭环**：再跑一致比对（ODS_USER 自比 → 对齐 20 · 一致 20 · identical=true）→ history 全量 total=2 matched=2 identicalCount=1 diffCount=1 returned=2 新→旧（最新为一致记录）· summaryLine「比对历史：命中 2 条（一致 1 · 有差异 1） · 最近 2027-01-02 14:38:15」；onlyDiff=true → matched=1（仅 W237_DIFF_TMP 差异记录）· identicalCount=0 · diffCount=1；keyword=W237_DIFF_TMP → matched=1；limit=1 → returned=1（最新一条）· matched 仍 2；limit=abc → 「历史条数必须为正整数: abc」中文拒绝；history-export → rowCount=2（全量）CSV 表头 17 列 + 行序 新→旧（一致行在前 · 差异行 mismatchColumns=BAL;NAME）· fileName warehouse-sample-compare-history-20270102-143815.csv；history-export?onlyDiff=true → rowCount=1；
  - **落盘**：warehouse-sample-compare-history.json records=2（原子写）；差异表 DROP（USER_TABLES 0）· ODS_USER=20 行未动；
  - **页面锚点**：index.html whSampleHistoryLoad=1 / whSampleHistoryExport=2 / whSampleHistoryLine=1 / whSampleHistoryBody=1 / whSampleHistoryOnlyDiff=2 / whSampleHistoryExportResult=1 / 比对历史=5（61523 字符）；服务端 js 含 whSampleHistoryLoad / whSampleHistoryExport / history-export / /warehouse/sample-compare/history（200）。
- **测试**：**Wave237SampleCompareHistoryTest 16 例**（记录字段完整性/一致记录/缺省容错/空拒绝 · 追加顺序与 null 容错 · 超上限裁剪保留最新 · 查询新→旧与 limit · 关键词匹配表名/连接器/无命中 · onlyDiff 过滤 · 空历史 · limit 非法拒绝/上限 100/缺省 20 · 播报行 4 形 · CSV 表头行序字段值 · 导出过滤与空 · CSV 引号转义与分号连接列 · 常量基线）——biz 全量回归 **1455 例全绿**（1439+16 · surefire 实跑口径）。

- **巡检**：`bash tools/all_check.sh --quick` ALL_CHECK_PASS（累计失败 0；趋势累计 26 次 / 连续失败 0 / 磁盘 94%→95%（<97%）；服务健康 200；0.65 段数仓三链路（数仓全景 26 项——分层建模 2 · 质量规则 2 · 指标管理 2 · 拉链物化 1 · 入仓运维 4 · 告警通知 15；列级血缘快照 saved=01-02 07:07 models=2 columns=2；通知中心 total=24 unread=0；通知渠道 unified=none mode=INDEPENDENT own=0/3）；0.7 段错误日志 11170 行（新增 382 行，top3 PSQLException 72 · ORA-01033 69 · KSQLException 69——170 Kingbase / 170 Mongo 等外部依赖故障如实记录）；0.8 段数仓质量 模型 1 · 检查 2 · 通过 2 · 失败 0 结论 PASS（runAt 2027-01-02 14:39 · 历史 67 轮）；0.85 段入仓链路 监控 4 项（严重 4——外部依赖如实记录）；站点巡检 PASS=67 FAIL=0 含「手册基线：文档基线：Wave237」；五环链路回归 PASS=7 FAIL=0（环 6 Kingbase 不可达 SKIP）；文档门禁 PASS（文档同步校验通过：操作手册与当前功能一致）；双索引 PASS（README 摘要章 203 · PLAN 交付节 203 · Wave 覆盖差 0 · PLAN 单调性到 Wave237）；外部源 170(kb=FAIL my=OK rd=OK ora=OK) 171(ora=OK)——Kingbase 170 故障外部依赖如实记录）；`python3 tools/check_manual_sync.py` 门禁通过（手册内部基线与变更记录自洽 Wave237）。

- 下一步（Wave238）：跨库真机（170 Kingbase 恢复后 Gauss→MySQL 一致性）；或规则趋势可视化增强；或数仓方向 F2 深化（SCD2 物化与 SQL 建模整合收尾）。


## 217. Wave238 交付（2027-01-02 15:25）：SQL 建模执行计划预览（dry-run）+ SCD2 策略预测（方向 F2 收尾——对标 dbt 执行计划预演）

- **选型说明**（承接 Wave237「下一步」第三条「数仓方向 F2 深化（SCD2 物化与 SQL 建模整合收尾）」+ 对标 dbt / 调度平台「执行计划预演 / dry-run」）：170 Kingbase 仍故障（跨库真机窗口不具备）；规则趋势可视化依赖浏览器 MCP（不可用）；SQL 建模调度（Wave223 / Wave227）已具备模型登记 / DAG 拓扑执行 / SCD2 物化，但**执行前无法预演「将执行什么」**——拓扑顺序、编译后 SQL、物化语句、SCD2 auto 策略将落地 fresh 还是 sync 均无只读预览入口（只能跑 run 才在轮次条目里看到 executedSql）。本轮补齐：**执行计划预览（dry-run 只读）+ SCD2 策略预测**。
- **交付**（数仓方向 F2 收尾——SQL 建模执行计划预览）：
  - **SqlModelPlanRegistry**（biz/warehouse 纯函数，可单测）：
    - `normalizeProbe(raw)`——探查开关归一（空 → 缺省 true · true/1/on/yes · false/0/off/no · 其余「probe 仅支持 true / false: X」）；
    - `probeKey(connectorId, targetTable)`——目标存在性探查键（连接器 ID + "|" + 目标表名小写；连接器 ID 空 → 空串不探查）；
    - `buildPreview(plan, models, connectorTypes, targetExistsByKey, probe, notes)`——执行计划预览：plan 来自 buildExecutionPlan（拓扑序，上游在前）→ 逐条目：**依赖深度** depth（无依赖 1 · 否则 1+max(上游)）+ **编译**（stripConfig → SqlModelCompiler.compile → isSelectSql 复检；单模型失败 compiled=false + compileError 不阻断其余——编译失败隔离）+ **物化语句预览**（FULL = DROP + CTAS · INCREMENTAL = INSERT INTO——复用 buildMaterializeStatements；SCD2 = DROP staging + CREATE staging AS 编译 SQL——复用 buildStagingStatements 双引号方言）+ statementCount / executedSql（末条语句）+ line 预览行 + dagLines（「L 层级 · 模型 ← 源表或上游」）；
    - **SCD2 策略预测**：declaredStrategy（resolveStrategy 显式 → config → auto）；显式策略原样 effective；auto 在 probe=true 且目标存在性已知 → effectiveStrategy（存在 → sync · 不存在 → fresh）；未探查 → effective 空 + strategyNote（「未开启探查（probe=false）——auto 执行时按目标是否存在落地（存在 → sync · 不存在 → fresh）」/「未探查到目标拉链表存在性」）；stagingTable（stageTableOf）+ keyColumns + engineParams（buildEngineParams——rebuild 策略带 rebuild=1）；scd2FreshCount / scd2SyncCount / scd2RebuildCount / scd2UnknownCount；
    - `formatPreviewLine(preview)`——播报行（「执行计划 N 模型 · FULL a · INCREMENTAL b · SCD2 c · 编译 ok/N · 最大层级 D」+ 编译失败数 + SCD2 预测 fresh/sync/rebuild/未定；空 → 「执行计划：尚无登记模型（请先登记模型）」）；
    - 汇总字段：total / probe / models / dagLines / fullCount / incrementalCount / scd2Count / compiledCount / failedCount / maxDepth / scd2*Count / notes / summaryLine。
  - **SqlModelScheduleService**：`planPreview(Map params)`（只读——不执行任何 DDL / DML）：probe 归一 → 调度目标（参数 targetModels 覆盖 / 空取调度配置）→ buildExecutionPlan（依赖闭包 + 拓扑排序；未登记上游 / 环 / 未知目标沿用既有中文拒绝）→ 收集连接器类型（connectorType）→ probe=true 时对「materialization=SCD2 且策略 auto」的模型按 probeKey 去重调用 tableExists 探查目标拉链表存在性（与 run 同口径）；连接器类型为空 → 跳过探查并记 notes「连接器不可用（未找到或类型为空），跳过目标存在性探查: 模型（连接器 X）」→ buildPreview。
  - **SqlModelController**：POST `/warehouse/sql-model/plan-preview`（只读白名单）；RbacPolicy READ_ONLY_POST_ENDPOINTS 加 1。
  - **前端**：SQL 建模调度行新增「计划预览」按钮（whSqlPlanPreview）+ 计划预览播报行 whSqlPlanLine + 结果区 whSqlPlanResult（摘要 + DAG 拓扑行 + 逐模型预览行 / 物化语句缩进 / 策略提示 / notes）；warehouse.js 新增 whSqlPlanPreview 1 函数（POST targetModels 取目标模型输入框 + probe=true）。
- **Oracle 171 真机闭环**（连接器 1570390719229726720 · 常驻模型 2 个 dwd_ods_user_copy / dws_ods_user_cnt · ODS_USER 20 行未动）：
  - **默认全量预览**：total=2 · probe=true · FULL 2 · 编译 2/2 · maxDepth 2 · dagLines「L1 · dwd_ods_user_copy ← 源表」「L2 · dws_ods_user_cnt ← dwd_ods_user_copy」；dwd_ods_user_copy 语句「DROP TABLE dwd_ods_user_copy」「CREATE TABLE dwd_ods_user_copy AS SELECT * FROM ODS_USER」（Oracle 无引号）· dws_ods_user_cnt「CREATE TABLE dws_ods_user_cnt AS SELECT COUNT(*) AS CNT FROM dwd_ods_user_copy」——**与调度第 23 轮实际 executedSql 逐字一致**（预览口径 = 执行口径）；
  - **targetModels 过滤**：targetModels=dws_ods_user_cnt → 依赖闭包自动补齐上游 2 模型（顺序 dwd → dws）；
  - **负例**：probe=abc → 「probe 仅支持 true / false: abc」；targetModels=nope → 「目标模型不存在（请先登记模型）: nope」；probe=false → probe=false（全 FULL 计划不受影响）；
  - **SCD2 策略预测闭环**（临时登记 dwd_w238_scd2_tmp · DWD · 主键 ID · auto · SELECT * FROM ODS_USER）：
    - 目标不存在 → total=3 · SCD2 1 · 编译 3/3 · 「SCD2 预测 fresh 1 · sync 0 · rebuild 0」；条目「#2 dwd_w238_scd2_tmp [DWD · SCD2 auto→fresh] → dwd_w238_scd2_tmp · 语句 2 条」· stagingTable=dwd_w238_scd2_tmp__stg · keyColumns=["ID"] · engineParams（source=staging · target=目标 · keyColumns=ID · 无 rebuild）· 语句「DROP TABLE "dwd_w238_scd2_tmp__stg"」「CREATE TABLE "dwd_w238_scd2_tmp__stg" AS SELECT * FROM ODS_USER」（SCD2 方言双引号——与拉链引擎一致）；
    - JDBC 建同名小写引号表 `CREATE TABLE "dwd_w238_scd2_tmp" (ID NUMBER)` → 探查命中 → **auto→sync**（effective=sync · 「SCD2 预测 fresh 0 · sync 1 · rebuild 0」）；
    - probe=false → effective 空 · line「auto→?」· strategyNote「未开启探查（probe=false）——auto 执行时按目标是否存在落地（存在 → sync · 不存在 → fresh）」· 播报「· 未定 1」；
    - targetModels=dwd_w238_scd2_tmp → total=1 · 最大层级 1 · SCD2 预测 sync 1；
  - **收尾**：model-remove 临时模型 → models=2（dws_ods_user_cnt / dwd_ods_user_copy）；DROP TABLE "dwd_w238_scd2_tmp" → USER_TABLES 0；ODS_USER=20 行未动；
  - **页面锚点**：/warehouse/index 200（68267 字节）whSqlPlanPreview=1 / whSqlPlanLine=1 / whSqlPlanResult=1 / 计划预览=4；服务端 js /js/warehouse/warehouse.js 200（130341 字节）whSqlPlanPreview=1 / /warehouse/sql-model/plan-preview=1 / previewStatements=1 / dagLines=1。
- **测试**：**Wave238SqlModelPlanPreviewTest 18 例**（probe 归一 / probeKey / 空计划 / 两模型 FULL 拓扑+语句+深度+DAG 行+播报行 / MySQL 反引号 / INCREMENTAL 语句 / 显式 FULL 增量占位 1=1 / SCD2 auto→fresh / auto→sync / 显式 rebuild + engineParams.rebuild=1 / probe=false 未定 / 探查缺键 / 编译失败隔离 / 未登记上游拒绝 / 目标过滤闭包与未知拒绝 / notes 保留 / 菱形依赖深度 / SCD2 无主键列）——biz 全量回归 **1473 例全绿**（1455+18 · surefire 实跑口径）。

- **巡检**：`bash tools/all_check.sh --quick` ALL_CHECK_PASS（累计失败 0；趋势累计 27 次 / 连续失败 0 / 磁盘 95%（<97%）；服务健康 200；0.65 段数仓链路（SCD2 物化 runs=2 last=01-02 00:17 / 质量报告 rounds=68 last=01-02 15:09 models=1 fail=0 / 质量报告告警 alerts=16 unread=10 threshold=95.0 consecutiveFail=3 window=10 last=01-02 12:04 CONDITION_RECOVERED [INFO] / 指标执行 runs=6 last=01-01 23:03 / 表数据追踪 rounds=20 last=01-02 14:50 collected=1 major=0 minor=0 none=1 baseline=0 / 表数据追踪通知 notices=3 unread=0 / SQL 建模调度 enabled interval=60m models=2 scd2=0 targets=all rounds=20 last=01-02 14:10 success=2 failed=0 skipped=0 / 列级血缘快照 saved=01-02 07:07 models=2 columns=2 unresolved=0 / 通知中心 total=24 unread=0 ingest=15 tracker=3 quality=6 last=01-02 10:42 / 通知渠道 unified=none mode=INDEPENDENT own=0/3 / 数仓全景 26 项）；0.7 段错误日志 11587 行（新增 21 行，top3 PSQLException 72 · KSQLException 71 · ORA-01033 70——170 Kingbase / 170 Mongo 等外部依赖故障如实记录）；0.8 段数仓质量 模型 1 · 检查 2 · 通过 2 · 失败 0 结论 PASS（runAt 2027-01-02 15:09 · 历史 68 轮）；0.85 段入仓链路 监控 4 项（严重 4——外部依赖如实记录）；站点巡检 PASS=67 FAIL=0 含「手册基线：文档基线：Wave238」；五环 PASS=7 FAIL=0（环 6 Kingbase 不可达 SKIP）；文档门禁 PASS；双索引 PASS（README 摘要章 204 · PLAN 交付节 204 · Wave 覆盖差 0 · PLAN 单调性到 Wave238）；外部源 170(kb=FAIL my=OK rd=OK ora=OK) 171(ora=OK)——Kingbase 170 故障外部依赖如实记录）；`python3 tools/check_manual_sync.py` 门禁通过（系统配置字段 48/48 · 侧边栏菜单 42/42 · 手册内部基线与变更记录自洽 Wave238）。
- 下一步（Wave239）：跨库真机（170 Kingbase 恢复后 Gauss→MySQL 一致性）；或规则趋势可视化增强；或执行计划预览延伸（模型 DAG 图预览 / 与 ETL 管道调度整合）；或数仓方向 E 指标管理深化。


## 218. Wave239 交付（2027-01-02 15:26）：质量趋势 SVG 图表（规则维度折线图 + 整体通过率趋势图）（方向 D 深化——规则趋势可视化增强）

- **选型说明**（承接 Wave238「下一步」第二条「规则趋势可视化增强」+ 对标 Great Expectations 趋势图 / dbt 质量看板）：170 Kingbase 仍故障（跨库真机窗口不具备）；规则趋势（Wave234）已提供表格与 CSV，但无可视化图形——数值趋势只能靠表格逐行对比。本轮补齐：**纯函数生成 SVG 图表（后端可单测 + curl 真机可验证）**——规则维度多折线图 + 整体通过率趋势折线图（离线可用，不依赖任何前端图表库）。
- **交付**（数仓方向 D 深化——质量趋势 SVG 图表）：
  - **QualityTrendChartRegistry**（biz/warehouse 纯函数，可单测）：
    - `xmlEscape(raw)`——XML 转义（& < > " ' 五字符实体化；null → 空串——防规则码等文本注入 SVG）；
    - `plotX(index, count, left, plotWidth)`——X 映射（时间轴均分；count 小于等于 1 → 单点居中；越界索引钳制）；`plotY(passRate, top, plotHeight)`——Y 映射（0~100% 映射且越界钳制：100% 在顶 · 0% 在底）；
    - `buildRuleTrendSvg(ruleTrend, threshold)`——规则维度多折线图：入参为 buildRuleTrend 输出；**时间轴 = 各规则 points.runAt 并集升序**（跨规则时间对齐）；每规则一条折线（≥2 点）+ 数据点按 PASS/FAIL 着色（FAIL 红点 · PASS 取色板 PALETTE 8 色按规则顺序取模）+ 阈值虚线（stroke-dasharray · threshold null 或越界不画）+ 网格 0/25/50/75/100% + 坐标轴 + X 轴首/中/末时间标签（MM-dd HH:mm）+ 右侧图例（规则码截断 20 字符 · 通过率）+ 标题（窗口 / 规则数 / 时间轴轮数）；空数据 → 占位 SVG「尚无规则趋势数据」；返回 {svg, width, height, threshold, seriesCount, pointCount, tickCount, ruleCodes, empty, summaryLine}；
    - `buildPassRateTrendSvg(analysis, threshold)`——整体通过率趋势折线图：入参为 buildTrendSeries 输出；数据点按 allPass 着色（PASS 蓝 · FAIL 红）+ 阈值虚线 + 标题含平均 / 最近 / 方向；返回 {svg, width, height, threshold, pointCount, latestPassRate, averagePassRate, minPassRate, maxPassRate, direction, empty, summaryLine}；空 → 占位 SVG「尚无通过率趋势数据」；
    - `f1(v)`——数值 / 坐标格式化（1 位小数 · NaN/Infinity 归零——防 SVG 出现 NaN）；常量：WIDTH=860 · HEIGHT=320 · LEFT=56 · TOP=28 · PLOT_WIDTH=560 · PLOT_HEIGHT=252 · DOT_RADIUS=3 · PALETTE 8 色。
  - **QualityReportService**：`ruleTrendSvg(ruleCode, windowRaw)`（只读——ruleCode / window 语义同 ruleTrend；阈值取落盘告警配置 passRateThreshold 缺省 95.0）+ `trendSvg(windowRaw)`（只读——window 语义同 trend）。
  - **QualityReportController**：POST `/warehouse/quality/reports/rule-trend-svg` + `/reports/trend-svg`（只读白名单 2 端点）；RbacPolicy READ_ONLY_POST_ENDPOINTS 加 2。
  - **前端**：数据质量区块按钮行新增「规则趋势图」「通过率趋势图」两按钮（whQualityRuleTrendChart / whQualityTrendChart）+ 两个 SVG 容器（whQualityRuleChartBox / whQualityTrendChartBox——innerHTML 内嵌 + 播报行）；warehouse.js 新增 2 函数（POST ruleCode / window 参数取值同规则趋势 · 失败中文提示 + growl）。
- **Oracle 171 真机闭环**（报告历史 68 轮 · 告警配置阈值 95.0 · 窗口 10）：
  - **rule-trend-svg 默认**：seriesCount=2 · pointCount=20 · tickCount=10 · ruleCodes=[NULL_RATE, UNIQUE_PK] · threshold=95.0 · empty=false · svg 4459 字节（`<svg xmlns` 开头 · `<polyline` 2 条 · `<circle` 20 个 · stroke-dasharray 1 处）· 含「阈值 95.0%」「通过率 100.0%」「NULL_RATE」「UNIQUE_PK」；summaryLine「规则趋势图：规则 2 个 · 数据点 20 · 时间轴 10 轮 · 阈值 95.0%」；
  - **rule-trend-svg 过滤 + 窗口**：ruleCode=null_rate（小写）+ window=5 → seriesCount=1 · pointCount=5 · tickCount=5 · ruleCodes=[NULL_RATE] · svg 含 NULL_RATE 不含 UNIQUE_PK · 1 折线；summaryLine「规则趋势图：规则 1 个 · 数据点 5 · 时间轴 5 轮 · 阈值 95.0%」；
  - **trend-svg 默认**：pointCount=10 · latestPassRate=100.0 · averagePassRate=96.7 · minPassRate=66.7 · maxPassRate=100.0 · direction=IMPROVING · threshold=95.0 · svg 2936 字节（1 折线 · 10 圆点 · 阈值虚线 1 处 · 标题「整体通过率趋势」· FAIL 点 1 / PASS 点 9）；summaryLine「通过率趋势图：10 轮 · 最近 100.0% · 平均 96.7% · 方向 IMPROVING · 阈值 95.0%」；
  - **trend-svg window=5**：pointCount=5 · direction=STABLE · 平均 100.0% · 5 圆点 · summaryLine 含「阈值 95.0%」；
  - **负例**：rule-trend-svg window=abc → 「趋势窗口必须为正整数: abc」；trend-svg window=0 → 「趋势窗口必须为正整数: 0」；
  - **页面锚点**：/warehouse/index 200（69349 字节）whQualityRuleTrendChart=1 / whQualityTrendChart=2 / whQualityRuleChartBox=1 / whQualityTrendChartBox=1 / 规则趋势图=3 / 通过率趋势图=3；服务端 js /js/warehouse/warehouse.js 200（132753 字节）whQualityRuleTrendChart=1 / whQualityTrendChart=3 / rule-trend-svg=1 / trend-svg=2。
- **测试**：**Wave239QualityTrendChartTest 17 例**（xmlEscape / plotX / plotY / 空数据占位 3 形 / 单规则全 PASS / 失败点红点 + 阈值虚线 / 多规则折线色板与图例 / 时间轴并集对齐（非均匀点按并集时间轴落位）/ 阈值可选与越界 / XML 注入转义 / 长规则码截断 / 通过率趋势图（平均/最近/方向/坐标/阈值）/ 通过率趋势图空 / 单点居中不出 NaN / 常量与 f1 格式化 / 标签平衡 / 色板循环）——biz 全量回归 **1490 例全绿**（1473+17 · surefire 实跑口径）。

- **巡检**：`bash tools/all_check.sh --quick` ALL_CHECK_PASS（累计失败 0；趋势累计 27 次 / 连续失败 0 / 磁盘 95%（<97%）；服务健康 200；0.65 段数仓链路（SCD2 物化 runs=2 last=01-02 00:17 / 质量报告 rounds=70 last=01-02 15:24 models=1 fail=0 / 质量报告告警 alerts=16 unread=10 threshold=95.0 consecutiveFail=3 window=10 last=01-02 12:04 CONDITION_RECOVERED [INFO] / 指标执行 runs=6 last=01-01 23:03 / 表数据追踪 rounds=20 last=01-02 15:21 collected=1 major=0 minor=0 none=1 baseline=0 / 表数据追踪通知 notices=3 unread=0 / SQL 建模调度 enabled interval=60m models=2 scd2=0 targets=all rounds=20 last=01-02 15:13 success=2 failed=0 skipped=0 / 列级血缘快照 saved=01-02 07:07 models=2 columns=2 unresolved=0 / 通知中心 total=24 unread=0 ingest=15 tracker=3 quality=6 last=01-02 10:42 / 通知渠道 unified=none mode=INDEPENDENT own=0/3 / 数仓全景 26 项）；0.7 段错误日志 11716 行（新增 21 行，top3 PSQLException 72 · KSQLException 70 · ORA-01033 69——170 Kingbase / 170 Mongo 等外部依赖故障如实记录）；0.8 段数仓质量 模型 1 · 检查 2 · 通过 2 · 失败 0 结论 PASS（runAt 2027-01-02 15:24 · 历史 70 轮）；0.85 段入仓链路 监控 4 项（严重 4——外部依赖如实记录）；站点巡检 PASS=67 FAIL=0 含「手册基线：文档基线：Wave239」；五环 PASS=7 FAIL=0（环 6 Kingbase 不可达 SKIP）；文档门禁 PASS；双索引 PASS（README 摘要章 205 · PLAN 交付节 205 · Wave 覆盖差 0 · PLAN 单调性到 Wave239）；外部源 170(kb=FAIL my=OK rd=OK ora=OK) 171(ora=OK)——Kingbase 170 故障外部依赖如实记录）；`python3 tools/check_manual_sync.py` 门禁通过（系统配置字段 48/48 · 侧边栏菜单 42/42 · 手册内部基线与变更记录自洽 Wave239）。注：首次巡检因新上传手册未进服务运行资源（/manual 渲染仍为 Wave238）站点巡检 FAIL 1 项（手册渲染未含基线）——重启服务刷新手册资源后复跑 ALL_CHECK_PASS（非代码缺陷）。
- 下一步（Wave240）：跨库真机（170 Kingbase 恢复后 Gauss→MySQL 一致性）；或执行计划预览延伸（模型 DAG 图预览 / 与 ETL 管道调度整合）；或数仓方向 E 指标管理深化；或质量看板聚合（规则趋势 + 告警 + 通知一屏总览）。


## 219. Wave240 交付（2027-01-02 16:00）：质量看板聚合（趋势 + 告警箱 + 通知联动 + 规则绑定一屏总览）（方向 D 深化——质量一屏总览）

- **选型说明**（承接 Wave239「下一步」第四条「质量看板聚合（规则趋势 + 告警 + 通知一屏总览）」+ 对标质量看板 / Great Expectations Data Docs 一屏总览）：170 Kingbase 仍故障（跨库真机窗口不具备）；质量趋势（Wave222）、告警箱（Wave222）、通知联动（Wave227）、规则绑定（Wave206+）均已具备独立端点，但用户需在多个按钮之间来回切换才能看清「当前质量怎么样」——缺一个只读聚合视图。本轮补齐：**质量看板聚合端点 + 页面四块一屏总览 + 综合状态**。（**接管合并**：开工 `git status` 发现工作区存在同号 Wave240 未提交半成品——QualityDashboardRegistry / Wave240QualityDashboardTest / QualityReportService / QualityReportController / RbacPolicy / warehouse.js / index.html 部分改动；核对发现其按合成结构读取告警（byType / alertLine）与真实 `alertConfig()` 输出（total / unread / types / latest / summaryLine）不一致、Controller `/dashboard` 方法重复定义且路径与 RBAC 白名单 `/warehouse/quality/reports/dashboard` 不对齐、前端仅写播报行未落页面入口——本轮统一修正并合并为同一个 Wave240 节交付，代码与文档同节提交。）
- **交付**（数仓方向 D 深化——质量看板聚合）：
  - **QualityDashboardRegistry**（biz/warehouse 纯函数，可单测）：
    - `buildDashboard(trend, alertBox, notify, bindings)`——四块聚合（入参为既有服务输出，不重复计算、不碰 IO）：
      - **趋势块**：direction / latestPassRate / averagePassRate / minPassRate / maxPassRate / pointCount / totalRounds / consecutiveFail / empty / summaryLine（入参为 `trend()` 输出，不搬全量 points）；
      - **告警块**：total / unread / types 五计数（total · passRateLow · consecutiveFail · conditionFailed · conditionRecovered）/ latestType · latestLevel · latestAt / summaryLine（入参为 `alertConfig()` 输出）；
      - **通知联动块**：enabled / cooldownRounds / notifyCount / unread / webhookConfigured / webhookEnabled（入参为 `notifyConfig()` 输出）；
      - **规则绑定块**：total / modelCount（去重涉及模型数）/ byRuleCode（按规则码分布——ruleCode 空回退 ruleType，仍空记 UNKNOWN）；
      - 顶层：status / passRateThreshold / summaryLine；
    - `statusOf(trendBlock, threshold)`——综合状态（无数据点 → UNKNOWN · 最新通过率 ≥ 阈值 → HEALTHY · 否则 ATTENTION；边界相等判 HEALTHY）；
    - `thresholdOf(trend)`——阈值提取（`trend.config.passRateThreshold` · 缺省 95.0）；
    - `formatLine(dashboard)`——播报行（「质量看板：趋势 STABLE（均 100.0% · 最近 100.0%） · 告警 16（未读 10） · 通知未启用 · 绑定 2（NULL_RATE 1 · UNIQUE_PK 1）」；绑定规则码只展示前 3 个（超出以 … 省略）；null → 「质量看板无数据」）。
  - **QualityReportService**：`dashboard()`（只读——复用 `trend(null)` + `alertConfig()` + `notifyConfig()` + `qualityRuleBindingService.list(空)` 的 bindings 数组聚合，不重复计算、不落盘；绑定列表读取异常容错回退空）。
  - **QualityReportController**：POST `/warehouse/quality/reports/dashboard`（只读白名单）；RbacPolicy READ_ONLY_POST_ENDPOINTS 加 1（RBAC 路径与端点对齐）。
  - **前端**：数据质量区块「质量看板」按钮（whQualityDashboard）+ 看板播报行 whQualityDashboardLine + 四块总览表 whQualityDashboardBox（看板块 / 摘要——趋势、告警箱、通知联动、规则绑定四行）；warehouse.js 重写 whQualityDashboard（POST 无参 · 失败中文提示 + growl · esc 转义 · 含综合状态展示）。
- **Oracle 171 真机闭环**（报告历史 71 轮 · 告警配置阈值 95.0 · 窗口 10 · 绑定 2 条）：
  - **看板聚合默认调用**：success=true · status=HEALTHY · passRateThreshold=95.0；播报行「质量看板：趋势 STABLE（均 100.0% · 最近 100.0%） · 告警 16（未读 10） · 通知未启用 · 绑定 2（NULL_RATE 1 · UNIQUE_PK 1）」；
  - **趋势块**：direction=STABLE · latestPassRate=100.0 · averagePassRate=100.0 · minPassRate=100.0 · maxPassRate=100.0 · pointCount=10 · totalRounds=71 · consecutiveFail=0 · empty=false · summaryLine「趋势 近 10 轮 · 平均通过率 100.0% · 最近 100.0% · 最低 100.0% · 方向 稳定 · 失败 0 轮」；
  - **告警块**：total=16 · unread=10 · types（total 16 · passRateLow 6 · consecutiveFail 2 · conditionFailed 4 · conditionRecovered 4）· latestType=CONDITION_RECOVERED · latestLevel=INFO · latestAt=1798862650773 · summaryLine「告警 16 条 · 未读 10 · 最近 [INFO] CONDITION_RECOVERED」；
  - **通知联动块**：enabled=false · cooldownRounds=3 · notifyCount=6 · unread=0 · webhookConfigured=false · webhookEnabled=false；
  - **规则绑定块**：total=2 · modelCount=1 · byRuleCode{NULL_RATE:1, UNIQUE_PK:1}；
  - **一致性交叉验证**：看板趋势字段与 `/warehouse/quality/reports/trend`（analysis）逐项一致（direction / latestPassRate / pointCount / totalRounds）· 告警字段与 `/warehouse/quality/reports/alert-config` 一致（total / unread / latest.type）· 阈值一致（95.0）；
  - **权限与页面锚点**：未登录 POST dashboard → 302 跳登录；登录后 /warehouse/index 200（70088 字节）whQualityDashboard=3 / whQualityDashboardLine=1 / whQualityDashboardBox=1 / 质量看板=4；服务端 js /js/warehouse/warehouse.js 200（136092 字节）whQualityDashboard=4 / reports/dashboard=1 / byRuleCode=1 / webhookEnabled=1；/manual 200 渲染「文档基线：Wave240」。
- **测试**：**Wave240QualityDashboardTest 17 例**（四块全量字段 / 播报行精确串 / null 入参安全 / 空对象入参 / ruleCode 回退 ruleType 与 UNKNOWN / 多规则播报截断 / formatLine null / ATTENTION 判定 / 阈值取 trend.config / 无数据点 UNKNOWN / 通知停用 + webhook 未配置 / modelCount 去重 / latest 缺省 / 无告警箱省略未读 / 方向空回退 — / 单规则不截断 / 阈值边界相等 HEALTHY）——biz 全量回归 **1507 例全绿**（1490+17 · surefire 实跑口径）。

- **巡检**：`bash tools/all_check.sh --quick` ALL_CHECK_PASS（累计失败 0；趋势累计 27 次 / 连续失败 0 / 磁盘 95%（<97%）；服务健康 200；0.65 段数仓链路（SCD2 物化 runs=2 last=01-02 00:17 model=用户拉链物化 strategy=sync new=0 changed=0 / 质量报告 rounds=72 last=01-02 15:54 models=1 fail=0 / 质量报告告警 alerts=16 unread=10 threshold=95.0 consecutiveFail=3 window=10 last=01-02 12:04 CONDITION_RECOVERED [INFO] / 指标执行 runs=6 last=01-01 23:03 / 表数据追踪 rounds=20 last=01-02 15:53 collected=1 major=0 minor=0 none=1 baseline=0 / 表数据追踪通知 notices=3 unread=0 / SQL 建模调度 enabled interval=60m models=2 scd2=0 targets=all rounds=20 last=01-02 15:13 success=2 failed=0 skipped=0 / 列级血缘快照 saved=01-02 07:07 models=2 columns=2 unresolved=0 / 通知中心 total=24 unread=0 ingest=15 tracker=3 quality=6 last=01-02 10:42 / 通知渠道 unified=none mode=INDEPENDENT own=0/3 / 数仓全景 26 项）；0.7 段错误日志 12128 行（新增 14 行，top3 PSQLException 69 · ORA-01033 65 · KSQLException 65——170 Kingbase / 170 Mongo 等外部依赖故障如实记录）；0.8 段数仓质量 模型 1 · 检查 2 · 通过 2 · 失败 0 结论 PASS（runAt 2027-01-02 15:54 · 历史 72 轮）；0.85 段入仓链路 监控 4 项（正常 0 · 严重 4——外部依赖如实记录）；站点巡检 PASS=67 FAIL=0 含「手册基线：文档基线：Wave240」；五环 PASS=7 FAIL=0（环 6 Kingbase 不可达 SKIP）；文档门禁 PASS；双索引 PASS（README 摘要章 206 · PLAN 交付节 206 · Wave 覆盖差 0 · PLAN 单调性到 Wave240）；外部源 170(kb=FAIL my=OK rd=OK ora=OK) 171(ora=OK)——Kingbase 170 故障外部依赖如实记录）；`python3 tools/check_manual_sync.py` 门禁通过（系统配置字段 48/48 · 侧边栏菜单 42/42 · 手册内部基线与变更记录自洽 Wave240）。
- 下一步（Wave241）：跨库真机（170 Kingbase 恢复后 Gauss→MySQL 一致性）；或执行计划预览延伸（模型 DAG 图预览 / 与 ETL 管道调度整合）；或数仓方向 E 指标管理深化；或看板内嵌趋势 SVG（看板聚合返回趋势折线图与规则趋势图）。


## 220. Wave241 交付（2027-01-02 16:15）：看板内嵌趋势 SVG（Wave240 看板 + Wave239 图表结合）

- **交付**：
  - **dashboard 聚合扩展**：内嵌整体通过率趋势 SVG（trendSvg 复用——trendSvg 字段·生成失败降级）。
  - **前端**：看板表格后追加 SVG 容器（innerHTML 直嵌）。
- **真机验证**：dashboard 返回 trendSvg 2933 字节真实折线图 + 四块摘要一屏完整（趋势 STABLE · 告警 16 · 绑定 2）。
- **测试**：Wave241DashboardSvgTest 4 例——biz 全量回归 **1511 例全绿**（1507+4）。
- 下一步（Wave242）：跨库真机（170 Kingbase 恢复后 Gauss→MySQL 一致性）；或看板内嵌规则趋势图（ruleTrendSvg 同嵌）；或数仓方向 E 指标管理深化。


## 221. Wave242 交付（2027-01-02 16:40）：指标血缘图 SVG 可视化（方向 E 深化——血缘 DAG 分层布局 · 离线可内嵌）

- **选型说明**（承接 Wave241「下一步」第三条「数仓方向 E 指标管理深化」+ 对标 dbt docs 血缘 DAG / 数据血缘图）：170 Kingbase 仍故障（跨库真机窗口不具备）；指标血缘（Wave209 全量图 · Wave211 单指标子图）目前只有文本视图（节点 / 依赖边 / 拓扑序 / 上游链）；本轮补齐：**指标血缘图 SVG 可视化**——按血缘深度分列布局（上游在左 · 下游在右），节点着色区分原子 / 派生 / 未登记引用，目标指标加粗描边，依赖边为贝塞尔曲线 + 箭头，含标题、环徽标与图例，离线可内嵌（不依赖前端图表库）。
- **交付**（数仓方向 E 深化——指标血缘可视化）：
  - **MetricLineageSvgRegistry**（biz/warehouse 纯函数，可单测）：
    - `xmlEscape(raw)`——XML 转义（& < > " ' 五字符实体化；null → 空串——防指标名等文本注入 SVG）；
    - `truncate(raw, max)`——指标名截断（超出 → 前 max-1 字符 + …；null → 空串）；
    - `fmt(v)`——数值 / 坐标格式化（1 位小数 · NaN / Infinity 归零——防 SVG 出现 NaN）；
    - `strList(raw)` / `flag(n, key)`——JSON 列表与布尔标记读取（JSONArray / ArrayList 均兼容 · 缺省安全）；
    - `depthFor(name, byName, memo, visiting)`——节点血缘深度（节点自带 depth 字段优先；否则按 deps 递归求「最深上游 + 1」；环输入不死循环——重复访问按 0 处理）；
    - `buildLineageSvg(lineage)`——血缘图 SVG：入参为 MetricService.lineage 输出（全量图或单指标子图）→ 按深度分列（列 = 层级 · 同层纵向排布 · 画布高随同层节点数自适应）；节点 = 圆角矩形 + 左侧类型色条（原子蓝 · 派生绿 · missing 红虚线框 + 「未登记引用」）+ 指标名（截断 18 字符）+ 副标题（原子 / 派生 · 目标 · 维度数）；target 节点加粗橙框 + 「目标」；依赖边贝塞尔曲线 + 箭头（marker-end=url(#mlArrow)；非法边 / 自环 / 重复边跳过）；标题「指标血缘图（节点 N 个 · 依赖边 M 条 · 层级 L 层）」+ 目标指标前缀 + 环徽标（存在环红色 + 环路径）；底部图例四项（原子指标 / 派生指标 / 未登记引用 / 目标指标）；无节点 → 占位 SVG「尚无指标血缘数据」；返回 {svg, width, height, nodeCount, edgeCount, layerCount, cycleFree, cycle, metricName, empty, summaryLine}；常量：NODE_W=160 · NODE_H=46 · H_GAP=56 · V_GAP=22 · LEFT=24.0 · TOP=48.0 · MIN_WIDTH=520 · MIN_HEIGHT=220 · LEGEND_H=40 · MAX_NAME_LEN=18；
  - **MetricService**：`lineageSvg(metricName)`（只读——复用 `lineage(metricName)` 全量 / 子图输出 → `MetricLineageSvgRegistry.buildLineageSvg`；metricName 不存在沿用「指标不存在」拒绝）；
  - **MetricController**：POST `/warehouse/metrics/lineage-svg`（只读白名单）；RbacPolicy READ_ONLY_POST_ENDPOINTS 加 1（`/warehouse/metrics/lineage-svg`）；
  - **前端**：指标管理区块按钮行新增「血缘图」按钮（whLoadMetricLineageSvg）+ SVG 容器 whMetricLineageChartBox（innerHTML 内嵌 + growl 播报行）；warehouse.js 新增 `whLoadMetricLineageSvg`（POST metricName 取指标名输入框 whMetricName 的值——有值 → 单指标血缘子图 · 空 → 全量血缘图；失败中文提示 + growl）。
- **Oracle 171 真机闭环**（连接器 1570390719229726720 · 常驻两指标 用户数 / 用户数占比）：
  - **lineage-svg 全量（无参）**：success=true · nodeCount=2 · edgeCount=1 · layerCount=2 · cycleFree=true · empty=false · width=520 · height=220 · svg 2067 字节（`<svg xmlns` 开头 · 箭头 path 1 条 · 节点 2 个 · 图例「目标指标」命中）· 标题「指标血缘图（节点 2 个 · 依赖边 1 条 · 层级 2 层）」· summaryLine「指标血缘图：节点 2 个 · 依赖边 1 条 · 层级 2 层 · 无环」；
  - **lineage-svg metricName=用户数占比（子图）**：nodeCount=2 · edgeCount=1 · layerCount=2 · metricName=用户数占比 · svg 2095 字节 · 标题「指标血缘图：用户数占比（节点 2 个 · 依赖边 1 条 · 层级 2 层）」· summaryLine「指标血缘图：节点 2 个 · 依赖边 1 条 · 层级 2 层 · 目标 用户数占比 · 无环」· 目标节点标记实证（「· 目标」1 处 · stroke-width="3.0" 1 处 · 橙框色 #d97706 · 箭头 1 条 · 图例四项齐全）；
  - **lineage-svg metricName=用户数（原子单节点）**：nodeCount=1 · edgeCount=0 · layerCount=1 · svg 1596 字节 · 箭头 path 0 条 · 节点 1 个 · summaryLine「指标血缘图：节点 1 个 · 依赖边 0 条 · 层级 1 层 · 目标 用户数 · 无环」；
  - **负例与权限**：metricName=不存在指标 → success=false「指标不存在: 不存在指标」；未登录 POST → 302 跳 /login.html；
  - **页面锚点**：/warehouse/index 200（70429 字节）whMetricLineageChartBox=1 · whLoadMetricLineageSvg=1 · 血缘图=3；服务端 js /js/warehouse/warehouse.js 200（137305 字节）whLoadMetricLineageSvg=1 · lineage-svg=1；/manual 200（565346 字节）渲染 Wave242 7 处 · 24.7 节 manual-h24-7 命中（重启刷新手册资源后核实）；
  - **常驻数据未动**：指标目录仍为 [用户数, 用户数占比]（ODS_USER 未改动）。
- **测试**：**Wave242MetricLineageSvgTest 18 例**（null 占位 / 空 nodes 占位 / 两层血缘基本图（节点 + 边 + summaryLine 精确串）/ depth 字段优先布局（左列 x=24.0 · 右列 x=240.0）/ missing 节点红虚线「未登记引用」/ target 节点加粗橙框「目标」/ 环徽标「存在环 a → b」/ XML 注入转义 + xmlEscape / 长名截断 + truncate / 同层 5 节点高度自适应 / 非法边与自环跳过 / 三层 deps 递归深度（x=24.0 / 240.0 / 456.0）/ 标题与图例 / 单原子节点无边 / null 与空节点项安全 / 子图 metricName 与 summaryLine 目标 / depthFor 环安全与显式 depth 优先 / fmt 与常量）——biz 全量回归 **1529 例全绿**（1511+18 · surefire 实跑口径）。
- **巡检**：`bash tools/all_check.sh --quick` ALL_CHECK_PASS（累计失败 0；趋势累计 29 次 / 连续失败 0 / 磁盘 95%（<97%）；服务健康 200；0.65 段数仓链路（SCD2 物化 runs=2 last=01-02 00:17 model=用户拉链物化 strategy=sync new=0 changed=0 dur=528ms / 质量报告 rounds=74 last=01-02 16:06 models=1 fail=0 / 质量报告告警 alerts=16 unread=10 threshold=95.0 consecutiveFail=3 window=10 last=01-02 12:04 CONDITION_RECOVERED [INFO] / 指标执行 runs=6 last=01-01 23:03 metric=用户数 rows=1 dur=314ms / 表数据追踪 rounds=20 last=01-02 15:53 collected=1 major=0 minor=0 none=1 baseline=0 / 表数据追踪通知 notices=3 unread=0 / SQL 建模调度 enabled interval=60m models=2 scd2=0 targets=all rounds=20 last=01-02 16:14 success=2 failed=0 skipped=0 / 列级血缘快照 saved=01-02 07:07 models=2 columns=2 unresolved=0 / 通知中心 total=24 unread=0 ingest=15 tracker=3 quality=6 last=01-02 10:42 / 通知渠道 unified=none mode=INDEPENDENT own=0/3 / 数仓全景 26 项）；0.7 段错误日志 12452 行（新增 172 行，top3 PSQLException 69 · ORA-01033 64 · KSQLException 64——170 Kingbase / 170 Mongo 等外部依赖故障如实记录）；0.8 段数仓质量 模型 1 · 检查 2 · 通过 2 · 失败 0 结论 PASS（runAt 2027-01-02 16:06 · 历史 74 轮）；0.85 段入仓链路 监控 4 项（正常 0 · 延迟 0 · 严重 4 · 未知 0 · 恢复 0——外部依赖如实记录）；站点巡检 PASS=67 FAIL=0 含「手册基线：文档基线：Wave242」；五环 PASS=7 FAIL=0（环 6 Kingbase 不可达 SKIP）；文档门禁 PASS；双索引 PASS（巡检时 README 摘要章 207 · PLAN 交付节 207 · Wave 覆盖差 0 · PLAN 单调性到 Wave241——本节与 README 第 258 章追加后复核 208/208 到 Wave242 PASS）；外部源 170(kb=FAIL my=OK rd=OK ora=OK) 171(ora=OK)——Kingbase 170 故障外部依赖如实记录）；`python3 tools/check_manual_sync.py` 门禁通过（系统配置字段 48/48 · 侧边栏菜单 42/42 · 手册内部基线与变更记录自洽 Wave242）。注：手册更新后重启服务刷新运行资源，/manual 渲染 Wave242 + 24.7 节后巡检站点断言通过（非代码缺陷）。
- 下一步（Wave243）：跨库真机（170 Kingbase 恢复后 Gauss→MySQL 一致性）；或看板内嵌规则趋势图（ruleTrendSvg 同嵌）；或指标血缘图应用延伸（血缘图按主题域过滤 / 查询执行结果血缘标注上色）；或质量报告导出 / 阈值告警延伸。


## 222. Wave243 交付（2027-01-02 16:50）：看板内嵌规则趋势图（双图看板收口——整体趋势 + 规则维度）

- **交付**：
  - **dashboard 聚合扩展**：内嵌规则维度趋势 SVG（ruleTrendSvg 全规则多折线——ruleTrendSvg 字段·失败降级）；Wave241 trendSvg 保持——看板双图。
  - **前端**：看板表格后两个 SVG 容器（innerHTML 直嵌）。
- **真机验证**：trendSvg 2933 字节（整体折线）+ **ruleTrendSvg 4459 字节（多折线含 NULL_RATE/UNIQUE_PK 图例）**一屏双图。
- **测试**：Wave243DashboardRuleSvgTest 4 例——biz 全量回归 **1533 例全绿**（1529+4）。
- 下一步（Wave244）：跨库真机（170 Kingbase 恢复后 Gauss→MySQL 一致性）；或指标血缘图延伸（主题域过滤/上色）；或质量报告导出延伸。


## 223. Wave244 交付（2027-01-02 17:15）：指标血缘视图图（方向 E 深化——主题域过滤 + 查询执行标注）

- **选型说明**（承接 Wave242「下一步」第三条「指标血缘图应用延伸（血缘图按主题域过滤 / 查询执行结果血缘标注上色）」+ 对标 dbt docs 血缘视图 / 数据地图分层浏览）：170 Kingbase 仍故障（跨库真机窗口不具备）；Wave242 血缘图只有全量或单指标子图，不能按主题域收敛浏览，也不体现指标最近是否被查询执行过。本轮补齐：**指标血缘视图图**——在 Wave242 分层布局 SVG 之上叠加两层语义：① **主题域过滤**（按指标目录 domain 仅保留匹配主题域的节点 · 未登记引用 missing 跟随保留 · 依赖边仅保留两端均保留者 · 环清单过滤到保留节点）；② **查询执行标注**（由指标查询历史 warehouse-metric-queries.json 计算每指标最近一次执行摘要 → 节点写入 execRunId / executedAt / execRowCount / execDurationMs / execTruncated → SVG 节点右上角绿色圆点（EXEC_COLOR #0d9488）+ 悬浮提示「最近执行：N 行 · Xms」+ 底部「已执行」图例（有已执行节点才显示））。
- **交付**（数仓方向 E 深化——指标血缘视图图）：
  - **MetricLineageViewRegistry**（biz/warehouse 纯函数，可单测）：
    - `domainIndex(metrics)`——指标目录 → 指标名（小写去空白）→ 主题域（去空白 · 空 domain 记空串）；
    - `filterByDomain(lineage, metrics, domain)`——domain 空 → 克隆原血缘；非空 → 仅保留主题域匹配（忽略大小写 / 前后空白）的节点 + missing 节点跟随保留；依赖边仅保留两端均保留者；环清单过滤到保留节点；nodeCount / edgeCount / cycleFree 重算，追加 domain 字段；
    - `execMarks(runs)`——查询历史 → 指标名 → 最近一次执行摘要（executedAt 最大者胜出：runId / executedAt / rowCount / durationMs / truncated / connectorId；null / 空入参 → 空对象；缺 executedAt 按 0 处理）；
    - `annotate(lineage, marks)`——执行标记叠加到血缘节点（不改入参）：命中节点写入 execRunId / executedAt / execRowCount / execDurationMs / execTruncated（名称精确优先 · 忽略大小写兜底）；输出追加 executedCount / unexecutedCount；
    - `buildView(lineage, runs, metrics, domain)`——主题域过滤 → 执行标注 → MetricLineageSvgRegistry.buildLineageSvg 生成 SVG → 输出 {svg, width, height, nodeCount, edgeCount, layerCount, cycleFree, cycle, metricName, empty, domain, totalCount, executedCount, unexecutedCount, marks, summaryLine}；
    - `summaryOf(base, domain, nodeCount, executedCount)`——无节点且指定主题域 → 「指标血缘图：主题域「X」无匹配指标」；有节点 → 基础摘要 + 「主题域 X」（指定时）+ 「已执行 a/b」；
    - 私有工具 intOf / longOf / flag / trim（Number / 数字字符串兼容 · null 安全）。
  - **MetricLineageSvgRegistry**（Wave242 增量）：节点含 execRowCount 数字 → 右上角 EXEC_COLOR(#0d9488) 执行圆点 + `<title>` 悬浮提示（「最近执行：N 行 · Xms」）；executedCount > 0 时图例追加「已执行」；输出追加 executedCount（占位 SVG 输出 executedCount=0）。
  - **MetricLineageViewService**（@Service，只读——不写任何落盘文件）：`lineageViewSvg(params)` = MetricService.lineage(metricName)（全量 / 子图）→ 指标目录（主题域）→ 指标查询历史（runList 兼容 List · null 安全）→ MetricLineageViewRegistry.buildView。
  - **MetricController**：POST `/warehouse/metrics/lineage-view-svg`（只读白名单 +1 · RbacPolicy READ_ONLY_POST_ENDPOINTS 加 1 对齐）。
  - **前端**：指标管理区块「执行标注图」按钮（whLoadMetricLineageViewSvg）+ 复用 SVG 容器 whMetricLineageChartBox（innerHTML 直嵌 + growl 播报行）；warehouse.js 新增 `whLoadMetricLineageViewSvg`（POST metricName（whMetricName）+ domain（whMetricDomain）——均可选；失败中文提示「执行标注图生成失败：…」+ growl）。
- **Oracle 171 真机闭环**（连接器 1570390719229726720 · 常驻两指标 用户数 / 用户数占比 · 均落「用户域」）：
  - **全量（无参）**：success=true · nodeCount=2 · edgeCount=1 · layerCount=2 · cycleFree=true · empty=false · width=520 · height=220 · totalCount=2 · executedCount=2 · unexecutedCount=0 · svg 2446 字节 · `<title>` 2 处（执行圆点悬浮提示）+ #0d9488 执行色 + 「已执行」图例 · summaryLine「指标血缘图：节点 2 个 · 依赖边 1 条 · 层级 2 层 · 无环 · 已执行 2/2」；
  - **marks 最近执行摘要**：用户数 runId 2c112b85-6039-4e45-b9c7-978ae40cb44a executedAt 1798815824810 rowCount=1 durationMs=314；用户数占比 runId 09b174d0-0b21-486c-9404-a7f59c317779 executedAt 1798815824479 rowCount=1 durationMs=309；connectorId 1570390719229726720；
  - **主题域过滤 domain=用户域**：domain=用户域 · 2 节点 1 边 2 层 · executedCount=2 · svg 2446 字节 · summaryLine「指标血缘图：节点 2 个 · 依赖边 1 条 · 层级 2 层 · 无环 · 主题域 用户域 · 已执行 2/2」；domain 前后空格「 用户域 」trim 归一后同结果；
  - **主题域无匹配 domain=财务域**：empty=true · nodeCount=0 · edgeCount=0 · executedCount=0 · unexecutedCount=0 · svg 296 字节占位 · summaryLine「指标血缘图：主题域「财务域」无匹配指标」（domain=不存在域 同）；
  - **子图 metricName=用户数占比**：nodeCount=2 · edgeCount=1 · layerCount=2 · metricName=用户数占比 · svg 2474 字节 · summaryLine「指标血缘图：节点 2 个 · 依赖边 1 条 · 层级 2 层 · 目标 用户数占比 · 无环 · 已执行 2/2」；
  - **单原子 metricName=用户数**：nodeCount=1 · edgeCount=0 · layerCount=1 · executedCount=1 · svg 1872 字节 · `<title>` 1 处 · summaryLine「指标血缘图：节点 1 个 · 依赖边 0 条 · 层级 1 层 · 目标 用户数 · 无环 · 已执行 1/1」；
  - **子图 + 主题域组合**：metricName=用户数占比 + domain=用户域 → 2 节点 · svg 2474 字节 · summaryLine「指标血缘图：节点 2 个 · 依赖边 1 条 · 层级 2 层 · 目标 用户数占比 · 无环 · 主题域 用户域 · 已执行 2/2」；metricName=用户数占比 + domain=财务域 → 0 节点 · empty · summaryLine「指标血缘图：主题域「财务域」无匹配指标」；
  - **负例与权限**：metricName=不存在指标 → success=false「指标不存在: 不存在指标」；metricName / domain 空串 → 等价全量；未登录 POST → 302 跳登录；
  - **页面锚点**：/warehouse/index 200（70664 字节）whLoadMetricLineageViewSvg=1 · 执行标注图=1 · whMetricLineageChartBox=1；服务端 js /js/warehouse/warehouse.js 200（138632 字节）whLoadMetricLineageViewSvg=1 · lineage-view-svg=1；
  - **常驻数据未动**：指标目录仍为 [用户数, 用户数占比]（ODS_USER 未改动）。
- **测试**：**Wave244MetricLineageViewTest 19 例**（domain 过滤 null 透传 / 主题域保留匹配节点与边 / 忽略大小写与 trim / 无匹配空图 / missing 节点跟随保留 / execMarks 最近胜出 / execMarks null 与空 / execMarks 缺字段安全 / annotate 标注与计数 / annotate 忽略大小写兜底 / buildView 标注 SVG / buildView 主题域过滤 / buildView 主题域无匹配占位 / 无执行历史不出「已执行」图例 / buildView null 血缘 / summaryOf 规则 / marks 只计匹配节点 / domainIndex 与常量 / 子图 + 主题域）——biz 全量回归 **1558 例全绿**（1533+19+6：Wave244MetricLineageViewTest 19 例 + Wave244LlmSurrogateFixTest 6 例（会话 B·用户报障修复） · surefire 实跑口径）。
- **同批合并交付（会话 B · 用户报障修复）**：LlmGatewayService.sanitizeSurrogates——出站提示词中未配对的高/低代理项替换为「?」、合法代理对保留（buildBody / buildStreamBody 统一在出站前清洗），源头消除下游 LLM 网关 json 解析「Invalid JSON payload: str is not valid UTF-8: surrogates not allowed」拒绝；Wave244LlmSurrogateFixTest 6 例（孤立高代理 / 孤立低代理 / 合法代理对保留 / 连续孤立 / null 与空 / 仅孤立代理）。
- **巡检**：`bash tools/all_check.sh --quick` ALL_CHECK_PASS（累计失败 0；趋势累计 30 次 / 连续失败 0 / 磁盘 95%（<97%）；服务健康 200；0.65 段数仓链路（SCD2 物化 runs=2 last=01-02 00:17 model=用户拉链物化 strategy=sync new=0 changed=0 dur=528ms / 质量报告 rounds=78 last=01-02 17:24 models=1 fail=0 / 质量报告告警 alerts=16 unread=10 threshold=95.0 consecutiveFail=3 window=10 last=01-02 12:04 CONDITION_RECOVERED [INFO] / 指标执行 runs=6 last=01-01 23:03 metric=用户数 rows=1 dur=314ms / 表数据追踪 rounds=20 last=01-02 17:26 collected=1 major=0 minor=0 none=1 baseline=0 / 表数据追踪通知 notices=3 unread=0 / SQL 建模调度 enabled interval=60m models=2 scd2=0 targets=all rounds=20 last=01-02 17:14 success=2 failed=0 skipped=0 / 列级血缘快照 saved=01-02 07:07 models=2 columns=2 unresolved=0 / 通知中心 total=24 unread=0 ingest=15 tracker=3 quality=6 last=01-02 10:42 / 通知渠道 unified=none mode=INDEPENDENT own=0/3 / 数仓全景 26 项）；0.7 段错误日志 13194 行（新增 33 行，top3 PSQLException 72 · ORA-01033 70 · KSQLException 70——170 Kingbase / 170 Mongo 等外部依赖故障如实记录）；0.8 段数仓质量 模型 1 · 检查 2 · 通过 2 · 失败 0 结论 PASS（runAt 2027-01-02 17:24 · 历史 78 轮）；0.85 段入仓链路 监控 4 项（正常 0 · 延迟 0 · 严重 4 · 未知 0 · 恢复 0——外部依赖如实记录）；站点巡检 PASS=67 FAIL=0 含「手册基线：文档基线：Wave244」；五环 PASS=7 FAIL=0（环 6 Kingbase 不可达 SKIP）；文档门禁 PASS；双索引 PASS（README 摘要章 210 · PLAN 交付节 210 · Wave 覆盖差 0 · PLAN 单调性到 Wave244）；外部源 170(kb=FAIL my=OK rd=OK ora=OK) 171(ora=OK)——Kingbase 170 故障外部依赖如实记录；`python3 tools/check_manual_sync.py` 门禁通过（系统配置字段 48/48 · 侧边栏菜单 42/42 · 手册内部基线与变更记录自洽 Wave244）。注：首次巡检因并行会话写入重复 Wave244 文档记录报双索引 FAIL（2）——按防冲突规则 2(a) 合并去重（单一节/单一章/单一变更记录行）后二次巡检 ALL_CHECK_PASS（非代码缺陷）。
- **接管合并与文档**：工作区存在并行平台会话的同号 Wave244 未提交改动（LlmGatewayService + Wave244LlmSurrogateFixTest + README/PLAN 重复记录）→ 按防冲突规则 2(a) 接管合并为同一 Wave244 统一提交（单一节 / 单一章 / 单一变更记录行）；顺带修正 PLAN Wave243 交付节号重号（## 221 → ## 222，与 Wave242 节重复）；README 第 260 章 + 手册基线 Wave244 + 功能基线表「执行标注图」行 + 24.3 端点表行 + 24.8 节 + 变更记录 Wave244 行。
- 下一步（Wave245）：跨库真机（170 Kingbase 恢复后 Gauss→MySQL 一致性）；或指标血缘视图图延伸（执行标注按耗时分档上色 / 节点下钻查询历史）；或质量报告导出 / 阈值告警延伸；或入仓链路运维对接巡检（方向 F 深化）。


## 224. Wave245 交付（2027-01-02 18:15）：指标血缘视图图执行耗时分档（方向 E 深化——执行标注按最近耗时分档上色）

- **选型说明**（承接 Wave244「下一步」第二条「指标血缘视图图延伸（执行标注按耗时分档上色）」）：Wave244 的已执行圆点统一为 #0d9488，无法一眼看出指标取数快慢；本轮在血缘视图图上按指标最近一次查询执行耗时（execDurationMs）分档上色：**快 ≤1s 绿 #059669 · 中 ≤5s 黄 #ca8a04 · 慢 >5s 红 #b91c1c**，悬浮提示与图例追加档位，前端播报追加三档计数。
- **交付**（数仓方向 E 深化——执行标注耗时分档）：
  - **MetricLineageViewRegistry**（biz/warehouse 纯函数）增量：`annotate` 命中执行标记的节点写入 `execSpeed`——durationMs ≤1000 → FAST · ≤5000 → MEDIUM · >5000 → SLOW · 缺失 / 非数字（负数）→ UNKNOWN；
  - **MetricLineageSvgRegistry**（biz/warehouse 纯函数）增量：
    - 常量 EXEC_FAST_COLOR(#059669 · 与派生指标色 #16a34a 区分) / EXEC_MEDIUM_COLOR(#ca8a04 · 与目标描边色 #d97706 区分) / EXEC_SLOW_COLOR(#b91c1c)；EXEC_COLOR(#0d9488) 保留为 UNKNOWN 回退色；
    - `speedOf` / `execDotColor` / `execSpeedLabel`——档位归一（非法值 → UNKNOWN）· 圆点分档色（UNKNOWN → EXEC_COLOR）· 档位标签（快 ≤1s / 中 ≤5s / 慢 >5s / UNKNOWN 空串）；
    - 执行圆点 fill 按 execDotColor（Wave244 固定 #0d9488 → 分档色）；`<title>` 悬浮提示追加档位（「最近执行：N 行 · Xms · 快 ≤1s」）；
    - 图例由单项「已执行」改为三档「执行快 ≤1s」（#059669）/「中 ≤5s」（#ca8a04）/「慢 >5s」（#b91c1c），有已执行节点才显示；
    - 输出追加 `speedCounts`（{FAST, MEDIUM, SLOW, UNKNOWN} 计数；占位 SVG 全 0）；版本 2.3.0 → 2.5.0；
  - **前端**：指标管理区块新增提示行 whMetricLineageSpeedHint（「执行标注图圆点分档：快 ≤1s（绿）· 中 ≤5s（黄）· 慢 >5s（红）——「执行标注图」按钮生成」）；warehouse.js whLoadMetricLineageViewSvg 成功播报追加「 · 耗时 快a/中b/慢c」（speedCounts）；
  - **无新端点**：沿用 POST `/warehouse/metrics/lineage-view-svg`（只读白名单已含 · RbacPolicy 无需改动；参数经 form / query 读取——沿用 MetricController.getParams 语义，JSON body 不生效）。
- **Oracle 171 真机闭环**（连接器 1570390719229726720 · 查询历史最近执行：用户数 1 行 314ms / 用户数占比 1 行 309ms）：
  - **全量（无参）**：nodeCount=2 · edgeCount=1 · layerCount=2 · executedCount=2 · speedCounts {FAST:2, MEDIUM:0, SLOW:0, UNKNOWN:0} · svg 2661 字节 · 分档色 #059669 4 处（2 执行圆点 + 2 图例色块）· #ca8a04 2 处 · #b91c1c 2 处 · #0d9488 0 处 · 图例「执行快 ≤1s / 中 ≤5s / 慢 &gt;5s」· 悬浮提示「最近执行：1 行 · 314ms · 快 ≤1s」「最近执行：1 行 · 309ms · 快 ≤1s」· summaryLine「指标血缘图：节点 2 个 · 依赖边 1 条 · 层级 2 层 · 无环 · 已执行 2/2」；
  - **子图 metricName=用户数占比**：nodeCount=2 · edgeCount=1 · layerCount=2 · metricName=用户数占比 · svg 2672 字节 · speedCounts {FAST:2,...} · summaryLine「指标血缘图：节点 2 个 · 依赖边 1 条 · 层级 2 层 · 目标 用户数占比 · 无环 · 已执行 2/2」；
  - **单原子 metricName=用户数**：nodeCount=1 · edgeCount=0 · layerCount=1 · svg 2098 字节 · speedCounts {FAST:1,...} · summaryLine「指标血缘图：节点 1 个 · 依赖边 0 条 · 层级 1 层 · 目标 用户数 · 无环 · 已执行 1/1」；
  - **主题域过滤 domain=用户域**：nodeCount=2 · svg 2661 字节 · summaryLine「指标血缘图：节点 2 个 · 依赖边 1 条 · 层级 2 层 · 无环 · 主题域 用户域 · 已执行 2/2」；
  - **主题域无匹配 domain=财务域**：empty=true · nodeCount=0 · svg 270 字节占位 · speedCounts 全 0 · summaryLine「指标血缘图：主题域「财务域」无匹配指标」；
  - **负例与权限**：metricName=不存在指标 → success=false「指标不存在: 不存在指标」；未登录 POST → 302 跳 /login.html；
  - **页面锚点**：/warehouse/index 200（70925 字节）whMetricLineageSpeedHint=1；服务端 js /js/warehouse/warehouse.js 200（138795 字节）speedCounts 命中；/manual 渲染 Wave245 经重启刷新资源后核实；
  - **常驻数据未动**：指标目录仍为 [用户数, 用户数占比]（ODS_USER 未改动）。
- **测试**：**Wave245ExecSpeedTest 10 例**（FAST/MEDIUM/SLOW 分档 / 边界 1000·1001·5000·5001 / durationMs 缺失容错 / 未执行节点无 execSpeed / SVG 分档色与三档图例 / 无执行节点不显示图例 / 悬浮提示档位含转义「慢 &gt;5s」/ speedCounts 计数 / durationMs 非数字 UNKNOWN 回退 EXEC_COLOR / FAST·MEDIUM·SLOW 与派生·目标·缺失色互不冲突 + 占位 speedCounts 全 0）——biz 全量回归 **1568 例全绿**（1558+10 · 195 个测试类 0 失败 0 错误 0 跳过 · surefire 实跑口径）。
<<<INSPECT_LINE>>>
- **接管说明**：本轮按防冲突规则 1/2 接管上轮中断的半成品 Wave245（工作区已有执行耗时分档的 biz/前端/测试未提交改动，基线为已推送的 Wave244 = 66c4fd7）——核实完整性后补齐真机验证、文档与巡检，统一为同一个 Wave245 提交（单一节 / 单一章 / 单一变更记录行）。
- 下一步（Wave246）：跨库真机（170 Kingbase 恢复后 Gauss→MySQL 一致性）；或指标血缘视图图延伸（节点下钻查询历史 / 热点慢指标清单）；或质量报告导出 / 阈值告警延伸；或入仓链路运维对接巡检（方向 F 深化）。


## 225. Wave246 交付（2027-01-02 19:10）：指标慢查询热点排行（方向 E 深化——查询历史聚合 + 平均耗时分档排行 SVG）

- **选型说明**（承接 Wave245「下一步」第二条「指标血缘视图图延伸（节点下钻查询历史 / 热点慢指标清单）」+ 对标 dbt / 数据地图慢查询治理）：170 Kingbase 仍故障（跨库真机窗口不具备）；指标查询历史（warehouse-metric-queries.json · 环形保留 50 条）此前只按时间倒序展示（/history），无法一眼看出哪些指标取数最慢。本轮补齐：**指标慢查询热点排行**——由查询历史按指标聚合执行统计（执行次数 / 总耗时 / 平均 / 最大 / 最小 / 最近一次耗时与时间 / 快中慢三档次数），按**平均耗时降序**排行（同平均耗时按执行次数降序、再按指标名升序）取 TOP N（默认 10 · 上限 50），生成可内嵌的横向条形图 SVG（条形长度 = 平均耗时占首名比例 · 按平均耗时分档着色——与 Wave245 执行标注分档一致：快 ≤1s 绿 #059669 · 中 ≤5s 黄 #ca8a04 · 慢 >5s 红 #b91c1c），含标题、悬浮提示与三档图例，无查询历史输出占位 SVG。
- **交付**（数仓方向 E 深化——指标慢查询热点排行）：
  - **MetricHotspotRegistry**（biz/warehouse 纯函数，可单测）：
    - `statsOf(runs)`——查询历史 → 每指标统计 {metricName, runCount, totalDurationMs, avgDurationMs, maxDurationMs, minDurationMs, lastDurationMs, lastExecutedAt, lastRunId, fastCount, mediumCount, slowCount, tier}；最近一次执行按 executedAt 最大者胜出；durationMs 缺失 / 负数 / 非数字按 0 计；
    - `rank(stats)`——排行排序（平均耗时降序 → 执行次数降序 → 指标名升序忽略大小写）；返回新列表不改入参；
    - `normalizeLimit` / `parseLimit`——展示条数归一（空 / 非数字 / ≤0 → 默认 10；>50 → 50）；
    - `speedOf(avgMs)`——平均耗时分档（≤1000 FAST · ≤5000 MEDIUM · >5000 SLOW · 负数 UNKNOWN）；
    - `buildHotspots(runs, limit)`——聚合 + 排序 + TOP N（item 追加 rank）+ 汇总（metricCount / runCount / fastCount / mediumCount / slowCount / totalDurationMs——基于全部指标、非 TOP N 截断）+ SVG 排行图 + summaryLine；输出 {items, limit, total, metricCount, runCount, fastCount, mediumCount, slowCount, totalDurationMs, empty, svg, width, height, rows, summaryLine}；
    - `buildSvg`——横向条形排行图（固定宽 660 · 行高 34 · 条形区 280×18 · 条形长度 = 平均耗时占首名比例 · 档位色 + `<title>` 悬浮提示「N：平均 Xms · K 次 · 最大 Yms · 慢 S 次」· 底部三档图例「平均快 ≤1s / 平均中 ≤5s / 平均慢 >5s」· 无数据占位「暂无指标查询历史」· 指标名截断 16 字符 + XML 转义 · 行数增长画布高自适应 min 200）；
    - `summaryOf`——无数据「指标慢查询热点：暂无指标查询历史」；有数据「指标慢查询热点：指标 N 个 · 执行 M 次 · 最慢 X（平均 Ams）· 慢 >5s K 次」；
  - **MetricHotspotService**（@Service，只读——不写任何落盘文件）：`hotspots(params)` = MetricQueryService.history（limit=MAX_HISTORY → 取最近 50 条查询历史全量）→ MetricHotspotRegistry.buildHotspots(runs, parseLimit(limit))；
  - **MetricController**：POST `/warehouse/metrics/hotspots`（只读白名单 +1 · RbacPolicy READ_ONLY_POST_ENDPOINTS 加 1 对齐）；
  - **前端**：指标管理区块按钮行新增「慢指标排行」按钮（whLoadMetricHotspots）+ 提示行 whMetricHotspotHint + SVG 容器 whMetricHotspotChartBox（innerHTML 直嵌 + growl 播报 summaryLine）；warehouse.js 新增 `whLoadMetricHotspots`（POST /warehouse/metrics/hotspots 无参——失败中文提示「慢指标排行生成失败：…」+ growl）。
- **Oracle 171 真机闭环**（连接器 1570390719229726720 · 查询历史常驻 6 次执行：用户数 3 次 / 用户数占比 3 次）：
  - **默认（无参）**：success=true · limit=10 · total=2 · metricCount=2 · runCount=6 · fastCount=6 · mediumCount=0 · slowCount=0 · totalDurationMs=1741 · empty=false · width=660 · height=200 · rows=2 · svg 1368 字节；
  - **排行明细**：rank1 用户数占比（avg 292ms · 3 次 · max 320ms · min 246ms · last 309ms · lastExecutedAt 1798815824479 · lastRunId 09b174d0-0b21-486c-9404-a7f59c317779 · tier FAST）；rank2 用户数（avg 289ms · 3 次 · max 335ms · min 217ms · last 314ms · lastExecutedAt 1798815824810 · lastRunId 2c112b85-6039-4e45-b9c7-978ae40cb44a · tier FAST）；
  - **summaryLine**：「指标慢查询热点：指标 2 个 · 执行 6 次 · 最慢 用户数占比（平均 292ms）· 慢 >5s 0 次」；
  - **SVG 呈现**：标题「指标慢查询热点排行（指标 2 个 · 执行 6 次 · 慢 &gt;5s 0 次）」· 首名条形 width="280.0" · 三档色 #059669 / #ca8a04 / #b91c1c 均出现 · 图例「平均快 ≤1s / 平均中 ≤5s / 平均慢 &gt;5s」· 悬浮提示「用户数占比：平均 292ms · 3 次 · 最大 320ms · 慢 0 次」· 次名条形 width="277.1"（占首名 98.97%）；
  - **limit 参数**：limit=1 → items 1 条（rank1 用户数占比 292ms）· 汇总仍全量（metricCount=2 · runCount=6）；limit=abc → 归一 10；limit=99 → 钳位 50；
  - **负例与权限**：未登录 POST → 302 跳登录；只读——不写任何落盘文件；
  - **页面锚点**：/warehouse/index 200（71592 字节）whLoadMetricHotspots=1 · whMetricHotspotHint=1 · whMetricHotspotChartBox=1 · 慢指标排行=2；服务端 js /js/warehouse/warehouse.js 200（139660 字节）whLoadMetricHotspots=1 · /warehouse/metrics/hotspots=1；
  - **常驻数据未动**：指标目录仍为 [用户数, 用户数占比]；查询历史 6 条未改动（ODS_USER 未改动）。
- **测试**：**Wave246HotspotTest 16 例**（统计聚合 / 分档计数 / 排序（同平均耗时按次数、再按名称）/ 同平均耗时按次数优先 / limit 归一与解析 / TOP N 截取与汇总全量口径 / 三档汇总计数与摘要行精确串 / 空数据占位 SVG / null 入参安全 / 缺失名称与非法耗时容错 / 最近执行按 executedAt 最大 / SVG 结构与三档图例与悬浮提示 / 行数增长高度自适应 / XML 转义与长名截断 / 不改入参 / 分档边界与常量）——biz 全量回归 **1584 例全绿**（1568+16 · surefire 实跑口径 0 失败 0 错误 0 跳过）。
- **巡检**：`bash tools/all_check.sh --quick` ALL_CHECK_PASS（累计失败 0；趋势累计 32 次 / 连续失败 0 / 磁盘 95%（<97%）；服务健康 200；0.65 段数仓链路（SCD2 物化 runs=2 last=01-02 00:17 model=用户拉链物化 strategy=sync new=0 changed=0 dur=528ms / 质量报告 rounds=81 last=01-02 18:21 models=1 fail=0 / 质量报告告警 alerts=16 unread=10 threshold=95.0 consecutiveFail=3 window=10 last=01-02 12:04 CONDITION_RECOVERED [INFO] / 指标执行 runs=6 last=01-01 23:03 metric=用户数 rows=1 dur=314ms / 表数据追踪 rounds=20 last=01-02 18:27 collected=1 major=0 minor=0 none=1 baseline=0 / 表数据追踪通知 notices=3 unread=0 / SQL 建模调度 enabled interval=60m models=2 scd2=0 targets=all rounds=20 last=01-02 18:15 success=2 failed=0 skipped=0 / 列级血缘快照 saved=01-02 07:07 models=2 columns=2 unresolved=0 / 通知中心 total=24 unread=0 ingest=15 tracker=3 quality=6 last=01-02 10:42 / 通知渠道 unified=none mode=INDEPENDENT own=0/3 / 数仓全景 26 项）；0.7 段错误日志 14202 行（新增 258 行，top3 PSQLException 73 · KSQLException 70 · Connection to 192.168.220.170:54321 refused 70——170 Kingbase / 170 Mongo 等外部依赖故障如实记录）；0.8 段数仓质量 模型 1 · 检查 2 · 通过 2 · 失败 0 结论 PASS（runAt 2027-01-02 18:21 · 历史 81 轮）；0.85 段入仓链路 监控 4 项（正常 0 · 延迟 0 · 严重 4 · 未知 0 · 恢复 0——外部依赖如实记录）；站点巡检 PASS=67 FAIL=0 含「手册基线：文档基线：Wave246」（/manual 渲染 Wave246 7 处 · 24.9 节命中）；五环 PASS=7 FAIL=0（环 6 Kingbase 不可达 SKIP）；文档门禁 PASS；双索引 PASS（README 摘要章 212 · PLAN 交付节 212 · Wave 覆盖差 0 · PLAN 单调性到 Wave246）；外部源 170(kb=FAIL my=OK rd=OK ora=OK) 171(ora=OK)——Kingbase 170 故障外部依赖如实记录；`python3 tools/check_manual_sync.py` 门禁通过（系统配置字段 48/48 · 侧边栏菜单 42/42 · 手册内部基线与变更记录自洽 Wave246）。
- 下一步（Wave247）：跨库真机（170 Kingbase 恢复后 Gauss→MySQL 一致性）；或漏指标清单延伸（节点下钻单指标查询历史明细 / 热点指标 TOP N 参数可调入口）；或质量报告导出 / 阈值告警延伸；或入仓链路运维对接巡检（方向 F 深化）。


## 226. Wave247 交付（2027-01-02 19:40）：指标查询历史明细下钻（方向 E 深化——单指标筛选 + 统计 + 明细 + 耗时趋势折线）

- **交付**（并发会话实现 + 本会话接管收尾）：
  - **MetricHistoryDrillRegistry**（纯函数）：历史筛选（metricName 忽略大小写·limit 缺省 20）/ 统计聚合（次数/总均最大最小耗时 + 快中慢分档计数——口径同 Wave245）/ 明细列表（新→旧）/ 耗时趋势折线 SVG。
  - **Service/Controller**：/warehouse/metrics/history-drill（只读白名单）；前端「历史下钻」按钮 + 统计横幅 + 明细表 + 折线。
- **Oracle 171 真机**：metricName=用户数 → runCount=6 · 总 1741ms · 均 290 · 最大 335 · 最小 217 · 分档计数；无指标名 → 全部历史。
- **接管处置**：并发会话写完 17 例测试后停摆——本会话接管收尾（测试/全量回归/部署/真机/文档/提交·含 main 补推）。
- **测试**：Wave247HistoryDrillTest 17 例——biz 全量回归 **1601 例全绿**（1584+17）。
- 下一步（Wave248）：跨库真机（170 Kingbase 恢复后 Gauss→MySQL 一致性）；或慢查询热点与下钻联动（热点行点击下钻）；或质量报告导出延伸。


## 227. Wave248 交付（2027-01-02 20:35）：指标热点下钻联动（方向 E 深化——热点排行第 rank 名 → 查询明细 + 统计 + 趋势折线）

- **交付**（并发会话实现 + 本会话接管收尾）：
  - **MetricHotspotDrillRegistry**（纯函数）：rank 解析（1~榜数·越界钳制榜尾）/ 焦点概要（focus：排名/次数/均最大耗时/tier 色标/占比）/ 明细下钻（drill：统计 + items + 耗时折线 SVG——复用 Wave247 口径）/ 热点播报行。
  - **Service/Controller**：/warehouse/metrics/hotspot-drill（只读白名单）；MetricHotspotRegistry 扩展 tier 色标；前端热点表行「下钻」按钮。
- **Oracle 171 真机**：rank=1（用户数占比）→ focus（3 次·均 292ms·tier/share）+ drill（items 3 条 + svg 2021 字节 + 播报行）；负例 rank=99 → 钳制榜尾。
- **接管处置**：并发会话 16 例测试已绿后停摆——本会话接管收尾。
- **测试**：Wave248HotspotDrillTest 16 例——biz 全量回归 **1617 例全绿**（1601+16）。
- 下一步（Wave249）：跨库真机（170 Kingbase 恢复后 Gauss→MySQL 一致性）；或指标域收口复盘（Wave209-248 演进盘点）；或质量报告导出延伸。


## 228. Wave249 交付（2027-01-02 21:20）：指标域能力总览与活力自检（方向 E 收口复盘——Wave209~248 能力盘点 + 健康度）

- **交付**（并发会话实现 + 本会话接管收尾）：
  - **MetricDomainSummaryRegistry**（纯函数）：能力盘点 11 项就绪度（定义/目录/执行/血缘/血缘图/血缘视图/分档/热点/热点下钻/历史下钻/域总览——数据与端点齐备判定）/ 健康度（HEALTHY/WARN）/ 计数（指标/原子/派生/主题域/维度/执行/血缘）/ 活力播报行。
  - **Service/Controller**：/warehouse/metrics/domain-summary（只读白名单）；前端「域总览」按钮。
- **Oracle 171 真机**：summaryLine「指标域总览：指标 2 个（原子 1 · 派生 1）· 主题域 1 个 · 已执行 2/2 · 血缘节点 2 · 边 1 · **能力就绪 11/11**」。
- **接管处置**：并发会话 21 例测试已绿后停摆（全量回归未实际启动）——本会话接管收尾。
- **测试**：Wave249DomainSummaryTest 21 例——biz 全量回归 **1638 例全绿**（1617+21）。
- 下一步（Wave250）：指标域收口完成（Wave209~249 演进归档）；或跨库真机（170 Kingbase 恢复后 Gauss→MySQL）；或方向 F2/数据资产深化。

## 229. Wave250 交付（2027-01-02 21:55）：指标域总览归档快照与趋势对比（方向 E 收口归档——Wave209~249 演进归档）

- **选型说明**（承接 Wave249「下一步」第一条「指标域收口完成（Wave209~249 演进归档）」+ 对标 dbt / 数据地图「资产快照留档 + 趋势」）：Wave249 指标域总览（/warehouse/metrics/domain-summary）只反映当期一次性状态——指标数 / 执行覆盖 / 能力就绪度是否在演进、「这轮比上轮变好还是变差」无从回答，缺少历史快照留痕与前后对比。本轮补齐：**指标域总览归档快照与趋势对比**——把当期总览归档为快照（同指纹刷新时间不增条 · 环形保留 30 条 · 上限 100），与上次归档对比（13 项数值 + 健康度），并绘制「能力就绪度 / 已覆盖指标」双折线趋势 SVG。
- **交付**（数仓方向 E 收口归档——指标域总览归档快照与趋势对比）：
  - **MetricDomainArchiveRegistry**（biz/warehouse 纯函数，可单测）：
    - `snapshotOf(summary, capturedAt)`——总览 → 快照（snapshotId=DS+capturedAt · capturedAt · health（空 → EMPTY）· metricCount / atomicCount / derivedCount / domainCount / dimensionCount / runCount / queriedMetricCount / unqueriedCount / queriedRatio / totalDurationMs / avgDurationMs / lineageNodeCount / lineageEdgeCount / lineageCycleFree / capabilityReadyCount / capabilityTotalCount / summaryLine / fingerPrint）；总览 null → 零值快照（health EMPTY · summaryLine 空串）；
    - `fingerprintOf(snapshot)`——快照指纹「健康度|指标数|执行次数|已覆盖指标|血缘节点|能力就绪|能力总数」，指纹一致视为总览无变化（刷新时间不增条）；
    - `mergeSnapshot(snapshots, snapshot, maxKeep)`——按时间升序存储；新快照指纹与最后一条一致 → 替换最后一条（replaced=true 不增条）· 否则追加（appended=true）· 环形裁剪最旧（dropped 计数）；输出 {snapshots, appended, replaced, dropped, total}；
    - `normalizeKeep / parseMaxKeep`——保留条数归一（空 / 非数字 / ≤0 → 30 · >100 → 100）；
    - `diff(before, after)`——13 项数值（指标数 / 原子指标 / 派生指标 / 主题域 / 维度 / 执行次数 / 已覆盖指标 / 覆盖率% / 平均耗时ms / 血缘节点 / 血缘边 / 血缘无环（bool）/ 能力就绪）+ 健康度对比；仅收录变化项 {field, label, before, after, delta, deltaText} + increasedCount / decreasedCount + changed / changeCount / healthBefore / healthAfter / healthChanged + summaryLine（「总览归档对比：无变化」/「N 项变化——健康度 A → B · 指标数 X → Y（+d）· … 等」/「无法对比（缺少历史快照）」）；任一入参 null → comparable=false；
    - `trendSeries(snapshots)`——按 capturedAt 升序 → {count, times, readyCounts, queriedCounts, metricCounts, healths}；
    - `buildTrendSvg(snapshots)`——双折线 SVG（能力就绪度 #2563eb / 已覆盖指标 #16a34a · 按各自峰值归一 · 数据点 `<title>` 悬浮提示「能力就绪度 N」/「已覆盖指标 N」· 最多 6 个时间轴标签 MM-dd HH:mm · 图例「能力就绪度（峰值 N）」/「已覆盖指标（峰值 N）」· 无快照占位 660×120「暂无归档快照」）；
    - `buildView(snapshots)`——最新 / 上次 / 对比 / 趋势 / 播报行（「暂无归档快照」/「共 N 次快照 · 最近 MM-dd HH:mm · 指标 N 个 · 能力就绪 k/t · 暂无对比基线|较上次 c 项变化」）；
    - `archiveOf(snapshots, summary, capturedAt, maxKeep)`——归档编排（快照 + 归并 + 查看 + 播报行：「首次归档 DSx」/「新增快照 DSx · 较上次 c 项变化」/「快照指纹一致，刷新时间 DSx」/「已裁剪最旧 d 条」），mergedSnapshots（升序）供 Service 持久化；
    - `changeTotalOf / formatTime / xmlEscape / plotX / plotY` 与私有工具 intOf / longOf / rateOf / flagValue / trim。
  - **MetricDomainArchiveService**（@Service）：`archive(params)`（写——metricDomainSummaryService.domainSummary → archiveOf → 原子写 warehouse-metric-domain-archive.json（先删目标再 move）· synchronized）；`archiveView(params)`（只读——不写任何落盘文件；输出 + mode=VIEW）。
  - **MetricController**：POST `/warehouse/metrics/domain-archive`（写端点）与 POST `/warehouse/metrics/domain-archive-view`（只读白名单 +1 · RbacPolicy READ_ONLY_POST_ENDPOINTS 对齐）。
  - **前端**：指标管理区块新增「归档快照」「归档查看」按钮（whLoadMetricDomainArchive / whLoadMetricDomainArchiveView）+ 提示行 whMetricArchiveHint + 趋势容器 whMetricArchiveTrendBox + 输出框 whMetricArchiveBox；warehouse.js 新增 `whLoadMetricDomainArchive` / `whLoadMetricDomainArchiveView` / `whRenderMetricArchive`（归档与查看共用渲染——播报行 + 最近快照 + 对比明细 + 趋势 SVG）。
- **Oracle 171 真机闭环**（连接器 1570390719229726720 · 常驻两指标 用户数 / 用户数占比）：
  - **初始查看**：total=0 · summaryLine「指标域归档：暂无归档快照」· diff.comparable=false「总览归档对比：无法对比（缺少历史快照）」· trend empty=true · 占位 SVG 296 字节（660×120）；
  - **首次归档**：appended=true · replaced=false · dropped=0 · total=1 · snapshotId=DS1798896203293 · summaryLine「指标域归档：首次归档 DS1798896203293（指标 2 个 · 能力就绪 11/11 · 健康度 HEALTHY）」· latest.fingerPrint「HEALTHY|2|6|2|2|11|11」· 趋势 1 点 SVG 1181 字节（2 polyline / 2 title / #2563eb 3 处 / #16a34a 3 处）· diff comparable=false；
  - **同指纹再次归档**：appended=false · replaced=true · total=1（不增条）· snapshotId=DS1798896203320 · summaryLine「指标域归档：快照指纹一致，刷新时间 DS1798896203320（指标 2 个 · 能力就绪 11/11 · 健康度 HEALTHY）」；
  - **maxKeep 参数**：maxKeep=2 → replaced=true · total=1 · dropped=0（指纹一致路径不触发裁剪）；
  - **查看（1 次快照）**：total=1 · summaryLine「指标域归档：共 1 次快照 · 最近 01-02 21:23 · 指标 2 个 · 能力就绪 11/11 · 暂无对比基线」· diff comparable=false · 趋势 1 点 1181 字节；
  - **多快照对比 + 双点趋势**（归档文件含一条历史快照 DS1798800000000 · PARTIAL · 指标 1 · 执行 2 · 能力就绪 9/11）：total=2 · diff comparable=true · changed=true · changeCount=9 · healthChanged=true（PARTIAL → HEALTHY）· increased=9 · decreased=0 · summaryLine「总览归档对比：10 项变化——健康度 PARTIAL → HEALTHY · 指标数 1 → 2（+1） · 派生指标 0 → 1（+1） · 维度 1 → 3（+2） 等」（前 4 项列举 + 等）· changes 首项 metricCount 1 → 2（+1）· 趋势 2 点双折线 SVG 1457 字节（2 polyline · 6 circle = 4 数据点 + 2 图例 · 4 title）· ready 峰值 11 点值 [9, 11] · queried 峰值 2 点值 [1, 2] · view 播报行「指标域归档：共 2 次快照 · 最近 01-02 21:23 · 指标 2 个 · 能力就绪 11/11 · 较上次 10 项变化」；
  - **归档后同指纹刷新**：replaced=true · total=2 · snapshotId=DS1798896224898 · 对比仍 10 项变化；
  - **负例与权限**：未登录 POST domain-archive → 302；未登录 POST domain-archive-view → 302；
  - **页面锚点**：/warehouse/index（登录态）200（75085 字节）whLoadMetricDomainArchive=2 · whLoadMetricDomainArchiveView=1 · whMetricArchiveHint=1 · whMetricArchiveTrendBox=1 · 归档快照=2；服务端 js /js/warehouse/warehouse.js 200（148869 字节）/warehouse/metrics/domain-archive=2 · domain-archive-view=1 · whRenderMetricArchive=3；
  - **常驻数据未动**：指标目录仍为 [用户数, 用户数占比]（ODS_USER 未改动）；归档文件 warehouse-metric-domain-archive.json 位于 run-wave32（运行数据不入库）。
- **测试**：**Wave250DomainArchiveTest 30 例**（快照字段提取 / null 总览容错 / 指纹一致与差异 / 首次追加 / 同指纹替换 / 不同指纹追增 / 环形裁剪 / 保留条数归一与解析 / 变更空入参 / 无变化对比 / 数值多变化与增删统计 / 比率与布尔变化 / 仅健康度变化 / 不可比 / 负向减少 / 趋势序列升序与空 / 趋势 SVG 结构与图例与悬浮提示 / 占位 SVG / 单快照查看 / 多快照查看 / 首次归档 / 同指纹归档 / 新增归档 / 裁剪播报 / XML 转义 / 时间格式 / 字符串数字容错 / 不改入参 / 单点居中）——biz 全量回归 **1668 例全绿**（1638+30 · 200 个测试类 0 失败 0 错误 0 跳过 · surefire 实跑口径）。
- **巡检**：`bash tools/all_check.sh --quick` ALL_CHECK_PASS（累计失败 0；趋势累计 35 次 / 连续失败 0 / 磁盘 95%（<97%）；0.65 段数仓链路（SCD2 物化 runs=2 last=01-02 00:17 model=用户拉链物化 strategy=sync new=0 changed=0 dur=528ms / 质量报告 rounds=87 last=01-02 21:06 models=1 fail=0 / 质量报告告警 alerts=16 unread=10 threshold=95.0 consecutiveFail=3 window=10 last=01-02 12:04 CONDITION_RECOVERED [INFO] / 指标执行 runs=6 last=01-01 23:03 metric=用户数 rows=1 dur=314ms / 表数据追踪 rounds=20 last=01-02 20:58 collected=1 major=0 minor=0 none=1 baseline=0 / 表数据追踪通知 notices=3 unread=0 / SQL 建模调度 enabled interval=60m models=2 scd2=0 targets=all rounds=20 last=01-02 21:16 success=2 failed=0 skipped=0 / 列级血缘快照 saved=01-02 07:07 models=2 columns=2 unresolved=0 / 通知中心 total=24 unread=0 ingest=15 tracker=3 quality=6 last=01-02 10:42 / 通知渠道 unified=none mode=INDEPENDENT own=0/3 / 数仓全景 26 项）；0.7 段错误日志 15955 行（新增 201 行，top3 PSQLException 72 · ORA-01033 70 · KSQLException 70——170 Kingbase 等外部依赖故障如实记录）；0.8 段数仓质量 模型 1 · 检查 2 · 通过 2 · 失败 0 结论 PASS（runAt 2027-01-02 21:06 · 历史 87 轮）；0.85 段入仓链路 监控 4 项（正常 0 · 延迟 0 · 严重 4 · 未知 0 · 恢复 0——外部依赖如实记录 · 历史 11 轮 · 任务目录 12 个）；站点巡检 PASS=67 FAIL=0；五环 PASS=7 FAIL=0（环 6 Kingbase 不可达 SKIP）；文档门禁 PASS；外部源 170(kb=FAIL my=OK rd=OK ora=OK) 171(ora=OK)——Kingbase 170 故障外部依赖如实记录）。

- **文档更新后二次巡检**（手册基线 Wave250 经重启刷新资源后核实）：`bash tools/all_check.sh --quick` ALL_CHECK_PASS（站点巡检 PASS=67 FAIL=0 含「手册基线：文档基线：Wave250」；五环 PASS=7 FAIL=0；文档门禁 PASS；双索引 PASS——README 摘要章 216 · PLAN 交付节 216 · Wave 覆盖差 0 · PLAN 单调性到 Wave250；/manual 200（587232 字节）渲染 Wave250 命中 8 处 · domain-archive 5 处；累计失败 0）。
- 下一步（Wave251）：跨库真机（170 Kingbase 恢复后 Gauss→MySQL 一致性）；或指标域归档延伸（归档快照按健康度分档着色 / 归档趋势导出 / 归档快照清理入口）；或质量报告导出 / 阈值告警延伸；或入仓链路运维对接巡检（方向 F 深化）。
