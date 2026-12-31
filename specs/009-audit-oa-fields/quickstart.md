# 009 验证指南 · 从 OA 回包到当月绩效

**版本** 1.0.4　**日期** 2026-12-31　[计划](plan.md) · [验收矩阵](../../plan/plan-20261231-01-OA接口字段独立存储.md) · [接口](contracts/sync.md) · [字段表](contracts/fields.md)

以下为实施后的隔离验收步骤。实施期间按各阶段已落地的用例执行，先保存旧行为的基线。未运行的验收场景不得标为通过。

## 1. 预检与构建

使用独立工作副本、Windows PowerShell、Java 21、Maven 3.9.9、Node 22.12 以上的项目支持版本、npm、MySQL 8.0.44、Redis 及 Edge。用已准备好的依赖缓存与项目锁文件。核对下表专库、实例数据目录、监听地址、进程及用途，禁止连接业务库、真实 OA、生产服务器和正在使用的工作区。测试账号只允许访问对应合成库。故障注入使用该专库的临时触发器权限。

| suite | 独占库 | MySQL / Redis 回环端口 | 主要范围 |
| --- | --- | --- | --- |
| oa | prdmanage_oa_it | 23657 / 26657 | 运维、重放、定时、初始化 |
| presales | prdmanage_presales_it | 23767 / 26767 | 四类、同号、日期发布、可见性 |
| performance | prdmanage_performance_it | 23327 / 26327 | 最新成功观察、十单、签批 |
| dbviewer | prdmanage_dbviewer_it | 23867 / 26867 | 新表说明与屏蔽，仅用空库迁移副本 |
| browser | prdmanage_review_e2e7 | 23437 / 26437 | 五类全量及正常页面核对 |

仓库根目录执行。所有套件一次只开一套，切换前使用新终端。示例 `$mvn` 可换为已配置的 Maven 可执行文件绝对路径。

```powershell
$ErrorActionPreference='Stop'
$repo=(Get-Location).Path
$pom=Join-Path $repo 'prdmanage-backend/pom.xml'
$front=Join-Path $repo 'prdmanage-frontend'
$guard=Join-Path $repo 'specs/004-automate-oa-performance/e2e/check-isolation.ps1'
$mvn='C:\Tools\apache-maven-3.9.9\bin\mvn.cmd'
if(Get-ChildItem Env: | Where-Object Name -Match '^(PRD_|SPRING_|JAVA_TOOL_OPTIONS|JDK_JAVA_OPTIONS|_JAVA_OPTIONS)'){throw '需要干净终端'}
Get-NetTCPConnection -State Listen | Where-Object { $_.LocalPort -in 23657,26657,23767,26767,23327,26327,23867,26867,23437,26437,25137,28037,28999 } | Select-Object LocalAddress,LocalPort,OwningProcess
& $mvn -B -ntp -f $pom '-Dtest=OaPresalesBatchTest,OaLaggingReplayUnitTest,ReviewOaNodeTest,MonthlyReviewScorerTest,OaFieldMappingTest,OaFieldResponseTest' test
if($LASTEXITCODE){throw '基线测试失败'}
& $mvn -B -ntp -f $pom package
if($LASTEXITCODE){throw '后端构建失败'}
$pkg=Get-Content -LiteralPath "$front/package.json" -Raw -Encoding UTF8 | ConvertFrom-Json
$jar=(Resolve-Path -LiteralPath "$repo/prdmanage-backend/target/prdmanage-backend-$($pkg.version).jar").Path
npm.cmd --prefix $front ci
if($LASTEXITCODE){throw '安装依赖失败'}
npm.cmd --prefix $front run build
if($LASTEXITCODE){throw '前端构建失败'}
```

核对 [75 项清单](contracts/fields.md)中表名、原键、中文含义和 Sheet1 坐标。实施时补充逐列测试，样本值依据文档独立制作，避免用同一个映射同时产生期望与实际。A01～A04 对应 13、15、10、22、15 项原值。用不同数据验证 SER01 的两个历史时间及 SER02 的两段正文没有混用。

## 2. 迁移与专库测试

