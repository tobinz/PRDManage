# 008 核算数据模型与状态转换

**版本** 1.0.2　**日期** 2026-12-30　[规格](spec.md) · [调研](research.md) · [接口契约](contracts/reviews.md)

## 1. 数据归属

沿用 [截至 V38 的迁移结构](../../prdmanage-backend/src/main/resources/db/migration/)，本设计只扩展来源水位的可选内容，现有列、约束和历史数据保持原值。

| 实体 | 关键字段及关系 | 约束 |
| --- | --- | --- |
| 来源与批次 | 工单 t_issue_oa_source、其余四类 t_presales_oa_source，分别关联 t_oa_sync_run、t_presales_oa_sync_run | BSCM04 共用原工单。只有截止日前成功结束的同步可参与，按上海次日零点换算 UTC 开区间上界 |
| 观察与事实 | t_review_observation(workflow_type,run_id,danh) → t_review_oa_fact.id。事实含 source_id、node_name、owner_ids、quality、completion_field、completed_at、plan_on、expected_state、digest | 每种流程每单取最新成功观察。摘要相同可复用事实，source_version 取观察批次，不以事实首批代替。保留原文和历史事实 |
| 月份与规则 | t_review_cutover 的 state、activation_month、scoring_from_month、expected_from_month；t_review_period 的 month、revision、version、rule_version、cutoff_date、source_watermarks、state | revision 为成绩版次，version 为并发控制。既有规则 1、2、1E、2E、3 继续可识别 |
| 按版任务 | t_review_input(month,revision,source_type,source_key) 唯一，含 fact_id、source_version、planned_on、completed_on、overdue_days、state、reason；t_review_owner 关联负责人 | 同版同单一条。多人各自完整承担，不因运维双入口复制。只在新版本产生新输入 |
| 人员与角色 | t_review_assignment 的 user_id、effective_month、role_id、version；t_review_roster_history 保存归属依据；t_review_member 保存当期人员及角色 | 取有效月不晚于本月的最近分配，最近记录的空角色表示撤销，不回退至上一个非空值。未到期安排保留 |
| 个人及组长 | t_review_sheet(month,user_id,revision) 关联 t_review_line、t_review_task、t_review_event | 每版角色、规则、参与人及分项可核对。组长按同版个人贡献平均，分项不得为负，待核总分与零分分开 |
| 调整 | t_review_adjustment_change 与 t_review_task.adjustment_change_id、effective_deduction | 核定按月、人员、指标、类型、单号定位，旧版输入编号不能直接操作新版。旧变更记录保留 |
| 刷新与保护 | t_review_refresh 的 role_seq、applied_role_seq、attempt_seq、published_revision；t_review_refresh_log、t_review_write_request、t_operation_log | 角色保存与变更信号同事务，核算及审计同事务，重复请求复用成功回执。仅记录必要编号、原因及计数 |

### 既有字段约束

以下为现有迁移中的字段及本次使用条件。除标注可空外均非空。大整数列使用 BIGINT，所有按月定位的 DATE 取上海月首。字段引用按表名区分。

