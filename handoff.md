## Task 9 final Stage B verification (2026-08-10, Windows / Asia-Shanghai)

- Scope: final local verification plus anonymous, read-only HTTP GET checks. No login, upload, execution, deletion, rollback, or remote configuration change was performed.
- Backend: portable JDK 21.0.12+8 and Maven 3.9.9 ran `mvn test` from `security-alert-platform`; 58 tests, 0 failures, 0 errors, 0 skipped; `BUILD SUCCESS`.
- Python: bundled Python 3.12 ran `python -m unittest deploy/upgrade/test_upgrade_runner.py` (3 passed), `python -m py_compile deploy/upgrade/upgrade_runner.py deploy/upgrade/create_upgrade_package.py` (passed), and `python deploy/upgrade/create_upgrade_package.py -h` (exit 0).
- Frontend: bundled Node ran `node --test src/components/maintenance/upgradeState.test.js` (3 passed) and `node .\\node_modules\\vite\\bin\\vite.js build` (Vite 5.4.11, 2,158 modules transformed, exit 0). The package-manager wrapper itself was not used for the build because it safely aborted in this non-interactive environment before attempting its requested dependency-directory purge; no dependency directory was removed. Vite emitted existing Element Plus/Dart Sass deprecation warnings only.
- Repository: before this handoff update, `git diff --check` exited 0 and `git status --porcelain=v2` was empty at `64d4525 reject extra updater environment files` (173 tracked files, 0 untracked). This handoff commit records the final verification.
- Read-only remote reachability: anonymous GET `http://192.168.240.132/api/v1/health` returned HTTP 200 JSON with `status=UP`, `readiness=READY`, `database=UP`, and `productVersion=V1.0.0`; anonymous GET `http://192.168.240.132/` returned HTTP 200 HTML. At local `2026-08-10T22:17:52+08:00`, both responses reported `Date: Thu, 06 Aug 2026 12:32:12 GMT` (and health `checkedAt` `2026-08-06T12:32:12.431946780Z`), approximately 4 days 1 hour 45 minutes behind local time. Treat the remote clock/date as a staging concern; reachability does not validate deployment correctness.
- Remaining Linux staging blockers: perform real Linux `bash -n`, `preflight_linux.sh`, `systemd-analyze verify`, `nginx -t`, root/sec-alert ownership and permission checks, heartbeat freshness, actual HTTPS validation, non-destructive MySQL dump/restore drill, and kill -9/power-loss/recovery exercises. Windows verification does not establish any of these results.

## Stage B deployment materials (2026-08-10, Windows / Asia-Shanghai)

- Scope: deployment-script and documentation hardening only. No installer, remote service, `/etc`, Nginx, systemd, HTTPS, or production upgrade action was run.
- Added `deploy/upgrade/preflight_linux.sh`. On Linux, it fails closed for missing/symlink/non-root-owned/insecure environment files; validates pinned root-runner paths after application environment files; and runs the systemd, Nginx, HTTPS, service-user, directory, root-runner, and MySQL dump/restore checks.
- `install_updater.sh` now requires both environment files as `root:root` `0600`/`0640` regular files and installs wiring only. It no longer starts the watcher/timer or restarts the application.
- Static evidence: `deploy/upgrade/test_preflight_linux_static.ps1` was added and passed on Windows after an observed RED failure before the scripts existed/contained the required trust-boundary checks. `git diff --check` passed.
- Explicit Linux-only blockers: run `bash -n` with a real Linux bash; run `preflight_linux.sh` against an isolated Linux staging host with a real HTTPS endpoint; exercise `systemd-analyze verify`, `nginx -t`, root/sec-alert filesystem permissions, heartbeat freshness, and a non-destructive MySQL dump/restore drill. Windows results do not imply any of these checks passed.

## Stage A verification (2026-08-10, Windows / Asia-Shanghai)

