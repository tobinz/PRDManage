// T097. Run either existing UI script with --real once on the fresh quickstart browser DB.
// The only simulated service is OA. Application calls pass through the actual Vite proxy.
const assert = require('node:assert/strict')
const {spawnSync} = require('node:child_process')
const {randomUUID} = require('node:crypto')
const {readFileSync} = require('node:fs')
const http = require('node:http')
const {homedir} = require('node:os')
const path = require('node:path')
const {setTimeout: sleep} = require('node:timers/promises')
const {chromium} = require('playwright')

const base = 'http://127.0.0.1:25137'
const backend = 'http://127.0.0.1:28037'
const endpoint = 'http://127.0.0.1:28999/TuShu/getWorkflowInfo'
const init = '/oa-sync/field-initialization'
const schema = 'prdmanage_review_e2e7'
const working = {COM04:'02任务确认与处理', SER01:'05D工程师处理（图书）', BSAL05:'06软件处理',
  BSCM04:'04问题处理', SER02:'05工程师现场处理'}
const flows = Object.keys(working)
const secret = randomUUID()
const today = new Date(Date.now()+8*3600000).toISOString().slice(0,10)
const earlier = days => new Date(Date.parse(today)-days*86400000).toISOString().slice(0,10)
const month = today.slice(0,7)
const dates = Object.fromEntries(flows.map((f,i)=>[f,earlier(7+i)]))
const docs = flows.flatMap(flow=>['A','B'].map(group=>'ISO009-'+flow+'-'+group))
const button = (area,name)=>area.getByRole('button',{name,exact:true})
const waitFor = async (title, read) => {
  for(let n=0;n<120;n++) {
    const value=await read()
    if(value) return value
    await sleep(400)
  }
  throw Error(title+' timed out')
}

function guard() {
  const required = {PRD_DB_HOST:'127.0.0.1',PRD_DB_PORT:'23437',PRD_DB_NAME:schema,
    PRD_REDIS_HOST:'127.0.0.1',PRD_REDIS_PORT:'26437',PRD_OA_ALLOWED_URLS:endpoint,
    PRD_OA_SCHEDULER_ENABLED:'false',PRD_REVIEW_REFRESH_ENABLED:'true'}
  for(const [key,value] of Object.entries(required)) assert.equal(process.env[key],value,key)
  assert.ok(process.env.PRD_DB_USER && process.env.PRD_DB_PASSWORD && !process.env.PRD_JDBC_URL)
  assert.equal(process.env.PRD_API_URL || backend,backend)
  assert.equal(process.env.PRD_API_PORT || '28037','28037')
}

function sql(query) {
  const exe=path.resolve(__dirname,'../../../.local/mysql-8.0.44-winx64/bin/mysql.exe')
  const result=spawnSync(exe,['--no-defaults','--protocol=TCP','--host=127.0.0.1','--port=23437',
    '--default-character-set=utf8mb4','--batch','--skip-column-names','--user='+process.env.PRD_DB_USER,schema],
    {env:{...process.env,MYSQL_PWD:process.env.PRD_DB_PASSWORD},encoding:'utf8',input:query,timeout:12000,windowsHide:true})
  if(result.status!==0) throw Error('Isolated SQL failed '+(result.stderr?.match(/ERROR \d+ \(\w+\) at line \d+/)?.[0]||result.status))
  return result.stdout.trim().split(/\r?\n/).filter(Boolean).map(row=>row.split('\t'))
}

function seed() {
  assert.deepEqual(sql('SELECT DATABASE(),@@port,COUNT(*) FROM t_user'),[[schema,'23437','1']])
  const root=path.join(homedir(),'.m2/repository/org/springframework')
  const cp=['security/spring-security-crypto/6.3.10/spring-security-crypto-6.3.10.jar',
    'spring-jcl/6.1.21/spring-jcl-6.1.21.jar'].map(j=>path.join(root,j)).join(path.delimiter)
  const out=spawnSync('java',['-cp',cp,path.join(__dirname,'Credential009.java')],
    {input:secret,encoding:'utf8',timeout:30000,windowsHide:true})
  assert.ok(out.status===0 && /^\$2[aby]\$\d\d\$[a-zA-Z0-9./]{53}$/.test(out.stdout),'Fixture credential generator')
  sql("SET @fixture_hash='"+out.stdout+"';\n"+readFileSync(path.join(__dirname,'real-009.sql'),'utf8'))
}

