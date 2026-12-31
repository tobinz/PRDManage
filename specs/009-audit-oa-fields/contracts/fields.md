# 009 字段契约 · 五类流程 75 项

**版本** 1.0.0　**日期** 2026-12-31　[数据模型](../data-model.md) · [接口](sync.md) · [原核对清单](../../../prompt/prompt-20261231-01-OA接口字段存储核对.md)

依据《宁波流程数据导出接口文档20261228.xlsx》Sheet1。SHA-256 `3b8960bb32b3e1e5512874cc44212f6e8c639d9c6c877f51d48fa279c2cb06bf`。以字段代码位置定位，下一行为中文名。键名保留文档拼写，数据库列名只转小写。执行时按流程使用固定映射，禁止把外部字段名直接拼入查询。

| 项目 | 保存及验收规则 |
| --- | --- |
| 请求条件 | `wftype` 对应 `t_oa_field_batch.workflow_type`，`date` 对应 `request_date`。省略 date 时日期为 SQL NULL。由实际发出标记区分未发请求，两个条件单列核对 |
| 统计分母 | COM04 13 + SER01 15 + BSAL05 10 + BSCM04 22 + SER02 15 = 75。每个原值列分别配一个类型列，类型列不重复计数。BUD04 六项及文档示例不在本期 |
| 值的含义 | 原值列直存本行对应值。`danh` 为来源原文，`danh_key` 为归组键。末列仅说明既有用途，不能从结果反写原值或把已转换结果当作来源 |
| 对账 | 对每个流程给每个键放入独特且符合该字段约束的样本。按来源行号逐列读回值与类型，核对 75 个位置均可独立取值。缺键和空值另设样本，不能按非空比例验收 |

## COM04 工作任务 · 13 项

明细表 `t_oa_field_com04`。按本表原始顺序返回。

| Sheet1 | 文档键 | 中文含义 | 独立原值列 | 类型列 | 既有用途或差异 |
| --- | --- | --- | --- | --- | --- |
| C8 | `danh` | 单号 | `danh` | `danh_kind` | 来源表 danh，主单编号可能因冲突另取 |
| D8 | `nodename` | 当前处理节点 | `nodename` | `nodename_kind` | 绩效 node_name，按观察保留，冲突可置空 |
| E8 | `shenqrq` | 申请日期 | `shenqrq` | `shenqrq_kind` | 主单 proposed_on，绩效 applied_on |
| F8 | `renwumc` | 任务名称 | `renwumc` | `renwumc_kind` | 生成 title，可能截取 |
| G8 | `zerenren` | 责任人 | `zerenren` | `zerenren_kind` | 匹配责任人，保存人员关联 |
| H8 | `renwums` | 任务描述 | `renwums` | `renwums_kind` | 清洗后写 requirement_html |
| I8 | `jihuawcrq` | 计划完成日期 | `jihuawcrq` | `jihuawcrq_kind` | expected_completion_date，绩效 plan_on |
| J8 | `shijiwcsj` | 实际完成时间 | `shijiwcsj` | `shijiwcsj_kind` | actual_completion_date，业务列只保留日期 |
| K8 | `renwuwcqk` | 任务完成情况 | `renwuwcqk` | `renwuwcqk_kind` | 清洗后写 solution_html |
| L8 | `wanchengzt` | 任务完成状态 | `wanchengzt` | `wanchengzt_kind` | 此前仅存于来源行 |
| M8 | `tjrq02` | 02节点提交时间 | `tjrq02` | `tjrq02_kind` | 完成凭据，满足条件时保存 completed_at |
| N8 | `guidzt` | 归档状态 | `guidzt` | `guidzt_kind` | 参与归档状态判定，业务 status 为转换结果 |
| O8 | `guidrq` | 归档日期 | `guidrq` | `guidrq_kind` | 参与关闭判断，未独立保留归档原文 |

## SER01 售前支持 · 15 项

明细表 `t_oa_field_ser01`。按本表原始顺序返回。

