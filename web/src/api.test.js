import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'

const json = (body, ok = true) => Promise.resolve({ ok, status: ok ? 200 : 404, json: () => Promise.resolve(body) })
let n = 0
// 묶음은 모듈 안에 붙잡아 두므로 시험마다 새로 불러온다.
async function load(fetch) {
  const calls = []
  globalThis.fetch = (url) => { calls.push(url); return fetch(url) }
  const api = await import(`./api.js?case=${n++}`)
  return { ...api, calls }
}

test('1달 기록은 묶음을 한 번만 받아 브랜드별로 나눠 준다', async () => {
  const { fetchHistory, calls } = await load(() => json({ BBQ: { brand: 'BBQ' }, bhc: { brand: 'bhc' } }))
  assert.equal((await fetchHistory('BBQ')).brand, 'BBQ')
  assert.equal((await fetchHistory('bhc', '1m')).brand, 'bhc')
  assert.deepEqual(await fetchHistory('없는브랜드'), { best: [], byPlatform: {} }) // 묶음에 없음은 관측된 기록 없음
  assert.equal(calls.length, 1)
  assert.match(calls[0], /\/api\/history\?range=1m$/)
})

test('묶음이 없는 서버(404)면 한 번만 묻고 브랜드별로 받는다. 전체 기간은 늘 브랜드별이다', async () => {
  const { fetchHistory, calls } = await load((url) => (url.includes('/api/history?') ? json(null, false) : json({ brand: 'BBQ' })))
  assert.equal((await fetchHistory('BBQ')).brand, 'BBQ')
  assert.equal((await fetchHistory('BBQ')).brand, 'BBQ')
  assert.equal((await fetchHistory('BBQ', 'all')).brand, 'BBQ')
  assert.deepEqual(calls.map((u) => u.replace(/^.*\/api/, '')),
    ['/history?range=1m', '/brands/BBQ/history?range=1m', '/brands/BBQ/history?range=1m', '/brands/BBQ/history?range=all'])
})

test('묶음이 네트워크로 실패하면 다음 호출에서 다시 받는다', async () => {
  let first = true
  const { fetchHistory, calls } = await load((url) => {
    if (url.includes('/api/history?') && first) { first = false; return Promise.reject(new Error('net')) }
    return url.includes('/api/history?') ? json({ BBQ: { brand: 'BBQ' } }) : json(null, false)
  })
  // 묶음도 브랜드별도 못 받으면 예외다(기록 없음으로 읽히지 않는다). 다음 호출은 묶음을 다시 받는다.
  await assert.rejects(fetchHistory('BBQ'))
  assert.equal((await fetchHistory('BBQ')).brand, 'BBQ')
  assert.equal(calls.filter((u) => u.includes('/api/history?')).length, 2)
})

test('브랜드별 요청이 !ok이거나 네트워크로 실패하면 예외다', async () => {
  const bad = await load(() => json(null, false))
  await assert.rejects(bad.fetchHistory('BBQ', 'all'), /API 404/)
  const net = await load(() => Promise.reject(new Error('net')))
  await assert.rejects(net.fetchHistory('BBQ', 'all'), /net/)
})

test('응답이 없으면 브랜드, 배너, 기록 요청이 모두 정한 시간 뒤 실패로 끝난다', async (t) => {
  const timeout = t.mock.method(AbortSignal, 'timeout', () => AbortSignal.abort(new DOMException('시간 초과', 'TimeoutError')))
  const api = await load(() => json([]))
  globalThis.fetch = async (url, options) => options.signal.throwIfAborted()
  await assert.rejects(api.fetchBrands(), { name: 'TimeoutError' })
  await assert.rejects(api.fetchBanners(), { name: 'TimeoutError' })
  await assert.rejects(api.fetchHistory('BBQ', 'all'), { name: 'TimeoutError' })
  assert.deepEqual(timeout.mock.calls.map((call) => call.arguments[0]), Array(3).fill(api.REQUEST_TIMEOUT_MILLISECONDS))
})

test('먼저 보낸 배너 요청도 같은 시간 제한을 쓴다', async () => {
  const { REQUEST_TIMEOUT_MILLISECONDS } = await load(() => json([]))
  const html = await readFile(new URL('../index.html', import.meta.url), 'utf8')
  assert.ok(html.includes(`/api/banners', window.AbortSignal && AbortSignal.timeout ? { signal: AbortSignal.timeout(${REQUEST_TIMEOUT_MILLISECONDS}) }`))
})

test('시간 제한을 모르는 옛 브라우저에서는 제한 없이 받는다', async (t) => {
  const original = AbortSignal.timeout
  t.after(() => { AbortSignal.timeout = original })
  AbortSignal.timeout = undefined
  const { fetchBrands } = await load(() => json([]))
  assert.deepEqual(await fetchBrands(), [])
})
