<template>
  <div class="dashboard">
    <PageHeader
      kicker="PLATFORM RUNTIME OVERVIEW"
      title="平台运行总览"
      description="聚合平台模块、资源配置、自动化执行与系统状态，帮助快速掌握当前运行情况"
    >
      <div class="range-chip">
        <el-icon><Calendar /></el-icon>
        <span>最后刷新 {{ lastUpdated || '尚未刷新' }}</span>
      </div>
      <el-button class="premium-button" :loading="loading" @click="load">
        <el-icon><Refresh /></el-icon>刷新数据
      </el-button>
    </PageHeader>

    <section class="posture panel">
      <div class="status-score">
        <span>{{ healthCode }}</span>
        <div>
          <small>平台状态</small>
          <strong>{{ healthLabel }}</strong>
        </div>
      </div>
      <div class="posture-copy">
        <span class="running" :class="statusClass"><i></i>{{ statusSummary }}</span>
        <h2>{{ statusHeadline }}</h2>
        <p>{{ statusDescription }}</p>
      </div>
      <div class="posture-stats">
        <div>
          <small>应用数量</small>
          <strong>{{ number(overview.applications.total) }}</strong>
          <em>已注册应用</em>
        </div>
        <div>
          <small>API 数量</small>
          <strong>{{ number(overview.apis.total) }}</strong>
          <em>已纳管接口</em>
        </div>
        <div>
          <small>今日通过率</small>
          <strong>{{ overview.automation.passRate }}<sup>%</sup></strong>
          <em>自动化测试</em>
        </div>
      </div>
    </section>

    <section class="cards">
      <article
        v-for="item in cards"
        :key="item.label"
        class="panel panel-hover metric-card"
        :style="{ '--tone': item.color, '--tone-soft': item.soft }"
      >
        <div class="metric-top">
          <span class="metric-icon"><el-icon><component :is="item.icon" /></el-icon></span>
          <span class="metric-code">{{ item.code }}</span>
        </div>
        <div class="metric-value">{{ number(item.value) }}</div>
        <p>{{ item.label }}</p>
        <div class="mini-bars">
          <i v-for="height in item.bars" :key="height" :style="{ height: `${height}%` }"></i>
        </div>
      </article>
    </section>

    <section class="grid primary-grid">
      <article v-if="isAdmin" class="panel runtime-panel">
        <div class="panel-head">
          <div>
            <strong>系统资源使用</strong>
            <small>SYSTEM RESOURCES</small>
          </div>
          <span class="status-tag" :class="statusClass">{{ healthLabel }}</span>
        </div>
        <div v-if="overview.maintenance.available" class="resource-list">
          <div v-for="item in resourceItems" :key="item.label" class="resource-item">
            <div class="resource-top">
              <span>{{ item.label }}</span>
              <strong>{{ item.value }}%</strong>
            </div>
            <div class="resource-bar">
              <i :style="{ width: `${item.value}%`, background: item.color }"></i>
            </div>
            <small>{{ item.meta }}</small>
          </div>
        </div>
        <LuxEmpty v-else title="资源状态未知" description="暂时无法读取系统资源使用情况" />
        <div class="runtime-foot">
          <div>
            <small>设备运行时间</small>
            <strong>{{ uptimeText }}</strong>
          </div>
          <div>
            <small>系统版本</small>
            <strong>{{ overview.maintenance.productVersion || '未上报' }}</strong>
          </div>
        </div>
      </article>

      <article class="panel automation-panel">
        <div class="panel-head">
          <div>
            <strong>自动化执行概况</strong>
            <small>AUTOMATION SNAPSHOT</small>
          </div>
          <span v-if="overview.automation.running" class="status-tag running">
            {{ overview.automation.running }} 个任务运行中
          </span>
        </div>
        <div class="automation-score">
          <div>
            <small>今日通过率</small>
            <strong>{{ overview.automation.passRate }}%</strong>
          </div>
          <p>基于现有场景统计今日运行结果与失败步骤，刷新后自动同步最新模块数据。</p>
        </div>
        <div class="automation-grid">
          <div>
            <small>测试场景</small>
            <strong>{{ number(overview.automation.scenarioCount) }}</strong>
          </div>
          <div>
            <small>今日运行</small>
            <strong>{{ number(overview.automation.todayRuns) }}</strong>
          </div>
          <div>
            <small>失败步骤</small>
            <strong>{{ number(overview.automation.failedSteps) }}</strong>
          </div>
          <div>
            <small>运行中</small>
            <strong>{{ number(overview.automation.running) }}</strong>
          </div>
        </div>
      </article>
    </section>

    <section class="grid bottom-grid">
      <article class="panel module-panel">
        <div class="panel-head">
          <div>
            <strong>功能模块入口</strong>
            <small>PLATFORM MODULES</small>
          </div>
        </div>
        <div class="module-grid">
          <button
            v-for="item in moduleEntries"
            :key="item.path"
            type="button"
            class="module-entry"
            @click="goTo(item.path)"
          >
            <span :style="{ color: item.color, background: item.soft }">
              <el-icon><component :is="item.icon" /></el-icon>
            </span>
            <div>
              <strong>{{ item.title }}</strong>
              <small>{{ item.description }}</small>
            </div>
          </button>
        </div>
      </article>

      <article class="panel logs-panel">
        <div class="panel-head">
          <div>
            <strong>最近操作记录</strong>
            <small>RECENT OPERATIONS</small>
          </div>
          <span class="status-tag neutral">{{ number(overview.operations.length) }} 条</span>
        </div>
        <div v-if="overview.operations.length" class="log-list">
          <article v-for="item in overview.operations" :key="`${item.time}-${item.feature}-${item.action}`" class="log-item">
            <div class="log-main">
              <strong>{{ item.feature || '未记录功能' }}</strong>
              <p>{{ item.action || '暂无操作说明' }}</p>
            </div>
            <div class="log-meta">
              <span>{{ item.module || '平台操作' }}</span>
              <small>{{ item.time || '--' }}</small>
            </div>
          </article>
        </div>
        <LuxEmpty
          v-else
          title="暂无操作记录"
          description="执行接口调试、自动化测试或系统维护操作后，这里会显示最近记录"
        />
      </article>
    </section>
  </div>
