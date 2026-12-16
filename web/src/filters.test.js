import test from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { apiFile } from '../scripts/api-repo.mjs'
import {
  isUpdated, settleYogiyoCaps, hideUnopenedFirstComeExcept,
  applyFilters, bestConfirmedAmount, certaintyOf, comparable, defaultFilters, isBestCandidate, isDefaultFilters,
  displayBestAmount, offerKey, sortBrands, sortingAmount,
  hasNewBest, includesFrom, minAmountLabel, readMinAmount, saveMinAmount, pinKinds, revealFilters, visibleCategories, CATEGORIES, SPECIAL_CATEGORIES,
  categoryFromSearch, searchWithCategory,
} from './filters.js'
import { applyHidden } from './hiddenBrands.js'
import { STRIP_MIN, popularToday } from './popularStrip.js'

const brand = (name, offers, extra = {}) => ({ name, offers, ...extra })
const o = (amount, extra = {}) => ({ amount, platform: 'baemin', ...extra })

test('특정메뉴 쿠폰은 넣기를 꺼도 정렬 천장(4,999원)엔 든다. 켜야 액면으로 오른다(2026-09-19, 2026-09-23 정정)', () => {
  // fix round 1: 예전엔 토글이 꺼지면 이 오퍼가 통째로 빠져 bestConfirmedAmount가
  // 3000을 냈다. api의 comparisonAmount는 토글을 모르고 특정메뉴를 늘 4,999원
  // 천장으로 센다(OfferComparison.java 주석) - 그 값이 3000보다 커 여기서도 4999가
  // 맞다. 이 쿠폰만 있는 브랜드가 정렬 기준을 잃던 문제(critical)의 증거이기도 하다.
  // certainty로 직접 적는다(2026-09-23) - qualifier만으로는 더는 menuOnly/random이
  // 안 나온다(RULES 11로 웹의 qualifier 다리를 뗐다). 실제 API 응답은 항상
  // certainty를 같이 낸다.
  const offers = [o(3000), o(9000, { qualifier: '특정메뉴', certainty: 'menuOnly' })]
  assert.equal(bestConfirmedAmount(offers), 4999)
  assert.equal(bestConfirmedAmount(offers, { menu: true }), 9000)
  assert.equal(bestConfirmedAmount(offers, { random: true }), 4999)
  assert.equal(comparable(o(1, { qualifier: '랜덤', certainty: 'random' }), true), true)   // 예전 호출(랜덤만)
})

test('특정메뉴 쿠폰뿐인 브랜드도 정렬 천장을 잃지 않는다(fix round 1 critical)', () => {
  assert.equal(bestConfirmedAmount([o(14000, { certainty: 'menuOnly' })]), 4999)
  assert.equal(bestConfirmedAmount([o(14000, { certainty: 'menuOnly' })], { menu: true }), 14000)
})

test('인기 목록은 특정메뉴 쿠폰도 액면으로 찍는다: 4,999원 정렬값이 화면에 나오지 않는다(2026-10-26 훌랄라)', () => {
  const offers = [o(2000, { platform: 'coupangeats', certainty: 'exact' }), o(12100, { qualifier: '특정메뉴', certainty: 'menuOnly' })]
  assert.equal(displayBestAmount(offers, { menu: true }), 12100)       // 인기 목록
  assert.equal(displayBestAmount(offers), 2000)                        // 카드 기본: 특정메뉴를 안 넣으면 확정 2,000원
  assert.notEqual(displayBestAmount(offers, { menu: true }), 4999)
})

test('정렬 우선순위는 고른 순서가 아니라 고정이다: 그 외 → 할인금액 → 최소주문금액', () => {
  const brands = [
    brand('가', [o(5000, { minOrderAmount: 10000 })]),
    brand('나', [o(5000, { minOrderAmount: 20000 })]),
    brand('다', [o(7000, { minOrderAmount: 30000 })]),
  ]
  // 최소주문 낮은순을 먼저 골라도 할인금액이 앞선다.
  const sorts = [{ key: 'minOrder', dir: 'asc' }, { key: 'amount', dir: 'desc' }]
  assert.deepEqual(sortBrands(brands, { sorts }).map((b) => b.name), ['다', '가', '나'])
})

test('인기순을 고르면 기본으로 켜진 할인금액보다 앞선다 — 눌렀는데 화면이 안 바뀌면 안 된다', () => {
  const brands = [
    brand('가', [o(9000)], { popularity: 1 }),
    brand('나', [o(3000)], { popularity: 50 }),
  ]
  const sorts = [{ key: 'amount', dir: 'desc' }, { key: 'popularity', dir: 'desc' }]
  assert.deepEqual(sortBrands(brands, { sorts }).map((b) => b.name), ['나', '가'])
})

test('기본 정렬은 HOT 1~5위를 맨 앞에 세우지 않는다. 금액 순서를 따른다(#201)', () => {
  const pop = (name, amount, n) => brand(name, [o(amount)], { popularityToday: n })
  // 양성 신호: HOT 1위('나')는 금액이 가장 낮아 금액 순서로는 맨 뒤다. 고정이 있으면 맨 앞에 선다.
  const list = [pop('가', 9000, 1), pop('나', 5000, 9), pop('다', 8000, 4), pop('라', 7000, 7), pop('마', 6000, 2)]
  assert.ok(popularToday(list).length >= STRIP_MIN)
  assert.deepEqual(applyFilters(list, defaultFilters()).map((b) => b.name), ['가', '다', '라', '마', '나'])
})

