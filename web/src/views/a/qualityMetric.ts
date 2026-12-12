/**
 * 六维度指标展示：算法层与平台层的 `metric` 统一是 JSON 对象，
 * 订单列直接渲染对象会得到 `[object Object]`，这里收敛为 `key=value` 串。
 */
export function formatMetric(metric: Record<string, unknown> | null | undefined): string {
  if (!metric) return '—'
  const entries = Object.entries(metric)
    .filter(([, value]) => value !== null && value !== undefined && value !== '')
    .map(([key, value]) => `${key}=${typeof value === 'object' ? JSON.stringify(value) : String(value)}`)
  return entries.length ? entries.join('；') : '—'
}