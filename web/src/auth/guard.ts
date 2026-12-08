/** 路由守卫纯逻辑：未登录跳登录、无权限跳 403。 */
import { MENU_PERMISSIONS, type Session } from '@/auth/session'

export interface RouteLike {
  path: string
  fullPath?: string
  query?: Record<string, string>
  meta?: { public?: boolean; permission?: string }
}

export interface RedirectTarget {
  path: string
  query?: Record<string, string>
}

/**
 * 判定导航是否可用；返回 true 表示放行，返回 RedirectTarget 表示跳转。
 */
export function guardTo(to: RouteLike, session: Session | null): true | RedirectTarget {
  if (to.meta?.public) {
    return true
  }
  if (!session) {
    return { path: '/login', query: to.fullPath ? { redirect: to.fullPath } : undefined }
  }
  const required = to.meta?.permission ?? MENU_PERMISSIONS[to.path]
  if (required && !session.permissions.includes(required)) {
    return { path: '/403' }
  }
  return true
}