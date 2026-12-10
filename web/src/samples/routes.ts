/**
 * 样例链路 A→E 的前端落点：样例引导的「链路导航」与「下一步」按此跳转到对应模块页面。
 * 仅做页面路由映射，样例数据与结果仍由后端 /api/v1/samples/** 返回。
 */
export const SAMPLE_MODULE_ROUTES: Record<string, string> = {
  a: '/a/ingest',
  b: '/b/batches',
  c: '/c/pairs',
  d: '/d/suspects',
  e: '/e/profile'
}