先建立可恢复的空库和仅含合成样本的 V38 备份。分别从两条路径迁移，核对 Flyway 记录和表、列、外键、索引，预期新增 9 表、75 个业务原值列及各自类型列。仅初始化五条启用进度，旧运行和旧月表无增量。用独立恢复副本重读旧版，与迁移前计数和受保护成绩比较。禁止在有业务数据的库运行专库测试。

T008 的迁移前断言分开跑。T006 使用合成 V38 升级副本。T007 必须另用 `prdmanage_dbviewer_it`，从空库迁至 V38，测试前确认工单、研发项目成员及保留样本区为空，不装入合成升级数据。若守卫拒绝，停止该套测试并核对库名、端口、版本及样本来源。T021 再分别验证新建空库、合成 V38 升级和查看器专库迁移后的结果。

保留第 1 节路径变量，选定一个 suite。通过本地受控配置为专库注入 PRD_DB_USER、PRD_DB_PASSWORD、PRD_REDIS_PASSWORD、PRD_JWT_SECRET 及仅迁移使用的 PRD_MIGRATION_USER、PRD_MIGRATION_PASSWORD。避免输出凭据。复用 [004 隔离检查](../004-automate-oa-performance/e2e/check-isolation.ps1)和 [006 数据库查看专库规则](../006-update-support-reopen-projects/quickstart.md)。

```powershell
$suite='oa'
$ports=@{oa=23657;presales=23767;performance=23327;dbviewer=23867;browser=23437}
if(!$ports.ContainsKey($suite)){throw '未知套件'}
$env:PRD_DB_HOST='127.0.0.1'
$env:PRD_REDIS_HOST='127.0.0.1'
$env:PRD_DB_NAME=if($suite -eq 'browser'){'prdmanage_review_e2e7'}else{"prdmanage_$($suite)_it"}
$env:PRD_DB_PORT=[string]$ports[$suite]
$env:PRD_REDIS_PORT=[string]($ports[$suite]+3000)
$env:PRD_REDIS_PREFIX="p009-$suite-$(New-Guid):"
$env:PRD_FILES_ROOT=Join-Path $repo ".local/plan004/009/$suite/files"
New-Item -ItemType Directory -Path $env:PRD_FILES_ROOT -Force | Out-Null
$env:PRD_OA_ALLOWED_URLS='http://127.0.0.1:28999/TuShu/getWorkflowInfo'
$env:PRD_OA_SCHEDULER_ENABLED='false'
$env:PRD_REVIEW_REFRESH_ENABLED='false'
function Assert-Oa009Isolation {
    if($env:PRD_JDBC_URL -or (Get-ChildItem Env: | Where-Object Name -Match '^(SPRING_|JAVA_TOOL_OPTIONS|JDK_JAVA_OPTIONS|_JAVA_OPTIONS|PRD_.*(_IT|_BENCHMARK)$)')){throw '外部配置或测试开关冲突'}
    if($env:PRD_OA_SCHEDULER_ENABLED -ne 'false' -or $env:PRD_REVIEW_REFRESH_ENABLED -ne 'false'){throw '调度未隔离'}
    if($suite -ne 'dbviewer'){ & $guard -Suite $suite; return }
    if($env:PRD_DB_HOST -ne '127.0.0.1' -or $env:PRD_REDIS_HOST -ne '127.0.0.1' -or
       $env:PRD_DB_NAME -cne 'prdmanage_dbviewer_it' -or $env:PRD_DB_PORT -ne '23867' -or
       $env:PRD_REDIS_PORT -ne '26867' -or $env:PRD_OA_ALLOWED_URLS -cne 'http://127.0.0.1:28999/TuShu/getWorkflowInfo'){throw '查看器专库配置不符'}
}
Assert-Oa009Isolation
try {
    java.exe -jar $jar --migrate-only
    if($LASTEXITCODE){throw '迁移失败'}
} finally {
    $env:PRD_MIGRATION_USER=$null
    $env:PRD_MIGRATION_PASSWORD=$null
}
```

在原测试类内扩展 009 断言，另建的类需加入下表并核实执行数。应用内真实同步和 MVC 测试使用回环模拟服务。启动或迁移成功不能替代断言。检查报告时间、执行数量及跳过数量。

