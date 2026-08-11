<template>
  <div>
    <PageHeader kicker="SKILL PACKAGES" title="Skill 管理" description="查看、下载和管理由接口调试或自动化运行生成的可复用 Skill 包" />

    <section class="panel toolbar-panel">
      <div class="toolbar-title"><span>Skill 列表</span><small>GENERATED PACKAGES</small></div>
      <el-input v-model="query.keyword" clearable placeholder="搜索 Skill 名称" style="width:240px" @keyup.enter="search">
        <template #prefix><el-icon><Search /></el-icon></template>
      </el-input>
      <el-select v-model="query.sourceType" clearable placeholder="全部来源" style="width:150px" @change="search">
        <el-option v-for="item in sourceTypes" :key="item.value" :label="item.label" :value="item.value" />
      </el-select>
      <el-button class="soft-button" @click="search">查询</el-button>
      <span class="toolbar-spacer"></span><span class="result-count">共 {{ total }} 个 Skill</span>
    </section>

    <section class="panel table-panel">
      <el-table v-loading="loading" :data="rows" row-key="id">
        <el-table-column prop="skillName" label="Skill 名称" min-width="190" show-overflow-tooltip />
        <el-table-column label="来源" width="116"><template #default="{ row }"><el-tag size="small" effect="plain">{{ sourceLabel(row.sourceType) }}</el-tag></template></el-table-column>
        <el-table-column prop="protocol" label="协议" width="88"><template #default="{ row }"><span class="protocol">{{ row.protocol || '--' }}</span></template></el-table-column>
        <el-table-column prop="sourceId" label="来源 ID" width="100"><template #default="{ row }">{{ row.sourceId || '--' }}</template></el-table-column>
        <el-table-column prop="operator" label="操作人" width="110"><template #default="{ row }">{{ row.operator || '--' }}</template></el-table-column>
        <el-table-column label="更新时间" min-width="150"><template #default="{ row }">{{ row.updateTime || row.updatedAt || '--' }}</template></el-table-column>
        <el-table-column label="操作" width="180" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="openDetail(row)">详情</el-button>
            <el-button link @click="download(row)">下载</el-button>
            <el-button v-if="isAdmin" link type="danger" @click="remove(row)">删除</el-button>
          </template>
        </el-table-column>
        <template #empty><LuxEmpty title="暂无生成的 Skill" description="完成接口调试或自动化运行后，可以生成可下载的 Skill 包" /></template>
      </el-table>
      <el-pagination
        v-model:current-page="query.pageNum"
        v-model:page-size="query.pageSize"
        :page-sizes="[10, 20, 50, 100]"
        :total="total"
        layout="total, sizes, prev, pager, next"
        @size-change="changePageSize"
        @current-change="load"
      />
    </section>

    <el-drawer v-model="drawer" title="Skill 详情" size="680px" append-to-body>
      <template v-if="detail">
        <div class="detail-meta">
          <div><small>SKILL NAME</small><strong>{{ detail.skillName }}</strong></div>
          <div><small>SOURCE</small><strong>{{ sourceLabel(detail.sourceType) }} · {{ detail.sourceId }}</strong></div>
          <div><small>PROTOCOL</small><strong>{{ detail.protocol || '--' }}</strong></div>
          <div><small>OPERATOR</small><strong>{{ detail.operator || '--' }}</strong></div>
        </div>
        <p v-if="detail.description" class="description">{{ detail.description }}</p>
        <section class="detail-section">
          <div class="section-title"><span>文件预览</span><small>只读</small></div>
          <div v-if="fileNames.length" class="file-preview">
            <div class="file-list"><el-button v-for="name in fileNames" :key="name" :class="{ active: selectedFile === name }" text @click="selectedFile = name">{{ name }}</el-button></div>
            <pre>{{ selectedFileContent }}</pre>
          </div>
          <el-empty v-else description="没有可预览的文件" :image-size="70" />
        </section>
        <section class="detail-section">
          <div class="section-title"><span>环境变量</span><small>仅变量名，不包含敏感值</small></div>
          <div v-if="detail.environmentVariables?.length" class="environment-list"><code v-for="name in detail.environmentVariables" :key="name">{{ name }}</code></div>
          <el-empty v-else description="此 Skill 不需要环境变量" :image-size="70" />
        </section>
      </template>
    </el-drawer>
  </div>
</template>

<script setup>
import { Search } from '@element-plus/icons-vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { computed, onMounted, reactive, ref } from 'vue'
import { deleteSkill, downloadSkill, getSkill, getSkills } from '../../api/skill'
import LuxEmpty from '../../components/LuxEmpty.vue'
import PageHeader from '../../components/PageHeader.vue'
import { useAuthStore } from '../../store/auth'