- Scope: verification only. No remote upgrade actions were run.
- Backend: portable JDK 21.0.12+8 and Maven 3.9.9 ran `mvn test` from `security-alert-platform`; 49 tests, 0 failures, 0 errors, 0 skipped; `BUILD SUCCESS`.
- Python: bundled Python 3.12 ran `python -m unittest deploy/upgrade/test_upgrade_runner.py`; 3 tests passed. `py_compile` passed for `upgrade_runner.py` and `create_upgrade_package.py`; `create_upgrade_package.py -h` exited 0.
- Windows limitations remain: Linux systemd/Nginx/MySQL dump-and-restore, root runner, fsync, kill -9/power-loss, and HTTPS deployment exercises remain unverified and require a production-like Linux staging environment. No Linux-only result is inferred from this Windows verification.

# 软件升级开发模块任务交接文档
 
> 交接时间：2026-08-06（Asia/Shanghai）  
> 交接状态：功能主体已实现，后端/前端构建验证通过；生产 Linux 运行器仍需完成安全复审和预发布故障演练，尚未执行生产部署。

## 1. 本次任务的核心目标与最终验收标准

### 核心目标

建设“软件升级开发模块”，使后续平台的新增、修改、删除和版本回退都通过同一条受控升级链路进入生产服务器，而不是通过手工覆盖文件、临时脚本或直接登录服务器修改。

### 最终验收标准

1. 只有管理员可以看到和调用升级功能；上传、执行、删除、回滚均经过服务端权限复核，执行/删除/回滚要求当前密码和一次性确认词。
2. 升级包为完整发布包，包含后端 JAR、前端完整静态资源、清单和 Ed25519 签名；清单、签名、整包 SHA-256、制品 SHA-256、版本兼容性、目标平台、变更清单和路径安全均由应用端和 root 执行器独立复核。
3. 执行前必须通过生产预检，提交时固化整包摘要、来源版本、目标版本、变更原因和变更工单，任务具备全局互斥和幂等恢复能力。
4. root 执行器使用不可变 release、原子切换 `current/previous`、固定 systemd 服务、健康检查和自动回滚；人工回滚必须绑定原 INSTALL 任务及激活世代，禁止回滚回滚任务。
5. 涉及数据库迁移时，必须停服务、阻断业务 API 流量、创建并校验全库备份，失败时恢复数据库后再切回旧 release；恢复失败必须 fail-closed。
6. 升级操作产生应用审计、root 链式审计、任务状态和时间线；服务重启、网络中断、执行器重启后不能重复执行或静默放行不安全 release。
7. 上线前在与生产同构的 Linux/systemd/Nginx/MySQL 环境完成签名包、正常升级、健康失败、数据库恢复失败、kill -9/断电、权限边界和 HTTPS 验证。

## 2. 已完成的全部工作

### 后端与安全控制

- 在 `SystemMaintenanceController` 增加升级能力、包上传、包列表、预检、执行、删除、任务查询和人工回滚接口。
- 在 `UpgradePackageVerifier` 实现 ZIP 结构白名单、重复项/加密项拒绝、UTF-8 JSON 重复键拒绝、Ed25519 验签、SHA-256 校验、版本/兼容来源/平台/空间/变更清单校验、Web tar 路径和特殊文件校验。
- 在 `SoftwareUpgradeService` 实现包落盘、上传元数据、整包摘要绑定、生产预检、队列任务、全局锁、状态镜像、任务恢复、审计、删除和回滚资格校验；补充了元数据中断后的同包自愈，以及 `RUNNING` 无 marker 时的幂等重投。
- 增加 `HealthController` 的数据库 readiness、当前产品版本和 HTTP 503 语义，供执行器健康检查使用。
- 增加 Flyway `V2__operation_audit.sql` 操作审计表和 Flyway 基线配置。
- 增加管理员实时角色复核、敏感操作密码校验/失败限流、首次启动必须通过环境变量提供管理员密码、登录 JWT 携带角色。
- 高风险确认词固定为 `EXECUTE_UPGRADE`、`DELETE_UPGRADE_PACKAGE`、`ROLLBACK_UPGRADE`；变更原因和变更工单为服务端必填并限制长度。

### 前端控制台

