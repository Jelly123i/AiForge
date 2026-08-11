<template>
  <div class="shell">
    <aside class="sidebar">
      <el-menu router :default-active="$route.path" :default-openeds="['resources', 'system']">
        <el-menu-item index="/dashboard"><el-icon><DataAnalysis /></el-icon><span>总览</span></el-menu-item>
        <el-menu-item index="/debug"><el-icon><Connection /></el-icon><span>接口调试</span></el-menu-item>
        <el-menu-item index="/automation"><el-icon><VideoPlay /></el-icon><span>自动化测试</span></el-menu-item>
        <el-menu-item index="/skills"><el-icon><Document /></el-icon><span>Skill 管理</span></el-menu-item>
        <el-sub-menu index="resources">
          <template #title><el-icon><Coin /></el-icon><span>资源</span></template>
          <el-menu-item index="/resources/applications">应用</el-menu-item>
          <el-menu-item index="/apis">接口</el-menu-item>
          <el-menu-item index="/resources/accounts">账号</el-menu-item>
          <el-menu-item index="/resources/files">文件</el-menu-item>
        </el-sub-menu>
        <el-sub-menu v-if="isAdmin" index="system">
          <template #title><el-icon><Setting /></el-icon><span>系统管理</span></template>
          <el-menu-item index="/system/users">用户管理</el-menu-item>
          <el-menu-item index="/system/network">网络维护</el-menu-item>
          <el-menu-item index="/system/policy">系统策略</el-menu-item>
          <el-menu-item index="/system/maintenance">系统维护</el-menu-item>
          <el-menu-item index="/system/logs">操作日志</el-menu-item>
        </el-sub-menu>
      </el-menu>
      <div class="sidebar-bottom">
        <button class="side-action" :class="{ unhealthy: !healthHealthy }" aria-label="平台状态" @click="openHealthDialog">
          <span class="health-dot"></span><el-icon><Monitor /></el-icon>
        </button>
      </div>
    </aside>

    <section class="main-shell">
      <header>
        <div class="platform-name">
          <strong>安擎API管控平台</strong>
          <span>AEGIS API CONTROL PLATFORM</span>
        </div>
        <div class="header-actions">
          <el-dropdown placement="bottom-end" trigger="click" @command="handleCommand">
            <button class="account" aria-label="账号菜单">
              <span class="account-avatar">{{ initials }}</span>
              <span class="account-copy">
                <strong>{{ auth.user?.realName || '系统管理员' }}</strong>
                <small>{{ now }}</small>
              </span>
              <el-icon class="account-arrow"><ArrowDown /></el-icon>
            </button>
            <template #dropdown>
              <el-dropdown-menu>
                <el-dropdown-item command="password"><el-icon><Lock /></el-icon>修改密码</el-dropdown-item>
                <el-dropdown-item command="version"><el-icon><InfoFilled /></el-icon>系统版本</el-dropdown-item>
                <el-dropdown-item divided command="logout"><el-icon><SwitchButton /></el-icon>退出登录</el-dropdown-item>
              </el-dropdown-menu>
            </template>
          </el-dropdown>
        </div>
      </header>
      <main>
        <router-view v-slot="{ Component }">
          <transition name="page" mode="out-in"><component :is="Component" /></transition>
        </router-view>
      </main>
    </section>

    <el-dialog v-model="passwordDialog" title="修改管理员密码" width="460px" append-to-body>
      <div class="dialog-intro">
        <span><el-icon><Lock /></el-icon></span>
        <div><strong>更新登录凭证</strong><small>{{ passwordRequirement }}</small></div>
      </div>
      <el-form label-position="top">
        <el-form-item label="当前密码" required>
          <el-input v-model="passwordForm.oldPassword" type="password" show-password autocomplete="current-password" placeholder="请输入当前登录密码" />
        </el-form-item>
        <el-form-item label="新密码" required>
          <el-input v-model="passwordForm.newPassword" type="password" show-password autocomplete="new-password" :placeholder="`请输入至少 ${passwordPolicy.passwordLength} 位新密码`" />
        </el-form-item>
        <el-form-item label="确认新密码" required>
          <el-input v-model="passwordForm.confirmPassword" type="password" show-password autocomplete="new-password" placeholder="请再次输入新密码" @keyup.enter="submitPassword" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="passwordDialog=false">取消</el-button>
        <el-button type="primary" :loading="passwordSaving" @click="submitPassword">确认修改</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="versionDialog" title="系统版本" width="440px" append-to-body>
      <div class="version-card">
        <div class="version-mark">A</div>
        <div class="version-copy"><strong>安擎API管控平台</strong><span>AEGIS API CONTROL PLATFORM</span></div>
        <em>V1.0.0</em>
      </div>
      <div class="version-list">
        <div><span>系统版本</span><strong>V1.0.0</strong></div>
        <div><span>前端框架</span><strong>Vue 3 · Element Plus</strong></div>
        <div><span>后端平台</span><strong>Spring Boot 3.2 · JDK 21</strong></div>
        <div><span>发布类型</span><strong>Enterprise MVP</strong></div>
      </div>
      <template #footer><el-button type="primary" @click="versionDialog=false">知道了</el-button></template>
    </el-dialog>

    <el-dialog v-model="healthDialog" title="系统运行状态" width="520px" append-to-body>
      <div class="health-summary" :class="{ danger: !healthHealthy }">
        <span class="health-orbit"><i></i><el-icon><Monitor /></el-icon></span>
        <div>
          <small>PLATFORM HEALTH</small>
          <strong>{{ healthHealthy ? '所有核心服务运行正常' : '检测到服务异常' }}</strong>
          <p>{{ healthHealthy ? '平台当前可正常提供安全告警与 API 管控服务' : systemHealth.error || '请检查后端服务与网络连接' }}</p>
        </div>
        <em>{{ healthHealthy ? '健康' : '异常' }}</em>
      </div>
      <div class="health-services">
        <div>
          <span class="service-icon purple"><el-icon><Monitor /></el-icon></span>
          <p><strong>前端服务</strong><small>Web Console</small></p>
          <em class="service-up"><i></i>正常</em>
        </div>
        <div>
          <span class="service-icon green"><el-icon><Connection /></el-icon></span>
          <p><strong>平台后端</strong><small>Core Service</small></p>
          <em :class="healthHealthy ? 'service-up' : 'service-down'"><i></i>{{ healthHealthy ? '正常' : '异常' }}</em>
        </div>
        <div>
          <span class="service-icon amber"><el-icon><DataAnalysis /></el-icon></span>
          <p><strong>API 网关</strong><small>Gateway Route</small></p>
          <em :class="healthHealthy ? 'service-up' : 'service-down'"><i></i>{{ healthHealthy ? '正常' : '异常' }}</em>
        </div>
      </div>
      <div class="health-meta">
        <div><span>健康接口</span><strong>/api/v1/health</strong></div>
        <div><span>响应耗时</span><strong>{{ systemHealth.cost }} ms</strong></div>
        <div><span>最后检测</span><strong>{{ systemHealth.checkedAt || '尚未检测' }}</strong></div>
      </div>
      <template #footer>
        <el-button @click="healthDialog=false">关闭</el-button>
        <el-button type="primary" :loading="healthLoading" @click="checkHealth"><el-icon><Refresh /></el-icon>重新检测</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { ArrowDown, Coin, Connection, DataAnalysis, Document, InfoFilled, Lock, Monitor, Refresh, Setting, SwitchButton, VideoPlay } from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus'
