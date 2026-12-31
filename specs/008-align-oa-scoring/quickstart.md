# 008 隔离验证指南

**版本** 1.0.2　**日期** 2026-12-30　[实施计划](plan.md) · [验收矩阵](../../plan/plan-20261230-01-OA节点与当月绩效核算.md) · [接口](contracts/reviews.md)

以下命令用于独立 Windows 工作副本，实测结果见[验收记录](acceptance.md)。

## 1. 环境与构建

使用 Java 21、Maven 3.9.9、Node 22.12 以上的项目支持版本、npm、MySQL 8.0.44、Redis、Edge 与 Playwright。准备专用空库及隔离的 V38 合成旧版快照。确认测试实例所有者、目录、库名、端口及回环绑定。不要连接业务库、15127、18027、126 或外部 OA。

在仓库根目录的干净 PowerShell 执行。Maven 应在 PATH 中。依赖来自锁文件或已验证的本机缓存。

```powershell
$ErrorActionPreference='Stop'
$repo=(Get-Location).Path
$pom="$repo/prdmanage-backend/pom.xml"
$front="$repo/prdmanage-frontend"
$guard="$repo/specs/004-automate-oa-performance/e2e/check-isolation.ps1"
Get-NetTCPConnection -State Listen | Where-Object { $_.LocalPort -in 23327,26327,23437,26437,25137,28037,28999 } | Select-Object LocalAddress,LocalPort,OwningProcess
if(Get-ChildItem Env: | Where-Object Name -Match '^(PRD_|SPRING_|JAVA_TOOL_OPTIONS|JDK_JAVA_OPTIONS|_JAVA_OPTIONS)'){throw '需要干净终端'}
mvn.cmd -B -ntp -f $pom clean package
if($LASTEXITCODE){throw '构建失败'}
$pkg=Get-Content "$front/package.json" -Raw -Encoding UTF8 | ConvertFrom-Json
$jar=(Resolve-Path "$repo/prdmanage-backend/target/prdmanage-backend-$($pkg.version).jar").Path
npm.cmd --prefix $front ci
if($LASTEXITCODE){throw '依赖安装失败'}
npm.cmd --prefix $front run build
if($LASTEXITCODE){throw '类型检查或构建失败'}
```

## 2. 选择测试环境

先用 performance，再在独立终端用 browser。每个终端设置第 1 节路径变量。用专库的安全配置分别注入 PRD_DB_USER、PRD_DB_PASSWORD、PRD_REDIS_PASSWORD、PRD_JWT_SECRET 和迁移专用的 PRD_MIGRATION_USER、PRD_MIGRATION_PASSWORD。凭据不得写入文档或日志。

```powershell
$suite='performance'
if($suite -notin 'performance','browser'){throw '未知测试库'}
$env:PRD_DB_HOST='127.0.0.1'
$env:PRD_REDIS_HOST='127.0.0.1'
$env:PRD_DB_NAME=if($suite -eq 'performance'){'prdmanage_performance_it'}else{'prdmanage_review_e2e7'}
$env:PRD_DB_PORT=if($suite -eq 'performance'){'23327'}else{'23437'}
$env:PRD_REDIS_PORT=[string]([int]$env:PRD_DB_PORT+3000)
$env:PRD_REDIS_PREFIX="008-005-$suite-$(New-Guid):"
$env:PRD_FILES_ROOT=Join-Path $repo ".local/plan004/008/$suite/files"
New-Item -ItemType Directory -Force -Path $env:PRD_FILES_ROOT | Out-Null
$env:PRD_OA_ALLOWED_URLS='http://127.0.0.1:28999/TuShu/getWorkflowInfo'
$env:PRD_OA_SCHEDULER_ENABLED='false'
$env:PRD_REVIEW_REFRESH_ENABLED='false'
& $guard -Suite $suite
try {
  java.exe -jar $jar --migrate-only
  if($LASTEXITCODE){throw '迁移失败'}
} finally {
  $env:PRD_MIGRATION_USER=$null
  $env:PRD_MIGRATION_PASSWORD=$null
}
```

核对空库到 V38 和旧 V38 启动两条路径。迁移命令不应登记新计分方案、发起 OA 调用或生成成绩。隔离检查会清除测试开关，先检查再开启对应套件。

## 3. 专库回归

