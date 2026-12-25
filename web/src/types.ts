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

/** ------------------------------ 认证与会话 ------------------------------ */

export interface MenuNode {
  key: string
  label: string
  path: string
  icon: string
  children: MenuNode[]
}

export interface UserView {
  username: string
  display_name: string
  role: string
  role_label: string
  department: string
  jurisdiction: string
  max_classification: number
  time_window_days: number
  all_jurisdictions: boolean
}

export interface LoginResponse {
  token: string
  user: UserView
  permissions: string[]
  menus: MenuNode[]
}

export interface MeResponse {
  user: UserView
  permissions: string[]
  menus: MenuNode[]
}

/** ------------------------------ 模块 A ------------------------------ */

export interface QualityReport {
  id: number
  source_sys: string
  batch_ref: string
  null_rate: number
  duplicate_rate: number
  total_rows: number
  status: string
  issues: string[]
  jurisdiction: string
  classification: number
  created_at: string
}

export interface ClassificationRule {
  id: number
  field: string
  category: string
  level: number
  strategy: string
  updated_at: string
}

/** ------------------------------ 模块 B ------------------------------ */

export interface PprlBatch {
  id: number
  name: string
  block_keys: string
  bf_qgram: number
  bf_hash_count: number
  epsilon: number
  status: string
  candidate_pairs: number
  matched_pairs: number
  match_rate: number
  created_at: string
  finished_at: string | null
}

/** ------------------------------ 模块 C ------------------------------ */

export interface CandidatePair {
  id: number
  left_entity_id: number
  right_entity_id: number
  left_name: string
  right_name: string
  similarity: number
  decision: string
  basis: string
  created_at: string
}

export interface WeakLabel {
  id: number
  name: string
  rule: string
  coverage: number
  accuracy: number
  weight: number
  enabled: boolean
}

export interface ErMetrics {
  text_baseline_f1: number
  gnn_f1: number
  delta_pp: number
  precision: number
  recall: number
  dataset: string
  pending_verification: boolean
  note: string
}

/** ------------------------------ 模块 D ------------------------------ */

export interface PriceAnomaly {
  id: number
  entity_id: number
  entity_name: string
  hs_code: string
  declared_price: string
  benchmark_price: string
  deviation_pct: number
  severity: string
  jurisdiction: string
  classification: number
  created_at: string
  status: string
  masked_fields?: string[]
}

export interface ThreeFlow {
  id: number
  entity_id: number
  entity_name: string
  customs_value: string
  forex_value: string
  refund_value: string
  deviation_pct: number
  conclusion: string
  jurisdiction: string
  classification: number
  created_at: string
  status: string
  masked_fields?: string[]
}

export interface Suspect {
  id: number
  entity_id: number
  entity_name: string
  risk_score: number
  risk_factors: string[]
  status: string
  jurisdiction: string
  classification: number
  created_at: string
  reviewed_by?: string | null
  review_note?: string | null
  reviewed_at?: string | null
  masked_fields?: string[]
}

export interface ReviewFeedback {
  id: number
  suspect_id: number
  decision: string
  note: string
  reviewer: string
  created_at: string
}

export interface DetectionRun {
  id: number
  scope: string
  price_anomalies: number
  three_flow_breaches: number
  suspects: number
  created_at: string
  operator: string
}

export interface ModuleDSummary {
  suspects: number
  pending_review: number
  confirmed: number
  excluded: number
  high_risk: number
  price_anomalies: number
  three_flow_breaches: number
  risk_distribution: Record<string, number>
  by_jurisdiction: Record<string, number>
}

/** ------------------------------ 模块 E ------------------------------ */

export interface EntityView {
  id: number
  name: string
  uscc: string
  legal_rep: string
  phone: string
  address: string
  jurisdiction: string
  industry: string
  classification: number
  status: string
  created_at: string
  masked_fields?: string[]
}

export interface ReleaseTask {
  id: number
  title: string
  scope: string
  policy_fields: string[]
  status: string
  jurisdiction: string
  classification: number
  created_at: string
  approved_by?: string | null
  approved_at?: string | null
  masked_fields?: string[]
}

