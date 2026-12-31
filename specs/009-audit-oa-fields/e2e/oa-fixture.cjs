// Local OA simulator. Only the process running the isolated test should use these controls.
const http = require('node:http')
const assert = require('node:assert/strict')
const { once } = require('node:events')
const { setTimeout: pause } = require('node:timers/promises')
const { boundaries, select: boundaryRows } = require('../../004-automate-oa-performance/e2e/oa-fixture.cjs')

const endpoint = '/TuShu/getWorkflowInfo'
const workflows = Object.keys(boundaries)
const modes = ['full', 'repeat', 'excluded', 'partial', 'invalid', 'delay', 'oversize', 'empty', 'boundary', 'error']
const known = type => workflows.includes(type)

function select(type, date, mode = 'full') {
  if (!known(type) || !modes.includes(mode)) throw Error('Unknown fixture input')
  if (date !== undefined && (typeof date !== 'string' || !/^\d{4}-\d{2}-\d{2}$/.test(date)
    || !Number.isFinite(Date.parse(date)) || new Date(date).toISOString().slice(0, 10) !== date)) {
    throw Error('Invalid request date')
  }
  if (['empty', 'invalid', 'error'].includes(mode)) return []
  if (mode === 'boundary') return boundaryRows(type, date ?? '0001-01-01')

  // The same payload drives initial and daily runs. Preserve workbook key spelling.
  const columns = require('./fields-009.json')[type]
  const row = Object.fromEntries(columns.map(({ key, value }) => [key, value]))
  if (mode === 'excluded') row.nodename = '01其他'
  if (mode === 'partial') return [row, { ...row }, { ...row, danh: '' }]
  return type === 'BSCM04' ? [row, { ...row }] : [row]
}

async function readInput(req) {
  let data = ''
  req.setEncoding('utf8')
  for await (const chunk of req) {
    data += chunk
    if (data.length > 2048) throw Error('Request too large')
  }
  const body = JSON.parse(data)
  if (!body || typeof body !== 'object' || Array.isArray(body)) throw Error('Object required')
  return body
}

function startFixture(port = 28999, options = {}) {
  const overrides = new Map(workflows.map(t => [t, process.env['FIXTURE_' + t] || process.env.FIXTURE_009 || 'full']))
  for (const mode of overrides.values()) assert.ok(modes.includes(mode), 'Invalid FIXTURE mode')
  const requests = []
  return http.createServer(async (req, res) => {
    res.setHeader('Content-Type', 'application/json')
    res.setHeader('Cache-Control', 'no-store')
    const reply = value => res.end(JSON.stringify(value))
    try {
      if (req.url === '/__fixture/stats' && req.method === 'GET') return reply({ requests })
      if (req.method !== 'POST') return res.writeHead(405).end()
      const input = await readInput(req)
      const { wftype, date, mode } = input
      if (req.url === '/__fixture/mode' || req.url === '/__fixture/reset') {
        if (!/^application\/json\b/i.test(req.headers['content-type'] || '')) return res.writeHead(415).end()
        if (req.url === '/__fixture/reset') requests.length = 0
        else {
          if (!modes.includes(mode) || (wftype !== undefined && !known(wftype))) return res.writeHead(400).end()
          for (const type of wftype === undefined ? workflows : [wftype]) overrides.set(type, mode)
        }
        return reply({ ok: true })
      }
      if (req.url !== endpoint) return res.writeHead(404).end()
      if (!known(wftype) || Object.keys(input).some(key => !['wftype', 'date'].includes(key))) {
        return res.writeHead(400).end()
      }
      const scene = overrides.get(wftype)
      const data = select(wftype, date, scene)
      const receipt = { wftype, dateProvided: Object.hasOwn(input, 'date'), rowCount: data.length, count: requests.length + 1 }
      requests.push(receipt)
      if (!options.quiet) console.log(JSON.stringify(receipt))
      if (scene === 'delay') await pause(options.delayMs ?? 8000)
      if (scene === 'invalid') return reply({ code: 0, data })
      if (scene === 'error') return reply({ code: '-1', data })
      if (scene === 'oversize') {
        // Valid JSON with trailing whitespace. Stream in bounded chunks, stopping on client cancellation.
        const { Readable } = require('node:stream')
        const { pipeline } = require('node:stream/promises')
        const chunk = Buffer.alloc(65536, 32)
        function * oversized() {
          yield JSON.stringify({ code: '0', data })
          for (let n = options.maxBytes ?? 33554432; n > 0; n -= chunk.length) yield chunk.subarray(0, n)
        }
        return await pipeline(Readable.from(oversized()), res)
      }
      return reply({ code: '0', data })
    } catch {
      if (!res.headersSent && !res.destroyed) res.writeHead(400).end()
    }
  }).listen(port, '127.0.0.1')
}

