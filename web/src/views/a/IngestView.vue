<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import PageHeader from '@/components/PageHeader.vue'
import SampleGuide from '@/components/SampleGuide.vue'
import { ApiError, createApi } from '@/api/client'
import { hasPermission } from '@/auth/session'
import { SAMPLE_MODULE_ROUTES } from '@/samples/routes'
import { SOURCE_LABELS, STATUS_LABELS, type IngestJob } from '@/types'

const api = createApi()
const router = useRouter()

const jobs = ref<IngestJob[]>([])
const loading = ref(false)
const dialogVisible = ref(false)
const submitting = ref(false)
const detail = ref<IngestJob | null>(null)
const filter = reactive({ source_sys: '', keyword: '' })

const form = reactive({
  source_sys: 'customs_declaration',
  mode: 'full' as 'full' | 'incremental',
  content: '报关单号,统一社会信用代码,企业名称,货值\nCUS20260001,91330200MA2AB1CD3X,宁波海升进出口有限公司,12800'
})

const sourceOptions = Object.entries(SOURCE_LABELS).map(([value, label]) => ({ label, value }))

async function load() {
  loading.value = true
  try {
    jobs.value = await api.listJobs(filter.source_sys || undefined, 50)
  } catch (exception) {
    ElMessage.error(exception instanceof ApiError ? exception.message : '加载导入任务失败')
  } finally {
    loading.value = false
  }
}

function openCreate() {
  dialogVisible.value = true
}

async function submit() {
  submitting.value = true
  try {
    const job = await api.runJob({ ...form })
    ElMessage.success(`导入任务已提交：${job.job_ref}`)
    dialogVisible.value = false
    await load()
    detail.value = job
  } catch (exception) {
    ElMessage.error(exception instanceof ApiError ? exception.message : '导入失败')
  } finally {
    submitting.value = false
  }
}

async function retry(job: IngestJob) {
  if (!job.id) return
  await ElMessageBox.confirm(`将重试任务 ${job.job_ref} 的失败行，是否继续？`, '重试失败行')
  try {
    const retried = await api.retryJob(job.id)
    ElMessage.success(`重试完成：${retried.job_ref}`)
    await load()
  } catch (exception) {
    ElMessage.error(exception instanceof ApiError ? exception.message : '重试失败')
  }
}

function visibleJobs() {
  const keyword = filter.keyword.trim()
  if (!keyword) return jobs.value
  return jobs.value.filter((job) => job.job_ref.includes(keyword) || job.source_sys.includes(keyword))
}

// 样例使用：只回填既有表单/筛选，不改变原有导入操作路径
function sampleRoute(module: string): string {
  return SAMPLE_MODULE_ROUTES[module]
}

function onSampleNavigate(target: { module: string; path: string }) {
  router.push(target.path)
}

async function applySampleInput(input: Record<string, unknown>) {
  if (typeof input.source_sys !== 'string') {
    ElMessage.info('该步骤示例仅用于说明分级口径，当前页面没有可回填字段')
    return
  }
  form.source_sys = input.source_sys
  filter.source_sys = input.source_sys
  ElMessage.success('样例输入已填入导入表单')
  await load()
}

onMounted(load)
</script>

