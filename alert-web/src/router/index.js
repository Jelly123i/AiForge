import { createRouter, createWebHistory } from 'vue-router'

const routes = [
  { path: '/login', component: () => import('../views/LoginView.vue'), meta: { public: true } },
  {
    path: '/',
    component: () => import('../views/layout/PlatformLayout.vue'),
    redirect: '/dashboard',
    children: [
      { path: 'dashboard', component: () => import('../views/dashboard/DashboardView.vue'), meta: { title: '平台运行总览' } },
      { path: 'debug', component: () => import('../views/alert/AlertListView.vue'), meta: { title: '接口调试' } },
      { path: 'automation', component: () => import('../views/automation/AutomationTestView.vue'), meta: { title: '自动化测试' } },
      { path: 'skills', component: () => import('../views/apimgr/SkillView.vue'), meta: { title: 'Skill 管理' } },
      { path: 'alerts', redirect: '/debug' },
      { path: 'resources/applications', component: () => import('../views/resource/ApplicationView.vue'), meta: { title: '应用资源' } },
      { path: 'apis', component: () => import('../views/apimgr/ApiListView.vue'), meta: { title: 'API 管理' } },
      { path: 'resources/accounts', component: () => import('../views/resource/ResourceModuleView.vue'), props: { module: 'accounts' }, meta: { title: '资源账号' } },
      { path: 'resources/files', component: () => import('../views/resource/ResourceModuleView.vue'), props: { module: 'files' }, meta: { title: '文件资源' } },
      { path: 'users', redirect: '/system/users' },
      { path: 'system', redirect: '/system/users' },
      { path: 'system/users', component: () => import('../views/system/UserView.vue'), meta: { title: '用户管理', role: 'ADMIN' } },
      { path: 'system/network', component: () => import('../views/system/SystemModuleView.vue'), props: { module: 'network' }, meta: { title: '网络维护', role: 'ADMIN' } },
      { path: 'system/policy', component: () => import('../views/system/SystemModuleView.vue'), props: { module: 'policy' }, meta: { title: '系统策略', role: 'ADMIN' } },
      { path: 'system/maintenance', component: () => import('../views/system/SystemModuleView.vue'), props: { module: 'maintenance' }, meta: { title: '系统维护', role: 'ADMIN' } },
      { path: 'system/logs', component: () => import('../views/system/SystemModuleView.vue'), props: { module: 'logs' }, meta: { title: '操作日志', role: 'ADMIN' } }
    ]
  },
  { path: '/:pathMatch(.*)*', redirect: '/' }
]

const router = createRouter({ history: createWebHistory(), routes })
router.beforeEach(to => {
  if (!to.meta.public && !localStorage.getItem('sec_token')) return '/login'
  if (to.path === '/login' && localStorage.getItem('sec_token')) return '/'
  if (to.meta.role) {
    try {
      const roles = JSON.parse(localStorage.getItem('sec_user') || 'null')?.roles || []
      if (!roles.includes(to.meta.role)) return '/dashboard'
    } catch {
      return '/dashboard'
    }
  }
  document.title = `${to.meta.title || '登录'} · AiForge 安擎能力锻造平台`
})

export default router
