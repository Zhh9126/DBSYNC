# DBDataSync 产品白皮书

> 版本：2.1.4 ｜ 内置手册基线 Wave34 ｜ 更新日期：2026-12-27 ｜ 文档性质：产品与技术白皮书

---

## 0. 交付摘要章索引（Wave138 盘点，2026-12-30）

> 本白皮书自第 51 章起为逐 Wave 交付摘要（103 章，Wave35-137，每 Wave 一章）；此索引按主题域分组直达（对照规则见下）。

| 主题域 | Wave 范围（章号 = Wave + 16） | 主题域 | Wave 范围 |
| --- | --- | --- | --- |
| ETL/管道/设计系统 | Wave35-47（章 51-63） | 对比抽样/归档/ChatDBA | Wave48-55（章 64-71） |
| SSO/审计深化 | Wave56-63（章 72-79） | LLM 网关/流式/多模型/用量 | Wave64-77（章 80-93） |
| 连接器/分片迁移 | Wave78-86（章 94-102） | 失败重推闭环 | Wave87-95（章 103-111） |
| 真机回归/结构 DDL | Wave96-106（章 112-122） | 重推服务端化/历史/导出 | Wave107-112（章 123-128） |
| 进度/导出体验 | Wave113-117（章 129-133） | 行数/联合/回归/手册专章 | Wave118-125（章 134-141） |
| 校验五环/建议/创建/回流 | Wave126-130（章 142-146） | 巡检体系/自愈/索引 | Wave131-138（章 147-154） |

> 精确对照：**摘要章号 = Wave 号 + 16**（Wave35 起每 Wave 一章、全程一致——`tools/check_doc_index.sh` 自动校验）；DEVELOPMENT_PLAN 交付节为另一编号体系（Wave35 起节 13），按 Wave 号跨档检索。

---

## 1. 产品概述

### 1.1 产品定位

DBDataSync（简称 dbs）是一款开源的**通用数据同步中间件**，以「组合驱动、任意搭配」为设计理念，支持关系型数据库、非关系型数据库、消息队列、文件、HTTP 等异构数据源之间的双向数据同步，覆盖**全量迁移、增量实时同步（CDC）、整库迁移、数据对比、数据血缘、性能监控、告警通知**等企业级数据集成场景。

产品坚持开箱即用：**默认内置 SQLite 元库**（`data/DBDataSync.db`，WAL 模式）+ Web 可视化控制台 + 内置离线操作手册，无需额外部署中间件；既可解压 ZIP 包直接运行，也可用离线 Docker 镜像一条 `docker run` 启动（镜像自带 JRE 8，目标机无需安装 Java）。

### 1.2 核心价值

- **异构互联**：20+ 连接器开箱即用，任意组合「库 → 库」「库 → 消息队列」「消息队列 → 库」等同步拓扑。
- **全量 + 增量一体**：支持全量、增量、全量+增量三种同步方式，增量阶段自动捕获位点，先全量后增量的流程无缝衔接。
- **实时可控**：实时监控同步运行状态、TPS、统计结果，失败数据可查询、可重试、可订正。
- **强一致与高吞吐兼顾**：提供同步（SYNC，单线程串行，强一致）与异步（ASYNC，多线程并发写，高吞吐）两种执行模式，按业务场景自由切换。
- **可扩展**：SPI 连接器机制 + 转换插件热加载，业务定制零门槛。
- **离线自足**：ZIP 包与 Docker 镜像均自带全部依赖、JDBC 驱动、前端资源与操作手册；完全断网可运行（已在 `--network none` 容器实测）。
- **记录可追溯**：成功/全量事件明细默认落库，慢 SQL、内容外置块、结构变更、切流快照、链路健康快照统一写入运行态账本，重启与升级后仍可查。

---

## 2. 核心特性

| 能力 | 说明 |
|------|------|
| 多源连接 | 支持 MySQL、Oracle、SQLServer、PostgreSQL、达梦、金仓、OceanBase、TiDB、Doris、StarRocks、ClickHouse、DuckDB、H2、SQLite、MongoDB、Redis、Elasticsearch、Kafka、RocketMQ、File、Http 等 20+ 数据源 |
| 三种同步方式 | 全量（FULL）、增量（INCREMENT）、全量+增量（FULLINCREMENT，先全量后增量） |
| 两种执行模式 | 同步 SYNC（单线程串行、强一致）、异步 ASYNC（多线程并发写、高吞吐） |
| 两种增量监听 | LOG（日志/CDC 解析）、TIMING（定时轮询） |
| 字段级映射 | 同名映射、同行映射、手动编辑，支持过滤条件（9 种运算符）、字段转换（29 种规则，含 9 条脱敏规则） |
| 插件扩展 | 自定义转换插件上传热加载，同步转换逻辑灵活扩展 |
| 引擎 | 表级/SQL级数据同步，LL(1) 词法 SQL 引擎 + Insert/Update/Delete SQL 生成；支持多线程并发执行、目标端 group commit 批量写；可作为嵌入式 SDK 集成到任意 Java 应用 |
| 整库迁移 | 一键复制整个数据库：自动建库建表（A）+ 数据迁移 + 一键接续增量（B）+ 实例级一键全库映射（C）+ 新表自动发现（D），策略组合见 §4.2 |
| 数据对比 | 独立一级菜单；结构 / 行数据 / 索引 / 触发器 / 函数差异校验；全量逐行与抽样两种模式；差异自动生成修复 SQL（INSERT/UPDATE/DELETE，BLOB 十六进制字面量）；自动订正（默认关闭，显式开启）与手动订正、反向扫描清理；周期对比（cron）；整库迁移完成后一键创建对比任务 |
| 数据血缘 | 自动采集同步映射关系，可视化「源 → 目标」数据流，支持库级/表级粒度与连接器筛选 |
| 性能监控 | CPU/内存/磁盘/TPS 实时监控、同步数据与日志查询、失败重试管理 |
| 告警通知 | 邮件、HTTP、企业微信、钉钉多渠道告警，支持失败数据、连接离线、停止驱动等场景 |
| 定时调度 | 内置任务调度器，cron / interval 定时策略，支持时间占位符（如 `$timestamp_begin/end$`） |
| OpenAPI | 统一开放网关，API 密钥 + JWT + IP 白名单 + 时间戳防重放 + RSA 加解密 |
| 配置导入导出 | 全量配置打包导出 / 导入热刷新，环境迁移便捷 |
| 迁移评估工具组 | 只读 SQL 控制台、SQL 工单（规范审核与审批执行）、SQL 兼容扫描（含改写草稿）、DDL 变更辅助（复合/分区子句识别）、整库迁移性能建议与成本统计、慢 SQL 采集、逻辑导入导出、DBLink 查询 |
| 数据安全与开发辅助 | 9 条内置脱敏转换规则（手机号 / 身份证 / 姓名 / 邮箱 / 银行卡 / 保留前后位 / 固定值替换 / SHA-256 哈希 / 整值掩码，同步写入前生效）；敏感字段识别建议（10 类字段、S2–S5 级别，`POST /sensitive/suggest`、`GET /sensitive/rules`）；只读 SQL 控制台（单条只读查询、行数/超时限制、结果表格、最近 200 条执行历史，`/sql-console`）；按 Apple HIG 重构的浅/深色界面 |
| SQL 工单与规范审核 | 规范审核规则引擎（阻断/警告/提示三级）；工单状态机 PENDING→APPROVED→EXECUTED/FAILED，支持驳回与取消；管理员/操作员审批执行，提交人自审标注；文件存储 `data/sql-tickets.json`；页面 `/sql-ticket` 含审核预览、详情、审批与执行 |
| ETL 管道编排 | 借鉴 EasyETL 积木理念：SQL 步骤 DAG 编排，拓扑校验（重复/缺失/自依赖/环检测），按拓扑顺序单连接执行，失败后后续步骤跳过；`/etl-pipeline` 页面与接口；文件存储 `data/etl-pipelines.json` |
| 切换与治理 | 切流编排（真实动作成功才推进相位）、链路健康、结构变更历史、超大内容外置、告警通知，均可单独使用并在平台留痕 |
| 运行态统一账本 | `DBDataSync_runtime_ledger` 汇总慢 SQL / 外置块 / 结构变更 / 切流 / 链路健康快照，配合事件明细分表，重启不丢 |
| 开箱即用 | 默认内置 SQLite 元库（可回退 H2 / 切换 MySQL），ZIP 解压即用或离线 Docker 镜像一条命令启动，默认端口 18686 |

---

## 3. 功能架构

```text
┌─────────────────────────────────────────────────────────────┐
│                       Web 控制台（Thymeleaf + Tailwind）      │
│   仪表盘 │ 连接管理 │ 数据同步 │ 数据库同步 │ 数据对比 │ 血缘    │
│   监控 │ 告警 │ 插件 │ 配置 │ 用户 │ 系统 │ OpenAPI           │
├─────────────────────────────────────────────────────────────┤
│                       业务服务层（biz）                        │
│   MappingService  TableGroupService  SyncService            │
│   ValidateSyncService  DatabaseSyncService  LineageService  │
│   NoticeService  PluginService  UserConfigService ...       │
├─────────────────────────────────────────────────────────────┤
│                   任务调度与同步引擎（manager）                 │
│   FullPuller（全量：分页游标 + 断点续传 + 表级并发）            │
│   IncrementPuller（增量：LOG 解析 / TIMING 轮询 + 失败重试）   │
│   FullIncrementPuller（全量+增量：位点捕获无缝衔接）            │
│   执行模式：SYNC 串行 / ASYNC 并发（FullPuller.getWriteExecutor）│
├─────────────────────────────────────────────────────────────┤
│                    解析与插件层（parser / plugin）             │
│   SQL 解析 │ 配置解析 │ Picker 字段选择 │ 转换/过滤/插件 SPI     │
├─────────────────────────────────────────────────────────────┤
│              连接器层（connector，SPI 机制）                   │
│   MySQL Oracle SQLServer PG DM Kingbase OceanBase TiDB ...  │
├─────────────────────────────────────────────────────────────┤
│              存储层（storage / sdk，默认 SQLite）              │
│   config │ user │ connector │ table_group │ meta │ log │    │
│   task │ task_detail │ lineage │ 全部 DBDataSync_ 前缀        │
└─────────────────────────────────────────────────────────────┘
```

---

## 4. 功能详解

### 4.1 数据同步（核心模块）

数据同步是整个产品的核心，围绕「映射表 → 字段映射 → 过滤/转换/插件 → 定时调度 → 运行管理」的完整链路展开。

#### 4.1.1 同步方式

| 方式 | 说明 |
|------|------|
| 全量（FULL） | 将源表数据一次性全量同步到目标表，支持分页游标读取与断点续传 |
| 增量（INCREMENT） | 持续监听源端数据变更，实时同步新增/修改/删除/DDL 事件 |
| 全量+增量（FULLINCREMENT） | 先捕获源端位点，执行全量同步，再从位点启动增量，全程无缝隙 |

#### 4.1.2 执行模式

| 模式 | 实现 | 适用场景 |
|------|------|---------|
| 同步（SYNC） | 单线程串行写入（`Runnable::run`） | 对一致性要求高、数据量可控的场景 |
| 异步（ASYNC） | 多线程并发写入（固定线程池 2~4，daemon 线程） | 大数据量、追求吞吐的场景 |

> 说明：当同步批次大小（batchNum）小于单批读取量（readNum）时，异步模式会将一批数据拆分为多个并发写任务，最大化写入吞吐；实际并发度受 batchNum 控制。

#### 4.1.3 增量监听类型

| 类型 | 说明 |
|------|------|
| LOG（日志/CDC） | 解析源端日志（如 MySQL binlog、MongoDB oplog、Redis 增量等）实现变更捕获 |
| TIMING（定时轮询） | 按 cron / interval 定时抽取源端增量数据，可配置时间占位符 |

#### 4.1.4 字段映射

- **同名映射**：源目标字段名一致时一键生成映射关系。
- **同行映射**：按字段顺序自动对齐。
- **手动编辑**：行内修改 / 弹窗编辑任意源→目标字段对。
- **清空 / 重新生成**：支持一键重建映射。

#### 4.1.5 过滤条件

支持 9 种运算符：等于、不等于、大于、小于、大于等于、小于等于、`like` 模糊、`in` 集合、`is null / is not null`，可对源表数据按条件过滤后同步。

#### 4.1.6 字段转换

内置 20 种转换规则，按字段粒度配置：

- **取值类**：默认值、UUID、系统时间戳 / 日期
- **时间类**：Timestamp 转 Date / 中国标准时间 / Long，Long 转 Timestamp，String 转 Timestamp / 自定义格式日期
- **类型类**：Number 转 String、Byte[] 转 String
- **字符串类**：替换、前面/后面追加、去首/尾字符、截取 N 字符、清空

#### 4.1.7 插件扩展

- 上传自定义转换插件（jar），系统自动热加载。
- 同步过程中按表映射粒度挂载插件，`PluginExtInfo` 传递插件参数。
- 支持下载官方插件开发包（模板工程）快速开始二次开发。

#### 4.1.8 定时调度

- 增量 TIMING 模式支持 cron 表达式调度：`[秒] [分] [小时] [日] [月] [周]`。
- 内置时间占位符：`$timestamp_begin/end$`、`$date_begin/end$`、`$date_yes_begin/end$`、`$timestamp_yes_begin/end$` 等，自动替换为实际时间窗口。
- 全量模式亦可配置定时触发。

#### 4.1.9 同步事件开关

可独立启用/配置：修改（U）、插入（I）、删除（D）、DDL 事件，按需选择增量同步的事件类型。

#### 4.1.10 运行管理

- **启动 / 停止 / 复制 / 删除**：任务生命周期完整管理。
- **运行日志与事件**：同步事件页展示各表映射的执行明细。
- **同步统计**：每个表映射独立汇总成功/失败/总数（Meta 指标）。
- **失败处理**：失败数据可在监控模块查询详情并手动重试 / 同步。
- **预加载续跑**：系统重启后自动恢复运行中任务的同步进度。

### 4.2 数据库同步（整库迁移）

- **库级映射**：以「源库 → 目标库」为单位配置，支持选择库 + Schema。
- **结构迁移**：`enableCopySchema` 开关，`overwriteSchema` 控制目标已存在时的覆盖策略。
- **数据迁移**：`enableCopyData` 开关，`overwriteData` 控制数据覆盖策略。
- **明细追踪**：按「结构迁移（TABLE_SCHEMA）/ 数据迁移（ROW_DATA）」两阶段记录迁移结果明细，可滚动分页预览源库表清单。
- **独立任务管理**：整库迁移作为独立任务类型（DATABASE_SYNC），支持增删改查、启停与结果查看。
- **自动建库建表（A）**：目标库/目标表缺失时自动创建（MySQL 建库 + 按源端 DDL 建表，其余目标端建表），先建库再读元数据，避免连接池回退默认库。
- **一键接续增量（B）**：整库迁移完成后，列表页对已完成任务一键生成同库映射的增量驱动（Mapping），自动按同名字段建表映射与字段映射，创建即连 binlog/CDC 位点，`mappingIds` 回写任务可追溯；重复创建幂等提示。
- **实例级一键全库映射（C）**：新增映射时一键枚举源实例全部业务库（内置系统库过滤 + 排除库/已选库去重），批量生成「源库 → 目标库」映射卡片。
- **新表自动发现（D）**：`enableAutoDiscover` 开启后，任务每次启动扫描源端各库表清单，发现源端新增表自动建目标表（配合复制表结构）追加表映射并参与本轮迁移；视图与元数据不可读对象自动跳过，发现失败不阻断既有映射迁移。
- 详细对标与实现边界见 `E:\DBSYNC\reports\SEATUNNEL_ALIGN_MATRIX.md`。

### 4.3 数据对比（独立一级菜单）

> 对比（检测差异）与订正（修改数据）解耦：默认纯对比，只输出差异与修复 SQL；订正为差异发现后的显式动作。

- **校验范围可配**：表结构（enableSchema）、行数据（enableRowData）、索引（enableIndex）、触发器（enableTrigger）、函数（enableFunction）。
- **对比模式**：`full` 全量逐行（精确定位差异）；`sample` 抽样对比（`sampleStep` 每页跳读步长，大表快速健康检查，不定位具体行，抽样模式禁用自动订正）。
- **修复 SQL 自动生成**：每条差异携带可直接执行的 SQL——目标缺失→INSERT、数据不一致→UPDATE（源值覆盖差异列）、目标多余→DELETE；BLOB 生成 0x 十六进制字面量，字符串值自动转义。
- **差异订正**：单条差异「手动订正」（`manualRevise`，系统直接修正目标端数据）；创建任务时显式开启 `enableSync` 后，对比发现差异即自动订正（默认关闭）。
- **反向扫描**：`enableReverseScan` 检查目标库中源端不存在的多余行（批量 IN 存在性检查），`enableReverseSync` 自动清理。
- **周期对比**：触发方式 once / cron（timing），可按天/周自动执行。
- **一键对比**：整库迁移任务完成后，`POST /database-sync/createValidateSync` 或列表「一键数据对比」按钮，按迁移任务全部映射自动创建对比任务。
- **结果明细**：分页查看对比结果，单条差异详情展开（字段级 源值/目标值/差异说明 + 修复 SQL）。

### 4.4 数据血缘

- **自动采集**：同步映射创建/运行时自动构建库级、表级血缘边（`LineageEdge`），无需人工维护。
- **可视化**：「源 → 目标」数据流关系表 + 连接器统计卡片。
- **筛选维度**：粒度筛选（库级 DATABASE / 表级 TABLE / 全部）、连接器筛选（源/目标）。
- **生命周期**：删除同步任务时自动清理关联血缘数据。

### 4.5 性能监控

- **主机指标**：CPU 使用率、内存已用/空闲/总共、磁盘空间、系统运行环境（基于 Spring Boot Actuator + OSHI）。
- **实时曲线**：每 5s 采集 CPU/内存/磁盘历史数据（60 个采样点滚动）。
- **TPS 监控**：全量/增量同步 TPS 实时指标。
- **同步数据查询**：分页查询同步成功/失败数据，支持按需查看单条字段详情。
- **日志管理**：同步日志查询、一键清空。
- **失败重试**：重试列表页查看失败记录并手动重新同步。
- **清理策略**：每 30s 自动清理过期数据与日志（过期时间可在系统配置中设置）。

### 4.6 告警通知

- **通知渠道**：邮件（EMAIL）、HTTP、企业微信（WE_CHAT）、钉钉（DING_TALK）。
- **告警场景**：同步任务出现失败数据、驱动停止、连接离线、数据对比差异、系统消息。
- **通知类型**：测试消息、连接离线、同步任务失败记录、手动停止、数据对比差异、授权异常/到期提醒/已过期。
- **发送频率**：立即发送（IMMEDIATE）或周期发送（INTERVAL，cron 调度）。
- **测试能力**：保存配置后一键发送测试消息验证渠道可用性。

### 4.7 插件管理

- 插件上传（jar），自动校验并拷贝至插件目录，上传即热加载。
- 插件与 JDBC 驱动关联扫描，已加载连接器（驱动）列表可视化展示。
- 提供官方开发包下载，快速开始自定义转换插件开发。

### 4.8 连接管理

- **连接器类型**：MySQL、PostgreSQL、SQLite、SqlServer、Oracle、达梦 DM8、人大金仓 Kingbase、OceanBase、OceanBase(Oracle 模式)、TiDB、Doris、StarRocks、ClickHouse、DuckDB、H2、MongoDB、Redis、Elasticsearch、Kafka、RocketMQ、File、Http。
- **操作能力**：新增 / 编辑 / 复制 / 删除，支持分页搜索。
- **测试连接**：一键校验连接可用性。
- **健康状态**：连接健康状态自动刷新（每 10s）。
- **元数据浏览**：远程获取数据库 / Schema / 表列表，供选表使用。
- **位点信息**：获取增量同步位点，支撑断点续传。

### 4.9 配置管理

- **导出**：将系统全量配置打包导出为 zip（包含 system、user、connector、mapping、tableGroup、meta、task 等），雪花 ID 命名。
- **导入**：上传 zip 一键导入并热刷新，自动记录导入日志。
- **体积预估**：导出前展示各配置模型的条目数与体积估算。

### 4.10 用户与权限

- **角色模型**：管理员（admin）、普通用户（user）。
- **权限控制**：仅管理员可新增/删除/查看全部用户，普通用户仅能修改/查看本人信息。
- **密码安全**：登录密码升级为 BCrypt 强哈希，旧 SHA1 用户平滑迁移。

### 4.11 系统管理

- **系统参数**：
  - 同步数据 / 系统日志 / 日志文件过期时间（天）
  - 是否记录同步成功 / 失败数据、失败日志最大长度、是否记录全量数据
  - 是否启用水印及水印内容
  - 表执行器上限数、是否打印 trace、是否开放 OpenAPI
- **安全配置**：
  - RSA 密钥生成（可指定密钥长度）
  - OpenAPI API 密钥生成（一次性明文返回，安全保存）
  - JWT 密钥管理
  - IP 白名单（`IpWhitelistConfig`）

### 4.12 OpenAPI 集成

- **统一网关**：`/openapi/v1/**` 自动转发至内部 `connector/**`、`mapping/**`、`tableGroup/**` 等接口，外部系统零门槛集成。
- **认证流程**：`/openapi/auth/login`（API 密钥换取 JWT Token，有效期 7200s）→ `/openapi/auth/refresh` 刷新。
- **安全防护**：IP 白名单校验、JWT 校验、时间戳 + nonce 防重放、RSA 加解密（支持公网/内网场景）、请求参数解密。

---

## 5. 支持的连接器

| 连接器 | 数据源 | 目标源 | 支持版本（含以下） |
|--------|:---:|:---:|-------------------|
| ClickHouse | ✔ | ✔ | 22.x+ |
| Dameng（达梦） | ✔ | ✔ | DM8 |
| Doris | ✔ | ✔ | 1.2.x+ |
| DuckDB | ✔ | ✔ | 1.5.x |
| Elasticsearch | ✔ | ✔ | 6.0.0 ~ 8.15.3 |
| File | ✔ | ✔ | *.txt, *.unl |
| H2 | ✔ | ✔ | 2.2.x |
| Http | ✔ | ✔ | HTTP/1.1 |
| Kafka | ✔ | ✔ | 2.10-0.9.0.0+ |
| Kingbase（金仓） | ✔ | ✔ | V8 |
| MongoDB | ✔ | ✔ | 4.2+ |
| MySQL | ✔ | ✔ | 5.7.19+ |
| OceanBase | ✔ | ✔ | 3.x+ |
| OceanBase(Oracle 模式) | ✔ | ✔ | 3.x+ |
| Oracle | ✔ | ✔ | 10g ~ 19c |
| PostgreSQL | ✔ | ✔ | 9.5.25+ |
| Redis | ✔ | ✔ | 源（增量 CDC）5.x~7.x；目标 2.6+ |
| RocketMQ | ✔ | ✔ | 4.9.x+ |
| Sqlite | ✔ | ✔ | 2+ |
| SqlServer | ✔ | ✔ | 2008+ |
| StarRocks | ✔ | ✔ | 2.5+ |
| TiDB | ✔ | ✔ | 5.x+ |
| SQL | ✔ | | 支持以上关系型数据库 |

> 连接器通过 SPI 机制注册，支持扩展新数据源类型。

---

## 6. 技术架构

| 层次 | 说明 |
|------|------|
| 后端 | Spring Boot 2.5 + Maven 多模块工程 |
| 前端 | Thymeleaf 服务端渲染 + Tailwind CSS + FontAwesome |
| 存储 | 默认内置 SQLite（`./data/DBDataSync.db`，WAL + busy_timeout，`DBDataSync_` 前缀表）；可回退 H2 或切换 MySQL，见 `conf/application.properties` |
| 调度 | 内置任务调度器（`ManagerFactory` / `AbstractPuller`），cron / interval 策略 |
| 引擎 | FullPuller（全量：分页游标 + 断点续传 + 表级并发）；IncrementPuller（增量：LOG 解析 / TIMING 轮询 + 自动恢复重试）；FullIncrementPuller（全量+增量：位点捕获无缝衔接） |
| 并发 | 执行模式双轨：SYNC 串行（强一致）/ ASYNC 并发写（高吞吐）；全量表级并发控制（threadNum） |
| 扩展 | SPI 连接器机制 + 插件热加载 + OpenAPI 开放网关 |
| 安全 | RSA 加密、JWT、IP 白名单、防重放（timestamp + nonce）、BCrypt 密码 |

**模块划分**：

```text
DBDataSync
├── dbdatasync-web          # Web 层：控制器、前端页面、OpenAPI 网关
├── dbdatasync-biz          # 业务逻辑层：各领域服务实现
├── dbdatasync-common       # 通用工具、常量、公共类
├── dbdatasync-connector    # 连接器集合（20+ 数据源，SPI 注册）
├── dbdatasync-manager      # 调度管理：同步引擎、任务调度、续跑恢复
├── dbdatasync-parser       # SQL/配置解析、Picker 字段选择
├── dbdatasync-plugin       # 插件机制（自定义同步转换）
├── dbdatasync-sdk          # SDK：模型定义、存储接口、SPI 扩展点
├── dbdatasync-storage      # 存储层：SQLite（默认）/ H2 / MySQL 元库适配
└── docker                  # 离线 Docker 镜像构建资产（基座 + 增量应用层 + 容器启动脚本）
```

---

## 7. 部署与安装

### 7.1 环境要求

| 部署方式 | 目标机要求 |
|---|---|
| **方式一：离线 Docker 镜像（推荐）** | Docker 20.10+，2GB+ 内存；**无需 Java、无需公网** |
| 方式二：ZIP 发行包 | **JRE/JDK 8 是硬要求**（`-Djava.ext.dirs` 在 JDK 9+ 已移除），2GB+ 内存 |
| 方式三：源码构建 | JDK 8 + Maven 3.6+，本地 Maven 仓库已备齐依赖（可离线构建） |

- 端口：默认 `18686`（HTTP，SSL 默认关闭）。启动前 `unset SERVER__PORT SERVER_PORT`，避免环境变量被 Spring Boot 识别为 `server.port` 而改绑随机端口。
- 浏览器：Chrome / Edge / Firefox 现代版本。
- 默认账号 `admin / admin`，**首次登录请立即在【系统管理 → 用户管理】修改密码**。

### 7.2 方式一：离线 Docker 镜像（推荐）

镜像内置 JRE 8、全部 Java 依赖、各数据库 JDBC 驱动、前端静态资源与内置离线操作手册；已在 `--network none` 完全断网容器中验证启动与 Web 全链路。

**① 获取镜像**

```bash
# A. 可访问镜像仓库
docker pull ghcr.io/zhh9126/dbdatasync:2.1.4-sqlite-20261112   # 也可用 :latest

# B. 完全离线：把离线包拷到目标机后加载
docker load -i DBDataSync-2.1.4-sqlite-docker-offline.tar.gz
```

**② 启动（务必挂载数据卷）**

```bash
docker run -d \
  --name dbdatasync \
  --restart=unless-stopped \
  -p 18686:18686 \
  -e TZ=Asia/Shanghai \
  -e DBS_HEAP_MAX=1024m \
  -v dbdatasync-data:/app/DBDataSync/data \
  -v dbdatasync-conf:/app/DBDataSync/conf \
  -v dbdatasync-logs:/app/DBDataSync/logs \
  -v dbdatasync-plugins:/app/DBDataSync/plugins \
  ghcr.io/zhh9126/dbdatasync:2.1.4-sqlite-20261112
```

> **数据安全（重要）**：镜像声明了 `data` / `conf` / `logs` / `plugins` 四个 VOLUME。不加 `-v` 时 Docker 会创建匿名卷，`docker rm` 后重新 `docker run` 数据会丢；生产环境必须使用命名卷或宿主机目录。`conf` 被空目录覆盖时，启动脚本会自动从镜像内 `/app/default-conf/` 恢复默认配置。
> 镜像是干净发行版（空元库），**不含任何现网数据**；旧环境数据靠挂载原 `data/` 卷或执行 H2→SQLite 迁移导入。

可用环境变量：`DBS_HEAP_MIN`（默认 256m）、`DBS_HEAP_MAX`（默认 1024m）、`DBS_DIRECT_MEM`（默认 256m）、`DBS_JAVA_OPTS`（追加 JVM 参数）。

**③ 验证**

```bash
docker logs -f dbdatasync | grep -E 'SqliteStorageService init|sqlite storage schema ready|runtime ledger target|Tomcat started'
curl -I http://127.0.0.1:18686/login.html      # 期望 200
```

浏览器访问 `http://<服务器IP>:18686`；内置操作手册 `http://<服务器IP>:18686/manual`（菜单【系统管理 → 操作手册】），离线可查，含第 19 章全功能逐步实操与 19.11 SQLite 元库迁移。

**④ 旧版 H2 数据迁移与备份**

```bash
# 停服后，把旧 data/ 挂到容器 /app/DBDataSync/data，再执行（镜像内已预编译迁移器，无需 javac）
docker exec -it dbdatasync bash /app/DBDataSync/tools/h2_to_sqlite.sh
```

备份必须**停服后**进行；SQLite WAL 模式下 `.db` / `.db-wal` / `.db-shm` 三文件与 `conf/application.properties` 要一起备份，不能只拷 `.db`。详见手册 19.11。

**⑤ 镜像构建（可复现）**

```bash
bash docker/build-image.sh
```

采用「基座 + 增量应用层」：先构建 `dbdatasync-base:8`（本地 slim 基础镜像 + 随包 JRE 8），再 `FROM dbdatasync-base:8` 只 `COPY` 应用层，全程零联网；后续升级只重建应用薄层。构建资产见 `docker/`（Dockerfile.base / Dockerfile.app / startup-docker.sh / build-image.sh）。

### 7.3 方式二：ZIP 发行包（解压即用）

仓库内已内置一键打包脚本与 Maven Assembly 描述符（`dbdatasync-web/src/main/assembly/assembly-zip.xml`）：

```bash
# Windows：仓库根目录执行（需先装好 JDK 1.8+ 与 Maven 3.6+ 并配好 PATH）
build.cmd
# Linux / macOS
./build.sh
```

执行过程：

1. `./build.sh` 先跑内置手册同步校验 `tools/check_manual_sync.py`，再全模块编译打包（默认执行单测与真库全链路 E2E，约 3–6 分钟）；
2. Web 模块 Assembly 自动打出部署包并移动到仓库根目录：**`DBDataSync-2.1.4-bin.zip`**；
3. 目录结构（解压即用）：

```text
DBDataSync-2.1.4/
├── bin/          # startup.bat（Windows）/ startup.sh（Linux）/ stop.sh / startup-docker.sh
├── lib/          # 全部依赖 jar（含各数据库 JDBC 驱动，现场无需联网）
├── conf/         # application.properties（默认 type=sqlite）、dbdatasync.p12
├── plugins/      # 转换插件目录
├── jre8/         # 可选：内嵌 JRE 8（Windows offline 包自带；通用包需自备）
├── data/         # 首次启动自动创建：SQLite 元库 DBDataSync.db（含 -wal/-shm）
└── README-OFFLINE.md
```

4. 启动与访问：
   - Windows：执行 `bin\startup.bat`（自动识别同级 `jre8`）；
   - Linux：`bin/startup.sh` 启动、`bin/stop.sh` 停止；
   - 浏览器访问 `http://127.0.0.1:18686`，默认账号 `admin / admin`；日志出现 `Tomcat started on port(s): 18686` 即成功；
   - 从旧版 H2 升级：停服后执行源码仓库的 `bash tools/h2_to_sqlite.sh <安装目录>`，详见手册 19.11。

> 目标机没有 Java 8 时，把对应平台 JRE 8 解压为 `DBDataSync-2.1.4/jre8/` 即可。更省事的做法是直接用 §7.2 的 Docker 镜像（自带 JRE 8）。

### 7.4 方式三：源码开发调试

```bash
git clone https://github.com/Zhh9126/DBSYNC.git
cd DBSYNC
./build.sh                                  # 产出 DBDataSync-{version}-bin.zip
mvn -f dbdatasync-web/pom.xml spring-boot:run
```

> 修改 `dbdatasync-*` 子模块源码后需先 `mvn install`（建议 `clean install`）更新本地仓库再启动 Web 模块，避免加载旧 class。交付环境请使用 ZIP 包或 Docker 镜像，不要在现场联网执行 Maven 构建。

---

## 8. 快速开始

以「MySQL → SQLite」全量同步为例：

1. **登录系统**：访问 http://127.0.0.1:18686，使用 admin/admin 登录。
2. **创建连接**：进入「连接管理」，分别新增 MySQL（源）与 SQLite（目标）连接器，保存并「测试连接」。
3. **新建映射**：进入「数据同步 → 新增」，选择源/目标连接器与库，配置同步方式（全量/增量/全量+增量）与执行模式（同步/异步）。
4. **选择表**：刷新表列表，添加源表与目标表，生成字段映射。
5. **配置增强**（可选）：添加过滤条件、字段转换规则、挂载转换插件、配置定时调度。
6. **启动同步**：点击「启动」，在监控页查看同步进度、TPS 与失败记录；如有失败数据可手动重试。

---

## 9. 版本升级说明

- 旧版本（dbsyncer）升级到 DBDataSync 后，启动时自动将元库中 `dbsyncer_` 前缀的系统表数据迁移至新前缀，历史同步配置、任务与日志无缝保留。
- **2026-11-12 起元库默认由 H2 切换为 SQLite**：旧 H2 数据不会自动进入 SQLite，必须**停服后**执行一次性迁移（`bash tools/h2_to_sqlite.sh`，容器版见 §7.2.4），否则新库为空；迁移逐表行数对账，不一致即报错。详见手册 19.11。
- 项目代码、接口、包名已统一由 `dbsyncer` 重构为 `dbdatasync`，请勿混用新旧依赖。
- 升级前备份 `data` 目录（SQLite 需 `.db` / `.db-wal` / `.db-shm` 三文件齐全；H2 为 `DBDataSync.mv.db`）与 `conf/application.properties`，并核对系统配置（含安全密钥）。

---

## 10. 启动前预检测（PreCheck，产品级能力）

同步任务启动前可对「表级同步（mapping）」与「整库同步（database-sync）」执行预检测：存在 ERROR 级问题时拒绝启动，WARN 级只提示不阻断。

| 规则码 | 级别 | 说明 |
|---|---|---|
| PC101 | ERROR | 字段类型不兼容（如 CLOB→INT、BLOB→VARCHAR） |
| PC102 | WARN | 有损/需转换的类型（如 TIMESTAMP→DATE、带小数 DECIMAL→INT），建议配置内置转换函数 |
| PC103 | WARN | 目标字段长度不足（字符串截断风险） |
| PC104 | ERROR | 增量同步缺主键（UPDATE/DELETE 无法按主键定位行，UPSERT 失效） |
| PC105 | WARN | 字段名命中目标库保留字 |
| PC107 | ERROR | 表组未配置字段映射（整库同步会按同名字段自动推断映射做检查，无法推断时降级为 WARN） |
| PC108 | WARN | varchar 字节/字符语义差异（Oracle/达梦按字节计数） |

- 前端入口：任务列表「预检测」按钮 + 结果弹窗（全局函数 `runPreCheck`，`/js/framework.js`；列表页 mapping 与 database-sync 均已接入）。
- 后端接口：`POST /mapping/precheck`、`POST /database-sync/precheck`；任务启动时强制校验（ERROR 拦截）。
- 复检闭环：预检测会现场刷新目标端表元数据，修复目标 DDL 后无需重启即可复检。

