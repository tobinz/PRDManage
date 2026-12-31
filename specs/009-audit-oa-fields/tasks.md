---
description: "009 五类 OA 流程字段独立存储与完整性核对开发及验收任务"
---

# Tasks: 五类 OA 流程字段独立存储与完整性核对

**版本** 1.0.3　**日期** 2026-12-31　**状态** 102/102 已完成，已发布至本机 1.33.1。见[收敛复验记录](acceptance.md)。

**Input** [规格 1.1.6](spec.md) · [实施计划](plan.md) · [研究记录](research.md) · [数据模型](data-model.md) · [逐字段契约](contracts/fields.md) · [接口契约](contracts/sync.md) · [验证指南](quickstart.md)

**Prerequisites** [项目规范](../../AGENTS.md) · [项目宪章](../../.specify/memory/constitution.md) · [开发及验收矩阵](../../plan/plan-20261231-01-OA接口字段独立存储.md) · [008 绩效规则](../008-align-oa-scoring/spec.md)

**Tests** 按规格三组独立验收及 A01～A20 组织。先编写各阶段的可执行断言，再记录新增行为的预期失败和既有行为的通过基线。编译错误、环境故障与跳过用例不能视为有效失败或验收通过。只用隔离合成数据，禁止在测试、迁移、普通启动或发布中触发真实首次全量。

## Format

任务按编号和阶段执行。`[P]` 只表示在文末指定的同组任务内可并行，组前置步骤须已完成。`[US1]` 到 `[US3]` 对应规格中的三个故事。验收编号对应项目验收矩阵。完成一项后将该项复选框标为完成，登记实际证据，修订文档时按项目规范维护版本。

## Path Conventions

任务中的文件路径相对仓库根目录。新增文件在首次涉及的任务中创建。模型约束直接链接到 `data-model.md`，每个业务列的文档坐标、原键、中文名和配对类型列由该模型第 3 节引用的 [fields.md](contracts/fields.md) 唯一确定。业务字段与类型列分别核对，覆盖率只计算原值列。

## Phase 1 · Setup　建立验证基线

**目标**　先固定旧版本与五类输入，准备可重复使用的隔离样本。

- [X] T001 按验证指南预检环境、迁移最高版本、运行端口与测试开关，在 `specs/009-audit-oa-fields/acceptance.md` 建立 A01～A20 脱敏证据索引，记录 1.32.1 基线、测试计数、原失败及旧版保护样本。确认 V39 可用，若冲突统一调整后续迁移文件名及引用
- [X] T002 [P] 在 `specs/009-audit-oa-fields/e2e/fields-009.json` 建立独立期望数据，依据 Sheet1 与 `specs/009-audit-oa-fields/contracts/fields.md` 校核坐标、原键、含义和五类计数，覆盖不同来源值、此前仅存于来源行的九项和同号跨流程，排除 BUD04
- [X] T003 [P] 在 `specs/009-audit-oa-fields/e2e/oa-fixture.cjs` 复用 004 的回环协议，提供 full、repeat、excluded、partial、invalid、delay、oversize、empty 场景，区分省略日期和显式 null，将实收请求是否带日期及安全计数提供给页面测试，允许按流程模拟失败或选择全量与日常返回同一组样本
- [X] T004 [P] 在 `specs/009-audit-oa-fields/e2e/baseline.sql` 固化空库与合成 V38 副本的只读对照查询，分开统计两套批次、原来源、工单、支持单、观察、调整、签批和冻结指纹，记录未启用与同批次号样本
- [X] T005 按 `specs/009-audit-oa-fields/quickstart.md` 分别复核专库守卫和回环样本，独立验证回环服务接受无日期全量、指定日期和故障切换，确认期间外部请求为零，将基线数据量及恢复位置写入 `specs/009-audit-oa-fields/acceptance.md`

**检查点**　样本可重放，基线可恢复。任何专库归属或外部地址不明确时停止该验证，不能借用业务连接。

## Phase 2 · Foundational　共用存储与约束

**目标**　一次性交付结构、版本化迁移与屏蔽策略。以下建表任务连续编辑同一份未执行的迁移，全部完成后才首次迁移。模型与数据库设计同批提交。

### 先验证结构与权限

- [X] T006 [P] 在 `specs/009-audit-oa-fields/e2e/migration-check.sql` 编写空库及 V38 升级后的结构、列类型、固定流程、唯一键、外键、五条初始进度和旧数据不变检查，核对迁移不调用 OA
- [X] T007 [P] 在 `prdmanage-backend/src/test/java/com/prdmanage/module/database/DatabaseViewerIntegrationTest.java` 补九表元数据和屏蔽列断言，覆盖值、类型、单号键、人员及对象引用、变体的正文隐藏和筛选排序拒绝。对照 V38 基线补两类旧来源与两类失败表 raw_rows 的查看、筛选、排序授权回归（A10）
- [X] T008 在 `specs/009-audit-oa-fields/acceptance.md` 分别记录 T006 在合成 V38 副本的结构检查、T007 在独立迁移至 V38 的 prdmanage_dbviewer_it 空白专库的新增断言。守卫拒绝、连接或编译失败均不算预期失败。分别保留干净快照，记录缺表和缺列断言的预期失败

### 数据模型与字典

