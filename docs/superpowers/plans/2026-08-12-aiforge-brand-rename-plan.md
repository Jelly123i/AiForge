# AiForge Brand Rename Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 将平台内面向用户展示的旧产品名称统一替换为“AiForge 安擎能力锻造平台”。

**Architecture:** 保留现有业务结构和内部技术标识，只修改前端品牌展示、浏览器标题和后端 OpenAPI 产品标题。使用一项静态品牌契约测试覆盖分散在多个入口的文案，防止旧名称回归。

**Tech Stack:** Vue 3、Vue Router、Vitest、Spring Boot OpenAPI、Maven

## Global Constraints

- 标准中文名称固定为“AiForge 安擎能力锻造平台”。
- 登录页和侧栏可将“AiForge”与“安擎能力锻造平台”分行展示，但组合语义必须完整。
- 不修改 Java 包名、API 路径、数据库对象、部署服务名、环境变量和历史实施文档。
- 仅做品牌文案替换，不调整页面结构或样式。

---

### Task 1: 建立品牌文案契约并替换展示名称

**Files:**
- Create: `alert-web/src/branding.test.js`
- Modify: `alert-web/src/views/LoginView.vue`
- Modify: `alert-web/src/views/layout/PlatformLayout.vue`
- Modify: `alert-web/src/router/index.js`
- Modify: `alert-web/index.html`
- Modify: `security-alert-platform/src/main/java/com/sec/alert/core/config/OpenApiConfig.java`
- Modify: `security-alert-platform/pom.xml`

**Interfaces:**
- Consumes: 现有页面模板、路由标题钩子和 OpenAPI 元数据配置。
- Produces: 所有用户可见入口统一使用 AiForge 品牌名称。

- [x] **Step 1: 写入失败的品牌契约测试**

  测试读取登录页、平台布局、路由和 HTML 入口，断言存在 `AiForge`、`安擎能力锻造平台`，并且不存在 `安擎API管控平台`、`AEGIS API CONTROL PLATFORM`、`API ADAPTATION PLATFORM` 和 `统一安全告警平台`。

- [x] **Step 2: 运行测试并确认因旧文案存在而失败**

  Run: `pnpm exec vitest run src/branding.test.js`

- [x] **Step 3: 最小化替换品牌文案**

  登录页、侧栏、版本弹窗、浏览器标题和 OpenAPI 标题统一更新；不改变布局和交互。

- [x] **Step 4: 执行品牌测试、前端全量测试和构建**

  Run: `pnpm exec vitest run src/branding.test.js`

  Run: `pnpm test -- --run`

  Run: `pnpm build`

- [x] **Step 5: 扫描旧品牌残留并检查差异**

  在运行时代码中搜索旧名称；历史设计文档和交接记录不纳入替换范围。
