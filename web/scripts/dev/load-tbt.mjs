// 저사양 폰 흉내 부하 측정: CPU를 N배 느리게 하고 360px 새 방문으로 연 뒤, 정해진 시간 동안
// 긴 작업(TBT 근사), 레이아웃 이동(CLS), 최대 콘텐츠 표시(LCP), 오류 수를 잰다.
// 오류는 던져진 예외와 콘솔에 적힌 오류 객체(React가 화면을 다시 그리며 남기는 복구 오류)를 함께 센다.
// 시간대는 방문자와 같은 서울로 맞춘다. 러너와 서버가 둘 다 UTC면 한국에서만 나는 어긋남(#330)이 안 보인다.
// Lighthouse 시뮬레이션은 같은 주소도 TBT가 0.6~3.5초로 흔들려(2026-10-14) 실제 브라우저 관측으로 잰다.
//
//   node scripts/dev/load-tbt.mjs <주소> [주소 ...] [--runs 5] [--cpu 4] [--wait 9000]
//
// 주소를 여럿 주면 회차마다 번갈아 연다(같은 시간대 비교). 결과는 주소별 중앙값과 회차별 값.
// 보호된 Vercel 프리뷰는 환경변수 VERCEL_BYPASS_FILE(우회 값이 든 파일 경로)을 주면 헤더로 붙인다. 값은 출력하지 않는다.
// 분석이 개발 트래픽으로 거르도록 주소에 ?dev=1을 붙여 쓴다.
//
// 종료 코드: 0 통과, 1 속도 기준 초과나 페이지 오류, 2 인자 오류, 3 브라우저가 안 떴다(속도 측정 아님, #615).
import { spawn } from 'node:child_process'
import { readFileSync, realpathSync } from 'node:fs'
import { pathToFileURL } from 'node:url'

const EDGE = process.env.EDGE_PATH || 'C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe'
const sleep = (ms) => new Promise(r => setTimeout(r, ms))
const PORT_TRIES = 50
const PORT_WAIT_MS = 300
const RETRY_PORT_OFFSET = 1000
const TIMEZONE = 'Asia/Seoul'

// 띄운 브라우저가 디버그 포트를 끝내 열지 않았다. 속도 초과와 구별하려고 따로 둔다.
export class BrowserStartError extends Error {
  constructor(ports) {
    super(`브라우저가 안 떴다(포트 ${ports.join(', ')}에서 ${PORT_TRIES * PORT_WAIT_MS / 1000}초씩)`)
    this.name = 'BrowserStartError'
    this.ports = ports
  }
}

const realDeps = () => ({ spawn, fetch, sleep, edge: EDGE, env: process.env, WebSocket: globalThis.WebSocket })

// 브라우저를 띄워 page 탭을 얻는다. 포트가 15초 안에 안 열리면 프로세스를 끄고 { reason: 'port' }.
// 포트 열림의 양성 신호는 /json/version이 HTTP 응답을 한 번이라도 돌려준 것이다.
export async function launchPage(port, deps = realDeps()) {
  const { spawn: sp, fetch: ft, sleep: sl, edge, env } = deps
  const proc = sp(edge, ['--headless=new', '--disable-gpu', ...(env.CI ? ['--no-sandbox'] : []), `--user-data-dir=${env.TMP || '/tmp'}/load-tbt-${port}`,
    `--remote-debugging-port=${port}`, 'about:blank'], { stdio: 'ignore' })
  const base = `http://127.0.0.1:${port}`
  let open = false
  for (let i = 0; i < PORT_TRIES && !open; i++) {
    try { await ft(`${base}/json/version`); open = true } catch { /* 아직 안 떴다 */ }
    if (!open) await sl(PORT_WAIT_MS)
  }
  if (!open) { proc.kill(); return { reason: 'port', proc } }
  try {
    let targets = []
    for (let i = 0; i < PORT_TRIES && !targets.some(t => t.type === 'page'); i++) {
      try { targets = await (await ft(`${base}/json`)).json() } catch { /* 탭 목록을 아직 못 받음 */ }
      if (!targets.some(t => t.type === 'page')) await sl(PORT_WAIT_MS)
    }
    // CI 러너에서 about:blank 탭이 15초 안에 안 뜬 적이 있다(2026-11-19 run 44575352287). 없으면 새로 연다.
    let page = targets.find(t => t.type === 'page')
    if (!page) page = await (await ft(`${base}/json/new?about:blank`, { method: 'PUT' })).json()
    return { page, proc }
  } catch (e) { proc.kill(); throw e }
}

