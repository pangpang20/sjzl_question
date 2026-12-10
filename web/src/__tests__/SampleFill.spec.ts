import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { ElMessage } from 'element-plus'

const mocks = vi.hoisted(() => ({
  listJobs: vi.fn(),
  listPairs: vi.fn(),
  listSuspects: vi.fn(),
  listEntities: vi.fn(),
  getProfile: vi.fn()
}))

vi.mock('@/api/client', () => ({
  ApiError: class ApiError extends Error {},
  createApi: () => ({
    ...mocks,
    listSamples: vi.fn(),
    getSampleModule: vi.fn(),
    runSampleStep: vi.fn()
  })
}))

vi.mock('vue-router', () => ({
  useRouter: () => ({ push: vi.fn(), replace: vi.fn() }),
  useRoute: () => ({ query: {} })
}))

vi.mock('@/auth/session', () => ({
  hasPermission: () => true,
  isMasked: () => false
}))

import ElementPlus from 'element-plus'
import IngestView from '@/views/a/IngestView.vue'
import CandidatePairsView from '@/views/c/CandidatePairsView.vue'
import SuspectsView from '@/views/d/SuspectsView.vue'
import ProfileView from '@/views/e/ProfileView.vue'
import SampleGuide from '@/components/SampleGuide.vue'

const globalMount = { global: { plugins: [ElementPlus] } }

function profilePayload(id: number) {
  return {
    entity: {
      id,
      name: `企业${id}`,
      uscc: '91330200MA2AB1CD3X',
      legal_rep: '张*',
      phone: '138****0000',
      address: '深圳********',
      jurisdiction: '深圳',
      industry: '贸易',
      classification: 2,
      status: '存续',
      created_at: '2026-01-01T00:00:00'
    },
    suspects: [],
    price_anomalies: [],
    three_flows: [],
    risk: { score: 60, level: '中', factors: [] },
    graph: { nodes: [], edges: [] },
    timeline: []
  }
}

async function fill(component: unknown, input: Record<string, unknown>) {
  const wrapper = mount(component as never, globalMount)
  await flushPromises()
  mocks.getProfile.mockClear()
  wrapper.findComponent(SampleGuide).vm.$emit('fill', input)
  await flushPromises()
  wrapper.unmount()
  return wrapper
}

describe('样例一键填入：无字段映射时不得提示已填入', () => {
  beforeEach(() => {
    vi.restoreAllMocks()
    mocks.listJobs.mockReset().mockResolvedValue([])
    mocks.listPairs.mockReset().mockResolvedValue([])
    mocks.listSuspects.mockReset().mockResolvedValue([])
    mocks.listEntities.mockReset().mockResolvedValue([
      { id: 8, name: '深圳湾创联供应链有限公司', jurisdiction: '深圳' },
      { id: 12, name: '深圳金鹏报关服务有限公司', jurisdiction: '深圳' }
    ])
    mocks.getProfile.mockReset().mockResolvedValue(profilePayload(8))
  })

  it('A 分级步骤（fields）无表单字段映射时给出说明而非已填入', async () => {
    const success = vi.spyOn(ElMessage, 'success')
    const info = vi.spyOn(ElMessage, 'info')
    await fill(IngestView, { fields: ['uscc', 'address', 'declared_amount', 'phone'] })
    expect(info).toHaveBeenCalled()
    expect(success).not.toHaveBeenCalled()
  })

  it('A 质检步骤（source_sys）仍正常回填并提示已填入', async () => {
    const success = vi.spyOn(ElMessage, 'success')
    await fill(IngestView, { source_sys: 'customs_declaration' })
    expect(success).toHaveBeenCalled()
  })

  it('C 弱监督步骤（enabled_only）无筛选映射时给出说明', async () => {
    const success = vi.spyOn(ElMessage, 'success')
    const info = vi.spyOn(ElMessage, 'info')
    await fill(CandidatePairsView, { enabled_only: false })
    expect(info).toHaveBeenCalled()
    expect(success).not.toHaveBeenCalled()
  })

  it('D 价格异常步骤（severity）无筛选映射时给出说明', async () => {
    const success = vi.spyOn(ElMessage, 'success')
    const info = vi.spyOn(ElMessage, 'info')
    await fill(SuspectsView, { severity: '中' })
    expect(info).toHaveBeenCalled()
    expect(success).not.toHaveBeenCalled()
  })

  it('D 嫌疑步骤（risk_min）仍正常回填并提示已填入', async () => {
    const success = vi.spyOn(ElMessage, 'success')
    await fill(SuspectsView, { risk_min: 60 })
    expect(success).toHaveBeenCalled()
  })
})

describe('E 样例填入按当前主体可见实体选中', () => {
  beforeEach(() => {
    vi.restoreAllMocks()
    mocks.listEntities.mockReset().mockResolvedValue([
      { id: 8, name: '深圳湾创联供应链有限公司', jurisdiction: '深圳' },
      { id: 12, name: '深圳金鹏报关服务有限公司', jurisdiction: '深圳' }
    ])
    mocks.getProfile.mockReset().mockResolvedValue(profilePayload(8))
  })

  it('样例实体不可见时回退到首个可见实体，不再请求受限实体', async () => {
    const info = vi.spyOn(ElMessage, 'info')
    await fill(ProfileView, { entity_id: 5 })
    expect(mocks.getProfile).toHaveBeenCalledWith(8)
    expect(mocks.getProfile).not.toHaveBeenCalledWith(5)
    expect(info).toHaveBeenCalled()
  })

  it('可见实体直接选中', async () => {
    const success = vi.spyOn(ElMessage, 'success')
    await fill(ProfileView, { entity_id: 12 })
    expect(mocks.getProfile).toHaveBeenCalledWith(12)
    expect(success).toHaveBeenCalled()
  })

  it('画像接口 403 时回退到首个可见实体', async () => {
    mocks.getProfile.mockImplementation((id: number) =>
      id === 12 ? Promise.reject(new Error('FORBIDDEN')) : Promise.resolve(profilePayload(8))
    )
    await fill(ProfileView, { entity_id: 12 })
    expect(mocks.getProfile).toHaveBeenNthCalledWith(1, 12)
    expect(mocks.getProfile).toHaveBeenNthCalledWith(2, 8)
  })
})