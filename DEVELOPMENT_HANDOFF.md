# 安擎 API 适配平台开发交接文档

> 交接基线：2026-08-06（Asia/Shanghai）  
> 适用对象：接手开发、测试、部署和后续维护人员  
> 信息来源：当前工作区源码、配置文件及本机复验结果。未获得产品需求文档、生产凭据、Git 历史或生产变更记录的内容均明确标为待确认。

## 1. 接手结论先读

这是一个面向安全产品的 API 管理和调试平台，当前主要能力包括：

- 登录、用户和角色管理；
- 应用资源、API 接口、环境变量管理；
- HTTP、WebSocket、gRPC 接口调试；
- API 文档导入和 OpenAI 兼容服务辅助解析；
- 自动化接口测试场景及运行记录；
- 通用 REST 安全告警采集、查询、导出和仪表盘；
- 系统策略、诊断、备份、抓包及软件升级等维护功能。

当前代码不能直接视为“已完成生产验收”。接手时最重要的事实如下：

1. **当前 Git 仓库没有可用提交基线。** `git log` 无提交记录，工作区文件整体均显示为未跟踪，无法从 Git 判断改动来源、版本差异或可靠回退点。
2. **后端最新全量测试无法编译。** `SoftwareUpgradeServiceTest.java:87` 将 `BasicFileAttributeView` 放入 try-with-resources，但该类型不实现 `AutoCloseable`。
3. **前端源码可用，但本机 `pnpm build` 被依赖构建脚本审批策略拦截。** 需要先恢复/安装 `node_modules` 并批准 `esbuild` 等必要构建脚本，再复验 Vite 构建。
4. **告警默认存在内存中。** `platform.opensearch.enabled=false` 时使用 `InMemoryAlertRepository`，服务重启后告警丢失；源码中没有 OpenSearch 版 `AlertRepository` 实现，不能直接把开关改为 `true`。
5. **TDengine 和 OpenSearch 容器不等于业务已接入。** Compose 中存在服务和开关，但当前源码没有完成对应持久化链路。
6. **资源账号、文件资源页面仍是静态骨架。** 列表固定为空，新增/导入按钮只提示“功能框架已就绪”。
7. **网络维护和页面操作日志不是后端真实配置/审计。** 网络配置、部分操作日志存于浏览器 `localStorage`；换浏览器、清理缓存或换用户后不可作为审计依据。
8. **系统维护包含高权限 Linux 操作。** SSH、重启/关机、Nginx 端口、tcpdump、时间同步等功能依赖宿主机 root/systemd，不适用于普通开发机或当前 Docker Compose 模式，生产使用前必须进行权限隔离和预发演练。

建议新负责人先修复构建基线，再补持久化和安全边界，最后继续扩展产品功能。

## 2. 仓库结构

```text
安擎 API 适配平台/
├─ security-alert-platform/   Spring Boot 后端
│  ├─ src/main/java/          业务源码
│  ├─ src/main/resources/     配置、H2/MySQL 建表和 Flyway 迁移
│  ├─ src/test/               后端测试
│  ├─ pom.xml
│  └─ Dockerfile
├─ alert-web/                 Vue 3 前端
│  ├─ src/api/                按领域封装的请求
│  ├─ src/views/              页面
│  ├─ src/components/         通用及系统维护组件
│  ├─ public/examples/        API 文档导入示例
│  ├─ package.json
│  ├─ vite.config.js
│  ├─ nginx.conf
│  └─ Dockerfile
├─ deploy/
│  ├─ nginx/                  生产 Nginx 示例
│  ├─ systemd/                后端和升级执行器 systemd 单元
│  └─ upgrade/                升级包制作、安装、执行及专项说明
├─ docker-compose.yml         MySQL、Redis、OpenSearch、TDengine、前后端编排
├─ .env.example               Compose 环境变量模板
├─ README.md                  简要启动说明
├─ handoff.md                 早期“软件升级模块”专项交接快照
├─ DEVELOPMENT_HANDOFF.md     本文档，整个平台主交接入口
├─ tmp/                       历史归档、临时依赖和本机工具链，不是应用源码
└─ alert-web-light-ui.tar.gz  历史前端归档，来源和保留策略待确认
```

