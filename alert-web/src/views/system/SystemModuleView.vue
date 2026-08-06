<template>
  <div>
    <PageHeader :kicker="page.kicker" :title="page.title" :description="page.description">
      <el-button v-if="module !== 'logs' && module !== 'maintenance'" class="premium-button" :loading="saving" @click="save">
        <el-icon><Check /></el-icon>保存配置
      </el-button>
    </PageHeader>

    <template v-if="module === 'network'">
      <section class="system-hero panel">
        <div class="hero-icon"><el-icon><Connection /></el-icon></div>
        <div><small>NETWORK CONTROL</small><strong>管理网络链路运行正常</strong><p>平台服务正在通过安全网关提供访问，修改配置后将在下次服务启动时生效。</p></div>
        <span class="health-label"><i></i>连接正常</span>
      </section>
      <section class="settings-grid">
        <div class="panel setting-card">
          <div class="card-heading"><span><el-icon><Monitor /></el-icon></span><div><strong>管理网络</strong><small>MANAGEMENT NETWORK</small></div></div>
          <el-form label-position="top">
            <el-form-item label="管理地址"><el-input v-model="network.address" placeholder="自动获取" /></el-form-item>
            <div class="form-grid"><el-form-item label="服务端口"><el-input-number v-model="network.port" :min="1" :max="65535" controls-position="right" /></el-form-item><el-form-item label="访问协议"><el-select v-model="network.protocol"><el-option label="HTTPS" value="HTTPS" /><el-option label="HTTP" value="HTTP" /></el-select></el-form-item></div>
          </el-form>
        </div>
        <div class="panel setting-card">
          <div class="card-heading"><span class="green"><el-icon><Clock /></el-icon></span><div><strong>时间与代理</strong><small>TIME & PROXY</small></div></div>
          <el-form label-position="top">
            <el-form-item label="NTP 时间服务器"><el-input v-model="network.ntp" /></el-form-item>
            <div class="switch-row"><div><strong>启用上游代理</strong><small>通过代理访问厂商告警接口</small></div><el-switch v-model="network.proxyEnabled" /></div>
          </el-form>
        </div>
      </section>
    </template>

    <template v-else-if="module === 'policy'">
      <section class="system-hero panel">
        <div class="hero-icon"><el-icon><Lock /></el-icon></div>
        <div><small>SECURITY POLICY</small><strong>平台安全基线已启用</strong><p>统一维护口令强度、会话安全和审计留存策略。</p></div>
        <span class="health-label"><i></i>基线合规</span>
      </section>
      <section class="panel policy-panel">
        <div class="policy-row"><div><strong>口令最小长度</strong><small>当前要求新口令不少于 {{ policy.passwordLength }} 位</small></div><el-select v-model="policy.passwordLength" style="width:150px"><el-option v-for="n in [8,10,12,16]" :key="n" :label="`${n} 位`" :value="n" /></el-select></div>
        <div class="policy-row"><div><strong>登录失败锁定</strong><small>连续失败达到阈值后暂时锁定账号</small></div><el-input-number v-model="policy.loginAttempts" :min="3" :max="10" controls-position="right" /></div>
        <div class="policy-row"><div><strong>会话超时时间</strong><small>无操作超过设定时间后自动退出</small></div><el-select v-model="policy.sessionTimeout" style="width:150px"><el-option label="30 分钟" :value="30" /><el-option label="60 分钟" :value="60" /><el-option label="120 分钟" :value="120" /></el-select></div>
        <div class="policy-row"><div><strong>强制复杂口令</strong><small>要求同时包含字母、数字和特殊字符</small></div><el-switch v-model="policy.strongPassword" /></div>
        <div class="policy-row"><div><strong>记录敏感操作</strong><small>新增、修改、删除与导出操作进入审计日志</small></div><el-switch v-model="policy.auditEnabled" /></div>
      </section>
    </template>

    <template v-else-if="module === 'maintenance'">
      <SystemMaintenancePanel :network="network" :policy="policy" @export-config="exportConfig" />
    </template>

    <template v-else>
      <section class="panel toolbar-panel">
        <el-input v-model="logKeyword" clearable placeholder="搜索操作人、模块或操作内容" style="width:320px"><template #prefix><el-icon><Search /></el-icon></template></el-input>
        <el-select v-model="logType" style="width:150px"><el-option label="全部类型" value="" /><el-option label="业务操作" value="OPERATION" /><el-option label="配置修改" value="CONFIG" /><el-option label="系统检测" value="CHECK" /></el-select>
        <span class="toolbar-spacer"></span><span class="health-label"><i></i>审计服务已启用</span>
      </section>
      <section class="panel table-panel">
        <el-table :data="filteredLogs">
          <el-table-column prop="time" label="操作时间" width="190" />
          <el-table-column prop="operator" label="操作人" width="130" />
          <el-table-column prop="module" label="功能模块" width="140" />
          <el-table-column prop="feature" label="功能名称" width="180" />
          <el-table-column prop="action" label="操作内容" min-width="240" />
          <el-table-column label="结果" width="100"><template #default><span class="result-ok"><i></i>成功</span></template></el-table-column>
          <el-table-column prop="ip" label="来源 IP" width="150" />
          <template #empty><LuxEmpty title="暂无操作记录" description="系统配置变更和维护操作将在这里留痕" /></template>
        </el-table>
      </section>
    </template>
  </div>
