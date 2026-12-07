<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import HealthBadge from '@/components/HealthBadge.vue'
import { ApiError, createApi } from '@/api/client'
import { SOURCE_LABELS, STATUS_LABELS, type HealthResponse, type IngestJob } from '@/types'

const api = createApi()
const health = ref<HealthResponse | null>(null)
const jobs = ref<IngestJob[]>([])
const loading = ref(false)
const error = ref('')

const overallLabel = computed(() => {
  if (!health.value) return '检测中'
  return health.value.status === 'ok' ? '系统就绪' : '降级运行'
})

async function refresh() {
  loading.value = true
  error.value = ''
  try {
    const [healthResult, jobResult] = await Promise.all([api.health(), api.listJobs()])
    health.value = healthResult
    jobs.value = jobResult
  } catch (exception) {
    error.value = exception instanceof ApiError ? exception.message : '无法连接平台层服务'
  } finally {
    loading.value = false
  }
}

function sourceLabel(source: string) {
  return SOURCE_LABELS[source] ?? source
}

function statusLabel(status: string) {
  return STATUS_LABELS[status] ?? status
}

onMounted(refresh)
</script>

<template>
  <main class="dashboard">
    <header class="dashboard__head">
      <div>
        <h1>政务数据治理工作台</h1>
        <p class="subtitle">
          保密对齐（PPRL）→ 实体融合（ER/GNN）→ 闭环反骗税 · 里程碑 M1（模块 A 数据接入）
        </p>
      </div>
      <button class="refresh" :disabled="loading" data-test="refresh" @click="refresh">
        {{ loading ? '刷新中…' : '刷新' }}
      </button>
    </header>

    <section class="panel" data-test="health-panel">
      <h2>系统状态 · {{ overallLabel }}</h2>
      <div v-if="health" class="badges">
        <HealthBadge v-for="check in health.checks" :key="check.name" :check="check" />
      </div>
      <p v-else class="hint">尚未获取到平台层健康信息。</p>
      <p v-if="error" class="error" data-test="error">{{ error }}</p>
    </section>

    <section class="panel">
      <h2>模块 A · 导入任务</h2>
      <table v-if="jobs.length" class="jobs" data-test="job-table">
        <thead>
          <tr>
            <th>任务号</th>
            <th>数据源</th>
            <th>模式</th>
            <th>状态</th>
            <th>读取</th>
            <th>通过</th>
            <th>失败</th>
            <th>阻断原因</th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="job in jobs" :key="job.job_ref">
            <td class="mono">{{ job.job_ref }}</td>
            <td>{{ sourceLabel(job.source_sys) }}</td>
            <td>{{ job.mode === 'incremental' ? '增量' : '全量' }}</td>
            <td>
              <span class="status" :class="`status--${job.status.toLowerCase()}`">
                {{ statusLabel(job.status) }}
              </span>
            </td>
            <td>{{ job.total_rows ?? 0 }}</td>
            <td>{{ job.accepted_rows ?? 0 }}</td>
            <td>{{ job.rejected_rows ?? 0 }}</td>
            <td>{{ job.block_reason ?? '—' }}</td>
          </tr>
        </tbody>
      </table>
      <p v-else class="hint">暂无导入任务。平台层与算法层启动后即可通过 /api/v1/ingest/jobs 触发导入。</p>
    </section>

    <section class="panel">
      <h2>里程碑进度</h2>
      <ul class="milestones">
        <li class="done">M1（S1）三端骨架 + 模块 A 数据接入/分级/质量</li>
        <li>M2（S2）PPRL 保密对齐 B1~B6</li>
        <li>M3（S3）弱监督 + Ditto + GNN + ILP</li>
        <li>M4（S4）闭环反骗税检测</li>
        <li>M5（S5）工作台 + MDM + 试点核查</li>
      </ul>
    </section>
  </main>
</template>

<style scoped>
.dashboard {
  max-width: 1080px;
  margin: 0 auto;
  padding: 32px 24px 64px;
  font-family: 'PingFang SC', 'Microsoft YaHei', system-ui, sans-serif;
  color: #1f2329;
}
.dashboard__head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16px;
}
h1 {
  font-size: 24px;
  margin: 0 0 6px;
}
.subtitle {
  margin: 0;
  color: #5f6b7a;
  font-size: 14px;
}
.refresh {
  border: 1px solid #d0d7de;
  background: #fff;
  border-radius: 6px;
  padding: 6px 16px;
  cursor: pointer;
}
.refresh:disabled {
  cursor: progress;
  color: #8a94a1;
}
.panel {
  margin-top: 24px;
  border: 1px solid #e5e8ec;
  border-radius: 10px;
  padding: 16px 20px;
  background: #fff;
}
.panel h2 {
  font-size: 16px;
  margin: 0 0 12px;
}
.badges {
  display: flex;
  flex-wrap: wrap;
  gap: 4px;
}
.hint {
  color: #8a94a1;
  font-size: 13px;
  margin: 0;
}
.error {
  color: #96241b;
  font-size: 13px;
}
.jobs {
  width: 100%;
  border-collapse: collapse;
  font-size: 13px;
}
.jobs th,
.jobs td {
  text-align: left;
  padding: 8px 10px;
  border-bottom: 1px solid #f0f2f5;
}
.jobs th {
  color: #5f6b7a;
  font-weight: 500;
}
.mono {
  font-family: 'SF Mono', Menlo, monospace;
  font-size: 12px;
}
.status {
  padding: 2px 8px;
  border-radius: 10px;
  font-size: 12px;
  background: #eef1f5;
}
.status--succeeded {
  background: #e6f4ea;
  color: #1d6f42;
}
.status--partial {
  background: #fff4e5;
  color: #96560a;
}
.status--blocked,
.status--failed {
  background: #fdecea;
  color: #96241b;
}
.milestones {
  margin: 0;
  padding-left: 18px;
  font-size: 13px;
  line-height: 1.9;
  color: #5f6b7a;
}
.milestones .done {
  color: #1d6f42;
  font-weight: 600;
}
</style>