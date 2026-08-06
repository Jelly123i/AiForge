<template>
  <div>
    <PageHeader kicker="INTEGRATION HUB" title="API 集成中心" description="统一注册、鉴权、测试和审计多厂商安全产品接口">
      <el-button class="soft-button" @click="openApiDocs"><el-icon><Document /></el-icon>接口文档</el-button>
      <el-button class="soft-button" @click="openImport"><el-icon><Upload /></el-icon>导入产品文档</el-button>
      <el-button class="premium-button" @click="edit()"><el-icon><Plus /></el-icon>注册新接口</el-button>
    </PageHeader>
    <section class="api-overview">
      <article class="panel"><div class="overview-icon cyan"><el-icon><Connection /></el-icon></div><div><small>接口总数</small><strong>{{ total }}</strong><em>REGISTERED APIS</em></div><span class="corner-code">01</span></article>
      <article class="panel"><div class="overview-icon green"><el-icon><CircleCheckFilled /></el-icon></div><div><small>已启用接口</small><strong>{{ enabledCount }}</strong><em>ONLINE SERVICES</em></div><span class="corner-code">02</span></article>
      <article class="panel"><div class="overview-icon amber"><el-icon><Timer /></el-icon></div><div><small>平均响应时间</small><strong>--<sup>ms</sup></strong><em>AVG LATENCY</em></div><span class="corner-code">03</span></article>
      <article class="panel quality"><div><span><i></i>网关健康度</span><strong>100%</strong></div><p><i></i></p><small>所有核心服务运行正常</small></article>
    </section>
    <section class="panel toolbar-panel">
      <div class="toolbar-title"><span>接口目录</span><small>API CATALOG</small></div>
      <el-input v-model="query.keyword" clearable placeholder="搜索接口名称或编码" style="width:260px" @keyup.enter="load"><template #prefix><el-icon><Search /></el-icon></template></el-input>
      <el-select v-model="query.applicationId" clearable filterable placeholder="全部应用" style="width:165px"><el-option v-for="item in applications" :key="item.id" :label="item.appName" :value="item.id" /></el-select>
      <el-select v-model="query.productType" clearable placeholder="全部产品类型" style="width:160px"><el-option v-for="item in products" :key="item" :label="item" :value="item" /></el-select>
      <el-button class="soft-button" @click="load">应用筛选</el-button>
      <el-button v-if="selectedRows.length" type="danger" plain @click="removeSelected">
        <el-icon><Delete /></el-icon>删除所选（{{ selectedRows.length }}）
      </el-button>
      <span class="toolbar-spacer"></span><span class="result-count">共 {{ total }} 个接口</span>
    </section>
    <section class="panel table-panel">
      <el-table v-loading="loading" :data="rows" row-key="id" @selection-change="selectedRows=$event">
        <el-table-column type="selection" width="48" reserve-selection />
        <el-table-column prop="apiName" label="接口名称" min-width="180" />
        <el-table-column prop="apiCode" label="接口编码" min-width="160" />
        <el-table-column prop="applicationName" label="所属应用" width="150"><template #default="{row}">{{ row.applicationName || '未关联' }}</template></el-table-column>
        <el-table-column prop="vendor" label="厂商" width="120" />
        <el-table-column prop="productType" label="产品类型" width="110" />
        <el-table-column prop="requestMethod" label="方法" width="85"><template #default="{row}"><b class="method" :class="row.requestMethod">{{ row.requestMethod }}</b></template></el-table-column>
        <el-table-column prop="requestUrl" label="请求地址" min-width="230" show-overflow-tooltip />
        <el-table-column prop="authType" label="鉴权" width="90" />
        <el-table-column label="状态" width="90"><template #default="{row}"><el-switch :model-value="row.status===1" @change="value=>changeStatus(row,value)" /></template></el-table-column>
        <el-table-column label="操作" width="230" fixed="right"><template #default="{row}"><el-button link type="primary" :loading="testing===row.id" @click="connect(row)">测试</el-button><el-button link @click="collect(row)">采集</el-button><el-button link @click="edit(row)">编辑</el-button><el-button link type="danger" @click="remove(row)">删除</el-button></template></el-table-column>
        <template #empty><LuxEmpty title="尚未注册 API 接口" description="注册第一个厂商接口，开启统一安全数据采集" /></template>
      </el-table>
      <el-pagination
        v-model:current-page="query.pageNum"
        v-model:page-size="query.pageSize"
        :page-sizes="[10,20,50,100]"
        :total="total"
        layout="total, sizes, prev, pager, next"
        @size-change="changePageSize"
        @current-change="load"
      />
    </section>
    <el-dialog v-model="dialog" :title="form.id ? '编辑 API 接口' : '注册 API 接口'" width="760px">
      <el-form ref="formRef" :model="form" label-width="110px">
        <div class="form-grid">
          <el-form-item label="所属应用" required><el-select v-model="form.applicationId" filterable style="width:100%"><el-option v-for="item in applications" :key="item.id" :label="item.appName" :value="item.id" /></el-select></el-form-item>
          <span></span>
          <el-form-item label="接口名称" required><el-input v-model="form.apiName" /></el-form-item><el-form-item label="接口编码" required><el-input v-model="form.apiCode" /></el-form-item>
          <el-form-item label="厂商" required><el-input v-model="form.vendor" /></el-form-item><el-form-item label="产品类型" required><el-select v-model="form.productType" style="width:100%"><el-option v-for="item in products" :key="item" :label="item" :value="item" /></el-select></el-form-item>
          <el-form-item label="请求方法" required><el-select v-model="form.requestMethod" style="width:100%"><el-option v-for="item in ['GET','POST','PUT']" :key="item" :label="item" :value="item" /></el-select></el-form-item><el-form-item label="鉴权类型"><el-select v-model="form.authType" style="width:100%"><el-option v-for="item in ['NONE','BASIC','TOKEN','AK_SK']" :key="item" :label="item" :value="item" /></el-select></el-form-item>
        </div>
        <el-form-item label="请求 URL" required><el-input v-model="form.requestUrl" /></el-form-item>
        <el-form-item label="鉴权配置"><el-input v-model="form.authConfig" type="textarea" :rows="3" placeholder='{"token":"...","headerName":"Authorization","prefix":"Bearer "}' /></el-form-item>
        <el-form-item label="默认参数"><el-input v-model="form.requestParams" type="textarea" :rows="3" placeholder='{"page":1,"pageSize":100}' /></el-form-item>
        <el-form-item label="响应映射"><el-input v-model="form.responseMapping" type="textarea" :rows="5" placeholder='{"listPath":"$.data.list","fields":{"alertId":"$.id","alertTime":"$.time","level":"$.level"}}' /></el-form-item>
        <div class="form-grid"><el-form-item label="限流 QPS"><el-input-number v-model="form.rateLimit" :min="1" :max="1000" /></el-form-item><el-form-item label="超时(ms)"><el-input-number v-model="form.timeout" :min="500" :max="120000" /></el-form-item></div>
      </el-form>
      <template #footer><el-button @click="dialog=false">取消</el-button><el-button type="primary" :loading="saving" @click="save">保存</el-button></template>
    </el-dialog>

    <el-dialog v-model="importDialog" title="导入产品接口文档" width="820px">
      <div class="import-guide">
        <span><el-icon><Document /></el-icon></span>
        <div>
          <strong>平台标准产品接口文档 · JSON</strong>
          <p>文档将分段交由 AI 解读并合并为平台 API 结构，确认后才会写入平台。</p>
        </div>
        <el-dropdown @command="downloadExample">
          <button class="sample-download"><el-icon><Download /></el-icon>下载格式样例<el-icon><ArrowDown /></el-icon></button>
          <template #dropdown>
            <el-dropdown-menu>
              <el-dropdown-item command="json">平台 JSON 样例</el-dropdown-item>
              <el-dropdown-item command="html">HTML 文档样例</el-dropdown-item>
              <el-dropdown-item command="docx">Word 文档样例</el-dropdown-item>
              <el-dropdown-item command="pdf">PDF 文档样例</el-dropdown-item>
              <el-dropdown-item divided command="openapi">OpenAPI YAML 样例</el-dropdown-item>
            </el-dropdown-menu>
          </template>
        </el-dropdown>
      </div>

      <div v-if="!importPreview.length" class="import-metadata">
        <el-select v-model="importApplicationId" filterable placeholder="选择目标应用（必选）">
          <el-option v-for="item in applications" :key="item.id" :label="item.appName" :value="item.id" />
        </el-select>
        <el-input v-model="importMetadata.vendor" placeholder="厂商名称（可由文档识别）" />
        <el-select v-model="importMetadata.productType" clearable placeholder="产品类型（可由文档识别）">
          <el-option v-for="item in products" :key="item" :label="item" :value="item" />
        </el-select>
        <el-input v-model="importMetadata.baseUrl" placeholder="API 基础地址（可由文档识别）" />
      </div>
      <el-upload
        v-if="!importPreview.length"
        class="document-upload"
        drag
        accept=".json,.yaml,.yml,.docx,.pdf,.html,.htm,application/json,application/pdf"
        :auto-upload="false"
        :show-file-list="false"
        :on-change="handleImportFile"
      >
        <el-icon class="el-icon--upload"><UploadFilled /></el-icon>
        <div class="el-upload__text">拖入产品接口文档，或 <em>点击选择 JSON 文件</em></div>
        <template #tip><div class="el-upload__tip">支持 JSON / YAML / DOCX / 文本型 PDF / HTML，最大 20 MB</div></template>
      </el-upload>

      <template v-else>
        <div class="import-product">
          <div><small>厂商</small><strong>{{ importProduct.vendor }}</strong></div>
          <div><small>产品类型</small><strong>{{ importProduct.productType }}</strong></div>
          <div><small>识别结果</small><strong>{{ importPreview.length }} 个 · {{ parseInfo.confidence }}%</strong></div>
          <el-button link type="primary" @click="resetImport">重新选择</el-button>
        </div>
        <el-alert v-if="parseInfo.warnings.length" class="parse-warning" type="warning" :closable="false" show-icon>
          <template #title>{{ parseInfo.warnings.join('；') }}</template>
        </el-alert>
        <div class="import-table">
          <el-table :data="importPreview" max-height="330">
            <el-table-column label="接口名称" min-width="170"><template #default="{row}"><el-input v-model="row.apiName" /></template></el-table-column>
            <el-table-column label="接口编码" min-width="165"><template #default="{row}"><el-input v-model="row.apiCode" /></template></el-table-column>
            <el-table-column label="方法" width="105"><template #default="{row}"><el-select v-model="row.requestMethod"><el-option v-for="method in ['GET','POST','PUT']" :key="method" :label="method" :value="method" /></el-select></template></el-table-column>
            <el-table-column label="请求地址" min-width="260"><template #default="{row}"><el-input v-model="row.requestUrl" /></template></el-table-column>
            <el-table-column label="置信度" width="90"><template #default="{row}"><span :class="['confidence',confidenceClass(row.confidence)]">{{ row.confidence }}%</span></template></el-table-column>
          </el-table>
        </div>
      </template>

      <el-collapse class="format-spec">
        <el-collapse-item title="查看格式说明" name="spec">
          <div class="spec-grid">
            <span><b>documentVersion</b> 文档版本，当前为 1.0</span>
            <span><b>product.vendor</b> 厂商名称</span>
            <span><b>product.productType</b> WAF / IDS / DB_AUDIT / EDR / SCAN</span>
            <span><b>product.baseUrl</b> 产品 API 基础地址</span>
            <span><b>interfaces[].path</b> 相对路径，也可使用 requestUrl 完整地址</span>
            <span><b>interfaces[].responseMapping</b> JSONPath 字段映射对象</span>
          </div>
        </el-collapse-item>
      </el-collapse>
      <template #footer>
        <el-button @click="importDialog=false">取消</el-button>
        <el-button type="primary" :disabled="!importPreview.length" :loading="importing" @click="confirmImport">
          导入 {{ importPreview.length || 0 }} 个接口
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { ArrowDown, CircleCheckFilled, Connection, Delete, Document, Download, Plus, Search, Timer, Upload, UploadFilled } from '@element-plus/icons-vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { computed, onMounted, reactive, ref } from 'vue'
import { useRoute } from 'vue-router'
import { collectAlerts } from '../../api/alert'
import { createApi, deleteApi, getApis, importApis, parseApiDocument, testApi, toggleApi, updateApi } from '../../api/apimgr'
import { getApplications } from '../../api/resource'
import LuxEmpty from '../../components/LuxEmpty.vue'
import PageHeader from '../../components/PageHeader.vue'
import { addOperationLog } from '../../utils/audit'