```powershell
if($suite -ne 'performance'){throw '需要绩效专库'}
& $guard -Suite performance
$tests='ReviewOaNodeTest,ReviewOaBackfillIntegrationTest,ReviewCoverageIntegrationTest,ReviewScoringV3Test,ReviewScoringCutoverIntegrationTest,ReviewValidTasksIntegrationTest,ReviewRefreshIntegrationTest,ReviewRosterIntegrationTest,ReviewRoleContractTest,ReviewLeaderAverageIntegrationTest,ReviewAdjustmentWriteIntegrationTest,ReviewAdjustmentHistoryContractTest,ReviewAdjustmentScopeContractTest,ReviewFreezeIntegrationTest,MonthlyReviewIntegrationTest'
$env:PRD_PERFORMANCE_IT='true'
try {
  mvn.cmd -B -ntp -f $pom "-Dtest=$tests" test
  if($LASTEXITCODE){throw '绩效回归失败'}
} finally {
  $env:PRD_PERFORMANCE_IT=$null
}
```

在这些类补充节点、同单多行、日期、受保护版本和默认策略用例。如另建测试类，追加到选择列表。再运行[007 的合并选择](../007-update-review-scoring/acceptance.md)及受影响的同步专库回归，分别核对 Surefire 实跑数。已配置测试时钟的当前月旧规则断言需明确分成“旧版快照读取”和“当前正式核算”。不能删除历史回算拒绝用例或把全月授权写到公共配置。

