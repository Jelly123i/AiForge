<template>
  <div class="empty-lux">
    <div>
      <div class="empty-lux__icon"><el-icon :size="22"><DataAnalysis /></el-icon></div>
      <strong>{{ title }}</strong>
      <small>{{ description }}</small>
    </div>
  </div>
</template>

<script setup>
import { DataAnalysis } from '@element-plus/icons-vue'
defineProps({
  title: { type: String, default: '暂无数据' },
  description: { type: String, default: '数据接入后将在此呈现' }
})
</script>
