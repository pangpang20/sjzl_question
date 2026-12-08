<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import PageHeader from '@/components/PageHeader.vue'
import CrudTable from '@/components/CrudTable.vue'
import CrudDialog from '@/components/CrudDialog.vue'
import { ApiError, createApi } from '@/api/client'
import { hasPermission } from '@/auth/session'
import { FIELD_LEVELS, type ClassificationRule } from '@/types'

const api = createApi()
const rows = ref<ClassificationRule[]>([])
const loading = ref(false)
const dialogVisible = ref(false)
const submitting = ref(false)
const editingId = ref<number | null>(null)

const columns = [
  { prop: 'field', label: '字段', width: 170 },
  { prop: 'category', label: '类别', width: 180 },
  { prop: 'level', label: '敏感级别', width: 110 },
  { prop: 'strategy', label: '脱敏策略', minWidth: 200 },
  { prop: 'updated_at', label: '更新时间', width: 180 }
]

const fields = [
  { prop: 'field', label: '字段名', required: true, placeholder: '如 phone / declared_amount' },
  { prop: 'category', label: '类别', required: true, placeholder: '如 联系电话 / 报关货值' },
  { prop: 'level', label: '敏感级别', type: 'select' as const, required: true, options: [
    { label: '1 公开', value: 1 }, { label: '2 内部', value: 2 }, { label: '3 敏感', value: 3 }, { label: '4 核心', value: 4 }
  ] },
  { prop: 'strategy', label: '脱敏策略', placeholder: '如 保留前3后4 / 整值掩码' }
] as const

const form = reactive<Record<string, unknown>>({})

function openCreate() {
  editingId.value = null
  Object.assign(form, { field: '', category: '', level: 2, strategy: '不脱敏' })
  dialogVisible.value = true
}

function openEdit(row: ClassificationRule) {
  editingId.value = row.id
  Object.assign(form, { field: row.field, category: row.category, level: row.level, strategy: row.strategy })
  dialogVisible.value = true
}

async function load() {
  loading.value = true
  try {
    rows.value = await api.listRules()
  } catch (exception) {
    ElMessage.error(exception instanceof ApiError ? exception.message : '加载分级规则失败')
  } finally {
    loading.value = false
  }
}

async function submit() {
  submitting.value = true
  try {
    if (editingId.value) {
      await api.updateRule(editingId.value, { ...form })
      ElMessage.success('分级规则已更新')
    } else {
      await api.createRule({ ...form })
      ElMessage.success('分级规则已创建')
    }
    dialogVisible.value = false
    await load()
  } catch (exception) {
    ElMessage.error(exception instanceof ApiError ? exception.message : '保存失败')
  } finally {
    submitting.value = false
  }
}

async function remove(row: ClassificationRule) {
  await ElMessageBox.confirm(`确认删除字段 ${row.field} 的分级规则？`, '删除确认', { type: 'warning' })
  try {
    await api.deleteRule(row.id)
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
    <PageHeader title="分类分级与脱敏" tag="A2"
      description="按字段打标并配置脱敏策略；级别高于当前用户分级上限的字段在接口出口统一脱敏。">
      <template #actions>
        <el-button :disabled="!hasPermission('a:update')" type="primary" @click="openCreate">新增规则</el-button>
      </template>
    </PageHeader>

    <section class="card note">
      <span class="muted">当前用户可见字段：</span>
      <el-tag v-for="(level, field) in FIELD_LEVELS" :key="field" size="small" effect="plain" class="tag">
        {{ field }}（{{ level }}）
      </el-tag>
    </section>

    <CrudTable :columns="columns" :rows="rows as unknown as Record<string, unknown>[]" :loading="loading"
      empty-text="暂无分级规则" search-placeholder="按字段搜索">
      <template #cell="{ row, column, value }">
        <el-tag v-if="column.prop === 'level'" :type="Number(value) >= 4 ? 'danger' : Number(value) === 3 ? 'warning' : 'success'">
          {{ value }} · {{ ['', '公开', '内部', '敏感', '核心'][Number(value)] }}
        </el-tag>
        <span v-else-if="column.prop === 'field'" class="mono">{{ value }}</span>
        <span v-else>{{ value ?? '—' }}</span>
      </template>
      <template #actions="{ row }">
        <el-button v-if="hasPermission('a:update')" link type="primary" @click="openEdit(row as unknown as ClassificationRule)">编辑</el-button>
        <el-button v-if="hasPermission('a:delete')" link type="danger" @click="remove(row as unknown as ClassificationRule)">删除</el-button>
      </template>
    </CrudTable>

    <CrudDialog v-model="dialogVisible" :title="editingId ? '编辑分级规则' : '新增分级规则'"
      :fields="fields as unknown as any[]" :form="form" :submitting="submitting" @submit="submit" />
  </div>
</template>

<style scoped>
.note {
  margin-bottom: 14px;
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
}
.tag {
  margin-left: 2px;
}
</style>