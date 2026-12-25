<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import * as echarts from 'echarts'
import PageHeader from '@/components/PageHeader.vue'
import { ApiError, createApi } from '@/api/client'
import { REPORT_MODULE_LABELS, REPORT_STATUS_CLASSES } from '@/types'
import type { ReportDetail, ReportMetrics, ReportQueryParams, ReportRow, ReportSummary } from '@/types'

const api = createApi()

const loading = ref(false)
const exporting = ref(false)
const error = ref('')
const summary = ref<ReportSummary | null>(null)
const detail = ref<ReportDetail | null>(null)

const filter = reactive({
  preset: 'last30d',
  start: '',
  end: '',
  module: '',
  status: '',
  owner: '',
  page: 1,
  pageSize: 20,
  sortBy: 'record_count',
  sortDir: 'desc' as 'asc' | 'desc'
})
const chartType = ref<'line' | 'bar'>('line')

const trendChart = ref<HTMLDivElement | null>(null)
let chartInstance: echarts.ECharts | null = null

const PRESETS = [
  { value: 'today', label: '今日' },
  { value: 'week', label: '本周' },
  { value: 'month', label: '本月' },
  { value: 'last7d', label: '近 7 天' },
  { value: 'last30d', label: '近 30 天' },
  { value: 'custom', label: '自定义' }
]

const MODULE_OPTIONS = Object.entries(REPORT_MODULE_LABELS).map(([value, label]) => ({ value, label }))

const metrics = computed<ReportMetrics | null>(() => summary.value?.metrics ?? null)
const rows = computed<ReportRow[]>(() => detail.value?.rows ?? [])
const total = computed(() => detail.value?.total ?? 0)
const pageCount = computed(() => Math.max(1, Math.ceil(total.value / filter.pageSize)))
const rangeText = computed(() => {
  const range = summary.value?.range
  return range ? `${range.start} ~ ${range.end}` : '—'
})

function moduleLabel(module: string) {
  return REPORT_MODULE_LABELS[module] ?? module
}

function rateText(value: number | null) {
  return value === null || value === undefined ? '—' : `${Number(value).toFixed(1)}%`
}

function popText(value: number | null) {
  if (value === null || value === undefined) return '—'
  const fixed = Number(value).toFixed(1)
  return Number(value) > 0 ? `+${fixed}%` : `${fixed}%`
}

function baseFilter(): ReportQueryParams {
  const params: ReportQueryParams = { preset: filter.preset }
  if (filter.preset === 'custom') {
    params.start = filter.start
    params.end = filter.end
  }
  if (filter.module) params.module = filter.module
  if (filter.status) params.status = filter.status
  if (filter.owner.trim()) params.owner = filter.owner.trim()
  return params
}

function detailParams(): ReportQueryParams {
  return {
    ...baseFilter(),
    page: filter.page,
    page_size: filter.pageSize,
    sort_by: filter.sortBy,
    sort_dir: filter.sortDir
  }
}

function exportParams(): ReportQueryParams {
  return { ...baseFilter(), sort_by: filter.sortBy, sort_dir: filter.sortDir }
}

async function load() {
  error.value = ''
  if (filter.preset === 'custom' && (!filter.start || !filter.end)) {
    error.value = '自定义时间范围需同时选择开始与结束日期'
    return
  }
  loading.value = true
  try {
    const [summaryResult, detailResult] = await Promise.all([
      api.reportSummary(baseFilter()),
      api.reportDetail(detailParams())
    ])
    summary.value = summaryResult
    detail.value = detailResult
  } catch (exception) {
    error.value = exception instanceof ApiError ? exception.message : '加载报表数据失败'
  } finally {
    loading.value = false
  }
}

function retry() {
  load()
}

function applyFilters() {
  filter.page = 1
  load()
}

function toggleSort(field: string) {
  if (filter.sortBy === field) {
    filter.sortDir = filter.sortDir === 'desc' ? 'asc' : 'desc'
  } else {
    filter.sortBy = field
    filter.sortDir = 'desc'
  }
  filter.page = 1
  load()
}

