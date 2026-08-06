<template>
  <div>
    <PageHeader kicker="APPLICATION RESOURCES" title="应用资源" description="一个应用可关联多个 API，通过产品接口文档快速完成应用对接">
      <el-button class="premium-button" @click="edit()"><el-icon><Plus /></el-icon>注册应用</el-button>
    </PageHeader>

    <section class="app-overview">
      <article class="panel"><span><el-icon><Collection /></el-icon></span><div><small>应用总数</small><strong>{{ total }}</strong><em>REGISTERED APPS</em></div></article>
      <article class="panel"><span class="green"><el-icon><Link /></el-icon></span><div><small>关联接口</small><strong>{{ linkedApis }}</strong><em>LINKED APIS</em></div></article>
      <article class="panel"><span class="amber"><el-icon><CircleCheck /></el-icon></span><div><small>启用应用</small><strong>{{ activeApps }}</strong><em>ACTIVE APPS</em></div></article>
    </section>

    <section class="panel toolbar-panel">
      <div class="toolbar-title"><span>应用目录</span><small>APPLICATION CATALOG</small></div>
      <el-input v-model="query.keyword" clearable placeholder="搜索应用名称、编码或厂商" style="width:300px" @keyup.enter="load">
        <template #prefix><el-icon><Search /></el-icon></template>
      </el-input>
      <el-button class="soft-button" @click="load">查询</el-button>
      <span class="toolbar-spacer"></span><span class="result-count">共 {{ total }} 个应用</span>
    </section>

    <section class="panel table-panel">
      <el-table v-loading="loading" :data="rows">
        <el-table-column prop="appName" label="应用名称" min-width="180" />
        <el-table-column prop="appCode" label="应用编码" min-width="150" />
        <el-table-column prop="vendor" label="厂商" width="130" />
        <el-table-column prop="productType" label="产品类型" width="120" />
        <el-table-column prop="baseUrl" label="API 基础地址" min-width="230" show-overflow-tooltip />
        <el-table-column prop="apiCount" label="API 数量" width="100" />
        <el-table-column label="状态" width="90"><template #default="{row}"><span :class="['status',{off:row.status!==1}]">{{ row.status===1?'启用':'停用' }}</span></template></el-table-column>
        <el-table-column label="操作" width="285" fixed="right"><template #default="{row}">
          <el-button link type="primary" @click="openImport(row)">AI 导入接口</el-button>
          <el-button link @click="viewApis(row)">查看接口</el-button>
          <el-button link @click="edit(row)">编辑</el-button>
          <el-button link type="danger" @click="remove(row)">删除</el-button>
        </template></el-table-column>
        <template #empty><LuxEmpty title="暂无应用资源" description="注册应用后，可上传产品接口文档并由 AI 解读导入" /></template>
      </el-table>
      <el-pagination v-model:current-page="query.pageNum" v-model:page-size="query.pageSize" :total="total" :page-sizes="[10,20,50,100]" layout="total, sizes, prev, pager, next" @change="load" />
    </section>

    <el-dialog v-model="dialog" :title="form.id ? '编辑应用' : '注册应用'" width="620px">
      <el-form label-width="95px">
        <div class="form-grid">
          <el-form-item label="应用名称" required><el-input v-model="form.appName" /></el-form-item>
          <el-form-item label="应用编码" required><el-input v-model="form.appCode" :disabled="!!form.id" /></el-form-item>
          <el-form-item label="厂商"><el-input v-model="form.vendor" /></el-form-item>
          <el-form-item label="产品类型"><el-select v-model="form.productType" clearable style="width:100%"><el-option v-for="item in products" :key="item" :label="item" :value="item" /></el-select></el-form-item>
        </div>
        <el-form-item label="API 基础地址"><el-input v-model="form.baseUrl" placeholder="https://device.example/openapi/v1" /></el-form-item>
        <el-form-item label="应用说明"><el-input v-model="form.description" type="textarea" :rows="3" /></el-form-item>
        <el-form-item label="状态"><el-switch v-model="form.enabled" active-text="启用" inactive-text="停用" /></el-form-item>
      </el-form>
      <template #footer><el-button @click="dialog=false">取消</el-button><el-button type="primary" :loading="saving" @click="save">保存</el-button></template>
    </el-dialog>

    <el-dialog v-model="importDialog" title="AI 解读并导入产品接口文档" width="900px" :close-on-click-modal="false" @closed="closeImport">
      <div class="ai-guide">
        <span class="ai-guide-icon"><el-icon><MagicStick /></el-icon></span>
        <div class="ai-guide-info"><strong>{{ importApp.appName }}</strong><p>文档将分段发送给所配置的 AI 模型识别，合并为平台 API 结构；不使用本地规则解析。</p></div>
        <el-tag class="ai-state" :type="aiConfig.configured && aiConfig.enabled ? 'success' : 'warning'">
          {{ aiConfig.configured && aiConfig.enabled ? `纯 AI 解析 · ${aiConfig.model}` : 'AI 未启用' }}
        </el-tag>
      </div>
      <div v-if="!preview.length" class="import-connection">
        <label class="wide">
          <span>接口基础地址 / IP</span>
          <el-input v-model="importOptions.baseUrl" :disabled="parsing" placeholder="例如：https://192.168.1.10/openapi/v1.0" />
          <small>会提供给 AI 作为地址上下文，并用于替换文档中的 IP 占位符。</small>
        </label>
        <label>
          <span>AccessToken</span>
          <el-input v-model="importOptions.accessToken" :disabled="parsing" type="password" show-password placeholder="选填，不会发送给 AI" />
        </label>
        <label>
          <span>Token 请求头</span>
          <el-select v-model="importOptions.tokenHeader" :disabled="parsing" style="width:100%">
            <el-option label="AccessToken" value="AccessToken" />
            <el-option label="Authorization: Bearer" value="Authorization" />
          </el-select>
        </label>
        <p>AccessToken 仅在本地生成接口鉴权配置，不会包含在发送给第三方 AI 的文档内容中。</p>
      </div>
      <el-upload v-if="!preview.length && !parsing" drag :auto-upload="false" :show-file-list="false" accept=".json,.yaml,.yml,.docx,.pdf,.html,.htm" :on-change="handleFile">
        <el-icon class="el-icon--upload"><UploadFilled /></el-icon>
        <div class="el-upload__text">拖入接口文档，或 <em>点击选择文件</em></div>
        <template #tip><div class="el-upload__tip">支持 JSON / YAML / DOCX / 文本型 PDF / HTML，最大 20 MB</div></template>
      </el-upload>
      <div v-else-if="parsing" class="ai-progress-panel">
        <div class="ai-progress-head">
          <span><el-icon><MagicStick /></el-icon></span>
          <div><strong>AI 正在解读接口文档</strong><p>{{ progressStage }}</p></div>
          <em>已用时 {{ parseElapsed }} 秒</em>
        </div>
        <el-progress :percentage="progressPercentage" :stroke-width="18" :text-inside="true" striped striped-flow :duration="2" />
        <div class="ai-progress-steps">
          <span :class="{done:progressPercentage>=15,active:progressPercentage<15}">读取文档</span><i></i>
          <span :class="{done:progressPercentage>=90,active:progressPercentage>=15&&progressPercentage<90}">AI 分段识别</span><i></i>
          <span :class="{done:progressPercentage>=94,active:progressPercentage>=90&&progressPercentage<94}">合并与去重</span><i></i>
          <span :class="{done:progressPercentage===100,active:progressPercentage>=94&&progressPercentage<100}">生成预览</span>
        </div>
        <small>{{ progressChunks || '长文档会被拆分为多段逐段调用模型，请勿关闭页面。' }}</small>
      </div>
      <template v-else>
        <div class="parse-summary">
          <div><small>解析方式</small><strong>{{ parseInfo.documentType }}</strong></div>
          <div><small>识别结果</small><strong>{{ preview.length }} 个 API</strong></div>
          <div><small>平均置信度</small><strong>{{ parseInfo.confidence }}%</strong></div>
          <el-button link type="primary" @click="resetImport">重新选择</el-button>
        </div>
        <el-alert v-if="parseInfo.warnings.length" type="warning" :closable="false" :title="parseInfo.warnings.join('；')" />
        <el-table :data="preview" max-height="380">
          <el-table-column label="接口名称" min-width="170"><template #default="{row}"><el-input v-model="row.apiName" /></template></el-table-column>
          <el-table-column label="接口编码" min-width="170"><template #default="{row}"><el-input v-model="row.apiCode" /></template></el-table-column>
          <el-table-column label="方法" width="105"><template #default="{row}"><el-select v-model="row.requestMethod"><el-option v-for="method in ['GET','POST','PUT']" :key="method" :label="method" :value="method" /></el-select></template></el-table-column>
          <el-table-column label="请求地址" min-width="280"><template #default="{row}"><el-input v-model="row.requestUrl" /></template></el-table-column>
          <el-table-column label="参数" width="75"><template #default="{row}">{{ parameterCount(row.requestParams) }} 个</template></el-table-column>
          <el-table-column prop="confidence" label="置信度" width="90" />
        </el-table>
      </template>
      <template #footer><el-button :disabled="parsing" @click="importDialog=false">取消</el-button><el-button type="primary" :disabled="!preview.length || parsing" :loading="importing || parsing" @click="confirmImport">{{ parsing ? 'AI 解读中' : `导入 ${preview.length} 个 API` }}</el-button></template>
    </el-dialog>
  </div>