- 新增 `SoftwareUpgradePanel.vue`：上传进度和取消、包摘要、签名/哈希/兼容性/变更展示、生产预检、原因/工单、二次密码/确认词、任务阶段/日志/历史、断线重连轮询、重复任务锁、删除和人工回滚。
- 将升级入口接入系统维护页，并在路由和系统菜单侧限制 ADMIN 角色。
- 在请求层支持静默请求、上传取消和长时上传；升级成功或回滚成功后自动刷新页面。
- Nginx 增加升级上传端点的大 body 限制、API 流量闸门、健康检查旁路、静态资源缓存策略和安全响应头。

### root 生产执行器和部署材料

- `upgrade_runner.py` 实现 root-only 队列扫描、全局 `flock`、请求/包复制、独立验签、版本/平台/空间校验、不可变 release、原子链接切换、systemd 重启、后端直连/Nginx/Web 健康检查、自动回滚、人工回滚、数据库备份/恢复、root 状态和链式审计。
- 增加启动令牌、启动安全门、traffic gate、root 激活世代/transition job 绑定、fsync、`.processing` 恢复和失败状态收敛逻辑。
- `create_upgrade_package.py` 支持离线 Ed25519 签名、变更清单、完整制品归档、`--current-backend` 迁移基线比较；未提供基线时对数据库迁移采取保守策略。
- `install_updater.sh` 负责一次性 legacy layout 迁移、root-owned 目录、systemd 单元、公钥、升级环境和 path watcher 安装，并拒绝服务运行中安装。
- 提供 systemd、Nginx、升级环境模板和生产部署/演练手册；Docker Compose 明确关闭生产 root dispatcher。

### 已执行的验证

- Maven 全量测试：`security-alert-platform` 共 34 项，0 failures、0 errors、0 skipped，`BUILD SUCCESS`。
- 前端 Vite 生产构建：2157 modules transformed，构建成功；仅有 Element Plus/Dart Sass 既有弃用警告。
- Python：`upgrade_runner.py` 和 `create_upgrade_package.py` 当前源码 `py_compile` 通过。
- 制包脚本 `-h` 通过，已确认包含 `--current-backend` 参数。
- Java 测试覆盖签名包正向验签、非法清单、版本/路径/变更校验、数据库迁移预检、原因/工单必填、跨实例互斥、回滚回滚禁止、同包元数据修复和无 marker 任务重投。

## 3. 所有新增、修改、删除的文件清单

> 仓库当前没有可用 Git 基线，工作区文件整体显示为未跟踪，因此以下“新增/修改”按本次升级模块改动记录分类；无法从 Git 自动证明原始文件是否存在。未发现本次任务明确删除的业务文件。

### 新增文件

- `deploy/nginx/default.d/security-alert-platform.conf`
- `deploy/nginx/security-alert-platform.conf`
- `deploy/systemd/security-alert-platform.service`
- `deploy/systemd/security-alert-updater.path`
- `deploy/systemd/security-alert-updater.service`
- `deploy/upgrade/create_upgrade_package.py`
- `deploy/upgrade/install_updater.sh`
- `deploy/upgrade/README.md`
- `deploy/upgrade/upgrade.env.example`
- `deploy/upgrade/upgrade_runner.py`
- `security-alert-platform/src/main/java/com/sec/alert/admin/upgrade/SoftwareUpgradeService.java`
- `security-alert-platform/src/main/java/com/sec/alert/admin/upgrade/UpgradePackageVerifier.java`
- `security-alert-platform/src/main/java/com/sec/alert/admin/upgrade/UpgradeProperties.java`
- `security-alert-platform/src/main/resources/db/migration/V2__operation_audit.sql`
- `security-alert-platform/src/test/java/com/sec/alert/admin/upgrade/SoftwareUpgradeServiceTest.java`
- `security-alert-platform/src/test/java/com/sec/alert/admin/upgrade/UpgradePackageFixtures.java`
- `security-alert-platform/src/test/java/com/sec/alert/admin/upgrade/UpgradePackageVerifierTest.java`
- `alert-web/src/components/maintenance/SoftwareUpgradePanel.vue`

### 修改文件

