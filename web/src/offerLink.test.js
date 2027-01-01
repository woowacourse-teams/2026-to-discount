import test from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { ALL_EVENT_PROP_KEYS } from './analytics.js'
import { createShareAttribution } from './shareAttribution.js'
import { offerLink, offerClickProps, COUPANGEATS_LINK, COUPANGEATS_NOTICE } from './offerLink.js'

test('오퍼 자신의 링크가 먼저, 그다음 브랜드 링크', () => {
  assert.equal(offerLink({ platform: 'baemin', link: 'https://a' }, { baemin: 'https://b' }, 'BBQ'), 'https://a')
  assert.equal(offerLink({ platform: 'baemin' }, { baemin: 'https://b' }, 'BBQ'), 'https://b')
})

test('링크가 없어도 사다리 끝까지 내려가 빈 값이 없다', () => {
  for (const p of ['baemin', 'coupangeats', 'yogiyo', 'ddangyo']) {
    assert.ok(offerLink({ platform: p }, {}, 'BBQ'), `${p} 링크가 비었다`)
  }
})

test('클릭 속성은 운영 카드와 같은 키', () => {
  const p = offerClickProps({ offer: { platform: 'baemin', amount: 7000, minOrderAmount: 18000 }, brandName: 'BBQ', position: 3, best: true })
  assert.deepEqual(Object.keys(p).sort(), ['ageMin', 'amount', 'best', 'brand', 'firstCome', 'fromBanner', 'held', 'isNew', 'membership', 'minOrder',
    'pin', 'platform', 'position', 'qualifier', 'soldOut', 'tierMode', 'tiers', 'via'].sort())
  // 맨 위로 올라온 이유(2026-10-27): 안 주면 none, 주면 그대로
  assert.equal(p.pin, 'none')
  assert.equal(offerClickProps({ offer: { platform: 'baemin' }, brandName: 'BBQ', position: 1, pin: 'new' }).pin, 'new')
  // 쿠폰 카드는 어디서 눌렀는지를 더 싣는다(2026-10-05)
  const q = offerClickProps({ offer: { platform: 'baemin', amount: 7000 }, brandName: 'BBQ', position: 3, best: true, where: 'carousel', slot: 2 })
  assert.equal(q.where, 'carousel'); assert.equal(q.slot, 2); assert.equal(q.isNew, false)
  assert.equal(p.brand, 'BBQ'); assert.equal(p.best, true); assert.equal(p.minOrder, 18000)
})

test('쿠팡이츠: 탭 앱 링크든 무엇이든 공유 링크 하나로 연다(2026-10-12 사용자)', () => {
  assert.equal(offerLink({ platform: 'coupangeats', link: 'coupangeats://Web?url=x' }, {}, 'BBQ'), 'coupangeats://Web?url=x')
  assert.equal(offerLink({ platform: 'coupangeats' }, {}, 'BBQ'), COUPANGEATS_LINK)
})

test('쿠팡이츠: 사람 링크(원장 오퍼의 공유 링크)는 그대로, 배너 오퍼의 공유 링크는 허브로(#141)', () => {
  const link = 'https://share.coupangeats.com/x'
  assert.equal(offerLink({ platform: 'coupangeats', link }, {}, 'BBQ'), link)
  assert.equal(offerLink({ platform: 'coupangeats', link, fromBanner: true }, {}, 'BBQ'), COUPANGEATS_LINK)
})

test('쿠팡이츠: 공유 도메인이 아닌 https는 허브로(#141)', () => {
  assert.equal(offerLink({ platform: 'coupangeats', link: 'https://example.com/x' }, {}, 'BBQ'), COUPANGEATS_LINK)
  assert.equal(offerLink({ platform: 'coupangeats', link: 'https://share.coupangeats.com.example.com/x' }, {}, 'BBQ'), COUPANGEATS_LINK)
})

test('쿠팡이츠 허브 링크는 공유 링크 도메인으로 시작한다', () => {
  assert.ok(COUPANGEATS_LINK.startsWith('https://share.coupangeats.com/'), `허브 링크 형식이 틀렸다: ${COUPANGEATS_LINK}`)
})