</template>

<script setup>
import {
  Calendar,
  Collection,
  Coin,
  Connection,
  DataAnalysis,
  Document,
  Lock,
  Monitor,
  Refresh,
  Setting,
  VideoPlay
} from '@element-plus/icons-vue'
import { computed, onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { getAutomationStatistics } from '../../api/automation'
import { getApis } from '../../api/apimgr'
import { getApplications } from '../../api/resource'
import { getMaintenanceStatus, getSystemHealth } from '../../api/system'
import LuxEmpty from '../../components/LuxEmpty.vue'
import PageHeader from '../../components/PageHeader.vue'
import { useAuthStore } from '../../store/auth'
import { getOperationLogs } from '../../utils/audit'

const router = useRouter()
const auth = useAuthStore()
const loading = ref(false)
const lastUpdated = ref('')
const overview = reactive({
  applications: { total: 0 },
  apis: { total: 0 },
  automation: { scenarioCount: 0, todayRuns: 0, passRate: 0, failedSteps: 0, running: 0 },
  health: { status: 'UNKNOWN' },
  maintenance: {
    available: false,
    cpuPercent: 0,
    memoryPercent: 0,
    diskPercent: 0,
    processors: 0,
    totalMemoryBytes: 0,
    totalDiskBytes: 0,
    uptimeSeconds: 0,
    productVersion: ''
  },
  operations: []
})

const number = value => Number(value || 0).toLocaleString()
const clampPercent = value => Math.max(0, Math.min(100, Number(value || 0)))
const formatDateTime = value => new Date(value).toLocaleString('zh-CN', { hour12: false })
const formatBytes = value => {
  const size = Number(value || 0)
  if (!size) return '未上报'
  const units = ['B', 'KB', 'MB', 'GB', 'TB']
  let next = size
  let index = 0
  while (next >= 1024 && index < units.length - 1) {
    next /= 1024
    index += 1
  }
  return `${next >= 100 || index === 0 ? next.toFixed(0) : next.toFixed(1)} ${units[index]}`
}
const formatUptime = value => {
  const total = Number(value || 0)
  if (!total) return '未上报'
  const days = Math.floor(total / 86400)
  const hours = Math.floor((total % 86400) / 3600)
  const minutes = Math.floor((total % 3600) / 60)
  if (days) return `${days} 天 ${hours} 小时`
  if (hours) return `${hours} 小时 ${minutes} 分钟`
  return `${minutes || 0} 分钟`
}

const isAdmin = computed(() => Array.isArray(auth.user?.roles) && auth.user.roles.includes('ADMIN'))
const healthLabel = computed(() => {
  if (overview.health.status === 'UP') return '健康'
  if (overview.health.status === 'DOWN') return '异常'
  return '未知'
})
const healthCode = computed(() => {
  if (overview.health.status === 'UP') return 'UP'
  if (overview.health.status === 'DOWN') return 'DOWN'
  return '--'
})
const statusClass = computed(() => {
  if (overview.health.status === 'UP') return 'online'
  if (overview.health.status === 'DOWN') return 'offline'
  return 'neutral'
})
const statusSummary = computed(() => {
  if (overview.health.status === 'UP') return '平台核心服务运行正常'
  if (overview.health.status === 'DOWN') return '检测到平台服务异常'
  return '平台状态尚未确认'
})
const statusHeadline = computed(() => {
  if (overview.health.status === 'UP') return '当前平台可稳定提供接口、资源与自动化能力'
  if (overview.health.status === 'DOWN') return '建议优先检查系统维护页中的服务与设备状态'
  return '当前仅展示已获取到的模块概况，系统状态等待下一次刷新'
})
const statusDescription = computed(() => {
  if (overview.health.status === 'UP') return '应用、接口和自动化模块可继续协同工作，当前总览已切换为平台运行视角。'
  if (overview.health.status === 'DOWN') return '资源使用与操作记录仍会继续展示，便于在服务异常时快速定位影响范围。'
  return '如果部分统计接口暂时不可用，总览会保留其余模块数据，并在后续刷新时补全。'
})
const cards = computed(() => [
  {
    label: '应用资源数量',
    code: 'APPLICATIONS',
    value: overview.applications.total,
    color: '#5b55e7',
    soft: '#efefff',
    icon: Collection,
    bars: [24, 40, 35, 52, 46, 72, 61, 86, 58, 42]
  },
  {
    label: 'API 接口数量',
    code: 'API CATALOG',
    value: overview.apis.total,
    color: '#27a875',
    soft: '#eaf8f2',
    icon: Connection,
    bars: [18, 24, 33, 39, 44, 53, 60, 68, 74, 82]
  },
  {
    label: '自动化测试场景',
    code: 'TEST SCENARIOS',
    value: overview.automation.scenarioCount,
    color: '#d9922f',
    soft: '#fff7e9',
    icon: DataAnalysis,
    bars: [15, 18, 26, 31, 37, 46, 49, 58, 63, 70]
  },
  {
    label: '今日测试运行',
    code: 'TODAY RUNS',
    value: overview.automation.todayRuns,
    color: '#4d83f2',
    soft: '#eef4ff',
    icon: Monitor,
    bars: [12, 20, 28, 34, 42, 50, 58, 64, 71, 78]
  }
])
const resourceItems = computed(() => [
  {
    label: 'CPU 使用率',
    value: clampPercent(overview.maintenance.cpuPercent),
    meta: `${overview.maintenance.processors || 0} 核`,
    color: '#5b55e7'
  },
  {
    label: '内存使用率',
    value: clampPercent(overview.maintenance.memoryPercent),
    meta: formatBytes(overview.maintenance.totalMemoryBytes),
    color: '#27a875'
  },
  {
    label: '磁盘使用率',
    value: clampPercent(overview.maintenance.diskPercent),
    meta: formatBytes(overview.maintenance.totalDiskBytes),
    color: '#d9922f'
  }
])
const uptimeText = computed(() => formatUptime(overview.maintenance.uptimeSeconds))
const moduleEntries = computed(() => {
  const items = [
    { path: '/debug', title: '接口调试', description: '进入调试台测试接口连通性与参数配置', icon: Connection, color: '#5b55e7', soft: '#efefff' },
    { path: '/automation', title: '自动化测试', description: '查看场景运行与今日执行统计', icon: VideoPlay, color: '#746deb', soft: '#f0efff' },
    { path: '/resources/applications', title: '应用资源', description: '管理应用、产品与对接基础信息', icon: Collection, color: '#27a875', soft: '#eaf8f2' },
    { path: '/apis', title: 'API 管理', description: '维护接口目录、状态与导入结果', icon: Coin, color: '#d9922f', soft: '#fff7e9' },
    { path: '/resources/accounts', title: '账号资源', description: '查看账号类资源配置与使用入口', icon: Lock, color: '#4d83f2', soft: '#eef4ff' },
    { path: '/resources/files', title: '文件资源', description: '进入文件资源页管理上传与引用内容', icon: Document, color: '#a06de6', soft: '#f5efff' }
  ]
  if (isAdmin.value) {
    items.push({
      path: '/system/maintenance',
      title: '系统维护',
      description: '检查设备状态、时间同步、升级与维护能力',
      icon: Setting,
      color: '#da6370',
      soft: '#fdeef1'
    })
  }
  return items
})

const load = async () => {
  loading.value = true
  try {
    const [applicationsResult, apisResult, automationResult, healthResult, maintenanceResult] = await Promise.allSettled([
      getApplications({ pageNum: 1, pageSize: 1 }),
      getApis({ pageNum: 1, pageSize: 1 }),
      getAutomationStatistics(),
      getSystemHealth(),
      getMaintenanceStatus()
    ])

    if (applicationsResult.status === 'fulfilled') {
      overview.applications.total = Number(applicationsResult.value?.total || 0)
    }
    if (apisResult.status === 'fulfilled') {
      overview.apis.total = Number(apisResult.value?.total || 0)
    }
    if (automationResult.status === 'fulfilled') {
      Object.assign(overview.automation, {
        scenarioCount: Number(automationResult.value?.scenarioCount || 0),
        todayRuns: Number(automationResult.value?.todayRuns || 0),
        passRate: Number(automationResult.value?.passRate || 0),
        failedSteps: Number(automationResult.value?.failedSteps || 0),
        running: Number(automationResult.value?.running || 0)
      })
    }
    if (healthResult.status === 'fulfilled') {
      overview.health.status = healthResult.value?.status || 'UNKNOWN'
    } else {
      overview.health.status = 'UNKNOWN'
    }
    if (maintenanceResult.status === 'fulfilled') {
      Object.assign(overview.maintenance, {
        available: true,
        cpuPercent: Number(maintenanceResult.value?.cpuPercent || 0),
        memoryPercent: Number(maintenanceResult.value?.memoryPercent || 0),
        diskPercent: Number(maintenanceResult.value?.diskPercent || 0),
        processors: Number(maintenanceResult.value?.processors || 0),
        totalMemoryBytes: Number(maintenanceResult.value?.totalMemoryBytes || 0),
        totalDiskBytes: Number(maintenanceResult.value?.totalDiskBytes || 0),
        uptimeSeconds: Number(maintenanceResult.value?.uptimeSeconds || 0),
        productVersion: maintenanceResult.value?.productVersion || ''
      })
    }

    try {
      overview.operations = getOperationLogs().slice(0, 6)
    } catch {
      overview.operations = []
    }
    lastUpdated.value = formatDateTime(Date.now())
  } finally {
    loading.value = false
  }
}

const goTo = path => router.push(path)

onMounted(load)
</script>

<style scoped lang="scss">
.range-chip {
  height: 38px;
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 0 12px;
  border: 1px solid var(--line);
  border-radius: 7px;
  color: #737783;
  background: #fff;
  font-size: 10px;
}

.posture {
  min-height: 132px;
  display: grid;
  grid-template-columns: 240px 1fr 420px;
  align-items: center;
  padding: 22px 28px;
  margin-bottom: 16px;
}

.status-score {
  display: flex;
  align-items: center;
  gap: 15px;
  border-right: 1px solid #ececf1;

  > span {
    width: 64px;
    height: 64px;
    display: grid;
    place-items: center;
    border: 7px solid #e9f7f1;
    border-radius: 50%;
    color: #229d6d;
    background: #fff;
    font: 18px monospace;
    font-weight: 600;
  }

  div {
    display: flex;
    flex-direction: column;
    gap: 5px;
  }

  small {
    color: #9b9ea8;
    font-size: 9px;
  }

  strong {
    color: #4d5260;
    font-size: 12px;
    font-weight: 550;
  }
}

.posture-copy {
  padding: 0 30px;

  .running {
    display: flex;
    align-items: center;
    gap: 7px;
    font-size: 9px;

    i {
      width: 6px;
      height: 6px;
      border-radius: 50%;
      background: currentColor;
    }

    &.online { color: #269d70; }
    &.offline { color: #c95763; }
    &.neutral { color: #8f939e; }
  }

  h2 {
    margin: 8px 0 5px;
    color: #1c1e28;
    font-size: 17px;
    font-weight: 620;
  }

  p {
    margin: 0;
    color: #8b8f9a;
    font-size: 10px;
    line-height: 1.8;
  }
}

.posture-stats {
  display: grid;
  grid-template-columns: repeat(3, 1fr);

  > div {
    display: flex;
    flex-direction: column;
    gap: 4px;
    padding-left: 22px;
    border-left: 1px solid #ececf1;
  }

  small {
    color: #a1a4ad;
    font-size: 8px;
  }

  strong {
    color: #252833;
    font: 20px monospace;
  }

  sup {
    color: #8b8f9a;
    font-size: 9px;
  }

  em {
    color: #a0a3ad;
    font-size: 8px;
    font-style: normal;
  }
}

.cards {
  display: grid;
  grid-template-columns: repeat(4, 1fr);
  gap: 14px;
  margin-bottom: 14px;
}

.metric-card {
  min-height: 158px;
  padding: 18px 19px;
  overflow: hidden;
}

.metric-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.metric-icon {
  width: 34px;
  height: 34px;
  display: grid;
  place-items: center;
  border-radius: 9px;
  color: var(--tone);
  background: var(--tone-soft);
}

.metric-code {
  color: #a4a7b1;
  font: 7px Inter;
  letter-spacing: .14em;
}

.metric-value {
  margin-top: 15px;
  color: #1b1d27;
  font: 28px/1 monospace;
  font-weight: 550;
}

.metric-card p {
  margin: 7px 0 0;
  color: #7c808c;
  font-size: 10px;
}

.mini-bars {
  height: 25px;
  position: absolute;
  right: 18px;
  bottom: 17px;
  display: flex;
  align-items: flex-end;
  gap: 3px;
  opacity: .42;

  i {
    width: 3px;
    min-height: 3px;
    border-radius: 3px 3px 0 0;
    background: var(--tone);
  }
}

.grid {
  display: grid;
  gap: 14px;
  margin-bottom: 14px;
}

.primary-grid {
  grid-template-columns: minmax(0, 1.25fr) minmax(320px, .75fr);
}

.bottom-grid {
  grid-template-columns: minmax(0, 1.1fr) minmax(0, .9fr);
  margin-bottom: 0;
}

.runtime-panel,
.automation-panel,
.module-panel,
.logs-panel {
  padding: 18px 20px;
}

.runtime-panel,
.automation-panel {
  min-height: 320px;
}

.module-panel,
.logs-panel {
  min-height: 300px;
}

.panel-head {
  height: 42px;
  display: flex;
  align-items: flex-start;
  justify-content: space-between;

  > div {
    display: flex;
    flex-direction: column;
    gap: 4px;
  }

  strong {
    color: #343741;
    font-size: 12px;
    font-weight: 600;
  }

  small {
    color: #a4a7b1;
    font: 7px Inter;
    letter-spacing: .14em;
  }
}

.status-tag {
  padding: 4px 7px;
  border: 1px solid #e7e7ee;
  border-radius: 4px;
  color: #9699a3;
  background: #fafafd;
  font: 7px Inter;
  letter-spacing: .08em;

  &.online {
    color: #26966b;
    border-color: #dcefe7;
    background: #f4fcf7;
  }

  &.offline {
    color: #cb5561;
    border-color: #f0d9dd;
    background: #fff8f9;
  }

  &.neutral {
    color: #8f939e;
  }

  &.running {
    color: #5f59df;
    border-color: #e5e3ff;
    background: #f5f4ff;
  }
}

.resource-list {
  display: grid;
  gap: 16px;
  margin-top: 6px;
}

.resource-item {
  display: flex;
  flex-direction: column;
  gap: 7px;
}

.resource-top {
  display: flex;
  align-items: center;
  justify-content: space-between;

  span {
    color: #4f5360;
    font-size: 10px;
  }

  strong {
    color: #2b2f3a;
    font: 14px monospace;
  }
}

.resource-bar {
  height: 8px;
  overflow: hidden;
  border-radius: 999px;
  background: #eef0f5;

  i {
    display: block;
    height: 100%;
    border-radius: inherit;
  }
}

.resource-item small {
  color: #9b9ea8;
  font-size: 8px;
}

.runtime-foot {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 12px;
  margin-top: 20px;
  padding-top: 16px;
  border-top: 1px solid #ececf1;

  > div {
    display: flex;
    flex-direction: column;
    gap: 5px;
  }

  small {
    color: #9b9ea8;
    font-size: 8px;
  }

  strong {
    color: #363a45;
    font-size: 11px;
  }
}

.automation-score {
  padding: 18px;
  margin-top: 6px;
  border: 1px solid #e5e4f5;
  border-radius: 10px;
  background: linear-gradient(135deg, #fafaff, #f5f7ff);

  div {
    display: flex;
    align-items: baseline;
    justify-content: space-between;
  }

  small {
    color: #848897;
    font-size: 9px;
  }

  strong {
    color: #5b55e7;
    font: 28px monospace;
  }

  p {
    margin: 12px 0 0;
    color: #8f939e;
    font-size: 9px;
    line-height: 1.8;
  }
}

.automation-grid {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 12px;
  margin-top: 16px;

  > div {
    min-height: 82px;
    display: flex;
    flex-direction: column;
    justify-content: center;
    gap: 5px;
    padding: 0 16px;
    border: 1px solid #ececf1;
    border-radius: 9px;
    background: #fbfbfd;
  }

  small {
    color: #969aa5;
    font-size: 8px;
  }

  strong {
    color: #292d38;
    font: 20px monospace;
  }
}

.module-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 12px;
  margin-top: 6px;
}

.module-entry {
  min-height: 92px;
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 0 14px;
  border: 1px solid #e9e9ef;
  border-radius: 9px;
  background: #fff;
  cursor: pointer;
  text-align: left;
  transition: border-color .2s ease, transform .2s ease, box-shadow .2s ease;

  &:hover {
    transform: translateY(-1px);
    border-color: #d8d9e2;
    box-shadow: 0 8px 24px rgba(26, 28, 44, .055);
  }

  > span {
    width: 36px;
    height: 36px;
    display: grid;
    place-items: center;
    flex: 0 0 36px;
    border-radius: 10px;
    font-size: 16px;
  }

  > div {
    display: flex;
    min-width: 0;
    flex-direction: column;
    gap: 4px;
  }

  strong {
    color: #3f4350;
    font-size: 10px;
  }

  small {
    color: #9a9eaa;
    font-size: 8px;
    line-height: 1.7;
  }
}

.log-list {
  display: grid;
  gap: 10px;
  margin-top: 6px;
}

.log-item {
  min-height: 68px;
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 14px;
  padding: 13px 14px;
  border: 1px solid #ececf1;
  border-radius: 9px;
  background: #fbfbfd;
}

.log-main {
  display: flex;
  min-width: 0;
  flex: 1;
  flex-direction: column;
  gap: 5px;

  strong {
    color: #40444f;
    font-size: 10px;
  }

  p {
    margin: 0;
    color: #8f939e;
    font-size: 8px;
    line-height: 1.7;
  }
}

.log-meta {
  display: flex;
  flex-direction: column;
  align-items: flex-end;
  gap: 5px;

  span {
    color: #5b55e7;
    font-size: 8px;
  }

  small {
    color: #a1a4ad;
    font-size: 8px;
    white-space: nowrap;
  }
}
</style>
