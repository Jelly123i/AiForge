# Login Brand Lockup Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 将登录页品牌区改为无 Logo 的单行横排组合，左侧显示 `AiForge`，右侧显示“安擎能力锻造平台”。

**Architecture:** 只调整 `LoginView.vue` 的品牌模板和局部 SCSS，不新增组件或依赖。现有 Vue 组件测试直接挂载真实登录页，验证 DOM 顺序和 Logo 移除；视觉层面通过生产构建和开发环境页面截图验收。

**Tech Stack:** Vue 3、SCSS、Vitest、Vue Test Utils、Vite

## Global Constraints

- 删除 `.brand-mark` 元素及样式，不使用图片或替代图标。
- 品牌顺序固定为 `AiForge`、装饰性分隔线、“安擎能力锻造平台”。
- 桌面端 `AiForge` 为 22px，中文为 11px，分隔线为 1px × 16px。
- 600px 以下 `AiForge` 为 19px，中文为 10px，整体保持单行不溢出。
- 不修改登录行为、主体文案、页面配色、顶部导航和版本弹窗。
- 不新增依赖、媒体资源、动画或配置项。

---

### Task 1: 登录页品牌横排

**Files:**
- Modify: `alert-web/src/views/LoginView.test.js`
- Modify: `alert-web/src/views/LoginView.vue`

**Interfaces:**
- Consumes: 现有 `.brand` 登录页品牌容器。
- Produces: `.brand-name`、`.brand-divider`、`.brand-title` 三个按顺序排列的元素。

- [x] **Step 1: 写入失败的品牌结构测试**

```js
it('renders a text-only horizontal brand lockup', () => {
  const page = mount(LoginView, { global: { stubs } })
  const brand = page.get('.brand')

  expect(brand.find('.brand-mark').exists()).toBe(false)
  expect(brand.get('.brand-name').text()).toBe('AiForge')
  expect(brand.get('.brand-divider').attributes('aria-hidden')).toBe('true')
  expect(brand.get('.brand-title').text()).toBe('安擎能力锻造平台')
  expect([...brand.element.children].map(element => element.className)).toEqual([
    'brand-name',
    'brand-divider',
    'brand-title'
  ])
})
```

- [x] **Step 2: 运行测试并确认因旧 Logo 和旧结构失败**

Run: `pnpm exec vitest run src/views/LoginView.test.js`

Expected: `renders a text-only horizontal brand lockup` 失败，指出 `.brand-mark` 仍存在或 `.brand-name` 不存在。

- [x] **Step 3: 实现最小模板结构**

```vue
<div class="brand">
  <strong class="brand-name">AiForge</strong>
  <span class="brand-divider" aria-hidden="true"></span>
  <small class="brand-title">安擎能力锻造平台</small>
</div>
```

- [x] **Step 4: 实现桌面端和移动端排版**

```scss
.brand {
  gap: 12px;
  white-space: nowrap;

  .brand-name {
    color: #1b1d27;
    font-size: 22px;
    font-weight: 700;
    line-height: 1;
    letter-spacing: .04em;
  }

  .brand-divider {
    width: 1px;
    height: 16px;
    flex: 0 0 1px;
    background: #d8d9e2;
  }

  .brand-title {
    color: #9296a3;
    font-size: 11px;
    font-weight: 500;
    line-height: 1;
    letter-spacing: .08em;
  }
}

@media (max-width: 600px) {
  .brand { gap: 9px; }
  .brand .brand-name { font-size: 19px; }
  .brand .brand-title { font-size: 10px; }
}
```

- [x] **Step 5: 运行登录页测试并确认通过**

Run: `pnpm exec vitest run src/views/LoginView.test.js`

Expected: 登录页 3 项测试全部通过。

- [x] **Step 6: 执行前端全量测试和生产构建**

Run: `pnpm exec vitest run`

Expected: 所有测试通过。

Run: `pnpm build`

Expected: Vite 构建退出码为 0。

- [x] **Step 7: 部署开发环境并完成视觉验收**

将新 `dist` 原子替换到 `192.168.240.132` 的当前 Web 目录，保留旧目录回滚备份；通过首页 HTTP 200、AiForge 新资源内容和实际页面截图确认 Logo 消失、英文在左、中文在右且排版无溢出。

- [x] **Step 8: 提交本次实现**

```bash
git add alert-web/src/views/LoginView.vue alert-web/src/views/LoginView.test.js docs/superpowers/plans/2026-08-12-login-brand-lockup-plan.md
git commit -m "style: refine login brand lockup"
```
