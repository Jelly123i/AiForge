// @vitest-environment jsdom
import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import AlertListView from '../alert/AlertListView.vue'
import AutomationTestView from '../automation/AutomationTestView.vue'

const mocks = vi.hoisted(() => ({
  debug: vi.fn(), automation: vi.fn(), prompt: vi.fn(), confirm: vi.fn(), success: vi.fn(), push: vi.fn()
}))

vi.mock('../../api/skill', () => ({ generateSkillFromDebug: mocks.debug, generateSkillFromAutomation: mocks.automation }))
vi.mock('../../api/apimgr', () => ({
  callApi: vi.fn(), closeDebugWebSocket: vi.fn(), connectDebugWebSocket: vi.fn(), createApiEnvironment: vi.fn(), deleteApiEnvironment: vi.fn(),
  getApiEnvironments: vi.fn().mockResolvedValue([]), getApiLogs: vi.fn().mockResolvedValue({ list: []}), getApis: vi.fn().mockResolvedValue({ list: []}),
  getDebugWebSocketMessages: vi.fn(), invokeDebugGrpc: vi.fn(), sendDebugWebSocket: vi.fn(), updateApi: vi.fn(), updateApiEnvironment: vi.fn()
}))
vi.mock('../../api/automation', () => ({
  createAutomationScenario: vi.fn(), deleteAutomationScenario: vi.fn(), getAutomationRun: vi.fn(), getAutomationRuns: vi.fn().mockResolvedValue({ list: [] }),
  getAutomationScenarios: vi.fn().mockResolvedValue({ list: [], total: 0 }), getAutomationStatistics: vi.fn().mockResolvedValue({}), runAutomationScenario: vi.fn(), updateAutomationScenario: vi.fn()
}))
vi.mock('../../api/resource', () => ({ getApplications: vi.fn().mockResolvedValue({ list: [] }) }))
vi.mock('../../utils/audit', () => ({ addOperationLog: vi.fn() }))
vi.mock('vue-router', () => ({ useRouter: () => ({ push: mocks.push }) }))
vi.mock('element-plus', async importOriginal => ({
  ...await importOriginal(),
  ElMessage: { success: mocks.success, error: vi.fn(), warning: vi.fn(), info: vi.fn() },
  ElMessageBox: { prompt: mocks.prompt, confirm: mocks.confirm }
}))

const stubs = {
  ElButton: { props: ['disabled'], emits: ['click'], template: '<button :disabled="disabled" @click="$emit(\'click\')"><slot /></button>' },
  ElDialog: { template: '<section><slot name="header" /><slot /><slot name="footer" /></section>' },
  ElIcon: { template: '<i><slot /></i>' }, ElInput: { template: '<input />' }, ElSelect: { template: '<select><slot /></select>' },
  ElOption: { template: '<option><slot /></option>' }, ElTable: { template: '<section><slot /><slot name="empty" /></section>' },
  ElTableColumn: { template: '<div><slot :row="{}" /></div>' }, ElPagination: { template: '<div />' }, ElProgress: { template: '<div />' },
  ElDrawer: { template: '<aside><slot /></aside>' }, ElForm: { template: '<form><slot /></form>' }, ElFormItem: { template: '<div><slot /></div>' },
  ElCheckbox: { template: '<input type="checkbox" />' }, ElSwitch: { template: '<input type="checkbox" />' }, ElInputNumber: { template: '<input type="number" />' },
  ElRadioGroup: { template: '<div><slot /></div>' }, ElRadioButton: { template: '<button><slot /></button>' }, PageHeader: { template: '<header><slot /></header>' }, LuxEmpty: { template: '<div />' }
}
const mountView = component => mount(component, { global: { stubs } })
const skillButton = wrapper => wrapper.findAll('button').find(button => button.text().includes('生成 Skill'))

describe('Skill generation entry actions', () => {
  beforeEach(() => { vi.clearAllMocks(); mocks.prompt.mockResolvedValueOnce({ value: '订单调试 Skill' }).mockResolvedValueOnce({ value: '订单查询调试结果' }) })

  it('shows the REST action only for a response carrying an execution ID', async () => {
    const wrapper = mountView(AlertListView)
    wrapper.vm.selectedApi = { id: 1, apiName: '订单查询' }
    wrapper.vm.response = { status: 200, successful: true, costTime: 12 }
    await wrapper.vm.$nextTick()
    expect(skillButton(wrapper)).toBeUndefined()
    wrapper.vm.response = { executionId: 91, status: 200, successful: true, costTime: 12 }
    await wrapper.vm.$nextTick()
    expect(skillButton(wrapper)).toBeTruthy()
    wrapper.vm.debugProtocol = 'WEBSOCKET'
    await wrapper.vm.$nextTick()
    expect(skillButton(wrapper)).toBeUndefined()
    wrapper.vm.debugProtocol = 'GRPC'
    await wrapper.vm.$nextTick()
    expect(skillButton(wrapper)).toBeUndefined()
  })

  it('replaces a duplicate Skill generated from a REST debug result and opens Skills', async () => {
    const wrapper = mountView(AlertListView)
    wrapper.vm.selectedApi = { id: 1, apiName: '订单查询' }
    wrapper.vm.response = { executionId: 91, status: 200, successful: true, costTime: 12 }
    mocks.debug.mockRejectedValueOnce({ response: { status: 409 } }).mockResolvedValueOnce({ id: 8 })
    mocks.confirm.mockResolvedValueOnce()
    await wrapper.vm.$nextTick()
    await skillButton(wrapper).trigger('click')
    await flushPromises()
    expect(mocks.debug).toHaveBeenNthCalledWith(1, 91, { name: '订单调试 Skill', description: '订单查询调试结果', replace: false })
    expect(mocks.debug).toHaveBeenNthCalledWith(2, 91, { name: '订单调试 Skill', description: '订单查询调试结果', replace: true })
    expect(mocks.success).toHaveBeenCalledWith('Skill 已生成，正在打开 Skill 管理')
    expect(mocks.push).toHaveBeenCalledWith('/skills')
  })

  it('generates a replacement Skill from a completed automation run and opens Skills', async () => {
    const wrapper = mountView(AutomationTestView)
    Object.assign(wrapper.vm.currentScenario, { scenarioName: '订单回归', description: '订单流程' })
    Object.assign(wrapper.vm.runData, { id: 32, runStatus: 'PASSED', scenarioName: '订单回归' })
    mocks.automation.mockRejectedValueOnce({ response: { status: 409 } }).mockResolvedValueOnce({ id: 8 })
    mocks.confirm.mockResolvedValueOnce()
    await wrapper.vm.$nextTick()
    await skillButton(wrapper).trigger('click')
    await flushPromises()
    expect(mocks.automation).toHaveBeenNthCalledWith(1, 32, { name: '订单调试 Skill', description: '订单查询调试结果', replace: false })
    expect(mocks.automation).toHaveBeenNthCalledWith(2, 32, { name: '订单调试 Skill', description: '订单查询调试结果', replace: true })
    expect(mocks.success).toHaveBeenCalledWith('Skill 已生成，正在打开 Skill 管理')
    expect(mocks.push).toHaveBeenCalledWith('/skills')
  })

  it('keeps the automation action unavailable while a run is active', async () => {
    const wrapper = mountView(AutomationTestView)
    Object.assign(wrapper.vm.runData, { id: 32, runStatus: 'RUNNING' })
    await wrapper.vm.$nextTick()
    expect(skillButton(wrapper)).toBeUndefined()
  })
})
