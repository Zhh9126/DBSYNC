# DBDataSync 近期新增功能说明（Wave48 – Wave73）

> 时间范围：2026-12-27 22:30 ～ 2026-12-28 15:45（最近两天，共 26 个迭代 Wave，除 Wave61 为 UI 修复外均含新功能）
> 对标产品：NineData（ninedata.cloud）、DSG 等商业数据管理平台
> 提交范围：`93254bf`（Wave48）→ `9df1465`（Wave73）
> 详细逐轮交付记录见 [docs/DEVELOPMENT_PLAN.md](DEVELOPMENT_PLAN.md)，完整操作说明见 `dbdatasync-web/src/main/resources/public/manual/index.html`（手册基线 Wave73，菜单 40 项）

---

## 目录

- [一、功能总览](#一功能总览)
- [二、数据归档](#二数据归档)
- [三、智能诊断与 LLM 网关](#三智能诊断与-llm-网关)
- [四、操作审计中心](#四操作审计中心)
- [五、企业单点登录（SSO / LDAP）](#五企业单点登录sso--ldap)
- [六、数据追踪](#六数据追踪)
- [七、对比抽样与页面布局修复](#七对比抽样与页面布局修复)
- [八、新增接口清单](#八新增接口清单)
- [九、新增数据文件与浏览器存储](#九新增数据文件与浏览器存储)
- [十、测试与验证](#十测试与验证)
- [十一、兼容性与升级注意](#十一兼容性与升级注意)
- [十二、已知限制与后续计划](#十二已知限制与后续计划)
- [附录：Wave48–Wave73 迭代一览](#附录wave48wave73-迭代一览)

---

## 一、功能总览

| 主题 | 涉及 Wave | 一句话说明 |
| --- | --- | --- |
| 数据归档 | 48、49、50 | 运行数据按天数归档与清理；cron 定时归档；归档执行历史 |
| LLM 网关与智能诊断 | 48、51、56、59、65、66、67、68、69、70、71、72、73 | ChatDBA 多轮会话与流式问答、LLM 网关端到端验证、多模型场景路由、模型回显、用量统计（按模型 / 按日 / 按场景，可导出、可重置） |
| 操作审计中心 | 49、50、51、52、54、55、56、58、59、60、62、63、67、69、71 | 回滚执行审计、CSV 导出（分页/时间窗校验/异步任务）、统计摘要与导出、多条件筛选（动作/状态/排序）、失败重试（单条/批量/上限）、过期清理（手动/TTL/定时）、活跃期自动轮询 |
| 企业 SSO / LDAP | 52、53、54、55、57、58、64 | 单点登录配置中心（OIDC/LDAP）、OIDC 授权登录闭环、LDAP 登录绑定、账号映射规则、自动开通默认角色、会话与安全策略只读摘要 |
| 数据追踪 | 62、63、64、68、70、72、73 | 按表名/工单号/管道名聚合数据变更时间线；CSV 导出；事件关联跳转并预填工单关键词 / 定位 ETL 管道；时间线排序与偏好记忆 |
| 对比抽样、UI 修复 | 48、61 | 对比任务抽样比例；补齐 `dash-span-12` 网格样式修复 6 个工具页布局压缩 |

**菜单变化**：37 项 → 38 项（Wave48 数据归档 `数据归档`）→ 39 项（Wave52 `单点登录`）→ 40 项（Wave62 `数据追踪`）。

---

## 二、数据归档

数据归档入口：侧栏【系统管理 → 数据归档】，页面 `/data-archive`。

- **手动归档与清理（Wave48）**：按 `days`（1-3650，默认 30）把运行数据中到期条目移入 `data/archive/<key>-yyyyMMddHHmmss.json`（原子写，保留主文件剩余条目），支持 `clean` 按 `keepDays` 清理过期归档文件；覆盖 `etl-runs / operation-logs / etl-notices / slow-sql-governance` 四个目标；只读角色不可执行。
- **定时归档（Wave49）**：`/data-archive/schedule/get|save` 配置启用开关、cron（5 段自动补秒为 6 段，`CronTrigger` 合法性校验，启用时必填）、归档天数 / 保留天数，落盘 `data/archive-schedule.json`；`ArchiveScheduler` 每 60 秒对账注册 / 注销 / 重建平台定时任务（key `data-archive-auto`），cron 触发按当前配置天数自动归档并回写最近执行信息（`lastRunAt / lastArchived / lastSummary`）。
- **执行历史（Wave50）**：`/data-archive/history` 返回手动（`MANUAL`）与定时（`SCHEDULED`）归档执行记录（`data/archive-history.json`，保留最近 100 条，最新在前，含操作者 / 归档天数 / 归档条数 / 保留条数 / 各目标摘要），页面新增“执行历史”表格。

## 三、智能诊断与 LLM 网关

入口：侧栏【智能诊断 → 智能诊断】`/chat-dba`；配置中心 `/llm-config`（侧栏【系统管理 → AI 配置】）。

### 3.1 智能诊断（ChatDBA）

- **多轮会话（Wave48）**：`POST /chat-dba/ask` 支持 `history`（最多取最近 12 条）；短问句（≤ 8 字符）含续问词或为纯 SELECT 时进行指代消解，响应返回 `resolved / resolvedQuestion`；页面显示“已关联上文”徽标与“清空会话”。
- **流式问答（Wave56）**：`POST /chat-dba/ask-stream`（SSE，`text/event-stream`，RBAC 只读白名单）输出 `delta / done / final / error` 事件，末尾 `data: [DONE]`；LLM 未启用或未输出增量前失败自动降级规则 `final` 事件；页面“流式输出”复选框勾选后逐段渲染，失败自动回退非流式。
- **流式保护（Wave59 / Wave65）**：`LlmGatewayService.chatStream` 默认总时长上限 60000 ms（慢速滴流超时抛 `SocketTimeoutException`，≤0 不限制）；流式输出每段后检查 `PrintWriter.checkError()`，客户端断开即抛“客户端已断开”中断上游读取。
- **模型回显（Wave68）**：LLM 路径响应与流式 `done` 事件新增 `model` 字段；页面回答末尾显示“模型：xxx”徽标（规则引擎路径无 `model` 字段）。

### 3.2 LLM 网关

- **真实链路端到端验证（Wave51）**：新增本地 `HttpServer` mock 端到端测试（Bearer 鉴权头、请求体 model/messages/temperature=0.2、响应解析、HTTP 401、非法响应、读超时 `IOException`、动态配置优先）；部署后用本地 mock 实测 `/llm-config/test`、`/chat-dba/ask`、`/text2-sql/generate` 均 `engine=llm`，错误密钥（401）与超时场景自动降级 `engine=rule`。
- **流式能力探针（Wave65 / Wave67）**：`POST /llm-config/test-stream` 用智能诊断场景模型（`chatModel`，空回退主模型）发起短 SSE 流式调用，返回 `{ok, model, deltas, chars, sample(≤200 字), latencyMillis, error}`；配置页“测试流式”按钮与徽标。
- **多模型场景路由（Wave66）**：配置新增 `chatModel`（智能诊断 / 流式场景）与 `text2SqlModel`（语句生成场景），均 ≤100 字符，留空自动回退主模型；`ChatDbaService`、`Text2SqlService` 分别使用对应场景模型；旧调用路径保持兼容。
- **生效模型展示（Wave67）**：配置页“当前状态”区新增“生效模型”行展示主 / 智能诊断 / 语句生成模型生效值。

### 3.3 LLM 用量统计

数据来源：`LlmGatewayService` 进程内累计（静态计数器），仅统计实际发起的 HTTP 调用，未启用或前置校验失败不计入。

- **基础统计（Wave69）**：`POST /llm-config/usage`（只读白名单）返回 `{chatCalls, streamCalls, totalCalls, successCalls, failedCalls, avgLatencyMillis, maxLatencyMillis, lastCallAt, lastError}`。
- **按模型（Wave70）**：`byModel:[{model, calls, success, failed}]`（按调用次数降序）；新增 `POST /llm-config/usage/reset`（只读角色 403，清零全部统计）。
- **按日（Wave71）**：`byDay:[{date, calls, success, failed}]`（最近 7 个有数据日期、日期升序，重置同时清空）。
- **按场景（Wave73）**：`byScene:[{scene, calls, success, failed}]`（`chat` 智能诊断 / `stream` 流式 / `text2sql` 语句生成 / `probe` 流式探针；按调用次数降序）。
- **CSV 导出（Wave72）**：`POST /llm-config/usage/export`（只读白名单）输出 UTF-8 BOM 长表（表头 `分节,键,调用次数,成功,失败`，含 汇总 / 按场景 / 按模型 / 按日 各节，字段转义），`text/csv` 附件（RFC 5987 中文文件名）；配置页“导出用量”按钮。
- 配置页“LLM 用量”行随页面加载自动刷新，展示汇总、按场景、按模型、近 7 天摘要。

## 四、操作审计中心

入口：侧栏【智能运维 / 系统 → 操作审计】`/audit-log`。

### 4.1 查询与筛选
- **按动作筛选（Wave56）**：`action` 参数忽略大小写模糊匹配，可与 operator / source / status / 时间窗组合，查询与各类导出统一继承。
- **按状态筛选（Wave55）**：`status` 参数（SUCCESS / FAILED / PENDING / APPROVED / REJECTED / EXECUTED / CANCELLED 等）忽略大小写精确匹配。
- **排序（Wave60）**：`order=asc` 按时间升序，其余默认降序（忽略大小写），查询与导出统一继承；页面“排序”下拉（最新在前 / 最早在前）。
- **排序偏好记忆（Wave73）**：选择结果写入 localStorage `dbsync_al_order`，重新进入自动恢复。

### 4.2 导出
- **CSV 导出（Wave50）**：`POST /audit-log/export`（只读白名单）输出 UTF-8 BOM CSV（来源 / 状态中文标签、字段转义、来源覆盖 LOGIN / CONFIG / CONNECTOR / ROLLBACK / ETL / SQL_TICKET），`text/csv` 附件下载。
- **分页与时间窗校验（Wave51）**：`beginTime/endTime` 须为 `yyyy-MM-dd HH:mm:ss` 且开始 ≤ 结束；`page ≥ 1`、`pageSize 1-500`（非法返回 400）；响应头返回 `X-Export-Total / X-Export-Page / X-Export-Page-Size / X-Export-Rows`。
- **异步导出任务（Wave52）**：`POST /audit-log/export-task-create` 按筛选异步生成 CSV（最多 5000 条），任务落盘 `data/audit-export-tasks.json`（保留最近 20 个），CSV 落盘 `data/audit-exports/<taskId>.csv`；配套 `export-task-list / get / download`；页面新增“异步导出”按钮与任务表格。
- **任务生命周期（Wave62 / Wave63 / Wave67 / Wave69 / Wave71）**：
  - 过期清理：已结束（SUCCESS / FAILED）任务超过 7 天自动清理并删除 CSV；`@Scheduled` 每小时定时清理。
  - 手动清理：`POST /audit-log/export-task-clear`（`which=all/SUCCESS/FAILED`，只读角色 403）。
  - 失败重试：`export-task-retry`（单条）与 `export-task-retry-all`（全部失败，只读 403，返回 `{retried}`）；`MAX_ATTEMPTS=3`，`attempts` 每次执行递增，达上限重试返回 400、批量重试跳过；任务列表显示尝试次数（×N）与“已达重试上限”。
  - 活跃期自动轮询：任务列表存在 PENDING / RUNNING 时每 1.5 秒自动刷新，全部结束停止。

### 4.3 统计摘要
- **`POST /audit-log/stats`（Wave58，只读白名单）**：按当前筛选聚合 `total / bySource / byStatus / topOperators（Top10）/ byDay`（中文标签、次数降序、日期升序最近 7 个有数据日期）。
- **`days` 参数（Wave59）**：控制 `byDay` 最近 N 个有数据日期（1-90，默认 7，非法 400）。
- **统计导出（Wave59）**：`POST /audit-log/stats/export` 长表 CSV（表头 `分节,键,标签,数量`，汇总 / 来源 / 状态 / 操作者 / 日期 各节，遵循筛选与 days）。
- 审计页顶部“统计摘要”卡片随筛选实时刷新，并含“导出统计 CSV”按钮。

### 4.4 回滚执行审计（Wave49）
- `OperationRecorder` 审计来源新增 `ROLLBACK`；SQL 工单快照回滚执行结果（成功 / 部分失败 / 连接打开失败）写入 `data/operation-logs.json`（操作者 / 工单号 / 成功失败跳过统计 / 状态）；审计中心来源筛选新增“回滚执行”。

### 4.5 登录失败审计（Wave54）
- 登录失败（401）写入操作审计（来源 LOGIN、操作者=尝试用户名、动作“登录失败”、对象“控制台”、详情=原因截断 120 字、状态 FAILED，绝不记录密码）。

## 五、企业单点登录（SSO / LDAP）

入口：侧栏【系统管理 → 单点登录】`/sso-config`。

- **配置中心（Wave52）**：OIDC（`authorizeUrl / tokenUrl / userInfoUrl / clientId / clientSecret / redirectUri / scope`）与 LDAP（`ldapUrl / ldapBaseDn / ldapUserFilter / ldapBindDn / ldapBindPassword`）配置落盘 `data/sso-config.json`；密钥脱敏（前 4 后 4）、留空保存即清空；启用校验（OIDC 必填 authorizeUrl/tokenUrl/clientId；LDAP 必填 ldapUrl/ldapBaseDn）与 URL 协议前缀校验；`POST /sso-config/test` 做 OIDC 授权端点 GET 探测或 LDAP JNDI 绑定探测。
- **OIDC 登录闭环（Wave53）**：
  - `GET /sso/status`（匿名可访问）：是否启用 / 身份源类型，供登录页入口判断；
  - `GET /sso/authorize`：生成 32 位随机 state 存入会话并 302 到 IdP 授权端点；
  - `GET /sso/callback`：state 防重放校验 → POST tokenUrl 表单换票 → 带 Bearer 请求 userInfoUrl → 仅映射平台已开通的本地账号 → 建立 Spring Security 会话（`changeSessionId` 防会话固定）→ 302 首页；失败统一 302 `/login.html?ssoError=原因`；
  - 三个端点已在 `WebAppConfig` 中 permitAll；登录页新增“企业单点登录”按钮与错误提示；SSO 登录写入操作审计（LOGIN / 单点登录 / SSO）。
- **LDAP 登录绑定（Wave54）**：本地密码校验失败后，若启用 LDAP 且账号为平台已开通用户，按 `ldapBindDn` 搜索用户 DN 再用用户 DN + 密码 simple 绑定验证；空白密码直接拒绝、用户名按 RFC 4515 转义防注入、异常返回 false。
- **账号映射规则（Wave55）**：`usernameClaim`（`preferred_username / name / email / sub`，空=自动回退）与 `stripDomain`（去除用户名 `@` 域后缀）；优先取配置字段，缺失回退默认顺序。
- **自动开通默认角色（Wave57 / Wave58）**：`autoProvision`（默认关闭）+ `defaultRole`（`user` / `viewer`，`operator` 作为 `user` 别名归一）；开启后 OIDC 回调遇未开通映射用户名自动创建账号（角色仅 user/viewer，绝不创建 admin；随机密码仅存哈希；已存在不提升权限），并写入操作审计（CONFIG / SSO 自动开通用户）。
- **会话与安全策略只读摘要（Wave64）**：`POST /sso-config/session-policy`（只读白名单）返回会话超时（`server.servlet.session.timeout` 解析为秒，支持裸秒 / ms / s / m / h / d，非法回退 1800）、最大并发会话（1）、会话固定防护（migrateSession）、CSRF 启用、严格模式（`WebSecurityPolicy.isStrict`）、单点登录与自动开通状态；配置页新增只读卡片。

## 六、数据追踪

入口：侧栏【数据资产 → 数据追踪】`/data-tracking`。

- **时间线聚合（Wave62）**：`POST /data-tracking/trace`（只读白名单）按关键词（表名 / 工单号 / 管道名，忽略大小写模糊，空=全部）与来源（TICKET / ROLLBACK / ETL，空=全部）聚合 SQL 工单、回滚执行（按工单号关联）、ETL 运行的变更事件；按时间倒序，`limit` 默认 100、上限 300；数据源缺失 / 损坏按空容错。
- **CSV 导出（Wave63）**：`POST /data-tracking/export`（只读白名单）输出 UTF-8 BOM CSV（表头 `时间,来源,操作者,对象,动作,状态,详情`，来源中文标签、字段转义）；页面“导出 CSV”按钮（上限 300 条）。
- **事件关联跳转（Wave64 / Wave68 / Wave70）**：表格“对象 / 引用”列链接——SQL 工单 / 回滚对象跳转 `/sql-ticket` 并自动把对象号填入关键词框触发查询；ETL 对象跳转 `/etl-pipeline` 并在管道列表中按 `data-id` 或名称定位点击选中查看运行历史。
- **时间线排序与记忆（Wave72 / Wave73）**：`order=asc` 时间升序、其余默认降序（忽略大小写），返回 `order` 字段，查询与 CSV 导出统一继承；页面“排序”下拉并写入 localStorage `dbsync_dt_order`，重新进入自动恢复。

## 七、对比抽样与页面布局修复

- **对比抽样比例（Wave48）**：`/validate-sync` 添加 / 编辑页新增 `sampleRatio`（0-100 整数，0=全量默认；非法值拒绝）；执行器按行号取模步长抽样（`ratioStep=max(1,round(100/比例))`），仅比对命中行并输出“抽样跳过”说明；抽样比例 >0 时自动禁用分片并发。
- **页面布局修复（Wave61）**：`apple-theme.css` 补齐 `.dash-grid .dash-span-12`（此前缺失导致语句生成 / SQL 转换 / 结构对比 / 差异修复 / AI 配置 / 单点登录 6 个工具页卡片被压缩成 1/12 列竖排）与 `.stat-strip > .list-placeholder` 占位跨列样式；Playwright 实测 1600×960 视口下卡片宽 1328px、生成 / 转换结果正常显示。

## 八、新增接口清单

| 接口 | 方法 | 说明 | 只读白名单 |
| --- | --- | --- | --- |
| `/data-archive/run` | POST | 手动归档（days 1-3650） | 否（非 viewer） |
| `/data-archive/clean` | POST | 清理过期归档（keepDays） | 否 |
| `/data-archive/list` | POST | 归档文件列表 | 是 |
| `/data-archive/schedule/get` | POST | 定时归档配置查询 | 是 |
| `/data-archive/schedule/save` | POST | 定时归档配置保存 | 否 |
| `/data-archive/history` | POST | 归档执行历史 | 是 |
| `/audit-log/export` | POST | 审计 CSV 导出（分页 / 时间窗校验） | 是 |
| `/audit-log/stats` | POST | 审计统计摘要（days 1-90） | 是 |
| `/audit-log/stats/export` | POST | 审计统计长表 CSV 导出 | 是 |
| `/audit-log/export-task-create` | POST | 创建异步导出任务 | 否 |
| `/audit-log/export-task-list` / `get` / `download` | POST | 任务列表 / 详情 / 下载 | 是 |
| `/audit-log/export-task-retry` / `retry-all` / `clear` | POST | 失败任务重试 / 批量重试 / 清理已结束 | 否 |
| `/chat-dba/ask-stream` | POST | 智能诊断 SSE 流式问答 | 是 |
| `/llm-config/test-stream` | POST | 流式能力探针 | 否 |
| `/llm-config/usage` / `usage/export` | POST | LLM 用量统计 / CSV 导出 | 是 |
| `/llm-config/usage/reset` | POST | 重置 LLM 用量统计 | 否 |
| `/sso-config/get` / `session-policy` | POST | SSO 配置（脱敏）/ 会话与安全策略摘要 | 是 |
| `/sso-config/save` / `test` | POST | SSO 配置保存 / 连接测试 | 否 |
| `/sso/status` / `authorize` / `callback` | GET | OIDC 登录入口 / 授权跳转 / 回调换证 | permitAll（无需登录） |
| `/data-tracking/trace` / `export` | POST | 数据变更时间线 / CSV 导出 | 是 |

> `/chat-dba/ask`、`/text2-sql/generate`、`/llm-config/*` 既有接口本轮为参数 / 字段增强，未改路径与方法。

## 九、新增数据文件与浏览器存储

| 路径 / 键 | 用途 |
| --- | --- |
| `data/archive-schedule.json` | 定时归档配置（enabled / cron / days / keepDays / lastRunAt / lastArchived / lastSummary） |
| `data/archive-history.json` | 归档执行历史（最近 100 条） |
| `data/archive/<key>-yyyyMMddHHmmss.json` | 归档数据文件 |
| `data/audit-export-tasks.json` | 异步导出任务（保留最近 20 个） |
| `data/audit-exports/<taskId>.csv` | 异步导出 CSV 文件 |
| `data/sso-config.json` | 单点登录配置（密钥脱敏返回、留空即清空） |
| `data/operation-logs.json` | 新增 `ROLLBACK`（回滚执行）、`LOGIN` 失败审计来源 |
| `data/llm-config.json` | 新增字段 `chatModel`、`text2SqlModel` |
| localStorage `dbsync_dt_order` / `dbsync_al_order` | 数据追踪 / 审计页排序偏好 |

## 十、测试与验证

- **新增单元测试**：Wave48–Wave73 累计新增约 **167 例**，每轮均同时执行相邻回归（LLM / 审计 / 归档 / 单点登录 / 数据追踪），全绿后提交。
- **部署后验证**：每轮构建 + 重启后使用 curl 验证新端点（含 400/403 业务校验与响应头），关键 UI 变更使用 Playwright 1600×960 视口实测（Wave61 布局、页面标记、流式响应等）。
- **LLM 实测**：以本地 HTTP / SSE mock 服务作为 OpenAI 兼容端点，验证 `/llm-config/test`、`/test-stream`、`/chat-dba/ask`、`/chat-dba/ask-stream`、`/text2-sql/generate` 的 `engine=llm` 链路、401 与超时降级 `engine=rule`；不依赖真实外部凭据。

## 十一、兼容性与升级注意

- **菜单数量**：37 → 38 → 39 → 40 项，`sidebar.html` 与操作手册均须保持同步（`tools/check_manual_sync.py` 校验）。
- **无数据库结构变更**：新增能力均为 JSON 文件存储 / 内存统计 / 前端行为；重启会清空进程内 LLM 用量计数。
- **默认安全**：SSO / LDAP / 自动开通默认关闭；LLM 默认未启用时所有 AI 能力回退本地规则引擎（`engine=rule`）；只读角色对写操作返回 403，只读查询导出端点已加入 `RbacPolicy` 白名单。
- **旧接口兼容**：`DataTraceService.trace / exportCsv` 旧 3 参重载保持默认降序；`LlmGatewayService.chat / chatStream` 旧重载保持原行为，子类 FakeGateway 覆盖模式兼容。
- **部署**：静态资源改动需同步 `dbdatasync-web/src/main/resources` → `target/classes`；服务重启命令见 DEVELOPMENT_PLAN.md 约定。

## 十二、已知限制与后续计划

- LLM 网关实测依赖本地 mock，真实供应商凭据接入需在部署环境配置 `apiKey/apiUrl/model` 后通过 `/llm-config` 验证；
- LDAP 登录绑定已完成逻辑与失败路径测试，连通性需在具备真实 LDAP 目录的环境验证；
- LLM 用量为进程内统计（重启清零），无持久化；
- 后续方向：SSO 登录失败审计与账号映射规则扩展、数据追踪筛选条件记忆、导出任务进度百分比、归档定时执行历史告警等（见 DEVELOPMENT_PLAN.md 末尾“下一步”）。

---

## 附录：Wave48–Wave73 迭代一览

| Wave | 日期（2026） | 交付能力 | 新增测试 |
| --- | --- | --- | --- |
| 48 | 12-27 22:38 | 对比抽样比例；数据归档（菜单 38）；ChatDBA 多轮会话 | 14 |
| 49 | 12-28 00:31 | 数据归档定时化（cron）；回滚执行审计（ROLLBACK） | 19 |
| 50 | 12-28 01:06 | 审计 CSV 导出；归档执行历史 | 10 |
| 51 | 12-28 01:36 | LLM 网关端到端实测；审计导出分页与时间窗校验 | 13 |
| 52 | 12-28 02:06 | 单点登录配置中心（菜单 39）；审计异步导出任务 | 17 |
| 53 | 12-28 03:33 | OIDC 单点登录登录闭环 | 10 |
| 54 | 12-28 04:03 | LDAP 用户登录绑定；登录失败审计 | 6 |
| 55 | 12-28 06:01 | 审计按状态筛选；SSO 账号映射规则（usernameClaim / stripDomain） | 8 |
| 56 | 12-28 07:04 | LLM 流式问答（SSE）；审计按动作筛选 | 6 |
| 57 | 12-28 07:35 | SSO 自动开通默认角色策略 | 6 |
| 58 | 12-28 09:00 | 审计统计摘要；defaultRole operator 别名 | 7 |
| 59 | 12-28 09:06 | 审计统计导出与 days 参数；LLM 流式总时长保护 | 7 |
| 60 | 12-28 09:35 | 审计导出任务失败重试；审计查询排序 | 3 |
| 61 | 12-28 09:46 | UI 修复：补齐 dash-span-12 / stat-strip 占位样式（6 工具页） | 0（Playwright 验证） |
| 62 | 12-28 10:08 | 数据追踪（菜单 40）；导出任务 7 天过期清理 / 手动清理 | 5 |
| 63 | 12-28 10:35 | 数据追踪 CSV 导出；导出任务过期清理定时化 | 4 |
| 64 | 12-28 11:05 | 数据追踪事件关联跳转；SSO 会话与安全策略只读摘要 | 3 |
| 65 | 12-28 11:36 | LLM 流式能力探针；流式客户端断开取消 | 6 |
| 66 | 12-28 12:07 | LLM 多模型场景路由（chatModel / text2SqlModel） | 3 |
| 67 | 12-28 12:35 | 场景模型探针与生效模型展示；导出任务批量重试 | 4 |
| 68 | 12-28 13:05 | LLM 回答回显模型；数据追踪跳转预填工单关键词 | 3 |
| 69 | 12-28 13:35 | LLM 用量统计；导出任务活跃期自动轮询 | 1 |
| 70 | 12-28 14:08 | LLM 用量按模型拆分与重置；ETL 对象定位预填 | 2 |
| 71 | 12-28 14:40 | LLM 用量按日统计；导出任务最大尝试次数 | 4 |
| 72 | 12-28 15:17 | LLM 用量 CSV 导出；数据追踪时间线排序 | 4 |
| 73 | 12-28 15:44 | LLM 用量按场景统计；排序偏好记忆 | 2 |
| **合计** | | | **167** |
