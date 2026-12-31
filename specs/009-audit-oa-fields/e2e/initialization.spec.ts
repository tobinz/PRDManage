// T066. Run against the app at http://127.0.0.1:25137 (same Vite instance as source-fields.spec.ts).
// node specs/009-audit-oa-fields/e2e/initialization.spec.ts
// Default: simulated API responses. --real: isolated application, disposable DB and loopback OA.
const assert = require('node:assert/strict')
const { chromium } = require('playwright')
const { execFileSync } = require('node:child_process')
const origin = 'http://127.0.0.1:25137'
const settings = '/system/oa-sync'
const api = '/api/oa-sync/field-initialization'
const flows = ['COM04','SER01','BSAL05','BSCM04','SER02']
const button = (scope, name) => scope.getByRole('button', {name, exact:true})
const visible = (scope, text) => scope.getByText(text).first().waitFor()
const time = '2026-12-31T03:12:15Z'

function item(workflowType, version, state, runId = null, reasonCode = null, counts = []) {
  const [rawRowCount = null, capturedRowCount = null, processedCount = null,
    totalCount = null, failedCount = null] = counts
  const runStatus = !runId ? null : state === 'RETRYABLE' ? (reasonCode === 'PARTIAL_FAILED' ? reasonCode : 'FAILED') : state
  return {workflowType, version:String(version), state, runId, reasonCode, runStatus, requestDate:null,
    rawRowCount, capturedRowCount, processedCount, totalCount, failedCount}
}
const success = (i, version, id, raw, processed) =>
  item(flows[i], version, 'SUCCEEDED', id, null, [raw,raw,processed,processed,0])
const pending = flows.map(flow => item(flow, 0, 'NEW'))
const running = flows.map((flow, i) => i === 2 ? item(flow,1,'RETRYABLE',null,'CONFIG_INVALID')
  : item(flow,1,'RUNNING',String(700+i)))
const failed = [
  item('COM04',2,'RETRYABLE','700','PARTIAL_FAILED',[3,2,2,2,1]),
  item('SER01',2,'RETRYABLE','701','STOPPED'),
  running[2],
  success(3,2,'703',2,2), // one received document with two lines and one local replay
  item('SER02',2,'RETRYABLE','704','INTERRUPTED'),
]
const busy = [
  success(0,4,'810',0,0), // a valid empty OA response is distinct from an absent response
  success(1,4,'811',2,1), // two lines, one document, no replay
  item('BSAL05',2,'RETRYABLE',null,'BUSY'),
  failed[3],
  success(4,4,'814',1,1),
]
const replaceThird = value => busy.map((row,i) => i === 2 ? value : row)
const busyAgain = replaceThird(item('BSAL05',3,'RETRYABLE',null,'BUSY'))
const finishing = replaceThird(item('BSAL05',4,'RUNNING','902'))
const done = replaceThird(success(2,5,'902',3,3))
const versions = items => Object.fromEntries(items.map(row => [row.workflowType,row.version]))
const progress = items => ({complete:items.every(row => row.state === 'SUCCEEDED'), items})

function monthStatus(mode) {
  const blocked = mode === 'blocked'
  const pendingRole = mode === 'old'
  return {
    serverMonth:'2026-12', month:'2026-12', revision:blocked || pendingRole ? '37' : '38',
    periodVersion:'77', roleRefreshPending:pendingRole, accessStamp:'mock-only',
    live:{state:blocked ? 'BLOCKED' : 'CURRENT', reasonCode:blocked ? 'RULE_PROTECTED' : null,
      cutoffDate:'2026-12-31', checkedAt:time, publishedAt:time, lastSuccessAt:time, attemptSeq:'12'},
  }
}