</template>

<script setup>
import { CircleCheck, Collection, Link, MagicStick, Plus, Search, UploadFilled } from '@element-plus/icons-vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { computed, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { getApiDocumentParseProgress, importApis, parseApiDocument } from '../../api/apimgr'
import { createApplication, deleteApplication, getApplications, updateApplication } from '../../api/resource'
import { getAiIntegrationConfig } from '../../api/system'
import LuxEmpty from '../../components/LuxEmpty.vue'
import PageHeader from '../../components/PageHeader.vue'
import { addOperationLog } from '../../utils/audit'

const router = useRouter()
const products = ['WAF','IDS','DB_AUDIT','EDR','SCAN']
const query = reactive({ keyword:'', pageNum:1, pageSize:20 })
const rows=ref([]),total=ref(0),loading=ref(false),dialog=ref(false),saving=ref(false)
const importDialog=ref(false),importing=ref(false),preview=ref([])
const parsing=ref(false),parseElapsed=ref(0),progressPercentage=ref(0),progressStage=ref('正在上传并提取文档内容…'),progressChunks=ref('')
let progressTimer
const importApp=reactive({}),parseInfo=reactive({documentType:'',confidence:0,warnings:[]}),aiConfig=reactive({})
const importOptions=reactive({baseUrl:'',accessToken:'',tokenHeader:'AccessToken'})
const blank=()=>({appName:'',appCode:'',vendor:'',productType:'',baseUrl:'',description:'',enabled:true})
const form=reactive(blank())
const parameterCount=value=>{try{const data=JSON.parse(value||'{}');return ['__path','__query','__headers','__body'].some(key=>Object.hasOwn(data,key))?['__path','__query','__headers','__body'].reduce((sum,key)=>sum+Object.keys(data[key]||{}).length,0):Object.keys(data).length}catch{return 0}}
const linkedApis=computed(()=>rows.value.reduce((sum,item)=>sum+Number(item.apiCount||0),0))
const activeApps=computed(()=>rows.value.filter(item=>item.status===1).length)
const load=async()=>{loading.value=true;try{const data=await getApplications(query);rows.value=data.list;total.value=data.total}finally{loading.value=false}}
const edit=row=>{Object.assign(form,blank(),row||{}, {enabled:(row?.status??1)===1});dialog.value=true}
const save=async()=>{
  if(!form.appName.trim()||!form.appCode.trim()) return ElMessage.warning('请填写应用名称和应用编码')
  saving.value=true
  try{
    const payload={...form,status:form.enabled?1:0}
    form.id?await updateApplication(form.id,payload):await createApplication(payload)
    addOperationLog({module:'资源管理',feature:form.id?'编辑应用':'注册应用',action:`${form.id?'编辑':'注册'}应用：${form.appName}（${form.appCode}）`})
    ElMessage.success('应用保存成功');dialog.value=false;load()
  }finally{saving.value=false}
}
const remove=async row=>{
  try{
    await ElMessageBox.confirm(`确认删除应用“${row.appName}”吗？有关联 API 时系统会阻止删除。`,'删除应用',{type:'warning'})
    await deleteApplication(row.id);addOperationLog({module:'资源管理',feature:'删除应用',action:`删除应用：${row.appName}`});ElMessage.success('应用已删除');load()
  }catch(error){if(error!=='cancel'&&error!=='close') throw error}
}
const viewApis=row=>router.push({path:'/apis',query:{applicationId:row.id}})
const stopProgress=()=>{if(progressTimer){clearInterval(progressTimer);progressTimer=undefined}}
const resetImport=()=>{stopProgress();parsing.value=false;parseElapsed.value=0;progressPercentage.value=0;progressStage.value='正在上传并提取文档内容…';progressChunks.value='';preview.value=[];Object.assign(parseInfo,{documentType:'',confidence:0,warnings:[]})}
const closeImport=()=>{resetImport();importOptions.accessToken=''}
const openImport=async row=>{Object.assign(importApp,row);resetImport();Object.assign(importOptions,{baseUrl:row.baseUrl||'',accessToken:'',tokenHeader:'AccessToken'});Object.assign(aiConfig,await getAiIntegrationConfig());importDialog.value=true}
const handleFile=async file=>{
  if(!file.raw||file.raw.size>20*1024*1024) return ElMessage.error('文件不能为空且不能超过 20 MB')
  if(importOptions.baseUrl&&!/^https?:\/\/[^/]+/i.test(importOptions.baseUrl.trim())) return ElMessage.warning('接口基础地址需以 http:// 或 https:// 开头')
  parsing.value=true
  parseElapsed.value=0
  progressPercentage.value=2
  progressStage.value='正在上传并提取文档内容…'
  progressChunks.value=''
  stopProgress()
  const jobId=globalThis.crypto?.randomUUID?.()||`${Date.now()}-${Math.random().toString(16).slice(2)}`
  progressTimer=setInterval(async()=>{
    parseElapsed.value++
    try{
      const progress=await getApiDocumentParseProgress(jobId)
      progressPercentage.value=Math.max(progressPercentage.value,Number(progress.percentage||0))
      progressStage.value=progress.stage||progressStage.value
      progressChunks.value=progress.totalChunks
        ? `AI 分段进度：${progress.completedChunks || 0} / ${progress.totalChunks}`
        : ''
      if(progress.totalChunks && !progress.completed && progressStage.value.includes('正在解读')){
        const nextChunk=Number(progress.completedChunks||0)+1
        const nextMilestone=15+Math.floor(nextChunk*72/Number(progress.totalChunks))
        progressPercentage.value=Math.min(nextMilestone-3,progressPercentage.value+1)
      }
    }catch{}
  },1000)
  try{
    const result=await parseApiDocument(file.raw,{vendor:importApp.vendor,productType:importApp.productType,baseUrl:importOptions.baseUrl.trim(),jobId})
    progressPercentage.value=100
    progressStage.value='正在合并、去重并生成接口预览…'
    const tokenConfig=importOptions.accessToken
      ? {authType:'TOKEN',authConfig:JSON.stringify({token:importOptions.accessToken,headerName:importOptions.tokenHeader,prefix:importOptions.tokenHeader==='Authorization'?'Bearer ':''})}
      : {}
    preview.value=(result.interfaces||[]).map(item=>({...item,...tokenConfig,applicationId:importApp.id}))
    Object.assign(parseInfo,{documentType:result.documentType,confidence:result.confidence||0,warnings:result.warnings||[]})
    await new Promise(resolve=>setTimeout(resolve,350))
    ElMessage.success(`已解读 ${preview.value.length} 个 API，请核对后导入`)
  }finally{stopProgress();parsing.value=false}
}
const confirmImport=async()=>{
  if(preview.value.some(item=>!item.apiName||!item.apiCode||!item.requestMethod||!item.requestUrl)) return ElMessage.warning('请补全所有接口必填字段')
  importing.value=true
  try{
    const count=await importApis(preview.value.map(item=>({...item,applicationId:importApp.id})))
    addOperationLog({module:'资源管理',feature:'应用接口导入',action:`应用 ${importApp.appName} 通过 ${parseInfo.documentType} 导入 ${count} 个 API`})
    ElMessage.success(`成功为应用导入 ${count} 个 API`);importDialog.value=false;load()
  }finally{importing.value=false}
}
onMounted(load)
onBeforeUnmount(stopProgress)
</script>

