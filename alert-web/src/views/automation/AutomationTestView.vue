<template>
  <div class="automation-page">
    <PageHeader kicker="AUTOMATED API TESTING" title="自动化测试" description="编排多个 API 为业务场景，自动复用接口配置、环境变量、前后置操作与断言">
      <el-button class="premium-button" @click="openEditor()"><el-icon><Plus /></el-icon>新建测试场景</el-button>
    </PageHeader>

    <section class="overview">
      <article class="panel"><span><el-icon><Collection /></el-icon></span><div><small>测试场景</small><strong>{{ statistics.scenarioCount }}</strong><em>TEST SCENARIOS</em></div></article>
      <article class="panel"><span class="purple"><el-icon><VideoPlay /></el-icon></span><div><small>今日运行</small><strong>{{ statistics.todayRuns }}</strong><em>TODAY RUNS</em></div></article>
      <article class="panel"><span class="green"><el-icon><CircleCheck /></el-icon></span><div><small>今日通过率</small><strong>{{ statistics.passRate }}%</strong><em>PASS RATE</em></div></article>
      <article class="panel"><span class="red"><el-icon><CircleClose /></el-icon></span><div><small>失败步骤</small><strong>{{ statistics.failedSteps }}</strong><em>FAILED STEPS</em></div></article>
    </section>

    <section class="panel toolbar-panel">
      <div class="toolbar-title"><span>测试场景</span><small>SCENARIO CATALOG</small></div>
      <el-input v-model="query.keyword" clearable placeholder="搜索场景名称或说明" style="width:310px" @keyup.enter="load">
        <template #prefix><el-icon><Search /></el-icon></template>
      </el-input>
      <el-button class="soft-button" @click="load">查询</el-button>
      <span class="toolbar-spacer"></span>
      <span v-if="statistics.running" class="running-tip"><i></i>{{ statistics.running }} 个任务运行中</span>
      <span class="result-count">共 {{ total }} 个场景</span>
    </section>

    <section class="panel table-panel">
      <el-table v-loading="loading" :data="rows">
        <el-table-column label="场景名称" min-width="220">
          <template #default="{ row }">
            <div class="scenario-name"><span><el-icon><Guide /></el-icon></span><div><strong>{{ row.scenarioName }}</strong><small>{{ row.description || '暂无场景说明' }}</small></div></div>
          </template>
        </el-table-column>
        <el-table-column prop="applicationName" label="所属应用" min-width="140">
          <template #default="{ row }">{{ row.applicationName || '跨应用场景' }}</template>
        </el-table-column>
        <el-table-column label="接口步骤" width="100"><template #default="{ row }"><strong class="step-count">{{ row.stepCount }}</strong> 步</template></el-table-column>
        <el-table-column label="启用状态" width="100"><template #default="{ row }"><span :class="['enabled-state', { off: row.status !== 1 }]"><i></i>{{ row.status === 1 ? '启用' : '停用' }}</span></template></el-table-column>
        <el-table-column label="最近结果" width="115"><template #default="{ row }"><RunStatus :status="row.lastRunStatus" /></template></el-table-column>
        <el-table-column prop="lastRunTime" label="最近运行" width="165"><template #default="{ row }">{{ row.lastRunTime || '尚未运行' }}</template></el-table-column>
        <el-table-column label="操作" width="260" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" :disabled="row.status !== 1" @click="startRun(row)"><el-icon><VideoPlay /></el-icon>运行</el-button>
            <el-button link @click="openEditor(row)">编辑</el-button>
            <el-button link @click="openHistory(row)">报告</el-button>
            <el-button link type="danger" @click="remove(row)">删除</el-button>
          </template>
        </el-table-column>
        <template #empty><LuxEmpty title="暂无自动化测试场景" description="新建场景并添加 API 步骤，即可进行接口链路回归测试" /></template>
      </el-table>
      <el-pagination v-model:current-page="query.pageNum" v-model:page-size="query.pageSize" :total="total" :page-sizes="[10,20,50,100]" layout="total, sizes, prev, pager, next" @change="load" />
    </section>

    <el-dialog v-model="editorVisible" :title="form.id ? '编辑测试场景' : '新建测试场景'" width="920px" :close-on-click-modal="false">
      <el-form label-position="top">
        <div class="form-grid">
          <el-form-item label="场景名称" required><el-input v-model="form.scenarioName" maxlength="150" placeholder="例如：用户登录及资源查询回归测试" /></el-form-item>
          <el-form-item label="所属应用">
            <el-select v-model="form.applicationId" clearable filterable placeholder="可选，选择后便于筛选接口" style="width:100%" @change="applicationChanged">
              <el-option v-for="item in applications" :key="item.id" :label="item.appName" :value="item.id" />
            </el-select>
          </el-form-item>
          <el-form-item label="运行环境">
            <el-select v-model="form.environmentId" clearable placeholder="使用接口默认地址" style="width:100%">
              <el-option v-for="item in environments" :key="item.id" :label="`${item.environmentName} · ${item.baseUrl || '未配置地址'}`" :value="item.id" />
            </el-select>
          </el-form-item>
          <el-form-item label="场景状态"><el-switch v-model="form.enabled" active-text="启用" inactive-text="停用" /></el-form-item>
        </div>
        <el-form-item label="场景说明"><el-input v-model="form.description" type="textarea" :rows="2" maxlength="1000" /></el-form-item>

        <div class="steps-head">
          <div><strong>测试步骤</strong><small>按顺序调用接口；上一步提取的变量会自动传递到下一步</small></div>
          <div class="add-step">
            <el-select v-model="selectedApiId" filterable placeholder="选择要加入的 API" style="width:330px">
              <el-option v-for="api in availableApis" :key="api.id" :label="`${api.requestMethod} · ${api.apiName}`" :value="api.id" />
            </el-select>
            <el-button type="primary" plain :disabled="!selectedApiId" @click="addStep"><el-icon><Plus /></el-icon>添加步骤</el-button>
          </div>
        </div>
        <div class="step-list">
          <div v-for="(step, index) in form.steps" :key="step.id" class="step-item">
            <span class="sequence">{{ index + 1 }}</span>
            <div class="step-main">
              <strong>{{ step.name }}</strong>
              <small><em :class="`method-${step.requestMethod}`">{{ step.requestMethod }}</em>{{ step.requestUrl }}</small>
            </div>
            <label class="delay"><span>执行前等待</span><el-input-number v-model="step.delayMs" :min="0" :max="30000" :step="500" controls-position="right" /><small>毫秒</small></label>
            <el-checkbox v-model="step.stopOnFailure">失败后停止</el-checkbox>
            <el-switch v-model="step.enabled" />
            <div class="step-actions">
              <el-button link :disabled="index === 0" @click="moveStep(index, -1)"><el-icon><ArrowUp /></el-icon></el-button>
              <el-button link :disabled="index === form.steps.length - 1" @click="moveStep(index, 1)"><el-icon><ArrowDown /></el-icon></el-button>
              <el-button link type="danger" @click="form.steps.splice(index, 1)"><el-icon><Delete /></el-icon></el-button>
            </div>
          </div>
          <LuxEmpty v-if="!form.steps.length" title="尚未添加接口步骤" description="从右上方选择接口并按执行顺序添加" />
        </div>
      </el-form>
      <template #footer>
        <span class="editor-hint">运行时直接使用接口调试中已保存的参数、鉴权、前后置操作和断言配置</span>
        <el-button @click="editorVisible=false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="save">保存场景</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="runVisible" width="860px" :close-on-click-modal="false" :show-close="runData.runStatus !== 'RUNNING'">
      <template #header>
        <div class="run-title"><span :class="['run-icon', runData.runStatus?.toLowerCase()]"><el-icon><VideoPlay /></el-icon></span><div><strong>{{ runData.scenarioName || currentScenario.scenarioName }}</strong><small>自动化测试运行报告</small></div><RunStatus :status="runData.runStatus" /></div>
      </template>
      <div class="run-progress">
        <div><span>执行进度</span><strong>{{ runData.currentStep || 0 }} / {{ runData.totalSteps || 0 }} 步</strong></div>
        <el-progress :percentage="runData.progress || 0" :status="progressStatus" :stroke-width="14" striped :striped-flow="runData.runStatus === 'RUNNING'" />
        <div class="run-metrics">
          <span><i class="green"></i>通过 {{ runData.passedSteps || 0 }}</span>
          <span><i class="red"></i>失败 {{ runData.failedSteps || 0 }}</span>
          <span><i class="gray"></i>耗时 {{ formatDuration(runData.durationMs) }}</span>
          <em v-if="runData.runStatus === 'RUNNING'">正在执行第 {{ Math.min((runData.currentStep || 0) + 1, runData.totalSteps || 0) }} 步，请勿关闭页面</em>
        </div>
      </div>
      <div v-if="report.error" class="run-error">{{ report.error }}</div>
      <div class="report-list">
        <article v-for="item in report.stepResults" :key="`${item.sequence}-${item.apiId}`" :class="['report-step', item.passed ? 'passed' : 'failed']">
          <span class="report-sequence">{{ item.sequence }}</span>
          <div class="report-main">
            <div><strong>{{ item.stepName }}</strong><RunStatus :status="item.status" /></div>
            <small v-if="item.request">{{ item.request.method }} · {{ item.request.url }}</small>
            <p v-if="item.error">{{ item.error }}</p>
            <div v-if="item.assertions?.length" class="assertions">
              <span v-for="(assertion, i) in item.assertions" :key="i" :class="{ failed: assertion.passed === false }">
                {{ assertion.passed === false ? '未通过' : '已通过' }} · {{ assertion.source }} {{ assertion.operator }} {{ assertion.expected }}
              </span>
            </div>
          </div>
          <em>{{ item.httpStatus ? `HTTP ${item.httpStatus}` : '' }}</em>
          <strong class="duration">{{ formatDuration(item.durationMs || item.costTime) }}</strong>
        </article>
        <LuxEmpty v-if="!report.stepResults.length && runData.runStatus !== 'RUNNING'" title="暂无步骤结果" description="本次运行未产生可展示的接口结果" />
        <div v-if="!report.stepResults.length && runData.runStatus === 'RUNNING'" class="waiting"><el-icon class="is-loading"><Loading /></el-icon><span>正在准备第一个接口步骤…</span></div>
      </div>
      <template #footer><el-button v-if="canGenerateSkillFromRun" type="primary" @click="generateSkillFromRun">生成 Skill</el-button><el-button :disabled="runData.runStatus === 'RUNNING'" @click="runVisible=false">关闭报告</el-button></template>
    </el-dialog>

    <el-drawer v-model="historyVisible" title="测试运行记录" size="680px">
      <div class="history-head"><strong>{{ currentScenario.scenarioName }}</strong><span>共 {{ historyTotal }} 次运行</span></div>
      <el-table v-loading="historyLoading" :data="historyRows">
        <el-table-column prop="startTime" label="运行时间" width="165" />
        <el-table-column label="结果" width="100"><template #default="{ row }"><RunStatus :status="row.runStatus" /></template></el-table-column>
        <el-table-column label="步骤" width="100"><template #default="{ row }">{{ row.passedSteps || 0 }}/{{ row.totalSteps || 0 }}</template></el-table-column>
        <el-table-column label="耗时" width="90"><template #default="{ row }">{{ formatDuration(row.durationMs) }}</template></el-table-column>
        <el-table-column prop="operator" label="执行人" min-width="90" />
        <el-table-column label="操作" width="70"><template #default="{ row }"><el-button link type="primary" @click="showRun(row)">查看</el-button></template></el-table-column>
        <template #empty><LuxEmpty title="暂无运行记录" description="运行场景后会在这里生成测试报告" /></template>
      </el-table>
      <el-pagination v-model:current-page="historyQuery.pageNum" :page-size="historyQuery.pageSize" :total="historyTotal" layout="prev, pager, next" @change="loadHistory" />
    </el-drawer>
  </div>