- `.env.example`
- `.gitignore`
- `README.md`
- `docker-compose.yml`
- `alert-web/nginx.conf`
- `alert-web/src/api/system.js`
- `alert-web/src/components/SystemMaintenancePanel.vue`
- `alert-web/src/router/index.js`
- `alert-web/src/utils/request.js`
- `alert-web/src/views/layout/PlatformLayout.vue`
- `security-alert-platform/pom.xml`
- `security-alert-platform/src/main/java/com/sec/alert/core/common/HealthController.java`
- `security-alert-platform/src/main/java/com/sec/alert/core/config/DataInitializer.java`
- `security-alert-platform/src/main/java/com/sec/alert/core/security/AuthController.java`
- `security-alert-platform/src/main/java/com/sec/alert/admin/controller/SystemMaintenanceController.java`
- `security-alert-platform/src/main/java/com/sec/alert/admin/service/SysRoleService.java`
- `security-alert-platform/src/main/java/com/sec/alert/admin/service/SysUserService.java`
- `security-alert-platform/src/main/resources/application.yml`
- `security-alert-platform/src/main/resources/application-prod.yml`

### 删除文件

- 无。

### 验证过程中生成的临时文件

- `deploy/upgrade/__pycache__/create_upgrade_package.cpython-312.pyc`
- `deploy/upgrade/__pycache__/upgrade_runner.cpython-312.pyc`
- `tmp/toolchain/` 下的便携 JDK/Maven
- `tmp/pydeps/` 下的 Python 验证依赖

这些临时产物不是生产交付内容；清理前必须确认 `tmp/` 下其他历史归档属于用户数据，不能整体删除。

## 4. 任务终止时的卡点、完整报错日志、最后一步执行的操作

### 当前卡点

1. **runnerReady 仍是配置值，不是执行器心跳。** 后端目前用 `dispatcherEnabled` 直接决定执行器是否就绪；如果 systemd path/updater 停止，仍可能提交一个永久 `QUEUED` 任务。应增加 root-owned heartbeat、systemd timer 和时效性预检。
2. **回滚 UI/服务端尚未绑定当前激活世代。** 同一版本重复部署后，旧的 `SUCCEEDED` INSTALL 任务可能仍显示回滚按钮并被提交；root runner 会因 lineage 拒绝，形成必失败任务。UI 和后端应先读取当前 `activationJobId/transitionJobId` 再开放回滚。
3. **任务创建不是完整事务。** `createJob` 先创建 `active-job.lock`，再写 `request.json/status.json`。JVM 在中间崩溃会留下空锁或不完整任务，当前可能最多阻断约 2 小时。应使用临时任务目录完成写入后原子 rename，再最后创建锁/marker，或加入可验证的恢复协议。
4. **删除包不是双文件事务。** 当前先删 ZIP、再删 JSON 元数据；中途崩溃可能留下幽灵元数据，列表仍显示但包文件不存在，重传同一 `packageId` 可能长期 409/预检 404。应采用临时墓碑、反向恢复或可重建元数据流程。
5. **迁移检测链路尚未完全对齐。** 制包脚本已经支持 `--current-backend` 并按迁移差异决定声明，但 root runner 当前仍以“目标 JAR 内存在任意 `V*.sql/R__*.sql`”拒绝 `databaseMigration=false`，已有历史迁移会使无新增迁移的升级仍被当作数据库迁移。需要让 runner 同样比较当前 release 与候选 JAR 的迁移文件内容。
6. **生产 Linux 验证未执行。** 当前环境为 Windows PowerShell，无法真实执行 bash/systemd/Nginx、root 权限、目录 fsync、MySQL dump/restore、HTTPS 和断电/kill -9 演练。
7. **部署脚本的主环境文件信任边界需复核。** root updater 加载 `/etc/sec-alert-platform.env`，需要安装器验证其 root ownership、非 symlink 和 0600/0640 权限，并确保它不能覆盖升级器关键路径/命令变量。
8. **文档有一处同步待办。** `deploy/upgrade/README.md` 仍有只写 `V*.sql` 的说明，应同步 `R__*.sql`、稳定版本/`+build` 规则、`--current-backend` 推荐流程。
9. **前端展示存在误导。** 包元数据 `status=VERIFIED` 目前可能被前端当作“兼容”，兼容性应只以生产预检结果为准。