## 11. CDC 增量同步环境前置要求（实测基线）

| 源库 | CDC 机制 | 环境前置要求 |
|---|---|---|
| MySQL | binlog ROW | `binlog_format=ROW`、`binlog_row_image=FULL`、账号具备 REPLICATION SLAVE/CLIENT |
| PostgreSQL | 逻辑复制槽（pgoutput/wal2json） | `wal_level=logical` + REPLICATION 权限账号 |
| Kingbase ES V9 | syslogical_output（pgoutput 协议） | `wal_level=logical`（需重启数据库）+ 连接器扩展参数 `pluginName=syslogical_output` |
| Oracle | LogMiner | 归档模式 + 表级补充日志 + LogMiner 权限（EXECUTE_CATALOG_ROLE 等） |
| 达梦 DM8 | LogMiner（DM 兼容实现） | `ARCH_MODE=Y` 归档 + 归档日志覆盖水位区间。产品已内置达梦实时性机制（无需人工干预）：每轮轮询重建 mining 会话读取最新归档；空轮询且有 SCN 堆积时自动 `ALTER SYSTEM SWITCH LOGFILE` 使未归档提交尽快入档（限速切换，空闲库不切） |

> 达梦实测要点：V$LOGMNR_CONTENTS 只覆盖会话启动时已加入归档文件的存量内容（会话启动后的提交需等归档且重开会话才可见——产品已按每轮重开会话 + 自动切归档修复，实测 CDC 延迟 ≈6s）；V$LOGMNR_CONTENTS 中 COMMIT 行先于同事务 DML 行返回（按提交驱动转发需 ORDER BY SCN 语义，产品已内置）；redo SQL 携带 ROWID 谓词（产品已统一剥离，避免目标端 0 行命中）；DM 无 NO_ROWID_IN_STMT 等效启动项。

## 12. 运行诊断开关

JVM 参数 `-Ddbdatasync.logminer.rowdebug=true` 开启行级诊断日志（默认关闭），输出到 `app.log`：

- `[logminer-rowdebug]`：LogMiner 每行 scn/操作类型/表归属/事务 ID（CDC 断点定位必备）；
- `[cdc-delete-debug]`：DELETE redo SQL 解析后的行数据（Oracle/达梦连接器）；
- `[dm-writer-debug]` / `[writer-debug]`：目标端实际执行 SQL 与受影响行数。

`start_app.cmd` 默认不开启，需要时按脚本内注释启用并重启。

## 13. 离线部署合规说明

- 前端静态资源全部本地打包于 `dbdatasync-web`（`/js/...`、`/img/...`、内置 thymeleaf 模板），**无 CDN/公网字体/公网 JS 依赖**，纯内网可运行（已做无外链扫描核验）。
- 持久化默认使用内嵌 SQLite（`data/DBDataSync.db`，WAL 模式），无外部中间件依赖；升级/迁移前**停服后**备份 `data/` 目录（含 `-wal` / `-shm`）。
- 达梦/金仓/Oracle 等数据库 JDBC 驱动随连接器模块随包分发（如 `kingbase8-8.6.1`），现场无需联网拉取依赖。
- 离线 Docker 镜像把 JRE 8、全部运行依赖与内置手册一并打包，`docker load` 后 `docker run` 即可运行；已在 `--network none` 断网容器验证启动与 Web 全链路。
- 源码开发调试才需要本地 Maven + JDK 8；交付环境请用 ZIP 包或 Docker 镜像，不要在现场联网执行 Maven 构建。

## 14. 2026-10-18 更新摘要（本阶段交付）

- **S1–S5 同构库 CDC 矩阵全部实测 PASS**：MySQL→MySQL、PG→PG、Oracle→Oracle、达梦→达梦、金仓→金仓，全量 + 增量 insert/update/delete 端到端延迟 6–9s（含归档/轮询周期）。
- 达梦 LogMiner 兼容修复：ORDER BY SCN（事务转发语义）、TIMESTAMP/DATE 字面量解析、ROWID 谓词剥离；实时性修复（每轮重开会话 + 自动切归档 + 保守 SCN 推进），实测增量延迟 ≈6s 且不丢未归档提交。
- 金仓 V9 CDC 支持：`syslogical_output` 插件解码（`KingbaseSyslogicalOutputDecoder`）。
- 预检测全量回归通过；整库任务字段映射误报修复（PC107 自动按同名字段推断映射做类型检查）。
- 前端预检测 UI 全链路验证通过（列表按钮 + 通过/阻断两类结果弹窗）。
- **字段映射自动映射增强**：添加表映射自动按同名（忽略大小写）生成全部字段映射（主键自动识别）；字段映射页打开时若映射为空自动补齐，并列出未匹配字段提示条由用户手动修正；「同名映射」按钮忽略大小写。
- **新菜单「系统管理 → 操作手册」**：内置 14 章详细离线用户手册（连接参数、数据同步全流程、预检测、记录导出、整库迁移、增量前置条件、诊断开关、FAQ、离线部署）。
- **数据同步记录修复**：时间列由原始毫秒时间戳格式化为 `yyyy-MM-dd HH:mm:ss`（前端列表 + CSV 导出开始/结束时间），耗时列正确计算。
- **演示任务与记录保留交付**：S1_mysql2mysql_demo / S4_dm2dm_demo / S5_kb2kb_demo（全量+增量实测通过并保留记录）、整库 T4_pg2dm_wholeDB_demo（已完成）；「数据同步/数据同步记录/整库迁移」三页均有真实记录（详见 TEST_REPORT §12）。
- 测试记录与修复明细见 `E:\DBSYNC\reports\TEST_REPORT.md` 与 `E:\DBSYNC\reports\OPTIMIZATION_REPORT.md`。

---

## 15. 2026-10-19 更新摘要（整库迁移 A/B/C/D 产品化）

本轮以「对标 SeaTunnel 收费版（商业闭源）能力、源码级固化」为目标交付四项整库迁移能力，均经真机 E2E 验证：

- **A 自动建库建表**：目标库缺失时 `Runner` 先 `ensureTargetDatabase`（`CREATE DATABASE`）再读元数据，杜绝 Druid 池静默回退 URL 默认库；目标表缺失时 `autoCreateTargetTable` 按源端 DDL 建表（`MySQLConnector.getTargetTableDDL` 兼容完整 `CREATE` 语句与表名前缀重排）。实测：整库任务 A1 一键迁移 `dbsync_src → dbsync_autodemo`（库与表均自动创建），先全量落库，再一键生成增量驱动接续 binlog，源端 INSERT 5 秒内同步至目标。
- **B 一键接续增量**：`POST /database-sync/upgrade?autoStart=` 一键把已完成整库任务升级为「增量驱动」，自动创建同库映射 Mapping（`increment` + LOG 监听）并回写 `mappingIds`；幂等（重复点击提示「该任务已创建接续驱动」）。UI：整库列表「接续增量」按钮仅在任务完成态显示。
- **C 实例级一键全库映射**：`POST /database-sync/expandDatabases` 枚举源实例全部业务库（内置 MySQL/Oracle/PG/达梦/金仓系统库过滤 + 排除与已选去重），UI「一键映射全部库」批量生成库映射卡片。
- **D 新表自动发现**：任务新增 `enableAutoDiscover` 开关（迁移策略区复选框），运行时扫描源端各库表清单按簇比对既有表映射，差集为新表 → 自动建目标表 + 追加表映射 + 参与本轮迁移（视图跳过、单簇扫描失败不阻断）。实测 D1 任务：既有 `s1_emp`（9 行）+ 自动发现 `t_user`（1000 行）、`usr_info`（52 行）、`s99_discover_demo`（3 行）全部同步一致、0 失败。
- **UI 优化**：列表分页统一 10 行/页、去底部大留白；同步记录页新增序号列；仪表盘统计卡支持下钻。
- 全量任务/记录清单与实测数据见 `E:\DBSYNC\reports\TEST_REPORT_WAVE2.md`；修复明细见 `E:\DBSYNC\reports\OPTIMIZATION_REPORT_WAVE2.md`。

---

## 16. 2026-10-25 更新摘要（深度测试 + 能力对标固化）

本轮以「真实环境全流程实测 + 对标商业产品（NineData 等）」为目标，全部交付经真机验证：

- **深度 BUG 修复 15+ 项**（单元测试 17 用例先行复现后转绿）：只读 SQL 校验绕过（CTE 写语句/INTO OUTFILE）、分片 UTF-8 字符边界、binlog 短字节数组越界、binlog 字符串跨平台乱码（中文 Windows GBK）、BIGINT UNSIGNED 翻负（BigInteger）、DATETIME(6) 微秒丢失、Channel 契约与限速死循环、SyncEngine 异步异常吞没与顺序死锁、断点游标数值比较与原子落盘、UPSERT 参数重复等。
- **实时同步延迟优化**：缓冲执行器消费周期 300ms→100ms，实测 INSERT 端到端延迟 **平均 173ms、最低 27ms**（此前 1.1s）；反向扫描 N+1 消除（每页一次批量 IN）。
- **CDC 覆盖全景**：实时 CDC（LOG）9 库——MySQL/Oracle/PostgreSQL/Kingbase/SQLServer/达梦/OceanBase/MongoDB/ClickHouse；定时轮询（TIMING）覆盖其余全部连接器（含 TiDB 限定轮询）。
- **Oracle CDC 前置条件预检测（PC120/PC121/PC122）**：归档模式与补充日志检查，ERROR 阻断启动并给出修复 SQL——闭环实测（关补充日志→阻断→恢复→通过）。
- **DDL 风险分级**：`ddlSyncPolicy`（all/add_only/off）系统配置，高风险变更拦截需人工确认；跨源 DDL RENAME 支持（实测 Oracle→MySQL/金仓 10s）。
- **数据对比独立一级菜单 + 模块升级**：全量逐行/抽样两种模式、差异自动生成修复 SQL（BLOB 十六进制字面量）、自动订正默认关闭（对比与订正解耦）、差异详情弹窗展示修复 SQL、反向扫描批量优化、周期对比。
- **整库迁移一键数据对比**：迁移完成后按全部映射一键创建对比任务（实测 diffTotal=0 一致）。
- **跨平台与离线**：平台默认字符集依赖修复 8 处、静态资源大小写修正、Maven 离线编译验证、前端无 CDN/外链审计、静态资源 no-cache 治理。
- **管理能力**：任务数量/运行并发上限（启动阻断实测）、深色/浅色主题切换、操作手册同步更新。
- 实测数据与修复明细见 `reports/TEST_REPORT_WAVE3.md`（环境：Windows 控制台 + MySQL/Oracle/金仓/Redis 真实库）。

---

## 17. 2026-10-26 更新摘要（全量分片并发读）

对标 DataX `splitPk` / CloudCanal `chunk` 的「全量单表分片并发读」能力落地，缩小与业界先进工具在全量迁移吞吐上的差距：

- **全量单表分片并发读（Wave4 核心）**：映射级配置 `fullSplitKey`（分片键）+ `fullSplitCount`（分片数），全量同步时按分片键值域切分为 N 个左闭右开区间，每分片独立游标循环并发执行；并发池 = min(分片数, 执行线程数)。存量映射未配置参数时完全走原串行路径，零影响。
- **值域自动探测**：复用 QUERY_COUNT SQL 把 `COUNT(*)` 替换为 `MIN(x), MAX(x)` 探测分片键值域（方言表名/过滤条件自动沿用）；探测失败/空表/等值表自动降级串行。
- **防注入**：分片键经 `SqlIdentifierValidator` 白名单校验后才拼接进 SQL；范围条件参数化 `?` 绑定，参数顺序与游标参数天然对齐（`[splitStart, splitEnd, cursorArgs..., offset, limit]`）。
- **失败即停**：任一子分片异常 → 中止父任务 → 聚合上抛，其余分片尽力退出，不产生静默丢数。
- **Web UI**：映射编辑/新增页新增「全量分片并发读」配置区（对标 DataX splitPk 标识），写入 params JSON 并回显。
- **单元测试 13 项**全通过（区间切分边界/无缝拼接/空值域/SQL 注入 4 形态/复合主键游标/恶意列名拦截/探测 SQL 形状），全模块 Maven 离线打包通过。
- 设计论证、落点与验证细节见 `reports/OPTIMIZATION_REPORT_WAVE4_FULL_SPLIT.md`。

---

## 18. 2026-11-05 更新摘要（SQL 兼容度扫描器）

针对数据库信创迁移「应用端 SQL 语法兼容」这一核心适配成本，新增**迁移前 SQL 兼容度评估**能力（对标 NineData SQL 转换 / 阿里 DMS / 达梦迁移助手的评估环节，纯离线）：

- **纯离线静态扫描**：输入「源方言 + 目标方言 + SQL 文本（可多条）」，输出分级（error/warn/info）问题清单与改写建议，在连库之前暴露应用适配成本；不做自动转换（避免误导），复杂项给人工重写方向。
- **四条规则族**：函数族（NVL→COALESCE、DECODE→CASE WHEN、GROUP_CONCAT→STRING_AGG、LISTAGG 等，pair 定向）、操作符族（`||`/`:=`/`%`/`::`）、结构族（CONNECT BY/MINUS/START WITH/ROWNUM/LIMIT/ON DUPLICATE KEY/PIVOT）、类型族（VARCHAR2/CLOB/BLOB/NUMBER/BOOLEAN，支持带长度形态）。
- **方言家族豁免**：达梦/OceanBase Oracle 兼容模式支持 ROWNUM/NVL 等时不误报；MySQL 系支持 LIMIT 时不报。
- **多语句 + 降级**：按分号拆分逐条 jsqlparser 解析，单条失败不中断整体（PL/SQL 块给 unparseable 提示）；未知方言降级为「未扫描」提示。
- **支持方言**：MySQL / Oracle / PostgreSQL / Kingbase / DM / OceanBase / SQLServer / ClickHouse / TiDB。
- **接口与页面**：`POST /sql-scan/scan` 扫描接口 + `GET /sql-scan` 独立扫描页（侧边栏菜单入口）。
- **单元测试 12 项**全通过（四向迁移样本 + 同族豁免 + 降级路径 + 防重复命中回归），模块离线编译通过，前端 `node --check` 通过。
- 设计论证与验证细节见 `reports/OPTIMIZATION_REPORT_WAVE5_SQL_SCAN.md`。

---

## 19. 2026-11-05 更新摘要（订正校验增强：快速体检 + 分片并发）

针对迁移后「数据一致性校验闭环」，在既有 validate-sync 订正校验模块上补齐两大能力（对标 SeaTunnel/NineData 校验环节）：

- **快速体检模式（compareMode=health）**：源/目标各执行 `COUNT + MIN/MAX(主键)` 一条 SQL，秒级完成行数与主键值域双维度粗检；不定位行级差异、不自动订正，适合迁移完成后第一时间健康检查。
- **分片并发校验（full 模式增强）**：单列主键 + 配置分片并发数（>1）时，按主键 MIN/MAX 值域切分为左闭右开区间，多线程并发逐行比对（复用 Wave4 `splitHalfOpenRange` 切分；目标端按主键 IN 批量回查天然落在分片区间，无重叠遗漏）。任一子分片失败即取消任务并上抛，其余分片尽力退出。
- **存量零影响**：`fullSplitCount` 默认 0、compareMode 保持 full/sample 语义，不满足分片条件自动降级原串行路径。
- **前端**：新增任务页「对比模式」增加 health 选项 + 「分片并发数」输入（full 模式显示）；编辑页高级设置支持分片数回显。
- **单元测试**：新增 `ValidateSyncExecutorTest` 8 项（模式规范化 / 分片适用判定 / 区间切片边界），回归 `FullSplitLogicTest` 13 项全绿，parser 模块累计 22 项通过；模块离线编译与前端 `node --check` 通过。
- 设计论证与验证细节见 `reports/OPTIMIZATION_REPORT_WAVE6_VALIDATE_SYNC.md`。

---

## 20. 2026-11-05 更新摘要（整库迁移编排阶段状态机）

为整库迁移任务补齐**迁移编排阶段状态机**（方案方向三收敛落地；勘察确认断点续传/表级进度/全量→增量位点/任务重启恢复/一键接续增量/一键数据对比均已具备，本轮只补缺失的「阶段编排可视化」）：

- **阶段链**：`schedule(编排就绪) → full(全量迁移) → increment(增量追平) → validate(一致性校验) → switchover(切换)`，人工显式推进，避免误越级。
- **持久化**：阶段写任务级 `Meta.SNAPSHOT(migrationStage)`，与任务配置解耦（不随编辑/导出污染配置）；读取 SNAPSHOT 优先、回落配置默认。
- **纯逻辑工具**：`MigrationStageUtil`（sdk）提供阶段链/文案/归一化/推进计算，8 项单测覆盖。
- **接口与前端**：`POST /database-sync/advanceStage` + 整库迁移列表新增「迁移阶段」列（徽标 + 推进按钮）。
- **验证**：sdk 9 项测试全绿（新增 7）、biz/web 离线编译通过、前端 `node --check` 通过。
- 设计论证与验证细节见 `reports/OPTIMIZATION_REPORT_WAVE7_MIGRATION_ORCHESTRATION.md`。

---

## 21. 2026-11-05 更新摘要（SQL 兼容扫描器增强：改写草稿）

在 Wave5 扫描器基础上增加**语法转换辅助**（方向二）——从「评估」进到「评估 + 改写草稿」：

- **改写草稿**：对 `warn` 级可机械映射项自动生成改写后的 SQL（绿色展示），如 NVL→COALESCE、SYSDATE→NOW()、TO_CHAR→DATE_FORMAT、IFNULL→COALESCE、ILIKE→LIKE、VARCHAR2→VARCHAR、`::timestamp` 移除等；
- **error 级保留人工**：目标无等价语义（CONNECT BY 递归、LISTAGG 等）草稿留空，标「需人工重写」；
- **保守定位**：草稿仅字符串级替换、供复制确认，不自动落地；复杂项仍给建议由人工写，不破坏「评估不误导」；
- **前端**：sql-scan 表格新增「改写草稿」列（有草稿=绿色 code 块，error=需人工，info=—）。
- **验证**：扫描器测试 12→17 项全绿（新增 5 项草稿用例），biz/web 离线编译通过，前端 `node --check` 通过。
- 设计论证与验证细节见 `reports/OPTIMIZATION_REPORT_WAVE8_SQL_CONVERT_DRAFT.md`。

---

## 22. 2026-11-05 更新摘要（整库迁移性能适配建议）

- **新增**「性能适配建议」：迁移完成后一键生成**文档级**建议报告——
  - 总览：总数据量、净吞吐（行/s）、耗时、表数；
  - 大表 Top10（≥100 万源行）→ 目标库索引 / 分区专项建议；
  - 差异 / 失败表 → 建议补迁或重校验；
  - 读写参数建议（readNum/batchNum/threadNum 与吞吐关系）；
  - 目标库参数建议（按方言：MySQL/Oracle/DM/PG/KB）；
  - 汇总结论（是否可进入校验/切换）。
- **保守定位**：只输出建议，不自动执行任何 DDL / 参数修改；未执行迁移时给提示。
- 入口：整库迁移列表 → 操作列「性能建议」（带宽表按钮）；路径 `/database-sync/page/perf?id=`。
- 验证：biz/web 离线编译通过，前端 JS `node --check` 通过。
- 设计论证与细节见 `reports/OPTIMIZATION_REPORT_WAVE9_PERF_ADVICE.md`。（限速暴露、低峰时间窗调度留作后续，见报告§5）

---

## 23. 2026-11-06 更新摘要（遗留 BUG 修复 + 方向二语法转换补齐）

- **P0 `perfAdvice` 行数口径**：收敛为唯一口径（总数据量 = 成功 + 失败，取自任务级 Meta；吞吐分子只用成功行；大表行数取该表明细 `sourceTotal`），删除只累加前 10 张表的死计算，修正「数据总量与差异均为 0」的矛盾结论；报告页新增成功/失败行数、口径标注与精确数值。
- **P0 整库迁移创建任务 `syntax error : {`**：根因是 fastjson2 `JSON.parseArray` 要求 `databaseMappingsJson` 根为数组，服务端未捕获并把第三方解析器异常原文透传前端。现前后端统一数组契约 + 服务端 6 步兼容归一化，非法输入统一返回可读业务提示。
- **P1 方向二补齐**：① DDL 建表语句类型映射转换草稿（VARCHAR2→VARCHAR、NUMBER→DECIMAL(18,4)、CLOB→TEXT、BOOLEAN→TINYINT(1) 等，error 级不生成、纯字符串处理不执行 DDL）；② 存储过程/函数/触发器/视图定义纳入扫描（文本降级粗粒度提示）；③ 创建页可选应用 SQL 兼容度预检（文本 + 本地目录，独立接口、默认收起、仅提示不阻断）。
- **保守定位**：所有新输出均为草稿/建议，不自动执行 DDL、不连库；存量任务零影响。
- **验证**：全模块离线编译通过；biz 单测 77/77 全绿（新增 47 + QA 边界 13 + 既有扫描器 17 回归）；前端内联 JS `node --check` 通过。
- 设计论证与验证细节见 `reports/WAVE10_INCREMENTAL_DESIGN.md`、`reports/OPTIMIZATION_REPORT_WAVE10_DDL_CONVERT.md`、`reports/TEST_REPORT_WAVE10.md`。

---

## 24. 2026-11-06 更新摘要（迁移策略与成本管控 + 编排补齐）

把《数据库迁移深度优化方案》剩余的方向五、方向三剩余、方向二 P2 收口：

- **方向五 限速暴露**：整库迁移策略新增「每秒最多行数 / 每秒最多字节数」（默认 0 = 不限速），经 `Mapping.params` 传入主链路，在批次级按令牌桶语义平滑限流；`dbdatasync-engine` 的 `Channel` 是孤立副本、运行时未接入，故不引入该模块依赖，也不改动任何 `pom.xml`。
- **方向五 低峰时间窗**：新增「仅在低峰时间窗内启动」开关与起止时刻（支持跨午夜），窗口外启动自动预约到窗口开始时刻（复用既有 `ScheduledTaskService`）；开关默认关闭、预约失败降级立即启动，服务重启后预约失效需重新触发。
- **方向五 成本统计**：性能建议报告新增限速/时间窗配置回显、每千行平均耗时、按限速估算的理论最短耗时与成本摘要，全部为**纯派生**，不改 Wave10 行数口径、不写 Meta；分片并发读补充耗时/分片数/平均耗时统计日志。
- **方向三 阶段自动推进**：新增「全量完成后自动推进到增量追平」开关（默认关闭），仅在任务成功收尾、且当前阶段为 `full` 时推进一次；人工推进按钮与末位不越界语义不变。**回滚预案按方案要求落为文档级**：`reports/MIGRATION_SWITCHOVER_ROLLBACK_PLAN.md`（切换检查清单、切换流程、回退触发条件、数据回退策略、演练模板），系统不自动切流/回切。
- **方向二 P2-1 自定义规则文件**：支持通过 `-Ddbdatasync.sqlscan.custom.rules=<classpath 资源>` 加载外部 `.properties`/`.json` 规则并与预置规则合并；未配置或文件非法时降级为仅预置规则，扫描结果与 Wave5/Wave8 完全一致。示例见 `dbdatasync-biz/src/main/resources/sqlscan-custom-rules.example.properties`。
- **QA 观察项补齐**：SQL 预检目录输入的「单文件超 1MB 被跳过」「目录内无 *.sql」两类场景补充可读提示。
- 验证与落地清单见 `reports/OPTIMIZATION_REPORT_WAVE11_STRATEGY_COST.md`、`reports/TEST_REPORT_WAVE11.md`。

---

## 25. 2026-11-07 更新摘要（方向一收口：对账报告导出 + 差异条目一键重推）

把《数据库迁移深度优化方案》方向一 P0 进度表里最后两项收口：

- **对账报告导出（CSV）**：校验结果详情页新增「导出对账报告」，差异详情弹窗新增「导出本条明细」。全任务导出按当前状态筛选遍历全部分页，单明细导出只取该行；CSV 含报告抬头汇总（任务 ID / 生成时间 / 明细行数 / 差异总数 / 已订正总数 / 导出差异条目数 / 完整性判定）、17 列字段级差异明细（含主键标识、源值/目标值、修复 SQL、订正状态）与末尾截断说明。UTF-8 BOM，Excel 打开中文不乱码；单元格做 CSV 公式注入防护与标准转义。导出接口为**只读**。
- **差异条目一键重推**：差异弹窗内每条「未订正的行数据差异」提供「重推」按钮，二次确认后只重推该下标对应的 **1 条**，复用既有 `ValidateSyncExecutor.repairContent`；删除类差异（目标多余）单独给出不可恢复警告。`fixedTotal` 仅在真实订正成功时 +1 且封顶 `diffTotal`，不做虚报；下标越界 / 已订正 / 非行数据差异返回可读提示且不写库。既有「手动订正(最多100条)」整行入口完全不变。
- **完整性如实标注**：受既有 `MAX_CONTENT_ITEMS = 200` 与 `DATA` 列 65535 字节上限约束，报告显式标注「可能不完整」及原因，避免把导出内容误当作全部差异；本轮**不改存储模型**，只如实告知。
- **零影响与保守定位**：全部为新增接口 / 新增方法 / `default` SPI 方法 / 新增按钮，不改既有方法签名、校验主逻辑与既有页面控件；不新增第三方依赖、不改 `pom.xml`；导出不执行任何业务 SQL，重推沿用既有 INSERT/UPDATE/DELETE 语义、不自动执行 DDL。
- **验证**：全模块离线 `clean install` **34/34 SUCCESS**；四模块单测 **230/230**（sdk 18 / parser 52 / biz 131 / web 29，含本轮新增 43 项）；前端 2 处 `node --check` 通过；13 文件 UTF-8 无 BOM。另独立修复既有 `ExpiringCacheTest.testAutoCleanup` 的时间参数与断言矛盾（**未改产品代码**），使全量回归无红灯。
- 需求、设计与验证细节见 `reports/WAVE12_INCREMENTAL_PRD.md`、`reports/WAVE12_INCREMENTAL_DESIGN.md`、`reports/OPTIMIZATION_REPORT_WAVE12_RECONCILIATION.md`、`reports/TEST_REPORT_WAVE12.md`。

---

## 26. 2026-11-07 更新摘要（Wave13：字段级指纹校验 + DDL 变更辅助）

把外部文章《开源 CDC 的 DDL 黑洞与 KFS 的破局解法》点名的两大痛点映射回设计文档欠项并补齐：

- **A 线 字段级指纹校验（compareMode=checksum）**：`validate-sync` 校验引擎新增分块 MD5 指纹比对模式，纯计算定位、不订正。新增 `RowFingerprintUtil`（byte[]→hex、数值 `1`/`1.0` 等价、日期 ISO 归一等，消除跨库假差异/假一致）；`fullCompareMode` 白名单追加 checksum（非法回退 full，防静默降级）；`checkRowData` 分流（checksum 不进分片并发）；块不一致产出 `type=rowData` 差异项（msg 含块主键范围 + 双摘要前缀），`fixed` 恒 0。前端 add/editSetting 增加选项与回显（修正了 `th:value` 在 `<select>` 上不生效的缺陷）。复用既有 `pageRows`/`commonColumnNames`/`buildKey`/`normalize`，Wave12 三条链路（manualRevise/reviseDiffItem/exportReport）零改动即兼容。
- **B 线 DDL 变更辅助（ALTER TABLE 拆解）**：新增独立离线工具，输入源端 `ALTER TABLE` → 正则结构化拆解为 ADD/MODIFY/CHANGE/DROP/RENAME 单元 → 复用 `DdlTypeMapping`/`SqlCompatibilityRules` 生成目标端 DDL 草稿 + 风险标注 + 兼容度提示。**不连库、不执行 DDL、不触达运行时 DDL 链路**（与既有 `GeneralBufferActuator`/`parser/ddl/` 完全独立）。新增 `POST /sql-scan/ddlChangeAssist` 接口与 sql-scan 页面入口。
- **保守定位与零影响**：默认 `full`，存量任务零变化；不改 DAO/存储模型、`MAX_CONTENT_ITEMS=200` 与 65535 字节约束不变；CSV 报告按 Wave12 机制标注「可能不完整」；不改 `pom.xml`、不新增依赖。
- **明确不做**：运行时 DDL 自动执行、AST 级 PL/SQL 语义解析、KUFL/物理日志直读、checksum 自动订正/块内下钻（下钻复用 full 模式）。
- **验证**：全模块 `clean install` **34/34 SUCCESS**；四模块单测 **255/255**（sdk 18 / parser 65 / biz 143 / web 29，新增 25、既有 230 基线不退化）；前端 2 处 `node --check` 通过；14 文件 UTF-8 无 BOM。
- 需求、设计与验证细节见 `reports/WAVE13_INCREMENTAL_PRD.md`、`reports/WAVE13_INCREMENTAL_DESIGN.md`、`reports/OPTIMIZATION_REPORT_WAVE13_CHECKSUM_DDL.md`、`reports/TEST_REPORT_WAVE13.md`。

---

## 27. 2026-11-07 更新摘要（Wave14：差异条目批量勾选重推）

继续推进方向一 P0 收口延伸里「仍待立项」的一项——差异条目批量勾选重推（Wave12 只做了逐条重推，差异多时操作繁琐）：

- **批量入口**：差异详情弹窗表格新增选择列（仅 `rowData` 可重推行有勾选框）+ 表头「全选」+「批量重推(N)」按钮（N=已选数量，0 选时禁用，随勾选实时刷新）。
- **后端 `reviseDiffItems`**：选择/校验勾选下标（越界/已订正/非行数据如实计入 `failures`）→ **一次性**复用既有 `repairContent`（INSERT/UPDATE/DELETE 语义不变）→ 遍历每条 item 被就地标记的 msg 判定成功/失败 → `fixedTotal` 经 `nextFixedTotal` 仅在真实成功时累加（不虚报、封顶 `diffTotal`）。返回 `successCount`/`failureCount`/`total`/`failures[]`/`detail`，其中 `successCount+failureCount==total` 恒成立。
- **安全定位**：删除类差异（目标多余）批量重推前走危险二次确认（`confirmType=danger`，提示删除不可恢复）；单次上限 100（与 `repairContent` 内部封顶一致）；跨明细聚合、存储模型改造均不做。
- **零影响与保守定位**：完全复用 Wave12 契约——不改存储模型/DAO、`MAX_CONTENT_ITEMS=200` 与 65535 字节约束不变、不新增依赖、不改 `pom.xml`；既有的逐条「重推」按钮与「手动订正(最多100条)」整行入口完全保留。
- **验证**：全模块 `clean install` **34/34 SUCCESS**；四模块单测 **264/264**（sdk 18 / parser 74 / biz 143 / web 29，新增 9、既有 255 基线不退化）；前端 `node --check` 通过；8 文件 UTF-8 无 BOM。
- 需求、设计与验证细节见 `reports/WAVE14_INCREMENTAL_PRD.md`、`reports/WAVE14_INCREMENTAL_DESIGN.md`、`reports/OPTIMIZATION_REPORT_WAVE14.md`、`reports/TEST_REPORT_WAVE14.md`。

---

## 28. 2026-11-07 更新摘要（Wave15：DDL 变更辅助扩展——复合 ALTER 子句识别）

继续推进方向二「语法兼容升级」中 Wave13 B 线 DDL 变更辅助的已知限制项——复合/约束/索引/主键/默认值类 ALTER 此前一律降级为 `UNKNOWN`，等于把高频、可安全识别的结构抹平成「无法解析」。

- **识别扩展**：`DdlChangeSplitter` 新增 7 类复合子句识别（严格排在通用 ADD/DROP 列之前，避免误判）：`ADD CONSTRAINT <名> (PK|FK|UNIQUE|CHECK)`、`ADD [UNIQUE] INDEX <名>`、`ADD KEY <名>`（MySQL）、`ADD (PK|FK|UNIQUE)` 无名约束、`ALTER COLUMN <列> SET/DROP DEFAULT`、`DROP CONSTRAINT|PRIMARY KEY|INDEX|FOREIGN KEY|KEY <名>`。识别为明确单元（`ADD_CONSTRAINT`/`ADD_INDEX`/`DROP_CONSTRAINT`/`DROP_PRIMARY_KEY`/`DROP_INDEX`/`SET_DEFAULT`/`DROP_DEFAULT`），不再 `UNKNOWN`。
- **新字段**：`DdlChangeUnit` 新增 `objectName`（约束/索引/主键标识名），纯增量、缺省空串、序列化向后兼容；前端 `sql-scan/index.html` 变更单元表新增「对象」列渲染 `objectName`。
- **保守定位**：复合单元 `level=info`、`sourceType/targetType` 空（不做类型映射），因此 `DdlChangeAssistService` 的 `rebuild` 原样保留整条语句、`changed=false` 分支返回原 SQL（不自动改写/不自动执行）；分区表 `ADD/DROP PARTITION`、约束体内部列清单语义、AST 级解析均维持 `UNKNOWN` 降级。不改存储模型、不引 jsqlparser、不连库、不触达运行时 DDL 链路。
- **零影响**：`DdlChangeAssistService`/`DdlChangeDraft` 无需改动（扩展内聚在 Splitter+Unit）；既有列操作单元 `objectName` 留空，前端视觉无副作用。
- **验证**：全模块 `clean install` **34/34 SUCCESS**；四模块单测 **156/156**（biz 模块 `DdlChangeAssistTest` 增至 25 用例，新增 13 覆盖复合子句、既有 12 全绿不退化）；前端内联 JS `vm.Script` 语法校验通过；4 文件 UTF-8 无 BOM。
- 需求、设计与验证细节见 `reports/WAVE15_INCREMENTAL_PRD.md`、`reports/WAVE15_INCREMENTAL_DESIGN.md`、`reports/OPTIMIZATION_REPORT_WAVE15.md`、`reports/TEST_REPORT_WAVE15.md`。

---

## 29. 2026-11-07 更新摘要（Wave16：DDL 变更辅助扩展——分区表 PARTITION 子句识别）

延续 Wave13 B 线 DDL 变更辅助与 Wave15 复合 ALTER 子句识别，把分区表高频维护子句从 `UNKNOWN` 降级中识别出来——此前 `ADD / DROP / TRUNCATE / ATTACH / DETACH PARTITION` 一律被抹平成「无法解析」，影响扫描识别率与人工二次判断。