test('인기순은 HOT과 같은 24시간 순서다. 같으면 7일 수로 가른다(2026-10-18 사용자)', () => {
  const brands = [
    brand('주간1위', [o(5000)], { popularity: 90, popularityToday: 2 }),
    brand('오늘1위', [o(5000)], { popularity: 10, popularityToday: 8 }),
    brand('동점', [o(5000)], { popularity: 95, popularityToday: 2 }),
  ]
  const sorts = [{ key: 'popularity', dir: 'desc' }]
  assert.deepEqual(sortBrands(brands, { sorts }).map((b) => b.name), ['오늘1위', '동점', '주간1위'])
})

test('자사 오퍼는 플랫폼 필터 밖이다 - 배달앱을 다 꺼도 남는다', () => {
  const brands = [{
    name: '백억커피',
    category: 'cafe',
    offers: [
      { platform: 'own', amount: 5000, certainty: 'exact', kind: 'cashback' },
      { platform: 'baemin', amount: 3000, certainty: 'exact', kind: 'discount' },
    ],
  }]
  // 이 테스트는 플랫폼 필터만 본다. 5천원 이상만(2026-10-03부터 기본 켜짐)은 끈다.
  const all = { ...defaultFilters(), minAmount5k: false }
  assert.equal(applyFilters(brands, all)[0].offers.length, 2)

  // 필터가 고르는 것은 "어느 배달앱으로 시킬까"다. 자사 행사는 그 질문의 답이 아니다.
  const none = { ...defaultFilters(), minAmount5k: false, platforms: new Set() }
  const left = applyFilters(brands, none)
  assert.equal(left.length, 1)
  assert.deepEqual(left[0].offers.map((o) => o.platform), ['own'])
})

test('자사 오퍼가 없는 브랜드는 플랫폼을 다 끄면 그대로 사라진다', () => {
  const brands = [{
    name: '어느치킨',
    category: 'chicken',
    offers: [{ platform: 'baemin', amount: 4000, certainty: 'exact', kind: 'discount' }],
  }]
  const none = { ...defaultFilters(), platforms: new Set() }
  assert.equal(applyFilters(brands, none).length, 0)
})

test('판정표를 API와 같이 읽는다 - 규칙을 두 벌 적지 않는다(ADR-016)', () => {
  // 판정표의 정본은 API 저장소다(scripts/api-repo.mjs). 못 찾으면 실패한다.
  // 2026-09-29 전에는 없으면 건너뛰고 강제를 mono CI에 맡겼는데, 운영 정본이 개인
  // 저장소로 옮겨오면서 그 자리가 사라졌다. 건너뛴 테스트는 초록으로 보인다.
  const table = JSON.parse(
    readFileSync(apiFile('src', 'test', 'resources', 'contracts', 'certainty-cases.json'), 'utf8'))
  const { cases } = table
  assert.ok(cases.length >= 8, '판정표가 비었거나 줄었다')
  for (const c of cases) {
    const offer = { certainty: c.certainty, kind: c.kind, soldOut: c.soldOut, amount: c.amount }
    assert.equal(isBestCandidate(offer), c.best, JSON.stringify(c))
    assert.equal(sortingAmount(offer), c.sorting, JSON.stringify(c))
  }
})

test('certainty를 그대로 읽는다. 안 오면 exact다(2026-09-23, RULES 11로 qualifier 다리를 뗐다)', () => {
  // Task 8부터 API가 certainty를 항상 낸다 - qualifier에서 끌어내는 다리는 웹에
  // 더는 없다(Offer.qualifier 자체는 원장 호환으로 API에 남는다). qualifier만
  // 있고 certainty가 없는 오퍼도 이제는 그냥 exact다 - "안 오면 qualifier로
  // 읽는다"던 옛 동작이 바로 이 테스트가 지웠던 그 동작이다.
  assert.equal(certaintyOf({ certainty: 'capped' }), 'capped')
  assert.equal(certaintyOf({ qualifier: '최대' }), 'exact')
  assert.equal(certaintyOf({}), 'exact')
})

test('캐시백은 최고 할인 후보가 아니다 - 액면으로 견줄 수 없다', () => {
  const offers = [
    o(3000, { certainty: 'exact', kind: 'discount' }),
    o(9000, { certainty: 'exact', kind: 'cashback' }),
  ]
  assert.equal(bestConfirmedAmount(offers), 3000)
})

test('자사(own) 오퍼는 금액이 커도 최고 할인 후보가 아니다 - 배달앱끼리만 겨룬다', () => {
  const offers = [
    o(3000, { certainty: 'exact', kind: 'discount', platform: 'baemin' }),
    o(9000, { certainty: 'exact', kind: 'discount', platform: 'own' }),
  ]
  assert.equal(bestConfirmedAmount(offers), 3000)
  assert.equal(isBestCandidate(offers[1]), false)
})

test('넣기를 켠 랜덤은 판정표의 기본값과 달리 최고 후보에 낀다 - 토글은 표 위의 사용자 예외다', () => {
  const random = o(7000, { certainty: 'random', kind: 'discount' })
  assert.equal(isBestCandidate(random), false) // 표의 기본값: 안 낀다
  assert.equal(comparable(random, { random: true }), true) // 사용자가 켰다
  assert.equal(comparable(random, false), false)
})

