# 009 接口契约 · OA 同步及来源核对

**版本** 1.0.2　**日期** 2026-12-31　[实施计划](../plan.md) · [存储模型](../data-model.md) · [字段表](fields.md)

下列接口适用于应用 1.33.0 和 V39。复用登录、`Result<T>`、错误体中的 errorCode 与 requestId。ID、并发版本均为十进制字符串。时间带时区，业务日期为 YYYY-MM-DD。普通分页参数 `pageNum` 从 1 开始、`pageSize` 默认 10，可选 10、20、50、100，结果为 items、total、pageNum、pageSize。

## 1. 系统向 OA 请求

- POST 到各流程已启用、通过允许清单校验的地址。沿用 JSON、拒绝重定向、连接和请求超时、取消及字节上限。示例全量 `{"wftype":"SER01"}`，增量 `{"wftype":"SER01","date":"2026-12-01"}`。全量必须省略 date，不能发送 null、空串或配置日期。
- 仅接受 HTTP 200、字符串 code 等于 "0"、data 为数组的完整响应。空数组为实收 0 行。超时、超限、协议错误、非法 JSON 或重复同名键按原路径报错。不能解析一部分后标成功。可识别的单据错误按单失败，其他单据仍按原规则处理。
- 工作流由当前运行决定，不信任行内流程、调用人提交的表名或 URL。文档键按 ASCII 大小写识别，值保留原文。具体键和行内变体处理见[逐字段契约](fields.md)及[数据模型](../data-model.md)。响应不写通用日志。

## 2. 原同步入口保持兼容

| 入口 | 请求及响应 |
| --- | --- |
| `POST /api/oa-sync/presales/runs?workflowType={flow}` | 原四类 COM04、SER01、BSAL05、SER02。沿用 DEFAULT、INCREMENTAL 带 startDate、FULL 不带日期及原缺省语义。继续保留旧调用未指定流程时的 SER01 约定 |
| `POST /api/oa-sync/runs` | BSCM04。保留省略 startDate 取配置日期及指定日期覆盖的行为。首次全量由服务内部选择专用快照，旧客户端不用改参数 |
| 查询/停止 | 在原 runs 路径后接 `/latest`、`/{runId}` 的 GET，或 `/{runId}/cancel` 的 POST。四类继续带 workflowType。沿用原失败下载权限、步骤与计数 |
| 日常调度 | 按既有五类日期快照和调度授权执行。原启动返回 HTTP 202，data 含 runId、reused。活动批复用不代表首次全量完成 |

自新版新建的首批真实同步起保存请求条件及实收明细，覆盖日常手工、定时和首次全量。日常采集不等待首次全量。历史状态更新、本地重放及绩效重读均不产生实收明细。旧来源详情、审批、调整和只读拒绝接口保持原契约。

## 3. 首次启用

系统管理的「OA 同步配置」显示“首次全量同步”及五类执行进度。使用现有管理员身份，服务器再次验证 SYSTEM_ADMIN 与运维管理所需的 ISSUE/VIEW。无权者不能查询或启动五类初始化。普通同步的原权限不扩展。页面提示将更新技术支持、工单和可核算的当月成绩。配置保存、页面打开、进程启动和 Flyway 迁移均不调用 OA。

| 方法和路径 | 输入 | 结果 |
| --- | --- | --- |
| `GET /api/oa-sync/field-initialization` | 无 | HTTP 200，返回五类进度及是否全部完成。只读，不启动或续跑 |
| `POST /api/oa-sync/field-initialization` | `versions` 必须给出 GET 返回的五个流程版本。禁止指定日期、人员、目标地址、批次号或其他流程 | 服务端对各未完成流程分别复核和建批。存在进行中或新建批次返回 HTTP 202，均已结束或本次无可启动流程返回 200。结果与 GET 同形，按各项状态判断 |

首次启用请求示例，版本值必须按实际 GET 填写。

```json
{"versions":{"COM04":"0","SER01":"0","BSAL05":"0","BSCM04":"0","SER02":"0"}}
```

data 内含 `complete` 与 `items`。顺序同上，每项有 workflowType、state、version、runId、runStatus、reasonCode、requestDate、rawRowCount、capturedRowCount、totalCount、processedCount、failedCount。reasonCode 仅返回安全枚举。进度只含计数和状态，不含业务原文。

