# Implementation Plan: 五类 OA 技术支持扣分与当前角色实时核算

**Branch** `008-align-oa-scoring`（Spec Kit 功能标识）　**Git 分支** `main`　**Date** 2026-12-30　**Spec** [spec.md](spec.md)

**版本** 1.0.3　**日期** 2026-12-30　**状态** 1.32.1 本地已发布，71/75 项完成。T060/T072 真人复算与 T066/T075 登录后复核见[验收记录](acceptance.md)

**Input** [规格 1.0.2](spec.md) · [需求与现状核查](../../prompt/prompt-20261230-01-OA节点与当月绩效核算.md) · [开发与验收计划](../../plan/plan-20261230-01-OA节点与当月绩效核算.md)

## Summary

先以可独立验收的五类节点分类和扣分为起点。排除节点一律不计延期、不产生原扣或实扣。转入排除节点时撤销该单对当月未保护成绩的全部贡献。已有单据和新同步共同按最新成功观察核对，旧证据无法核实则待核。正式月考当前月默认使用规则 3 和新节点口径，无需另行授权启用方案。两个角色维护入口沿用现有当月生效路径，重点验证保存、计分、组长平均与权限收回全过程。

本次只做工程设计。保留四岗位、七指标、权重、研发任务来源、历史回算独立授权及签批冻结保护。未变更应用、数据、调度或发布包。

## Technical Context

| 项目 | 技术选择和约束 |
| --- | --- |
| Language/Version | Java 21、TypeScript 5.9.3、Vue 3.5.31。核对 [pom.xml](../../prdmanage-backend/pom.xml)、[package.json](../../prdmanage-frontend/package.json) 和[锁文件](../../prdmanage-frontend/package-lock.json) |
| Primary Dependencies | Spring Boot 3.3.13、Spring 事务与 JdbcClient、JdbcTemplate，前端 Element Plus 2.13.6、Vite 8.0.3。复用现有登录和调度 |
| Storage | MySQL 8.0、Flyway V38、Redis。来源水位增加节点口径及首次使用版次，不新增表列或回填历史。不向缓存转移正式成绩 |
| Testing | Maven、JUnit 5、MockMvc、隔离 MySQL 8.0.44 和 Redis、vue-tsc、Vite、Playwright 与 Edge、受控业务时钟 |
| Target Platform | Windows 工作区、桌面 Web。隔离 Web 25137、API 28037。15127、18027 仅用于获准发布后的正常入口核对 |
| Project Type | 前后端分离的模块化单体。复用技术支持、角色管理、月度考核和调整清单 |
| Performance Goals | 169 人、至少 170 条有效技术支持明细，10 次角色变更每次在 60 秒内看到最新结果或具体待核原因。按批读取相关原单，避免按人重复解析 |
| Constraints | 上海自然月、UTC 存储、十进制计分。服务器判权，权限和版本冲突整笔拒绝。禁止自动历史回算、外部补采和越权展示 |
| Scale/Scope | 五类流程、17 个纳入节点、10 条超期排除样本、两处角色入口、四个绩效核对视图。既有本地 2,862 条来源输入仅作核查基线 |

## Constitution Check

依据[项目宪章](../../.specify/memory/constitution.md)、[AGENTS.md](../../AGENTS.md)、[编码规范](../../rule/code_rule.md)及[界面规范](../../rule/UI设计规范.md)。

| 原则 | Phase 0 前 | Phase 1 后 |
| --- | --- | --- |
| I 范围与验收 | 通过。已确认 05E、图书后缀、售后归档与排除优先 | 通过。FR-001～010 对应 A01～A18，区分核查基线与实施验证 |
| II 分层与兼容 | 通过。复用现有 OA、角色及月考链路 | 通过。控制器契约与公开规则版本不变，分类、核算和持久化职责分开 |
| III 授权与一致性 | 通过。默认方案与个人授权分开 | 通过。服务端校验、旧组撤权、限制可见、两入口同版对账与拒绝测试均已设计 |
| IV 追溯与恢复 | 通过。保留事实、原版及调整审计 | 通过。水位区分新旧、复验锁及事务回滚。实施时同步对象模型和数据库设计的水位语义，验证独立恢复 |
| V 正常入口验收 | 通过。目标环境及正常入口已明确 | 通过。覆盖成功、失败、角色时限、真人复算和发布核对。通过指设计符合要求，实测结果后续登记 |

## Project Structure

### Documentation (this feature)

| 文档 | 用途 |
| --- | --- |
| [research.md](research.md) | 五项选择、依据和备选评估 |
| [data-model.md](data-model.md) | 来源关系、口径选择、扣分及刷新状态 |
| [contracts/reviews.md](contracts/reviews.md) | OA 输入、角色与月考接口、权限和异常 |
| [quickstart.md](quickstart.md) | 隔离环境、命令、样本、计时和恢复 |
| [开发验收计划](../../plan/plan-20261230-01-OA节点与当月绩效核算.md) | 实施次序、状态和逐项验收 |

### Source Code (repository root)