test('오퍼 키는 같은 앱의 확정과 랜덤을 가른다', () => {
  // 서버 slot과 같은 기준이다 - BrandComparisonService가 platform#random으로 가른다.
  const exact = { platform: 'coupangeats', certainty: 'exact' }
  const random = { platform: 'coupangeats', certainty: 'random' }
  assert.equal(offerKey(exact), 'coupangeats')
  assert.equal(offerKey(random), 'coupangeats#random')
  assert.notEqual(offerKey(exact), offerKey(random))
})

test('오퍼 키는 선착순 배너를 상시 할인과 가른다', () => {
  // 2026-09-30: 서버가 선착순 배너를 platform#first-come 칸에 따로 세운다. 같은 키면 React가
  // 둘 중 하나를 지우거나 엉뚱한 자리에 다시 그린다.
  const standing = { platform: 'coupangeats', certainty: 'exact' }
  const firstCome = { platform: 'coupangeats', certainty: 'capped', firstCome: true, fromBanner: true }
  assert.equal(offerKey(firstCome), 'coupangeats#first-come')
  assert.notEqual(offerKey(standing), offerKey(firstCome))
})

test('화면에 찍을 최고액은 특정메뉴 천장값(4,999원)을 쓰지 않는다', () => {
  // 정렬용 sortingAmount는 특정메뉴뿐인 브랜드에 4,999원을 끼운다. 그 값이 화면에
  // 가격처럼 찍히면 안 된다 - 토글이 꺼져 있으면 아예 없고, 켜면 액면이 나온다.
  const menuOnly = [{ platform: 'baemin', certainty: 'menuOnly', amount: 12100 }]
  assert.equal(displayBestAmount(menuOnly, false), null)
  assert.equal(displayBestAmount(menuOnly, { menu: true }), 12100)
  assert.equal(displayBestAmount([{ platform: 'baemin', certainty: 'exact', amount: 8000, soldOut: true }]), null)
})


test('5천원 이상만은 기본으로 켜져 있고, 검색 중에는 금액으로 거르지 않는다', () => {
  // 2026-10-03 사용자: 최소주문 낮은순으로 보면 너무 작은 할인이 앞을 채웠다.
  const brands = [
    { name: '디디치킨', category: 'chicken', offers: [{ platform: 'baemin', amount: 2000, certainty: 'exact', kind: 'discount' }] },
    { name: '청년피자', category: 'pizza', offers: [{ platform: 'baemin', amount: 7500, certainty: 'exact', kind: 'discount' }] },
  ]
  // 기본은 꺼져 있다(2026-11-10 사용자). 켜면 5천원 미만을 거른다.
  assert.equal(defaultFilters().minAmount5k, false)
  const f = { ...defaultFilters(), minAmount5k: true }
  assert.deepEqual(applyFilters(brands, defaultFilters()).map((b) => b.name), ['청년피자', '디디치킨'])
  assert.deepEqual(applyFilters(brands, f).map((b) => b.name), ['청년피자'])
  // 이름으로 찾았는데 금액 때문에 안 보이면 없는 줄 안다.
  assert.deepEqual(applyFilters(brands, { ...f, search: '디디' }).map((b) => b.name), ['디디치킨'])
})

test('기준 금액은 시트에서 고른 값을 따르고 저장소에 남는다(2026-10-13)', () => {
  const brands = [{ name: '청년피자', category: 'pizza', offers: [{ platform: 'baemin', amount: 7500, certainty: 'exact', kind: 'discount' }] }]
  assert.equal(applyFilters(brands, { ...defaultFilters(), minAmount5k: true, minAmount: 10000 }).length, 0)
  assert.equal(applyFilters(brands, { ...defaultFilters(), minAmount5k: true, minAmount: 7000 }).length, 1)
  assert.equal(isDefaultFilters({ ...defaultFilters(), minAmount: 7000 }), false)
  assert.deepEqual([3000, 5000, 10000].map(minAmountLabel), ['3,000원', '5,000원', '10,000원'])
  const m = new Map()
  const s = { getItem: (k) => m.get(k) ?? null, setItem: (k, v) => m.set(k, v) }
  assert.equal(readMinAmount(s), null)
  saveMinAmount(7000, s)
  assert.equal(readMinAmount(s), 7000)
  s.setItem('dk_min_amount', '1234')
  assert.equal(readMinAmount(s), null, '목록 밖 값은 버린다')
  assert.equal(readMinAmount({ getItem: () => { throw new Error('blocked') } }), null)
})

test('멤버십: 끄면 그 멤버십 전용 오퍼만 빠지고, 기본(둘 다 켜짐)은 그대로', () => {
  const brands = [{ name: 'BBQ', category: 'chicken', offers: [
    { platform: 'baemin', amount: 7000, membership: 'baeminClub' },
    { platform: 'baemin', amount: 6000, membership: 'none' },
    { platform: 'coupangeats', amount: 8000, membership: 'coupangEats' },
  ] }]
  const all = applyFilters(brands, defaultFilters())
  assert.equal(all[0].offers.length, 3)
  const noClub = applyFilters(brands, { ...defaultFilters(), memberships: new Set(['coupangeats']) })
  assert.deepEqual(noClub[0].offers.map((o) => o.amount).sort(), [6000, 8000])
  assert.equal(isDefaultFilters({ ...defaultFilters(), memberships: new Set(['coupangeats']) }), false)
})