async function selfTest() {
  const server = startFixture(0, { quiet: true, delayMs: 5, maxBytes: 65536 })
  try {
    await once(server, 'listening')
    const base = 'http://127.0.0.1:' + server.address().port
    const post = (path, data) => fetch(base + path, {
      method: 'POST', redirect: 'error', headers: { 'content-type': 'application/json' }, body: JSON.stringify(data)
    })
    const stats = async () => (await (await fetch(base + '/__fixture/stats')).json()).requests
    const set = async (mode, wftype) => assert.equal((await post('/__fixture/mode', { mode, wftype })).status, 200)
    await set('full')
    for (const [wftype, date] of Object.entries(boundaries)) {
      const first = await (await post(endpoint, { wftype })).json()
      assert.equal(first.code, '0')
      assert.equal(first.data.length, wftype === 'BSCM04' ? 2 : 1)
      assert.deepEqual(await (await post(endpoint, { wftype, date })).json(), first)
      for (const bad of [null, '', '2026-02-30']) assert.equal((await post(endpoint, { wftype, date: bad })).status, 400)
    }
    assert.equal((await post(endpoint, { wftype: 'BUD04' })).status, 400)
    const history = await stats()
    assert.equal(history.length, 10)
    history.forEach((entry, i) => {
      assert.deepEqual(Object.keys(entry), ['wftype', 'dateProvided', 'rowCount', 'count'])
      assert.equal(entry.dateProvided, Boolean(i % 2))
      assert.equal(entry.count, i + 1)
    })
    const wftype = 'BSCM04'
    const run = async mode => {
      await set(mode, wftype)
      return (await post(endpoint, { wftype })).json()
    }
    const before = (await run('repeat')).data
    assert.deepEqual(before, select(wftype))
    assert.deepEqual((await run('excluded')).data, before.map(row => ({ ...row, nodename: '01其他' })))
    assert.equal((await run('partial')).data[2].danh, '')
    assert.equal((await run('invalid')).code, 0)
    assert.equal((await run('error')).code, '-1')
    assert.deepEqual((await run('empty')).data, [])
    assert.equal((await run('delay')).code, '0')
    await set('oversize', wftype)
    assert.ok((await (await post(endpoint, { wftype })).arrayBuffer()).byteLength > 65536)
    assert.equal((await (await post(endpoint, { wftype: 'SER01' })).json()).data.length, 1)
    await post('/__fixture/reset', {})
    assert.deepEqual(await stats(), [])
  } finally {
    const closed = once(server, 'close')
    server.close()
    server.closeAllConnections()
    await closed
  }
  console.log('PASS 009 loopback, five workflows, omitted/valid/invalid dates, replay, failures and counts')
}

if (require.main === module) {
  if (process.argv.includes('--self-test') || process.argv.includes('--check')) {
    selfTest().catch(error => { console.error(error.message); process.exitCode = 1 })
  } else startFixture()
}
module.exports = { boundaries, select, startFixture }
