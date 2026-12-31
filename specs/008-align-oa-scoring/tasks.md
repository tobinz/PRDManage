---
description: "008 五类 OA 技术支持扣分与当前角色实时核算开发及验收任务"
---

# Tasks: 五类 OA 技术支持扣分与当前角色实时核算

**版本** 1.0.4　**日期** 2026-12-30　**状态** 1.32.1 本地已发布，71/75 项完成。T060/T072 真人复算与 T066/T075 登录后复核见[验收记录](acceptance.md)

**Input** [实施计划](plan.md) · [需求规格](spec.md) · [调研](research.md) · [数据模型](data-model.md) · [接口契约](contracts/reviews.md) · [隔离验证指南](quickstart.md)

**Prerequisites** [项目规范](../../AGENTS.md) · [项目宪章](../../.specify/memory/constitution.md) · [开发及验收矩阵](../../plan/plan-20261230-01-OA节点与当月绩效核算.md)

**Tests** 按规格的独立验收场景及 A01～A18 执行。先写并运行各组回归，记录新增行为的预期失败及既有行为的通过基线。异常必须定位到目标行为，环境故障和跳过不能算通过。

**Organization** 三个故事均为 P1。按节点核算、角色生效、正式当月默认选择的顺序集成。每个故事独立准备数据、校验结果、留存证据。新增或修改设计文档须在同次变更维护版本和修订记录。

## Format

任务按编号执行。标有 `[P]` 的任务在指定批次内可以并行。故事标签对应规格编号。完成后凭证据勾选，缺少证据时保留未完成状态。

## Path Conventions

反引号中的文件路径相对仓库根目录，文档链接相对本文件。后端沿用 Java 21、Spring Boot、MySQL V38 与 Redis，前端沿用 Vue 和 TypeScript。新增文件明确标注。字段以链接所指模型为准，嵌套路径表示来源水位中的 JSON 成员。沿用原接口、表结构和权限边界。

## Phase 1: Setup — 隔离环境与旧版基线

- [X] T001 新建 `specs/008-align-oa-scoring/acceptance.md`，按 `plan/plan-20261230-01-OA节点与当月绩效核算.md` 建立 A01～A18 证据表，标明范围、预期、实际、环境、时间、版次、实跑数、证据位置和未完成原因，初始化为待执行并建版本记录。
- [X] T002 依 `specs/008-align-oa-scoring/quickstart.md` 和 `specs/004-automate-oa-performance/e2e/check-isolation.ps1` 核对工具链、回环端口归属、独立文件根、Redis 前缀及测试库。分别验证空库迁移到 V38、合成 V38 副本启动，禁用真实 OA，确认迁移无核算副作用。
- [X] T003 按 `specs/008-align-oa-scoring/quickstart.md` 与 `specs/007-update-review-scoring/acceptance.md` 运行修改前构建和受影响回归，归档 1.31.1 合成旧版的来源、规则、名单、角色、核定、签批和冻结对照至 `specs/008-align-oa-scoring/acceptance.md`，独立保存失配及跳过项。

**检查点** 专库与浏览器副本互相隔离，可重复加载旧版样本。禁止向业务库写样本或连接真实 OA。

## Phase 2: Foundational — 共用核算上下文与历史兼容

