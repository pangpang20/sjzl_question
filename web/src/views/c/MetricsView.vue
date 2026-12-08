<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import PageHeader from '@/components/PageHeader.vue'
import { ApiError, createApi } from '@/api/client'
import { hasPermission } from '@/auth/session'
import type { ErMetrics } from '@/types'

const api = createApi()
const metrics = ref<ErMetrics | null>(null)
const loading = ref(false)
const running = ref(false)
const lastRun = ref<string>('')

async function load() {
  loading.value = true
  try {
    metrics.value = await api.erMetrics()
  } catch (exception) {
    ElMessage.error(exception instanceof ApiError ? exception.message : '加载基线指标失败')
  } finally {
    loading.value = false
  }
}

async function run() {
  running.value = true
  try {
    const result = await api.erRun()
    lastRun.value = `MATCH ${result.matched} · POSSIBLE ${result.possible} · UNMATCHED ${result.unmatched}`
    ElMessage.success('对齐演示已重跑')
  } catch (exception) {
    ElMessage.error(exception instanceof ApiError ? exception.message : '重跑失败')
  } finally {
    running.value = false
  }
}

onMounted(load)
</script>

<template>
  <div class="page">
    <PageHeader title="对齐基线评测" tag="C3 · P1"
      description="文本匹配基线（Ditto 口径）与 GNN 结构的 F1 对比。演示级确定性数值，未在真实政务数据上实测。">
      <template #actions>
        <el-button :disabled="!hasPermission('c:run')" type="primary" :loading="running" @click="run">重跑对齐演示</el-button>
      </template>
    </PageHeader>

    <el-alert v-if="metrics?.pending_verification" type="warning" :closable="false" show-icon class="notice"
      title="演示值：以下指标为合成样本上的确定性演示数值，标注「待验证」，不作为生产结论。" />

    <div v-loading="loading" class="stat-grid">
      <div class="stat-card">
        <div class="stat-card__label">文本基线 F1</div>
        <div class="stat-card__value">{{ metrics?.text_baseline_f1 ?? '—' }}</div>
        <div class="stat-card__hint">Ditto 口径（演示）</div>
      </div>
      <div class="stat-card">
        <div class="stat-card__label">GNN 对齐 F1</div>
        <div class="stat-card__value">{{ metrics?.gnn_f1 ?? '—' }}</div>
        <div class="stat-card__hint">图注意力 + 对比学习（演示）</div>
      </div>
      <div class="stat-card">
        <div class="stat-card__label">相对提升</div>
        <div class="stat-card__value">+{{ metrics?.delta_pp ?? '—' }} pp</div>
        <div class="stat-card__hint">目标 3~5 个点（待真实数据验证）</div>
      </div>
      <div class="stat-card">
        <div class="stat-card__label">Precision / Recall</div>
        <div class="stat-card__value">{{ metrics?.precision ?? '—' }} / {{ metrics?.recall ?? '—' }}</div>
        <div class="stat-card__hint">{{ metrics?.dataset ?? '演示样本' }}</div>
      </div>
    </div>

    <section class="card">
      <h3 class="section-title">说明</h3>
      <p class="muted">{{ metrics?.note ?? '尚未加载到指标。' }}</p>
      <p v-if="lastRun" class="mono">最近一次重跑：{{ lastRun }}</p>
    </section>
  </div>
</template>

<style scoped>
.notice {
  margin-bottom: 14px;
}
</style>