// @vitest-environment jsdom
import { flushPromises, mount } from '@vue/test-utils'
import { defineComponent } from 'vue'
import ElementPlus from 'element-plus'
import { describe, expect, it, vi } from 'vitest'
import PlatformLayout from './PlatformLayout.vue'

const mocks = vi.hoisted(() => ({
  getMaintenanceStatus: vi.fn(() => Promise.resolve({ cpuPercent: 12.3, memoryPercent: 45.6, diskPercent: 78.9 }))
}))

vi.mock('vue-router', () => ({ useRouter: () => ({ replace: vi.fn() }) }))
vi.mock('../../store/auth', () => ({
  useAuthStore: () => ({ user: { realName: '管理员', roles: ['ADMIN'] }, logout: vi.fn() })
}))
vi.mock('../../api/system', () => ({
  getMaintenanceStatus: mocks.getMaintenanceStatus,
  getSystemHealth: () => Promise.resolve({ status: 'UP' }),
  getSystemPolicy: () => Promise.resolve({ passwordLength: 12, strongPassword: true }),
  updatePassword: vi.fn()
}))

const passthrough = defineComponent({ template: '<div><slot /><slot name="dropdown" /><slot name="footer" /></div>' })

describe('PlatformLayout system version dialog', () => {
  it('starts resource and system navigation collapsed with working arrows', async () => {
    const page = mount(PlatformLayout, {
      global: {
        plugins: [ElementPlus],
        stubs: {
          ElDialog: passthrough,
          RouterView: passthrough,
          Transition: passthrough
        },
        mocks: { $route: { path: '/dashboard' } }
      }
    })

    expect(page.findAll('.el-sub-menu__icon-arrow')).toHaveLength(2)
    expect(page.findAll('.el-sub-menu.is-opened')).toHaveLength(0)

    await page.findAll('.el-sub-menu__title')[0].trigger('click')
    expect(page.findAll('.el-sub-menu')[0].classes()).toContain('is-opened')
  })

  it('shows only the 26C00 product version without component details', () => {
    const page = mount(PlatformLayout, {
      global: {
        stubs: {
          ElButton: passthrough,
          ElDialog: passthrough,
          ElDropdown: passthrough,
          ElDropdownItem: passthrough,
          ElDropdownMenu: passthrough,
          ElForm: passthrough,
          ElFormItem: passthrough,
          ElIcon: passthrough,
          ElInput: passthrough,
          ElMenu: passthrough,
          ElMenuItem: passthrough,
          ElSubMenu: passthrough,
          RouterView: passthrough,
          Transition: passthrough
        },
        mocks: { $route: { path: '/dashboard' } }
      }
    })

    const dialog = page.get('.version-card').element.parentElement
    expect(dialog.textContent.match(/26C00/g)).toHaveLength(2)
    expect(dialog.textContent).not.toContain('V1.0.0')
    expect(dialog.textContent).not.toContain('前端框架')
    expect(dialog.textContent).not.toContain('后端平台')
    expect(dialog.textContent).not.toContain('发布类型')
  })

  it('shows live CPU, memory, and disk usage instead of service health details', async () => {
    const page = mount(PlatformLayout, {
      global: {
        stubs: {
          ElButton: passthrough,
          ElDialog: passthrough,
          ElDropdown: passthrough,
          ElDropdownItem: passthrough,
          ElDropdownMenu: passthrough,
          ElForm: passthrough,
          ElFormItem: passthrough,
          ElIcon: passthrough,
          ElInput: passthrough,
          ElMenu: passthrough,
          ElMenuItem: passthrough,
          ElSubMenu: passthrough,
          RouterView: passthrough,
          Transition: passthrough
        },
        mocks: { $route: { path: '/dashboard' } }
      }
    })

    await page.get('.side-action').trigger('click')
    await flushPromises()

    const dialog = page.get('.health-resource-list').element.parentElement.textContent
    expect(dialog).toContain('CPU 使用率12.3%')
    expect(dialog).toContain('内存使用率45.6%')
    expect(dialog).toContain('磁盘使用率78.9%')
    expect(dialog).not.toContain('前端服务')
    expect(dialog).not.toContain('平台后端')
    expect(dialog).not.toContain('API 网关')
  })
})
