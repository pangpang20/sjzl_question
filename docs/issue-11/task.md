# Issue #11 · Phase A 任务拆解

> 严格 A→E 顺序；本轮只做 Phase A，B–E 另起 PR。

- [ ] T1 文档：`docs/issue-11/spec.md`、`plan.md`、`task.md`
- [ ] T2 算法层六维度
  - [ ] 新增 `QualityDimension`、阈值 `max_staleness_days`、维度汇总计算
  - [ ] `as_dict()` 输出 `dimensions`
  - [ ] 先写失败测试：六维度齐全、时效性过期、准确性/有效性拆分、无时间字段不误报
  - [ ] 实现转绿，回归既有 `test_quality.py` / `test_api.py`
- [ ] T3 平台层阻断
  - [ ] `Models.QualityReport` 与 `Models.QualityDimension` 扩展；`Views`/`ViewBuilder`/`DemoStore` 同步
  - [ ] `DemoRequests.QualityBlockRequest`
  - [ ] `ModuleAService.get/block/unblock` + 审计
  - [ ] `ModuleAController` 三个端点
  - [ ] 先写失败测试：阻断状态/原因/审计、解除、原因必填、查询
  - [ ] 实现转绿
- [ ] T4 前端
  - [ ] `types.ts` / `api/client.ts` 新字段与新方法
  - [ ] `QualityView.vue` 六维度展示 + 阻断/解除 + 原因展示
  - [ ] 新增客户端用例
- [ ] T5 全量验证
  - [ ] `cd algo && pytest -q`
  - [ ] `cd platform && mvn -B test`
  - [ ] `cd web && npm test && npm run build`
- [ ] T6 会话记录 + 提交 + PR + 评论 + A2A QA + tasks complete