# 平台运行总览迭代 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 将 `/dashboard` 从告警态势页改造成基于现有应用、API、自动化测试和系统健康模块的平台运行总览。

**Architecture:** 只修改前端总览页及其数据适配，不新增后端聚合接口。总览并发读取应用列表、API 列表、自动化统计、系统健康和本地操作日志；每类数据独立降级，避免单个请求失败阻断页面渲染。

**Tech Stack:** Vue 3 `<script setup>`、Element Plus、ECharts、Axios 封装、Vite、Vitest。

## Global Constraints

- 完全移除告警、风险、攻击、处置等业务语义及对应展示。
- 不修改后端数据模型、后端接口合同或侧边栏模块结构。
- 保持当前面板、指标卡、空状态和响应式布局风格。
- 运行状态只使用健康/异常/未知三态表达。
- 非核心统计请求失败时页面仍可渲染，刷新 loading 必须结束。

---

### Task 1: 增加总览数据适配与可测试的默认状态

**Files:**
- Modify: `alert-web/src/views/dashboard/DashboardView.vue`
- Modify: `alert-web/src/api/apimgr.js`
- Modify: `alert-web/src/api/resource.js`
- Modify: `alert-web/src/api/system.js`
- Test: `alert-web/src/views/dashboard/DashboardView.test.js`（如项目已有 Vue 测试配置则新增；否则在 Task 3 使用构建验证替代）

**Interfaces:**
- Consumes: `getApplications({ pageNum: 1, pageSize: 1 })`、`getApis({ pageNum: 1, pageSize: 1 })`、`getAutomationStatistics()`、`getSystemHealth()`、`getOperationLogs()`。
- Produces: 总览内部统一状态对象 `{ applications, apis, automation, health, operations }`，各字段拥有可渲染的默认值。

- [ ] **Step 1: 检查现有接口响应形状和本地日志工具**

  确认列表接口使用 `total` 字段、自动化统计字段为 `scenarioCount`、`todayRuns`、`passRate`、`failedSteps`、`running`，系统状态字段为 `status`、`cpuPercent`、`memoryPercent`、`diskPercent`；复用 `alert-web/src/utils/audit.js` 的读取函数，不创建第二套日志存储。

- [ ] **Step 2: 补齐缺失的前端读取函数**

  只在现有 API 文件中补充实际需要但尚未导出的读取函数，保持当前 `request.get` 风格；如果操作日志已有 `getOperationLogs`，不重复添加。

- [ ] **Step 3: 建立总览默认数据和独立请求加载逻辑**

  将旧的 `getDashboard()` 调用和告警数据结构替换为模块数据状态。使用 `Promise.allSettled` 或等价的独立 try/catch 加载逻辑，使应用、API、自动化、健康状态和日志分别失败时仍保留默认值；刷新完成后始终将 `loading` 设为 `false`。

- [ ] **Step 4: 运行针对数据适配的测试或静态校验**

  若前端已有 Vitest/Vue Test Utils 配置，测试“所有请求成功时正确映射统计值”和“单个请求失败时仍返回默认状态”；若无可运行的组件测试配置，执行 `pnpm build` 前先用 `rg` 校验旧的 `/alert/dashboard/summary` 和告警数据字段已不再被 Dashboard 引用。

- [ ] **Step 5: Commit**

  ```bash
  git add alert-web/src/views/dashboard/DashboardView.vue alert-web/src/api/apimgr.js alert-web/src/api/resource.js alert-web/src/api/system.js alert-web/src/views/dashboard/DashboardView.test.js
  git commit -m "feat: adapt dashboard data to platform modules"
  ```

### Task 2: 重构总览页面内容为平台运行模块

**Files:**
- Modify: `alert-web/src/views/dashboard/DashboardView.vue`
- Modify: `alert-web/src/views/layout/PlatformLayout.vue`（仅当总览相关标题或导航文案仍直接指向旧语义时）

**Interfaces:**
- Consumes: Task 1 的统一状态对象和现有路由。
- Produces: 不依赖告警接口的“平台运行总览”页面。

- [ ] **Step 1: 替换页面头部和状态区**

  将页面标题、kicker、描述、状态标签和状态说明改为平台运行语义；展示平台健康状态、应用数量、API 数量和今日自动化测试通过率。健康状态按 `UP`、`DOWN`、未知映射为健康、异常、未知。

- [ ] **Step 2: 替换四张核心指标卡**

  使用应用资源、API 接口、自动化测试场景、今日测试运行四项指标；删除 Bell/Warning 等告警图标和对应颜色语义，使用现有通用图标与模块色调。

- [ ] **Step 3: 替换运行数据面板**

  删除告警趋势、风险等级、告警类型和厂商分布图表，改为系统资源使用面板、自动化测试统计面板、功能模块入口面板和最近操作记录面板。系统资源使用率使用进度条或 ECharts 柱状图，自动化统计直接使用现有统计字段。

- [ ] **Step 4: 添加模块快捷入口**

  为接口调试 `/debug`、自动化测试 `/automation`、应用 `/resources/applications`、API `/apis`、账号 `/resources/accounts`、文件 `/resources/files` 和系统维护 `/system/maintenance` 提供可点击入口；管理员专属入口根据现有权限逻辑处理，不新增权限规则。

- [ ] **Step 5: 添加最近操作空状态和降级状态**

  使用现有 `LuxEmpty` 或同风格空状态；无日志时显示“暂无操作记录”，健康请求失败时显示未知而不是风险或告警提示。

- [ ] **Step 6: 清理仅由旧总览使用的 imports、computed 和 ECharts 配置**

  删除告警相关 API、图标、等级数据、趋势/饼图/排行配置和未使用的计算属性；保留页面现有响应式样式结构，避免无关格式化。

- [ ] **Step 7: Commit**

  ```bash
  git add alert-web/src/views/dashboard/DashboardView.vue alert-web/src/views/layout/PlatformLayout.vue
  git commit -m "feat: redesign dashboard as platform overview"
  ```

### Task 3: 构建验证与文案回归检查

**Files:**
- Modify: `alert-web/src/views/dashboard/DashboardView.vue`（仅在验证发现问题时）
- Test: `alert-web/src/views/dashboard/DashboardView.test.js`（如已创建）

**Interfaces:**
- Consumes: Task 1 和 Task 2 的页面实现。
- Produces: 可构建、无旧总览依赖和旧业务文案残留的前端页面。

- [ ] **Step 1: 执行前端测试**

  在 `alert-web` 目录运行 `pnpm test -- --run`；如果项目未定义测试脚本，记录该事实并运行 `pnpm build`。

- [ ] **Step 2: 执行生产构建**

  在 `alert-web` 目录运行 `pnpm build`，确认 Vite 构建成功且无模板、脚本或样式错误。

- [ ] **Step 3: 执行总览文案与依赖扫描**

  运行：

  ```bash
  rg -n "getDashboard|alert/dashboard|告警|风险|攻击|处置|威胁|严重等级" alert-web/src/views/dashboard/DashboardView.vue
  ```

  预期：总览页面不再出现旧 API 调用或旧业务文案；仓库其他告警模块不在本次范围内，不因扫描结果修改。

- [ ] **Step 4: 检查工作区变更范围**

  运行 `git status --short` 和 `git diff --stat`，确认只包含总览页面、必要 API 适配、测试和设计/计划文档，不包含构建产物。

- [ ] **Step 5: Commit verification changes if needed**

  ```bash
  git add alert-web/src/views/dashboard/DashboardView.vue alert-web/src/views/dashboard/DashboardView.test.js
  git commit -m "test: verify platform overview dashboard"
  ```
