# Issue #1 · S1 任务清单与完成状态

## 一次性搭建

- [x] 确认基线分支 `1.0.0.0` 与工作分支 `feat/issue-1`
- [x] 建立 `platform/` `algo/` `web/` `contracts/` `deploy/` 目录
- [x] `contracts/alignment.proto`（A/B/C/D 服务与消息）
- [x] `deploy/docker-compose.yml`（PostgreSQL + 可选三端全栈）+ `.env.example`
- [x] 三端 Dockerfile

## 模块 A · 算法层（`algo/`）

- [x] 标准字段契约（22 字段 + 数据源清单）
- [x] 多源读取（CSV/JSONL/JSON，物理行号 + 数据行号）
- [x] 可配置字段映射（候选列、变换链、默认值、版本 + 签名）
- [x] 标准化（USCC/名称/地址/行业码/金额/日期/币种）
- [x] 全量/增量导入（水印 + 自然键去重 + 状态库）
- [x] 错误行定位（source_sys + row_no + line_no + field + code）与按行重试
- [x] 分类分级（五级、规则可配置、版本 + 签名、审计轨迹）
- [x] 脱敏（mask/hash/tokenize/drop；安全默认强制降级；明文通道投影断言）
- [x] 质量检查（逐字段空值率/格式异常率/脱敏样例/重复/主键冲突/阈值阻断）
- [x] 流水线闸门（质量不达标 → 清空可对齐记录）
- [x] REST 接口（元数据 / 导入 / 重试 / 标准化 / 规则集 / 质量 / 明文投影）
- [x] 114 项 pytest 全通过

## 模块 A · 平台层（`platform/`）

- [x] 健康检查（平台 + 算法，降级语义）
- [x] 导入编排（调用算法层 → 计数与错误定位落库 → 审计）
- [x] 失败行重试编排（复用原任务路径 + 行号）
- [x] 映射配置校验与版本化保存
- [x] 审计日志（只追加 + 检索）
- [x] 统一异常出口（400/404/503 + 机器可读错误码）
- [x] Flyway V1 迁移（ingest_job / field_mapping / audit_log）
- [x] 17 项测试通过（含真实 Spring 上下文 + H2 + MyBatis-Plus 集成测试）

## 模块 A · 前端（`web/`）

- [x] 工作台首页（系统健康、导入任务、里程碑）
- [x] API 客户端（可注入 fetch，错误统一 ApiError）
- [x] 10 项 vitest 通过；`npm run build`（vue-tsc + vite）通过；`vite preview` 实机可访问

## 三端联调

- [x] 算法层 `/health` 实机通过
- [x] 平台层（H2 test profile）`/api/v1/health` 实机返回 `ok`（algo=up）
- [x] 平台层 → 算法层导入联调：错误行定位到 `line_no=3 / field=uscc / code=USCC_INVALID`
- [x] 审计接口回读导入事件
- [x] 前端构建产物 `vite preview` 可访问

## 遗留（记录于会话总结）

- [ ] PostgreSQL 实库联调（环境无 Docker/psql）：Flyway 迁移、JSONB 索引与真实驱动行为未实测
- [ ] gRPC 通道落地（S2）
- [ ] 前端页面接入真实导入表单与任务详情（S5）
- [ ] RBAC（S5；当前以 `X-Operator` 头留痕）