- **识别扩展**：`DdlChangeSplitter` 新增 5 个分区正则（`P_ADD_PARTITION` / `P_DROP_PARTITION` / `P_TRUNCATE_PARTITION` / `P_ATTACH_PARTITION` / `P_DETACH_PARTITION`），识别为明确单元（`ADD_PARTITION` / `DROP_PARTITION` / `TRUNCATE_PARTITION` / `ATTACH_PARTITION` / `DETACH_PARTITION`），不再 `UNKNOWN`；`ADD` / `DROP` 两类兼容可选 `IF NOT EXISTS` / `IF EXISTS` 修饰。
- **优先级防护**：5 个分区正则严格排在通用 `P_ADD` / `P_DROP` 列之前，杜绝 `ADD PARTITION p1` 误判为「列 ADD（列名 PARTITION）」、`DROP PARTITION p1` 误判为「列 DROP（列名 PARTITION）」。
- **复用字段**：分区名写入已有 `objectName` 字段（Wave15 已加，缺省空串、序列化向后兼容）；前端 `sql-scan/index.html` 变更单元表已有「对象」列渲染，分区名自动可见，**前端无需改动**。
- **保守定位**：分区单元 `level=info`、`sourceType/targetType` 留空，`DdlChangeAssistService.rebuild` 原样保留整条语句、`changed=false` 返回原 SQL（不自动改写 / 不自动执行）；分区定义内部体（`VALUES LESS THAN (...)` 等）不解析；不引 jsqlparser、不连库、不触达运行时 DDL 链路。`DdlChangeAssistService` / `DdlChangeDraft` / `DdlChangeUnit` 零改动。
- **验证**：全模块 `clean install` **34/34 SUCCESS**；biz 模块 `DdlChangeAssistTest` 增至 **36 用例**（新增 11 覆盖 5 类分区、IF EXISTS/NOT EXISTS、优先级防误判、返回原 SQL、多语句互不误判），全绿；2 改动文件 UTF-8 无 BOM；源码无 JDBC / 运行时 DDL 链路（静态检查不退化）。
- 需求、设计与验证细节见 `reports/WAVE16_INCREMENTAL_PRD.md`、`reports/WAVE16_INCREMENTAL_DESIGN.md`、`reports/OPTIMIZATION_REPORT_WAVE16.md`、`reports/TEST_REPORT_WAVE16.md`。

---

## 30. 2026-11-07 更新摘要（Wave17：剩余待办全量落地——六模块 + 真机 E2E 套件）

对分诊中剩余 7 项待办全部给出真实、可编译、可单测的代码交付（「规划的都要实现」），并诚实标注每项的运行时验证边界：

