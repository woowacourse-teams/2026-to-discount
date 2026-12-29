import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'

const json = (body, ok = true) => Promise.resolve({ ok, status: ok ? 200 : 404, json: () => Promise.resolve(body) })
let n = 0
// 묶음은 모듈 안에 붙잡아 두므로 시험마다 새로 불러온다.
async function load(fetch) {
  const calls = []
  const inits = []
  globalThis.fetch = (url, init) => { calls.push(url); inits.push(init); return fetch(url, init) }
  const api = await import(`./api.js?case=${n++}`)
  return { ...api, calls, inits }
}

// 응답 없는 서버: 넘어온 signal이 끊길 때만 거부한다.
const hang = (url, init) => new Promise((_, reject) => init?.signal?.addEventListener('abort', () => reject(init.signal.reason)))

// AbortSignal.timeout 대역. Node의 진짜 타이머는 unref라 응답 없는 가짜 fetch만 남으면
// 신호가 끊기기 전에 이벤트 루프가 끝난다. 일반 setTimeout(ref)으로 루프를 붙잡는다.
function quickSignal(ms = 10) {
  const c = new AbortController()
  setTimeout(() => c.abort(new DOMException('timeout', 'TimeoutError')), ms)
  return c.signal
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

test('조회 네 요청은 모두 AbortSignal을 넘긴다', async () => {
  const { fetchBrands, fetchBanners, fetchHistory, calls, inits } = await load(() => json([]))
  await fetchBrands()
  await fetchBanners()
  await fetchHistory('BBQ') // 묶음
  await fetchHistory('BBQ', 'all') // 브랜드별
  assert.equal(calls.length, 4) // 양성 신호: 가짜 fetch가 실제로 불렸다
  for (const init of inits) assert.ok(init.signal instanceof AbortSignal)
})

test('응답 없는 서버면 네 요청이 10초 제한으로 실패로 끝난다', async () => {
  const real = AbortSignal.timeout
  const asked = []
  AbortSignal.timeout = (ms) => { asked.push(ms); return quickSignal() }
  try {
    const { fetchBrands, fetchBanners, fetchHistory } = await load(hang)
    await assert.rejects(fetchBrands())
    await assert.rejects(fetchBanners())
    await assert.rejects(fetchHistory('BBQ')) // 묶음도, 이어서 브랜드별도 끊긴다
    await assert.rejects(fetchHistory('BBQ', 'all'))
    assert.ok(asked.length >= 4)
    assert.ok(asked.every((ms) => ms === 10000))
  } finally { AbortSignal.timeout = real }
})

test('끊긴 묶음은 다음 호출에서 다시 받는다', async () => {
  const real = AbortSignal.timeout
  AbortSignal.timeout = () => quickSignal()
  try {
    let hung = true
    const { fetchHistory, calls } = await load((url, init) => (hung && url.includes('/api/history?') ? hang(url, init) : json(null, false)))
    await assert.rejects(fetchHistory('BBQ'))
    hung = false
    await assert.rejects(fetchHistory('BBQ'), /API 404/)
    assert.equal(calls.filter((u) => u.includes('/api/history?')).length, 2)
  } finally { AbortSignal.timeout = real }
})

test('AbortSignal.timeout이 없으면 signal 없이 지금처럼 성공한다', async () => {
  const real = AbortSignal.timeout
  delete AbortSignal.timeout
  try {
    const { fetchBrands, calls, inits } = await load(() => json([]))
    await fetchBrands()
    assert.equal(calls.length, 1)
    assert.equal(inits[0].signal, undefined)
  } finally { AbortSignal.timeout = real }
})

test('index.html의 먼저 보내는 배너 요청도 10초 제한을 건다', () => {
  const html = readFileSync(new URL('../index.html', import.meta.url), 'utf8')
  assert.match(html, /AbortSignal\.timeout\(10000\)/)
  assert.match(html, /api\/banners', \{ signal: s \}/)
})