- [X] T009 在 `prdmanage-backend/src/main/resources/db/migration/V39__oa_field_capture.sql` 建立批次扩展、双运行外键及请求条件，区分两套同号运行。按 [data-model.md](data-model.md) 第 2 节实现 [`t_oa_field_batch.workflow_type`](data-model.md#2-批次启用与单据)、[`t_oa_field_batch.run_id`](data-model.md#2-批次启用与单据)、[`t_oa_field_batch.issue_run_id`](data-model.md#2-批次启用与单据)、[`t_oa_field_batch.support_run_id`](data-model.md#2-批次启用与单据)、[`t_oa_field_batch.origin`](data-model.md#2-批次启用与单据)、[`t_oa_field_batch.request_date`](data-model.md#2-批次启用与单据)、[`t_oa_field_batch.dispatch_at`](data-model.md#2-批次启用与单据)、[`t_oa_field_batch.received_at`](data-model.md#2-批次启用与单据)，关联 [`t_oa_sync_run.id`](data-model.md#2-批次启用与单据)、[`t_presales_oa_sync_run.id`](data-model.md#2-批次启用与单据)
- [X] T010 在 `prdmanage-backend/src/main/resources/db/migration/V39__oa_field_capture.sql` 增加启用进度、版本与最近尝试关联，初始化五类进度，不产生历史批次。按 [data-model.md](data-model.md) 第 2、4 节实现 [`t_oa_field_init.workflow_type`](data-model.md#2-批次启用与单据)、[`t_oa_field_init.state`](data-model.md#2-批次启用与单据)、[`t_oa_field_init.version`](data-model.md#2-批次启用与单据)、[`t_oa_field_init.last_run_id`](data-model.md#2-批次启用与单据)、[`t_oa_field_init.updated_by`](data-model.md#2-批次启用与单据)、[`t_oa_field_init.updated_at`](data-model.md#2-批次启用与单据)、[`t_oa_field_init.reason_code`](data-model.md#2-批次启用与单据)
- [X] T011 在 `prdmanage-backend/src/main/resources/db/migration/V39__oa_field_capture.sql` 增加按单留存记录、双来源外键和单号历史查询索引。按 [data-model.md](data-model.md) 第 1、2 节实现 [`t_oa_field_document.workflow_type`](data-model.md#2-批次启用与单据)、[`t_oa_field_document.run_id`](data-model.md#2-批次启用与单据)、[`t_oa_field_document.danh_key`](data-model.md#2-批次启用与单据)、[`t_oa_field_document.issue_id`](data-model.md#2-批次启用与单据)、[`t_oa_field_document.support_id`](data-model.md#2-批次启用与单据)、[`t_oa_field_document.row_count`](data-model.md#2-批次启用与单据)、[`t_oa_field_document.captured_at`](data-model.md#2-批次启用与单据)，关联 [`t_issue_oa_source.issue_id`](data-model.md#2-批次启用与单据)、[`t_presales_oa_source.support_id`](data-model.md#2-批次启用与单据)
- [X] T012 在 `prdmanage-backend/src/main/resources/db/migration/V39__oa_field_capture.sql` 增加 BSCM04 明细表与原行主键、单内唯一键、单据外键及 22 组原值和类型列。按 [data-model.md](data-model.md) 第 3 节实现 [`t_oa_field_bscm04.workflow_type`](data-model.md#3-五类明细与字段值)、[`t_oa_field_bscm04.run_id`](data-model.md#3-五类明细与字段值)、[`t_oa_field_bscm04.source_line`](data-model.md#3-五类明细与字段值)、[`t_oa_field_bscm04.danh_key`](data-model.md#3-五类明细与字段值)、[`t_oa_field_bscm04.detail_no`](data-model.md#3-五类明细与字段值)。字段对为 [`t_oa_field_bscm04.danh`](data-model.md#3-五类明细与字段值)、[`t_oa_field_bscm04.danh_kind`](data-model.md#3-五类明细与字段值)、[`t_oa_field_bscm04.nodename`](data-model.md#3-五类明细与字段值)、[`t_oa_field_bscm04.nodename_kind`](data-model.md#3-五类明细与字段值)、[`t_oa_field_bscm04.shenqrq`](data-model.md#3-五类明细与字段值)、[`t_oa_field_bscm04.shenqrq_kind`](data-model.md#3-五类明细与字段值)、[`t_oa_field_bscm04.qicr`](data-model.md#3-五类明细与字段值)、[`t_oa_field_bscm04.qicr_kind`](data-model.md#3-五类明细与字段值)、[`t_oa_field_bscm04.shenqr`](data-model.md#3-五类明细与字段值)、[`t_oa_field_bscm04.shenqr_kind`](data-model.md#3-五类明细与字段值)、[`t_oa_field_bscm04.yunwjc`](data-model.md#3-五类明细与字段值)、[`t_oa_field_bscm04.yunwjc_kind`](data-model.md#3-五类明细与字段值)、[`t_oa_field_bscm04.yujjcrq`](data-model.md#3-五类明细与字段值)、[`t_oa_field_bscm04.yujjcrq_kind`](data-model.md#3-五类明细与字段值)、[`t_oa_field_bscm04.kehmc`](data-model.md#3-五类明细与字段值)、[`t_oa_field_bscm04.kehmc_kind`](data-model.md#3-五类明细与字段值)、[`t_oa_field_bscm04.chanpxh`](data-model.md#3-五类明细与字段值)、[`t_oa_field_bscm04.chanpxh_kind`](data-model.md#3-五类明细与字段值)、[`t_oa_field_bscm04.yujwcrq`](data-model.md#3-五类明细与字段值)、[`t_oa_field_bscm04.yujwcrq_kind`](data-model.md#3-五类明细与字段值)、[`t_oa_field_bscm04.xiangxms`](data-model.md#3-五类明细与字段值)、[`t_oa_field_bscm04.xiangxms_kind`](data-model.md#3-五类明细与字段值)、[`t_oa_field_bscm04.xiangmjb`](data-model.md#3-五类明细与字段值)、[`t_oa_field_bscm04.xiangmjb_kind`](data-model.md#3-五类明细与字段值)、[`t_oa_field_bscm04.wentclgcs`](data-model.md#3-五类明细与字段值)、[`t_oa_field_bscm04.wentclgcs_kind`](data-model.md#3-五类明细与字段值)、[`t_oa_field_bscm04.yunwcl`](data-model.md#3-五类明细与字段值)、[`t_oa_field_bscm04.yunwcl_kind`](data-model.md#3-五类明细与字段值)、[`t_oa_field_bscm04.xiugdm`](data-model.md#3-五类明细与字段值)、[`t_oa_field_bscm04.xiugdm_kind`](data-model.md#3-五类明细与字段值)、[`t_oa_field_bscm04.renwulx`](data-model.md#3-五类明细与字段值)、[`t_oa_field_bscm04.renwulx_kind`](data-model.md#3-五类明细与字段值)、[`t_oa_field_bscm04.dingzhidjlx`](data-model.md#3-五类明细与字段值)、[`t_oa_field_bscm04.dingzhidjlx_kind`](data-model.md#3-五类明细与字段值)、[`t_oa_field_bscm04.chuliwent02`](data-model.md#3-五类明细与字段值)、[`t_oa_field_bscm04.chuliwent02_kind`](data-model.md#3-五类明细与字段值)、[`t_oa_field_bscm04.chuliwent03`](data-model.md#3-五类明细与字段值)、[`t_oa_field_bscm04.chuliwent03_kind`](data-model.md#3-五类明细与字段值)、[`t_oa_field_bscm04.shijwcrq`](data-model.md#3-五类明细与字段值)、[`t_oa_field_bscm04.shijwcrq_kind`](data-model.md#3-五类明细与字段值)、[`t_oa_field_bscm04.liuczt`](data-model.md#3-五类明细与字段值)、[`t_oa_field_bscm04.liuczt_kind`](data-model.md#3-五类明细与字段值)、[`t_oa_field_bscm04.guidrq`](data-model.md#3-五类明细与字段值)、[`t_oa_field_bscm04.guidrq_kind`](data-model.md#3-五类明细与字段值)
- [X] T013 在 `prdmanage-backend/src/main/resources/db/migration/V39__oa_field_capture.sql` 增加 COM04 明细表与原行主键、单内唯一键、单据外键及 13 组原值和类型列。按 [data-model.md](data-model.md) 第 3 节实现 [`t_oa_field_com04.workflow_type`](data-model.md#3-五类明细与字段值)、[`t_oa_field_com04.run_id`](data-model.md#3-五类明细与字段值)、[`t_oa_field_com04.source_line`](data-model.md#3-五类明细与字段值)、[`t_oa_field_com04.danh_key`](data-model.md#3-五类明细与字段值)、[`t_oa_field_com04.detail_no`](data-model.md#3-五类明细与字段值)。字段对为 [`t_oa_field_com04.danh`](data-model.md#3-五类明细与字段值)、[`t_oa_field_com04.danh_kind`](data-model.md#3-五类明细与字段值)、[`t_oa_field_com04.nodename`](data-model.md#3-五类明细与字段值)、[`t_oa_field_com04.nodename_kind`](data-model.md#3-五类明细与字段值)、[`t_oa_field_com04.shenqrq`](data-model.md#3-五类明细与字段值)、[`t_oa_field_com04.shenqrq_kind`](data-model.md#3-五类明细与字段值)、[`t_oa_field_com04.renwumc`](data-model.md#3-五类明细与字段值)、[`t_oa_field_com04.renwumc_kind`](data-model.md#3-五类明细与字段值)、[`t_oa_field_com04.zerenren`](data-model.md#3-五类明细与字段值)、[`t_oa_field_com04.zerenren_kind`](data-model.md#3-五类明细与字段值)、[`t_oa_field_com04.renwums`](data-model.md#3-五类明细与字段值)、[`t_oa_field_com04.renwums_kind`](data-model.md#3-五类明细与字段值)、[`t_oa_field_com04.jihuawcrq`](data-model.md#3-五类明细与字段值)、[`t_oa_field_com04.jihuawcrq_kind`](data-model.md#3-五类明细与字段值)、[`t_oa_field_com04.shijiwcsj`](data-model.md#3-五类明细与字段值)、[`t_oa_field_com04.shijiwcsj_kind`](data-model.md#3-五类明细与字段值)、[`t_oa_field_com04.renwuwcqk`](data-model.md#3-五类明细与字段值)、[`t_oa_field_com04.renwuwcqk_kind`](data-model.md#3-五类明细与字段值)、[`t_oa_field_com04.wanchengzt`](data-model.md#3-五类明细与字段值)、[`t_oa_field_com04.wanchengzt_kind`](data-model.md#3-五类明细与字段值)、[`t_oa_field_com04.tjrq02`](data-model.md#3-五类明细与字段值)、[`t_oa_field_com04.tjrq02_kind`](data-model.md#3-五类明细与字段值)、[`t_oa_field_com04.guidzt`](data-model.md#3-五类明细与字段值)、[`t_oa_field_com04.guidzt_kind`](data-model.md#3-五类明细与字段值)、[`t_oa_field_com04.guidrq`](data-model.md#3-五类明细与字段值)、[`t_oa_field_com04.guidrq_kind`](data-model.md#3-五类明细与字段值)
- [X] T014 在 `prdmanage-backend/src/main/resources/db/migration/V39__oa_field_capture.sql` 增加 SER01 明细表与原行主键、单内唯一键、单据外键及 15 组原值和类型列。按 [data-model.md](data-model.md) 第 3 节实现 [`t_oa_field_ser01.workflow_type`](data-model.md#3-五类明细与字段值)、[`t_oa_field_ser01.run_id`](data-model.md#3-五类明细与字段值)、[`t_oa_field_ser01.source_line`](data-model.md#3-五类明细与字段值)、[`t_oa_field_ser01.danh_key`](data-model.md#3-五类明细与字段值)、[`t_oa_field_ser01.detail_no`](data-model.md#3-五类明细与字段值)。字段对为 [`t_oa_field_ser01.danh`](data-model.md#3-五类明细与字段值)、[`t_oa_field_ser01.danh_kind`](data-model.md#3-五类明细与字段值)、[`t_oa_field_ser01.nodename`](data-model.md#3-五类明细与字段值)、[`t_oa_field_ser01.nodename_kind`](data-model.md#3-五类明细与字段值)、[`t_oa_field_ser01.shenqrq`](data-model.md#3-五类明细与字段值)、[`t_oa_field_ser01.shenqrq_kind`](data-model.md#3-五类明细与字段值)、[`t_oa_field_ser01.qicr`](data-model.md#3-五类明细与字段值)、[`t_oa_field_ser01.qicr_kind`](data-model.md#3-五类明细与字段值)、[`t_oa_field_ser01.shenqr`](data-model.md#3-五类明细与字段值)、[`t_oa_field_ser01.shenqr_kind`](data-model.md#3-五类明细与字段值)、[`t_oa_field_ser01.kehmc`](data-model.md#3-五类明细与字段值)、[`t_oa_field_ser01.kehmc_kind`](data-model.md#3-五类明细与字段值)、[`t_oa_field_ser01.renwclr`](data-model.md#3-五类明细与字段值)、[`t_oa_field_ser01.renwclr_kind`](data-model.md#3-五类明细与字段值)、[`t_oa_field_ser01.kefxqms`](data-model.md#3-五类明细与字段值)、[`t_oa_field_ser01.kefxqms_kind`](data-model.md#3-五类明细与字段值)、[`t_oa_field_ser01.yijian_rwfzr`](data-model.md#3-五类明细与字段值)、[`t_oa_field_ser01.yijian_rwfzr_kind`](data-model.md#3-五类明细与字段值)、[`t_oa_field_ser01.baogao1`](data-model.md#3-五类明细与字段值)、[`t_oa_field_ser01.baogao1_kind`](data-model.md#3-五类明细与字段值)、[`t_oa_field_ser01.liuczt`](data-model.md#3-五类明细与字段值)、[`t_oa_field_ser01.liuczt_kind`](data-model.md#3-五类明细与字段值)、[`t_oa_field_ser01.guidrq`](data-model.md#3-五类明细与字段值)、[`t_oa_field_ser01.guidrq_kind`](data-model.md#3-五类明细与字段值)、[`t_oa_field_ser01.tjrq05`](data-model.md#3-五类明细与字段值)、[`t_oa_field_ser01.tjrq05_kind`](data-model.md#3-五类明细与字段值)、[`t_oa_field_ser01.tjrq05d`](data-model.md#3-五类明细与字段值)、[`t_oa_field_ser01.tjrq05d_kind`](data-model.md#3-五类明细与字段值)、[`t_oa_field_ser01.yujwcrq`](data-model.md#3-五类明细与字段值)、[`t_oa_field_ser01.yujwcrq_kind`](data-model.md#3-五类明细与字段值)
- [X] T015 在 `prdmanage-backend/src/main/resources/db/migration/V39__oa_field_capture.sql` 增加 BSAL05 明细表与原行主键、单内唯一键、单据外键及 10 组原值和类型列。按 [data-model.md](data-model.md) 第 3 节实现 [`t_oa_field_bsal05.workflow_type`](data-model.md#3-五类明细与字段值)、[`t_oa_field_bsal05.run_id`](data-model.md#3-五类明细与字段值)、[`t_oa_field_bsal05.source_line`](data-model.md#3-五类明细与字段值)、[`t_oa_field_bsal05.danh_key`](data-model.md#3-五类明细与字段值)、[`t_oa_field_bsal05.detail_no`](data-model.md#3-五类明细与字段值)。字段对为 [`t_oa_field_bsal05.danh`](data-model.md#3-五类明细与字段值)、[`t_oa_field_bsal05.danh_kind`](data-model.md#3-五类明细与字段值)、[`t_oa_field_bsal05.shenqrq`](data-model.md#3-五类明细与字段值)、[`t_oa_field_bsal05.shenqrq_kind`](data-model.md#3-五类明细与字段值)、[`t_oa_field_bsal05.kehumc`](data-model.md#3-五类明细与字段值)、[`t_oa_field_bsal05.kehumc_kind`](data-model.md#3-五类明细与字段值)、[`t_oa_field_bsal05.jinchangqr`](data-model.md#3-五类明细与字段值)、[`t_oa_field_bsal05.jinchangqr_kind`](data-model.md#3-五类明细与字段值)、[`t_oa_field_bsal05.ruanjssnr`](data-model.md#3-五类明细与字段值)、[`t_oa_field_bsal05.ruanjssnr_kind`](data-model.md#3-五类明细与字段值)、[`t_oa_field_bsal05.jihrjdzrq`](data-model.md#3-五类明细与字段值)、[`t_oa_field_bsal05.jihrjdzrq_kind`](data-model.md#3-五类明细与字段值)、[`t_oa_field_bsal05.ruanjfzr`](data-model.md#3-五类明细与字段值)、[`t_oa_field_bsal05.ruanjfzr_kind`](data-model.md#3-五类明细与字段值)、[`t_oa_field_bsal05.chulsm`](data-model.md#3-五类明细与字段值)、[`t_oa_field_bsal05.chulsm_kind`](data-model.md#3-五类明细与字段值)、[`t_oa_field_bsal05.nodename`](data-model.md#3-五类明细与字段值)、[`t_oa_field_bsal05.nodename_kind`](data-model.md#3-五类明细与字段值)、[`t_oa_field_bsal05.tijsj`](data-model.md#3-五类明细与字段值)、[`t_oa_field_bsal05.tijsj_kind`](data-model.md#3-五类明细与字段值)
- [X] T016 在 `prdmanage-backend/src/main/resources/db/migration/V39__oa_field_capture.sql` 增加 SER02 明细表与原行主键、单内唯一键、单据外键及 15 组原值和类型列。按 [data-model.md](data-model.md) 第 3 节实现 [`t_oa_field_ser02.workflow_type`](data-model.md#3-五类明细与字段值)、[`t_oa_field_ser02.run_id`](data-model.md#3-五类明细与字段值)、[`t_oa_field_ser02.source_line`](data-model.md#3-五类明细与字段值)、[`t_oa_field_ser02.danh_key`](data-model.md#3-五类明细与字段值)、[`t_oa_field_ser02.detail_no`](data-model.md#3-五类明细与字段值)。字段对为 [`t_oa_field_ser02.danh`](data-model.md#3-五类明细与字段值)、[`t_oa_field_ser02.danh_kind`](data-model.md#3-五类明细与字段值)、[`t_oa_field_ser02.nodename`](data-model.md#3-五类明细与字段值)、[`t_oa_field_ser02.nodename_kind`](data-model.md#3-五类明细与字段值)、[`t_oa_field_ser02.shenqrq`](data-model.md#3-五类明细与字段值)、[`t_oa_field_ser02.shenqrq_kind`](data-model.md#3-五类明细与字段值)、[`t_oa_field_ser02.qicr`](data-model.md#3-五类明细与字段值)、[`t_oa_field_ser02.qicr_kind`](data-model.md#3-五类明细与字段值)、[`t_oa_field_ser02.shenqr`](data-model.md#3-五类明细与字段值)、[`t_oa_field_ser02.shenqr_kind`](data-model.md#3-五类明细与字段值)、[`t_oa_field_ser02.yonghmc`](data-model.md#3-五类明细与字段值)、[`t_oa_field_ser02.yonghmc_kind`](data-model.md#3-五类明细与字段值)、[`t_oa_field_ser02.kehxqms`](data-model.md#3-五类明细与字段值)、[`t_oa_field_ser02.kehxqms_kind`](data-model.md#3-五类明细与字段值)、[`t_oa_field_ser02.gongcscl`](data-model.md#3-五类明细与字段值)、[`t_oa_field_ser02.gongcscl_kind`](data-model.md#3-五类明细与字段值)、[`t_oa_field_ser02.yj`](data-model.md#3-五类明细与字段值)、[`t_oa_field_ser02.yj_kind`](data-model.md#3-五类明细与字段值)、[`t_oa_field_ser02.fuwry`](data-model.md#3-五类明细与字段值)、[`t_oa_field_ser02.fuwry_kind`](data-model.md#3-五类明细与字段值)、[`t_oa_field_ser02.weihzj1`](data-model.md#3-五类明细与字段值)、[`t_oa_field_ser02.weihzj1_kind`](data-model.md#3-五类明细与字段值)、[`t_oa_field_ser02.liuczt`](data-model.md#3-五类明细与字段值)、[`t_oa_field_ser02.liuczt_kind`](data-model.md#3-五类明细与字段值)、[`t_oa_field_ser02.guidrq`](data-model.md#3-五类明细与字段值)、[`t_oa_field_ser02.guidrq_kind`](data-model.md#3-五类明细与字段值)、[`t_oa_field_ser02.tjrq05`](data-model.md#3-五类明细与字段值)、[`t_oa_field_ser02.tjrq05_kind`](data-model.md#3-五类明细与字段值)、[`t_oa_field_ser02.yujwcrq`](data-model.md#3-五类明细与字段值)、[`t_oa_field_ser02.yujwcrq_kind`](data-model.md#3-五类明细与字段值)
- [X] T017 在 `prdmanage-backend/src/main/resources/db/migration/V39__oa_field_capture.sql` 补同名变体表及所属单据约束，检查九表引用不会级联删除历史，封存完整迁移后再执行。按 [data-model.md](data-model.md) 第 3 节实现 [`t_oa_field_variant.workflow_type`](data-model.md#3-五类明细与字段值)、[`t_oa_field_variant.run_id`](data-model.md#3-五类明细与字段值)、[`t_oa_field_variant.danh_key`](data-model.md#3-五类明细与字段值)、[`t_oa_field_variant.source_line`](data-model.md#3-五类明细与字段值)、[`t_oa_field_variant.field_key`](data-model.md#3-五类明细与字段值)、[`t_oa_field_variant.occurrence_no`](data-model.md#3-五类明细与字段值)、[`t_oa_field_variant.original_key`](data-model.md#3-五类明细与字段值)、[`t_oa_field_variant.value_kind`](data-model.md#3-五类明细与字段值)、[`t_oa_field_variant.value_text`](data-model.md#3-五类明细与字段值)
- [X] T018 [P] 在 `prdmanage-backend/src/main/resources/db/schema-descriptions.json` 为新增表及字段登记中文释义和 maskedColumns，逐表核验所有敏感列和关联键，禁止通用数据库查看器泄露原值。核对原始报文沿用的可见范围，回归旧投影，阻止新增受限值经旧列泄露
- [X] T019 [P] 在 `design/model.md` 补充流程、运行批次、来源单据、行、变体及启用进度的身份、关系、可见范围和生命周期，递增版本并保留修订历史
- [X] T020 [P] 在 `design/数据库设计.md` 同步九表、索引、类型、迁移版本与增量恢复边界，列明五类共 75 项出处，递增版本并保留修订历史
- [X] T021 按 `specs/009-audit-oa-fields/quickstart.md` 在空库、合成 V38、数据库查看专库分别执行迁移与屏蔽回归，核对 T006 和 T007、旧数据零改写、零外呼，记录结果到 `specs/009-audit-oa-fields/acceptance.md`（A01、A10、A19）

**检查点**　结构和权限基线通过，九表关系及字段与模型一致。此阶段阻塞三个用户故事。


## Phase 3 · User Story 1 — 按流程独立保存字段（P1，MVP）

**目标**　经现有同步入口保存每条实收明细，授权人员可直接核对独立列和请求条件。先验证运维双行单，再覆盖全部流程。对应 FR-001～003、FR-006、FR-007 和 SC-001、SC-002、SC-004、SC-005。

**独立验收**　两行同号的运维单经手工入口导入后，从工单和运维来源读取同一份明细。第二行写失败时验整单回滚。推广后核对 75/75、跨流程同号、重复行和顺序，批次能分别说明流程与是否指定日期。

### 契约与回归先行

- [X] T022 [P] [US1] 在 `prdmanage-backend/src/test/java/com/prdmanage/module/integration/OaFieldMappingTest.java` 对照独立样本验证字段白名单、大小写、原行位置、匹配项数、同名不同流及不映射 BUD04，验证受限字段不进日志（A01～A03）
- [X] T023 [P] [US1] 在 `prdmanage-backend/src/test/java/com/prdmanage/module/issue/OaSyncRunIntegrationTest.java` 为工单和运维两个来源路径编写 /batches、/batches/{runId}/rows 契约测试，覆盖双行、未变重进、第二行失败、跨批次号、归属与权限。加入无扣分链接时的 nodeCheck 及同批两单重放失败各记一次的断言（A02、A07～A09、A16）
- [X] T024 [P] [US1] 在 `prdmanage-backend/src/test/java/com/prdmanage/module/presales/PresalesOaSyncIntegrationTest.java` 编写四类手工同步与按单读取测试，覆盖同号分流、同内容多行、日期省略或覆盖、版本前空页、业务投影与实收行数分开，含三行中一行失败的对账与按单节点原因分权（A01～A03、A08、A16）
- [X] T025 [P] [US1] 在 `prdmanage-backend/src/test/java/com/prdmanage/module/issue/OaFieldResponseTest.java` 验证 OaWorkflowClient 对 HTTP 状态、code 类型、data 数组、重复键、尾随内容、空数组、超时、字节上限两侧和取消的处理（A06、A18）
- [X] T026 [US1] 将新增单测及后续页面用例的运行方式纳入 `specs/009-audit-oa-fields/quickstart.md` 的基线选择并递增文档版本，按套件先跑新增用例，在 `specs/009-audit-oa-fields/acceptance.md` 记录旧行为和各入口未提供新能力时的断言失败

### 共用字段、事务和查询

- [X] T027 [P] [US1] 在 `prdmanage-backend/src/main/java/com/prdmanage/module/integration/OaFieldCatalog.java` 根据字段契约建立按流程固定的表名、文档位置、原键、列名与顺序映射，禁止将请求字段拼入 SQL，校验五类映射覆盖率
- [X] T028 [P] [US1] 在 `prdmanage-backend/src/main/java/com/prdmanage/module/integration/OaFieldRow.java` 定义不可变实收行、单内位置、字段类型、变体与值的对象，区分原始单号和分组单号，保留大小写冲突、原数值令牌、空值语义与单行结构值
- [X] T029 [P] [US1] 在 `prdmanage-backend/src/main/java/com/prdmanage/module/integration/OaFieldBatchMapper.java` 实现批次扩展的建批、请求时间和接收时间记录，按两种运行外键核实流程，区分未发出、无有效响应及成功空数组
- [X] T030 [US1] 在 `prdmanage-backend/src/main/java/com/prdmanage/module/integration/OaFieldDecoder.java` 以 T027 和 T028 为基础按字段白名单解析，先保留原令牌与数组行号，再生成业务兼容视图。重复同名键拒绝，同义键冲突保留各次出现，单号无法归组时安全报错，节点冲突进入待核，无法无损保存的单据进入原失败路径
- [X] T031 [US1] 在 `prdmanage-backend/src/main/java/com/prdmanage/module/issue/OaWorkflowClient.java` 接入解析和请求时间记录。沿用请求允许范围、超时和字节限制，按实际快照发送 wftype 和可选 date，验证整份响应后再允许分组，保留原调用兼容性
- [X] T032 [US1] 在 `prdmanage-backend/src/main/java/com/prdmanage/module/issue/OaSyncRunMapper.java` 同时覆盖默认构造与 forPresales 路径，将真实运行与批次扩展同事务创建，按 MANUAL 或 SCHEDULED 记录请求条件及真实接收行数，支持后续 INITIAL 分派。拒绝错流或错误外键，旧运行不补写。自新版第一批起留存，禁止依赖首次全量的完成状态
- [X] T033 [P] [US1] 在 `prdmanage-backend/src/main/java/com/prdmanage/module/integration/OaFieldDocumentMapper.java` 实现按流程固定列的单据、明细和变体批量写入、同批存在检查、行号及类型值比对和已提交行统计，提供按授权单据、运行状态、行号及单号分页回查，读取与统计共用过滤范围
- [X] T034 [P] [US1] 在 `prdmanage-backend/src/main/java/com/prdmanage/module/integration/OaFieldViews.java` 定义来源批次、行分页及字段返回对象，保留字符串 ID、字段顺序、类型、空值、变体和旧运行未采集标识，沿用统一响应结构。按契约在行分页对象定义可空 nodeCheck，含 cutoff、selectedRunId、decision、reasonCode
- [X] T035 [US1] 在 `prdmanage-backend/src/main/java/com/prdmanage/module/integration/OaFieldCaptureService.java` 实现取号及预留前判重、原锁序下二次校验、同批内容不一致拒绝、唯一冲突回滚重读与过期重试保护。使用调用方事务，禁止单独提交明细
- [X] T036 [US1] 在 `prdmanage-backend/src/main/java/com/prdmanage/module/integration/OaFieldReadService.java` 实现按已授权来源对象、真实流程和单号分页查询，批次倒序、行次正序，排除运行中批次，标注部分失败。直接读独立列和变体，核对无记录、参数和越界响应。通过 `prdmanage-backend/src/main/java/com/prdmanage/module/performance/review/ReviewOaFactMapper.java` 按流程、单号和统计日定位最近成功观察，在 `prdmanage-backend/src/main/java/com/prdmanage/module/performance/review/ReviewOaNodeCheckService.java` 复用月考查看和数据范围校验、008 整单判断。未获授权返回空说明，不查个人分数，不依赖扣分链接

### 运维双行单的首个验收点

- [X] T037 [US1] 在 `prdmanage-backend/src/main/java/com/prdmanage/module/issue/OaIssueBatch.java` 使用保真行和业务视图关联原数组位置，识别大小写单号，按原规则分组并保留同内容多行，避免把节点纳入原业务摘要导致无关重置
- [X] T038 [US1] 在 `prdmanage-backend/src/main/java/com/prdmanage/module/issue/OaSyncRunService.java` 贯通批次、原始回包及分组数据。在 `prdmanage-backend/src/main/java/com/prdmanage/module/issue/OaIssueSyncApplier.java` 的真实回包的按单事务内关联主单、来源、全部行、观察及计数，覆盖未变及被冻结业务分支，排除本地重放。整单失败回滚且只登记一次
- [X] T039 [US1] 在 `prdmanage-backend/src/main/java/com/prdmanage/module/issue/OaIssueSourceMapper.java` 对仅节点等补充字段变化更新当前来源，保持原核定标记及主单的冻结规则，防止旧批次覆盖。在原运行锁内按流程、批次、阶段和去重排序后的行号集合防重。REPLAY 另加可信来源单号，即使行号为空也须区分不同单据。失败登记和计数同事务提交，重放不占本批实收行号
- [X] T040 [US1] 在 `prdmanage-backend/src/main/java/com/prdmanage/module/issue/OaIssueSourceService.java` 增加按单读取授权，在 `prdmanage-backend/src/main/java/com/prdmanage/module/issue/OaIssueSourceController.java` 与 `prdmanage-backend/src/main/java/com/prdmanage/module/issue/OperationsSupportController.java` 分别接入两条 GET 子资源。运维先核验 operations 来源再校验工单可读性，拒绝批次或单据错配
- [X] T041 [US1] 经隔离手工同步和两种运维读取入口验证 22 项、两条相同行、仅变节点、同批重入、单据原子回滚、越权拒绝及业务冻结，记录 `specs/009-audit-oa-fields/acceptance.md`。此处仅验证 A01、A02、A05、A07、A09、A14 的运维子集。A07 只验同批重入与整单回滚

### 推广到四类技术支持

- [X] T042 [US1] 在 `prdmanage-backend/src/main/java/com/prdmanage/module/presales/OaPresalesBatch.java` 统一关联 COM04、SER01、BSAL05、SER02 的原始行与分组行。保留所有允许键、同单行次和异常变体，兼容旧摘要、标题、人员及预计日期输入
- [X] T043 [US1] 在 `prdmanage-backend/src/main/java/com/prdmanage/module/presales/OaPresalesSyncRunService.java` 贯通手工及定时快照，在 `prdmanage-backend/src/main/java/com/prdmanage/module/presales/OaPresalesSyncApplier.java` 将实收单据、来源、观察和计数放进同一按单事务，覆盖已有单、未变和历史关闭分支，保留待发布日期，验证失败整单回滚，失败登记重入与终态防重在 US3 完整复验
- [X] T044 [US1] 在 `prdmanage-backend/src/main/java/com/prdmanage/module/presales/OaPresalesSourceService.java` 实现来源归属与可读范围校验，在 `prdmanage-backend/src/main/java/com/prdmanage/module/presales/OaPresalesSourceController.java` 增加四类批次和行 GET 子资源，强制匹配 workflowType 与当前业务单，旧来源详情语义不变
- [X] T045 [US1] 在 `specs/009-audit-oa-fields/e2e/reconcile.sql` 新增按批次、流程和单号的只读对账查询，校验业务单数、实收行数、逐列有值/空值/缺键分类、冲突附加次数及类型，验证不依赖原始报文还原。逐列分类只计已提交行。用三行两提交一失败校验分母和失败行号，单独列出未处理行与重放项
- [X] T046 [US1] 按 `specs/009-audit-oa-fields/quickstart.md` 跑五类手工同步与三个读取入口。对比 T002 和 T045 的原始值、行次与请求条件，验证 75/75 及同号不串流，记录 `specs/009-audit-oa-fields/acceptance.md`（A01～A03、A06，A07～A09 仅记 US1 子集）。A07 此处只验同批重入、第二行失败和整单回滚，不提前登记并发及终态通过

**检查点**　US1 可以通过有权单据接口独立演示。A07 仅按阶段留证，完整结论在 T071 实现后由 T082 登记。未接入首次启用和正式环境，不能将运维子集或普通同步当作五类首次全量完成。


## Phase 4 · User Story 2 — 分开核对来源原值与业务用值（P1）

**目标**　通过现有来源面板查看原值和业务结果的区别。按 FR-004、FR-005、FR-007 保护原值、日期和可见范围，对应 SC-002、SC-003、SC-005。

**独立验收**　使用手工同步的同一批样本，核对不同来源人员、售前两种提交时间、售后两段说明、预计日的提供情况。验证清洗、合并、人员匹配、时间截取、缺键沿用及清空均不反写来源，撤权后看不到原有明细。

### 原值、授权与页面用例

- [X] T047 [P] [US2] 在 `prdmanage-backend/src/test/java/com/prdmanage/module/presales/PresalesOaSyncIntegrationTest.java` 对照四组来源值增加断言，覆盖 05 与 05D、报告与两段售后正文、起草人与处理人不同、人员无法匹配、缺键/清空/异常预计日和部分失败后预计日未发布（A04、A15）
- [X] T048 [P] [US2] 在 `prdmanage-backend/src/test/java/com/prdmanage/module/issue/OaSyncRunIntegrationTest.java` 增加运维的要求完成日期、预计完成日期、实际完成日期、不同人员和产品原名分列断言，检查业务回退与原文可同时核对（A04）
- [X] T049 [P] [US2] 在 `prdmanage-backend/src/test/java/com/prdmanage/module/presales/SupportScopeIntegrationTest.java` 扩充跨流程、跨对象换号、账号撤权、旧批缺失、禁止手改及失败提示脱敏测试，确认既有授权边界覆盖两个新增 GET。来源可读但无月考权限或范围不足时 nodeCheck 为空，撤销来源权限后拒绝明细（A09～A10、A16）
- [X] T050 [P] [US2] 在 `specs/009-audit-oa-fields/e2e/source-fields.spec.ts` 用项目既有 Playwright 环境编写三个来源入口的隔离页面用例，覆盖长文本安全显示、空白与变体、分页、切换单据时迟到响应、失权清空及窄容器布局，验证从未纳入与曾扣后排除两类单据的节点原因、非采信批次、待核和撤权隐藏（A09、A10、A16）
- [X] T051 [US2] 在 `specs/009-audit-oa-fields/acceptance.md` 登记四组预期值和运行命令，先复跑 T047～T050，分开记录既有保护通过项与新页面或新字段缺失的预期失败

### 业务兼容与来源面板

- [X] T052 [P] [US2] 在 `prdmanage-backend/src/main/java/com/prdmanage/module/presales/OaPresalesSourceMapper.java` 保留售前节点及两种提交时间等补充值的当前来源刷新路径，核验 `prdmanage-backend/src/main/java/com/prdmanage/module/presales/OaPresalesSyncApplier.java` 的预计日采信和整批发布，确保缺键与明确清空、非法与沿用不混写，原核定标记不受影响
- [X] T053 [P] [US2] 在 `prdmanage-backend/src/main/java/com/prdmanage/module/issue/OaIssueMerge.java` 核对运维人员、客户、产品和三种日期的业务映射，确保 `prdmanage-backend/src/main/java/com/prdmanage/module/issue/OaIssueSyncApplier.java` 只向业务合并传入兼容视图，原值保存使用本行实收值，回退结果不覆盖原值
- [X] T054 [P] [US2] 在 `prdmanage-frontend/src/api/oaSync.ts` 为工单、运维及四类技术支持定义只读批次和行的 TypeScript 类型及 GET 封装，保留字符串 ID、流程参数、分页、请求取消、原键及变体类型。按行分页契约接收可空 nodeCheck 及采信批次字符串
- [X] T055 [US2] 在 `prdmanage-frontend/src/components/common/OaFieldHistory.vue` 实现共用的按单批次列表与逐行字段展示，按需加载、按契约展示未采集说明、当前单据空页及部分失败状态，区分各类空值和冲突。正文按文本安全换行，分页右下对齐，换单、失权或迟到响应不得遗留内容。显示统计日、采信批次、明确排除的原因，区分未采信、待核和候选。根据服务端 nodeCheck 展示，不能按当前页重判，无权时隐藏
- [X] T056 [P] [US2] 在 `prdmanage-frontend/src/views/issue/OaIssueSourcePanel.vue` 嵌入共用批次组件，分别按工单与运维路径请求，保持原来源展示和只读限制
- [X] T057 [P] [US2] 在 `prdmanage-frontend/src/views/presales/OaPresalesSourcePanel.vue` 嵌入共用批次组件，传递四类真实流程和单据 ID，切换页签时终止旧请求，保留原业务字段展示
- [X] T058 [US2] 复核 `prdmanage-backend/src/main/java/com/prdmanage/module/integration/OaFieldReadService.java` 的固定字段选择、分页及异常响应与 `prdmanage-backend/src/main/java/com/prdmanage/module/database/DatabaseRowQueryService.java` 的屏蔽逻辑，验证无权排序筛选和跨单下载均不可获取正文、人员、原值或变体。按 T049～T050 对发现的越权路径收紧投影。核验四张旧表 raw_rows 与旧失败下载、日志和审计的升级前后同权结果，保留原授权行为并验证无新增披露
- [X] T059 [US2] 按 `specs/009-audit-oa-fields/quickstart.md` 在隔离库和正常页面复核四组样本、权限变化、敏感内容、分页和直接取值，将结果与原值差异计数写入 `specs/009-audit-oa-fields/acceptance.md`（A03、A04、A09、A10，A15、A16 仅为页面子集）

**检查点**　无需执行首次全量即可从来源页核对四组样本。独立列及变体可读，未增加人工编辑或跨单下载权限。


## Phase 5 · User Story 3 — 按批次保存与按单复核（P2）

**目标**　按 FR-006、FR-008、FR-009 完成五类首次全量和后续批次的复核，保持原定时、权限、绩效与历史保护。对应 SC-004～007。

**独立验收**　重复、未变、仅节点变化的同一张运维双行单应有三批六行，业务单仅一张。首次启用须有五个独立的新全量批次，均省略日期。将首次全量与日常同步置于同一初始数据和时钟下，逐项核对结果与保护边界。

### 启用、重试与绩效回归先行

- [X] T060 [P] [US3] 在 `prdmanage-backend/src/test/java/com/prdmanage/module/issue/OaSyncRunIntegrationTest.java` 增加 GET/POST 初始化契约与五类版本并发测试，覆盖管理员缺运维查看权限、200/202/401/403/422、非法流程或日期、过期版本、双击、活动增量占用、撤权、停止与重启、部分失败仅重试未成功流程。连续两次 BUSY 或 CONFIG_INVALID 均消耗版本，恢复后重放旧版本不建批，核对未绑定时的空计数与实际重放计数（A11～A13）
- [X] T061 [P] [US3] 在 `prdmanage-backend/src/test/java/com/prdmanage/module/issue/OaScheduleIntegrationTest.java` 验证指定日期、默认、原全量与定时入口兼容。日常轮次、调度配置和启用进度互不冒用，活动增量不得当作全量成功。首次点击前、四类成功一类未完成及重启后三个阶段均验证日常新批留存（A12、A13）
- [X] T062 [P] [US3] 在 `prdmanage-backend/src/test/java/com/prdmanage/module/issue/OaLaggingReplayUnitTest.java` 验证本地历史重放、增量未返回、同批重复与空回包的行数边界，核对 REPLAYING 不写本批实收明细或观察。两单同为 [1] 或同为空集合时各记一次失败，重复同单不再计数，覆盖乱序重试（A07、A08）
- [X] T063 [P] [US3] 在 `prdmanage-backend/src/test/java/com/prdmanage/module/presales/PresalesOaSyncIntegrationTest.java` 加入仅变化历史提交字段、迟到重试、终态提交失败、空数组及部分失败样本，断言原观察与预计日发布时点不变。验证失败实际通知覆盖不完整、重复终态无二次通知，录入三行两提交一失败和中断样本（A03、A05、A07、A15）
- [X] T064 [P] [US3] 在 `prdmanage-backend/src/test/java/com/prdmanage/module/performance/ReviewValidTasksIntegrationTest.java` 扩展 008 的五类十单样本，覆盖同一事实被多批引用、回退、再纳入及多行节点冲突，验证先取截止日最近成功观察再判节点，排除单的延期、原扣、实扣及有效扣分行均为零，完成量、无逾期奖励数量和组长平均依据不含排除单（A15、A16）
- [X] T065 [P] [US3] 在 `prdmanage-backend/src/test/java/com/prdmanage/module/performance/ReviewRefreshIntegrationTest.java` 对照同输入的全量与日常自动刷新，覆盖部分失败、当月可更新成绩、跨月、组长平均及签批阻塞。验证受保护时不发布半版（A14、A17）
- [X] T066 [P] [US3] 在 `specs/009-audit-oa-fields/e2e/initialization.spec.ts` 编写隔离浏览器启用、轮询、失败提示、重试及跨入口复查场景，抓取每类实际请求是否省略 date，核对授权变化、旧版与当前绩效提示，含实收两行一单另有重放、连续占用与超时、月表阻塞、十单原因分权（A08、A11、A12、A14～A17）
- [X] T067 [US3] 按 `specs/009-audit-oa-fields/quickstart.md` 分专库运行 T060～T066，记录新入口的预期失败、旧功能基线及同一初始副本的比较方式到 `specs/009-audit-oa-fields/acceptance.md`。对启动、终态、重放、绩效分别留证

### 终态和启用编排

- [X] T068 [P] [US3] 在 `prdmanage-backend/src/main/java/com/prdmanage/module/integration/OaFieldInitMapper.java` 增加启用进度的读取、行锁、版本比较、关联批次及按真实终态恢复。每次受理原子递增 1，连续忙碌或无效时也递增并清空本次绑定。仅本流程 RUNNING 当前绑定的 INITIAL 批次能提交终态并再递增 1。旧版请求和迟到通知只读。状态与字段依照 [data-model.md](data-model.md) 第 2、4 节的 [`t_oa_field_init.state`](data-model.md#2-批次启用与单据)、[`t_oa_field_init.version`](data-model.md#2-批次启用与单据)、[`t_oa_field_init.last_run_id`](data-model.md#2-批次启用与单据)、[`t_oa_field_init.reason_code`](data-model.md#2-批次启用与单据)
- [X] T069 [P] [US3] 在 `prdmanage-backend/src/main/java/com/prdmanage/module/integration/OaFieldReconciliation.java` 按实收行号核对单据与明细、变体、失败或中断范围，按模型验证已提交、实收失败、可证实未处理行三组互斥且恰好覆盖回包，剔除 REPLAY，拒绝重叠、越界或漏行。批次终态不引用业务处理项总数代替原始行数，识别未接入的旧批。沿用 [data-model.md](data-model.md) 第 3、4 节的 [`t_oa_sync_run.raw_row_count`](data-model.md#3-五类明细与字段值)、[`t_presales_oa_sync_run.raw_row_count`](data-model.md#3-五类明细与字段值)
- [X] T070 [P] [US3] 在 `prdmanage-backend/src/main/java/com/prdmanage/module/integration/OaFieldInitialization.java` 设计初始化请求版本映射、进度与安全错误 DTO 及原运行服务调用边界，按绑定流程与批次回传 rawRowCount、capturedRowCount 及原快照 totalCount、processedCount、failedCount。无绑定时数量为空。明确不可启动原因，绩效状态由原授权接口另查
- [X] T071 [US3] 在 `prdmanage-backend/src/main/java/com/prdmanage/module/issue/OaSyncRunMapper.java` 将行数校验接入原终态事务，保留已有失败、停止与部分失败语义。为四类支持的 fail 路径在运行锁内按流程、批次、阶段和规范化原始行号集合防重，失败登记与计数同事务，核对运维失败计数，终态失败时仅重试终态，处理启用进度和重启中断
- [X] T072 [P] [US3] 在 `prdmanage-backend/src/main/java/com/prdmanage/module/issue/OaSyncSettingsService.java` 校验原运维启用状态、允许地址、超时、日期和工单优先级后仅为首次全量构造无日期快照，在 `prdmanage-backend/src/main/java/com/prdmanage/module/issue/OaSyncRunService.java` 按原并发与锁序创建全新绑定批次，复核 active 复用隔离、取消、重启和本地重放。保留运维各终态的覆盖通知，复核中断恢复幂等
- [X] T073 [P] [US3] 在 `prdmanage-backend/src/main/java/com/prdmanage/module/presales/OaPresalesSettingsService.java` 复用四类 FULL 的配置校验，在 `prdmanage-backend/src/main/java/com/prdmanage/module/presales/OaPresalesSyncRunService.java` 将首次全量固定为新批次，处理各流程并发占用与恢复，仅整批对账成功才发布预计日期。保留所有终态的 ReviewCoverageReconciler.finished 通知，失败、部分失败及停止中断为 INCOMPLETE，成功初始为 UNKNOWN，重复恢复不得重发
- [X] T074 [US3] 在 `prdmanage-backend/src/main/java/com/prdmanage/module/integration/OaFieldInitializationService.java` 实现 GET 只读进度和 POST 服务端逐流程分派，先校验 SYSTEM_ADMIN 与 ISSUE/VIEW，逐项比较版本，使用原运行服务的授权检查。进度、建批、审计绑定同事务，网络调用在事务外，忙碌或配置无效不影响其他类，重试只开未成功的新批次。无绑定的已受理尝试同事务记录原因、消耗版本和审计。按绑定批次装配五项数量，不能挪用日常运行
- [X] T075 [US3] 在 `prdmanage-backend/src/main/java/com/prdmanage/module/system/SecurityAuditEvents.java` 按现有安全审计模式对启用与重试记录操作者、流程、请求编号、批次和安全结果，复核日志、下载、错误响应与终态重试无敏感正文或重复审计。未建批尝试允许空批次号并可追溯请求与流程
- [X] T076 [US3] 在 `prdmanage-backend/src/main/java/com/prdmanage/module/integration/OaFieldInitializationController.java` 提供 GET 和 POST /api/oa-sync/field-initialization，落实 versions 结构、拒绝额外字段、字符串版本、状态顺序及 200/202/401/403/422 契约，重放陈旧版本不得再次调用 OA

### 当月核算与配置页面

- [X] T077 [P] [US3] 在 `prdmanage-backend/src/main/java/com/prdmanage/module/performance/review/ReviewOaFactMapper.java` 核对最近成功观察与事实关联，确保仅节点变动也按原有观察路径更新并且运维双入口只计一次，结合 `prdmanage-backend/src/test/java/com/prdmanage/module/performance/ReviewCoverageIntegrationTest.java` 验证首次全量沿用现有月考链路，补充截止日、同单多行及排除后不回取旧节点、无扣分链接仍有授权说明和各终态覆盖通知断言。不得将当前来源替代既往依据。关联遵循 [data-model.md](data-model.md) 第 4 节的 [`t_review_observation.workflow_type`](data-model.md#4-生命周期与一致性)、[`t_review_observation.run_id`](data-model.md#4-生命周期与一致性)、[`t_review_observation.danh`](data-model.md#4-生命周期与一致性)、[`t_review_observation.fact_id`](data-model.md#4-生命周期与一致性)
- [X] T078 [P] [US3] 在 `prdmanage-backend/src/test/java/com/prdmanage/module/performance/ReviewFreezeIntegrationTest.java`、`prdmanage-backend/src/test/java/com/prdmanage/module/performance/ReviewAdjustmentHistoryContractTest.java` 分别验证受保护成绩、原确认履历与人工调整可追溯。对照 `prdmanage-backend/src/test/java/com/prdmanage/module/performance/MonthlyReviewIntegrationTest.java` 复核未受保护当月自动和手工结果，旧月份、已签字、已批准及冻结版本不变
- [X] T079 [P] [US3] 在 `prdmanage-frontend/src/api/oaSync.ts` 增加启用进度 GET、版本映射 POST 和联合状态类型，支持取消轮询及超时后先查结果，保留原 start、latest、cancel 及定时接口。区分可空实收行、保存行、总处理项、已处理项和失败项
- [X] T080 [US3] 在 `prdmanage-frontend/src/views/system/OaFieldInitializationPanel.vue` 实现五类进度和一次启用操作，提示业务单、工单和当月核算影响，分别展示实收行、已保存行和已处理项/总处理项及失败项，空值显示“—”。区分运行中、忙碌、配置错误、部分失败、重试和全部成功。复用已有月度考核状态入口区分同步完成和成绩阻塞。刷新状态不可见时不推断月表已更新。超时只查询，禁止自动用新版本重试
- [X] T081 [US3] 在 `prdmanage-frontend/src/views/system/OaSyncSettings.vue` 嵌入进度面板，打开、刷新和保存配置只读进度，页面切换不重复触发。验证操作权限、只重试未成功流程与日常配置独立，禁止把定时开关作为初始化开关
- [X] T082 [US3] 按 `specs/009-audit-oa-fields/quickstart.md` 用回环样本跑三批六行、同批重试、五类首次全量及恢复，核对五个独立请求、旧批零回填、配置不变、终态无重采及部分失败明细可复查，记录 `specs/009-audit-oa-fields/acceptance.md`（A03、A05～A08、A11～A13）。完整复验 A07 的并发、迟到、事务回滚及终态重试。另验两张重放单行号相同且均失败时分别计数，核验部分失败和中断三组行号与字段合计
- [X] T083 [US3] 按 `specs/009-audit-oa-fields/quickstart.md` 以相同输入、日期和角色分别验证首次全量和日常同步，比较任务、原扣、实扣、完成量、奖励、组长平均和历史保护。十单按来源入口逐笔核对采信批次、可见原因、撤权与零扣分，复核失败通知和成功但成绩阻塞并在 `specs/009-audit-oa-fields/acceptance.md` 登记 A14～A17

**检查点**　五类成功与有失败流程两种路径均可复核。真实启用独立于安装及本地发布，不能以测试库的执行状态替代目标环境进度。


## Phase 6 · Polish　跨故事校验与本地交付

**目标**　验证容量、升级恢复、跨入口回归和版本发布。三组独立验收通过后再统一执行。

- [X] T084 [P] 在 `specs/009-audit-oa-fields/e2e/volume.cjs` 按核对报告的五类行数生成 2,862 单、2,863 行合成基线，补齐 55,016 个核对位置的分类断言和回包上限两侧、协议拒绝、长正文、超时样本，不复制实际人员或原始正文（A18）
- [X] T085 [P] 在 `design/详细设计.md` 同步既有接口兼容性、初始化状态、授权读取、异常码、日常与首次全量的差异以及计分证据选择，递增版本并追加修订记录
- [X] T086 [P] 在 `design/总体设计.md` 同步模块职责、分批留存、容量评估、启用与恢复边界，核对术语和现有架构，递增版本并追加修订记录
- [X] T087 按 `specs/009-audit-oa-fields/e2e/volume.cjs` 顺序执行容量、跨批、超限协议和索引验证，记录行数、耗时、内存、空间增长、按单查询计划和误报成功数至 `specs/009-audit-oa-fields/acceptance.md`（A18）
- [X] T088 在空库与合成 V38 副本复验迁移，再从备份恢复到另一隔离实例。用 `specs/009-audit-oa-fields/e2e/baseline.sql` 和 `specs/009-audit-oa-fields/e2e/migration-check.sql` 比对旧版读取、授权、签批指纹及升级后增量，演练中断处置与保全，记录 `specs/009-audit-oa-fields/acceptance.md`（A19）
- [X] T089 同步 `prdmanage-backend/pom.xml`、`prdmanage-frontend/package.json` 与 `prdmanage-frontend/package-lock.json` 的应用版本、发布时间及更新简要，确认迁移号、锁文件和版本弹窗使用同一发布信息
- [X] T090 按 `specs/009-audit-oa-fields/quickstart.md` 对候选版本依次执行 Maven、npm 类型检查与构建、五套隔离验证、页面及 A01～A19 全量复核，检查本轮报告的通过数、跳过数和失败数，更新 `specs/009-audit-oa-fields/acceptance.md` 及 `plan/plan-20261231-01-OA接口字段独立存储.md` 的实际命令、证据和状态
- [X] T091 按 `specs/009-audit-oa-fields/acceptance.md` 记录的 PID、端口和资源归属停止测试进程及子进程，确认本轮监听已释放。清理可丢弃的测试数据、临时文件和旧构建，保留可回退备份、原始资料及验收证据
- [X] T092 先复核本地工作区的服务归属与运行参数，保留已有调度配置和进程停用策略，月度自动核算按原配置运行。在仓库根执行 `python3 deploy/publish-local.py`，核对重启、健康、运行版本、当前与最近一个历史版本，禁止借发布发起首次全量（`deploy/publish-local.py`）
- [X] T093 从实际登录页和已授权工作区打开版本弹窗，核对版本、时间、更新内容及 OA 进度只读展示，验证无自动采集。将本地结果、未覆盖项、证据和回退位置登记至 `specs/009-audit-oa-fields/acceptance.md` 与 `plan/plan-20261231-01-OA接口字段独立存储.md`（A20）
- [X] T094 在 `specs/009-audit-oa-fields/tasks.md`、`specs/009-audit-oa-fields/plan.md` 和 `plan/plan-20261231-01-OA接口字段独立存储.md` 核对 20 项验收、未完成项及文档版本。确认计划、设计、验证指南与实测一致。逐项更新勾选及修订记录，未执行的登录或现场验证须明确登记

**检查点**　真实执行记录、设计版本、发布信息与清单状态一致。存在未验项时逐条列明，禁止以本计划或单元测试替代现场验收。

## Dependencies & Execution Order

### 阶段及故事依赖

```text
准备 T001～T005 → 共用基础 T006～T021
  → US1 T022～T041 运维双行验收 → T042～T046 五类独立存储
  → US2 T047～T059 原值和业务值对照
  → US3 T060～T083 批次恢复、首次全量和当月核算
  → 交付 T084～T094
```

- 每阶段开始前完成上个检查点。除下方列出的同组任务外，按编号串行。先写断言，再验证基线，按模型、服务、接口、集成的顺序推进。当一组缺少前置交付时，保留未勾选状态。
- US1 先提供可授权读取的单据接口。US2 依赖该接口，用普通同步构造样本即可验收。US3 依赖 US1 的批次与事务及 US2 的来源核对入口。每个故事可从对应的干净副本重新验证，无需保留前一故事测试产生的业务数据。
- 表结构在 T009～T017 集中完成。一旦运行 V39，后续修正使用下一版本。T018、T019、T020 与本次结构变更一并交付。前后端逻辑只在各自指定阶段扩展，禁止同时改同一个 Mapper、测试类或配置文件。
- 允许并行的是不同文件的编写与静态核对。使用同一专库、Maven 输出目录、浏览器端口、共享证据或发布目录的运行操作统一串行。每组都等上一组与中间的串行任务完成后再开始。

### 并行安排

| 阶段 | 进入各组前须完成 | 可并行的任务组 | 组后汇合 |
| --- | --- | --- | --- |
| 准备 | T001 | T002～T004 | T005 |
| 基础 | T005 | T006～T007 | T008 |
| 基础 | T017 | T018～T020 | T021 |
| US1 | T021 | T022～T025 | T026 |
| US1 | T026 | T027～T029 | T030 |
| US1 | T032 | T033～T034 | T035 |
| US2 | T046 | T047～T050 | T051 |
| US2 | T051 | T052～T054 | T055 |
| US2 | T055 | T056～T057 | T058 |
| US3 | T059 | T060～T066 | T067 |
| US3 | T067 | T068～T070 | T071 |
| US3 | T071 | T072～T073 | T074 |
| US3 | T076 | T077～T079 | T080 |
| 交付 | T083 | T084～T086 | T087 |

### 并行示例

- **US1**　T027 维护五类字段目录，T028 定义行与变体对象，T029 处理批次扩展，三者以现有模型和契约为共同输入。完成后由 T030 连接解析器。
- **US2**　T055 交付共用组件后，T056 在工单和运维来源面板接入，T057 在四类技术支持来源面板接入。两处使用同一份 T054 接口声明。
- **US3**　T071 确认共用终态处理后，T072 在运维运行服务接入无日期快照，T073 在四类运行服务复用 FULL。两条路径按 T070 的协议向 T074 提供分派能力。

## 验收追踪

下表列主要实现与验收落点。完整预期、失败边界和证据要求见[项目验收矩阵](../../plan/plan-20261231-01-OA接口字段独立存储.md)。执行时以每个编号的实际结果更新矩阵。

| 验收 | 主要内容 | 对应任务 |
| --- | --- | --- |
| A01 | 五类字段、入参和范围 | T002、T009～T021、T022、T027、T045～T046 |
| A02 | 同号、重复行和位置 | T023～T024、T033～T046 |
| A03 | 类型及分类统计 | T022、T028～T031、T045～T046、T055、T059、T063、T069、T082 |
| A04 | 日期、正文与人员四组 | T047～T048、T052～T059 |
| A05 | 跨批相同、节点与补充字段 | T038～T041、T052、T063、T082 |
| A06 | 键冲突及无损失败 | T025、T030～T031、T037、T042、T046 |
| A07 | 重试、并发、回滚与终态 | T023、T035、T038～T041、T043、T046（子集）、T060、T062～T063、T071、T082（完整） |
| A08 | 本地重放、空数组与增量缺席 | T023～T024、T038～T039、T062、T066、T069～T070、T080、T082 |
| A09 | 单据授权与禁止手改 | T023～T024、T040、T044、T049、T056～T059 |
| A10 | 查看器、脱敏和界面 | T007～T008、T018、T021、T049～T050、T055～T059、T075 |
| A11 | 首次五类真实全量 | T029～T032、T060、T066、T068～T076、T079～T082 |
| A12 | 启用防重、撤权和恢复 | T060～T061、T066、T068～T076、T080～T082 |
| A13 | 默认、指定日期与日常调度 | T024、T032、T061、T072～T074、T079、T081～T082 |
| A14 | 首次与日常同输入比较 | T041、T065～T067、T077～T078、T083 |
| A15 | 日期发布与同批证据 | T047、T052、T063～T064、T071～T073、T077、T083 |
| A16 | 十单按批次核对排除原因与权限 | T023～T024、T034、T036、T049～T050、T054～T059、T064、T066、T077、T083 |
| A17 | 自动核算与历史保护 | T065～T066、T078、T083 |
| A18 | 容量及协议边界 | T025、T031、T084、T087 |
| A19 | 迁移与独立恢复 | T004、T006、T009～T021、T088 |
| A20 | 版本、文档、本地发布与清理 | T019～T020、T085～T086、T089～T094 |

## Implementation Strategy

1. **首个可验收成果**　T041 完成运维一张双行单的端到端核对。此时只在隔离环境演示。
2. **MVP**　T046 完成整个 US1，通过原同步入口及新增按单查询读取五类 75 项独立原值。不能据此宣告全量启用或全部绩效回归通过。
3. **增量交付**　T059 验收来源面板和权限，再到 T083 比较首次全量与日常结果。失败时按单据、批次或启用进度分别恢复。
4. **统一复核**　T094 汇总首轮 94 项，准备 5 项、基础 16 项、US1 25 项、US2 13 项、US3 24 项、交付 11 项。14 组共 44 项可分组并行。
5. **收敛复验**　T095～T102 补齐 8 项，共 102 项。隔离应用、专库、回环 OA 和本地发布均已复核。

## 版本与修订记录

| 版本 | 日期 | 修订内容 |
| --- | --- | --- |
| 1.0.0 | 2026-12-31 | 建立 009 三个用户故事、字段约束引用、分组依赖和 A01～A20 验收追踪。 |
| 1.0.1 | 2026-12-31 | 将复核的十项修正并入现有任务，补齐节点说明、失败对账、启用防重、权限回归及分阶段验收。 |
| 1.0.2 | 2026-12-31 | 登记 94 项完成状态，核对 20 项验收证据和本地发布结果。 |
| 1.0.3 | 2026-12-31 | 登记 T095～T102 完成状态和 1.33.1 本地复验。 |

## Phase 7: Convergence

- [X] T095 CRITICAL 修复 `issue/OaIssueSyncApplier.java` 中运维本地重放成功后再次进入空来源或已升级分支仍累加 UNCHANGED 的问题。按批次和可信单号防重，保留首次合法跳过计数，更新 `OaLaggingReplayUnitTest.java` 的双计数断言并以隔离库验证重复、乱序和并发重放只计一项，终态总数相符，实收行与绩效观察不增加 per Constitution IV、FR-006、T062、T071 (contradicts)
- [X] T096 CRITICAL 在 `integration/OaFieldCaptureService.java` 与两套同步处理器中防止同批同单并发预检同时通过或过期请求在失效校验前重复预留档案及客户编号。保留原锁序、事务内二次校验和失败可重试语义。扩展 `SupportScopeIntegrationTest.java`、`OaSyncRunIntegrationTest.java`，让两个请求经过实际处理器和独立取号事务，核对序列增量与单次处理相同，过期请求增量为零，业务单、明细、观察及计数均不重复 per Constitution IV、FR-006、T035、T082 (partial)
- [X] T097 CRITICAL 在 `specs/009-audit-oa-fields/e2e/initialization.spec.ts` 和 `source-fields.spec.ts` 补隔离浏览器联调。连接隔离应用、专库及回环 OA，从页面显式启动，核对五类实际请求均省略 date、进度与月考阻塞提示。按相同输入比较首次与日常核算，从三个来源入口逐笔核验五类十单的采信批次、排除原因、零扣分及无有效调整项，覆盖仅来源可读、绩效范围不足、撤权与换单。将脱敏结果和未覆盖项登记到 `acceptance.md`，禁止调用真实 OA 或改动历史成绩 per Constitution V、US3/AC5、US3/AC6、SC-005、SC-007、T059、T066、T083 (partial)
- [X] T098 在 `integration/OaFieldReconciliation.java`、`issue/OaSyncRunMapper.java` 和 `specs/009-audit-oa-fields/e2e/reconcile.sql` 区分可证实的中断未处理行与无法解释的漏行。不得仅以任意错误非空或行数差额推定全部缺行为未处理。保留原失败原因并明确标识对账异常，核对已提交、实收失败和可证实未处理行号互斥且完整。补普通异常缺行、真实停止、重启中断及夹有重放的回归，异常批不得发布预计日 per FR-003、SC-002、T045、T069、T071 (partial)
- [X] T099 在 `integration/OaFieldDecoder.java`、`issue/OaIssueBatch.java`、`presales/OaPresalesBatch.java` 及 `performance/review/ReviewOaEvidence.java` 核对原数值令牌与业务投影的关系。避免不同高精度数值经浮点转换后以相同单号归组，无法可靠识别时按单失败。保留同义键冲突证据并使节点冲突进入待核。用两个仅末位不同且投影为同一浮点值的样本覆盖单号、节点和普通字段，核对原值、受限失败证据及节点说明 per FR-003、FR-004、US1/AC2、T028、T030、T037、T042、T077 (partial)
- [X] T100 在 `issue/OaSyncRunIntegrationTest.java` 使用 `specs/009-audit-oa-fields/e2e/fields-009.json` 的 BSCM04 独立期望值，验证同单双行全部 22 项在独立列、工单及运维来源接口的原键、顺序、类型、原值和行次，含相同行及不同值。与四类 53 项合并登记逐项差异数，字段总数和空值汇总不能替代原值比较 per SC-001、SC-002、T041、T046 (partial)
- [X] T101 在 `presales/PresalesOaSyncIntegrationTest.java` 补充与 `OaPresalesSyncRunService.recover()` 相同的事务恢复路径，覆盖四类支持 INITIAL 批次已有单据提交后中断。核对绑定批次、进度版本、已提交明细、未发布预计日、覆盖状态 INCOMPLETE 及日常同步继续留存。再次恢复不重复通知、不递增版本、不外呼，原无参恢复用例不能作为正式恢复证据 per FR-008、FR-009、T063、T073、T082 (partial)
- [X] T102 增强 `integration/OaFieldReconciliation.java` 的变体对账。按原行和字段核对主列类型、值与各次变体，拒绝缺键列挂变体、同值变体与主值不符或实际冲突与 CONFLICT 标记不符。补合法同值异名、真实冲突及隔离库故障样本，验证异常不报整批成功且不发布预计日 per FR-003、FR-006、T069、T073 (partial)