function rows(flow, phase) {
  const owner='隔离处理甲', description='隔离技术支持'
  const row={shenqrq:earlier(4),nodename:'01其他',...{
    COM04:{zerenren:owner,renwumc:description,renwums:description,jihuawcrq:earlier(2),guidzt:'未归档'},
    BSAL05:{ruanjfzr:owner,ruanjssnr:description,jihrjdzrq:earlier(2)},
    SER01:{shenqr:owner,renwclr:owner,kefxqms:description,yujwcrq:earlier(2),liuczt:'未归档'},
    SER02:{shenqr:owner,fuwry:owner,kehxqms:description,yujwcrq:earlier(2),liuczt:'未归档'},
    BSCM04:{shenqr:owner,wentclgcs:owner,xiangxms:description,yujwcrq:earlier(2),liuczt:'未归档',renwulx:'问题'}
  }[flow]}
  const data=docs.filter(id=>id.includes(flow)).map(danh=>({...row,danh}))
  if(phase==='baseline') data[1].nodename=working[flow]
  if(phase==='protected') data.push({...row,danh:'ISO009-PROTECTED',nodename:working[flow]})
  return data
}

async function fixture() {
  const state={phase:'baseline',requests:[]}
  const server=http.createServer(async(req,res)=>{
    try {
      assert.equal(req.method,'POST')
      assert.equal(req.url,'/TuShu/getWorkflowInfo')
      let input=''
      for await(const chunk of req) {input+=chunk;assert.ok(input.length<1024)}
      const request=JSON.parse(input),flow=request.wftype
      assert.ok(flows.includes(flow))
      assert.deepEqual(request,state.phase==='initial'?{wftype:flow}:{wftype:flow,date:dates[flow]})
      state.requests.push(flow)
      res.writeHead(200,{'Content-Type':'application/json; charset=utf-8'})
      res.end(JSON.stringify({code:'0',data:rows(flow,state.phase)}))
    } catch {
      state.failed=true
      res.writeHead(400).end()
    }
  })
  await new Promise((resolve,reject)=>server.once('error',reject).listen(28999,'127.0.0.1',resolve))
  state.verify=(expected=flows)=>{
    assert.ok(!state.failed,'Unexpected OA request')
    assert.deepEqual(state.requests.sort(),[...expected].sort())
    state.requests=[]
  }
  state.close=()=>{server.close();server.closeAllConnections()}
  return state
}

async function client() {
  let token
  async function call(path,data,host=base) {
    const response=await fetch(host+'/api'+path,{method:data===undefined?'GET':'POST',redirect:'error',
      headers:{'Content-Type':'application/json',...(token?{Authorization:'Bearer '+token}:{})},
      body:JSON.stringify(data),signal:AbortSignal.timeout(12000)})
    const result=await response.json()
    if(!response.ok) throw Error(path+' '+response.status+' '+result.errorCode)
    return result.data
  }
  const auth=await call('/auth/login',{userNo:'test009admin',password:secret},backend)
  token=auth.accessToken
  assert.ok(token)
  assert.equal((await call('/auth/me')).id,'990900','Dedicated API and Vite must share this fresh session')
  call.session={accessToken:auth.accessToken,expiresAt:auth.expiresAt}
  return call
}

function paths(flow) {
  const issue=flow==='BSCM04'
  const root=issue?'/oa-sync':'/oa-sync/presales'
  const suffix=issue?'':'?workflowType='+flow
  return {settings:root+'/settings'+suffix,run:(id='')=>root+'/runs'+(id?'/'+id:'')+suffix}
}