- **PL/SQL/存储过程识别**（sqlscan 扩展，SQL-P01~P06）：识别 `CREATE [OR REPLACE] PROCEDURE/FUNCTION/TRIGGER/PACKAGE/PACKAGE BODY/TYPE[ BODY] <名>`，捕获对象名，error 级、不自动改写；纯正则、与既有扫描零冲突。
- **慢 SQL 采集**（新包 `slowsql`）：`SlowSqlRecord/Threshold/Collector` SPI + 线程安全环形缓冲 `RingBufferSlowSqlStore`（满覆盖最旧）+ `SlowSqlAnalyzer`（avg/max/**p95 索引法**/topN）；引擎/驱动挂钩为运行时接线点。
- **逻辑导入导出**（新包 `logicalio`）：RFC4180 CSV 导出/导入（引号字段、"" 转义、引号内换行、CRLF、首行表头映射、列数校验）+ `InsertSqlExporter`（mysql/oracle/pg 三方言标识符引用、单引号转义、批量多值/INSERT ALL）；特殊字符 round-trip 无损。
- **回滚预案/自动切流/影子写**（新包 `cutover`）：10 相位 `CutoverStateMachine`（合法迁移表 + 回滚链 + ROLLED_BACK→重走增量）、`ShadowWriteBuffer`（配对/失配计数/flipSafe 判定）、`RollbackPlanner`（SWITCHED/SWITCHING/SHADOW_WRITING 三相位预案）。
- **跨明细聚合批量重推**（新包 `repush`）：按业务键聚合（保序/空键独立）→ 分批（校验/保序）→ 执行编排（失败批记录、abortOnFailure 中止语义）+ `RepushExecutor` SPI。
- **存储模型改造（非破坏式）**（新包 `storage`）：不解既有约束，提供外置分块层——`ContentChunker`（UTF-8 字节边界/代理对安全 + sha256 校验头）+ `ChunkAssembler` + `OversizedContentOffloader`（超 65535 字节内容外置为 `DBDS-REF` 引用串）；接入既有存储层属后续专项。
- **真机 E2E 套件**：`tools/e2e/RealDbE2eHarness.java`（JDBC 前置检查：Oracle 归档/补充日志、MySQL binlog ROW/FULL、金仓 wal_level/复制角色/**BYTEA 往返冒烟**、达梦版本/归档）+ `reports/E2E_REAL_DB_RUNBOOK.md`；本沙箱无真实库未执行，真机环境可运行。
- **验证**：全模块 `clean install` **34/34 SUCCESS**；biz 模块单测 **221/221**（新增 54：cutover 8/logicalio 16/repush 12/slowsql 6/storage 8/scanner +4）；新文件 UTF-8 无 BOM；集成期 10 个首轮失败全部定位修复（留痕见 `reports/TEST_REPORT_WAVE17.md` §3）。
- 细节见 `reports/OPTIMIZATION_REPORT_WAVE17.md`、`reports/TEST_REPORT_WAVE17.md`、`reports/E2E_REAL_DB_RUNBOOK.md`。

---

## 31. 2026-11-07 更新摘要（Wave18：Wave17 模块运行时接线——服务层 + REST 端点）

把 Wave17 交付的五个纯逻辑模块全部接入真实运行链路（产品功能化）：

- **慢 SQL 采集**：`SlowSqlService`（biz Bean）+ `SlowSqlController`——`POST /slow-sql/collect`（引擎/驱动挂钩点）、`/report`（avg/max/p95/topN）、`/records`、`/config`（阈值/容量/采样率运行时调整）。
- **逻辑导入导出**：`LogicalIoController`——`POST /logical-io/exportCsv`、`/exportInsert`（mysql/oracle/pg）、`/importCsv`；纯转换端点，库端 IO 由连接器完成。
- **切流/影子写/回滚**：`CutoverManagerService`（按 taskId 会话）+ `CutoverController`——`POST /cutover/create`、`/transition`、`/state`、`/shadow/record`、`/shadow/flipSafe`、`/rollbackPlan`、`/remove`；状态权威+安全判定，真实切流动作按预案人工/编排执行（不自动执行）。
- **跨明细聚合批量重推**：`AggregatedRepushService` + `RepushBatchController`——`POST /validate-sync/reviseDiffBatchAggregated`，**桥接既有 `ValidateSyncService.reviseDiffItems` 真实通道**（非模拟），聚合→分批→逐明细回调→批次汇总。
- **存储外置**：`OversizedContentService` + `ContentOffloadController`——`POST /content-offload/store`（超 65535 字节返回 `DBDS-REF` 引用串）、`/resolve`、`/delete`；不改表结构的非破坏式扩容。
- **PL/SQL 识别**已随扫描器自动生效（`/sql-scan/scan` 结果含 SQL-P01~P06），无需新端点。
- **验证**：全模块 `clean install` **34/34 SUCCESS**（web 含 5 个新控制器）；biz 单测 **236/236**（新增 15）；新文件 UTF-8 无 BOM。
- 细节见 `reports/OPTIMIZATION_REPORT_WAVE18.md`、`reports/TEST_REPORT_WAVE18.md`。剩余边界（引擎内部插桩、存储持久化接入 task_detail 写入链路、真机 E2E 执行）已在该报告 §4 明示。

---

## 32. 2026-11-07 更新摘要（Wave19：剩余规划收口——持久化存储 / JDBC 插桩 / DBLink 读取 / 前端 UI）

用户指令「其他的规划也进行开发」对应的最后一批真实剩余项，全部落地：

- **FileChunkStore**（`biz/storage/`）：文件级持久化 `ChunkStore`（`<rootDir>/<refId>/<index>.chunk`，UTF-8），refId 路径穿越净化（`.`/`..`/尾部点号全防护），跨实例（进程重启）可恢复；与 `OversizedContentOffloader` 组合全链路可替换内存实现。
- **SlowSqlJdbcWrapper**（`biz/slowsql/`）：JDBC Statement/PreparedStatement 动态代理计时插桩，超阈值采集 `SlowSqlRecord`；`proxyConnection()` 提供零改造 Connection 形态接入；执行异常原样抛出不采集。
- **DbLinkQueryService**（`biz/dblink/`，方向五 DBLink 读取通道）：`ConnectionProvider` 注入；`all_db_links` 探测 + `@dblink` 只读查询（SELECT/WITH 白名单 + 前导注释剥离，maxRows 限行 + 截断标记 + 链接名识别）；不连真库，fake 单测。
- **前端 UI**：`public/slow-sql|logical-io|cutover|content-offload/index.html` 四页（跟随 sql-scan 模式），4 控制器零侵入新增 `@GetMapping("")` 路由，侧边栏「迁移评估」组补 4 项菜单。
- **验证**：全模块 `clean install` **34/34 SUCCESS**；biz 单测 **279/279**（新增 43：FileChunkStoreTest 15 / SlowSqlJdbcWrapperTest 14 / DbLinkQueryServiceTest 14）；新文件 13/13 UTF-8 无 BOM。
- 细节见 `reports/OPTIMIZATION_REPORT_WAVE19.md`、`reports/TEST_REPORT_WAVE19.md`。剩余待立项（引擎主链路插桩、ChunkStore 配置化接入、DBLink REST+UI、真机 E2E 执行）见该报告 §5。

---

## 33. 2026-11-07 更新摘要（Wave20：边界收口——存储配置化 + DBLink 运行时接线）

把 Wave19 §5 明示的两项待立项落地：

- **ChunkStore 配置化**：`OversizedContentService` 新增 `useMemoryStore()` / `useFileStore(rootDir)` / `storeType()`——块存储可在进程内存（默认，行为零变化）与文件持久化（Wave19 FileChunkStore，跨重启恢复）之间运行时切换；新端点 `POST /content-offload/storeConfig`（零侵入新增）；「超大内容外置」页新增块存储配置区块。
- **DBLink 运行时接线**：`DbLinkConnectionSource` 接口 + `ConnectorDbLinkConnectionSource` 生产实现（建连样板与既有 `getSchema` 同构：缓存优先、失败现场重建）+ `DbLinkQueryManager` 组合层；新控制器 `DbLinkController`——`GET /dblink` 页面（连接器下拉）、`POST /dblink/links`（all_db_links 探测）、`POST /dblink/query`（只读白名单 + @dblink + maxRows 限行）；侧边栏新增「DBLink 查询」。
- **验证**：全模块 `clean install` BUILD SUCCESS；biz 单测 **288/288**（新增 9）；新文件 6/6 无 BOM；本轮一次通过无集成修复。
- 细节见 `reports/OPTIMIZATION_REPORT_WAVE20.md`、`reports/TEST_REPORT_WAVE20.md`。真库联调边界（Oracle 源端验证、引擎插桩、task_detail 写入链路接入）见该报告 §4。

---

## 34. 2026-11-08 更新摘要（Wave21：引擎主链路慢 SQL 插桩 + task_detail 超大内容外置）

- **引擎主链路慢 SQL 自动插桩**：通过 SPI 观察点 + biz 桥接把主链路 SQL 执行耗时送入慢 SQL 采集与分析链路。
- **task_detail 超大内容自动外置**：超长明细内容按分块外置，避免单条记录撑爆存储字段。
- 细节见 `reports/OPTIMIZATION_REPORT_WAVE21.md`。

---

## 35. 2026-11-08 更新摘要（Wave22：实时链路可靠性与可观测性）

- **写入可靠性**：`WriteRetryPolicy` 异常分类（TRANSIENT / PERMANENT / UNKNOWN）与指数退避重试、`WriteFailureTag` 结构化死信标签 `[SYNC_FAIL] / [DEAD_LETTER] [kind=...] [retry=n]`；系统配置保存后即时生效。
- **链路健康**：`ReplicationEventObservers` 观察点 → `ReplicationHealthTracker` / `HealthEvaluator` → 新增 `/link-health` 页面、`/link-health/report`、`/link-health/deadLetters`、`/link-health/prometheus`（0.0.4 文本格式）；新增 `REPLICATION_HEALTH` 告警类型，按冷却窗口触发，邮件 / 企微 / 钉钉 / WebHook 全覆盖。
- **配置与前端**：系统配置新增 10 项，侧边栏「监控告警」组新增「链路健康」。
- **诚实边界**：本轮的「停滞」是距最后事件的墙钟时间，不是端到端复制延迟；死信只分类与查询、不自动重放；两项均在 Wave23 补齐。
- 细节见 `reports/OPTIMIZATION_REPORT_WAVE22.md`。

---

## 36. 2026-11-09 更新摘要（Wave23：P0/P1/P2 路线图落地 + 构建内存治理 + 服务实启）

- **P0**：真实端到端复制延迟（MySQL binlog event header → `ChangedOffset.eventTime` → 健康报告 / Prometheus / 页面，`lagSource` 区分 source / estimated / unknown）；事务型 checkpoint + 幂等键（写入成功后才提交位点，向 exactly-once 收敛）；集群 HA 文件租约接入 `ManagerFactory` 真实任务启停、关闭归还租约与定时接管。
- **P1**：死信安全重放（只有写入成功确认才删失败明细）、无主键表退化（主键 → 唯一索引 → 全行哈希）、表级 DDL 识别与人工确认、`dbdatasync-engine` 历史原型标 `@Deprecated`。
- **P2**：口令改环境变量占位符、actuator 收敛为 `health,info,metrics`、严格安全模式运行期求值、Wave17/20 持久化收口、`build.sh` 默认跑单测与 CI 流水线、Spring Boot `@EnableScheduling`。
- **内存治理**：不增加内存，改为小堆 + SerialGC + 仅 C1 + 单 fork；34 模块 `test-compile` 成功、离线可靠性套件 55/55、CI 默认全量 533/533。
- **服务实启**：`Tomcat started on port(s): 18686`，修复 H2 口令占位符未解析、MetricsEndpoint 注入失败、`SERVER__PORT` 环境变量覆盖端口三个真实问题。
- **边界**：checkpoint 是收敛而非强一致 exactly-once；HA 需 NFS/共享盘而非分布式共识；架构级开关默认关闭；发行包 jar 内静态资源需重新打包替换。
- 细节见 `reports/OPTIMIZATION_REPORT_WAVE23.md`。

---

## 37. 文档同步约定（操作手册实时更新）

- 面向最终用户的**内置操作手册**位于 `dbdatasync-web/src/main/resources/public/manual/index.html`（菜单「系统管理 → 操作手册」，路径 `/manual`，离线内置），当前基线 **Wave24 / 2026-11-09**，共 18 章，覆盖登录与菜单、迁移评估、实时链路健康、可靠性与数据一致性、47 项系统配置速查、RBAC 与 CSRF 安全基线、构建部署与 FAQ。
- **强制规则**：任何新增或修改系统配置项、侧边栏菜单、REST 端点、默认行为或页面操作步骤的变更，必须在同一次交付中更新手册对应章节、13.1 配置速查表与第 18 章变更记录，并更新页头「文档基线 / 更新日期」；只描述已接入真实运行路径的功能，规划 / 原型 / `@Deprecated` 必须显式标注边界。
- **自动卡口**：`python tools/check_manual_sync.py` 校验配置字段、菜单项、最新 Wave 基线与报告日期、Thymeleaf fragment 与 HTML 结构；CI 的 `docs-sync` 任务与 `build.sh`（`SKIP_DOCS_CHECK=1` 可临时跳过）会阻断未同步的变更。

---

## 38. 2026-11-09 更新摘要（Wave24：未完成项清账）

§22 未完成总账按「可离线闭环优先」推进，详见 `reports/OPTIMIZATION_REPORT_WAVE24.md` 与 §23 清账表。要点：

- **可观测性**：真实 lag 覆盖 PG/Kingbase（逻辑复制 commit 时间）、Oracle（LogMiner）、MongoDB（cluster time）、Kafka/RocketMQ（消息时间）、SQL Server（`lsn_time_mapping`），无源端时钟来源诚实标 `estimated`；逐行失败分类 `RowFailure` 落明细；慢 SQL 带 `taskId`；新增批写性能剖析 `/batch-profile/report`。
- **一致性与结构变更**：`TargetTxCheckpoint` 位点写入目标库 `__DBSYNC_CHECKPOINT` 同一 JDBC 事务（`enableCheckpointInTargetTx`）；表级 DDL 自动同步 + schema history + DDL-DML 顺序守卫（`enableDdlAutoSync` / `enableDdlDmlOrderGuard`）；自动切流执行器 SPI（`enableCutoverAutoExecute`，无动作处理器时明确标 `simulated`）；数据对比明细 200 条截断解除（超限外置 chunk）；SQLite Trigger CDC。
- **迁移评估**：`PlSqlAstRewriter` 轻量 AST 结构化改写（token 层保护字符串/注释，机械等价项自动改写，语义项列人工清单）；SQL 预检支持真实 EXPLAIN / 预编译执行（无连接回退静态扫描）。
- **安全与工程**：RBAC 三角色矩阵（admin/operator/viewer，严格模式逐请求求值）+ 严格模式管理动作 CSRF；`dbdatasync-engine` 模块退役（33 模块 reactor）；手工 E2E 脚本卡口入 CI；发行包全量重打包（30 jar + bin.zip 均为 Wave24）。
- **验证**：全 reactor 测试 548/548 通过（基线 533 + 新增 15，见 `TEST_REPORT_WAVE24.md`）；操作手册升级 v2.1.5，`check_manual_sync.py` 47 字段全过；18686 服务重启并线上验证新端点（`/rbac/policy`、`/batch-profile/report`、`/schema-history/*`）。
- **仍保留**（需外部条件）：真库 E2E 实跑、切流真实动作处理器、共识型 HA、编译器级 PL/SQL 语义改写。

---

## 39. 2026-11-09 更新摘要（Wave26：切流真实动作处理器 + Trigger CDC 多方言 + 真库 E2E）

§23.2 账目中三项可离线闭环项已清，详见 `reports/OPTIMIZATION_REPORT_WAVE26.md` 与规划 §24 清账表。要点：

- **切流真实动作处理器**：新增 `TaskControlActionHandler` 并接入生产执行器——`STOP_INCREMENT`/`RESUME_INCREMENT` 调用驱动真实启停（幂等），`VERIFY_TARGET` 按 `connectorId + targetSql` 在目标库真实执行校验 SQL；流量切换类外部动作仍明确标 `simulated`，不冒充已切流。
- **Trigger CDC 多方言**：通用引擎上移 SDK（`AbstractTriggerLogListener` + `TriggerCdcDialect`），SQLite 重构为方言实现（行为兼容）；扩展 **H2**（内联源码触发器 `AS $$…$$`，上下文烘焙进源码，重开库正确性实测验证；需 JDK 运行时）与 **达梦**（`:NEW`/`:OLD` SQL 体方言，SQL 生成单测通过，真实 DM 执行待外部实例）。
- **真库 E2E**：新增 `tools/e2e/RealDbPipelineE2e.java` 全链路 harness（建表→CDC 捕获→还原→目标应用→一致性→切流真实动作+SQL），支持外部连接串（`e2e.properties`）；本机以 H2/SQLite 真实文件库实跑，双 vendor 各 14 项全 PASS。
- **验证**：相关模块单测全绿 + 全 reactor `mvn test` BUILD SUCCESS；操作手册升级 v2.1.6 / 基线 Wave26，`check_manual_sync.py` 47 字段 / 22 菜单全过。
- **仍保留**（需外部条件）：达梦 Trigger CDC 真实执行、外部 MySQL/PG/Oracle 连接串下的 E2E、共识型 HA、编译器级 PL/SQL 语义改写。

## 40. 2026-11-10 更新摘要（Wave27：死信手动重放闭环 + 真库 E2E 常态回归）

详见 `reports/OPTIMIZATION_REPORT_WAVE27.md` 与规划 §25。要点：

- **死信手动重放闭环**：biz `DeadLetterReplayOrchestrator.replaySingle`（校验失败标签防误放、人工意图优先不受自动退避约束、与自动编排互不干扰、失败不删记录）→ web `POST /link-health/deadLetters/replay`（operator/admin 可执行，viewer 被 RBAC 拒绝）→【链路健康】页死信行内「重放」按钮 + 确认框 + 结果刷新；单测 7 项全过。
- **真库 E2E 接入构建**：新增 `tools/e2e/run_real_pipeline_e2e.sh`（默认 H2 vendor 无外部依赖实跑；`E2E_PROPS` 指向外部 MySQL/PG/Oracle 连接串后按同一条流水线执行；`SKIP_E2E=1` 可跳过）；`build.sh` 打包后自动执行；CI 新增 `real-pipeline-e2e` job 每次 push/PR 实跑。本机实跑 14 项全 PASS（含切流 3 步真实执行 `simulated=false`）。
- **工程卫生**：`.gitignore` 补 `tmp/` 与 E2E 中间产物，本地演练文件禁入仓库。
- **验证**：全 reactor 单测通过；操作手册升级 v2.1.7 / 基线 Wave27，`check_manual_sync.py` 47 字段 / 22 菜单全过。

---

## 42. 2026-11-10 更新摘要（Wave28：Trigger CDC 扩展到 MySQL / PostgreSQL / Oracle / SQL Server）

详见 `reports/OPTIMIZATION_REPORT_WAVE28.md` 与规划 §26。要点：

- **四个主流库 Trigger CDC 兜底捕获方言**：MySQL（免 binlog 兜底，反斜杠+单引号双转义）、PostgreSQL（PL/pgSQL 函数体，免逻辑复制兜底）、Oracle（:NEW/:OLD + PL/SQL 幂等建表，免归档兜底，需 12c+）、SQL Server（语句级触发器 inserted/deleted，免 CDC 组件兜底，需 2016+）。任务监听方式新增 `trigger` 类型，与原生日志 `log` 通道互斥切换。
- **通用引擎补强**：`pollPageSql` 方言分页（LIMIT / FETCH FIRST / TOP），修复 LIMIT 在 Oracle/SQL Server 不可执行的缺口。
- **Wave26 遗留缺口修复**：H2 / 达梦 Connector 补接线 TriggerLogListener（此前 Listener 类存在但生产不可达）。
- **验证**：7 套 Trigger CDC 测试 26 项全过（含 H2/SQLite 真库回归）；MySQL/PG/Oracle/SQL Server/达梦为 SQL 生成形状单测，真实执行需外部实例（诚实保留）。操作手册升级 v2.1.8 / 基线 Wave28。

---

## 43. 2026-11-10 更新摘要（Wave29：离线交付包重打与解压即用）

详见 `reports/OPTIMIZATION_REPORT_WAVE29.md` 与规划 §27。要点：

- **重新全量打包**：`./build.sh` 重新构建（文档同步校验 + clean + 全量单测 + assembly + 真库 E2E），把 Wave26/27/28 的代码、Wave29 的启动脚本与内置手册一并打进 `DBDataSync-2.1.4-bin.zip`；旧包停留在 11-09 18:00 的问题已消除。
- **离线可运行的启动脚本**：默认小堆 `-Xms128m -Xmx768m`（`DBS_HEAP_MIN`/`DBS_HEAP_MAX` 可覆盖）替代固定 3g / 3.8g；去掉强制 G1 16m region、CMS 与 verbose GC；`startup.sh` 先 `cd` 安装目录保证 H2 `./data` 落位；Windows `LOG_PATH` 统一为 `LOG_HOME`；`startup.sh` 增加 JRE 平台守卫。
- **离线交付物**：`tools/package_offline.py` 组装 `DBDataSync-2.1.4-offline-win64.zip`（内嵌 Windows JRE 8 + SHA256）与 `--no-jre` 的 `offline-portable.zip`；随包 `README-OFFLINE.md` 说明目录、Java 8 硬要求、启动参数、升级与端口陷阱。组装时校验内置手册基线 Wave29、切流执行器与四库 Trigger CDC 方言是否真进 jar、依赖数量、JRE `rt.jar`、zip CRC，打到旧包直接失败。
- **文档实时同步**：手册 v2.1.9 / 基线 Wave29，第 17 章重写两类包与平台边界、17.3 内存参数、17.4 组装卡口，13.1 增部署启动参数表，第 18 章基线表修正（此前停在 Wave26）。
- **运行目录同步**：`tmp/dist/lib` 同步 208 个新 jar；发现残留 `DBDataSync-2.1.4.jar`（Wave28 手册）按字母序会遮蔽新 web jar 的静态资源，已覆盖为 Wave29 内容；运行态 `conf/` 保持不动。全新目录用包内 JRE 实启验证 `/login`、`/manual`（含 Wave29）、`/link-health` 均 200。
- **诚实边界**：内嵌 JRE 为 Windows 64 位；Linux 离线环境需自带 Java 8 或放对应平台 `jre8/`；JDK 9+ 不支持 `-Djava.ext.dirs`；本轮不改变 §22 未完成总账。

---

## 44. 2026-11-10 更新摘要（Wave30：迁移能力盘点与大数据量缺陷修复）

详见 `reports/OPTIMIZATION_REPORT_WAVE30.md` 与规划 §28。要点：

- **开关与并发真正生效**：整库迁移拆成「结构阶段串行 / 数据阶段并发」；`enableCopyData=false` 时只建表不灌数据（存量任务缺字段时保留默认全量迁移语义），`threadNum` 接入表级并发池与分片读上限；【整库迁移 → 迁移策略】新增 `readNum/batchNum/threadNum` 三项可配置并夹紧到安全区间。
- **不丢数据 / 不卡死**：`writeBatch` 补齐线程池拒绝与等待超时兜底、结果合并加锁；`BatchTaskUtil` / `FullPuller` 失败上抛并保留断点；整库迁移异常路径必收尾、收尾重读最新 Meta 避免覆盖原子计数、表级快照正确落盘、失败表不再算完成。
- **断点与分片正确性**：新增 `DBDS-CURSOR-V2` 带类型位点编码（复合主键含逗号 / 前导零字符串 / 时间戳 / 旧格式兼容）；分片第一片纳入 NULL 行、`Long.MAX_VALUE` 末片闭区间、超大值域 `BigInteger` 步长。
- **大数据量内存与导出**：对账报告改两遍流式分页写出，取消单条明细 200 条与全任务 5000 行封顶；慢 SQL 启动回放只保留尾部 N 行并压缩文件；`TaskSplitUtil` 改 `subList` 消除 O(n²)；明细序列化降级改增量字节估算；限速关闭时不再逐行估算字节；结果分页 clamp + OFFSET 长整型。
- **其它真机路径缺陷**：Oracle BLOB/CLOB 循环读满并拒绝 >2GB、DBLink 查询归还连接、`DBDS-REF` refId 改 UUID 防撞、明细队列满改限时背压 + 拒绝时同步落库、反向扫描跳过可见化并按删除数回退翻页、切流改为「真实动作成功才推进相位」。
- **验证**：全模块 `mvn test` **595 tests / 0 failures / 0 errors**（76 份 surefire 报告）；新增 `Wave30MigrationScaleTest` / `Wave30OracleLobReadTest`，扩测 `FullSplitLogicTest`，改断言 `Wave12CsvBuilderTest`；手册升级 v2.2.0 / 基线 Wave30；离线包按新基线重打。
- **诚实边界**：亿级真机压测（MySQL/PG/Oracle/SQL Server）、分片断点按 slice 独立持久化、明细导出完全 keyset 化、JDBC `fetchSize` 统一、DBDS-REF 块回收、共识型 HA 与编译器级 PL/SQL 改写仍待外部条件或后续立项。

---

## 45. 2026-11-10 更新摘要（Wave31：Wave30 未完成项续做与真实验证）

详见 `reports/OPTIMIZATION_REPORT_WAVE31.md` 与规划 §29。要点：

- **分片断点隔离与真续传**：分片并发读断点按 `组ID#s+下标` 分键（此前所有分片互相覆盖组级游标，续传实际失效）；恢复时按分片边界（`start~end`）校验值域漂移，已完成分片跳过、未完成分片按各自游标续传、漂移分片从头重读；被其它分片失败中止的分片不误标完成。
- **JDBC 读侧统一 fetchSize**：`DatabaseTemplate` 默认 1000（此前 -1 等于从不设置，MySQL/SQL Server 大表整结果集逐行拉取）；`dbdatasync.jdbc.fetchSize` 可覆盖，-1 关闭，MIN_VALUE 支持 MySQL 流式。
- **DBDS-REF 外置块回收**：文件存储过期引用目录按保留期（`dbdatasync.contentOffload.retentionDays`，默认 30 天）每 6 小时自动清理，防目录无限膨胀。
- **运行服务真实验证**：恢复被杀的 18686 服务（Wave30 产物 + 小堆重启），实测 `/login`、`/manual`(Wave30)、`/link-health`、`/database-sync/pageAdd` 全 200；排障记录——shell 代理变量会污染本机探测，需 `--noproxy`。
- **验证**：新增回归 12 例（分片断点 5 / 过期清理 4 / fetchSize 3）全过；`./build.sh` BUILD_EXIT=0，全量单测 607 tests / 0 失败 / 0 错误（79 份 surefire），H2 真库 E2E 14/14 PASS；手册 v2.2.1 / 基线 Wave31（6.1、9、13.1、18 章同步）。
- **诚实边界**：明细导出完全 keyset 化、MySQL 流式 fetchSize 自动化、亿级真机压测、共识型 HA、编译器级 PL/SQL 改写仍未完成，见报告 §5。
- **发行脚本端口三重防御（Wave31 续做）**：根因定位——Spring Boot relaxed binding 会把工作台注入的 `SERVER__PORT`（双下划线，随机会话端口）与 `SERVER_PORT` 都映射为 `server.port`，且 OS 环境变量优先级高于 conf，bat 启动因此改绑随机端口，表现为「页面反复提示登录失效」或「Port already in use」。`startup.bat`/`startup.sh` 现自动清理两个变量、以命令行参数 `--server.port` 显式传入 conf 端口（最高优先级）、端口被占自动 +1 避让（≤20 次）并打印实际端口；实测污染环境绑 18686 成功、18686 被占避让 18687 成功。页面「会话过期」提示改为「登录状态已失效」并注明三种来头（手册 17.2 同步）。

---

## 46. 2026-11-12 更新摘要（SQLite 元库 + 全功能真机留痕 + 离线 Docker 镜像）

- **元库默认切换 SQLite**：`dbdatasync.storage.type=sqlite`，数据落 `data/DBDataSync.db`（WAL + busy_timeout）；新增 `SqliteStorageService` 处理 SQLite 方言，并修复 `SQLiteConnector.getStorageService()` 缺失导致的「配置写了 sqlite、实际仍静默回落 H2」。H2 / MySQL 仍可作为可选后端；一次性迁移工具 `tools/h2_to_sqlite.sh` 实测 53 表 / 2402 行 / 0 mismatch。
- **运行态统一账本**：新增 `DBDataSync_runtime_ledger`，把慢 SQL、超大内容外置块、结构变更、切流快照、链路健康快照统一落库；成功/全量事件明细开关默认开启；列表增加加载中/失败占位，消除「记录好像丢了」的空白页。
- **真缺陷修复**：`/monitor/page/retry` 无参 500、`schema-history` 恒 0 与 DDL 目标库前缀错误、MongoDB 端到端 0 行（无过滤条件回退分页读）、Redis 不支持全量读取（SCAN + `redis_kv`）；Oracle 物理备库 `ORA-01033` 为环境限制，如实引导只读源或换源。
- **全功能逐步实操留痕**：内置手册新增第 19 章（19.1–19.10）与 19.11「SQLite 元库与 H2 数据迁移」，覆盖数据同步、整库迁移、数据对比、数据血缘、SQL 兼容扫描、慢 SQL、逻辑导入导出、切流编排、超大内容外置、DBLink、链路健康、结构变更、告警通知的单独使用与平台记录；文档基线 Wave31，门禁校验 47/47 配置字段、22/22 菜单。
- **离线 Docker 镜像**：`docker/` 新增基座 + 增量应用层构建资产；镜像 `ghcr.io/zhh9126/dbdatasync:2.1.4-sqlite-20261112`（同时 `:latest`）与可 `docker load` 的离线包。修复 RPM 版 JRE 8 的 `tzdb.dat` / `cacerts` 符号链接悬空、原 `startup-docker.sh` 后台启动导致容器立即退出两个打包缺陷。
- **验证**：`--network none` 容器 14s 启动；登录后 `/manual`（含 19.11）、`/connector/list`、`POST /runtime-ledger/summary|list`、`POST /schema-history/list`、无参 `/monitor/page/retry` 全 200；SQLite 与 WAL 落盘、重启数据保留、空 `conf` 卷自动恢复；离线包 `gzip -t` 与 `docker load` 回拉通过；GHCR 双 tag manifest 校验通过。
- **诚实边界**：镜像为干净发行版（空元库，不含现网数据）；Oracle 物理备库不可写需 DBA 侧开放只读或换源；异构整库迁移勾「复制表结构」的嵌套 DDL 仍属已知边界，详见手册 19.10。

---

## 47. 2026-12-27 更新摘要（Wave32：实时脱敏、SQL 控制台与 Apple 风格界面）

对标 DSG 数据复制/采集产品页与 NineData 产品能力矩阵（完整差距与后续路线见 `docs/DEVELOPMENT_PLAN.md`），本批落地数据安全与开发辅助的第一批高优先级缺口，并完成 Web 控制台视觉重构：

- **实时脱敏 9 条内置转换规则**：`MASK_MOBILE`、`MASK_ID_CARD`、`MASK_NAME`、`MASK_EMAIL`、`MASK_BANK_CARD`、`MASK_KEEP`、`MASK_FIXED`、`MASK_HASH`、`MASK_ALL` 注册进 `ConvertEnum`；同步任务字段转换链路 `ConvertUtil.convert` 在写入前生效（全量/增量共用），空值保持 `NULL`，长度不足时整值掩码。
- **敏感字段识别与规则建议**：`SensitiveDataAdvisor` 按列名/注释识别 10 类敏感字段（密码、身份证、银行卡、护照、手机号、邮箱、姓名、地址、出生日期、IP 地址）并给出 S2–S5 敏感级别与推荐 `ConvertEnum` 编码/参数；`POST /sensitive/suggest`（表单 `columnNames=a|注释,b`、`columns` JSON 或 JSON 请求体）与 `GET /sensitive/rules`；姓名/名称规则采用白名单，`table_name`/`file_name`/`host_name` 等不误报。
- **只读 SQL 控制台**：新增页面 `/sql-console` 与菜单【迁移评估 → SQL 控制台】；`SqlConsoleGuard` 仅放行单条 `SELECT/WITH/SHOW/DESC/DESCRIBE/EXPLAIN`，拒绝写操作关键字、多语句、`SELECT INTO`、`FOR UPDATE/FOR SHARE`、高风险函数、MySQL 可执行注释与未闭合引号/`$tag$`；`SqlConsoleService` 默认 200 行 / 15 秒（上限 5000 行 / 120 秒），BLOB 预览与截断标记；`SqlConsoleManager` 保留最近 200 条执行历史（进程内存）；`POST /sql-console/execute|history` 加入只读角色白名单。
- **Apple HIG 风格前端**：重写 `theme/variables.css` 为 Apple 语义令牌并保留旧变量兼容映射，`theme/dark.css` 深色令牌；新增最终覆盖层 `apple-theme.css`（侧栏、顶栏、登录页、卡片、按钮、表单、表格、Hero、KPI、SQL 控制台页面）；重构 `login.html` + `login-apple.css`（去除光晕/网格/渐变，双栏品牌与登录表单）；重写 `header.html`、`sidebar.html`（23 项菜单）并简化 `index/list.html` 的 Hero；补充可见焦点、`prefers-reduced-motion`、900px 以下窄侧栏与 640px 表单堆叠。
- **验证**：新增单测 23 例（脱敏 11 / 敏感识别 5 / SQL 控制台 7）全过；全量 `mvn test` BUILD SUCCESS；`python3 tools/check_manual_sync.py` 通过（配置字段 47/47、菜单 23/23、Wave32 基线自洽）；内置手册新增第 20 章并升级文档基线至 Wave32。
- **诚实边界**：SQL 执行历史仅在进程内存（重启清空）；脱敏仅覆盖字段转换路径（不改变源库）；`MASK_HASH` 输出 64 位十六进制需注意目标列宽；NineData/DSG 的 SQL 工单与审批流、数据追踪回滚、归档清理、测试数据生成、双向复制、文件目录同步、AI 助手等列入 `docs/DEVELOPMENT_PLAN.md` Wave33–Wave38。

---

## 48. 2026-12-27 更新摘要（Wave33：SQL 工单与规范审核 + 页面渲染与宽屏修复）

- **SQL 工单闭环**：新增 SQL 规范审核引擎（17 类规则、阻断/警告/提示三级、风险等级 LOW/MEDIUM/HIGH）、工单服务（提交/审批/驳回/执行/取消/重试、角色校验、自审标注）、文件存储（`data/sql-tickets.json`，原子写与损坏备份）、REST 接口 `/sql-ticket/*` 与页面 `/sql-ticket`（左表单右列表，详情内审批/执行/取消，审核结果预览）。
- **页面问题修复**：删除 `database-sync-list.js` 中未定义的 `databaseSyncPerfAdvice` 引用（整库迁移列表此前为空白）；`.ui-page` 取消 `max-width: 1440px`（1920 宽屏内容铺满，消除两侧大留白）；仪表盘增加加载占位、失败提示与 5 秒重试；SQL 工单提交被阻断时保留错误提示并展示审核明细。
- **Apple HIG 严格化**：侧栏行高 44px 并可滚动；粗指针设备按钮/输入框最小 44px；高对比度模式提升次级文本与分隔线对比；新页面沿用语义色、卡片、表格、按钮与焦点规范，不引入渐变、玻璃正文层与装饰动画。
- **验证**：Wave33 新增单测 22 例全过；全量 `mvn test` BUILD SUCCESS；以源码方式（`mvn -f dbdatasync-web/pom.xml spring-boot:run`，工作目录 `/datasync/run-wave32`，外置 conf）启动 18686；本机 Chrome 1920×1080 登录 admin 实测：仪表盘宽 1632px、整库迁移 10 行、数据对比 1 行、工单提交→通过→执行 CREATE TABLE 成功、`DELETE` 无 WHERE 被阻断（审核面板显示 MISSING_WHERE/DML_NO_LIMIT）。
- **EasyETL 对标**：已纳入 `docs/DEVELOPMENT_PLAN.md` Wave34 首项（数据管道 DAG 编排：节点为数据同步/数据对比/SQL 工单，依赖拓扑校验、手动/定时运行、失败重试、节点运行历史；数据中台主题域与资产目录），本轮未开发。

- **Wave33 补充（16:20）**：修复仪表盘首次打开统计为 0：`MetricReporter.getMappingReportMetric()` 在首次请求时主动调用 `refreshDashboardMetric()` 计算历史任务/记录统计，1920 宽屏实测显示 16 个任务、574 条同步记录；`index.html` / `login.html` 增加 data favicon，浏览器控制台 404 消除（errors 0）；服务以源码方式保持运行。

---

## 49. 2026-12-27 更新摘要（Wave34：ETL 管道 DAG 编排）

- **ETL 管道编排（EasyETL 积木理念）**：新增 `EtlPipelineService`（SQL 步骤 DAG 的保存/列表/运行/删除；拓扑校验；复用规范审核；按拓扑顺序单连接执行；失败后下游 SKIPPED；记录 lastRunStatus/lastRunResults）与 `/etl-pipeline`（控制器、页面、侧栏菜单第 25 项、RBAC 只读白名单）。
- **运维稳定性**：`PreloadTemplate` 新增 `dbdatasync.preload.enabled`（当前 conf=false）跳过连接器预热与历史任务自动恢复，源码启动 ERROR=0，避免不可达外部库导致大量失败日志。
- **验证**：`Wave34EtlPipelineTest` 5 例全过（DAG 校验/拓扑顺序/失败跳过/连接失败/权限与持久化）；源码方式启动 18686，admin/admin 登录验证。
- **下一步**：ETL 管道图形化画布、定时调度与运行历史；数据中台资产目录；数据同步/对比任务作为管道节点。

---

## 50. 许可声明

本项目为开源软件，遵循开源许可协议发布。坚持开源，让每一个用户都能轻松完成数据同步。

> 本文档所述功能以当前版本代码为准，版本间可能存在差异，详情以实际系统界面与帮助文档为准。



---

## 51. Wave35：ETL 管道产品化 + 前端设计系统重建（2026-12-27）

- **ETL 管道（Wave34 待办全部落地）**：节点 4 类（SQL / 数据同步任务 / 数据对比任务 / SQL 工单）；cron 定时调度（5 位自动补秒为 6 位、保存/删除即时刷新、启动重建，实测 `*/30 * * * * ?` 由调度器真实触发）；管道与步骤级失败重试（0-3 次）；同管道并发互斥；运行历史持久化 `data/etl-pipeline-runs.json`（200 条）与 `/etl-pipeline/runs|run-detail` 只读接口（RBAC 白名单）。
- **可视化 DAG 画布**：`/etl-pipeline` 页面重写——SVG 贝塞尔连线、节点拖拽 + 分层自动布局、节点属性面板（类型/引用任务/SQL/依赖复选与成环禁用）、管道设置（cron/启用/重试）、运行历史面板（节点级结果展开）、运行态节点着色（附文字不只靠颜色）。
- **前端设计系统重建（apple-design-skill）**：`apple-theme.css` 重写为克制的桌面工作台（分组灰底 + 白面板、无渐变/无彩色顶条/无图标块/无 sparkline）；仪表盘重写（扁平 stat-strip 指标条 + 12 列栅格 + 语义色 Chart.js）；登录页重写（左产品说明右表单，文案去营销腔）；窄屏 56px 折叠侧栏与全站密度统一。
- **发布修复**：biz jar 与 web classes 版本漂移导致 `/user/getUserInfo.json` 500（NoClassDefFoundError）——全模块 install 后重启，接口全 200。
- **验证**：Wave35 单测 12 例 + parser 全量 123 例全绿；curl 端到端（保存→运行→调度真实触发→并发锁→历史落盘）与浏览器 DOM 断言（stat-strip/dash-grid/mini-stats/ETL workbench）通过。

## 52. Wave36：ETL 转换函数库扩展（2026-12-27）

- 新增 7 个字段转换算子（累计 36 个）：`REGEX_REPLACE`（正则替换，`$1` 反向引用）、`REGEX_EXTRACT`（第 1 捕获组，未匹配返回空串）、`JSON_VALUE`（点分路径取值，支持数组下标）、`TRIM`、`UPPER`、`LOWER`、`ROUND`（0-6 位 HALF_UP）。
- 在数据同步字段转换与整库迁移转换链中直接可用；`Wave36ConvertFunctionTest` 4 例新增、parser 模块 123 例全量回归通过。


---

## 53. Wave37：数据资产目录 + 结构转换模板 + ETL 管道导入导出（2026-12-27）

- **数据资产目录（/catalog）**：DataCatalogService 只读聚合同步/对比/ETL 管道与数据源（按源/目标角色归并任务数）；`/catalog/summary|sources|tasks` 三接口（RBAC 白名单）；单源读取失败自动降级不阻塞；页面含 4 项统计卡与任务/数据源两栏（复用 apple-theme 组件）。
- **结构转换模板（/transform-template）**：模板 CRUD + 内置类型映射建议（MySQL→PostgreSQL 8 条、MySQL→Oracle 7 条，`/transform-template/preview`）；映射 ≤50 条按源类型去重；文件存储 `data/transform-templates.json`；页面两栏（模板列表 + 映射规则编辑表格，一键填充内置建议）。
- **ETL 管道导入导出与克隆**：`export`（剔除运行态字段）、`import`（默认仅手动运行，不继承 cron/enabled，名称追加“（导入）”）、`clone`（保留调度配置，名称追加“（副本）”）；页面支持 JSON 文件下载/上传与列表内克隆。
- **菜单 27 项**（新增“数据资产”分组：数据资产目录、结构转换模板）；单测新增 19 例（导入导出 5 + 模板 10 + 资产 4）全绿；全站 27 页面 200、浏览器 console 0 错误。


---

## 54. Wave38：操作审计、模板应用、ETL 节点控制（2026-12-27）

- **操作审计中心 `/audit-log`（菜单 28 项）**：AuditQueryService 双源聚合（ETL 运行历史 + SQL 工单），operator 模糊/source/时间窗/limit 过滤，时间降序统一条目；单源与损坏文件容错；页面过滤栏 + 七列表格。
- **结构转换模板应用**：`/transform-template/apply`（mappingId+templateId）生成字段匹配报告（类型归一化 VARCHAR(32)↔varchar、matched/unmatched 分组、汇总），主入口 getMappingCustomTable 降级 getMapping，只读不改任务；页面"应用到任务"行内面板。
- **ETL 节点级控制**：步骤 timeoutSeconds（5-600s，0=全局 60s）真实作用于 setQueryTimeout；单节点重跑 `/etl-pipeline/rerun-node`（上游成功校验、并发互斥、lastRunResults 条目替换、trigger=RERUN_NODE 历史留痕）；前端节点属性面板超时下拉 + "重跑此节点"按钮。
- 测试 20 例（应用 8+节点控制 6+审计 6）全绿；biz 全量回归通过；/audit-log 页面与 query 接口 200；代码全部在 192.168.220.140。


---

## 55. Wave39：登录审计、模板确认写入、SQL 优化建议（2026-12-27）

- **操作审计埋点**：OperationRecorder（500 条环形、原子写、并发安全），登录成功实时落点；AuditQueryService 合并 LOGIN 源，实测登录后 audit-log 即时可见。
- **模板应用确认**：/transform-template/apply-commit 双模式（ProfileComponent 注入 → 真实写入任务转换并合并保留既有配置；未注入 → 安全导出可粘贴清单），页面“生成可应用配置”按钮。
- **SQL 优化建议 `/sql-optimize`（菜单 29 项）**：11 类规则分级（CRITICAL/WARN/INFO），页面左编辑右报告；实测 select * + like '%x%' + order by 命中 3 条建议。
- 测试 23 例全绿（记录器 5 + 确认写入 10 + SQL 优化 8）。


---

## 56. Wave40：审计全源接入、慢 SQL 联动、ETL 通知节点（2026-12-27）

- **审计埋点全覆盖**：用户管理（新增/编辑/删除）、连接器（新增/编辑/删除）、配置导入接入 OperationRecorder（CONFIG/CONNECTOR 源）；实测新增用户后审计查询即时返回完整条目（operator/target/detail/time）。
- **慢 SQL ↔ SQL 优化联动**：慢 SQL 页每行"建议"按钮 → sessionStorage 预填 → 跳转 /sql-optimize 一键分析。
- **ETL 通知节点（NOTICE，节点第 5 类）**：内容必填（≤500 字符）、可选接收人；EtlNoticeSender 接口 + 默认落盘实现（data/etl-notices.json，200 条）；发送失败进入节点重试；页面属性面板复用 SQL 编辑框作通知内容。
- 测试 18 例全绿（审计源 3 + 通知节点 4 + Wave38/39 回归 11）。


---

## 57. Wave41：通知中心、模板真实写入、工单批量执行（2026-12-27）

- **管道通知中心 `/etl-notice`（菜单 30 项）**：查询/按接收人过滤/清空（只读角色校验），EtlNoticeQueryService 容错读取。
- **模板真实写入激活**：确认 ProfileComponent 为既有 Spring Bean → 生产 apply-commit 自动真实写入任务字段转换；集成测试验证同名替换语义（保留既有转换条目）。
- **SQL 工单批量执行**：`/sql-ticket/execute-batch`，前端复选框（仅已审批行）+ 批量按钮，单工单失败不中断、逐单结果反馈。
- 测试 12 例全绿（通知 5 + 写入 2 + 批量 5）。


---

## 58. Wave42：通知渠道链、血缘视图、执行计划分析（2026-12-27）

- **通知渠道链**：ChainedEtlNoticeSender（@Primary）= 落盘 + MessageService 邮件尝试（配置化分发、失败不阻断）。
- **资产血缘视图**：/catalog/lineage 节点度数 Top N + 依赖边（实测真实血缘 20 边、度数排序正确）。
- **SQL 执行计划分析**：/sql-optimize/explain 真实 EXPLAIN（SELECT 限定、超时 30s、filesort/temporary/全表扫描/大行数分级建议、Oracle/PG 容错）。
- 测试 17 例全绿（渠道链 5 + 血缘 3 + 执行计划 9）。


---

## 59. Wave43：血缘画布、索引建议、失败自动通知（2026-12-27）

- **数据血缘图 `/lineage-graph`（菜单 31 项）**：分层布局画布（环安全、度数加粗、hover 连边高亮）。
- **索引建议**：explain 追加 indexSuggestions（表识别 + 条件/排序列组合，上限 5 列，已有索引降级标注）。
- **管道失败自动通知**：notifyOnFail 开关，失败经渠道链发送（落盘+邮件尝试），发送失败不影响运行结果。
- 测试 10 例新增全绿 + 17 例回归通过；explain 容错实测（不可达数据源优雅降级 executed=false）。


---

## 60. Wave44：对比周期调度、SQL 方言转换、差异修复（2026-12-27，对标 NineData）

- **对比任务周期调度**（对标自动化周期对比）：任务级 cron+cronEnabled，60 秒对账注册/注销/变更重建。
- **SQL 方言转换 `/sql-convert`**（对标同构异构转化）：字面量保护，分页/函数/引号规则（MySQL↔PG/Oracle/DM），实测 MySQL→Oracle 输出 `SELECT "name" ... SYSDATE OFFSET 5 ROWS FETCH NEXT 10 ROWS ONLY`。
- **差异修复 `/compare-fix`**（对标自动生成修复 SQL）：差异明细生成 UPDATE/INSERT/DELETE（值转义、缺主键保护、仅预览）。
- 测试 19 例全绿；菜单 33 项。


---

## 61. Wave45：结构对比、工单回滚预览、资产导出（2026-12-27，对标 NineData）

- **结构对比 `/schema-compare`（菜单 36 项）**：源/目标表与列结构差异 + DDL 建议预览（CREATE/DROP/ADD/MODIFY），单端容错。
- **工单回滚预览**：UPDATE→反向 UPDATE（:old_ 占位）+快照 SELECT、DELETE→INSERT 模板；静态分析不执行。
- **资产导出 `/catalog/export`**：CSV 文件下载（BOM/状态映射/转义，实测真实任务清单导出）。
- 测试 20 例全绿；三端点部署后全部 200。


---

## 62. Wave46：LLM 接入层、工单执行快照（2026-12-27，对标 NineData AI/回滚）

- **LLM 接入层**：LlmGatewayService（OpenAI 兼容网关，配置 dbdatasync.llm.*）；智能诊断/语句生成可选真模型（engine=llm），失败/未配置自动降级规则版（实测 engine:rule）。
- **工单执行快照落地**：执行前对 UPDATE/DELETE 自动快照落盘（data/sql-snapshots/，500 行上限、失败不影响执行）；/sql-ticket/snapshot 查询 + 详情页查看。
- 测试 13 例新增 + 18 例回归全绿。


---

## 63. Wave47：快照回滚执行、AI 配置管理、慢 SQL 治理（2026-12-27，对标 NineData 闭环）

- **快照一键回滚执行**：双重确认+权限防护，UPDATE 按快照还原全列/DELETE 还原 INSERT，逐条统计；与执行快照+回滚预览形成完整回滚闭环。
- **AI 配置管理 `/llm-config`（菜单 37 项）**：运行时动态配置（动态优先静态、密钥脱敏、测试连接），免改配置文件启用真模型。
- **慢 SQL 治理闭环**：待处理/已优化/已忽略状态跟踪（LRU 存储）+ 过滤，与 SQL 优化联动形成治理链路。
- 测试 19 例全绿。


---

## 64. Wave48：对比抽样、数据归档、ChatDBA 多轮会话（2026-12-27，对标 NineData）

- **对比抽样比例 `/validate-sync`**：添加/编辑页新增 sampleRatio（0-100 整数，0=全量默认），执行器按行号取模步长抽样并输出“抽样跳过”说明，抽样>0 时自动禁用分片并发；非法值保存即校验拒绝。
- **数据归档 `/data-archive`（菜单 38 项，侧栏【系统管理 → 数据归档】）**：etl-runs / operation-logs / etl-notices / slow-sql-governance 按时间字段归档至 data/archive/（原子写），`/data-archive/run|list|clean` 三接口（list 只读白名单，run/clean 需操作权限），页面含归档天数/保留天数、执行结果与归档文件列表。
- **智能诊断多轮会话 `/chatdba`**：`/chat-dba/ask` 支持 history（仅取最近 12 条），短问句指代消解（resolved/resolvedQuestion 标记），LLM 路径历史拼入 prompt，页面新增“已关联上文”徽标与“清空会话”。
- 测试 14 例全绿（抽样 4 + 归档 5 + 多轮 5），parser 回归 58 例全绿。


---

## 65. Wave49：数据归档定时化、回滚执行审计（2026-12-28，对标 NineData）

- **数据归档定时化 `/data-archive`**：`ArchiveScheduleService` 配置持久化（data/archive-schedule.json：enabled/cron/days/keepDays/lastRunAt/lastArchived/lastSummary），5 段 cron 自动补秒与合法性校验，启用时 cron 必填，天数 1-3650 校验，只读角色拒绝；`ArchiveScheduler` 60 秒对账注册/注销/重建（key `data-archive-auto`），cron 触发时按当前天数自动归档并回写最近执行信息；新增 `/data-archive/schedule/get|save` 接口与页面“定时归档”配置卡片。
- **回滚执行审计接入 `/audit-log`**：`OperationRecorder` 审计来源新增 `ROLLBACK`；`SqlTicketService.rollbackBySnapshot` 的成功/部分失败/连接失败结果写入 data/operation-logs.json（操作者/工单号/成功失败跳过统计/状态）；`AuditQueryService` 支持 `source=ROLLBACK` 过滤，审计页来源下拉与标签新增“回滚执行”。
- 测试 19 例全绿（定时归档 12 + 回滚审计 7），审计/回滚/归档回归 35 例全绿；菜单保持 38 项。


---

## 66. Wave50：归档执行历史、操作审计 CSV 导出（2026-12-28，对标 NineData）

- **操作审计 CSV 导出 `/audit-log/export`**：遵循当前筛选条件（操作者/来源/时间窗），上限 500 条、时间降序，UTF-8 BOM 头、来源与状态中文标签、字段转义，POST 文件下载（RFC5987 中文文件名）；页面新增“导出 CSV”按钮。
- **数据归档执行历史 `/data-archive/history`**：`ArchiveHistoryService` 记录手动（MANUAL）与定时（SCHEDULED）归档执行（操作者/时间/归档天数/归档条数/保留条数/各目标摘要），data/archive-history.json 保留最近 100 条；页面新增“执行历史”表格，`/data-archive/history` 为只读白名单端点。
- 测试 10 例全绿（审计导出 5 + 归档历史 5），审计/归档/回滚回归 47 例全绿；菜单保持 38 项。


---

## 67. Wave51：LLM 网关端到端实测、审计导出分页与时间窗校验（2026-12-28，对标 NineData）

- **LLM 网关端到端实测**：新增 `Wave51LlmGatewayE2ETest`（JDK HttpServer 本地 mock OpenAI 兼容端点，真实 HTTP 线路验证 Bearer 鉴权头、请求体 model/messages/temperature、响应解析、HTTP 401、非法响应、读超时 IOException、动态配置优先）；部署后用本地 python mock 对运行服务实测 `/llm-config/test` 成功（22ms）、`/chat-dba/ask` 与 `/text2-sql/generate` 返回 `engine=llm`；错误密钥与超时场景自动降级 `engine=rule`。
- **审计导出分页与校验 `/audit-log/export`**：beginTime/endTime 须为 yyyy-MM-dd HH:mm:ss 且开始≤结束，page≥1，pageSize 1-500（非法 400）；支持 page/pageSize 分页并在响应头返回 `X-Export-Total / X-Export-Page / X-Export-Page-Size / X-Export-Rows`。
- 测试 13 例全绿（LLM 端到端 6 + 审计导出分页 7），LLM/审计回归 30 例全绿；菜单保持 38 项。


---

## 68. Wave52：审计异步导出任务、单点登录配置中心（2026-12-28，对标 NineData）

- **审计异步导出任务 `/audit-log`**：`AuditExportTaskService` 按筛选异步生成 CSV（最多 5000 条），任务落盘 data/audit-export-tasks.json（保留最近 20 个），CSV 落盘 data/audit-exports/；新增 `/audit-log/export-task-create|list|get|download` 接口，页面新增“异步导出”按钮与任务表格（状态/行数/下载）。
- **单点登录配置中心 `/sso-config`（菜单 39 项，侧栏【系统管理 → 单点登录】）**：`SsoConfigService` 支持 OIDC / LDAP 配置落盘 data/sso-config.json（密钥脱敏、留空清空、启用必填与 URL 协议校验、只读拒绝），`/sso-config/get|save|test` 接口，test 支持 OIDC 授权端点探测与 LDAP JNDI 绑定探测；新页面含身份源切换与测试徽标。
- 测试 17 例全绿（异步导出 6 + 单点登录 11），审计/导出/LLM 回归 29 例全绿；菜单 38 → 39 项。


---

## 69. Wave53：OIDC 单点登录登录闭环（2026-12-28，对标 NineData）

- **OIDC 单点登录闭环**：`/sso/status`（匿名，登录页入口判断）、`/sso/authorize`（生成 state 存会话并 302 到 IdP 授权端点）、`/sso/callback`（state 防重放校验 → token 换票 → userInfo 取用户名 → 仅映射平台已开通账号 → 建立 Spring Security 会话 → 首页；失败 302 `/login.html?ssoError=`）；三端点在 WebAppConfig permitAll。
- 登录页新增“企业单点登录”按钮（按 `/sso/status` 显隐）并展示 `ssoError` 原因；SSO 登录写入操作审计（来源 LOGIN、动作“单点登录”、对象 SSO）。
- 测试 10 例全绿；部署后用本地 python mock IdP 实测完整闭环（302 跳转、换票表单、Bearer userInfo、会话认证、错误 state/无效 code 回登录页提示），实测后恢复禁用并清理 mock。


---

## 70. Wave54：LDAP 用户登录绑定、登录失败审计（2026-12-28，对标 NineData）

- **LDAP 用户登录绑定**：新增 `SsoLdapService`（启用且 provider=LDAP 时：服务绑定账号搜索用户 DN → 用户 DN + 密码 simple 绑定；空白密码拒绝、RFC 4515 转义防注入、失败统一返回 false）；`WebAppConfig.authenticate` 本地密码校验失败后回退 LDAP 绑定（仅限平台已开通账号，不写本地密码哈希）。
- **登录失败审计**：`loginFailHandler` 写入操作审计（LOGIN / 登录失败 / 控制台 / 原因 / FAILED，不记录密码），与登录成功审计形成完整登录留痕。
- 测试 6 例全绿（与回归共 33 例）；部署后实测错误密码 401 且审计出现“登录失败”FAILED 记录，本地正确密码登录不受 LDAP 配置影响。


---

## 71. Wave55：审计查询按状态筛选、SSO 账号映射规则（2026-12-28，对标 NineData）

- **审计按状态筛选 `/audit-log`**：`status` 参数（忽略大小写精确匹配，空=全部，可与操作者/来源/时间窗组合）对所有审计查询与导出路径（query / CSV 导出 / 分页导出 / 异步导出任务）统一生效；审计页新增状态下拉并在查询与导出中携带。
- **SSO 账号映射规则 `/sso-config`**：新增 `usernameClaim`（空 / preferred_username / name / email / sub）与 `stripDomain`（去除用户名 `@` 域后缀）配置项，`SsoLoginService.pickUsername` 优先取配置字段、缺失回退默认顺序；SSO 配置页 OIDC 区新增映射字段下拉与去域后缀开关。
- 测试 8 例全绿（与回归共 47 例）；部署后验证状态筛选页面/查询/导出与映射配置保存回显。


---

## 72. Wave56：LLM 流式问答（SSE）、审计按动作筛选（2026-12-28，对标 NineData）

- **LLM 流式问答 `/chat-dba/ask-stream`**：`LlmGatewayService.chatStream`（OpenAI 兼容 stream=true SSE：逐段 delta 回调、跳过空/非法 SSE 行、`[DONE]` 结束、HTTP 非 2xx 与未启用异常）；`ChatDbaService.askStream` 复用提示词/历史/指代消解；端点输出 SSE `delta / done / final / error` 事件并以 `[DONE]` 收束（LLM 未启用或无增量前失败自动降级规则答案）；智能诊断页新增“流式输出”复选框并逐段渲染，失败回退非流式。
- **审计按动作筛选 `/audit-log`**：`action` 参数忽略大小写模糊匹配，可与 operator/source/status/时间窗组合，查询与各类导出统一继承；审计页新增“动作（模糊）”输入框。
- 测试 6 例全绿（LLM 流式 4 + 审计动作筛选 2），回归共 39 例；部署后实测 SSE 流式（未启用降级 final；mock LLM 4 段 delta + done）与动作筛选（登录 33 条、登录失败 2 条）。


---

## 73. Wave57：SSO 自动开通默认角色策略（2026-12-28，对标 NineData）

- **SSO 自动开通策略 `/sso-config`**：新增 `autoProvision`（默认 false）与 `defaultRole`（`user` / `viewer`，默认 viewer，非法 400）；开启后 `GET /sso/callback` 对未开通的映射用户名自动调用 `UserConfigService.addSsoUser` 创建账号（角色仅 user/viewer，绝不 admin；随机密码仅存哈希；已存在不提升权限），并写操作审计（CONFIG / SSO 自动开通用户），关闭时保持“未在平台开通”拒绝。
- SSO 配置页 OIDC 参数区新增“自动开通未开通账号”开关与“自动开通默认角色”下拉。
- 测试 6 例全绿（与回归共 47 例）；部署后本地 mock IdP 实测自动开通闭环并清理测试账号。


---

## 74. Wave58：审计统计摘要（/audit-log/stats）、defaultRole 支持 operator 别名（2026-12-28，对标 NineData）

- **审计统计摘要 `/audit-log/stats`**：按当前筛选条件聚合 total、来源分布、状态分布、操作者 Top10、最近 7 天日期分布（中文标签，次数降序）；审计页新增“统计摘要”卡片并随查询实时刷新；只读白名单端点。
- **defaultRole 支持 operator 别名**：SSO 自动开通保存/读取均把 `operator` 归一为 `user`，非法角色仍拒绝。
- 测试 7 例全绿（与回归共 30 例）；部署后验证统计摘要各字段、筛选继承、时间窗 400 与 operator 别名回显。


---

## 75. Wave59：审计统计导出（/audit-log/stats/export）、LLM 流式总时长保护（2026-12-28，对标 NineData）

- **审计统计导出与 days 参数**：`/audit-log/stats` 支持 `days`（1-90，默认 7）控制日期分布条数；新增 `/audit-log/stats/export` 长表 CSV 导出（分节/键/标签/数量，UTF-8 BOM，遵循当前筛选与 days，只读白名单），审计页新增“导出统计 CSV”按钮。
- **LLM 流式总时长保护**：`LlmGatewayService.chatStream` 默认 60 秒总时长上限，超时抛 `SocketTimeoutException`（<=0 不限制），防止慢速滴流无限占用连接。
- 测试 7 例全绿（与回归共 24 例）；部署后验证统计导出 CSV 与 days 参数校验。


---

## 76. Wave60：审计导出任务失败重试、审计查询排序（2026-12-28，对标 NineData）

- **异步导出任务失败重试 `/audit-log/export-task-retry`**：仅 FAILED 任务可重试（重置排队并清除上次执行痕迹、保留筛选与 order、记录 retriedAt 后重新执行），只读角色拒绝；审计页任务列表 FAILED 行新增“重试”按钮。
- **审计查询排序 `order=asc|desc`**：asc 按时间升序、其余默认降序（忽略大小写），查询与各类导出/异步任务统一继承；审计页新增“排序”下拉。
- 测试 3 例全绿（与回归共 18 例）；部署后验证重试重跑与排序生效。


---

## 77. Wave61：修复 dash-span-12 缺失导致的 6 个工具页布局压缩（2026-12-28，UI 修复）

- **根因**：`apple-theme.css` 的 `.dash-grid`（12 列网格）只定义了 `dash-span-8` / `dash-span-4`，缺少 `.dash-span-12`，语句生成、SQL 转换、结构对比、差异修复、AI 配置、单点登录 6 个页面的整行卡片只占 1/12 列（窄竖条、文字逐字换行）。
- **修复**：补充 `.dash-grid .dash-span-12 { grid-column: span 12; min-width: 0; }` 与 `.stat-strip > .list-placeholder { grid-column: 1 / -1; }`（占位提示横跨整行）；静态样式同步到 `target/classes`。
- **验证**：Playwright 1600×960 视口实测上述页面卡片宽 1328px，生成/转换结果卡片正常显示，交互冒烟通过；菜单保持 39 项。


---

## 78. Wave62：数据追踪（/data-tracking）、审计导出任务生命周期管理（2026-12-28，对标 NineData）

- **数据追踪 `/data-tracking`（菜单 40 项，侧栏【数据资产 → 数据追踪】）**：按关键词（表名/工单号/管道名，模糊）+ 来源（SQL 工单/回滚执行/ETL 运行）聚合数据变更时间线（`/data-tracking/trace` 只读白名单）；SQL 工单命中 SQL/ID/标题/库名，回滚执行按工单号关联，ETL 运行按管道名/ID/运行 ID；时间降序、limit 1-300，缺失/损坏数据源容错。
- **导出任务生命周期**：新增 7 天 TTL 自动清理（list/create 时清理超期 SUCCESS/FAILED 任务并删 CSV，PENDING/RUNNING 保留）、`/audit-log/export-task-clear`（which=all/SUCCESS/FAILED，只读 403）与审计页“清理已结束”按钮。
- 测试 5 例全绿（与回归共 21 例）；部署后验证页面、追踪接口与清理接口。


---

## 79. Wave63：数据追踪 CSV 导出、审计导出任务定时清理（2026-12-28，对标 NineData）

- **数据追踪 CSV 导出 `/data-tracking/export`**：复用关键词/来源/limit 过滤（最多 300 条），UTF-8 BOM + 中文来源标签 + 字段转义，text/csv 附件下载（只读白名单；source 非法 400 JSON）；数据追踪页新增“导出 CSV”按钮。
- **导出任务定时清理**：`AuditExportTaskService.scheduledPurge()` 每小时间隔清理超 7 天 SUCCESS/FAILED 任务并删 CSV（PENDING/RUNNING 保留），返回清理数。
- 测试 4 例全绿（与回归共 18 例）；部署后验证导出与定时清理注册。


---

## 80. Wave64：数据追踪事件关联跳转、SSO 会话与安全策略只读摘要（2026-12-28，对标 NineData）

- **数据追踪事件关联跳转 `/data-tracking`**：时间线“对象 / 引用”列按来源渲染为链接——SQL 工单 / 回滚执行跳 `/sql-ticket`，ETL 运行跳 `/etl-pipeline`（doLoader 加载，兜底 location.href）。
- **会话与安全策略只读摘要 `/sso-config/session-policy`（只读白名单）**：返回会话超时（秒/原始值，支持裸秒/ms/s/m/h/d 后缀，非法回退 1800）、最大并发会话（1）、会话固定防护（migrateSession）、CSRF、严格模式、单点登录与自动开通状态；SSO 配置页新增“会话与安全策略”只读卡片。


---

## 81. Wave65：LLM 流式能力探针、流式客户端断开取消（2026-12-28，对标 NineData）

- **LLM 流式探针 `/llm-config/test-stream`**：`LlmGatewayService.probeStream` 发起短 SSE 流式调用并收集 deltas/chars/sample（ok 仅当至少 1 段增量；401/超时/空流/未启用返回 ok=false + error）；LLM 配置页新增“测试流式”按钮与徽标。
- **流式客户端断开取消**：`/chat-dba/ask-stream` 每次写出增量后检查 `PrintWriter.checkError()`，断开即抛异常中断上游 `chatStream` 读取并断开连接。
- 测试 6 例全绿（与回归共 27 例）；部署后验证探针接口（未启用 ok=false、mock SSE 启用后 ok=true）。
- 测试 3 例全绿（与回归共 36 例）；部署后验证策略接口与页面卡片。


---

## 82. Wave66：LLM 多模型场景路由（chatModel / text2SqlModel）（2026-12-28，对标 NineData）

- **场景模型配置 `/llm-config`**：新增 `chatModel`（智能诊断 / 流式）与 `text2SqlModel`（语句生成），留空回退主模型，长度 ≤100 校验；配置页新增对应输入框。
- **网关路由**：`LlmGatewayService` 新增 `chatModel()` / `text2SqlModel()` 与带 `modelOverride` 的 `chat` / `chatStream` 重载（空或等于主模型时委托原实现保持兼容）；`ChatDbaService` 与 `Text2SqlService` 分别使用场景模型。
- 测试 3 例全绿（与回归共 29 例）；部署后验证配置回显与清空。


---

## 83. Wave67：场景模型探针与展示、审计导出任务批量重试（2026-12-28，对标 NineData）

- **场景模型探针与展示 `/llm-config`**：`probeStream` 使用智能诊断场景模型（`chatModel`，空回退主模型）并返回 `model`；配置页“当前状态”新增“生效模型”行展示主 / 智能诊断 / 语句生成模型值。
- **导出任务批量重试 `/audit-log/export-task-retry-all`**：所有 FAILED 任务一次重置 PENDING 并按顺序重跑（SUCCESS/RUNNING/PENDING 不受影响，只读角色 403，返回 `{retried}`）；审计页新增“重试全部失败”按钮。
- 测试 4 例全绿（与回归共 29 例）；部署后验证探针模型与批量重试。


---

## 84. Wave68：LLM 回答回显场景模型、数据追踪跳转预填工单关键词（2026-12-28，对标 NineData）

- **LLM 回答回显模型**：`/chat-dba/ask` 与流式 `done` 事件、`/text2-sql/generate` 的 LLM 路径结果新增 `model` 字段（实际使用的场景模型，规则路径不含）；智能诊断页回答末尾显示“模型：xxx”徽标。
- **数据追踪跳转联动预填 `/data-tracking`**：点击作业/回滚对象跳转 `/sql-ticket` 后自动填入 `#ticketKeyword` 并调用 `sqlTicketLoad()` 查询，一键定位对应工单。
- 测试 3 例全绿（与回归共 20 例）；部署后验证回显字段与页面脚本联动。


---

## 85. Wave69：LLM 用量统计、审计导出任务活跃期自动轮询（2026-12-28，对标 NineData）

- **LLM 用量统计 `/llm-config/usage`（只读白名单）**：`LlmGatewayService` 进程内累计问答/流式调用次数、成功失败、平均与最大延迟、最近调用时间与错误（`doChat`/`doChatStream` 埋点，前置校验失败不计入）；LLM 配置页新增“LLM 用量”行自动展示。
- **导出任务活跃期自动轮询**：审计页任务列表存在 PENDING/RUNNING 时每 1.5 秒自动刷新，全部结束即停止。
- 测试 1 例全绿（与回归共 28 例）；部署后验证用量接口与页面展示。


