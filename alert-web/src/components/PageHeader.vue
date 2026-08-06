<template>
  <div class="page-head">
    <div class="page-heading">
      <p class="page-kicker">{{ kicker }}</p>
      <h1 class="page-title">{{ title }}</h1>
      <p class="page-description">{{ description }}</p>
    </div>
    <div class="page-actions"><slot /></div>
  </div>
</template>

<script setup>
defineProps({
  kicker: { type: String, default: 'SECURITY OPERATIONS' },
  title: { type: String, required: true },
  description: { type: String, required: true }
})
</script>
