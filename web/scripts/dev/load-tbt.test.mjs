import test from 'node:test'
import assert from 'node:assert/strict'
import { execFile, spawnSync } from 'node:child_process'
import { existsSync, mkdtempSync, readFileSync, rmSync, symlinkSync } from 'node:fs'
import { createServer } from 'node:http'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { fileURLToPath, pathToFileURL } from 'node:url'
import { promisify } from 'node:util'
import { launchWithRetry, decideExit, measure, pageProblem, BrowserStartError } from './load-tbt.mjs'

const SCRIPT = fileURLToPath(new URL('./load-tbt.mjs', import.meta.url))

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

test('첫 번째에 바로 뜨면 spawn은 한 번이고 끄지 않고 다시 띄움 로그도 없다', async () => {
  const { deps, spawned } = fakes({ 9401: [PAGE] })
  const logs = []
  const r = await launchWithRetry(9401, deps, (m) => logs.push(m))
  assert.equal(r.page, PAGE)
  assert.equal(spawned.length, 1)
  assert.equal(spawned[0].killed, 0)
  assert.deepEqual(logs, [])
})

// 실행부 가드가 거짓이면 아무것도 재지 않고 0으로 끝난다. 직접 실행에서 main()이 도는 양성 신호를 박는다.
test('인자 없이 직접 실행하면 main()이 돌아 종료 코드 2와 안내 문구', () => {
  const r = spawnSync(process.execPath, [SCRIPT], { encoding: 'utf8' })
  assert.equal(r.status, 2)
  assert.match(r.stderr, /주소를 하나 이상 주세요/)
})

test('심볼릭 링크 경로로 직접 실행해도 main()이 돈다', (t) => {
  const dir = mkdtempSync(join(tmpdir(), 'load-tbt-'))
  t.after(() => rmSync(dir, { recursive: true, force: true }))
  const link = join(dir, 'load-tbt.mjs')
  try { symlinkSync(SCRIPT, link) } catch (e) { t.skip(`심볼릭 링크를 못 만듦: ${e.code}`); return }
  const r = spawnSync(process.execPath, [link], { encoding: 'utf8' })
  assert.equal(r.status, 2)
  assert.match(r.stderr, /주소를 하나 이상 주세요/)
})

test('종료 판정: 브라우저 실패 3, 기준 초과 1, 통과 0, 그 밖의 예외는 그대로 던진다', () => {
  const start = decideExit({ error: new BrowserStartError([9401, 10401]) })
  assert.equal(start.code, 3)
  assert.match(start.message, /브라우저가 안 떴다\(포트 9401, 10401에서 15초씩\)\. 속도 측정 아님/)
  assert.equal(decideExit({ fails: ['a: TBT'] }).code, 1)
  assert.equal(decideExit({ fails: [] }).code, 0)
  assert.throws(() => decideExit({ error: new Error('ws') }), /ws/)
})

// #330(2026-11-04): 서버와 브라우저가 화면을 다르게 그려 React가 통째로 다시 그렸다. 예외로 던지지 않고
// telemetry.js의 onRecoverableError가 console.error(Error)로만 남겨, 이 검사가 21번 모두 통과했다.
const consoleCall = (type, ...args) => ({ method: 'Runtime.consoleAPICalled', params: { type, args } })
const errorArg = { type: 'object', subtype: 'error', description: 'Error: Minified React error #418\n    at x.js:1' }

test('콘솔에 적힌 오류 객체는 문제로 세고 첫 줄을 남긴다', () => {
  assert.equal(pageProblem(consoleCall('error', errorArg)), '콘솔 Error: Minified React error #418')
  assert.equal(pageProblem(consoleCall('error', { type: 'string', value: '앞말' }, errorArg)), '콘솔 Error: Minified React error #418')
})

test('던져진 예외는 지금처럼 문제로 센다', () => {
  const m = { method: 'Runtime.exceptionThrown', params: { exceptionDetails: { text: 'Uncaught', exception: { description: 'TypeError: x\n at y' } } } }
  assert.equal(pageProblem(m), '예외 TypeError: x')
  assert.equal(pageProblem({ method: 'Runtime.exceptionThrown', params: { exceptionDetails: { text: 'Uncaught' } } }), '예외 Uncaught')
})