async function configure(call) {
  for(const flow of flows) {
    const {settings}=paths(flow), stored=await call(settings)
    const body={enabled:true,version:stored.version,startDate:dates[flow],timeoutSeconds:20,endpointUrl:endpoint}
    if(flow==='BSCM04') body.priorityItemId=stored.priorityItemId
    await call(settings,body)
  }
}

async function daily(call,types=flows) {
  const runs={}
  for(const flow of types) {
    const {run,settings}=paths(flow)
    const config=await call(settings)
    assert.equal(config.startDate,dates[flow])
    assert.equal(config.endpointUrl,endpoint)
    const started=await call(run(),{})
    assert.equal(started.reused,false)
    runs[flow]=started.runId
    await waitFor(flow,async()=>{
      const item=await call(run(started.runId))
      if(['QUEUED','RUNNING'].includes(item.status)) return false
      assert.equal(item.status,'SUCCEEDED',flow+' '+item.status+' failed items '+item.failedCount)
      return true
    })
  }
  return runs
}

async function login(browser,user,session) {
  const page=await browser.newPage({baseURL:base,viewport:{width:1500,height:980},serviceWorkers:'block'})
  page.setDefaultTimeout(12000)
  await page.route('**/*',route=>new URL(route.request().url()).origin===base ? route.continue(): route.abort())
  page.on('response',res=>{
    if(res.status()>=400) console.log('HTTP',res.status(),new URL(res.url()).pathname.replace(/\d+/g,'#'))
  })
  await page.goto('/login')
  if(session) await page.evaluate(value=>sessionStorage.setItem('prdmanage.session',JSON.stringify(value)),session)
  else {
    await page.locator('[name=username]').fill(user)
    await page.locator('[name=password]').fill(secret)
    await button(page,'登录').click()
    await page.waitForURL(u=>u.pathname!=='/login')
  }
  return page
}

const panel = page=>page.locator('section[aria-label="首次全量同步"]')
async function checkVersion(page) {
  const {version,releaseInfo}=require('../../../prdmanage-frontend/package.json')
  await button(page,'查看 v'+version+' 版本说明').click()
  const dialog=page.getByRole('dialog',{name:'PRDManage v'+version})
  assert.equal(await dialog.locator('.release-date time').getAttribute('datetime'),releaseInfo.releasedAt)
  assert.deepEqual(await dialog.locator('.release-notes li').allTextContents(),releaseInfo.changes)
  await page.keyboard.press('Escape')
  await dialog.waitFor({state:'hidden'})
  console.log('Workspace version verified',version,releaseInfo.releasedAt)
}

async function activate(page,call) {
  await page.goto('/system/oa-sync')
  const section=panel(page)
  await section.waitFor()
  await checkVersion(page)
  const [response]=await Promise.all([
    page.waitForResponse(r=>r.url()===base+'/api'+init && r.request().method()==='POST'),
    button(section,'启动首次全量同步').click()
  ])
  assert.equal(response.status(),202)
  await section.getByText('五类首次全量同步已全部完成').waitFor({timeout:45000})
  const progress=await call(init)
  assert.equal(progress.complete,true)
  assert.deepEqual(progress.items.map(i=>i.workflowType),flows)
  for(const item of progress.items) {
    const row=section.locator('tbody tr').filter({hasText:item.workflowType})
    const cells=await row.locator('td').allInnerTexts()
    assert.deepEqual(cells.slice(1).map(s=>s.replace(/\s/g,'')),['成功',item.runId,'2','2','2/2','0'])
    assert.deepEqual([item.state,item.requestDate],['SUCCEEDED',null])
  }
  return Object.fromEntries(progress.items.map(i=>[i.workflowType,i.runId]))
}

