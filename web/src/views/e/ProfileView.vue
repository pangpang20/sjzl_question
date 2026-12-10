<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import * as echarts from 'echarts'
import { ElMessage } from 'element-plus'
import PageHeader from '@/components/PageHeader.vue'
import SampleGuide from '@/components/SampleGuide.vue'
import MaskedCell from '@/components/MaskedCell.vue'
import RiskTag from '@/components/RiskTag.vue'
import { ApiError, createApi } from '@/api/client'
import { SAMPLE_MODULE_ROUTES } from '@/samples/routes'
import type { EntityView, ProfilePayload } from '@/types'

const api = createApi()
const route = useRoute()
const router = useRouter()

const entities = ref<EntityView[]>([])
const entityId = ref<number | null>(null)
const profile = ref<ProfilePayload | null>(null)
const loading = ref(false)

const gaugeEl = ref<HTMLDivElement | null>(null)
const graphEl = ref<HTMLDivElement | null>(null)
let gaugeChart: echarts.ECharts | null = null
let graphChart: echarts.ECharts | null = null

async function loadEntities() {
  try {
    entities.value = await api.listEntities()
    const fromQuery = Number(route.query.entity)
    entityId.value = Number.isFinite(fromQuery) && fromQuery > 0
      ? fromQuery
      : entities.value[0]?.id ?? null
    if (entityId.value) await loadProfile()
  } catch (exception) {
    ElMessage.error(exception instanceof ApiError ? exception.message : '加载企业清单失败')
  }
}

async function fetchProfile(target: number) {
  entityId.value = target
  loading.value = true
  try {
    profile.value = await api.getProfile(target)
    router.replace({ query: { entity: String(target) } })
    renderCharts()
  } catch (exception) {
    profile.value = null
    throw exception
  } finally {
    loading.value = false
  }
}