test('글자만 적은 console.error, 경고, 다른 신호는 세지 않는다', () => {
  assert.equal(pageProblem(consoleCall('error', { type: 'string', value: 'Error: 글자' })), null)
  assert.equal(pageProblem(consoleCall('warning', errorArg)), null)
  assert.equal(pageProblem({ method: 'Page.loadEventFired', params: {} }), null)
  assert.equal(pageProblem({ id: 1, result: {} }), null)
})

// 브라우저 흉내: 명령에 답하고, 페이지를 열면 events를 흘린다. timezone은 브라우저가 실제로 쓰는 시간대다.
function pageWith({ events = [], timezone }) {
  const sent = []
  const { deps } = fakes({ 9401: [PAGE] })
  deps.WebSocket = class {
    constructor() { queueMicrotask(() => this.onopen()) }
    close() {}
    send(text) {
      const m = JSON.parse(text); sent.push(m)
      const zone = timezone ?? sent.find(s => s.method === 'Emulation.setTimezoneOverride')?.params.timezoneId ?? 'UTC'
      const result = m.method === 'Runtime.evaluate' ? { result: { value: JSON.stringify({ tbt: 1, cls: 0, lcp: 2, timezone: zone }) } } : {}
      queueMicrotask(() => {
        this.onmessage({ data: JSON.stringify({ id: m.id, result }) })
        if (m.method === 'Page.navigate') events.forEach(e => this.onmessage({ data: JSON.stringify(e) }))
      })
    }
  }
  return { deps, sent }
}

test('페이지를 열기 전에 시간대를 서울로 맞춘다', async () => {
  const { deps, sent } = pageWith({})
  const r = await measure('https://x', 9401, { wait: 0, cpu: 1 }, deps)
  const order = sent.map(s => s.method)
  assert.ok(order.indexOf('Emulation.setTimezoneOverride') >= 0)
  assert.ok(order.indexOf('Emulation.setTimezoneOverride') < order.indexOf('Page.navigate'))
  assert.deepEqual(r.problems, [])
})

test('시간대가 서울로 안 바뀌었으면 통과시키지 않고 던진다', async () => {
  const { deps } = pageWith({ timezone: 'UTC' })
  await assert.rejects(measure('https://x', 9401, { wait: 0, cpu: 1 }, deps), /시간대.*UTC/)
})

test('콘솔 오류와 예외가 회차 결과에 함께 담긴다', async () => {
  const { deps } = pageWith({ events: [consoleCall('error', errorArg), consoleCall('log', { type: 'string', value: 'a' })] })
  const r = await measure('https://x', 9401, { wait: 0, cpu: 1 }, deps)
  assert.deepEqual(r.problems, ['콘솔 Error: Minified React error #418'])
})

// ---- 실제 브라우저로 2026-11-04 오류 되살리기 ----
// 운영 카드(OfferChip)를 UTC에서 그려 내려보내고 브라우저가 이어받게 한다. /broken은 오픈 시각 판정만 그날 코드로 되돌린다.
const SRC = fileURLToPath(new URL('../../src/', import.meta.url))
const CHROME = [process.env.EDGE_PATH, '/usr/bin/google-chrome'].find(p => p && existsSync(p))
const NOON_IN_SEOUL = Date.UTC(2026, 10, 4, 3) // 서버(UTC)는 새벽 3시로 읽는다
const OFFER = { platform: 'baemin', amount: 7000, minOrderAmount: 18000, status: 'confirmed', firstCome: true, badge: '오전 11시 오픈' }
const FIXED_LINES = /const kst = new Date\(now\.getTime\(\) \+ 9 \* 3600_000\)\n\s*return kst\.getUTCHours\(\) \* 60 \+ kst\.getUTCMinutes\(\)/