| 进度数量 | 来源与单位 |
| --- | --- |
| `rawRowCount`、`capturedRowCount` | 当前绑定流程及批次的有效回包行数、已提交实收明细行数。无有效响应时实收数为 null，有效空数组为 0。重放均不计入 |
| `totalCount`、`processedCount`、`failedCount` | 复用同一流程及 runId 的原运行快照，总处理项、已处理项和其中的失败项。已处理为新建、更新、未变、失败之和，可含重放。未确定的数量返回 null，页面显示“—” |

未建批时 runId、runStatus、requestDate 及全部数量均为空。不得用最新日常批的数量补位。下例为 items 中的一项。两行属于同一单，没有重放。

```json
{"workflowType":"BSCM04","state":"SUCCEEDED","version":"2","runId":"406","runStatus":"SUCCEEDED","reasonCode":null,"requestDate":null,"rawRowCount":2,"capturedRowCount":2,"totalCount":1,"processedCount":1,"failedCount":0}
```

- 服务端逐流程提交，前端只读轮询。仅当前版本且状态为 NEW 或 RETRYABLE 时受理，同事务将版本加 1。版本不相等、运行中或已完成时只返回该项当前进度，不建批、不消耗版本。客户端超时先 GET，禁止自动用新版本重试。
- 每类复用原有运行服务和并发约束。先校验配置启用、地址、超时、起始日期及运维优先级，再仅将此次运行快照日期置空。创建新批次并绑定进度，禁止借用活动批。日常任务占用时返回 RETRYABLE / BUSY，配置无效返回 RETRYABLE / CONFIG_INVALID，不绑定该日常批次。其他类可独立执行。不得覆盖计划配置、冒充定时轮次或占用其完成标记。两种未建批结果也消耗版本，清空本次批次绑定，保留历史审计。连续两次 BUSY 即使状态未变也分别递增。旧请求在占用解除后仍不能建批。
- 仅 RUNNING 绑定的当前 INITIAL 批次可提交终态，版本再加 1，重复或过期通知忽略。只有该实收全量批次状态为 SUCCEEDED 且行数一致，该项才完成。部分失败、失败、手动停止、服务中断对应 PARTIAL_FAILED、FAILED、STOPPED、INTERRUPTED，保留批次号供定位。重启按原运行表终态核对，授权人员只能用最新版本显式重试 RETRYABLE 项，成功建批时使用新批次。全五类成功后 complete 为 true，不能通过重复点击或重启重置。
- 各终态按[数据模型](../data-model.md)通知绩效覆盖，非成功保留 INCOMPLETE。仅整批对账成功才发布售前售后业务预计日，成功初始覆盖为 UNKNOWN。`complete` 仅代表五类首次全量均已成功。按现有权限另查 `GET /api/performance/reviews/{month}/refresh-status` 显示当月刷新、阻塞及保留版本。无权或无法核实则不推断核算成功。审计按操作者、流程、请求编号、结果与可空批次号登记。

## 4. 按单核对

沿用以下来源路径作为前缀，新增 GET 子资源。先检查当前可见范围，再用业务单实际来源关联流程、单号及批次，不接受客户端传入任意单号。

| 前缀 | 额外条件 |
| --- | --- |
| `/api/presales-supports/{id}/oa-source` | 两个新 GET 均须携带 `workflowType` 查询参数，核验四类之一、requireWorkflow 和 requireReadable |
| `/api/issues/{id}/oa-source` | 工单 requireReadable，确属 BSCM04 |
| `/api/technical-support/operations/{id}/oa-source` | 先 requireOperationsSource 再执行同一工单可读校验，两入口返回同一份明细 |

| 后缀 | 返回内容 |
| --- | --- |
| `/batches` | 按 runId 降序分页。每项含 workflowType、runId、origin、requestDate、dateProvided、status、finishedAt、rowCount。只显示该单已提交且运行已结束的批次。部分失败明确标记。无可显示批次时返回空页，说明仅留存新版新建批次，旧批不补造 |
| `/batches/{runId}/rows` | 在该单、该流程、该批内按 detailNo 升序分页。分页对象另含可空的 nodeCheck。每行含 sourceLine、detailNo、fields。字段按文档位置排列，缺键也必须返回类型，不能在分页或序列化时省略 |

