/** 会话与四层权限的前端侧：菜单、按钮、字段可见性。 */
import { reactive } from 'vue'
import type { LoginResponse, MenuNode, UserView } from '@/types'
import { readToken, writeToken } from '@/api/client'
import { FIELD_LEVELS } from '@/types'

export interface Session {
  token: string
  user: UserView
  permissions: string[]
  menus: MenuNode[]
}

const STORAGE_KEY = 'sjzl.session'

/** 菜单路径所需权限（与后端 PermissionCatalog 一致，前端二次过滤与路由守卫共用）。 */
export const MENU_PERMISSIONS: Record<string, string> = {
  '/a': 'a:read',
  '/a/ingest': 'a:read',
  '/a/mappings': 'a:read',
  '/a/quality': 'a:read',
  '/a/classification': 'a:read',
  '/b': 'b:read',
  '/b/batches': 'b:read',
  '/c': 'c:read',
  '/c/pairs': 'c:read',
  '/c/weak-labels': 'c:read',
  '/c/metrics': 'c:read',
  '/d': 'd:read',
  '/d/price': 'd:read',
  '/d/three-flow': 'd:read',
  '/d/suspects': 'd:read',
  '/d/detect': 'd:run',
  '/e': 'e:read',
  '/e/profile': 'e:read',
  '/e/audit': 'audit:read',
  '/e/releases': 'release:read',
  '/report': 'report:read'
}

function restore(): Session | null {
  try {
    const raw = localStorage.getItem(STORAGE_KEY)
    if (!raw) return null
    const parsed = JSON.parse(raw) as Session
    if (!parsed?.user || !parsed?.token || !Array.isArray(parsed.permissions)) return null
    return parsed
  } catch {
    return null
  }
}

export const authState = reactive<{ session: Session | null }>({ session: restore() })

export function signIn(response: LoginResponse): Session {
  const session: Session = {
    token: response.token,
    user: response.user,
    permissions: response.permissions,
    menus: response.menus
  }
  authState.session = session
  writeToken(response.token)
  try {
    localStorage.setItem(STORAGE_KEY, JSON.stringify(session))
  } catch {
    /* 测试环境忽略 */
  }
  return session
}

export function signOut(): void {
  authState.session = null
  writeToken(null)
  try {
    localStorage.removeItem(STORAGE_KEY)
  } catch {
    /* 测试环境忽略 */
  }
}

export function currentToken(): string | null {
  return authState.session?.token ?? readToken()
}

/** 资源级权限判定（按钮/菜单/路由共用）。 */
export function hasPermission(permission: string | undefined | null): boolean {
  if (!permission) return true
  return Boolean(authState.session?.permissions?.includes(permission))
}

/** 列级权限判定：字段敏感级别不高于当前数据分级上限才可见。 */
export function canSeeField(field: string): boolean {
  const level = FIELD_LEVELS[field] ?? 1
  return level <= (authState.session?.user.max_classification ?? 0)
}

/** 后端脱敏标记 -> 字段锁定提示。 */
export function isMasked(row: { masked_fields?: string[] } | null | undefined, field: string): boolean {
  return Boolean(row?.masked_fields?.includes(field))
}

/** 按权限二次过滤菜单树（父节点无权限则整组隐藏）。 */
export function buildMenu(menus: MenuNode[], permissions: string[]): MenuNode[] {
  const allowed = new Set(permissions)
  const filterNodes = (nodes: MenuNode[]): MenuNode[] => {
    const result: MenuNode[] = []
    for (const node of nodes) {
      const required = MENU_PERMISSIONS[node.path]
      if (required && !allowed.has(required)) continue
      const children = filterNodes(node.children ?? [])
      if ((node.children?.length ?? 0) > 0 && children.length === 0) continue
      result.push({ ...node, children })
    }
    return result
  }
  return filterNodes(menus)
}

export function permissionForPath(path: string): string | undefined {
  return MENU_PERMISSIONS[path]
}