async function chipPage(broken, dir) {
  const { build } = await import('esbuild')
  const revive = { name: 'revive-2026-11-04', setup(b) {
    b.onLoad({ filter: /[\\/]pageNow\.js$/ }, ({ path }) => {
      const source = readFileSync(path, 'utf8')
      assert.match(source, FIXED_LINES, 'pageNow.js의 오픈 시각 판정이 바뀌었다. 되돌리는 자리를 고친다')
      return { contents: source.replace(FIXED_LINES, 'return now.getHours() * 60 + now.getMinutes()'), loader: 'js' }
    })
  } }
  const bundle = (contents, platform, outfile) => build({
    stdin: { contents, resolveDir: SRC, loader: 'jsx' }, outfile, bundle: true, format: 'esm', platform, jsx: 'automatic', logLevel: 'silent',
    define: { 'process.env.NODE_ENV': '"production"' }, loader: { '.css': 'empty', '.svg': 'dataurl', '.png': 'dataurl', '.webp': 'dataurl' },
    ...(platform === 'node' ? { banner: { js: "import { createRequire } from 'node:module'; const require = createRequire(import.meta.url);" } } : {}),
    plugins: broken ? [revive] : [],
  })
  const name = broken ? 'broken' : 'fixed'
  const chip = `import OfferChip from './OfferChip.jsx'; const chip = <OfferChip offer={${JSON.stringify(OFFER)}} brandName="BBQ" position={1} />;`
  await bundle(`${chip} import { renderToString } from 'react-dom/server'; export const html = () => renderToString(chip)`, 'node', join(dir, `${name}-server.mjs`))
  await bundle(`${chip} import { hydrateRoot } from 'react-dom/client'; hydrateRoot(document.getElementById('root'), chip, { onRecoverableError: (e) => console.error(e) })`,
    'browser', join(dir, `${name}.js`))
  const { html } = await import(pathToFileURL(join(dir, `${name}-server.mjs`)).href)
  return `<!doctype html><meta charset="utf-8"><div id="root">${html()}</div><script>window.__SSR__={renderedAt:${NOON_IN_SEOUL}}</script><script type="module" src="/${name}.js"></script>`
}

test('실제 브라우저: 11월 4일 코드를 되살리면 실패하고, 지금 코드는 통과한다', async (t) => {
  // CI에서 브라우저가 없어 조용히 건너뛰면 초록이 아무것도 말해 주지 않는다
  if (!CHROME && !process.env.CI) { t.skip('크롬이 없다(EDGE_PATH)'); return }
  assert.ok(CHROME, 'CI 러너에 크롬이 없다')
  assert.match(readFileSync(join(SRC, 'telemetry.js'), 'utf8'), /export function onRecoverableError\(error, info\) \{\n\s*console\.error\(error\)/)
  const dir = mkdtempSync(join(tmpdir(), 'load-tbt-page-'))
  const zone = process.env.TZ
  process.env.TZ = 'UTC'
  t.mock.timers.enable({ apis: ['Date'], now: NOON_IN_SEOUL })
  const pages = { '/broken': await chipPage(true, dir), '/fixed': await chipPage(false, dir) }
  t.mock.timers.reset()
  if (zone === undefined) delete process.env.TZ; else process.env.TZ = zone
  const server = createServer((req, res) => {
    const page = pages[req.url]
    if (page) res.setHeader('content-type', 'text/html').end(page)
    else if (/^\/(broken|fixed)\.js$/.test(req.url)) res.setHeader('content-type', 'text/javascript').end(readFileSync(join(dir, req.url)))
    else res.writeHead(204).end()
  })
  await new Promise(r => server.listen(0, '127.0.0.1', r))
  t.after(() => { server.close(); server.closeAllConnections(); rmSync(dir, { recursive: true, force: true }) })
  const base = `http://127.0.0.1:${server.address().port}`
  const run = await promisify(execFile)(process.execPath, ['--experimental-websocket', SCRIPT, `${base}/broken`, `${base}/fixed`,
    '--runs', '1', '--cpu', '1', '--wait', '3000', '--max-tbt', '60000'], { env: { ...process.env, EDGE_PATH: CHROME } })
    .then(() => ({ code: 0 }), (e) => e)
  t.diagnostic(run.stdout ?? '')
  assert.equal(run.code, 1, `${run.stdout}${run.stderr}`)
  assert.match(run.stdout, /\/broken: 페이지 오류 \d+ \(콘솔 Error: Minified React error #4\d\d/)
  assert.doesNotMatch(run.stdout, /\/fixed: 페이지 오류/)
})
