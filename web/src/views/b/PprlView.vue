<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import PageHeader from '@/components/PageHeader.vue'
import SampleGuide from '@/components/SampleGuide.vue'
import CrudTable from '@/components/CrudTable.vue'
import CrudDialog from '@/components/CrudDialog.vue'
import { ApiError, createApi } from '@/api/client'
import { hasPermission } from '@/auth/session'
import { SAMPLE_MODULE_ROUTES } from '@/samples/routes'
import type { PprlBatch } from '@/types'

const api = createApi()
const router = useRouter()
const rows = ref<PprlBatch[]>([])
const loading = ref(false)
const dialogVisible = ref(false)
const submitting = ref(false)
const editingId = ref<number | null>(null)

const columns = [
  { prop: 'id', label: 'ID', width: 80 },
  { prop: 'name', label: '批次名', minWidth: 200 },
  { prop: 'block_keys', label: '分块键（HMAC）', minWidth: 240 },
  { prop: 'bf_qgram', label: 'q-gram', width: 90 },
  { prop: 'bf_hash_count', label: '哈希位数', width: 100 },
  { prop: 'epsilon', label: 'ε', width: 70 },
  { prop: 'status', label: '状态', width: 110 },
  { prop: 'candidate_pairs', label: '候选对', width: 96 },
  { prop: 'matched_pairs', label: '匹配对', width: 96 },
  { prop: 'match_rate', label: '匹配率%', width: 96 }
]

const fields = [
  { prop: 'name', label: '批次名', required: true, placeholder: '如 2026-W50 海关×税务' },
  { prop: 'block_keys', label: '分块键', placeholder: 'name_prefix,region_code,industry_code', span: 24 },
  { prop: 'bf_qgram', label: 'q-gram 长度', type: 'number', min: 2, max: 6 },
  { prop: 'bf_hash_count', label: '布隆哈希位数', type: 'number', min: 64, max: 65536, step: 64 },
  { prop: 'epsilon', label: '差分隐私 ε', type: 'number', min: 1, max: 3, step: 0.1 }
] as const

const form = reactive<Record<string, unknown>>({})
// 一键填入的样例参数：新建对话框打开时优先回填，避免 openCreate 的默认值覆盖样例
const pendingSample = ref<Record<string, unknown> | null>(null)

function openCreate() {
  editingId.value = null
  const sample = pendingSample.value ?? {}
  Object.assign(form, {
    name: '',
    block_keys: 'name_prefix,region_code,industry_code',
    bf_qgram: 3,
    bf_hash_count: 4096,
    epsilon: 1.5,
    ...sample
  })
  dialogVisible.value = true
}

function openEdit(row: PprlBatch) {
  editingId.value = row.id
  Object.assign(form, {
    name: row.name,
    block_keys: row.block_keys,
    bf_qgram: row.bf_qgram,
    bf_hash_count: row.bf_hash_count,
    epsilon: row.epsilon
  })
  dialogVisible.value = true
}

async function load() {
  loading.value = true
  try {
    rows.value = await api.listBatches()
  } catch (exception) {
    ElMessage.error(exception instanceof ApiError ? exception.message : '加载 PPRL 批次失败')
  } finally {
    loading.value = false
  }
}

async function submit() {
  submitting.value = true
  try {
    if (editingId.value) {
      await api.updateBatch(editingId.value, { ...form })
      ElMessage.success('批次参数已更新')
    } else {
      await api.createBatch({ ...form })
      ElMessage.success('批次已创建')
    }
    dialogVisible.value = false
    await load()
  } catch (exception) {
    ElMessage.error(exception instanceof ApiError ? exception.message : '保存失败')
  } finally {
    submitting.value = false
  }
}

async function run(row: PprlBatch) {
  try {
    const result = await api.runBatch(row.id)
    ElMessage.success(`运行完成：候选对 ${result.candidate_pairs} · 匹配对 ${result.matched_pairs}（演示值）`)
    await load()
  } catch (exception) {
    ElMessage.error(exception instanceof ApiError ? exception.message : '运行失败')
  }
}

async function remove(row: PprlBatch) {
  await ElMessageBox.confirm(`确认删除批次 ${row.name}？已成功运行的批次保留审计链路不可删除。`, '删除确认', { type: 'warning' })
  try {
    await api.deleteBatch(row.id)
    ElMessage.success('已删除')
    await load()
  } catch (exception) {
    ElMessage.error(exception instanceof ApiError ? exception.message : '删除失败')
  }
}

// 样例使用：只把示例参数回填到新建表单，不自动新建批次、不改变原有操作路径
function sampleRoute(module: string): string {
  return SAMPLE_MODULE_ROUTES[module]
}

function onSampleNavigate(target: { module: string; path: string }) {
  router.push(target.path)
}

function applySampleInput(input: Record<string, unknown>) {
  const sample = {
    name: input.name ?? form.name ?? '',
    block_keys: input.block_keys ?? form.block_keys ?? 'name_prefix,region_code,industry_code',
    bf_qgram: input.bf_qgram ?? form.bf_qgram ?? 3,
    bf_hash_count: input.bf_hash_count ?? form.bf_hash_count ?? 4096,
    epsilon: input.epsilon ?? form.epsilon ?? 1.5
  }
  pendingSample.value = sample
  Object.assign(form, sample)
  ElMessage.success('样例批次参数已填入，点击「新建批次」即可使用')
}

onMounted(load)
</script>

<template>
  <div class="page">
    <PageHeader title="PPRL 批次" tag="B1–B6 · P1"
      description="分块键（HMAC 混淆）→ q-gram 布隆编码 → 集合相似度 → 密文比对 → Fellegi-Sunter → 差分隐私发布。演示级确定性输出，非生产结论。">
      <template #actions>
        <el-button :disabled="!hasPermission('b:update')" type="primary" @click="openCreate">新建批次</el-button>
      </template>
    </PageHeader>

    <SampleGuide module="b" :route-for="sampleRoute" @fill="applySampleInput" @navigate="onSampleNavigate" />

    <CrudTable :columns="columns" :rows="rows as unknown as Record<string, unknown>[]" :loading="loading"
      empty-text="暂无 PPRL 批次" search-placeholder="按批次名搜索">
      <template #cell="{ row, column, value }">
        <el-tag v-if="column.prop === 'status'" :type="value === 'SUCCEEDED' ? 'success' : value === 'DRAFT' ? 'info' : 'warning'">
          {{ value }}
        </el-tag>
        <span v-else-if="column.prop === 'block_keys'" class="mono">{{ value }}</span>
        <span v-else>{{ value ?? '—' }}</span>
      </template>
      <template #actions="{ row }">
        <el-button v-if="hasPermission('b:run')" link type="primary" @click="run(row as unknown as PprlBatch)">运行</el-button>
        <el-button v-if="hasPermission('b:update')" link @click="openEdit(row as unknown as PprlBatch)">参数</el-button>
        <el-button v-if="hasPermission('b:update')" link type="danger" @click="remove(row as unknown as PprlBatch)">删除</el-button>
      </template>
    </CrudTable>

    <CrudDialog v-model="dialogVisible" :title="editingId ? '编辑批次参数' : '新建 PPRL 批次'"
      :fields="fields as unknown as any[]" :form="form" :submitting="submitting" @submit="submit" width="620px" />
  </div>
</template>