<template>
  <div class="page">
    <PageHeader title="导入任务" tag="A1"
      description="多源接入（全量/增量）、失败行可定位可重试；导入后自动进入质量与分级脱敏链路。">
      <template #actions>
        <el-button :disabled="!hasPermission('a:run')" type="primary" @click="openCreate">触发导入</el-button>
      </template>
    </PageHeader>

    <SampleGuide module="a" :route-for="sampleRoute" @fill="applySampleInput" @navigate="onSampleNavigate" />

    <section class="crud-table card">
      <div class="bar">
        <el-select v-model="filter.source_sys" clearable placeholder="全部数据源" style="width: 200px" @change="load">
          <el-option v-for="option in sourceOptions" :key="option.value" :label="option.label" :value="option.value" />
        </el-select>
        <el-input v-model="filter.keyword" clearable placeholder="任务号搜索" style="width: 220px" />
      </div>
      <el-table :data="visibleJobs()" v-loading="loading" border stripe>
        <el-table-column prop="job_ref" label="任务号" width="180" show-overflow-tooltip />
        <el-table-column label="数据源" width="120">
          <template #default="{ row }">{{ SOURCE_LABELS[row.source_sys] ?? row.source_sys }}</template>
        </el-table-column>
        <el-table-column label="模式" width="90">
          <template #default="{ row }">{{ row.mode === 'incremental' ? '增量' : '全量' }}</template>
        </el-table-column>
        <el-table-column label="状态" width="110">
          <template #default="{ row }">
            <el-tag :type="row.status === 'SUCCEEDED' ? 'success' : row.status === 'PARTIAL' ? 'warning' : 'danger'">
              {{ STATUS_LABELS[row.status] ?? row.status }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="total_rows" label="读取" width="80" />
        <el-table-column prop="accepted_rows" label="通过" width="80" />
        <el-table-column prop="rejected_rows" label="失败" width="80" />
        <el-table-column prop="block_reason" label="阻断原因" min-width="160" show-overflow-tooltip />
        <el-table-column label="操作" width="200" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="detail = row">详情</el-button>
            <el-button v-if="hasPermission('a:run')" link type="warning" @click="retry(row)">重试失败行</el-button>
          </template>
        </el-table-column>
        <template #empty><el-empty description="暂无导入任务" :image-size="80" /></template>
      </el-table>
    </section>

    <el-drawer v-model="detail" :title="detail ? `导入任务 ${detail.job_ref}` : '任务详情'" size="520px">
      <template v-if="detail">
        <el-descriptions :column="1" border>
          <el-descriptions-item label="数据源">{{ SOURCE_LABELS[detail.source_sys] ?? detail.source_sys }}</el-descriptions-item>
          <el-descriptions-item label="状态">{{ STATUS_LABELS[detail.status] ?? detail.status }}</el-descriptions-item>
          <el-descriptions-item label="映射版本">{{ detail.mapping_version ?? '—' }}</el-descriptions-item>
          <el-descriptions-item label="映射签名">{{ detail.mapping_signature ?? '—' }}</el-descriptions-item>
          <el-descriptions-item label="读取 / 通过 / 失败">
            {{ detail.total_rows ?? 0 }} / {{ detail.accepted_rows ?? 0 }} / {{ detail.rejected_rows ?? 0 }}
          </el-descriptions-item>
        </el-descriptions>
        <h4>错误行定位</h4>
        <el-table v-if="detail.errors?.length" :data="detail.errors" size="small" border>
          <el-table-column prop="line_no" label="物理行" width="90" />
          <el-table-column prop="row_no" label="业务行" width="90" />
          <el-table-column label="错误">
            <template #default="{ row }">
              <span v-for="item in row.errors" :key="item.code">{{ item.field ?? item.source_field }} · {{ item.code }}</span>
            </template>
          </el-table-column>
        </el-table>
        <el-empty v-else description="本批次无失败行" :image-size="60" />
        <el-button class="gap" @click="router.push('/a/quality')">查看质量报告</el-button>
      </template>
    </el-drawer>

    <el-dialog v-model="dialogVisible" title="触发导入任务" width="620px">
      <el-form :model="form" label-width="100px">
        <el-form-item label="数据源">
          <el-select v-model="form.source_sys" style="width: 100%">
            <el-option v-for="option in sourceOptions" :key="option.value" :label="option.label" :value="option.value" />
          </el-select>
        </el-form-item>
        <el-form-item label="模式">
          <el-radio-group v-model="form.mode">
            <el-radio-button value="full">全量</el-radio-button>
            <el-radio-button value="incremental">增量</el-radio-button>
          </el-radio-group>
        </el-form-item>
        <el-form-item label="文件内容">
          <el-input v-model="form.content" type="textarea" :rows="6"
            placeholder="CSV 内容（表头 + 数据行）；也可由平台侧配置文件路径" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="submitting" @click="submit">提交</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.bar {
  display: flex;
  gap: 10px;
  margin-bottom: 12px;
}
.gap {
  margin-top: 16px;
}
</style>