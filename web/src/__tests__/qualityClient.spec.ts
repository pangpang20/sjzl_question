import { describe, expect, it, vi } from 'vitest'
import { createApi } from '@/api/client'

function jsonResponse(payload: unknown, status = 200): Response {
  return {
    ok: status >= 200 && status < 300,
    status,
    json: async () => payload
  } as unknown as Response
}

describe('质量报告六维度与阻断接口客户端', () => {
  it('查询单条质量报告走 GET /api/v1/a/quality-reports/{id}', async () => {
    const fetcher = vi.fn().mockResolvedValue(jsonResponse({ id: 501, dimensions: [] }))
    const api = createApi('', fetcher as unknown as typeof fetch)

    await api.getQualityReport(501)

    expect(fetcher.mock.calls[0][0]).toBe('/api/v1/a/quality-reports/501')
  })

  it('一键阻断走 POST 并携带原因', async () => {
    const fetcher = vi.fn().mockResolvedValue(jsonResponse({ id: 501, status: '阻断' }))
    const api = createApi('', fetcher as unknown as typeof fetch)

    await api.blockQualityReport(501, '空值率超阈值')

    const [url, init] = fetcher.mock.calls[0] as [string, RequestInit]
    expect(url).toBe('/api/v1/a/quality-reports/501/block')
    expect(init.method).toBe('POST')
    expect(init.body).toBe(JSON.stringify({ reason: '空值率超阈值' }))
  })

  it('解除阻断走 POST /unblock', async () => {
    const fetcher = vi.fn().mockResolvedValue(jsonResponse({ id: 501, status: '通过' }))
    const api = createApi('', fetcher as unknown as typeof fetch)

    await api.unblockQualityReport(501, '复核通过')

    const [url, init] = fetcher.mock.calls[0] as [string, RequestInit]
    expect(url).toBe('/api/v1/a/quality-reports/501/unblock')
    expect(init.method).toBe('POST')
    expect(init.body).toBe(JSON.stringify({ reason: '复核通过' }))
  })
})