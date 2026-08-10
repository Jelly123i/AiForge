# 软件升级模块整改实施计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task.

**Goal:** 完成软件升级模块阶段 A 安全整改与阶段 B 运行维护/交付完善，并以自动化测试和构建结果作为验收证据。

**Architecture:** 复用现有 Spring Boot 升级服务、root Python runner、systemd 单元和 Vue 维护面板。先补齐现有安全协议的异常路径测试，再只做最小生产代码修改；Linux 真实 systemd/Nginx/MySQL 演练作为预发布验收脚本和文档交付，不在 Windows 上伪造通过。

**Tech Stack:** Java 21、Spring Boot 3.2、JUnit 5、Mockito、Python 3.9+、pytest/py_compile、Vue 3、Vite 5.4、Element Plus、systemd/Nginx。

## Global Constraints

- 阶段 A 必须先于阶段 B；不得在远程环境执行上传、升级、删除或回滚。
- 高风险操作继续要求管理员权限、二次密码、固定确认词、变更原因和工单号。
- root runner 继续使用签名校验、不可变 release、原子 symlink、traffic gate 和数据库备份策略。
- 所有生产代码变更必须先有会失败的回归测试，再实现最小修复。
- 当前 Windows 环境不能替代 Linux systemd/Nginx/MySQL/断电验收。

---

### Task 1: 建立阶段 A 测试基线

**Files:**
- Modify: `security-alert-platform/src/test/java/com/sec/alert/admin/upgrade/SoftwareUpgradeServiceTest.java`
- Create: `deploy/upgrade/test_upgrade_runner.py`

- [ ] **Step 1: 写 Java 心跳边界失败测试**：覆盖未来时间、损坏 JSON、缺失 `at`，断言 `runnerReady=false` 且预检 `UPGRADE_AGENT=FAIL`。
- [ ] **Step 2: 运行单测确认按预期失败**：`mvn -Dtest=SoftwareUpgradeServiceTest test`，失败原因必须是新增断言未满足，而非测试编译错误。
- [ ] **Step 3: 写 Python 迁移一致性失败测试**：构造基线/候选迁移集合，覆盖新增、修改、删除 `V*.sql` 与 `R__*.sql`。
- [ ] **Step 4: 运行 Python 测试确认失败**：`python -m pytest deploy/upgrade/test_upgrade_runner.py -q`。

### Task 2: 收口心跳、路径和任务恢复

**Files:**
- Modify: `security-alert-platform/src/main/java/com/sec/alert/admin/upgrade/SoftwareUpgradeService.java`
- Modify: `security-alert-platform/src/main/java/com/sec/alert/admin/upgrade/UpgradeProperties.java`
- Test: `security-alert-platform/src/test/java/com/sec/alert/admin/upgrade/SoftwareUpgradeServiceTest.java`

- [ ] **Step 1:** 修复 Task 1 暴露的心跳边界，未来时间、损坏文件和路径不一致统一 fail-closed。
- [ ] **Step 2:** 增加锁文件、`.staging-*`、缺 `.ready` 的 RUNNING 任务恢复测试，并确认现有原子提交协议不变。
- [ ] **Step 3:** 运行 `mvn -Dtest=SoftwareUpgradeServiceTest test`，确认全部通过。
- [ ] **Step 4:** 用 `git diff --check` 检查空白和换行问题。

### Task 3: 包体/元数据一致性与回滚世代

**Files:**
- Modify: `security-alert-platform/src/main/java/com/sec/alert/admin/upgrade/SoftwareUpgradeService.java`
- Test: `security-alert-platform/src/test/java/com/sec/alert/admin/upgrade/SoftwareUpgradeServiceTest.java`

- [ ] **Step 1:** 写删除中断恢复和不同 SHA-256 复用 packageId 的失败测试。
- [ ] **Step 2:** 写同版本重复安装、旧安装任务回滚、回滚任务再次回滚的失败测试。
- [ ] **Step 3:** 以最小改动修复删除顺序/恢复和 rollbackAvailable 判定。
- [ ] **Step 4:** 运行升级服务测试，确认所有一致性测试通过。

### Task 4: 制包器与 root runner 迁移判定一致

