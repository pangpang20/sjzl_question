# Issue #9 任务拆解

> 一竖切片一提交，先契约（测试）后实现。所有步骤只读，不改既有操作路径。

## S1 设计文档

- [x] `docs/issue-9/spec.md`、`plan.md`、`task.md`

## S2 后端：样例目录与编排

- [x] `SampleViews`（模块清单 / 模块详情 / 步骤 / 执行结果 DTO）
- [x] `SampleCatalog`（A–E 固定样例输入、步骤说明、预期快照）
- [x] `SampleChainStore` + `SampleService`（chain_id 链路上下文、真实 Service 调用、审计留痕）
- [x] `SampleController`（GET 清单 / GET 模块 / POST 执行一步）

## S3 后端测试

- [x] `SampleApiTest`：未登录 401、无模块读权限 403、未知模块 404
- [x] `SampleApiTest`：A→E 同 chain_id 全链路跑通且上下游衔接一致
- [x] `SampleApiTest`：同一步骤重复执行结果稳定（只读幂等）

## S4 前端：样例组件与接口

- [x] `types.ts` / `api/client.ts` 增加样例类型与接口
- [x] `src/samples/chain.ts`（会话级 chain_id）
- [x] `SampleStepPanel.vue`（示例输入 / 预期 / 实际对照）
- [x] `SampleGuide.vue`（入口、步骤条、一键填入、运行本步、失败提示）

## S5 前端：A–E 视图接入

- [x] A `IngestView`（回填示例导入参数）
- [x] B `PprlView`（回填示例批次参数）
- [x] C `CandidatePairsView`（回填示例判定筛选）
- [x] D `SuspectsView`（回填示例风险分/状态筛选）
- [x] E `ProfileView`（回填示例画像实体）
- [x] 入口默认收起，不改变既有按钮与表单行为

## S6 前端测试

- [x] `SampleGuide.spec.ts`：入口/加载/推进/填入/expected+actual 渲染/失败提示
- [x] `api.spec.ts`：样例接口 URL 与请求方法

## S7 验收

- [x] `cd platform && mvn test` 全绿
- [x] `cd web && npm test` 全绿