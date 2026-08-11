# 单屏登录页重构 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 将登录页改造为准确表达 API 适配平台能力的单屏入口，同时保持现有登录行为不变。

**Architecture:** 仅修改 `LoginView.vue` 的静态展示层和组件内表单辅助行为，继续由现有 Pinia `auth.login(form)` 执行鉴权，并在成功后跳转 `/dashboard`。新增一个与页面同目录的组件测试，隔离验证能力文案、无效入口移除和登录提交合同。

**Tech Stack:** Vue 3.4、`<script setup>`、Element Plus 2.7、Pinia、Vue Router 4、Vitest 2、Vue Test Utils 2、SCSS。

## Global Constraints

- 仅修改 `alert-web/src/views/LoginView.vue`，可新增其直接测试文件；不修改 API、鉴权 Store、路由或后台页面。
- 页面必须保持单屏入口；桌面端不出现不必要纵向滚动，小屏允许安全滚动。
- 能力链必须且仅显示：文档解析、API 管理、接口调试、自动化测试、Skill 生成。
- 不出现“威胁、告警引擎、零信任、安全运营中心”等旧定位文案。
- 不显示无实际处理逻辑的“忘记密码”入口和底部可信信息区。
- 登录继续调用 `auth.login(form)`，成功后 `router.replace('/dashboard')`。
- 不新增依赖；动效必须尊重 `prefers-reduced-motion`。

---

## File Structure

- `alert-web/src/views/LoginView.vue`：登录页的布局、展示文案、响应式样式和现有提交逻辑。
- `alert-web/src/views/LoginView.test.js`：隔离验证静态能力链、旧入口移除及成功登录跳转的组件测试。

### Task 1: 为登录页建立行为回归测试

**Files:**
- Create: `alert-web/src/views/LoginView.test.js`
- Read: `alert-web/src/views/LoginView.vue`

**Interfaces:**
- Consumes: `useAuthStore().login({ username, password })` 和 `useRouter().replace('/dashboard')`。
- Produces: 对页面能力链、登录调用参数和成功跳转的回归保护。

- [ ] **Step 1: 写入失败测试**

```js
// @vitest-environment jsdom
import { flushPromises, mount } from '@vue/test-utils'
import { describe, expect, it, vi } from 'vitest'
import LoginView from './LoginView.vue'

const login = vi.fn().mockResolvedValue(undefined)
const replace = vi.fn()

vi.mock('vue-router', () => ({ useRouter: () => ({ replace }) }))
vi.mock('../store/auth', () => ({ useAuthStore: () => ({ login }) }))

const mountPage = () => mount(LoginView, {
  global: {
    stubs: {
      'el-form': { template: '<form><slot /></form>', methods: { validate: () => Promise.resolve(true) } },
      'el-form-item': { template: '<div><slot /></div>' },
      'el-input': { template: '<input />' },
      'el-button': { template: '<button @click="$emit(\'click\')"><slot /></button>' },
      'el-checkbox': { template: '<label><slot /></label>' },
      'el-icon': { template: '<span><slot /></span>' }
    }
  }
})

describe('LoginView', () => {
  it('shows the concise API platform capability chain without old security-operating copy', () => {
    const page = mountPage()
    expect(page.text()).toContain('文档解析')
    expect(page.text()).toContain('API 管理')
    expect(page.text()).toContain('接口调试')
    expect(page.text()).toContain('自动化测试')
    expect(page.text()).toContain('Skill 生成')
    expect(page.text()).not.toContain('忘记密码')
    expect(page.text()).not.toContain('安全运营中心')
  })

  it('logs in with the existing auth contract and redirects to the dashboard', async () => {
    const page = mountPage()
    await page.vm.submit()
    await flushPromises()
    expect(login).toHaveBeenCalledWith({ username: 'admin', password: '' })
    expect(replace).toHaveBeenCalledWith('/dashboard')
  })
})
```

- [ ] **Step 2: 运行测试并确认当前实现失败**

Run: `pnpm test --run src/views/LoginView.test.js`

Expected: 首个用例失败，因为当前页面仍包含“安全运营中心”和“忘记密码”。

