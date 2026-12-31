// A10–A12. Run only through ReviewRoleClockIntegrationTest, on the dedicated 008 Web fixture.
const assert = require('node:assert/strict')
const {chromium} = require('playwright')
const {randomUUID} = require('node:crypto')
const replies = require('node:readline').createInterface({input:process.stdin})
const scenario = process.argv[2]
const origin = 'http://127.0.0.1:25137'
const members = '/api/performance/review-roles/members'
const reviews = '/api/performance/reviews'
const person = '991001'
const labels = {RD_MEMBER:'研发组员', SUPPORT_MEMBER:'支持组员', RD_LEAD:'研发组长', SUPPORT_LEAD:'支持组长', UNASSIGNED:'未分配'}
const button = (p,name) => p.getByRole('button',{name,exact:true})
const editor = p => p.locator('section.review-members tr').filter({has:p.getByLabel('验收甲 绩效角色',{exact:true})})

async function signal(event) {
  const wait = new Promise((resolve,reject)=>{
    const timer=setTimeout(()=>reject(new Error('Timeout: '+event)),65000)
    replies.once('line',line=>{clearTimeout(timer);resolve(line)})
  })
  console.log(event)
  assert.equal(await wait,'OK')
}

async function openEntry(p,entry) {
  if(entry==='role') {
    await p.locator('.nav-link[href="/system/roles"]').click()
    await button(p,'绩效角色').click()
    await button(p.locator('tr').filter({hasText:'支持组员'}),'详情与成员').click()
    await p.getByLabel('姓名或编号').fill('e2eself')
    await p.getByLabel('成员范围').selectOption({label:'全部人员'})
  } else {
    await p.locator('.nav-link[href="/system/users"]').click()
    const q=p.getByPlaceholder('输入姓名或账号')
    await q.fill('e2eself')
    await q.press('Enter')
    await p.locator('.users-table tbody tr').filter({hasText:'e2eself'}).getByRole('link',{name:'详情',exact:true}).click()
  }
  await editor(p).waitFor()
}

async function save(p,code) {
  await editor(p).locator('select').selectOption({label:labels[code]})
  const [posted] = await Promise.all([
    p.waitForResponse(r=>new URL(r.url()).pathname===members && r.request().method()==='POST'),
    button(p,'保存绩效角色').click()
  ])
  assert.equal(posted.status(),200)
  const data=posted.request().postDataJSON()
  assert.equal(data.editContext.mode,'CURRENT')
  assert.equal(data.editContext.effectiveMonth,'2026-12')
  assert.deepEqual(data.changes.map(c=>[c.userId,c.roleCode]),[[person,code==='UNASSIGNED'?null:code]])
  await editor(p).locator('td').nth(1).getByText(labels[code],{exact:true}).waitFor()
}

// One half-point late on 170 valid completions. Member scores are floored before averaging.
// All other December 1 contributors to the two task indicators are at their individual base.
const scores={
  SUPPORT_MEMBER:[54,20,15,5,'—',10,0,104],
  RD_MEMBER:[19,50,15,5,'—',10,0,99],
  SUPPORT_LEAD:[50,20,10,5,5,10,0,100],
  RD_LEAD:[19,50,10,5,5,10,0,99]
}
async function visible(p,code,revision) {
  await p.locator('.published-revision').filter({hasText:new RegExp('月表版本\\s*'+revision+'(?!\\d)')}).waitFor()
  await p.locator('.table-surface p[role=status]').filter({hasText:/^已核对最新数据 · 截至 2026-12-01/}).waitFor()
  const row=p.locator('.table-surface tbody tr').filter({hasText:'验收甲'}).first()
  await row.waitFor()
  const cells=await row.locator('td').allInnerTexts()
  assert.equal(cells[1],labels[code])
  if(code==='UNASSIGNED'){
    assert.match(cells[3],/未分配绩效角色/)
    assert.deepEqual(cells.slice(4),[...Array(7).fill('—'),'待核'])
  } else {
    assert.equal(cells[3],'已核算')
    assert.deepEqual(cells.slice(4),scores[code].map(String))
  }
  await signal('VISIBLE '+code)
}

