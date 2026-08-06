<template><span class="status-tag" :class="{ down: !ok }"><i></i>{{ text }}</span></template>

<script setup>
defineProps({ ok: Boolean, text: { type: String, required: true } })
</script>

<style scoped>
.status-tag{display:flex;align-items:center;gap:6px;color:#29956d;font-size:8px}.status-tag i{width:6px;height:6px;border-radius:50%;background:currentColor}.status-tag.down{color:#d05b66}
</style>
