import { describe, expect, it, vi } from 'vitest'
import { createApi } from '@/api/client'

function jsonResponse(payload: unknown, status = 200): Response {
  return {
    ok: status >= 200 && status < 300,
    status,
    json: async () => payload
  } as unknown as Response
}

describe('样例使用接口客户端', () => {
  it('样例模块清单与模块详情走样例接口', async () => {
    const fetcher = vi.fn().mockResolvedValue(jsonResponse([]))
    const api = createApi('', fetcher as unknown as typeof fetch)

    await api.listSamples()
    await api.getSampleModule('b')

    expect(fetcher.mock.calls[0][0]).toBe('/api/v1/samples')
    expect(fetcher.mock.calls[1][0]).toBe('/api/v1/samples/b')
  })

  it('执行样例步骤使用 POST 并携带 chain_id', async () => {
    const fetcher = vi.fn().mockResolvedValue(jsonResponse({ chain_id: 'chain-1', actual: {} }))
    const api = createApi('', fetcher as unknown as typeof fetch)

    await api.runSampleStep('a', 'quality-report', 'chain-1')

    const [url, init] = fetcher.mock.calls[0] as [string, RequestInit]
    expect(url).toBe('/api/v1/samples/a/steps/quality-report/run?chain_id=chain-1')
    expect(init.method).toBe('POST')
  })
})