`tmp/` 下既有 JDK/Maven/Python 依赖，也有大量阶段性 `.tar.gz`。未确认归档责任人和恢复用途前不要整目录删除，也不要将其作为当前源码真相。

## 3. 总体架构

```text
浏览器（Vue 3 + Element Plus）
        │ /api/v1，JWT Bearer
        ▼
Nginx / Vite 开发代理
        │
        ▼
Spring Boot 3.2.12（JDK 21）
  ├─ Spring Security + JWT
  ├─ Controller / Service
  ├─ MyBatis-Plus ── H2（dev）或 MySQL（prod）
  ├─ Caffeine；Redis 开关存在
  ├─ 通用 HTTP / WebSocket / gRPC 调试执行器
  ├─ 通用 REST 告警适配器 ── 内存仓库（当前默认）
  ├─ OpenAI-compatible AI 文档解析
  └─ 文件型维护数据 data/maintenance

生产升级链路（仅 Linux/systemd 模式）：
Web 管理端 → 应用用户可写队列 → root 升级执行器 → 不可变 release/current/previous
```

前端统一通过 `alert-web/src/utils/request.js` 请求 `/api/v1`。成功响应预期为：

```json
{"code": 200, "message": "success", "data": {}, "timestamp": 0}
```

除登录、健康检查和 OpenAPI/Swagger 外，后端请求都需要 JWT。前端将 token 和当前用户放在 `localStorage` 的 `sec_token`、`sec_user` 中。

## 4. 技术栈与版本

| 层级 | 当前技术 |
|---|---|
| 后端 | Java 21、Spring Boot 3.2.12、Spring Security、MyBatis-Plus 3.5.7、Flyway、JJWT、Caffeine、Disruptor |
| 调试能力 | Java HttpClient、WebSocket、gRPC 1.68.1、Nashorn JavaScript、JSONPath、只读 JDBC 操作 |
| 文档解析 | Apache POI、PDFBox、Jsoup、YAML/JSON；可选 OpenAI-compatible AI 服务 |
| 数据库 | 开发 H2 文件库；生产 MySQL 8 |
| 前端 | Vue 3.4.38、Vite 5.4.11、Element Plus 2.7.8、Pinia、Axios、ECharts |
| 容器 | MySQL 8.0.36、Redis 7.2.4、OpenSearch 2.13.0、TDengine 3.2.3.0、Nginx 1.25 |
| 生产主机方案 | Linux、Nginx、systemd、Python 3.9+ 升级执行器 |

仓库未声明 Node `engines`。前端 Dockerfile 使用 Node 20；接手后建议把 Node 和包管理器版本固化，但不要在修复当前基线前进行大范围依赖升级。

## 5. 功能模块与完成度

| 模块 | 主要入口 | 当前状态与边界 |
|---|---|---|
| 登录/身份 | `core/security`、`LoginView.vue` | JWT 8 小时；BCrypt cost 12；首次启动创建 `admin` 和 `ADMIN` 角色 |
| 用户/角色 | `admin/controller`、`UserView.vue` | 用户 CRUD、密码修改、角色后端接口存在；页面主要覆盖用户管理 |
| 系统策略 | `SystemPolicyController`、`SystemModuleView.vue` | 数据库存储；密码长度等策略可编辑。需要继续核对每条策略是否真正作用于登录/会话逻辑 |
| 应用资源 | `resource`、`ApplicationView.vue` | CRUD 已接后端；可从应用入口触发文档解析和 API 导入 |
| 资源账号/文件 | `ResourceModuleView.vue` | **仅 UI 骨架，无数据接口和持久化** |
| API 管理 | `apimgr`、`ApiListView.vue` | API CRUD、启停、测试、调用、文档解析/导入已实现 |
| 接口调试 | `AlertListView.vue`、`HttpApiExecutor` | HTTP 调试功能较多；支持环境变量、鉴权、前后置操作、断言、cURL/批量参数；另有 WebSocket/gRPC 调试 |
| 自动化测试 | `AutomationTestController/Service/Runner`、`AutomationTestView.vue` | 场景 CRUD、异步运行、报告和统计已实现；持久化到数据库 |
| 告警采集 | `alert`、`GenericRestAdapter` | 通用 REST 拉取和 JSONPath 映射已实现；默认仅内存存储，未见生产持久化实现 |
| 告警查询/导出 | `AlertController`、`DashboardView.vue` | 查询、详情、汇总、异步导出存在；结果可靠性受内存仓库限制 |
| AI 文档解析 | `AiProductIntegrationService` | 兼容 OpenAI Chat Completions 风格；支持 JSON/YAML/HTML/DOCX/PDF 文本提取；不处理扫描型 PDF OCR |
| 系统维护 | `SystemMaintenanceController/Service`、`SystemMaintenancePanel.vue` | 诊断、备份、清理、抓包、主机操作等存在；部分仅在 root Linux 主机有效，部分配置只是本地文件/浏览器状态 |
| 软件升级 | `admin/upgrade`、`deploy/upgrade` | 签名包、预检、队列、独立 root runner、心跳、回滚框架已实现；当前测试编译失败，必须先修复并做 Linux 预发演练 |