- [ ] **Step 3: 暂不改动实现，记录失败原因**

确认失败来自旧定位文案或旧入口，而不是测试环境、模块 mock 或 Element Plus stub 配置。

### Task 2: 重构单屏 API 平台登录界面

**Files:**
- Modify: `alert-web/src/views/LoginView.vue`
- Test: `alert-web/src/views/LoginView.test.js`

**Interfaces:**
- Consumes: `formRef.value.validate()`、`useAuthStore().login(form)`、`useRouter().replace('/dashboard')`。
- Produces: API 适配平台单屏登录界面；`submit` 保持无参数异步函数和原有副作用。

- [ ] **Step 1: 替换左侧内容为品牌定位和简洁能力链**

在模板中保留品牌、主标题和一句说明；用 `v-for` 渲染以下静态数组，避免分散硬编码：

```js
const capabilities = ['文档解析', 'API 管理', '接口调试', '自动化测试', 'Skill 生成']
```

能力项之间使用纯展示性连接符；不增加点击行为、统计数据、协议详情或运行状态。

- [ ] **Step 2: 精简登录区但保留鉴权合同**

删除“忘记密码”和底部可信信息区，将按钮文案改为“进入平台”。保留字段、校验规则、`@keyup.enter="submit"`、loading 绑定和以下提交逻辑：

```js
const submit = async () => {
  if (!await formRef.value.validate().catch(() => false)) return
  loading.value = true
  try {
    await auth.login(form)
    await router.replace('/dashboard')
  } finally {
    loading.value = false
  }
}
```

- [ ] **Step 3: 替换 SCSS，满足响应式与无障碍约束**

保留 `.login-page` 作为根类；使用 CSS Grid 实现宽屏非对称分栏，并用 `min-height: 100dvh`。在最大宽度 900px 时压缩为单列，在最大宽度 600px 时将能力链变为紧凑标签并移除连接线。对按钮和输入框使用 `:focus-visible` outline；将能力流动动画放进 `@media (prefers-reduced-motion: no-preference)`，并在减少动态效果时保持静态可读。

- [ ] **Step 4: 运行组件测试并确认通过**

Run: `pnpm test --run src/views/LoginView.test.js`

Expected: 2 个用例均通过；测试输出无未处理异常。

- [ ] **Step 5: 提交页面与测试**

```bash
git add alert-web/src/views/LoginView.vue alert-web/src/views/LoginView.test.js
git commit -m "feat: rebuild API platform login page"
```

### Task 3: 进行构建和视觉回归验证

**Files:**
- Verify: `alert-web/src/views/LoginView.vue`
- Verify: `alert-web/src/views/LoginView.test.js`

**Interfaces:**
- Consumes: 已完成的登录页组件和测试。
- Produces: 可交付的构建与文案检查证据。

- [ ] **Step 1: 运行全量前端测试**

Run: `pnpm test --run`

Expected: 现有前端测试与新增登录页测试全部通过。

- [ ] **Step 2: 构建生产包**

Run: `pnpm build`

Expected: Vite 生产构建成功；如果环境依赖审批阻塞，记录精确阻塞信息，不将其误报为页面错误。

- [ ] **Step 3: 扫描旧定位文案与格式问题**

Run: `rg -n "威胁|告警引擎|零信任|安全运营中心|忘记密码" src/views/LoginView.vue; git diff --check`

Expected: 第一条命令无匹配，第二条命令无输出。

- [ ] **Step 4: 在桌面与移动视口检查布局**

在 1440×900、1024×768、390×844 三个视口打开 `/login`：确认桌面端无非必要纵向滚动；中等宽度没有重叠；移动端表单完整可见，能力链为紧凑标签且装饰连接线不显示。

- [ ] **Step 5: 提交仅在验证修复产生新改动时执行**

```bash
git status --short
```

若视觉或验证修复产生未提交的 `LoginView.vue` 或测试改动，执行：

```bash
git add alert-web/src/views/LoginView.vue alert-web/src/views/LoginView.test.js
git commit -m "test: verify login page rebuild"
```
