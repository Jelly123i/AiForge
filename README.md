# AiForge

让每一个产品接口，都能快速接入与复用。

项目采用 Spring Boot 3.2 / JDK 21 与 Vue 3 构建，面向多厂商安全产品的 API 管理、告警采集、归一化检索和可视化展示。

## 当前开发启动

```bash
cd security-alert-platform
export ADMIN_INITIAL_PASSWORD='请设置至少12位的强密码'
export JWT_SECRET='请设置至少32字节的随机密钥'
mvn spring-boot:run
```

开发模式默认使用本地 H2 文件库。健康检查地址为
`http://localhost:8080/api/v1/health`，OpenAPI UI 地址为
`http://localhost:8080/swagger-ui.html`。

## 容器启动

复制环境变量模板并替换全部占位值，然后启动：

```bash
cp .env.example .env
docker compose up -d --build
```

开发机也可使用 `deploy/systemd` 与 `deploy/nginx` 下的配置，以 systemd
运行单体后端并由 Nginx 托管前端静态文件。生产环境必须替换 JWT、配置加密、
数据库、Redis 与管理员初始密码，禁止沿用开发默认值。

生产环境的软件升级采用非特权应用队列与独立 root 执行器，升级包必须通过
Ed25519 签名。安装、制包、原子发布、健康检查、自动回滚和上线测试要求见
[`deploy/upgrade/README.md`](deploy/upgrade/README.md)。Docker Compose 不支持该
systemd 升级模型，不得向容器暴露宿主机 Docker socket 或 root 权限。

生产升级只在 Linux/systemd 预发布环境验收。Windows PowerShell 只能做静态检查，不能证明 root 权限、`systemd-analyze verify`、`nginx -t`、HTTPS、MySQL dump/restore 或 heartbeat 正常。安装前必须准备 `root:root` 且模式为 `0600`/`0640` 的 `/etc/sec-alert-platform.env` 与 `/etc/sec-alert-platform/upgrade.env`；安装器不会自动创建缺失文件、启动 watcher 或执行升级包。Linux 预检、`R__*.sql` 和 `--current-backend` 的迁移比较、heartbeat，以及 release/备份保留策略均见上述部署手册。

## 开发交接

整个平台的架构、模块完成度、启动方式、数据边界、当前构建状态、已知风险和接手顺序见
[`DEVELOPMENT_HANDOFF.md`](DEVELOPMENT_HANDOFF.md)。软件升级子系统的详细部署和演练要求见
[`deploy/upgrade/README.md`](deploy/upgrade/README.md)。
