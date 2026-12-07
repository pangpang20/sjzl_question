# 算法层（Python 3.11 + FastAPI）

承载模块 A（数据接入/标准化/分类分级/质量）与后续 B（PPRL）、C（ER/GNN）、D（反骗税）。

## 本地启动

```bash
cd algo
python3 -m venv .venv
.venv/bin/pip install -r requirements-dev.txt
.venv/bin/python -m uvicorn app.main:app --host 0.0.0.0 --port 8080 --reload
```

健康检查：`curl -s localhost:8080/health`

## 测试

```bash
cd algo
.venv/bin/python -m pytest
```

## 目录

| 路径 | 内容 |
|---|---|
| `app/a_ingest/` | 多源读取、字段映射、标准化、增量水印、失败行重试、模块 A 流水线 |
| `app/a_governance/` | 字段契约、分类分级规则、脱敏、质量检查与阻断 |
| `app/common/` | 标准字段定义与错误类型 |
| `app/api/` | REST 路由（元数据 / 导入 / 治理） |
| `config/` | 映射配置与分级规则（可配置、带版本签名） |
| `tests/` | 模块 A 契约测试 |

## 接口概览

| 方法 | 路径 | 用途 |
|---|---|---|
| GET | `/health`、`/ready` | 健康/就绪探针 |
| GET | `/api/v1/meta/fields` | 标准字段契约 |
| GET | `/api/v1/meta/sources` | 支持的数据源与映射版本 |
| POST | `/api/v1/meta/mappings/validate` | 校验映射配置 |
| POST | `/api/v1/ingest/run` | 全量/增量导入，返回可定位错误行 |
| POST | `/api/v1/ingest/retry` | 按物理行号重试失败行 |
| POST | `/api/v1/pipeline/standardize` | 导入 → 质量 → 分级 → 脱敏 → 闸门 |
| GET | `/api/v1/classify/ruleset` | 分级规则集（含版本与签名） |
| POST | `/api/v1/quality/check` | 质量检查（逐字段空值率/异常样例） |
| POST | `/api/v1/plaintext/projection` | 明文通道投影（敏感字段未授权即拒绝） |

## 配置项（环境变量）

| 变量 | 默认 | 说明 |
|---|---|---|
| `SJZL_ALGO_MASKING_SALT` | 开发占位 | 脱敏/tokenize 的 HMAC 密钥，**生产必须替换** |
| `SJZL_ALGO_PLAINTEXT_MAX_LEVEL` | `L2` | 允许进入明文通道的最高分级 |
| `SJZL_ALGO_MAX_ERROR_SAMPLES` | `200` | 单次导入返回的错误样例上限 |