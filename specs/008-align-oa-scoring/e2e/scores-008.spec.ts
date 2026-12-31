// A09. Launched by ReviewRoleClockIntegrationTest only, with a fresh 008 month.
const assert = require('node:assert/strict')
const { chromium } = require('playwright')
const origin = 'http://127.0.0.1:25137'
const root = '/performance/reviews'
const reviews = '/api' + root
const month = reviews + '/2026-12'
const member = '991001'
const button = (p, name) => p.getByRole('button', {name, exact: true})

async function read(p, path, action, check = () => true) {
  const [res] = await Promise.all([
    p.waitForResponse(r => {
      const url = new URL(r.url())
      return url.pathname === path && r.request().method() === 'GET' && check(url.searchParams)
    }),
    action()
  ])
  assert.equal(res.status(), 200, path)
  return (await res.json()).data
}

async function inspect(p, userId, name, expected) {
  const list = await read(p, reviews, () => p.goto(root))
  const item = list.page.items.find(row => row.userId === userId)
  assert.equal(list.ruleVersion, '3')
  assert.equal(list.cutoffDate, '2026-12-01')
  assert.equal(item.roleCode, 'SUPPORT_MEMBER')
  assert.deepEqual([item.scores.SUPPORT, item.total], expected)
  const row = p.locator('.table-surface tbody tr').filter({has:button(p,name)})
  await row.waitFor()
  const cells = await row.locator('td').allInnerTexts()
  assert.deepEqual([cells[1],cells[4],cells.at(-1)],['支持组员', ...expected.map(String)])
  const target = month + '/users/' + userId
  const same = params => params.get('revision') === list.revision
  const sheet = await read(p,target,()=>button(row,name).click(),same)
  assert.deepEqual([sheet.revision,sheet.roleCode,sheet.total],[list.revision,item.roleCode,item.total])
  const control = button(p,'技术支持计分依据')
  await control.waitFor()
  assert.equal((await control.innerText()).trim(),String(expected[0]))
  assert.equal(await p.locator('.review-drawer p strong').filter({hasText:String(item.total)}).count(),1)
  const data = await read(p,target+'/lines/SUPPORT',()=>control.click(),same)
  assert.equal(data.revision,list.revision)
  assert.equal(data.score,expected[0])
  const marks = p.locator('.published-revision')
  await marks.nth(2).waitFor()
  for (const stamp of await marks.allInnerTexts()) assert.ok(stamp.includes('月表版本 '+list.revision))
  return data
}

async function compareEvidence(p) {
  // 170 completions, one late day. floor(50 + 5 - 0.5) = 54.
  const evidence = await inspect(p,member,'验收甲',[54,104])
  assert.deepEqual([evidence.page.total,evidence.bonus,evidence.deduction],[170,5,0.5])
  const order = evidence.page.items.find(i=>i.businessNo==='LIVE-001' && i.sourceType==='SER01')
  const columns = ['nodeName','plannedOn','completedOn','completionField','overdueDays','originalDeduction','effectiveDeduction']
  assert.deepEqual(columns.map(k=>order[k]),['05E 费用承担部门审批','2026-11-30','2026-12-01','TJRQ05D',1,0.5,0.5])
  const visible = p.locator('[aria-label="依据明细"] tbody tr').filter({hasText:'LIVE-001'})
  await visible.waitFor()
  const cells = await visible.locator('td').allInnerTexts()
  assert.deepEqual([cells[2],cells[3],cells[6],cells[7],cells[9]],[order.nodeName,order.plannedOn,'1','0.5','0.5'])
  assert.ok(cells[4].includes(order.completedOn) && cells[4].includes(order.completionField))

  await p.goto('/performance-adjustments')
  const input = p.getByPlaceholder('编号、名称、说明、依据编号')
  await input.fill('LIVE-001')
  const path = month+'/adjustments'
  const list = await read(p,path,()=>input.press('Enter'),q=>q.get('q')==='LIVE-001')
  assert.equal(list.revision,evidence.revision)
  const row = p.locator('tr[data-adjustment-row]').filter({hasText:'e2eself'}).filter({hasText:'LIVE-001'})
  await row.waitFor()
  assert.deepEqual(await row.locator('td.score').allInnerTexts(),['扣 0.5 分','扣 0.5 分'])
  const detail = await read(p,path+'/detail',()=>button(row,'详情').click(),q=>q.get('revision')===list.revision)
  assert.deepEqual(columns.map(k=>detail[k]),columns.map(k=>order[k]))
  assert.deepEqual([detail.userId,detail.roleCode,detail.score,detail.total],[member,'SUPPORT_MEMBER',54,104])
  await p.getByText(order.nodeName,{exact:true}).waitFor()
  await p.getByText('支持组员 · 月表版本 '+list.revision,{exact:true}).waitFor()

  const service = await inspect(p,'993003','调整样本3',[50,100])
  assert.equal(service.revision,list.revision)
  const archive = service.page.items.find(i=>i.businessNo==='LIVE-001' && i.sourceType==='SER02')
  assert.deepEqual([archive.nodeName,archive.state,archive.plannedOn,archive.originalDeduction,archive.effectiveDeduction],
    ['00归档','INCLUDED',null,0,0])
  await p.goto('/performance-adjustments')
  await input.fill('EXCLUDED-008')
  const excluded = await read(p,path,()=>input.press('Enter'),q=>q.get('q')==='EXCLUDED-008')
  assert.deepEqual([excluded.revision,excluded.page.total],[list.revision,0])
  await p.goto('/presales-supports/995172?workflowType=SER02')
  await button(p,'OA 来源').click()
  await p.getByText('00结束',{exact:false}).first().waitFor()
  console.error('A09 revision=%s 05E=0.5/0.5 archive=0/0 excluded=0, source remains visible',list.revision)
}

async function run() {
  assert.equal(process.argv[2], 'scores')
  assert.ok(process.env.PRD_DEMO_CRED)
  const browser = await chromium.launch({channel:'msedge',headless:true})
  try {
    const ctx = await browser.newContext({baseURL:origin,viewport:{width:1440,height:960}})
    // Match the server's controlled date for session expiry checks. Timers still use real time.
    await ctx.clock.setFixedTime(new Date('2026-12-01T00:00:00+08:00'))
    const p = await ctx.newPage()
    p.setDefaultTimeout(15000)
    const errors = []
    p.on('pageerror',err=>errors.push(err.name))
    await p.route('**/*',route=>{
      const url = new URL(route.request().url())
      if(url.origin !== origin) return route.abort()
      if(url.pathname.startsWith('/api/performance/') && route.request().method() !== 'GET') {
        errors.push(url.pathname)
        return route.abort()
      }
      return route.continue()
    })
    await p.goto('/login')
    await p.locator('[name=username]').fill('e2eadmin')
    await p.locator('[name=password]').fill(process.env.PRD_DEMO_CRED)
    await button(p,'登录').click()
    await p.locator('.nav-link[href="/performance/reviews"]').waitFor()

    await compareEvidence(p)
    assert.deepEqual(errors,[])
  } finally {await browser.close()}
  console.log('DONE')
}
run().catch(e=>{console.error(e);process.exitCode=1})
