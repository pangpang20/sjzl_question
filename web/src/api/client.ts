/**
 * 平台层 API 客户端。
 *
 * 只暴露 REST 接口，便于测试时注入假 fetch；错误统一转成 ApiError 便于页面提示。
 */
import type { HealthResponse, IngestJob, IngestRunRequest } from '@/types'

export class ApiError extends Error {
  readonly status: number

  constructor(status: number, message: string) {
    super(message)
    this.name = 'ApiError'
    this.status = status
  }
}

type FetchLike = typeof fetch

export function createApi(baseUrl = '', fetcher: FetchLike = fetch) {
  async function request<T>(path: string, init?: RequestInit): Promise<T> {
    const response = await fetcher(`${baseUrl}${path}`, {
      headers: { 'Content-Type': 'application/json', ...(init?.headers ?? {}) },
      ...init
    })
    if (!response.ok) {
      let message = `请求失败(${response.status})`
      try {
        const payload = (await response.json()) as { message?: string }
        if (payload?.message) message = payload.message
      } catch {
        /* 响应不是 JSON 时保留默认提示 */
      }
      throw new ApiError(response.status, message)
    }
    if (response.status === 204) return undefined as T
    return (await response.json()) as T
  }

  return {
    health: () => request<HealthResponse>('/api/v1/health'),
    listJobs: (sourceSys?: string, limit = 20) => {
      const query = new URLSearchParams({ limit: String(limit) })
      if (sourceSys) query.set('source_sys', sourceSys)
      return request<IngestJob[]>(`/api/v1/ingest/jobs?${query.toString()}`)
    },
    getJob: (id: number) => request<IngestJob>(`/api/v1/ingest/jobs/${id}`),
    runJob: (payload: IngestRunRequest) =>
      request<IngestJob>('/api/v1/ingest/jobs', { method: 'POST', body: JSON.stringify(payload) }),
    retryJob: (id: number) =>
      request<IngestJob>(`/api/v1/ingest/jobs/${id}/retry`, { method: 'POST' })
  }
}

export type PlatformApi = ReturnType<typeof createApi>