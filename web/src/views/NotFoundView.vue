<script setup lang="ts">
import { useRouter } from 'vue-router'
const router = useRouter()
</script>

<template>
  <el-result icon="info" title="404 · 页面不存在" sub-title="请从左侧菜单进入功能页面。">
    <template #extra>
      <el-button type="primary" @click="router.push('/')">返回工作台</el-button>
    </template>
  </el-result>
</template>