// 포트가 안 열렸을 때만 다른 포트로 한 번 다시 띄운다(#615: 실행 49952444428 등 4건이 ECONNREFUSED).
// 포트가 열린 뒤의 실패는 재시도하지 않는다. 페이지 문제를 가리면 안 된다.
export async function launchWithRetry(port, deps = realDeps(), log = (m) => console.error(m)) {
  const first = await launchPage(port, deps)
  if (!first.reason) return first
  const retryPort = port + RETRY_PORT_OFFSET
  log(`브라우저 다시 띄움(포트 ${retryPort})`)
  const second = await launchPage(retryPort, deps)
  if (!second.reason) return second
  throw new BrowserStartError([port, retryPort])
}

// 종료 코드와 마지막 문구를 정한다. 순수 함수.
export function decideExit({ error, fails = [] }) {
  if (error instanceof BrowserStartError) return { code: 3, message: `실패: ${error.message}. 속도 측정 아님` }
  if (error) throw error
  if (fails.length) return { code: 1, message: `\n실패:\n- ${fails.join('\n- ')}` }
  return { code: 0, message: null }
}

const firstLine = (text) => String(text).split('\n')[0].slice(0, 160)

// 개발자 도구 신호 하나가 페이지 오류면 한 줄 설명, 아니면 null. 문구가 아니라 모양으로 가른다:
// 오류 객체를 실은 console.error만 센다(telemetry.js의 onRecoverableError가 그렇게 남긴다).
export function pageProblem({ method, params }) {
  if (method === 'Runtime.exceptionThrown') {
    const { exception, text } = params.exceptionDetails
    return `예외 ${firstLine(exception?.description ?? text)}`
  }
  if (method !== 'Runtime.consoleAPICalled' || params.type !== 'error') return null
  const error = params.args.find((a) => a.subtype === 'error')
  return error ? `콘솔 ${firstLine(error.description)}` : null
}

export async function measure(url, port, { wait, cpu, bypass }, deps = realDeps()) {
  const { page, proc } = await launchWithRetry(port, deps)
  try {
    const ws = new deps.WebSocket(page.webSocketDebuggerUrl)
    await new Promise(r => { ws.onopen = r })
    let id = 0; const problems = []; const pending = new Map()
    ws.onmessage = (e) => {
      const m = JSON.parse(e.data)
      if (m.id && pending.has(m.id)) { pending.get(m.id)(m.result); pending.delete(m.id) }
      const problem = pageProblem(m)
      if (problem) problems.push(problem)
    }
    const send = (method, params = {}) => new Promise(r => { ws.send(JSON.stringify({ id: ++id, method, params })); pending.set(id, r) })
    await send('Runtime.enable'); await send('Network.enable'); await send('Page.enable')
    await send('Network.clearBrowserCookies'); await send('Network.setCacheDisabled', { cacheDisabled: true })
    if (bypass && url.includes('.vercel.app') && url.includes('-git-')) await send('Network.setExtraHTTPHeaders', { headers: { 'x-vercel-protection-bypass': bypass } })
    // HeadlessChrome이 들어 있어 GA4, Vercel Analytics로는 안 나간다(main.jsx quiet).
    await send('Network.setUserAgentOverride', { userAgent: 'Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36 HeadlessChrome' })
    await send('Emulation.setDeviceMetricsOverride', { width: 360, height: 780, deviceScaleFactor: 2, mobile: true })
    await send('Emulation.setTimezoneOverride', { timezoneId: TIMEZONE })
    await send('Emulation.setCPUThrottlingRate', { rate: cpu })
    await send('Page.addScriptToEvaluateOnNewDocument', { source: 'window.__lt=[];window.__cls=0;window.__lcp=0;'
      + "new PerformanceObserver(l=>l.getEntries().forEach(e=>__lt.push(e.duration))).observe({type:'longtask',buffered:true});"
      + "new PerformanceObserver(l=>l.getEntries().forEach(e=>{if(!e.hadRecentInput)__cls+=e.value})).observe({type:'layout-shift',buffered:true});"
      + "new PerformanceObserver(l=>l.getEntries().forEach(e=>{__lcp=e.startTime})).observe({type:'largest-contentful-paint',buffered:true})" })
    await send('Page.navigate', { url })
    await deps.sleep(wait)
    const r = await send('Runtime.evaluate', { returnByValue: true, expression: 'JSON.stringify({tbt:Math.round(__lt.reduce((s,d)=>s+Math.max(0,d-50),0)),'
      + "cls:+__cls.toFixed(3),lcp:Math.round(__lcp),timezone:Intl.DateTimeFormat().resolvedOptions().timeZone})" })
    ws.close()
    const { timezone, ...measured } = JSON.parse(r.result.value)
    // 명령이 거절돼도 답은 온다. 페이지가 실제로 쓴 시간대로 확인한다
    if (timezone !== TIMEZONE) throw new Error(`시간대가 ${TIMEZONE}이 아니라 ${timezone}이다. 화면 오류를 확인하지 못했다`)
    return { ...measured, problems }
  } finally { proc.kill() }
}

