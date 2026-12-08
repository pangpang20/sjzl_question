<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import PageHeader from '@/components/PageHeader.vue'
import CrudTable from '@/components/CrudTable.vue'
import MaskedCell from '@/components/MaskedCell.vue'
import { ApiError, createApi } from '@/api/client'
import { hasPermission } from '@/auth/session'
import type { ThreeFlow } from '@/types'

const api = createApi()
const router = useRouter()
const rows = ref<ThreeFlow[]>([])
const loading = ref(false)
const conclusion = ref('')

const columns = [
  { prop: 'id', label: 'ID', width: 70 },
  { prop: 'entity_name', label: '企业', minWidth: 200 },
  { prop: 'customs_value', label: '报关货值', width: 140, align: 'right' as const },
  { prop: 'forex_value', label: '收汇金额', width: 140, align: 'right' as const },
  { prop: 'refund_value', label: '退税金额', width: 140, align: 'right' as const },
  { prop: 'deviation_pct', label: '背离度 %', width: 110, align: 'right' as const },
  { prop: 'conclusion', label: '结论', minWidth: 180 },
  { prop: 'status', label: '核查状态', width: 110 },
  { prop: 'jurisdiction', label: '辖区', width: 90 }
]

async function load() {
  loading.value = true
  try {
    rows.value = await api.listThreeFlows(conclusion.value || undefined, undefined)
  } catch (exception) {
    ElMessage.error(exception instanceof ApiError ? exception.message : '加载三流记录失败')
  } finally {
    loading.value = false
  }
}

async function recompute(row: ThreeFlow) {
  try {
    const updated = await api.recomputeThreeFlow(row.id)
    ElMessage.success(`重算完成：${updated.conclusion}`)
    await load()
  } catch (exception) {
    ElMessage.error(exception instanceof ApiError ? exception.message : '重算失败')
  }
}

onMounted(load)
</script>

<template>
  <div class="page">
    <PageHeader title="三流合一" tag="D3"
      description="报关货值 vs 收汇金额 vs 退税金额的数量关系校验；数据缺失时降级为单流 + 团伙信号。">
      <template #actions>
        <el-select v-model="conclusion" clearable placeholder="全部结论" style="width: 170px" @change="load">
          <el-option label="匹配" value="匹配" />
          <el-option label="部分背离" value="部分背离" />
          <el-option label="背离" value="背离" />
        </el-select>
      </template>
    </PageHeader>

    <CrudTable :columns="columns" :rows="rows as unknown as Record<string, unknown>[]" :loading="loading"
      empty-text="暂无三流记录" search-placeholder="按企业搜索">
      <template #cell="{ row, column, value }">
        <MaskedCell v-if="['customs_value', 'forex_value', 'refund_value'].includes(column.prop)" :row="row" :field="column.prop" />
        <el-tag v-else-if="column.prop === 'conclusion'"
          :type="String(value).includes('背离') ? 'danger' : 'success'">{{ value }}</el-tag>
        <span v-else-if="column.prop === 'deviation_pct'" class="mono">{{ Number(value).toFixed(1) }}%</span>
        <span v-else>{{ value ?? '—' }}</span>
      </template>
      <template #actions="{ row }">
        <el-button v-if="hasPermission('d:run')" link type="primary"
          @click="recompute(row as unknown as ThreeFlow)">重算</el-button>
        <el-button v-if="hasPermission('e:read')" link
          @click="router.push(`/e/profile?entity=${(row as unknown as ThreeFlow).entity_id}`)">画像</el-button>
        <el-button v-if="hasPermission('d:create')" link
          @click="router.push('/d/suspects')">嫌疑清单</el-button>
      </template>
    </CrudTable>
  </div>
</template>