## 6. 后端代码导航

后端根包为 `com.sec.alert`，按业务领域拆分：

- `core/common`：统一响应、分页、业务异常、全局异常处理、健康检查；
- `core/security`：JWT 签发/解析、过滤器、登录和 Spring Security 配置；
- `core/config`：初始化、缓存、异步线程池、MyBatis、敏感配置加密；
- `resource`：应用资源实体、Mapper、Service、Controller；
- `apimgr`：API、环境、调用日志、文档解析、自动化测试和协议调试；
- `apimgr/adapter`：厂商适配 SPI、注册中心和通用 REST 适配器；
- `alert`：标准告警、采集流水线、仓库、查询和导出；
- `admin`：用户、角色、策略、系统维护、AI 集成和软件升级。

增加厂商适配器时，实现 `SecurityProductAdapter`，并注册为 Spring Bean，或通过 Java `ServiceLoader` 提供。解析选择键为：

```text
(productType + "_" + vendor).toUpperCase()
```

未命中时回退到 `GENERIC_REST`。通用适配器依赖 `responseMapping` 中的 `listPath` 和 `fields` JSONPath 配置。

## 7. 主要 API 分组

完整、实时的字段说明应以后端启动后的 Swagger 为准：`/swagger-ui.html`，OpenAPI JSON 为 `/v3/api-docs`。

| 前缀 | 用途 |
|---|---|
| `/api/v1/auth` | 登录 |
| `/api/v1/health` | 健康和数据库 readiness |
| `/api/v1/system/user` | 用户管理和密码修改 |
| `/api/v1/system/role` | 角色管理 |
| `/api/v1/system/policy` | 系统策略 |
| `/api/v1/system/maintenance` | 状态、诊断、备份、清理、抓包、主机操作、软件升级 |
| `/api/v1/system/maintenance/ai-integration` | AI 服务配置和连通性测试 |
| `/api/v1/resources/applications` | 应用资源 |
| `/api/v1/apimgr/interface` | API CRUD、测试、调用和文档解析 |
| `/api/v1/apimgr/environment` | 调试环境 |
| `/api/v1/apimgr/log` | API 调用日志 |
| `/api/v1/apimgr/debug` | WebSocket、gRPC 调试 |
| `/api/v1/apimgr/automation` | 自动化场景、运行和统计 |
| `/api/v1/alert` | 告警查询、采集、汇总和导出 |

维护和升级 Controller 使用 `hasRole('ADMIN')`。新增高风险接口时不要只依赖前端菜单隐藏，必须在服务端做角色和敏感操作复核。

## 8. 数据与文件存储

### 8.1 关系表

当前基础表包括：

- `sec_sys_user`、`sec_sys_role`、`sec_sys_user_role`；
- `sec_system_policy`；
- `sec_resource_application`；
- `sec_api_interface`、`sec_api_environment`、`sec_api_call_log`；
- `sec_api_test_scenario`、`sec_api_test_run`；
- Flyway V2 增加的操作审计表。