function goPage(page: number) {
  if (page < 1 || page > pageCount.value || page === filter.page) return
  filter.page = page
  load()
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

function renderChart() {
  if (!summary.value || !trendChart.value || !supportsCanvas()) return
  try {
    chartInstance ??= echarts.init(trendChart.value)
    const buckets = summary.value.trend.map((point) => point.bucket)
    chartInstance.setOption({
      tooltip: { trigger: 'axis' },
      legend: { bottom: 0 },
      grid: { left: 48, right: 16, top: 16, bottom: 42 },
      xAxis: { type: 'category', data: buckets },
      yAxis: { type: 'value', minInterval: 1 },
      series: [
        {
          name: '记录数',
          type: chartType.value,
          smooth: chartType.value === 'line',
          data: summary.value.trend.map((point) => point.record_count),
          itemStyle: { color: '#1f6feb' }
        },
        {
          name: '完成数',
          type: chartType.value,
          smooth: chartType.value === 'line',
          data: summary.value.trend.map((point) => point.completed_count),
          itemStyle: { color: '#2da44e' }
        },
        {
          name: '异常数',
          type: chartType.value,
          smooth: chartType.value === 'line',
          data: summary.value.trend.map((point) => point.abnormal_count),
          itemStyle: { color: '#cf222e' }
        }
      ]
    }, true)
  } catch {
    /* 无 canvas 环境（测试）跳过图表渲染 */
  }
}

function resizeChart() {
  chartInstance?.resize()
}

function stamp(): string {
  const now = new Date()
  const pad = (value: number) => String(value).padStart(2, '0')
  return `${now.getFullYear()}${pad(now.getMonth() + 1)}${pad(now.getDate())}_${pad(now.getHours())}${pad(now.getMinutes())}${pad(now.getSeconds())}`
}

async function exportCsv() {
  exporting.value = true
  error.value = ''
  try {
    const blob = await api.reportExport(exportParams())
    if (typeof URL !== 'undefined' && typeof URL.createObjectURL === 'function') {
      const url = URL.createObjectURL(blob)
      const link = document.createElement('a')
      link.href = url
      link.download = `report_${stamp()}.csv`
      document.body.appendChild(link)
      link.click()
      link.remove()
      URL.revokeObjectURL(url)
    }
  } catch (exception) {
    error.value = exception instanceof ApiError ? exception.message : '导出 CSV 失败'
  } finally {
    exporting.value = false
  }
}

watch(
  () => [filter.preset, filter.module, filter.status, filter.start, filter.end],
  () => {
    filter.page = 1
    load()
  }
)
watch(summary, renderChart)
watch(chartType, renderChart)

onMounted(async () => {
  await load()
  renderChart()
  window.addEventListener('resize', resizeChart)
})

onBeforeUnmount(() => {
  window.removeEventListener('resize', resizeChart)
  chartInstance?.dispose()
  chartInstance = null
})
</script>

<template>
  <div class="page">
    <PageHeader title="数据报表" tag="Issue #15"
      description="按时间范围、业务模块、状态与负责人聚合统计，可按当前筛选导出 CSV。数据已按辖区、分级上限与时间窗裁剪。">
      <template #actions>
        <el-button data-test="refresh" :loading="loading" @click="retry">刷新</el-button>
        <el-button data-test="export" type="primary" :loading="exporting" @click="exportCsv">导出 CSV</el-button>
      </template>
    </PageHeader>

    <section class="filters" data-test="filters">
      <label class="field">
        <span>时间范围</span>
        <select v-model="filter.preset" data-test="preset">
          <option v-for="item in PRESETS" :key="item.value" :value="item.value">{{ item.label }}</option>
        </select>
      </label>
      <label v-if="filter.preset === 'custom'" class="field">
        <span>开始日期</span>
        <input v-model="filter.start" type="date" data-test="start" />
      </label>
      <label v-if="filter.preset === 'custom'" class="field">
        <span>结束日期</span>
        <input v-model="filter.end" type="date" data-test="end" />
      </label>
      <label class="field">
        <span>业务模块</span>
        <select v-model="filter.module" data-test="module">
          <option value="">全部模块</option>
          <option v-for="item in MODULE_OPTIONS" :key="item.value" :value="item.value">{{ item.label }}</option>
        </select>
      </label>
      <label class="field">
        <span>状态</span>
        <select v-model="filter.status" data-test="status">
          <option value="">全部状态</option>
          <option v-for="item in REPORT_STATUS_CLASSES" :key="item.value" :value="item.value">{{ item.label }}</option>
        </select>
      </label>
      <label class="field">
        <span>负责人</span>
        <input v-model="filter.owner" type="text" placeholder="如 customs01 / 未指定" data-test="owner" />
      </label>
      <el-button data-test="apply" type="primary" @click="applyFilters">查询</el-button>
    </section>

    <p v-if="loading" class="hint" data-test="loading">加载中…</p>
    <template v-if="error">
      <el-alert :title="error" type="error" :closable="false" show-icon class="gap" />
      <p class="error-line" data-test="error">{{ error }}</p>
      <el-button data-test="retry" size="small" @click="retry">重试</el-button>
    </template>

    <div class="stat-grid" data-test="metric-cards">
      <div class="stat-card">
        <div class="stat-card__label">记录总数</div>
        <div class="stat-card__value" data-test="metric-record_count">{{ metrics?.record_count ?? '—' }}</div>
        <div class="stat-card__hint">时间窗 {{ rangeText }}</div>
      </div>
      <div class="stat-card">
        <div class="stat-card__label">已完成</div>
        <div class="stat-card__value" data-test="metric-completed_count">{{ metrics?.completed_count ?? '—' }}</div>
        <div class="stat-card__hint">处理中 {{ metrics?.in_progress_count ?? 0 }}</div>
      </div>
      <div class="stat-card">
        <div class="stat-card__label">异常</div>
        <div class="stat-card__value" data-test="metric-abnormal_count">{{ metrics?.abnormal_count ?? '—' }}</div>
        <div class="stat-card__hint">阻断 / 已确认</div>
      </div>
      <div class="stat-card">
        <div class="stat-card__label">完成率</div>
        <div class="stat-card__value" data-test="metric-completion_rate">{{ metrics ? rateText(metrics.completion_rate) : '—' }}</div>
        <div class="stat-card__hint">环比 {{ metrics ? popText(metrics.period_over_period) : '—' }}</div>
      </div>
    </div>

    <section class="panel">
      <div class="panel__head">
        <h3 class="section-title">趋势</h3>
        <div class="chart-switch">
          <el-button size="small" data-test="chart-line" :type="chartType === 'line' ? 'primary' : 'default'"
            @click="chartType = 'line'">折线</el-button>
          <el-button size="small" data-test="chart-bar" :type="chartType === 'bar' ? 'primary' : 'default'"
            @click="chartType = 'bar'">柱状</el-button>
        </div>
      </div>
      <div ref="trendChart" class="chart" data-test="trend-chart" />
    </section>

    <section class="panel">
      <h3 class="section-title">明细（按业务模块 / 状态 / 负责人分组）</h3>
      <table v-if="rows.length" class="report-table" data-test="detail-table">
        <thead>
          <tr>
            <th>
              <button type="button" data-test="sort-module" @click="toggleSort('module')">业务模块</button>
            </th>
            <th>
              <button type="button" data-test="sort-status" @click="toggleSort('status')">状态</button>
            </th>
            <th>
              <button type="button" data-test="sort-owner" @click="toggleSort('owner')">负责人</button>
            </th>
            <th>
              <button type="button" data-test="sort-record_count" @click="toggleSort('record_count')">记录数</button>
            </th>
            <th>完成数</th>
            <th>处理中</th>
            <th>异常数</th>
            <th>
              <button type="button" data-test="sort-completion_rate" @click="toggleSort('completion_rate')">完成率</button>
            </th>
            <th>环比变化</th>
            <th>
              <button type="button" data-test="sort-updated_at" @click="toggleSort('updated_at')">更新时间</button>
            </th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="row in rows" :key="`${row.module}-${row.status}-${row.owner}`" data-test="detail-row">
            <td>{{ moduleLabel(row.module) }}</td>
            <td>{{ row.status }}</td>
            <td>{{ row.owner }}</td>
            <td>{{ row.record_count }}</td>
            <td>{{ row.completed_count }}</td>
            <td>{{ row.in_progress_count }}</td>
            <td>{{ row.abnormal_count }}</td>
            <td>{{ rateText(row.completion_rate) }}</td>
            <td>{{ popText(row.period_over_period) }}</td>
            <td>{{ row.updated_at }}</td>
          </tr>
        </tbody>
      </table>
      <p v-else-if="!loading && !error" class="hint" data-test="empty">当前筛选条件下暂无数据。</p>
      <div class="pager" data-test="pager">
        <el-button size="small" data-test="prev-page" :disabled="filter.page <= 1" @click="goPage(filter.page - 1)">上一页</el-button>
        <span class="pager__info" data-test="page-info">第 {{ filter.page }} / {{ pageCount }} 页 · 共 {{ total }} 组</span>
        <el-button size="small" data-test="next-page" :disabled="filter.page >= pageCount" @click="goPage(filter.page + 1)">下一页</el-button>
      </div>
    </section>
  </div>
</template>

<style scoped>
.filters {
  display: flex;
  flex-wrap: wrap;
  align-items: flex-end;
  gap: 12px;
  background: #fff;
  border: 1px solid #e8ecf1;
  border-radius: 10px;
  padding: 14px 16px;
  margin-bottom: 14px;
}
.field {
  display: flex;
  flex-direction: column;
  gap: 4px;
  font-size: 12px;
  color: #7a8899;
}
.field select,
.field input {
  height: 32px;
  min-width: 140px;
  border: 1px solid #dcdfe6;
  border-radius: 4px;
  padding: 0 8px;
  font-size: 13px;
  color: #1f2d3d;
  background: #fff;
}
.gap {
  margin-bottom: 12px;
}
.error-line {
  color: #96241b;
  font-size: 13px;
  margin: 0 0 8px;
}
.chart-switch {
  display: flex;
  gap: 6px;
}
.panel {
  background: #fff;
  border: 1px solid #e8ecf1;
  border-radius: 10px;
  padding: 16px 18px;
  margin-bottom: 14px;
}
.panel__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 8px;
}
.chart {
  height: 260px;
}
.report-table {
  width: 100%;
  border-collapse: collapse;
  font-size: 13px;
}
.report-table th,
.report-table td {
  text-align: left;
  padding: 8px 10px;
  border-bottom: 1px solid #f0f2f5;
}
.report-table th {
  color: #7a8899;
  font-weight: 500;
}
.report-table th button {
  border: none;
  background: none;
  padding: 0;
  font: inherit;
  color: inherit;
  cursor: pointer;
}
.pager {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-top: 12px;
}
.pager__info {
  color: #7a8899;
  font-size: 12px;
}
.hint {
  color: #7a8899;
  font-size: 12px;
  margin: 0;
}
</style>