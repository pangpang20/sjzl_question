import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import ElementPlus from 'element-plus'

const mocks = vi.hoisted(() => ({
  reportSummary: vi.fn(),
  reportDetail: vi.fn(),
  reportExport: vi.fn()
}))

vi.mock('@/api/client', () => ({
  ApiError: class ApiError extends Error {
    status = 400
    code = ''
  },
  createApi: () => ({
    reportSummary: mocks.reportSummary,
    reportDetail: mocks.reportDetail,
    reportExport: mocks.reportExport
  })
}))

import ReportView from '@/views/ReportView.vue'

const globalMount = { global: { plugins: [ElementPlus] } }

const summary = {
  generated_at: '2026-12-25T10:00:00',
  range: { preset: 'last30d', start: '2026-11-26', end: '2026-12-25' },
  metrics: {
    record_count: 9,
    completed_count: 4,
    in_progress_count: 3,
    abnormal_count: 2,
    completion_rate: 44.4,
    period_over_period: null
  },
  trend: [
    { bucket: '2026-12-23', record_count: 2, completed_count: 1, abnormal_count: 0 },
    { bucket: '2026-12-24', record_count: 3, completed_count: 2, abnormal_count: 1 }
  ]
}

const detail = {
  total: 45,
  page: 1,
  page_size: 20,
  rows: [
    {
      module: 'suspect',
      status: '待核查',
      owner: 'customs01',
      record_count: 3,
      completed_count: 0,
      in_progress_count: 3,
      abnormal_count: 0,
      completion_rate: 0,
      period_over_period: null,
      updated_at: '2026-12-24T12:00:00'
    },
    {
      module: 'release',
      status: '已发布',
      owner: '未指定',
      record_count: 2,
      completed_count: 2,
      in_progress_count: 0,
      abnormal_count: 0,
      completion_rate: 100,
      period_over_period: 50,
      updated_at: '2026-12-21T12:00:00'
    }
  ]
}

