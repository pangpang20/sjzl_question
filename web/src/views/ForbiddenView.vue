<script setup lang="ts">
import { useRouter } from 'vue-router'
const router = useRouter()
</script>

<template>
  <el-result icon="warning" title="403 · 无权访问" sub-title="当前角色缺少该资源权限，或数据分级/辖区/时间窗超出授权范围。">
    <template #extra>
      <el-button type="primary" @click="router.push('/')">返回工作台</el-button>
    </template>
  </el-result>
</template>