import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'

const mocks = vi.hoisted(() => ({
  listBatches: vi.fn()
}))

vi.mock('@/api/client', () => ({
  ApiError: class ApiError extends Error {},
  createApi: () => ({
    listBatches: mocks.listBatches,
    listSamples: vi.fn(),
    getSampleModule: vi.fn(),
    runSampleStep: vi.fn()
  })
}))

vi.mock('vue-router', () => ({
  useRouter: () => ({ push: vi.fn() })
}))

vi.mock('@/auth/session', () => ({
  hasPermission: () => true
}))

import PprlView from '@/views/b/PprlView.vue'
import SampleGuide from '@/components/SampleGuide.vue'
import CrudDialog from '@/components/CrudDialog.vue'
import ElementPlus from 'element-plus'

const globalMount = { global: { plugins: [ElementPlus] } }

const sampleInput = {
  name: '2026-W50 样例批次：pprl-demo',
  block_keys: 'name_prefix,region_code,industry_code',
  bf_qgram: 3,
  bf_hash_count: 4096,
  epsilon: 1.5
}

describe('PPRL 批次样例填入', () => {
  beforeEach(() => {
    mocks.listBatches.mockReset()
    mocks.listBatches.mockResolvedValue([])
  })

  it('填入样例后打开新建批次对话框，样例值仍然保留', async () => {
    const wrapper = mount(PprlView, globalMount)
    await flushPromises()

    wrapper.findComponent(SampleGuide).vm.$emit('fill', sampleInput)
    await flushPromises()

    const createButton = wrapper.findAll("button").find((button) => button.text().includes('新建批次'))
    expect(createButton).toBeTruthy()
    await createButton!.trigger('click')
    await flushPromises()

    const form = wrapper.findComponent(CrudDialog).props('form') as Record<string, unknown>
    expect(form.name).toBe(sampleInput.name)
    expect(form.block_keys).toBe(sampleInput.block_keys)
    expect(form.bf_qgram).toBe(3)
    expect(form.bf_hash_count).toBe(4096)
    expect(form.epsilon).toBe(1.5)
  })

  it('未填入样例时新建对话框使用默认值', async () => {
    const wrapper = mount(PprlView, globalMount)
    await flushPromises()

    const createButton = wrapper.findAll("button").find((button) => button.text().includes('新建批次'))
    await createButton!.trigger('click')
    await flushPromises()

    const form = wrapper.findComponent(CrudDialog).props('form') as Record<string, unknown>
    expect(form.name).toBe('')
    expect(form.bf_hash_count).toBe(4096)
  })
})