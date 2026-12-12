/** 样例值展示：标量直出、列表逗号拼接、对象 JSON 化，保证页面可读且不丢字段。 */
export function formatSampleValue(value: unknown): string {
  if (value === null || value === undefined) return '—'
  if (Array.isArray(value)) return value.map((item) => formatSampleValue(item)).join(', ')
  if (typeof value === 'object') {
    try {
      return JSON.stringify(value)
    } catch {
      return String(value)
    }
  }
  return String(value)
}