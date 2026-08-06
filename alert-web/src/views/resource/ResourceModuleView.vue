<template>
  <div>
    <PageHeader :kicker="page.kicker" :title="page.title" :description="page.description">
      <el-button class="soft-button" @click="showPending('批量导入')"><el-icon><Upload /></el-icon>批量导入</el-button>
      <el-button class="premium-button" @click="showPending(page.action)"><el-icon><Plus /></el-icon>{{ page.action }}</el-button>
    </PageHeader>

    <section class="resource-overview">
      <article v-for="item in page.metrics" :key="item.label" class="panel">
        <span class="metric-icon"><el-icon><component :is="item.icon" /></el-icon></span>
        <div><small>{{ item.label }}</small><strong>0</strong><em>{{ item.code }}</em></div>
      </article>
    </section>

    <section class="panel toolbar-panel">
      <div class="toolbar-title"><span>{{ page.catalog }}</span><small>{{ page.catalogCode }}</small></div>
      <el-input v-model="keyword" clearable :placeholder="page.placeholder" style="width:300px">
        <template #prefix><el-icon><Search /></el-icon></template>
      </el-input>
      <el-button class="soft-button">查询</el-button>
      <span class="toolbar-spacer"></span>
      <span class="result-count">共 0 条记录</span>
    </section>

    <section class="panel table-panel">
      <el-table :data="[]">
        <el-table-column v-for="column in page.columns" :key="column.label" :label="column.label" :min-width="column.width" />
        <template #empty><LuxEmpty :title="page.emptyTitle" :description="page.emptyDescription" /></template>
      </el-table>
      <el-pagination :total="0" :page-size="20" layout="total, prev, pager, next" />
    </section>
  </div>
</template>

<script setup>
import { Collection, Files, Key, Link, Plus, Search, Upload } from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus'
import { computed, ref } from 'vue'
import LuxEmpty from '../../components/LuxEmpty.vue'
import PageHeader from '../../components/PageHeader.vue'

const props = defineProps({
  module: { type: String, required: true }
})

const pages = {
  applications: {
    kicker: 'APPLICATION RESOURCES', title: '应用资源', description: '统一登记业务应用、所属系统及其接口关联关系',
    action: '登记应用', catalog: '应用目录', catalogCode: 'APPLICATION CATALOG', placeholder: '搜索应用名称或编码',
    metrics: [
      { label: '应用总数', code: 'REGISTERED APPS', icon: Collection },
      { label: '关联接口', code: 'LINKED APIS', icon: Link },
      { label: '运行中应用', code: 'ONLINE APPS', icon: Collection }
    ],
    columns: [{ label: '应用名称', width: 180 }, { label: '应用编码', width: 160 }, { label: '所属系统', width: 160 }, { label: '关联接口', width: 120 }, { label: '状态', width: 100 }, { label: '更新时间', width: 170 }, { label: '操作', width: 120 }],
    emptyTitle: '暂无应用资源', emptyDescription: '登记第一个业务应用后，可关联已有 API 接口'
  },
  accounts: {
    kicker: 'RESOURCE ACCOUNTS', title: '资源账号', description: '集中维护接口调用账号、凭证类型和授权状态',
    action: '新增账号', catalog: '账号目录', catalogCode: 'ACCOUNT CATALOG', placeholder: '搜索账号名称或所属应用',
    metrics: [
      { label: '账号总数', code: 'RESOURCE ACCOUNTS', icon: Key },
      { label: '有效凭证', code: 'ACTIVE CREDENTIALS', icon: Key },
      { label: '关联应用', code: 'LINKED APPS', icon: Link }
    ],
    columns: [{ label: '账号名称', width: 180 }, { label: '所属应用', width: 170 }, { label: '凭证类型', width: 130 }, { label: '授权范围', width: 180 }, { label: '状态', width: 100 }, { label: '更新时间', width: 170 }, { label: '操作', width: 120 }],
    emptyTitle: '暂无资源账号', emptyDescription: '新增调用账号，用于应用与 API 的鉴权关联'
  },
  files: {
    kicker: 'FILE RESOURCES', title: '文件资源', description: '统一管理接口文档、证书、配置文件及其他资源附件',
    action: '上传文件', catalog: '文件目录', catalogCode: 'FILE CATALOG', placeholder: '搜索文件名称或资源类型',
    metrics: [
      { label: '文件总数', code: 'RESOURCE FILES', icon: Files },
      { label: '文档资源', code: 'DOCUMENTS', icon: Files },
      { label: '证书文件', code: 'CERTIFICATES', icon: Key }
    ],
    columns: [{ label: '文件名称', width: 220 }, { label: '资源类型', width: 130 }, { label: '所属应用', width: 170 }, { label: '文件大小', width: 110 }, { label: '状态', width: 100 }, { label: '上传时间', width: 170 }, { label: '操作', width: 140 }],
    emptyTitle: '暂无文件资源', emptyDescription: '上传接口文档、证书或配置文件后将在此统一管理'
  }
}

const keyword = ref('')
const page = computed(() => pages[props.module] || pages.applications)
const showPending = action => ElMessage.info(`${action}功能框架已就绪，具体字段与规则确认后接入`)
</script>

<style scoped lang="scss">
.resource-overview{display:grid;grid-template-columns:repeat(3,1fr);gap:14px;margin-bottom:14px}
.resource-overview article{height:102px;position:relative;display:flex;align-items:center;gap:15px;padding:0 20px}
.metric-icon{width:42px;height:42px;display:grid;place-items:center;border-radius:11px;color:var(--primary);background:#efefff;font-size:19px}
.resource-overview article>div{display:flex;flex-direction:column;gap:2px}
.resource-overview small{color:#9498a3;font-size:8px}.resource-overview strong{color:#292d38;font:20px monospace}.resource-overview em{color:#aaaeb7;font:6px Inter;letter-spacing:.12em}
.toolbar-title{min-width:112px;display:flex;flex-direction:column;gap:3px;padding-right:16px;border-right:1px solid #ececf1}
.toolbar-title span{color:#4f5360;font-size:10px}.toolbar-title small{color:#a1a4ad;font:6px Inter;letter-spacing:.12em}
.toolbar-spacer{flex:1}.result-count{color:#9599a4;font-size:8px}.table-panel{padding:16px}.el-pagination{justify-content:flex-end;margin-top:14px}
@media(max-width:1000px){.resource-overview{grid-template-columns:1fr}}
</style>
