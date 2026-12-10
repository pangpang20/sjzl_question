<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import PageHeader from '@/components/PageHeader.vue'
import SampleGuide from '@/components/SampleGuide.vue'
import CrudTable from '@/components/CrudTable.vue'
import CrudDialog from '@/components/CrudDialog.vue'
import RiskTag from '@/components/RiskTag.vue'
import MaskedCell from '@/components/MaskedCell.vue'
import { ApiError, createApi } from '@/api/client'
import { hasPermission } from '@/auth/session'
import { SAMPLE_MODULE_ROUTES } from '@/samples/routes'
import type { ReviewFeedback, Suspect } from '@/types'

const api = createApi()
const router = useRouter()

const rows = ref<Suspect[]>([])
const loading = ref(false)
const filter = reactive({ status: '', risk_min: undefined as number | undefined, keyword: '' })

const detailVisible = ref(false)
const selected = ref<Suspect | null>(null)
const reviews = ref<ReviewFeedback[]>([])
const reviewForm = reactive({ decision: '已确认', note: '' })
const reviewing = ref(false)

const dialogVisible = ref(false)
const editingId = ref<number | null>(null)
const submitting = ref(false)
const form = reactive<Record<string, unknown>>({})

const columns = [
  { prop: 'id', label: 'ID', width: 70 },
  { prop: 'entity_name', label: '企业', minWidth: 220 },
  { prop: 'risk_score', label: '风险分', width: 130 },
  { prop: 'risk_factors', label: '风险归因', minWidth: 300 },
  { prop: 'status', label: '核查状态', width: 110 },
  { prop: 'jurisdiction', label: '辖区', width: 90 },
  { prop: 'reviewed_by', label: '核查人', width: 110 },
  { prop: 'created_at', label: '生成时间', width: 170 }
]

const fields = [
  { prop: 'entity_name', label: '企业名称', placeholder: '已有企业可直接选择 entity_id' },
  { prop: 'entity_id', label: '企业 ID', type: 'number' as const },
  { prop: 'risk_score', label: '风险分', type: 'number' as const, min: 0, max: 100, required: true },
  { prop: 'status', label: '核查状态', type: 'select' as const, options: [
    { label: '待核查', value: '待核查' }, { label: '已确认', value: '已确认' }, { label: '已排除', value: '已排除' }
  ] },
  { prop: 'risk_factors', label: '风险归因', type: 'textarea' as const, placeholder: '多条以逗号分隔', span: 24 },
  { prop: 'jurisdiction', label: '辖区', placeholder: '如 宁波' },
  { prop: 'classification', label: '分级', type: 'number' as const, min: 1, max: 4 }
]

async function load() {
  loading.value = true
  try {
    rows.value = await api.listSuspects(filter.status || undefined, filter.risk_min, filter.keyword || undefined)
  } catch (exception) {
    ElMessage.error(exception instanceof ApiError ? exception.message : '加载嫌疑清单失败')
  } finally {
    loading.value = false
  }
}

function openCreate() {
  editingId.value = null
  Object.assign(form, {
    entity_name: '', entity_id: undefined, risk_score: 70, status: '待核查',
    risk_factors: '', jurisdiction: '', classification: 3
  })
  dialogVisible.value = true
}

function openEdit(row: Suspect) {
  editingId.value = row.id
  Object.assign(form, {
    entity_name: row.entity_name, entity_id: row.entity_id, risk_score: row.risk_score,
    status: row.status, risk_factors: (row.risk_factors ?? []).join('，'),
    jurisdiction: row.jurisdiction, classification: row.classification
  })
  dialogVisible.value = true
}

async function submit() {
  const payload = {
    ...form,
    entity_id: form.entity_id ? Number(form.entity_id) : undefined,
    risk_factors: String(form.risk_factors || '').split(/[,，]/).map((item) => item.trim()).filter(Boolean)
  }
  submitting.value = true
  try {
    if (editingId.value) {
      await api.updateSuspect(editingId.value, payload)
      ElMessage.success('嫌疑记录已更新')
    } else {
      await api.createSuspect(payload)
      ElMessage.success('嫌疑记录已创建')
    }
    dialogVisible.value = false
    await load()
  } catch (exception) {
    ElMessage.error(exception instanceof ApiError ? exception.message : '保存失败')
  } finally {
    submitting.value = false
  }
}