const median = (xs) => [...xs].sort((a, b) => a - b)[Math.floor(xs.length / 2)]

async function main() {
  const args = process.argv.slice(2)
  const opt = (name, def) => { const i = args.indexOf(name); return i < 0 ? def : Number(args.splice(i, 2)[1]) }
  const runs = opt('--runs', 5); const cpu = opt('--cpu', 4); const wait = opt('--wait', 9000)
  // 합격 기준(CI web-perf). 주면 넘는 주소가 있을 때 종료 코드 1. 오류는 하나라도 있으면 실패(하이드레이션 실패 #421 같은 것).
  const maxTbt = opt('--max-tbt', Infinity); const maxCls = opt('--max-cls', Infinity)
  const urls = args
  if (!urls.length) { console.error('주소를 하나 이상 주세요'); process.exit(2) }
  const bypass = process.env.VERCEL_BYPASS_FILE ? readFileSync(process.env.VERCEL_BYPASS_FILE, 'utf8').trim() : null
  const out = new Map(urls.map(u => [u, []]))
  let port = 9400
  try {
    for (let n = 0; n < runs; n++) for (const u of urls) { out.get(u).push(await measure(u, ++port, { wait, cpu, bypass })); await sleep(500) }
  } catch (error) {
    const { code, message } = decideExit({ error })
    console.log(message)
    process.exit(code)
  }
  for (const [u, rs] of out) {
    console.log(`${u}\n  TBT 중앙값 ${median(rs.map(r => r.tbt))}ms  CLS 최대 ${Math.max(...rs.map(r => r.cls))}  LCP 중앙값 ${median(rs.map(r => r.lcp))}ms  오류 ${rs.map(r => r.problems.length).join(',')}`)
    console.log(`  회차 TBT ${rs.map(r => r.tbt).join(',')}`)
  }
  const fails = [...out].flatMap(([u, rs]) => [
    ...(median(rs.map(r => r.tbt)) > maxTbt ? [`${u}: TBT 중앙값 ${median(rs.map(r => r.tbt))}ms > ${maxTbt}ms`] : []),
    ...(Math.max(...rs.map(r => r.cls)) > maxCls ? [`${u}: CLS ${Math.max(...rs.map(r => r.cls))} > ${maxCls}`] : []),
    ...(rs.some(r => r.problems.length) && (maxTbt !== Infinity || maxCls !== Infinity) ? [`${u}: 페이지 오류 ${rs.map(r => r.problems.length).join(',')} (${[...new Set(rs.flatMap(r => r.problems))].join(' / ')})`] : []),
  ])
  const { code, message } = decideExit({ fails })
  if (message) console.log(message)
  if (code) process.exit(code)
}

// Node는 메인 모듈의 import.meta.url을 realpath로 만들고 argv[1]은 그대로 둔다. 심볼릭 링크 경로에서도 같게 견주려고 realpath로 맞춘다.
// 이 가드가 거짓이면 아무것도 재지 않고 0으로 끝난다. 직접 실행 시험(load-tbt.test.mjs)이 막는다.
if (process.argv[1] && import.meta.url === pathToFileURL(realpathSync(process.argv[1])).href) await main()