async function loadProfile() {
  if (!entityId.value) return
  try {
    await fetchProfile(entityId.value)
  } catch (exception) {
    ElMessage.error(exception instanceof ApiError ? exception.message : '加载风险画像失败')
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
  if (!profile.value || !supportsCanvas()) return
  try {
    if (gaugeEl.value) {
      gaugeChart ??= echarts.init(gaugeEl.value)
      gaugeChart.setOption({
        series: [{
          type: 'gauge',
          min: 0,
          max: 100,
          progress: { show: true, width: 14 },
          axisLine: { lineStyle: { width: 14 } },
          axisTick: { show: false },
          splitLine: { show: false },
          pointer: { show: false },
          detail: { valueAnimation: true, fontSize: 30, offsetCenter: [0, '55%'] },
          title: { offsetCenter: [0, '80%'], fontSize: 12 },
          data: [{ value: profile.value.risk.score, name: '风险分' }]
        }]
      })
    }
    if (graphEl.value) {
      graphChart ??= echarts.init(graphEl.value)
      const graph = profile.value.graph
      graphChart.setOption({
        tooltip: {},
        legend: [{ data: ['企业', '关联企业', '嫌疑'] }],
        series: [{
          type: 'graph',
          layout: 'force',
          roam: true,
          label: { show: true, fontSize: 11 },
          categories: [{ name: '企业' }, { name: '关联企业' }, { name: '嫌疑' }],
          force: { repulsion: 220, edgeLength: 120 },
          data: graph.nodes.map((node) => ({
            id: node.id,
            name: node.name,
            value: node.value,
            category: node.category === '企业' ? 0 : node.category === '关联企业' ? 1 : 2,
            symbolSize: Math.min(60, 24 + node.value / 3)
          })),
          edges: graph.edges.map((edge) => ({ source: edge.source, target: edge.target, label: { show: true, formatter: edge.label } })),
          lineStyle: { color: '#8fb4f7', width: 1.5, curveness: 0.1 }
        }]
      })
    }
  } catch {
    /* 无 canvas 环境跳过 */
  }
}

function resize() {
  gaugeChart?.resize()
  graphChart?.resize()
}

// 样例使用：把示例实体 ID 回填到既有画像选择器后走原有加载路径
function sampleRoute(module: string): string {
  return SAMPLE_MODULE_ROUTES[module]
}

function onSampleNavigate(target: { module: string; path: string }) {
  router.push(target.path)
}

async function applySampleInput(input: Record<string, unknown>) {
  const requested = typeof input.entity_id === 'number' ? input.entity_id : null
  const fallback = entities.value[0]?.id ?? null
  const target = requested !== null && entities.value.some((entity) => entity.id === requested)
    ? requested
    : fallback
  if (target === null) {
    ElMessage.warning('当前主体没有可见的企业样例')
    return
  }
  if (requested !== null && target !== requested) {
    ElMessage.info(`示例实体 ${requested} 不在当前主体可见范围，已改用可见企业 ${target}`)
  }
  try {
    await fetchProfile(target)
    if (requested === target) ElMessage.success('样例实体已选中，正在加载风险画像')
  } catch {
    // 后端仍可能因行/列级权限拒绝：回退到首个可见实体，避免画像被清空
    if (fallback === null || fallback === target) {
      ElMessage.error('加载风险画像失败')
      return
    }
    try {
      await fetchProfile(fallback)
      ElMessage.info('该企业画像不可见，已回退到首个可见企业')
    } catch {
      ElMessage.error('加载风险画像失败')
    }
  }
}

onMounted(async () => {
  await loadEntities()
  window.addEventListener('resize', resize)
})
onBeforeUnmount(() => {
  window.removeEventListener('resize', resize)
  gaugeChart?.dispose()
  graphChart?.dispose()
})
</script>

<template>
  <div class="page">
    <PageHeader title="风险画像" tag="E1"
      description="企业身份、关联图、时间线与风险分项；敏感字段按当前数据分级脱敏展示。">
      <template #actions>
        <el-select v-model="entityId" filterable style="width: 320px" placeholder="选择企业" @change="loadProfile">
          <el-option v-for="entity in entities" :key="entity.id" :label="`${entity.name}（${entity.jurisdiction}）`"
            :value="entity.id" />
        </el-select>
      </template>
    </PageHeader>

    <SampleGuide module="e" :route-for="sampleRoute" @fill="applySampleInput" @navigate="onSampleNavigate" />

    <div v-loading="loading">
      <template v-if="profile">
        <section class="card identity">
          <el-descriptions :column="3" border>
            <el-descriptions-item label="企业">{{ profile.entity.name }}</el-descriptions-item>
            <el-descriptions-item label="统一社会信用代码">{{ profile.entity.uscc }}</el-descriptions-item>
            <el-descriptions-item label="法定代表人">
              <MaskedCell :row="profile.entity" field="legal_rep" />
            </el-descriptions-item>
            <el-descriptions-item label="联系电话">
              <MaskedCell :row="profile.entity" field="phone" />
            </el-descriptions-item>
            <el-descriptions-item label="地址">
              <MaskedCell :row="profile.entity" field="address" />
            </el-descriptions-item>
            <el-descriptions-item label="辖区 / 行业">{{ profile.entity.jurisdiction }} · {{ profile.entity.industry }}</el-descriptions-item>
            <el-descriptions-item label="数据分级">{{ profile.entity.classification }}</el-descriptions-item>
            <el-descriptions-item label="风险等级">
              <RiskTag :score="profile.risk.score" />
            </el-descriptions-item>
            <el-descriptions-item label="风险归因">{{ profile.risk.factors.join('；') || '—' }}</el-descriptions-item>
          </el-descriptions>
        </section>

        <div class="charts">
          <section class="card">
            <h3 class="section-title">风险分</h3>
            <div ref="gaugeEl" class="chart chart--gauge" />
          </section>
          <section class="card">
            <h3 class="section-title">关联图</h3>
            <div ref="graphEl" class="chart" />
          </section>
        </div>

        <div class="panels">
          <section class="card">
            <h3 class="section-title">关联嫌疑（{{ profile.suspects.length }}）</h3>
            <el-table :data="profile.suspects" size="small" border>
              <el-table-column prop="id" label="ID" width="70" />
              <el-table-column prop="risk_score" label="风险分" width="100">
                <template #default="{ row }"><RiskTag :score="row.risk_score" /></template>
              </el-table-column>
              <el-table-column prop="status" label="状态" width="100" />
              <el-table-column prop="review_note" label="核查说明" />
            </el-table>
            <el-empty v-if="!profile.suspects.length" description="无关联嫌疑" :image-size="60" />
          </section>

          <section class="card">
            <h3 class="section-title">价格异常 / 三流</h3>
            <el-table :data="profile.price_anomalies" size="small" border>
              <el-table-column prop="hs_code" label="HS 编码" width="120" />
              <el-table-column prop="deviation_pct" label="偏离 %" width="90">
                <template #default="{ row }">{{ Number(row.deviation_pct).toFixed(1) }}</template>
              </el-table-column>
              <el-table-column prop="severity" label="严重度" width="80" />
            </el-table>
            <el-table :data="profile.three_flows" size="small" border class="gap">
              <el-table-column prop="conclusion" label="三流结论" />
              <el-table-column prop="deviation_pct" label="背离 %" width="90">
                <template #default="{ row }">{{ Number(row.deviation_pct).toFixed(1) }}</template>
              </el-table-column>
            </el-table>
            <el-empty v-if="!profile.price_anomalies.length && !profile.three_flows.length"
              description="无价格/三流记录" :image-size="60" />
          </section>
        </div>

        <section class="card">
          <h3 class="section-title">时间线</h3>
          <el-timeline>
            <el-timeline-item v-for="(event, index) in profile.timeline" :key="index" :timestamp="event.time"
              :type="event.type === '嫌疑' ? 'danger' : event.type === '价格异常' ? 'warning' : 'primary'">
              <strong>{{ event.type }}</strong> · {{ event.title }}
            </el-timeline-item>
          </el-timeline>
        </section>
      </template>
      <el-empty v-else description="请选择企业查看画像" />
    </div>
  </div>
</template>

<style scoped>
.identity {
  margin-bottom: 14px;
}
.charts {
  display: grid;
  grid-template-columns: 320px 1fr;
  gap: 14px;
  margin-bottom: 14px;
}
.chart {
  width: 100%;
  height: 300px;
}
.chart--gauge {
  height: 260px;
}
.panels {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 14px;
  margin-bottom: 14px;
}
.gap {
  margin-top: 10px;
}
@media (max-width: 1100px) {
  .charts,
  .panels {
    grid-template-columns: 1fr;
  }
}
</style>