import { test } from 'node:test'
import assert from 'node:assert/strict'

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
  assert.equal(await fetchHistory('없는브랜드'), null)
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
  assert.equal(await fetchHistory('BBQ'), null)
  assert.equal((await fetchHistory('BBQ')).brand, 'BBQ')
  assert.equal(calls.filter((u) => u.includes('/api/history?')).length, 2)
})