<style scoped lang="scss">
.app-overview{display:grid;grid-template-columns:repeat(3,1fr);gap:14px;margin-bottom:14px}.app-overview article{height:104px;display:flex;align-items:center;gap:15px;padding:0 20px}.app-overview article>span{width:42px;height:42px;display:grid;place-items:center;border-radius:11px;color:var(--primary);background:#efefff;font-size:18px;&.green{color:#269b6e;background:#eaf8f2}&.amber{color:#c9882f;background:#fff5e4}}.app-overview article>div{display:flex;flex-direction:column;gap:2px}.app-overview small{color:#9498a3;font-size:8px}.app-overview strong{color:#292d38;font:21px monospace}.app-overview em{color:#aaaeb7;font:6px Inter;letter-spacing:.12em}.toolbar-title{min-width:112px;display:flex;flex-direction:column;gap:3px;padding-right:16px;border-right:1px solid #ececf1}.toolbar-title span{color:#4f5360;font-size:10px}.toolbar-title small{color:#a1a4ad;font:6px Inter;letter-spacing:.12em}.toolbar-spacer{flex:1}.result-count{color:#9599a4;font-size:8px}.table-panel{padding:16px}.el-pagination{justify-content:flex-end;margin-top:14px}.status{color:#269b6e;&::before{content:"";display:inline-block;width:6px;height:6px;margin-right:6px;border-radius:50%;background:currentColor}&.off{color:#999da8}}.form-grid{display:grid;grid-template-columns:1fr 1fr;gap:0 15px}.ai-guide{display:flex;align-items:center;gap:12px;min-width:0;padding:14px;margin-bottom:14px;border:1px solid #e2e1f5;border-radius:9px;background:#fafaff}.ai-guide-icon{flex:0 0 38px;width:38px;height:38px;display:grid;place-items:center;border-radius:9px;color:var(--primary);background:#ecebff;font-size:18px}.ai-guide-info{display:flex;flex:1 1 auto;min-width:0;flex-direction:column;gap:4px}.ai-guide strong{font-size:11px}.ai-guide p{margin:0;color:#9296a1;font-size:8px}.ai-state{flex:0 1 auto;max-width:38%;overflow:hidden}:deep(.ai-state .el-tag__content){display:block;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}.import-connection{display:grid;grid-template-columns:1fr 220px;gap:10px 14px;padding:14px;margin-bottom:14px;border:1px solid #e4e6ef;border-radius:9px;background:#fbfcff}.import-connection label{display:flex;min-width:0;flex-direction:column;gap:6px;color:#555a67;font-size:9px}.import-connection .wide{grid-column:1/-1}.import-connection small,.import-connection p{margin:0;color:#969aa6;font-size:8px}.import-connection p{grid-column:1/-1;color:#b07a29}.ai-progress-panel{padding:34px 42px;margin-bottom:12px;border:1px solid #e2e1f5;border-radius:10px;background:linear-gradient(135deg,#fafaff,#f5f7ff)}.ai-progress-head{display:flex;align-items:center;gap:13px;margin-bottom:24px}.ai-progress-head>span{width:42px;height:42px;display:grid;place-items:center;flex:0 0 42px;border-radius:11px;color:#625cea;background:#ecebff;font-size:20px}.ai-progress-head>div{display:flex;flex:1;flex-direction:column;gap:5px}.ai-progress-head strong{font-size:13px}.ai-progress-head p{margin:0;color:#858a98;font-size:9px}.ai-progress-head em{color:#625cea;font:normal 11px monospace}.ai-progress-steps{display:grid;grid-template-columns:auto 1fr auto 1fr auto 1fr auto;align-items:center;gap:8px;margin:18px 0 12px;color:#a2a6b1;font-size:9px}.ai-progress-steps i{height:1px;background:#dfe1eb}.ai-progress-steps .done{color:#39a579}.ai-progress-steps .active{color:#625cea;font-weight:600}.ai-progress-panel>small{display:block;color:#9a9eaa;text-align:center;font-size:8px}.parse-summary{display:grid;grid-template-columns:1fr 1fr 1fr auto;align-items:center;padding:13px 15px;margin-bottom:10px;border-radius:8px;background:#f7f8fb}.parse-summary>div{display:flex;flex-direction:column;gap:4px}.parse-summary small{color:#989ca7;font-size:8px}.parse-summary strong{font-size:10px}.el-alert{margin-bottom:10px}
</style>
