import test from 'node:test'
import assert from 'node:assert/strict'
import { prefetchHistory } from './historyCache.js'

// 캐시는 모듈 안에 하나라 테스트마다 다른 브랜드 이름을 쓴다.
function stubFetch(handler) {
  const urls = []
  globalThis.fetch = async (url) => { urls.push(String(url)); return handler(String(url)) }
  return urls
}
const ok = (body) => ({ ok: true, json: async () => body })
const fail = () => ({ ok: false, status: 500, json: async () => ({}) })

test('같은 브랜드, 같은 기간을 두 번 부르면 요청은 하나다', async () => {
  const urls = stubFetch(() => ok({ best: [] }))
  const a = prefetchHistory('캐시한번', 'all')
  const b = prefetchHistory('캐시한번', 'all')
  assert.equal(a, b)
  await a
  assert.equal(urls.length, 1)
  assert.match(urls[0], /\/api\/brands\/.+\/history\?range=all$/)
})

test('실패(null)는 들고 있지 않아 다음 호출이 다시 요청한다', async () => {
  const urls = stubFetch(fail)
  assert.equal(await prefetchHistory('캐시실패', 'all'), null)
  assert.equal(urls.length, 1)
  const urls2 = stubFetch(() => ok({ best: [1] }))
  assert.deepEqual(await prefetchHistory('캐시실패', 'all'), { best: [1] })
  assert.equal(urls2.length, 1)
})

test('2w는 1m으로 받아 같은 요청을 쓴다', async () => {
  const urls = stubFetch(() => ok({ 캐시이주: { best: [] } }))
  const two = prefetchHistory('캐시이주', '2w')
  const one = prefetchHistory('캐시이주', '1m')
  assert.equal(two, one)
  await two
  assert.ok(urls.every((u) => !u.includes('range=2w')), `2w로 요청이 나갔다: ${urls}`)
  assert.ok(urls.some((u) => u.includes('range=1m')), `1m 요청이 없다: ${urls}`)
})
