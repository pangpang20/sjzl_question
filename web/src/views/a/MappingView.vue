<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import PageHeader from '@/components/PageHeader.vue'
import { ApiError, createApi } from '@/api/client'
import { hasPermission } from '@/auth/session'
import { SOURCE_LABELS } from '@/types'

const api = createApi()
const source = ref('customs_declaration')
const configText = ref('')
const signature = ref('')
const version = ref('')
const loading = ref(false)
const saving = ref(false)

const sourceOptions = Object.entries(SOURCE_LABELS).map(([value, label]) => ({ label, value }))

async function load() {
  loading.value = true
  try {
    const doc = (await api.getMapping(source.value)) as Record<string, unknown>
    const layout: Record<string, unknown> = (doc.layout as Record<string, unknown> | undefined) ?? doc
    configText.value = String(layout.config_json ?? layout.configJson ?? '')
    signature.value = String(layout.signature ?? '')
    version.value = String(layout.version ?? '')
  } catch (exception) {
    configText.value = ''
    signature.value = ''
    version.value = ''
    if (exception instanceof ApiError && exception.status !== 404) {
      ElMessage.error(exception.message)
    }
  } finally {
    loading.value = false
  }
}

async function save() {
  let mapping: Record<string, unknown>
  try {
    mapping = JSON.parse(configText.value)
  } catch {
    ElMessage.error('映射配置必须是合法 JSON')
    return
  }
  saving.value = true
  try {
    const doc = (await api.saveMapping(source.value, mapping)) as Record<string, unknown>
    signature.value = String(doc.signature ?? '')
    version.value = String(doc.version ?? '')
    ElMessage.success('映射配置已保存并生成签名')
  } catch (exception) {
    ElMessage.error(exception instanceof ApiError ? exception.message : '保存失败')
  } finally {
    saving.value = false
  }
}

async function validate() {
  try {
    const result = await api.validateMapping(JSON.parse(configText.value || '{}'))
    ElMessage.success(`校验完成：${JSON.stringify(result).slice(0, 120)}`)
  } catch (exception) {
    ElMessage.error(exception instanceof ApiError ? exception.message : '校验失败')
  }
}

onMounted(load)
</script>

<template>
  <div class="page">
    <PageHeader title="字段映射" tag="A1"
      description="每个数据源保存带版本与签名的映射配置；导入任务按版本取用，历史可回溯。">
      <template #actions>
        <el-button :disabled="!hasPermission('a:update')" @click="validate">校验</el-button>
        <el-button :disabled="!hasPermission('a:update')" type="primary" :loading="saving" @click="save">保存</el-button>
      </template>
    </PageHeader>

    <section class="card">
      <div class="row-gap">
        <el-select v-model="source" style="width: 220px" @change="load">
          <el-option v-for="option in sourceOptions" :key="option.value" :label="option.label" :value="option.value" />
        </el-select>
        <span class="muted">当前版本：{{ version || '未配置' }}</span>
        <span class="muted">签名：{{ signature || '—' }}</span>
        <el-button :loading="loading" @click="load">重新加载</el-button>
      </div>
      <el-input v-model="configText" type="textarea" :rows="22" class="editor" placeholder="映射配置 JSON" />
    </section>
  </div>
</template>

<style scoped>
.editor {
  margin-top: 14px;
  font-family: 'SF Mono', Menlo, monospace;
}
.editor :deep(textarea) {
  font-family: 'SF Mono', Menlo, monospace;
  font-size: 12px;
  line-height: 1.6;
}
</style>