export interface AuditLog {
  id: number
  op: string
  operator: string
  target: string
  dp_epsilon?: number | null
  detail: string
  createdAt: string
}

export interface GraphNode {
  id: string
  name: string
  category: string
  value: number
}

export interface GraphEdge {
  source: string
  target: string
  label: string
}

export interface ProfilePayload {
  entity: EntityView
  suspects: Suspect[]
  price_anomalies: PriceAnomaly[]
  three_flows: ThreeFlow[]
  risk: { score: number; level: string; factors: string[] }
  graph: { nodes: GraphNode[]; edges: GraphEdge[] }
  timeline: { time: string; type: string; title: string }[]
}

/** ------------------------------ 样例使用（A–E 端到端引导） ------------------------------ */

export interface SampleModuleSummary {
  module: string
  title: string
  description: string
  /** 访问该模块样例所需的资源权限（后端按登录主体过滤） */
  permission: string
  steps: number
  prerequisite: string
}

export interface SampleStep {
  module: string
  index: number
  key: string
  title: string
  /** 使用步骤说明 */
  instruction: string
  /** 示例输入（可一键填入页面表单/筛选） */
  input: Record<string, unknown>
  /** 预期输出快照（后端固定，仅用于对照） */
  expected: Record<string, unknown>
}

export interface SampleModuleDetail {
  module: string
  title: string
  description: string
  permission: string
  prerequisite: string
  chain_hint: string
  steps: SampleStep[]
}

export interface SampleStepRun {
  chain_id: string
  module: string
  index: number
  step: string
  title: string
  input: Record<string, unknown>
  expected: Record<string, unknown>
  /** 后端真实结果（禁止前端硬编码） */
  actual: Record<string, unknown>
  matched: boolean
  chain: Record<string, unknown>
  next_step: string | null
  next_module: string | null
  executed_at: string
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

/** 字段敏感级别（列级权限；与后端 Sensitivity 一致）。 */
export const FIELD_LEVELS: Record<string, number> = {
  name: 1,
  uscc: 2,
  address: 2,
  amount: 3,
  declared_price: 3,
  benchmark_price: 3,
  customs_value: 3,
  forex_value: 3,
  refund_value: 3,
  legal_rep: 3,
  phone: 4
}

/** ------------------------------ 数据报表（Issue #15） ------------------------------ */

export interface ReportRange {
  preset: string
  start: string
  end: string
}

export interface ReportMetrics {
  record_count: number
  completed_count: number
  in_progress_count: number
  abnormal_count: number
  completion_rate: number
  period_over_period: number | null
}

export interface ReportTrendPoint {
  bucket: string
  record_count: number
  completed_count: number
  abnormal_count: number
}

export interface ReportSummary {
  generated_at: string
  range: ReportRange
  metrics: ReportMetrics
  trend: ReportTrendPoint[]
}

export interface ReportRow {
  module: string
  status: string
  owner: string
  record_count: number
  completed_count: number
  in_progress_count: number
  abnormal_count: number
  completion_rate: number
  period_over_period: number | null
  updated_at: string
}

export interface ReportDetail {
  total: number
  page: number
  page_size: number
  rows: ReportRow[]
}

export interface ReportQueryParams {
  preset?: string
  start?: string
  end?: string
  module?: string
  status?: string
  owner?: string
  page?: number
  page_size?: number
  sort_by?: string
  sort_dir?: 'asc' | 'desc'
}

/** 报表业务模块中文标签（与后端 ReportQuery.MODULE_LABELS 一致）。 */
export const REPORT_MODULE_LABELS: Record<string, string> = {
  quality_report: '质量报告',
  suspect: '嫌疑清单',
  price_anomaly: '价格异常',
  three_flow: '三流合一',
  release: '最小化发布'
}

/** 报表状态归类标签（与后端状态归类映射一致）。 */
export const REPORT_STATUS_CLASSES: { value: string; label: string }[] = [
  { value: 'completed', label: '完成' },
  { value: 'in_progress', label: '处理中' },
  { value: 'abnormal', label: '异常' }
]
