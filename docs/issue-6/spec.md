# Issue #6 需求规格（可运行演示版）

> 来源：Issue #6 及 @pangpang20 2026-12-08 评论、Spec 评论 7503739233。开发基线 `1.0.0.0`。

## 目标

在现有 `web/`（Vue 3 + TS + Vite）、`platform/`（Java 17 + Spring Boot 3）、`algo/`（FastAPI）骨架上交付
「政务数据治理 + 出口套退税识别」系统的**可运行演示版**：

1. 登录 + 会话（JWT）；
2. RBAC / ABAC / 资源级 / 数据级四层混合权限，在菜单、接口、数据行、字段四层同时生效；
3. A–E 五组模块页面的完整增删改查与跨模块交互；
4. 页面统一美观（Element Plus + 统一布局）。

交付等级：**可运行演示级**（不做生产性能/HA/等保，不对接 SSO）。

## 角色（6 类）

| 角色代码 | 角色名 | 部门 | 数据分级上限 | 时间窗 | 行级辖区 |
|---|---|---|---|---|---|
| `customs_tax` | 海关/税务业务人员 | 海关 | 3（敏感） | 180 天 | 本辖区 |
| `analyst` | 数据分析师 | 数据分析 | 3 | 730 天 | 全部 |
| `algo_engineer` | 算法工程师 | 算法研发 | 2（内部） | 365 天 | 本辖区 |
| `data_admin` | 数据管理员 | 数据管理 | 4（核心） | 3650 天 | 全部 |
| `security_officer` | 安全合规官 | 安全合规 | 4 | 3650 天 | 全部 |
| `sys_admin` | 系统管理员 | 运维 | 2 | 3650 天 | 全部 |

演示口令统一 `Demo@123`；账号 `customs01 / analyst01 / algo01 / dataadmin01 / security01 / sysadmin01`。

## 权限矩阵（资源级 `module:action`）

| 资源 | customs_tax | analyst | algo_engineer | data_admin | security_officer | sys_admin |
|---|---|---|---|---|---|---|
| `a:read` | ✓ | ✓ | ✓ | ✓ | ✓ | ✓ |
| `a:run` | ✓ | | | ✓ | | |
| `a:create` / `a:update` / `a:delete` | | | | ✓ | | |
| `b:read` | | ✓ | ✓ | | | ✓ |
| `b:update` / `b:run` | | ✓ | ✓ | | | |
| `c:read` | | ✓ | ✓ | | | ✓ |
| `c:update` / `c:run` | | ✓ | ✓ | | | |
| `d:read` | ✓ | ✓ | ✓ | ✓ | ✓ | ✓ |
| `d:create` / `d:update` / `d:delete` | ✓ | | | | | |
| `d:review` | ✓ | | | | | |
| `d:run` | ✓ | | | | | |
| `suspect:export` | ✓ | | | | ✓ | |
| `audit:read` | | | | ✓ | ✓ | ✓ |
| `audit:export` | | | | | ✓ | |
| `release:read` | | | | ✓ | ✓ | ✓ |
| `release:update` | | | | ✓ | | |
| `release:approve` | | | | | ✓ | |
| `e:read` | ✓ | ✓ | ✓ | ✓ | ✓ | ✓ |
| `admin:read` / `admin:update` | | | | | | ✓ |

菜单由权限集合过滤生成；字段可见性由 `max_classification` 与字段敏感级别比较决定。

## 字段敏感级别

| 字段 | 级别 | 掩码 |
|---|---|---|
| 企业名称 `name` | 1 公开 | `宁波***有限公司` |
| 统一社会信用代码 `uscc` | 2 内部 | 前 6 + `****` + 后 4 |
| 地址 `address` | 2 | 前 6 + `***` |
| 金额类 `amount` | 3 敏感 | `***` |
| 法定代表人 `legal_rep` | 3 | 首字 + `**` |
| 联系电话 `phone` | 4 核心 | 前 3 + `****` + 后 4 |

## 模块范围

### P0（演示主线）

- **模块 A**：导入任务（已有）+ 字段映射（已有）+ 质量报告 + 分类分级与脱敏规则。
- **模块 D**：价格异常（D2）、三流合一（D3）、嫌疑清单（D5）与核查反馈闭环。
- **模块 E**：风险画像（E1）、审计检索（E2）、最小化发布（E3）。

### P1（增强）

- **模块 B**：PPRL 批次（B1–B6 参数面板）+ 演示级运行结果。
- **模块 C**：候选对、弱监督标签函数、文本基线指标（演示值，标注「待验证」）。

### 不在范围

- SSO、生产级性能/HA/等保；同态加密/PSI 全量、GNN/ILP 全量、MDM 全量（P2）。

## 验收标准

- [ ] `cd web && npm ci && npm run build && npm run test` 通过
- [ ] `cd platform && mvn -q test` 通过（本机无 Maven/JDK17 时记录限制）
- [ ] AuthControllerTest / PermissionInterceptorTest / RowLevelFilterTest / ColumnMaskingTest
- [ ] 前端路由守卫、菜单生成、按钮权限测试
- [ ] 6 角色菜单/字段差异符合矩阵；越权 401/403
- [ ] A–E 页面可增删改查并跨模块跳转
- [ ] P0 主线：登录 → 接入/脱敏 → 检测 → 嫌疑清单 → 核查反馈 → 画像/审计 可点通