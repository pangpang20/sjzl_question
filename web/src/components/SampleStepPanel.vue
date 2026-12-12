<script setup lang="ts">
import { computed } from 'vue'
import { formatSampleValue } from '@/samples/format'
import type { SampleStep, SampleStepRun } from '@/types'

const props = defineProps<{
  step: SampleStep
  run: SampleStepRun | null
  running: boolean
}>()

const emit = defineEmits<{
  (event: 'run'): void
  (event: 'fill', input: Record<string, unknown>): void
}>()

const inputEntries = computed(() => Object.entries(props.step.input ?? {}))
const expectedEntries = computed(() => Object.entries(props.step.expected ?? {}))
const actualEntries = computed(() => Object.entries(props.run?.actual ?? {}))
</script>

<template>
  <section class="sample-step" data-test="sample-step-panel">
    <header class="sample-step__head">
      <h4>{{ step.index }}. {{ step.title }}</h4>
      <span class="muted mono">{{ step.key }}</span>
    </header>
    <p class="sample-step__desc">{{ step.instruction }}</p>

    <div class="sample-grid">
      <div class="sample-block" data-test="sample-input">
        <h5>示例输入（可一键填入）</h5>
        <dl>
          <template v-for="[key, value] in inputEntries" :key="key">
            <dt>{{ key }}</dt>
            <dd class="mono">{{ formatSampleValue(value) }}</dd>
          </template>
        </dl>
        <button type="button" class="sample-btn" data-test="sample-fill" @click="emit('fill', step.input)">
          一键填入
        </button>
      </div>

      <div class="sample-block" data-test="sample-expected">
        <h5>预期输出（后端快照）</h5>
        <dl>
          <template v-for="[key, value] in expectedEntries" :key="key">
            <dt>{{ key }}</dt>
            <dd class="mono">{{ formatSampleValue(value) }}</dd>
          </template>
        </dl>
      </div>

      <div v-if="run" class="sample-block sample-block--actual" data-test="sample-actual">
        <h5>实际输出（后端真实返回）</h5>
        <p class="sample-badge" :class="run.matched ? 'sample-badge--ok' : 'sample-badge--diff'">
          {{ run.matched ? '与预期一致' : '与预期有差异（受当前登录主体的数据范围影响）' }}
        </p>
        <dl>
          <template v-for="[key, value] in actualEntries" :key="key">
            <dt>{{ key }}</dt>
            <dd class="mono">{{ formatSampleValue(value) }}</dd>
          </template>
        </dl>
        <p class="muted mono">chain_id={{ run.chain_id }} · {{ run.executed_at }}</p>
      </div>
    </div>

    <button type="button" class="sample-btn sample-btn--primary" data-test="sample-run"
      :disabled="running" @click="emit('run')">
      {{ running ? '执行中…' : '运行本步' }}
    </button>
  </section>
</template>

<style scoped>
.sample-step {
  border: 1px dashed #d3dce8;
  border-radius: 8px;
  padding: 12px 14px;
  background: #fbfcfe;
}

.sample-step__head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 10px;
}

.sample-step__head h4 {
  margin: 0;
  font-size: 14px;
}

.sample-step__desc {
  margin: 6px 0 10px;
  color: #4a5a6a;
  line-height: 1.6;
}

.sample-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(240px, 1fr));
  gap: 12px;
  margin-bottom: 10px;
}

.sample-block {
  background: #fff;
  border: 1px solid #e8ecf1;
  border-radius: 8px;
  padding: 10px 12px;
}

.sample-block h5 {
  margin: 0 0 8px;
  font-size: 12px;
  color: #7a8899;
  font-weight: 600;
}

.sample-block dl {
  margin: 0;
  display: grid;
  grid-template-columns: minmax(72px, auto) 1fr;
  gap: 4px 10px;
}

.sample-block dt {
  color: #7a8899;
  font-size: 12px;
}

.sample-block dd {
  margin: 0;
  word-break: break-all;
  color: #1f2d3d;
}

.sample-block--actual {
  border-color: #cfe3cf;
  background: #f7fcf7;
}

.sample-badge {
  margin: 0 0 8px;
  font-size: 12px;
  padding: 2px 8px;
  border-radius: 10px;
  display: inline-block;
}

.sample-badge--ok {
  color: #2f7c31;
  background: #e6f5e6;
}

.sample-badge--diff {
  color: #9a6b11;
  background: #fdf4e0;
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

.sample-btn--primary {
  border-color: #1f6feb;
  background: #1f6feb;
  color: #fff;
}
</style>