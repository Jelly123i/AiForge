<template>
  <section class="maintenance-section">
    <header><div><strong>{{ title }}</strong><small>{{ subtitle }}</small></div><slot name="status" /></header>
    <slot />
  </section>
</template>

<script setup>
defineProps({ title: { type: String, required: true }, subtitle: { type: String, default: '' } })
</script>

<style scoped>
.maintenance-section{margin-bottom:14px;border:1px solid #e6e8ee;border-radius:9px;background:#fff;box-shadow:0 2px 7px rgba(33,39,64,.025)}.maintenance-section>header{height:53px;display:flex;align-items:center;justify-content:space-between;padding:0 19px;border-bottom:1px solid #ececf1}.maintenance-section>header>div{display:flex;flex-direction:column;gap:3px}.maintenance-section header strong{color:#393d48;font-size:11px}.maintenance-section header small{color:#a0a3ad;font:7px Inter;letter-spacing:.12em}
</style>