开发环境使用 `db/schema.sql` 初始化 H2；生产 Compose 同时挂载 `db/mysql-schema.sql` 给 MySQL 初始化，应用中又启用 Flyway。调整表结构时必须同步确认三处：H2 schema、MySQL 初始 schema、Flyway 增量迁移，避免全新安装与存量升级结果不一致。

### 8.2 文件数据

默认维护目录为 `data/maintenance`，包含设置、AI 配置、备份、抓包和升级相关文件。日志默认写入 `logs/security-alert-platform.log`，告警导出默认写入 `data/exports`。

AI API Key 使用 `CONFIG_ENCRYPTION_PASSWORD` 派生能力加密后写入文件。更换该环境变量会导致旧密文不可解，不要在生产环境随意轮换；确需轮换时先设计迁移流程。

### 8.3 非后端持久化状态

以下状态目前主要在浏览器端：

- 网络维护页面配置：`sec_network_config`；
- 前端操作日志：由 `src/utils/audit.js` 维护；
- 登录 token 和用户信息：`sec_token`、`sec_user`。

这些数据不应当被称为集中配置或合规审计记录。

## 9. 本地开发启动

### 9.1 后端

推荐安装 JDK 21 和 Maven 3.9.x，并从后端目录执行：

```powershell
cd security-alert-platform
$env:ADMIN_INITIAL_PASSWORD = '至少12位的本地开发密码'
$env:JWT_SECRET = '至少32字节的随机开发密钥'
$env:CONFIG_ENCRYPTION_PASSWORD = '本地开发配置加密密码'
mvn spring-boot:run
```

默认 `dev` profile 使用工作目录下的 H2 文件库 `data/sec-alert.mv.db`，端口为 `8080`。开发默认值允许不设置上述变量直接启动，但只适合个人本机，不能复制到共享或生产环境。

当前工作区也临时携带 JDK/Maven，可用于救急复验；它们属于 `tmp/toolchain`，不应成为团队长期依赖：

```powershell
$env:JAVA_HOME = (Resolve-Path '..\tmp\toolchain\jdk-21.0.12+8').Path
$env:Path = "$env:JAVA_HOME\bin;$env:Path"
& '..\tmp\toolchain\apache-maven-3.9.9\bin\mvn.cmd' spring-boot:run
```

### 9.2 前端

```powershell
cd alert-web
pnpm install
pnpm dev
```

Vite 端口为 `5173`，`/api` 代理到 `http://localhost:8080`。如使用其他后端地址，可设置 `VITE_API_BASE`，注意它应包含后端 API 基础路径。

当前 Codex bundled pnpm 会对依赖构建脚本执行供应链审批。接手者应在可信网络和明确锁文件来源后运行 `pnpm approve-builds`，只批准构建所需包，再重新安装和构建；不要为绕过错误关闭全局安全策略。

### 9.3 本地验收地址

- 前端：`http://localhost:5173/`
- 健康检查：`http://localhost:8080/api/v1/health`
- Swagger：`http://localhost:8080/swagger-ui.html`
- OpenAPI：`http://localhost:8080/v3/api-docs`

开发 profile 首次初始化的用户名是 `admin`；密码取 `ADMIN_INITIAL_PASSWORD`，若未设置则为源码中的开发默认值 `Admin@123456`。该默认值禁止用于共享环境或生产。

## 10. Docker Compose 启动

```powershell
Copy-Item .env.example .env
# 编辑 .env，替换每个 replace-with-* 占位符
docker compose up -d --build
docker compose ps
docker compose logs -f backend frontend
```

浏览器访问 `http://localhost:$HTTP_PORT`，默认端口 `80`。

Compose 中后端使用 `prod` profile、MySQL、Redis，并等待 OpenSearch 健康，但 `OPENSEARCH_ENABLED=false`。TDengine 当前没有被后端依赖。为了减少资源占用，后续可以在确认产品规划后重构 Compose，但本次交接不擅自删除服务。

