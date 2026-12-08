<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import PageHeader from '@/components/PageHeader.vue'
import CrudTable from '@/components/CrudTable.vue'
import MaskedCell from '@/components/MaskedCell.vue'
import { ApiError, createApi } from '@/api/client'
import { hasPermission } from '@/auth/session'
import type { PriceAnomaly } from '@/types'

const api = createApi()
const router = useRouter()
const rows = ref<PriceAnomaly[]>([])
const loading = ref(false)
const severity = ref('')

const columns = [
  { prop: 'id', label: 'ID', width: 70 },
  { prop: 'entity_name', label: '企业', minWidth: 200 },
  { prop: 'hs_code', label: 'HS 编码', width: 130 },
  { prop: 'declared_price', label: '申报单价', width: 130, align: 'right' as const },
  { prop: 'benchmark_price', label: '同 HS 分位基准', width: 150, align: 'right' as const },
  { prop: 'deviation_pct', label: '偏离度 %', width: 110, align: 'right' as const },
  { prop: 'severity', label: '严重度', width: 90 },
  { prop: 'status', label: '处置状态', width: 110 },
  { prop: 'jurisdiction', label: '辖区', width: 90 },
  { prop: 'created_at', label: '发现时间', width: 170 }
]

async function load() {
  loading.value = true
  try {
    rows.value = await api.listPriceAnomalies(severity.value || undefined, undefined, undefined)
  } catch (exception) {
    ElMessage.error(exception instanceof ApiError ? exception.message : '加载价格异常失败')
  } finally {
    loading.value = false
  }
}

async function toSuspect(row: PriceAnomaly) {
  try {
    await api.createSuspect({
      entity_id: row.entity_id,
      entity_name: row.entity_name,
      risk_score: Math.min(95, 60 + Math.round(Number(row.deviation_pct))),
      risk_factors: [`价格异常（HS ${row.hs_code} 偏离 ${row.deviation_pct}%）`],
      status: '待核查',
      jurisdiction: row.jurisdiction,
      classification: row.classification
    })
    ElMessage.success('已转入嫌疑清单（待核查）')
    router.push('/d/suspects')
  } catch (exception) {
    ElMessage.error(exception instanceof ApiError ? exception.message : '转入嫌疑失败')
  }
}

async function setStatus(row: PriceAnomaly, status: string) {
  try {
    await api.updatePriceStatus(row.id, status)
    ElMessage.success(`价格异常 ${row.id} 处置状态已更新为 ${status}`)
    await load()
  } catch (exception) {
    ElMessage.error(exception instanceof ApiError ? exception.message : '更新失败')
  }
}

onMounted(load)
</script>

<template>
  <div class="page">
    <PageHeader title="价格异常" tag="D2"
      description="出口单价 vs 同 HS 编码历史分位数 / 国际行情偏离度；分 HS 细粒度，阈值可解释。">
      <template #actions>
        <el-select v-model="severity" clearable placeholder="全部严重度" style="width: 150px" @change="load">
          <el-option label="高" value="高" />
          <el-option label="中" value="中" />
          <el-option label="低" value="低" />
        </el-select>
      </template>
    </PageHeader>

    <CrudTable :columns="columns" :rows="rows as unknown as Record<string, unknown>[]" :loading="loading"
      empty-text="暂无价格异常" search-placeholder="按企业/HS 搜索">
      <template #cell="{ row, column, value }">
        <MaskedCell v-if="['declared_price', 'benchmark_price'].includes(column.prop)" :row="row" :field="column.prop" />
        <el-tag v-else-if="column.prop === 'severity'" :type="value === '高' ? 'danger' : value === '中' ? 'warning' : 'info'">
          {{ value }}
        </el-tag>
        <el-tag v-else-if="column.prop === 'status'" effect="plain">{{ value }}</el-tag>
        <span v-else-if="column.prop === 'deviation_pct'" class="mono">{{ Number(value).toFixed(1) }}%</span>
        <span v-else>{{ value ?? '—' }}</span>
      </template>
      <template #actions="{ row }">
        <el-button v-if="hasPermission('d:create')" link type="primary"
          @click="toSuspect(row as unknown as PriceAnomaly)">转嫌疑</el-button>
        <el-select v-if="hasPermission('d:update')" size="small" style="width: 108px" placeholder="处置"
          @change="(value: string) => setStatus(row as unknown as PriceAnomaly, value)">
          <el-option label="已处置" value="已处置" />
          <el-option label="已排除" value="已排除" />
        </el-select>
        <el-button v-if="hasPermission('e:read')" link
          @click="router.push(`/e/profile?entity=${(row as unknown as PriceAnomaly).entity_id}`)">画像</el-button>
      </template>
    </CrudTable>
  </div>
</template>