test('업데이트만: 오늘 처음 본 오퍼가 있는 브랜드만 남긴다', () => {
  const today = new Date(Date.now() + 9 * 3600e3).toISOString().slice(0, 10)
  const brands = [
    { name: 'A', category: 'pizza', offers: [{ platform: 'baemin', amount: 7000, firstSeenAt: `${today}T00:30:00+09:00` }] },
    { name: 'B', category: 'pizza', offers: [{ platform: 'baemin', amount: 7000, firstSeenAt: '2026-09-01T00:30:00+09:00' }] },
  ]
  assert.deepEqual(applyFilters(brands, { ...defaultFilters(), updatedOnly: true }).map((b) => b.name), ['A'])
  assert.equal(applyFilters(brands, defaultFilters()).length, 2)
})

test('신규 탭: 최고 오퍼가 신규일 때만', () => {
  const now = new Date().toISOString()
  const old = { platform: 'baemin', amount: 9000, firstSeenAt: '2026-01-01T00:00:00+09:00', capturedAt: now }
  const fresh = { platform: 'yogiyo', amount: 2000, firstSeenAt: now, capturedAt: now }
  assert.equal(hasNewBest([old, fresh]), false)
  assert.equal(hasNewBest([{ ...fresh, amount: 9500 }, old]), true)
})

test('목록 검색은 대표명 밖에 별칭, 메뉴명, 초성으로도 찾는다', () => {
  const brands = [
    { name: 'bhc', searchAliases: ['비에이치씨'], menus: ['뿌링클'], offers: [{ platform: 'baemin', amount: 6000 }] },
    { name: 'BBQ', searchAliases: ['비비큐'], offers: [{ platform: 'baemin', amount: 5000 }] },
  ]
  const f = (search) => applyFilters(brands, { ...defaultFilters(), search }).map((b) => b.name)
  assert.deepEqual(f('뿌링클'), ['bhc'])
  assert.deepEqual(f('비비큐'), ['BBQ'])
  assert.deepEqual(f('BHC'), ['bhc'])
  assert.deepEqual(f('ㅂㅂㅋ'), ['BBQ'])
})

test('검색어가 앱 이름이면 그 앱 오퍼가 있는 브랜드만, 그 앱 오퍼만 남긴다', () => {
  const brands = [
    { name: 'bhc', offers: [{ platform: 'baemin', amount: 6000 }, { platform: 'yogiyo', amount: 4000 }] },
    { name: 'BBQ', offers: [{ platform: 'baemin', amount: 5000 }] },
  ]
  const f = (search) => applyFilters(brands, { ...defaultFilters(), search })
  assert.deepEqual(f('요기요').map((b) => [b.name, b.offers.map((o) => o.platform)]), [['bhc', ['yogiyo']]])
  assert.deepEqual(f('배민').map((b) => b.name).sort(), ['BBQ', 'bhc'])
  assert.deepEqual(f('쿠팡이츠'), [])
  assert.deepEqual(f('qoals').map((b) => b.name).sort(), ['BBQ', 'bhc']) // 한영 전환 "배민"
  assert.equal(f('요').length, 0) // 한 글자는 앱으로 읽지 않는다
  assert.equal(f('bhc')[0].offers.length, 2) // 브랜드 이름이 맞으면 오퍼를 줄이지 않는다
  const menu = [{ name: '테스트치킨', menus: ['배민세트'], offers: [{ platform: 'baemin', amount: 3000 }, { platform: 'yogiyo', amount: 4000 }] }]
  assert.deepEqual(applyFilters(menu, { ...defaultFilters(), search: '배민' })[0].offers.map((o) => o.platform), ['baemin']) // 메뉴명만 맞으면 앱 오퍼로 줄인다
})

test('isUpdated prefers server isNew over firstSeenAt', () => {
  const now = Date.parse('2026-10-09T03:00:00Z')
  assert.equal(isUpdated({ isNew: false, firstSeenAt: '2026-10-09T00:10:03+09:00' }, now), false)
  assert.equal(isUpdated({ isNew: true, firstSeenAt: '2026-10-01T00:00:00+09:00' }, now), true)
  assert.equal(isUpdated({ isNew: null, firstSeenAt: '2026-10-09T00:10:03+09:00' }, now), false)
  assert.equal(isUpdated({ firstSeenAt: '2026-10-09T00:10:03+09:00' }, now), true)
})

test('1+1 묶음 행사는 5천원 이상만을 켜도 남는다(2026-10-11)', () => {
  const brand = { name: 'KFC', offers: [{ platform: 'own', amount: null, rawText: '1+1', kind: 'bundle' }] }
  const got = applyFilters([brand], { ...defaultFilters(), minAmount5k: true })
  assert.equal(got.length, 1)
})

test('default sort pins new brands to the top, other sorts do not', () => {
  const b = (name, amount, isNew) => ({ name, category: 'chicken', offers: [{ platform: 'baemin', amount, isNew }] })
  const brands = [b('가', 9000, false), b('나', 6000, true), b('다', 8000, false), b('라', 7000, true)]
  assert.deepEqual(applyFilters(brands, defaultFilters()).map((x) => x.name), ['라', '나', '가', '다'])
  const asc = { ...defaultFilters(), sorts: [{ key: 'amount', dir: 'asc' }] }
  assert.deepEqual(applyFilters(brands, asc).map((x) => x.name), ['나', '라', '다', '가'])
})

// #147: 1~5위가 치킨·피자인데 패스트푸드를 골라도 실시간 순위(도크)는 같은 표를 쓴다.
const hot147 = () => [
  ['교촌', 'chicken', 9], ['BBQ', 'chicken', 8], ['도미노', 'pizza', 7], ['bhc', 'chicken', 6], ['피자헛', 'pizza', 5],
  ['맥도날드', 'fastfood', 2], ['버거킹', 'fastfood', 0],
].map(([name, category, n]) => brand(name, [o(5000, { platform: 'baemin' })], { category, popularityToday: n }))
const rankList147 = (brands, f) => applyFilters(brands, { ...f, categories: new Set(), search: '' })

