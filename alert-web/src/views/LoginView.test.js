// @vitest-environment jsdom
import { flushPromises, mount } from '@vue/test-utils'
import { defineComponent } from 'vue'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import LoginView from './LoginView.vue'

const mocks = vi.hoisted(() => ({
  login: vi.fn(),
  replace: vi.fn()
}))

vi.mock('vue-router', () => ({ useRouter: () => ({ replace: mocks.replace }) }))
vi.mock('../store/auth', () => ({ useAuthStore: () => ({ login: mocks.login }) }))

const FormStub = defineComponent({
  template: '<form @keyup="$emit(\'keyup\', $event)"><slot /></form>',
  setup(_, { expose }) {
    expose({ validate: () => Promise.resolve(true) })
  }
})

const stubs = {
  ElButton: { props: ['loading'], emits: ['click'], template: '<button :data-loading="loading" @click="$emit(\'click\')"><slot /></button>' },
  ElCheckbox: { template: '<label><slot /></label>' },
  ElForm: FormStub,
  ElFormItem: { template: '<div><slot /></div>' },
  ElIcon: { template: '<span><slot /></span>' },
  ElInput: { inheritAttrs: false, template: '<input />' }
}

describe('LoginView', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    mocks.login.mockResolvedValue(undefined)
  })

  it('presents the API adaptation workflow without obsolete security operation entry points', () => {
    const page = mount(LoginView, { global: { stubs } })

    expect(page.text()).toContain('文档解析')
    expect(page.text()).toContain('API 管理')
    expect(page.text()).toContain('接口调试')
    expect(page.text()).toContain('自动化测试')
    expect(page.text()).toContain('Skill 生成')
    expect(page.text()).not.toContain('忘记密码')
    expect(page.text()).not.toContain('安全运营中心')
  })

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

  it('submits valid credentials, shows the pending state, and redirects after login', async () => {
    let resolveLogin
    mocks.login.mockImplementationOnce(() => new Promise(resolve => { resolveLogin = resolve }))
    const page = mount(LoginView, { global: { stubs } })

    await page.find('button').trigger('click')

    expect(mocks.login).toHaveBeenCalledWith({ username: 'admin', password: '' })
    expect(page.find('button').attributes('data-loading')).toBe('true')
    expect(mocks.replace).not.toHaveBeenCalled()

    resolveLogin()
    await flushPromises()

    expect(mocks.replace).toHaveBeenCalledWith('/dashboard')
    expect(page.find('button').attributes('data-loading')).toBe('false')
  })
})
