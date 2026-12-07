import { test } from 'node:test'
import assert from 'node:assert/strict'
import { bannerHoldout, decideBannerHoldout, inBannerHoldout } from './bannerHoldout.js'

test('방문자 10% 안팎이 비노출군이고 같은 방문자는 늘 같은 군', () => {
  const ids = Array.from({ length: 5000 }, (_, i) => `v_${i.toString(16).padStart(16, '0')}`)
  const share = ids.filter(inBannerHoldout).length / ids.length
  assert.ok(share > 0.08 && share < 0.12, `비노출 비율 ${share}`)
  assert.equal(inBannerHoldout('v_abc'), inBannerHoldout('v_abc'))
})

test('정하기 전과 id가 없으면 노출군', () => {
  assert.equal(bannerHoldout(), false)
  assert.equal(decideBannerHoldout(null), false)
  const id = Array.from({ length: 200 }, (_, i) => `v_${i}`).find(inBannerHoldout)
  assert.equal(decideBannerHoldout(id), true)
  assert.equal(bannerHoldout(), true)
})
