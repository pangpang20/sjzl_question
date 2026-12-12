<script setup lang="ts">
import { computed, ref } from 'vue'
import SampleStepPanel from '@/components/SampleStepPanel.vue'
import { createApi } from '@/api/client'
import { currentChainId, resetChainId } from '@/samples/chain'
import type { SampleModuleDetail, SampleModuleSummary, SampleStepRun } from '@/types'

const props = defineProps<{
  /** 当前视图所属模块（a/b/c/d/e） */
  module: string
  /** 链路导航：模块 → 前端路由（缺省时不提供跨模块跳转） */
  routeFor?: (module: string) => string
}>()

const emit = defineEmits<{
  (event: 'fill', input: Record<string, unknown>): void
  (event: 'navigate', target: { module: string; path: string }): void
}>()

const api = createApi()
const open = ref(false)
const loading = ref(false)
const running = ref(false)
const error = ref('')
const detail = ref<SampleModuleDetail | null>(null)
const modules = ref<SampleModuleSummary[]>([])
const currentIndex = ref(0)
const currentRun = ref<SampleStepRun | null>(null)
const chainId = ref(currentChainId())

const steps = computed(() => detail.value?.steps ?? [])
const currentStep = computed(() => steps.value[currentIndex.value] ?? null)

function errorMessage(exception: unknown, fallback: string): string {
  return exception instanceof Error && exception.message ? exception.message : fallback
}

async function toggle() {
  if (open.value) {
    open.value = false
    return
  }
  open.value = true
  if (!detail.value) await load()
}

async function load() {
  loading.value = true
  error.value = ''
  try {
    const [catalog, moduleDetail] = await Promise.all([
      api.listSamples().catch(() => [] as SampleModuleSummary[]),
      api.getSampleModule(props.module)
    ])
    modules.value = catalog
    detail.value = moduleDetail
    currentIndex.value = 0
    currentRun.value = null
  } catch (exception) {
    error.value = errorMessage(exception, '样例加载失败')
  } finally {
    loading.value = false
  }
}

function selectStep(index: number) {
  if (index === currentIndex.value) return
  currentIndex.value = index
  currentRun.value = null
  error.value = ''
}

async function run() {
  const step = currentStep.value
  if (!step || running.value) return
  running.value = true
  error.value = ''
  try {
    currentRun.value = await api.runSampleStep(props.module, step.key, chainId.value)
  } catch (exception) {
    currentRun.value = null
    error.value = errorMessage(exception, '样例执行失败')
  } finally {
    running.value = false
  }
}

function next() {
  const runResult = currentRun.value
  if (!runResult?.next_step) return
  if (runResult.next_module === props.module) {
    const index = steps.value.findIndex((step) => step.key === runResult.next_step)
    if (index >= 0) {
      currentIndex.value = index
      currentRun.value = null
      error.value = ''
    }
    return
  }
  goModule(runResult.next_module)
}

function goModule(module: string | null) {
  if (!module || !props.routeFor) return
  emit('navigate', { module, path: props.routeFor(module) })
}

function reset() {
  chainId.value = resetChainId()
  currentIndex.value = 0
  currentRun.value = null
  error.value = ''
}
</script>

<template>
  <div class="sample-guide" data-test="sample-guide">
    <button type="button" class="sample-entry" data-test="sample-toggle" @click="toggle">
      {{ open ? '收起样例使用' : '样例使用（无需自备数据）' }}
    </button>

    <section v-if="open" class="card sample-panel" data-test="sample-panel">
      <header class="sample-panel__head">
        <div>
          <h3 class="section-title">{{ detail?.title ?? '样例使用' }}</h3>
          <p class="muted">{{ detail?.description }}</p>
          <p class="muted sample-hint">
            链路：{{ detail?.prerequisite ?? '—' }} · {{ detail?.chain_hint ?? '' }}
          </p>
          <p class="muted mono">chain_id={{ chainId }}</p>
        </div>
        <div class="sample-panel__actions">
          <button type="button" class="sample-btn" data-test="sample-reset" @click="reset">重置链路</button>
        </div>
      </header>

      <div v-if="modules.length" class="sample-chain" data-test="sample-chain">
        <span class="muted">A→E 链路：</span>
        <button v-for="item in modules" :key="item.module" type="button" class="sample-chain__item"
          :class="{ 'sample-chain__item--current': item.module === module }" data-test="sample-chain-step"
          @click="goModule(item.module)">
          {{ item.module.toUpperCase() }}
        </button>
      </div>

      <p v-if="loading" class="muted">样例加载中…</p>
      <p v-if="error" class="sample-error" data-test="sample-error">{{ error }}</p>

      <template v-if="detail">
        <nav class="sample-steps">
          <button v-for="step in steps" :key="step.key" type="button" class="sample-steps__item"
            :class="{ 'sample-steps__item--active': step.index === currentStep?.index }"
            :data-test="`sample-step-${step.index}`" @click="selectStep(step.index - 1)">
            {{ step.index }}. {{ step.title }}
          </button>
        </nav>

        <SampleStepPanel v-if="currentStep" :step="currentStep" :run="currentRun" :running="running"
          @run="run" @fill="(input: Record<string, unknown>) => emit('fill', input)" />

        <div class="sample-panel__footer">
          <button type="button" class="sample-btn" data-test="sample-next"
            :disabled="!currentRun?.next_step" @click="next">
            下一步
          </button>
          <span v-if="currentRun?.next_module && currentRun.next_module !== module" class="muted">
            下一站：{{ currentRun.next_module.toUpperCase() }} 样例
          </span>
        </div>
      </template>
    </section>
  </div>
</template>

<style scoped>
.sample-guide {
  margin-bottom: 14px;
}

.sample-entry {
  border: 1px dashed #8fb4f7;
  background: #f5f9ff;
  color: #1f6feb;
  border-radius: 8px;
  padding: 6px 14px;
  font-size: 12px;
  cursor: pointer;
}

.sample-panel {
  margin-top: 10px;
}

.sample-panel__head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 10px;
}

.sample-panel__head p {
  margin: 4px 0 0;
}

.sample-hint {
  font-size: 12px;
}

.sample-chain {
  display: flex;
  align-items: center;
  gap: 6px;
  margin-bottom: 10px;
  font-size: 12px;
}

.sample-chain__item {
  border: 1px solid #d3dce8;
  background: #fff;
  border-radius: 12px;
  padding: 2px 10px;
  cursor: pointer;
  font-size: 12px;
}

.sample-chain__item--current {
  border-color: #1f6feb;
  color: #1f6feb;
  font-weight: 600;
}

.sample-steps {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin-bottom: 10px;
}

.sample-steps__item {
  border: 1px solid #e8ecf1;
  background: #fff;
  border-radius: 6px;
  padding: 4px 10px;
  font-size: 12px;
  cursor: pointer;
  color: #4a5a6a;
}

.sample-steps__item--active {
  border-color: #1f6feb;
  color: #1f6feb;
  background: #f5f9ff;
}

.sample-error {
  color: #c0392b;
  font-size: 12px;
  margin: 8px 0;
}

.sample-panel__footer {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-top: 10px;
}

.sample-btn {
  border: 1px solid #d3dce8;
  background: #fff;
  border-radius: 6px;
  padding: 4px 12px;
  font-size: 12px;
  cursor: pointer;
  color: #1f2d3d;
}

.sample-btn:disabled {
  cursor: not-allowed;
  opacity: 0.6;
}
</style>