```powershell
$cases=@{
    oa='OaSyncRunIntegrationTest,OaScheduleIntegrationTest'
    presales='PresalesOaSyncIntegrationTest,SupportScopeIntegrationTest'
    performance='ReviewValidTasksIntegrationTest,ReviewCoverageIntegrationTest,ReviewRefreshIntegrationTest,ReviewFreezeIntegrationTest,ReviewAdjustmentHistoryContractTest,MonthlyReviewIntegrationTest'
    dbviewer='DatabaseViewerIntegrationTest'
}
$flags=@{oa='PRD_OA_SYNC_IT';presales='PRD_PRESALES_IT';performance='PRD_PERFORMANCE_IT';dbviewer='PRD_DATABASE_VIEWER_IT'}
if($suite -ne 'browser'){
    Assert-Oa009Isolation
    $started=Get-Date
    try {
        [Environment]::SetEnvironmentVariable($flags[$suite],'true','Process')
        & $mvn -B -ntp -f $pom "-Dtest=$($cases[$suite])" test
        if($LASTEXITCODE){throw '集成测试失败'}
        foreach($name in $cases[$suite].Split(',')){
            $report=Get-ChildItem -LiteralPath "$repo/prdmanage-backend/target/surefire-reports" -Filter "TEST-*.$name.xml"
            if(@($report).Count -ne 1 -or $report.LastWriteTime -lt $started){throw "报告缺失或过期 $name"}
            $xml=([xml](Get-Content -LiteralPath $report.FullName -Raw -Encoding UTF8)).testsuite
            if([int]$xml.tests -lt 1 -or [int]$xml.skipped -or [int]$xml.failures -or [int]$xml.errors){throw "有跳过或失败 $name"}
        }
    } finally { [Environment]::SetEnvironmentVariable($flags[$suite],$null,'Process') }
}
```

### 009 分阶段用例

T026 用例按专库分别运行，将上方对应套件的选择器临时设为下表内容。只选方法时，报告校验按井号前的类名查找。首轮预期缺少采集能力和查询入口。编译错误、连接失败和用例被跳过单独修复，不能用作业务断言结果。完整验收恢复上方类列表。

| 执行环境 | Maven 测试选择器 |
| --- | --- |
| 普通单测 | `OaFieldMappingTest,OaFieldResponseTest` |
| oa | `OaSyncRunIntegrationTest#oa009CapturesBatchesThroughBothIssueSources+oa009SeparatesFailedLocalReplaysByDocument` |
| presales | `PresalesOaSyncIntegrationTest#fourWorkflowBatchesPreserveOriginalRowsAndRequestDates+partialBatchCountsOnlyCommittedSourceLines+legacySourcesHaveNoInventedFieldHistory` |

### 容量与前端回归

容量测试使用独立 browser 专库和进程内应用。在另一个终端启动 `node specs/009-audit-oa-fields/e2e/volume.cjs --serve` 前确认 28999 未被占用，不能同时运行 oa-fixture.cjs。使用已通过上方守卫的 browser 环境，守卫会清除旧的测试标志。

```powershell
Assert-Oa009Isolation
if ($suite -ne 'browser') { throw '仅支持 browser 专库' }
try {
    $env:PRD_OA_VOLUME_IT='true'
    & $mvn -B -ntp -f $pom '-Dtest=OaFieldVolumeIntegrationTest' test
    if ($LASTEXITCODE) { throw '容量验证失败' }
} finally {
    $env:PRD_OA_VOLUME_IT=$null
}
```

核对 1 项实际执行、0 跳过和服务端 `/__fixture/stats`。新副本应有五个无日期请求，随后五个带日期的日常请求。已完成的副本重跑仅复核原始批次并再走日常入口，不能用来计首次耗时。核实进程归属后向该模拟器 `POST /__fixture/stop`，正文为 JSON 空对象。逐列统计先指定会话变量 `@flow`、`@run`，需要按单过滤时再指定 `@danh`，执行 `e2e/reconcile.sql`。字段分类不计重放、失败或中断未提交行，空串、纯空白与显式 null 计入空值，缺键单列。

独立 UI 回归在 25137 运行前端，代理固定到隔离地址 `http://127.0.0.1:28037`。准备含 Playwright 的 NODE_PATH 与 Edge 后，从仓库根执行 `node specs/009-audit-oa-fields/e2e/initialization.spec.ts`，它会接续运行 source-fields.spec.ts。真实前端结合本地模拟 API 仅验证页面分支，出站请求、存储、权限和月表结果以集成测试为准。

