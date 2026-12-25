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

  it('报表概览接口透传筛选参数', async () => {
    const fetcher = vi.fn().mockResolvedValue(
      jsonResponse({ generated_at: '2026-12-25T10:00:00', range: {}, metrics: {}, trend: [] })
    )
    const api = createApi('', fetcher as unknown as typeof fetch)

    await api.reportSummary({ preset: 'last7d', module: 'suspect', status: 'completed', owner: 'customs01' })

    const url = fetcher.mock.calls[0][0] as string
    expect(url).toBe('/api/v1/reports/summary?preset=last7d&module=suspect&status=completed&owner=customs01')
  })

  it('报表明细接口透传分页与排序参数', async () => {
    const fetcher = vi.fn().mockResolvedValue(jsonResponse({ total: 0, page: 1, page_size: 20, rows: [] }))
    const api = createApi('', fetcher as unknown as typeof fetch)

    await api.reportDetail({ preset: 'last30d', page: 2, page_size: 50, sort_by: 'updated_at', sort_dir: 'asc' })

    const url = fetcher.mock.calls[0][0] as string
    expect(url).toBe('/api/v1/reports/detail?preset=last30d&page=2&page_size=50&sort_by=updated_at&sort_dir=asc')
  })

  it('报表导出请求带 Bearer 凭据并返回 Blob', async () => {
    const blob = new Blob(['业务模块'], { type: 'text/csv' })
    const fetcher = vi.fn().mockResolvedValue({ ok: true, status: 200, blob: async () => blob } as unknown as Response)
    const api = createApi('', fetcher as unknown as typeof fetch, () => 'tk-test')

    const result = await api.reportExport({ preset: 'last30d', module: 'release' })

    expect(result).toBe(blob)
    const [url, init] = fetcher.mock.calls[0] as [string, RequestInit]
    expect(url).toBe('/api/v1/reports/export?preset=last30d&module=release')
    expect((init.headers as Record<string, string>).Authorization).toBe('Bearer tk-test')
  })

  it('报表导出失败抛出 ApiError', async () => {
    const fetcher = vi.fn().mockResolvedValue(
      jsonResponse({ error: 'FORBIDDEN', message: '无权限访问资源 report:read' }, 403)
    )
    const api = createApi('', fetcher as unknown as typeof fetch)

    await expect(api.reportExport({ preset: 'last30d' })).rejects.toBeInstanceOf(ApiError)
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
})