import { computed, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { getSystemHealth, getSystemPolicy, updatePassword } from '../../api/system'
import { useAuthStore } from '../../store/auth'
import { addOperationLog } from '../../utils/audit'

const auth = useAuthStore()
const router = useRouter()
const formatNow = () => new Date().toLocaleString('zh-CN', {
  hour12: false, month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit'
}).replace(/\//g, '.')
const now = ref(formatNow())
const passwordDialog = ref(false)
const versionDialog = ref(false)
const healthDialog = ref(false)
const healthLoading = ref(false)
const systemHealth = reactive({ status: 'UNKNOWN', cost: 0, checkedAt: '', error: '' })
const passwordSaving = ref(false)
const passwordForm = reactive({ oldPassword: '', newPassword: '', confirmPassword: '' })
const passwordPolicy = reactive({ passwordLength: 12, strongPassword: true })
const timer = setInterval(() => { now.value = formatNow() }, 30000)
onBeforeUnmount(() => clearInterval(timer))
const initials = computed(() => (auth.user?.realName || '管').slice(0, 1))
const isAdmin = computed(() => Array.isArray(auth.user?.roles) && auth.user.roles.includes('ADMIN'))
const healthHealthy = computed(() => systemHealth.status === 'UP')
const passwordRequirement = computed(() => passwordPolicy.strongPassword
  ? `新密码至少 ${passwordPolicy.passwordLength} 位，且包含字母、数字和特殊字符`
  : `新密码至少 ${passwordPolicy.passwordLength} 位`)
const checkHealth = async () => {
  healthLoading.value = true
  const started = Date.now()
  try {
    const result = await getSystemHealth()
    systemHealth.status = result.status || 'DOWN'
    systemHealth.error = ''
  } catch (error) {
    systemHealth.status = 'DOWN'
    systemHealth.error = error.message || '健康检查请求失败'
  } finally {
    systemHealth.cost = Date.now() - started
    systemHealth.checkedAt = new Date().toLocaleString('zh-CN', { hour12: false })
    healthLoading.value = false
  }
}
const openHealthDialog = () => {
  healthDialog.value = true
  checkHealth()
}
const openPasswordDialog = () => {
  Object.assign(passwordForm, { oldPassword: '', newPassword: '', confirmPassword: '' })
  passwordDialog.value = true
}
const submitPassword = async () => {
  if (!passwordForm.oldPassword || !passwordForm.newPassword || !passwordForm.confirmPassword) {
    ElMessage.warning('请完整填写密码信息')
    return
  }
  if (passwordForm.newPassword.length < passwordPolicy.passwordLength) {
    ElMessage.warning(`新密码长度不能少于 ${passwordPolicy.passwordLength} 位`)
    return
  }
  if (passwordPolicy.strongPassword && (!/[A-Za-z]/.test(passwordForm.newPassword) || !/\d/.test(passwordForm.newPassword) || !/[^A-Za-z0-9]/.test(passwordForm.newPassword))) {
    ElMessage.warning('新密码必须同时包含字母、数字和特殊字符')
    return
  }
  if (passwordForm.newPassword !== passwordForm.confirmPassword) {
    ElMessage.warning('两次输入的新密码不一致')
    return
  }
  passwordSaving.value = true
  try {
    await updatePassword({
      oldPassword: passwordForm.oldPassword,
      newPassword: passwordForm.newPassword
    })
    addOperationLog({ module: '账户安全', feature: '修改密码', action: `用户 ${auth.user?.username || 'admin'} 修改登录密码` })
    ElMessage.success('密码修改成功，请使用新密码重新登录')
    passwordDialog.value = false
    auth.logout()
    await router.replace('/login')
  } finally {
    passwordSaving.value = false
  }
}
const handleCommand = command => {
  if (command === 'password') {
    openPasswordDialog()
  } else if (command === 'version') {
    versionDialog.value = true
  } else if (command === 'logout') {
    auth.logout()
    router.replace('/login')
  }
}
onMounted(async () => {
  await Promise.all([
    checkHealth(),
    getSystemPolicy().then(result => Object.assign(passwordPolicy, result))
  ])
})
</script>

<style scoped lang="scss">
.shell { min-height: 100vh; display: grid; grid-template-columns: 202px 1fr; }
.sidebar {
  position: fixed;
  inset: 76px auto 0 0;
  width: 202px;
  display: flex;
  flex-direction: column;
  border-right: 1px solid var(--line);
  background: #fff;
  z-index: 20;
}
.el-menu {
  flex: 1;
  border: 0;
  padding: 12px 0;
  background: transparent;
}
.el-menu-item {
  height: 48px;
  margin: 2px 0;
  padding: 0 22px !important;
  display: flex;
  align-items: center;
  gap: 12px;
  color: #242733;
  font-size: 11px;
  line-height: 1;
  .el-icon { margin: 0; font-size: 17px; }
  &:hover { color: var(--primary); background: #fafaff; }
  &.is-active { color: var(--primary); background: #eef1ff; box-shadow: inset 3px 0 0 var(--primary); }
}
.el-sub-menu {
  :deep(.el-sub-menu__title) {
    height: 48px;
    padding: 0 22px !important;
    gap: 12px;
    color: #242733;
    font-size: 11px;
    .el-icon { margin: 0; font-size: 17px; }
    &:hover { color: var(--primary); background: #fafaff; }
  }
  :deep(.el-menu-item) {
    min-width: 0;
    height: 44px;
    padding-left: 54px !important;
    color: #545866;
    font-size: 10px;
    &.is-active { color:var(--primary); background:#eef1ff; }
  }
}
.sidebar-bottom { display: grid; gap: 11px; place-items: center; padding: 16px 0; }
.side-action {
  width: 36px; height: 36px; position: relative; display: grid; place-items: center;
  border: 1px solid var(--line); border-radius: 10px; color: #666b76; background: #fff; cursor: pointer;
}
.side-action:hover { color: var(--primary); border-color: #d8d6f7; }
.health-dot { position: absolute; top: 5px; right: 5px; width: 6px; height: 6px; border: 1px solid #fff; border-radius: 50%; background: #38b887; }
.side-action.unhealthy { color:#c75561;border-color:#f1d9dd;background:#fff9fa; }
.side-action.unhealthy .health-dot { background:#dc5b68; }
.main-shell { grid-column: 2; min-width: 0; padding-top: 76px; }
header {
  height: 76px;
  position: fixed;
  inset: 0 0 auto 0;
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 0 30px;
  border-bottom: 1px solid var(--line);
  background: rgba(255,255,255,.94);
  backdrop-filter: blur(16px);
  z-index: 25;
}
.platform-name { display:flex;align-items:baseline;gap:12px;white-space:nowrap;strong{color:#1e202a;font-size:15px;font-weight:650;letter-spacing:-.01em}span{color:#a0a3ad;font:7px Inter;letter-spacing:.12em} }
.header-actions { display:flex;align-items:center;justify-content:flex-end;gap:10px; }
.account {
  height:48px;display:flex;align-items:center;gap:9px;padding:0 10px;border:1px solid transparent;
  border-radius:9px;background:transparent;cursor:pointer;transition:all .2s ease;
  &:hover { border-color:#e4e4eb;background:#fafafd; }
}
.account-avatar { width:30px;height:30px;display:grid;place-items:center;border-radius:8px;color:#fff;background:linear-gradient(145deg,#7872f2,#4d46d6);font-size:11px;font-weight:700; }
.account-copy { display:flex;flex-direction:column;align-items:flex-start;gap:2px;strong{color:#343741;font-size:10px;font-weight:600}small{color:#9a9da7;font-size:8px} }
.account-arrow { color:#a1a4ad;font-size:11px;transition:transform .2s ease; }
.account:hover .account-arrow { transform:translateY(1px);color:var(--primary); }
.dialog-intro { display:flex;align-items:center;gap:12px;margin:-4px 0 24px;padding:14px;border:1px solid #e8e7f5;border-radius:9px;background:#fafaff;>span{width:34px;height:34px;display:grid;place-items:center;border-radius:8px;color:var(--primary);background:var(--primary-soft)}div{display:flex;flex-direction:column;gap:4px}strong{color:#353844;font-size:12px}small{color:#9296a1;font-size:9px} }
.version-card { display:flex;align-items:center;gap:12px;padding:16px;border:1px solid #e5e4f5;border-radius:10px;background:#fafaff; }
.version-mark { width:42px;height:42px;display:grid;place-items:center;border-radius:11px;color:#fff;background:linear-gradient(145deg,#7872f2,#4d46d6);font-size:18px;font-weight:800;font-style:italic;box-shadow:0 8px 18px rgba(91,85,231,.16); }
.version-copy { display:flex;flex:1;flex-direction:column;gap:4px;strong{color:#262934;font-size:13px}span{color:#9a9da7;font:7px Inter;letter-spacing:.1em} }
.version-card em { padding:4px 7px;border:1px solid #dedcf9;border-radius:5px;color:var(--primary);background:#f1f0ff;font:8px Inter;font-style:normal; }
.version-list { margin-top:16px;border-top:1px solid #eeeef2;>div{display:flex;align-items:center;justify-content:space-between;padding:12px 2px;border-bottom:1px solid #eeeef2}span{color:#8b8f9a;font-size:10px}strong{color:#4d515e;font-size:10px;font-weight:550} }
.health-summary { display:flex;align-items:center;gap:14px;padding:17px;border:1px solid #dcefe7;border-radius:11px;background:#f8fdfa;.health-orbit{width:46px;height:46px;position:relative;display:grid;place-items:center;border-radius:50%;color:#279c70;background:#e6f7ef;i{position:absolute;inset:5px;border:1px dashed #83cfb1;border-radius:50%}}div{display:flex;flex:1;flex-direction:column;gap:4px}small{color:#279c70;font:7px Inter;letter-spacing:.14em}strong{color:#29322f;font-size:13px}p{margin:0;color:#7d8c86;font-size:9px}em{padding:4px 9px;border-radius:11px;color:#218d64;background:#e1f4ea;font-size:9px;font-style:normal}&.danger{border-color:#f0d9dd;background:#fff9fa;.health-orbit{color:#c95763;background:#fdebed}.health-orbit i{border-color:#e6a6ad}small{color:#c95763}em{color:#bd4c58;background:#fde7e9}} }
.health-services { display:grid;grid-template-columns:repeat(3,1fr);gap:10px;margin-top:14px;>div{display:flex;align-items:center;gap:9px;padding:13px;border:1px solid #e9e9ef;border-radius:9px;background:#fff}p{display:flex;flex:1;flex-direction:column;gap:3px;margin:0}p strong{color:#4a4e5a;font-size:10px}p small{color:#a0a3ad;font:7px Inter}.service-icon{width:29px;height:29px;display:grid;place-items:center;border-radius:7px;&.purple{color:#5b55e7;background:#efefff}&.green{color:#279c70;background:#eaf8f2}&.amber{color:#c98725;background:#fff5e5}}em{display:flex;align-items:center;gap:4px;font-size:8px;font-style:normal}em i{width:5px;height:5px;border-radius:50%;background:currentColor}.service-up{color:#26966b}.service-down{color:#cb5561} }
.health-meta { margin-top:14px;padding:3px 14px;border:1px solid #ebebf0;border-radius:9px;background:#fafafd;>div{display:flex;align-items:center;justify-content:space-between;padding:10px 0;border-bottom:1px solid #ececf1;&:last-child{border-bottom:0}}span{color:#9699a4;font-size:9px}strong{color:#5b5f6b;font:9px monospace;font-weight:500} }
main { padding: 32px 36px 46px; }
</style>
