<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import PageHeader from '@/components/PageHeader.vue'
import CrudTable from '@/components/CrudTable.vue'
import CrudDialog from '@/components/CrudDialog.vue'
import { ApiError, createApi } from '@/api/client'
import { hasPermission } from '@/auth/session'
import { SOURCE_LABELS, type QualityReport } from '@/types'
import { formatMetric } from './qualityMetric'

const api = createApi()
const router = useRouter()

const rows = ref<QualityReport[]>([])
const loading = ref(false)
const dialogVisible = ref(false)
const submitting = ref(false)
const editingId = ref<number | null>(null)
const filter = reactive({ status: '', source_sys: '' })
const dimensionVisible = ref(false)
const dimensionReport = ref<QualityReport | null>(null)

const columns = [
  { prop: 'id', label: 'ID', width: 80 },
  { prop: 'source_sys', label: '数据源', width: 130 },
  { prop: 'batch_ref', label: '批次', width: 160 },
  { prop: 'null_rate', label: '空值率', width: 100 },
  { prop: 'duplicate_rate', label: '重复率', width: 100 },
  { prop: 'total_rows', label: '总行数', width: 100 },
  { prop: 'status', label: '结论', width: 100 },
  { prop: 'dimensions', label: '六维度', width: 100 },
  { prop: 'block_reason', label: '阻断原因', minWidth: 200 },
  { prop: 'issues', label: '质量提示', minWidth: 240 },
  { prop: 'jurisdiction', label: '辖区', width: 100 },
  { prop: 'created_at', label: '生成时间', width: 170 }
]

const fields = [
  { prop: 'source_sys', label: '数据源', type: 'select' as const, required: true, options: Object.entries(SOURCE_LABELS).map(([value, label]) => ({ label, value })) },
  { prop: 'batch_ref', label: '批次号', required: true, placeholder: '例：ingest-2026-0501' },
  { prop: 'null_rate', label: '空值率', type: 'number' as const, step: 0.0001, required: true },
  { prop: 'duplicate_rate', label: '重复率', type: 'number' as const, step: 0.0001 },
  { prop: 'total_rows', label: '总行数', type: 'number' as const },
  { prop: 'status', label: '结论', type: 'select' as const, options: [ { label: '通过', value: '通过' }, { label: '警告', value: '警告' }, { label: '阻断', value: '阻断' } ] },
  { prop: 'issues', label: '质量提示', type: 'textarea' as const, placeholder: '多条以逗号分隔', span: 24 },
  { prop: 'jurisdiction', label: '辖区', placeholder: '例：宁波' },
  { prop: 'classification', label: '分级', type: 'number' as const, min: 1, max: 4 }
] as const

const form = reactive<Record<string, unknown>>({})

function resetForm(source?: QualityReport) {
  Object.assign(form, {
    source_sys: source?.source_sys ?? 'customs_declaration',
    batch_ref: source?.batch_ref ?? '',
    null_rate: source?.null_rate ?? 0.01,
    duplicate_rate: source?.duplicate_rate ?? 0.005,
    total_rows: source?.total_rows ?? 0,
    status: source?.status ?? '通过',
    issues: (source?.issues ?? []).join('，'),
    jurisdiction: source?.jurisdiction ?? '',
    classification: source?.classification ?? 2
  })
}

async function load() {
  loading.value = true
  try {
    rows.value = await api.listQualityReports(filter.status || undefined, filter.source_sys || undefined)
  } catch (exception) {
    ElMessage.error(exception instanceof ApiError ? exception.message : '加载质量报告失败')
  } finally {
    loading.value = false
  }
}

function openCreate() {
  editingId.value = null
  resetForm()
  dialogVisible.value = true
}

function openEdit(row: QualityReport) {
  editingId.value = row.id
  resetForm(row)
  dialogVisible.value = true
}

async function submit() {
  const payload = {
    ...form,
    issues: String(form.issues || '').split(/[,，]/).map((item) => item.trim()).filter(Boolean)
  }
  submitting.value = true
  try {
    if (editingId.value) {
      await api.updateQualityReport(editingId.value, payload)
      ElMessage.success('质量报告已更新')
    } else {
      await api.createQualityReport(payload)
      ElMessage.success('质量报告已创建')
    }
    dialogVisible.value = false
    await load()
  } catch (exception) {
    ElMessage.error(exception instanceof ApiError ? exception.message : '保存失败')
  } finally {
    submitting.value = false
  }
}

function dimensionPassed(row: QualityReport): string {
  const dimensions = row.dimensions ?? []
  if (!dimensions.length) return '—'
  const passed = dimensions.filter((item) => item.passed).length
  return `${passed}/${dimensions.length}`
}

function openDimensions(row: QualityReport) {
  dimensionReport.value = row
  dimensionVisible.value = true
}

async function block(row: QualityReport) {
  let reason = ''
  try {
    const result = await ElMessageBox.prompt('请填写阻断原因（将写入审计，可查询）', '一键阻断', {
      type: 'warning',
      inputPlaceholder: '例：uscc 空值率超阈值，需修正后重导',
      inputValidator: (value: string) => (value && value.trim() ? true : '阻断原因不能为空')
    })
    reason = result.value
  } catch {
    return
  }
  try {
    await api.blockQualityReport(row.id, reason.trim())
    ElMessage.success('已阻断该批次，原因已留痕')
    await load()
  } catch (exception) {
    ElMessage.error(exception instanceof ApiError ? exception.message : '阻断失败')
  }
}

