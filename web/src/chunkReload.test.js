import test, { beforeEach } from 'node:test'
import assert from 'node:assert/strict'

let reloads = 0
const reported = []
const spy = (kind) => reported.push(kind)
let store = {}
globalThis.window = { location: { reload: () => { reloads++ } } }
globalThis.sessionStorage = {
  getItem: (k) => store[k] ?? null,
  setItem: (k, v) => { store[k] = String(v) },
}
const { withoutReload, reloadSuppressed, reloadOnce, onPreloadError } = await import('./chunkReload.js')

beforeEach(() => { reloads = 0; store = {}; reported.length = 0 })

test('withoutReload는 받는 동안만 억제하고 성공, 실패 뒤 풀린다', async () => {
  let release
  const slow = withoutReload(() => new Promise((r) => { release = r }))
  assert.equal(reloadSuppressed(), true)
  release('ok')
  await slow
  await Promise.resolve()
  assert.equal(reloadSuppressed(), false)
  await assert.rejects(withoutReload(async () => { throw new Error('x') }), /x/)
  await Promise.resolve()
  assert.equal(reloadSuppressed(), false)
})

test('reloadOnce는 60초 안에 한 번만 새로고침한다', () => {
  assert.equal(reloadOnce('chunk_reload', new Error('a'), spy), true)
  assert.equal(reloadOnce('chunk_reload', new Error('b'), spy), false)
  assert.equal(reloads, 1)
  assert.deepEqual(reported, ['chunk_reload'])
})

test('onPreloadError: 억제가 아니면 새로고침하고 preventDefault 한다', () => {
  let prevented = 0
  onPreloadError({ payload: new Error('d'), preventDefault: () => { prevented++ } }, spy)
  assert.equal(prevented, 1)
  assert.equal(reloads, 1)
  assert.deepEqual(reported, ['chunk_reload'])
})

// 마지막에 둔다: 끝나지 않는 받기를 남겨 억제가 계속된다.
test('onPreloadError: 억제 중이면 preventDefault 안 하고 새로고침도 안 한다', () => {
  let prevented = 0
  const event = { payload: new Error('c'), preventDefault: () => { prevented++ } }
  withoutReload(() => new Promise(() => {}))
  onPreloadError(event)
  assert.equal(prevented, 0)
  assert.equal(reloads, 0)
})