Compose 明确设置 `UPGRADE_DISPATCHER_ENABLED=false`：它可以接收和验证升级包，但不能执行宿主机 systemd release 切换。不要把 Docker socket、sudo 或宿主机 root 权限挂给 Web 容器来“补齐”该能力。

## 11. 环境变量

### 11.1 必须设置的生产密钥

| 变量 | 说明 |
|---|---|
| `MYSQL_ROOT_PASSWORD` | Compose MySQL root 密码 |
| `MYSQL_PASSWORD` | 应用数据库用户密码 |
| `REDIS_PASSWORD` | Redis 密码 |
| `JWT_SECRET` | JWT 签名密钥，至少 32 个随机字节 |
| `CONFIG_ENCRYPTION_PASSWORD` | AI/接口敏感配置加密密码 |
| `ADMIN_INITIAL_PASSWORD` | 首次启动管理员密码，至少 12 位 |
| `HTTP_PORT` | 前端对外端口，默认 80 |

### 11.2 常用可选项

- 数据库：`MYSQL_HOST`、`MYSQL_PORT`、`MYSQL_DATABASE`、`MYSQL_USER`；
- Redis：`REDIS_ENABLED`、`REDIS_HOST`、`REDIS_PORT`；
- OpenSearch：`OPENSEARCH_ENABLED`、`OPENSEARCH_URL`；
- 平台：`SERVER_PORT`、`PLATFORM_VERSION`、`MAINTENANCE_DATA_DIR`、`FLYWAY_ENABLED`；
- 升级：`UPGRADE_REQUIRE_SIGNATURE`、`UPGRADE_PUBLIC_KEY_PATH`、`UPGRADE_DISPATCHER_ENABLED`、`UPGRADE_DATABASE_BACKUP_ENABLED`、`UPGRADE_HEARTBEAT_FILE` 等。

升级变量的完整定义和权限要求见 `deploy/upgrade/upgrade.env.example` 与 `deploy/upgrade/README.md`。

## 12. AI 文档解析

配置入口位于“系统维护 → AI 产品对接”。服务端调用 OpenAI-compatible Chat Completions 风格接口，配置包含 `baseUrl`、`apiKey`、`model`、超时、最大输入字符数和 temperature。

当前处理流程：

1. 从 JSON/YAML/HTML/DOCX/PDF 提取文本；
2. 按字符数切分；
3. 分段调用模型；
4. 校验和合并接口候选项；
5. 用户确认后导入 API。

注意事项：

- API 文档可能包含内网地址、鉴权样例和敏感字段，使用外部模型前需完成数据合规审批；
- UI 标注 access token 不发送给 AI，但接手者仍应通过测试确认所有提示词和日志不存在敏感信息泄漏；
- 扫描型 PDF 没有 OCR，文本提取为空会失败；
- AI 结果不是可信配置，导入前必须人工核对 URL、参数、鉴权和响应映射；
- `CONFIG_ENCRYPTION_PASSWORD` 必须稳定保管。

## 13. 测试、构建与本次实测

标准命令：

```powershell
# 后端
cd security-alert-platform
mvn test
mvn -DskipTests package

# 前端
cd alert-web
pnpm build
```

2026-08-06 本机实测结果：

| 检查 | 结果 |
|---|---|
| 后端主源码编译 | 通过，共编译 86 个源文件；有弃用 API 警告 |
| 后端测试 | **失败于测试编译**：`SoftwareUpgradeServiceTest.java:87` 的 try-with-resources 类型错误，测试未执行 |
| 前端 `pnpm build` | **未进入 Vite 构建**：pnpm 拒绝未批准的 `@parcel/watcher`、`esbuild`、`vue-demi` 构建脚本；随后本地 `node_modules/vite` 不存在 |
| Git 状态 | 无提交历史；当前仓库内容整体未跟踪 |

因此旧 `handoff.md` 中“34 项测试全部通过、前端构建成功”的描述只能视为早期时间点记录，不能代表当前 HEAD/工作区。

建议的第一轮验收标准：