async function unblock(row: QualityReport) {
  try {
    await ElMessageBox.confirm(`确认解除批次 ${row.batch_ref} 的阻断？`, '解除阻断', {
      type: 'warning',
      confirmButtonText: '解除',
      cancelButtonText: '取消'
    })
  } catch {
    return
  }
  try {
    await api.unblockQualityReport(row.id, '人工复核后解除')
    ElMessage.success('已解除阻断')
    await load()
  } catch (exception) {
    ElMessage.error(exception instanceof ApiError ? exception.message : '解除阻断失败')
  }
}

async function remove(row: QualityReport) {
  await ElMessageBox.confirm(`确认删除质量报告 ${row.batch_ref}？`, '删除确认', { type: 'warning' })
  try {
    await api.deleteQualityReport(row.id)
    ElMessage.success('已删除')
    await load()
  } catch (exception) {
    ElMessage.error(exception instanceof ApiError ? exception.message : '删除失败')
  }
}

onMounted(load)
</script>

<template>
  <div class="page">
    <PageHeader title="质量报告" tag="A3"
      description="六维度（完整/有效/准确/唯一/一致/时效）检查；阻断用于登记该批次不可放行，原因留痕可查。阻断仅作用于平台质量报告状态，算法流水线闸门仍以 /pipeline/standardize 的质量检查结论为准。">
      <template #actions>
        <el-select v-model="filter.status" clearable placeholder="全部结论" style="width: 140px" @change="load">
          <el-option label="通过" value="通过" />
          <el-option label="警告" value="警告" />
          <el-option label="阻断" value="阻断" />
        </el-select>
        <el-button :disabled="!hasPermission('a:create')" type="primary" @click="openCreate">生成报告</el-button>
      </template>
    </PageHeader>

    <CrudTable :columns="columns" :rows="rows as unknown as Record<string, unknown>[]" :loading="loading"
      empty-text="暂无质量报告" search-placeholder="按批次/数据源搜索" @search="(value: string) => (filter.source_sys = value)">
      <template #cell="{ row, column, value }">
        <el-tag v-if="column.prop === 'status'" :type="value === '通过' ? 'success' : value === '阻断' ? 'danger' : 'warning'">
          {{ value }}
        </el-tag>
        <el-button v-else-if="column.prop === 'dimensions'" link type="primary"
          @click="openDimensions(row as unknown as QualityReport)">
          {{ dimensionPassed(row as unknown as QualityReport) }}
        </el-button>
        <span v-else-if="column.prop === 'block_reason'">{{ value || '—' }}</span>
        <span v-else-if="column.prop === 'issues'">{{ (value as string[]).length ? (value as string[]).join('；') : '—' }}</span>
        <span v-else-if="column.prop === 'source_sys'">{{ SOURCE_LABELS[String(value)] ?? value }}</span>
        <span v-else>{{ value ?? '—' }}</span>
      </template>
      <template #actions="{ row }">
        <el-button v-if="hasPermission('a:update') && (row as unknown as QualityReport).status !== '阻断'"
          link type="warning" @click="block(row as unknown as QualityReport)">阻断</el-button>
        <el-button v-if="hasPermission('a:update') && (row as unknown as QualityReport).status === '阻断'"
          link type="success" @click="unblock(row as unknown as QualityReport)">解除阻断</el-button>
        <el-button v-if="hasPermission('a:update')" link type="primary" @click="openEdit(row as unknown as QualityReport)">编辑</el-button>
        <el-button v-if="hasPermission('a:delete')" link type="danger" @click="remove(row as unknown as QualityReport)">删除</el-button>
        <el-button link @click="router.push('/a/ingest')">导入任务</el-button>
      </template>
    </CrudTable>

    <CrudDialog v-model="dialogVisible" :title="editingId ? '编辑质量报告' : '生成质量报告'"
      :fields="fields as unknown as any[]" :form="form" :submitting="submitting" @submit="submit" />

    <el-dialog v-model="dimensionVisible" title="六维度质量报告" width="640px">
      <el-descriptions :column="2" border>
        <el-descriptions-item label="批次">{{ dimensionReport?.batch_ref ?? '—' }}</el-descriptions-item>
        <el-descriptions-item label="数据源">{{ SOURCE_LABELS[dimensionReport?.source_sys ?? ''] ?? dimensionReport?.source_sys ?? '—' }}</el-descriptions-item>
        <el-descriptions-item label="结论">{{ dimensionReport?.status ?? '—' }}</el-descriptions-item>
        <el-descriptions-item label="阻断原因">{{ dimensionReport?.block_reason || '—' }}</el-descriptions-item>
      </el-descriptions>
      <el-table :data="dimensionReport?.dimensions ?? []" size="small" style="margin-top: 12px">
        <el-table-column prop="label" label="维度" width="110" />
        <el-table-column prop="passed" label="结论" width="90">
          <template #default="{ row }">
            <el-tag :type="row.passed ? 'success' : 'danger'">{{ row.passed ? '通过' : '不达标' }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="metric" label="指标" min-width="200">
          <template #default="{ row }">{{ formatMetric(row.metric) }}</template>
        </el-table-column>
        <el-table-column prop="failure_reason" label="失败原因" min-width="200" />
      </el-table>
    </el-dialog>
  </div>
</template>