import test from 'node:test'
import assert from 'node:assert/strict'
import { launchPage, launchWithRetry, decideExit, BrowserStartError } from './load-tbt.mjs'

const refused = () => Object.assign(new TypeError('fetch failed'), { cause: { code: 'ECONNREFUSED' } })
const PAGE = { type: 'page', webSocketDebuggerUrl: 'ws://x' }
const res = (body) => ({ ok: true, json: async () => body })

// openPorts: 포트 -> /json 응답(탭 목록). 목록에 없는 포트는 늘 ECONNREFUSED.
function fakes(openPorts) {
  const spawned = []; const calls = []
  const deps = {
    edge: 'edge', env: {},
    spawn: (_cmd, args) => { const p = { args, killed: 0, kill() { this.killed++ } }; spawned.push(p); return p },
    sleep: async () => {},
    fetch: async (url, init) => {
      calls.push(`${init?.method || 'GET'} ${url}`)
      const m = url.match(/:(\d+)\/(.*)$/); const port = Number(m[1]); const path = m[2]
      if (!(port in openPorts)) throw refused()
      if (path === 'json/version') return res({})
      if (path === 'json') return res(openPorts[port])
      if (path.startsWith('json/new')) return res(PAGE)
      throw new Error(`예상 밖 요청 ${url}`)
    },
  }
  return { deps, spawned, calls }
}

test('첫 포트가 안 열리면 첫 프로세스를 끄고 다른 포트로 다시 띄워 page를 얻는다', async () => {
  const { deps, spawned } = fakes({ 10401: [PAGE] })
  const logs = []
  const r = await launchWithRetry(9401, deps, (m) => logs.push(m))
  assert.equal(r.page, PAGE)
  assert.equal(spawned.length, 2)
  assert.equal(spawned[0].killed, 1)
  assert.equal(spawned[1].killed, 0)
  assert.ok(spawned[1].args.includes('--remote-debugging-port=10401'))
  assert.deepEqual(logs, ['브라우저 다시 띄움(포트 10401)'])
})

test('두 포트 모두 안 열리면 BrowserStartError, 두 프로세스 모두 끈다', async () => {
  const { deps, spawned } = fakes({})
  await assert.rejects(launchWithRetry(9401, deps, () => {}), (e) => e instanceof BrowserStartError && e.ports.join() === '9401,10401')
  assert.equal(spawned.length, 2)
  assert.deepEqual(spawned.map(p => p.killed), [1, 1])
})

test('포트는 열렸고 page 탭이 없으면 재시도 없이 /json/new로 연다', async () => {
  const { deps, spawned, calls } = fakes({ 9401: [] })
  const r = await launchWithRetry(9401, deps, () => {})
  assert.equal(r.page, PAGE)
  assert.equal(spawned.length, 1)
  assert.ok(calls.some(c => c.startsWith('PUT') && c.includes('/json/new')))
})

test('첫 번째에 바로 뜨면 spawn은 한 번이고 끄지 않는다', async () => {
  const { deps, spawned } = fakes({ 9401: [PAGE] })
  const r = await launchPage(9401, deps)
  assert.equal(r.page, PAGE)
  assert.equal(spawned.length, 1)
  assert.equal(spawned[0].killed, 0)
})

test('종료 판정: 브라우저 실패 3, 기준 초과 1, 통과 0, 그 밖의 예외는 그대로 던진다', () => {
  const start = decideExit({ error: new BrowserStartError([9401, 10401]) })
  assert.equal(start.code, 3)
  assert.match(start.message, /브라우저가 안 떴다\(포트 9401, 10401에서 15초씩\)\. 속도 측정 아님/)
  assert.equal(decideExit({ fails: ['a: TBT'] }).code, 1)
  assert.equal(decideExit({ fails: [] }).code, 0)
  assert.throws(() => decideExit({ error: new Error('ws') }), /ws/)
})
