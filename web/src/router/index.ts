import { createRouter, createWebHistory, type RouteRecordRaw } from 'vue-router'
import { guardTo } from '@/auth/guard'
import { authState } from '@/auth/session'
import AppLayout from '@/layouts/AppLayout.vue'
import LoginView from '@/views/LoginView.vue'
import ForbiddenView from '@/views/ForbiddenView.vue'
import NotFoundView from '@/views/NotFoundView.vue'

const routes: RouteRecordRaw[] = [
  { path: '/login', name: 'login', component: LoginView, meta: { public: true } },
  { path: '/403', name: 'forbidden', component: ForbiddenView, meta: { public: true } },
  {
    path: '/',
    component: AppLayout,
    children: [
      { path: '', name: 'dashboard', component: () => import('@/views/DashboardView.vue') },
      // 数据报表
      { path: 'report', name: 'report', component: () => import('@/views/ReportView.vue'), meta: { permission: 'report:read' } },
      // 模块 A
      { path: 'a/ingest', name: 'a-ingest', component: () => import('@/views/a/IngestView.vue'), meta: { permission: 'a:read' } },
      { path: 'a/mappings', name: 'a-mappings', component: () => import('@/views/a/MappingView.vue'), meta: { permission: 'a:read' } },
      { path: 'a/quality', name: 'a-quality', component: () => import('@/views/a/QualityView.vue'), meta: { permission: 'a:read' } },
      { path: 'a/classification', name: 'a-classification', component: () => import('@/views/a/ClassificationView.vue'), meta: { permission: 'a:read' } },
      // 模块 B
      { path: 'b/batches', name: 'b-batches', component: () => import('@/views/b/PprlView.vue'), meta: { permission: 'b:read' } },
      // 模块 C
      { path: 'c/pairs', name: 'c-pairs', component: () => import('@/views/c/CandidatePairsView.vue'), meta: { permission: 'c:read' } },
      { path: 'c/weak-labels', name: 'c-weak', component: () => import('@/views/c/WeakLabelsView.vue'), meta: { permission: 'c:read' } },
      { path: 'c/metrics', name: 'c-metrics', component: () => import('@/views/c/MetricsView.vue'), meta: { permission: 'c:read' } },
      // 模块 D
      { path: 'd/price', name: 'd-price', component: () => import('@/views/d/PriceAnomalyView.vue'), meta: { permission: 'd:read' } },
      { path: 'd/three-flow', name: 'd-three-flow', component: () => import('@/views/d/ThreeFlowView.vue'), meta: { permission: 'd:read' } },
      { path: 'd/suspects', name: 'd-suspects', component: () => import('@/views/d/SuspectsView.vue'), meta: { permission: 'd:read' } },
      { path: 'd/detect', name: 'd-detect', component: () => import('@/views/d/DetectView.vue'), meta: { permission: 'd:run' } },
      // 模块 E
      { path: 'e/profile', name: 'e-profile', component: () => import('@/views/e/ProfileView.vue'), meta: { permission: 'e:read' } },
      { path: 'e/audit', name: 'e-audit', component: () => import('@/views/e/AuditView.vue'), meta: { permission: 'audit:read' } },
      { path: 'e/releases', name: 'e-releases', component: () => import('@/views/e/ReleasesView.vue'), meta: { permission: 'release:read' } }
    ]
  },
  { path: '/:pathMatch(.*)*', name: 'not-found', component: NotFoundView, meta: { public: true } }
]

const router = createRouter({
  history: createWebHistory(),
  routes,
  scrollBehavior: () => ({ top: 0 })
})

router.beforeEach((to) => {
  const target = guardTo(
    { path: to.path, fullPath: to.fullPath, query: to.query as Record<string, string>, meta: to.meta },
    authState.session
  )
  return target
})

export default router