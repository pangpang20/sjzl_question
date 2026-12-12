<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import PageHeader from '@/components/PageHeader.vue'
import SampleGuide from '@/components/SampleGuide.vue'
import CrudTable from '@/components/CrudTable.vue'
import { ApiError, createApi } from '@/api/client'
import { hasPermission } from '@/auth/session'
import { SAMPLE_MODULE_ROUTES } from '@/samples/routes'
import type { CandidatePair } from '@/types'

const api = createApi()
const router = useRouter()
const rows = ref<CandidatePair[]>([])
const loading = ref(false)
const running = ref(false)
const decision = ref('')
const minSimilarity = ref<number | undefined>(undefined)

const columns = [
  { prop: 'id', label: 'ID', width: 80 },
  { prop: 'left_name', label: '记录 A', minWidth: 200 },
  { prop: 'right_name', label: '记录 B', minWidth: 200 },
  { prop: 'similarity', label: '相似度', width: 100 },
  { prop: 'decision', label: '判定', width: 120 },
  { prop: 'basis', label: '依据', minWidth: 220 },
  { prop: 'created_at', label: '生成时间', width: 170 }
]

async function load() {
  loading.value = true
  try {
    rows.value = await api.listPairs(decision.value || undefined, minSimilarity.value)
  } catch (exception) {
    ElMessage.error(exception instanceof ApiError ? exception.message : '加载候选对失败')
  } finally {
    loading.value = false
  }
}

async function setDecision(row: CandidatePair, value: string) {
  try {
    await api.updatePairDecision(row.id, value)
    ElMessage.success(`候选对 ${row.id} 判定已更新为 ${value}`)
    await load()
  } catch (exception) {
    ElMessage.error(exception instanceof ApiError ? exception.message : '更新失败')
  }
}

async function run() {
  running.value = true
  try {
    const result = await api.erRun()
    ElMessage.success(`重跑完成：MATCH ${result.matched} · POSSIBLE ${result.possible} · UNMATCHED ${result.unmatched}`)
    await load()
  } catch (exception) {
    ElMessage.error(exception instanceof ApiError ? exception.message : '重跑失败')
  } finally {
    running.value = false
  }
}

// 样例使用：回填判定筛选条件后按原有加载路径查询，不改变列表操作方式
function sampleRoute(module: string): string {
  return SAMPLE_MODULE_ROUTES[module]
}

function onSampleNavigate(target: { module: string; path: string }) {
  router.push(target.path)
}

async function applySampleInput(input: Record<string, unknown>) {
  const hasDecision = typeof input.decision === 'string'
  const hasSimilarity = input.min_similarity !== undefined && input.min_similarity !== null
  if (!hasDecision && !hasSimilarity) {
    ElMessage.info('该步骤示例仅用于说明标签函数口径，当前页面没有可回填字段')
    return
  }
  if (hasDecision) decision.value = input.decision as string
  if (hasSimilarity) minSimilarity.value = Number(input.min_similarity)
  ElMessage.success('样例筛选条件已填入')
  await load()
}

onMounted(load)
</script>

<template>
  <div class="page">
    <PageHeader title="候选对" tag="C1 · P1"
      description="LSH / 规则分块生成候选对；相似度按阈值确定性判定 MATCH / POSSIBLE / UNMATCHED。POSSIBLE 进入人工复核。">
      <template #actions>
        <el-select v-model="decision" clearable placeholder="全部判定" style="width: 150px" @change="load">
          <el-option label="MATCH" value="MATCH" />
          <el-option label="POSSIBLE" value="POSSIBLE" />
          <el-option label="UNMATCHED" value="UNMATCHED" />
        </el-select>
        <el-button :disabled="!hasPermission('c:run')" type="primary" :loading="running" @click="run">重跑判定</el-button>
      </template>
    </PageHeader>

    <SampleGuide module="c" :route-for="sampleRoute" @fill="applySampleInput" @navigate="onSampleNavigate" />

    <CrudTable :columns="columns" :rows="rows as unknown as Record<string, unknown>[]" :loading="loading"
      empty-text="暂无候选对" search-placeholder="按企业名搜索">
      <template #cell="{ column, value }">
        <el-tag v-if="column.prop === 'decision'"
          :type="value === 'MATCH' ? 'success' : value === 'POSSIBLE' ? 'warning' : 'info'">{{ value }}</el-tag>
        <span v-else-if="column.prop === 'similarity'" class="mono">{{ Number(value).toFixed(2) }}</span>
        <span v-else>{{ value ?? '—' }}</span>
      </template>
      <template #actions="{ row }">
        <el-select v-if="hasPermission('c:update')" size="small" style="width: 130px"
          :model-value="(row as unknown as CandidatePair).decision"
          @change="(value: string) => setDecision(row as unknown as CandidatePair, value)">
          <el-option label="MATCH" value="MATCH" />
          <el-option label="POSSIBLE" value="POSSIBLE" />
          <el-option label="UNMATCHED" value="UNMATCHED" />
        </el-select>
        <el-button link @click="router.push('/d/suspects')">嫌疑清单</el-button>
      </template>
    </CrudTable>
  </div>
</template>