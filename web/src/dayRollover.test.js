import test from 'node:test'
import assert from 'node:assert/strict'
import { createDayRollover } from './dayRollover.js'
import { seoulDate, seoulHour } from './seoulDate.js'

// 시계를 손으로 돌린다. today는 실제 seoulDate 판정을 쓴다(UTC가 아니라 서울 기준 경계를 본다).
function setup({ start = '2026-12-24T03:00:00Z', fails = 0 } = {}) {
  const clock = { t: Date.parse(start) }
  const calls = { load: 0, applied: [] }
  let left = fails
  const rollover = createDayRollover({
    sinceMs: clock.t,
    today: () => seoulDate(new Date(clock.t)),
    load: async () => {
      calls.load++
      if (left > 0) { left--; throw new Error('net') }
      return `목록${calls.load}`
    },
    apply: (v) => calls.applied.push(v),
  })
  return { clock, calls, rollover }
}

test('양성 신호: 서울 날짜는 UTC 15:00에 바뀐다', () => {
  assert.equal(seoulDate(new Date('2026-12-24T14:59:59Z')), '2026-12-24')
  assert.equal(seoulDate(new Date('2026-12-24T15:00:01Z')), '2026-12-25')
})

test('서울 시각의 시는 기기 시간대와 무관하다', () => {
  assert.equal(seoulHour(new Date('2026-12-24T21:30:00Z')), 6)
  assert.equal(seoulHour(new Date('2026-12-24T22:00:00Z')), 7)
  assert.equal(seoulHour(new Date('2026-12-24T15:00:00Z')), 0)
})

test('같은 날 다시 보임은 받지 않는다', async () => {
  const { calls, rollover } = setup()
  await rollover.onVisible()
  await rollover.onVisible()
  assert.equal(calls.load, 0)
})

test('날짜가 바뀐 뒤 다시 보이면 한 번 받고 바꾼다. 연달은 이벤트도 한 번', async () => {
  const { clock, calls, rollover } = setup()
  clock.t = Date.parse('2026-12-25T00:30:00Z')
  await Promise.all([rollover.onVisible(), rollover.onVisible()])
  assert.equal(calls.load, 1)
  assert.deepEqual(calls.applied, ['목록1'])
  await rollover.onVisible() // 받은 날이 오늘이 됐으니 더 안 받는다
  assert.equal(calls.load, 1)
})

test('받기가 실패하면 바꾸지 않고, 다음에 보일 때 다시 한 번 받는다', async () => {
  const { clock, calls, rollover } = setup({ fails: 1 })
  clock.t = Date.parse('2026-12-25T00:30:00Z')
  await rollover.onVisible()
  assert.equal(calls.load, 1)
  assert.deepEqual(calls.applied, [])
  await rollover.onVisible()
  assert.equal(calls.load, 2)
  assert.deepEqual(calls.applied, ['목록2'])
})

test('UTC 날짜는 그대로이고 서울 날짜만 바뀐 시각에도 받는다', async () => {
  const { clock, calls, rollover } = setup({ start: '2026-12-24T14:50:00Z' })
  clock.t = Date.parse('2026-12-24T15:00:01Z')
  await rollover.onVisible()
  assert.equal(calls.load, 1)
})

test('mark: 다시 시도로 받은 날을 적으면 같은 날은 더 받지 않는다', async () => {
  const { clock, calls, rollover } = setup()
  clock.t = Date.parse('2026-12-25T00:30:00Z')
  rollover.mark()
  await rollover.onVisible()
  assert.equal(calls.load, 0)
})
