import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'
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

vi.mock('../../utils/request', () => ({
  default: {
    get: vi.fn(),
    post: vi.fn(),
    delete: vi.fn()
  }
}))

vi.mock('../../store/auth', () => ({
  useAuthStore: () => ({ user: JSON.parse(localStorage.getItem('sec_user') || 'null') })
}))

const skill = {
  id: 7,
  skillName: 'Replay orders',
  sourceType: 'MANUAL_DEBUG',
  sourceId: 9,
  protocol: 'REST',
  operator: 'admin'
}

const detail = {
  ...skill,
  description: 'Replay order creation',
  files: {
    'SKILL.md': '# Replay orders',
    'scripts/invoke.py': 'print("${API_KEY}")'
  },
  environmentVariables: ['API_KEY']
}

const mountView = () => mount(SkillView, {
  global: {
    stubs: {
      PageHeader: { template: '<section><slot /><slot name="default" /></section>' },
      LuxEmpty: { template: '<div><slot /></div>' },
      ElButton: { template: '<button @click="$emit(\'click\')"><slot /></button>' },
      ElInput: { template: '<input />' },
      ElSelect: { template: '<select><slot /></select>' },
      ElOption: { template: '<option><slot /></option>' },
      ElTable: { template: '<section><slot /><slot name="empty" /></section>' },
      ElTableColumn: { template: '<div />' },
      ElPagination: { template: '<div />' },
      ElDrawer: { template: '<aside><slot /></aside>' },
      ElTag: { template: '<span><slot /></span>' },
      ElEmpty: { template: '<div />' }
    }
  }
})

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
    request.get.mockResolvedValueOnce({ list: [skill], total: 1 })
    localStorage.setItem('sec_user', JSON.stringify({ roles: ['ADMIN'] }))
  })

  it('loads the first page by default and labels manual debug sources', async () => {
    const wrapper = mountView()
    await flushPromises()

    expect(request.get).toHaveBeenCalledWith('/apimgr/skills', {
      params: { keyword: '', sourceType: '', pageNum: 1, pageSize: 20 }
    })
    expect(wrapper.vm.sourceLabel('MANUAL_DEBUG')).toBe('手工调试')
    expect(wrapper.vm.sourceLabel('AUTOMATION_RUN')).toBe('自动化运行')
  })

  it('renders selected generated files and environment variable names in the detail drawer', async () => {
    request.get.mockResolvedValueOnce({ list: [skill], total: 1 }).mockResolvedValueOnce(detail)
    const wrapper = mountView()
    await flushPromises()
    await wrapper.vm.openDetail(skill)
    await flushPromises()

    expect(wrapper.text()).toContain('SKILL.md')
    expect(wrapper.text()).toContain('# Replay orders')
    expect(wrapper.text()).toContain('API_KEY')
  })

  it('only renders the delete action for administrators', async () => {
    localStorage.setItem('sec_user', JSON.stringify({ roles: ['USER'] }))
    const wrapper = mountView()
    await flushPromises()

    expect(wrapper.vm.isAdmin).toBe(false)
  })
})
