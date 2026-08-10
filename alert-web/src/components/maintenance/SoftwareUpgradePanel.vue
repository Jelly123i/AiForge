<template>
  <div class="software-upgrade">
    <el-alert
      v-if="reconnecting"
      class="reconnect-alert"
      type="warning"
      :closable="false"
      show-icon
      :title="`升级服务暂时不可用，正在静默重连（第 ${reconnectAttempts} 次）`"
      description="服务重启属于升级过程的一部分，请不要重复提交、关闭设备或刷新页面。"
    />
    <el-alert
      v-else-if="signatureRequired && capabilities.publicKeyConfigured === false"
      class="reconnect-alert"
      type="error"
      :closable="false"
      show-icon
      title="平台未配置升级包发布公钥"
      description="已禁用上传与执行；请先在生产服务器配置 Ed25519 可信发布公钥。"
    />
    <el-alert
      v-if="onlineUpgradeState.disabled"
      class="reconnect-alert"
      type="info"
      :closable="false"
      show-icon
      title="在线升级不可用"
      :description="onlineUpgradeState.message"
    />
    <el-alert
      v-if="pollingFeedback"
      class="reconnect-alert"
      type="warning"
      :closable="false"
      show-icon
      :title="pollingFeedback"
    />

    <div class="upgrade-layout">
      <MaintenanceSection title="上传升级包" subtitle="SIGNED SOFTWARE PACKAGE">
        <div class="upgrade-body">
          <div class="capability-strip">
            <span><b>{{ formatBytes(maxPackageSize) }}</b><small>最大包体</small></span>
            <span><b>{{ signatureRequired ? '必须验签' : '完整性校验' }}</b><small>可信校验</small></span>
            <span><b>{{ rollbackSupported ? '支持' : '不支持' }}</b><small>人工回滚</small></span>
            <span><b>{{ capabilities.runnerReady == null ? '检测中' : capabilities.runnerReady ? '已就绪' : '未就绪' }}</b><small>独立执行器</small></span>
          </div>
          <ol>
            <li>仅接收平台签名的 ZIP 离线升级包，上传后先进行结构、签名和版本兼容校验</li>
            <li>执行前必须通过生产预检，并填写变更原因和变更工单</li>
            <li>任务执行期间会锁定重复操作；Web 服务重启后页面将自动重连并核对结果</li>
          </ol>
          <el-upload
            ref="uploadRef"
            drag
            action="#"
            :show-file-list="false"
            :http-request="handleUpgradeUpload"
            :before-upload="beforeUpgradeUpload"
            :disabled="upgradeLocked || uploading || !packageVerificationReady"
            accept=".zip,application/zip"
          >
            <el-icon class="upload-icon"><UploadFilled /></el-icon>
            <div>{{ upgradeLocked ? '升级任务执行中，上传已锁定' : '点击或拖拽上传升级包' }}</div>
            <small>上传后不会自动执行，必须完成预检与管理员二次确认</small>
          </el-upload>
          <div v-if="uploading" class="upload-progress">
            <div><span>{{ uploadFileName }}</span><b>{{ uploadProgress }}%</b></div>
            <el-progress :percentage="uploadProgress" :stroke-width="8" />
            <el-button link type="danger" @click="cancelUpload">取消上传</el-button>
          </div>
        </div>
      </MaintenanceSection>

      <aside class="version-card">
        <header><el-icon><Monitor /></el-icon><strong>当前目标节点</strong></header>
        <div>
          <small>运行环境</small><b>{{ environmentName }}</b>
          <small>节点名称</small><b>{{ status.hostname || '--' }}</b>
          <small>当前版本</small><b>{{ capabilities.currentVersion || status.productVersion || '--' }}</b>
          <small>操作系统</small><b>{{ status.osName || '--' }} {{ status.osVersion || '' }}</b>
          <small>系统架构</small><b>{{ status.architecture || '--' }}</b>
        </div>
      </aside>
    </div>

    <MaintenanceSection title="升级包与可信校验" subtitle="VERIFIED PACKAGES">
      <template #status>
        <el-button link :loading="packagesLoading" :disabled="upgradeLocked" @click="loadPackages()">
          <el-icon><Refresh /></el-icon>刷新
        </el-button>
      </template>
      <el-table v-loading="packagesLoading" :data="upgradePackages" :row-key="packageId">
        <el-table-column type="expand" width="42">
          <template #default="{ row }">
            <div class="package-detail">
              <div><small>包 SHA-256</small><code>{{ row.sha256 || '--' }}</code></div>
              <div><small>后端 SHA-256</small><code>{{ row.backendSha256 || '--' }}</code></div>
              <div><small>前端 SHA-256</small><code>{{ row.webSha256 || '--' }}</code></div>
              <div><small>签名发布者</small><strong>{{ packageSigner(row) }}</strong></div>
              <div><small>兼容源版本</small><strong>{{ compatibleVersions(row) }}</strong></div>
              <div><small>数据库迁移</small><strong>{{ row.databaseMigration ? '包含迁移' : '无迁移' }}</strong></div>
              <div class="wide"><small>版本说明</small><p>{{ row.releaseNotes || row.description || '升级包未提供版本说明' }}</p></div>
              <div class="wide"><small>变更清单</small><p>{{ changesSummary(row.changes) }}</p></div>
            </div>
          </template>
        </el-table-column>
        <el-table-column label="升级包" min-width="210">
          <template #default="{ row }"><strong class="package-name">{{ row.displayName || row.fileName || row.name }}</strong></template>
        </el-table-column>
        <el-table-column label="目标版本" width="120">
          <template #default="{ row }"><code>{{ packageTargetVersion(row) }}</code></template>
        </el-table-column>
        <el-table-column label="签名" width="112">
          <template #default="{ row }"><el-tag size="small" effect="plain" :type="signatureMeta(row).type">{{ signatureMeta(row).label }}</el-tag></template>
        </el-table-column>
        <el-table-column label="兼容性" width="112">
          <template #default="{ row }"><el-tag size="small" effect="plain" :type="compatibilityMeta(row).type">{{ compatibilityMeta(row).label }}</el-tag></template>
        </el-table-column>
        <el-table-column label="大小" width="100"><template #default="{ row }">{{ formatBytes(row.size || row.sizeBytes) }}</template></el-table-column>
        <el-table-column label="状态" width="125">
          <template #default="{ row }"><span class="state-pill" :class="statusMeta(packageStatus(row)).className"><i></i>{{ statusMeta(packageStatus(row)).label }}</span></template>
        </el-table-column>
        <el-table-column label="上传时间" width="174"><template #default="{ row }">{{ formatDate(row.createdAt || row.uploadedAt) }}</template></el-table-column>
        <el-table-column label="操作" width="165" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" :disabled="upgradeLocked || !packageVerificationReady || ['QUEUED','RUNNING'].includes(packageStatus(row))" @click="openPreflight(row)">预检并升级</el-button>
            <el-button link type="danger" :disabled="upgradeLocked" @click="preparePackageDelete(row)">删除</el-button>
          </template>
        </el-table-column>
        <template #empty><el-empty description="暂无已上传升级包" :image-size="58" /></template>
      </el-table>
    </MaintenanceSection>

    <MaintenanceSection title="当前升级任务" subtitle="DEPLOYMENT TIMELINE">
      <template #status>
        <el-button link :loading="jobsLoading" @click="pollUpgradeState(false)"><el-icon><Refresh /></el-icon>刷新任务</el-button>
      </template>
      <div v-if="shownJob" class="job-card">
        <div class="job-heading">
          <div>
            <small>任务 {{ jobId(shownJob) }}</small>
            <strong>{{ shownJob.fromVersion || status.productVersion || '--' }} <i>→</i> {{ shownJob.targetVersion || '--' }}</strong>
            <p>{{ shownJob.message || phaseLabel(shownJob.phase) }}</p>
          </div>
          <span class="state-pill large" :class="jobStatusMeta(shownJob).className"><i></i>{{ jobStatusMeta(shownJob).label }}</span>
        </div>

        <div class="job-meta">
          <span><small>执行人</small><b>{{ shownJob.operator || shownJob.submittedBy || '--' }}</b></span>
          <span><small>开始时间</small><b>{{ formatDate(shownJob.startedAt || shownJob.submittedAt || shownJob.createdAt) }}</b></span>
          <span><small>结束时间</small><b>{{ formatDate(shownJob.finishedAt || shownJob.completedAt) }}</b></span>
          <span><small>变更工单</small><b>{{ shownJob.changeTicket || '--' }}</b></span>
        </div>

        <div class="job-progress">
          <div><span>{{ phaseLabel(shownJob.phase) }}</span><b>{{ jobProgress(shownJob) }}%</b></div>
          <el-progress :percentage="jobProgress(shownJob)" :status="progressStatus(shownJob)" :stroke-width="10" />
        </div>

        <el-steps class="phase-steps" :active="phaseStep(shownJob)" align-center finish-status="success" :process-status="jobStatus(shownJob) === 'FAILED' || jobStatus(shownJob) === 'ROLLBACK_FAILED' ? 'error' : 'process'">
          <el-step title="排队" />
          <el-step title="验签" />
          <el-step title="准备版本" />
          <el-step title="原子切换" />
          <el-step title="重启与健康检查" />
          <el-step title="完成" />
        </el-steps>

        <div class="job-actions">
          <el-button v-if="canRollback(shownJob)" type="danger" plain :disabled="upgradeLocked" @click="prepareRollback(shownJob)">人工回滚</el-button>
          <el-button v-if="['SUCCEEDED','ROLLED_BACK'].includes(jobStatus(shownJob))" type="primary" @click="reloadApplication">刷新页面并使用目标版本</el-button>
        </div>

        <div class="job-logs">
          <header><strong>任务时间线</strong><small>{{ normalizedJobLogs.length }} 条记录</small></header>
          <el-timeline v-if="normalizedJobLogs.length">
            <el-timeline-item v-for="(item, index) in normalizedJobLogs" :key="`${item.time}-${index}`" :timestamp="formatDate(item.time)" :type="timelineType(item)">
              <b>{{ phaseLabel(item.phase) }}</b><p>{{ item.message }}</p>
            </el-timeline-item>
          </el-timeline>
          <el-empty v-else description="任务日志等待上报" :image-size="48" />
        </div>
      </div>
      <el-empty v-else description="暂无升级任务" :image-size="60" />
    </MaintenanceSection>

    <MaintenanceSection title="升级历史" subtitle="DEPLOYMENT HISTORY">
      <el-table v-loading="jobsLoading" :data="upgradeJobs" :row-key="jobId">
        <el-table-column label="任务" min-width="170"><template #default="{ row }"><el-button link type="primary" @click="selectJob(row)">{{ jobId(row) }}</el-button></template></el-table-column>
        <el-table-column label="版本" min-width="160"><template #default="{ row }"><code>{{ row.fromVersion || '--' }} → {{ row.targetVersion || '--' }}</code></template></el-table-column>
        <el-table-column label="执行人" width="120"><template #default="{ row }">{{ row.operator || row.submittedBy || '--' }}</template></el-table-column>
        <el-table-column label="创建时间" width="175"><template #default="{ row }">{{ formatDate(row.submittedAt || row.createdAt || row.startedAt) }}</template></el-table-column>
        <el-table-column label="状态" width="130"><template #default="{ row }"><span class="state-pill" :class="jobStatusMeta(row).className"><i></i>{{ jobStatusMeta(row).label }}</span></template></el-table-column>
        <el-table-column label="操作" width="130"><template #default="{ row }"><el-button link @click="selectJob(row)">详情</el-button><el-button v-if="canRollback(row)" link type="danger" :disabled="upgradeLocked" @click="prepareRollback(row)">回滚</el-button></template></el-table-column>
        <template #empty><el-empty description="暂无升级历史" :image-size="55" /></template>
      </el-table>
    </MaintenanceSection>

    <el-dialog v-model="preflight.visible" title="生产升级预检" width="760px" :close-on-click-modal="false" append-to-body>
      <div v-loading="preflight.loading" class="preflight-dialog">
        <div v-if="preflight.package" class="version-change">
          <span><small>当前版本</small><b>{{ preflightCurrentVersion }}</b></span><i>→</i><span><small>目标版本</small><b>{{ packageTargetVersion(preflight.package) }}</b></span>
          <el-tag :type="preflightPassed ? 'success' : 'danger'" effect="dark">{{ preflightPassed ? '预检通过' : '尚未通过' }}</el-tag>
        </div>
        <el-alert v-if="preflight.error" :title="preflight.error" type="error" :closable="false" show-icon />
        <div v-if="!preflight.loading && preflight.checks.length" class="preflight-checks">
          <article v-for="(check, index) in preflight.checks" :key="check.code || index" :class="checkStatus(check).toLowerCase()">
            <span>{{ checkStatusLabel(check) }}</span>
            <div><strong>{{ check.name || check.label || check.code || `检查项 ${index + 1}` }}</strong><p>{{ check.message || check.detail || '检查完成' }}</p></div>
          </article>
        </div>
        <el-empty v-else-if="!preflight.loading && !preflight.error" description="后端未返回预检检查项" :image-size="55" />
        <div class="change-form">
          <label>变更原因 <em>*</em><el-input v-model="preflight.reason" type="textarea" :rows="2" maxlength="300" show-word-limit placeholder="说明本次升级目的、影响范围和维护窗口" /></label>
          <label>变更工单 <em>*</em><el-input v-model="preflight.changeTicket" maxlength="100" placeholder="例如 CHG-20260805-001" /></label>
        </div>
      </div>
      <template #footer>
        <el-button @click="preflight.visible=false">取消</el-button>
        <el-button type="danger" :disabled="!preflightPassed || !preflight.reason.trim() || !preflight.changeTicket.trim() || upgradeLocked" @click="prepareExecution">进入执行确认</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="confirmation.visible" :title="confirmation.title" width="520px" :close-on-click-modal="false" append-to-body>
      <el-alert :title="confirmation.warning" type="error" :closable="false" show-icon />
      <div class="confirmation-form">
        <template v-if="confirmation.type === 'execute'">
          <label>变更原因<el-input v-model="confirmation.reason" type="textarea" :rows="2" maxlength="300" /></label>
          <label>变更工单<el-input v-model="confirmation.changeTicket" maxlength="100" /></label>
        </template>
        <template v-if="confirmation.type === 'rollback'">
          <label>回滚原因<el-input v-model="confirmation.reason" type="textarea" :rows="2" maxlength="300" placeholder="说明人工回滚原因" /></label>
          <label>变更工单<el-input v-model="confirmation.changeTicket" maxlength="100" placeholder="例如 CHG-20260805-ROLLBACK" /></label>
        </template>
        <label>当前管理员密码<el-input v-model="confirmation.password" type="password" show-password autocomplete="current-password" /></label>
        <label>请输入确认词 <b>{{ confirmation.phrase }}</b><el-input v-model="confirmation.confirmation" autocomplete="off" /></label>
      </div>
      <template #footer>
        <el-button @click="confirmation.visible=false">取消</el-button>
        <el-button type="danger" :loading="confirmation.loading" :disabled="!confirmationReady" @click="submitConfirmation">确认执行</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { Monitor, Refresh, UploadFilled } from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus'
