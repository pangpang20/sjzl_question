# 工作台前端（Vue 3 + TypeScript + Vite + Element Plus + ECharts）

可运行演示版前端：登录 + 四层混合权限（菜单 / 路由 / 按钮 / 字段）+ A–E 模块页面。
页面呈现由「角色 + 数据分级」共同决定；后端返回的菜单与权限集合是事实来源，前端二次过滤。

## 本地启动

```bash
cd web
npm ci
npm run dev            # http://localhost:5173 ，/api 反代到 localhost:8081
```

指定平台层地址：`SJZL_PLATFORM_URL=http://host:8081 npm run dev`

## 构建与测试

```bash
npm run build          # vue-tsc 类型检查 + vite build
npm run test           # vitest（组件与 API 客户端契约测试）
```

## 目录

| 路径 | 内容 |
|---|---|
| `src/api/client.ts` | 平台层 REST 客户端（认证 + A–E 接口，可注入 fetch 便于测试） |
| `src/auth/session.ts` | 会话 store、菜单生成、按钮/字段级权限判定 |
| `src/auth/guard.ts` | 路由守卫纯逻辑（未登录 → 登录页，无权限 → 403） |
| `src/router/index.ts` | 路由表（A–E 页面按资源权限声明 meta） |
| `src/layouts/AppLayout.vue` | 侧边菜单 + 身份/分级/辖区/时间窗标识 |
| `src/views/LoginView.vue` | 登录页（6 类演示账号） |
| `src/views/DashboardView.vue` | 工作台首页（统计 + 风险分布/辖区图） |
| `src/views/{a,b,c,d,e}/` | 模块 A–E 页面 |
| `src/components/` | 统一页头、CRUD 表格/表单、脱敏单元格、风险标签 |
| `src/__tests__/` | vitest：API 契约、守卫、菜单、按钮/字段权限 |