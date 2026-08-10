# 生产软件升级执行器

本目录定义 systemd 生产部署的唯一软件变更通道。Web 后端仍以 `sec-alert`
非特权用户运行，只能上传包和写任务队列；root 权限集中在固定的
`security-alert-updater.service` 中。执行器不接受 shell、安装脚本或任意目标路径，
并会独立重做签名、哈希、兼容性和路径检查。

> Docker Compose 当前用于开发/集成环境。容器内没有 systemd，且后端为非 root
> 用户，不能使用这里的 host release 切换模型。生产必须明确选择本文的 systemd
> 布局；`docker-compose.yml` 已显式设置 `UPGRADE_DISPATCHER_ENABLED=false`。不要在
> Compose 容器内开放 Docker socket 或宿主机 root 权限来“兼容”升级。

> **传输边界：**升级页面、升级 API 和执行/回滚时输入的二次密码只能经 HTTPS 使用。
> 本仓库的 `listen 80` 配置只适用于可信内网，或位于同机/前置 TLS 终止层之后；任何
> 外部可达的 80 端口必须重定向到 HTTPS 或在防火墙中封锁。systemd 后端固定监听
> `127.0.0.1:8080`，禁止绕过 Nginx/TLS 直连后端。

## 安全边界与目录

```text
/var/lib/sec-alert-platform/                 sec-alert:sec-alert
└─ maintenance/upgrade/
   ├─ packages/<packageId>.zip               应用只写，执行器只读后复制
   └─ jobs/<jobId>/
      ├─ request.json                         应用原子写入
      ├─ .ready                               最后原子创建，触发 path unit
      └─ status.json                          执行器原子更新，供应用只读展示

/var/lib/sec-alert-updater/                  root:root 0700
├─ state/jobs/<jobId>.json                    权威幂等/恢复状态
└─ work/                                      root 私有临时区

/opt/sec-alert-platform/                     root:root
├─ releases/<version>--<packageDigest>/       不可变完整 release
│  ├─ backend/security-alert-platform.jar
│  ├─ web/...
│  └─ .release-manifest.json
├─ current -> releases/...                    原子切换
└─ previous -> releases/...                   最近一次回退点

/etc/sec-alert-platform/upgrade-public.pem      root:root 0644
/var/log/sec-alert-updater/audit.jsonl           root:root 0640，SHA-256 链式审计
```

应用用户不能写 `/opt/sec-alert-platform`、root 状态、执行器、公钥或审计日志；
升级器也不读取前端提交的“已校验”标记作为信任依据。`flock` 保证全机最多一个升级
事务。完整 release 替换而非覆盖复制，因此新增、修改、删除前端文件都能精确生效，
旧 release 本身就是可立即切回的程序备份。

## 升级包 v1

包是 ZIP64 文件，且只允许以下四个普通文件（额外项、重复项、加密项均拒绝）：

```text
manifest.json
manifest.sig
backend/security-alert-platform.jar
web.tar.gz
```

`manifest.sig` 是对 **manifest.json 原始字节** 的 Ed25519 签名，内容为 Base64
编码的 64 字节原始签名。`manifest.json` 必须包含：

生产版本只允许稳定的 `V?x.y.z`，可附加 `+build` 元数据；禁止 `-alpha`、`-rc` 等
prerelease，避免降级判断在不同实现间产生歧义。

```json
{
  "schemaVersion": 1,
  "packageId": "66aeab41-eaf4-451c-a862-c8dfdc33aeaa",
  "version": "V1.1.0",
  "compatibleFrom": ["V1.0.0"],
  "backendSha256": "64位十六进制摘要",
  "webSha256": "64位十六进制摘要",
  "releaseNotes": "本次变更说明",
  "databaseMigration": false,
  "changes": [
    {"action": "MODIFY", "path": "backend/security-alert-platform.jar", "summary": "升级后端程序"},
    {"action": "MODIFY", "path": "web", "summary": "更新前端完整静态资源"}
  ],
  "targetOs": "linux",
  "targetArch": "x86_64",
  "minFreeSpaceBytes": 1073741824
}
```

签名绑定清单，清单中的两个 SHA-256 再绑定程序制品。执行器拒绝 ZIP 路径歧义，
并自行解析 `web.tar.gz`：拒绝绝对路径、`..`、反斜线、重复路径、符号链接、硬链接、
设备/FIFO、超量文件和超量解压内容。Web 文件统一落为 `0644`，目录为 `0755`，
不会继承包内 owner 或危险 mode。