## 3. 正常入口联调

在 browser 副本准备合成管理员、只读经办人、无权人员和五类各自的有效配置。按 [008 验证指南](../008-align-oa-scoring/quickstart.md)准备当月角色、规则、签批与冻结对照副本。手工联调用当前上海业务月的动态日期。固定月份的 008 回归使用其测试时钟，禁止修改主机时钟。确认 28999、28037、25137 均未被占用。

在本功能 `e2e/oa-fixture.cjs` 准备只绑定回环的 009 样本，沿用 [004 的五类样本生成](../004-automate-oa-performance/e2e/oa-fixture.cjs)。004、006 的旧服务要求有日期，无法直接用于首次全量。009 样本须区分 date 省略与 null，支持 full、repeat、excluded、partial、invalid、delay、oversize、empty 场景，仅记录类型、是否带日期、行数及请求次数。启动服务前用 `node specs/009-audit-oa-fields/e2e/oa-fixture.cjs --self-test` 验证回环协议。样本、后端、前端分别在三个终端运行。

```powershell
$fixture=Join-Path (Get-Location).Path 'specs/009-audit-oa-fields/e2e/oa-fixture.cjs'
if(!(Test-Path -LiteralPath $fixture)){throw '先准备 009 隔离样本'}
$env:FIXTURE_009='full'
node.exe $fixture
```

```powershell
if($suite -ne 'browser'){throw '仅限页面库'}
Assert-Oa009Isolation
$env:PRD_BIND_ADDRESS='127.0.0.1'
$env:PRD_API_PORT='28037'
$env:PRD_CORS_ORIGINS='http://127.0.0.1:25137'
$env:PRD_REVIEW_REFRESH_ENABLED='true'
java.exe -jar $jar
```

```powershell
$env:PRD_API_URL='http://127.0.0.1:28037'
npm.cmd --prefix (Join-Path (Get-Location).Path 'prdmanage-frontend') run dev -- --host 127.0.0.1 --port 25137 --strictPort
```

1. 登录隔离页面 `http://127.0.0.1:25137`。在「系统管理 → OA 同步配置」为五类设置五个不同日期，均指向回环样本。先记录日常配置和旧批次。首次点击前，以手工和定时方式产生新批次，核对原值已保存、启用进度未动，再切回无活动批的初始副本。点击首次全量同步，刷新页面观察进度。应各有一条新请求、五个独立批次，均不带 date。不能更改日常配置。未传日期、空响应、接口失败分别核对。
2. 在「技术支持」五个页签和工单端打开同一单据的来源。选批次逐行比较 [字段表](contracts/fields.md)。依次切换 repeat、excluded，令相同运维双行单先保持原值再仅变节点。确认一张单三批六行。以单据可读、无权限及撤权账号测试请求归属、长文本和分页。检查数据库查看屏蔽与日志。
3. 在初始副本验证 partial、invalid、delay、oversize、empty。测试并发日常任务、重复点击、取消、重启、明细第二行失败、终态失败与本地重放。只重试未成功类型。对照成功批次原行数、字段分类汇总和失败行号，不把业务处理数当作回包行数。
4. 使用相同初始副本及同一组响应比较首次全量与日常同步。按 [A14～A17](../../plan/plan-20261231-01-OA接口字段独立存储.md)核对月度考核列表、个人计分依据和调整清单。对照十单排除与再纳入、缺节点待核、同单多人、历史和已签批冻结保护。若保护导致整版阻塞，记录实际原因及旧版未变。
5. 比较默认/指定日期、四类原全量和定时。定时路径优先用 OaScheduleIntegrationTest，需页面观察时只对回环专库进程临时开启 OA 调度，结束即还原。不得触碰真实调度。最后按 A18～A20 留存脱敏证据、备份及恢复结果。

### 分项复验