---

## 86. Wave70：LLM 用量按模型拆分与重置、数据追踪 ETL 对象定位预填（2026-12-28，对标 NineData）

- **LLM 用量按模型拆分与重置 `/llm-config`**：`usageStats()` 新增 `byModel`（model → calls/success/failed，按调用次数降序）；新增 `POST /llm-config/usage/reset`（只读角色 403）清零全部统计；配置页“LLM 用量”行显示按模型分布并新增“重置用量”按钮。
- **数据追踪 ETL 对象定位预填 `/data-tracking`**：ETL 事件跳转 `/etl-pipeline` 后按 `data-id` 或名称文本匹配管道列表项并点击选中，直接查看对应管道运行历史。
- 测试 2 例全绿（与回归共 16 例）；部署后验证 byModel 字段与重置接口。


---

## 87. Wave71：LLM 用量按日统计、审计导出任务最大尝试次数（2026-12-28，对标 NineData）

- **LLM 用量按日统计 `/llm-config/usage`**：`usageStats()` 新增 `byDay`（最近 7 个有数据日期、日期升序，含 calls/success/failed）；配置页“LLM 用量”行显示“近 7 天”摘要；重置同时清空按日统计。
- **导出任务最大尝试次数**：`MAX_ATTEMPTS=3`，执行递增 `attempts`；达上限的 FAILED 任务单条重试返回 400、批量重试跳过；任务列表显示尝试次数（×N）与“已达重试上限”。
- 测试 4 例全绿（与回归共 19 例）；部署后验证 byDay 与重试上限。


---

## 88. Wave72：LLM 用量 CSV 导出、数据追踪时间线排序（2026-12-28，对标 NineData）

- **LLM 用量 CSV 导出 `/llm-config/usage/export`（只读白名单）**：UTF-8 BOM 长表（分节/键/调用次数/成功/失败），含汇总、按模型、按日各节与字段转义；配置页新增“导出用量”按钮。
- **数据追踪时间线排序 `/data-tracking`**：`order=asc` 时间升序、其余默认降序（忽略大小写），查询与 CSV 导出统一继承；页面新增“排序”下拉。
- 测试 4 例全绿（与回归共 20 例）；部署后验证导出与排序。


---

## 89. Wave73：LLM 用量按场景统计、排序偏好记忆（2026-12-28，对标 NineData）

- **LLM 用量按场景统计 `/llm-config`**：`usageStats()` 新增 `byScene`（chat / stream / text2sql / probe，按调用次数降序）；`Text2SqlService` 与 `probeStream` 通过线程场景标记采集；用量 CSV 导出新增“按场景”节；配置页显示按场景摘要。
- **排序偏好记忆**：数据追踪页与审计页用 localStorage 记住排序选择（`dbsync_dt_order` / `dbsync_al_order`），重新进入自动恢复。
- 测试 2 例全绿（与回归共 22 例）；部署后验证 byScene 与页面标记。


---

## 90. Wave74：系统配置运行参数在线查看、审计导出任务进度百分比（2026-12-28，对标 NineData）

- **运行参数在线查看 `/system/runtime-info`**：只读返回 JVM 指标与白名单前缀的 Spring 配置项（key 字典序、最多 120 项），敏感键值一律脱敏为 `******`；/system 页面底部只读“运行参数”卡片展示。
- **审计导出任务进度百分比**：任务新增 `progress`（0 创建 / 30 执行中 / 80 数据已生成 / 100 完成，失败归零；旧任务按状态推导），审计页任务状态旁显示 `xx%`。
- 测试 7 例全绿（与回归共 18 例）；部署后验证接口与页面标记。


---

## 91. Wave75：LLM 用量按日趋势与 SVG 折线图、数据追踪筛选条件记忆（2026-12-28，对标 NineData）

- **LLM 用量按日趋势 `/llm-config/usage/trend`（只读白名单）**：`days` 1-30（默认 7），返回最近 days 天连续日期 `points`（无数据补 0），配置页用量行下方以内联 SVG 折线图展示近 7 天趋势（圆点悬停明细，重置后自动刷新）。
- **数据追踪筛选条件记忆**：关键词 / 来源 / 最大条数写入 localStorage `dbsync_dt_filter`，重新进入页面自动回填并查询（来源白名单、条数 1-300、关键词截断 200 字）。
- 测试 3 例全绿（与回归共 22 例）；部署后验证接口与页面标记。


---

### 热修复：ETL 管道页面脚本语法错误（2026-12-28）

- 修复 `etl-pipeline.js` 中 `TYPE_META` 对象 `SQL_TICKET` 行缺少逗号导致整个脚本 `Unexpected identifier 'NOTICE'` 解析失败、/etl-pipeline 页面一直「正在加载管道…」且所有按钮无响应的问题；Playwright 实测新建管道、添加节点、自动布局与 12 个按钮处理函数均恢复正常。


### 热修复：操作手册页面 500 与全站页面可用性巡检（2026-12-28）

- 修复 `/manual` 500：手册文本中的裸 `<=0`（Wave59/65 描述文字）被 Thymeleaf/attoparser 当作元素开始解析导致模板渲染失败，已转义为 `&lt;=0` / `&gt;0`。
- 门禁增强：`tools/check_manual_sync.py` 新增"文本节点裸 `<` 检查"（近似 attoparser 规则，跳过 script/style 与属性值），同类问题今后提交前即被拦截。
- 全站巡检结果：40 个侧栏菜单页面 curl + Playwright 实测全部 200 且渲染正常、0 JS 错误；43 个 JS 文件 `new Function` 语法全检通过；JS/HTML/CSS 的 src 与 target/classes 逐字节同步；子页面 `.html` 直接访问统一 302（安全策略）；boot.log 0 ERROR。


---

## 92. Wave76：LLM 用量趋势区间切换、运行参数关键字过滤（2026-12-28，对标 NineData）

- **LLM 用量趋势区间切换 `/llm-config`**：趋势折线图上方"近 7 天 / 近 14 天 / 近 30 天"按钮（当前高亮），选择即重拉趋势并写入 localStorage `dbsync_lc_trend_days`（非法回退 7），重进页面自动恢复。
- **运行参数关键字过滤 `/system`**：运行参数卡片"过滤"输入框按配置项 / 当前值实时过滤（忽略大小写），显示"N / M 项"计数，无匹配提示、清空恢复。
- 纯前端增强（菜单保持 40 项、无新接口）；LLM 等回归 16 例全绿；Playwright 实测切换 / 记忆 / 过滤 / 清空联动正确、0 JS 错误。


---

## 93. Wave77：LLM 用量趋势 CSV 导出、数据追踪快捷筛选收藏（2026-12-28，对标 NineData）

- **LLM 用量趋势 CSV 导出 `/llm-config/usage/trend/export`（只读白名单）**：`days` 1-30（默认 7），UTF-8 BOM CSV（表头「日期,调用次数,成功,失败」+ 连续日期逐行 + 合计行；非法 400 JSON）；AI 配置页趋势区间旁“导出趋势”按钮按当前区间导出。
- **数据追踪快捷筛选收藏**：关键词 / 来源以命名收藏保存到 localStorage `dbsync_dt_favorites`（最多 10 个），下拉选择即回填并查询，可确认删除。
- 测试 4 例全绿（与回归共 17 例）；部署后验证接口与页面交互（Playwright 0 JS 错误）。


---

## 94. Wave78：openGauss / GaussDB 连接器、数据库支持能力矩阵（2026-12-28，对标 NineData 数据源支持面）

- **openGauss / GaussDB 连接器**：两个新模块 `dbdatasync-connector-opengauss` / `dbdatasync-connector-gaussdb`（`extends PostgreSQLConnector`，兼容 PG 线协议复用 PG 驱动直连；全量 / 结构 / 对比与 PG 一致，增量仅定时轮询），连接管理类型下拉 22 → 24 种。
- **数据库支持能力矩阵**：`POST /connector/capability`（只读白名单）返回 24 库型（关系型 13 · 分析型 4 · NoSQL 3 · 消息 2 · 文件 1 · 接口 1）的源 / 目标 / 全量 / 增量 CDC / 结构迁移能力，并与运行时 SPI 注册交叉校验（matrixOnly / noMatrix 均应为空）；连接管理页底部「数据库支持矩阵」卡片展示。
- 测试 4 例全绿（与回归共 16 例）；部署后验证 24 类型注册、矩阵接口与页面渲染（Playwright 0 JS 错误）。


---

## 95. Wave79：整库迁移大表自动分片并发读（2026-12-28，对标 NineData 大表并行迁移）

- **FullSplitPlanner 自动分片决策**：整库迁移对有主键的表自动启用单表分片并发读——数值主键 `value` 值域算术均分、非数值主键 `sample` 采样均分（抗倾斜）、无主键保持串行（存量零影响）；分片数 `clamp(threadNum, 2, 8)`，`dbdatasync.fullsplit.slices` 可覆盖 2~64，`dbdatasync.fullsplit.enabled=false` 一键回退。
- **安全降级**：空表 / 值域不足 2 片 / 无游标分页自动回退串行；分片读共享任务启停与进度计数，任一分片异常聚合上抛。
- 测试 8 例全绿（分片相关回归 43 例全绿）；部署后实测日志进入分片分支并正确降级、0 新增 ERROR。


---

## 96. Wave80：H2 连接器方言修复与分片并发端到端真机实测（2026-12-28，对标 NineData 分片迁移验证）

- **H2Connector 修复 7 项方言缺陷**：反引号/INSERT IGNORE/ON DUPLICATE KEY UPDATE（改 `MERGE INTO ... KEY(...)`）/DROP TABLE/建库（文件库空操作）/catalog-schema 元数据检索/源表 DDL（INFORMATION_SCHEMA + getPrimaryKeys）——H2 现在可作为整库迁移的真实源与目标（含覆盖写与自动建表）。
- **分片并发端到端真机实测**：H2 文件源 5000 行数值主键表 → H2 目标，5 分片值域均分并发读 554ms，目标 COUNT=5000、SUM(AMOUNT) 与源精确一致、0 SQL 语法错误。
- 测试 6 例全绿（parser 分片回归 38 例全绿）；真机实测数据一致性精确校验通过。


---

## 97. Wave81：写失败与分片断点一致性修复（2026-12-28，迁移可靠性）

- **问题**：分片写入大面积失败（方言 / 连接等系统性错误）时分片完成标记不回滚——重跑跳过该分片，数据永远不再写入（Wave80 真机实测发现）。
- **修复**：`executeSlice` 分片级失败统计（成功/失败行数逐批累加），读空退出前校验——**大面积失败（失败 ≥ 成功）抛异常使分片失败**（不标记完成，重跑重读）；少量行级失败仍走失败明细队列（可重推，避免整片重复写）。
- **真机三段式验证**：缺列目标 → 分片失败不标记；同任务重跑 → 0 次断点跳过、分片重执行；目标修复后重跑 → 4 分片完成、COUNT=500、SUM 与源精确一致。parser 分片回归 43 例全绿。


---

## 98. Wave82：写端批大小按目标类型自适应上限（2026-12-28，异构写入保护）

- **SQL Server 参数上限保护**：每语句最多 2100 参数（batch 行数 × 列数），超限直接报错；写通道按 2000 / 写入列数自动下调本批切分粒度（最小 1），不改任务配置值、记 INFO 日志；非 SQL Server / 列数未知不限制。
- 测试 3 例全绿（parser 分片回归共 46 例）；H2 写路径真机回归 200 行 4 分片正确、无上限类型不触发下调。


---

## 99. Wave83：整库迁移分片进度展示（2026-12-28，迁移透明化）

- **`POST /database-sync/sliceProgress`（只读白名单）**：每表 `{sliced, totalSlices, doneSlices, done, pageIndex, cursor}`——数据与迁移执行侧分片断点（`Meta.snapshot.tableProgress`）同源。
- **任务详情页「分片进度」列**：分片表显示 `已完成/总分片数` 徽标（悬停显示断点页码与游标），串行表显示"已完成/串行"；每次查询前自动刷新。
- 测试 4 例全绿（Wave78 回归共 6 例）；真机 300 行 4 分片任务验证接口与页面渲染（Playwright 0 JS 错误）。


---

## 100. Wave84：SQLite 方言修复与类型名剥精度通用兜底（2026-12-28，连接器可靠性）

- **SQLiteConnector 修复 5 项**：建库空串（文件库连接即建库）、databaseExists（sqlite_master）、目标建表 CREATE IF NOT EXISTS、源表 DDL（PRAGMA table_info，类型剥精度）、DROP IF EXISTS——SQLite 可作整库迁移源与自动建表目标。
- **通用修复**：`AbstractSchemaResolver` 带精度类型名（`NUMERIC(18,2)` 等）按裸名兜底匹配——各库 JDBC 返回带精度 TYPE_NAME 时值转换不再误报不支持。
- 测试 4 例全绿（biz 512 + parser 65 全量回归全绿）；真机 SQLite(500 行)→H2：4 分片并发、COUNT=500、SUM 与源精确一致。


---

## 101. Wave85：H2→SQLite 反向真机实测与跨库类型归一（2026-12-28，SQLite 双向闭环）

- **SQLiteConnector.getMetaInfo 覆写**：xerial JDBC 对不存在的表抛 `Table not found`（其它驱动返回空集）——捕获并返回空列 MetaInfo，目标表缺失（自动建表场景）不再误报。
- **H2 源 DDL 类型归一**：`CHARACTER VARYING`→`VARCHAR`、`CHARACTER`→`CHAR`、`DOUBLE PRECISION`→`DOUBLE` 等 SQL 标准名归一为跨库通用名；SQLite 字符串类型补注册标准变体（防御）。
- 测试新增 6 例全绿（biz 512 + parser 65 全量全绿，共 596 例）；真机 H2(300 行)→SQLite 覆盖写：4 分片并发、COUNT=300、SUM=496,650 精确一致——**SQLite 双向闭环完成**。


---

## 102. Wave86：分片进度自动轮询与状态提示条（2026-12-28，迁移透明化）

- **自动轮询**：任务运行中（有未完成分片）详情页每 3 秒刷新分片进度并就地更新徽标（不重拉明细表）；全部完成自动停止；筛选/翻页后恢复。
- **状态提示条**：运行中「分片迁移进行中 N/M（每 3 秒自动刷新）」、完成绿色「全部 N 个分片表已完成」、无分片串行说明。
- 纯前端增强（无新接口）；Playwright 实测终态渲染、轮询停止、0 JS 错误。


---

## 103. Wave87：迁移详情页失败明细重推入口（2026-12-28，失败处理闭环）

- **重推按钮 + 失败重推弹窗**：明细行 `failTotal>0` 出现「重推」按钮 → 按目标表过滤链路健康死信（`/link-health/deadLetters`）逐行展示 → 行内「重推」调 `/link-health/deadLetters/replay`（Wave27 死信重放：BINLOG_DATA 反序列化重写目标），成功行内移除。
- 死信级（永久故障）失败可直接行内重推；可重试级失败显示引导（链路健康页）——逐行 id 批量重推为下轮候选。
- 纯前端（复用既有接口）；Playwright 实测缺列失败任务：按钮/弹窗/空态引导/0 JS 错误全部正确。


---

## 104. Wave88：逐行失败明细查询与可重试级失败行重推（2026-12-29，失败处理闭环补齐）

- **`POST /database-sync/failRows`（只读白名单）**：按表映射查 TASK_DETAIL 逐行失败明细（排除表级汇总行，返回 `{id, event, error, createTime}`，limit 1~1000）——可重试级与死信级统一来源。
- **失败重推弹窗升级**：改用 failRows（Wave87 死信过滤方案仅覆盖死信级）；行 id 直接调 `POST /monitor/sync`（BINLOG_DATA 反序列化重写 + 可确认写入 + 失败数自减），成功行内移除。
- **真机闭环**：H2 源 150 行含 50 行 NULL + 目标 NOT NULL → failRows 50 行（完整错误标签）→ Playwright 弹窗渲染 → 修复目标后重推 1 行成功行内移除（49 行）、0 JS 错误。biz 512 + parser 65 全量回归全绿（共 577 例）。


---

## 105. Wave89：一键批量重推与重推假成功根因修复（2026-12-29，失败重推闭环深化）

- **一键批量重推**：弹窗「一键重推全部」按钮（串行逐行 /monitor/sync，成功行内移除、进度 i/N、完成汇总并自动刷新明细）；单行重推成功后 600ms 自动刷新 failTotal。
- **假成功根因修复（重要缺陷）**：Wave88 用 tableGroupId 作 sync metaId → 表级 Meta 查不到 → getData 空分表空行 → sync「binlogData 空直接返回」= 假成功（不写入/不删除/不自减）。修复：failRows join Meta 表返回真实表级 Meta ID，重推用行自带 metaId——**明细删除与失败数自减真实生效**（实测 50→49）。
- 遗留（下轮）：重推写入目标侧 BufferActuatorRouter metaId 路由深层问题（写确认成功但目标未落行）。biz 512 + parser 65 全量回归全绿（共 577 例）。


---

## 106. Wave90：重推直写链路重构（2026-12-29，数据安全修复）

- **六层缺陷修复**：① Router 静默丢（整库迁移无通道绑定 → generalBuffer pickers 空丢弃）——新增 `ParserComponent.writeReplay` 直写；② 连接销毁——`ensureMigrationConnections` 重推前重建；③ `sync` 加 `migration` 分支（链路场景零回归）；④ 伪 Mapping 键 null——回退表组连接器；⑤ H2 无 SchemaResolver——UTF-8 兜底反序列化；⑥ getData 列限制——`getDataFull` 全列查询；failRows metaId 修正为 taskId。
- biz 512 + parser 65 全量回归全绿（共 577 例）；H2 端到端三要素未完全闭环（尚有一层，Wave91 定位收口）。


---

## 107. Wave91：重推端到端闭环收口（2026-12-29）

- **根因**：表组 fieldMapping / command 均为运行期构建、不回写存储——任务结束后重推读到空值。
- **三层兜底**：getBinlogData fieldMap 按源列；writeReplay 按源列构建同名列映射 + 按 stub 重建命令（内存态）。
- **真机三要素全通**：单行重推 target 40→41 / failRows 20→19；批量 19 行全成功 → **target=60、SUM=3660 与源精确一致、failRows=0**。biz 512 + parser 65 全量回归全绿（共 577 例）。


---

## 108. Wave92：Redis 源端能力矩阵修正（2026-12-29）

- **矩阵纠正**：Wave78 矩阵将 Redis 标记「暂仅支持目标写入」过时——Wave32 已实现源端全量读取（SCAN 分页 + redis_kv 半结构化表抽象）。矩阵更新 `source=true / fullSync=true`（note 说明 SCAN 分页、无断点游标），Wave78 测试断言同步。
- 部署验证：`/connector/capability` Redis 项返回 source/target/fullSync=true；24 库型矩阵与 SPI 一致。真机 Redis→H2 回归受环境限制（无 Redis、EPEL 403）留待环境可达。Wave78 测试 2 例全绿。


---

## 109. Wave93：重推场景前端完整联动回归（2026-12-29，真成功闭环验证）

- **Playwright 全链路实测**（Wave88-91 后端闭环后的首次真成功前端回归）：详情页重推按钮 → 弹窗 15 行 → 单行重推行内 15→14 → 一键批量重推 14 行 → 空态；最终 target=45、SUM=2070 精确一致、failRows=0、0 JS 错误。
- 已知细节：明细 failTotal 显示滞后（后端已自减、数据层正确）——前端局部刷新列 Wave94 候选。纯验证轮（无代码改动）。


---

## 110. Wave94：明细 failTotal 重推自减落点纠正（2026-12-29，显示一致性）

- **根因**：明细 failTotal 显示来源是**表级 Meta 行** FAIL（join TABLE_GROUP_ID），重推自减只减**任务级行**——数据层分裂导致显示不刷新。
- **修复**：sync 删除段查表级 Meta 行（`findTableLevelMetaId`）同步 `fail(-1)` 双自减。
- **真机闭环**：单行重推 failTotal 10→9；批量 9 行后 failTotal=0、failRows=0、target=30、SUM=930 精确一致——明细失败数随每次重推实时下降。biz 512 例回归全绿。


---

## 111. Wave95：明细失败数变化高亮动画、磁盘清理（2026-12-29）

- **failTotal 变化高亮**：重推/任务推进后行内失败数变化即绿色闪烁 1.6s（`ds-fail-cell` + 快照对比，纯 JS 内联样式）。
- **磁盘治理**：清理 /tmp 临时与系统日志（释放约 300M，可用 1.5G）。
- **分片自动重跑评估结论**：不建议默认自动重跑（根因未修复时浪费资源）——现有闭环（失败分片不标记完成 + 进度展示 + 失败行重推）已完整。
- Playwright 验证：data-fail-value 10→9、绿色闪烁 + transition 生效、0 JS 错误；biz 512 例回归全绿。


---

## 112. Wave96：全站页面巡检回归（2026-12-29，质量轮）

- **40 个侧栏菜单逐页巡检**（距 Wave76 上次全站巡检已 20 轮）：渲染内容全部非空（/manual 113K 完整）、**0 console 错误 / 0 pageerror**。
- **43 个 JS 文件** fetch + `new Function` 语法全检全部通过。
- .m2 持续治理（502M→501M，收益有限）；磁盘可用 1.5G。纯验证轮（无代码改动），巡检即交付。


---

## 113. Wave97：连接健康池外探测、Redis→H2 端到端打通（2026-12-29，真机回归触发修复）

- **修复① `ConnectorFactory.isAlive`**：池中无实例时（`preload.enabled=false` 不预热场景）临时建连真实探测——此前直接 false 导致全部连接器健康检查误报失败。实测 Redis-170 / PG-170 连接测试转成功。
- **修复② Redis 源端整库迁移**：`getMetaInfo` 无条件返回 redis_kv 固定列（此前回显 pattern 空→「源表缺少字段元数据」）；`RedisStringType` 补齐 varchar/text 等文本族类型名（此前只注册 STRING）。
- **Redis→H2 端到端**（Wave92 回归补齐）：13 键（hash JSON + 中文）→ H2 redis_kv **任务完成、13 行精确一致、数据无损**。biz 512 例回归全绿。


---

## 114. Wave98：openGauss/GaussDB catalog 修复与端到端打通（2026-12-29，真机闭环）

- **环境修正**：170:5432 实为 MySQL 8.0.42（此前误记为 PG）；PG-170 凭据错误；Kingbase-170（54321）可用。
- **修复**：PG 驱动 `getColumns(catalog=库名,...)` 在 Kingbase/openGauss 系返回 0 列——openGauss/GaussDB 覆写 `getCatalog` 返回 null（JDBC 直测实证）。
- **openGauss→H2 端到端**（连 Kingbase 54321）：4 分片并发（151ms）→ **50 行、SUM=3837.50 精确一致、中文无损**。已知限制：Kingbase TEST 既有表无主键（数据源侧设计）。biz 512 例回归全绿。


---

## 115. Wave99：openGauss 链路同步全量 + Timing 增量真机闭环（2026-12-29）

- **链路（mapping）通道全量**：FullPuller 10 行初始数据 → H2 精确一致（tableGroups 按两侧实际大小写）。
- **Timing 增量**：eventFieldName=**状态列**（值命中 timingInsert 集合才发事件）+ cron 10s → 插 5 行增量实时写入 H2（10→15）。
- 无代码改动（纯真机验证）——openGauss 连接器两条数据通道（整库迁移 + 链路同步）均真机闭环。biz 512 例回归全绿。


---

## 116. Wave100：批量重推服务端化 + 进度实时反馈（2026-12-29）

- **`POST /monitor/syncBatch`**：一次提交全部失败行（messageIds 逗号分隔 + rowMetaIds 行级对齐 + migration），服务端**单线程串行**重推（复用单行重推全部语义），立即返回批次 ID；**关闭页面不影响执行**。
- **`POST /monitor/syncBatchProgress`**（只读白名单）：total/done/ok/failed/current/costMs/errors（前 10 条失败摘要）；批次 FIFO 保留最近 50 个。
- 前端弹窗改批次进度轮询（2 秒），完成后重拉失败明细 + 刷新明细 failTotal；替代 Wave89 前端逐行串行 HTTP。对标 NineData 任务进度实时反馈。
- 测试：`Wave100ReplayBatchTest` 5 例；biz 全量回归 **517 例全绿**；真实批次端到端验证通过。


---

## 117. Wave101：批量重推批次历史持久化（重推历史可审计，2026-12-29）

- 批次完成时统计快照（total/ok/failed/costMs/失败摘要）落系统 LOG 存储（type=replay_batch）；写入失败不阻断批次执行。
- **`POST /monitor/syncBatchHistory`**（只读白名单）：分页查历史批次，JSON 快照解析为统计视图——**服务重启后仍可查**（真机验证），补齐 Wave100 内存态限制；清空系统日志连带清除历史。
- 前端失败明细弹窗新增「历史批次」入口（分页表格：批次/成败/耗时/完成时间/失败摘要）。
- 测试：`Wave101ReplayBatchHistoryTest` 4 例；biz 全量回归 **521 例全绿**。


---

## 118. Wave102：GaussDB→MySQL 整库迁移真机闭环（真异构，2026-12-29）

- **PG 协议 → MySQL 协议真异构全量迁移**：GaussDB 连接器（连 Kingbase 54321）→ MySQL-170；5 分片并发 → **10 行、SUM=577.50 精确一致、中文无损**。
- **产品限制实证**：PG 系连接器（PostgreSQL/OpenGauss/GaussDB/Kingbase）结构迁移（自动建表）不支持（getSourceTableDDL 未实现）；H2 嵌入式目标建表受文件锁限制（需删连接器→外部建表→重建三步绕行）。
- 无代码改动（纯真机验证）；biz 全量回归 **521 例全绿**；测试资产已清理。


---

## 119. Wave103：PG 系结构迁移打通——getSourceTableDDL 实现（自动建表，2026-12-29）

- **`PostgreSQLConnector.getSourceTableDDL`**（一次覆盖 PostgreSQL/OpenGauss/GaussDB/Kingbase 四连接器）：information_schema 生成「列定义串 + PRIMARY KEY」，补齐 Wave102 发现的结构迁移短板（此前返回 EMPTY → 自动建表失败）。
- **类型归一**：SQL 标准名 → 跨库通用名（VARCHAR/DECIMAL/TIMESTAMP/INT…，目标方言可识别）；**DEFAULT 保真**：`'x'`/`'x'::type` 字面量提取（cast 后缀剥离），序列/函数表达式跳过。
- **真机端到端**（GaussDB→MySQL）：空目标库 + enableCopySchema → 平台自动建表（类型/长度/精度/NOT NULL/PK/DEFAULT 全保真，BOOLEAN→tinyint(1)）→ 5 分片 8 行 SUM=441.00 精确一致、中文无损。
- 测试：`Wave103PgSourceDDLTest` 6 例；PG 模块 **18 例全绿**；biz 回归 **521 例全绿**。


---

## 120. Wave104：PG 系连接器能力矩阵真机闭环（2026-12-29）

- **Kingbase/openGauss 自动建表回归**（Wave103 实现继承生效）：→ MySQL 空库 + 结构迁移，两表 DDL 全保真（类型/NN/PK/DEFAULT）、6 行 SUM=162.75 精确一致——**PG 系三连接器（Kingbase/openGauss/GaussDB）自动建表全闭环**。
- **GaussDB 链路同步（mapping）通道全量**：tableGroups 按两侧实际大小写 → FullPuller → MySQL **6 行 SUM=162.75 精确一致、中文无损**（GaussDB 整库迁移 + 链路同步两通道均闭环）。
- 无代码改动（纯真机验证）；biz 全量回归 **521 例全绿**；测试资产已清理。


---

## 121. Wave105：批量重推历史保留期治理（惰性淘汰，2026-12-29）

- **超期批次历史惰性淘汰**：保留 30 天，每次批量重推提交时触发（无需独立定时线程）——分页扫描 replay_batch LOG 行，超期逐行删除；清理失败不阻断提交。补齐 Wave101 历史无限累积短板（与「清空日志」清理语义联动）。
- **竞态修复**（测试发现 Wave101 遗留）：批次 `finished` 置位先于历史落库——调用方看到完成即查历史有「尚未写入」窗口；修正为历史落库后才宣告完结。
- 测试：`Wave105ReplayHistoryRetentionTest` 4 例；biz 全量回归 **525 例全绿**；真机验证（SQLite 直插 40 天前超期行 → 新批次提交触发 → 超期行被删、其余保留）。


---

## 122. Wave106：结构迁移 DDL 能力矩阵盘点 + SQLite 真机闭环（2026-12-29）

- **覆盖度盘点结论：数据库连接器 100% 覆盖**——11 个直接实现 + 5 个继承（dameng←Oracle、starrocks/tidb←MySQL、kingbase/opengauss/gaussdb←PG）；非关系型 7 个不适用。
- **SQLite 结构迁移真机闭环**（PRAGMA table_info 路径首验）：SQLite 源 → SQLite 目标空库 + 结构迁移 → 平台自动建表（类型/NOT NULL/PK 全保真）→ 5 分片 **8 行 SUM=414.0 精确一致、中文无损**（原计划 MySQL 目标因 170 网段再中断改本地 SQLite）。
- 无代码改动（纯真机验证）；biz 全量回归 **525 例全绿**；测试资产已清理。


---

## 123. Wave107：重推历史保留天数系统配置化（2026-12-29）

- **`replayBatchHistoryRetentionDays`**：系统配置模型 + 配置页「重推历史保留时间(天)」（1-365，默认 30）——Wave105 硬编码改运维可调，**配置字段门禁 47→48**（手册同步）。
- 清理逻辑 `resolveRetentionDays()`：缺省/异常回落 30、非法值兜底 30、超上限钳 365；每次查库读取——**配置修改即时生效**。
- 测试 2 例（全场景 + 配置化清理生效）；biz 全量回归 **527 例全绿**；真机验证（7 天配置下 8/40 天前历史被删、6 天前保留，配置恢复 30）。


---

## 124. Wave108：历史批次保留天数前端联动展示（2026-12-29）

- **`POST /monitor/syncBatchRetentionDays`**（只读白名单）：返回生效保留天数/默认天数/是否默认——Wave107 配置化的前端数据源，配置修改即时反映。
- 前端历史批次弹窗头部提示联动（「超 N 天自动清理」+ 自定义配置附注）；取数失败不阻塞列表渲染。
- 测试 2 例；biz 全量回归 **529 例全绿**；真机验证（默认 30 → 改 15 即时生效 → 恢复 30）。


---

## 125. Wave109：重推历史批次 CSV 导出（2026-12-29）

- **`POST /monitor/syncBatchHistoryExport`**（只读白名单）：分页遍历全部历史（上限 5000 行）→ UTF-8 BOM + CSV 转义（逗号/引号/换行）+ 中文表头 + 失败摘要拼串；文件下载（text/csv + Content-Disposition 中文名）。
- 前端历史批次弹窗「导出 CSV」按钮（隐藏表单 POST 下载，与审计日志导出同模式）。
- 测试 5 例；biz 全量回归 **534 例全绿**；真机验证导出文件头与 4 行历史数据完整。


---

## 126. Wave110：整库迁移任务级进度汇总（进度条，2026-12-29）

- **`POST /database-sync/taskProgress`**（只读白名单）：表级/分片级 done/total 与百分比 + 运行态（与 sliceProgress 同源聚合）。
- 前端详情页任务级进度条（百分比 + N/M 张表 + 分片 X/Y，分片口径优先）——本地聚合融入既有 3 秒轮询。
- 测试 4 例（混合/全部完成/全串行/空兜底）；biz 全量回归 **538 例全绿**；运行级真机验证待 170 网段恢复（单测与接口校验已通过）。


---

## 127. Wave111：重推历史导出 CSV 筛选联动（2026-12-29）

- **导出筛选**：完成时间窗 [startTime, endTime]（毫秒，null 不限）+ `onlyFailed`（只导含失败批次）；无筛选等同全量（旧签名转发）。
- 前端弹窗导出按钮拆「导出全部」+「仅失败批次」。
- 测试 4 例；biz 全量回归 **542 例全绿**；真机验证（全量 5 行 / 仅失败 1 行表头 / 未来窗 1 / 过去窗 5——筛选三口径全对）。


---

## 128. Wave112：前端导出时间范围选择器 + 导出行数响应头（2026-12-29）

- **时间范围选择器**：历史批次弹窗导出区下拉（全部/最近 1/7/30 天）——startTime 联动（补齐 Wave111 接口能力的前端 UI）。
- **`X-Export-Rows` 响应头**：数据行数（不含表头）——自动化消费免解析 CSV。
- 纯 UI + 响应头增强；biz 全量回归 **542 例全绿**；真机验证（4=CSV-表头、仅失败 0、选择器资源生效）。


---

## 129. Wave113：表结构对比接口（对标 NineData Schema 比对，2026-12-29）

- **`POST /database-sync/schemaDiff`**（只读白名单）：单表两侧列集合差异——仅源有/仅目标有/类型不一致（大写归一）/主键不一致/长度不一致/一致列 + 两侧列全量视图；列名大写对齐（跨库大小写差异）。
- **池外列元数据加载**（Wave97 isAlive 同模式）：临时连接查元数据后立即关闭——不依赖任务级连接池注册（首版池内报错当日修复）。
- 测试 5 例；biz 全量回归 **547 例全绿**；真机验证 SQLite→H2 全维度差异正确识别（本地零网络依赖）。


---

## 130. Wave114：结构对比前端弹窗（2026-12-29）

- 明细行「结构对比」按钮（fa-columns）→ 弹窗两侧自选连接器（dbSelect 远程搜索）+ 库/Schema/表名按行预填。
- 差异结果分组渲染（仅源有/仅目标有/类型/主键/长度不一致/一致列——红/橙/绿分级）。
- 纯前端轮；biz 全量回归 **547 例全绿**；js 资源真机生效（交互级浏览器验证受 MCP 工具能力限制，已记录）。


---

## 131. Wave115：多表批量结构对比（2026-12-29）

- **`POST /database-sync/schemaDiffBatch`**（只读白名单）：`tablePairs` 每行「源表|目标表」（目标缺省同名、逗号兼容）→ 逐表差异列表；**单表失败降级为错误项不影响整批**。
- 前端弹窗「批量模式」textarea 多表对 → 每表分段渲染（汇总 + 差异分组 + 错误降级）；分组渲染重构为单表/批量共用。
- 测试 4 例；biz 全量回归 **551 例全绿**；真机验证三表对（差异/表述差异/目标缺失 0 列降级）。


---

## 132. Wave116：结构对比 0 列显式提示（2026-12-29）

- `sourceEmpty`/`targetEmpty` 布尔标记（0 列=表不存在或无列语义——避免 0/0 差异被误读为完全一致）+ 前端黄色警示行（单表/批量共用）。
- 测试 4 例（含双侧 0 时 sameCount=0 防误报）；biz 全量回归 **555 例全绿**；真机验证（存在表自比 same=2 / 缺失表 srcEmpty=true）。


---

## 133. Wave117：结构对比结果 CSV 导出（2026-12-29）