async function check(page) {
  let items = pending
  let review = 'blocked'
  let permitted = true, admin = true
  let posts = 0, saves = 0, polls = 0
  const errors = []
  const writes = []
  const calls = []
  page.on('pageerror', e => errors.push(e.name))
  page.on('dialog', dialog => dialog.accept())
  await page.clock.setFixedTime(new Date(time))
  await page.addInitScript(() => sessionStorage.setItem('prdmanage.session',
    JSON.stringify({accessToken:'isolated-009', expiresAt:'2099-01-01T00:00:00Z'})))
  await page.route('**/*', async route => {
    const req = route.request()
    const {origin:host, pathname:path, searchParams:query} = new URL(req.url())
    const method = req.method()
    const invalid = () => {
      errors.push(method + ' ' + path)
      return route.abort()
    }
    const send = (data, status = 200) => route.fulfill({status, json:{
      code:status === 403 ? 403 : 200, message:status === 403 ? '访问被拒绝' : 'OK', data,
    }})
    const refuse = () => send({errorCode:'FORBIDDEN'},403)
    if (host !== origin) return invalid()
    if (!path.startsWith('/api/')) return method === 'GET' ? route.continue() : invalid()
    if (path === api) {
      calls.push(method)
      if (query.size || !admin) return invalid()
      if (!permitted) return refuse()
      if (method === 'GET') {
        polls++
        if (items === running) items = failed
        else if (items === finishing) items = done
        return send(progress(items))
      }
      if (method !== 'POST') return invalid()
      writes.push(req.postDataJSON())
      try {
        // A version-only command for all five types, without date, URL, identity or batch overrides.
        assert.deepEqual(writes.at(-1), {versions:versions(items)})
      } catch { return invalid() }
      if (posts === 0 && items === pending) {
        posts++
        items = running
        return send(progress(items),202)
      }
      if (posts === 1 && items === failed) {
        posts++
        items = busy
        // The server processed the command, but the caller did not receive its response.
        return route.abort('timedout')
      }
      if (posts === 2 && items === busy) {
        posts++
        items = busyAgain
        return send(progress(items))
      }
      if (posts === 3 && items === busyAgain) {
        posts++
        items = finishing
        return send(progress(items),202)
      }
      return invalid()
    }
    if (path === '/api/oa-sync/presales/settings' || path === '/api/oa-sync/settings') {
      const workflowType = query.get('workflowType') || 'BSCM04'
      const draft = {enabled:true, workflowType, endpointUrl:origin + '/synthetic-only', startDate:'2026-10-01',
        timeoutSeconds:30, version:'1', ...(workflowType === 'BSCM04' ? {priorityItemId:'100'} : {})}
      if (method === 'POST' && workflowType === 'SER01') {
        if (req.postDataJSON().startDate !== draft.startDate) return invalid()
        saves++
        return send({...draft,version:'2'})
      }
      return method === 'GET' ? send(draft) : invalid()
    }
    if (method !== 'GET') return invalid()
    if (path === '/api/auth/me') return send({
      id:'123', userNo:'synthetic', displayName:'隔离管理员', systemAdmin:admin, monthlyReviewEnabled:true,
      menus:['PRESALES_SUPPORT','ISSUE'], roleCodes:admin ? ['SYSTEM_ADMIN'] : [],
      permissions:{ISSUE:['VIEW'], PRESALES_SUPPORT:['VIEW'], PERFORMANCE:['VIEW']},
    })
    if (path === '/api/inbox/unread-count') return send({count:0})
    if (path === '/api/dictionaries/options' && query.get('dictCode') === 'ISSUE_PRIORITY') {
      return send([{id:'100',label:'普通'}])
    }
    if (path === '/api/oa-sync/schedule') return send({
      enabled:false, dailyTime:'11:31', timeZone:'Asia/Shanghai', version:'9', latestRound:null,
      nextDueAt:null, updatedAt:time, lastSuccesses:[],
    })
    if (path === '/api/performance/reviews/current/refresh-status') {
      return review === 'hidden' ? refuse() : send(monthStatus(review))
    }
    return invalid()
  })

  const panel = page.getByRole('region',{name:'首次全量同步'})
  const row = code => panel.getByRole('row').filter({hasText:code})
  const reload = button(panel, '刷新进度')
  const start = button(panel, '启动首次全量同步')
  const retry = button(panel, '重试未完成流程')
  const waitForCommand = () => page.waitForRequest(req => req.url() === origin + api && req.method() === 'POST')
  async function counts(code, expected) {
    const cells = await row(code).locator('td').allInnerTexts()
    assert.deepEqual(cells.slice(-4).map(text => text.replace(/\s+/g,'')), expected, code)
  }
  await page.goto(settings)
  await visible(page, '技术支持同步类型')
  await start.waitFor()
  assert.deepEqual(calls,['GET'])
  const intro = await panel.innerText()
  for (const text of ['技术支持','工单','当月','实收行','已保存行','已处理项','总处理项','失败项']) {
    assert.ok(intro.includes(text), '缺少说明 ' + text)
  }
  for (const flow of flows) await counts(flow, ['—','—','—/—','—'])
  await button(page.getByRole('region',{name:/售前支持同步配置/}),'保存配置').click()
  await visible(page,'技术支持 OA 同步配置已保存')
  assert.equal(saves,1)
  assert.equal(posts,0)
  await Promise.all([page.waitForResponse(r => r.url() === origin + api), reload.click()])
  assert.equal(posts,0)
  assert.ok(polls >= 2)

  // A double click is one versioned command. Polling only reads.
  await Promise.all([waitForCommand(), start.evaluate(el => {el.click(); el.click()})])
  await visible(row('COM04'), '部分失败')
  await visible(row('SER01'), /停止|取消/)
  await visible(row('SER02'), '中断')
  await visible(row('BSAL05'), /配置/)
  await counts('COM04',['3','2','2/2','1'])
  await counts('BSCM04',['2','2','2/2','0'])
  await counts('BSAL05',['—','—','—/—','—'])
  assert.equal(posts,1)
  assert.ok(calls.at(-1)==='GET' && items === failed)
  console.log('A08/A11 first start, polling, partial failure, stop and replay counts passed')

  // A response lost after processing must trigger a GET, never an automatic second POST.
  const beforeTimeout = calls.length
  await retry.click()
  await visible(row('BSAL05'), /占用|忙碌/)
  assert.deepEqual(calls.slice(beforeTimeout, beforeTimeout+2), ['POST','GET'])
  await counts('COM04',['0','0','0/0','0'])
  await counts('SER01',['2','2','1/1','0'])
  await counts('BSAL05',['—','—','—/—','—'])
  assert.equal(posts,2)
  await page.reload()
  await visible(row('BSAL05'), /占用|忙碌/)
  assert.equal(posts,2)
  await Promise.all([page.waitForResponse(r => r.url() === origin + api && r.request().method() === 'POST'), retry.click()])
  await visible(row('BSAL05'), /占用|忙碌/)
  assert.equal(posts,3)
  await retry.click()
  await visible(row('BSAL05'), '902')
  await visible(panel, /全部完成|全部成功|五类均已完成/)
  await counts('BSAL05',['3','3','3/3','0'])
  assert.deepEqual(writes,[pending, failed, busy, busyAgain].map(previous => ({versions:versions(previous)})))
  assert.ok(items === done)
  assert.equal(await panel.getByRole('button', {name:/启动首次全量同步|重试未完成流程/, disabled:false}).count(),0)
  assert.equal(await page.getByRole('checkbox',{name:'启用每日同步'}).isChecked(),false)
  for (const field of await page.locator('input[type="date"]').all()) assert.equal(await field.inputValue(),'2026-10-01')
  console.log('A12 timeout reconciliation, consecutive busy and explicit retry passed')

  // A successful sync does not imply a successful or visible monthly refresh.
  await visible(panel, /保留原版|受保护|阻塞/)
  assert.ok((await panel.innerText()).includes('37'))
  review = 'old'
  await reload.click()
  await visible(panel, /旧版成绩|角色变化尚未核对/)
  assert.doesNotMatch(await panel.innerText(), /已核对最新数据/)
  review = 'current'
  await reload.click()
  await visible(panel,'已核对最新数据')
  assert.ok((await panel.innerText()).includes('38'))
  review = 'hidden'
  await reload.click()
  await visible(panel,/无法核实|不可见|无法查看|无权查看/)
  assert.doesNotMatch(await panel.innerText(), /已核对最新数据|旧版成绩|受保护|37|38/)
  assert.equal(posts,4)
  permitted = false
  await reload.click()
  await visible(page,/访问被拒绝|无权/)
  assert.doesNotMatch(await panel.innerText(), /902|703/)
  assert.equal(await panel.getByRole('button',{name:/启动首次全量同步|重试未完成流程/}).count(),0)
  admin = false
  await page.reload()
  await page.waitForURL('**/forbidden')
  assert.equal(await panel.count(),0)
  assert.equal(posts,4)
  assert.deepEqual(errors,[])
  console.log('A14/A15/A17 protected/old/current monthly status and revocation passed')
}

async function main() {
  if (process.argv.includes('--real')) return require('./real-009.cjs').run()
  const browser = await chromium.launch({channel:'msedge', headless:true})
  try {
    const context = await browser.newContext({baseURL:origin, viewport:{width:1440,height:960}, serviceWorkers:'block'})
    const page = await context.newPage()
    page.setDefaultTimeout(10000)
    await check(page)
  } finally { await browser.close() }

  // Recheck the ten exclusion cases, the two BSCM04 entry points and permission changes after activation.
  execFileSync(process.execPath, [require.resolve('./source-fields.spec.ts')], {stdio:'inherit',timeout:120000})
}

main().catch(error => {
  console.error(error.stack)
  process.exitCode = 1
})
