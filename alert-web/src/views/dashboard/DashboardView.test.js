// @vitest-environment jsdom
import { flushPromises, mount } from '@vue/test-utils'
import { defineComponent } from 'vue'
import { describe, expect, it, vi } from 'vitest'
import DashboardView from './DashboardView.vue'

const mocks = vi.hoisted(() => ({ getMaintenanceStatus: vi.fn() }))

vi.mock('vue-router', () => ({ useRouter: () => ({ push: vi.fn() }) }))
vi.mock('../../store/auth', () => ({ useAuthStore: () => ({ user: { roles: ['ADMIN'] } }) }))
vi.mock('../../api/resource', () => ({ getApplications: () => Promise.resolve({ total: 0 }) }))
vi.mock('../../api/apimgr', () => ({ getApis: () => Promise.resolve({ total: 0 }) }))
vi.mock('../../api/automation', () => ({ getAutomationStatistics: () => Promise.resolve({}) }))
vi.mock('../../api/system', () => ({
  getMaintenanceStatus: mocks.getMaintenanceStatus,
  getSystemHealth: () => Promise.resolve({ status: 'UP' })
}))
vi.mock('../../utils/audit', () => ({ getOperationLogs: () => [] }))

const passthrough = defineComponent({ template: '<div><slot /></div>' })

describe('DashboardView', () => {
  it('does not duplicate system resource usage from the runtime dialog', async () => {
    const page = mount(DashboardView, {
      global: {
        stubs: {
          ElButton: passthrough,
          ElIcon: passthrough,
          LuxEmpty: passthrough,
          PageHeader: passthrough
        }
      }
    })
    await flushPromises()

    expect(page.text()).not.toContain('系统资源使用')
    expect(mocks.getMaintenanceStatus).not.toHaveBeenCalled()
  })
})