- **`POST /database-sync/schemaDiffExport`**（只读白名单，文件下载）：批量对比逐表差异摘要（列数/一致列/各差异计数/**源/目标 0 列标记**/错误降级）；BOM + 中文表头 + `X-Export-Rows`。
- 前端弹窗「导出 CSV」按钮（隐藏表单带当前参数；单表模式自动拼单表对）。
- 测试 2 例；biz 全量回归 **557 例全绿**；真机验证（X-Export-Rows: 3 + 三行摘要——缺失表 0 列=是正确导出）。


---

## 134. Wave118：任务表组生成结构对比表对（2026-12-29）

- **`POST /database-sync/schemaDiffTaskPairs`**（只读白名单）：扫任务表组 → 每组「源表|目标表」（目标缺省同名）——打通「迁移任务 → 结构检查」闭环。
- 前端「从任务导入表对」按钮（自动勾选批量模式并填入表对）。
- 测试 4 例；biz 全量回归 **561 例全绿**；真机验证闭环（任务两表组导入 → 批量对比 same=2 + 缺失表 0 列语义正确）。


---

## 135. Wave119：两侧行数对比（COUNT 一致性，2026-12-29）

- **`POST /database-sync/rowCountCompare`**（只读白名单）：批量表对逐表两侧行数（池外临时连接 COUNT(1)——MySQL 反引号/其他双引号）；输出 sourceCount/targetCount/diff/equal；单表失败降级。
- 前端弹窗「行数对比」按钮 → 结果表格（一致绿/差 N 红/失败降级红字）。
- 测试 1 例；biz 全量回归 **562 例全绿**；真机验证（10/10 一致、5/3 差 -2、目标缺失表降级报错）。


---

## 136. Wave120：行数对比结果 CSV 导出（2026-12-29）

- **`POST /database-sync/rowCountExport`**（只读白名单，文件下载）：逐表行数一致性摘要（源/目标行数/差值/一致/错误降级——错误含逗号自动转义）；BOM + 中文表头 + `X-Export-Rows`。
- 前端弹窗「导出行数 CSV」按钮（与「导出结构 CSV」并列）。
- 测试 3 例（回归矩阵）；biz 全量回归 **565 例全绿**；真机验证（3 行导出、错误列转义正确）。


---

## 137. Wave121：结构 × 行数双维度联合检查（2026-12-29）

- **`POST /database-sync/unifiedCompare`**（只读白名单）：批量表对一次调用双维度——每表 structure（列差异）+ rows（行数一致性）+ structureOk/rowsOk/overallOk；汇总四计数；单表降级。
- 前端「联合检查」按钮（主按钮排）→ 汇总行 + 每表双徽章表格（结构/行数）+ 差异明细列。
- 测试 3 例；biz 全量回归 **568 例全绿**；真机验证四态全覆盖（双绿/结构差异/行数差异/错误 1/1/1/1）。


---

## 138. Wave122：联合检查结果 CSV 导出（2026-12-29）

- **`POST /database-sync/unifiedExport`**（只读白名单，文件下载）：双维度摘要逐表一行（结构/行数判定 + 总判定 + 差异明细计数 + 错误降级）；BOM + `X-Export-Rows`。
- 前端「导出联合 CSV」按钮（与其他导出并列）。
- 测试 4 例（行组装四态）；biz 全量回归 **572 例全绿**；真机验证（全绿/不通过/错误降级 + 转义正确）。


---

## 139. Wave123：对比工具链整体回归（2026-12-29）

- Wave113-122 十轮构建的对比工具链全链路互洽验证：**7 端点**（单表/批量结构、行数、联合 + 三导出）+ **前端 8 入口**——SQLite 固定场景（双绿/结构差异/行数差异/缺失）下各端点结果逐项互洽（批量与单表一致、联合与两单项一致、导出行数正确）。
- 无代码改动；biz 全量回归 **572 例全绿**。


---

## 140. Wave124：对比工具链手册专章（2026-12-30）

- 手册新增**第 22 章「结构对比与联合检查」**：入口/操作表/判定语义表/API 一览（8 端点）/边界说明——Wave113-123 十一轮工具链使用指南整合。
- 纯文档轮（零构建）；门禁 48/48 通过。


---

## 141. Wave125：磁盘治理 + 重推/对比交叉引用（2026-12-30）

- **磁盘治理**：删旧发布包（192MB）+ pytest 残留（122MB）+ 滚动旧日志（70MB）——可用 **1.5G→1.9G**；服务健康确认通过。
- 手册交叉引用：失败明细 → 第 22 章对比排查指引；第 22 章 → 失败明细重推修复指引（排查闭环）。
- 纯文档 + 运维轮；门禁 48/48 通过。


---

## 142. Wave126：校验模式建议（2026-12-30）

- **`POST /database-sync/validateSuggest`**（只读白名单）：联合检查结果驱动 validate-sync 模式推荐——行数不一致→full 逐行 / 结构差异→sample 抽样 / 双绿→health 健康抽查 / 错误或 0 列→none 先修复（mode + 中文 reason）。
- 前端「校验建议」按钮（模式徽章红橙绿灰 + 原因）。
- 测试 5 例（五态规则）；biz 全量回归 **577 例全绿**；真机验证四态全覆盖。


---

## 143. Wave127：校验建议一键创建校验任务（2026-12-30）

- **`POST /validate-sync/createFromSuggest`**（写操作，薄封装 add）：compareMode 白名单（full/sample/health——none 拒绝）+ tablePairs 直接透传 tableGroups（格式兼容）+ name 兜底。
- 前端「一键建校验任务」（fa-magic）：建议 → 按模式分组 → 同模式合并创建 → 结果面板（成功/失败/跳过 + 指引）。
- 纯 web 层薄封装；biz 全量回归 **577 例全绿**；真机验证（空参/none 拒绝/health+full 双任务创建成功且落库可查）。


---

## 144. Wave128：一键创建「创建后自动启动」（2026-12-30）

- `createFromSuggest` 加 `autoStart`（1/true）：创建后调 start——失败不影响创建（带任务 ID 提示可手动启动）；前端 checkbox「创建后自动启动」。
- 纯 web 层薄增强；biz 全量回归 **577 例全绿**。
- **真机全链路闭环**（日志实证）：10/8 行数不一致 → full+autoStart 创建 → 已启动 → countRows 10/8 → **diff=2 检出**——**对比→建议→创建→执行四环全通**（Wave113-128 十六轮工具链闭环）。


---

## 145. Wave129：校验建议全链路手册串接（2026-12-30）

- 手册第 22 章新增 **22.4「校验建议与一键创建执行」**：四环流程（对比→建议→创建→执行）+ 操作表 + API 一览补两行——Wave126-128 三轮能力使用指南串接。
- 纯文档轮（零构建）；门禁 48/48 通过。


---

## 146. Wave130：校验任务执行摘要回流（2026-12-30）

- **`POST /validate-sync/taskSummary`**（只读白名单）：任务级 Meta（getMetaByTaskId + TASK 级）——state（真实枚举映射 0/1/2/3）/total/**diff**/fixed + 状态中文 + executed 标记。
- 前端一键创建结果面板：已启动任务 2 秒轮询——运行中（已比对 N 行）/ 已完成（源 N / **差异 D** / 修复 F 绿徽章）。
- LLM 配置侦察结论：存 `data/llm-config.json`（本地网关 18996 无监听——实测仍阻塞）。
- 测试 4 例 + 两处真机发现即时修复（getMeta 语义/DONE=3 映射）；biz 全量回归 **581 例全绿**；真机终验（state=3 已完成 + total=10/diff=2 回流）——**五环闭环：对比→建议→创建→启动→结果回流**。


---

## 147. Wave131：五环回归脚本沉淀（2026-12-30）

- **`tools/regression_five_ring.sh`**（--keep 可选）：SQLite 固定场景一键跑通五环断言（联合检查 0/1/1、建议 health+full、一键创建+autoStart、摘要 3/9/3、清理）→ `FIVE_RING_ALL_PASS`；终跑 **PASS=7/0**。
- 手册 22.4 补执行结果回流（2 秒轮询说明）+ 脚本用法两行。
- 纯工具 + 文档轮；门禁 48/48 通过。


---

## 148. Wave132：站点巡检脚本（2026-12-30）

- **`tools/site_inspect.sh`**（--quick/--init-baseline）：42 页全站可达性（菜单 40 + 核心 2）+ 43 js 语法**基线快照对比**（检出增量风险——差值漂移/新文件即 FAIL）+ 手册基线渲染 → `SITE_INSPECT_ALL_PASS`。
- 首跑建基线 + 二次跑均 **PASS=46/0 全绿**。
- **巡检三体系成型**：site_inspect（站点）+ regression_five_ring（五环链路）+ check_manual_sync（文档门禁）。
- 纯工具轮；门禁 48/48 通过。


---

## 149. Wave133：巡检三脚本手册文档（2026-12-30）

- 手册 17 章新增 **17.5「巡检三脚本」**：三脚本表格（用法/判定/注意事项——js 基线快照随仓库走，漂移先确认再重建）。
- 纯文档轮（零构建）；门禁 48/48 通过。


---

## 150. Wave134：js 基线漂移检出能力实证（2026-12-30）

- **漂移注入实验**：注入孤立括号 → site_inspect **FAIL（基线漂移检出）**；还原 → **PASS=46/0**；五环回归复核 **PASS=7/0**；零代码变更收口（dirty=0）。
- 巡检三脚本完成「沉淀→文档→检出能力实证」三步收口。
- 纯验证轮（零构建）；门禁 48/48 通过。


---

## 151. Wave135：一键三重巡检合流（2026-12-30）

- **`tools/all_check.sh`**：按序执行站点巡检 + 五环回归 + 文档门禁——三段全过 `ALL_CHECK_PASS`（退出码=累计失败数可接 CI）；--quick/--keep 透传。
- 真机首跑全绿（46/0 + 7/0 + 门禁）；手册 17.5 补 all_check 行。
- 纯工具轮（零构建）；门禁 48/48 通过。


---

## 152. Wave136：all_check 服务自愈增强（2026-12-30）

- **0/3 段服务自愈**：巡检前置健康检测——不可达时自动按标准命令拉起（90 秒就绪等待）；自愈成功继续、失败中止提示人工排查。
- **双路径验证**：健康路径直过全绿；**自愈路径（杀服务→000）→ 自动拉起 → 三重全绿 ALL_CHECK_PASS**。
- 巡检从「要求服务可用」升级为「**保障服务可用**」；纯工具轮（零构建）；门禁 48/48 通过。


---

## 153. Wave137：能力域交付索引（2026-12-30）

- DEVELOPMENT_PLAN.md 头部新增「**第 0 节 能力域交付索引**」：十二个能力域分组（重推闭环/对比工具链/校验五环/巡检体系/连接器矩阵/迁移性能/LLM/SSO/追踪审计/设计系统/SQL DevOps/数据治理）——每域代表 Wave 与摘要。
- 纯文档轮（零构建）；门禁 48/48 通过。


---

## 154. Wave138：README 摘要章索引（2026-12-30）

- README 头部新增「第 0 节 交付摘要章索引」：十四主题域分组直达——**152 章白皮书摘要导航收口**，与 DEVELOPMENT_PLAN 第 0 节能力域索引双档联动。
- 纯文档轮（零构建）；门禁 48/48 通过。

---

## 155. Wave139：双索引交叉校验脚本（2026-12-30）

- **`tools/check_doc_index.sh`**：README 摘要章映射（**章号 = Wave + 16**）+ 单调 + Wave 覆盖一致性 + PLAN 单调 → `DOC_INDEX_PASS`。
- **首跑发现上轮「Wave+63」为编造规则**（68 处 FAIL 定位）——索引按实际区间重写。
- **all_check 升级一键四段**（新增 4/4 双索引校验）——真机全绿 `ALL_CHECK_PASS`。

---

## 156. Wave140：手册 17.5 巡检表补双索引校验行（2026-12-30）

- 手册 17.5 all_check 行更新为一键四段描述（含 check_doc_index 单独用法）。
- 纯文档轮（零构建）；门禁 48/48 通过。



---

## 157. Wave141：all_check 磁盘水位 + 巡检历史落盘（2026-12-30）

- **0.5/5 磁盘水位检查**（≥97% FAIL 附清理建议）——巡检扩展到环境健康。
- **`--log` 历史落盘**：结果追加 `all_check_history.log`（时间戳+判定+失败数+磁盘水位）——基线固化供趋势回看。
- **首跑查出文档缺口**（双索引校验价值实证）：Wave138-140 未写摘要章——补齐三章后全绿。

---

## 158. Wave142：巡检历史趋势消费（2026-12-30）

- **`tools/check_history_trend.sh`**：最近 N 次 + 累计 + **连续失败 ≥3 告警**（HISTORY_TREND_FAIL）+ 磁盘水位趋势 WARN。
- 双路径验证（健康 OK / 注入 3 失败告警检出）。

---

## 159. Wave143：趋势摘要接入 all_check 尾段（2026-12-30）

- 巡检汇总与落盘后自动输出「累计 N 次 / 连续失败 X / 磁盘 P% → C%」——**单命令完整健康视图**（五段巡检 + 落盘 + 趋势）。

---

## 160. Wave144：巡检体系手册 17.5 终态收口（2026-12-30）

- 17.5 all_check 行更新为**一键五段自愈巡检终态** + check_history_trend 独立行——Wave131-143 十三轮演进全描述。

---

## 161. Wave145：磁盘深度清理 + 巡检即收尾机制（2026-12-30）

- **磁盘深度清理**（1.8G→1.9G，96%→95%）：旧日志截断 + /tmp 历史残留清理。
- **巡检即收尾机制**：三体系就绪——后续每轮以 `all_check.sh --log` 为标准收尾动作。
- 纯运维 + 文档轮（零构建）；门禁 48/48 通过。


---

## 162. Wave146：巡检即收尾首验（2026-12-30）

- **all_check --log 首验发现文档缺口**（巡检体系检出价值第三次实证）：Wave141-145 五轮 README 摘要章未写——补齐五章后双索引全绿。
- biz 全量回归 **581 例全绿**；巡检历史第三次记录。

---

## 163. Wave147：site_inspect 关键页面内容断言（2026-12-30）

- **1.5 段内容断言**（6 核心页关键字——防「页面 200 但内容异常」）：/index/connector/mapping/validate-sync/audit-log/manual——终跑 **PASS=52/0**。
- 双层内容防护（泛词 + 精确基线）实证。

## 164. Wave148：巡检即收尾第 2 轮运转 + README 摘要补齐（2026-12-30）

- 巡检即收尾第 2 轮运转（all_check --log）：**ALL_CHECK_PASS 全绿**；巡检历史 3 次（2 PASS + 1 修复）；磁盘深度清理 96%（1.9G）。
- 预防性补齐 README 摘要章 158-162（Wave142-146）——避免 Wave 覆盖超容忍触发双索引 FAIL。

## 165. Wave149：内容断言扩展至 10 核心页（2026-12-30）

- **1.5 段从 6 页扩展到 10 页**：新增 /data-tracking/index（数据追踪）/sso-config/index（单点登录）/llm-config/index（AI 配置）/data-archive/index（数据归档）——覆盖**十大功能域**（工作台/连接/链路/校验/审计/手册/追踪/SSO/AI/归档）。
- 终跑 **PASS=56 FAIL=0** 全绿；探测确认 sidebar 40 菜单 URL 已全验证、内容断言只对确认可用功能域页扩展。

## 166. Wave150：巡检即收尾第 3 轮运转——平台自检能力完整里程碑（2026-12-30）

- **ALL_CHECK_PASS 全绿**；巡检历史第 5 次记录（4 PASS + 1 前轮修复）——趋势稳定；biz 全量回归 **581 例全绿**（基线稳定无回归）。
- **里程碑小结**：巡检体系（Wave131-149 十九轮建设）+ 巡检即收尾机制（Wave145 建立/146 首验/148-150 运转）——**平台自检能力完整**：五段自愈巡检 56 断言 + 581 单测 + 48/40 门禁 + 7 双索引。

## 167. Wave151：taskProgress 运行级真机验证（170 恢复）（2026-12-30）

- **170 网段恢复**（连续 42 轮中断后）——立即补 **Wave110 顺延项：taskProgress 运行级真机验证**。
- GaussDB→MySQL 整库迁移真机闭环（w151_t 2000 行 5 分片并发 952ms）：taskProgress **完成态实证**——slicedTables=1、totalSlices=5、doneSlices=5、**percentSlices=100**、running=false；MySQL 目标 **2000 行 SUM(ID)=2001000 精确、中文无损**。
- 双索引第 4 次检出文档缺口（README 摘要落后 4 章）——本轮补齐 164-167。

## 168. Wave152：修复手册渲染模板缓存（手册更新免重启）（2026-12-30）

- **根因**：手册页是 Thymeleaf 模板（prefix=classpath:/public/）且**模板缓存默认开启**——手册更新须重启才生效（Wave150/151 实证），巡检「手册渲染基线」在待重启窗口误报。
- **修复**：`spring.thymeleaf.cache=false`（运行配置 + 源码 dev 配置双落地）；**即时生效实证**——不重启改 target/classes 手册，curl /manual 立即可见。
- 工程收益：每轮手册更新免重启；消除巡检一个误报源。biz 回归 581 例全绿。

## 169. Wave153：巡检新增运行时健康断言（actuator 组件级）（2026-12-30）

- **防护面升级**：巡检从「页面层」下沉「**运行时层**」——/actuator/health 四断言：端点可达 + 整体 UP + **diskSpace UP（磁盘满护栏，附 free 读出）** + ping UP。
- 防护语义：防「页面 200 但运行时已劣化」；全量断言 56 → **60**。
- 纯脚本轮（零构建）；biz 回归 581 例全绿。

## 170. Wave154：巡检新增外部数据源探测段（170 可达性入历史）（2026-12-30）

- all_check 新增 0.9 段：170 三端口（KB/MY/Redis）可达性——**外部依赖不计入失败，只记录**；恢复时输出 `EXTERNAL_SOURCE_RECOVERED` + 顺延任务提示。
- --log 历史行新增 `ext=` 字段、趋势行新增外部源显示——**43 轮手动探测自动化**，恢复事件直接可观察。
- 单命令完整健康视图（服务+磁盘+外部源+站点+五环+门禁+双索引）。纯脚本轮；biz 回归 581 例全绿。

## 171. Wave155：特征列对比 ColumnProfile（对标 NineData 快速对比）（2026-12-30）

- **POST /database-sync/columnProfile**（只读）+ CSV 导出：批量表对 × 列清单**五特征核对**（COUNT(*)/COUNT(col)/COUNT(DISTINCT col)/MIN/MAX）——大数据量快速核对替代逐行比。
- **数值语义判等**（9 与 9.0 判等，防跨库型格式误报）；null 安全；mismatchFields + 中文名；单列失败降级。
- 纯新增包 biz/compare（六组静态纯函数）；**Wave155ColumnProfileTest 13 例**——biz 全量 **594 例**；H2 真机差异注入检出语义实证；五环回归 PASS=7/0。
- **追加真机核对**（170 恢复窗口）：Kingbase→MySQL 真异构 300 行（删行+改值注入）——id 列检出 cnt/nn/dis/mx、v 列检出 dis/mx、s 列仅行数差（值域不变——语义精确）。

## 172. Wave156：Timing 增量真机复验（Wave99 语义闭环）+ add 参数落库缺陷定位（2026-12-30）

- **Timing 增量闭环**（Kingbase→MySQL fullIncrement + 状态列）：全量 20 行 SUM=2100 → 注入 5 UPDATE('U')+2 INSERT('I') → **目标 22 行 SUM=6900 精确、status U/I 语义正确**——DatabaseQuartzListener 引擎跑通（cron */5 扫描 data=[22]）。
- **真实缺陷定位**：POST /mapping/add 的 Timing 参数（model/incrementStrategy/timingEventFieldName/cron）**不落库**（params 日志完整但 JSON 存默认 full/log/空//30）；/mapping/edit 同参数**全部正确落库**——add/edit checker 路径差异（Wave157 修复项）。
- Oracle 实例 ORA-01033（环境问题非凭据）；biz 回归 594 例全绿；场景清理干净。

## 173. Wave157：修复 /mapping/add 参数落库缺陷（add 直达 Timing 闭环）（2026-12-30）

- **根因**：add 只走 `modifyConfigModel`（仅 name/id/time）——model/incrementStrategy/Timing 参数从未消费，持久化恒为默认（full/log/空//30）。
- **修复**：抽公共方法 `applyModelAndIncrement(mapping, params, strict)`——add（false=未传保持默认兼容旧调用）与 edit（true=强断言原语义）共用落库路径。
- **修复后一步直达**：add 全参 → DB JSON 一次性落库正确 → **直接 start** → 全量 20 行 → 增量注入 → **22 行 SUM=6900 精确、U/I 语义正确**（无需 edit）。
- biz 回归 594 例全绿（无回归）；场景清理干净。

## 174. Wave158：Oracle 真机迁移回归首闭环 + 修复源表匹配大小写缺陷（2026-12-30）

- **缺陷**（GaussDB 小写表名掩盖两年）：loadMetaTableMap key 小写归一 vs 调用方 get 原样表名——Oracle 大写表名恒不命中（误报「源表不存在」）；JDBC 探针实证 metadata 层正常。
- **修复**：调用方 get 改 toLowerCase() 归一（一行修复）。
- **Oracle 171→MySQL 真机迁移首闭环**：300 行 **SUM=135450 精确**、5/5 分片 pct=100、中文无损；**columnProfile 跨 Oracle 三列全等**（Oracle/MySQL JDBC 特征可比）。
- 171-primary 连通性实证（19c、凭据正确）；biz 回归 594 例全绿。

## 175. Wave159：Oracle Timing 增量真机复验（Wave157 修复路径 Oracle 实证）（2026-12-30）

- **Oracle 171→MySQL Timing 增量闭环**：add 全参一次落库（fullIncrement/timing/STATUS/I/U）→ **直接 start** → 全量 20 行 → 注入增量 → **22 行 SUM=6900 精确、U/I 语义正确**——状态列触发语义在 Oracle 库型同样正确。
- DatabaseQuartzListener 对 Oracle 引擎跑通（每 5 秒扫描）。
- **Oracle 链路覆盖小结**：整库迁移（Wave158）+ Timing 增量（本轮）双闭环；biz 回归 594 例全绿。

## 176. Wave160：columnProfile 前端弹窗接入（结构对比工具链闭环）（2026-12-30）

- Wave155 API 接入**结构对比弹窗**：特征列清单输入 + 「特征列对比」按钮（五特征结果表格：行数/非空/去重/最小/最大 + 一致判定）+ CSV 导出。
- 单表/批量表对复用行数对比交互；js 基线平衡检查通过；biz 回归 594 例全绿（纯前端轮——Java 零改动）。

## 177. Wave161：特征列清单一键导入（弹窗内联动闭环）（2026-12-30）

- 结构对比弹窗「导入列清单」按钮：从最近对比结果提取**两侧共有列**（一致列+类型/主键/长度不一致列）填入特征列清单——免手敲。
- **三步一条链**：结构对比 → 导入列清单 → 特征列对比（数据校验工具链弹窗内闭环）。
- js 基线平衡通过（PASS=60）；biz 回归 594 例全绿（纯前端轮）。

## 178. Wave162：LLM 网关轻量可达性探测 ping（诊断分层）（2026-12-30）

- **POST /llm-config/ping**（只读）：HTTP 层探测**不消耗 token**——与 test（真实 chat）互补诊断：可达+chat 失败→凭据问题；不可达→网络/服务问题。
- 任何 HTTP 状态码判在线；探测不带 Authorization；3 秒超时；advice 四态文案。
- **Wave162LlmPingTest 6 例**——biz 全量 **600 例**；真机不可达分支实证（ConnectException + 建议文案正确）。

## 179. Wave163：llm-config 页「轻量探测」按钮（ping 前端闭环）（2026-12-30）

- AI 配置页加「轻量探测」按钮（lcPing）：可达 → 绿 badge「服务在线（HTTP xxx）N ms」；不可达 → 红 badge + warning 提醒。
- 与「测试连接」「测试流式」并列——**三层诊断工具齐备**（网络层/chat 层/流式层）。
- js 基线平衡通过（PASS=60）；biz 回归 600 例全绿（纯前端轮）。

## 180. Wave164：巡检 0.9 段扩展 Oracle 双实例探测（2026-12-30）

- 外部源探测从 170 三端口扩展为**五端口全景**：170（kb/my/rd/ora）+ **171（ora——Wave158/159 Oracle 真机依赖）**；历史行 ext 加 ora170/ora171（兼容旧格式）。
- 新增 ORACLE_171_ONLY 提示（171-primary 可达而 170-standby 不可达时 Oracle 任务走 171）。
- biz 回归 600 例全绿；巡检 ALL_CHECK_PASS（累计 21 次）。纯脚本轮。

## 181. Wave165：LLM 三层诊断全链路自包含实测（mock 网关）（2026-12-30）

- 本地 mock OpenAI 兼容网关（JSON + SSE）完成三层实测：**ping 可达分支首次真机验证**（reachable=true/405/3ms + 就绪文案）、**chat 28ms 成功**、**流式 3 段解析正确**。
- 配置备份/恢复/清理闭环；**外部 LLM 凭据接入时零改动即可用**（三层验证已备好）。
- biz 回归 600 例全绿；巡检 ALL_CHECK_PASS（累计 22 次）。纯验证轮。

## 182. Wave166：磁盘增长归因诊断（96% 稳态确认）（2026-12-30）

- **du 全景归因**：.m2 501M + run 库/元库 309M（必需）；/tmp 150M 主体为**其他系统测试残留**（非本平台资产不越界清理）；平台 ck 残留已清。
- **结论：96%（1.7G）为环境稳态**——无安全可回收大空间，巡检 0.5 段持续监控。
- **LDAP 对标核验**：SsoLdapService 已覆盖 authenticate/bind/test——差距清单该项实际已完成（389 不可达同 LLM 常态）。
- biz 回归 600 例全绿；巡检 ALL_CHECK_PASS（累计 23 次）。纯运维诊断轮。

## 183. Wave167：巡检 JVM 指标段（状态→指标双层防护）（2026-12-30）

- site_inspect 1.8 段：**/actuator/metrics 定量断言**——heap 使用率 <95%（防 OOM 前兆）+ cpu <95%（防饱和）+ 信息行进巡检输出。
- 全量断言 60 → **63**；终跑全绿（heap 9%、cpu 59%）；biz 回归 600 例全绿。纯脚本轮。
- 运行时层终态：**状态 + 指标双层防护**。

## 184. Wave168：迁移性能基线工具 + 连接泄漏缺陷发现（2026-12-31）

- **tools/perf_baseline.sh**：Kingbase→MySQL 1 万行 N 轮基准（中位/最好/最差 + 吞吐 + 追加式历史日志）——**首轮基线 3230ms = 3095 行/秒**。
- **重大缺陷发现（Wave169 修复）**：任务 remove **不释放连接实例**——3 轮累积耗尽 Kingbase max_connections（too many clients + 丢行 + 超时）；单轮历史场景从未暴露。
- 恢复实证（清连接器 + 重启清池 → kb=OK）；biz 回归 600 例全绿。

## 185. Wave169：修复任务/驱动 remove 连接释放（2026-12-31）

- **修复**：delete/remove 时按 `buildConnectorInstanceId(id, connId, S/T)` 静默 disconnect（database-sync 任务 + mapping 驱动双修——连接生命周期与任务绑定）。
- **决定性对照验证**（perf_baseline 3 轮）：修复前丢行/超时/连接耗尽 → **修复后 3 轮全 10000 行全部完成**（median 1586 行/秒含 3 秒可见性等待）。
- biz 回归 600 例全绿；巡检 ALL_CHECK_PASS（累计 27 次）。

## 186. Wave170：连接释放并发安全复查（2026-12-31）

- **验证三态**：运行中 remove 被拦（「请先停止」）+ stop 后 0 延迟 remove 成功（竞态窗口安全）+ 重复 remove 幂等（「驱动不存在」）。
- **连接生命周期四级证据链闭环**：发现（Wave168）→ 修复（Wave169）→ 决定性对照（3 轮全对）→ 并发安全（本轮）。
- 使用注意沉淀：mapping add 后立即 start 会被「表组统计异步中」拦（需短暂间隔）。biz 回归 600 例全绿。纯验证轮。

## 187. Wave171：五环回归环 6 连接释放常驻防护（2026-12-31）

- regression_five_ring.sh 新增**环 6**：Kingbase 源 3 轮任务 add/start/remove 循环 + **终态直连断言**（不耗尽）——Wave168-169 缺陷修复固化为常驻回归（每轮巡检自动跑）。
- Kingbase 不可达 SKIP（不计失败）；五环终跑 **PASS=10/0**；biz 回归 600 例全绿。纯脚本轮。

## 188. Wave172：手册 17.5 巡检工具表对齐（2026-12-31）

- 自查发现并修复：**perf_baseline（Wave168）未进 17.5 工具表**（补行）；**五环行未提环 6**（Wave171 补描述）；17.6 同步。
- 巡检文档同步机制「自查-发现-修复」闭环**第 4 次**实证（Wave139/141/146 后）。biz 回归 600 例全绿。纯文档轮。

## 189. Wave173：性能基线纳入巡检视野（0.6 段）（2026-12-31）

- all_check 新增 **0.6/5 性能基线状态段**：基线摘要（median/throughput/历史条数）+ **新鲜度护栏**（>7 天 PERF_BASELINE_STALE 不计失败）。
- 工具链三层闭环：Wave168 工具 → Wave172 文档 → Wave173 巡检可见性。biz 回归 600 例全绿。纯脚本轮。

## 190. Wave174：运转巩固轮（全体系 8 段全景验证）（2026-12-31）

- 巡检 8 段全工作实证（服务/磁盘/性能基线/外部源/站点 JVM+手册动态基线/五环环 6/门禁/双索引）；连续 5 次 ALL_CHECK_PASS（累计 32 次）。
- biz 回归 600 例全绿；日志轻清理。纯运转轮（零构建）。

## 191. Wave175：基线采集捕获外部中断 + 降级语义实战（2026-12-31）

- **基线第 3 次采集捕获 Kingbase 服务中断**（06:08 连接拒绝——丢行/超时是外部不可达真实反映；基线波动检测按设计工作）。
- **降级语义首次实战**：巡检环 6 SKIP、0.9 记录 kb=FAIL 不计失败——**ALL_CHECK_PASS**（外部中断不误报平台健康）。
- Wave169 修复鲁棒性：Kingbase 不可达下任务 remove 正常（残留全清）。biz 回归 600 例全绿。纯运维轮。

## 192. Wave176：趋势脚本外部源变迁事件提醒（2026-12-31）

- check_history_trend.sh 加 4.5 段：ext 逐端口对比最近两条——FAIL→OK「外部源恢复」/ OK→FAIL「外部源中断」（**历史回看视角**，与巡检时 RECOVERED 输出互补）。
- 双向变迁模拟验证正确；无变迁静默。Kingbase 中断持续（降级语义实战中）。biz 回归 600 例全绿。纯脚本轮。

## 193. Wave177：巡检 GC 暂停指标段（2026-12-31）

- site_inspect 1.8 段扩展 **jvm.gc.pause**：单次暂停 <1s（STW 异常）+ 平均 <100ms（GC 压力）双断言 + 次数/累计信息行。
- 本轮实证：2575 次 / 累计 14.9s（平均 6ms/最大 6ms——健康）；全量断言 63→**65**。
- **运行时可观测性三层终态**：heap + cpu + GC。biz 回归 600 例全绿。纯脚本轮。

## 194. Wave178：巡检历史行加 JVM 摘要（2026-12-31）

- --log 历史行追加 **jvm=heap:31%,cpu:15%**（heap used/max + cpu 独立轻量采集）——**长期趋势回看**（内存缓慢泄漏检测：今天 heap 7→15→31% 自然增长被监控）。
- 趋势行同步显示（旧格式 N/A 兜底）。**巡检历史四维时间线**：判定+磁盘+外部源+JVM。biz 回归 600 例全绿。纯脚本轮。

## 195. Wave179：自治运行日报（Wave150-179 共 30 轮）（2026-12-31）

- 16 小时连续自动交付 **30 轮**：170 恢复窗口真机闭环 → columnProfile 三轮 → Timing 缺陷修复 → **Oracle 双闭环** → **连接泄漏四部曲** → 运行时可观测三层+历史四维 → 文档/基线/趋势对齐。
- **资产**：600 单测 + 65 断言 + 五环 10 + 门禁 48 + 双索引 7 + 38 次巡检（34 PASS）+ 3 条性能基线。
- Kingbase 中断降级实战验证中。biz 回归 600 例全绿。纯日报轮。

## 196. Wave180：巡检错误日志增量段（2026-12-31）

- all_check 新增 **0.7/5 段**：两次巡检间 error.log 新增行数（>200 WARN）；首次基线 38673 行、二次增量 +13 计算正确。
- **巡检段全景（10 段终态）**：服务/磁盘/性能基线/错误日志/外部源/站点/五环/门禁/双索引/趋势。biz 回归 600 例全绿。纯脚本轮。

## 197. Wave181：功能词级内容断言（2026-12-31）

- 内容断言升级**功能词级**：llmconfig 页加「轻量探测」按钮词——**按钮渲染防退化**（页面 200 但按钮丢失场景）。
- 内容断言 10→**11**、全量 65→**66**；biz 回归 600 例全绿。纯脚本轮。

## 198. Wave182：0.7 段错误模式 top3（2026-12-31）

- 0.7 段升级**错误模式 top3**（500 行采样归并——错误画像可读）。
- **实战**：恰遇**外部源网段级全断**（170+171 首次全挂）——WARN 触发（+538 行）+ 模式 top3：`116 KSQLException/115 PSQLException/106 ORA-01033`；巡检全断下仍 ALL_CHECK_PASS。
- biz 回归 600 例全绿。纯脚本轮。

## 199. Wave183：纯运转轮（网段全断降级持续验证）（2026-12-31）

- biz 600 全绿；巡检第 42 次 ALL_CHECK_PASS（全断降级连续验证）；JVM heap 27%/GC 平均 6ms 健康。
- 纯运转轮（零构建）。外部任务继续顺延。

## 200. Wave184：错误日志自动轮转（2026-12-31）

- 0.7 段扩展**轮转**：error.log >40000 行 → 归档 error.log.1 + 本体保留 1000 行 + state 重置（防中断期刷屏无限增长）。
- **实战触发**（40339 行 → ROTATE）+ 二次巡检 0 增量（state 同步正确）；biz 回归 600 例全绿。纯脚本轮。

## 201. Wave185：纯运转轮（全断降第 4 小时）（2026-12-31）

- biz 600 全绿；巡检第 44 次 ALL_CHECK_PASS（全断约 2 小时降级稳定；日志轮转后 0 增量；GC 健康）。
- 纯运转轮（零构建）。外部任务继续顺延。

## 202. Wave186：磁盘深度清理（0.5 段阈值防护）（2026-12-31）

- 上轮瞬时 97% → 深度清理：error.log.1 gzip + info/warn/boot truncate + /tmp 五环 SQLite 残留清理。
- 水位恢复 96%<97% OK；biz 600 全绿；巡检第 45 次 ALL_CHECK_PASS。纯运维轮。

## 203. Wave187：新方向开发计划——SCD2 拉链表路线（2026-12-31）

