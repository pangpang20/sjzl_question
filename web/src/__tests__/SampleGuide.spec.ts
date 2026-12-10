import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'

const mocks = vi.hoisted(() => ({
  listSamples: vi.fn(),
  getSampleModule: vi.fn(),
  runSampleStep: vi.fn()
}))

vi.mock('@/api/client', () => ({
  ApiError: class ApiError extends Error {},
  createApi: () => ({
    listSamples: mocks.listSamples,
    getSampleModule: mocks.getSampleModule,
    runSampleStep: mocks.runSampleStep
  })
}))

import SampleGuide from '@/components/SampleGuide.vue'

const moduleDetail = {
  module: 'a',
  title: 'A 数据接入',
  description: '样例链路第 1 站：用固定报关批次跑通导入 → 质检 → 分级脱敏口径。',
  permission: 'a:read',
  prerequisite: '链路起点：无前置样例',
  chain_hint: 'A 的质检结论与分级口径决定 B 的分块键选择',
  steps: [
    {
      module: 'a',
      index: 1,
      key: 'quality-report',
      title: '查看样例批次质检结论',
      instruction: '读取海关报关样例批次的质量报告，并写入链路上下文。',
      input: { source_sys: 'customs_declaration', batch_ref: 'ingest-2026-0412' },
      expected: { source_sys: 'customs_declaration', batch_ref: 'ingest-2026-0412', status: '通过' }
    },
    {
      module: 'a',
      index: 2,
      key: 'classification',
      title: '查看字段分级与脱敏口径',
      instruction: '分级 > 1 的字段不进入分块键。',
      input: { fields: ['uscc', 'phone'] },
      expected: { fields_count: 4, masked_fields: ['uscc', 'phone'] }
    }
  ]
}

const stepRun = {
  chain_id: 'chain-1',
  module: 'a',
  index: 1,
  step: 'quality-report',
  title: '查看样例批次质检结论',
  input: { source_sys: 'customs_declaration' },
  expected: { batch_ref: 'ingest-2026-0412', status: '通过' },
  actual: { batch_ref: 'ingest-2026-0412', status: '通过', total_rows: 12800, report_id: 501 },
  matched: true,
  chain: { ingest_batch_ref: 'ingest-2026-0412' },
  next_step: 'classification',
  next_module: 'a',
  executed_at: '2026-12-10T21:30:00'
}

const modules = ['a', 'b', 'c', 'd', 'e'].map((module) => ({
  module,
  title: `${module.toUpperCase()} 样例`,
  description: `${module} 样例链路`,
  permission: `${module}:read`,
  steps: 2,
  prerequisite: ''
}))

describe('样例使用引导', () => {
  beforeEach(() => {
    mocks.listSamples.mockReset()
    mocks.getSampleModule.mockReset()
    mocks.runSampleStep.mockReset()
    sessionStorage.clear()
    mocks.listSamples.mockResolvedValue(modules)
    mocks.getSampleModule.mockResolvedValue(moduleDetail)
    mocks.runSampleStep.mockResolvedValue(stepRun)
  })

  it('默认收起，点击入口后加载模块步骤、示例输入与预期输出', async () => {
    const wrapper = mount(SampleGuide, { props: { module: 'a' } })
    await flushPromises()

    expect(wrapper.find('[data-test="sample-panel"]').exists()).toBe(false)
    expect(mocks.getSampleModule).not.toHaveBeenCalled()

    await wrapper.get('[data-test="sample-toggle"]').trigger('click')
    await flushPromises()

    expect(mocks.getSampleModule).toHaveBeenCalledWith('a')
    const panel = wrapper.get('[data-test="sample-panel"]')
    expect(panel.text()).toContain('A 数据接入')
    expect(panel.text()).toContain('查看样例批次质检结论')
    expect(wrapper.get('[data-test="sample-input"]').text()).toContain('ingest-2026-0412')
    expect(wrapper.get('[data-test="sample-expected"]').text()).toContain('通过')
  })

  it('一键填入把示例输入交给宿主视图', async () => {
    const wrapper = mount(SampleGuide, { props: { module: 'a' } })
    await wrapper.get('[data-test="sample-toggle"]').trigger('click')
    await flushPromises()

    await wrapper.get('[data-test="sample-fill"]').trigger('click')

    const filled = wrapper.emitted('fill')
    expect(filled).toBeTruthy()
    expect(filled?.[0]?.[0]).toMatchObject({ batch_ref: 'ingest-2026-0412' })
  })

  it('运行本步调用后端接口并渲染真实结果（actual）', async () => {
    const wrapper = mount(SampleGuide, { props: { module: 'a' } })
    await wrapper.get('[data-test="sample-toggle"]').trigger('click')
    await flushPromises()

    await wrapper.get('[data-test="sample-run"]').trigger('click')
    await flushPromises()

    expect(mocks.runSampleStep).toHaveBeenCalledWith('a', 'quality-report', expect.any(String))
    const actual = wrapper.get('[data-test="sample-actual"]')
    expect(actual.text()).toContain('12800')
    expect(actual.text()).toContain('501')
    expect(actual.text()).toContain('与预期一致')
  })

  it('下一步按后端返回推进到下一模块步骤', async () => {
    const wrapper = mount(SampleGuide, { props: { module: 'a' } })
    await wrapper.get('[data-test="sample-toggle"]').trigger('click')
    await flushPromises()
    await wrapper.get('[data-test="sample-run"]').trigger('click')
    await flushPromises()

    await wrapper.get('[data-test="sample-next"]').trigger('click')
    await flushPromises()

    const panel = wrapper.get('[data-test="sample-panel"]')
    expect(panel.text()).toContain('查看字段分级与脱敏口径')
    expect(wrapper.find('[data-test="sample-actual"]').exists()).toBe(false)
  })

  it('接口失败时给出可读提示，不渲染假结果', async () => {
    mocks.runSampleStep.mockRejectedValue(new Error('算法层暂不可用'))
    const wrapper = mount(SampleGuide, { props: { module: 'a' } })
    await wrapper.get('[data-test="sample-toggle"]').trigger('click')
    await flushPromises()

    await wrapper.get('[data-test="sample-run"]').trigger('click')
    await flushPromises()

    expect(wrapper.get('[data-test="sample-error"]').text()).toContain('算法层暂不可用')
    expect(wrapper.find('[data-test="sample-actual"]').exists()).toBe(false)
  })

  it('展示 A→E 链路导航（来自模块清单接口）', async () => {
    const wrapper = mount(SampleGuide, { props: { module: 'a' } })
    await wrapper.get('[data-test="sample-toggle"]').trigger('click')
    await flushPromises()

    const chain = wrapper.get('[data-test="sample-chain"]')
    expect(chain.text()).toContain('A')
    expect(chain.text()).toContain('E')
    expect(wrapper.findAll('[data-test="sample-chain-step"]')).toHaveLength(5)
  })
})