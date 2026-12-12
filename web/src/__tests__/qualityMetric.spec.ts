import { describe, expect, it } from 'vitest'
import { formatMetric } from '@/views/a/qualityMetric'

describe('六维度指标展示', () => {
  it('对象指标渲染为 key=value，不出现 [object Object]', () => {
    const text = formatMetric({ null_rate: 0.01, required_violations: 0 })

    expect(text).toBe('null_rate=0.01；required_violations=0')
    expect(text).not.toContain('[object Object]')
  })

  it('嵌套对象/数组按 JSON 展示', () => {
    const text = formatMetric({ violation_fields: ['uscc', 'hs_code'] })

    expect(text).toBe('violation_fields=["uscc","hs_code"]')
  })

  it('空指标与缺失指标降级为占位符', () => {
    expect(formatMetric({})).toBe('—')
    expect(formatMetric(undefined)).toBe('—')
  })
})