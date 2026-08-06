<template>
  <section class="panel maintenance-shell">
    <nav class="maintenance-tabs">
      <button v-for="tab in tabs" :key="tab.key" :class="{ active: activeTab === tab.key }" :disabled="upgradeRunning && activeTab === 'upgrade' && tab.key !== 'upgrade'" @click="activeTab = tab.key">
        <el-icon><component :is="tab.icon" /></el-icon><span>{{ tab.label }}</span>
      </button>
    </nav>

    <div class="maintenance-content">
      <template v-if="activeTab === 'time'">
        <MaintenanceSection title="设备时间" subtitle="DEVICE TIME">
          <template #status><StatusTag :ok="statusOnline" :text="statusOnline ? '设备在线' : '连接异常'" /></template>
          <div class="time-overview">
            <span class="feature-icon"><el-icon><Clock /></el-icon></span>
            <div><small>设备当前时间</small><strong>{{ deviceTime }}</strong><p>时区：{{ status.timezone || 'Asia/Shanghai' }}　浏览器时间：{{ browserTime }}</p></div>
            <el-button :loading="loading" @click="refreshStatus(false)">刷新时间</el-button>
          </div>
        </MaintenanceSection>
        <MaintenanceSection title="时间同步配置" subtitle="TIME SYNCHRONIZATION">
          <template #status><span class="pending">平台配置</span></template>
          <div class="summary-grid">
            <div><small>同步服务器</small><el-input v-model="settings.ntpServer" /></div>
            <div><small>自动同步</small><el-switch v-model="settings.autoTimeSync" /></div>
            <div><small>最近同步时间</small><strong>暂无记录</strong></div>
          </div>
          <div class="section-actions"><el-button type="primary" :loading="actionLoading" @click="saveSettings('时间同步配置')">保存配置</el-button><el-button @click="confirmTimeSync">立即同步</el-button></div>
        </MaintenanceSection>
      </template>

      <template v-else-if="activeTab === 'resource'">
        <div class="resource-toolbar">
          <el-select v-model="resourceRange" style="width:130px"><el-option label="实时" value="realtime" /></el-select>
          <span>数据每 5 秒自动刷新，最近更新：{{ lastUpdated || '获取中' }}</span>
          <el-button :loading="loading" circle @click="refreshStatus(false)"><el-icon><Refresh /></el-icon></el-button>
        </div>
        <div class="resource-grid">
          <article v-for="card in metricCards" :key="card.title" class="resource-card">
            <header><div><strong>{{ card.title }}</strong><small>{{ card.value }}</small></div><span>{{ card.unit }}</span></header>
            <EChart :option="card.option" />
          </article>
        </div>
      </template>

      <template v-else-if="activeTab === 'upgrade'">
        <SoftwareUpgradePanel :status="status" @refresh-status="refreshStatus(false)" @running-change="upgradeRunning=$event" />
      </template>

      <template v-else-if="activeTab === 'debug'">
        <MaintenanceSection title="日志打包下载" subtitle="LOG PACKAGE">
          <div class="inline-form"><label>日志类型</label><el-select v-model="debug.logType"><el-option label="全部日志" value="all" /><el-option label="应用日志" value="app" /><el-option label="审计日志" value="audit" /></el-select><el-button type="primary" :loading="actionLoading" @click="downloadLogs">下载</el-button></div>
        </MaintenanceSection>
        <MaintenanceSection title="连通性检测" subtitle="CONNECTIVITY TEST">
          <div class="inline-form"><label>操作类型</label><el-select v-model="debug.type"><el-option label="Ping" value="ping" /><el-option label="端口检测" value="port" /><el-option label="路由跟踪" value="traceroute" /></el-select><label>目标地址</label><el-input v-model="debug.target" placeholder="请输入 IP 或域名" /><el-input-number v-if="debug.type==='port'" v-model="debug.port" :min="1" :max="65535" /><el-button type="primary" :loading="actionLoading" @click="executeDiagnostic">查看输出结果</el-button></div>
          <pre v-if="diagnosticOutput" class="diagnostic-output">{{ diagnosticOutput }}</pre>
        </MaintenanceSection>
        <MaintenanceSection title="Tcpdump 抓包管理" subtitle="PACKET CAPTURE">
          <div class="table-actions"><el-button type="primary" @click="confirmStartCapture">新增抓包任务</el-button><el-button :disabled="!captureRunning" @click="stopCapture">停止当前任务</el-button></div>
          <el-table :data="captures"><el-table-column prop="createdAt" label="抓包开始时间" width="190" /><el-table-column prop="name" label="文件名称" min-width="220" /><el-table-column prop="md5" label="MD5" min-width="230" show-overflow-tooltip /><el-table-column label="文件大小" width="110"><template #default="{row}">{{ formatBytes(row.size) }}</template></el-table-column><el-table-column prop="status" label="状态" width="100" /><el-table-column label="限制" width="150"><template #default="{row}">{{ row.maxDurationSeconds }} 秒 / {{ formatBytes(row.maxSizeBytes) }}</template></el-table-column><el-table-column label="操作" width="90"><template #default="{row}"><el-button link type="primary" @click="downloadCapture(row)">下载</el-button></template></el-table-column></el-table>
          <el-empty v-if="!captures.length" description="暂无抓包任务" :image-size="55" />
        </MaintenanceSection>
      </template>

      <template v-else-if="activeTab === 'cleanup'">
        <MaintenanceSection title="自动清理" subtitle="AUTOMATIC CLEANUP">
          <div class="cleanup-settings"><label>在线数据空间阈值 <el-input-number v-model="settings.onlineDataThreshold" :min="10" :max="95" /> %</label><label>在线日志留存天数 <el-input-number v-model="settings.logRetentionDays" :min="1" :max="3650" /> 天</label><label>备份数据空间阈值 <el-input-number v-model="settings.backupDataThreshold" :min="5" :max="90" /> %</label><label>所有数据空间阈值 <el-input-number v-model="settings.totalDataThreshold" :min="20" :max="99" /> %</label></div>
          <div class="section-actions"><el-button type="primary" :loading="actionLoading" @click="saveSettings('自动清理策略')">保存策略</el-button></div>
        </MaintenanceSection>
        <MaintenanceSection title="空间分析" subtitle="SPACE ANALYSIS">
          <div class="summary-grid"><div><small>告警数据</small><strong>{{ cleanupAnalysis.alertCount || 0 }} 条</strong></div><div><small>接口调用日志</small><strong>{{ cleanupAnalysis.apiCallLogCount || 0 }} 条</strong></div><div><small>日志与备份占用</small><strong>{{ formatBytes((cleanupAnalysis.logBytes||0)+(cleanupAnalysis.backupBytes||0)) }}</strong></div></div>
        </MaintenanceSection>
        <MaintenanceSection title="手动清理" subtitle="MANUAL CLEANUP">
          <el-alert title="业务数据包括审计日志、告警日志、会话日志和报表数据。执行清理后不可恢复。" type="error" :closable="false" show-icon />
          <div class="section-actions"><el-button type="danger" @click="confirmCleanup">清理过期业务数据</el-button></div>
        </MaintenanceSection>
      </template>

      <template v-else-if="activeTab === 'dataBackup'">
        <el-alert :title="`备份策略：备份 ${settings.backupDaysAgo} 天前数据，执行时间 ${settings.backupTime}，压缩等级 ${settings.compressionLevel}`" type="success" :closable="false" />
        <MaintenanceSection title="备份服务器配置" subtitle="BACKUP SERVER">
          <div class="summary-grid"><div><small>状态</small><el-switch v-model="settings.backupEnabled" /></div><div><small>协议</small><el-select v-model="settings.backupProtocol"><el-option label="FTP" value="FTP" /><el-option label="SFTP" value="SFTP" /></el-select></div><div><small>服务器地址</small><el-input v-model="settings.backupServer" placeholder="未配置" /></div></div>
          <div class="section-actions"><el-button type="primary" :loading="actionLoading" @click="saveSettings('备份服务器配置')">保存配置</el-button></div>
        </MaintenanceSection>
        <MaintenanceSection title="备份数据" subtitle="DATA BACKUPS">
          <div class="table-actions"><el-button type="primary" :loading="actionLoading" @click="backupData">备份</el-button><el-select v-model="backupFilter" placeholder="状态" clearable><el-option label="已完成" value="done" /></el-select></div>
          <el-table :data="dataBackups"><el-table-column type="selection" width="48" /><el-table-column prop="createdAt" label="日期" /><el-table-column label="数据状态"><template #default>已备份</template></el-table-column><el-table-column label="进度"><template #default>已结束</template></el-table-column><el-table-column label="空间占用"><template #default="{row}">{{ formatBytes(row.size) }}</template></el-table-column><el-table-column prop="status" label="处理结果" /><el-table-column label="操作"><template #default="{row}"><el-button link type="primary" @click="downloadBackup(row,'data-backups')">下载</el-button><el-button link @click="confirmDataRestore(row)">恢复</el-button></template></el-table-column></el-table>
          <el-empty v-if="!dataBackups.length" description="暂无备份数据" :image-size="55" />
        </MaintenanceSection>
      </template>

      <template v-else-if="activeTab === 'configBackup'">
        <el-alert title="自动备份：未启用。配置自动备份后可按计划保留系统配置快照。" type="success" :closable="false" />
        <div class="table-actions standalone"><el-button type="primary" :loading="actionLoading" @click="exportBackup">备份</el-button><el-upload action="#" :http-request="handleConfigUpload" :show-file-list="false" accept=".json"><el-button>上传恢复</el-button></el-upload></div>
        <section class="config-table">
          <el-table :data="configBackups"><el-table-column type="selection" width="48" /><el-table-column prop="displayName" label="文件名称" min-width="300" /><el-table-column prop="createdAt" label="完成时间" width="190" /><el-table-column label="文件大小" width="120"><template #default="{row}">{{ formatBytes(row.size) }}</template></el-table-column><el-table-column prop="status" label="状态" width="120" /><el-table-column label="操作" width="180"><template #default="{row}"><el-button link type="primary" @click="downloadBackup(row,'config-backups')">下载</el-button><el-button link @click="confirmConfigRestore(row)">恢复</el-button></template></el-table-column></el-table>
          <el-empty v-if="!configBackups.length" description="暂无配置备份" :image-size="65" />
        </section>
      </template>

      <template v-else-if="activeTab === 'integration'">
        <MaintenanceSection title="AI 产品对接能力" subtitle="AI PRODUCT INTEGRATION">
          <template #status><StatusTag :ok="aiConfig.enabled && aiConfig.configured" :text="aiConfig.enabled && aiConfig.configured ? 'AI 已启用' : 'AI 未启用'" /></template>
          <div class="ai-config-grid">
            <label>启用 AI 解读<el-switch v-model="aiConfig.enabled" /></label>
            <label>服务协议<el-select v-model="aiConfig.provider"><el-option label="OpenAI 兼容协议" value="OPENAI_COMPATIBLE" /></el-select></label>
            <label class="wide">服务地址<el-input v-model="aiConfig.baseUrl" placeholder="例如 https://ai.example.com/v1" /></label>
            <label>模型名称<el-input v-model="aiConfig.model" placeholder="由 AI 服务提供方确定" /></label>
            <label>API Key<el-input v-model="aiConfig.apiKey" type="password" show-password placeholder="保存后加密存储" /></label>
            <label>请求超时<el-input-number v-model="aiConfig.timeoutSeconds" :min="10" :max="300" /> 秒</label>
            <label>最大输入字符<el-input-number v-model="aiConfig.maxInputChars" :min="5000" :max="200000" :step="5000" /></label>
            <label>解析温度<el-input-number v-model="aiConfig.temperature" :min="0" :max="1" :step="0.1" /></label>
          </div>
          <div class="section-actions"><el-button :loading="aiTesting" @click="testAiConnection">测试连接</el-button><el-button type="primary" :loading="actionLoading" @click="saveAiConfig">保存配置</el-button></div>
        </MaintenanceSection>
        <MaintenanceSection title="应用接口文档处理流程" subtitle="DOCUMENT PIPELINE">
          <div class="pipeline">
            <div><b>01</b><strong>注册应用</strong><small>填写应用、厂商、产品类型和 API 基础地址</small></div>
            <i>→</i><div><b>02</b><strong>上传文档</strong><small>支持 JSON、OpenAPI、Word、PDF 和 HTML</small></div>
            <i>→</i><div><b>03</b><strong>AI 解读</strong><small>转换为平台标准接口、鉴权和字段映射结构</small></div>
            <i>→</i><div><b>04</b><strong>预览导入</strong><small>管理员核对后批量关联到所属应用</small></div>
          </div>
          <el-alert title="AI 不可用或未启用时，系统自动使用本地规则解析器，不会阻断标准 JSON/OpenAPI 文档导入。" type="info" :closable="false" show-icon />
        </MaintenanceSection>
      </template>

      <template v-else>
        <MaintenanceSection title="关机与重启" subtitle="POWER CONTROL">
          <div class="device-info"><span>设备运行时间：<b>{{ formatUptime(status.uptimeSeconds) }}</b></span><el-button type="danger" @click="confirmPower('poweroff')">关机</el-button><el-button type="primary" @click="confirmPower('reboot')">重启</el-button></div>
        </MaintenanceSection>
        <MaintenanceSection title="恢复出厂设置" subtitle="FACTORY RESET">
          <el-alert title="恢复出厂设置将删除系统所有业务数据并恢复默认配置，请谨慎执行。" type="error" :closable="false" show-icon />
          <div class="section-actions"><el-button type="danger" @click="confirmFactoryReset">恢复出厂设置</el-button></div>
        </MaintenanceSection>
        <MaintenanceSection title="SSH 登录设置" subtitle="SECURE SHELL">
          <div class="device-form">
            <label>SSH 端口状态 <el-switch v-model="sshForm.enabled" active-text="启用" inactive-text="关闭" /></label>
            <label v-if="sshForm.enabled">SSH 公钥 <el-input v-model="sshForm.publicKey" type="textarea" :rows="2" placeholder="ssh-ed25519 AAAA..." /></label>
            <label v-if="sshForm.enabled">IP 白名单 <el-input v-model="sshForm.whitelist" placeholder="每行或逗号分隔，例如 192.168.240.0/24" /></label>
          </div>
          <div class="section-actions"><el-button type="primary" @click="confirmSsh">应用 SSH 设置</el-button></div>
        </MaintenanceSection>
        <MaintenanceSection title="Web 服务配置" subtitle="WEB SERVICE">
          <div class="device-info"><span>当前服务端口：<b>{{ settings.webPort }}</b></span><el-input-number v-model="webPortInput" :min="1" :max="65535" /><el-button type="primary" @click="confirmWebPort">修改</el-button></div>
        </MaintenanceSection>
      </template>
    </div>

    <el-dialog v-model="confirmDialog.visible" :title="confirmDialog.title" width="500px" :close-on-click-modal="false">
      <el-alert :title="confirmDialog.warning" type="error" :closable="false" show-icon />
      <div class="confirm-form">
        <label>当前管理员密码<el-input v-model="confirmDialog.password" type="password" show-password autocomplete="current-password" /></label>
        <label>请输入确认词 <b>{{ confirmDialog.phrase }}</b><el-input v-model="confirmDialog.confirmation" autocomplete="off" /></label>
      </div>
      <template #footer><el-button @click="confirmDialog.visible=false">取消</el-button><el-button type="danger" :loading="confirmDialog.loading" :disabled="confirmDialog.confirmation !== confirmDialog.phrase || !confirmDialog.password" @click="submitConfirmation">确认执行</el-button></template>
    </el-dialog>
  </section>
