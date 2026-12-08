<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import * as echarts from 'echarts'
import HealthBadge from '@/components/HealthBadge.vue'
import PageHeader from '@/components/PageHeader.vue'
import { ApiError, createApi } from '@/api/client'
import { authState, hasPermission } from '@/auth/session'
import { SOURCE_LABELS, STATUS_LABELS } from '@/types'
import type { HealthResponse, IngestJob, ModuleDSummary } from '@/types'

const api = createApi()
const router = useRouter()
const health = ref<HealthResponse | null>(null)
const jobs = ref<IngestJob[]>([])
const summary = ref<ModuleDSummary | null>(null)
const loading = ref(false)
const error = ref('')

const riskChart = ref<HTMLDivElement | null>(null)
const jurisdictionChart = ref<HTMLDivElement | null>(null)
let riskInstance: echarts.ECharts | null = null
let jurisdictionInstance: echarts.ECharts | null = null

const overallLabel = computed(() => {
  if (!health.value) return '检测中'
  return health.value.status === 'ok' ? '系统就绪' : '降级运行'
})

function sourceLabel(source: string) {
  return SOURCE_LABELS[source] ?? source
}

function statusLabel(status: string) {
  return STATUS_LABELS[status] ?? status
}

async function refresh() {
  loading.value = true
  error.value = ''
  try {
    const [healthResult, jobResult, summaryResult] = await Promise.all([
      api.health(),
      api.listJobs(),
      api.dSummary()
    ])
    health.value = healthResult
    jobs.value = jobResult
    summary.value = summaryResult
  } catch (exception) {
    error.value = exception instanceof ApiError ? exception.message : '无法连接平台层服务'
  } finally {
    loading.value = false
  }
}

function supportsCanvas(): boolean {
  if (typeof navigator !== 'undefined' && navigator.userAgent.includes('jsdom')) return false
  try {
    const canvas = document.createElement('canvas')
    return Boolean(canvas.getContext && canvas.getContext('2d'))
  } catch {
    return false
  }
}

function renderCharts() {
  if (!summary.value || !supportsCanvas()) return
  try {
    if (riskChart.value) {
      riskInstance ??= echarts.init(riskChart.value)
      const distribution = summary.value.risk_distribution ?? {}
      riskInstance.setOption({
        tooltip: { trigger: 'axis' },
        grid: { left: 40, right: 16, top: 20, bottom: 30 },
        xAxis: { type: 'category', data: Object.keys(distribution) },
        yAxis: { type: 'value', minInterval: 1 },
        series: [{
          type: 'bar',
          data: Object.values(distribution),
          barWidth: 26,
          itemStyle: { color: '#1f6feb', borderRadius: [6, 6, 0, 0] }
        }]
      })
    }
    if (jurisdictionChart.value) {
      jurisdictionInstance ??= echarts.init(jurisdictionChart.value)
      const byJurisdiction = summary.value.by_jurisdiction ?? {}
      jurisdictionInstance.setOption({
        tooltip: { trigger: 'item' },
        legend: { bottom: 0 },
        series: [{
          type: 'pie',
          radius: ['46%', '68%'],
          center: ['50%', '44%'],
          data: Object.entries(byJurisdiction).map(([name, value]) => ({ name, value })),
          label: { formatter: '{b}\n{c}' }
        }]
      })
    }
  } catch {
    /* 无 canvas 环境（测试）跳过图表 */
  }
}

function resizeCharts() {
  riskInstance?.resize()
  jurisdictionInstance?.resize()
}

watch(summary, renderCharts)
onMounted(async () => {
  await refresh()
  renderCharts()
  window.addEventListener('resize', resizeCharts)
})
onBeforeUnmount(() => {
  window.removeEventListener('resize', resizeCharts)
  riskInstance?.dispose()
  jurisdictionInstance?.dispose()
})
</script>