</template>

<script setup>
import { Check, Clock, Connection, Lock, Monitor, Search } from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus'
import { computed, onMounted, reactive, ref } from 'vue'
import { getSystemPolicy, updateSystemPolicy } from '../../api/system'
import LuxEmpty from '../../components/LuxEmpty.vue'
import PageHeader from '../../components/PageHeader.vue'
import SystemMaintenancePanel from '../../components/SystemMaintenancePanel.vue'
import { addOperationLog, getOperationLogs } from '../../utils/audit'

const props = defineProps({ module: { type: String, required: true } })
const pages = {
  network: { kicker: 'NETWORK & CONNECTIVITY', title: '网络维护', description: '维护平台管理网络、服务端口、时间同步与代理配置' },
  policy: { kicker: 'SECURITY BASELINE', title: '系统策略', description: '配置身份认证、会话安全与操作审计基线' },
  maintenance: { kicker: 'SYSTEM OPERATIONS', title: '系统维护', description: '查看平台运行状态并执行安全的日常维护操作' },
  logs: { kicker: 'AUDIT TRAIL', title: '操作日志', description: '检索平台关键操作记录，满足安全审计与行为追溯要求' }
}
const page = computed(() => pages[props.module])
const saving = ref(false)
const network = reactive({ address: '', port: 80, protocol: 'HTTP', ntp: 'ntp.aliyun.com', proxyEnabled: false })
const policy = reactive({ passwordLength: 12, loginAttempts: 5, sessionTimeout: 30, strongPassword: true, auditEnabled: true })
const logKeyword = ref('')
const logType = ref('')
const logs = ref(getOperationLogs().map(item => ({ feature: '未记录', ...item })))
const networkSnapshot = ref({})
const policySnapshot = ref({})
const filteredLogs = computed(() => logs.value.filter(item => {
  const matchKeyword = !logKeyword.value || Object.values(item).some(value => String(value).toLowerCase().includes(logKeyword.value.toLowerCase()))
  return matchKeyword && (!logType.value || item.type === logType.value)
}))
const restore = async () => {
  Object.assign(network, JSON.parse(localStorage.getItem('sec_network_config') || '{}'))
  Object.assign(policy, await getSystemPolicy())
  networkSnapshot.value = { ...network }
  policySnapshot.value = { ...policy }
}
const writeLog = (moduleName, feature, action, type) => {
  addOperationLog({ module: moduleName, feature, action, type })
  logs.value = getOperationLogs().map(item => ({ feature: '未记录', ...item }))
}
const save = async () => {
  saving.value = true
  const isNetwork = props.module === 'network'
  if (isNetwork) {
    localStorage.setItem('sec_network_config', JSON.stringify(network))
    logConfigChanges('网络维护', networkSnapshot.value, network, {
      address: ['管理地址', value => value || '自动获取'],
      port: ['服务端口'], protocol: ['访问协议'], ntp: ['NTP 时间服务器'],
      proxyEnabled: ['上游代理', value => value ? '启用' : '停用']
    })
    networkSnapshot.value = { ...network }
  } else {
    Object.assign(policy, await updateSystemPolicy(policy))
    logConfigChanges('系统策略', policySnapshot.value, policy, {
      passwordLength: ['口令最小长度', value => `${value} 位`],
      loginAttempts: ['登录失败锁定', value => `${value} 次`],
      sessionTimeout: ['会话超时时间', value => `${value} 分钟`],
      strongPassword: ['强制复杂口令', value => value ? '启用' : '停用'],
      auditEnabled: ['记录敏感操作', value => value ? '启用' : '停用']
    })
    policySnapshot.value = { ...policy }
  }
  await new Promise(resolve => setTimeout(resolve, 300))
  saving.value = false
  ElMessage.success('配置已保存')
}
const logConfigChanges = (moduleName, before, after, fields) => {
  let changed = false
  Object.entries(fields).forEach(([key, [feature, formatter = value => String(value)]]) => {
    if (before[key] === after[key]) return
    changed = true
    writeLog(moduleName, feature, `修改：${formatter(before[key])} → ${formatter(after[key])}`, 'CONFIG')
  })
  if (!changed) writeLog(moduleName, '配置保存', '保存配置（内容无变更）', 'CONFIG')
}
const exportConfig = () => {
  const content = JSON.stringify({ exportedAt: new Date().toISOString(), network, policy }, null, 2)
  const url = URL.createObjectURL(new Blob([content], { type: 'application/json' }))
  const link = document.createElement('a')
  link.href = url
  link.download = `aegis-platform-config-${Date.now()}.json`
  link.click()
  URL.revokeObjectURL(url)
  writeLog('系统维护', '配置导出', '导出平台前端配置备份', 'CONFIG')
}
onMounted(restore)
</script>