| Sheet1 | 文档键 | 中文含义 | 独立原值列 | 类型列 | 既有用途或差异 |
| --- | --- | --- | --- | --- | --- |
| C14 | `danh` | 单号 | `danh` | `danh_kind` | 来源表 danh，主单编号可能因冲突另取 |
| D14 | `nodename` | 当前处理节点 | `nodename` | `nodename_kind` | 绩效 node_name，按观察保留，冲突可置空 |
| E14 | `shenqrq` | 申请日期 | `shenqrq` | `shenqrq_kind` | 主单 proposed_on，绩效 applied_on |
| F14 | `qicr` | 起草人 | `qicr` | `qicr_kind` | 此前仅存于来源行 |
| G14 | `shenqr` | 申请人 | `shenqr` | `shenqr_kind` | 匹配 proposed_by，无法匹配时可用回退身份 |
| H14 | `kehmc` | 客户名称 | `kehmc` | `kehmc_kind` | 客户、项目匹配，保存关联 |
| I14 | `renwclr` | 任务处理人 | `renwclr` | `renwclr_kind` | 匹配责任人，保存人员关联 |
| J14 | `kefxqms` | 客服需求描述 | `kefxqms` | `kefxqms_kind` | 生成 title、requirement_html |
| K14 | `yijian_rwfzr` | 任务负责人意见 | `yijian_rwfzr` | `yijian_rwfzr_kind` | 清洗后写 solution_html |
| L14 | `baogao1` | 报告 | `baogao1` | `baogao1_kind` | 清洗后写 report_html |
| M14 | `liuczt` | 归档状态 | `liuczt` | `liuczt_kind` | 参与归档与业务 status 判断 |
| N14 | `guidrq` | 归档日期 | `guidrq` | `guidrq_kind` | 参与关闭判断，可写 actual_completion_date |
| O14 | `tjrq05` | 05节点提交时间（针对历史流程） | `tjrq05` | `tjrq05_kind` | 此前仅存于来源行 |
| P14 | `tjrq05D` | 05D节点提交时间 | `tjrq05d` | `tjrq05d_kind` | 05D 提交，满足条件时保存 completed_at |
| Q14 | `yujwcrq` | 预计完成日期 | `yujwcrq` | `yujwcrq_kind` | expected_completion_date，绩效结合日期状态确定 plan_on |

## BSAL05 施工申请 · 10 项

明细表 `t_oa_field_bsal05`。按本表原始顺序返回。

| Sheet1 | 文档键 | 中文含义 | 独立原值列 | 类型列 | 既有用途或差异 |
| --- | --- | --- | --- | --- | --- |
| C11 | `danh` | 单号 | `danh` | `danh_kind` | 来源表 danh，主单编号可能因冲突另取 |
| D11 | `shenqrq` | 申请日期 | `shenqrq` | `shenqrq_kind` | 主单 proposed_on，绩效 applied_on |
| E11 | `kehumc` | 客户 | `kehumc` | `kehumc_kind` | 客户、项目匹配，保存关联 |
| F11 | `jinchangqr` | 实施进场需确认 | `jinchangqr` | `jinchangqr_kind` | 此前仅存于来源行 |
| G11 | `ruanjssnr` | 软件实施内容描述 | `ruanjssnr` | `ruanjssnr_kind` | 生成 title、requirement_html |
| H11 | `jihrjdzrq` | 计划软件定制需求交付日期 | `jihrjdzrq` | `jihrjdzrq_kind` | expected_completion_date，绩效 plan_on |
| I11 | `ruanjfzr` | 软件负责人 | `ruanjfzr` | `ruanjfzr_kind` | 匹配责任人，保存人员关联 |
| J11 | `chulsm` | 处理说明 | `chulsm` | `chulsm_kind` | 清洗后写 solution_html |
| K11 | `nodename` | 当前处理节点 | `nodename` | `nodename_kind` | 绩效 node_name，按观察保留，冲突可置空 |
| L11 | `tijsj` | 06软件处理节点提交时间 | `tijsj` | `tijsj_kind` | 06 节点提交，满足条件时保存 completed_at |

## BSCM04 运维支持 · 22 项

明细表 `t_oa_field_bscm04`。按本表原始顺序返回。

| Sheet1 | 文档键 | 中文含义 | 独立原值列 | 类型列 | 既有用途或差异 |
| --- | --- | --- | --- | --- | --- |
| C20 | `danh` | 单号 | `danh` | `danh_kind` | 来源表 danh，主单编号可能因冲突另取 |
| D20 | `nodename` | 当前处理节点 | `nodename` | `nodename_kind` | 绩效 node_name，来源行可能滞后，见风险说明 |
| E20 | `shenqrq` | 申请日期 | `shenqrq` | `shenqrq_kind` | 主单 proposed_on，绩效 applied_on |
| F20 | `qicr` | 起草人 | `qicr` | `qicr_kind` | 此前仅存于来源行 |
| G20 | `shenqr` | 申请人 | `shenqr` | `shenqr_kind` | 匹配 proposed_by，无法匹配时可用回退身份 |
| H20 | `yunwjc` | 运维进场 | `yunwjc` | `yunwjc_kind` | 此前仅存于来源行 |
| I20 | `yujjcrq` | 要求完成日期 | `yujjcrq` | `yujjcrq_kind` | required_completion_date，可作业务预计日回退 |
| J20 | `kehmc` | 客户名称 | `kehmc` | `kehmc_kind` | 客户、项目匹配，保存关联 |
| K20 | `chanpxh` | 产品型号 | `chanpxh` | `chanpxh_kind` | 匹配产品，保存 product_id 等关联 |
| L20 | `yujwcrq` | 预计完成日期 | `yujwcrq` | `yujwcrq_kind` | 条件写 expected_completion_date，绩效原计划日 plan_on |
| M20 | `xiangxms` | 需求/故障/现象/描述 | `xiangxms` | `xiangxms_kind` | 生成 title、problem_html |
| N20 | `xiangmjb` | 项目级别 | `xiangmjb` | `xiangmjb_kind` | 此前仅存于来源行 |
| O20 | `wentclgcs` | 指派问题处理工程师 | `wentclgcs` | `wentclgcs_kind` | 匹配工程师，保存人员关联 |
| P20 | `yunwcl` | 运维能自行处理 | `yunwcl` | `yunwcl_kind` | operations_self_handling |
| Q20 | `xiugdm` | 修改代码或结构 | `xiugdm` | `xiugdm_kind` | code_or_structure_change |
| R20 | `renwulx` | 任务类型 | `renwulx` | `renwulx_kind` | oa_task_type，并参与 type 判断 |
| S20 | `dingzhidjlx` | 定制对接类型 | `dingzhidjlx` | `dingzhidjlx_kind` | custom_integration_type |
| T20 | `chuliwent02` | 产品型号及版本 | `chuliwent02` | `chuliwent02_kind` | 此前仅存于来源行 |
| U20 | `chuliwent03` | 处理结果说明 | `chuliwent03` | `chuliwent03_kind` | 清洗后写 solution_html |
| V20 | `shijwcrq` | 实际完成日期 | `shijwcrq` | `shijwcrq_kind` | actual_completion_date，绩效完成凭据 completed_at |
| W20 | `liuczt` | 归档状态 | `liuczt` | `liuczt_kind` | 参与归档与业务 status 判断 |
| X20 | `guidrq` | 归档日期 | `guidrq` | `guidrq_kind` | 参与关闭判断，可写 closed_on |

