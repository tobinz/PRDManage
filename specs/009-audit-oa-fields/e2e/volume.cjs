// A18. node volume.cjs --self-test checks the data and protocol samples without opening a socket.
// node volume.cjs --serve binds only 127.0.0.1:28999. Configure the isolated backend to use
// /TuShu/getWorkflowInfo. Run volume twice (repeat is byte-identical), then long, below,
// limit, oversize, http, code, invalid, duplicate, truncated and timeout on one selected flow.
// POST /__fixture/mode with application/json {"mode":"long","wftype":"COM04"}.
// Omit wftype to switch all five. GET /__fixture/stats reports counts without source text.
// Stop with Ctrl+C or POST /__fixture/stop with application/json {} from the same host.
'use strict'

const assert = require('node:assert/strict')
const http = require('node:http')
const { Readable } = require('node:stream')
const { pipeline } = require('node:stream/promises')
const fields = require('./fields-009.json')

const port = 28999
const limit = Number(process.env.PRD_OA_MAX_RESPONSE_BYTES ?? 33554432)
assert.ok(Number.isSafeInteger(limit) && limit > 0 && limit <= 2147483647, 'Invalid OA byte limit')

// Counts from prompt-20261231-01. Individual optional blanks are synthetic except for the
// two expected-date distributions, which the report quantifies separately.
const samples = {
  COM04: {
    docs: 135, rows: 135, width: 13, values: 1656, blank: 99, missing: 0,
    optional: ['wanchengzt', 'renwuwcqk'], body: 'renwums', title: 'renwumc'
  },
  SER01: {
    docs: 919, rows: 919, width: 15, values: 9805, blank: 3979, missing: 1,
    optional: ['qicr', 'baogao1', 'tjrq05', 'yijian_rwfzr'], body: 'kefxqms', title: 'kehmc',
    due: { values: 4, blank: 914, missing: 1 }
  },
  BSAL05: {
    docs: 7, rows: 7, width: 10, values: 63, blank: 7, missing: 0,
    optional: ['jinchangqr', 'chulsm'], body: 'ruanjssnr', title: 'kehumc'
  },
  BSCM04: {
    docs: 1767, rows: 1768, width: 22, values: 35292, blank: 3604, missing: 0,
    optional: ['qicr', 'yunwjc', 'xiangmjb', 'chuliwent02'], body: 'xiangxms', title: 'kehmc'
  },
  SER02: {
    docs: 34, rows: 34, width: 15, values: 369, blank: 141, missing: 0,
    optional: ['qicr', 'yj', 'weihzj1', 'gongcscl'], body: 'kehxqms', title: 'yonghmc',
    due: { values: 1, blank: 33, missing: 0 }
  }
}
const flows = Object.keys(samples)
const modes = ['volume', 'repeat', 'long', 'below', 'limit', 'oversize', 'http', 'code',
  'invalid', 'duplicate', 'truncated', 'timeout', 'empty', 'bad-data', 'trailing']
const template = type => Object.fromEntries(fields[type].map(({ key, value }) => [key, value]))

function generate(type) {
  const spec = samples[type]
  const row = template(type)
  const blanks = spec.blank - (spec.due?.blank ?? 0)
  return Array.from({ length: spec.rows }, (_, index) => {
    // The first two BSCM04 lines are independent occurrences of exactly the same source row.
    const ordinal = type === 'BSCM04' ? Math.max(1, index) : index + 1
    const result = { ...row, danh: 'VOL009-' + type + '-' + String(ordinal).padStart(5, '0') }
    if (spec.due && index >= spec.due.values) {
      if (index < spec.due.values + spec.due.blank) result.yujwcrq = ''
      else delete result.yujwcrq
    }
    const count = Math.floor(blanks / spec.rows) + Number(index < blanks % spec.rows)
    for (let n = 0; n < count; n++) {
      const key = spec.optional[(ordinal + n) % spec.optional.length]
      result[key] = (ordinal + n) % 3 ? '' : '  '
    }
    return result
  })
}