async function staleResponse(browser,assign) {
  const ctx=await browser.newContext({baseURL:origin})
  await ctx.clock.setFixedTime(new Date('2026-12-01T00:00:00+08:00'))
  const late=await ctx.newPage()
  const ready=Promise.withResolvers(),release=Promise.withResolvers(),finished=Promise.withResolvers()
  try {
    late.setDefaultTimeout(12000)
    await late.route('**/*',r=>new URL(r.request().url()).origin===origin?r.continue():r.abort())
    await late.goto('/login')
    await late.locator('[name=username]').fill('adjust1')
    await late.locator('[name=password]').fill(process.env.PRD_DEMO_CRED)
    await button(late,'登录').click()
    await late.locator('.nav-link[href="/performance-adjustments"]').click()
    const row=late.locator('[data-adjustment-row]').filter({hasText:'LIVE-001'}).filter({hasText:'e2eself'})
    await row.waitFor()
    await late.route('**/adjustments/detail?*',async route=>{
      const res=await route.fetch()
      ready.resolve(res.status())
      await release.promise
      try { await route.fulfill({response:res}) } catch { /* Loss of scope can abort the in-flight request. */ }
      finished.resolve()
    })
    await button(row,'详情').click()
    assert.equal(await ready.promise,200)
    await signal('ARM')
    await assign([[person,'RD_MEMBER']])
    await signal('PAUSED')
    const result=late.waitForResponse(r=>new URL(r.url()).pathname===reviews+'/2026-12/refresh-status')
    await late.evaluate(()=>document.dispatchEvent(new Event('visibilitychange')))
    const state=(await (await result).json()).data
    assert.equal(state.revision,'1')
    assert.equal(state.roleRefreshPending,true)
    await row.waitFor({state:'detached'})
    release.resolve()
    await finished.promise
    await late.waitForFunction(()=>!document.querySelector('dialog[open]'))
    const text=await late.locator('body').innerText()
    assert.doesNotMatch(text,/验收甲|LIVE-001|05E 费用承担部门审批/)
    await signal('RESUME')
    await signal('PUBLISHED')
    console.error('A12 old-lead detail returned after transfer, revoked content stayed hidden')
  } finally {
    release.resolve()
    await ctx.close()
  }
}

function client(ctx,token) {
  async function api(path,data) {
    const res=await ctx.request.fetch(path,{method:data?'POST':'GET',data,maxRedirects:0,headers:{Authorization:'Bearer '+token}})
    assert.equal(res.status(),200,path)
    return (await res.json()).data
  }
  async function assign(entries) {
    const changes=[]
    let editContext
    for(const [userId,roleCode] of entries){
      const {items:[item]}=await api(members+'?userId='+userId)
      const {mode,effectiveMonth,cutoverVersion,version}=item
      assert.equal(mode,'CURRENT')
      assert.equal(effectiveMonth,'2026-12')
      assert.notEqual(item.roleCode,roleCode)
      editContext={mode,effectiveMonth,cutoverVersion}
      changes.push({userId,roleCode,version})
    }
    const result=await api(members,{requestId:'it008-'+randomUUID(),changes,editContext})
    assert.equal(result.length,changes.length)
  }
  return {api,assign}
}

