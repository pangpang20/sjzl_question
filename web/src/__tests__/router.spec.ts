import { describe, expect, it } from 'vitest'
import { guardTo } from '@/auth/guard'
import type { Session } from '@/auth/session'

const session = (permissions: string[]): Session => ({
  token: 'tk',
  user: {
    username: 'u',
    display_name: 'U',
    role: 'customs_tax',
    role_label: '海关/税务业务人员',
    department: '海关',
    jurisdiction: '宁波',
    max_classification: 3,
    time_window_days: 180,
    all_jurisdictions: false
  },
  permissions,
  menus: []
})

describe('路由守卫', () => {
  it('未登录访问业务路由跳登录并带 redirect', () => {
    const target = guardTo({ path: '/d/suspects', fullPath: '/d/suspects', meta: { permission: 'd:read' } }, null)
    expect(target).toEqual({ path: '/login', query: { redirect: '/d/suspects' } })
  })

  it('登录后访问有权路由放行', () => {
    const target = guardTo({ path: '/d/suspects', meta: { permission: 'd:read' } }, session(['d:read']))
    expect(target).toBe(true)
  })

  it('登录但无权限跳 403', () => {
    const target = guardTo({ path: '/e/audit', meta: { permission: 'audit:read' } }, session(['d:read']))
    expect(target).toEqual({ path: '/403' })
  })

  it('公共路由（登录页）未登录也放行', () => {
    expect(guardTo({ path: '/login', meta: { public: true } }, null)).toBe(true)
  })

  it('/report 需要 report:read 权限', () => {
    expect(guardTo({ path: '/report', meta: { permission: 'report:read' } }, session(['report:read']))).toBe(true)
    expect(guardTo({ path: '/report', meta: { permission: 'report:read' } }, session(['d:read']))).toEqual({ path: '/403' })
    expect(guardTo({ path: '/report' }, session(['report:read']))).toBe(true)
    expect(guardTo({ path: '/report' }, session(['d:read']))).toEqual({ path: '/403' })
  })

  it('无 meta 的路由按路径权限表判定', () => {
    expect(guardTo({ path: '/d/suspects' }, session(['d:read']))).toBe(true)
    expect(guardTo({ path: '/d/suspects' }, session(['a:read']))).toEqual({ path: '/403' })
  })
})