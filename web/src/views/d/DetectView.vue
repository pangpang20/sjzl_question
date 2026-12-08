<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import PageHeader from '@/components/PageHeader.vue'
import { ApiError, createApi } from '@/api/client'
import { hasPermission } from '@/auth/session'
import type { DetectionRun } from '@/types'

const api = createApi()
const router = useRouter()
const runs = ref<DetectionRun[]>([])
const loading = ref(false)
const running = ref(false)
const scope = ref('2026-W49 增量')

const columns = [
  { prop: 'id', label: '运行 ID', width: 90 },
  { prop: 'scope', label: '范围', minWidth: 160 },
  { prop: 'price_anomalies', label: '价格异常', width: 110 },
  { prop: 'three_flow_breaches', label: '三流背离', width: 110 },
  { prop: 'suspects', label: '新增嫌疑', width: 110 },
  { prop: 'operator', label: '操作人', width: 120 },
  { prop: 'created_at', label: '运行时间', width: 180 }
]

async function load() {
  loading.value = true
  try {
    runs.value = await api.listDetectionRuns()
  } catch (exception) {
    ElMessage.error(exception instanceof ApiError ? exception.message : '加载检测运行记录失败')
  } finally {
    loading.value = false
  }
}

async function run() {
  running.value = true
  try {
    const result = await api.detect(scope.value)
    ElMessage.success(
      `检测完成：价格异常 ${result.price_anomalies} · 三流背离 ${result.three_flow_breaches} · 新增嫌疑 ${result.suspects}`
    )
    await load()
    router.push('/d/suspects')
  } catch (exception) {
    ElMessage.error(exception instanceof ApiError ? exception.message : '检测运行失败')
  } finally {
    running.value = false
  }
}

onMounted(load)
</script>

<template>
  <div class="page">
    <PageHeader title="检测运行" tag="D1–D4"
      description="回流环 / 价格异常 / 三流合一 / 团伙评分的确定性演示编排：重算严重度，并把高偏离且无在查嫌疑的企业转入嫌疑清单。">
      <template #actions />
    </PageHeader>

    <section class="card run">
      <el-input v-model="scope" style="max-width: 260px" placeholder="运行范围" />
      <el-button :disabled="!hasPermission('d:run')" type="primary" :loading="running" @click="run">
        运行检测
      </el-button>
      <span class="muted">演示级确定性输出，非生产结论。</span>
    </section>

    <section class="card">
      <h3 class="section-title">历史运行</h3>
      <el-table :data="runs" v-loading="loading" border stripe>
        <el-table-column v-for="column in columns" :key="column.prop" :prop="column.prop" :label="column.label"
          :width="column.width" :min-width="column.minWidth" />
        <template #empty><el-empty description="暂无运行记录" :image-size="80" /></template>
      </el-table>
    </section>
  </div>
</template>

<style scoped>
.run {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-bottom: 14px;
}
</style>