</template>

<script setup>
import { ArrowDown, ArrowUp, CircleCheck, CircleClose, Collection, Delete, Guide, Loading, Plus, Search, VideoPlay } from '@element-plus/icons-vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { computed, defineComponent, h, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import {
  createAutomationScenario, deleteAutomationScenario, getAutomationRun, getAutomationRuns,
  getAutomationScenarios, getAutomationStatistics, runAutomationScenario, updateAutomationScenario
} from '../../api/automation'
import { getApiEnvironments, getApis } from '../../api/apimgr'
import { getApplications } from '../../api/resource'
import { generateSkillFromAutomation } from '../../api/skill'
import LuxEmpty from '../../components/LuxEmpty.vue'
import PageHeader from '../../components/PageHeader.vue'
import { addOperationLog } from '../../utils/audit'

const router=useRouter()

const RunStatus = defineComponent({
  props: { status: String },
  setup(props) {
    const labels = { RUNNING:'运行中', PASSED:'通过', FAILED:'失败', ABORTED:'已中断' }
    return () => h('span', { class: ['run-status', (props.status || 'none').toLowerCase()] }, [
      h('i'), labels[props.status] || '未运行'
    ])
  }
})
const blank = () => ({ id:null, scenarioName:'', description:'', applicationId:null, environmentId:null, enabled:true, steps:[] })
const query = reactive({ keyword:'', pageNum:1, pageSize:20 })
const rows=ref([]),total=ref(0),loading=ref(false),saving=ref(false),editorVisible=ref(false)
const statistics=reactive({scenarioCount:0,todayRuns:0,passRate:0,failedSteps:0,running:0})
const form=reactive(blank()),applications=ref([]),environments=ref([]),availableApis=ref([]),selectedApiId=ref(null)
const runVisible=ref(false),runData=reactive({}),currentScenario=reactive({}),report=reactive({stepResults:[]})
const historyVisible=ref(false),historyRows=ref([]),historyTotal=ref(0),historyLoading=ref(false)
const historyQuery=reactive({pageNum:1,pageSize:20})
let runTimer