const products = ['WAF','IDS','DB_AUDIT','EDR','SCAN']
const route=useRoute()
const query = reactive({ keyword:'', applicationId:route.query.applicationId||'', productType:'', pageNum:1, pageSize:20 })
const rows=ref([]),total=ref(0),loading=ref(false),dialog=ref(false),saving=ref(false),testing=ref(null)
const applications=ref([])
const selectedRows=ref([])
const importDialog=ref(false),importing=ref(false),importPreview=ref([])
const importApplicationId=ref(query.applicationId||'')
const importProduct=reactive({vendor:'',productType:'',baseUrl:''})
const importMetadata=reactive({vendor:'',productType:'',baseUrl:''})
const parseInfo=reactive({confidence:0,warnings:[],documentType:''})
const enabledCount=computed(()=>rows.value.filter(item=>item.status===1).length)
const blank=()=>({applicationId:query.applicationId||'',apiName:'',apiCode:'',vendor:'',productType:'WAF',requestMethod:'GET',requestUrl:'',authType:'NONE',authConfig:'',requestParams:'{}',responseMapping:'',rateLimit:10,timeout:5000,status:1})
const form=reactive(blank())
const load=async()=>{loading.value=true;try{const data=await getApis(query);rows.value=data.list;total.value=data.total}finally{loading.value=false}}
const changePageSize=()=>{query.pageNum=1;load()}
const edit=row=>{Object.assign(form,blank(),row||{});dialog.value=true}
const save=async()=>{if(!form.applicationId)return ElMessage.warning('请选择所属应用');saving.value=true;try{const editing=Boolean(form.id);editing?await updateApi(form.id,form):await createApi(form);addOperationLog({module:'接口管理',feature:editing?'编辑接口':'注册接口',action:`${editing?'编辑':'注册'}接口：${form.apiName}（${form.apiCode}）`});ElMessage.success('保存成功');dialog.value=false;load()}finally{saving.value=false}}
const remove=async row=>{
  try {
    await ElMessageBox.confirm(`确认删除接口“${row.apiName}”吗？删除后不可恢复。`,'删除接口',{confirmButtonText:'确认删除',cancelButtonText:'取消',type:'warning'})
    await deleteApi(row.id)
    addOperationLog({module:'接口管理',feature:'删除接口',action:`删除接口：${row.apiName}（${row.apiCode}）`})
    rows.value=rows.value.filter(item=>item.id!==row.id)
    total.value=Math.max(0,total.value-1)
    ElMessage.success('接口已删除')
    if(!rows.value.length&&query.pageNum>1){query.pageNum--;await load()}
  } catch(error) {
    if(error!=='cancel'&&error!=='close') ElMessage.error('删除失败，请稍后重试')
  }
}
const removeSelected=async()=>{
  try {
    await ElMessageBox.confirm(`确认删除已选择的 ${selectedRows.value.length} 个接口吗？删除后不可恢复。`,'批量删除',{confirmButtonText:'确认删除',cancelButtonText:'取消',type:'warning'})
    const results=await Promise.allSettled(selectedRows.value.map(item=>deleteApi(item.id)))
    const success=results.filter(item=>item.status==='fulfilled').length
    const failed=results.length-success
    const deletedIds=new Set(selectedRows.value.filter((item,index)=>results[index].status==='fulfilled').map(item=>item.id))
    rows.value=rows.value.filter(item=>!deletedIds.has(item.id))
    total.value=Math.max(0,total.value-success)
    selectedRows.value=[]
    if(success) addOperationLog({module:'接口管理',feature:'批量删除',action:`批量删除 ${success} 个接口`})
    if(success) ElMessage.success(`已删除 ${success} 个接口`)
    if(failed) ElMessage.error(`${failed} 个接口删除失败`)
    if(!rows.value.length&&query.pageNum>1){query.pageNum--;await load()}
  } catch(error) {
    if(error!=='cancel'&&error!=='close') ElMessage.error('批量删除失败，请稍后重试')
  }
}
const changeStatus=async(row,value)=>{await toggleApi(row.id,value?1:0);row.status=value?1:0;addOperationLog({module:'接口管理',feature:'接口状态',action:`${value?'启用':'停用'}接口：${row.apiName}（${row.apiCode}）`})}
const connect=async row=>{testing.value=row.id;try{const ok=await testApi(row.id);if(ok){addOperationLog({module:'接口管理',feature:'接口测试',action:`连通性测试成功：${row.apiName}（${row.apiCode}）`});ElMessage.success('连通性测试成功')}else ElMessage.error('连通性测试失败')}finally{testing.value=null}}
const collect=async row=>{const data=await collectAlerts(row.id);addOperationLog({module:'接口管理',feature:'告警采集',action:`从接口 ${row.apiName} 拉取 ${data.collected} 条告警`});ElMessage.success(`已拉取 ${data.collected} 条告警`)}
const openApiDocs=()=>window.open('/swagger-ui/index.html','_blank','noopener,noreferrer')
const resetImport=()=>{importPreview.value=[];Object.assign(importProduct,{vendor:'',productType:'',baseUrl:''});Object.assign(parseInfo,{confidence:0,warnings:[],documentType:''})}
const openImport=()=>{resetImport();importApplicationId.value=query.applicationId||'';Object.assign(importMetadata,{vendor:'',productType:'',baseUrl:''});importDialog.value=true}
const handleImportFile=async file=>{
  if (!file.raw || file.raw.size > 20*1024*1024) return ElMessage.error('文件不能为空且不能超过 20 MB')
  if (!importApplicationId.value) return ElMessage.warning('请先选择接口所属应用')
  importing.value=true
  try {
    const result=await parseApiDocument(file.raw,importMetadata)
    Object.assign(importProduct,{vendor:result.vendor,productType:result.productType,baseUrl:result.baseUrl||''})
    Object.assign(parseInfo,{confidence:result.confidence||0,warnings:result.warnings||[],documentType:result.documentType})
    importPreview.value=(result.interfaces||[]).map(item=>({...item,applicationId:importApplicationId.value}))
    ElMessage.success(`已从 ${result.documentType} 识别 ${importPreview.value.length} 个接口`)
  } catch(error) {
    resetImport()
  } finally {
    importing.value=false
  }
}
const exampleFiles={json:'product-api-import-example.json',html:'product-api-import-example.html',docx:'product-api-import-example.docx',pdf:'product-api-import-example.pdf',openapi:'product-openapi-example.yaml'}
const downloadExample=type=>{const link=document.createElement('a');link.href=`/examples/${exampleFiles[type]}`;link.download=exampleFiles[type];link.click()}
const confidenceClass=value=>value>=90?'high':value>=70?'medium':'low'
const confirmImport=async()=>{
  if(!importApplicationId.value) return ElMessage.warning('请选择接口所属应用')
  if(importPreview.value.some(item=>!item.apiName||!item.apiCode||!item.requestMethod||!item.requestUrl)) return ElMessage.warning('请补全所有接口必填字段')
  importing.value=true
  try {
    const imported=await importApis(importPreview.value.map(item=>({...item,applicationId:importApplicationId.value})))
    addOperationLog({module:'接口管理',feature:'文档导入',action:`导入 ${imported} 个接口（${parseInfo.documentType||'接口文档'}）`})
    ElMessage.success(`成功导入 ${imported} 个接口`)
    importDialog.value=false
    load()
  } finally {
    importing.value=false
  }
}
onMounted(async()=>{const apps=await getApplications({pageNum:1,pageSize:1000});applications.value=apps.list;await load()})
</script>

