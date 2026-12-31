# 008 月度考核与 OA 证据契约

**版本** 1.0.1　**日期** 2026-12-30　[规格](../spec.md) · [模型及节点表](../data-model.md) · [现有调用](../../../prdmanage-frontend/src/api/monthlyReview.ts)

## 共用约定

沿用 [005 角色契约](../../005-apply-monthly-roles/contracts/roles-and-reviews.md) 与 [007 月表契约](../../007-update-review-scoring/contracts/reviews.md)。下表路径相对 `/api/performance`。沿用 JSON 和原登录会话。月份 YYYY-MM，日期 YYYY-MM-DD，人员、输入、版本、尝试序号均用十进制字符串，分数用数值。ruleVersion 仍是字符串 3，内部节点口径不作为客户端参数。GET 不触发同步、核算或切换。

## 来源与核算边界

- OA 继续通过已有五类同步通道输入。以流程类型、DANH、NODENAME、对应计划及处理字段、关联负责人为准，字段对应见[节点与日期](../data-model.md#节点与日期)。技术支持页面和 BSCM04 工单保留原文及原权限。禁止从页面改写 OA 日期或节点。
- 成功的新观察与已留存的观察采用同一套节点判定。失败、运行中及晚于统计截止的批次不能当作新证据。未知明确节点排除，缺失或冲突证据有待核原因。既有覆盖核验入口 `POST /api/oa-sync/review-coverage` 和补采入口 `POST /api/oa-sync/review-backfill` 的请求与权限不变。默认启用不调用这两个入口。
- 外部调用方无需申请方案启用权限。原校验继续适用于登录、功能、数据范围、来源可见性、调整权限、核算和冻结。禁止通过参数指定节点策略、自动发起历史回算或绕过保护。

## 接口与页面行为

| 方法及路径 | 输入与输出 | 验收要求 |
| --- | --- | --- |
| GET /review-roles/members、/review-roles/changes | 成员可按 userId、month、roleCode 查询。变更记录按 userId 及可选月份查询 | 角色管理和用户详情共享 ReviewMembers。查询月有效角色与未来安排分列，历史只读 |
| POST /review-roles/members | requestId、editContext、changes。每项 userId、roleCode、version，显式 null 取消 | 管理员一次 1～100 位不同人员。回执表示保存成功，整月刷新异步进行。两入口不代发 calculate |
| GET /reviews | month、可选 roleCode、q、pageNum、pageSize | 取已发布 revision、periodVersion、ruleVersion、人员分数和刷新提示。待核总分不得显示为零 |
| GET /reviews/{month}/refresh-status | 可带 previousRevision。返回 serverMonth、month、revision、periodVersion、accessStamp、previousAccessStamp、live、roleRefreshPending | 本月策略落后或有效角色未应用不得报 CURRENT。live 为空时沿用非实时页面。状态、权限或版本变化后重读并清除已失权内容 |
| GET /reviews/{month}/users/{userId} | revision | 核对个人 roleCode、分项、总分和允许操作，同一版内应用同一角色 |
| GET /reviews/{month}/users/{userId}/lines/SUPPORT | revision、可选 periodVersion、pageNum、pageSize | 原始节点、计划日、完成日、延期区间和奖扣依据按可见范围提供。组长本人及参与贡献沿用原 FULL、LIMITED 限制 |
| GET /reviews/{month}/adjustments | indicator=SUPPORT、userId、revision、q、分页 | 自动扣分仅含已纳入且原扣大于零的任务。免扣至零保留可恢复记录，节点排除无有效扣分行 |
| GET /reviews/{month}/adjustments/detail、/history | 目标人员、指标、版本及原定位条件 | 原输入失效时不得绑定同号新任务。受权人员从历史按变更编号或类型与单号查旧证据 |
| GET /reviews/{month}/adjustments/history/basis | 当前 revision、userId、indicator=SUPPORT、changeId、目标 evidenceRevision，编号及版次为十进制字符串 | 只读。先校验当前范围和调整流水，再按同人员同单读取目标版 inputId、nodeName、plannedOn、completedOn、state、overdueDays、originalDeduction、fixedDeduction、effectiveDeduction、ruleVersion 和 nodePolicy（LEGACY 或 008）。无需目标版具备流水。无来源原文权限隐去节点。过期 409，越界或无权限 404，版号非法 422 |
| POST /reviews/{month}/adjustments/changes | 沿用原版次、期间版本、个人版本、目标、原因、requestId。任务带 inputId 及 SET 或 RESTORE | 已排除不可再核定。合法核定随同一发布事务对账，原组长失权立即拒绝 |
| POST /reviews/{month}/users/{userId}/events | 原整组表单及逐项原因 | 不得借保存隐式切换核算依据或刷新其他人的历史成绩 |
| POST /reviews/{month}/calculate | requestId，重算带 revision | 需原 CALCULATE 和全范围权限。本月使用同一默认规则。已发布历史月还须独立分月授权 |
| POST /reviews/{month}/freeze | requestId、revision、version | 保留结月、签批、完整性与来源一致性校验，使用该版节点口径，不因切换默认方案覆盖历史 |

### 角色变更示例

以下为隔离样本。实际提交须使用最新查询返回的版本和编辑上下文。

```json
{
  "requestId": "it008-role-01",
  "editContext": {"mode":"CURRENT","effectiveMonth":"2026-12","cutoverVersion":"1"},
  "changes": [{"userId":"991001","roleCode":"RD_MEMBER","version":"1"}]
}
```

同号同内容重试按既有规则返回原回执，同号不同内容拒绝。页面按服务器当前月读取，不把预置成功显示为正式计分。刷新期间展示正在核对。失败或受阻显示原因，保留上版标识。恢复前台时重新核对权限及版次，丢弃过时响应。

### 失败与对账

- 403 REVIEW_DENIED 对应越权或缺少单独历史授权。目标不可见或已无有效的扣分关联时按原路径返回 404 REVIEW_NOT_FOUND，不能泄露受限数据。
- 409 REVIEW_CONFLICT 对应旧版本、已跨月、来源或规则变化、保护冲突。刷新后重新核实，不自动覆盖输入。422 REVIEW_INVALID 对应非法角色、缺字段、非法金额或原因等业务错误。
- 新版排除后，按同一人员、月、类型和单号核对。月表分项撤销原贡献，依据和调整清单都无该单当前有效扣分，原单仍可按权限查看。清单不为“原扣零”增加新记录。组长平均、成员贡献和已核定记录分别按版核对。

## 版本与修订记录

| 版本 | 日期 | 修订内容 |
| --- | --- | --- |
| 1.0.0 | 2026-12-30 | 明确来源证据、既有查询写入、权限及排除后的对账约束。 |
| 1.0.1 | 2026-12-30 | 增加调整历史同单逐版查询及字段可见性约束。 |
