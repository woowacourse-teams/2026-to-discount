// 네 버전을 회차마다 번갈아 연다. 360x780, 배율 3, CPU 4배 감속, 새 프로필의 첫 방문 -> 같은 프로필의 다시 방문. 외부 주소(글꼴 CDN 등)는 모두 막는다.
import { createRequire } from 'node:module'; import fs from 'node:fs'; import os from 'node:os'; import path from 'node:path'
const { chromium } = createRequire(import.meta.url)('playwright-core')
const [, , net, runs, out, vs = '0,1,2,3', mode = 'plain'] = process.argv
const NET = { fast4g: { latency: 165, downloadThroughput: 9e6 * .9 / 8, uploadThroughput: 1.5e6 * .9 / 8 }, slow4g: { latency: 562.5, downloadThroughput: 1.6e6 * .9 / 8, uploadThroughput: 750e3 * .9 / 8 } }[net]
const INIT = `window.__lt=[];window.__cls=0;window.__lcp=0;window.__lcpEl='';
new PerformanceObserver(l=>l.getEntries().forEach(e=>__lt.push([e.startTime,e.duration]))).observe({type:'longtask',buffered:true});
new PerformanceObserver(l=>l.getEntries().forEach(e=>{if(!e.hadRecentInput)__cls+=e.value})).observe({type:'layout-shift',buffered:true});
new PerformanceObserver(l=>l.getEntries().forEach(e=>{__lcp=e.startTime;__lcpEl=e.element?.className||e.element?.tagName})).observe({type:'largest-contentful-paint',buffered:true});
window.__logoT=0;window.__logoN=0;window.__appT=0;window.__banT=0;
const __chk=()=>{if(!__appT&&document.documentElement.dataset.home)__appT=performance.now();if(!__banT&&document.querySelector('.banner .brand-logo img')?.naturalWidth>1)__banT=performance.now();const v=[...document.querySelectorAll('.brand-logo img')].filter(i=>{const r=i.getBoundingClientRect();return r.width>0&&r.bottom>0&&r.top<innerHeight&&r.right>0&&r.left<innerWidth});
 if(v.length>3&&v.every(i=>i.complete&&i.naturalWidth>1)){if(!__logoT||v.length!==__logoN){__logoT=performance.now();__logoN=v.length}}else if(v.length)__logoT=0;
 if(performance.now()<30000)requestAnimationFrame(__chk)};requestAnimationFrame(__chk);`