async function scores(call,runs,first=false) {
  const status=await waitFor('Publication for all five workflows',async()=>{
    const status=await call('/performance/reviews/current/refresh-status')
    if(status.live?.state==='FAILED') throw Error('Publication failed '+status.live.reasonCode)
    if(status.live?.state!=='CURRENT' || !status.revision) return false
    assert.match(status.revision,/^\d+$/)
    assert.equal(status.month,month)
    const seen=sql(`SELECT source_type,source_version FROM t_review_input
      WHERE month='${month}-01' AND revision=${status.revision} AND source_key LIKE 'ISO009-%'`)
    if(seen.length===10 && seen.every(([f,run])=>runs[f]===run)) return status
    return false
  })
  const input=sql(`SELECT i.source_key,i.state,i.overdue_days,COALESCE(i.overdue_days*0.5,0),COALESCE(t.effective_deduction,0),
    t.input_id IS NOT NULL,i.planned_on,f.source_id
    FROM t_review_input i JOIN t_review_oa_fact f ON f.id=i.fact_id
    LEFT JOIN t_review_task t ON t.input_id=i.id
    LEFT JOIN t_review_sheet s ON s.id=t.sheet_id
    WHERE i.month='${month}-01' AND i.revision=${status.revision} AND i.source_key LIKE 'ISO009-%'
      AND (s.id IS NULL OR s.user_id=990901) ORDER BY i.source_key`)
  assert.deepEqual(input.map(row=>row[0]),[...docs].sort())
  const days=Math.min(2,Number(today.slice(8)))
  for(const [key,state,overdue,original,effective,linked,planned,id] of input) {
    const included=first && key.endsWith('-B')
    assert.equal(planned,earlier(2),key)
    assert.match(id,/^\d+$/)
    assert.equal(state,included?'INCLUDED':'EXCLUDED',key)
    assert.deepEqual([+overdue,+original,+effective,+linked],included?[days,days/2,days/2,1]:[0,0,0,0],key)
  }
  const adjustments=await call(`/performance/reviews/${month}/adjustments?userId=990901&indicator=SUPPORT&pageNum=1&pageSize=10`)
  assert.equal(adjustments.revision,status.revision)
  assert.equal(adjustments.availability,'READY')
  assert.equal(adjustments.page.total,first?5:0)
  const sheet=sql(`SELECT l.score,l.deduction,l.bonus,s.total,l.actual FROM t_review_sheet s
    JOIN t_review_line l ON l.sheet_id=s.id AND l.indicator='SUPPORT'
    WHERE s.month='${month}-01' AND s.revision=${status.revision} AND s.user_id=990901`)
  assert.equal(sheet.length,1)
  assert.equal(+sheet[0][1],first?5*days/2:0)
  if(!first) assert.equal(+sheet[0][0],50)
  return {revision:status.revision,input,sheet}
}

async function inspect(page,row,runs,authorized,issue=false,previous=null) {
  const key=row[0], flow=key.split('-')[1], id=row[7]
  const ops=flow==='BSCM04'
  const url=(ops?'/issues/':'/presales-supports/')+id+(issue?'':'?workflowType='+flow)
  const prefix=ops?(issue?'/issues/':'/technical-support/operations/'):'/presales-supports/'
  const path='/api'+prefix+id+'/oa-source/batches/'+runs[flow]+'/rows'
  const drawer=page.getByRole('dialog',{name:'OA 来源详情'})
  if(previous) {
    await page.evaluate(url=>{
      history.pushState({...history.state,current:url},'',url)
      dispatchEvent(new PopStateEvent('popstate',{state:history.state}))
    },url)
    await drawer.waitFor({state:'hidden'})
  } else await page.goto(url)
  await button(page,'OA 来源').click()
  await button(drawer,'同步批次').click()
  const [response]=await Promise.all([
    page.waitForResponse(r=>new URL(r.url()).pathname===path),
    drawer.locator('.oa-batch').filter({hasText:new RegExp('批次\\s*'+runs[flow]+'\\s*·')}).click()
  ])
  assert.equal(response.status(),200)
  const data=(await response.json()).data
  assert.equal(data.items.length,1)
  const detail=drawer.locator('[aria-label="来源明细"]')
  await detail.waitFor()
  const text=await detail.innerText()
  assert.ok(text.includes(key)&&text.includes('01其他'),key)
  if(previous) assert.ok(!text.includes(previous))
  if(authorized) {
    assert.deepEqual(data.nodeCheck,{cutoff:today,selectedRunId:runs[flow],decision:'EXCLUDED',reasonCode:'NODE_EXCLUDED'})
    assert.ok(text.includes('当前处理节点不在考核范围，不计分') && text.includes('采信批次 '+runs[flow]))
  } else {
    assert.equal(data.nodeCheck,null)
    assert.equal(await drawer.locator('.oa-node-check').count(),0)
  }
  return path
}

