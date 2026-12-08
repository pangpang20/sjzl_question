<script setup lang="ts">
import { computed } from 'vue'
import { isMasked } from '@/auth/session'

const props = defineProps<{ row: Record<string, unknown> | null; field: string; empty?: string }>()

const value = computed(() => {
  const raw = props.row?.[props.field]
  if (raw === null || raw === undefined || raw === '') return props.empty ?? '—'
  if (Array.isArray(raw)) return raw.join('、')
  return String(raw)
})

const masked = computed(() => isMasked(props.row as { masked_fields?: string[] } | null, props.field))
</script>

<template>
  <span class="masked-cell">
    <el-tag v-if="masked" size="small" type="warning" effect="plain" class="masked-cell__tag">已脱敏</el-tag>
    <span :class="{ 'masked-cell__value': masked }">{{ value }}</span>
  </span>
</template>

<style scoped>
.masked-cell {
  display: inline-flex;
  align-items: center;
  gap: 6px;
}
.masked-cell__tag {
  transform: scale(0.9);
}
.masked-cell__value {
  color: #a06a12;
  font-family: 'SF Mono', Menlo, monospace;
}
</style>