async function visit(ctx, port, scroll) {
  const p = await ctx.newPage(); const c = await ctx.newCDPSession(p)
  await c.send('Network.enable'); await c.send('Emulation.setCPUThrottlingRate', { rate: 4 }); await c.send('Network.emulateNetworkConditions', { offline: false, ...NET })
  const req = new Map(); let html = 0, js = 0, logo = 0, logoN = 0, bytes = 0, n = 0
  c.on('Network.requestWillBeSent', (e) => req.set(e.requestId, { url: e.request.url }))
  c.on('Network.requestServedFromCache', (e) => { const r = req.get(e.requestId); if (r) r.cached = true })
  c.on('Network.responseReceived', (e) => { const r = req.get(e.requestId); if (r && (e.response.fromDiskCache || e.response.fromPrefetchCache)) r.cached = true })
  c.on('Network.loadingFinished', (e) => { const r = req.get(e.requestId); if (!r || r.cached || !r.url.startsWith(`https://localhost:${port}/`)) return
    n++; bytes += e.encodedDataLength; const u = new URL(r.url).pathname
    if (u === '/') html += e.encodedDataLength; else if (u.startsWith('/logos/') || u.includes('logo-data')) { logo += e.encodedDataLength; logoN++ } else if (u.endsWith('.js')) js += e.encodedDataLength })
  let errs = 0; p.on('pageerror', () => errs++); p.on('console', (m) => { if (m.type() === 'error' && /Hydrat|#4\d\d|Minified React/.test(m.text())) errs++ })
  await p.addInitScript(INIT)
  await p.goto(`https://localhost:${port}/?dev=1`, { waitUntil: 'load', timeout: 60000 })
  await p.waitForTimeout(net === 'slow4g' ? 9000 : 4500)
  const m = await p.evaluate(() => { const f = performance.getEntriesByName('first-contentful-paint')[0]?.startTime; return { fcp: Math.round(f), lcp: Math.round(__lcp), lcpEl: String(__lcpEl).slice(0, 40), cls: +__cls.toFixed(3), tbt: Math.round(__lt.reduce((s, [, d]) => s + Math.max(0, d - 50), 0)), logoT: Math.round(__logoT), logoVis: __logoN, appT: Math.round(__appT), banT: Math.round(__banT) } })
  const r = { ...m, n, bytes, html, js, logo, logoN, errs }
  if (scroll) { await c.send('Emulation.setCPUThrottlingRate', { rate: 1 }); for (let i = 0; i < 14; i++) { await p.evaluate(() => scrollTo(0, document.documentElement.scrollHeight)); await p.waitForTimeout(350) } Object.assign(r, { endN: n, endBytes: bytes, endLogoN: logoN, endLogo: logo, cards: await p.evaluate(() => document.querySelectorAll('article').length) }) }
  if (mode === 'scroll' && !fs.existsSync(`shot-${port}.png`)) { await p.evaluate(() => scrollTo(0, 0)); await p.waitForTimeout(400); await p.screenshot({ path: `shot-${port}.png` }) }
  await p.close(); return r
}
const rows = []
// 회차마다 시작하는 버전을 돌려 순서 효과를 나눈다.
const order = (a, i) => [...a.slice(i % a.length), ...a.slice(0, i % a.length)]
for (let i = 0; i < Number(runs); i++) for (const v of order(vs.split(','), i)) {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'b-'))
  const ctx = await chromium.launchPersistentContext(dir, { headless: true, channel: 'chrome', args: ['--no-sandbox', '--ignore-certificate-errors-spki-list=' + process.env.SPKI, '--host-resolver-rules=MAP * ~NOTFOUND, EXCLUDE localhost', '--no-proxy-server'], viewport: { width: 360, height: 780 }, deviceScaleFactor: 3, isMobile: true, hasTouch: true, userAgent: 'Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36 HeadlessChrome' })
  const port = 4810 + Number(v)
  const to = async (x) => { await fetch(`https://localhost:${port}/__to?${x}`) }
  await to('a')
  rows.push({ v, i, kind: 'first', ...await visit(ctx, port, mode === 'scroll') }); rows.push({ v, i, kind: 'again', ...await visit(ctx, port, false) })
  await to('b'); rows.push({ v, i, kind: 'added', ...await visit(ctx, port, false) })
  await ctx.close(); fs.rmSync(dir, { recursive: true, force: true })
}
fs.writeFileSync(out, JSON.stringify(rows)); console.log('ROWS ' + JSON.stringify(rows))
const med = (a) => { const s = a.filter((x) => x != null).sort((x, y) => x - y); return s.length % 2 ? s[(s.length - 1) / 2] : (s[s.length / 2 - 1] + s[s.length / 2]) / 2 }
for (const kind of ['first', 'again', 'added']) for (const v of vs.split(',')) { const r = rows.filter((x) => x.v === v && x.kind === kind); console.log(kind, 'v' + v, Object.fromEntries(['n', 'logoN', 'bytes', 'logo', 'html', 'js', 'fcp', 'lcp', 'logoT', 'logoVis', 'appT', 'banT', 'tbt', 'cls', 'errs', 'endN', 'endLogoN', 'endLogo', 'endBytes', 'cards'].map((k) => [k, med(r.map((x) => x[k] ?? 0))])), r[0].lcpEl) }