| 验收项 | 隔离操作及预期 |
| --- | --- |
| A03、A07 | 返回三行，两行属于同一张成功单，另一张单保存失败。逐列三类合计 2，失败行 1。另在提交后中断，按原行号核对未处理范围。T046 仅记录同批重入与回滚子集，T071 实现后在 T082 完整复验并发、迟到、重复失败和终态重试 |
| A07、A08 | 构造两张不同运维重放单，分别测试两单行号均为 [1]、均为空。每组两次失败登记后重试同单，失败项仍为 2，本批不新增实收行和观察。另验实收两行一单时处理项 1，再增加一项重放时处理项 2，实收及已保存行数始终为 2 |
| A09、A10 | 用相同身份和合成标记值比较升级前后两类来源及两类失败表的原报文。检查查看器正文、筛选、排序、原下载及拒绝结果，检查日志、审计和错误响应。仅记录差异计数，不抄录原文 |
| A11～A13 | 令四类已成功，剩余一类连续忙碌。以版本 0、1 各提交一次，得到 1、2，两次均未绑定且数量为空。释放占用后重发 0、1 均无新请求，明确提交 2 只新建一次，运行中为 3，终态为 4。再次提交同一终态通知，版本仍为 4。另用独立副本把忙碌换为无效配置重复验证。期间及重启后日常批均可留存，不推进首次全量 |
| A14～A17 | 部分失败、失败、取消及重启中断均验证覆盖为 INCOMPLETE，成功初始为 UNKNOWN。仅成功发布预计日。重复恢复不重复发布。验证同步完成但月表阻塞时仍显示原版和阻塞提示，无权者不得看到受限状态 |
| A16 | 五类各取一张从未纳入和一张曾扣后排除的超期单。在来源批次明细核对统计日、采信批次与排除原因，核对旧批未采信、跨页节点冲突待核及十单零扣分。换为仅来源可读账号、超范围账号和撤权账号，检查响应与界面均无越权信息 |

### 隔离页面用例

模拟接口回归只需启动上述隔离前端，运行 `node specs/009-audit-oa-fields/e2e/initialization.spec.ts`。它会接续运行 `source-fields.spec.ts`。

T097 使用全新迁移的 browser 空库。保留迁移内置账号，业务数据、核算版本和首次批次须为空。单独启动上述隔离后端和前端，运行脚本的终端同样执行 browser 守卫，设置 `PRD_REVIEW_REFRESH_ENABLED=true` 和对应的 28037 地址。保持 OA 调度关闭，28999 空闲。准备 Playwright 的 NODE_PATH、本机 Edge、JDK、Maven 默认缓存中的 Spring 依赖以及项目本地 MySQL 客户端。

```powershell
node.exe specs/009-audit-oa-fields/e2e/initialization.spec.ts --real
```

两个脚本的 `--real` 入口共用同一场景，只执行一次。脚本在 127.0.0.1:28999 启动模拟 OA，通过 `Credential009.java` 和 `real-009.sql` 建立一次性合成账号和考核样本。核对首次启动前的扣分、实际出站日期、五类进度、同输入日常结果、三入口逐单依据、权限变化和受保护版本。重跑前先停隔离应用，恢复空库和全新 Redis 前缀。禁止在业务库执行、写出令牌或复用业务账号。

## 4. 收尾

按终端和 PID 停止本轮启动的服务及子进程，核对第 1 节端口。仅回收已确认归属且无用途的样本、缓存及临时资源。保留证据和恢复备份。实施完成后按项目规范执行 `python3 deploy/publish-local.py` 并核对登录页及工作区版本、发布时间与更新项。Windows 非 StackPilot 工作区用同一发布入口的 --build-only 构建，备份后按原本地服务配置激活。发布不启动首次全量，不触发真实 OA 同步或历史回算。

## 版本与修订记录

| 版本 | 日期 | 修订内容 |
| --- | --- | --- |
| 1.0.0 | 2026-12-31 | 建立选库隔离、构建、迁移、接口及页面联调和恢复验证步骤。 |
| 1.0.1 | 2026-12-31 | 明确查看器专库、分阶段验收及重放、失败行、进度版本、覆盖通知和节点原因复核步骤。 |
| 1.0.2 | 2026-12-31 | 补充新增映射、HTTP 协议、双入口与四类同步的测试选择器和隔离页面执行顺序。 |
| 1.0.3 | 2026-12-31 | 补充容量测试、原值分类、页面运行方式及 Windows 本机发布复核。 |
| 1.0.4 | 2026-12-31 | 明确 T097 的空库、内置回环服务、实际浏览器入口和重试隔离要求。 |