function tally(type, rows) {
  const spec = samples[type]
  const keys = Object.keys(template(type))
  assert.equal(keys.length, spec.width)
  assert.equal(rows.length, spec.rows)
  const classify = (row, key) => {
    if (!Object.hasOwn(row, key)) return 'missing'
    assert.equal(typeof row[key], 'string', type + '.' + key)
    return /^ *$/.test(row[key]) ? 'blank' : 'values'
  }
  const counts = { values: 0, blank: 0, missing: 0 }
  const due = { ...counts }
  const docs = new Set()
  for (const row of rows) {
    assert.ok(row.danh.startsWith('VOL009-' + type + '-'))
    docs.add(row.danh)
    for (const key of ['danh', 'nodename', 'shenqrq', spec.title, spec.body]) {
      assert.equal(classify(row, key), 'values', type + '.' + key)
    }
    assert.ok(Object.keys(row).every(key => keys.includes(key)))
    for (const key of keys) counts[classify(row, key)]++
    if (spec.due) due[classify(row, 'yujwcrq')]++
  }
  assert.equal(docs.size, spec.docs)
  for (const key of Object.keys(counts)) assert.equal(counts[key], spec[key], type + ' ' + key)
  if (spec.due) assert.deepEqual(due, spec.due)
  if (type === 'BSCM04') assert.deepEqual(rows[0], rows[1])
  return { docs: docs.size, rows: rows.length, positions: rows.length * keys.length, ...counts }
}

const baseline = {}
const normal = {}
for (const type of flows) {
  const body = Buffer.from(JSON.stringify({ code: '0', data: generate(type) }))
  baseline[type] = tally(type, JSON.parse(body).data)
  normal[type] = body
}
const totals = Object.fromEntries(Object.keys(baseline.COM04).map(key => [
  key, flows.reduce((n, type) => n + baseline[type][key], 0)
]))
assert.deepEqual(totals, { docs: 2862, rows: 2863, positions: 55016, values: 47185, blank: 7830, missing: 1 })

function payload(type, mode) {
  assert.ok(flows.includes(type) && modes.includes(mode))
  const row = { ...template(type), danh: 'VOL009-' + type + '-' + mode.toUpperCase() }
  const data = [row]
  const make = (body, rowCount = 1, status = 200) => {
    const bytes = Buffer.isBuffer(body) ? body : Buffer.from(body)
    return { body: bytes, size: bytes.length, rowCount, status }
  }
  const encode = () => JSON.stringify({ code: '0', data })
  switch (mode) {
    case 'volume':
    case 'repeat': return make(normal[type], baseline[type].rows)
    case 'empty': return make('{"code":"0","data":[]}', 0)
    case 'long':
      row[samples[type].body] = '  长正文起点\n' + '合成核对段📚，保留空格  \n'.repeat(4096) + '正文终点  '
      return make(encode())
    case 'below':
    case 'limit':
    case 'oversize': {
      const size = limit + { below: -1, limit: 0, oversize: 1 }[mode]
      // Pad with valid trailing JSON whitespace, counting UTF-8 bytes, not JS characters.
      const result = make(encode())
      if (result.size > size) throw new RangeError('Configured OA limit cannot contain one complete sample')
      return { ...result, size }
    }
    case 'timeout': return make(encode())
    case 'http': return make(encode(), 1, 503)
    case 'code': return make(JSON.stringify({ code: '-1', data }))
    case 'invalid': return make(JSON.stringify({ code: 0, data }))
    case 'bad-data': return make('{"code":"0","data":{}}', null)
    case 'duplicate': return make(encode().replace('"danh":', '"danh":"VOL009-CONFLICT","danh":'), null)
    case 'truncated': return make(encode().slice(0, -1), null)
    case 'trailing': return make(encode() + '{}', null)
  }
}

const spaces = Buffer.alloc(65536, 32)
function * chunks(result) {
  yield result.body
  for (let left = result.size - result.body.length; left > 0; left -= spaces.length) {
    yield spaces.subarray(0, left)
  }
}

function validate(body) {
  if (!flows.includes(body.wftype) || Object.keys(body).some(key => !['wftype', 'date'].includes(key))) return false
  if (!Object.hasOwn(body, 'date')) return true
  const date = body.date
  return typeof date === 'string' && /^\d{4}-\d{2}-\d{2}$/.test(date) && Number.isFinite(Date.parse(date))
    && new Date(date).toISOString().slice(0, 10) === date
}

async function read(req) {
  let text = ''
  req.setEncoding('utf8')
  for await (const chunk of req) {
    text += chunk
    if (text.length > 2048) throw Error('Invalid body length')
  }
  const body = JSON.parse(text)
  if (!body || typeof body !== 'object' || Array.isArray(body)) throw Error('Object required')
  return body
}