v1 包刻意不支持 `install.sh`、任意文件操作或包内 SQL。这是为了让签名包也不能直接
获得通用 root 代码执行能力。数据库迁移只能由受版本管理的后端自身执行；包必须显式
声明 `databaseMigration: true`。此时 root runner 会要求数据库备份能力已由管理员开启，
停止主服务，使用 `mysqldump` 创建全库备份并记录 SHA-256。新版本健康失败时，runner
先停止服务、校验并恢复该备份，再切回 previous release。备份或恢复任一步失败都会
fail-closed；恢复失败状态为 `ROLLBACK_FAILED`，不会冒险启动旧代码访问半迁移数据库。

## 密钥初始化

在隔离的制包/签名机上生成密钥，私钥权限必须为 `0600`：

```bash
umask 077
openssl genpkey -algorithm Ed25519 -out upgrade-signing-private.pem
openssl pkey -in upgrade-signing-private.pem -pubout -out upgrade-signing-public.pem
chmod 600 upgrade-signing-private.pem
```

只把 `upgrade-signing-public.pem` 交给生产安装人员。私钥不得进入 Git、升级包、
平台服务器、CI 日志或浏览器。建议离线保管，并为签名操作保留双人审批记录。

## 首次安装

依赖：Linux、systemd、Python 3.9+、OpenSSL 1.1.1+/3.x、JDK 21、Nginx。已有
`sec-alert` 服务账号和 `/etc/sec-alert-platform.env`。

1. 先备份当前 `/opt/sec-alert-platform/backend`、`web` 和数据库，然后进入维护窗并停止服务：

   ```bash
   sudo systemctl stop security-alert-platform.service
   ```

   安装脚本检测到服务仍 active 会直接拒绝，防止运行中的 `sec-alert` 在 root 校验与安装
   应用可写目录之间制造 TOCTOU。任何安装失败都保持停机，排障后才可继续。
2. 安装 Nginx 配置；不同发行版选一种：

   ```bash
   sudo install -o root -g root -m 0644 \
     deploy/nginx/security-alert-platform.conf \
     /etc/nginx/conf.d/security-alert-platform.conf
   sudo nginx -t
   ```

3. **安装前**由 root 从受控位置准备两个真实文件；两者都不能是 symlink，必须是
   `root:root` 且模式为 `0600` 或 `0640`。安装脚本不会创建或修复其中任一文件：

   ```bash
   sudo install -d -o root -g root -m 0755 /etc/sec-alert-platform
   sudo install -o root -g root -m 0640 \
     /secure-transfer/sec-alert-platform.env /etc/sec-alert-platform.env
   sudo install -o root -g root -m 0640 \
     deploy/upgrade/upgrade.env.example /etc/sec-alert-platform/upgrade.env
   ```

   主环境文件必须提供非空的 `MYSQL_HOST`、`MYSQL_PORT`、`MYSQL_DATABASE`、
   `MYSQL_USER`、`MYSQL_PASSWORD`；端口必须为 `1` 到 `65535`。模板仅是受控初始
   值，按审批后的生产值修改后仍保持 root-only。不得在任一环境文件中定义固定的
   `UPGRADE_*` 路径或服务键；root unit、预检和安装资产共同拥有这些值，预检不依赖
   `EnvironmentFile` 的覆盖顺序。

4. 安装执行器。若尚无 `current`，脚本会把现有 legacy JAR/Web 复制为 root-owned
   bootstrap release，再原子建立 `current`；该脚本只安装验证/服务 wiring，不启动
   watcher、timer、应用或升级包：

   ```bash
   sudo bash deploy/upgrade/install_updater.sh \
     --public-key /secure-transfer/upgrade-signing-public.pem \
     --current-version V1.0.0
   ```

