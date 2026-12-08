<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import PageHeader from '@/components/PageHeader.vue'
import { ApiError, createApi } from '@/api/client'
import { hasPermission } from '@/auth/session'
import type { AuditLog } from '@/types'

const api = createApi()
const rows = ref<AuditLog[]>([])
const loading = ref(false)
const range = ref<[string, string] | null>(null)
const filters = reactive({ op: '', operator: '' })

async function load() {
  loading.value = true
  try {
    rows.value = await api.listAudit({
      op: filters.op || undefined,
      operator: filters.operator || undefined,
      from: range.value?.[0] || undefined,
      to: range.value?.[1] || undefined,
      limit: 200
    })
  } catch (exception) {
    ElMessage.error(exception instanceof ApiError ? exception.message : '加载审计日志失败')
  } finally {
    loading.value = false
  }
}

function exportLogs() {
  const blob = new Blob([JSON.stringify(rows.value, null, 2)], { type: 'application/json' })
  const url = URL.createObjectURL(blob)
  const link = document.createElement('a')
  link.href = url
  link.download = `audit-${Date.now()}.json`
  link.click()
  URL.revokeObjectURL(url)
}

onMounted(load)
</script>

<template>
  <div class="page">
    <PageHeader title="审计日志" tag="E2"
      description="全程留痕、只追加；支持按操作类型、操作人与时间范围检索。">
      <template #actions>
        <el-button v-if="hasPermission('audit:export')" @click="exportLogs">导出</el-button>
      </template>
    </PageHeader>

    <section class="card">
      <div class="bar">
        <el-input v-model="filters.op" placeholder="操作类型，如 SUSPECT_REVIEW" clearable style="width: 240px" />
        <el-input v-model="filters.operator" placeholder="操作人，如 customs01" clearable style="width: 200px" />
        <el-date-picker v-model="range" type="datetimerange" start-placeholder="开始时间" end-placeholder="结束时间"
          value-format="YYYY-MM-DDTHH:mm:ss" style="width: 360px" />
        <el-button type="primary" :loading="loading" @click="load">检索</el-button>
      </div>
      <el-table :data="rows" v-loading="loading" border stripe>
        <el-table-column prop="id" label="ID" width="80" />
        <el-table-column prop="op" label="操作类型" width="220">
          <template #default="{ row }"><el-tag effect="plain">{{ row.op }}</el-tag></template>
        </el-table-column>
        <el-table-column prop="operator" label="操作人" width="130" />
        <el-table-column prop="target" label="对象" min-width="220" show-overflow-tooltip />
        <el-table-column prop="dpEpsilon" label="DP ε" width="90" />
        <el-table-column prop="detail" label="明细（元数据）" min-width="280" show-overflow-tooltip />
        <el-table-column prop="createdAt" label="时间" width="190" />
        <template #empty><el-empty description="无审计记录" :image-size="80" /></template>
      </el-table>
    </section>
  </div>
</template>

<style scoped>
.bar {
  display: flex;
  gap: 10px;
  flex-wrap: wrap;
  margin-bottom: 12px;
}
</style>