1. 以同一上海统计日准备表中 17 个正例及每类至少一个其他节点。已有观察和新成功同步各做一轮。用本机测试替身模拟最新批次成功、失败和后续失败覆盖原文，禁止向真实 OA 发起请求。 编号与名称之间分别插入普通空格、制表符、全角空格均应匹配，插入换行应排除。
2. A03 每类两单，计划日均为 12 月 10 日，统计日 12 月 13 日。第一单始终是明确排除节点，第二单从待处理转排除。T022 仅预检两轮各 10 单最终均排除、延期 0 天，A03 保持待验收。T029 从原始样本重新开始，先验第二单原扣 1.5 分，任选一条核定为 0.5 分。同步后每轮 10 单均为 0 天、原扣 0、实扣 0，调整清单中有效扣分行 0 条，旧版调整历史可查。再入选时核定不得超过新原扣。
3. 预置售前 05E 和售后 00归档 旧记录，保留可验证、错批、缺失三类原文。不发起同步直接刷新，前者按处理时间计入对应月份，另两类待核。覆盖不带图书后缀的 05D、无 E 的费用审批、售后 00结束 反例。
   - 对照[同批判据](data-model.md#同批证据)分别准备售前仅更新补充原行、售后相同内容复用的正例，保留写入路径、原行所属批次及完整观察链的脱敏证据。验证复用事实时仍取本次观察批次。原口径曾排除的记录必须重判。
   - 逐次引入仅摘要或时间相同、后续未完成或失败覆盖、截止后写入、原行错单、处理时间冲突和无法确认写入顺序。没有独立可信证据时均待核、奖扣为零。对已固定的 008 日期替换当前原文，同一观察复核应保持原日期，下一次成功观察才可更新。另验明确排除节点即使日期非法也保持排除。
4. 对比旧规则、已用规则 3 但无新标记、已有新标记、未登记启用月、预置、冻结、签批及跨月。手工与自动按同一截止日独立核对，不比较两次发布的版号数值。另测均分不变但参与人员改变的已签组长。
   - 在同月合成第 35 版（规则 3、无节点标记），为原口径纳入的无后缀 05D 留存核定。第 36 版首次采用 008 后此单排除，改另一条有效任务发布第 37 版。检查第 36、37 版节点标记均为 `008`、首次版次均为字符串 `"36"`。按授权历史入口核对第 35 版仍能追溯原核定，两版新输入均无该单有效扣分，重新启动后同源复核不升版。
   - 分别模拟首次切换失败、签批阻断和重试成功。失败时月份水位及成绩不变，成功后才记录首次版次。分支样本中仅缺一键、边界为数字而非字符串、零、前导零、超出已发布版次或未知标记时应明确报错且无写入。另验旧水位双键缺失仍按原格式读取，首版采用 008 的新月边界为 `"1"`，冻结和跨月后原边界保持。
5. 从绩效调整、个人月表尝试旧版写入、跨组调整和历史越权重算。拒绝后核对人员成绩、输入、调整及成功审计无新增。按 [007 历史保护验收](../007-update-review-scoring/acceptance.md) 验证仅在专用样本有分月授权时可显式回算。

## 4. 两入口与实时计时

每轮使用独占 browser 副本。依照 [003 环境说明](../003-unify-performance-adjustments/quickstart.md) 按顺序加载 [002 基线](../002-monthly-performance-review/e2e/monthly-review.sql)、[003 调整](../003-unify-performance-adjustments/e2e/adjustments.sql)，仅在副本正式启用 2026-11，再加载 [004 实时样本](../004-automate-oa-performance/e2e/live-review.sql)、[005 角色样本](../005-apply-monthly-roles/e2e/monthly-roles.sql)。按脚本要求用同一临时登录凭据及会话变量。勿跳过样本归属检查。确认 169 人、批次 994201 有 170 条观察、无实际调整或签批。

保留 005 初始数据。008 选择器由时钟测试自动加载 [monthly-008.sql](e2e/monthly-008.sql)，为 170 条观察补足预计日期并建立售后对照。无需手动重复执行。隔离库必须独占，测试会清理合成月表。

独立前端终端在仓库根启动，无数据库凭据。

```powershell
$env:PRD_API_URL='http://127.0.0.1:28037'
npm.cmd --prefix "$((Get-Location).Path)/prdmanage-frontend" run dev -- --host 127.0.0.1 --port 25137 --strictPort
```

在 browser 终端配置可解析 playwright 的 Node 环境并注入 PRD_DEMO_CRED。先确认 28037 空闲，前端代理目标正确。下列测试自行启动 Web 后端，无需同时运行普通后端。

```powershell
if($suite -ne 'browser' -or !$env:PRD_DEMO_CRED){throw '缺少独立页面样本'}
if(Get-NetTCPConnection -State Listen -LocalPort 28037 -ErrorAction SilentlyContinue){throw '28037 已占用'}
& $guard -Suite browser
$env:PRD_BIND_ADDRESS='127.0.0.1'
$env:PRD_API_PORT='28037'
$env:PRD_CORS_ORIGINS='http://127.0.0.1:25137'
$env:PRD_REVIEW_REFRESH_ENABLED='true'
$env:PRD_ROLE_CLOCK_IT='true'
$env:PRD_ROLE_CASE='008:.*'
try {
  if(Test-Path "$repo/.local/plan004/008/browser/timing.csv"){throw '先归档旧计时文件'}
  mvn.cmd -B -ntp -f $pom "-Dlive.test.root=$repo" '-Dtest=ReviewRoleClockIntegrationTest' test
  if($LASTEXITCODE){throw '时钟验收失败'}
} finally {
  $env:PRD_ROLE_CLOCK_IT=$null
  $env:PRD_ROLE_CASE=$null
  $env:PRD_REVIEW_REFRESH_ENABLED='false'
}
```

使用 [008 计分入口](e2e/scores-008.spec.ts) 和 [008 角色入口](e2e/role-008.spec.ts)。全组选项覆盖 scores、role、user、batch、overlap、late 和 boundary。两个入口各四角色加撤销共十次。每次 t0 取最后成功提交，t1 取相应版次发布，t2 取页面首次显示正确结果或具体待核原因，t2−t0 ≤ 60 秒。旧值、转圈或后台发布均不算完成。关闭成绩页再打开不重置计时。比较两组组长名单、原组权限、在途旧请求及失败恢复。禁止调用手工核算加速。

## 5. 验收和收尾

由员工复述两条实际纳入的售前 05E、售后归档单据的原始节点、时间和分值，由组长复算调岗前后均分。将脱敏证据、环境、版本、时间和未完成项记入实施时的 acceptance.md。真人复述与自动化分开登记。停止本轮测试进程和子进程，核对专库、Redis、代理和替身端口释放，仅清理本轮独占资源。

发布前以隔离副本验证备份可恢复。保护 1.31.1 旧包、旧配置、数据和附件。首次发布 008 水位后旧程序可能按旧逻辑刷新当月，禁止直接带自动刷新降级。先停写及后台发布，在副本验证兼容性，核对新增业务变化后再决定恢复或前向修复。未经确认不覆盖业务成绩。

## 版本与修订记录

| 版本 | 日期 | 修订内容 |
| --- | --- | --- |
| 1.0.0 | 2026-12-30 | 建立双专库验证流程、排除与重判样本、角色计时和回退核对。 |
| 1.0.1 | 2026-12-30 | 补充分段验收、同批证明、同月三版追溯与失败恢复样本。 |
| 1.0.2 | 2026-12-30 | 使用 008 专用样本、用例选择器和独立计时表。 |