5. 仅在安装命令与 Linux 预检均成功、且维护窗批准后，显式完成启动和预检闭环；不要在
   任一失败后启动 watcher：

   ```bash
   sudo systemctl daemon-reload
   sudo systemctl start security-alert-platform.service
   sudo systemctl reload nginx
   sudo /usr/libexec/sec-alert-platform/preflight_linux.sh \
     --https-url https://staging.example.com/api/v1/health
   sudo systemctl enable --now security-alert-updater.path
   sudo systemctl enable --now security-alert-updater-heartbeat.timer
   sudo systemctl is-active --quiet security-alert-updater.path
   sudo systemctl is-active --quiet security-alert-updater-heartbeat.timer
   sleep 35
   sudo test -s /var/lib/sec-alert-platform/maintenance/upgrade/runner-heartbeat.json
   ```

   以管理员身份登录后读取 `GET /api/v1/system/maintenance/upgrade/capabilities`，确认
   `runnerReady=true`，并确认 `runnerHeartbeatAgeSeconds` 不超过返回的
   `runnerHeartbeatMaxAgeSeconds`。随后在管理界面对一个已签名的预发布测试包运行应用级
   preflight，所有必需检查通过后才允许执行确认；此处不执行升级包。

6. 数据库迁移备份默认关闭。只有同时满足以下条件后，才在
   `/etc/sec-alert-platform/upgrade.env` 设置
   `UPGRADE_DATABASE_BACKUP_ENABLED=true`：

   - 已安装 `/usr/bin/mysqldump` 与 `/usr/bin/mysql`，且均为 root-owned、不可由普通
     用户改写；
   - `/etc/sec-alert-platform.env` 已提供 `MYSQL_HOST`、`MYSQL_PORT`、
     `MYSQL_DATABASE`、`MYSQL_USER`、`MYSQL_PASSWORD`；密码仅通过子进程的
     `MYSQL_PWD` 环境传递，不进入 argv 或审计日志；
   - 该账号具备 `--routines --triggers --events` 全量导出，以及删除/重建目标数据库并
     导入的权限；
   - 已在与生产同构的预发布库完成真实备份、迁移、失败恢复演练，并校验业务数据。

   数据库备份保存在 `/var/lib/sec-alert-updater/database-backups/<jobId>/database.sql`，
   权限为 root-only。不得早于对应 release 的回滚保留期删除。未开启该能力时，普通
   无数据库迁移的包仍可升级，但任何声明 `databaseMigration: true` 的包都会被 root
   runner 二次拒绝。

安装脚本不会安装私钥，也不会给 `sec-alert` sudo、systemctl、Docker socket 或
`/opt` 写权限。

## 制包

先运行全部测试并构建后端 JAR 和 Vue `dist`，再在签名机执行：

```bash
python3 deploy/upgrade/create_upgrade_package.py \
  --backend security-alert-platform/target/security-alert-platform.jar \
  --current-backend /secure-transfer/current-security-alert-platform.jar \
  --web-dir alert-web/dist \
  --private-key /offline/upgrade-signing-private.pem \
  --version V1.1.0 \
  --compatible-from V1.0.0 \
  --release-notes '升级模块安全加固' \
  --change 'MODIFY:backend/security-alert-platform.jar:升级后端程序与升级控制面' \
  --change 'MODIFY:web:更新升级管理页面静态资源' \
  --min-free-space-bytes 1073741824 \
  --output sec-alert-V1.1.0.zip
```

`--change` 必须至少提供一次，可重复最多 500 次；动作仅允许 `ADD`、`MODIFY`、
`DELETE`，路径必须是无反斜线、空段、`.` 或 `..` 的 POSIX 相对路径，摘要为 1～500
字符。完整变更清单进入被 Ed25519 签名的 `manifest.json`，用于上传预检、审批展示与审计。

制包脚本和 root runner 都会扫描后端 JAR 的
`BOOT-INF/classes/db/migration/V*.sql` 与 `R__*.sql`，逐项校验大小、重复和截断，
并按路径和 SHA-256 比较迁移清单。制包时应使用 `--current-backend` 传入当前生产
JAR；候选 JAR 相对该基线的任一新增、修改或删除都会把签名清单中的
`databaseMigration` 设为 `true`。root runner 会在验签/验哈希后对活动 release 的 JAR
重新计算同一差异；若存在迁移变化而签名清单声明为 false，则拒绝执行。

未提供 `--current-backend` 时，制包器会保守地把 `databaseMigration` 设为 `true`，
不会把可能包含迁移变化的包标记为安全；显式提供但不可读的基线 JAR 会被拒绝。活动
release 缺少基线时，root runner 将其视为空基线，因此不接受迁移变化却声明为 false
的包；活动基线不可读时则保守地拒绝该包。只有基线比较证明迁移清单无变化时，单纯后端变更才可以保持
`databaseMigration=false`。对于不位于该标准目录、但启动时仍会改库的受控迁移，制包时
必须显式添加 `--database-migration`。不要为了通过预检而给无迁移版本误加此标志。

