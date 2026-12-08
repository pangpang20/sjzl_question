# Issue #6 缺陷修复：CORS 允许来源可配置

## 1. 缺陷（现状）

- 部署地址：`http://139.159.242.153:5173`（同源代理，nginx `location /api/` → `platform:8081`）。
- 浏览器对同源 POST 仍携带 `Origin: http://139.159.242.153:5173`。
- 平台层 `SecurityConfig.addCorsMappings` 把 `allowedOriginPatterns` 硬编码为
  `http://localhost:*`、`http://127.0.0.1:*`，部署来源不在白名单。
- 结果：`POST /api/v1/auth/login` 返回 `403 Invalid CORS request`，OPTIONS 预检 403，
  登录业务逻辑未执行；不带 Origin 的 curl 返回 200（故服务端"健康"但浏览器登录失败）。

### 根因补充（同源判定）

nginx 反代使用 `proxy_set_header Host $host`，丢失了外部端口 `:5173`；平台层看到的
`Host` 为 `139.159.242.153`（端口 8081/80），与 `Origin` 的 `:5173` 端口不一致，
Spring 的 `CorsUtils.isSameOrigin` 判定为跨源 → 进入 CORS 校验 → 硬编码白名单不含部署来源 → 403。

## 2. 目标（期望）

1. 允许来源改为**可配置**：配置项 `app.cors.allowed-origins`，环境变量
   `APP_CORS_ALLOWED_ORIGINS`（逗号分隔 origin pattern）。
2. 默认值保持本地开发来源：`http://localhost:*`、`http://127.0.0.1:*`（不为空时不覆盖）。
3. 部署时注入 `APP_CORS_ALLOWED_ORIGINS`（含 `http://139.159.242.153:5173`）。
4. **不放开为 `*`**：未注入的来源继续 403。
5. 附带修正反代 Host 透传（`$http_host`），使同源请求按同源短路，减少对白名单的依赖。

## 3. 验收标准

- 带 `Origin: http://139.159.242.153:5173` 的 `POST /api/v1/auth/login` 返回 200（含 token）。
- `OPTIONS /api/v1/auth/login` 预检返回 2xx 且响应含
  `Access-Control-Allow-Origin: http://139.159.242.153:5173`。
- 未注入来源（如 `http://evil.example.com`）的预检与实际请求仍返回 403，且无 ACAO 头。
- 不注入环境变量时，本地来源 `http://localhost:5173` 仍被允许。

## 4. 方案

| 变更 | 文件 | 说明 |
|---|---|---|
| 配置属性 | `platform/.../security/CorsProperties.java`（新增） | `@ConfigurationProperties(prefix="app.cors")`，`List<String>`；空/空白回落默认本地来源，逐项 trim 去空 |
| CORS 注册 | `platform/.../security/SecurityConfig.java` | 由硬编码改为读取 `CorsProperties.allowedOrigins()` |
| 配置项 | `platform/src/main/resources/application.yml` | `app.cors.allowed-origins: ${APP_CORS_ALLOWED_ORIGINS:http://localhost:*,http://127.0.0.1:*}` |
| 部署透传 | `deploy/docker-compose.yml`、`deploy/.env.example` | 平台容器透传 `APP_CORS_ALLOWED_ORIGINS`；示例含部署来源 |
| 反代 Host | `web/nginx.conf` | `proxy_set_header Host $http_host`（保留外部端口，同源判定正确） |
| 测试 | `platform/src/test/.../security/` | 预检/实际请求允许与拒绝、默认值、环境变量绑定契约 |

## 5. 测试 seam

- 公开 seam：HTTP 契约（`MockMvc` 驱动的 `/api/v1/auth/login` 预检与 POST）+ 配置绑定契约
  （`Binder` 对 `APP_CORS_ALLOWED_ORIGINS` 的宽松绑定）。不测 `CorsRegistry` 内部调用细节。

## 6. 边界与风险

- 未做真实浏览器/公网回归（由 sre 部署后按验收复测）。
- `allowedOriginPatterns` 支持通配（如 `http://localhost:*`），仍不使用 `*` 全局放开。
- 若部署环境未注入 `APP_CORS_ALLOWED_ORIGINS`，nginx Host 透传修正可使同源请求短路通过；
  但跨源场景仍必须显式注入。