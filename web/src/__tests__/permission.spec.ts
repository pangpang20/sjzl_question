import { afterEach, describe, expect, it } from 'vitest'
import { authState, canSeeField, hasPermission, isMasked, signIn, signOut } from '@/auth/session'
import type { LoginResponse } from '@/types'

function login(role: string, maxClassification: number, permissions: string[]) {
  const response: LoginResponse = {
    token: `tk-${role}`,
    user: {
      username: role,
      display_name: role,
      role,
      role_label: role,
      department: '测试',
      jurisdiction: '宁波',
      max_classification: maxClassification,
      time_window_days: 180,
      all_jurisdictions: false
    },
    permissions,
    menus: []
  }
  signIn(response)
}

afterEach(() => signOut())

describe('按钮与字段级权限', () => {
  it('资源级 hasPermission 按权限集合判定', () => {
    login('customs_tax', 3, ['d:read', 'd:review'])
    expect(hasPermission('d:review')).toBe(true)
    expect(hasPermission('d:delete')).toBe(false)
    expect(hasPermission(undefined)).toBe(true)
  })

  it('未登录无任何权限', () => {
    signOut()
    expect(hasPermission('d:read')).toBe(false)
    expect(canSeeField('phone')).toBe(false)
  })

  it('字段可见性由数据分级上限决定', () => {
    login('algo_engineer', 2, ['c:read'])
    expect(canSeeField('name')).toBe(true)
    expect(canSeeField('uscc')).toBe(true)
    expect(canSeeField('legal_rep')).toBe(false)
    expect(canSeeField('phone')).toBe(false)

    login('data_admin', 4, ['a:read'])
    expect(canSeeField('phone')).toBe(true)
  })

  it('isMasked 识别后端脱敏标记', () => {
    expect(isMasked({ masked_fields: ['phone'] }, 'phone')).toBe(true)
    expect(isMasked({ masked_fields: ['phone'] }, 'uscc')).toBe(false)
    expect(isMasked(null, 'phone')).toBe(false)
  })
})