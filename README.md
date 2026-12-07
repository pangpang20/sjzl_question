# sjzl_question · 政务数据治理与出口套退税识别系统

面向跨部门政务数据（海关 / 税务 / 工商 / 进口报关 / 物流 / 外汇）的
「**保密对齐（PPRL）→ 实体融合（ER/GNN）→ 闭环反骗税**」系统。
目标是以隐私计算手段实现数据「可用不可见」，并把多系统分散记录归一到全局唯一主体，
再叠加「香港一日游」等出口套退税手法的闭环识别，**辅助人工核查，不做自动定罪**。

方案文档见 `docs/`：

- `docs/PRD-政务数据治理与出口套退税识别系统.md`
- `docs/技术方案-政务数据治理与出口套退税识别系统.md`
- `docs/issue-1/`（S1 规格、实施计划、任务清单）

## 工程结构

| 目录 | 技术栈 | 职责 |
|---|---|---|
| `platform/` | Java 17 + Spring Boot 3 + MyBatis-Plus | 导入编排、映射配置版本化、审计、MDM/工作台 API（后续） |
| `algo/` | Python 3.11 + FastAPI | 模块 A 清洗引擎；后续 PPRL、ER/GNN、反骗税 |
| `web/` | Vue 3 + TypeScript + Vite | 工作台（健康状态、导入任务、嫌疑清单…） |
| `contracts/` | protobuf | 跨层契约 `alignment.proto` |
| `deploy/` | docker compose | PostgreSQL 一键起，可选三端全栈 |
| `agent_doc/sessions/` | Markdown | 每会话实现、测试结果与未解决问题 |

跨层调用：`web --REST--> platform --REST/gRPC--> algo`。

## 快速开始

```bash
# 1) 起数据库（需要 Docker）
cd deploy && cp .env.example .env && docker compose up -d postgres

# 2) 算法层
cd ../algo
python3 -m venv .venv && .venv/bin/pip install -r requirements-dev.txt
.venv/bin/python -m uvicorn app.main:app --port 8080     # GET /health

# 3) 平台层（JDK 17 + Maven）
cd ../platform
mvn spring-boot:run                                       # GET /api/v1/health

# 4) 前端
cd ../web
npm install && npm run dev                                # http://localhost:5173
```

## 测试

```bash
cd algo     && .venv/bin/python -m pytest        # 114 项
cd platform && mvn test                          # 17 项（含 H2 集成测试）
cd web      && npm run test && npm run build      # 10 项 + 类型检查/构建
```

## 里程碑

| 里程碑 | 内容 | 状态 |
|---|---|---|
| M1（S1） | 三端骨架 + 模块 A（接入/分级/质量） | 已完成 |
| M2（S2） | PPRL 保密对齐 B1~B6 + 评测 | 待开始 |
| M3（S3） | 弱监督 + Ditto 基线 + GNN + ILP + F1 报告 | 待开始 |
| M4（S4） | 闭环反骗税（回流环/价格异常/三流合一/团伙评分） | 待开始 |
| M5（S5） | 工作台 + MDM + 试点核查 | 待开始 |

## 合规红线

1. 敏感字段不得明文出域：分级规则 + 脱敏（mask/hash/tokenize/drop）+ 明文通道投影断言。
2. 平台层不落业务明文：只存计数、行号、字段名、映射签名与脱敏摘要。
3. 全程审计：导入、映射变更、DP 参数均写入只追加的 `audit_log`。
4. 风险分与对齐结论均须可解释；系统输出仅供人工核查，不自动定罪。