function serve() {
  const current = Object.fromEntries(flows.map(type => [type, 'volume']))
  const counts = Object.fromEntries(flows.map(type => [type, 0]))
  const requests = []
  let rejected = 0
  const server = http.createServer(async (req, res) => {
    const reply = (status, value) => res.writeHead(status).end(JSON.stringify(value))
    res.setHeader('Content-Type', 'application/json; charset=utf-8')
    res.setHeader('Cache-Control', 'no-store')
    try {
      if (req.headers.origin || !['127.0.0.1:' + port, 'localhost:' + port].includes(req.headers.host)) {
        return reply(403, { ok: false })
      }
      if (req.url === '/__fixture/stats' && req.method === 'GET') {
        return reply(200, { counts, rejected, current, requests, limit, baseline, totals })
      }
      if (req.method !== 'POST') return reply(405, { ok: false })
      if (!/^application\/json\b/i.test(req.headers['content-type'] || '')) return reply(415, { ok: false })
      const input = await read(req)
      if (req.url === '/__fixture/stop' && !Object.keys(input).length) {
        res.once('finish', stop)
        return reply(200, { ok: true })
      }
      const { wftype, mode } = input
      if (req.url === '/__fixture/mode') {
        if (!modes.includes(mode) || (wftype !== undefined && !flows.includes(wftype))
            || Object.keys(input).some(k => !['wftype', 'mode'].includes(k))) return reply(400, { ok: false })
        for (const type of wftype ? [wftype] : flows) current[type] = mode
        return reply(200, { ok: true, current })
      }
      if (req.url !== '/TuShu/getWorkflowInfo') return reply(404, { ok: false })
      if (!validate(input)) {
        rejected++
        return reply(400, { ok: false })
      }
      const selected = current[wftype]
      const result = payload(wftype, selected)
      const entry = {
        count: ++counts[wftype], wftype, mode: selected, dateProvided: Object.hasOwn(input, 'date'),
        rowCount: result.rowCount, bytes: result.size, status: result.status, outcome: 'pending'
      }
      requests.push(entry)
      res.once('close', () => { entry.outcome = res.writableFinished ? 'sent' : 'aborted' })
      if (selected === 'timeout') {
        // No timers survive a cancelled request. The backend permits timeouts of up to 600 s.
        const timer = setTimeout(() => res.destroy(), 610000)
        res.once('close', () => clearTimeout(timer))
        return
      }
      res.writeHead(result.status, { 'Content-Length': result.size })
      await pipeline(Readable.from(chunks(result)), res)
    } catch {
      if (!res.headersSent && !res.destroyed) reply(400, { ok: false })
    }
  })
  function stop() {
    if (!server.listening) return
    server.close()
    server.closeAllConnections()
  }
  process.once('SIGINT', stop)
  process.once('SIGTERM', stop)
  server.listen(port, '127.0.0.1', () => console.log(JSON.stringify({ port, limit, modes, totals })))
}

function selfTest() {
  for (const type of flows) {
    assert.ok(validate({ wftype: type }) && validate({ wftype: type, date: '2026-12-01' }))
    for (const date of [null, '', '2026-02-29', 0]) assert.ok(!validate({ wftype: type, date }))
    const sample = mode => payload(type, mode)
    assert.deepEqual(sample('volume'), sample('repeat'))
    assert.deepEqual(JSON.parse(sample('empty').body).data, [])
    const long = JSON.parse(sample('long').body).data[0][samples[type].body]
    assert.ok(Buffer.byteLength(long) > 65535 && long.endsWith('正文终点  '))
    for (const [mode, delta] of [['below', -1], ['limit', 0], ['oversize', 1]]) {
      const result = sample(mode)
      assert.equal(JSON.parse(result.body).data.length, 1)
      let bytes = 0
      for (const chunk of chunks(result)) bytes += chunk.length
      assert.equal(bytes, limit + delta)
    }
    assert.equal(sample('http').status, 503)
    assert.equal(JSON.parse(sample('code').body).code, '-1')
    assert.equal(JSON.parse(sample('invalid').body).code, 0)
    assert.ok(!Array.isArray(JSON.parse(sample('bad-data').body).data))
    assert.equal(sample('duplicate').body.toString().match(/"danh":/g).length, 2)
    for (const mode of ['truncated', 'trailing']) assert.throws(() => JSON.parse(sample(mode).body), SyntaxError)
  }
  assert.ok(!validate({ wftype: 'BUD04' }))
  console.log(JSON.stringify({ baseline, totals, limit, modes, selfTest: 'ok' }))
}

if (process.argv[2] === '--serve') serve()
else if (process.argv[2] === '--self-test') selfTest()
else throw Error('Use --self-test or --serve')
