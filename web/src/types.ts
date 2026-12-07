/** 平台层 REST 契约类型（与 Java DTO 的 snake_case 输出一致）。 */

export interface HealthCheck {
  name: string
  status: 'up' | 'down' | 'degraded'
  detail: string
}

export interface HealthResponse {
  status: 'ok' | 'degraded'
  service: string
  version: string
  checks: HealthCheck[]
}

export interface IngestRowErrorDetail {
  code: string
  message?: string
  field?: string
  source_field?: string
}

export interface IngestRowError {
  source_sys: string
  row_no: number
  line_no: number
  raw_digest?: string
  errors: IngestRowErrorDetail[]
}

export interface IngestJob {
  id: number | null
  job_ref: string
  source_sys: string
  mode: string
  status: 'SUCCEEDED' | 'PARTIAL' | 'BLOCKED' | 'FAILED'
  mapping_version?: string | null
  mapping_signature?: string | null
  total_rows?: number | null
  accepted_rows?: number | null
  rejected_rows?: number | null
  blocked?: boolean | null
  block_reason?: string | null
  errors?: IngestRowError[]
  /** 错误采样是否被截断：true 时 errors 仅为样本，完整失败行以平台 failed_line_nos 为准。 */
  errors_truncated?: boolean | null
  created_at?: string | null
  finished_at?: string | null
}

export interface IngestRunRequest {
  source_sys: string
  mode?: 'full' | 'incremental'
  path?: string
  content?: string
  mapping_version?: string
  strict?: boolean
}

/** 数据源展示名（PRD §8）。 */
export const SOURCE_LABELS: Record<string, string> = {
  customs_declaration: '出口报关',
  import_declaration: '进口报关',
  tax_declaration: '税务申报',
  business_registration: '工商登记',
  logistics: '物流运输',
  forex: '外汇流水'
}

/** 状态中文标签与样式类。 */
export const STATUS_LABELS: Record<string, string> = {
  SUCCEEDED: '成功',
  PARTIAL: '部分失败',
  BLOCKED: '已阻断',
  FAILED: '失败'
}