- **用户意见**：「元数据—贴源层—血缘转换—DWD 可以关注蜈蚣表（SCD2）」。
- 调查：血缘已有（库/表/字段级）；**SCD2 空白**——新核心方向。
- **六阶段路线**（Wave187+）：① Scd2Support 纯函数（拉链 DDL/封开链 SQL/行 hash）→ ② 只读端点（preview/ddl）→ ③ 全量构建执行 → ④ 增量拉链（hash 变更识别+封开链）→ ⑤ 分层血缘整合（ODS→DWD）→ ⑥ 前端管理页。每阶段测试+真机+文档。
- 本轮计划入库（文档轮）。

## 204. Wave188：SCD2 阶段 1——biz/scd 纯函数包（2026-12-31）

- **Scd2Support**：拉链 DDL（三列追加）+ 开链/封链/重建 SQL 模板 + **行 hash 变更识别**（SHA-256 + null 哨兵）+ 链区间校验。
- **Wave188Scd2Test 15 例**一次全绿——biz 全量 **615 例**（600+15）。纯函数轮（执行层后续薄封装）。

## 205. Wave189：SCD2 阶段 2——只读端点（2026-12-31）

- **POST /scd2/preview**（源行+拉链三列模拟——首批全开链）+ **POST /scd2/ddl**（蜈蚣 DDL 生成）——RbacPolicy 只读白名单。
- 方言采样（MySQL/PG LIMIT、Oracle ROWNUM、limit≤200）；**Wave189Scd2ServiceTest 6 例**——biz **621 例**全绿。
- 端点三场景参数校验过（外部断网级；数据级待恢复）。

## 206. Wave190：SCD2 阶段 3——全量构建执行（2026-12-31）

- **POST /scd2/build**（写链路）：源全量 → 目标拉链表首批全开链（建表容错复用 + rebuild 封全重开 + 批量开链 500/批防大事务）。
- **Wave190Scd2BuildTest 4 例**——biz **625 例**全绿（SCD2 套件 25 例）；build 端点参数校验过（数据级待外部恢复）。

## 207. Wave191：SCD2 阶段 4——增量拉链（2026-12-31）

- **POST /scd2/sync**（写链路）：源 vs 目标当前链 **rowHash 三分类**（新增/变更/源删除保留历史）→ 变更封旧链 + 批量开新链。
- **Wave191Scd2SyncTest 8 例**——biz **633 例**全绿（SCD2 套件 33 例）。
- **SCD2 核心链路完成**（阶段 1-4：纯函数→只读端点→全量构建→增量拉链——用户意见核心诉求闭环）。

## 208. Wave192：SCD2 阶段 5——血缘自动补录（2026-12-31）

- **LineageService.collectScd2**：表级边（源表→拉链表）稳定幂等 ID「scd2:目标表名」；build/sync 成功后**自动补录**（WARN 不阻断）。
- 分层血缘视图：ODS→DWD 同步边 + SCD2 拉链 DWD 加工边并列可查。
- **Wave192Scd2LineageTest 3 例**——biz **636 例**全绿（SCD2 套件 36 例）。

## 209. Wave193：SCD2 阶段 6——拉链管理页（六阶段收官）（2026-12-31）

- **GET /scd2/index**（页面 + sidebar 菜单「拉链管理」41 项）：四按钮一站式（预览/DDL/构建/增量同步）+ 结果渲染；scd2.js 四函数。
- 验证：页面 200 + 4 按钮 + js 基线重建（44 文件）+ 站点巡检 **PASS=67**；biz 636 全绿。
- **六阶段路线收官**（187 计划→193 交付：纯函数→只读端点→全量构建→增量拉链→血缘→前端页——SCD2 套件 36 例——用户意见全链路落地）。

## 210. Wave194：数仓方向调研与路线图（2026-12-31）

- **用户意见**：「朝着数仓方向发展，参考先进数仓工具——差距很大」。
- **调研**：NineData 实时数仓（业务库→**Doris/StarRocks 分析端**一体化入仓+校验告警）+ dbt（SQL 模型+ref 依赖+**分层**）。
- **差距**：① 无分析型目标端（Doris/StarRocks MySQL 协议 9030 可低成本接入）；② 无分层建模管理；③ 无指标/质量规则体系。
- **六方向路线图**（Wave195+）：**A 分析型目标端**（Doris/StarRocks）→ **B 分层建模**（ODS/DWD/DWS/ADS+模型目录+分层血缘）→ **C SQL 建模任务**（dbt 风格 ref/增量物化）→ **D 质量规则** → **E 指标管理** → **F 入仓运维**。SCD2 整合为 DWD 物化选项。

## 211. Wave195：SCD2 DDL 的 Doris/StarRocks 适配 + 结论修正（2026-12-31）

- **修正**：26 个连接器模块——**Doris/StarRocks/ClickHouse 已存在**（Wave194 差距结论有误）；真差距在**链路适配层**。
- **buildScd2Ddl 四参重载**：Doris/StarRocks/SelectDB——主键前置 + **UNIQUE KEY + DISTRIBUTED BY HASH**（upsert 语义适配拉链）；无键回退 DUPLICATE 明细模型。
- **Wave195Scd2DorisTest 6 例**——biz **642 例**全绿（SCD2 套件 42 例）。

## 212. Wave196：手册第 23 章拉链管理（2026-12-31）

- **用户意见**：「这些内容要展示在操作手册」——SCD2 六阶段交付此前仅功能总表一行无操作章节。
- 新增**第 23 章**四节：入口操作/拉链语义/分析端适配/API 一览（手册 22→23 章）。
- 渲染 5 锚点 ✓ 门禁 48/48；biz 642 全绿。纯文档轮。

## 213. Wave197：SCD2 build keyColumns 透传 + 列定义修复（2026-12-31）

- build 新增 keyColumns 参数（分析端 UNIQUE KEY 拉链建表链路完整）+ **Wave190 列名无类型 DDL 缺陷修复**（列名+类型元数据组装）。
- **Wave197Scd2BuildKeyTest 4 例**——biz **646 例**全绿；磁盘 97%→96%（journal vacuum 176M）。

## 214. Wave198：数仓方向 B——分层建模管理（2026-12-31）

- **WarehouseLayerRegistry**（四层 ODS/DWD/DWS/ADS + 前缀命名规范 + 层推断）+ **模型目录**（JSON 落盘 upsert/层过滤/模糊查）。
- 端点四条（layers/models list 只读白名单；save/remove 写）；命名校验拒绝对错层前缀。
- **Wave198WarehouseLayerTest 8 例**——biz **654 例**全绿；巡检 58 次。

## 215. Wave199：支持矩阵迁手册 + 蓝徽章移除（用户意见）（2026-12-31）

- 连接管理页**矩阵移除**（页面精简——渲染区块+JS 全清）；**手册 3.9 新增 24 种全表**（静态承载+SCD2 注记）；**badge-new 全移除**（CSS+10 处）。
- 渲染 0 残留（注释/文字说明无害）；门禁 48/48。纯前端/文档轮。

## 216. Wave200：数仓分层管理页（2026-12-31）

- **GET /warehouse/index**（页面 + sidebar 菜单「数仓分层」42 项）：四层定义表 + 模型登记（命名规范校验）+ 目录（层过滤/搜索/删除）——DWD 徽标高亮。
- 页面 200 + 5 按钮渲染 + js 基线重建（45 文件）+ 站点巡检 **PASS=68**；biz 654 全绿。

## 217. Wave201：手册 meta 蓝色大段移除（用户意见）（2026-12-31）

- meta 行 **9.4K→68 字符**：精简为「版本｜基线｜日期」三段 + 变更明细指引（明细在第 18 章——信息不丢）。
- Wave35-200 全部 165 段蓝色描述串移除；巡检基线断言保留（PASS=68）；门禁 48/48。纯文档轮。

## 218. Wave202：重合目录整合（用户意见）（2026-12-31）

- 数仓分层+拉链管理**移入「数据资产」组**（六项统一入口）；页面互链；**资产总览加四层模型计数**（warehouseDWD=1 实证）。
- biz 654 全绿；巡检 60 次。整合轮（基础优化不重复开发）。


## 219. Wave203：dbt 风格 SQL 建模编译器（2027-01-01）

- **SqlModelCompiler**：ref 占位解析（模型名→表名，未注册拒绝）+ incremental_where 展开（空=全量）+ 环检测 + 物化判定；POST /warehouse/sql-model/compile（只读）编译预览。
- 编译产物交既有 ETL 管道 TYPE_SQL 执行——**不另起炉灶**（用户意见）。
- **Wave203SqlModelTest 11 例**——biz **665 例**全绿；跨日 target 损坏 class 修复（clean 重建）；巡检 62 次全绿（外部源恢复自动播报）。

## 220. Wave204：数仓分层页 SQL 建模区块（2027-01-01）

- warehouse/index 新增 SQL 建模区块：模型 SQL 编辑（ref/incremental_where 占位）+ **编译预览**联动（结果四行——产物可粘贴 ETL 执行）。
- 页面 4 锚点 + js 200 + biz 665 全绿 + 基线 PASS=68。纯前端轮。

## 221. Wave205：SCD2 Oracle 171 真机闭环 + Oracle 兼容修复（2027-01-01）

- **用户意见**：完成的开发要真实测试 170/171。三库探测：170 盘满（KB/MY 不可写）、**171 Oracle 可用**。
- **SCD2 全链路真机闭环**：build 22 行全开链 → 源 UPDATE 3 → sync closed=3/opened=3 → **封链+新链+历史 25 行**——蜈蚣表语义实证。
- **两处 Oracle 兼容修复**：VARCHAR→VARCHAR2（ORA-00902）+ 裸精度补 (255)（ORA-00906）。**671 例全绿**（665+6）。

## 222. Wave206：数仓数据质量规则引擎（2027-01-01）

- **QualityRuleRegistry** 四类规则（空值率/主键唯一/枚举合法/行数波动）+ 统计 SQL 构建；POST /warehouse/quality/templates|run（只读白名单）。
- **Oracle 171 真机检出**：脏数据注入 → ENUM_VALID 95% 非法 FAIL 检出 ✓、其余三规则通过 ✓——语义正确。
- **Wave206QualityRuleTest 15 例**——biz **686 例**全绿（671+15）。场景清理干净。

## 223. Wave207：质量规则绑定模型目录（2027-01-01）

- **绑定+runForModel**：模型级规则配置（JSON 落盘）→ 一次执行汇总 passCount/failCount/allPass；bind（4 端点——2 只读白名单）。
- **Oracle 171 真机**：3 绑定 → checks=3 pass=2 fail=1（ENUM_VALID 检出失败——语义正确）。
- **两处 Oracle 兼容修复**：persist moveFile Destination exists + Oracle 标识符引号。**692 例**全绿（686+6）。

## 224. Wave208：质量报告定时轮询（2027-01-01）

- **QualityReportService + Scheduler（60 秒周期）**：全量绑定模型质量报告自动生成落盘（保留 20 轮）+ 手动触发；POST /warehouse/quality/reports|run。
- 报告历史 3 轮实证；**703 例**全绿（692+11）。
- 用户报障「surrogates not allowed」排查：平台端中文/坏 JSON 均健壮——根因客户端侧。

## 225. Wave209：数仓指标管理第一步（指标定义 · 口径 SQL · 维度 · 派生血缘）（2027-01-01）

- **MetricRegistry 纯函数**：维度解析 / `{{ metric('指标名') }}` 引用提取 / 口径编译（引用展开为子查询）/ 只读校验（SELECT/WITH + 无分号 + 禁止 DML/DDL 整词——字符串字面量不误判）/ 环检测 / 拓扑序 / 目录汇总 / 血缘图（缺失依赖标记）。
- **MetricService + MetricController**：指标落盘 `warehouse-metrics.json`（同名 upsert，名称唯一）；POST /warehouse/metrics/list|preview|lineage（只读白名单）+ /save|remove。
- **前端指标管理区块**（warehouse/index——表单/保存/编译预览/血缘视图/目录表）+ warehouse.js 6 函数；**手册第 24 章 指标管理**。
- **Oracle 171 真机**（常驻 ODS_USER）：原子指标 用户数 + 派生指标 用户数占比 → 目录 total=2（原子 1 / 派生 1 / 维度 3）→ 编译预览展开成功 → 血缘 节点 2 · 边 1 · 拓扑序 用户数 → 用户数占比；写 SQL 与未登记引用均被拒绝。
- **Wave209MetricDefinitionTest 18 例**——biz **984 例**全绿（966+18）。

## 226. Wave210：数仓指标查询执行（口径 SQL 编译取数 · 查询历史）（2027-01-01）

- **MetricQueryRegistry 纯函数**：行数限制归一（默认 100 / 上限 1000）/ 分页包装（Oracle `WHERE ROWNUM <= n`；MySQL·Kingbase·其他 `LIMIT n`；尾随分号剥离）/ 列名规范化（小写 + 重复后缀 + 空列名 colN）/ 单元格格式化（null 保持 / byte[] 0x / 超 128 字节 `<BLOB n bytes>` / Clob·Blob 预览）/ 摘要预览前 5 行 / 历史环形保留 50 条 / 历史筛选（新→旧 + metricName 忽略大小写 + limit 缺省 20 上限 50）。
- **MetricQueryService + MetricController**：POST /warehouse/metrics/execute（注册表联动编译 + 环校验 + 只读校验双闸 + 编译后复检 + 分页包装 + 临时连接取数 + 摘要落盘 `warehouse-metric-queries.json` 原子写）+ /history（只读白名单 2 端点）；MetricService 新增 allMetrics() 联动。
- **前端指标查询执行子区块**（指标下拉目录联动 / 连接器 ID / 行数限制 / Schema / 执行查询 + 查询历史 / 执行摘要 + 动态列结果表 + 查询历史表）+ warehouse.js 5 函数；**手册 24.4 指标查询执行 + 24.5 API**。
- **Oracle 171 真机**（连接器 1570390719229726720 · 常驻 ODS_USER 20 行）：原子指标 用户数 → `SELECT * FROM (SELECT COUNT(1) AS user_cnt FROM ODS_USER) WHERE ROWNUM <= 10` → rows=[{user_cnt:"20"}]；派生指标 用户数占比 → 引用展开成功 → rows=[{ratio:"1"}]；查询历史 total=2、metricName 过滤 runs=1；负例（不存在指标 / 缺连接器 / 缺指标名）均正确拒绝。
- **Wave210MetricQueryTest 18 例**——biz **1002 例**全绿（984+18）。

## 227. Wave211：数仓指标目录与血缘收尾（主题域/维度目录浏览 + 查询结果血缘标注）（2027-01-01）

- **MetricCatalogRegistry 纯函数**：`groupByDomain` 主题域分组（空域归「未分组」）/ `dimensionIndex` 维度索引 / `upstreamChain` 传递上游链（环输入不死循环）/ `depthOf` 血缘深度（原子 0 / 派生 1+最深上游）/ `lineageOfMetric` 单指标血缘子图（目标 + 全部上游 + 相关边 + 拓扑序，大小写不敏感）。
- **Service/Controller**：POST /warehouse/metrics/catalog（只读白名单——主题域分组 + 维度索引 + 汇总）；lineage 重载支持 metricName（空 → 全量兼容；非空 → 单指标子图）；execute 响应与历史摘要新增 upstream/upstreamCount 血缘标注。
- **前端**：指标管理区块「目录视图」按钮 + 执行摘要「上游血缘」行。
- **Oracle 171 真机**（常驻两指标）：catalog → 用户域分组 + 维度索引（日期→[用户数,用户数占比]）；lineage 单指标子图（upstream/depth/边/拓扑序）；execute 派生指标 upstream=[用户数]、原子 upstream=[]；负例（不存在指标）拒绝。
- **Wave211MetricCatalogTest 11 例**——biz **1013 例**全绿（1002+11）。

## 228. Wave212：SCD2 物化选项整合·计划层（2027-01-02）

- **Scd2MaterializeRegistry**：三步计划（CTAS 中间表 → scd2 build keyColumns 透传 → DROP 清理）+ CTAS 三方言 + 标识符防注入。
- Wave212Scd2MaterializeTest 7 例——biz **757 例**全绿（750+7）。计划层先行（执行层后续）。

## 229. Wave213：SCD2 物化选项与 DWD 层拉链物化闭环（物化选项 · 物化计划 · 拉链引擎执行 · 执行历史 · SQL 建模 config 整合 · Oracle 171 真机闭环）（2027-01-02）

- **Scd2MaterialRegistry 纯函数**：config 配置块解析/剥离（`{{ config(materialized='scd2', unique_key='ID', target_table='dwd_...', scd2_strategy='sync') }}`）/ 物化策略三选一判定（显式 > config > incremental_where → FULL·INCREMENTAL·SCD2）/ 主键列解析 / 策略归一（fresh·rebuild·sync）/ DWD 层选项校验（层 DWD + dwd_ 前缀 + 连接器必填 + sync 必填主键列）/ 拉链引擎调用计划（Scd2BuildService.build / Scd2SyncService.sync 入参翻译 + DDL 骨架 + 策略提示）/ DDL 方言（Oracle VARCHAR2 / MySQL 反引号 / Doris UNIQUE KEY）/ 选项汇总与执行历史环形筛选。
- **Scd2MaterialService + Scd2MaterialController**：物化选项落盘 `warehouse-scd2-materials.json`（原子写、模型名唯一忽略大小写 upsert）；POST /warehouse/scd2-material/list|plan|history（只读白名单 3 端点）+ /save|remove|execute（写）；execute 直接调用既有 `Scd2BuildService.build`（fresh/rebuild）与 `Scd2SyncService.sync`（sync）；执行历史落盘 `warehouse-scd2-material-runs.json`（环形 50 条）；plan 联动 SQL 模型编译预览（config 剥离 → ref 展开 → 环校验 → compiledSql / refs / cycleFree）。
- **前端**：warehouse 页新增「SCD2 物化选项（DWD 层拉链物化——SQL 建模 ↔ 拉链引擎）」区块（表单 + 保存物化选项/物化计划/执行物化/执行历史 四按钮 + 结果区 + 选项表 + 执行历史表）；warehouse.js 新增 8 函数 + 初始化加载。
- **Oracle 171 真机**（连接器 1570390719229726720 · 常驻 ODS_USER 20 行）：保存选项「用户拉链物化」（dwd_ods_user_scd · keyColumns=ID · config scd2）→ 计划 compiledSql `SELECT * FROM ODS_USER`（ref 展开）→ fresh 执行 build **20 行全开链**（目标表 `"dwd_ods_user_scd"` total=20 · is_current=1 ×20 · valid_to=9999-12-31 ×20）→ 更新 sync → 执行 new=0 changed=0（无差异）；执行历史 2 条；负例 6 项拒绝；页面锚点 11 处全命中；常驻选项与目标表保留（ODS_USER 未改动）。
- **Wave213Scd2MaterialTest 24 例**——biz **1044 例**全绿。

## 230. Wave214：入仓链路运维对接巡检（入仓任务延迟监控 · 告警 · 异常恢复 · 巡检 0.65/0.85 段播报 · 任务目录回退真机闭环）（2027-01-02）

- **IngestOpsRegistry 纯函数**：期望入仓周期归一（缺省 30 / 1~1440）/ 启用归一 / 时间解析（yyyy-MM-dd HH:mm:ss 或毫秒）/ 任务类型归一（mapping·DATABASE_SYNC→SYNC · validate_sync→COMPARE）/ 延迟计算（时钟偏差归零）/ 延迟定级（≤ 周期 OK · ≤ 3 倍 WARN · 超过 CRITICAL · 无记录 UNKNOWN · 停用 DISABLED）/ 延迟文本（45s·12m·3h20m·2d5h）/ 单监控项与批量评估（手工回填 manual 优先 → 任务目录 updateTime 回退 task-catalog → none UNKNOWN）/ 告警与异常恢复判定（新增告警 · 持续告警 · 异常恢复）/ 汇总与巡检播报行 / 巡检历史环形 50 轮与筛选。
- **IngestOpsService + IngestOpsController**：监控项落盘 `warehouse-ingest-ops.json`（原子写、任务ID优先 / 任务名忽略大小写 upsert）；巡检历史落盘 `warehouse-ingest-ops-runs.json`（环形 50 轮）；POST /warehouse/ingest-ops/list|status|history（只读白名单 3 端点）+ /save|remove|run（写）；status 只读评估联动既有任务目录 DataCatalogService.tasks 回退最近入仓时间。
- **巡检对接**：all_check.sh 新增 0.85/5 段「入仓链路运维状态」（/warehouse/ingest-ops/status 播报摘要 + 历史行追加 ingest 摘要）+ 0.65/5 段「入仓链路运维（数仓三链路健康摘要）」（SCD2 物化 / 质量报告 / 指标查询落盘摘要，取最新轮次）。
- **前端**：warehouse 页新增「入仓链路运维（入仓任务延迟监控 · 告警 · 异常恢复——对接巡检）」区块（表单 + 保存监控项 / 状态评估 / 执行巡检 / 巡检历史 四按钮 + 结果区 + 监控项表 + 巡检历史表）；warehouse.js 新增 9 函数 + 初始化加载；**手册第 26 章 入仓链路运维对接巡检**。
- **Oracle 171 真机**（连接器 1570390719229726720 · 常驻 ODS_USER 未改动）：保存 4 监控项（用户入仓监控 / 延迟任务B / 严重延迟监控C / 任务目录回退项 ALL-MongoDB同步-MongoDB-170）→ status 正常 2 · 严重 2 · 新增告警 2 → run 第 3 轮落盘 → 更新严重延迟监控C 回填 -1min → status 恢复 1（CRITICAL→OK）+ 持续告警 1（ALL-MongoDB同步-MongoDB-170）→ run 第 4 轮记录恢复；history total=4、过滤与 limit 正常；负例 7 项拒绝；页面锚点 16 处 + JS 8 函数全命中。
- **Wave214IngestOpsTest 31 例**——biz **1075 例**全绿（1044+31）。


## 231. Wave215：入仓链路告警通知中心（2027-01-02）

- **通知纯函数**（IngestOpsRegistry）：自定义阈值/连续轮数累计/通知规划（NEW/ONGOING 3 轮冷却/RECOVERY + 静默抑制）/通知箱环形 200 条。
- **增值**（IngestAlertRegistry）：持续告警 WARN 连续 3 轮升级 CRITICAL（escalated）+ 通知箱未读管理（/notifications unread + /mark-read）。
- 真机闭环：run 通知落盘 4 条 → 查询（类型计数+未读）→ 标记已读 unread=0。
- 测试 39 例（31+8）——biz **1114 例**全绿（1075+31+8）。前端通知表+标记已读按钮。


## 232. Wave216：通知 webhook 投递渠道（2027-01-02）

- **WebhookRegistry 纯函数**：配置校验（http/https · 超时 1~30s · 重试 0~3 · 类型子集 · secret 头）/载荷构造/响应分类/类型过滤/结果回写。
- **真实投递**：HttpURLConnection POST JSON + 重试 + 密钥头（无新依赖）；run 通知落盘后投递，结果回写条目并持久化。
- 真机闭环（echo server）：test SENT 200（载荷完整）→ run 投递 4+1 条 → 失败路径 Connection refused 重试 2 次 → remove。
- 测试 12 例——biz **863 例**全绿（851+12）。前端 webhook 配置行（保存/连通测试/删除）。


## 233. Wave217：数仓能力全景（2027-01-02）

- **LandscapeRegistry 纯函数**：六域聚合（分层建模/质量规则/指标/拉链物化/入仓运维/告警通知）+ 播报行。
- **/warehouse/landscape/summary**（只读白名单）：单域故障回退空；数仓分层页顶部全景卡 + 巡检 0.65 段播报行。
- 真机验证：六域真实数据（合计 20 项）。
- 测试 10 例——biz **873 例**全绿（863+10）。


## 234. Wave218：表数据追踪（2027-01-02）

- **TrackerRegistry 纯函数**：快照差异（行数变化率/列增删/类型变化）+ NONE/MINOR/MAJOR 定级 + 环形 20 条 + 差异链。
- **TrackerService**：JDBC 采集（COUNT + 列清单 Oracle user_tab_columns/information_schema）；五端点（list/history 只读白名单）。
- Oracle 171 真机闭环：基线 20 行 → INSERT 3 → 差异检出 +3·15%·MAJOR → 历史差异链 → 恢复。
- 测试 10 例——biz **883 例**全绿（873+10）。前端「表数据追踪」区块。


## 235. Wave219：追踪定时轮询（2027-01-02）

- **TrackerRegistry 轮询纯函数**：周期/开关归一（缺省 30 分钟 · 1~1440）；目标键清单解析与过滤（空=全部 · 未知键拒绝）；到期判定 isPollDue/nextPollAt；轮次计数 buildPollRound（重大/轻微/无变化/基线 + 播报行）；轮次环形 20 轮 mergePollRounds；调度播报行 formatScheduleLine；轮次筛选 filterPollRounds（onlyChanges + limit 缺省 10 · 上限 50）。
- **TrackerService/Controller**：schedule 只读配置与状态；scheduleSave 保存配置；scheduleRuns 轮次历史；scheduleRun 执行一轮（复用 collectInto 快照差异采集 → 轮次入环形 → lastPollAt/roundSeq 落盘）；pollTick 定时判定入口；落盘 warehouse-tracker-schedule.json（原子写）；端点 `/warehouse/tracker/schedule|schedule-runs`（只读白名单）+ `/schedule-save|schedule-run`（写）。
- **TrackerScheduler**：@Scheduled tick 60 秒（warehouse.tracker.tickMs 可配 · warehouse.tracker.enabled 开关 · initialDelay 90 秒）——实际周期由配置 intervalMinutes 决定（改周期无需重启）；单轮异常仅记日志不中断。
- **前端**：表数据追踪区块定时采集配置行（启用/周期/目标键 + 保存定时配置/立即执行一轮/调度历史 + 状态播报行 · js 4 函数）；巡检 0.65 段追加「表数据追踪」定时轮询摘要行。
- **Oracle 171 真机闭环**：手动第 1 轮（20 行 NONE）→ Scheduler 自动第 2 轮（04:08:02 trigger=schedule）→ INSERT 1 行 → 第 3 轮差异 +1 · 5.0% MAJOR → DELETE 恢复 → Scheduler 自动第 4 轮（04:10:03）差异 -1 · 4.8% MAJOR；onlyChanges 筛选 / limit / 7 项负例拒绝；最终常驻配置 enabled=true · 30 分钟 · 全部目标（4 轮历史）。
- 测试 **Wave219TrackerPollTest 15 例**——biz 全量回归 **1161 例全绿**（1146+15 · surefire 实跑口径）；手册基线 Wave219 + 26.8 定时轮询小节。


## 236. Wave220：表数据追踪变更通知（2027-01-02）

- **TrackerNotifyRegistry 纯函数**：通知开关/冷却轮数归一（缺省 3 轮 · 0~20 · 0=不抑制）；投递类型解析（DATA_CHANGE / CHANGE_SETTLED）；重大变更通知条目（结构变化 CRITICAL · 行数重大 WARN · 连续 3 轮 WARN 升级 CRITICAL）；消退恢复通知（CHANGE_SETTLED · INFO）；通知计划 planChangeNotifications（冷却轮数内抑制 + 连续轮数累计 + 消退归零 + 状态深拷贝）；投递载荷 buildPayload（source=DBDataSync-tracker）；播报行 formatPlanLine / formatNotifyLine。
- **TrackerService/Controller**：scheduleRun 接线 notifyChanges（计划 → 通知箱环形 200 条 → webhook 投递回写 → 原子落盘 warehouse-tracker-notify.json + warehouse-tracker-webhook.json）；notifyConfig/notifyHistory 只读 + notifySave/notifyMarkRead 写；notifyWebhookList（脱敏）/notifyWebhookSave/notifyWebhookRemove/notifyWebhookTest；端点 `/warehouse/tracker/notify-config|notify-history|notify-webhook/list`（只读白名单）+ `/notify-save|notify-mark-read|notify-webhook/save|remove|test`（写）。
- **前端**：表数据追踪区块通知配置行 + webhook 配置行 + 状态播报行（js 7 函数）；巡检 0.65 段追加「表数据追踪通知」摘要行。
- **Oracle 171 真机闭环**（echo server 18999 · 冷却 3 轮）：第 7 轮 +3 行 15% MAJOR → 通知 DATA_CHANGE WARN 投递 SENT → 第 8/9 轮 MAJOR 冷却抑制 → 第 10 轮 -3 行 13% MAJOR 冷却期满通知 CRITICAL 升级（连续第 4 轮）投递 SENT → 第 11 轮无变化 消退通知 CHANGE_SETTLED 投递 SENT；连通测试 SENT 200 · 失败路径 Connection refused attempts=2 · 负例 9 项；ODS_USER 恢复 20 行。
- 测试 **Wave220TrackerNotifyTest 18 例**——biz 全量回归 **1179 例全绿**（1161+18 · surefire 实跑口径）；手册基线 Wave220 + 26.9 变更通知小节。


## 237. Wave221：数仓方向收尾复盘（2027-01-02）

- **方向 A-F 对照**：六大方向全部交付（A 协议接入无真机/B 分层建模/C SQL 建模缺调度/D 质量/E 指标/F 入仓运维超出路线图九轮增量）。
- **剩余差距**：Doris 真机 / 邮件渠道（凭据）/ SQL 建模调度 / 行级血缘。
- **环境维护**：磁盘 96%→95%（/tmp 测试遗留 424M + 轮转日志清理）。
- 文档轮——无代码改动；手册基线 Wave221。


## 238. Wave222：质量报告趋势与阈值告警（2027-01-02）

- **QualityTrendRegistry 纯函数**：通过率阈值（缺省 95%·0~100）/ 连续失败轮数阈值（缺省 3·1~20）/ 趋势窗口（缺省 10·1~100）归一；趋势点序列 + 窗口统计（平均 / 最低 / 最高 / 最近通过率 · 通过轮数 / 失败轮数 / 连续失败）+ 方向判定（IMPROVING 向好 / WORSENING 走弱 / STABLE 稳定 / NONE 样本不足）；四类告警（PASS_RATE_LOW / CONSECUTIVE_FAIL / CONDITION_FAILED / CONDITION_RECOVERED）+ 告警箱环形 100 条 + 未读计数（lastReadAt）。
- **六端点**：/warehouse/quality/reports/trend|alerts|alert-config|export（只读白名单）+ /reports/alert-save + /reports/alerts/mark-read（写）；runAll 每轮落盘后评估告警并落盘 warehouse-quality-alerts.json；巡检 0.65 段「质量报告告警」摘要行。
- 真机验证（Oracle 171 ODS_USER 20 行）：注入 3 行 NULL NAME → 第 1 轮 3 告警 CRITICAL（PASS_RATE_LOW · CONSECUTIVE_FAIL · CONDITION_FAILED）→ 第 2 轮 2 告警（CONSECUTIVE_FAIL consec 2）→ 恢复 20 行第 3 轮 1 告警（CONDITION_RECOVERED INFO）；告警箱 6 条 mark-read 未读 6→0；trend window=5 平均 80.0% 最低 50.0% 方向 WORSENING；export limit=5 含 2 行 FAIL；负例 12 项；配置恢复 95/3/10。
- 测试 20 例——biz **1199 例**全绿（1179+20）。


## 239. Wave223：SQL 建模调度执行（2027-01-02）

- **SqlModelScheduleRegistry 纯函数**：配置归一（开关缺省停用 / 周期缺省 60 分钟 · 1~1440 / 目标模型清单多分隔去重保序 / intervalMillis · isRunDue · nextRunAt · formatRunTime）；模型登记校验 validateModel（复用 WarehouseLayerRegistry 层前缀规范 + 目标表标识符 + 连接器必填 + 模型 SQL 须 SELECT/WITH）/ isSelectSql（剥离注释）/ isValidIdentifier；DAG 编排 buildDepsOf（ref 提取）· unknownRefs · topologicalOrder（Kahn 稳定排序；未登记上游 / 环·自引用复用 SqlModelCompiler.detectCycle 拒绝）· selectModels · buildExecutionPlan（依赖闭包自动补齐上游 + 拓扑序）· blockedModels（上游失败下游传递跳过）；物化语句 quoteIdent + buildMaterializeStatements（FULL = DROP TABLE + CREATE TABLE ... AS；INCREMENTAL = INSERT INTO）；轮次 buildItemResult / buildRunRound / formatRunLine / mergeRounds 环形 20 轮 / filterRounds（onlyFailed + limit 缺省 10 上限 50）/ formatScheduleLine。
- **SqlModelScheduleService/Scheduler**：saveModel（模型名忽略大小写 upsert + 连接器存在性校验）/ listModels / removeModel；schedule 只读 / scheduleSave（未知目标模型拒绝）/ scheduleRuns / run（拓扑顺序编译 → 临时连接执行物化：FULL DROP（忽略）+ CTAS + COUNT 行数，INCREMENTAL INSERT 受影响行数 · 失败模型下游 SKIPPED · 轮次落盘）/ pollTick；落盘 warehouse-sql-models.json + warehouse-sql-schedule.json（原子写）；定时器 @Scheduled tick 60 秒可配 warehouse.sqlmodel.tickMs · 开关 warehouse.sqlmodel.enabled 缺省 true。
- **七端点**：/warehouse/sql-model/models|schedule|schedule-runs（只读白名单 3 端点）+ /model-save|model-remove|schedule-save|run（写 4 端点）；RbacPolicy 白名单加 3 端点；巡检 0.65 段「SQL 建模调度」摘要行；前端 SQL 建模区块建模调度区（js 6 函数）。
- 真机验证（Oracle 171 ODS_USER 20 行）：先登记下游再登记上游 → 第 1 轮拓扑顺序 dwd_ods_user_copy（FULL CTAS 20 行）→ dws_ods_user_cnt（1 行）545ms · 第 2 轮幂等重建 577ms；第 3 轮含增量 dwd_ods_user_inc（INCREMENTAL INSERT 20 行）4 模型全成功 1165ms（JDBC 直查目标表行数 20/20/20/20）；第 4 轮 dwd_missing_tgt 失败（ORA-00942）→ 下游 dws_after_missing SKIPPED；环 dws_cyc_a ↔ dws_cyc_b 拒绝、未登记上游 ghost_model 拒绝；定时 tick intervalMinutes=1 60 秒后触发第 6 轮 trigger=schedule；负例 13 项；收尾清理临时模型与临时表、常驻模型 2 个 + 调度恢复 enabled=true 60 分钟；ODS_USER 20 行未改动。
- 测试 19 例——biz **1218 例**全绿（1199+19）；手册 26.11 小节 + 基线 Wave223。


## 240. Wave224：SQL 模型列级血缘（2027-01-02）

- **ColumnLineageRegistry 纯函数**：模型 SQL 启发式列级解析（ref 展开/FROM 别名归并/列段提取/AS 别名/星号传递/COUNT(*) 聚合全列/函数名不误判）。
- **/warehouse/sql-model/column-lineage**（只读白名单）；前端「列级血缘」按钮。
- 真机验证：两模型血缘链正确（CNT←dwd.*、*←ODS_USER.*）。
- 测试 12 例——biz **1230 例**全绿（1218+12）。


## 241. Wave225：SQL 模型列级血缘影响分析（2027-01-02）