test('카테고리를 골라도 순위 기준 목록은 같고 HOT은 세 곳 이상 남는다(#147)', () => {
  const brands = hot147()
  const all = defaultFilters()
  const fast = { ...all, categories: new Set(['fastfood']) }
  // 양성 신호: 카테고리까지 건 옛 입력이면 HOT 후보가 세 곳 미만이라 도크가 사라졌다.
  assert.ok(popularToday(applyFilters(brands, fast)).length < STRIP_MIN)
  assert.deepEqual(rankList147(brands, fast).map((b) => b.name), rankList147(brands, all).map((b) => b.name))
  assert.deepEqual(popularToday(rankList147(brands, fast)).map((r) => r.brand.name), ['교촌', 'BBQ', '도미노', 'bhc', '피자헛'])
})

test('pinKinds: 기본 정렬에서 신규 앞만 new, 나머지는 none이다. hot은 어떤 입력에서도 안 나온다(#201)', () => {
  const mk = (name, n, isNew) => brand(name, [o(5000, { isNew })], { popularityToday: n })
  // HOT 후보가 다섯 곳 넘게 있어도('hot' 고정이 있던 입력) 신규만 'new'다.
  const brands = [mk('가', 9, false), mk('나', 8, false), mk('다', 7, true), mk('신규1', 0, true), mk('보통', 0, false), mk('라', 6, false), mk('마', 5, false)]
  assert.ok(popularToday(brands).length >= STRIP_MIN)
  const f = defaultFilters()
  const ordered = applyFilters(brands, f)
  const kinds = pinKinds(ordered, f)
  const labels = ordered.map((b) => kinds.get(b.name) ?? 'none')
  assert.deepEqual(ordered.slice(0, 2).map((b) => b.name), ['다', '신규1'])
  assert.deepEqual(labels.slice(0, 2), ['new', 'new'])
  assert.deepEqual(labels.slice(2), ['none', 'none', 'none', 'none', 'none'])
  assert.equal([...kinds.values()].includes('hot'), false)
  // 정렬을 바꾸면 아무것도 올리지 않으므로 표시도 없다
  const other = { ...f, sorts: [{ key: 'minOrder', dir: 'asc' }] }
  assert.equal(pinKinds(applyFilters(brands, other), other).size, 0)
})

test('검색 중에도 HOT 순위는 전역 그대로다(#147)', () => {
  const brands = hot147()
  const q = { ...defaultFilters(), search: '피자' }
  const rank = rankList147(brands, q)
  assert.deepEqual(popularToday(rank).map((r) => r.brand.name), ['교촌', 'BBQ', '도미노', 'bhc', '피자헛'])
})

test('오퍼 5개 이하인 분류 탭은 숨기고, 고른 분류는 남긴다', () => {
  const mk = (category, n) => ({ category, offers: Array.from({ length: n }, () => ({})) })
  const brands = [mk('chicken', 4), mk('chicken', 3), mk('japanese', 5), mk('korean', 6)]
  const keys = (sel) => visibleCategories(brands, sel).map((c) => c.key)
  assert.deepEqual(keys(new Set()), ['chicken', 'korean']) // 일식 5개는 숨김, 치킨 7개는 보임
  assert.deepEqual(keys(new Set(['japanese'])), ['chicken', 'korean', 'japanese'])
  assert.equal(visibleCategories(null).length, CATEGORIES.length)
})

// #219: 순위에서 고른 브랜드가 카드 목록에 없으면 분류나 검색을 풀어 세운다.
// listFor는 App.jsx와 같은 조립(applyFilters 뒤 applyHidden)을 쓴다. 가짜 목록으로 초록이 되지 않게.
const listFor219 = (brands, hidden = {}) => (f) =>
  applyHidden(applyFilters(brands, f), hidden, (b) => displayBestAmount(b.offers)).map((b) => b.name)

test('재현: 피자 분류에서는 카드 목록에 교촌이 없는데 순위 목록에는 있다(#219)', () => {
  const brands = hot147()
  const pizza = { ...defaultFilters(), categories: new Set(['pizza']) }
  assert.equal(listFor219(brands)(pizza).includes('교촌'), false)
  assert.equal(rankList147(brands, pizza).map((b) => b.name).includes('교촌'), true)
})

test('revealFilters: 피자 분류에서 치킨 브랜드를 고르면 분류만 푼다(#219)', () => {
  const pizza = { ...defaultFilters(), categories: new Set(['pizza']) }
  const got = revealFilters(pizza, '교촌', listFor219(hot147()))
  assert.deepEqual(got.cleared, ['category'])
  assert.equal(got.filters.categories.size, 0)
  assert.equal(pizza.categories.size, 1) // 받은 필터는 안 고친다
  assert.ok(listFor219(hot147())(got.filters).includes('교촌'))
})

test('revealFilters: 검색에 안 걸리는 브랜드를 고르면 검색만 푼다(#219)', () => {
  const searched = { ...defaultFilters(), search: '도미노' }
  assert.equal(listFor219(hot147())(searched).includes('교촌'), false)
  const got = revealFilters(searched, '교촌', listFor219(hot147()))
  assert.deepEqual(got.cleared, ['search'])
  assert.equal(got.filters.search, '')
})

