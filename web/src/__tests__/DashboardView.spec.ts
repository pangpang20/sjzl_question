import { describe, expect, it, vi } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'

const mocks = vi.hoisted(() => ({
  health: vi.fn(),
  listJobs: vi.fn()
}))

vi.mock('@/api/client', () => ({
  ApiError: class ApiError extends Error {},
  createApi: () => ({
    health: mocks.health,
    listJobs: mocks.listJobs,
    getJob: vi.fn(),
    runJob: vi.fn(),
    retryJob: vi.fn()
  })
}))

import DashboardView from '@/views/DashboardView.vue'

describe('工作台首页', () => {
  it('渲染平台/算法健康状态与导入任务行', async () => {
    mocks.health.mockResolvedValue({
      status: 'ok',
      service: 'sjzl-platform',
      version: '0.1.0',
      checks: [
        { name: 'platform', status: 'up', detail: 'version=0.1.0' },
        { name: 'algo', status: 'up', detail: 'status=ok' }
      ]
    })
    mocks.listJobs.mockResolvedValue([
      {
        id: 1,
        job_ref: 'ingest-1',
        source_sys: 'customs_declaration',
        mode: 'full',
        status: 'PARTIAL',
        total_rows: 3,
        accepted_rows: 2,
        rejected_rows: 1,
        block_reason: null
      }
    ])

    const wrapper = mount(DashboardView)
    await flushPromises()

    expect(wrapper.get('[data-test="health-panel"]').text()).toContain('系统就绪')
    expect(wrapper.text()).toContain('platform：正常')
    expect(wrapper.text()).toContain('algo：正常')
    const table = wrapper.get('[data-test="job-table"]')
    expect(table.text()).toContain('ingest-1')
    expect(table.text()).toContain('出口报关')
    expect(table.text()).toContain('部分失败')
  })

  it('接口失败时展示错误提示而不是崩溃', async () => {
    mocks.health.mockRejectedValue(new Error('network down'))
    mocks.listJobs.mockRejectedValue(new Error('network down'))

    const wrapper = mount(DashboardView)
    await flushPromises()

    expect(wrapper.get('[data-test="error"]').text()).toContain('无法连接平台层服务')
  })

  it('无任务时展示空状态提示', async () => {
    mocks.health.mockResolvedValue({
      status: 'degraded',
      service: 'sjzl-platform',
      version: '0.1.0',
      checks: [{ name: 'algo', status: 'down', detail: 'connection refused' }]
    })
    mocks.listJobs.mockResolvedValue([])

    const wrapper = mount(DashboardView)
    await flushPromises()

    expect(wrapper.text()).toContain('降级运行')
    expect(wrapper.text()).toContain('暂无导入任务')
  })
})