| 字段 | 类型和使用条件 |
| --- | --- |
| `t_oa_sync_run.status`、`t_presales_oa_sync_run.status` | VARCHAR(24)，仅 SUCCEEDED 参与候选选择，其他状态仍参与查证原文是否被覆盖 |
| `t_oa_sync_run.finished_at`、`t_presales_oa_sync_run.finished_at` | DATETIME(3)，可空。空值或不早于上海截止次日零点对应 UTC 时刻的批次不入选 |
| `t_review_observation.fact_id` | 大整数。以流程、单号和事实编号联合关联事实。事实可跨批复用 |
| `t_presales_oa_source.raw_rows` | JSON，按原单多行读取。可被后续同步替换，采信条件见[同批证据](#同批证据) |
| `t_review_owner.user_id` | 大整数，在同一输入中人员唯一 |
| `t_review_member.month`、`t_review_member.user_id`、`t_review_member.role_id` | 前两项为 DATE 和大整数，组成主键。角色为可空大整数，空角色保留待核语义 |
| `t_review_adjustment_change.month`、`t_review_adjustment_change.user_id`、`t_review_adjustment_change.indicator` | DATE、大整数、VARCHAR(32)。前两项关联当期成员，技术支持指标为 SUPPORT，产品研发为 RD |
| `t_review_adjustment_change.source_type`、`t_review_adjustment_change.source_key` | VARCHAR(16)、VARCHAR(160)，可空。自动任务两者必填，按五类 OA 或 RD_TASK 与单号定位，人工事项两者为空 |
| `t_review_adjustment_change.operation`、`t_review_adjustment_change.fixed_deduction` | VARCHAR(24)、可空 DECIMAL(8,2)。任务使用 SET 或 RESTORE，仅 SET 必填非负核定值。人工事项使用 ADD、EDIT、REMOVE、ZERO、CLEAR_ZERO |
| `t_review_sheet.role_id`、`t_review_sheet.rule_version`、`t_review_sheet.version` | 可空大整数、VARCHAR(64)、大整数。前两项为当版角色和计分规则，末项为个人表并发版本，初值 0 |
| `t_review_sheet.state`、`t_review_sheet.total` | VARCHAR(16)，取 PENDING、READY、FROZEN。总分为可空 DECIMAL(8,2)，有值时非负，待核空值不显示成零 |
| `t_review_sheet.self_confirmation`、`t_review_sheet.approval` | 可空 TEXT，分别保存本人签字和批准。按原有签批判定及指纹保护 |
| `t_review_line.score`、`t_review_line.bonus` | 可空 DECIMAL(8,2)。得分非空时不得为负，有权重时不超过基础分两倍，无权重时不超过 5 分。奖励按规则 3 汇总 |
| `t_review_event.sheet_id` | 大整数，关联同版个人表，与事项键共同唯一 |
| `t_review_refresh.state` | VARCHAR(16)，取 WAITING、RUNNING、CURRENT、BLOCKED、FAILED，详见[一致性与恢复](#4-一致性与恢复) |
| `t_review_refresh_log.attempt_seq` | 正大整数，同月刷新尝试序号唯一 |
| `t_review_write_request.request_id` | VARCHAR(96)，与操作者、动作、目标联合唯一。相同载荷重试复用成功回执，异载荷拒绝 |

## 2. 判定口径与证据

内部候选上下文包含考核月、截止日、计分规则、节点口径、来源批次、角色序号和基准版次。新口径在 `source_watermarks` 增加当前节点标记与本月首次使用版次。沿用 `t_review_period.source_watermarks.cutoff`（截止日）、`t_review_period.source_watermarks.batches`（来源批次）、`t_review_period.source_watermarks.coverage`（覆盖状态）、`t_review_period.source_watermarks.ruleVersion`（扩展规则版本）、`t_review_period.source_watermarks.inputDigest`（输入摘要）。旧水位同时缺少两项节点标记时按原格式复核，禁止补写默认字段导致历史比较不等。未知非空标记、未知计分规则、缺损水位均不得静默改用新值。

| 使用场景 | 口径 |
| --- | --- |
| 正式启用且到期的本月首次、手工核算、自动刷新 | 规则 3 + 008。旧版即使同日同批，仍需一次比较和受保护发布。已是相同规则、水位、名单和截止日则自动核对不升版 |
| 本月调整或个人表保存 | 要求已发布版与目标口径、日期和来源一致，落后则提示等待或刷新，避免借保存升级 |
| 历史查询和调整、冻结校验 | 已发布版自己的规则、截止日、节点口径和快照。旧版本不能因今日默认配置被动改判 |
| 显式历史核算 | 保持 1.31.1 既有授权及原月规则选择，已发布历史月须核算人和月份单独授权。008 已发布月份延续 008，不因跨月降级。无历史版且早于功能生效的旧月走原有历史路径 |
| 未启用、仅预置、未到启用月、冻结 | 不因默认最新方案而启动发布。预览只读 |

### 版次与节点口径

[期间表](../../prdmanage-backend/src/main/resources/db/migration/V24__review_period_and_cutover.sql) 每月仅一行，发布会替换水位。本期仅允许同月从原口径单向切换一次到 008。利用这一条件保存边界，不复制每版完整水位。

| 水位字段 | 定义 |
| --- | --- |
| `t_review_period.source_watermarks.oaNodePolicy` | JSON 字符串 `"008"`，表示当前已发布版使用 008。历史原格式不含此键 |
| `t_review_period.source_watermarks.oaNodePolicyFromRevision` | JSON 字符串，正整数十进制，无前导零，不大于该月当前已发布版次。仅与上项同时出现，值为该月首次成功发布 008 的成绩版次 |

1. **读取**。先校验月份、已发布版次和原水位完整性。未发布的初始期间按原初始化逻辑处理。已发布且两键均缺失时按原格式解释。只出现一键、类型或取值错误、越界、008 与计分规则不符时拒绝复核和写入，提示核查，禁止猜测或补填。不得用计分规则 3 单独推断节点口径。
2. **比较**。目标为 008 时，若本月已有合法边界，后续候选与末次复验均复用它。首次切换用锁定基版的下一成绩版次构造两键。比较完整的候选水位，当前口径仍参与比较。原口径候选保持原格式。同日同源的已升级月份再次核对时不得按下一版重建边界。
3. **发布**。自动、手工及合法调整共用同一事务和期间并发校验。成功才写入边界，此后同月无论重新核算、调整或跨月后获准处理，都不得改写边界、降级或丢键。失败、受保护冲突及无变化复核均不推进版次。冻结只更新必要状态和并发版本。新月单独确定边界。
4. **追溯**。按请求定位的实际成绩版次和月份读当版个人表、输入、核定及事实。早于边界使用原口径，等于或晚于边界使用 008。例为第 35 版原规则 3、第 36 版首次 008、第 37 版调整，边界始终为 `"36"`。证据来自各版快照，禁止用当前水位中的截止日、摘要、名单或可变原文重算旧版。旧版只读追溯与单独授权的历史核算分开。

### 节点与日期

五类 OA 的单号字段为 `COM04.DANH`、`SER01.DANH`、`BSAL05.DANH`、`BSCM04.DANH`、`SER02.DANH`，按流程与单号联合定位。同单多行须逐行核对，跨流程同号分别处理。当前节点字段为 `COM04.NODENAME`、`SER01.NODENAME`、`BSAL05.NODENAME`、`BSCM04.NODENAME`、`SER02.NODENAME`，判定如下。

| 流程 | 唯一待处理 | 已完成集合 | 计划与完成字段 |
| --- | --- | --- | --- |
| COM04 | 02任务确认与处理 | 03检查确认、00结束 | JIHUAWCRQ、TJRQ02 |
| SER01 | 05D工程师处理（图书） | 05E费用承担部门审批、06任务关闭、00结束 | YUJWCRQ、TJRQ05D |
| BSAL05 | 06软件处理 | 07软件归档、08到货验收、00结束 | JIHRJDZRQ、TIJSJ |
| BSCM04 | 04问题处理 | 05归档确认、00结束 | YUJWCRQ、SHIJWCRQ |
| SER02 | 05工程师现场处理 | 08任务关闭审批、00归档 | YUJWCRQ、TJRQ05 |

1. 将 NODENAME 仅去首尾空白和完整编号与中文之间的横向空白（含空格、制表符、全角空格）。编号与名称之间换行不匹配。按流程和整名匹配。05D 与 05E 各是完整编号，05 D、05费用承担部门审批、无图书后缀的 05D、售后 00结束 均排除。
2. 对选定的最新事实按目标口径重判。WORKING 和 DONE 是节点状态，不保证纳入当月。明确其他节点直接 EXCLUDED，延误天数为 0。节点缺失、实质冲突、来源不能确认时 PENDING，不能把不同节点合并成一条完成记录。对同一来源多行先核实是否真为同一节点。
3. 新观察校验唯一完成字段，保存可信 UTC 时间和原字段名。旧 05E、00归档 等按[同批证据](#同批证据)判定，不能只把原 UNASSIGNED 改为 DONE。
4. 首次成功核准后将日期、原因、原事实引用、批次和来源摘要固定在该版输入及水位中。同一口径下再次验证相同事实与观察批次时沿用该版已固定的处理日期，不能拿今天的 raw_rows 重解释往月。新成功观察才允许以其自身证据更新。当原输入为待核且未能确定日期时不得用后续未成功批次修复。历史查询从原版读取，不依赖可变原文。
5. SER01、SER02 按既有预计日规则识别 VALUE、CLEARED、MISSING、CARRIED、INVALID。缺少可信计划日的正常空值不计延期，异常值且无可信日期按原规则待核。不得回退申请日加七天。保留旧版解释和正常的最近可信日期沿用条件。

### 同批证据

1. **选观察**。按流程、单号取截止窗口内最大成功观察批次，核实业务来源 ID、原事实引用及其节点。优先采用同一口径和观察已固定的当版结论，或能证明对应处理字段的不可变事实。复用事实时以观察批次为准，不能以事实首次入库批次替代。明确的单一排除节点直接结束判定，日期异常也不触发补证。旧别名曾合并多行导致节点不明时先消歧。
2. **证明原行归属**。仅在旧单缺证或原节点需消歧时走此路径。核实[同步写入](../../prdmanage-backend/src/main/java/com/prdmanage/module/presales/OaPresalesSyncApplier.java)与观察同事务且有可追溯的写入路径。可接受该批次可定位到同一来源的原行快照，或能证明当前留存行是该次写入或等值复用的完整链。后者必须同时满足下列三项。无法确定写入路径或缺失链路时停止补证。
   - 关联单据的流程、单号和来源 ID 与事实一致。可核实路径要求已知该批使用的写入实现，正常逐单事务在保存或等值复用来源后立即登记观察，且能排除事后补建、遗漏观察和事务外改写。仅“过往有一次成功观察”不构成证明。售前内容未变时核查补充原行刷新，售前业务摘要不含完整节点及处理时间。售后等值复用须验证参与比较的字段确实覆盖节点和处理时间。
   - 在同一核对快照下检查目标批次至读取时所有可能写入该单的批次及观察，包含未成功、未结束、晚到和统计截止以后的记录。仅有截止日前成功批次列表不能证明原文未变。存在后来覆盖、批次交叠顺序不明、补建观察无法追溯或无法排除其他写入时，不采用可变原行。发布前在来源锁内复核，变化则放弃候选。
   - 逐行核实 DANH、完整节点、目标处理字段及其唯一有效值。重复等值只计一次，错单、冲突、缺少可信时间或仅有业务摘要、时间戳相符均不成立。取证时间窗约束批次，完成日晚于统计日按第 3 节判断。
3. **落定**。核准后按版保留输入、日期、原因、事实和观察批次，来源摘要纳入当版水位。无法证明时记录具体待核原因，不计奖扣，不自动补采。后续失败批次不能修补既有待核。新成功观察可按自身证据重判。

## 3. 扣分和状态转换

| 当前输入或变更 | 结果与联动 |
| --- | --- |
| 节点已排除，即使计划日早于月初 | EXCLUDED，overdue_days=0，无个人有效任务关联。原扣、实扣对成绩贡献均为 0，不创建虚构的免扣记录 |
| 有效节点缺完成凭据、责任人待核或来源冲突 | 按异常规则标明 PENDING，异常项不计奖励量和扣分。不能将 DONE 缺日期视为持续待处理 |
| 月初前完成 | EXCLUDED。完成日晚于统计日的按统计日未完处理 |
| 有效待处理或本月完成 | INCLUDED。截止为统计日与可采信完成日的较早者。首扣日取计划次日和本月首日的较晚者。截止早于首扣日或无计划则 0 天，否则含首尾按自然日计。每单每天原扣 0.5 分 |
| 已扣分后转排除 | 刷新本月未保护成绩，撤掉该单本月全部扣分贡献及奖励计数，联动个人、相关组长、调整清单和合计。旧版历史、审批、原因不删除 |
| 排除后再纳入 | 重算有效天数。适用的 SET 取原扣和最近核定的较小值，RESTORE 取原扣。原扣为零不形成有效扣分行 |
| 调岗、撤销、跨组 | 重算当月整月模板和适用人工事项。撤销后仍应考则缺角色待核。原组、新组同时按本人及同类组员的个人分重建平均，成员不重复，平均向下取整 |

沿用[规则 3](../007-update-review-scoring/data-model.md)。N 计有效本月完成量，M 是其中有有效计划的数量，D 是未取整实扣合计，含在途。主项 N、M 分别超过 30 后每满 5 加 1，各限 5，M 奖励要求 D 为 0。20 分项不加奖。封顶、取整、人工事项和产品研发来源保持原规则。

## 4. 一致性与恢复

- 角色变化进入 WAITING，任务进入 RUNNING，成功同版显示 CURRENT，受保护冲突 BLOCKED，其他失败 FAILED。状态与期间 PENDING、READY、FROZEN 分开。未应用角色序号或新策略尚未发布时不能报 CURRENT。
- 同一次比较、发布、未变化确认和末次复验使用相同口径。保持 ReviewSourceLock、期间锁及原有并发校验，复核批次、截止日、名单、角色序号、输入摘要和基准版本。跨日、跨月或变更冲突丢弃候选，重新核对当前月，禁止半版发布。
- 规则变化、个人分、依据、组长参与人或贡献变化涉及签字或批准时阻断，冻结始终拒绝。签批指纹及原有历史授权保持。失败时事务回滚，成功后的旧版仅供追溯。部署回退前先停止新发布，按[复验指南](quickstart.md)核对备份和兼容性。

## 旧售前节点与同单追溯

新观察中严格判定的 SER01 WORKING 摘要保存为 `008:` 加无填充 Base64URL 编码的完整 SHA-256。旧摘要不改。同一观察已有当版固定结论时沿用。否则，旧 WORKING 优先核实原行，原行不可采信时须能证明成功批次原始行数、单数和观察数相等且无失败。仍有多行歧义时待核，不能凭代表行确定图书后缀。

同单旧依据经当前调整权限、变更号和当版来源验证后，按当版人员、输入和个人任务关联核定。没有新调整流水的发布版仍有独立输入。已排除且无个人任务时须验证当版责任人，不套用旧核定。

## 版本与修订记录

| 版本 | 日期 | 修订内容 |
| --- | --- | --- |
| 1.0.0 | 2026-12-30 | 说明现有表、节点口径标记、证据采信、分数及刷新状态。 |
| 1.0.1 | 2026-12-30 | 补全 30 个既有字段的定义，规定首次 008 版次、同批证据与复核边界。 |
| 1.0.2 | 2026-12-30 | 补充旧节点消歧、严格解析摘要与同单跨版关联。 |
