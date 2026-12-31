// T050 / A09, A10, A16. Start Vite (dev or preview) on 127.0.0.1:25137.
// NODE_PATH must include Playwright. Run: node specs/009-audit-oa-fields/e2e/source-fields.spec.ts
// Default: simulated APIs. --real: same isolated application scenario as initialization.spec.ts.
const assert = require('node:assert/strict')
const { chromium } = require('playwright')
const examples = require('./fields-009.json')
const origin = 'http://127.0.0.1:25137'
const cutoff = '2026-12-31'
const timestamp = '2026-12-31T01:02:03Z'
const run = i => String(9007199254741051n - BigInt(i))
const marker = '<img data-probe="009" src="/probe">' + 'OA009'.repeat(220) + '\n  全文末端  '
const excluded = '当前处理节点不在考核范围，不计分'
const emptyNotice = '仅留存新版新建批次，旧批次未采集，不补造历史记录'
const button = (scope, name) => scope.getByRole('button', {name, exact: true})
const samples = Object.keys(examples).flatMap((flow, i) =>
  ['never', 'removed'].map((state, j) => ({flow, id: String(9000 + i*2 + j), state})))

function entry(sample, issue = false) {
  const {flow, id} = sample
  const ops = flow === 'BSCM04'
  const base = ops ? (issue ? '/issues/' : '/technical-support/operations/') : '/presales-supports/'
  const url = (ops ? '/issues/' : base) + id + (issue ? '' : '?workflowType=' + flow)
  return {...sample, url, api: '/api' + base + id, danh: 'OA-009-' + id}
}

function pageOf(items, query) {
  const pageNum = Number(query.get('pageNum') ?? 1)
  const pageSize = Number(query.get('pageSize') ?? 10)
  assert.ok([10, 20, 50, 100].includes(pageSize))
  assert.ok([1, 2].includes(pageNum))
  return {items: items.slice((pageNum-1)*pageSize, pageNum*pageSize), total: items.length, pageNum, pageSize}
}

function batches(doc) {
  return Array.from({length: doc.state === 'legacy' ? 0 : 11}, (_, i) => ({
    workflowType: doc.flow, runId: run(i), origin: 'MANUAL', requestDate: '2026-12-01', dateProvided: true,
    status: doc.state === 'partial' || i === 2 ? 'PARTIAL_FAILED' : 'SUCCEEDED', finishedAt: timestamp, rowCount: i === 0 ? 11 : 1,
  }))
}

function nodeCheck(doc, i, hidden) {
  if (hidden) return null
  if (doc.state === 'partial') return {cutoff, selectedRunId:null, decision:'NOT_SELECTED', reasonCode:'NO_SUCCESS'}
  const selectedRunId = run(0)
  if (i !== 0) return {cutoff, selectedRunId, decision:'NOT_SELECTED', reasonCode:'OTHER_BATCH'}
  const [decision, reasonCode] = ({
    conflict: ['PENDING', 'NODE_CONFLICT'], missing: ['PENDING', 'NODE_MISSING'],
    eligible: ['CANDIDATE', 'NODE_ELIGIBLE'],
  })[doc.state] || ['EXCLUDED', 'NODE_EXCLUDED']
  return {cutoff, selectedRunId, decision, reasonCode}
}

function rows(doc, batch) {
  return Array.from({length: batch.rowCount}, (_, i) => {
    const fields = examples[doc.flow].map(({key, label, value}) => ({key, label, kind:'STRING', value, variants:[]}))
    const field = key => fields.find(f => f.key === key)
    field('danh').value = doc.danh
    const node = field('nodename')
    // Only the last page disagrees. The first page must still display the server's pending decision.
    if (doc.state === 'missing') Object.assign(node, {kind:'MISSING', value:null})
    else if (doc.state === 'conflict' ? i === 10 : !(doc.state === 'eligible' && batch.runId === run(0)) && !(doc.state === 'removed' && batch.runId !== run(0))) {
      node.value = '01部门审核'
    }
    if (doc.state === 'conflict' && i === 0) {
      const set = (key, kind, value) => Object.assign(field(key), {kind, value})
      set('qicr', 'MISSING', null)
      set('shenqr', 'NULL', null)
      set('kehmc', 'STRING', '')
      set('renwclr', 'STRING', ' \t\u3000')
      set('kefxqms', 'STRING', marker)
      set('yijian_rwfzr', 'OBJECT', '{"测试":9007199254740993}')
      set('baogao1', 'CONFLICT', null)
      field('baogao1').variants = ['BAOGAO1','baogao1'].map((originalKey, n) =>
        ({originalKey, occurrenceNo:n+1, kind:'STRING', value:'变体00' + (n+1)}))
      set('liuczt', 'BOOLEAN', 'false')
      set('tjrq05', 'NUMBER', '0.00')
    }
    return {sourceLine: 101 + 3*i, detailNo: i + 1, fields}
  })
}

