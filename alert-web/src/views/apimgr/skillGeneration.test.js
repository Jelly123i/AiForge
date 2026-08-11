// @vitest-environment jsdom
import { flushPromises, mount } from '@vue/test-utils'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { h } from 'vue'
import SkillView from './SkillView.vue'
import {
  deleteSkill,
  downloadSkill,
  generateSkillFromAutomation,
  generateSkillFromDebug,
  getSkill,
  getSkills
} from '../../api/skill'
import request from '../../utils/request'

const elementMocks = vi.hoisted(() => ({ confirm: vi.fn(), error: vi.fn(), success: vi.fn() }))

vi.mock('../../utils/request', () => ({
  default: { get: vi.fn(), post: vi.fn(), delete: vi.fn() }
}))

vi.mock('../../store/auth', () => ({
  useAuthStore: () => ({ user: JSON.parse(localStorage.getItem('sec_user') || 'null') })
}))

vi.mock('element-plus', async importOriginal => ({
  ...await importOriginal(),
  ElMessage: { error: elementMocks.error, success: elementMocks.success },
  ElMessageBox: { confirm: elementMocks.confirm }
}))

const skill = {
  id: 7,
  skillName: 'Replay orders',
  sourceType: 'MANUAL_DEBUG',
  sourceId: 9,
  protocol: 'REST',
  operator: 'admin',
  updateTime: '2026-08-11T12:30:00'
}

const detail = {
  ...skill,
  description: 'Replay order creation',
  files: { 'SKILL.md': '# Replay orders', 'scripts/invoke.py': 'print("${API_KEY}")' },
  environmentVariables: ['API_KEY']
}

const tableStub = {
  props: ['data'],
  provide() { return { skillTable: this } },
  template: '<section><slot /><slot name="empty" /></section>'
}
const tableColumnStub = {
  inject: ['skillTable'],
  render() {
    if (!this.skillTable.data?.length || !this.$slots.default) return h('div')
    return h('div', this.$slots.default({ row: this.skillTable.data[0] }))
  }
}
const mountView = () => mount(SkillView, {
  global: {
    stubs: {
      PageHeader: { template: '<section />' },
      LuxEmpty: { template: '<div />' },
      ElButton: { emits: ['click'], template: '<button @click="$emit(\'click\')"><slot /></button>' },
      ElInput: { template: '<input />' },
      ElSelect: { template: '<select><slot /></select>' },
      ElOption: { template: '<option><slot /></option>' },
      ElTable: tableStub,
      ElTableColumn: tableColumnStub,
      ElPagination: { template: '<div />' },
      ElDrawer: { template: '<aside><slot /></aside>' },
      ElTag: { template: '<span><slot /></span>' },
      ElEmpty: { template: '<div />' }
    }
  }
})
const button = (wrapper, label) => wrapper.findAll('button').find(item => item.text() === label)

describe('Skill management API', () => {
  beforeEach(() => vi.clearAllMocks())

  it('uses the backend Skill paths and asks for a binary download', async () => {
    await getSkills({ pageNum: 2, pageSize: 10, keyword: 'order', sourceType: 'MANUAL_DEBUG' })
    await getSkill(7)
    await generateSkillFromDebug(9, { name: 'Replay orders' })
    await generateSkillFromAutomation(10, { name: 'Replay orders' })
    await downloadSkill(7)
    await deleteSkill(7)

    expect(request.get).toHaveBeenNthCalledWith(1, '/apimgr/skills', {
      params: { pageNum: 2, pageSize: 10, keyword: 'order', sourceType: 'MANUAL_DEBUG' }
    })
    expect(request.get).toHaveBeenNthCalledWith(2, '/apimgr/skills/7')
    expect(request.post).toHaveBeenNthCalledWith(1, '/apimgr/skills/from-debug/9', { name: 'Replay orders' })
    expect(request.post).toHaveBeenNthCalledWith(2, '/apimgr/skills/from-automation/10', { name: 'Replay orders' })
    expect(request.get).toHaveBeenNthCalledWith(3, '/apimgr/skills/7/download', { responseType: 'blob' })
    expect(request.delete).toHaveBeenCalledWith('/apimgr/skills/7')
  })
})

describe('SkillView', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    localStorage.setItem('sec_user', JSON.stringify({ roles: ['ADMIN'] }))
    request.get.mockResolvedValue({ list: [skill], total: 1 })
  })

  afterEach(() => {
    vi.restoreAllMocks()
    vi.unstubAllGlobals()
  })

  it('loads the first page by default and labels backend source types', async () => {
    const wrapper = mountView()
    await flushPromises()

    expect(request.get).toHaveBeenCalledWith('/apimgr/skills', {
      params: { keyword: '', sourceType: '', pageNum: 1, pageSize: 20 }
    })
    expect(wrapper.vm.sourceLabel('MANUAL_DEBUG')).toBe('手工调试')
    expect(wrapper.vm.sourceLabel('AUTOMATION_RUN')).toBe('自动化运行')
    expect(wrapper.text()).toContain('2026-08-11T12:30:00')
  })

  it('renders selected generated files and environment variable names in the detail drawer', async () => {
    request.get.mockResolvedValueOnce({ list: [skill], total: 1 }).mockResolvedValueOnce(detail)
    const wrapper = mountView()
    await flushPromises()
    await button(wrapper, '详情').trigger('click')
    await flushPromises()

    expect(wrapper.text()).toContain('SKILL.md')
    expect(wrapper.text()).toContain('# Replay orders')
    expect(wrapper.text()).toContain('API_KEY')
  })

  it('does not render the delete control for non-administrators', async () => {
    localStorage.setItem('sec_user', JSON.stringify({ roles: ['USER'] }))
    const wrapper = mountView()
    await flushPromises()

    expect(button(wrapper, '删除')).toBeUndefined()
  })

  it('confirms, deletes, and reloads the list for administrators', async () => {
    elementMocks.confirm.mockResolvedValue()
    const wrapper = mountView()
    await flushPromises()
    await button(wrapper, '删除').trigger('click')
    await flushPromises()

    expect(elementMocks.confirm).toHaveBeenCalledOnce()
    expect(request.delete).toHaveBeenCalledWith('/apimgr/skills/7')
    expect(request.get).toHaveBeenCalledTimes(2)
  })

  it('downloads a returned blob through a temporary browser link', async () => {
    const createObjectURL = vi.fn(() => 'blob:skill')
    const revokeObjectURL = vi.fn()
    vi.stubGlobal('URL', { createObjectURL, revokeObjectURL })
    const click = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(() => {})
    request.get.mockResolvedValueOnce({ list: [skill], total: 1 }).mockResolvedValueOnce({ data: new Blob(['zip']) })
    const wrapper = mountView()
    await flushPromises()
    await button(wrapper, '下载').trigger('click')

    expect(createObjectURL).toHaveBeenCalledOnce()
    expect(click).toHaveBeenCalledOnce()
    expect(revokeObjectURL).toHaveBeenCalledWith('blob:skill')
  })
})