test('revealFilters: 분류도 검색도 막으면 둘 다 푼다(#219)', () => {
  const both = { ...defaultFilters(), categories: new Set(['pizza']), search: '도미노' }
  const got = revealFilters(both, '교촌', listFor219(hot147()))
  assert.deepEqual(got.cleared, ['category', 'search'])
  assert.equal(got.filters.categories.size, 0)
  assert.equal(got.filters.search, '')
})

test('revealFilters: 하나만 풀어도 서면 나머지는 남긴다(#219)', () => {
  const list = listFor219(hot147())
  // 치킨 분류 + "도미노" 검색에서 도미노: 분류만 풀면 선다. 검색은 남는다.
  const a = revealFilters({ ...defaultFilters(), categories: new Set(['chicken']), search: '도미노' }, '도미노', list)
  assert.deepEqual(a.cleared, ['category'])
  assert.equal(a.filters.search, '도미노')
  // 치킨 분류 + "교촌" 검색에서 BBQ: 분류는 BBQ를 담으니 검색만 푼다.
  const b = revealFilters({ ...defaultFilters(), categories: new Set(['chicken']), search: '교촌' }, 'BBQ', list)
  assert.deepEqual(b.cleared, ['search'])
  assert.deepEqual([...b.filters.categories], ['chicken'])
})

test('revealFilters: 분류 전체, 검색 빔이면 필터를 그대로 돌려준다(#219 기존 동작)', () => {
  const all = defaultFilters()
  const got = revealFilters(all, '교촌', listFor219(hot147()))
  assert.deepEqual(got.cleared, [])
  assert.equal(got.filters, all)
})

test('revealFilters: 숨긴 브랜드처럼 어떻게 해도 안 서면 null이다(#219)', () => {
  const hidden = { 교촌: { at: 1, amount: null, rule: 'never' } }
  const pizza = { ...defaultFilters(), categories: new Set(['pizza']) }
  assert.equal(revealFilters(pizza, '교촌', listFor219(hot147(), hidden)), null)
  assert.equal(revealFilters(defaultFilters(), '없는브랜드', listFor219(hot147())), null)
})

test('revealFilters: 검색을 풀어 5천원 거르기가 다시 걸려도 순위의 브랜드는 선다(#219)', () => {
  // 검색 중에는 금액으로 안 거른다. 3천원 오퍼는 검색을 풀면 빠지지만 순위에 든 브랜드는 5천원 이상 오퍼가 있다.
  const brands = [...hot147(), brand('작은집', [o(3000)], { category: 'korean' }), brand('섞인집', [o(3000), o(6000)], { category: 'korean' })]
  const searched = { ...defaultFilters(), minAmount5k: true, search: '작은집' }
  const rank = rankList147(brands, searched).map((b) => b.name)
  assert.equal(rank.includes('작은집'), false) // 5천원 미만뿐이라 순위에도 없다
  assert.ok(rank.includes('섞인집'))
  const got = revealFilters(searched, '섞인집', listFor219(brands))
  assert.deepEqual(got.cleared, ['search'])
  const card = applyFilters(brands, got.filters).find((b) => b.name === '섞인집')
  assert.deepEqual(card.offers.map((x) => x.amount), [6000])
})

// 한정(선착순), 랜덤 칩(2026-11-07): 분류 칩 앞에 따로 서고, 켜면 그 오퍼가 있는 브랜드만 그 오퍼로 보인다.
const special = () => [
  { name: '교촌', category: 'chicken', offers: [
    { platform: 'baemin', amount: 5000 },
    { platform: 'coupangeats', amount: 7000, certainty: 'random' },
    { platform: 'yogiyo', amount: 6000, firstCome: true }] },
  { name: '도미노', category: 'pizza', offers: [{ platform: 'baemin', amount: 5000 }] },
  { name: '맘스터치', category: 'fastfood', offers: [{ platform: 'yogiyo', amount: 6000, firstCome: true }] },
]
const withCats = (...keys) => ({ ...defaultFilters(), categories: new Set(keys) })

test('랜덤 칩: 랜덤 오퍼가 있는 브랜드만, 그 오퍼만 남긴다', () => {
  const got = applyFilters(special(), withCats('random'))
  assert.deepEqual(got.map((b) => b.name), ['교촌'])
  assert.deepEqual(got[0].offers.map((o) => o.platform), ['coupangeats'])
})

test('한정 칩 + 분류 칩: 분류 칩이 켜진 브랜드는 오퍼를 그대로 두고 나머지는 한정 오퍼만 남긴다', () => {
  const got = applyFilters(special(), withCats('firstCome', 'chicken'))
  assert.deepEqual(got.map((b) => b.name).sort(), ['교촌', '맘스터치'])
  assert.equal(got.find((b) => b.name === '교촌').offers.length, 3)
  assert.equal(got.find((b) => b.name === '맘스터치').offers.length, 1)
})

test('visibleCategories: 한정, 랜덤 칩이 분류 칩 앞에 서고, 맞는 오퍼가 있을 때만 보인다', () => {
  const keys = (brands, sel) => visibleCategories(brands, sel).map((c) => c.key)
  const many = (category) => ({ category, offers: Array.from({ length: 6 }, () => ({})) })
  assert.deepEqual(keys([...special(), many('chicken')], new Set()), ['firstCome', 'random', 'chicken'])
  assert.deepEqual(keys([many('chicken')], new Set()), ['chicken'])
  assert.deepEqual(keys([special()[1], many('chicken')], new Set(['random'])), ['random', 'chicken'])   // 고른 칩은 오퍼가 줄어도 남는다
})