const progressStatus=computed(()=>runData.runStatus==='FAILED'?'exception':runData.runStatus==='PASSED'?'success':'')
const canGenerateSkillFromRun=computed(()=>Boolean(runData.id)&&runData.runStatus!=='RUNNING')
const parseJson=(value,fallback)=>{try{return typeof value==='string'?JSON.parse(value||''):value||fallback}catch{return fallback}}
const uuid=()=>globalThis.crypto?.randomUUID?.()||`${Date.now()}-${Math.random().toString(16).slice(2)}`
const formatDuration=value=>{const ms=Number(value||0);return ms>=1000?`${(ms/1000).toFixed(ms>=10000?0:1)} 秒`:`${ms} ms`}
const loadStats=async()=>Object.assign(statistics,await getAutomationStatistics())
const load=async()=>{loading.value=true;try{const data=await getAutomationScenarios(query);rows.value=data.list||[];total.value=data.total||0;await loadStats()}finally{loading.value=false}}
const loadApplications=async()=>{const data=await getApplications({pageNum:1,pageSize:100});applications.value=data.list||[]}
const loadApis=async()=>{const data=await getApis({pageNum:1,pageSize:1000,applicationId:form.applicationId||undefined});availableApis.value=data.list||[]}
const loadEnvironments=async()=>{environments.value=form.applicationId?await getApiEnvironments(form.applicationId):[]}
const applicationChanged=async()=>{form.environmentId=null;await Promise.all([loadApis(),loadEnvironments()])}
const openEditor=async row=>{
  selectedApiId.value=null
  Object.assign(form,blank())
  if(row){
    Object.assign(form,row,{enabled:row.status===1,steps:parseJson(row.stepsJson,[]).map(step=>({...step,id:step.id||uuid()}))})
  }
  await Promise.all([loadApplications(),loadApis(),loadEnvironments()])
  editorVisible.value=true
}
const addStep=()=>{
  const api=availableApis.value.find(item=>String(item.id)===String(selectedApiId.value))
  if(!api)return
  form.steps.push({id:uuid(),apiId:api.id,name:api.apiName,requestMethod:api.requestMethod,requestUrl:api.requestUrl,enabled:true,delayMs:0,stopOnFailure:true,requestConfig:{}})
  selectedApiId.value=null
}
const moveStep=(index,offset)=>{const target=index+offset;if(target<0||target>=form.steps.length)return;const [step]=form.steps.splice(index,1);form.steps.splice(target,0,step)}
const save=async()=>{
  if(!form.scenarioName.trim())return ElMessage.warning('请填写场景名称')
  if(!form.steps.some(step=>step.enabled))return ElMessage.warning('至少添加一个启用的接口步骤')
  saving.value=true
  try{
    const payload={scenarioName:form.scenarioName.trim(),description:form.description,applicationId:form.applicationId||null,environmentId:form.environmentId||null,status:form.enabled?1:0,stepsJson:JSON.stringify(form.steps)}
    form.id?await updateAutomationScenario(form.id,payload):await createAutomationScenario(payload)
    addOperationLog({module:'自动化测试',feature:form.id?'编辑测试场景':'新建测试场景',action:`${form.id?'编辑':'新建'}场景：${form.scenarioName}，包含 ${form.steps.length} 个接口步骤`})
    ElMessage.success('测试场景保存成功');editorVisible.value=false;await load()
  }finally{saving.value=false}
}
const remove=async row=>{
  try{
    await ElMessageBox.confirm(`确认删除测试场景“${row.scenarioName}”吗？历史运行报告会保留。`,'删除测试场景',{type:'warning'})
    await deleteAutomationScenario(row.id)
    addOperationLog({module:'自动化测试',feature:'删除测试场景',action:`删除场景：${row.scenarioName}`})
    ElMessage.success('测试场景已删除');await load()
  }catch(error){if(error!=='cancel'&&error!=='close')throw error}
}
const stopPolling=()=>{if(runTimer){clearInterval(runTimer);runTimer=undefined}}
const applyRun=data=>{
  Object.assign(runData,data)
  const detail=parseJson(data.reportJson,{stepResults:[]})
  Object.assign(report,{...detail,stepResults:detail.stepResults||[]})
}
const pollRun=async id=>{
  const data=await getAutomationRun(id);applyRun(data)
  if(data.runStatus!=='RUNNING'){
    stopPolling()
    addOperationLog({module:'自动化测试',feature:'执行测试场景',action:`场景 ${data.scenarioName} 执行${data.runStatus==='PASSED'?'通过':'失败'}：${data.passedSteps||0} 通过，${data.failedSteps||0} 失败`})
    await load()
  }
}
const startRun=async row=>{
  stopPolling();Object.assign(currentScenario,row);Object.keys(runData).forEach(key=>delete runData[key]);Object.assign(report,{stepResults:[]})
  runVisible.value=true
  try{
    const id=await runAutomationScenario(row.id)
    Object.assign(runData,{id,scenarioName:row.scenarioName,runStatus:'RUNNING',progress:0,currentStep:0,totalSteps:row.stepCount,passedSteps:0,failedSteps:0,durationMs:0})
    await pollRun(id)
    if(runData.runStatus==='RUNNING')runTimer=setInterval(()=>pollRun(id).catch(()=>{}),900)
  }catch(error){runVisible.value=false;throw error}
}
const showRun=row=>{stopPolling();applyRun(row);runVisible.value=true;if(row.runStatus==='RUNNING')runTimer=setInterval(()=>pollRun(row.id).catch(()=>{}),900)}
const generateSkillFromRun=async()=>{
  if(!canGenerateSkillFromRun.value) return
  try{
    const scenarioName=runData.scenarioName||currentScenario.scenarioName||'自动化场景'
    const {value:name}=await ElMessageBox.prompt('请输入 Skill 名称','生成 Skill',{inputValue:`${scenarioName} Skill`,inputPattern:/\S+/,inputErrorMessage:'Skill 名称不能为空'})
    const {value:description}=await ElMessageBox.prompt('请输入 Skill 描述','生成 Skill',{inputValue:currentScenario.description||`基于 ${scenarioName} 运行报告生成`,inputPattern:/\S+/,inputErrorMessage:'Skill 描述不能为空'})
    const payload={name:name.trim(),description:description.trim()}
    try{await generateSkillFromAutomation(runData.id,{...payload,replace:false})}
    catch(error){
      if(Number(error?.response?.status||error?.status||error?.code)!==409) throw error
      await ElMessageBox.confirm('该运行报告已生成 Skill，是否覆盖？','生成 Skill',{type:'warning'})
      await generateSkillFromAutomation(runData.id,{...payload,replace:true})
    }
    ElMessage.success('Skill 已生成，正在打开 Skill 管理')
    router.push('/skills')
  }catch(error){if(error!=='cancel'&&error!=='close') ElMessage.error(error.message||'Skill 生成失败')}
}
const loadHistory=async()=>{historyLoading.value=true;try{const data=await getAutomationRuns({...historyQuery,scenarioId:currentScenario.id});historyRows.value=data.list||[];historyTotal.value=data.total||0}finally{historyLoading.value=false}}
const openHistory=async row=>{Object.assign(currentScenario,row);historyQuery.pageNum=1;historyVisible.value=true;await loadHistory()}
onMounted(()=>Promise.all([load(),loadApplications()]))
onBeforeUnmount(stopPolling)
</script>

