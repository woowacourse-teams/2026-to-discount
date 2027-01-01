// 버전 폴더 하나를 Vercel과 같은 캐시 헤더, brotli, HTTP/2로 내보낸다. 홈은 그 버전의 api/ssr.js가 그리고, CDN처럼 그린 것을 들고 있는다.
import http2 from 'node:http2'; import fs from 'node:fs'; import path from 'node:path'; import zlib from 'node:zlib'; import crypto from 'node:crypto'; import { pathToFileURL } from 'node:url'
const H = path.dirname(new URL(import.meta.url).pathname); const tls = { key: fs.readFileSync(H + '/k.pem'), cert: fs.readFileSync(H + '/c.pem') }
const br = (b) => zlib.brotliCompressSync(b, { params: { [zlib.constants.BROTLI_PARAM_QUALITY]: 5 } })
const api = http2.createSecureServer({ ...tls, allowHTTP1: true }, (q, r) => {
  const p = q.url.split('?')[0]; const h = { 'access-control-allow-origin': q.headers.origin ?? '*', 'access-control-allow-headers': '*', 'content-type': 'application/json' }
  if (q.method === 'OPTIONS') { r.writeHead(204, h); return r.end() }
  const f = { '/api/brands': 'brands.json', '/api/banners': 'banners.json' }[p]
  if (!f) { r.writeHead(p.startsWith('/api/events') ? 204 : 404, h); return r.end() }
  r.writeHead(200, { ...h, 'content-encoding': 'br' }); r.end(br(fs.readFileSync(`${H}/${f}`)))
}); api.listen(4801)
const T = { js: 'text/javascript', css: 'text/css', png: 'image/png', webp: 'image/webp', svg: 'image/svg+xml', webmanifest: 'application/manifest+json', json: 'application/json', txt: 'text/plain' }
const cc = (p) => p.startsWith('/logos/') || p.startsWith('/assets/') ? 'public, max-age=31536000, immutable' : p.startsWith('/platform-icons/') ? 'public, max-age=2592000, immutable' : p.startsWith('/fonts/') ? 'public, max-age=2592000' : 'public, max-age=0, must-revalidate'
// 인자: <폴더A>,<폴더B>:<포트>. A는 로고 하나가 없던 때, B는 그 로고를 더해 다시 배포한 뒤다. /__to?b 로 바꾼다.
for (const arg of process.argv.slice(2)) {
  const [dirs, port] = arg.split(':'); const sides = []; let now = 0
  for (const dir of dirs.split(',')) {
  const memo = new Map()
  const { default: ssr } = await import(pathToFileURL(`${dir}/api/ssr.js`))
  let html = null; const rh = {}
  await ssr({}, { setHeader: (k, v) => { rh[k] = v }, status() { return this }, send: (b) => { html = b } })
  if (rh['x-ssr'] !== '1') throw new Error('SSR 실패 ' + dir)
  const hb = br(Buffer.from(html)); console.log(dir, 'HTML', Buffer.byteLength(html), 'br', hb.length)
  sides.push((q, r) => {
    const p = decodeURIComponent(q.url.split('?')[0])
    if (p === '/') { r.writeHead(200, { 'content-type': 'text/html; charset=utf-8', 'cache-control': 'public, max-age=0, must-revalidate', 'content-encoding': 'br' }); return r.end(hb) }
    const f = path.join(dir, 'dist', p); if (!f.startsWith(path.join(dir, 'dist')) || !fs.existsSync(f) || fs.statSync(f).isDirectory()) { r.writeHead(404); return r.end() }
    if (!memo.has(p)) { const e = p.split('.').pop(); const b = fs.readFileSync(f); const z = ['js', 'css', 'svg', 'txt', 'json', 'webmanifest'].includes(e); memo.set(p, [{ 'content-type': T[e] ?? 'application/octet-stream', 'cache-control': cc(p), etag: '"' + crypto.createHash('md5').update(b).digest('hex') + '"', ...(z ? { 'content-encoding': 'br' } : {}) }, z ? br(b) : b]) }
    const [h, b] = memo.get(p); if (q.headers['if-none-match'] === h.etag) { r.writeHead(304, h); return r.end() }
    r.writeHead(200, { ...h, 'content-length': b.length }); r.end(b)
  })
  }
  http2.createSecureServer({ ...tls, allowHTTP1: true }, (q, r) => {
    if (q.url.startsWith('/__to')) { now = q.url.endsWith('b') ? 1 : 0; r.writeHead(200); return r.end() }
    sides[now](q, r)
  }).listen(Number(port))
}
console.log('ready')