- [绩效服务](../../prdmanage-backend/src/main/java/com/prdmanage/module/performance/review/) 负责规则、读取、核算、调整及发布。[售前等四类同步](../../prdmanage-backend/src/main/java/com/prdmanage/module/presales/) 和[工单](../../prdmanage-backend/src/main/java/com/prdmanage/module/issue/) 保留来源职责。
- [角色成员](../../prdmanage-frontend/src/views/system/role/ReviewMembers.vue) 由角色管理和[用户详情](../../prdmanage-frontend/src/views/system/UserRoleSection.vue) 复用。[月表](../../prdmanage-frontend/src/views/performance/review/) 与[调整](../../prdmanage-frontend/src/views/performanceAdjustment/) 共用[调用契约](../../prdmanage-frontend/src/api/monthlyReview.ts)。
- [绩效测试](../../prdmanage-backend/src/test/java/com/prdmanage/module/performance/)、[005 时钟与页面](../005-apply-monthly-roles/e2e/)、[007 计分样本](../007-update-review-scoring/e2e/) 作为回归基线。新增样本及验收证据按 008 区分。

**Structure Decision** 保持原模块边界。查询只读，核算服务选择候选口径并组织事务，Mapper 批量装载和固化当版证据。页面只消费已授权结果。

## Phase 0 调研结论

- 原节点逻辑只重判旧未分配，存在全局 00结束 和 05D 别名。新旧解释需隔离。旧原文存在单独更新路径，不能用字面相同的单号或摘要代替来源核实。
- 角色分配已按当前月生效。先查保存、目标名单、已发布名单和前端复核之间的差异，禁止通过修改人事月初归属解决角色问题。
- 规则 3 的计算、人工项和组长权限在多处依赖公开版本值。复用该值，在来源水位区分新策略。完整依据见[调研](research.md)。

### 实施约束

- **同月升版**。期间表按月唯一。由 MonthlyReviewService 在发布事务中保留首次使用 008 的版次，ReviewPublicationMapper 随本月水位原子写入，ReviewPeriodService 按目标版次解析。历史读取使用同版输入、个人表和调整记录。水位比较与签批检查遵循[版次边界](data-model.md#版次与节点口径)。不新增数据库列，不回填旧月。
- **旧单核证**。ReviewOaFactMapper 批量读取成功观察及其后的同单写入线索，ReviewOaEvidenceResolver 按[同批证据](data-model.md#同批证据)核验。售前补充字段可独立刷新，售后相同内容可复用。两者都必须证明原行适用于目标观察，不满足时按原因待核。
- **验收顺序**。T022 只预检 A03 的排除状态与延期天数。完成核定、计分、查询和页面联动后，由 T029 统一验收 A03。T059 在正式默认选择路径复验全部自动化场景。

## Phase 1 设计与集成顺序

| 顺序 | 工作及边界 | 验收 |
| --- | --- | --- |
| 1. 节点及延期 | 先补 ReviewOaNodeTest 等反例。ReviewOaEvidence 区分目标口径，ReviewTaskSelection 先排除再判断日期，ReviewOverdueRules 仅处理有效任务 | A01、A02、A04、A05 及 A03 的节点和天数预检，SC-001、002 |
| 2. 已有数据同版对账 | ReviewOaFactMapper 选成功观察，ReviewInputService 批量核证并固定输入，ReviewCoverageMapper、ReviewOaBackfillService 共用分类。核对 ReviewRevisionMapper、调整查询及历史，不删除旧核定 | 完整 A03、A06～A09，SC-001、002、005 |
| 3. 角色实时刷新 | 从 ReviewRoleService 到 ReviewMembershipMapper、ReviewRefreshInputs、ReviewRefreshMapper 核对角色及变更序号。验证 reviewRefresh.ts、月表、调整列表恢复前台及权限变化。只修复实测差距 | A10～A12，SC-003、004 |
| 4. 默认方案与保护 | ReviewExpectedMonthInitializer 不再以额外审批阻断当前正式期。ReviewPeriodService 统一解析规则与节点口径。ReviewRefreshService、MonthlyReviewService、ReviewPreviewService、ReviewFreezeService 和 ReviewRefreshStatusService 分别按目标或原版上下文处理。首次刷新须能区分水位变化 | A13～A16，SC-004 |
| 5. 交付 | 复验组长和员工样本。实施时更新[对象模型](../../design/model.md)、[数据库设计](../../design/数据库设计.md)、[详细设计](../../design/详细设计.md)及相关总体设计的版本和修订记录。前后端同版，更新锁文件与简要，依规范运行 `python3 deploy/publish-local.py`，核对备份、登录页、工作区、运行版本和调度，清理本轮资源 | A17～A18，SC-004、005 |

共享的 ReviewInputService、ReviewPeriodService 和发布事务按[任务依赖](tasks.md)统一集成。先固化旧版基线，再接入新口径，最后开放当前月默认选择。未完成保护和回退验证前不切换业务实例。

## 版本与修订记录

| 版本 | 日期 | 修订内容 |
| --- | --- | --- |
| 1.0.0 | 2026-12-30 | 完成 008 调研与设计，明确五类节点重判、扣分撤销、角色生效、默认方案及验收安排。 |
| 1.0.1 | 2026-12-30 | 落实按版次识别节点口径、旧单同批证明及分段验收，更新进度。 |
| 1.0.2 | 2026-12-30 | 记录 008 实施、独立验证和本地发布进度，保留真人验收待办。 |
| 1.0.3 | 2026-12-30 | 完成售前冲突处理、逐版追溯、并发和启动复验，补录旧版对照及 1.32.1 发布。 |