test('한정, 랜덤 탭에서는 불확정(랜덤) 오퍼를 비교에 넣는다 — 다른 탭은 그대로', () => {
  assert.equal(includesFrom(withCats('random')).random, true)
  assert.equal(includesFrom(withCats('firstCome')).random, true)
  assert.equal(includesFrom(withCats('chicken')).random, false)
  assert.equal(includesFrom(defaultFilters()).random, false)
  const got = applyFilters(special(), withCats('random'))
  assert.equal(displayBestAmount(got[0].offers, includesFrom(withCats('random'))), 7000)   // 불확정 7,000이 그 탭의 최고액이다
})

test('요기요의 최대는 확정 금액으로 읽어 불확정 표시와 정렬 꼴찌에서 벗어난다(2026-11-08)', () => {
  const capped = { platform: 'yogiyo', amount: 11000, qualifier: '최대', certainty: 'capped', kind: 'discount', firstCome: true }
  const other = { platform: 'baemin', amount: 9000, qualifier: '최대', certainty: 'capped', kind: 'discount' }
  const [a, b] = settleYogiyoCaps([{ name: 'A', offers: [capped] }, { name: 'B', offers: [other] }])
  assert.deepEqual([a.offers[0].qualifier, a.offers[0].certainty], [null, 'exact'])
  assert.equal(comparable(a.offers[0]), true)
  assert.equal(b.offers[0].qualifier, '최대') // 다른 앱은 그대로
})

// 요기요 선착순(2026-11-20, #432): 오픈 전엔 한정 칩에서만, 오픈 뒤엔 한정과 전체 둘 다, 소진이면 어디서도 안 보인다. 배민은 그대로.
test('요기요 선착순: 오픈 전엔 한정 칩에서만, 오픈 뒤엔 둘 다, 소진이면 안 보인다', () => {
  const hot = (extra = {}) => ({ platform: 'yogiyo', amount: 4000, firstCome: true, badge: '오후 3시 오픈', ...extra })
  const kst = (h, m) => new Date(Date.UTC(2026, 10, 20, h - 9, m)) // 서울 h시 m분
  const shown = (offer, filters, at) => applyFilters(
    [{ name: 'bhc', category: 'chicken', offers: [{ platform: 'baemin', amount: 3000 }, offer] }], filters, at)
    .flatMap((b) => b.offers).filter((o) => o.firstCome).length
  const before = kst(14, 59)
  const after = kst(15, 0)
  assert.equal(shown(hot(), defaultFilters(), before), 0)
  assert.equal(shown(hot(), withCats('firstCome'), before), 1)
  assert.equal(shown(hot(), defaultFilters(), after), 1)
  assert.equal(shown(hot(), withCats('firstCome'), after), 1)
  for (const at of [before, after]) {
    for (const f of [defaultFilters(), withCats('firstCome')]) assert.equal(shown(hot({ soldOut: true }), f, at), 0)
  }
  assert.equal(shown(hot({ platform: 'baemin' }), defaultFilters(), before), 1) // 배민 선착순은 오픈 전에도 보인다
})

// 쿠팡이츠 릴레이도 같은 규칙(#523). 여는 시각은 badge "N시 오픈"에서 읽는다.
test('쿠팡이츠 릴레이 선착순: 오픈 전엔 한정 칩에서만, 오픈 뒤엔 둘 다, 소진이면 안 보인다', () => {
  const relay = (extra = {}) => ({ platform: 'coupangeats', amount: 4000, firstCome: true, badge: '오후 5시 오픈', ...extra })
  const kst = (h, m) => new Date(Date.UTC(2026, 11, 16, h - 9, m))
  const shown = (offer, filters, at) => applyFilters(
    [{ name: 'bhc', category: 'chicken', offers: [{ platform: 'baemin', amount: 3000 }, offer] }], filters, at)
    .flatMap((b) => b.offers).filter((x) => x.firstCome).length
  const before = kst(16, 59)
  const after = kst(17, 0)
  assert.equal(shown(relay(), defaultFilters(), before), 0)
  assert.equal(shown(relay(), withCats('firstCome'), before), 1)
  assert.equal(shown(relay(), defaultFilters(), after), 1)
  assert.equal(shown(relay(), withCats('firstCome'), after), 1)
  for (const at of [before, after]) {
    for (const f of [defaultFilters(), withCats('firstCome')]) assert.equal(shown(relay({ soldOut: true }), f, at), 0)
  }
  assert.equal(shown(relay({ platform: 'baemin' }), defaultFilters(), before), 1) // 배민은 되돌림 방지
  const brand = { name: 'bhc', offers: [relay({ amount: 3000 }), relay()] }
  const target = brand.offers[0]
  assert.deepEqual(hideUnopenedFirstComeExcept(brand, (x) => x === target, false, before).offers, [target]) // 공유 대상은 남김
})