## SER02 售后支持 · 15 项

明细表 `t_oa_field_ser02`。按本表原始顺序返回。

| Sheet1 | 文档键 | 中文含义 | 独立原值列 | 类型列 | 既有用途或差异 |
| --- | --- | --- | --- | --- | --- |
| C17 | `danh` | 单号 | `danh` | `danh_kind` | 来源表 danh，主单编号可能因冲突另取 |
| D17 | `nodename` | 当前处理节点 | `nodename` | `nodename_kind` | 绩效 node_name，按观察保留，冲突可置空 |
| E17 | `shenqrq` | 申请日期 | `shenqrq` | `shenqrq_kind` | 主单 proposed_on，绩效 applied_on |
| F17 | `qicr` | 起草人 | `qicr` | `qicr_kind` | 此前仅存于来源行 |
| G17 | `shenqr` | 申请人 | `shenqr` | `shenqr_kind` | 匹配 proposed_by，无法匹配时可用回退身份 |
| H17 | `yonghmc` | 用户名称 | `yonghmc` | `yonghmc_kind` | 客户、项目匹配，保存关联 |
| I17 | `kehxqms` | 客服需求描述 | `kehxqms` | `kehxqms_kind` | 生成 title、requirement_html |
| J17 | `gongcscl` | 工程师处理 | `gongcscl` | `gongcscl_kind` | 与意见合并写 solution_html |
| K17 | `yj` | 意见 | `yj` | `yj_kind` | 与工程师处理合并写 solution_html |
| L17 | `fuwry` | 服务人员 | `fuwry` | `fuwry_kind` | 匹配责任人，保存人员关联 |
| M17 | `weihzj1` | 维护总结 | `weihzj1` | `weihzj1_kind` | 清洗后写 report_html |
| N17 | `liuczt` | 归档状态 | `liuczt` | `liuczt_kind` | 参与归档与业务 status 判断 |
| O17 | `guidrq` | 归档日期 | `guidrq` | `guidrq_kind` | 参与关闭判断，未独立保留归档原文 |
| P17 | `tjrq05` | 05节点提交时间 | `tjrq05` | `tjrq05_kind` | 05 提交，满足条件时保存 completed_at |
| Q17 | `yujwcrq` | 预计完成日期 | `yujwcrq` | `yujwcrq_kind` | expected_completion_date，绩效结合日期状态确定 plan_on |

## 逐项校验

- 先按流程对照工作簿坐标、代码及含义，再核对迁移列、映射清单、写入值、授权读取值和数据库查看屏蔽字典。每个环节应有 75 个互异的“流程 + 代码”组合，不允许合并同名列后只看总数。
- 验证 SER01 的 O14 与 P14 分别保存，SER02 的 J17 与 K17 分别保存，BSCM04 的 I20、L20、V20 互不替代。保留 COM04 J8 的时间精度。检查上述标记为“此前仅存于来源行”的 9 项。
- 有值、空值、缺键的逐列统计和冲突处理见[数据模型](../data-model.md)。统计结果不含客户、正文、姓名或原始报文。

## 版本与修订记录

| 版本 | 日期 | 修订内容 |
| --- | --- | --- |
| 1.0.0 | 2026-12-31 | 建立 Sheet1 五类出参至 75 个独立原值列和对应类型列的逐项契约。 |
