# 008 现有核算路径与设计取舍

**版本** 1.0.0　**日期** 2026-12-30　[规格](spec.md) · [计划](plan.md) · [只读核查](../../prompt/prompt-20261230-01-OA节点与当月绩效核算.md)

## Phase 0 范围

以 1.31.1 源码、V38 和已确认的 008 规格为基线。下文类名默认指[月考模块](../../prdmanage-backend/src/main/java/com/prdmanage/module/performance/review/)。本轮调研未调用 OA 或重算成绩。

### 1. 先按最新节点判定是否纳入

**Decision** 在 ReviewOaEvidence 集中维护分流程白名单。保留原文，比较时只去首尾空白和完整编号与中文名之间的横向空白，识别完整 05D、05E。清单见 [FR-001](spec.md#functional-requirements)。明确未命中返回 UNASSIGNED，ReviewTaskSelection 优先产出 EXCLUDED，延期 0。节点确实缺失或多行节点冲突时待核。单一明确排除节点不因日期字段异常转为扣分项。无法区分旧冲突成因时保留待核，不猜测。

**Rationale** 现有 canonical 把带图书后缀的 05D 折为无后缀，未处理 E。effectiveQuality 只重判 UNASSIGNED，并把 00结束 用于所有流程。需覆盖旧 WORKING、DONE、UNASSIGNED 三种方向。旧逻辑曾合并两种 05D，同单多行存在该歧义时须查证原行，互相冲突不能选第一行。

**Alternatives considered** 全局增加 00归档 会误纳其他四类。先计算再抵扣会污染原扣、奖励资格和调整列表。只修改同步入口无法覆盖原有记录。

### 2. 已同步旧单的完成时间

**Decision** 新同步在同一次观察内采集原节点和对应处理时间，按新版判定生成事实并参与摘要，保留旧判定函数解释旧版。旧单优先使用可核实的事实。仅对新纳入且处理日期缺失的 05E、售后 00归档 和需消歧的旧记录，批量核验同单留存原文。核实流程、单号、来源 ID、完整节点、成功批次归属、唯一有效处理时间。按上海业务日取值。若无可靠证据，记录具体待核原因，等后续正常成功同步。

**Rationale** ReviewOaFactMapper.LATEST 按截止日内每类每单的最大成功观察批次选择。相同摘要可复用旧 fact_id，事实的 run_id 不一定等于最新观察批次。旧解析只为 DONE 取完成时间。此前本地只读核查发现 18 条售前 05E、4 条售后归档原来被排除，其中 5 条原始日期落在 12 月，均无有效计划日。这些是待核验候选，不能承诺新增 5 单或据此推算个人得分。

**Alternatives considered** [OaPresalesBatch](../../prdmanage-backend/src/main/java/com/prdmanage/module/presales/OaPresalesBatch.java) 的售前业务摘要未包含补充节点和处理时间。[OaPresalesSourceMapper](../../prdmanage-backend/src/main/java/com/prdmanage/module/presales/OaPresalesSourceMapper.java) 的 refreshSupplemental 可只替换 raw_rows。单凭 content_hash、synced_at 或当前业务状态均不足以证明同批。禁止用新原文补旧月、自动调用补采或将流程归档日冒充处理日期。

### 3. 方案默认选择及兼容

**Decision** 继续对外使用规则 3。引入内部节点口径标记 `oaNodePolicy=008`，随新核算写入已有期间来源水位。只有正式启用、到达启用月的上海当前月默认选择规则 3 和 008。正常启动无需另行登记新方案。保留已有启用记录及审计。旧 scoring-from 参数不再决定本月选择，也不得回写、推迟当前方案或因与已登记月不同而阻断当前月服务。历史按原发布规则和水位校验。只读预览不切换正式状态。对不可识别的规则或策略拒绝发布并提示核查。

**Rationale** ReviewExpectedMonthInitializer 和 ReviewPeriodService 原来依赖 scoring_from_month 或显式参数。规则 3 已包含本次要求的奖励、人工事项和组长平均。ReviewInputService 已比较完整水位；增加标记能让已有规则 3 在同日、同批时也复核一次。ReviewRefreshStatusService 需避免在标记切换前把旧版报成 CURRENT。

**Alternatives considered** 新增公开版本会牵动管理项授权、组长指纹、依据、提案表单及多处版本判断。直接改变所有旧版解析会阻塞往月同依据调整及冻结。保留双口径与既有快照更利于审计。

### 4. 角色、刷新和权限

**Decision** 复用 ReviewRoleService.apply、ReviewAssignmentMapper、ReviewMembershipMapper、ReviewRefreshInputs、ReviewRefreshService 与页面轮询。先用隔离样本验证，发现不一致再修正相应环节。核查保存期间、角色变更序号、实际名单、两组均分及权限收回。自动和手工核算共用发布事务。

**Rationale** 当前角色已取最近有效的分配，月初归属只约束应考范围。第 35 版 169 人比对零差异不能证明变更后的可见时限。后台和页面各有约 10 秒节奏，需测量保存到页面可见的完整时间。只要成员个人贡献或名单改变，即使均分取整后相同也必须检查签批保护。

**Alternatives considered** 改写月初人事记录会改变应考范围。前端代调核算需要额外授权，关闭页面后不能保证自动刷新。同步保存时阻塞等待全月计算会增加冲突和重试。

### 5. 调整与可追溯性

**Decision** 每版保留排除输入和原因，不为其建立个人有效任务关联。沿用 ReviewAdjustmentChangeMapper.decisions 取月内最后核定，只有再次有效且符合原核定条件才应用。ReviewCoverageMapper.observed、冻结差异判断、ReviewOaBackfillService 的重分类提示分别采用目标期间口径，核查与核算一致。

**Rationale** ReviewRevisionMapper 已跳过 EXCLUDED。调整查询及写入均要求 INCLUDED 和原扣大于零。原版调整历史依赖原版输入，当前排除不能删除历史或让已核定值继续扣分。节点纳入也不意味着五类来源均完整。

**Alternatives considered** 伪造一条人工免扣会产生错误审计。清空旧核定会破坏再次纳入及追溯。按当前原单实时重算已发布依据会破坏同版对账。

## 决策结论

现有 V38 字段足够表达方案标记、输入和证据。计划无新增表、接口、授权动作或依赖。需在实施中用反例证明来源归属、版本切换和 60 秒时限，验收方法见[复验指南](quickstart.md)。

## 版本与修订记录

| 版本 | 日期 | 修订内容 |
| --- | --- | --- |
| 1.0.0 | 2026-12-30 | 完成节点、历史来源、默认方案、角色和扣分调整五项技术调研。 |