import { computed, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import {
  deleteUpgradePackage, executeOfflineUpgrade, getUpgradeCapabilities, getUpgradeJob,
  getUpgradeJobs, getUpgradePackagePreflight, getUpgradePackages, rollbackUpgradeJob,
  uploadUpgradePackage
} from '../../api/system'
import MaintenanceSection from './MaintenanceSection.vue'
import {
  getCompatibilityState, getOnlineUpgradeState, getRequestFailureState,
  isPreflightExecutionAllowed
} from './upgradeState.js'

const props = defineProps({ status: { type: Object, default: () => ({}) } })
const emit = defineEmits(['refresh-status', 'running-change'])

const TERMINAL_STATES = new Set(['SUCCEEDED', 'FAILED', 'ROLLED_BACK', 'ROLLBACK_FAILED'])
const ACTIVE_STATES = new Set(['QUEUED', 'RUNNING'])
const STATUS = {
  VERIFIED: { label: '已验证', className: 'verified' },
  QUEUED: { label: '等待执行', className: 'queued' },
  RUNNING: { label: '执行中', className: 'running' },
  SUCCEEDED: { label: '升级成功', className: 'succeeded' },
  FAILED: { label: '升级失败', className: 'failed' },
  ROLLED_BACK: { label: '已回滚', className: 'rolled-back' },
  ROLLBACK_FAILED: { label: '回滚失败', className: 'failed' }
}

const capabilities = reactive({ maxPackageSizeBytes: 2 * 1024 ** 3, signatureRequired: true, rollbackSupported: true })
const upgradePackages = ref([])
const upgradeJobs = ref([])
const jobDetail = ref(null)
const selectedJobId = ref('')
const packagesLoading = ref(false)
const jobsLoading = ref(false)
const uploading = ref(false)
const uploadProgress = ref(0)
const uploadFileName = ref('')
const uploadRef = ref(null)
const reconnecting = ref(false)
const reconnectAttempts = ref(0)
const jobStateCache = new Map()
let uploadController
let pollTimer
let reloadTimer
let pollInFlight = false
let disposed = false
let pollingStopped = false
const upgradeRequestControllers = new Map()
const UPGRADE_REQUEST_TIMEOUT = 15000

const preflight = reactive({ visible: false, loading: false, error: '', package: null, result: null, checks: [], reason: '', changeTicket: '' })
const confirmation = reactive({ visible: false, loading: false, type: '', title: '', warning: '', phrase: '', target: null, password: '', confirmation: '', reason: '', changeTicket: '' })
const pollingFeedback = ref('')

const maxPackageSize = computed(() => Number(capabilities.maxPackageBytes || capabilities.maxPackageSizeBytes || capabilities.maxUploadBytes || 2 * 1024 ** 3))
const signatureRequired = computed(() => capabilities.signatureRequired !== false)
const rollbackSupported = computed(() => capabilities.rollbackSupported !== false)
const packageVerificationReady = computed(() => capabilities.enabled !== false && (!signatureRequired.value || capabilities.publicKeyConfigured !== false))
const onlineUpgradeState = computed(() => getOnlineUpgradeState(capabilities))
const environmentName = computed(() => capabilities.environmentName || capabilities.environment || props.status.environment || '当前管理节点')
const activeJob = computed(() => upgradeJobs.value.find(item => ACTIVE_STATES.has(jobStatus(item))) || (jobDetail.value && ACTIVE_STATES.has(jobStatus(jobDetail.value)) ? jobDetail.value : null))
const upgradeLocked = computed(() => Boolean(activeJob.value))
const shownJob = computed(() => jobDetail.value || activeJob.value || upgradeJobs.value[0] || null)
const preflightCurrentVersion = computed(() => preflight.result?.currentVersion || preflight.result?.fromVersion || capabilities.currentVersion || props.status.productVersion || '--')
const preflightPassed = computed(() => isPreflightExecutionAllowed(preflight))
const confirmationReady = computed(() => {
  if (!confirmation.password || confirmation.confirmation !== confirmation.phrase) return false
  if (confirmation.type === 'execute') return Boolean(confirmation.reason.trim() && confirmation.changeTicket.trim())
  if (confirmation.type === 'rollback') return Boolean(confirmation.reason.trim() && confirmation.changeTicket.trim())
  return true
})
const normalizedJobLogs = computed(() => normalizeLogs(shownJob.value?.logs))

watch(upgradeLocked, value => emit('running-change', value), { immediate: true })

function unwrapList(value, preferredKey) {
  if (Array.isArray(value)) return value
  if (Array.isArray(value?.[preferredKey])) return value[preferredKey]
  if (Array.isArray(value?.items)) return value.items
  if (Array.isArray(value?.records)) return value.records
  return []
}

function normalizeStatus(value) {
  const raw = String(value || '').trim()
  const legacy = { '已校验': 'VERIFIED', '升级成功': 'SUCCEEDED', '升级失败并已回滚': 'ROLLED_BACK' }
  return legacy[raw] || raw.toUpperCase().replace(/[\s-]+/g, '_')
}

function statusMeta(value) {
  const code = normalizeStatus(value)
  return STATUS[code] || { label: code || '未知', className: 'unknown' }
}

function jobStatusMeta(job) {
  const meta = statusMeta(jobStatus(job))
  if (String(job?.type || '').toUpperCase() === 'ROLLBACK' && jobStatus(job) === 'SUCCEEDED') return { ...meta, label: '回滚成功' }
  return meta
}

function packageId(row) { return row?.packageId ?? row?.id ?? row?.name ?? '' }
function packageStatus(row) { return normalizeStatus(row?.status || row?.state || 'UNKNOWN') }
function packageTargetVersion(row) { return row?.targetVersion || row?.version || '--' }
function jobId(job) { return job?.jobId ?? job?.id ?? '' }
function jobStatus(job) { return normalizeStatus(job?.status || job?.state) }

function signatureMeta(row) {
  const status = String(row?.signatureStatus || row?.signature?.status || '').toUpperCase()
  const verified = row?.signatureVerified ?? row?.signature?.verified
  if (verified === true || ['VERIFIED', 'VALID', 'TRUSTED', 'PASS', 'PASSED'].includes(status)) return { label: '签名有效', type: 'success' }
  if (verified === false || ['INVALID', 'UNTRUSTED', 'FAIL', 'FAILED'].includes(status)) return { label: '签名无效', type: 'danger' }
  if (['MISSING', 'UNSIGNED'].includes(status)) return { label: '缺少签名', type: signatureRequired.value ? 'danger' : 'warning' }
  return packageStatus(row) === 'VERIFIED' ? { label: '服务端已验', type: 'success' } : { label: '待验证', type: 'info' }
}

function compatibilityMeta(row) {
  return getCompatibilityState(row)
}

function packageSigner(row) { return row?.signer || row?.publisher || row?.signature?.signer || row?.signature?.subject || '--' }
function compatibleVersions(row) {
  const versions = row?.compatibleFrom || row?.compatibility?.compatibleFrom
  return Array.isArray(versions) ? versions.join('、') : versions || '--'
}

function changesSummary(changes) {
  if (!Array.isArray(changes) || !changes.length) return '升级包未声明文件增减变更'
  const preview = changes.slice(0, 8).map(item => `${item.action || 'MODIFY'} ${item.path || ''}${item.summary ? `（${item.summary}）` : ''}`)
  if (changes.length > preview.length) preview.push(`其余 ${changes.length - preview.length} 项请在发布清单中查看`)
  return preview.join('；')
}

function formatBytes(value) {
  const size = Number(value || 0)
  if (!size) return '0 B'
  const units = ['B', 'KB', 'MB', 'GB', 'TB']
  const index = Math.min(Math.floor(Math.log(size) / Math.log(1024)), units.length - 1)
  return `${(size / 1024 ** index).toFixed(index > 2 ? 1 : 0)} ${units[index]}`
}

function formatDate(value) {
  if (!value) return '--'
  const parsed = new Date(value)
  return Number.isNaN(parsed.getTime()) ? String(value) : parsed.toLocaleString('zh-CN', { hour12: false })
}

function checkStatus(check) {
  if (check?.passed === true) return 'PASS'
  if (check?.passed === false) return 'FAIL'
  const value = String(check?.status || check?.result || '').toUpperCase()
  if (['PASS', 'PASSED', 'OK', 'SUCCESS', 'SUCCEEDED', 'VERIFIED'].includes(value)) return 'PASS'
  if (['WARN', 'WARNING'].includes(value)) return 'WARN'
  return ['FAIL', 'FAILED', 'ERROR', 'BLOCKED'].includes(value) ? 'FAIL' : 'WARN'
}

function checkStatusLabel(check) { return { PASS: '通过', WARN: '警告', FAIL: '阻断' }[checkStatus(check)] }

function normalizeChecks(result) {
  const checks = result?.checks || result?.items || result?.results || []
  if (Array.isArray(checks)) return checks
  return Object.entries(checks).map(([code, value]) => typeof value === 'object' ? { code, ...value } : { code, passed: Boolean(value) })
}

function startTimedUpgradeRequest(key) {
  upgradeRequestControllers.get(key)?.abort()
  const controller = new AbortController()
  upgradeRequestControllers.set(key, controller)
  return { controller, config: { signal: controller.signal, timeout: UPGRADE_REQUEST_TIMEOUT } }
}

function finishTimedUpgradeRequest(key, controller) {
  if (upgradeRequestControllers.get(key) === controller) upgradeRequestControllers.delete(key)
}

function handleUpgradeRequestFailure(error, operation) {
  const failure = getRequestFailureState(error, operation)
  if (!failure) return false
  pollingStopped = pollingStopped || failure.stopPolling
  clearInterval(pollTimer)
  pollTimer = null
  if (!disposed) pollingFeedback.value = failure.message
  return true
}

async function loadCapabilities(silent = false) {
  const { controller, config } = startTimedUpgradeRequest('capabilities')
  try {
    const result = await getUpgradeCapabilities({ silent, ...config })
    Object.assign(capabilities, result || {})
  } catch (error) {
    handleUpgradeRequestFailure(error, '获取升级能力')
    throw error
  } finally {
    finishTimedUpgradeRequest('capabilities', controller)
  }
}

async function loadPackages(silent = false) {
  packagesLoading.value = !silent
  try {
    const result = await getUpgradePackages({ silent })
    upgradePackages.value = unwrapList(result, 'packages')
  } finally {
    packagesLoading.value = false
  }
}

function validateUpgradeFile(file) {
  if (!file?.name?.toLowerCase().endsWith('.zip')) {
    ElMessage.warning('平台离线升级包必须为 ZIP 格式')
    return false
  }
  if (Number(file.size || 0) > maxPackageSize.value) {
    ElMessage.warning(`升级包不能超过 ${formatBytes(maxPackageSize.value)}`)
    return false
  }
  if (upgradeLocked.value) {
    ElMessage.warning('已有升级任务在执行，暂不能上传新升级包')
    return false
  }
  if (!packageVerificationReady.value) {
    ElMessage.error('升级包验签能力未就绪，禁止上传')
    return false
  }
  return true
}

function beforeUpgradeUpload(file) { return validateUpgradeFile(file) }

async function handleUpgradeUpload({ file, onProgress, onSuccess, onError }) {
  if (!validateUpgradeFile(file)) return onError?.(new Error('升级包校验失败'))
  uploading.value = true
  uploadProgress.value = 0
  uploadFileName.value = file.name
  uploadController = new AbortController()
  try {
    const result = await uploadUpgradePackage(file, {
      signal: uploadController.signal,
      silent: true,
      onUploadProgress: event => {
        const percent = event.total ? Math.min(99, Math.round(event.loaded * 100 / event.total)) : 0
        uploadProgress.value = percent
        onProgress?.({ percent })
      }
    })
    uploadProgress.value = 100
    onSuccess?.(result)
    ElMessage.success('升级包上传并验证完成')
    await Promise.allSettled([loadPackages(true), loadCapabilities(true)])
  } catch (error) {
    onError?.(error)
    if (error?.code === 'ERR_CANCELED' || error?.name === 'CanceledError') ElMessage.info('已取消升级包上传')
    else ElMessage.error(error.response?.data?.message || error.message || '升级包上传失败')
  } finally {
    uploading.value = false
    uploadController = null
    uploadRef.value?.clearFiles()
  }
}

function cancelUpload() { uploadController?.abort() }

async function openPreflight(row) {
  if (upgradeLocked.value) return ElMessage.warning('已有升级任务在执行，请等待任务结束')
  if (!packageVerificationReady.value) return ElMessage.error('升级包验签能力未就绪')
  Object.assign(preflight, { visible: true, loading: true, error: '', package: row, result: null, checks: [], reason: '', changeTicket: '' })
  const { controller, config } = startTimedUpgradeRequest('preflight')
  try {
    const result = await getUpgradePackagePreflight(packageId(row), { silent: true, ...config })
    preflight.result = result || {}
    preflight.checks = normalizeChecks(result)
  } catch (error) {
    const failure = getRequestFailureState(error, '生产预检请求')
    if (failure) handleUpgradeRequestFailure(error, '生产预检请求')
    preflight.error = failure?.message || error.response?.data?.message || error.message || '生产预检失败'
  } finally {
    preflight.loading = false
    finishTimedUpgradeRequest('preflight', controller)
  }
}

function resetConfirmation(data) {
  Object.assign(confirmation, { visible: true, loading: false, password: '', confirmation: '', reason: '', changeTicket: '', target: null, ...data })
}

function prepareExecution() {
  if (!preflightPassed.value || !preflight.package || upgradeLocked.value) return
  resetConfirmation({
    type: 'execute', title: `升级到 ${packageTargetVersion(preflight.package)}`,
    warning: '即将在当前节点执行生产升级。期间 Web 服务会重启，请勿重复提交或关闭设备。',
    phrase: 'EXECUTE_UPGRADE', target: preflight.package, reason: preflight.reason, changeTicket: preflight.changeTicket
  })
}

function preparePackageDelete(row) {
  if (upgradeLocked.value) return
  resetConfirmation({ type: 'delete', title: '删除升级包', warning: `将删除升级包 ${row.displayName || row.name}，此操作不可撤销。`, phrase: 'DELETE_UPGRADE_PACKAGE', target: row })
}

function prepareRollback(job) {
  if (!canRollback(job) || upgradeLocked.value) return
  resetConfirmation({
    type: 'rollback', title: `人工回滚任务 ${jobId(job)}`,
    warning: `将把平台从 ${job.targetVersion || '--'} 回滚至 ${job.fromVersion || '原版本'}，服务将再次重启。`,
    phrase: 'ROLLBACK_UPGRADE', target: job
  })
}

function registerJob(result) {
  const source = result?.job || result || {}
  const id = jobId(source) || result?.jobId
  if (!id) return
  const next = { ...source, jobId: id, status: source.status || 'QUEUED' }
  upgradeJobs.value = [next, ...upgradeJobs.value.filter(item => jobId(item) !== id)]
  selectedJobId.value = id
  jobDetail.value = next
  jobStateCache.set(id, jobStatus(next))
  sessionStorage.setItem('sec_maintenance_active_tab', 'upgrade')
}

async function submitConfirmation() {
  if (!confirmationReady.value || confirmation.loading) return
  confirmation.loading = true
  try {
    const credentials = { password: confirmation.password, confirmation: confirmation.confirmation }
    if (confirmation.type === 'execute') {
      const result = await executeOfflineUpgrade(packageId(confirmation.target), {
        ...credentials, reason: confirmation.reason.trim(), changeTicket: confirmation.changeTicket.trim()
      }, { silent: true })
      registerJob(result)
      preflight.visible = false
      ElMessage.success('升级任务已创建，页面将自动跟踪执行进度')
    } else if (confirmation.type === 'rollback') {
      const result = await rollbackUpgradeJob(jobId(confirmation.target), {
        ...credentials, reason: confirmation.reason.trim(), changeTicket: confirmation.changeTicket.trim()
      }, { silent: true })
      registerJob(result)
      ElMessage.success('人工回滚任务已创建')
    } else {
      await deleteUpgradePackage(packageId(confirmation.target), credentials)
      await loadPackages(true)
      ElMessage.success('升级包已删除')
    }
    confirmation.visible = false
    void pollUpgradeState(true)
  } catch (error) {
    const uncertain = ['ERR_NETWORK', 'ECONNABORTED', 'ETIMEDOUT'].includes(error?.code) || navigator.onLine === false
    if (uncertain && ['execute', 'rollback'].includes(confirmation.type)) {
      confirmation.visible = false
      reconnecting.value = true
      reconnectAttempts.value = Math.max(1, reconnectAttempts.value)
      ElMessage.warning('操作响应中断，系统将先自动核对任务状态，请勿重复提交')
      void pollUpgradeState(true)
    } else ElMessage.error(error.response?.data?.message || error.message || '高危操作执行失败')
  } finally {
    confirmation.loading = false
    confirmation.password = ''
    confirmation.confirmation = ''
  }
}

function normalizeLogs(logs) {
  if (!logs) return []
  const list = Array.isArray(logs) ? logs : String(logs).split(/\r?\n/).filter(Boolean)
  return list.map(item => typeof item === 'string'
    ? { time: '', phase: '', level: '', message: item }
    : { time: item.at || item.timestamp || item.time || item.createdAt, phase: item.phase || item.stage, level: item.level || item.status, message: item.message || item.detail || JSON.stringify(item) })
}

function phaseLabel(value) {
  const phase = String(value || '').toUpperCase()
  if (phase.includes('QUEUE')) return '等待执行'
  if (phase.includes('PREFLIGHT')) return '生产预检'
  if (phase.includes('BACKUP')) return '备份当前版本'
  if (phase.includes('VERIFY_REQUEST')) return '校验升级请求'
  if (phase.includes('VERIFY_SIGNATURE')) return '验证签名与制品哈希'
  if (phase.includes('PREPARE_RELEASE')) return '准备不可变发布版本'
  if (phase.includes('PRE_ACTIVATE')) return '版本切换前检查'
  if (phase === 'ACTIVATE') return '原子切换当前版本'
  if (phase.includes('INSTALL') || phase.includes('DEPLOY')) return '安装新版本'
  if (phase.includes('RESTART')) return '重启平台服务'
  if (phase.includes('HEALTH')) return '后端、代理与 Web 健康检查'
  if (phase.includes('AUTO_ROLLBACK')) return '升级异常，正在自动回滚'
  if (phase.includes('ROLLBACK')) return '执行回滚'
  if (phase.includes('COMPLETE') || phase.includes('SUCCESS')) return '执行完成'
  return value || '等待状态上报'
}

function phaseStep(job) {
  const status = jobStatus(job)
  if (['SUCCEEDED', 'ROLLED_BACK'].includes(status)) return 6
  const phase = String(job?.phase || '').toUpperCase()
  if (phase.includes('VERIFY') || phase.includes('BACKUP')) return 1
  if (phase.includes('PREPARE') || phase.includes('INSTALL') || phase.includes('DEPLOY')) return 2
  if (phase === 'ACTIVATE' || phase.includes('PRE_ACTIVATE')) return 3
  if (phase.includes('RESTART') || phase.includes('HEALTH') || phase.includes('ROLLBACK')) return 4
  if (phase.includes('COMPLETE') || TERMINAL_STATES.has(status)) return 5
  return 0
}

function jobProgress(job) {
  const value = Number(job?.progress)
  if (Number.isFinite(value)) return Math.max(0, Math.min(100, Math.round(value)))
  return Math.min(100, Math.round(phaseStep(job) / 5 * 100))
}

function progressStatus(job) {
  const status = jobStatus(job)
  if (['FAILED', 'ROLLBACK_FAILED'].includes(status)) return 'exception'
  if (['SUCCEEDED', 'ROLLED_BACK'].includes(status)) return 'success'
  return undefined
}

function timelineType(item) {
  const level = String(item?.level || item?.status || '').toUpperCase()
  if (['ERROR', 'FAIL', 'FAILED'].includes(level)) return 'danger'
  if (['WARN', 'WARNING'].includes(level) || String(item.phase || '').toUpperCase().includes('ROLLBACK')) return 'warning'
  if (['SUCCESS', 'SUCCEEDED', 'PASS', 'PASSED'].includes(level)) return 'success'
  return 'primary'
}

function canRollback(job) {
  const isInstall = String(job?.type || 'INSTALL').toUpperCase() === 'INSTALL'
  const isCurrentSuccess = jobStatus(job) !== 'SUCCEEDED'
    || normalizeVersion(job?.targetVersion) === normalizeVersion(capabilities.currentVersion || props.status.productVersion)
  return rollbackSupported.value && isInstall && isCurrentSuccess
    && ['SUCCEEDED', 'FAILED', 'ROLLBACK_FAILED'].includes(jobStatus(job))
    && job?.rollbackAvailable !== false && Boolean(job?.previousRelease)
}

function normalizeVersion(value) {
  return String(value || '').trim().replace(/^[vV]/, '').toLowerCase()
}

function observeJob(job) {
  const id = jobId(job)
  const current = jobStatus(job)
  if (!id || !current) return
  const previous = jobStateCache.get(id)
  jobStateCache.set(id, current)
  if (!previous || previous === current || !TERMINAL_STATES.has(current)) return
  void handleTerminalTransition(job, current)
}

async function handleTerminalTransition(job, statusCode) {
  await Promise.allSettled([loadPackages(true), loadCapabilities(true)])
  emit('refresh-status')
  if (statusCode === 'SUCCEEDED' && String(job?.type || '').toUpperCase() === 'ROLLBACK') ElMessage.success('人工回滚成功，即将刷新页面加载已回退版本')
  else if (statusCode === 'SUCCEEDED') ElMessage.success('软件升级成功，即将刷新页面加载新版本')
  else if (statusCode === 'ROLLED_BACK') ElMessage.warning('升级未完成，平台已回滚至原版本，即将刷新页面')
  else if (statusCode === 'ROLLBACK_FAILED') ElMessage.error('升级回滚失败，请立即查看任务日志并人工处置')
  else ElMessage.error('软件升级失败，请查看任务日志或执行人工回滚')
  if (['SUCCEEDED', 'ROLLED_BACK'].includes(statusCode)) {
    clearTimeout(reloadTimer)
    reloadTimer = setTimeout(reloadApplication, 2200)
  }
}

async function loadJobDetail(id, silent = true, config = {}) {
  if (!id) return
  const timedRequest = config.signal ? null : startTimedUpgradeRequest('jobs')
  const requestConfig = timedRequest?.config || config
  try {
    const detail = await getUpgradeJob(id, { silent, ...requestConfig })
    jobDetail.value = detail
    const index = upgradeJobs.value.findIndex(item => jobId(item) === id)
    if (index >= 0) upgradeJobs.value.splice(index, 1, { ...upgradeJobs.value[index], ...detail })
    observeJob(detail)
  } catch (error) {
    handleUpgradeRequestFailure(error, '升级状态请求')
    throw error
  } finally {
    if (timedRequest) finishTimedUpgradeRequest('jobs', timedRequest.controller)
  }
}

async function loadJobs(silent = true) {
  jobsLoading.value = !silent
  const { controller, config } = startTimedUpgradeRequest('jobs')
  try {
    const result = await getUpgradeJobs({ silent, ...config })
    const next = unwrapList(result, 'jobs')
    upgradeJobs.value = next
    next.forEach(observeJob)
    const active = next.find(item => ACTIVE_STATES.has(jobStatus(item)))
    if (active) selectedJobId.value = jobId(active)
    else if (!selectedJobId.value || !next.some(item => jobId(item) === selectedJobId.value)) selectedJobId.value = jobId(next[0])
    if (selectedJobId.value) await loadJobDetail(selectedJobId.value, silent, config)
    else jobDetail.value = null
  } catch (error) {
    handleUpgradeRequestFailure(error, '升级状态请求')
    throw error
  } finally {
    jobsLoading.value = false
    finishTimedUpgradeRequest('jobs', controller)
  }
}

async function pollUpgradeState(silent = true) {
  if (pollInFlight) return
  pollInFlight = true
  try {
    await loadJobs(silent)
    reconnecting.value = false
    reconnectAttempts.value = 0
  } catch (error) {
    if (getRequestFailureState(error, '升级状态请求')) return
    if (upgradeLocked.value || reconnecting.value) {
      reconnecting.value = true
      reconnectAttempts.value += 1
    } else if (!silent) {
      ElMessage.error(error.response?.data?.message || error.message || '获取升级任务失败')
    }
  } finally {
    pollInFlight = false
  }
}

async function selectJob(job) {
  selectedJobId.value = jobId(job)
  jobDetail.value = job
  try { await loadJobDetail(selectedJobId.value, false) } catch { /* 全局请求层已提示 */ }
}

function reloadApplication() {
  sessionStorage.setItem('sec_maintenance_active_tab', 'upgrade')
  window.location.reload()
}

onMounted(async () => {
  const results = await Promise.allSettled([loadCapabilities(), loadPackages(), loadJobs(false)])
  if (results.every(item => item.status === 'rejected')) ElMessage.error('升级模块暂时不可用')
  if (!disposed && !pollingStopped) pollTimer = setInterval(() => { void pollUpgradeState(true) }, 3000)
})

onBeforeUnmount(() => {
  disposed = true
  clearInterval(pollTimer)
  clearTimeout(reloadTimer)
  uploadController?.abort()
  upgradeRequestControllers.forEach(controller => controller.abort())
  upgradeRequestControllers.clear()
})
</script>

<style scoped>
.software-upgrade{min-width:0}.reconnect-alert{margin-bottom:14px}.upgrade-layout{display:grid;grid-template-columns:minmax(0,1fr) 280px;gap:14px}.upgrade-body{padding:18px}.capability-strip{display:grid;grid-template-columns:repeat(4,1fr);gap:1px;margin-bottom:15px;border:1px solid #e8e8ee;border-radius:8px;overflow:hidden;background:#e8e8ee}.capability-strip span{display:flex;flex-direction:column;gap:3px;padding:11px 13px;background:#fafafd}.capability-strip b{color:#4b4f5a;font-size:10px}.capability-strip small{color:#9a9ea8;font-size:8px}.upgrade-body ol{margin:0 0 15px;padding-left:18px;color:#747985;font-size:9px;line-height:1.9}.upgrade-body :deep(.el-upload-dragger){padding:34px;background:#fafaff}.upgrade-body :deep(.el-upload.is-disabled .el-upload-dragger){cursor:not-allowed;opacity:.62}.upload-icon{font-size:30px;color:var(--primary)}.upgrade-body :deep(.el-upload small){display:block;margin-top:5px;color:#a1a4ae;font-size:8px}.upload-progress{display:grid;grid-template-columns:1fr auto;align-items:center;gap:7px;margin-top:13px;padding:12px;border:1px solid #e5e5ed;border-radius:8px;background:#fafafd}.upload-progress>div{grid-column:1/-1;display:flex;justify-content:space-between;color:#676b76;font-size:9px}.upload-progress .el-progress{min-width:0}.version-card{border:1px solid #e6e8ee;border-radius:9px;background:#fff}.version-card header{height:53px;display:flex;align-items:center;gap:8px;padding:0 17px;border-bottom:1px solid #ececf1}.version-card header strong{font-size:11px}.version-card>div{display:grid;grid-template-columns:1fr;gap:5px;padding:16px 20px}.version-card small{margin-top:6px;color:#a0a3ad;font-size:8px}.version-card b{overflow:hidden;color:#424650;font:10px monospace;text-overflow:ellipsis;white-space:nowrap}.package-name{color:#3e424c;font-size:10px}.package-detail{display:grid;grid-template-columns:repeat(3,minmax(0,1fr));gap:13px;padding:8px 44px 15px}.package-detail>div{display:flex;min-width:0;flex-direction:column;gap:5px}.package-detail .wide{grid-column:1/-1}.package-detail small{color:#9b9fa9;font-size:8px}.package-detail strong,.package-detail code{overflow:hidden;color:#4d515c;font-size:9px;text-overflow:ellipsis;white-space:nowrap}.package-detail p{margin:0;color:#6e727d;font-size:9px;line-height:1.7}.state-pill{display:inline-flex;align-items:center;gap:6px;color:#747985;font-size:9px}.state-pill i{width:6px;height:6px;border-radius:50%;background:currentColor}.state-pill.verified,.state-pill.succeeded{color:#26966c}.state-pill.queued{color:#b17b2d}.state-pill.running{color:#5a55d9}.state-pill.failed{color:#d05260}.state-pill.rolled-back{color:#c1812e}.state-pill.large{padding:6px 10px;border-radius:13px;background:#f3f3f8;font-weight:600}.job-card{padding:20px}.job-heading{display:flex;align-items:flex-start;justify-content:space-between;gap:18px}.job-heading>div{display:flex;min-width:0;flex-direction:column;gap:5px}.job-heading small{color:#999da8;font:8px monospace}.job-heading strong{color:#333743;font:16px monospace}.job-heading strong i{padding:0 6px;color:var(--primary);font-style:normal}.job-heading p{margin:0;color:#858995;font-size:9px}.job-meta{display:grid;grid-template-columns:repeat(4,1fr);gap:10px;margin:17px 0;padding:12px;border:1px solid #ececf2;border-radius:8px;background:#fafafd}.job-meta span{display:flex;min-width:0;flex-direction:column;gap:4px}.job-meta small{color:#a0a4ae;font-size:8px}.job-meta b{overflow:hidden;color:#565a66;font-size:9px;text-overflow:ellipsis;white-space:nowrap}.job-progress{margin:18px 0}.job-progress>div{display:flex;justify-content:space-between;margin-bottom:7px;color:#676b76;font-size:9px}.phase-steps{margin:24px 0}.phase-steps :deep(.el-step__title){font-size:9px}.job-actions{display:flex;justify-content:flex-end;gap:8px;margin-top:8px}.job-logs{margin-top:18px;border-top:1px dashed #e3e5eb;padding-top:15px}.job-logs>header{display:flex;justify-content:space-between;margin-bottom:15px}.job-logs header strong{font-size:10px}.job-logs header small{color:#999da8;font-size:8px}.job-logs :deep(.el-timeline){max-height:280px;overflow:auto;padding-right:10px}.job-logs :deep(.el-timeline-item__timestamp){font-size:8px}.job-logs b{font-size:9px}.job-logs p{margin:4px 0 0;color:#777b86;font-size:9px;line-height:1.6}.preflight-dialog{min-height:240px}.version-change{display:flex;align-items:center;gap:14px;padding:14px;margin-bottom:16px;border:1px solid #e6e6ee;border-radius:9px;background:#fafafd}.version-change span{display:flex;flex-direction:column;gap:4px}.version-change span:nth-child(3){flex:1}.version-change small{color:#999da8;font-size:8px}.version-change b{font:13px monospace}.version-change>i{color:var(--primary);font-style:normal}.preflight-checks{display:grid;gap:8px;margin-bottom:18px}.preflight-checks article{display:flex;align-items:flex-start;gap:11px;padding:11px 13px;border:1px solid #e5e7ec;border-radius:8px}.preflight-checks article>span{min-width:38px;padding:3px 6px;border-radius:10px;color:#fff;background:#8c909a;text-align:center;font-size:8px}.preflight-checks article.pass>span{background:#2b9f73}.preflight-checks article.warn>span{background:#c58a35}.preflight-checks article.fail{border-color:#f0d4d8;background:#fffafb}.preflight-checks article.fail>span{background:#d05260}.preflight-checks article div{display:flex;flex-direction:column;gap:4px}.preflight-checks strong{font-size:10px}.preflight-checks p{margin:0;color:#858995;font-size:8px}.change-form,.confirmation-form{display:grid;gap:14px;margin-top:17px}.change-form label,.confirmation-form label{display:grid;gap:7px;color:#606571;font-size:9px}.change-form em{color:#d34f5d;font-style:normal}.confirmation-form label>b{color:#d34f5d;font-family:monospace}@media(max-width:1300px){.upgrade-layout{grid-template-columns:1fr}.job-meta{grid-template-columns:1fr 1fr}}@media(max-width:900px){.capability-strip,.package-detail,.job-meta{grid-template-columns:1fr}.package-detail .wide{grid-column:auto}.job-heading{align-items:flex-start;flex-direction:column}}
</style>
