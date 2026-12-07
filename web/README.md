# 工作台前端（Vue 3 + TypeScript + Vite）

首版工作台：系统健康（平台/算法）、模块 A 导入任务列表、里程碑进度。
S5 将扩展为嫌疑清单、风险画像、审计检索与核查反馈。

## 本地启动

```bash
cd web
npm install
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
| `src/api/client.ts` | 平台层 REST 客户端（可注入 fetch，便于测试） |
| `src/views/DashboardView.vue` | 工作台首页 |
| `src/components/HealthBadge.vue` | 健康状态徽标 |
| `src/types.ts` | 与平台层 snake_case 契约一致的类型 |
| `src/__tests__/` | vitest 测试 |