test('쿠팡이츠 안내 문구는 비어 있지 않다', () => {
  assert.equal(typeof COUPANGEATS_NOTICE, 'string')
  assert.ok(COUPANGEATS_NOTICE.trim().length > 0, '쿠팡이츠 안내 문구가 비었다')
})

test('쿠팡이츠가 아닌 https 링크는 허브 링크로 바뀌지 않고 그대로 나간다', () => {
  for (const p of ['baemin', 'yogiyo', 'ddangyo']) {
    const link = `https://example.com/${p}`
    const got = offerLink({ platform: p, link }, {}, 'BBQ')
    assert.equal(got, link)
    assert.notEqual(got, COUPANGEATS_LINK)
  }
})

test('fromBanner는 API 링크 출처로 가른다(#223)', () => {
  const fb = (o) => offerClickProps({ offer: { platform: 'baemin', ...o }, brandName: 'BBQ', position: 1 }).fromBanner
  assert.equal(fb({ link: 'https://hub', linkSource: 'added' }), false)
  assert.equal(fb({ link: 'https://a', linkSource: 'record' }), false)
  assert.equal(fb({ link: 'https://a', linkSource: 'banner' }), true)
  assert.equal(fb({ linkSource: 'none' }), false)
  // 칸이 없는 옛 응답은 예전 계산
  assert.equal(fb({ link: 'https://a' }), true)
  assert.equal(fb({}), false)
})

test('누른 금액이 몇 분 전에 확인한 값인지 싣는다', () => {
  const now = Date.parse('2026-12-31T20:00:30+09:00')
  const age = (capturedAt) => offerClickProps({ offer: { platform: 'baemin', capturedAt }, brandName: 'BBQ', now }).ageMin
  assert.equal(age('2026-12-31T15:55:00+09:00'), 245)
  assert.equal(age('2026-12-31T11:00:00Z'), 0)
  // 확인 시각을 모르면 0분이 아니라 빈 값이다. 배너 오퍼는 capturedAt이 없다
  assert.equal(age(null), null); assert.equal(age(undefined), null); assert.equal(age('2026-12-31'), null); assert.equal(age('언제'), null)
  // 방문자 시계가 틀리면 음수로 드러난다. 0으로 덮지 않는다
  assert.equal(age('2026-12-31T20:10:30+09:00'), -10)
})

// 서버는 props를 앞에서부터 MAX_PROPS개만 남기고 나머지를 조용히 버린다. 칸을 더할 때 필터 맥락이 잘리지 않는지 본다.
test('공유 링크로 들어와 필터를 모두 건 클릭도 서버 상한 안이다', () => {
  const offer = { platform: 'baemin', amount: 7000, capturedAt: '2026-12-31T15:55:00+09:00' }
  const share = createShareAttribution({ local: null, session: null })
  share.enter(`#share=${'a'.repeat(32)}&brand=BBQ&offer=v1_${'b'.repeat(64)}`)
  const shareKeys = { ...share.props(), ...share.selection(offer, 'BBQ') }
  assert.equal(Object.keys(shareKeys).length, 11, '공유 맥락이 안 실렸다. 주소 모양이 바뀌었으면 위 주소를 고친다')
  const click = offerClickProps({ offer, brandName: 'BBQ', position: 1, where: 'expanded', slot: 2, expanded: true })
  const app = readFileSync(new URL('./App.jsx', import.meta.url), 'utf8')
  const filterKeys = [...app.match(/function analyticsFilterContext[\s\S]*?\n}/)[0].matchAll(/^ {4}(f\w+):/gm)].map((m) => m[1])
  assert.ok(filterKeys.length >= 8, 'App.jsx에서 필터 맥락을 못 읽었다')
  const controller = readFileSync(new URL('../../api/src/main/java/com/discounttracker/analytics/EventController.java', import.meta.url), 'utf8')
  const max = Number(controller.match(/MAX_PROPS = (\d+)/)[1])
  const all = new Set([...Object.keys(shareKeys), ...Object.keys(click), ...ALL_EVENT_PROP_KEYS, ...filterKeys])
  assert.ok(all.size <= max, `${all.size}개가 상한 ${max}개를 넘는다`)
})