- [X] T004 [P] 在 `prdmanage-backend/src/test/java/com/prdmanage/module/performance/ReviewScoringCutoverIntegrationTest.java` 固化 1、2、1E、2E、3 的已发布样本和缺节点标记的旧水位，断言跨月读取无改写，未发布初始期间正常初始化，未知规则、陌生标记、残缺水位、边界单键缺失及越界均明确失败。
- [X] T005 [P] 在 `prdmanage-backend/src/test/java/com/prdmanage/module/performance/ReviewLiveContractTest.java` 固化既有 GET 只读、标识字符串、分数数值、空总分及错误响应，确认客户端不能以请求参数切换策略。
- [X] T006 新增 `prdmanage-backend/src/main/java/com/prdmanage/module/performance/review/ReviewEvaluationContext.java` 封装按次核算上下文，在 `prdmanage-backend/src/main/java/com/prdmanage/module/performance/review/ReviewPeriodService.java` 分开读取已发布依据与构造目标依据，暂保留原默认选择，区分成绩版次与写入版本，按月份和请求版次解析[首次 008 版次](data-model.md#版次与节点口径)。 字段见 [data-model.md](data-model.md#1-数据归属)（`t_review_period.month`、`t_review_period.revision`、`t_review_period.version`、`t_review_period.rule_version`、`t_review_period.cutoff_date`、`t_review_period.source_watermarks`、`t_review_period.state`、`t_review_refresh.role_seq`），[data-model.md](data-model.md#版次与节点口径)（`t_review_period.source_watermarks.oaNodePolicy`、`t_review_period.source_watermarks.oaNodePolicyFromRevision`）。
- [X] T007 在 `prdmanage-backend/src/main/java/com/prdmanage/module/performance/review/ReviewInputService.java` 和 `prdmanage-backend/src/main/java/com/prdmanage/module/performance/review/ReviewInputMapper.java` 统一水位解析、生成及摘要比较，首次切换生成节点标记和本月起始版次，后续复用已发布边界，兼容原序列化与历史重读。仅通过测试装配提供可复用的 008 目标，供 US1、US2 在独立样本下核算，复跑前两项断言。 字段见 [data-model.md](data-model.md#版次与节点口径)（`t_review_period.source_watermarks.oaNodePolicy`、`t_review_period.source_watermarks.oaNodePolicyFromRevision`），[data-model.md](data-model.md#2-判定口径与证据)（`t_review_period.source_watermarks.cutoff`、`t_review_period.source_watermarks.batches`、`t_review_period.source_watermarks.coverage`、`t_review_period.source_watermarks.ruleVersion`、`t_review_period.source_watermarks.inputDigest`）。

**检查点** 旧版原样读取，隔离样本可以指定目标口径。此阶段不改变业务默认值，不增加对外参数。完成后才能进入用户故事。

## Phase 3: User Story 1 - 员工能逐单核对技术支持扣分（P1，MVP）

**Goal** 先判断节点再计算延期，已排除单即使超期也不扣分。重判已有观察及后续同步，联动调整、个人奖励和组长平均。覆盖 FR-001～FR-005、FR-010 及 FR-007 的汇总部分。

**Independent Test** 固定上海统计日和人员角色，使用 T007 的测试上下文。按 [节点表](data-model.md#节点与日期) 逐条验证 5 个待处理、12 个已完成及每类其他节点。每类各取一条超期已排除和一条先扣后排除，旧单和新同步各跑一轮。每轮 10 单均为 0 天、原扣 0、实扣 0、有效扣分行 0。历史可追溯，个人与组长复算无差额。对应 A01～A09、SC-001、SC-002，复述样本留给 SC-005。

### Tests for User Story 1

- [X] T008 [P] [US1] 在 `prdmanage-backend/src/test/java/com/prdmanage/module/performance/ReviewOaNodeTest.java` 建立 A01～A02 全表参数测试，覆盖 17 个正例、各类其他节点、跨流程同号、编号后空格、制表符、全角空格正例及换行反例、05 D、非图书或无后缀 05D、05 与 05E、售后两种 00 及旧版对照。
- [X] T009 [P] [US1] 在 `prdmanage-backend/src/test/java/com/prdmanage/module/performance/ReviewValidTasksIntegrationTest.java` 加入 A03～A05 两轮各十单、反向再纳入、月初边界、同日完成、未来完成、空计划、非法日、缺完成时间和负责人待核，核对逐单与整月差额。
- [X] T010 [P] [US1] 在 `prdmanage-backend/src/test/java/com/prdmanage/module/performance/ReviewOaBackfillIntegrationTest.java` 构造 A06 无新同步的 05E、00归档、旧别名合并、同批矛盾、错单错源、晚到、失败改写原行、事实复用与证据固定。分别覆盖售前仅刷新原行、售后等值复用、无法还原写入链及已固定日期不受新原文影响，断言不外呼。
- [X] T011 [P] [US1] 在 `prdmanage-backend/src/test/java/com/prdmanage/module/performance/ReviewCoverageIntegrationTest.java` 覆盖核验、显式补采、冻结差异和旧版重读，验证失败及运行中批次不会产生完整结论或改写成绩。
- [X] T012 [P] [US1] 在 `prdmanage-backend/src/test/java/com/prdmanage/module/presales/PresalesOaSyncIntegrationTest.java` 与 `prdmanage-backend/src/test/java/com/prdmanage/module/issue/OaSyncRunIntegrationTest.java` 用本机替身验证四类支持与共用工单的成功观察、失败覆盖、多人同单、节点回退和日期字段来源。
- [X] T013 [P] [US1] 在 `prdmanage-backend/src/test/java/com/prdmanage/module/performance/ReviewAdjustmentWriteIntegrationTest.java` 和 `prdmanage-backend/src/test/java/com/prdmanage/module/performance/ReviewAdjustmentHistoryContractTest.java` 补 A07 的 SET、RESTORE、排除再入、同单不同人员、旧 inputId 拒写、旧核定可追溯及越权无残留。
- [X] T014 [P] [US1] 在 `prdmanage-backend/src/test/java/com/prdmanage/module/performance/review/ReviewScoringV3Test.java` 和 `prdmanage-backend/src/test/java/com/prdmanage/module/performance/ReviewLeaderAverageIntegrationTest.java` 补 A08 计划缺失、在途实扣、免扣、奖励阈值与上限、20 分项、组长参与人及先后取整对照。
- [X] T015 [P] [US1] 在 `prdmanage-backend/src/test/java/com/prdmanage/module/performance/ReviewAdjustmentReadContractTest.java` 和 `prdmanage-backend/src/test/java/com/prdmanage/module/performance/MonthlyReviewIntegrationTest.java` 补 A09 列表、个人、SUPPORT 依据、调整列表及详情同版对账，覆盖 FULL、LIMITED、404 与受限字段。

### Implementation for User Story 1

#### 节点识别与日期核算

- [X] T016 [US1] 按 `specs/008-align-oa-scoring/quickstart.md` 分套件运行 T008～T015，保存新旧判定差异和预期失败。再在 `prdmanage-backend/src/main/java/com/prdmanage/module/performance/review/ReviewOaEvidence.java` 分离原版与 008 匹配，按流程和完整节点解析，仅忽略首尾空白及完整编号与名称之间的横向空白，处理旧 WORKING、DONE、UNASSIGNED 双向变化及多行冲突。 字段见 [data-model.md](data-model.md#1-数据归属)（`t_review_oa_fact.node_name`、`t_review_oa_fact.quality`），[data-model.md](data-model.md#节点与日期)（`COM04.NODENAME`、`SER01.NODENAME`、`BSAL05.NODENAME`、`BSCM04.NODENAME`、`SER02.NODENAME`）。
- [X] T017 [P] [US1] 在 `prdmanage-backend/src/main/java/com/prdmanage/module/performance/review/ReviewTaskSelection.java` 按节点、证据、月份的顺序决定纳入、排除、待核，在 `prdmanage-backend/src/main/java/com/prdmanage/module/performance/review/ReviewOverdueRules.java` 只对适用输入计算本月自然日和原扣。按 A04 复核 12 月 10 日到期、13 日在途和 12 日完成分别为 1.5 与 1 分。 字段见 [data-model.md](data-model.md#1-数据归属)（`t_review_input.planned_on`、`t_review_input.completed_on`、`t_review_input.overdue_days`、`t_review_input.state`、`t_review_input.reason`）。
- [X] T018 [P] [US1] 在 `prdmanage-backend/src/main/java/com/prdmanage/module/performance/review/ReviewOaFactMapper.java` 的观察写入和最新批次查询中统一上海截止边界及成功批次选择，区分观察批次与复用事实，保留新观察的原始处理凭据及负责人。 字段见 [data-model.md](data-model.md#1-数据归属)（`t_review_observation.workflow_type`、`t_review_observation.run_id`、`t_review_observation.danh`、`t_review_oa_fact.id`、`t_review_oa_fact.source_id`、`t_review_oa_fact.owner_ids`、`t_review_oa_fact.digest`），[data-model.md](data-model.md#既有字段约束)（`t_review_observation.fact_id`、`t_oa_sync_run.status`、`t_oa_sync_run.finished_at`、`t_presales_oa_sync_run.status`、`t_presales_oa_sync_run.finished_at`）。
- [X] T019 [US1] 新增 `prdmanage-backend/src/main/java/com/prdmanage/module/performance/review/ReviewOaEvidenceResolver.java` 按节点表解析各流程唯一完成字段和计划字段，校验可信时间、预计日状态及最近可信值沿用条件，区分正常空值与异常，禁止申请日加七天及以其他时间代填。 字段见 [data-model.md](data-model.md#1-数据归属)（`t_review_oa_fact.completion_field`、`t_review_oa_fact.completed_at`、`t_review_oa_fact.plan_on`、`t_review_oa_fact.expected_state`），[data-model.md](data-model.md#节点与日期)（`COM04.JIHUAWCRQ`、`COM04.TJRQ02`、`SER01.YUJWCRQ`、`SER01.TJRQ05D`、`BSAL05.JIHRJDZRQ`、`BSAL05.TIJSJ`、`BSCM04.YUJWCRQ`、`BSCM04.SHIJWCRQ`、`SER02.YUJWCRQ`、`SER02.TJRQ05`）。
- [X] T020 [US1] 在 `prdmanage-backend/src/main/java/com/prdmanage/module/performance/review/ReviewOaFactMapper.java` 和 `prdmanage-backend/src/main/java/com/prdmanage/module/performance/review/ReviewOaEvidenceResolver.java` 批量核实旧原行与类型、单号、来源 ID、节点、成功观察链和时间窗的对应关系。按[同批证据](data-model.md#同批证据)分别验证售前补充写入与售后等值复用，检查全部可能覆盖原行的后续写入，包含失败、运行中及截止后批次。无法证明时保留待核原因。 字段见 [data-model.md](data-model.md#既有字段约束)（`t_presales_oa_source.raw_rows`），[data-model.md](data-model.md#1-数据归属)（`t_review_oa_fact.source_id`、`t_review_oa_fact.node_name`、`t_review_observation.workflow_type`、`t_review_observation.danh`、`t_review_observation.run_id`），[data-model.md](data-model.md#节点与日期)（`COM04.DANH`、`SER01.DANH`、`BSAL05.DANH`、`BSCM04.DANH`、`SER02.DANH`）。
- [X] T021 [US1] 在 `prdmanage-backend/src/main/java/com/prdmanage/module/performance/review/ReviewInputService.java` 与 `prdmanage-backend/src/main/java/com/prdmanage/module/performance/review/ReviewInputMapper.java` 固定当版证据、处理日期、原因和摘要，只在同口径、同事实、同一观察下复用已核定的结论，升级时重判原口径的旧分类，仅凭新的成功观察更新。保留排除输入，按人分配并去重，运维双入口共用来源。 字段见 [data-model.md](data-model.md#1-数据归属)（`t_review_input.month`、`t_review_input.revision`、`t_review_input.source_type`、`t_review_input.source_key`、`t_review_input.fact_id`、`t_review_input.source_version`、`t_review_input.planned_on`、`t_review_input.completed_on`、`t_review_input.state`、`t_review_input.reason`），[data-model.md](data-model.md#既有字段约束)（`t_review_owner.user_id`），[data-model.md](data-model.md#2-判定口径与证据)（`t_review_period.source_watermarks.inputDigest`）。
- [X] T022 [US1] 按 `specs/008-align-oa-scoring/quickstart.md` 分既有观察与新同步两轮执行 A01、A02、A04、A05。对 A03 仅预检 10 单的节点排除和延期天数，原扣、实扣、清单和追溯留待 T029，A03 保持待验收。将独立节点和延期结果记入 `specs/008-align-oa-scoring/acceptance.md`。

#### 既有数据、核定及页面对账

- [X] T023 [P] [US1] 在 `prdmanage-backend/src/main/java/com/prdmanage/module/performance/review/ReviewCoverageMapper.java`、`prdmanage-backend/src/main/java/com/prdmanage/module/performance/review/ReviewCoverageReconciler.java` 和 `prdmanage-backend/src/main/java/com/prdmanage/module/performance/review/ReviewOaBackfillService.java` 复用对应期间口径处理覆盖核验、补采重判及冻结差异，保持原入口权限，复跑 A06。 字段见 [data-model.md](data-model.md#1-数据归属)（`t_review_oa_fact.quality`、`t_review_input.state`、`t_review_input.reason`），[data-model.md](data-model.md#2-判定口径与证据)（`t_review_period.source_watermarks.coverage`），[data-model.md](data-model.md#版次与节点口径)（`t_review_period.source_watermarks.oaNodePolicy`）。
- [X] T024 [P] [US1] 在 `prdmanage-backend/src/main/java/com/prdmanage/module/performance/review/ReviewAdjustmentChangeMapper.java` 和 `prdmanage-backend/src/main/java/com/prdmanage/module/performance/review/ReviewAdjustmentDecision.java` 按归属定位最近核定，处理已排除、原扣归零、恢复和再入后核定上限，保留原变更。 字段见 [data-model.md](data-model.md#既有字段约束)（`t_review_adjustment_change.month`、`t_review_adjustment_change.user_id`、`t_review_adjustment_change.indicator`、`t_review_adjustment_change.source_type`、`t_review_adjustment_change.source_key`、`t_review_adjustment_change.operation`、`t_review_adjustment_change.fixed_deduction`），[data-model.md](data-model.md#1-数据归属)（`t_review_task.adjustment_change_id`、`t_review_task.effective_deduction`）。
- [X] T025 [US1] 在 `prdmanage-backend/src/main/java/com/prdmanage/module/performance/review/ReviewRevisionMapper.java` 与 `prdmanage-backend/src/main/java/com/prdmanage/module/performance/review/MonthlyReviewScorer.java` 统一有效任务关联、N/M/D、个人分与组长贡献，刷新后撤销已排除单的全部影响。对照 35 单主项 52 分及产品研发原有规则。 字段见 [data-model.md](data-model.md#1-数据归属)（`t_review_sheet.month`、`t_review_sheet.user_id`、`t_review_sheet.revision`、`t_review_task.effective_deduction`），[data-model.md](data-model.md#既有字段约束)（`t_review_line.score`、`t_review_sheet.total`）。
- [X] T026 [US1] 在 `prdmanage-backend/src/main/java/com/prdmanage/module/performance/review/ReviewAdjustmentService.java` 和 `prdmanage-backend/src/main/java/com/prdmanage/module/performance/review/ReviewAdjustmentQueryMapper.java` 对齐列表、详情与核定写入的有效输入判定，保留免至零的恢复入口，拒绝已排除和旧版目标。 字段见 [data-model.md](data-model.md#1-数据归属)（`t_review_input.revision`、`t_review_input.state`、`t_review_input.source_key`、`t_review_task.adjustment_change_id`、`t_review_task.effective_deduction`）。
- [X] T027 [US1] 在 `prdmanage-backend/src/main/java/com/prdmanage/module/performance/review/ReviewAdjustmentHistoryMapper.java` 和 `prdmanage-backend/src/main/java/com/prdmanage/module/performance/review/ReviewEvidenceMapper.java` 按实际证据版次选择边界前后的节点口径，从同版快照读取历史、当前依据和贡献明细，核对受限可见性与技术支持原单只读入口，确保旧变更不串到新输入。 字段见 [data-model.md](data-model.md#1-数据归属)（`t_review_input.source_type`、`t_review_input.source_key`、`t_review_input.fact_id`、`t_review_input.revision`、`t_review_sheet.user_id`、`t_review_sheet.revision`），[data-model.md](data-model.md#版次与节点口径)（`t_review_period.source_watermarks.oaNodePolicy`、`t_review_period.source_watermarks.oaNodePolicyFromRevision`）。
- [X] T028 [US1] 新建 `specs/008-align-oa-scoring/e2e/scores-008.spec.ts` 并用隔离测试上下文加载已发布的 008 样本并接入浏览器验证，按同一账号、员工、版次比对四处结果及原单。仅针对复现的差异修正 `prdmanage-frontend/src/views/performance/review/ReviewEvidenceDrawer.vue` 和 `prdmanage-frontend/src/views/performanceAdjustment/ReviewAdjustmentDetail.vue` 的显示，页面不重算。 字段见 [data-model.md](data-model.md#1-数据归属)（`t_review_input.planned_on`、`t_review_input.completed_on`、`t_review_input.overdue_days`、`t_review_task.effective_deduction`）。
- [X] T029 [US1] 按 `specs/008-align-oa-scoring/quickstart.md` 在 T024～T028 完成后完整验收 A03，并复验 A01～A09 的其他场景，记录 10 单 × 2 轮的排除前后天数、原扣、实扣、有效行数、再纳入、历史及组长差额至 `specs/008-align-oa-scoring/acceptance.md`，核实无业务原文或受保护成绩变化。

**检查点** A01～A09 可在不改正式默认选择、不等待角色变更的情况下单独复验。

## Phase 4: User Story 2 - 调岗后立即按当前绩效角色核算（P1）

**Goal** 区分人员月初归属与当前计分角色，确保角色变更同步影响全月得分、两组平均及权限。覆盖 FR-006、FR-007、FR-010。沿用已满足要求的实现，只修复有复现证据的差异。

**Independent Test** 在独立角色样本上固定来源与时间，角色管理、用户详情各设支持组员、支持组长、研发组员、研发组长并取消。169 人及至少 170 条有效明细下，10 次分别计时，两组复算差额为 0，旧权限立即失效。对应 A10～A12、SC-003 及 SC-004 的权限部分。

### Tests for User Story 2

- [X] T030 [P] [US2] 在 `prdmanage-backend/src/test/java/com/prdmanage/module/performance/ReviewRoleContractTest.java` 覆盖 members、changes 的按月读取与批量保存，验证空角色撤销、重复人员、1～100 人边界、版本冲突、过期上下文、幂等重试与 403、409、422。
- [X] T031 [P] [US2] 在 `prdmanage-backend/src/test/java/com/prdmanage/module/performance/ReviewRosterIntegrationTest.java` 补 A11 月中初配、跨组、升降、撤销补配、历史与未来安排，分别断言月初范围、计分角色、两组贡献和人工事项适用性。
- [X] T032 [P] [US2] 在 `prdmanage-backend/src/test/java/com/prdmanage/module/performance/ReviewRefreshIntegrationTest.java` 验证连续与批量变更、写入失败、刷新中再次变更、跨月、失败后恢复，检查信号事务、最新序号和旧版提示。
- [X] T033 [P] [US2] 在 `prdmanage-backend/src/test/java/com/prdmanage/module/performance/ReviewAdjustmentScopeContractTest.java` 和 `prdmanage-backend/src/test/java/com/prdmanage/module/performance/ReviewAdjustmentConcurrencyTest.java` 验证 A12 调岗后旧组长在发布前立即失权、原列表和个人表均拒写、其他组不可借旧请求越权。
- [X] T034 [P] [US2] 基于 `specs/005-apply-monthly-roles/e2e/monthly-roles.sql` 新建 `specs/008-align-oa-scoring/e2e/monthly-008.sql`，仅对独占浏览器副本的合成批次 994201 补足可信预计日和 expected_state，核实 169 人、至少 170 条有效明细，独立复算四类角色及未分配样本。 字段见 [data-model.md](data-model.md#1-数据归属)（`t_review_oa_fact.plan_on`、`t_review_oa_fact.expected_state`、`t_review_observation.run_id`）。
- [X] T035 [US2] 参考 `specs/005-apply-monthly-roles/e2e/role-entries.spec.ts`、`specs/005-apply-monthly-roles/e2e/role-latency.spec.ts` 和 `specs/005-apply-monthly-roles/e2e/role-access.spec.ts` 新建 `specs/008-align-oa-scoring/e2e/role-008.spec.ts`，接入 `prdmanage-backend/src/test/java/com/prdmanage/module/performance/ReviewRoleClockIntegrationTest.java` 的独立 008 选择，覆盖双入口、关闭后恢复、旧响应、批量、连续变更和跨月，单独输出计时记录并保留 005 基线。
- [X] T036 [US2] 按 `specs/008-align-oa-scoring/quickstart.md` 先跑 A10～A12，将两入口提交、目标名单、发布名单和页面呈现的差异记录到 `specs/008-align-oa-scoring/acceptance.md`，标出已满足要求的路径。

### Implementation for User Story 2

- [X] T037 [US2] 核对 `prdmanage-backend/src/main/java/com/prdmanage/module/performance/review/ReviewAssignmentMapper.java`、`prdmanage-backend/src/main/java/com/prdmanage/module/performance/review/ReviewRoleController.java` 和 `prdmanage-backend/src/main/java/com/prdmanage/module/performance/review/ReviewRoleService.java`，对复现偏差修正当前生效月、最新分配含撤销、未来安排、幂等和批量原子保存，确保角色变更和刷新信号同事务。 字段见 [data-model.md](data-model.md#1-数据归属)（`t_review_assignment.user_id`、`t_review_assignment.effective_month`、`t_review_assignment.role_id`、`t_review_assignment.version`、`t_review_refresh.role_seq`）。
- [X] T038 [P] [US2] 核对 `prdmanage-backend/src/main/java/com/prdmanage/module/performance/review/ReviewMembershipMapper.java` 与 `prdmanage-backend/src/main/java/com/prdmanage/module/performance/review/ReviewMembershipService.java` 的有效角色选择和月初人员范围，按差异修正整月名单，保留无角色应考人的待核原因及人事归属历史。 字段见 [data-model.md](data-model.md#既有字段约束)（`t_review_member.month`、`t_review_member.user_id`、`t_review_member.role_id`），[data-model.md](data-model.md#1-数据归属)（`t_review_assignment.effective_month`、`t_review_assignment.role_id`）。
- [X] T039 [P] [US2] 核对 `prdmanage-frontend/src/views/system/role/ReviewMembers.vue`、`prdmanage-frontend/src/views/system/role/ReviewRoles.vue` 与 `prdmanage-frontend/src/views/system/UserRoleSection.vue` 的共用提交、服务器当前月和未来安排显示，按复现结果修正保存回执、撤销及过期提示，禁止代发手工核算。 字段见 [data-model.md](data-model.md#1-数据归属)（`t_review_assignment.effective_month`、`t_review_assignment.role_id`、`t_review_assignment.version`）。
- [X] T040 [US2] 核对 `prdmanage-backend/src/main/java/com/prdmanage/module/performance/review/ReviewTemplates.java`、`prdmanage-backend/src/main/java/com/prdmanage/module/performance/review/ReviewRevisionMapper.java` 和 `prdmanage-backend/src/main/java/com/prdmanage/module/performance/review/ReviewRefreshInputs.java`，按最新角色重建全月模板、适用事项、基础分和主营奖励，复算原组与新组的成员、组长及总分，修正实测偏差。 字段见 [data-model.md](data-model.md#既有字段约束)（`t_review_sheet.role_id`、`t_review_sheet.total`、`t_review_line.score`、`t_review_line.bonus`、`t_review_event.sheet_id`），[data-model.md](data-model.md#1-数据归属)（`t_review_sheet.revision`）。
- [X] T041 [US2] 在 `prdmanage-backend/src/main/java/com/prdmanage/module/performance/review/ReviewRefreshMapper.java`、`prdmanage-backend/src/main/java/com/prdmanage/module/performance/review/ReviewRefreshService.java` 和 `prdmanage-backend/src/main/java/com/prdmanage/module/performance/review/ReviewRefreshStatusService.java` 核对待执行、运行、成功、阻断和失败状态，修正丢失变更或过早报告已更新的路径，失败恢复时读取最新输入。 字段见 [data-model.md](data-model.md#1-数据归属)（`t_review_refresh.role_seq`、`t_review_refresh.applied_role_seq`、`t_review_refresh.attempt_seq`、`t_review_refresh.published_revision`），[data-model.md](data-model.md#既有字段约束)（`t_review_refresh.state`）。
- [X] T042 [US2] 核实 `prdmanage-backend/src/main/java/com/prdmanage/module/performance/review/ReviewAccessStamp.java` 和 `prdmanage-backend/src/main/java/com/prdmanage/module/performance/review/ReviewAdjustmentAccess.java` 的实时范围与同版授权，按 A12 修正旧权限撤销、组长范围及读写复查。 字段见 [data-model.md](data-model.md#1-数据归属)（`t_review_assignment.role_id`、`t_review_assignment.effective_month`、`t_review_sheet.revision`），[data-model.md](data-model.md#既有字段约束)（`t_review_sheet.role_id`）。
- [X] T043 [US2] 沿 `prdmanage-frontend/src/api/monthlyReview.ts`、`prdmanage-frontend/src/views/performance/review/reviewRefresh.ts`、`prdmanage-frontend/src/views/performance/review/MonthlyReviewView.vue`、`prdmanage-frontend/src/views/performance/review/MonthlyReviewSheet.vue`、`prdmanage-frontend/src/views/performance/review/ReviewEvidenceDrawer.vue` 和 `prdmanage-frontend/src/views/performanceAdjustment/useAdjustmentList.ts` 核查前台恢复、权限戳和版次变化。修复可复现的旧响应回填、残留详情和状态提示问题。 字段见 [data-model.md](data-model.md#1-数据归属)（`t_review_period.revision`、`t_review_period.version`、`t_review_refresh.attempt_seq`、`t_review_refresh.published_revision`）。
- [X] T044 [US2] 按 `specs/008-align-oa-scoring/quickstart.md` 串行跑 A10～A12 和 boundary，在 `specs/008-align-oa-scoring/acceptance.md` 逐次登记最后保存 t0、对应发布 t1、正确结果或具体待核首次可见 t2。两个入口各四角色加撤销共 10 次均须 t2−t0 ≤ 60 秒，另记批量、连续、跨月、原组失权与两组复算结果。

**检查点** 不靠手工核算或重开页面重置时钟。旧值、等待动画、仅后台发布均不计作结果可见。通过的既有路径用回归证据结项。

## Phase 5: User Story 3 - 当月默认使用最新核算方案（P1）

**Goal** 已正式启用且到期的本月自动使用最新方案，保留手工与历史授权、签批和冻结保护。覆盖 FR-008、FR-009，以及 FR-007、FR-010 的并发与一致性要求。

**Independent Test** 从三份独立合成快照分别启动，移除测试口径注入。比较相同来源、角色和截止日的手工与自动结果，分差为 0。验证同日升级一次、后续稳定、未授权写入和受保护结果变化均为 0。对应 A13～A16、SC-004 及 SC-003 的恢复部分。

### Tests for User Story 3

- [X] T045 [P] [US3] 在 `prdmanage-backend/src/test/java/com/prdmanage/module/performance/ReviewScoringCutoverIntegrationTest.java` 补 A13 正式未登记、旧方案、已用规则 3 有无标记、遗留启动参数、同日同源升级和跨月保持，分开核对手工与自动结果，验证边界仅随首次成功发布写入，失败重试和重复核对不漂移。
- [X] T046 [P] [US3] 在 `prdmanage-backend/src/test/java/com/prdmanage/config/BackgroundJobConfigurationTest.java` 和 `prdmanage-backend/src/test/java/com/prdmanage/module/performance/ReviewRefreshJobTest.java` 补 A14 未启用、仅预置、未来启用、显式停调度、仅迁移、无个人核算权限及只读预览场景。
- [X] T047 [P] [US3] 在 `prdmanage-backend/src/test/java/com/prdmanage/module/performance/ReviewFreezeIntegrationTest.java` 和 `prdmanage-backend/src/test/java/com/prdmanage/module/performance/ReviewAdjustmentEventIntegrationTest.java` 补 A15 历史原版读写、冻结、无授权回算、按人按月授权、旧版调整与整组保存，按第 35、36、37 版追溯切换前、首次切换和后续调整的同单依据，断言拒绝时无写入残留。
- [X] T048 [P] [US3] 在 `prdmanage-backend/src/test/java/com/prdmanage/module/performance/ReviewLeaderAverageIntegrationTest.java` 验证已签字或批准的个人、组长参与人或贡献变化但取整后同分的保护，覆盖其他未受影响成员的合法补录。
- [X] T049 [P] [US3] 在 `prdmanage-backend/src/test/java/com/prdmanage/module/performance/ReviewRefreshIntegrationTest.java` 和 `prdmanage-backend/src/test/java/com/prdmanage/module/performance/ReviewSourceBoundaryTest.java` 注入 A16 发布前角色变化、新批次、跨日跨月、并发重试、事务失败及重启，断言旧候选不发布且无重复扣分。

### Implementation for User Story 3

- [X] T050 [US3] 按 `specs/008-align-oa-scoring/quickstart.md` 先复现 A13～A16 的差异。在 `prdmanage-backend/src/main/java/com/prdmanage/module/performance/review/ReviewExpectedMonthInitializer.java` 和 `prdmanage-backend/src/main/java/com/prdmanage/module/performance/review/ReviewRuleSet.java` 隔离旧登记及启动参数对正式当月的影响，保留登记值、审计与预计日期生效规则，禁止自动切换旧系统。 字段见 [data-model.md](data-model.md#1-数据归属)（`t_review_cutover.state`、`t_review_cutover.activation_month`、`t_review_cutover.scoring_from_month`、`t_review_cutover.expected_from_month`）。
- [X] T051 [US3] 在 `prdmanage-backend/src/main/java/com/prdmanage/module/performance/review/ReviewPeriodService.java` 落实当月目标、原版复核和显式历史核算三条选择路径。正式到期本月默认规则 3 与 008，旧月按原授权和原月规则，按本月首次 008 版次还原各版节点口径，已发布 008 跨月不降级，未知口径拒绝。 字段见 [data-model.md](data-model.md#1-数据归属)（`t_review_period.month`、`t_review_period.state`、`t_review_period.rule_version`、`t_review_period.cutoff_date`），[data-model.md](data-model.md#版次与节点口径)（`t_review_period.source_watermarks.oaNodePolicy`、`t_review_period.source_watermarks.oaNodePolicyFromRevision`）。
- [X] T052 [US3] 在 `prdmanage-backend/src/main/java/com/prdmanage/module/performance/review/ReviewRefreshInputs.java` 和 `prdmanage-backend/src/main/java/com/prdmanage/module/performance/review/ReviewInputService.java` 将节点口径和本月稳定边界纳入水位比较，节点判定结果纳入输入指纹，手工与自动共用候选依据，验证同日旧水位仅升级一次、相同输入复核不反复升版。 字段见 [data-model.md](data-model.md#版次与节点口径)（`t_review_period.source_watermarks.oaNodePolicy`、`t_review_period.source_watermarks.oaNodePolicyFromRevision`），[data-model.md](data-model.md#2-判定口径与证据)（`t_review_period.source_watermarks.ruleVersion`、`t_review_period.source_watermarks.inputDigest`、`t_review_period.source_watermarks.cutoff`、`t_review_period.source_watermarks.batches`、`t_review_period.source_watermarks.coverage`）。
- [X] T053 [P] [US3] 在 `prdmanage-backend/src/main/java/com/prdmanage/module/performance/review/ReviewPreviewService.java` 和 `prdmanage-backend/src/main/java/com/prdmanage/module/performance/review/ReviewRefreshStatusService.java` 区分只读预览、原版与目标版，未应用角色或策略落后时返回可解释的状态，保持 GET 无副作用。 字段见 [data-model.md](data-model.md#既有字段约束)（`t_review_refresh.state`），[data-model.md](data-model.md#1-数据归属)（`t_review_refresh.role_seq`、`t_review_refresh.applied_role_seq`、`t_review_period.revision`）。
- [X] T054 [P] [US3] 在 `prdmanage-backend/src/main/java/com/prdmanage/module/performance/review/ReviewSheetMapper.java` 和 `prdmanage-backend/src/main/java/com/prdmanage/module/performance/review/ReviewFreezeService.java` 校验个人及组长签批指纹、冻结前原版来源与完整性，拒绝影响受保护依据的发布，保留未涉及人员的合法操作。 字段见 [data-model.md](data-model.md#既有字段约束)（`t_review_sheet.state`、`t_review_sheet.rule_version`、`t_review_sheet.self_confirmation`、`t_review_sheet.approval`），[data-model.md](data-model.md#1-数据归属)（`t_review_sheet.revision`、`t_review_period.state`、`t_review_period.version`）。
- [X] T055 [US3] 在 `prdmanage-backend/src/main/java/com/prdmanage/module/performance/review/MonthlyReviewService.java`、`prdmanage-backend/src/main/java/com/prdmanage/module/performance/review/ReviewWriteGuard.java` 与 `prdmanage-backend/src/main/java/com/prdmanage/module/performance/review/ReviewAdjustmentService.java` 统一手工核算、个人事项、调整保存的权限及版次检查。已发布历史月保留分人分月授权，旧依据写入冲突时要求刷新，禁止隐式升级或代签批，合法调整保留首次 008 版次。 字段见 [data-model.md](data-model.md#1-数据归属)（`t_review_period.month`、`t_review_period.version`、`t_review_period.revision`、`t_review_task.adjustment_change_id`），[data-model.md](data-model.md#既有字段约束)（`t_review_sheet.version`、`t_review_sheet.role_id`），[data-model.md](data-model.md#版次与节点口径)（`t_review_period.source_watermarks.oaNodePolicy`、`t_review_period.source_watermarks.oaNodePolicyFromRevision`）。
- [X] T056 [US3] 在 `prdmanage-backend/src/main/java/com/prdmanage/module/performance/review/ReviewRefreshJob.java` 和 `prdmanage-backend/src/main/java/com/prdmanage/module/performance/review/ReviewRefreshService.java` 接入正式当月默认选择，保留调度开关及停用边界，自动任务不依赖个人 CALCULATE、不扩权、不发起审批、补采或历史核算。 字段见 [data-model.md](data-model.md#1-数据归属)（`t_review_cutover.state`、`t_review_cutover.activation_month`、`t_review_refresh.attempt_seq`），[data-model.md](data-model.md#既有字段约束)（`t_review_refresh.state`）。
- [X] T057 [US3] 在 `prdmanage-backend/src/main/java/com/prdmanage/module/performance/review/ReviewSourceLock.java`、`prdmanage-backend/src/main/java/com/prdmanage/module/performance/review/ReviewRefreshService.java`、`prdmanage-backend/src/main/java/com/prdmanage/module/performance/review/MonthlyReviewService.java` 和 `prdmanage-backend/src/main/java/com/prdmanage/module/performance/review/ReviewPublicationMapper.java` 统一发布及无变化路径的末次复验，在来源锁内复查日期、原行归属与观察链、名单、序号与基版，在期间锁内原子保留首次 008 版次，失效候选重新排队，保证发布、幂等回执与成功审计同事务。 字段见 [data-model.md](data-model.md#1-数据归属)（`t_review_period.revision`、`t_review_period.version`、`t_review_period.cutoff_date`、`t_review_period.source_watermarks`、`t_review_refresh.role_seq`、`t_review_refresh.applied_role_seq`、`t_review_refresh.attempt_seq`、`t_review_refresh.published_revision`），[data-model.md](data-model.md#既有字段约束)（`t_review_refresh_log.attempt_seq`、`t_review_write_request.request_id`），[data-model.md](data-model.md#版次与节点口径)（`t_review_period.source_watermarks.oaNodePolicy`、`t_review_period.source_watermarks.oaNodePolicyFromRevision`）。
- [X] T058 [US3] 按 `specs/008-align-oa-scoring/quickstart.md` 完成 A13～A16 的三环境、同月三版核对、历史权限、签批保护、失败重启和副本回退演练，停止写入和后台刷新后验证旧版依据可读，将分差、拒绝前后计数及恢复证据写入 `specs/008-align-oa-scoring/acceptance.md`。

**检查点** 默认采用最新方案无需额外登记。未授权回算、自动回算往月、隐式评定、反馈、确认、批准和冻结均为 0 次。

## Phase 6: Polish & Cross-Cutting Concerns — 统一验收与本地交付

- [X] T059 按 `specs/008-align-oa-scoring/quickstart.md` 和 `specs/007-update-review-scoring/acceptance.md` 执行前后端构建、绩效专库合并回归、受影响同步套件及独占浏览器全流程，使用最终默认路径重跑 A01～A16，核对实跑数、跳过项及两轮计分清单并更新 `specs/008-align-oa-scoring/acceptance.md`。
- [ ] T060 安排员工从正常页面分别复述售前 05E 与售后归档的证据和分数，组长复算一次调岗差异。在 `specs/008-align-oa-scoring/acceptance.md` 分开登记 A17 三例脱敏结果，未参加或未复算保持待验收。
- [X] T061 [P] 更新 `design/model.md` 和 `design/数据库设计.md` 的现有实体关系、水位标记、证据保留和 V38 兼容性，分别递增版本并追加修订记录。
- [X] T062 [P] 更新 `design/详细设计.md` 和 `design/总体设计.md` 的节点判定、角色生效、默认选择、权限、保护与恢复流程，分别递增版本并追加修订记录。
- [X] T063 [P] 按 A18 同步递增 `prdmanage-backend/pom.xml`、`prdmanage-frontend/package.json` 和 `prdmanage-frontend/package-lock.json` 的应用版本，填写 releaseInfo 的实际发布时间与更新简要，核对三处同版。
- [X] T064 按 `specs/008-align-oa-scoring/quickstart.md` 复核 1.31.1 旧包、配置、附件及数据备份可恢复，确认当前实例、端口、未保护当月影响范围与保护测试结果。记录发布前基线至 `specs/008-align-oa-scoring/acceptance.md`，排除测试凭据、历史授权与调度覆盖项。
- [X] T065 核对 `deploy/publish-local.py` 的运行环境后，在仓库根执行 `python3 deploy/publish-local.py` 本地发布，核对工作区重启、运行包和版本，确认仅本进程 OA 定时执行关闭、月考自动刷新开启，保留持久配置。
- [ ] T066 按 A18 从登录页和已授权工作区打开 `prdmanage-frontend/src/components/common/ReleaseInfo.vue` 版本弹窗，对照发布时间和简要，只读核对默认方案、同版成绩、当月变化及受保护范围，记录实际可验证结果到 `specs/008-align-oa-scoring/acceptance.md`。
- [X] T067 依 `specs/008-align-oa-scoring/quickstart.md` 停止本轮测试进程及子进程，核对端口释放，仅清理归属明确的本轮临时资源。核对 release/ 中当前版和最近一个历史版，保留必要回退备份及验收证据。
- [X] T068 按证据核销 `plan/plan-20261230-01-OA节点与当月绩效核算.md`、`specs/008-align-oa-scoring/acceptance.md` 和 `specs/008-align-oa-scoring/tasks.md`，汇总 A01～A18 的执行状态、实际差异、风险及未完成项，按项目规范同步递增修改文档的版本并追加修订记录。

**交付范围** A17 对应 SC-005，A18 对应 SC-004。只做本地交付。不得执行外部部署、真实 OA 补采、旧系统切换或业务历史回算。若需回退，先停写及后台发布并在副本核实兼容性，不得直接让旧程序对新版水位自动刷新。

## Dependencies & Execution Order

```text
T001–T003 → T004–T007 → US1 (T008–T022 → T023–T029)
                      → US2 (T030–T044，集成采用 US1 已核定的计分结果)
                      → US3 (T045–T058，集成前合并 US1、US2)
US1 + US2 + US3 → T059–T068
```

- 先完成共用基础，再依次集成 US1 → US2 → US3。各故事可用独立固定样本复验，避免依赖上一轮测试留下的业务数据。
- 故事内按测试、领域判定、服务与接口、页面、独立验收推进。共享的 ReviewPeriodService、ReviewInputService、ReviewRevisionMapper、ReviewRefreshService 和同一测试类按任务编号串行合并。
- 同一行的并行任务须等该行前置完成，各行完成后继续按编号执行。并行仅限不同文件的编写，专库写入、受控时钟、发布及共用证据登记均串行执行。

| 前置完成 | 允许并行 | 合并后继续 |
| --- | --- | --- |
| T003 | T004、T005 | T006 |
| T007 | T008～T015 | T016 |
| T016 | T017、T018 | T019 |
| T022 | T023、T024 | T025 |
| T029 | T030～T034 | T035 |
| T037 | T038、T039 | T040 |
| T044 | T045～T049 | T050 |
| T052 | T053、T054 | T055 |
| T060 | T061～T063 | T064 |

## Parallel Example: User Story 1

T016 完成后，T017 处理节点排除及延期，T018 处理成功观察的选择。T019～T021 统一接入日期和旧单证据。

## Parallel Example: User Story 2

T037 完成后，T038 核查后端当月角色，T039 核查两个角色设置入口。合并后再验证完整计分与权限刷新。

## Parallel Example: User Story 3

T052 完成后，T053 处理预览与状态提示，T054 处理签批指纹和冻结校验。合并后统一检查写入及发布。

## Implementation Strategy

1. **最小可验收范围** 为 T001～T029。先在 T022 复核五类节点和日期，再在 T029 验收撤扣、奖励、历史及页面一致性。此时保持隔离运行。
2. **增量集成** 在 T044 完成双入口计时，再由 T058 验证默认方案、历史、保护和回退。沿用四类角色、七类指标及权重，保留既有产品研发来源和人工事项规则。
3. **交付** 在最终默认配置下复验，逐项登记真人结论和本地发布证据。保护与回退演练通过后才切换本地实例，不以模拟操作替代真人确认。

## 版本与修订记录

| 版本 | 日期 | 修订内容 |
| --- | --- | --- |
| 1.0.0 | 2026-12-30 | 按三项 P1 用户故事拆分 68 项任务，映射 18 项验收、并行批次与本地交付条件。 |
| 1.0.1 | 2026-12-30 | 细化版次追溯与同批证据测试、字段引用、A03 分段验收和旧版保护，保留任务编号。 |
| 1.0.2 | 2026-12-30 | 记录 008 实施、独立验证和本地发布进度，保留真人验收待办。 |

## Phase 7: Convergence

**版本与修订记录** 1.0.3　2026-12-30　复核 008 当前实现及验收证据，追加 7 项后续工作。原任务编号、勾选状态与发布记录保持不变。F4、F7 分别跟踪 T060、T066 的剩余证据，沿用同一次验收结果。

- [X] T069 **HIGH · F1** 在 `ReviewOaBackfillIntegrationTest.java` 组合验证旧 SER01 同批含「05D 工程师处理（图书）」和「05D工程师处理」、旧解析合并为 WORKING、后续失败或运行中批次令原行无法核实的情况。覆盖两种代表行及可信单节点对照。检查 `ReviewOaFactMapper.ALIGNED` 与 `ReviewOaEvidenceResolver.resolve` 的空证明分支，无法消除的歧义保留待核原因，延期、原扣和实扣均为 0。明确无后缀仍排除，可核实的图书节点正常计分，不改原单或历史。 per FR-002、FR-003、T010、T020 (partial)

- [X] T070 **HIGH · F2** 用 `ReviewScoringCutoverIntegrationTest.java` 和 `ReviewAdjustmentHistoryContractTest.java` 建立有原始核定的同单第 35 版，第 36 版自动切换 008，第 37 版通过真实绩效调整保存。以授权只读入口逐版核对原输入、节点、日期、原扣、实扣、核定及首次版次 36，覆盖中间版无调整流水的情形。核查 `ReviewEvidenceService`、`ReviewAdjustmentQueryService` 和 `ReviewAdjustmentHistoryMapper`，补齐无法追溯的版次。保留当前版过期拒绝、数据范围及受限字段保护，验证拒绝无残留，在 `acceptance.md` 更正三版验收依据。 per US3/AC2、FR-009、FR-010、T027、T047、T058 (partial)

- [X] T071 **HIGH · F3** 在 `ReviewSourceBoundaryTest.java`、`ReviewRefreshIntegrationTest.java` 使用隔离库独立事务提交新 OA 批次及同单观察，分别在 008 有变化发布和无变化确认期间改变来源。验证锁前变更使旧候选重排、锁内写入串行，重试只发布最新结果一次。核对刷新序号、版次、输入、扣分与成功审计，失败不留下半版。按实测修正 `ReviewRefreshService`、`MonthlyReviewService` 或来源锁，登记 A16，禁止调用真实 OA。 per FR-007、US3/AC2、T049、T057 (partial)

- [ ] T072 **HIGH · F4** 续办已延期的 T060，不重复安排本轮真人测试。待经办人参与后，在 `acceptance.md` 的 A17 原记录分别补录员工从授权页面复述售前 05E、售后 00归档的同版依据及得分，以及组长复算调岗前后平均分的脱敏结果和差额。未参与的项继续待验收，三例齐备后同步核销原项。 per SC-005、T060 (partial)

- [X] T073 **MEDIUM · F5** 为 `ReviewScoringCutoverIntegrationTest.java` 或同范围启动测试增加实际加载 `prdmanage.review.scoring-from` 的独立上下文。覆盖遗留有效参数与持久登记月份不一致、未登记且配置未来月份。核对正式当月自动及手工均使用规则 3 和 008，原登记、预计日边界和历史成绩不变，无新增启用审计，重启不重复升版。记录 A13 实测。 per FR-008、SC-004、T045、T050 (missing)

- [X] T074 **MEDIUM · F6** 在 `acceptance.md` 补全可复核的 1.31.1 合成样本对照表，逐项记录来源批次与输入、规则、名单和角色、核定、签批及冻结状态，关联命令、脱敏样本版本、结果及跳过项。先核对留存证据，缺失项只在隔离副本复现，区分原始结果与补验结果。 per T003、T059 (partial)

- [ ] T075 **MEDIUM · F7** 续办 T066 的已登录工作区部分。获得授权会话复核结果后，将实际版本弹窗、时间和简要、同月同人四处版号与扣分、默认方案及保护情况登记到 `acceptance.md` 的 A18。以实际运行版为准，区分 1.32.0 的原有证据与后续发布，未核对则保留待办，不收集登录凭据。 per T066、T068 (partial)

**版本与修订记录** 1.0.4　2026-12-30　完成 T069～T071、T073、T074 并发布 1.32.1。两组真人验收沿用原记录。
