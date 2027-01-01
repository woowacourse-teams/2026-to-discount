// 지금 판(v0)과 올릴 구현(v4)의 360px 첫 화면을 느린 4G에서 1.5초 뒤와 다 받은 뒤에 찍어 로그로 낸다.
import { createRequire } from 'node:module'
const { chromium } = createRequire(import.meta.url)('playwright-core')
const b = await chromium.launch({ channel: 'chrome', args: ['--no-sandbox', '--ignore-certificate-errors-spki-list=' + process.env.SPKI, '--host-resolver-rules=MAP * ~NOTFOUND, EXCLUDE localhost', '--no-proxy-server'] })
const out = (name, buf) => { const s = buf.toString('base64'); for (let i = 0; i * 4000 < s.length; i++) console.log(`SHOT ${name} ${i} ${s.slice(i * 4000, i * 4000 + 4000)}`) }
for (const v of [0, 4]) {
  const ctx = await b.newContext({ viewport: { width: 360, height: 780 }, deviceScaleFactor: 2, isMobile: true, hasTouch: true, userAgent: 'Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36 HeadlessChrome' })
  const p = await ctx.newPage(); const c = await ctx.newCDPSession(p); await c.send('Network.enable')
  await c.send('Network.emulateNetworkConditions', { offline: false, latency: 562.5, downloadThroughput: 1.6e6 * .9 / 8, uploadThroughput: 750e3 * .9 / 8 })
  const msgs = []; p.on('console', (m) => { if (['error', 'warning'].includes(m.type())) msgs.push(m.text().slice(0, 200)) }); p.on('pageerror', (e) => msgs.push('PAGEERROR ' + e.message))
  const shot = (o = {}) => p.screenshot({ type: 'jpeg', quality: 45, ...o })
  await p.goto(`https://localhost:481${v}/?dev=1`, { waitUntil: 'commit' }); await p.waitForTimeout(3000); out(`v${v}-early`, await shot())
  await p.evaluate(() => scrollTo(0, 900)); await p.waitForTimeout(700); out(`v${v}-scroll-early`, await shot())
  await p.waitForTimeout(9000); out(`v${v}-scroll-late`, await shot()); await p.evaluate(() => scrollTo(0, 0)); await p.waitForTimeout(400); out(`v${v}-late`, await shot())
  console.log('MSGS', v, JSON.stringify(msgs)); await ctx.close()
}
await b.close()