<style scoped lang="scss">
.api-overview{display:grid;grid-template-columns:repeat(3,1fr) 1.35fr;gap:14px;margin-bottom:14px}
.api-overview article{height:105px;display:flex;align-items:center;gap:14px;padding:18px;position:relative}
.overview-icon{width:39px;height:39px;display:grid;place-items:center;border-radius:10px;font-size:17px;&.cyan{color:#5b55e7;background:#efefff}&.green{color:#27a875;background:#eaf8f2}&.amber{color:#d9922f;background:#fff7e9}}
.api-overview article>div:nth-child(2){display:flex;flex-direction:column;small{color:#8f939e;font-size:9px}strong{margin:3px 0;color:#242731;font:22px monospace;sup{color:#989ba5;font-size:8px}}em{color:#a1a4ad;font:6px Inter;font-style:normal;letter-spacing:.12em}}
.corner-code{position:absolute;right:13px;top:11px;color:#c4c6ce;font:8px monospace}
.quality{display:block!important;padding:18px 20px!important;>div{display:flex;align-items:center;justify-content:space-between;span{display:flex;align-items:center;gap:7px;color:#777b87;font-size:9px}i{width:5px;height:5px;border-radius:50%;background:#27a875}strong{color:#269b6e;font:17px monospace}}p{height:4px;margin:14px 0 9px;border-radius:5px;background:#edf0ef;i{display:block;width:100%;height:100%;border-radius:5px;background:#31a978}}small{color:#9b9ea8;font-size:8px}}
.toolbar-title{min-width:104px;display:flex;flex-direction:column;gap:3px;padding-right:16px;border-right:1px solid #ececf1;span{color:#4f5360;font-size:10px}small{color:#a1a4ad;font:6px Inter;letter-spacing:.12em}}
.toolbar-spacer{flex:1}.result-count{color:#898d98;font-size:8px}
.table-panel{padding:16px}.method{display:inline-flex;padding:3px 7px;border-radius:4px;color:#5b55e7;background:#efefff;font:9px monospace;&.POST{color:#268f68;background:#eaf8f2}&.PUT{color:#bd7b20;background:#fff7e9}}.form-grid{display:grid;grid-template-columns:1fr 1fr;gap:0 18px}
.import-guide{display:flex;align-items:center;gap:12px;padding:14px 15px;margin-bottom:16px;border:1px solid #e5e4f5;border-radius:9px;background:#fafaff;>span{width:36px;height:36px;display:grid;place-items:center;border-radius:9px;color:var(--primary);background:#ecebff}>div{display:flex;flex:1;flex-direction:column;gap:4px}strong{color:#3d414c;font-size:11px}p{margin:0;color:#9397a2;font-size:9px}.sample-download{display:flex;align-items:center;gap:5px;padding:7px 9px;border:1px solid #deddf0;border-radius:6px;color:var(--primary);background:#fff;font-size:9px;cursor:pointer}}
.import-metadata{display:grid;grid-template-columns:1.1fr 1fr 160px 1.25fr;gap:10px;margin-bottom:12px}
.document-upload{margin-bottom:12px;:deep(.el-upload-dragger){padding:38px 20px;border-color:#dddde7;background:#fdfdff}:deep(.el-icon--upload){color:#817cf0;font-size:38px}:deep(.el-upload__text){color:#727683;font-size:11px}:deep(.el-upload__tip){color:#a0a3ad;text-align:center;font-size:8px}}
.import-product{display:grid;grid-template-columns:1fr 1fr 1fr auto;align-items:center;padding:14px 16px;margin-bottom:12px;border:1px solid #e8e8ee;border-radius:9px;background:#fafafd;>div{display:flex;flex-direction:column;gap:4px}small{color:#9a9da7;font-size:8px}strong{color:#444854;font-size:11px}}.parse-warning{margin-bottom:10px}.import-table{padding:8px;border:1px solid #e9e9ef;border-radius:9px}.confidence{display:inline-flex;padding:3px 7px;border-radius:10px;font:8px monospace;&.high{color:#238e66;background:#e8f7f0}&.medium{color:#b57924;background:#fff4df}&.low{color:#c4525e;background:#fdebed}}.format-spec{margin-top:12px;:deep(.el-collapse-item__header){height:38px;color:#777b87;font-size:9px}.spec-grid{display:grid;grid-template-columns:1fr 1fr;gap:9px;color:#8b8f9a;font-size:8px}.spec-grid span{padding:8px;border-radius:6px;background:#fafafd}.spec-grid b{display:block;margin-bottom:3px;color:#555966;font-family:monospace}}
</style>
