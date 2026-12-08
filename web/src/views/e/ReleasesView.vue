<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import PageHeader from '@/components/PageHeader.vue'
import CrudTable from '@/components/CrudTable.vue'
import CrudDialog from '@/components/CrudDialog.vue'
import { ApiError, createApi } from '@/api/client'
import { hasPermission } from '@/auth/session'
import type { ReleaseTask } from '@/types'

const api = createApi()
const rows = ref<ReleaseTask[]>([])
const loading = ref(false)
const dialogVisible = ref(false)
const submitting = ref(false)
const editingId = ref<number | null>(null)
const filter = reactive({ status: '' })

const columns = [
  { prop: 'id', label: 'ID', width: 70 },
  { prop: 'title', label: '发布任务', minWidth: 240 },
  { prop: 'scope', label: '范围', minWidth: 160 },
  { prop: 'policy_fields', label: '脱敏字段', minWidth: 220 },
  { prop: 'status', label: '状态', width: 110 },
  { prop: 'jurisdiction', label: '辖区', width: 90 },
  { prop: 'approved_by', label: '审批人', width: 110 },
  { prop: 'created_at', label: '创建时间', width: 170 }
]

const fields = [
  { prop: 'title', label: '任务标题', required: true, span: 24 },
  { prop: 'scope', label: '范围', placeholder: '如 D5 嫌疑清单（宁波辖区）' },
  { prop: 'policy_fields', label: '脱敏字段', placeholder: '多条以逗号分隔', span: 24 },
  { prop: 'status', label: '状态', type: 'select' as const, options: [
    { label: '草稿', value: '草稿' }, { label: '待审批', value: '待审批' }, { label: '已发布', value: '已发布' }
  ] },
  { prop: 'jurisdiction', label: '辖区' },
  { prop: 'classification', label: '分级', type: 'number' as const, min: 1, max: 4 }
] as const

const form = reactive<Record<string, unknown>>({})

function openCreate() {
  editingId.value = null
  Object.assign(form, { title: '', scope: '', policy_fields: 'phone, legal_rep', status: '草稿', jurisdiction: '', classification: 3 })
  dialogVisible.value = true
}

function openEdit(row: ReleaseTask) {
  editingId.value = row.id
  Object.assign(form, {
    title: row.title,
    scope: row.scope,
    policy_fields: (row.policy_fields ?? []).join('，'),
    status: row.status,
    jurisdiction: row.jurisdiction,
    classification: row.classification
  })
  dialogVisible.value = true
}

async function load() {
  loading.value = true
  try {
    rows.value = await api.listReleases(filter.status || undefined)
  } catch (exception) {
    ElMessage.error(exception instanceof ApiError ? exception.message : '加载发布任务失败')
  } finally {
    loading.value = false
  }
}

async function submit() {
  const payload = {
    ...form,
    policy_fields: String(form.policy_fields || '').split(/[,，]/).map((item) => item.trim()).filter(Boolean)
  }
  submitting.value = true
  try {
    if (editingId.value) {
      await api.updateRelease(editingId.value, payload)
      ElMessage.success('发布任务已更新')
    } else {
      await api.createRelease(payload)
      ElMessage.success('发布任务已创建')
    }
    dialogVisible.value = false
    await load()
  } catch (exception) {
    ElMessage.error(exception instanceof ApiError ? exception.message : '保存失败')
  } finally {
    submitting.value = false
  }
}

async function approve(row: ReleaseTask) {
  await ElMessageBox.confirm(`确认审批通过「${row.title}」并按脱敏字段最小化发布？`, '最小化发布审批')
  try {
    await api.approveRelease(row.id)
    ElMessage.success('已审批发布')
    await load()
  } catch (exception) {
    ElMessage.error(exception instanceof ApiError ? exception.message : '审批失败')
  }
}

async function remove(row: ReleaseTask) {
  await ElMessageBox.confirm(`确认删除发布任务「${row.title}」？`, '删除确认', { type: 'warning' })
  try {
    await api.deleteRelease(row.id)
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
    <PageHeader title="最小化发布" tag="E3"
      description="结果最小化发布与审批：仅下发经脱敏的字段集，审批动作全程审计留痕。">
      <template #actions>
        <el-select v-model="filter.status" clearable placeholder="全部状态" style="width: 140px" @change="load">
          <el-option label="草稿" value="草稿" />
          <el-option label="待审批" value="待审批" />
          <el-option label="已发布" value="已发布" />
        </el-select>
        <el-button :disabled="!hasPermission('release:update')" type="primary" @click="openCreate">新建发布</el-button>
      </template>
    </PageHeader>

    <CrudTable :columns="columns" :rows="rows as unknown as Record<string, unknown>[]" :loading="loading"
      empty-text="暂无发布任务" search-placeholder="按标题搜索">
      <template #cell="{ row, column, value }">
        <el-tag v-if="column.prop === 'status'"
          :type="value === '已发布' ? 'success' : value === '待审批' ? 'warning' : 'info'">{{ value }}</el-tag>
        <span v-else-if="column.prop === 'policy_fields'">{{ (value as string[]).join('、') }}</span>
        <span v-else>{{ value ?? '—' }}</span>
      </template>
      <template #actions="{ row }">
        <el-button v-if="hasPermission('release:approve') && (row as unknown as ReleaseTask).status !== '已发布'"
          link type="primary" @click="approve(row as unknown as ReleaseTask)">审批发布</el-button>
        <el-button v-if="hasPermission('release:update')" link @click="openEdit(row as unknown as ReleaseTask)">编辑</el-button>
        <el-button v-if="hasPermission('release:update')" link type="danger"
          @click="remove(row as unknown as ReleaseTask)">删除</el-button>
      </template>
    </CrudTable>

    <CrudDialog v-model="dialogVisible" :title="editingId ? '编辑发布任务' : '新建发布任务'"
      :fields="fields as unknown as any[]" :form="form" :submitting="submitting" @submit="submit" width="620px" />
  </div>
</template>