单项示例为 `{"key":"tjrq05D","label":"05D节点提交时间","kind":"STRING","value":"2026-12-17 11:27:33.120"}`。value 为保真字符串或 null，所有类型按[数据模型](../data-model.md)解释。冲突时返回 variants 数组，每项含 originalKey、occurrenceNo、kind、value。核对页直接使用独立列，不读取 rawRows 拼装。禁止全批跨单明细下载。

**节点核对**　三个入口共用 `nodeCheck`。先按原规则核验来源，再由服务端按当月月考的原有查看权限和数据范围复核。复核范围覆盖整单时才提供判断。仅能读来源、无法确认绩效范围或未开启月考时返回 null，不返回绩效原因或采信批次。失去来源权限按原规则拒绝。不得据此返回个人姓名、分数或其他单据。页面换单、换流程、撤权或请求失效时清空旧说明。

- 返回 `cutoff`（服务端上海业务日）、`selectedRunId`（同流程同单截至该日最近成功观察，十进制字符串或 null）、`decision` 和安全枚举 `reasonCode`。先选观察再按 008 判断整单，不依赖月表扣分链接或当前页的行。无成功观察为 NOT_SELECTED / NO_SUCCESS。所查批次未被采信为 NOT_SELECTED / OTHER_BATCH。
- 所查批次被采信时，明确不在节点清单内为 EXCLUDED / NODE_EXCLUDED，页面显示“当前处理节点不在考核范围，不计分”。缺节点或冲突为 PENDING / NODE_MISSING 或 NODE_CONFLICT。有效节点为 CANDIDATE / NODE_ELIGIBLE，仍须按原规则判月份、责任人及日期。页面标明“截至统计日的节点判断”，历史成绩及签批依据仍按原月表版本读取。

- 在现有 OA 来源面板按需展开「同步批次」，默认仅加载当前页摘要。选中后展示行号和字段。空值、未提供、空字符串、纯空白、异常值分别可辨，长文本可查看全文，禁止直接渲染来源 HTML。切换单据、流程或失权时清空旧结果，忽略迟到响应。标题、名称及链接限宽换行，分页右下对齐，窄屏各行仍右对齐。
- 未登录 401，无功能权限 403。对象不可见沿用原隐藏策略。对象、流程、批次归属不匹配或未采集的定向查询返回 404，不泄露其他对象存在性。无效参数按现有校验返回 422，格式无法解析按原错误处理。历史写操作仍拒绝 OA_SOURCE_READ_ONLY，不提供新增编辑接口。
- 通用数据库查看器的 `db/schema-descriptions.json` 登记新表列说明和 maskedColumns。原值、类型、单号键、人员及对象引用、变体均屏蔽，限制排序和筛选。来源核对只能经有权单据入口进行。凭据和受限值不得进入提示、审计摘要、埋点或验收截图。
- 对 `t_issue_oa_source`、`t_presales_oa_source`、`t_oa_sync_failure`、`t_presales_oa_sync_failure` 的 `raw_rows` 做升级前后同身份回归。旧投影维持兼容，不能把独立列、冲突变体或新增受限信息借原报文开放。逐项检查通用查看、筛选、排序、失败下载、错误、审计和日志。原有合法下载仍按原权限，拒绝路径不得泄露内容。

## 5. 绩效不变项

[008 规则](../../008-align-oa-scoring/spec.md)决定任务归属。先按统计日和成功观察取每单最新记录，再核整单节点。明确排除时不产生延期、完成量、奖励数量和调整有效扣分。节点缺失、矛盾则待核。BSCM04 两个入口仅计一次。旧批次、人工调整及签批指纹按原版本读取。禁止用本次字段重建旧版成绩。

## 版本与修订记录

| 版本 | 日期 | 修订内容 |
| --- | --- | --- |
| 1.0.0 | 2026-12-31 | 明确新旧入口、启用重试、按单读取及计分保护契约。 |
| 1.0.1 | 2026-12-31 | 明确初始化重放与进度计数、各终态的绩效通知、来源按单节点说明和原报文权限回归。 |
| 1.0.2 | 2026-12-31 | 记录 1.33.0 的五类进度及按单查询接口、终态原因枚举。 |