<style scoped lang="scss">
.system-hero{height:116px;display:flex;align-items:center;gap:17px;padding:0 24px;margin-bottom:16px;.hero-icon{width:56px;height:56px;display:grid;place-items:center;border:1px solid #deddf8;border-radius:15px;color:var(--primary);background:#f2f1ff;font-size:22px}>div:nth-child(2){display:flex;flex:1;flex-direction:column;gap:4px}small{color:var(--primary);font:7px Inter;letter-spacing:.14em}strong{color:#292c36;font-size:14px}p{margin:0;color:#9296a1;font-size:9px}}
.health-label{display:flex;align-items:center;gap:6px;color:#29956d;font-size:9px;i{width:6px;height:6px;border-radius:50%;background:#2eae7e;box-shadow:0 0 0 4px #e9f8f2}}
.settings-grid{display:grid;grid-template-columns:1fr 1fr;gap:16px}.setting-card{padding:22px}.card-heading{display:flex;align-items:center;gap:11px;margin-bottom:22px;>span{width:34px;height:34px;display:grid;place-items:center;border-radius:8px;color:var(--primary);background:#efefff;&.green{color:#279c70;background:#e9f8f2}}>div{display:flex;flex-direction:column;gap:3px}strong{color:#3e424d;font-size:11px}small{color:#a1a4ae;font:7px Inter;letter-spacing:.1em}}
.form-grid{display:grid;grid-template-columns:1fr 1fr;gap:14px}.el-input-number,.el-select{width:100%}.switch-row{display:flex;align-items:center;justify-content:space-between;padding:12px 0;border-top:1px solid #eeeef2;>div{display:flex;flex-direction:column;gap:4px}strong{color:#535763;font-size:10px}small{color:#9a9da7;font-size:8px}}
.policy-panel{padding:4px 22px}.policy-row{min-height:76px;display:flex;align-items:center;justify-content:space-between;border-bottom:1px solid #ececf1;&:last-child{border-bottom:0}>div{display:flex;flex-direction:column;gap:5px}strong{color:#40444f;font-size:11px}small{color:#969aa6;font-size:9px}}
.maintenance-shell{overflow:hidden}.maintenance-tabs{display:flex;align-items:stretch;padding:0 18px;border-bottom:1px solid #e9eaf0;background:#fbfbfd}.maintenance-tabs button{min-width:102px;height:62px;display:flex;align-items:center;justify-content:center;gap:7px;padding:0 16px;border:0;border-bottom:2px solid transparent;color:#747884;background:transparent;font-size:10px;cursor:pointer;transition:.2s}.maintenance-tabs button:hover{color:var(--primary);background:#f7f6ff}.maintenance-tabs button.active{border-bottom-color:var(--primary);color:var(--primary);background:#f4f3ff;font-weight:600}.maintenance-tabs .el-icon{font-size:14px}.maintenance-content{min-height:500px;padding:20px;background:#f8f9fc}.maintenance-section{margin-bottom:16px;border:1px solid #e7e8ee;border-radius:9px;background:#fff;box-shadow:0 2px 7px rgba(33,39,64,.03)}.maintenance-section>header{height:55px;display:flex;align-items:center;justify-content:space-between;padding:0 20px;border-bottom:1px solid #ececf1}.maintenance-section>header>div{display:flex;flex-direction:column;gap:3px}.maintenance-section header strong{color:#363a45;font-size:11px}.maintenance-section header small{color:#a1a4ad;font:7px Inter;letter-spacing:.12em}.section-status{display:flex;align-items:center;gap:6px;color:#29956d;font-size:8px}.section-status i{width:6px;height:6px;border-radius:50%;background:#2eae7e}.pending-label{padding:4px 8px;border-radius:10px;color:#b17b2d;background:#fff4df;font-size:8px}.time-overview{min-height:132px;display:flex;align-items:center;gap:16px;padding:22px}.time-visual{width:48px;height:48px;display:grid;place-items:center;border-radius:12px;color:var(--primary);background:#efefff;font-size:20px}.time-copy{display:flex;flex:1;flex-direction:column;gap:4px}.time-copy small{color:#999da8;font-size:8px}.time-copy strong{color:#292d38;font:18px monospace}.time-copy p{margin:0;color:#8f939e;font-size:9px}.time-copy p span{color:#c28a36}.config-summary{display:grid;grid-template-columns:1.3fr 1fr 1fr;padding:22px}.config-summary>div{display:flex;flex-direction:column;gap:6px;padding-right:18px;border-right:1px solid #ececf1}.config-summary>div+div{padding-left:18px}.config-summary>div:last-child{border-right:0}.config-summary small{color:#989ca7;font-size:8px}.config-summary strong{color:#383c47;font-size:10px}.config-summary strong.muted{color:#c28a36}.section-actions{display:flex;justify-content:flex-end;gap:8px;padding:14px 20px;border-top:1px dashed #e7e8ee}.module-intro{min-height:104px;display:flex;align-items:center;gap:15px;padding:20px 22px;margin-bottom:16px;border:1px solid #e4e3f5;border-radius:10px;background:linear-gradient(110deg,#fff 55%,#f4f3ff)}.module-intro>span{width:46px;height:46px;display:grid;place-items:center;border-radius:12px;color:var(--primary);background:#ecebff;font-size:20px}.module-intro>div{display:flex;flex:1;flex-direction:column;gap:3px}.module-intro small{color:var(--primary);font:7px Inter;letter-spacing:.13em}.module-intro strong{color:#343843;font-size:13px}.module-intro p{margin:0;color:#9296a1;font-size:9px}.module-intro em{padding:5px 9px;border-radius:12px;color:#29956d;background:#e9f8f2;font-size:8px;font-style:normal}.module-slots{display:grid;grid-template-columns:repeat(3,1fr);gap:14px}.module-slot{min-height:164px;display:flex;align-items:flex-start;flex-direction:column;padding:18px;border:1px solid #e7e8ee;border-radius:9px;background:#fff}.module-slot>span{color:#c3c5cf;font:8px monospace}.module-slot>div{display:flex;flex:1;flex-direction:column;gap:6px;padding-top:13px}.module-slot strong{color:#444853;font-size:11px}.module-slot small{color:#999da8;font-size:8px;line-height:1.7}.module-slot .el-button{align-self:flex-end}.maintenance-tool-strip{display:flex;align-items:center;justify-content:space-between;padding:18px 20px;margin-top:14px;border:1px solid #e5e4f5;border-radius:9px;background:#fff}.maintenance-tool-strip>div{display:flex;flex-direction:column;gap:4px}.maintenance-tool-strip strong{color:#444853;font-size:10px}.maintenance-tool-strip small{color:#999da8;font-size:8px}.toolbar-spacer{flex:1}.result-ok{display:flex;align-items:center;gap:6px;color:#279c70;font-size:9px}.result-ok i{width:6px;height:6px;border-radius:50%;background:currentColor}
@media(max-width:1300px){.maintenance-tabs{overflow-x:auto}.maintenance-tabs button{flex:0 0 auto}.module-slots{grid-template-columns:1fr 1fr}}
</style>