脚本拒绝覆盖已有输出、Web 符号链接和权限过宽的私钥，签名后还会用派生公钥做一次
反向验签。记录输出的 `packageId`、整个 ZIP 的 SHA-256 和制品归档位置。

## 队列协议

应用把包原子保存为 `packages/<packageId>.zip`。任务应先在临时目录写完
`request.json`，原子 rename 成 `jobs/<jobId>`，最后以原子 rename 创建空的
`.ready`；`.ready` 绝不能早于包和请求出现。

安装请求：

```json
{
  "schemaVersion": 1,
  "type": "INSTALL",
  "jobId": "58ae21f8-b300-445f-a5e4-c624d58eb353",
  "packageId": "66aeab41-eaf4-451c-a862-c8dfdc33aeaa",
  "packageFile": "/var/lib/sec-alert-platform/maintenance/upgrade/packages/66aeab41-eaf4-451c-a862-c8dfdc33aeaa.zip",
  "packageSha256": "整个预检 ZIP 的 64 位十六进制摘要",
  "targetVersion": "V1.1.0",
  "fromVersion": "V1.0.0",
  "submittedBy": "admin",
  "submittedAt": "2026-08-05T10:00:00Z",
  "targetJobId": null
}
```

人工回退请求（`targetJobId` 只能指向要撤销的 `INSTALL` 任务，禁止回滚的回滚）：

```json
{
  "schemaVersion": 1,
  "type": "ROLLBACK",
  "jobId": "2881cc3a-c53d-47a9-a9cb-862e22de2347",
  "packageId": "66aeab41-eaf4-451c-a862-c8dfdc33aeaa",
  "targetVersion": "V1.0.0",
  "fromVersion": "V1.1.0",
  "submittedBy": "admin",
  "submittedAt": "2026-08-05T11:00:00Z",
  "targetJobId": "58ae21f8-b300-445f-a5e4-c624d58eb353"
}
```

root runner 在复制包时流式重算 `packageSha256`，且必须与管理员预检/确认时固化在请求中的
整包摘要相同；随后才进行独立验签和制品哈希校验。这样同一 packageId/version 下的另一个
已签名包也不能替换已确认的具体制品。

执行器把 `.ready` 原子认领为 `.processing`。异常重启时会继续扫描遗留的
`.processing`，并以 root 状态中的 request hash 判定重试还是 jobId 重用攻击。
同一 jobId + 同一请求只镜像最终状态，不会重复执行；同一 jobId + 不同请求会拒绝。

`status.json` 采用原子替换，至少包含：

```text
phase, progress, status, message, logs, startedAt, finishedAt,
previousRelease, currentRelease
```

`status` 为 `RUNNING`、`SUCCEEDED`、`FAILED` 或 `ROLLED_BACK`。状态文件位于应用可写
父目录，故只用于界面展示；审计与幂等判断必须以 root 状态和 journald 为准。

## 执行与自动回滚

安装事务固定为：复制到 root 工作区 → 二次验签/哈希 → 校验当前版本/OS/架构/空间
→ 安全解包为新 release → 记录审计 → 原子切 `previous/current` → 重启固定服务
→ 轮询 systemd、后端直连健康、Nginx API 健康和 Web 首页。

任一激活或健康步骤失败，执行器会停止服务；若包声明数据库迁移，则先恢复已验 SHA-256
的全库备份，再把 `current` 切回旧 release、重启并确认旧版健康。旧版恢复成功时状态
是 `ROLLED_BACK`；数据库恢复、链接切换或旧版验证失败时是 `ROLLBACK_FAILED`，必须
立即人工处置。失败的新 release 会保留用于取证，不会被自动删除。

查看进度和权威日志：

```bash
systemctl status security-alert-updater.service
journalctl -u security-alert-updater.service -n 200 --no-pager
sudo tail -n 50 /var/log/sec-alert-updater/audit.jsonl
readlink -f /opt/sec-alert-platform/current
```

## 上线前强制测试清单

- 包与签名：正确包成功；改 manifest、JAR、Web 或签名任一字节均失败；错误公钥、过期/
  已撤销 key 的运维流程已演练；不接受额外 ZIP 项、重复项和 install.sh。
- 解包安全：分别覆盖 `../`、绝对路径、反斜线、ZIP/TAR bomb、超大 manifest、重复路径、
  symlink、hardlink、设备、FIFO、超过文件数/空间限制；确认 `/opt` 之外无任何变化。