<template>
  <div class="page">
    <PageHeader title="工作台概览" tag="P0 演示主线"
      :description="`${authState.session?.user.role_label ?? ''}视角：数据已按辖区、分级上限与时间窗裁剪`">
      <template #actions>
        <el-button :loading="loading" data-test="refresh" @click="refresh">刷新</el-button>
      </template>
    </PageHeader>

    <el-alert v-if="error" :title="error" type="error" :closable="false" show-icon class="gap" />
    <p v-if="error" data-test="error" class="error-line">{{ error }}</p>

    <div class="stat-grid">
      <div class="stat-card">
        <div class="stat-card__label">待核查嫌疑</div>
        <div class="stat-card__value">{{ summary?.pending_review ?? '—' }}</div>
        <div class="stat-card__hint">共 {{ summary?.suspects ?? 0 }} 条可见嫌疑</div>
      </div>
      <div class="stat-card">
        <div class="stat-card__label">高风险（≥75）</div>
        <div class="stat-card__value">{{ summary?.high_risk ?? '—' }}</div>
        <div class="stat-card__hint">已确认 {{ summary?.confirmed ?? 0 }} · 已排除 {{ summary?.excluded ?? 0 }}</div>
      </div>
      <div class="stat-card">
        <div class="stat-card__label">价格异常</div>
        <div class="stat-card__value">{{ summary?.price_anomalies ?? '—' }}</div>
        <div class="stat-card__hint">同 HS 分位偏离</div>
      </div>
      <div class="stat-card">
        <div class="stat-card__label">三流背离</div>
        <div class="stat-card__value">{{ summary?.three_flow_breaches ?? '—' }}</div>
        <div class="stat-card__hint">报关 / 收汇 / 退税</div>
      </div>
    </div>

    <div class="charts">
      <section class="card">
        <h3 class="section-title">风险分分布</h3>
        <div ref="riskChart" class="chart" />
      </section>
      <section class="card">
        <h3 class="section-title">嫌疑辖区分布</h3>
        <div ref="jurisdictionChart" class="chart" />
      </section>
    </div>

    <div class="panels">
      <section class="panel" data-test="health-panel">
        <h2>系统状态 · {{ overallLabel }}</h2>
        <div v-if="health" class="badges">
          <HealthBadge v-for="check in health.checks" :key="check.name" :check="check" />
        </div>
        <p v-else class="hint">尚未获取到平台层健康信息。</p>
      </section>

      <section class="panel quick">
        <h2>演示主线入口</h2>
        <div class="quick__links">
          <el-button v-if="hasPermission('a:read')" plain @click="router.push('/a/ingest')">A 数据接入</el-button>
          <el-button v-if="hasPermission('d:read')" plain @click="router.push('/d/suspects')">D 嫌疑清单</el-button>
          <el-button v-if="hasPermission('d:review')" plain type="primary" @click="router.push('/d/suspects')">核查反馈</el-button>
          <el-button v-if="hasPermission('e:read')" plain @click="router.push('/e/profile')">E 风险画像</el-button>
          <el-button v-if="hasPermission('audit:read')" plain @click="router.push('/e/audit')">审计检索</el-button>
          <el-button v-if="hasPermission('release:read')" plain @click="router.push('/e/releases')">最小化发布</el-button>
        </div>
        <p class="hint">登录 → 接入/脱敏 → 检测 → 嫌疑清单 → 核查反馈 → 画像/审计 端到端可点通。</p>
      </section>
    </div>

    <section class="panel">
      <h2>模块 A · 最近导入任务</h2>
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
            <td><el-tag :type="job.status === 'SUCCEEDED' ? 'success' : 'warning'" effect="light">{{ statusLabel(job.status) }}</el-tag></td>
            <td>{{ job.total_rows ?? 0 }}</td>
            <td>{{ job.accepted_rows ?? 0 }}</td>
            <td>{{ job.rejected_rows ?? 0 }}</td>
            <td>{{ job.block_reason ?? '—' }}</td>
          </tr>
        </tbody>
      </table>
      <p v-else class="hint">暂无导入任务。前往「数据接入 → 导入任务」触发一次导入。</p>
    </section>
  </div>
</template>

<style scoped>
.gap {
  margin-bottom: 12px;
}
.error-line {
  color: #96241b;
  font-size: 13px;
}
.charts {
  display: grid;
  grid-template-columns: 1.2fr 1fr;
  gap: 14px;
  margin-bottom: 14px;
}
.panels {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 14px;
  margin-bottom: 14px;
}
.panel {
  background: #fff;
  border: 1px solid #e8ecf1;
  border-radius: 10px;
  padding: 16px 18px;
}
.panel h2 {
  font-size: 15px;
  margin: 0 0 10px;
}
.badges {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}
.hint {
  color: #7a8899;
  font-size: 12px;
  margin: 0;
}
.quick__links {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin-bottom: 10px;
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
  color: #7a8899;
  font-weight: 500;
}
@media (max-width: 1100px) {
  .charts,
  .panels {
    grid-template-columns: 1fr;
  }
}
</style>