async function openDetail(row: Suspect) {
  selected.value = row
  reviewForm.decision = row.status === '待核查' ? '已确认' : row.status
  reviewForm.note = ''
  detailVisible.value = true
  await loadReviews(row.id)
}

async function loadReviews(id: number) {
  try {
    reviews.value = await api.listReviews(id)
  } catch {
    reviews.value = []
  }
}

async function submitReview() {
  if (!selected.value) return
  reviewing.value = true
  try {
    const updated = await api.reviewSuspect(selected.value.id, reviewForm.decision, reviewForm.note)
    ElMessage.success(`核查结果已回写：${updated.status}`)
    selected.value = updated
    await loadReviews(updated.id)
    await load()
  } catch (exception) {
    ElMessage.error(exception instanceof ApiError ? exception.message : '核查提交失败')
  } finally {
    reviewing.value = false
  }
}

async function remove(row: Suspect) {
  await ElMessageBox.confirm(`确认删除嫌疑记录 ${row.id}（${row.entity_name}）？`, '删除确认', { type: 'warning' })
  try {
    await api.deleteSuspect(row.id)
    ElMessage.success('已删除')
    await load()
  } catch (exception) {
    ElMessage.error(exception instanceof ApiError ? exception.message : '删除失败')
  }
}

// 样例使用：把示例筛选条件回填到既有筛选项后重新加载，不改变核查操作路径
function sampleRoute(module: string): string {
  return SAMPLE_MODULE_ROUTES[module]
}

function onSampleNavigate(target: { module: string; path: string }) {
  router.push(target.path)
}

async function applySampleInput(input: Record<string, unknown>) {
  const hasRiskMin = typeof input.risk_min === 'number'
  const hasStatus = typeof input.status === 'string'
  if (!hasRiskMin && !hasStatus) {
    ElMessage.info('该步骤示例仅用于说明价格异常口径，当前页面没有可回填字段')
    return
  }
  if (hasRiskMin) filter.risk_min = input.risk_min as number
  if (hasStatus) filter.status = input.status as string
  ElMessage.success('样例筛选条件已填入')
  await load()
}

onMounted(load)
</script>