async function test(page) {
  const errors = []
  const calls = []
  let current, hold, denied = 0, hidden = false
  page.on('pageerror', e => errors.push(e.name))
  await page.addInitScript(() => sessionStorage.setItem('prdmanage.session',
    JSON.stringify({accessToken:'isolated-009', expiresAt:'2099-01-01T00:00:00Z'})))
  await page.route('**/*', async route => {
    const request = route.request()
    const {origin: host, pathname, searchParams:q} = new URL(request.url())
    if (host !== origin || request.method() !== 'GET' || pathname === '/probe') {
      errors.push('unexpected network request')
      return route.abort()
    }
    if (!pathname.startsWith('/api/')) return route.continue()
    const send = (data, status = 200) => route.fulfill({
      status, json: {code:status, data, message:status === 200 ? 'OK' : '来源不可访问'},
    })
    if (pathname === '/api/inbox/unread-count') return send({count:0})
    if (pathname === '/api/auth/me') return send({
      id:'123', userNo:'synthetic', displayName:'隔离核对', roleCodes:[], systemAdmin:false,
      menus:['PRESALES_SUPPORT','ISSUE'], monthlyReviewEnabled:!hidden,
      permissions:{ISSUE:['VIEW'], PRESALES_SUPPORT:['VIEW'], PERFORMANCE:hidden ? [] : ['VIEW']},
    })
    const doc = current
    try {
      assert.ok(pathname === doc.api || pathname.startsWith(doc.api + '/oa-source'))
      if (doc.flow !== 'BSCM04') assert.equal(q.get('workflowType'), doc.flow)
      const endpoint = pathname.slice(doc.api.length)
      calls.push(endpoint)
      if (!endpoint) return send({
        id:doc.id, issueNo:doc.danh, supportNo:doc.danh, title:'隔离样本 ' + doc.danh,
        workflowType:doc.flow, status:'IN_PROGRESS', hasOaSource:true, type:'BUG',
        rdProjectName:null, integrationProjectName:null, productName:null, deviceModelName:null, softwareProductName:null,
        problemHtml:'<p>隔离问题描述</p>', participants:[], attachments:[], transitions:[], updateTime:timestamp,
      })
      if (endpoint === '/oa-source') return send({
        danh:doc.danh, syncedAt:timestamp, pendingReasons:[], rawRows:[{DANH:doc.danh, KEHMC:'旧投影专用'}],
      })
      if (denied) return send({errorCode:denied === 403 ? 'FORBIDDEN' : 'OA_SOURCE_NOT_FOUND'}, denied)
      const items = batches(doc)
      if (endpoint === '/oa-source/batches') {
        return send({...pageOf(items, q), notice:items.length ? null : emptyNotice})
      }
      const index = items.findIndex(b => endpoint === '/oa-source/batches/' + b.runId + '/rows')
      assert.ok(index >= 0)
      const response = {...pageOf(rows(doc, items[index]), q), nodeCheck:nodeCheck(doc, index, hidden)}
      if (hold) {
        const gate = hold
        hold = undefined
        gate.ready()
        await gate.release
        // The previous component may already have cancelled the request on unmount.
        try { await send(response) } catch { /* aborted */ } finally { gate.finished() }
      } else return send(response)
    } catch (error) {
      if (!request.failure()) errors.push('unexpected API contract: ' + pathname + ' ' + error.name)
      return route.abort().catch(() => {})
    }
  })

  const drawer = page.getByRole('dialog', {name:'OA 来源详情'})
  const list = drawer.locator('[aria-label="同步批次列表"]')
  const detail = drawer.locator('[aria-label="来源明细"]')
  const decision = drawer.locator('.oa-node-check')
  const choose = i => list.getByRole('button', {name:new RegExp(run(i))}).click()
  const visible = (scope, text) => scope.getByText(text).first().waitFor()
  async function open(doc, spa = false) {
    current = doc
    denied = 0
    calls.length = 0
    if (spa) {
      // Keep the same SPA alive while changing both object and workflow.
      await page.evaluate(url => {
        history.pushState({...history.state, current:url}, '', url)
        dispatchEvent(new PopStateEvent('popstate', {state:history.state}))
      }, doc.url)
      await drawer.waitFor({state:'hidden'})
    } else await page.goto(doc.url)
    await visible(page, '隔离样本 ' + doc.danh)
    await button(page, 'OA 来源').click()
    await visible(drawer, '旧投影专用')
    assert.deepEqual(calls, ['', '/oa-source'])
    await button(drawer, '同步批次').click()
    if (doc.state === 'legacy') return visible(drawer, emptyNotice)
    await visible(list, '部分失败')
    assert.deepEqual(calls, ['', '/oa-source', '/oa-source/batches'])
    assert.equal(await drawer.getByRole('button', {name:/编辑|新增|删除|下载/}).count(), 0)
  }

  async function inspect(doc) {
    await open(doc)
    await choose(0)
    await visible(decision, excluded)
    const why = await decision.innerText()
    for (const text of ['截至统计日的节点判断', cutoff, run(0)]) assert.ok(why.includes(text))
    const text = await detail.innerText()
    assert.ok(text.includes('01部门审核') && text.includes(doc.danh) && !text.includes('旧投影专用'))
    for (const {label} of examples[doc.flow]) assert.ok(text.includes(label), doc.flow + ' missing ' + label)
    await choose(1)
    await visible(decision, '未采信')
    assert.ok((await decision.innerText()).includes(run(0)))
    assert.ok(!(await decision.innerText()).includes(excluded))
    const oldNode = doc.state === 'removed' ? examples[doc.flow].find(f => f.key === 'nodename').value : '01部门审核'
    await visible(detail, oldNode)
    return text
  }

  for (const doc of samples) {
    const text = await inspect(entry(doc))
    if (doc.flow === 'BSCM04') assert.ok(text === await inspect(entry(doc, true)), '两个运维入口应相同')
  }
  console.log('A16 five workflows, ten excluded documents and both BSCM04 paths passed')

  const special = state => entry({flow:'SER01', state, id:'9801'})
  await open(special('legacy'))
  assert.equal(await decision.count(), 0)
  await open(special('conflict'))
  await choose(0)
  await visible(decision, '冲突')
  assert.match(await decision.innerText(), /待核/)
  assert.doesNotMatch(await detail.innerText(), /01部门审核/)
  const content = await detail.innerText()
  for (const token of ['未提供','空值','空字符串','纯空白','异常','{"测试":9007199254740993}',
      'BAOGAO1','baogao1','变体001','变体002','false','0.00','101']) {
    assert.ok(content.includes(token), 'missing display of ' + token)
  }
  assert.equal(await detail.locator('img[data-probe]').count(), 0)
  const long = detail.locator('.oa-field-value').filter({hasText:'全文末端'})
  assert.ok((await long.textContent()) === marker, '原文必须完整且保留尾空白')
  assert.ok(await detail.locator('.oa-field-value').evaluateAll(nodes =>
    nodes.some(n => n.textContent.includes(' \t\u3000'))), '纯空白可辨且保留原文')

  // Only constrain available space. Do not change layout, wrapping or alignment.
  await page.addStyleTag({content:'.dialog-panel.drawer {width:326px;max-width:100%;}'})
  const fits = await long.evaluate(node => {
    const range = document.createRange()
    range.selectNodeContents(node)
    const box = node.getBoundingClientRect()
    return box.width <= 326 && range.getClientRects().length > 1 &&
      node.scrollWidth <= node.clientWidth+1 && node.scrollHeight <= node.clientHeight+1
  })
  assert.ok(fits, '长文本须换行并可查看全文')
  for (const area of [list, detail]) {
    const layout = await area.evaluate(section => {
      const footer = section.querySelector('.list-pager')
      const right = footer.getBoundingClientRect().right - parseFloat(getComputedStyle(footer).paddingRight)
      const gaps = new Map()
      for (const child of footer.children) {
        const rect = child.getBoundingClientRect()
        const center = Math.round((rect.top + rect.bottom) / 2)
        gaps.set(center, Math.min(gaps.get(center) ?? Infinity, Math.abs(rect.right-right)))
      }
      return {fits:section.scrollWidth<=section.clientWidth+1, last:section.lastElementChild===footer,
        gaps:[...gaps.values()]}
    })
    assert.ok(layout.last && layout.fits && layout.gaps.length > 1 && layout.gaps.every(g => g<=1), JSON.stringify(layout))
  }
  await button(detail, '末页').click()
  await visible(detail, '01部门审核')
  assert.match(await decision.innerText(), /冲突/)
  assert.ok(!(await detail.innerText()).includes('全文末端'))
  await button(list, '末页').click()
  await visible(list, run(10))
  await choose(10)
  await visible(decision, '未采信')
  assert.equal(await detail.locator('[aria-current="page"]').innerText(), '1')
  console.log('A10 text, variants, empty states, pagers and narrow layout passed')

  await open(special('partial'))
  await choose(0)
  await visible(decision, '成功')
  assert.doesNotMatch(await decision.innerText(), /不计分|候选/)
  await open(special('missing'))
  await choose(0)
  await visible(decision, '待核')
  assert.match(await decision.innerText(), /缺|未提供/)
  await open(special('eligible'))
  await choose(0)
  await visible(decision, '候选')
  hidden = true
  await choose(1)
  await visible(detail, '01部门审核')
  assert.equal(await decision.count(), 0)
  await open(special('conflict'))
  await choose(0)
  await visible(detail, '变体001')
  assert.equal(await decision.count(), 0)
  assert.doesNotMatch(await drawer.innerText(), /统计日|未采信|不计分|候选|节点待核/)
  hidden = false
  for (const status of [403,404]) {
    await open(special('conflict'))
    await choose(0)
    await visible(decision, '冲突')
    denied = status
    await button(detail,'末页').click()
    await visible(drawer, '来源不可访问')
    assert.equal(await decision.count(), 0)
    assert.ok(!(await drawer.textContent()).includes('全文末端'))
    assert.ok(!(await drawer.textContent()).includes(run(0)))
  }

  await open(special('conflict'))
  const ready = Promise.withResolvers(), release = Promise.withResolvers(), finished = Promise.withResolvers()
  hold = {ready:ready.resolve, release:release.promise, finished:finished.resolve}
  await choose(0)
  await Promise.race([ready.promise, page.waitForTimeout(5000).then(() => {throw Error('没有收到待延迟的明细请求')})])
  try {
    await open(entry(samples.find(s => s.flow === 'SER02')), true)
    await choose(0)
    await visible(decision, excluded)
  } finally { release.resolve() }
  await finished.promise
  await page.evaluate(() => new Promise(resolve => requestAnimationFrame(() => requestAnimationFrame(resolve))))
  assert.ok((await detail.innerText()).includes(current.danh))
  assert.equal(await drawer.getByText('变体001').count(), 0)
  assert.ok((await decision.innerText()).includes(excluded))
  assert.deepEqual(errors, [])
  console.log('A09/A16 scope, permission loss and stale response passed, no unmocked API or writes')
}

async function main() {
  if (process.argv.includes('--real')) return require('./real-009.cjs').run()
  const browser = await chromium.launch({channel:'msedge', headless:true})
  try {
    const context = await browser.newContext({baseURL:origin, viewport:{width:1440,height:900}, serviceWorkers:'block'})
    const page = await context.newPage()
    page.setDefaultTimeout(8500)
    await test(page)
  } finally { await browser.close() }
}

main().catch(error => {
  console.error(error.stack)
  process.exitCode = 1
})