### 完整报错日志（本次执行中实际出现）

#### Maven 在错误目录执行

```text
[ERROR] The goal you specified requires a project to execute but there is no POM in this directory (C:\Users\29875\Documents\安擎 API 适配平台). Please verify you invoked Maven from the correct directory. -> [Help 1]
[ERROR] BUILD FAILURE
```

原因：Maven 在项目根目录执行；正确目录是 `security-alert-platform/`。

#### 健康控制器首次读取路径错误

```text
Get-Content : Cannot find path 'C:\Users\29875\Documents\安擎 API 适配平台\security-alert-platform\src\main\java\com\sec\alert\core\controller\HealthController.java' because it does not exist.
```

原因：实际路径为 `com/sec/alert/core/common/HealthController.java`。

#### Windows bash 检查不可用

```text
bash -n ...  # WindowsApps/WSL bash 调用超时，未返回脚本语法结果
```

这不是脚本已确认语法错误；Windows 环境没有可用的 Linux bash/systemd 验证面。

#### 截断 Python help 输出导致命令返回非零

```text
usage: create_upgrade_package.py ...
Script error: Exit code: 1
```

原因：通过 PowerShell 管道截断 `--help` 输出触发非零返回；随后直接执行 `-h` 已成功，制包脚本帮助和参数解析正常。

### 最后一步执行的操作

在生成本交接文档前，最后执行的是：

```powershell
$py='C:\Users\29875\.cache\codex-runtimes\codex-primary-runtime\dependencies\python\python.exe'
& $py .\deploy\upgrade\create_upgrade_package.py -h
```

该命令返回 0。此前最后一轮构建验证为前端 Vite build 成功；再此前 Maven 全量测试为 34/34 通过。

## 5. 原定的下一步执行计划与优先级排序

### P0：生产安全阻断项

1. 完成 runner heartbeat + systemd timer；后端 capabilities/preflight 读取新鲜 heartbeat，而不是只看配置开关。
2. 修复 INSTALL/ROLLBACK 的激活世代回滚资格，前端不再对陈旧任务显示可回滚按钮。
3. 修复 `createJob` 的原子提交顺序和空锁恢复；补充 JVM 崩溃点测试。
4. 修复包删除的双文件一致性和迁移检测链路；同步 `R__*.sql` 文档。
5. 校验 `/etc/sec-alert-platform.env` 的 root trust boundary，避免 root 服务读取可被应用用户改写的配置。

### P1：Linux 预发布验收

1. 使用真实 Ed25519 公私钥生成包，验证 manifest/JAR/Web/签名任一字节篡改均被拒绝。
2. 安装 legacy layout，运行 `systemd-analyze verify`、Nginx `-t`，确认 `sec-alert` 无 sudo/systemctl/Docker socket 和 `/opt` 写权限。
3. 验证正常升级、同包幂等、重复提交、版本不兼容、降级、空间不足、非法 ZIP/TAR、symlink/hardlink/FIFO/路径穿越。
4. 在各阶段注入 kill -9/断电：复制、解包、切链接、写 lineage、restart、健康检查、自动回滚和人工回滚。
5. 使用同构 MySQL 做真实 dump、迁移、恢复和恢复失败演练；确认 traffic gate 在终态持久化前不会开放。
6. 验证 HTTPS、Nginx 上传上限、健康旁路、API 503 闸门、页面断线重连和成功后版本刷新。

### P2：交付整理

1. 更新 `deploy/upgrade/README.md` 与根 README，写明当前迁移比较、心跳、环境文件权限和 release/backup 保留策略。
2. 清理本次生成的 `deploy/upgrade/__pycache__`、`tmp/toolchain`、`tmp/pydeps`；先确认 `tmp/` 里的历史归档不是本次产物。
3. 在确认 P0/P1 全部通过后，再将本目录作为生产唯一升级入口，并保留首个正式包的整包 SHA-256、签名审批和回滚演练记录。

## 6. 执行过程中的踩坑记录、环境依赖、特殊配置说明

### 踩坑记录