<template>
  <div class="page">
    <PageHeader title="嫌疑清单与核查反馈" tag="D5"
      description="按风险分排序；支持人工核查、打标、反馈闭环，核查结果回写并纳入模型迭代。">
      <template #actions>
        <el-select v-model="filter.status" clearable placeholder="全部状态" style="width: 130px" @change="load">
          <el-option label="待核查" value="待核查" />
          <el-option label="已确认" value="已确认" />
          <el-option label="已排除" value="已排除" />
        </el-select>
        <el-select v-model="filter.risk_min" clearable placeholder="风险分" style="width: 130px" @change="load">
          <el-option label="≥ 90" :value="90" />
          <el-option label="≥ 75" :value="75" />
          <el-option label="≥ 60" :value="60" />
        </el-select>
        <el-button :disabled="!hasPermission('d:create')" type="primary" @click="openCreate">新增嫌疑</el-button>
      </template>
    </PageHeader>

    <SampleGuide module="d" :route-for="sampleRoute" @fill="applySampleInput" @navigate="onSampleNavigate" />

    <CrudTable :columns="columns" :rows="rows as unknown as Record<string, unknown>[]" :loading="loading"
      empty-text="暂无嫌疑记录" search-placeholder="按企业名搜索">
      <template #cell="{ row, column, value }">
        <RiskTag v-if="column.prop === 'risk_score'" :score="Number(value)" />
        <MaskedCell v-else-if="column.prop === 'entity_name'" :row="row" field="name" />
        <el-tag v-else-if="column.prop === 'status'" effect="plain"
          :type="value === '待核查' ? 'warning' : value === '已确认' ? 'danger' : 'success'">{{ value }}</el-tag>
        <span v-else-if="column.prop === 'risk_factors'">{{ (value as string[]).join('；') }}</span>
        <span v-else>{{ value ?? '—' }}</span>
      </template>
      <template #actions="{ row }">
        <el-button link type="primary" @click="openDetail(row as unknown as Suspect)">核查/详情</el-button>
        <el-button v-if="hasPermission('d:update')" link @click="openEdit(row as unknown as Suspect)">编辑</el-button>
        <el-button v-if="hasPermission('e:read')" link
          @click="router.push(`/e/profile?entity=${(row as unknown as Suspect).entity_id}`)">画像</el-button>
        <el-button v-if="hasPermission('d:delete')" link type="danger"
          @click="remove(row as unknown as Suspect)">删除</el-button>
      </template>
    </CrudTable>

    <el-drawer v-model="detailVisible" :title="selected ? `核查 · ${selected.entity_name}` : '核查'" size="560px">
      <template v-if="selected">
        <el-descriptions :column="2" border>
          <el-descriptions-item label="嫌疑 ID">{{ selected.id }}</el-descriptions-item>
          <el-descriptions-item label="风险分"><RiskTag :score="selected.risk_score" /></el-descriptions-item>
          <el-descriptions-item label="状态">{{ selected.status }}</el-descriptions-item>
          <el-descriptions-item label="辖区">{{ selected.jurisdiction }}</el-descriptions-item>
          <el-descriptions-item label="核查人">{{ selected.reviewed_by ?? '—' }}</el-descriptions-item>
          <el-descriptions-item label="核查时间">{{ selected.reviewed_at ?? '—' }}</el-descriptions-item>
          <el-descriptions-item label="风险归因" :span="2">{{ selected.risk_factors.join('；') }}</el-descriptions-item>
        </el-descriptions>

        <template v-if="selected.review_note">
          <h4>核查说明</h4>
          <p class="note">{{ selected.review_note }}</p>
        </template>

        <h4>核查反馈</h4>
        <el-form v-if="hasPermission('d:review')" label-width="80px">
          <el-form-item label="结论">
            <el-radio-group v-model="reviewForm.decision">
              <el-radio-button value="已确认">已确认</el-radio-button>
              <el-radio-button value="已排除">已排除</el-radio-button>
              <el-radio-button value="待核查">待核查</el-radio-button>
            </el-radio-group>
          </el-form-item>
          <el-form-item label="说明">
            <el-input v-model="reviewForm.note" type="textarea" :rows="3"
              placeholder="确认或排除须填写核查说明" />
          </el-form-item>
          <el-form-item>
            <el-button type="primary" :loading="reviewing" @click="submitReview">提交核查结果</el-button>
          </el-form-item>
        </el-form>
        <el-alert v-else type="info" :closable="false" show-icon
          title="当前角色无 d:review 权限，仅可查看核查记录。" />

        <h4>历史反馈</h4>
        <el-timeline v-if="reviews.length">
          <el-timeline-item v-for="item in reviews" :key="item.id" :timestamp="item.created_at">
            {{ item.decision }} · {{ item.reviewer }}<br />
            <span class="note">{{ item.note }}</span>
          </el-timeline-item>
        </el-timeline>
        <el-empty v-else description="暂无反馈记录" :image-size="60" />
      </template>
    </el-drawer>

    <CrudDialog v-model="dialogVisible" :title="editingId ? '编辑嫌疑记录' : '新增嫌疑记录'"
      :fields="fields as unknown as any[]" :form="form" :submitting="submitting" @submit="submit" width="620px" />
  </div>
</template>

<style scoped>
h4 {
  margin: 18px 0 8px;
  font-size: 14px;
}
.note {
  color: #5c6b7a;
  font-size: 13px;
  line-height: 1.6;
}
</style>