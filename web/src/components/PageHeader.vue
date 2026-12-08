<script setup lang="ts">
defineProps<{ title: string; description?: string; tag?: string }>()
</script>

<template>
  <header class="page-head">
    <div>
      <h2 class="page-head__title">
        {{ title }}
        <el-tag v-if="tag" size="small" effect="plain" class="page-head__tag">{{ tag }}</el-tag>
      </h2>
      <p v-if="description" class="page-head__desc">{{ description }}</p>
    </div>
    <div class="page-head__actions">
      <slot name="actions" />
    </div>
  </header>
</template>

<style scoped>
.page-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16px;
  margin-bottom: 16px;
}
.page-head__title {
  margin: 0;
  font-size: 20px;
  font-weight: 600;
  color: #1f2d3d;
  display: flex;
  align-items: center;
  gap: 8px;
}
.page-head__tag {
  font-weight: 400;
}
.page-head__desc {
  margin: 6px 0 0;
  color: #7a8899;
  font-size: 13px;
}
.page-head__actions {
  display: flex;
  gap: 8px;
  flex-shrink: 0;
}
</style>