**Files:**
- Modify: `deploy/upgrade/create_upgrade_package.py`
- Modify: `deploy/upgrade/upgrade_runner.py`
- Test: `deploy/upgrade/test_upgrade_runner.py`
- Modify: `deploy/upgrade/README.md`

- [ ] **Step 1:** 写失败测试，证明制包器 manifest 的 `databaseMigration` 与 runner 对同一基线/候选 JAR 得出同一结论。
- [ ] **Step 2:** 最小修改迁移扫描、缺基线保守策略和错误信息；保留签名 manifest 的布尔类型校验。
- [ ] **Step 3:** 运行 `python -m pytest deploy/upgrade/test_upgrade_runner.py -q`、两个脚本的 `py_compile` 和 `-h`。
- [ ] **Step 4:** 更新 README 的 `R__*.sql`、`--current-backend` 和保守策略说明。

### Task 5: 阶段 A 集成验证

**Files:**
- No production file changes expected.

- [ ] **Step 1:** 在 `security-alert-platform/` 运行完整 Maven 测试。
- [ ] **Step 2:** 运行 Python 测试、编译和帮助命令。
- [ ] **Step 3:** 记录测试总数、失败数、警告和无法在 Windows 验证的 Linux 项目。
- [ ] **Step 4:** 更新 `handoff.md` 的阶段 A 结果和剩余卡点。

### Task 6: 阶段 B 网络诊断和路径边界

**Files:**
- Modify: `security-alert-platform/src/main/java/com/sec/alert/admin/service/SystemMaintenanceService.java`
- Modify: `security-alert-platform/src/main/java/com/sec/alert/admin/upgrade/SoftwareUpgradeService.java`
- Create: `security-alert-platform/src/test/java/com/sec/alert/admin/service/SystemMaintenanceServiceTest.java`

- [ ] **Step 1:** 写 ping 命令缺失、超时、固定参数和成功输出测试。
- [ ] **Step 2:** 修复命令路径/超时/错误信息和绝对路径配置校验。
- [ ] **Step 3:** 运行对应服务测试和完整 Maven 测试。

### Task 7: 阶段 B 前端在线升级状态

**Files:**
- Modify: `alert-web/src/components/maintenance/SoftwareUpgradePanel.vue`
- Modify: `alert-web/src/api/system.js`
- Modify: `alert-web/src/utils/request.js`
- Create: `alert-web/src/components/maintenance/upgradeState.js`
- Create: `alert-web/src/components/maintenance/upgradeState.test.js`

- [ ] **Step 1:** 在 `upgradeState.test.js` 使用 Node 内置 `node:test` 写失败测试，覆盖 capabilities/preflight/任务轮询超时、取消和 `VERIFIED` 不等于兼容。
- [ ] **Step 2:** 实现最小超时、取消和错误提示，不改变高危操作确认流程。
- [ ] **Step 3:** 运行 `node --test src/components/maintenance/upgradeState.test.js` 和 `vite build`。

### Task 8: 阶段 B 部署资料和预发布清单

**Files:**
- Modify: `deploy/upgrade/install_updater.sh`
- Modify: `deploy/upgrade/README.md`
- Modify: `README.md`
- Create: `deploy/upgrade/preflight_linux.sh`
- Modify: `handoff.md`

- [ ] **Step 1:** 写 shell 静态检查清单，验证 root-owned env、权限、非 symlink、固定路径和 systemd/Nginx 配置入口。
- [ ] **Step 2:** 实现安装脚本的最小 fail-closed 检查。
- [ ] **Step 3:** 在 Windows 仅执行可静态检查部分并明确 Linux-only 项；不宣称生产验收通过。
- [ ] **Step 4:** 更新 README、handoff 和验收记录。

### Task 9: 阶段 B 全量回归与交付

**Files:**
- No additional production file changes expected.

- [ ] **Step 1:** 运行完整 Maven、Python 和前端构建验证。
- [ ] **Step 2:** 运行 `git diff --check` 并核对变更清单。
- [ ] **Step 3:** 检查远程开发环境只读健康接口和时间偏差，不执行任何升级操作。
- [ ] **Step 4:** 输出最终状态、剩余 Linux 预发布卡点和交接文档链接。