1. 修复测试源码后 `mvn test` 全绿，并记录确切测试数；
2. 以锁文件完成干净的前端依赖安装，`pnpm build` 成功；
3. dev profile 启动后完成登录、应用 CRUD、API CRUD、一次 HTTP 调试和一次自动化场景；
4. 验证服务重启后数据库数据保留，同时明确告警数据当前不保留；
5. Compose 环境健康检查通过；
6. 软件升级必须另在 Linux 预发环境执行专项演练。

## 14. 已知问题与接手优先级

### P0：先恢复可信开发基线

1. 修复 `SoftwareUpgradeServiceTest.java:87`，重新执行全部 Maven 测试；修复只应删除无效的资源管理写法，不改变测试意图。
2. 在可信环境完成前端依赖脚本审批和干净安装，确认 lockfile 可复现构建。
3. 建立 Git 首次基线：确认哪些压缩包、`tmp/` 内容和构建产物需要保留，补充忽略规则后再做首个受控提交；不要直接把全部临时目录提交进去。
4. 获取并归档产品需求、部署拓扑、生产版本、域名证书、密钥托管方式、数据库备份责任人和发布审批流程。

### P1：生产数据和安全闭环

1. 实现并测试持久化 `AlertRepository`（OpenSearch 或明确选择的存储），再开放开关；加入重启、去重、分页、导出和清理测试。
2. 审计所有可访问任意 URL/主机的调试和诊断接口，增加 SSRF、内网地址、DNS rebinding、代理及出站网络策略设计。
3. 高权限系统维护能力与普通 Web 进程隔离。当前 `SystemMaintenanceService` 直接调用 systemd、sshd、Nginx、tcpdump 的模型需要专项安全评审。
4. 把关键操作审计落到服务端不可抵赖存储，不依赖浏览器 `localStorage`。
5. 核对系统策略是否真正执行：登录失败锁定、session timeout、强密码和审计开关不能只停留在配置表/UI。
6. 验证备份/恢复覆盖范围。当前“数据备份”主要包含内存告警和 API 调用日志，不等同于完整数据库备份；FTP/SFTP 配置字段未见远端传输实现。
7. 审计接口鉴权信息、环境变量、调试日志和导出文件的脱敏及保留策略。

### P2：补齐产品能力

1. 明确资源账号、文件资源模块的数据模型和需求后再实现，当前仅为占位页面。
2. 明确 OpenSearch、Redis、TDengine 各自职责；删掉不用的基础设施或完成真实接入，避免“配置存在即已实现”的误解。
3. 完成扫描文档 OCR、AI 解析错误恢复、成本/配额、并发和数据合规策略（若产品确实需要）。
4. 增加前端单元/组件测试与端到端测试；当前 `package.json` 只有 dev/build/preview。
5. 增加 CI：后端测试、前端构建、镜像构建、依赖和密钥扫描。

## 15. 软件升级专项说明

软件升级是本项目风险最高、资料最多的独立子系统。入口包括：

- 后端：`security-alert-platform/src/main/java/com/sec/alert/admin/upgrade/`；
- 前端：`alert-web/src/components/maintenance/SoftwareUpgradePanel.vue`；
- 制包/执行：`deploy/upgrade/`；
- systemd：`deploy/systemd/security-alert-updater*`；
- 专项手册：`deploy/upgrade/README.md`；
- 早期交接快照：`handoff.md`。

当前源码已出现 runner heartbeat、激活世代绑定和数据库迁移差异检查等较新实现，说明早期专项交接中的部分“待办”已经发生变化。接手时应以当前源码和重新跑通的测试为准，不要逐字执行旧清单。

正式启用前至少验证：

- Ed25519 签名、manifest 和所有制品 SHA-256；
- ZIP/TAR 路径穿越、链接、特殊文件、重复项和解压炸弹防护；
- runner 心跳、队列原子性、并发互斥和崩溃恢复；
- `current/previous` 原子切换、健康检查和自动/人工回滚；
- Flyway 迁移差异、全库备份、恢复失败时 fail-closed；
- kill -9、断电、磁盘满、Nginx 503 流量闸门和 HTTPS；
- root-owned 环境文件、目录、systemd 单元和公钥权限。