</template>

<script setup>
import { Clock, Cpu, Delete, Files, FolderChecked, MagicStick, Operation, Promotion, Refresh, SetUp } from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus'
import { computed, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import {
  changeWebPort, configureSsh, createConfigBackup, createDataBackup, downloadMaintenanceFile,
  executeCleanup, factoryReset, getCleanupAnalysis, getConfigBackups,
  getDataBackups, getMaintenanceSettings, getMaintenanceStatus, getPacketCaptures,
  getAiIntegrationConfig, restoreConfigBackup, restoreDataBackup, runDiagnostic, schedulePowerAction, startPacketCapture,
  stopPacketCapture, syncSystemTime, testAiIntegration, updateAiIntegrationConfig, updateMaintenanceSettings,
  uploadConfigBackup
} from '../api/system'
import { addOperationLog } from '../utils/audit'
import EChart from './EChart.vue'
import MaintenanceSection from './maintenance/MaintenanceSection.vue'
import SoftwareUpgradePanel from './maintenance/SoftwareUpgradePanel.vue'
import StatusTag from './maintenance/StatusTag.vue'

const props = defineProps({
  network: { type: Object, default: () => ({}) },
  policy: { type: Object, default: () => ({}) }
})
const tabs = [
  { key: 'time', label: '时间', icon: Clock }, { key: 'resource', label: '资源使用', icon: Cpu },
  { key: 'upgrade', label: '软件升级', icon: Promotion }, { key: 'debug', label: '调试工具', icon: Operation },
  { key: 'cleanup', label: '数据清理', icon: Delete }, { key: 'dataBackup', label: '数据备份恢复', icon: FolderChecked },
  { key: 'configBackup', label: '配置备份恢复', icon: Files }, { key: 'integration', label: '产品对接', icon: MagicStick },
  { key: 'device', label: '设备管理', icon: SetUp }
]
const restoredTab = sessionStorage.getItem('sec_maintenance_active_tab')
sessionStorage.removeItem('sec_maintenance_active_tab')
const activeTab = ref(tabs.some(item => item.key === restoredTab) ? restoredTab : 'time'), loading = ref(false), actionLoading = ref(false), lastUpdated = ref(''), resourceRange = ref('realtime')
const backupFilter = ref('')
const upgradeRunning = ref(false)
const debug = reactive({ logType: 'all', type: 'ping', target: '', port: 443 })
const sshForm = reactive({ enabled: false, publicKey: '', whitelist: '' })
const aiConfig = reactive({ enabled:false, configured:false, provider:'OPENAI_COMPATIBLE', baseUrl:'', apiKey:'', model:'', timeoutSeconds:60, maxInputChars:60000, temperature:0.1 })
const aiTesting = ref(false)
const webPortInput = ref(Number(location.port || (location.protocol === 'https:' ? 443 : 80)))
const status = reactive({ currentTime: 0, timezone: '', uptimeSeconds: 0, productVersion: '' })
const settings = reactive({
  ntpServer: 'ntp.aliyun.com', autoTimeSync: false, onlineDataThreshold: 70, logRetentionDays: 180,
  backupDataThreshold: 25, totalDataThreshold: 95, backupEnabled: false, backupProtocol: 'FTP',
  backupServer: '', backupDaysAgo: 2, backupTime: '02:00', compressionLevel: 3, webPort: 80, sshEnabled: false
})
const cleanupAnalysis = reactive({})
const samples = ref([]), configBackups = ref([]), dataBackups = ref([]), captures = ref([])
const diagnosticOutput = ref('')
const confirmDialog = reactive({
  visible: false, title: '', warning: '', phrase: '', password: '', confirmation: '', loading: false, execute: null
})
let previousCounters = null
let timer
let deviceTimeOffset = 0
const browserTime = ref(''), deviceTime = ref('')
const statusOnline = computed(() => Boolean(status.currentTime))
const captureRunning = computed(() => captures.value.some(item => item.status === '抓包中'))

const formatDate = value => value ? new Date(value).toLocaleString('zh-CN', { hour12: false }) : '--'
const refreshClock = () => {
  const now = Date.now()
  browserTime.value = formatDate(now)
  deviceTime.value = status.currentTime ? formatDate(now + deviceTimeOffset) : '--'
}
const refreshStatus = async (silent = false) => {
  loading.value = true
  try {
    const next = await getMaintenanceStatus({ silent })
    const now = Date.now()
    deviceTimeOffset = Number(next.currentTime || now) - now
    const elapsed = previousCounters ? Math.max(1, (now - previousCounters.at) / 1000) : 1
    const rate = key => previousCounters ? Math.max(0, (Number(next[key] || 0) - Number(previousCounters[key] || 0)) / elapsed) : 0
    Object.assign(status, next)
    const point = {
      time: new Date().toLocaleTimeString('zh-CN', { hour12: false }),
      cpu: next.cpuPercent || 0, memory: next.memoryPercent || 0, swap: next.swapPercent || 0, disk: next.diskPercent || 0,
      receive: rate('networkReceiveBytes'), transmit: rate('networkTransmitBytes'),
      read: rate('diskReadBytes'), write: rate('diskWriteBytes')
    }
    samples.value = [...samples.value.slice(-35), point]
    previousCounters = { ...next, at: now }
    lastUpdated.value = point.time
    refreshClock()
  } finally {
    loading.value = false
  }
}
const lineOption = (series, max = null) => ({
  animation: false,
  tooltip: { trigger: 'axis' },
  grid: { left: 46, right: 16, top: 18, bottom: 30 },
  xAxis: { type: 'category', boundaryGap: false, data: samples.value.map(item => item.time), axisLabel: { color: '#999', fontSize: 8, interval: 8 }, axisLine: { lineStyle: { color: '#e4e6ec' } } },
  yAxis: { type: 'value', min: 0, max, axisLabel: { color: '#999', fontSize: 8, formatter: max === 100 ? '{value}%' : value => formatRate(value) }, splitLine: { lineStyle: { color: '#eef0f4', type: 'dashed' } } },
  series: series.map((item, index) => ({ type: 'line', name: item.name, showSymbol: false, smooth: true, data: samples.value.map(point => point[item.key]), lineStyle: { width: 2, color: index ? '#35a66f' : '#5b55e7' }, itemStyle: { color: index ? '#35a66f' : '#5b55e7' }, areaStyle: series.length === 1 ? { color: 'rgba(91,85,231,.06)' } : undefined }))
})
const formatRate = value => value >= 1048576 ? `${(value / 1048576).toFixed(1)}M/s` : value >= 1024 ? `${(value / 1024).toFixed(1)}K/s` : `${Math.round(value)}B/s`
const metricCards = computed(() => [
  { title: 'CPU 使用率', value: `${status.cpuPercent || 0}%`, unit: `${status.processors || 0} 核`, option: lineOption([{ key: 'cpu', name: 'CPU' }], 100) },
  { title: '内存使用率', value: `${status.memoryPercent || 0}%`, unit: formatBytes(status.totalMemoryBytes), option: lineOption([{ key: 'memory', name: '内存' }], 100) },
  { title: 'SWAP 使用率', value: `${status.swapPercent || 0}%`, unit: formatBytes(status.totalSwapBytes), option: lineOption([{ key: 'swap', name: 'SWAP' }], 100) },
  { title: '网络流量', value: `收 ${formatRate(samples.value.at(-1)?.receive || 0)}`, unit: `发 ${formatRate(samples.value.at(-1)?.transmit || 0)}`, option: lineOption([{ key: 'receive', name: '接收' }, { key: 'transmit', name: '发送' }]) },
  { title: '磁盘读写', value: `读 ${formatRate(samples.value.at(-1)?.read || 0)}`, unit: `写 ${formatRate(samples.value.at(-1)?.write || 0)}`, option: lineOption([{ key: 'read', name: '读取' }, { key: 'write', name: '写入' }]) },
  { title: '磁盘空间使用率', value: `${status.diskPercent || 0}%`, unit: formatBytes(status.totalDiskBytes), option: lineOption([{ key: 'disk', name: '磁盘' }], 100) }
])
function formatBytes(value) {
  const size = Number(value || 0)
  if (!size) return '0 B'
  const units = ['B', 'KB', 'MB', 'GB', 'TB']
  const index = Math.min(Math.floor(Math.log(size) / Math.log(1024)), units.length - 1)
  return `${(size / 1024 ** index).toFixed(index > 2 ? 1 : 0)} ${units[index]}`
}
const formatUptime = value => {
  const seconds = Number(value || 0), days = Math.floor(seconds / 86400), hours = Math.floor(seconds % 86400 / 3600), minutes = Math.floor(seconds % 3600 / 60)
  return `${days} 天 ${hours} 小时 ${minutes} 分钟`
}
const audit = (feature, action, type = 'OPERATION') => addOperationLog({ module: '系统维护', feature, action, type })
const requestConfirmation = ({ title, warning, phrase, execute }) => {
  Object.assign(confirmDialog, {
    visible: true, title, warning, phrase, password: '', confirmation: '', loading: false, execute
  })
}
const submitConfirmation = async () => {
  if (!confirmDialog.execute || confirmDialog.confirmation !== confirmDialog.phrase || !confirmDialog.password) return
  confirmDialog.loading = true
  try {
    await confirmDialog.execute({ password: confirmDialog.password, confirmation: confirmDialog.confirmation })
    confirmDialog.visible = false
  } finally {
    confirmDialog.loading = false
  }
}
const confirmTimeSync = () => requestConfirmation({
  title: '立即同步系统时间',
  warning: `系统将向 ${settings.ntpServer} 发起校时，时间跳变可能影响日志时间线。`,
  phrase: 'TIME_SYNC',
  execute: async credentials => {
    const result = await syncSystemTime(credentials)
    audit('时间同步', `通过 ${result.server} 同步系统时间`, 'CONFIG')
    await refreshStatus()
    ElMessage.success('系统时间同步已完成')
  }
})
const confirmStartCapture = () => requestConfirmation({
  title: '新增抓包任务',
  warning: '将在所有网卡上抓取最多 300 秒或 100 MB 的网络数据，请确认符合数据合规要求。',
  phrase: 'START_CAPTURE',
  execute: async credentials => {
    await startPacketCapture(credentials)
    captures.value = await getPacketCaptures()
    audit('Tcpdump 抓包', '启动网络抓包任务')
    ElMessage.success('抓包任务已启动')
  }
})
const stopCapture = async () => {
  await stopPacketCapture()
  captures.value = await getPacketCaptures()
  audit('Tcpdump 抓包', '停止当前网络抓包任务')
  ElMessage.success('抓包任务已停止')
}
const downloadCapture = async row => {
  const response = await downloadMaintenanceFile(`/system/maintenance/capture/${encodeURIComponent(row.name)}`)
  downloadResponse(response, row.name)
  audit('Tcpdump 抓包', `下载抓包文件：${row.name}`)
}
const confirmCleanup = () => requestConfirmation({
  title: '清理过期业务数据',
  warning: `将先创建数据备份，再删除 ${settings.logRetentionDays} 天以前的告警、调用日志和日志文件。`,
  phrase: 'DELETE_EXPIRED_DATA',
  execute: async credentials => {
    const result = await executeCleanup(credentials)
    Object.assign(cleanupAnalysis, await getCleanupAnalysis())
    dataBackups.value = await getDataBackups()
    audit('数据清理', `清理 ${result.cutoff} 之前的过期业务数据`)
    ElMessage.success('过期业务数据清理完成，操作前备份已保留')
  }
})
const confirmDataRestore = row => requestConfirmation({
  title: '恢复业务数据',
  warning: '恢复前会自动创建当前数据快照，然后用所选备份替换告警及接口调用日志。',
  phrase: 'RESTORE_DATA',
  execute: async credentials => {
    const result = await restoreDataBackup(row.name, credentials)
    dataBackups.value = await getDataBackups()
    Object.assign(cleanupAnalysis, await getCleanupAnalysis())
    audit('数据备份恢复', `从 ${row.displayName || row.name} 恢复 ${result.restoredAlerts} 条告警数据`)
    ElMessage.success('业务数据恢复完成')
  }
})
const confirmConfigRestore = row => requestConfirmation({
  title: '恢复系统配置',
  warning: '将恢复系统策略、维护配置和页面网络配置；管理员账号、当前网络连接及授权信息不变。',
  phrase: 'RESTORE_CONFIG',
  execute: async credentials => {
    const result = await restoreConfigBackup(row.name, credentials)
    if (result.config?.network) {
      Object.assign(props.network, result.config.network)
      localStorage.setItem('sec_network_config', JSON.stringify(props.network))
    }
    if (result.config?.policy) Object.assign(props.policy, result.config.policy)
    if (result.config?.maintenance) Object.assign(settings, result.config.maintenance)
    audit('配置备份恢复', `恢复配置备份：${row.displayName || row.name}`, 'CONFIG')
    ElMessage.success('配置恢复完成')
  }
})
const confirmPower = action => {
  const reboot = action === 'reboot'
  requestConfirmation({
    title: reboot ? '重启设备' : '关闭设备',
    warning: `${reboot ? '重启' : '关机'}任务将在 5 秒后执行，当前连接和未完成任务将中断。`,
    phrase: reboot ? 'REBOOT' : 'POWER_OFF',
    execute: async credentials => {
      await schedulePowerAction(action, credentials)
      audit('设备电源控制', reboot ? '计划重启设备' : '计划关闭设备')
      ElMessage.success(`${reboot ? '重启' : '关机'}任务将在 5 秒后执行`)
    }
  })
}
const confirmFactoryReset = () => requestConfirmation({
  title: '恢复出厂设置',
  warning: '系统会先自动备份数据和配置，再清空业务数据并恢复默认策略；管理员账号、网络配置和授权信息将保留。',
  phrase: 'FACTORY_RESET',
  execute: async credentials => {
    await factoryReset(credentials)
    audit('恢复出厂设置', '执行恢复出厂设置并保留管理员、网络与授权信息', 'CONFIG')
    await loadMaintenanceData()
    ElMessage.success('恢复出厂设置完成，安全备份已保留')
  }
})
const confirmSsh = () => {
  if (sshForm.enabled && (!sshForm.publicKey.trim() || !sshForm.whitelist.trim())) {
    return ElMessage.warning('启用 SSH 必须填写 SSH 公钥和 IP 白名单')
  }
  requestConfirmation({
    title: sshForm.enabled ? '启用 SSH 登录' : '关闭 SSH 登录',
    warning: sshForm.enabled ? '仅允许公钥认证、root 管理员和白名单来源访问，密码登录会被禁用。' : '关闭后当前 SSH 连接可能中断。',
    phrase: sshForm.enabled ? 'ENABLE_SSH' : 'DISABLE_SSH',
    execute: async credentials => {
      const whitelist = sshForm.whitelist.split(/[\s,，]+/).map(item => item.trim()).filter(Boolean)
      await configureSsh({ enabled: sshForm.enabled, publicKey: sshForm.publicKey.trim(), whitelist, ...credentials })
      settings.sshEnabled = sshForm.enabled
      await updateMaintenanceSettings(settings)
      audit('SSH 登录设置', sshForm.enabled ? `启用 SSH，白名单：${whitelist.join('、')}` : '关闭 SSH', 'CONFIG')
      ElMessage.success(`SSH 已${sshForm.enabled ? '启用' : '关闭'}`)
    }
  })
}
const confirmWebPort = () => {
  if (Number(webPortInput.value) === Number(settings.webPort)) return ElMessage.info('服务端口没有变化')
  requestConfirmation({
    title: '修改 Web 服务端口',
    warning: `将把 Web 服务端口从 ${settings.webPort} 修改为 ${webPortInput.value}。配置检查失败会自动回滚；成功后请使用新端口重新访问。`,
    phrase: 'CHANGE_WEB_PORT',
    execute: async credentials => {
      await changeWebPort({ port: webPortInput.value, ...credentials })
      settings.webPort = webPortInput.value
      audit('Web 服务配置', `修改服务端口为 ${webPortInput.value}`, 'CONFIG')
      ElMessage.success(`端口已修改为 ${webPortInput.value}，请使用新地址重新访问`)
    }
  })
}
const saveAiConfig = async () => {
  actionLoading.value = true
  try {
    Object.assign(aiConfig, await updateAiIntegrationConfig(aiConfig))
    audit('产品对接配置', `保存 AI 产品对接配置：${aiConfig.provider} / ${aiConfig.model || '未配置模型'}`, 'CONFIG')
    ElMessage.success('AI 产品对接配置已保存')
  } finally {
    actionLoading.value = false
  }
}
const testAiConnection = async () => {
  aiTesting.value = true
  try {
    const result = await testAiIntegration()
    audit('产品对接配置', `测试 AI 模型 ${result.model}：成功，${result.latencyMs} ms`, 'CHECK')
    ElMessage.success(`AI 连接成功，响应耗时 ${result.latencyMs} ms`)
  } finally {
    aiTesting.value = false
  }
}
const saveSettings = async feature => {
  actionLoading.value = true
  try {
    Object.assign(settings, await updateMaintenanceSettings(settings))
    audit(feature, `保存${feature}`, 'CONFIG')
    ElMessage.success('配置已保存')
  } finally {
    actionLoading.value = false
  }
}
const executeDiagnostic = async () => {
  if (!debug.target) return ElMessage.warning('请输入目标地址')
  actionLoading.value = true
  try {
    const result = await runDiagnostic({ type: debug.type, target: debug.target, port: debug.port })
    diagnosticOutput.value = `[${result.success ? '成功' : '失败'}] ${result.target}${result.resolvedAddress ? ` (${result.resolvedAddress})` : ''}\n耗时：${result.costTime} ms\n${result.output || ''}`
    audit('连通性检测', `${debug.type} ${debug.target}：${result.success ? '成功' : '失败'}`, 'CHECK')
  } finally {
    actionLoading.value = false
  }
}
const downloadResponse = (response, fallback) => {
  const url = URL.createObjectURL(response.data)
  const link = document.createElement('a')
  link.href = url
  link.download = fallback
  link.click()
  URL.revokeObjectURL(url)
}
const downloadLogs = async () => {
  actionLoading.value = true
  try {
    const response = await downloadMaintenanceFile(`/system/maintenance/logs/download?type=${debug.logType}`)
    downloadResponse(response, `platform-logs-${Date.now()}.zip`)
    audit('日志打包下载', `下载${debug.logType === 'all' ? '全部' : debug.logType}日志`)
  } finally {
    actionLoading.value = false
  }
}
const backupData = async () => {
  actionLoading.value = true
  try {
    const result = await createDataBackup()
    dataBackups.value = await getDataBackups()
    audit('数据备份', `创建业务数据备份：${result.displayName}`)
    ElMessage.success('数据备份已完成')
  } finally {
    actionLoading.value = false
  }
}
const exportBackup = async () => {
  actionLoading.value = true
  try {
    const result = await createConfigBackup({ network: props.network, policy: props.policy, maintenance: settings })
    configBackups.value = await getConfigBackups()
    audit('配置备份', `创建配置备份：${result.displayName}`, 'CONFIG')
    ElMessage.success('配置备份已完成')
  } finally {
    actionLoading.value = false
  }
}
const handleConfigUpload = async ({ file, onSuccess, onError }) => {
  actionLoading.value = true
  try {
    const result = await uploadConfigBackup(file)
    configBackups.value = await getConfigBackups()
    audit('配置备份上传', `上传并校验配置备份：${result.displayName}`, 'CONFIG')
    ElMessage.success('备份文件校验成功，尚未执行恢复')
    onSuccess(result)
  } catch (error) {
    onError(error)
  } finally {
    actionLoading.value = false
  }
}
const downloadBackup = async (row, category) => {
  const response = await downloadMaintenanceFile(`/system/maintenance/backup/${category}/${encodeURIComponent(row.name)}`)
  downloadResponse(response, row.displayName || row.name)
  audit(category === 'data-backups' ? '数据备份下载' : '配置备份下载', `下载备份：${row.displayName || row.name}`)
}
const loadMaintenanceData = async () => {
  const [savedSettings, analysis, data, configs, captureList, savedAiConfig] = await Promise.all([
    getMaintenanceSettings(), getCleanupAnalysis(), getDataBackups(), getConfigBackups(), getPacketCaptures(), getAiIntegrationConfig()
  ])
  Object.assign(settings, savedSettings)
  sshForm.enabled = Boolean(savedSettings.sshEnabled)
  webPortInput.value = Number(savedSettings.webPort || webPortInput.value)
  Object.assign(cleanupAnalysis, analysis)
  dataBackups.value = data
  configBackups.value = configs
  captures.value = captureList
  Object.assign(aiConfig, savedAiConfig)
}
onMounted(async () => {
  refreshClock()
  await Promise.allSettled([refreshStatus(), loadMaintenanceData()])
  timer = setInterval(() => { refreshClock(); refreshStatus(true) }, 5000)
})
onBeforeUnmount(() => clearInterval(timer))
</script>

<style scoped lang="scss">
.maintenance-tabs button:disabled{cursor:not-allowed;opacity:.42}
.maintenance-shell{overflow:hidden}.maintenance-tabs{display:flex;padding:0 16px;border-bottom:1px solid #e7e8ee;background:#fbfbfd}.maintenance-tabs button{height:59px;display:flex;align-items:center;justify-content:center;gap:6px;padding:0 17px;border:0;border-bottom:2px solid transparent;color:#6f7480;background:transparent;font-size:10px;cursor:pointer}.maintenance-tabs button:hover,.maintenance-tabs button.active{color:var(--primary);background:#f5f4ff}.maintenance-tabs button.active{border-bottom-color:var(--primary);font-weight:600}.maintenance-content{min-height:540px;padding:18px;background:#f7f8fb}.time-overview{min-height:126px;display:flex;align-items:center;gap:16px;padding:22px}.feature-icon{width:47px;height:47px;display:grid;place-items:center;border-radius:12px;color:var(--primary);background:#efefff;font-size:20px}.time-overview>div{display:flex;flex:1;flex-direction:column;gap:4px}.time-overview small,.summary-grid small{color:#999da8;font-size:8px}.time-overview strong{color:#292d38;font:18px monospace}.time-overview p{margin:0;color:#9195a0;font-size:8px}.pending{padding:4px 8px;border-radius:10px;color:#b07a2e;background:#fff3df;font-size:8px}.summary-grid{display:grid;grid-template-columns:repeat(3,1fr);padding:22px}.summary-grid>div{display:flex;flex-direction:column;gap:6px;padding:0 18px;border-right:1px solid #ececf1}.summary-grid>div:first-child{padding-left:0}.summary-grid>div:last-child{border:0}.summary-grid strong{color:#3c404b;font-size:10px}.summary-grid .warning{color:#be8430}.summary-grid .danger{color:#d25c66}.section-actions{display:flex;justify-content:flex-end;gap:8px;padding:13px 20px;border-top:1px dashed #e5e7ec}.resource-toolbar{display:flex;align-items:center;gap:12px;margin-bottom:14px}.resource-toolbar span{flex:1;color:#969aa5;font-size:8px}.resource-grid{display:grid;grid-template-columns:repeat(3,1fr);gap:14px}.resource-card{height:240px;padding:15px;border:1px solid #e6e8ee;border-radius:9px;background:#fff}.resource-card header{height:34px;display:flex;align-items:flex-start;justify-content:space-between}.resource-card header div{display:flex;flex-direction:column;gap:3px}.resource-card header strong{color:#3d414c;font-size:10px}.resource-card header small{color:var(--primary);font:11px monospace}.resource-card header>span{color:#979ba6;font-size:8px}.resource-card :deep(.chart){height:175px}.sub-tabs{display:flex;margin:-18px -18px 16px;padding:0 18px;border-bottom:1px solid #e5e7ec;background:#fff}.sub-tabs button{height:48px;padding:0 20px;border:0;border-bottom:2px solid transparent;color:#6f7480;background:transparent;cursor:pointer}.sub-tabs button.active{border-bottom-color:var(--primary);color:var(--primary)}.upgrade-layout{display:grid;grid-template-columns:1fr 280px;gap:14px}.upgrade-body{padding:18px}.upgrade-body ol{margin:0 0 15px;padding-left:18px;color:#767a85;font-size:9px;line-height:1.9}.upgrade-body :deep(.el-upload-dragger){padding:38px;background:#fafaff}.upload-icon{font-size:30px}.upgrade-body small{display:block;margin-top:5px;color:#a1a4ae;font-size:8px}.version-card{border:1px solid #e6e8ee;border-radius:9px;background:#fff}.version-card header{height:53px;display:flex;align-items:center;gap:8px;padding:0 17px;border-bottom:1px solid #ececf1}.version-card header strong{font-size:11px}.version-card>div{display:grid;grid-template-columns:1fr;gap:5px;padding:20px}.version-card small{margin-top:8px;color:#a0a3ad;font-size:8px}.version-card b{color:#424650;font:10px monospace}.online-upgrade{min-height:250px;display:flex;align-items:center;justify-content:center;flex-direction:column;gap:8px;color:#8d919c}.online-upgrade>.el-icon{font-size:32px;color:var(--primary)}.online-upgrade strong{font-size:11px}.online-upgrade small{font-size:8px}.inline-form{display:flex;align-items:center;gap:12px;padding:22px}.inline-form label{color:#555965;font-size:9px;white-space:nowrap}.inline-form .el-select,.inline-form .el-input{width:240px}.diagnostic-output{max-height:230px;overflow:auto;padding:16px 20px;margin:0;border-top:1px dashed #e5e7ec;color:#d6e4d9;background:#20252d;font:9px/1.7 monospace;white-space:pre-wrap}.table-actions{display:flex;align-items:center;gap:9px;padding:13px 16px;border-bottom:1px solid #ececf1}.table-actions .el-select{width:150px}.table-actions.standalone{padding:14px 0;border:0}.cleanup-settings{display:grid;grid-template-columns:1fr 1fr;gap:14px;padding:20px}.cleanup-settings label{display:flex;align-items:center;justify-content:space-between;gap:8px;color:#777b86;font-size:9px}.cleanup-settings .el-input-number{width:130px}.device-info{min-height:88px;display:flex;align-items:center;gap:10px;padding:20px}.device-info span:first-child{flex:1}.device-info span{color:#7c808b;font-size:9px}.device-info b{color:#3e424d}.device-info b.muted{color:#9b9faa}.device-form{display:grid;gap:14px;padding:20px}.device-form label,.confirm-form label{display:grid;gap:7px;color:#666b76;font-size:10px}.ai-config-grid{display:grid;grid-template-columns:1fr 1fr;gap:15px;padding:20px}.ai-config-grid label{display:grid;grid-template-columns:120px 1fr;align-items:center;gap:10px;color:#656a75;font-size:9px}.ai-config-grid label.wide{grid-column:1/-1}.pipeline{display:flex;align-items:stretch;gap:12px;padding:22px}.pipeline>div{flex:1;display:flex;flex-direction:column;gap:5px;padding:14px;border:1px solid #e8e8ef;border-radius:9px;background:#fafafd}.pipeline>b,.pipeline b{color:var(--primary);font:12px monospace}.pipeline strong{font-size:10px}.pipeline small{color:#9296a1;font-size:8px;line-height:1.6}.pipeline>i{align-self:center;color:#aaaabd;font-style:normal}.confirm-form{display:grid;gap:16px;margin-top:18px}.confirm-form b{color:#d34f5d;font-family:monospace}.config-table{border:1px solid #e6e8ee;border-radius:9px;background:#fff}.success-text{color:#27a875}@media(max-width:1300px){.maintenance-tabs{overflow-x:auto}.maintenance-tabs button{flex:0 0 auto}.resource-grid{grid-template-columns:1fr 1fr}.upgrade-layout{grid-template-columns:1fr}}
</style>