- 版本：不兼容来源、伪造 currentVersion、错误 OS/架构、同版重复请求、降级包和 jobId
  复用都按预期拒绝；允许的重复任务保持幂等。
- 互斥与故障注入：并发提交两个任务；在复制、解包、切链接、restart、健康检查各阶段
  kill -9/断电后重启 runner；确认全局 flock、`.processing` 和 root 状态不会造成并发切换。
- 备份回滚：旧 release 保持只读；模拟新 JAR 无法启动、健康超时、Nginx 失败，确认自动
  切回且旧版健康；对数据库迁移包验证停服务后全库 dump 非空、SHA 匹配、密码不出现在
  argv/日志，故障时严格按“停服务 → 恢复数据库 → 切 previous → 健康验证”执行；注入
  dump/restore 失败并确认 fail-closed 与 `ROLLBACK_FAILED`；演练人工 ROLLBACK。
- 健康：不能只验证 TCP/固定 `UP`。上线前应把 URL 指向能检查 MySQL、Redis、关键查询
  和前端静态资源的 readiness/烟测；确认超时、重试和总中断时长符合 SLA。
- 权限审计：`sec-alert` 无 sudo/systemctl/Docker socket、不能改 `/opt`、公钥、runner、
  root state/audit；非管理员 API 返回 403；执行前二次口令/短期授权；上传、验证、执行、
  成功、失败、回滚均有服务端操作者、时间、包/任务 ID 和链式审计记录。
- 代理与容量：实际通过 Nginx 上传超过 20 MiB 的测试包；验证仅升级上传端点放宽到 2 GiB、
  其他 API 仍为 20 MiB；磁盘不足不会进入切换阶段。

在以上破坏性用例和真实生产同构预发布环境未通过前，不应把该模块宣布为生产唯一入口。

## Linux 预发布预检（Stage B）

Windows 的 PowerShell 静态检查只能验证仓库文本和 Python 语法，不能替代 Linux 上的 root、systemd、Nginx、HTTPS、文件权限或 MySQL 恢复验收。必须在与生产同构的 Linux 预发布环境完成以下步骤；本仓库中的安装脚本不启动 watcher、不重启应用，也不会执行升级包。

1. 在安装前由 root 创建两个真实文件（不能是 symlink），并限制为 `root:root` 的 `0600` 或 `0640`：`/etc/sec-alert-platform.env` 和 `/etc/sec-alert-platform/upgrade.env`。任一文件缺失、属主错误、为符号链接，或有超出该模式的组/其他用户写权限时，安装和预检都会拒绝继续。不得在任一环境文件中定义 unit 固定的 `UPGRADE_*` 路径或服务键；预检会检查 systemd 生效属性和环境文件本身，不依赖覆盖顺序。
2. 执行安装脚本后，使用实际的 HTTPS 健康地址运行预检：

   ```bash
   sudo /usr/libexec/sec-alert-platform/preflight_linux.sh \
     --https-url https://staging.example.com/api/v1/health
   ```

   脚本会实际运行 `systemd-analyze verify`、`nginx -t` 和 HTTPS 请求，并检查 `sec-alert` 对队列/包目录的读写权限、root runner、队列/包/state/work/备份目录、固定 systemd 环境顺序，以及 `mysqldump`/`mysql` 与 `MYSQL_*` 导出恢复前提。缺少任一命令时会失败，不会把未执行的检查标记为通过。
3. 只有预检通过且维护窗明确批准后，运维人员才可单独启用 path watcher 和 heartbeat timer。heartbeat 的权威文件为 root-owned `runner-heartbeat.json`；同时核对 `security-alert-updater-heartbeat.timer` 已激活及心跳时间在允许窗口内。安装脚本本身不做这些启动动作。

制包时必须用 `--current-backend` 指向当前生产 JAR；制包器与 root runner 均比较 `BOOT-INF/classes/db/migration/` 下的 `V*.sql` 和 `R__*.sql`。任何新增、修改或删除都会触发数据库迁移保护，不能因 Windows 本地检查通过而跳过 Linux 演练。

保留策略以可回滚为先：旧 release、对应 MySQL dump 和失败的新 release 在关联 release 的回滚保留期结束前不得删除。当前未提供自动清理任务，生产应记录人工保留期限、备份位置、SHA-256 和恢复演练结果。