- **ColumnLineageImpactRegistry 纯函数**：buildEdges 列级血缘边构建（列级解析结果 → 源节点 model.col → 目标节点 model.col 有向边）；buildGraph 血缘图（节点去重 + source/target 标记 + 节点数/边数）；impactOf 影响面反查（源模型 + 源列缺省 * → BFS 逐层传递：affected 直接/间接 + 跳数 + 路径链；星号 * 通配任意列——SELECT * 星号传递 / COUNT(*) 聚合全列；同边只处理一次 + 节点访问集合 + 深度上限 32 环安全）；源模型为空 / 不存在于血缘图拒绝；formatImpactLine 播报行；buildSnapshot 快照构建（modelCount / columnCount / unresolvedTotal）；diffSnapshots 快照比对（新增 / 删除 / 变更列数或血缘内容 / 未变 + identical）与播报行。
- **SqlModelScheduleService/Controller**：columnLineageImpact（只读——sourceModel 必填 + sourceColumn 缺省 * → impacted + 血缘图摘要 + 播报行）；lineageSnapshotSave（写——当前登记模型列级血缘快照落盘 warehouse-column-lineage.json 原子写）；lineageSnapshot（只读——落盘快照 vs 当前登记 diff + 播报行）；Controller 3 端点（/warehouse/sql-model/column-lineage-impact 与 /lineage-snapshot 只读白名单 + /lineage-snapshot-save 写）；RbacPolicy 白名单加 2 端点。
- **前端**：SQL 建模区块列级血缘影响分析行（源模型 / 源列 + 影响分析 / 保存血缘快照 / 快照对比三按钮 + 播报行 + 结果区）；warehouse.js 新增 3 函数（whSqlLineageImpact / whSqlLineageSnapshotSave / whSqlLineageSnapshot）+ DOMContentLoaded 加载快照对比播报行；巡检 0.65 段追加「列级血缘快照」摘要行。
- **真机验证（Oracle 171 · 连接器 1570390719229726720 · ODS_USER 20 行未改动）**：基线 lineage —— dwd_ods_user_copy *←ODS_USER.*、dws_ods_user_cnt CNT←dwd_ods_user_copy.*（unresolvedTotal=0）；影响分析 ODS_USER.ID → 受影响 2 列（直接 1 dwd_ods_user_copy.* · 间接 1 dws_ods_user_cnt.CNT 2 跳路径完整）· dwd_ods_user_copy.* → 直接 1 · 负例 2 项（空源模型 / 未知源模型 ghost 拒绝）；快照链路：初始 exists=false 首次快照行 → 保存快照（2 模型 / 2 列 / 未解析 0）→ 对比 identical=true 未变 2；临时登记具体列三跳链 dwd_user_cols（SELECT ID, NAME FROM ODS_USER）→ dws_user_cols（ID AS USER_ID）→ ads_user_cols（COUNT(USER_ID) AS CNT）→ 对比新增 1→3 模型；改 dwd_user_cols 加列 2→3 → 对比变更 1「列数变化（2 → 3）」未变 4；影响分析 ODS_USER.ID（5 模型图 9 节点 6 边）→ 受影响 5 列（直接 2 · 间接 3：dwd_ods_user_copy.* / dwd_user_cols.ID / dws_ods_user_cnt.CNT / dws_user_cols.USER_ID / ads_user_cols.CNT 3 跳）；ODS_USER.NAME → 3 列（直接 2 · 间接 1）；无下游列 dwd_user_cols.NAME → 未找到受影响的下游列；删除临时模型 3 个 → 对比删除 3 · 未变 2；收尾保存快照 2 模型与基线一致；页面锚点 7 新增全命中 + JS 3 函数全命中；ODS_USER 20 行未改动、warehouse-quality-rules.json 绑定未改动。
- **附：跨模型链路图（并发协作交付，纯函数层）**：ColumnLineageRegistry.buildLineageGraph（向上溯源：源列来自已登记模型则继续向上，环防护 + 深度上限 20 + 自引用防护 → 「源叶子 → … → 目标模型.列」完整链路；未解析列记 note=未解析；输出 chains / chainCount / 播报行）+ Wave225LineageGraphTest 5 例——未接端点。
- 测试 18 + 5 例——biz **1253 例**全绿（surefire 实跑口径）。

## 242. Wave226：列级血缘 SVG 图示（2027-01-02）

- **whLineageGraph**（js 1 函数）：列级血缘 → 分层节点 + 箭头边 SVG（模型列蓝底/物理表黄底）+「血缘图示」按钮。
- 验证：模板渲染 src 解析正确（curl）+ 服务端 js 含函数（XHR）+ 回归基线 1275 全绿；浏览器点验因 MCP 断连未完成。
- 环境维护：/tmp 清 404M（96%→94%）；mvn-settings.xml 误删恢复。


## 243. Wave227：质量告警通知联动 + SCD2 调度桥接（2027-01-02）

- **QualityNotifyRegistry 纯函数**：告警→通知（QUALITY_ALERT 四类）/冷却计划（恢复类直通）/环形 200；四端点（notify-config/history 只读白名单 + save/mark-read 写）；前端三按钮。
- **SCD2 调度桥接**（并发会话）：Scd2ScheduleBridgeRegistry + 建模调度统一编排 + 巡检 SCD2 计数。
- 真机：四端点 200 + 负例拒绝；路径三处对齐（/reports/ 前缀）。
- 测试 28 例（9+19）——biz **1303 例**全绿（1275+28）。


## 244. Wave228：通知中心一体化（2027-01-02）

- **NotifyHubRegistry/Service/Controller**（并发会话交付——只读聚合视图）：三源通知箱（入仓告警 / 表数据追踪 / 质量告警）合并新→旧 + 分源计数与未读 + limit 截断；`POST /warehouse/notify-hub/summary`（只读白名单）；页面「聚合刷新」（whNotifyHub）。
- **NotifyCenterRegistry 纯函数**：归一（来源/级别/limit 上限 200 夹取/仅未读）；统一条目（source/sourceText/type/typeText/level/taskName/message/notifyAt/read——质量告警 type 取 qualityType 优先）；合并倒序稳定 / 过滤（来源+级别+仅未读）/ 截断；三源统计（total/unread/latestAt/sources/byLevel）；播报行。
- **NotifyCenterService/Controller**：`POST /warehouse/notify-center/overview`（只读白名单——过滤视图 + 三源统计 + 播报行）+ `POST /warehouse/notify-center/mark-all-read`（写——三源各自 markRead 一次落盘 lastReadAt）；RbacPolicy 加 1 端点。
- **前端**：通知中心区块筛选行（来源/级别/仅未读 + 筛选刷新/全部标记已读）+ warehouse.js 2 函数（whNotifyCenterLoad/whNotifyCenterMarkAllRead）；过程修复 whNotifyHub 插入位置（移出回调 + 初始化调用）。
- **真机（Oracle 171 · ODS_USER 20 行未改动）**：overview 20 条（未读 11——入仓 11/11 · 追踪 3/0 · 质量 6/0 · CRITICAL 12/WARN 4/INFO 4）；过滤 TRACKER 3 · onlyUnread 11（返回 5）· QUALITY+CRITICAL 4 · INFO 4 · limit=999→200；负例 6 项；notify-hub/summary 20 条（返回 5）；mark-all-read 三源未读 0 且三文件 lastReadAt 落盘 → onlyUnread 0 条；页面锚点 7 + JS 3 全命中。
- **巡检**：all_check.sh 0.65 段追加「通知中心」摘要行（仅记录不计失败）；手册 26.13 小节 + 变更记录 Wave228 行 + 基线 Wave228。
- 测试 23 例（17 + 并发 6）——biz **1327 例**全绿（1304+23）。


## 245. Wave229：通知渠道统一配置（2027-01-02）

- **NotifyChannelRegistry 纯函数**：模式归一（INDEPENDENT / UNIFIED）· 渠道归一（INGEST / TRACKER / QUALITY 去重保序 · 空回退全选）· 三源独立配置视图（configured / enabled / url / timeoutMs / retry / types / secretSet）· 统一配置构建（URL / 超时 / 重试 / secret 复用 WebhookRegistry.normalizeConfig 校验）· 生效解析（UNIFIED 统一渠道 / CHANNEL 渠道独立 / NONE 未配置 · 统一 secret 空回退渠道自身）· 汇总播报行 · 测试渠道选择 + 连通测试载荷与播报行。
- **NotifyChannelService/Controller**：`POST /warehouse/notify-channel/overview`（只读白名单——三渠道视图 + 生效配置 + 统一配置脱敏视图 + 播报行）+ `/unified-save` | `/unified-remove` | `/test`（写 3 端点——原子写 `warehouse-notify-channel.json` · 真实 HTTP 投递测试载荷含 X-Webhook-Secret 头与超时重试）；RbacPolicy READ_ONLY_POST_ENDPOINTS 加 1 端点。
- **前端**：通知中心区块「通知渠道统一配置」子行（渠道总览 / 模式 / 统一 URL / 密钥 / 超时 / 重试 / 渠道清单 / 启停 + 保存统一配置 / 删除统一配置 + 测试渠道下拉 / 连通测试 + 播报行 + 渠道详情区）+ warehouse.js 4 函数（whNotifyChannelOverview / whNotifyChannelSave / whNotifyChannelRemove / whNotifyChannelTest）+ DOMContentLoaded 加载。
- **真机（Oracle 171 · 本机 echo server · ODS_USER 未触碰 · 质量规则文件未改动）**：基线 0/3 未配置；负例 9 项；UNIFIED channels=INGEST,TRACKER → 生效 UNIFIED（secret 脱敏 secretSet=true）；连通测试 INGEST/TRACKER/QUALITY → SENT HTTP 200（echo 收到 source=DBDataSync-notify-channel JSON + X-Webhook-Secret 头）；停用 → 全 NONE；独立配置回退（独立启用 → CHANNEL · UNIFIED 覆盖 → UNIFIED · mode=INDEPENDENT → 回 CHANNEL）；失败路径 ConnectException 重试 attempts 1/3；收尾清理后恢复 0/3；页面锚点 14 + JS 4 函数全命中。
- **巡检**：all_check.sh 0.65 段追加「通知渠道」摘要行（仅记录不计失败）；手册 26.14 小节 + 变更记录 Wave229 行 + 基线 Wave229。
- 测试 16 例——biz **1343 例**全绿（1327+16）。


## 246. Wave230：统一配置接入三源投递路径（2027-01-02）

- **NotifyChannelRegistry.resolveDelivery**：投递生效配置（UNIFIED 优先 + secret 回退 + 渠道 types + 播报行）。
- **三源投递接入**（IngestOps/Tracker/Quality）：投递入口统一走生效配置。
- 真机闭环：UNIFIED → 入仓 run → source=UNIFIED · SENT 200 · 4 条。
- 测试 13 例——biz **1356 例**全绿（1343+13）。


## 247. Wave231：通知渠道收敛收尾复盘（2027-01-02）

- **演进链**：Wave215 通知中心 → 216 webhook → 220/222/227 三源通知 → 228 聚合/统一已读 → 229 统一配置 → 230 统一投递——**收敛完成**。
- **最终架构**：三源独立通知箱 + 聚合视图 + 统一配置/投递（UNIFIED 优先）。
- **剩余差距**：邮件/短信渠道（凭据缺失）/ 分级路由。
- 文档轮——测试基线 1356 例全绿确认。


## 248. Wave232：质量规则模板扩展（REGEX_MATCH 正则匹配 + VALUE_RANGE 数值范围）（2027-01-02）

- **QualityRuleRegistry 纯函数**：新增规则码 `REGEX_MATCH`（不匹配正则的非空值占比 ≤ 阈值）与 `VALUE_RANGE`（越界 [minValue, maxValue] 占比 ≤ 阈值）——TEMPLATES 4 → 6、ruleCodes 6；`evaluateRegexMatch` / `evaluateValueRange`（空表占比 0 通过）；`validateRegexPattern`（非空可编译）/ `validateRange`（至少一边 · 数字字面量 · min ≤ max）/ `validateRuleInputs`；`buildProfileStatSql` 七参重载（旧四参委派兼容）——`regex_invalid`（Oracle REGEXP_LIKE / MySQL REGEXP / PG ~ · 单引号转义）+ `range_invalid`（col < min OR col > max · 字面量非法抛异常防注入）。
- **执行与绑定**：QualityCheckService.check 新增 regexPattern / regexThreshold / minValue / maxValue / rangeThreshold（非法拒绝不生成 SQL）＋ 评估分支；QualityRuleBindingService.bind 保存 regexPattern / minValue / maxValue（validateRuleInputs 校验）；buildRuleParams 映射 regexThreshold / rangeThreshold。
- **前端**：数据质量区块绑定表单新增「正则表达式 / 最小值 / 最大值 / 扩展规则说明」行 + 绑定列表「正则 X · 范围 [a, b]」展示。
- **真机（Oracle 171 · ODS_USER 20 行未动 · 既有绑定 2 条恢复）**：REGEX_MATCH NAME `^U[0-9]+$` 0.0% 通过 / `^U1$` 85.0% fail 检出（17/20）/ ID `^[0-9]+$` 通过；VALUE_RANGE BAL [100,2000] 0.0% 通过 / [500,1500] 45.0% fail 检出（9/20）/ 仅 min=1500 70.0% / 仅 max=500 75.0% / 组合 4 规则 allPass；负例 6 项（正则 `[` · 非数字 min/max · min>max · 注入拒绝 · 单引号转义正常）；临时绑定 REGEX_MATCH + VALUE_RANGE → bindings/run checks=4 pass=4 allPass=true → 清理恢复 2 条。
- **测试**：Wave232QualityRuleExtTest 22 例 + Wave206 模板断言 4→6 —— biz **1378 例**全绿（1356+22）。
- **手册**：26.15 质量规则模板扩展小节 + 变更记录 Wave232 行 + 文档基线 Wave232。

## 249. Wave233：质量规则模板再扩展（DISTINCT_COUNT 去重计数 + FRESHNESS 时效性）（2027-01-02）

- **QualityRuleRegistry 纯函数**：新增规则码 `DISTINCT_COUNT`（distinct 计数落在 [min,max] 闭区间——单边缺省不限 · 空表通过）与 `FRESHNESS`（列最大时间距今小时数 ≤ 阈值——无有效时间值失败）——TEMPLATES 6 → 8、ruleCodes 8；`evaluateDistinctCount` / `evaluateFreshness`；`parseDistinctRange` / `validateDistinctRange`（非负整数 · min ≤ max）/ `validateFreshnessThreshold`（正数小时防注入）/ `validateRuleInputs` 六参重载（四参委派兼容）；`buildProfileStatSql` 八参重载（七参/四参委派兼容）——`freshness_age`（Oracle `ROUND((SYSDATE - CAST(MAX(col) AS DATE)) * 24, 2)` / MySQL `TIMESTAMPDIFF(MINUTE, MAX(col), NOW())/60` / PG `EXTRACT(EPOCH FROM (NOW() - MAX(col)))/3600` CAST NUMERIC）。
- **执行与绑定**：QualityCheckService.check 新增 distinctRange / freshnessMaxAgeHours（非法拒绝不生成 SQL）+ DISTINCT_COUNT / FRESHNESS 评估分支（stats 取 freshness_age）；QualityRuleBindingService.bind 保存 distinctRange（六参校验 · FRESHNESS 校验 threshold 小时数）；buildRuleParams 透传 distinctRange + threshold 映射 freshnessMaxAgeHours。
- **前端**：数据质量区块绑定表单新增「去重数范围（DISTINCT_COUNT 用——min,max）」+ 列/阈值标签与扩展规则说明更新；绑定列表「去重范围 X」+ FRESHNESS 阈值 h 后缀。
- **真机（Oracle 171 · ODS_USER 20 行未动 · 既有绑定 2 条恢复）**：templates 8 项；DISTINCT_COUNT ID [15,25] distinctCount=20 通过 / [1,10] fail 检出 / [,15] fail / [10,] 通过 / NAME [15,25] distinct=18 通过；FRESHNESS 临时表 W233_TS_TMP（ODS_USER 无时间列）: SYSDATE 最新 0.0h 通过 / 48h 旧数据 24h 阈值 fail / 72h 阈值通过 / TS 全 NULL 失败（ageHours=null）；负例 8 项；绑定负例 5 项拒绝 + 正式绑定 DISTINCT_COUNT → bindings/run checks=3 pass=3 allPass=true → 清理恢复 2 条；临时表 DROP；页面锚点 4 + JS 4 项全命中。
- **测试**：Wave233QualityRuleExt2Test 23 例 + Wave232/Wave206 模板断言 6→8 —— biz **1401 例**全绿（1378+23）。
- **手册**：26.16 质量规则模板再扩展小节 + 变更记录 Wave233 行 + 文档基线 Wave233。

## 250. Wave234：质量报告规则维度趋势与导出（2027-01-02）

- **QualityTrendRegistry 扩展**：`collectRuleChecks` 展平（models[].checks[] → 平面清单）/ `buildRuleTrend` 按 ruleCode 聚合最近窗口轮次（每规则 轮数·检查·通过·失败·通过率·连续失败·最近结论·points 序列；排序 failCount 降序 → passRate 升序 → ruleCode 升序——问题规则优先；ruleCode 过滤忽略大小写）/ `formatRuleTrendLine` 播报行 / `buildRuleTrendExport` 规则维度 CSV（每规则一行 13 列）。
- **Service/Controller**：ruleTrend + ruleExport——`POST /warehouse/quality/reports/rule-trend|rule-export`（只读白名单 2 端点）；RbacPolicy 白名单加 2。
- **前端**：数据质量区块「规则码过滤」输入 + 规则趋势 / 导出规则趋势 两按钮 + 规则趋势播报行 + 规则趋势表（9 列）。
- **真机（Oracle 171 · 58 轮报告历史）**：全量 rule-trend → 近 10 轮 2 规则（NULL_RATE/UNIQUE_PK 全通过 100.0% · 各 10 点）；ruleCode=null_rate 过滤 → 仅 NULL_RATE；rule-export → rowCount=3（历史 ENUM_VALID 问题规则优先排序实证——failCount 3 · 通过率 0.0% · 连续失败 3）；负例 window=abc 拒绝「趋势窗口必须为正整数: abc」；页面锚点 6 处 + js 2 函数全命中。
- **测试**：Wave234QualityRuleTrendTest 13 例——biz **1414 例**全绿（1401+13）。
- **手册**：26.17 规则维度趋势与导出小节 + 变更记录 Wave234 行 + 文档基线 Wave234。


## 251. Wave235：行级抽样比对（2027-01-02）

- **SampleCompareRegistry 纯函数**：抽样参数/列解析/SQL 方言（FETCH/LIMIT）/**diffRows 行级差异**（key 对齐 + 行缺失 + 列值明细 + null 容错）。
- **/warehouse/sample-compare/run**（只读白名单）；两侧临时连接取行即用即断。
- Oracle 171 真机：自比对齐 20 · 一致 20；限定列比对一致；负例拒绝。
- 测试 10 例——biz **1424 例**全绿（1414+10）。


## 252. Wave236：抽样比对前端入口 + 两侧表名（2027-01-02）

- **API 两侧表名**（sourceTable/targetTable 缺省同 table）；结构对比页「抽样比对」按钮 + 差异明细表渲染。
- Oracle 171 真机：跨表 ODS_USER vs DWD_ODS_USER_COPY（对齐 20 · 一致 20）。
- biz **1439 例**全绿（前端轮）。


## 253. Wave237：抽样比对历史留痕 + 差异场景真机闭环（2027-01-02）

- **历史留痕**：SampleCompareHistoryRegistry 纯函数（buildRecord 归档记录 / appendRecord 窗口 100 裁剪 / query 关键词+仅差异+最近 N 条 / formatHistoryLine 播报行 / buildHistoryExport 17 列 CSV）+ compare 自动落盘 warehouse-sample-compare-history.json（原子写）+ POST /warehouse/sample-compare/history|history-export（只读白名单）。
- **前端**：抽样比对区块「比对历史」「导出比对历史」按钮 + 仅差异下拉 + 历史表（9 列：时间/源→目标表/排序列/抽样/对齐/一致/不一致/差异明细/结论）+ 历史导出结果区；js whSampleHistoryLoad / whSampleHistoryExport。
- Oracle 171 真机：W237_DIFF_TMP 造差（值改 2 列 + 行缺失 2 行）→ 比对检出「对齐 19 · 一致 17 · 不一致 2 · 源缺失 1 · 目标缺失 1 · 差异列 2（BAL/NAME）」→ 历史 total=2（一致 1 / 差异 1）· onlyDiff matched=1 · keyword matched=1 · limit=1 returned=1 · 导出 rowCount=2 → 临时表清理（ODS_USER 20 行未动）。
- biz **1455 例**全绿（1439+16：Wave237SampleCompareHistoryTest 16 例）。


## 254. Wave238：SQL 建模执行计划预览（dry-run）+ SCD2 策略预测（2027-01-02）

- **纯函数**：SqlModelPlanRegistry（normalizeProbe 探查开关归一 / probeKey 探查键 / buildPreview 执行计划预览——复用 buildExecutionPlan 拓扑计划，逐模型编译 + 物化语句预览 FULL·INCREMENTAL·SCD2 + 依赖深度 depth + DAG 文本行 + 单模型编译失败隔离；SCD2 策略预测——显式策略原样 / auto 存在 → sync · 不存在 → fresh / 未探查留空并给策略说明；formatPreviewLine 播报行）。
- **Service/Controller**：SqlModelScheduleService.planPreview（只读——不执行任何 DDL/DML，probe=true 时对 SCD2 auto 模型只读探查目标拉链表存在性）+ POST /warehouse/sql-model/plan-preview（只读白名单）。
- **前端**：SQL 建模调度行「计划预览」按钮 + 计划预览播报行 + 结果区（摘要 / DAG 拓扑行 / 逐模型物化语句 / 策略提示）；js whSqlPlanPreview。
- Oracle 171 真机：常驻 2 模型 FULL 预览（dwd_ods_user_copy L1 → dws_ods_user_cnt L2 · 语句与历史轮次 executedSql 逐字一致）→ 目标模型过滤闭包 → 临时登记 SCD2 模型 auto→fresh（目标不存在）→ 建同名表 → auto→sync → probe=false 未定 → 负例（probe=abc / targetModels=nope 中文拒绝）→ 清理临时模型与临时表（ODS_USER 20 行未动）。
- biz **1473 例**全绿（1455+18：Wave238SqlModelPlanPreviewTest 18 例）。


## 255. Wave239：质量趋势 SVG 图表（规则维度折线图 + 通过率趋势图）（2027-01-02）

- **纯函数**：QualityTrendChartRegistry（xmlEscape XML 转义 / plotX·plotY 坐标映射 / buildRuleTrendSvg 规则维度多折线图——时间轴 = 各规则 points.runAt 并集升序，每规则一条折线 + PASS/FAIL 数据点着色 + 阈值虚线 + 图例 + 空数据占位 / buildPassRateTrendSvg 整体通过率趋势折线 / f1 数值格式化防 NaN）。
- **Service/Controller**：QualityReportService.ruleTrendSvg（ruleCode / window 语义同 ruleTrend，阈值取落盘告警配置缺省 95.0）+ trendSvg（window 语义同 trend）+ POST /warehouse/quality/reports/rule-trend-svg|trend-svg（只读白名单 +2）。
- **前端**：数据质量区块「规则趋势图」「通过率趋势图」两按钮 + SVG 容器（innerHTML 内嵌 + 播报行）；js whQualityRuleTrendChart / whQualityTrendChart。
- Oracle 171 真机：真实报告历史生成规则趋势图（2 规则 · 20 数据点 · 时间轴 10 轮 · 2 折线 20 圆点 · 阈值 95.0% 虚线 · 图例）与通过率趋势图（10 轮 · 平均 96.7% · 最近 100.0% · 方向 IMPROVING）→ 规则码过滤 + window=5 → 负例 window=abc / window=0 中文拒绝 → 页面锚点 + 服务端 js 探活通过。
- biz **1490 例**全绿（1473+17：Wave239QualityTrendChartTest 17 例）。


## 256. Wave240：质量看板聚合（趋势 + 告警箱 + 通知联动 + 规则绑定一屏总览）（2027-01-02）

- **纯函数**：QualityDashboardRegistry（buildDashboard 四块聚合——趋势块 direction / latestPassRate / averagePassRate / minPassRate / maxPassRate / pointCount / totalRounds / consecutiveFail · 告警块 total / unread / types 五计数 / latestType·latestLevel·latestAt · 通知联动块 enabled / cooldownRounds / notifyCount / unread / webhookConfigured / webhookEnabled · 规则绑定块 total / modelCount / byRuleCode / statusOf 综合状态 UNKNOWN·HEALTHY·ATTENTION / thresholdOf 阈值提取缺省 95.0 / formatLine 播报行）。
- **Service/Controller**：QualityReportService.dashboard（只读——复用 trend(null) + alertConfig() + notifyConfig() + QualityRuleBindingService.list() 绑定清单聚合，不重复计算）+ POST /warehouse/quality/reports/dashboard（只读白名单 +1）。
- **前端**：数据质量区块「质量看板」按钮 + 看板播报行（whQualityDashboardLine）+ 四块总览表（whQualityDashboardBox）；js whQualityDashboard。
- Oracle 171 真机：报告历史 71 轮聚合（趋势 STABLE · 均 100.0% · 最近 100.0% · 点 10 · 总轮数 71 · 连续失败 0）· 告警 16（未读 10 · PASS_RATE_LOW 6 / CONSECUTIVE_FAIL 2 / CONDITION_FAILED 4 / CONDITION_RECOVERED 4 · 最近 CONDITION_RECOVERED [INFO]）· 通知未启用（冷却 3 轮 · 通知 6 条 · webhook 未配置）· 绑定 2 条 1 模型（NULL_RATE 1 / UNIQUE_PK 1）· status HEALTHY · 阈值 95.0 → 与 trend / alert-config 数值一致 → 未登录 302 → 页面锚点 + 服务端 js 探活通过。
- biz **1507 例**全绿（1490+17：Wave240QualityDashboardTest 17 例）。


## 257. Wave241：看板内嵌趋势 SVG（2027-01-02）

- **dashboard 内嵌 trendSvg**（复用 Wave239 图表生成——生成失败降级）；前端看板表格后直嵌 SVG。
- 真机验证：trendSvg 2933 字节真实折线图 + 四块摘要一屏。
- 测试 4 例——biz **1511 例**全绿（1507+4）。


## 258. Wave242：指标血缘图 SVG 可视化（2027-01-02）

- **纯函数**：MetricLineageSvgRegistry（buildLineageSvg 按深度分列布局——节点左侧色条区分原子/派生/未登记引用 · 目标指标加粗橙框 · 依赖边贝塞尔曲线 + 箭头 · 标题/环徽标/图例 · 无节点占位 SVG；depthFor 血缘深度（depth 字段优先 · deps 递归 · 环安全）；xmlEscape / truncate / fmt / strList / flag）。
- **Service/Controller**：MetricService.lineageSvg（只读——复用 lineage 全量/子图）+ POST /warehouse/metrics/lineage-svg（只读白名单 +1）。
- **前端**：指标管理区块「血缘图」按钮 + SVG 容器（whMetricLineageChartBox）；js whLoadMetricLineageSvg（指标名有值 → 子图 · 空 → 全量）。
- Oracle 171 真机：全量 2 节点 1 边 2 层 svg 2067 字节 · 子图 用户数占比 2095 字节（含目标标记）· 原子 用户数 1596 字节 · 负例「指标不存在: 不存在指标」· 未登录 302 · 页面锚点 + 服务端 js 探活通过。
- biz **1529 例**全绿（1511+18：Wave242MetricLineageSvgTest 18 例）。


## 259. Wave243：看板内嵌规则趋势图（2027-01-02）

- **dashboard 内嵌 ruleTrendSvg**（全规则多折线——失败降级）；前端双图（整体 + 规则维度）。
- 真机验证：trendSvg 2933B + ruleTrendSvg 4459B（NULL_RATE/UNIQUE_PK 图例）一屏双图。
- 测试 4 例——biz **1533 例**全绿（1529+4）。


## 260. Wave244：指标血缘视图 + 用户报障修复（2027-01-02）

- **纯函数**：MetricLineageViewRegistry（domainIndex 指标目录→主题域 · filterByDomain 主题域过滤（missing 跟随保留 · 依赖边两端保留 · 环过滤 · 计数重算）· execMarks 查询历史→每指标最近执行摘要（executedAt 最大）· annotate 节点叠加执行标记（execRunId/executedAt/execRowCount/execDurationMs/execTruncated）· buildView 过滤+标注+SVG+摘要行 · summaryOf）。
- **MetricLineageSvgRegistry 增量**：节点含 execRowCount → 右上角 #0d9488 执行圆点 + `<title>` 悬浮提示（最近执行：N 行 · Xms）；executedCount>0 图例追加「已执行」；输出追加 executedCount。
- **Service/Controller**：MetricLineageViewService.lineageViewSvg（只读——MetricService.lineage + 指标目录 + 查询历史）+ POST /warehouse/metrics/lineage-view-svg（只读白名单 +1）。
- **前端**：指标管理区块「执行标注图」按钮（whLoadMetricLineageViewSvg）+ 复用 SVG 容器 whMetricLineageChartBox；js whLoadMetricLineageViewSvg（metricName + domain 均可选）。
- Oracle 171 真机：全量 2 节点 1 边 2 层 svg 2446 字节（已执行 2/2 · 执行圆点 2 处）· 主题域 用户域 2 节点 · 主题域 财务域 0 节点占位 296 字节「主题域「财务域」无匹配指标」· 子图 用户数占比 2474 字节（目标 用户数占比）· 单原子 用户数 1872 字节（已执行 1/1）· 负例「指标不存在: 不存在指标」· 未登录 302 · 页面锚点 + 服务端 js 探活通过。
- biz **1558 例**全绿（1533+19+6：Wave244MetricLineageViewTest 19 例 + Wave244LlmSurrogateFixTest 6 例（会话 B·用户报障修复））。
- **用户报障修复**（会话B）：LLM 出站孤立代理对清洗（sanitizeSurrogates——源头消除「surrogates not allowed」）·6 例；biz 全量 **1558 例**全绿（1552+6）。


## 261. Wave245：指标血缘执行标注耗时分档（2027-01-02）

- **纯函数**：MetricLineageViewRegistry.annotate 追加 execSpeed（≤1000 FAST · ≤5000 MEDIUM · >5000 SLOW · 缺失/非法 UNKNOWN）；MetricLineageSvgRegistry 常量 EXEC_FAST_COLOR(#059669) / EXEC_MEDIUM_COLOR(#ca8a04) / EXEC_SLOW_COLOR(#b91c1c)（UNKNOWN 回退 #0d9488）+ speedOf / execDotColor / execSpeedLabel；执行圆点按档分色 · 悬浮提示追加档位 · 三档图例（执行快 ≤1s / 中 ≤5s / 慢 >5s）· 输出 speedCounts。
- **前端**：指标管理区块提示行 whMetricLineageSpeedHint；whLoadMetricLineageViewSvg 成功播报追加「耗时 快a/中b/慢c」。
- Oracle 171 真机：全量 2 节点 svg 2661 字节（speedCounts FAST=2 · 分档色 #059669×4 / #ca8a04×2 / #b91c1c×2）· 子图 用户数占比 2672 字节 · 单原子 用户数 2098 字节 · 主题域 用户域 2 节点 · 财务域占位 270 字节 · 负例/未登录 302 · 页面锚点 70925 字节 + js 138795 字节。
- biz **1568 例**全绿（1558+10：Wave245ExecSpeedTest 10 例）。


## 262. Wave246：指标慢查询热点排行（2027-01-02）

- **纯函数**：MetricHotspotRegistry（statsOf 查询历史→每指标统计（次数/总耗时/平均/最大/最小/最近耗时与时间/快中慢三档次数/tier）· rank 平均耗时降序→次数降序→名称升序 · normalizeLimit / parseLimit（默认 10 · 上限 50）· speedOf（≤1000 FAST · ≤5000 MEDIUM · >5000 SLOW）· buildHotspots 聚合+TOP N+汇总+SVG+摘要行 · buildSvg 横向条形排行图（条形长度=平均耗时占首名比例 · 分档色 #059669 / #ca8a04 / #b91c1c · 三档图例 · 悬浮提示）· summaryOf）。
- **Service/Controller**：MetricHotspotService.hotspots（只读——MetricQueryService.history 最近 50 条全量 → buildHotspots）+ POST /warehouse/metrics/hotspots（只读白名单 +1 · RbacPolicy 对齐）。
- **前端**：指标管理区块「慢指标排行」按钮（whLoadMetricHotspots）+ 提示行 whMetricHotspotHint + SVG 容器 whMetricHotspotChartBox。
- Oracle 171 真机：默认 2 指标 6 次执行 fast=6 · totalDurationMs=1741 · svg 1368 字节 · 排行 用户数占比 292ms > 用户数 289ms · limit=1 截断（汇总仍全量）· limit=abc→10 · limit=99→50 · 未登录 302 · 页面锚点 71592 字节 + js 139660 字节。
- biz **1584 例**全绿（1568+16：Wave246HotspotTest 16 例）。


## 263. Wave247：指标查询历史明细下钻（2027-01-02）

- **MetricHistoryDrillRegistry 纯函数**：单指标筛选/统计（次数/总均最大最小 + 快中慢分档）/明细/耗时折线 SVG。
- **/warehouse/metrics/history-drill**（只读白名单）；前端「历史下钻」按钮 + 统计横幅 + 明细表。
- Oracle 171 真机：用户数 runCount=6 · 均 290ms · 最大 335 · 分档计数。
- 测试 17 例——biz **1601 例**全绿（1584+17）。


## 264. Wave248：指标热点下钻联动（2027-01-02）

- **MetricHotspotDrillRegistry 纯函数**：rank 联动（越界钳制榜尾）/focus 概要（tier 色标/占比）/drill（统计+明细+折线 SVG——复用 Wave247 口径）。
- **/warehouse/metrics/hotspot-drill**（只读白名单）；前端热点行「下钻」按钮。
- Oracle 171 真机：rank=1（用户数占比）→ drill 3 条 + svg 2021B + 播报行；负例钳制榜尾。
- 测试 16 例——biz **1617 例**全绿（1601+16）。


## 265. Wave249：指标域能力总览与活力自检（2027-01-02）

- **MetricDomainSummaryRegistry 纯函数**：11 项能力就绪度 + 健康度（HEALTHY/WARN）+ 计数聚合 + 活力播报行。
- **/warehouse/metrics/domain-summary**（只读白名单）；前端「域总览」按钮。
- Oracle 171 真机：能力就绪 11/11 · 已执行 2/2 · 血缘节点 2 边 1。
- 测试 21 例——biz **1638 例**全绿（1617+21）。


## 266. Wave250：指标域总览归档快照与趋势对比（2027-01-02）

- **MetricDomainArchiveRegistry 纯函数**：snapshotOf（总览 → 快照 · fingerPrint）/ mergeSnapshot（同指纹替换不增条 + 环形保留 30 条）/ diff（13 项数值 + 健康度对比 · 仅收录变化项）/ trendSeries / buildTrendSvg（能力就绪度与已覆盖指标双折线 · 按各自峰值归一）/ buildView / archiveOf。
- **/warehouse/metrics/domain-archive**（写端点）＋ **/warehouse/metrics/domain-archive-view**（只读白名单）；前端「归档快照」「归档查看」按钮。
- Oracle 171 真机：首次归档 DS1798896203293 → 同指纹替换不增条 → 2 快照对比 10 项变化（健康度 PARTIAL → HEALTHY）＋双折线 1457B。
- 测试 30 例——biz **1668 例**全绿（1638+30）。
