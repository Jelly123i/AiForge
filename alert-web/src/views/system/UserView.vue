<template>
  <div>
    <PageHeader kicker="IDENTITY & ACCESS" title="用户与访问管理" description="维护平台账号、访问状态和身份安全策略">
      <el-button class="soft-button"><el-icon><Key /></el-icon>权限策略</el-button>
      <el-button class="premium-button" @click="edit()"><el-icon><Plus /></el-icon>新增用户</el-button>
    </PageHeader>
    <section class="identity-banner panel">
      <div class="identity-visual"><span><el-icon><Lock /></el-icon></span><i></i><i></i></div>
      <div class="identity-copy"><small>IDENTITY PROTECTION</small><strong>身份安全防护已启用</strong><p>所有登录行为均经过 JWT 鉴权并纳入安全审计。</p></div>
      <div class="identity-stats"><div><small>用户总数</small><strong>{{ total }}</strong></div><div><small>正常账号</small><strong class="green">{{ activeCount }}</strong></div><div><small>停用账号</small><strong>{{ total-activeCount }}</strong></div></div>
    </section>
    <section class="panel toolbar-panel"><div class="toolbar-title"><span>用户目录</span><small>USER DIRECTORY</small></div><el-input v-model="query.keyword" clearable placeholder="搜索用户名或姓名" style="width:280px" @keyup.enter="load"><template #prefix><el-icon><Search /></el-icon></template></el-input><el-button class="soft-button" @click="load">查询</el-button><span class="toolbar-spacer"></span><span class="security-status"><i></i>访问控制正常</span></section>
    <section class="panel table-panel">
      <el-table v-loading="loading" :data="rows">
        <el-table-column prop="username" label="用户名" width="150" />
        <el-table-column prop="realName" label="姓名" width="150" />
        <el-table-column prop="email" label="邮箱" min-width="200" />
        <el-table-column prop="phone" label="手机" width="150" />
        <el-table-column label="状态" width="100"><template #default="{row}"><span :class="['status',{off:row.status!==1}]">{{ row.status===1?'正常':'禁用' }}</span></template></el-table-column>
        <el-table-column prop="createTime" label="创建时间" width="180" />
        <el-table-column label="操作" width="130"><template #default="{row}"><el-button link type="primary" @click="edit(row)">编辑</el-button><el-popconfirm title="确认删除用户？" @confirm="remove(row)"><template #reference><el-button link type="danger">删除</el-button></template></el-popconfirm></template></el-table-column>
        <template #empty><LuxEmpty title="暂无用户记录" description="新增平台用户并配置访问权限" /></template>
      </el-table>
      <el-pagination v-model:current-page="query.pageNum" :page-size="query.pageSize" :total="total" layout="total, prev, pager, next" @change="load" />
    </section>
    <el-dialog v-model="dialog" :title="form.id?'编辑用户':'新增用户'" width="520px">
      <el-form label-width="85px">
        <el-form-item label="用户名" required><el-input v-model="form.username" :disabled="!!form.id" /></el-form-item>
        <el-form-item v-if="!form.id" label="初始密码" required><el-input v-model="form.password" type="password" show-password /></el-form-item>
        <el-form-item label="姓名"><el-input v-model="form.realName" /></el-form-item>
        <el-form-item label="邮箱"><el-input v-model="form.email" /></el-form-item>
        <el-form-item label="手机"><el-input v-model="form.phone" /></el-form-item>
        <el-form-item label="状态"><el-radio-group v-model="form.status"><el-radio :value="1">正常</el-radio><el-radio :value="0">禁用</el-radio></el-radio-group></el-form-item>
      </el-form>
      <template #footer><el-button @click="dialog=false">取消</el-button><el-button type="primary" :loading="saving" @click="save">保存</el-button></template>
    </el-dialog>
  </div>
</template>

<script setup>
import { Key, Lock, Plus, Search } from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus'
import { computed, onMounted, reactive, ref } from 'vue'
import { createUser, deleteUser, getUsers, updateUser } from '../../api/system'
import LuxEmpty from '../../components/LuxEmpty.vue'
import PageHeader from '../../components/PageHeader.vue'
import { addOperationLog } from '../../utils/audit'

const query=reactive({keyword:'',pageNum:1,pageSize:20}),rows=ref([]),total=ref(0),loading=ref(false),dialog=ref(false),saving=ref(false)
const activeCount=computed(()=>rows.value.filter(item=>item.status===1).length)
const blank=()=>({username:'',password:'',realName:'',email:'',phone:'',status:1})
const form=reactive(blank())
const load=async()=>{loading.value=true;try{const data=await getUsers(query);rows.value=data.list;total.value=data.total}finally{loading.value=false}}
const edit=row=>{Object.assign(form,blank(),row||{});dialog.value=true}
const save=async()=>{saving.value=true;try{const editing=Boolean(form.id);editing?await updateUser(form.id,form):await createUser(form);addOperationLog({module:'用户管理',feature:editing?'编辑用户':'新增用户',action:`${editing?'编辑':'新增'}用户：${form.username}`});ElMessage.success('保存成功');dialog.value=false;load()}finally{saving.value=false}}
const remove=async row=>{await deleteUser(row.id);addOperationLog({module:'用户管理',feature:'删除用户',action:`删除用户：${row.username}`});ElMessage.success('已删除');load()}
onMounted(load)
</script>

<style scoped lang="scss">
.identity-banner{height:115px;display:grid;grid-template-columns:92px 1fr 440px;align-items:center;padding:0 24px;margin-bottom:14px}
.identity-visual{width:60px;height:60px;position:relative;display:grid;place-items:center;border:1px solid #dddafa;border-radius:50%;background:#fafaff;span{width:39px;height:39px;display:grid;place-items:center;border-radius:50%;color:#5b55e7;background:#efefff}i{position:absolute;width:5px;height:5px;border-radius:50%;background:#27a875}i:nth-child(2){top:4px;left:27px}i:nth-child(3){right:4px;bottom:16px;opacity:.5}}
.identity-copy{display:flex;flex-direction:column;gap:4px;small{color:#5b55e7;font:7px Inter;letter-spacing:.15em}strong{color:#292c36;font-size:14px;font-weight:600}p{margin:0;color:#9296a1;font-size:9px}}
.identity-stats{display:grid;grid-template-columns:repeat(3,1fr);>div{display:flex;flex-direction:column;gap:5px;padding-left:24px;border-left:1px solid #ececf1}small{color:#9a9da7;font-size:8px}strong{color:#292c36;font:20px monospace;&.green{color:#27a875}}}
.toolbar-title{min-width:104px;display:flex;flex-direction:column;gap:3px;padding-right:16px;border-right:1px solid #ececf1;span{color:#4f5360;font-size:10px}small{color:#a1a4ad;font:6px Inter;letter-spacing:.12em}}
.toolbar-spacer{flex:1}.security-status{display:flex;align-items:center;gap:6px;color:#858995;font-size:8px;i{width:5px;height:5px;border-radius:50%;background:#27a875}}
.table-panel{padding:16px}.status{color:#269b6e;&::before{content:"";display:inline-block;width:6px;height:6px;margin-right:7px;border-radius:50%;background:currentColor}&.off{color:#9a9da7}}
</style>