- Windows PowerShell 不是 Linux bash；不能用本机结果替代 systemd、Nginx、root、目录 fsync 和 MySQL 恢复验收。
- Maven 必须在 `security-alert-platform/` 执行；项目根没有 `pom.xml`。
- `HealthController` 位于 `core/common`，不是 `core/controller`。
- 签名只保护 `manifest.json`，因此必须同时校验 manifest 中的后端/前端 SHA-256；不能只验证签名文件存在。
- `current`/`previous` 不能覆盖复制，必须使用完整不可变 release 和原子 symlink 切换，否则无法可靠处理删除文件和回滚。
- 不能把前端预检结果当作 root 信任依据；root 必须重新读取请求、整包摘要、签名、制品哈希和路径。
- 数据库迁移恢复期间必须阻断业务 API；只停 Java 服务而不挡 Nginx 会产生并发写入和恢复后数据丢失风险。
- `databaseMigration` 不能只靠开发者手工填写；制包和 root runner 都必须扫描/比较受控迁移。
- 上传包、元数据、队列锁、`.ready/.processing`、root 状态、审计日志属于不同权限边界，不能放在同一个应用可写目录里作为唯一事实来源。
- 生产不能把 Docker socket、sudo 或宿主机 root 权限授予 Web 容器来“兼容”升级。

### 开发环境依赖

- 后端：JDK 21.0.12+8、Maven 3.9.9、Spring Boot 3.2、MySQL/Flyway 相关依赖。
- 前端：Node.js、Vite 5.4.11、Vue 3、Element Plus；本次使用 Codex bundled Node。
- Python：Python 3.12 bundled runtime；制包/执行器目标生产依赖 Python 3.9+。
- 本机没有可用 Linux systemd/bash；`deploy/upgrade/install_updater.sh` 只能在生产 Linux 维护窗执行。

### 生产特殊配置

- `/etc/sec-alert-platform/upgrade.env`：必须 root-owned，0600/0640；生产开启 `UPGRADE_REQUIRE_SIGNATURE=true`、配置正确公钥、固定 root runner 路径；Docker Compose 保持 `UPGRADE_DISPATCHER_ENABLED=false`。
- `UPGRADE_DATABASE_BACKUP_ENABLED=true` 只有在真实预发布 dump/restore 演练完成、`mysqldump`/`mysql` 为可信 root-owned 可执行文件、MySQL 环境变量和权限核验后才能开启。
- systemd 后端固定监听 `127.0.0.1:8080`，外部只能经 Nginx；升级页面、API、二次密码必须经 HTTPS。
- 每个正式包必须离线签名，私钥只留在签名机；生产只安装公钥。包 ID 不可复用，输出 ZIP 不覆盖已有文件。
- 版本采用 `V?x.y.z` 或带 `+build` 的稳定形式；当前 runner 尚需和制包器一起完成迁移差异判断。
- 数据库备份、旧 release 和失败新 release 不能在未完成回滚保留期前删除；当前没有自动清理策略，生产必须建立人工/运维保留策略。

## 开发环境运行态核对（2026-08-06）

- 目标地址 `http://192.168.240.132/` 可达并返回 HTTP 200；使用用户提供的管理员账号登录成功。
- “系统维护”菜单及“软件升级”入口可见，升级面板可正常打开。
- 页面实际显示：当前版本 `V1.0.0`；操作系统 `Linux 6.6.0-159.4.3.154.oe2403sp4.x86_64`；架构 `amd64`；上传限制 2 GB；当前无升级包记录（暂无数据）。
- 本次仅执行登录、页面切换和可见状态读取，未上传、执行、删除或回滚任何升级包。
- 点击“在线升级”后页面读取超时，浏览器连接被重置；在线升级能力、健康检查及真实后端接口返回尚未完成闭环验收。

浏览器核对过程中记录的错误：

```text
js execution timed out; kernel reset, rerun your request
```

浏览器运行面另有向 `https://ab.chatgpt.com/.../rgstr` 上报 Statsig 时的 10 秒网络超时；该日志与目标平台无关，不作为平台缺陷判定依据。核对结束前已停止本地临时 Vite 开发服务器。