<style scoped lang="scss">
.overview{display:grid;grid-template-columns:repeat(4,1fr);gap:14px;margin-bottom:14px}.overview article{height:100px;display:flex;align-items:center;gap:14px;padding:0 18px}.overview article>span{width:40px;height:40px;display:grid;place-items:center;border-radius:10px;color:#6b66e9;background:#efefff;font-size:18px;&.green{color:#269b6e;background:#eaf8f2}&.red{color:#d05865;background:#fdecee}&.purple{color:#746deb;background:#f0efff}}.overview article>div{display:flex;flex-direction:column;gap:2px}.overview small{color:#969aa5;font-size:8px}.overview strong{color:#292d38;font:21px monospace}.overview em{color:#a9acb6;font:6px Inter;letter-spacing:.12em}.toolbar-title{min-width:115px;display:flex;flex-direction:column;gap:3px;padding-right:16px;border-right:1px solid #ececf1}.toolbar-title span{color:#4f5360;font-size:10px}.toolbar-title small{color:#a1a4ad;font:6px Inter;letter-spacing:.12em}.toolbar-spacer{flex:1}.result-count{color:#9599a4;font-size:9px}.running-tip{display:flex;align-items:center;gap:6px;color:#5d58de;font-size:9px}.running-tip i{width:7px;height:7px;border-radius:50%;background:#6761e8;box-shadow:0 0 0 4px #eeedff;animation:pulse 1.2s infinite}.scenario-name{display:flex;align-items:center;gap:10px}.scenario-name>span{width:31px;height:31px;display:grid;place-items:center;flex:0 0 31px;border-radius:8px;color:#625de5;background:#f0efff}.scenario-name>div{display:flex;min-width:0;flex-direction:column;gap:4px}.scenario-name strong{overflow:hidden;color:#3f4350;font-size:11px;text-overflow:ellipsis;white-space:nowrap}.scenario-name small{overflow:hidden;max-width:260px;color:#9a9eaa;font-size:8px;text-overflow:ellipsis;white-space:nowrap}.step-count{color:#5c57de;font:14px monospace}.enabled-state{color:#289b70;font-size:9px}.enabled-state i{display:inline-block;width:6px;height:6px;margin-right:6px;border-radius:50%;background:currentColor}.enabled-state.off{color:#999da8}.run-status{display:inline-flex;align-items:center;gap:6px;padding:3px 8px;border-radius:12px;color:#9296a2;background:#f2f3f6;font-size:8px;white-space:nowrap}.run-status i{width:5px;height:5px;border-radius:50%;background:currentColor}.run-status.running{color:#5f59df;background:#efefff}.run-status.passed{color:#248e66;background:#e9f8f1}.run-status.failed{color:#c74f5c;background:#fdebed}.run-status.aborted{color:#b17b2d;background:#fff4df}.form-grid{display:grid;grid-template-columns:1fr 1fr;gap:0 16px}.steps-head{display:flex;align-items:flex-end;justify-content:space-between;margin:10px 0 12px;padding-top:14px;border-top:1px solid #ececf1}.steps-head>div:first-child{display:flex;flex-direction:column;gap:4px}.steps-head strong{color:#3d414d;font-size:12px}.steps-head small{color:#989ca7;font-size:8px}.add-step{display:flex;gap:8px}.step-list{max-height:330px;overflow:auto;border:1px solid #e7e8ee;border-radius:9px;background:#fafafd}.step-item{display:flex;align-items:center;gap:12px;min-height:64px;padding:10px 12px;border-bottom:1px solid #ebecef;background:#fff}.step-item:last-child{border-bottom:0}.sequence{width:25px;height:25px;display:grid;place-items:center;flex:0 0 25px;border-radius:7px;color:#5f5ade;background:#eeedff;font:10px monospace}.step-main{display:flex;min-width:0;flex:1;flex-direction:column;gap:5px}.step-main strong{font-size:10px}.step-main small{display:flex;align-items:center;gap:7px;overflow:hidden;color:#9599a5;font-size:8px;text-overflow:ellipsis;white-space:nowrap}.step-main em{font-style:normal;font-weight:700}.method-GET{color:#20a36f}.method-POST{color:#db8a23}.method-PUT{color:#597ce6}.delay{display:grid;grid-template-columns:auto 104px auto;align-items:center;gap:6px;color:#969aa5;font-size:8px}.delay :deep(.el-input-number){width:104px}.step-actions{display:flex;gap:0}.step-actions .el-button{margin:0}.editor-hint{float:left;color:#999da8;font-size:8px;line-height:32px}.run-title{display:flex;align-items:center;gap:11px}.run-title>div{display:flex;flex:1;flex-direction:column;gap:3px}.run-title strong{font-size:13px}.run-title small{color:#9a9eaa;font-size:8px}.run-icon{width:36px;height:36px;display:grid;place-items:center;border-radius:9px;color:#625de5;background:#efefff}.run-icon.passed{color:#269b6e;background:#eaf8f2}.run-icon.failed{color:#cf5562;background:#fdebed}.run-progress{padding:18px;border:1px solid #e5e5f1;border-radius:10px;background:linear-gradient(135deg,#fafaff,#f8f9fd)}.run-progress>div:first-child{display:flex;align-items:center;justify-content:space-between;margin-bottom:10px;color:#666a76;font-size:9px}.run-progress>div:first-child strong{color:#4f4ada;font:10px monospace}.run-metrics{display:flex;align-items:center;gap:18px;margin-top:10px;color:#808491;font-size:8px}.run-metrics span{display:flex;align-items:center;gap:5px}.run-metrics i{width:6px;height:6px;border-radius:50%}.run-metrics i.green{background:#2ca478}.run-metrics i.red{background:#d55966}.run-metrics i.gray{background:#9ca0aa}.run-metrics em{margin-left:auto;color:#7772e8;font-style:normal}.run-error{padding:10px 12px;margin-top:12px;border-radius:8px;color:#bd4f5a;background:#fff0f1;font-size:9px}.report-list{max-height:390px;margin-top:12px;overflow:auto}.report-step{display:flex;align-items:flex-start;gap:12px;padding:13px 4px;border-bottom:1px solid #ececf1}.report-sequence{width:24px;height:24px;display:grid;place-items:center;flex:0 0 24px;border-radius:50%;color:#278f68;background:#e9f7f0;font:9px monospace}.report-step.failed .report-sequence{color:#c94e5b;background:#fdebed}.report-main{display:flex;min-width:0;flex:1;flex-direction:column;gap:6px}.report-main>div:first-child{display:flex;align-items:center;gap:9px}.report-main strong{font-size:10px}.report-main small{overflow:hidden;color:#9296a1;font:8px monospace;text-overflow:ellipsis;white-space:nowrap}.report-main p{margin:0;color:#c24c59;font-size:8px}.assertions{display:flex;flex-wrap:wrap;gap:5px}.assertions span{padding:3px 6px;border-radius:5px;color:#278d67;background:#edf8f3;font-size:7px}.assertions span.failed{color:#c54d5a;background:#fdebed}.report-step>em{color:#777b87;font:8px monospace;font-style:normal}.duration{min-width:62px;color:#626673;font:8px monospace;text-align:right}.waiting{height:140px;display:grid;place-items:center;align-content:center;gap:10px;color:#858997;font-size:9px}.waiting .el-icon{color:#625de5;font-size:24px}.history-head{display:flex;justify-content:space-between;margin:-2px 0 15px;padding:12px;border-radius:8px;background:#f7f7fb}.history-head strong{font-size:11px}.history-head span{color:#969aa5;font-size:9px}.el-pagination{justify-content:flex-end;margin-top:14px}@keyframes pulse{50%{box-shadow:0 0 0 7px rgba(103,97,232,0)}}@media(max-width:1400px){.delay{grid-template-columns:104px auto}.delay>span{display:none}}
</style>
