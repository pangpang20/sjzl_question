import { describe, expect, it } from 'vitest'
import { mount } from '@vue/test-utils'
import HealthBadge from '@/components/HealthBadge.vue'

describe('HealthBadge', () => {
  it.each([
    ['up', '正常', 'badge--up'],
    ['degraded', '降级', 'badge--degraded'],
    ['down', '不可用', 'badge--down']
  ])('健康状态 %s 渲染为「%s」', (status, label, cssClass) => {
    const wrapper = mount(HealthBadge, {
      props: { check: { name: 'algo', status: status as 'up' | 'degraded' | 'down', detail: 'x' } }
    })

    expect(wrapper.text()).toBe(`algo：${label}`)
    expect(wrapper.classes()).toContain(cssClass)
    expect(wrapper.attributes('title')).toBe('x')
  })
})