Docker Compose 模式不支持这套宿主机升级执行模型。

## 16. 开发约定与改动原则

- 后端沿用 Controller → Service → Mapper/Repository 的现有分层和统一 `Result` 响应；
- 数据库新增或修改必须提供 Flyway 增量迁移，并同步全新安装 schema；
- 敏感字段进入数据库、文件、日志或响应前必须明确加密/脱敏策略；
- 前端 API 调用放在 `src/api`，统一走 `src/utils/request.js`；
- 页面权限提示不能替代后端 `@PreAuthorize`；
- 不要在修复基线时顺手升级框架、重构大文件或改变 UI，先让测试和构建稳定；
- 新功能必须给出可验证的验收条件，尤其是网络请求、自动化脚本、数据库操作和系统维护功能。

## 17. 新开发者第一周建议顺序

### 第 1 天：恢复与留档

- 复制工作区和数据库/维护目录，生成校验值；
- 获取项目负责人确认的功能范围、部署环境和当前线上版本；
- 确认 `tmp/` 与各压缩包的保留规则；
- 建立受控 Git 基线。

### 第 2 天：构建基线

- 修复后端测试编译；
- 恢复前端依赖并完成生产构建；
- 保存测试输出、依赖版本和镜像构建记录。

### 第 3 天：业务冒烟

- 启动 dev 环境；
- 走通登录、用户、应用、API、HTTP 调试和自动化测试；
- 用仓库 `alert-web/public/examples/` 中样例验证文档导入；
- 明确 AI 开启/关闭两种行为。

### 第 4 天：数据和安全

- 盘点所有数据落点和密钥；
- 验证重启后的数据保留；
- 评审 SSRF、调试脚本、只读数据库操作、高权限维护和文件上传边界。

### 第 5 天：形成接手计划

- 将本文件 P0/P1 转成团队任务；
- 为告警持久化、真实审计、资源账号/文件模块分别确认需求和验收标准；
- 在 Linux 预发环境排期升级专项演练。

## 18. 必须向原负责人或项目方确认的问题

1. 当前线上/演示环境的准确地址、版本、部署方式和代码对应关系是什么？
2. 哪个目录或压缩包才是法定交付基线？为何 Git 没有提交历史？
3. OpenSearch、TDengine、Redis 的预期用途分别是什么，哪些属于已承诺范围？
4. 告警数据需要保存多久、规模多大、如何去重、检索和归档？
5. “资源账号”和“文件资源”的字段、权限、加密、审批和生命周期要求是什么？
6. 允许接入哪家 AI 服务？API 文档是否允许发送到外部服务？
7. 系统维护功能运行在专用设备、虚拟机还是容器？Web 进程被授予哪些系统权限？
8. 数据库、维护目录、导出、日志和升级 release 的备份/保留/RPO/RTO 是什么？
9. 谁保管生产 JWT 密钥、配置加密密码、升级签名私钥和公钥？轮换流程是什么？
10. 正式发布的审批、维护窗口、回滚负责人和验收证据模板是什么？

在这些问题未确认前，不应承诺生产上线时间，也不应执行真实升级、恢复、SSH 修改、端口修改、重启或恢复出厂操作。

## 19. 交接验收清单

- [ ] 新开发者能够独立启动前后端；
- [ ] `mvn test` 与 `pnpm build` 有最新成功记录；
- [ ] 能在 Swagger 找到主要 API，并走通一次完整业务流程；
- [ ] 已理解 H2/MySQL/schema/Flyway 的关系；
- [ ] 已明确告警当前默认不持久化；
- [ ] 已明确资源账号、文件资源、集中审计等未完成边界；
- [ ] 已取得生产环境变量、密钥托管和备份流程，而非明文复制密钥到文档；
- [ ] 已建立 Git 受控基线和 CI；
- [ ] 软件升级已在同构 Linux 预发环境完成演练；
- [ ] P0/P1 问题已有负责人、截止时间和验收标准。

---

维护本文档时，请在顶部更新“交接基线”日期，并把“当前状态”和“本次实测”与真实代码同步。不要把历史测试结论当作当前事实。
