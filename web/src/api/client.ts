/**
 * 平台层 API 客户端。
 *
 * 只暴露 REST 接口，便于测试时注入假 fetch；错误统一转成 ApiError 便于页面提示。
 * 会话凭据由 tokenProvider 提供（默认读 localStorage），登出/过期由页面负责清理。
 */
import type {
  AuditLog,
  CandidatePair,
  ClassificationRule,
  DetectionRun,
  EntityView,
  ErMetrics,
  HealthResponse,
  IngestJob,
  IngestRunRequest,
  LoginResponse,
  MeResponse,
  ModuleDSummary,
  PprlBatch,
  PriceAnomaly,
  ProfilePayload,
  QualityReport,
  ReleaseTask,
  ReportDetail,
  ReportQueryParams,
  ReportSummary,
  ReviewFeedback,
  SampleModuleDetail,
  SampleModuleSummary,
  SampleStepRun,
  Suspect,
  ThreeFlow,
  WeakLabel
} from '@/types'

export class ApiError extends Error {
  readonly status: number
  readonly code: string

  constructor(status: number, message: string, code = '') {
    super(message)
    this.name = 'ApiError'
    this.status = status
    this.code = code
  }
}

type FetchLike = typeof fetch

const TOKEN_KEY = 'sjzl.token'

export function readToken(): string | null {
  try {
    return localStorage.getItem(TOKEN_KEY)
  } catch {
    return null
  }
}

export function writeToken(token: string | null): void {
  try {
    if (token) localStorage.setItem(TOKEN_KEY, token)
    else localStorage.removeItem(TOKEN_KEY)
  } catch {
    /* 非浏览器环境（测试）忽略持久化 */
  }
}

function query(params: Record<string, unknown>): string {
  const search = new URLSearchParams()
  Object.entries(params).forEach(([key, value]) => {
    if (value !== undefined && value !== null && value !== '') search.set(key, String(value))
  })
  return search.toString()
}