async function permissions(browser,row,runs) {
  for(const identity of ['source','self','full']) {
    const page=await login(browser,'test009'+identity)
    const path=await inspect(page,row,runs,identity==='full')
    if(identity==='full') {
      sql(`UPDATE t_user_role ur JOIN t_role r ON r.id=ur.role_id JOIN t_role dst ON dst.role_code='OA009SOURCE'
        SET ur.role_id=dst.id WHERE ur.user_id=990904 AND r.role_code='OA009FULL'`)
      const [response]=await Promise.all([
        page.waitForResponse(r=>new URL(r.url()).pathname===path),
        page.evaluate(()=>document.dispatchEvent(new Event('visibilitychange')))
      ])
      assert.equal(response.status(),200)
      assert.equal((await response.json()).data.nodeCheck,null)
      await page.locator('.oa-node-check').waitFor({state:'hidden'})
      await page.locator('[aria-label="来源明细"]').waitFor()
    }
    await page.close()
  }
}

async function protect(page,call,oa,revision) {
  sql(`UPDATE t_review_sheet SET self_confirmation='隔离签字'
    WHERE month='${month}-01' AND revision=${revision} AND user_id=990901
    AND self_confirmation IS NULL AND approval IS NULL AND EXISTS(
      SELECT 1 FROM t_review_cutover WHERE archive_batch='isolated009' AND state='ACTIVE')`)
  oa.phase='protected'
  await daily(call,['COM04'])
  oa.verify(['COM04'])
  await waitFor('Protected revision',async()=>{
    const status=await call('/performance/reviews/current/refresh-status')
    assert.equal(status.revision,revision)
    return status.live?.state==='BLOCKED'
  })
  await page.goto('/system/oa-sync')
  await panel(page).getByText(/受保护|保留原版/).waitFor()
  assert.ok((await panel(page).innerText()).includes('月表版本 '+revision))
}

async function run() {
  guard()
  const oa=await fixture()
  let browser
  try {
    browser=await chromium.launch({channel:'msedge',headless:true})
    seed()
    const call=await client()
    await configure(call)
    const page=await login(browser,'test009admin',call.session)
    const baseline=await daily(call)
    oa.verify()
    await scores(call,baseline,true)
    console.log('T097 baseline: ten source orders, five with overdue deductions')
    oa.phase='initial'
    const initial=await activate(page,call)
    oa.verify()
    const before=await scores(call,initial)
    console.log('T097 initial: five date-free requests, ten excluded, no active adjustments')
    oa.phase='daily'
    const runs=await daily(call)
    oa.verify()
    const after=await scores(call,runs)
    assert.deepEqual(after.input,before.input)
    assert.deepEqual(after.sheet,before.sheet)
    assert.ok(+after.revision>+before.revision)
    let previous=null
    for(const row of after.input) {
      await inspect(page,row,runs,true,false,previous)
      if(row[0].includes('BSCM04')) await inspect(page,row,runs,true,true)
      previous=row[0]
    }
    console.log('T097 real source pages: 10/10 decisions and selected batches, both operations routes, no stale order')
    await permissions(browser,after.input.find(r=>r[0].includes('SER01')),runs)
    console.log('T097 source-only, restricted scope and live permission revocation passed')
    await protect(page,call,oa,after.revision)
    console.log('T097 protected result remained on its signed revision, page showed blocked state')
  } finally {
    oa.close()
    if(browser) await browser.close()
  }
}

module.exports={run}