async function reconcile(api,revision,role) {
  const list=await api(reviews+'?month=2026-12&pageSize=20')
  assert.equal(list.page.total,169)
  assert.equal(list.ruleVersion,'3')
  assert.equal(list.revision,String(revision))
  assert.equal(list.live?.state,'CURRENT')
  assert.equal(list.roleRefreshPending,false)
  assert.ok(!list.permissions.includes('CALCULATE'))
  const current=list.page.items.find(i=>i.userId===person)
  assert.equal(current.roleCode,role==='UNASSIGNED'?null:role)
  assert.equal(current.total,scores[role]?.at(-1)??null)
  if(scenario==='batch')assert.equal(list.page.items.find(i=>i.userId==='991002').roleCode,revision===1?'RD_MEMBER':'SUPPORT_MEMBER')
  for(const [leader,group] of [['993001','SUPPORT_MEMBER'],['993002','RD_MEMBER']]){
    for(const indicator of ['SUPPORT','RD']){
      const evidence=await api(reviews+'/2026-12/users/'+leader+'/lines/'+indicator+'?revision='+revision)
      assert.equal(evidence.revision,list.revision)
      const {count,participants}=evidence.average
      const ids=new Set(participants.map(x=>x.userId))
      assert.equal(ids.size,count)
      assert.equal(participants.length,count)
      assert.ok(ids.has(leader))
      assert.equal(ids.has(person),role===group)
      const base=(group==='SUPPORT_MEMBER')===(indicator==='SUPPORT')?50:20
      const sum=participants.reduce((sum,item)=>{
        const expected=item.userId===person?scores[role][indicator==='SUPPORT'?0:1]:base
        assert.equal(item.personalScore,expected)
        return sum+expected
      },0)
      assert.equal(evidence.score,Math.floor(sum/count))
      assert.equal(list.page.items.find(x=>x.userId===leader).scores[indicator],evidence.score)
    }
  }
}

async function exercise(p,browser,api,assign) {
  async function openResults(){
    const [panel]=await Promise.all([p.waitForEvent('popup'),p.evaluate(()=>{window.open('/performance/reviews','_blank')})])
    await panel.locator('.published-revision').waitFor()
    return panel
  }
  await reconcile(api,1,'SUPPORT_MEMBER')
  if(scenario==='late'){
    await staleResponse(browser,assign)
    await reconcile(api,2,'RD_MEMBER')
    return
  }
  let panel=scenario==='role'?await openResults():null
  if(scenario==='role'||scenario==='user') await openEntry(p,scenario)
  const cases=['role','user'].includes(scenario)?Object.keys(labels):['RD_MEMBER']
  for(const [i,code] of cases.entries()){
    if(scenario==='batch')await assign([[person,'RD_MEMBER'],['991002','SUPPORT_MEMBER']])
    else if(scenario==='overlap'){
      await signal('ARM')
      await assign([[person,'SUPPORT_LEAD']])
      await signal('PAUSED')
      await assign([[person,'RD_MEMBER']])
      await signal('RESUME')
    } else await save(p,code)
    if(!panel){
      await signal('PUBLISHED')
      panel=await openResults()
    }
    await visible(panel,code,i+2)
    await reconcile(api,i+2,code)
    if(scenario!=='role'){await panel.close();panel=null}
  }
}

async function run() {
  assert.ok(['role','user','batch','overlap','late'].includes(scenario) && process.env.PRD_DEMO_CRED)
  const browser=await chromium.launch({channel:'msedge',headless:true})
  try {
    const ctx=await browser.newContext({baseURL:origin,viewport:{width:1440,height:960}})
    // Align the date used on session reloads without advancing the scheduler or browser timers.
    await ctx.clock.setFixedTime(new Date('2026-12-01T00:00:00+08:00'))
    ctx.setDefaultTimeout(60000)
    const errors=[]
    ctx.on('page',p=>p.on('pageerror',e=>errors.push(e.name)))
    await ctx.route('**/*',route=>{
      const url=new URL(route.request().url())
      if(url.origin!==origin)return route.abort()
      if(/\/(calculate|freeze)$/.test(url.pathname)){errors.push(url.pathname);return route.abort()}
      return route.continue()
    })
    const p=await ctx.newPage()
    await p.goto('/login')
    await p.locator('[name=username]').fill('e2eadmin')
    await p.locator('[name=password]').fill(process.env.PRD_DEMO_CRED)
    const [login]=await Promise.all([p.waitForResponse(r=>r.url().endsWith('/api/auth/login')),button(p,'登录').click()])
    assert.equal(login.status(),200)
    const token=(await login.json()).data.accessToken
    await p.locator('.nav-link[href="/performance/reviews"]').waitFor()
    const {api,assign}=client(ctx,token)
    await exercise(p,browser,api,assign)
    assert.deepEqual(errors,[])
  } finally {replies.close();await browser.close()}
}
run().then(()=>console.log('DONE')).catch(e=>{console.error(e);process.exitCode=1;replies.close()})