export function createApi(baseUrl = '', fetcher: FetchLike = fetch, tokenProvider: () => string | null = readToken) {
  async function request<T>(path: string, init?: RequestInit): Promise<T> {
    const headers: Record<string, string> = {
      'Content-Type': 'application/json',
      ...((init?.headers as Record<string, string>) ?? {})
    }
    const token = tokenProvider()
    if (token) headers.Authorization = `Bearer ${token}`
    const response = await fetcher(`${baseUrl}${path}`, { ...init, headers })
    if (!response.ok) {
      let message = `请求失败(${response.status})`
      let code = ''
      try {
        const payload = (await response.json()) as { message?: string; error?: string }
        if (payload?.message) message = payload.message
        if (payload?.error) code = payload.error
      } catch {
        /* 响应不是 JSON 时保留默认提示 */
      }
      throw new ApiError(response.status, message, code)
    }
    if (response.status === 204) return undefined as T
    return (await response.json()) as T
  }

  async function download(path: string, filter: ReportQueryParams): Promise<Blob> {
    const headers: Record<string, string> = {}
    const token = tokenProvider()
    if (token) headers.Authorization = `Bearer ${token}`
    const response = await fetcher(`${baseUrl}${path}?${query({ ...filter })}`, { headers })
    if (!response.ok) {
      let message = `导出失败(${response.status})`
      let code = ''
      try {
        const payload = (await response.json()) as { message?: string; error?: string }
        if (payload?.message) message = payload.message
        if (payload?.error) code = payload.error
      } catch {
        /* 响应不是 JSON 时保留默认提示 */
      }
      throw new ApiError(response.status, message, code)
    }
    return response.blob()
  }

  const post = <T>(path: string, body?: unknown) =>
    request<T>(path, { method: 'POST', body: body === undefined ? undefined : JSON.stringify(body) })
  const put = <T>(path: string, body?: unknown) =>
    request<T>(path, { method: 'PUT', body: body === undefined ? undefined : JSON.stringify(body) })
  const del = (path: string) => request<void>(path, { method: 'DELETE' })

  return {
    // 系统与模块 A 导入/映射
    health: () => request<HealthResponse>('/api/v1/health'),
    listJobs: (sourceSys?: string, limit = 20) =>
      request<IngestJob[]>(`/api/v1/ingest/jobs?${query({ limit, source_sys: sourceSys })}`),
    getJob: (id: number) => request<IngestJob>(`/api/v1/ingest/jobs/${id}`),
    runJob: (payload: IngestRunRequest) => post<IngestJob>('/api/v1/ingest/jobs', payload),
    retryJob: (id: number) => post<IngestJob>(`/api/v1/ingest/jobs/${id}/retry`),

    getMapping: (sourceSys: string) => request<Record<string, unknown>>(`/api/v1/mappings/${sourceSys}`),
    saveMapping: (sourceSys: string, mapping: Record<string, unknown>) =>
      put<Record<string, unknown>>(`/api/v1/mappings/${sourceSys}`, mapping),
    validateMapping: (mapping: Record<string, unknown>) =>
      post<Record<string, unknown>>('/api/v1/mappings/validate', { mapping }),

    // 认证
    login: (username: string, password: string) => post<LoginResponse>('/api/v1/auth/login', { username, password }),
    logout: () => post<void>('/api/v1/auth/logout'),
    me: () => request<MeResponse>('/api/v1/auth/me'),

    // 模块 A 演示业务
    listQualityReports: (status?: string, sourceSys?: string) =>
      request<QualityReport[]>(`/api/v1/a/quality-reports?${query({ status, source_sys: sourceSys })}`),
    createQualityReport: (payload: Record<string, unknown>) => post<QualityReport>('/api/v1/a/quality-reports', payload),
    updateQualityReport: (id: number, payload: Record<string, unknown>) =>
      put<QualityReport>(`/api/v1/a/quality-reports/${id}`, payload),
    deleteQualityReport: (id: number) => del(`/api/v1/a/quality-reports/${id}`),
    listRules: () => request<ClassificationRule[]>('/api/v1/a/classification-rules'),
    createRule: (payload: Record<string, unknown>) => post<ClassificationRule>('/api/v1/a/classification-rules', payload),
    updateRule: (id: number, payload: Record<string, unknown>) =>
      put<ClassificationRule>(`/api/v1/a/classification-rules/${id}`, payload),
    deleteRule: (id: number) => del(`/api/v1/a/classification-rules/${id}`),
    aSummary: () => request<Record<string, number>>('/api/v1/a/summary'),

    // 模块 B
    listBatches: () => request<PprlBatch[]>('/api/v1/pprl/batches'),
    createBatch: (payload: Record<string, unknown>) => post<PprlBatch>('/api/v1/pprl/batches', payload),
    updateBatch: (id: number, payload: Record<string, unknown>) =>
      put<PprlBatch>(`/api/v1/pprl/batches/${id}`, payload),
    deleteBatch: (id: number) => del(`/api/v1/pprl/batches/${id}`),
    runBatch: (id: number) => post<PprlBatch>(`/api/v1/pprl/batches/${id}/run`),

    // 模块 C
    listPairs: (decision?: string, minSimilarity?: number) =>
      request<CandidatePair[]>(`/api/v1/er/candidate-pairs?${query({ decision, min_similarity: minSimilarity })}`),
    updatePairDecision: (id: number, decision: string) =>
      put<CandidatePair>(`/api/v1/er/candidate-pairs/${id}`, { decision }),
    listWeakLabels: () => request<WeakLabel[]>('/api/v1/er/weak-labels'),
    toggleWeakLabel: (id: number, enabled: boolean) =>
      put<WeakLabel>(`/api/v1/er/weak-labels/${id}?${query({ enabled })}`),
    erMetrics: () => request<ErMetrics>('/api/v1/er/metrics'),
    erRun: () => post<Record<string, number>>('/api/v1/er/run'),

    // 模块 D
    listPriceAnomalies: (severity?: string, status?: string, keyword?: string) =>
      request<PriceAnomaly[]>(
        `/api/v1/d/price-anomalies?${query({ severity, status, keyword })}`
      ),
    updatePriceStatus: (id: number, status: string) =>
      put<PriceAnomaly>(`/api/v1/d/price-anomalies/${id}/status?${query({ status })}`),
    listThreeFlows: (conclusion?: string, status?: string) =>
      request<ThreeFlow[]>(`/api/v1/d/three-flows?${query({ conclusion, status })}`),
    recomputeThreeFlow: (id: number) => post<ThreeFlow>(`/api/v1/d/three-flows/${id}/recompute`),
    listSuspects: (status?: string, riskMin?: number, keyword?: string) =>
      request<Suspect[]>(`/api/v1/d/suspects?${query({ status, risk_min: riskMin, keyword })}`),
    getSuspect: (id: number) => request<Suspect>(`/api/v1/d/suspects/${id}`),
    createSuspect: (payload: Record<string, unknown>) => post<Suspect>('/api/v1/d/suspects', payload),
    updateSuspect: (id: number, payload: Record<string, unknown>) =>
      put<Suspect>(`/api/v1/d/suspects/${id}`, payload),
    deleteSuspect: (id: number) => del(`/api/v1/d/suspects/${id}`),
    reviewSuspect: (id: number, decision: string, note: string) =>
      post<Suspect>(`/api/v1/d/suspects/${id}/review`, { decision, note }),
    listReviews: (id: number) => request<ReviewFeedback[]>(`/api/v1/d/suspects/${id}/reviews`),
    detect: (scope: string) => post<DetectionRun>('/api/v1/d/detect', { scope }),
    listDetectionRuns: () => request<DetectionRun[]>('/api/v1/d/detection-runs'),
    dSummary: () => request<ModuleDSummary>('/api/v1/d/summary'),

    // 模块 E
    listEntities: () => request<EntityView[]>('/api/v1/entities'),
    getProfile: (id: number) => request<ProfilePayload>(`/api/v1/entities/${id}/profile`),
    listReleases: (status?: string) => request<ReleaseTask[]>(`/api/v1/e/releases?${query({ status })}`),
    createRelease: (payload: Record<string, unknown>) => post<ReleaseTask>('/api/v1/e/releases', payload),
    updateRelease: (id: number, payload: Record<string, unknown>) =>
      put<ReleaseTask>(`/api/v1/e/releases/${id}`, payload),
    deleteRelease: (id: number) => del(`/api/v1/e/releases/${id}`),
    approveRelease: (id: number) => post<ReleaseTask>(`/api/v1/e/releases/${id}/approve`),
    eSummary: () => request<Record<string, number>>('/api/v1/e/summary'),

    // 样例使用（A–E 端到端引导；数据与结果全部由后端返回）
    listSamples: () => request<SampleModuleSummary[]>('/api/v1/samples'),
    getSampleModule: (module: string) => request<SampleModuleDetail>(`/api/v1/samples/${module}`),
    runSampleStep: (module: string, step: string, chainId?: string) =>
      post<SampleStepRun>(`/api/v1/samples/${module}/steps/${step}/run?${query({ chain_id: chainId })}`),

    // 数据报表
    reportSummary: (filter: ReportQueryParams = {}) =>
      request<ReportSummary>(`/api/v1/reports/summary?${query({ ...filter })}`),
    reportDetail: (filter: ReportQueryParams = {}) =>
      request<ReportDetail>(`/api/v1/reports/detail?${query({ ...filter })}`),
    reportExport: (filter: ReportQueryParams = {}) => download('/api/v1/reports/export', filter),

    // 审计
    listAudit: (params: { op?: string; operator?: string; from?: string; to?: string; limit?: number } = {}) =>
      request<AuditLog[]>(`/api/v1/audit?${query({ limit: params.limit ?? 100, ...params })}`)
  }
}

export type PlatformApi = ReturnType<typeof createApi>