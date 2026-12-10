import { describe, expect, it, vi } from 'vitest'
import { ApiError, createApi } from '@/api/client'

function jsonResponse(payload: unknown, status = 200): Response {
  return {
    ok: status >= 200 && status < 300,
    status,
    json: async () => payload
  } as unknown as Response
}

describe('平台层 API 客户端', () => {
  it('请求健康检查接口并解析响应', async () => {
    const fetcher = vi.fn().mockResolvedValue(
      jsonResponse({
        status: 'ok',
        service: 'sjzl-platform',
        version: '0.1.0',
        checks: [{ name: 'algo', status: 'up', detail: '' }]
      })
    )
    const api = createApi('', fetcher as unknown as typeof fetch)

    const result = await api.health()

    expect(result.status).toBe('ok')
    expect(result.checks[0].name).toBe('algo')
    expect(fetcher).toHaveBeenCalledWith('/api/v1/health', expect.objectContaining({ headers: expect.any(Object) }))
  })

  it('导入任务列表带 source_sys 过滤参数', async () => {
    const fetcher = vi.fn().mockResolvedValue(jsonResponse([]))
    const api = createApi('', fetcher as unknown as typeof fetch)

    await api.listJobs('customs_declaration', 5)

    const url = fetcher.mock.calls[0][0] as string
    expect(url).toBe('/api/v1/ingest/jobs?limit=5&source_sys=customs_declaration')
  })

  it('非 2xx 响应抛出带状态码的 ApiError', async () => {
    const fetcher = vi.fn().mockResolvedValue(jsonResponse({ message: '算法层暂不可用' }, 503))
    const api = createApi('', fetcher as unknown as typeof fetch)

    await expect(api.health()).rejects.toBeInstanceOf(ApiError)
    await expect(api.health()).rejects.toThrow('算法层暂不可用')
  })

  it('触发导入任务使用 POST 与 JSON 请求体', async () => {
    const fetcher = vi.fn().mockResolvedValue(
      jsonResponse({ id: 1, job_ref: 'ingest-1', source_sys: 'customs_declaration', mode: 'full', status: 'SUCCEEDED' }, 201)
    )
    const api = createApi('', fetcher as unknown as typeof fetch)

    await api.runJob({ source_sys: 'customs_declaration', content: 'a\n1\n' })

    const [url, init] = fetcher.mock.calls[0] as [string, RequestInit]
    expect(url).toBe('/api/v1/ingest/jobs')
    expect(init.method).toBe('POST')
    expect(JSON.parse(String(init.body))).toMatchObject({ source_sys: 'customs_declaration' })
  })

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