<script setup lang="ts">
import { computed } from 'vue'

const props = defineProps<{ score: number }>()

const type = computed(() => (props.score >= 85 ? 'danger' : props.score >= 70 ? 'warning' : props.score >= 50 ? '' : 'success'))
const label = computed(() => (props.score >= 85 ? '极高' : props.score >= 70 ? '高' : props.score >= 50 ? '中' : '低'))
</script>

<template>
  <el-tag :type="type" effect="dark" round>
    {{ score }} · {{ label }}
  </el-tag>
</template>