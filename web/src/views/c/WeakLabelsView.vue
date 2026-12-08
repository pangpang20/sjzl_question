<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import PageHeader from '@/components/PageHeader.vue'
import { ApiError, createApi } from '@/api/client'
import { hasPermission } from '@/auth/session'
import type { WeakLabel } from '@/types'

const api = createApi()
const rows = ref<WeakLabel[]>([])
const loading = ref(false)

async function load() {
  loading.value = true
  try {
    rows.value = await api.listWeakLabels()
  } catch (exception) {
    ElMessage.error(exception instanceof ApiError ? exception.message : '加载标签函数失败')
  } finally {
    loading.value = false
  }
}

async function toggle(row: WeakLabel) {
  try {
    const updated = await api.toggleWeakLabel(row.id, !row.enabled)
    row.enabled = updated.enabled
    ElMessage.success(`标签函数「${row.name}」已${updated.enabled ? '启用' : '停用'}`)
  } catch (exception) {
    ElMessage.error(exception instanceof ApiError ? exception.message : '切换失败')
  }
}

onMounted(load)
</script>

<template>
  <div class="page">
    <PageHeader title="弱监督标签函数" tag="C2 · P1"
      description="规则型标签函数（LF）聚合去噪生成带概率弱标签；覆盖率与准确率为演示值，待真实标注验证。">
    </PageHeader>

    <section class="card">
      <el-table :data="rows" v-loading="loading" border stripe>
        <el-table-column prop="id" label="ID" width="80" />
        <el-table-column prop="name" label="标签函数" min-width="200" />
        <el-table-column prop="rule" label="规则" min-width="280">
          <template #default="{ row }"><span class="mono">{{ row.rule }}</span></template>
        </el-table-column>
        <el-table-column prop="coverage" label="覆盖率" width="110">
          <template #default="{ row }"><el-progress :percentage="Math.round(Number(row.coverage) * 100)" /></template>
        </el-table-column>
        <el-table-column prop="accuracy" label="准确率" width="110">
          <template #default="{ row }">{{ Number(row.accuracy).toFixed(2) }}</template>
        </el-table-column>
        <el-table-column prop="weight" label="权重" width="90" />
        <el-table-column label="启用" width="100">
          <template #default="{ row }">
            <el-switch :model-value="row.enabled" :disabled="!hasPermission('c:update')" @change="toggle(row)" />
          </template>
        </el-table-column>
        <template #empty><el-empty description="暂无标签函数" :image-size="80" /></template>
      </el-table>
    </section>
  </div>
</template>