const sourceTypes = [
  { value: 'MANUAL_DEBUG', label: '手工调试' },
  { value: 'AUTOMATION_RUN', label: '自动化运行' }
]
const sourceLabel = sourceType => sourceTypes.find(item => item.value === sourceType)?.label || sourceType || '--'
const auth = useAuthStore()
const query = reactive({ keyword: '', sourceType: '', pageNum: 1, pageSize: 20 })
const rows = ref([])
const total = ref(0)
const loading = ref(false)
const drawer = ref(false)
const detail = ref(null)
const selectedFile = ref('')
const isAdmin = computed(() => Array.isArray(auth.user?.roles) && auth.user.roles.includes('ADMIN'))
const fileNames = computed(() => Object.keys(detail.value?.files || {}))
const selectedFileContent = computed(() => detail.value?.files?.[selectedFile.value] || '')

const load = async () => {
  loading.value = true
  try {
    const data = await getSkills(query)
    rows.value = data.list || []
    total.value = data.total || 0
  } finally {
    loading.value = false
  }
}
const search = () => {
  query.pageNum = 1
  load()
}
const changePageSize = () => {
  query.pageNum = 1
  load()
}
const openDetail = async row => {
  detail.value = await getSkill(row.id)
  selectedFile.value = Object.keys(detail.value.files || {})[0] || ''
  drawer.value = true
}
const download = async row => {
  const response = await downloadSkill(row.id)
  const blob = response.data instanceof Blob ? response.data : new Blob([response.data], { type: 'application/zip' })
  const link = document.createElement('a')
  const url = URL.createObjectURL(blob)
  link.href = url
  link.download = `${row.skillName || 'skill'}.zip`
  link.click()
  URL.revokeObjectURL(url)
}
const remove = async row => {
  if (!isAdmin.value) return
  try {
    await ElMessageBox.confirm(`确认删除 Skill “${row.skillName}” 吗？删除后不可恢复。`, '删除 Skill', {
      confirmButtonText: '确认删除', cancelButtonText: '取消', type: 'warning'
    })
    await deleteSkill(row.id)
    ElMessage.success('Skill 已删除')
    if (rows.value.length === 1 && query.pageNum > 1) query.pageNum--
    await load()
  } catch (error) {
    if (error !== 'cancel' && error !== 'close') ElMessage.error('删除失败，请稍后重试')
  }
}

onMounted(load)
</script>

<style scoped lang="scss">
.toolbar-title{min-width:106px;display:flex;flex-direction:column;gap:3px;padding-right:16px;border-right:1px solid #ececf1;span{color:#4f5360;font-size:10px}small{color:#a1a4ad;font:6px Inter;letter-spacing:.12em}}
.toolbar-spacer{flex:1}.result-count{color:#898d98;font-size:8px}.table-panel{padding:16px}.protocol{display:inline-flex;padding:3px 7px;border-radius:4px;color:#5b55e7;background:#efefff;font:9px monospace}
.detail-meta{display:grid;grid-template-columns:1fr 1fr;gap:10px;padding:14px;border:1px solid #e8e8ef;border-radius:9px;background:#fafafd;>div{display:flex;flex-direction:column;gap:4px;min-width:0}small{color:#9a9da7;font:7px Inter;letter-spacing:.1em}strong{color:#4a4e59;font-size:10px;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}}
.description{margin:14px 0;color:#737783;font-size:10px;line-height:1.7}.detail-section{margin-top:18px}.section-title{display:flex;align-items:center;justify-content:space-between;margin-bottom:8px;span{color:#4d515d;font-size:11px;font-weight:600}small{color:#989ca7;font-size:8px}}
.file-preview{display:grid;grid-template-columns:155px minmax(0,1fr);min-height:260px;border:1px solid #e7e7ed;border-radius:9px;overflow:hidden}.file-list{display:flex;flex-direction:column;padding:6px;border-right:1px solid #e7e7ed;background:#fafafd;:deep(.el-button){justify-content:flex-start;height:31px;margin:0;padding:0 8px;color:#6e7280;font:9px monospace;text-align:left;&.active{color:var(--primary);background:#efefff}}}pre{margin:0;padding:13px;overflow:auto;color:#4a4e59;background:#fff;font:9px/1.65 Consolas,monospace;white-space:pre-wrap;word-break:break-word}.environment-list{display:flex;flex-wrap:wrap;gap:7px;padding:12px;border:1px solid #e7e7ed;border-radius:9px;background:#fafafd}code{padding:4px 7px;border-radius:4px;color:#5b55e7;background:#efefff;font-size:9px}
</style>
