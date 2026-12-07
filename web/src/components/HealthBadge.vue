<script setup lang="ts">
import { computed } from 'vue'
import type { HealthCheck } from '@/types'

const props = defineProps<{ check: HealthCheck }>()

const label = computed(() => {
  if (props.check.status === 'up') return '正常'
  if (props.check.status === 'degraded') return '降级'
  return '不可用'
})
</script>

<template>
  <span class="badge" :class="`badge--${check.status}`" :title="check.detail">
    {{ check.name }}：{{ label }}
  </span>
</template>

<style scoped>
.badge {
  display: inline-flex;
  align-items: center;
  padding: 2px 10px;
  border-radius: 12px;
  font-size: 12px;
  margin-right: 8px;
}
.badge--up {
  background: #e6f4ea;
  color: #1d6f42;
}
.badge--degraded {
  background: #fff4e5;
  color: #96560a;
}
.badge--down {
  background: #fdecea;
  color: #96241b;
}
</style>