describe('数据报表页面', () => {
  beforeEach(() => {
    mocks.reportSummary.mockReset()
    mocks.reportDetail.mockReset()
    mocks.reportExport.mockReset()
    mocks.reportSummary.mockResolvedValue(summary)
    mocks.reportDetail.mockResolvedValue(detail)
    mocks.reportExport.mockResolvedValue(new Blob(['业务模块'], { type: 'text/csv' }))
  })

  it('加载后渲染指标卡片与明细表格', async () => {
    const wrapper = mount(ReportView, globalMount)
    await flushPromises()

    expect(mocks.reportSummary).toHaveBeenCalledWith({ preset: 'last30d' })
    expect(mocks.reportDetail).toHaveBeenCalledWith(expect.objectContaining({
      preset: 'last30d', page: 1, sort_by: 'record_count', sort_dir: 'desc'
    }))
    expect(wrapper.get('[data-test="metric-record_count"]').text()).toBe('9')
    expect(wrapper.get('[data-test="metric-completed_count"]').text()).toBe('4')
    expect(wrapper.get('[data-test="metric-abnormal_count"]').text()).toBe('2')
    expect(wrapper.get('[data-test="metric-completion_rate"]').text()).toBe('44.4%')
    expect(wrapper.text()).toContain('环比 —')

    const rows = wrapper.findAll('[data-test="detail-row"]')
    expect(rows).toHaveLength(2)
    expect(rows[0].text()).toContain('嫌疑清单')
    expect(rows[0].text()).toContain('待核查')
    expect(rows[0].text()).toContain('customs01')
    expect(rows[1].text()).toContain('最小化发布')
    expect(rows[1].text()).toContain('+50.0%')
    expect(rows[1].text()).toContain('100.0%')
  })

  it('加载期间展示 loading 状态', async () => {
    let resolveSummary: (value: typeof summary) => void = () => {}
    mocks.reportSummary.mockReturnValue(new Promise((resolve) => { resolveSummary = resolve }))
    const wrapper = mount(ReportView, globalMount)
    await flushPromises()

    expect(wrapper.find('[data-test="loading"]').exists()).toBe(true)

    resolveSummary(summary)
    await flushPromises()
    expect(wrapper.find('[data-test="loading"]').exists()).toBe(false)
  })

  it('筛选条件变化后按当前筛选重新查询', async () => {
    const wrapper = mount(ReportView, globalMount)
    await flushPromises()
    mocks.reportSummary.mockClear()
    mocks.reportDetail.mockClear()

    await wrapper.get('[data-test="preset"]').setValue('last7d')
    await flushPromises()
    await wrapper.get('[data-test="module"]').setValue('suspect')
    await flushPromises()
    await wrapper.get('[data-test="status"]').setValue('completed')
    await flushPromises()
    await wrapper.get('[data-test="owner"]').setValue('customs01')
    await wrapper.get('[data-test="apply"]').trigger('click')
    await flushPromises()

    const expected = { preset: 'last7d', module: 'suspect', status: 'completed', owner: 'customs01' }
    expect(mocks.reportSummary).toHaveBeenLastCalledWith(expected)
    expect(mocks.reportDetail).toHaveBeenLastCalledWith(expect.objectContaining({
      ...expected, page: 1, page_size: 20
    }))
  })

  it('自定义时间范围校验并透传 start/end', async () => {
    const wrapper = mount(ReportView, globalMount)
    await flushPromises()

    await wrapper.get('[data-test="preset"]').setValue('custom')
    await flushPromises()
    expect(wrapper.find('[data-test="error"]').exists()).toBe(true)
    expect(wrapper.get('[data-test="error"]').text()).toContain('自定义时间范围')

    mocks.reportSummary.mockClear()
    await wrapper.get('[data-test="start"]').setValue('2026-12-01')
    await flushPromises()
    await wrapper.get('[data-test="end"]').setValue('2026-12-15')
    await flushPromises()

    expect(mocks.reportSummary).toHaveBeenLastCalledWith({ preset: 'custom', start: '2026-12-01', end: '2026-12-15' })
  })

  it('点击表头切换排序字段与方向', async () => {
    const wrapper = mount(ReportView, globalMount)
    await flushPromises()

    await wrapper.get('[data-test="sort-updated_at"]').trigger('click')
    await flushPromises()
    expect(mocks.reportDetail).toHaveBeenLastCalledWith(expect.objectContaining({
      sort_by: 'updated_at', sort_dir: 'desc', page: 1
    }))

    await wrapper.get('[data-test="sort-updated_at"]').trigger('click')
    await flushPromises()
    expect(mocks.reportDetail).toHaveBeenLastCalledWith(expect.objectContaining({
      sort_by: 'updated_at', sort_dir: 'asc'
    }))
  })

  it('分页按总数组数计算并翻页查询', async () => {
    const wrapper = mount(ReportView, globalMount)
    await flushPromises()

    expect(wrapper.get('[data-test="page-info"]').text()).toContain('1 / 3')
    expect(wrapper.get('[data-test="prev-page"]').attributes('disabled')).toBeDefined()

    await wrapper.get('[data-test="next-page"]').trigger('click')
    await flushPromises()

    expect(mocks.reportDetail).toHaveBeenLastCalledWith(expect.objectContaining({ page: 2 }))
    expect(wrapper.get('[data-test="page-info"]').text()).toContain('2 / 3')
  })

  it('接口失败展示错误提示并可重试', async () => {
    mocks.reportSummary.mockRejectedValueOnce(new Error('network down'))
    mocks.reportDetail.mockRejectedValueOnce(new Error('network down'))
    const wrapper = mount(ReportView, globalMount)
    await flushPromises()

    expect(wrapper.get('[data-test="error"]').text()).toContain('加载报表数据失败')

    await wrapper.get('[data-test="retry"]').trigger('click')
    await flushPromises()

    expect(wrapper.find('[data-test="error"]').exists()).toBe(false)
    expect(wrapper.get('[data-test="metric-record_count"]').text()).toBe('9')
  })

  it('无数据时展示空态提示', async () => {
    mocks.reportDetail.mockResolvedValue({ total: 0, page: 1, page_size: 20, rows: [] })
    const wrapper = mount(ReportView, globalMount)
    await flushPromises()

    expect(wrapper.find('[data-test="detail-table"]').exists()).toBe(false)
    expect(wrapper.get('[data-test="empty"]').text()).toContain('暂无数据')
  })

  it('导出参数等于当前筛选', async () => {
    const wrapper = mount(ReportView, globalMount)
    await flushPromises()

    await wrapper.get('[data-test="module"]').setValue('suspect')
    await flushPromises()
    await wrapper.get('[data-test="status"]').setValue('abnormal')
    await flushPromises()
    await wrapper.get('[data-test="owner"]').setValue('customs01')
    mocks.reportExport.mockClear()

    await wrapper.get('[data-test="export"]').trigger('click')
    await flushPromises()

    expect(mocks.reportExport).toHaveBeenCalledWith({
      preset: 'last30d', module: 'suspect', status: 'abnormal', owner: 'customs01',
      sort_by: 'record_count', sort_dir: 'desc'
    })
  })

  it('趋势图可在折线与柱状之间切换', async () => {
    const wrapper = mount(ReportView, globalMount)
    await flushPromises()

    expect(wrapper.find('[data-test="trend-chart"]').exists()).toBe(true)
    await wrapper.get('[data-test="chart-bar"]').trigger('click')
    await flushPromises()
    expect(wrapper.get('[data-test="chart-bar"]').classes()).toContain('el-button--primary')
    await wrapper.get('[data-test="chart-line"]').trigger('click')
    await flushPromises()
    expect(wrapper.get('[data-test="chart-line"]').classes()).toContain('el-button--primary')
  })
})