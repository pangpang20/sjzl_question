import { describe, expect, it } from 'vitest'
import { buildMenu } from '@/auth/session'
import type { MenuNode } from '@/types'

const fullMenu: MenuNode[] = [
  { key: 'dashboard', label: '工作台概览', path: '/', icon: 'Odometer', children: [] },
  {
    key: 'a', label: '数据接入与治理', path: '/a', icon: 'Upload',
    children: [
      { key: 'a-ingest', label: '导入任务', path: '/a/ingest', icon: 'Document', children: [] },
      { key: 'a-quality', label: '质量报告', path: '/a/quality', icon: 'DataLine', children: [] }
    ]
  },
  {
    key: 'd', label: '反骗税检测', path: '/d', icon: 'Warning',
    children: [
      { key: 'd-suspects', label: '嫌疑清单', path: '/d/suspects', icon: 'List', children: [] },
      { key: 'd-detect', label: '检测运行', path: '/d/detect', icon: 'Cpu', children: [] }
    ]
  },
  {
    key: 'e', label: '业务工作台', path: '/e', icon: 'Monitor',
    children: [
      { key: 'e-audit', label: '审计日志', path: '/e/audit', icon: 'Tickets', children: [] }
    ]
  },
  { key: 'report', label: '数据报表', path: '/report', icon: 'DataAnalysis', children: [] }
]

describe('菜单按权限过滤', () => {
  it('海关业务员看到 A 与 D，看不到审计', () => {
    const menus = buildMenu(fullMenu, ['a:read', 'd:read', 'e:read'])
    const keys = menus.map((menu) => menu.key)
    expect(keys).toContain('dashboard')
    expect(keys).toContain('a')
    expect(keys).toContain('d')
    expect(keys).not.toContain('e')

    const detect = menus.find((menu) => menu.key === 'd')!.children.map((child) => child.key)
    expect(detect).toContain('d-suspects')
    expect(detect).not.toContain('d-detect')
  })

  it('安全合规官看到审计与工作台，看不到 PPRL', () => {
    const menus = buildMenu(fullMenu, ['a:read', 'd:read', 'e:read', 'audit:read'])
    const keys = menus.map((menu) => menu.key)
    expect(keys).toContain('e')
    expect(menus.find((menu) => menu.key === 'e')!.children.map((child) => child.key)).toContain('e-audit')
    expect(keys).not.toContain('b')
  })

  it('持有 report:read 时展示数据报表菜单', () => {
    const menus = buildMenu(fullMenu, ['d:read', 'report:read'])
    const report = menus.find((menu) => menu.key === 'report')
    expect(report?.label).toBe('数据报表')
    expect(report?.path).toBe('/report')
    expect(buildMenu(fullMenu, ['d:read']).map((menu) => menu.key)).not.toContain('report')
  })

  it('空权限只保留公开工作台项', () => {
    const menus = buildMenu(fullMenu, [])
    expect(menus.map((menu) => menu.key)).toEqual(['dashboard'])
  })
})