test('특정메뉴 선착순(배민 사전예약)은 기본 목록에서 정렬 밖(뒤), 한정 칩에서는 할인액으로 선다', () => {
  const pre = (amount) => ({ platform: 'baemin', amount, firstCome: true, qualifier: '특정메뉴', badge: '사전예약' })
  const brands = [
    { name: '파스쿠찌', category: 'cafe', offers: [{ platform: 'baemin', amount: 3000 }, pre(20000)] },
    { name: '뚜레쥬르', category: 'cafe', offers: [pre(9000)] },
    { name: '파리바게뜨', category: 'cafe', offers: [pre(12000)] },
    { name: '이디야', category: 'cafe', offers: [{ platform: 'baemin', amount: 4000 }] },
  ]
  const names = (f) => applyFilters(brands, { ...f, minAmount5k: false }).map((b) => b.name)
  assert.deepEqual(names(defaultFilters()), ['이디야', '파스쿠찌', '파리바게뜨', '뚜레쥬르'])
  assert.equal(applyFilters(brands, { ...defaultFilters(), minAmount5k: false })[1].offers.length, 2) // 숨기지 않는다
  assert.deepEqual(names(withCats('firstCome')), ['파스쿠찌', '파리바게뜨', '뚜레쥬르'])
})

test('카드 대표 금액: 전체에서는 사전예약을 빼고 기본 할인, 한정 칩에서는 한정 할인', () => {
  const offers = [{ platform: 'baemin', amount: 3000 }, { platform: 'baemin', amount: 20000, firstCome: true, qualifier: '특정메뉴', badge: '사전예약' }]
  assert.equal(displayBestAmount(offers, includesFrom(defaultFilters())), 3000)
  assert.equal(displayBestAmount(offers, includesFrom({ ...withCats('firstCome'), includeMenu: true })), 20000)
  assert.equal(displayBestAmount(offers.slice(1), includesFrom(defaultFilters())), null) // 사전예약뿐이면 대표 금액 없음
})

test('공유 링크 브랜드: 공유 대상 오퍼는 오픈 전이어도 남기고, 나머지 요기요 선착순은 목록처럼 거른다', () => {
  const hot = (extra) => ({ platform: 'yogiyo', amount: 4000, firstCome: true, badge: '오후 3시 오픈', ...extra })
  const standing = { platform: 'baemin', amount: 5000 }
  const target = hot({ amount: 3000 })
  const other = hot()
  const at = new Date(Date.UTC(2026, 10, 20, 5, 0)) // 서울 14:00
  const brand = { name: 'bhc', offers: [standing, target, other] }
  assert.deepEqual(hideUnopenedFirstComeExcept(brand, (o) => o === target, false, at).offers, [standing, target])
  assert.equal(hideUnopenedFirstComeExcept({ name: 'x', offers: [standing] }, () => false, false, at).offers.length, 1)
})

test('혜택 칩은 맞는 오퍼만 남긴다', () => {
  const o = (x) => ({ platform: 'baemin', amount: 6000, ...x })
  const brands = [
    { name: 'A', category: 'cafe', offers: [o({ platform: 'own', via: 'naverpay', kind: 'points', percent: 50 })] },
    { name: 'B', category: 'pizza', offers: [o({ tiers: [{ amount: 6000, channel: '포장' }] })] },
    { name: 'C', category: 'chicken', offers: [o({ kind: 'cashback', platform: 'own' })] },
    { name: 'D', category: 'chicken', offers: [o({})] },
    { name: 'E', category: 'chicken', offers: [o({ channel: '포장' })] },
  ]
  const pick = (key) => applyFilters(brands, { ...defaultFilters(), categories: new Set([key]) }).map((b) => b.name).sort()
  assert.deepEqual(pick('instore'), ['A', 'C'])
  assert.deepEqual(visibleCategories(brands.slice(3, 4)).some((c) => c.key === 'instore'), false)
  assert.deepEqual(visibleCategories(brands).some((c) => c.key === 'instore'), true)
})

test('혜택 칩 키는 분류 키와 겹치지 않는다', () => {
  const cats = new Set(CATEGORIES.map((c) => c.key))
  const yml = readFileSync(apiFile('src', 'main', 'resources', 'brands.yml'), 'utf8')
  for (const c of SPECIAL_CATEGORIES) {
    assert.ok(!cats.has(c.key), c.key)
    assert.ok(!new RegExp(String.raw`category:\s*${c.key}\b`).test(yml), c.key)
  }
  assert.ok(new RegExp(String.raw`category:\s*chicken\b`).test(yml))   // 패턴이 실제 분류를 잡는지
  assert.deepEqual(SPECIAL_CATEGORIES.map((c) => c.label), ['한정', '랜덤', '현장결제'])
})

test('?c=는 아는 특수 칩만 받는다', () => {
  assert.equal(categoryFromSearch('?c=instore'), 'instore')
  assert.equal(categoryFromSearch('?c=naverpay'), 'instore')
  assert.equal(categoryFromSearch('?c=chicken'), null)
  assert.equal(categoryFromSearch('?c=%3Cscript%3E'), null)
  assert.equal(categoryFromSearch(''), null)
})

test('칩 주소는 다른 검색 값을 남긴다', () => {
  assert.equal(searchWithCategory('?from=share', 'instore'), '?from=share&c=instore')
  assert.equal(searchWithCategory('?from=share&c=instore', null), '?from=share')
  assert.equal(searchWithCategory('?c=instore', null), '')
})

test('회색 브랜드(품절·특정메뉴뿐)는 금액이 커도 맨 아래', () => {
  const b = (name, amount, extra = {}) => ({ name, offers: [{ platform: 'baemin', amount, certainty: 'exact', kind: 'discount', ...extra }] })
  const brands = [b('품절', 9000, { soldOut: true }), b('메뉴', 12000, { qualifier: '특정메뉴', certainty: 'menuOnly' }), b('보통', 3000)]
  assert.equal(sortBrands(brands, { sorts: [{ key: 'amount', dir: 'desc' }] })[0].name, '보통')
})