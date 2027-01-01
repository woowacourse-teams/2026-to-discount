// API가 답하지 않을 때 홈 함수(api/ssr.js)가 CDN에 무엇을 말하는지 본다. 빌드 산출물(dist-server) 자리에는 대역을 끼운다.
import test from 'node:test'
import assert from 'node:assert/strict'
import path from 'node:path'
import { fileURLToPath, pathToFileURL } from 'node:url'
import { build } from 'esbuild'

const web = path.join(path.dirname(fileURLToPath(import.meta.url)), '..')
const out = path.join(web, 'node_modules', '.cache', 'ssr-fallback-test', 'ssr.mjs')
const standIn = {
  'entry-server.js': `export const loadData = () => globalThis.__loadData()
    export const render = async (data) => '<b>' + data.brands[0] + '</b>'`,
  'logo-data.js': 'export default {}',
  'template.js': 'export default \'<html lang="ko"><body><div id="root">빈 틀</div></body></html>\'',
}
await build({
  entryPoints: [path.join(web, 'api', 'ssr.js')], outfile: out, bundle: true, format: 'esm', platform: 'node', logLevel: 'silent',
  plugins: [{ name: 'stand-in', setup(b) {
    b.onResolve({ filter: /dist-server/ }, (a) => ({ path: path.basename(a.path), namespace: 'stand-in' }))
    b.onLoad({ filter: /.*/, namespace: 'stand-in' }, (a) => ({ contents: standIn[a.path] }))
  } }],
})
const { default: handler } = await import(pathToFileURL(out).href)

async function home(loadData) {
  globalThis.__loadData = loadData
  const seen = { headers: {} }
  const res = {
    setHeader: (name, value) => { seen.headers[name.toLowerCase()] = value },
    status(code) { seen.status = code; return this },
    send(body) { seen.body = body },
  }
  await handler({}, res)
  return seen
}

test('정상이면 200이고, API가 멈춰도 CDN이 이 화면을 6시간 더 쓴다', async () => {
  const seen = await home(async () => ({ brands: ['테스트치킨'], banners: [] }))
  assert.equal(seen.status, 200)
  assert.equal(seen.headers['x-ssr'], '1')
  assert.match(seen.body, /테스트치킨/)
  assert.match(seen.headers['cdn-cache-control'], /\bstale-if-error=21600\b/)
})

test('API가 멈추면 5xx로 답해 CDN이 마지막 정상 화면을 쓰게 한다', async (t) => {
  t.mock.method(console, 'error', () => {})
  const seen = await home(async () => { throw new Error('fetch failed') })
  assert.equal(seen.status, 503)
  assert.equal(seen.headers['x-ssr'], '0')
  assert.equal(seen.headers['cdn-cache-control'], undefined)
  // 사본도 없는 방문자는 지금처럼 빈 틀을 받아 브라우저가 스스로 다시 불러 본다.
  assert.match(seen.body, /빈 틀/)
})
