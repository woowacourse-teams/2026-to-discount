import { findBrandSuggestions, toDubeolsikHangul } from './brandAutocomplete.js'
// 필터·정렬 규칙. 상단 바(TopBarA)와 목록(App)이 같은
// 규칙을 봐야 해서 한곳에 모은다 — 각자 판단하면 "바에서 고른 것"과
// "화면에 뜬 것"이 어긋난다. (B안 시트·메뉴바는 2026-09-15에 지웠다.)

import { PLATFORMS, OWN, platformsMatching } from './platforms.js'
import { beforeOpen, pageNow } from './pageNow.js'

// 필터 탭 목록. key는 API가 내려주는 brand.category 값과 맞춰야 한다
// (실제 브랜드별 분류는 API 쪽 brands.yml이 단일 출처다).
//
// "전체"는 항목이 아니다. 복수 선택에서 전체는 "아무것도 안 고른 상태"라
// 별도 버튼을 두면 "전체 + 치킨"처럼 뜻이 겹치는 조합이 생긴다.
// 2026-10-19 사용자: 브랜드 5곳 이하 칸(분식 5, 양식 2, 중식 0)은 빈약해 보여 뺐다. 그 브랜드는 '전체'에만 나온다.
// 다시 넣을 때는 brands.yml에서 그 분류 브랜드 수부터 본다.
export const CATEGORIES = [
  { key: 'chicken', label: '치킨' },
  { key: 'pizza', label: '피자' },
  { key: 'fastfood', label: '패스트푸드' },
  { key: 'cafe', label: '카페/디저트' },
  { key: 'convenience', label: '편의점' },
  { key: 'korean', label: '한식' },
  { key: 'japanese', label: '일식' },
]

// 그 분류의 오퍼가 이만큼 이하면 탭을 숨긴다(2026-10-26 사용자: 일식처럼 빈약한 칸). 브랜드가 아니라 오퍼 수다.
export const MIN_CATEGORY_OFFERS = 5

// 한정(선착순), 랜덤 오퍼는 치킨, 피자 같은 분류와 결이 다른 묶음이라 분류 칩 앞에 따로 둔다(2026-11-07 사용자: 전체, 한정, 랜덤, 치킨 …).
// 네이버페이, 자체 할인(적립, 자사 행사)도 같은 특수 칩이다(2026-11-26). via는 배너 오퍼에만 있다.
// 같은 categories 집합에 담기므로 키가 brand.category 값과 겹치면 안 된다. 브랜드가 아니라 오퍼로 가른다.
// 키 firstCome은 API 칸 이름이고 화면 이름만 한정이다.
export const SPECIAL_CATEGORIES = [
  { key: 'firstCome', label: '한정' },
  { key: 'random', label: '랜덤' },
  // 현장결제 하나로 네이버페이, 적립, 자사 행사를 다 묶는다(2026-11-26 사용자). 포장은 칩에서 뺐다
  { key: 'instore', label: '현장결제' },
]
const SPECIAL_MATCH = {
  random: (o) => certaintyOf(o) === 'random',
  firstCome: (o) => o.firstCome === true,
  instore: (o) => o.via === 'naverpay' || o.platform === OWN || kindOf(o) === 'cashback' || kindOf(o) === 'points',
}
export const isSpecialCategory = (key) => Object.hasOwn(SPECIAL_MATCH, key)

/** 주소 ?c=로 특수 칩 하나를 미리 고른다. 분류 칩(치킨 등)과 모르는 값은 버린다. 공유 주소용. */
export function categoryFromSearch(search) {
  const raw = new URLSearchParams(search).get('c')
  const key = raw === 'naverpay' ? 'instore' : raw // 이미 퍼진 옛 주소(2026-11-26 하루)
  return key && isSpecialCategory(key) ? key : null
}

/** 주소의 다른 검색 값은 두고 c만 맞춘다. key가 null이면 c를 지운다. */
export function searchWithCategory(search, key) {
  const q = new URLSearchParams(search)
  if (key) q.set('c', key)
  else q.delete('c')
  const s = q.toString()
  return s ? `?${s}` : ''
}

/**
 * 맞는 오퍼가 하나라도 있는 특수 칩(한정, 랜덤, 네이버페이 등)을 앞에 세우고, 오퍼가 충분한 분류를 뒤에 붙인다. 브랜드를 아직 못 받았으면 분류만 보인다.
 * 지금 골라 둔 칩은 오퍼가 줄어도 남긴다(탭이 사라져 선택을 못 푸는 일을 막는다).
 */
export function visibleCategories(brands, selected = new Set()) {
  if (!brands) return CATEGORIES            // 오퍼를 받기 전에는 특수 칩을 세울 근거가 없다
  const count = new Map()
  for (const b of brands) count.set(b.category, (count.get(b.category) ?? 0) + (b.offers?.length ?? 0))
  const special = SPECIAL_CATEGORIES.filter((c) => selected.has(c.key)
    || brands.some((b) => b.offers?.some(SPECIAL_MATCH[c.key])))
  return [...special, ...CATEGORIES.filter((c) => selected.has(c.key) || (count.get(c.key) ?? 0) > MIN_CATEGORY_OFFERS)]
}

// 멤버십/지역화폐 반영 로직은 아직 없다. delivery-discount-api 레포의
// docs/specs/2026-07-28-product-brief.md에 "UI만 배치, 로직 보류"로 명시된
// 의도적 보류 상태 — 계산 모델이 나오면 그 레포 docs/plans에 계획이 생긴다.
export const MEMBERSHIP_OPTIONS = [
  { key: 'baemin', label: '배민클럽' },
  { key: 'coupangeats', label: '쿠팡와우' },
  { key: 'yogiyo', label: '요기패스' },
  // 지역화폐(땡겨요)는 일단 뺀다(2026-09-19). 멤버십과 결이 달라 자리를 따로 정한 뒤 넣는다.
]
// 멤버십 필터가 실제로 거르는 것(2026-10-04): 오퍼 단위 membership을 식별하는 둘만. 요기패스는 원장에서 식별 못 해 구현 예정.
// 켜짐 = 그 멤버십이 있다 = 전용 오퍼를 보인다. 기본은 둘 다 켜짐(지금까지 화면과 같다). 끄면 그 멤버십 전용 오퍼를 뺀다.
// 업데이트: 이 오퍼(앱, 브랜드, 금액)를 오늘(한국 시각) 처음 봤다 = 어제와 다르다(새로 생겼거나 금액이 바뀌었다).
// 방문자별 판정은 하지 않는다(2026-10-04 사용자). firstSeenAt은 tracker export_data.first_seen이 채운다.
const kstDay = (t) => new Date(t + 9 * 3600e3).toISOString().slice(0, 10)
// 요기요는 % 할인 쿠폰을 없애고 정가 쿠폰만 남겼다(2026-11-08 사용자). 원장에 "즉시 최대 N원"으로 적혀 최대(상한)로 내려온
// 요기요 오퍼의 금액은 그 주문금액에서 받는 확정 금액이다. 불확정으로 그리거나 정렬 맨 아래로 두지 않도록 받자마자 확정으로 읽는다.
// 서버가 내려주는 qualifier, certainty는 그대로 두고 웹이 읽는 값만 바꾼다. 서버 쪽 정리는 원장이 바뀔 때까지의 다리다.
const yogiyoCapped = (o) => o.platform === 'yogiyo' && o.qualifier === '최대'
export function settleYogiyoCaps(brands) {
  return brands.map((b) => (b.offers?.some(yogiyoCapped)
    ? { ...b, offers: b.offers.map((o) => (yogiyoCapped(o) ? { ...o, qualifier: null, certainty: 'exact' } : o)) }
    : b))
}

/** 최고 확정 할인액을 내는 오퍼 중 신규가 있나. 신규 탭과 그 개수가 쓴다. */
export function hasNewBest(offers, include = false) {
  const best = bestConfirmedAmount(offers, include)
  return best != null && offers.some((o) => isUpdated(o) && comparisonAmount(o, include) === best)
}

// 서버가 이력으로 판정한 값(isNew)이 있으면 그것을 따른다(설계 2026-10-09). null = 이력 없음, 신규로 안 친다.
// 칸이 아예 없는 옛 응답만 firstSeenAt 오늘 규칙을 쓴다.
export function isUpdated(offer, now = Date.now()) {
  const t = offer?.firstSeenAt ? Date.parse(offer.firstSeenAt) : NaN
  const today = Number.isFinite(t) && kstDay(t) === kstDay(now)
  if (offer && 'isNew' in offer) return offer.isNew === true
  return today
}

export const MEMBERSHIP_FILTERABLE = { baeminClub: 'baemin', coupangEats: 'coupangeats' }
const ALL_MEMBERSHIPS = () => new Set(Object.values(MEMBERSHIP_FILTERABLE))
export const MEMBERSHIP_LABEL = Object.fromEntries(MEMBERSHIP_OPTIONS.map((m) => [m.key, m.label]))

// 정렬 기준(2026-09-19 개편). 방향이 있는 둘은 라벨 아래 높은순/낮은순 버튼, 나머지 둘은 칩 하나.
// 정렬은 하나만 고른다(2026-09-19). sortBrands는 여럿도 받지만 화면은 하나만 넘긴다.
// 2026-10-18 사용자: 인기순을 맨 앞으로(찾는 사람이 많다).
export const SORT_KEYS = [
  { key: 'popularity', label: '인기순', directional: false },
  { key: 'amount', label: '할인금액', directional: true },
  { key: 'minOrder', label: '최소주문금액', directional: true },
  { key: 'recent', label: '최신순', directional: false },
]

/** 정렬 하나를 "amount_desc" 꼴로. 계측과 격자 키가 쓴다. */
export function sortSignature(sorts) {
  return (sorts || []).map((s) => `${s.key}_${s.dir}`).join('+') || 'none'
}

/** 첫 번째 정렬. 빠른 필터와 옛 호출부가 쓴다. */
export function primarySort(f) {
  return f.sorts?.[0] ?? { key: 'amount', dir: 'desc' }
}

// Set이 들어 있어 상수 하나를 돌려쓰면 한쪽에서 고친 게 다른 쪽에
// 새어 나간다. 부를 때마다 새로 만든다.
/** 시트에서 고르는 기준 금액(2026-10-13 사용자). */
// 시트의 끌기 막대 눈금(2026-10-14 사용자: 칩 대신 수평 막대). 1,000원 단위.
export const MIN_AMOUNT_OPTIONS = Array.from({ length: 10 }, (_, i) => (i + 1) * 1000)
/** 3000 → "3,000원" (2026-10-14 사용자: "n천원" 대신 금액 그대로). */
export const minAmountLabel = (n) => `${n.toLocaleString('ko-KR')}원`
const MIN_AMOUNT_KEY = 'dk_min_amount'
/** 저장된 기준 금액. 없거나 목록 밖 값이면 null. 저장소가 막혀도 멈추지 않는다. */
export function readMinAmount(storage = globalThis.localStorage) {
  try {
    const n = Number(storage?.getItem(MIN_AMOUNT_KEY))
    return MIN_AMOUNT_OPTIONS.includes(n) ? n : null
  } catch { return null }
}
export function saveMinAmount(n, storage = globalThis.localStorage) {
  try { storage?.setItem(MIN_AMOUNT_KEY, String(n)) } catch { /* 저장 못 해도 이번 화면은 그 값으로 돈다 */ }
}

export function defaultFilters() {
  return { ...DEFAULT_SCALARS, platforms: new Set(PLATFORMS.map((p) => p.key)), categories: new Set(), memberships: ALL_MEMBERSHIPS() }
}

const DEFAULT_SCALARS = {
  // 뽑기 쿠폰(qualifier "랜덤")을 "최고 할인" 산정과 정렬에 넣을지(2026-09-18).
  // 목록에서 빼는 것이 아니다 — 카드에는 늘 보인다. 기본은 안 넣는다: 내가 뽑은
  // 값을 그 브랜드의 최고로 세우면 다른 사람에게는 거짓이다.
  includeRandom: false,
  // 특정 메뉴 한정 쿠폰(qualifier "특정메뉴")을 "최고 할인" 산정과 정렬에 넣을지(2026-09-19).
  includeMenu: false,
  // 5,000원 이상 할인만(2026-09-19). 그 아래 오퍼를 카드에서 빼고, 남는 오퍼가 없는 카드는 숨긴다.
  // 2026-10-03부터 기본으로 켰다가(사용자) 2026-11-10에 기본을 끈다(사용자): 4,000원 신규 오퍼가 이 기본에 가려
  // 신규 상단 노출에도 못 올랐다. 켜는 것은 사용자가 시트에서 한다.
  // 배너 분석(docs/metrics/BANNER-TYPES-20261003.md)에서 5천원 미만은 클릭률이 0.7% 안팎이었다.
  minAmount5k: false,
  // 위 거르기의 기준 금액(2026-10-13 사용자). 시트에서 고르고 이 브라우저에 남긴다(readMinAmount).
  minAmount: 5000,
  // 정렬은 하나다(2026-09-19). 처음은 할인액 높은 순.(2026-09-19, 사용자: 우선순위 개념 제거). 처음은 할인액 높은 순 하나.
  sorts: [{ key: 'amount', dir: 'desc' }],
  search: '',
}

export function isDefaultFilters(f) {
  return f.platforms.size === PLATFORMS.length
    && f.categories.size === 0
    && !f.updatedOnly
    && (f.memberships?.size ?? ALL_MEMBERSHIPS().size) === ALL_MEMBERSHIPS().size
    && f.includeRandom === DEFAULT_SCALARS.includeRandom
    && f.includeMenu === DEFAULT_SCALARS.includeMenu
    && f.minAmount5k === DEFAULT_SCALARS.minAmount5k
    && (f.minAmount ?? 5000) === DEFAULT_SCALARS.minAmount
    && sortSignature(f.sorts) === sortSignature(DEFAULT_SCALARS.sorts)
    && f.search.trim() === ''
}

/**
 * 이 오퍼의 확실성. API가 `certainty`를 항상 내려준다(RULES 11, Task 19) - Task 8부터
 * 서버가 옛 원장의 `qualifier`에서 끌어내 응답에 싣는 쪽으로 바뀌었으니, 웹이 그
 * 변환을 다시 할 필요가 없다.
 *
 * 옛 `CERTAINTY_FROM_QUALIFIER` 다리를 지웠다 - 이 앱은 서비스워커도, 응답을 오래
 * 붙드는 캐시도 없어(2026-09-23 확인) 배포가 끝난 뒤 `certainty` 없는 응답을 계속
 * 받을 길이 없다. 배포 겹침 순간에 옛 버전 API가 잠깐 응답해도 `?? 'exact'`가 같은
 * 값으로 떨어져 안전하고, 다음 새로고침이면 사라진다. `offer.qualifier` 자체는
 * 원장 호환으로 API에 남는다.
 */
export function certaintyOf(offer) {
  return offer.certainty ?? 'exact'
}

/** 이 오퍼의 종류. 아직 안 오면 할인으로 본다(옛 응답은 전부 할인이었다). */
export function kindOf(offer) {
  return offer.kind ?? 'discount'
}

/** 1+1, 2+1 묶음 행사인가. 금액 없이 원문으로 서고 카드 오퍼 맨 위에 둔다(2026-10-11 사용자). */
export const isBundle = (offer) => kindOf(offer) === 'bundle'

/** 오퍼 정렬 앞자리: 묶음 행사가 맨 위, 그다음 최대(불확정)를 뒤로. */
export const bundleFirst = (a, b) => isBundle(b) - isBundle(a)

/**
 * 확실성과 무관하게, 이 오퍼가 배달앱끼리 견주는 자리에 낄 수 있는가.
 *
 * api의 OfferComparison.comparable과 같은 축이다. 할인이어야 하고, 품절이
 * 아니어야 하고, 자사(own) 채널이 아니어야 한다. 자사는 오퍼 목록에는
 * 서지만 배달앱끼리 겨루는 "최고 할인" 자리에는 못 낀다(RULES 3).
 */
function comparableAxes(offer) {
  return kindOf(offer) === 'discount' && !offer.soldOut && offer.platform !== OWN
}

/**
 * 카드의 "최고 할인"으로 세울 수 있는 값인가.
 *
 * 같은 판정이 api의 OfferComparison.isBestCandidate에도 있다. 판정표
 * API 저장소 src/test/resources/contracts/certainty-cases.json을 양쪽 테스트가 같이 읽어 어긋남을
 * 막는다(ADR-016).
 */
export function isBestCandidate(offer) {
  return certaintyOf(offer) === 'exact' && comparableAxes(offer)
}

/** 특정 메뉴 한정 쿠폰이 정렬에서 갖는 값. 5,000원 바로 아래다. */
export const MENU_LIMITED_SORTING_AMOUNT = 4999

/**
 * 카드 정렬에 기여하는 금액. 견줄 수 없으면 null이라 아예 안 들어간다.
 *
 * api의 OfferComparison.sortingAmount와 같다. kind·soldOut·platform과
 * 무관하게 확실성만으로 정해진다(그 축은 comparableAxes가 이미 따로 본다).
 */
export function sortingAmount(offer) {
  const c = certaintyOf(offer)
  if (c === 'menuOnly') return MENU_LIMITED_SORTING_AMOUNT
  if (c === 'capped' || c === 'random' || c === 'percent') return null
  return offer.amount ?? null
}

/**
 * 한정 칩이 꺼진 화면(includesFrom이 preorder: false)에서는 사전예약 오퍼가 정렬, 카드 대표 금액, 최고 앱에 안 낀다.
 * 기본 할인이 대표로 서고, 한정 칩에서는 한정 할인이 대표로 선다(2026-12-04 사용자). 오퍼는 카드 목록에 남는다.
 * preorder를 안 넘긴 호출(PopularDock 등)은 지금처럼 넣는다.
 */
const preorderOut = (offer, include) => include?.preorder === false && isPreorder(offer)

/** 넣을 것. `true`는 예전 호출(랜덤만)과 같다. 객체면 {random, menu}. */
function includesOf(include) {
  if (include === true) return { random: true, menu: false }
  if (!include) return { random: false, menu: false }
  return { random: !!include.random, menu: !!include.menu }
}

/**
 * 다른 오퍼와 같은 선에서 견줄 수 있는 값인가. `isBestCandidate`의 얇은
 * 겉옷이다 - exact 판정은 그 함수를 그대로 물려받고, 토글이 켜졌을 때만
 * 그 위에 랜덤·특정메뉴를 얹는다.
 *
 * 판정표(certainty-cases.json)는 사용자 설정을 모른다. "넣기"를 켠
 * 랜덤·특정메뉴는 그 표의 `best`가 아니어도 여기서는 낀다. 표가 답하는
 * 것은 "아무도 안 켰을 때의 기본값"이고, 토글은 그 위에 사용자가 얹는
 * 예외다. capped와 percent는 토글로도 못 넣는다. 상한과 정률은 액면이
 * 아예 없다.
 */
export function comparable(offer, include = false) {
  if (preorderOut(offer, include)) return false
  if (isBestCandidate(offer)) return true
  if (!comparableAxes(offer)) return false
  const inc = includesOf(include)
  const c = certaintyOf(offer)
  if (inc.random && c === 'random') return true
  if (inc.menu && c === 'menuOnly') return true
  return false
}

/**
 * 정렬 천장에 이 오퍼가 기여하는 금액. `bestConfirmedAmount`만 쓰는
 * 내부 함수다 - api의 `OfferComparison.comparisonAmount`처럼 `comparableAxes`와
 * `sortingAmount`(둘 다 판정표가 검사하는 함수)를 그대로 불러 쓴다.
 *
 * 특정메뉴는 토글이 꺼져 있어도 `sortingAmount`의 4,999원으로 정렬 천장에
 * 낀다 - 그 쿠폰뿐인 브랜드가 정렬 기준을 통째로 잃지 않게 하려는 것과
 * 같은 이유다(RULES 3, OfferComparison.java 주석). 토글을 켜면 액면
 * 그대로 올라간다 - "넣기"는 그 오퍼를 진짜 최고 후보로 승격하는
 * 사용자의 선택이라 4,999원 천장에 묶어 둘 이유가 없다. 랜덤도 같다:
 * 꺼져 있으면 sortingAmount가 null이라 안 낀다. 켜면 액면이 오른다.
 */
function comparisonAmount(offer, include) {
  if (preorderOut(offer, include)) return null
  // 1+1 묶음 행사는 최고 할인 후보는 아니지만 정렬값(15,000)으로 목록에 선다(2026-10-11 사용자). API와 같다.
  if (isBundle(offer) && !offer.soldOut) return offer.amount ?? null
  if (!comparableAxes(offer)) return null
  const inc = includesOf(include)
  const c = certaintyOf(offer)
  if (inc.random && c === 'random') return offer.amount ?? null
  if (inc.menu && c === 'menuOnly') return offer.amount ?? null
  return sortingAmount(offer)
}

/**
 * 그 카드의 최고 확정 할인액. `comparisonAmount`를 오퍼마다 불러 최댓값을
 * 낸다. 견줄 수 없는 값(capped·percent, 토글 꺼진 random)은 null이라
 * 아예 안 낀다.
 */
export function bestConfirmedAmount(offers, include = false) {
  const amounts = offers.map((o) => comparisonAmount(o, include)).filter((v) => v != null)
  return amounts.length === 0 ? null : Math.max(...amounts)
}

/** 그 카드에서 가장 낮은 최소주문금액. 못 읽은 값은 없는 것으로 친다. */
export function lowestMinOrder(offers) {
  const known = offers.map((o) => o.minOrderAmount).filter((v) => v != null)
  return known.length === 0 ? null : Math.min(...known)
}

/**
 * API가 준 순서 위에 사용자가 고른 기준으로 다시 세운다.
 *
 * <p>API는 이미 "확정 할인 큰 순, 확정 없는 브랜드는 전부 뒤로"로 내려준다
 * (BrandComparison.byBestDiscount). 그 규칙을 여기서도 지켜야 정렬 기준을
 * 바꿨을 뿐인데 불확정 브랜드가 위로 튀어오르지 않는다. 확정 유무를 먼저
 * 가르고, 같은 군 안에서만 고른 기준으로 견준다.
 *
 * <p>기준값이 없는 카드(최소주문금액을 하나도 못 읽은 경우)는 그 군의 맨
 * 뒤로 보낸다 — 방향과 무관하다. 모르는 값을 0이나 무한대로 치면 오름차순
 * 맨 앞이나 내림차순 맨 앞에 엉뚱하게 올라온다.
 */
/** 가장 최근 관측 시각. 최신순이 쓴다. 없으면 null. */
export function latestCaptured(offers) {
  const ts = offers.map((o) => o.capturedAt).filter(Boolean)
  return ts.length === 0 ? null : ts.reduce((a, b) => (a > b ? a : b))
}

function sortValue(brand, key, include) {
  if (key === 'minOrder') return lowestMinOrder(brand.offers)
  // 2026-10-18 사용자: 인기순은 HOT 목록(24시간 사람 수)과 같은 순서. 같으면 이번 주(7일) 수로 가른다.
  // ponytail: 두 수를 한 값으로 접는다. 7일 수가 백만을 넘으면 자리 올림.
  if (key === 'popularity') return (brand.popularityToday ?? 0) * 1e6 + (brand.popularity ?? 0)
  if (key === 'recent') return latestCaptured(brand.offers)
  return bestConfirmedAmount(brand.offers, include)
}

/** 필터 상태에서 "넣을 것"만 뽑는다. comparable/bestConfirmedAmount/sortBrands가 받는 꼴. */
export function includesFrom(f) {
  // 한정, 랜덤 탭에서는 불확정(랜덤) 오퍼를 비교에서 빼지 않는다 — 그 탭의 목적이 그 오퍼를 보는 것이다(2026-11-07 사용자).
  const inSpecialTab = [...(f.categories ?? [])].some(isSpecialCategory)
  return { random: !!f.includeRandom || inSpecialTab, menu: !!f.includeMenu, preorder: [...(f.categories ?? [])].includes('firstCome') }
}

// 인기·최신은 방향 버튼이 없다. 항상 높은 순(많이 눌린 순, 최근 순).
const FIXED_DIR = { popularity: 'desc', recent: 'desc' }

/** 쿠폰 금액 옆 채널 칩("포장", "배달"). 금액이 같은 구간의 채널, 없으면 badge 글자에서. 모르면 null(있을 때만 그린다). */
export function channelOf(offer) {
  const tier = (offer.tiers ?? []).find((t) => t.channel && t.amount === offer.amount)
  if (tier) return tier.channel
  const m = /포장|배달/.exec(offer.badge ?? '')
  return m ? m[0] : null
}

// #351. 동점 가르기. 앞 키가 같을 때만 다음 키(최소주문 → 채널 → 멤버십 → 플랫폼).
// 플랫폼 순서는 PLATFORMS(필터 칩 순서: 땡겨요가 요기요 앞)와 다르다. 따로 둔다.
const TIE_PLATFORM_ORDER = ['baemin', 'coupangeats', 'yogiyo', 'ddangyo']
const TIE_CHANNEL_RANK = { 배달: 1, 포장: 2 } // null, '배달/포장'은 0, 그 밖은 3
const rankOf = (order, v) => { const i = order.indexOf(v); return i < 0 ? order.length : i }
const channelRank = (o) => { const c = channelOf(o); return c == null || c === '배달/포장' ? 0 : (TIE_CHANNEL_RANK[c] ?? 3) }
const hasMembership = (o) => (o.membership && o.membership !== 'none' ? 1 : 0)
// 둘 다 모르면 0. (null ?? Infinity) 끼리 빼면 NaN이 나온다.
const byMin = (a, b) => (a == null && b == null ? 0 : (a ?? Infinity) - (b ?? Infinity))

export function compareOfferTie(a, b) {
  return byMin(a.minOrderAmount, b.minOrderAmount)
    || channelRank(a) - channelRank(b)
    || hasMembership(a) - hasMembership(b)
    || rankOf(TIE_PLATFORM_ORDER, a.platform) - rankOf(TIE_PLATFORM_ORDER, b.platform)
}
export function compareOffers(a, b) {
  return (b.amount ?? -1) - (a.amount ?? -1) || compareOfferTie(a, b)
}

/** 브랜드 목록의 동점 가르기에 쓰는 대표 오퍼. 카드 대표(splitOffers의 best)와 같은 집합에서 compareOfferTie로 가장 앞선 것. 없으면 null. */
export function tieRepresentative(offers, include) {
  // 묶음 행사는 comparable이 거짓이라 따로 거르지 않아도 빠진다.
  const top = displayBestAmount(offers, include)
  if (top == null) return null
  const cands = offers.filter((o) => comparable(o, include) && !o.soldOut && o.amount === top)
  return cands.sort(compareOfferTie)[0] ?? null
}

/** 카드 금액이 회색으로 그려지는 오퍼(CouponCard stateLabel, v2 cardOf dim과 같은 조건). */
export const grayOffer = (o) => !!(o.soldOut || beforeOpen(o) || o.qualifier === '랜덤' || o.qualifier === '특정메뉴')
// ponytail: 오퍼가 전부 회색일 때만 회색 브랜드. 대표만 회색이고 다른 오퍼가 살아 있는 드문 경우는 안 내린다.
export const grayBrand = (b) => b.offers.length > 0 && b.offers.every(grayOffer)

export function sortBrands(brands, { sorts, includeRandom = false, include = null }) {
  const inc = include ?? includeRandom
  const reps = new Map(brands.map((b) => [b, tieRepresentative(b.offers, inc)]))
  // 인기순·최신순은 "무엇으로 줄 세우나"라 고르면 맨 앞이다. 할인금액이 기본으로 켜져 있어
  // 뒤에 두면 인기순이 동점 처리에만 쓰여 눌러도 화면이 안 바뀐다(2026-09-19 실측).
  const PRECEDENCE = ['popularity', 'recent', 'amount', 'minOrder']
  const order = (k) => PRECEDENCE.indexOf(k)
  // 우선순위는 고른 순서가 아니라 고정(그 외 → 할인금액 → 최소주문금액).
  const keys = [...(sorts && sorts.length ? sorts : DEFAULT_SCALARS.sorts)]
    .sort((a, b) => order(a.key) - order(b.key))
    .map((s) => ({ key: s.key, dir: FIXED_DIR[s.key] ?? s.dir }))

  return [...brands].sort((a, b) => {
    // 회색 브랜드(품절, 오픈 전, 랜덤, 특정메뉴뿐)는 어떤 기준으로도 맨 아래(2026-11-28 사용자).
    const ag = grayBrand(a)
    const bg = grayBrand(b)
    if (ag !== bg) return ag ? 1 : -1
    // 확정이 없는 브랜드는 어떤 기준으로도 뒤에 둔다(API와 같은 규칙).
    const aConfirmed = bestConfirmedAmount(a.offers, inc) != null
    const bConfirmed = bestConfirmedAmount(b.offers, inc) != null
    if (aConfirmed !== bConfirmed) return aConfirmed ? -1 : 1

    // 앞 기준이 같을 때만 다음 기준으로 넘어간다.
    for (const { key, dir } of keys) {
      const av = sortValue(a, key, inc)
      const bv = sortValue(b, key, inc)
      if (av == null && bv == null) continue
      if (av == null) return 1
      if (bv == null) return -1
      if (av !== bv) {
        const d = dir === 'asc' ? 1 : -1
        return (typeof av === 'string' ? av.localeCompare(bv) : av - bv) * d
      }
    }
    // 대표 오퍼 키(최소주문 → 채널 → 멤버십 → 플랫폼). 대표 없는 쪽이 뒤: 이름으로 바로 넘기면 순환이 생긴다.
    const ar = reps.get(a)
    const br = reps.get(b)
    if (ar && br) { const t = compareOfferTie(ar, br); if (t) return t } else if (ar || br) return ar ? -1 : 1
    // 값이 같으면 이름으로 고정한다 — 안 그러면 같은 입력에 순서가 흔들린다.
    return a.name.localeCompare(b.name, 'ko')
  })
}

/** 오픈 전 선착순을 전체 화면에서 숨기는 앱. 쿠팡이츠 릴레이는 #523(2026-12-16)에 더했다. 배민은 FirstComeLinkFilter 때문에 뺀다. */
const HIDE_UNOPENED_FIRST_COME = new Set(['yogiyo', 'coupangeats'])

/**
 * 요기요(와 쿠팡이츠) 선착순은 소진이면 어디서도 안 보이고, 오픈 전이면 한정 칩에서만 보인다(2026-11-20 사용자, #432).
 * 열리기 전 쿠폰이 전체 화면에 상시 할인과 같은 줄로 서면 받을 수 있는 할인으로 읽힌다. 배민 선착순은 오픈 전에도 쿠폰이
 * 미리 보이는 허브로 보내는 설계(API FirstComeLinkFilter)가 있어 건드리지 않는다.
 */
const hiddenFirstCome = (o, firstComeChip, now) =>
  HIDE_UNOPENED_FIRST_COME.has(o.platform) && o.firstCome === true && (o.soldOut === true || (!firstComeChip && beforeOpen(o, now)))

/** 특정메뉴 선착순(배민 사전예약 케이크 등, tracker #692). 숨기지 않고 정렬 밖에 둔다(2026-12-04 사용자). */
export const isPreorder = (o) => o.firstCome === true && o.qualifier === '특정메뉴'

/**
 * 한정 칩이 꺼져 있으면 사전예약 오퍼는 정렬에 안 낀다: 다른 오퍼로 브랜드를 세우고, 사전예약뿐인 브랜드는
 * 정렬된 목록 뒤에 저희끼리 정렬해 둔다. 한정 칩에서는 다른 오퍼와 같이 할인액으로 선다(2026-12-04 사용자).
 */
function sortOutPreorder(brands, opts) {
  const back = new Map()
  const main = []
  const rest = []
  for (const b of brands) {
    const offers = b.offers.filter((o) => !isPreorder(o))
    if (offers.length === 0) rest.push(b)
    else { const v = offers.length === b.offers.length ? b : { ...b, offers }; back.set(v, b); main.push(v) }
  }
  return [...sortBrands(main, opts).map((v) => back.get(v)), ...sortBrands(rest, { ...opts, include: { ...opts.include, preorder: true } })]
}

/**
 * 공유 링크로 연 브랜드(걸러지지 않은 원본)에서 공유 대상 오퍼는 그대로 두고, 나머지는 목록과 같은 규칙으로 거른다(#433 리뷰).
 * 받은 사람은 링크가 가리키는 오퍼를 오픈 전이나 소진이어도 봐야 한다. 같은 브랜드의 다른 요기요 선착순까지 전체 화면에 끼면 안 된다.
 */
export function hideUnopenedFirstComeExcept(brand, isShared, firstComeChip, now = pageNow()) {
  const offers = brand.offers.filter((o) => isShared(o) || !hiddenFirstCome(o, firstComeChip, now))
  return offers.length === brand.offers.length ? brand : { ...brand, offers }
}

/**
 * 필터를 적용한 목록. 플랫폼 토글은 카드를 거르는 게 아니라 그 앱의
 * 오퍼를 켜고 끈다 — 끈 앱 금액이 카드에 남아 있으면 토글이 무슨 일을
 * 했는지 알 수 없고 "최고 할인"도 끈 앱 값으로 잡힌다.
 */
export function applyFilters(brands, filters, now = pageNow()) {
  const q = filters.search.trim()
  const special = [...filters.categories].filter(isSpecialCategory)
  const firstComeChip = special.includes('firstCome')
  // 검색어가 앱 이름이면(배민, 쿠팡, 요기요, 한영 전환 포함) 그 앱의 오퍼가 있는 브랜드를 찾고 카드엔 그 앱 오퍼만 남긴다.
  // 브랜드 이름으로도 맞는 브랜드는 그대로 둔다(이름이 이긴다).
  const platformHits = q === '' ? new Set() : new Set([...platformsMatching(q), ...platformsMatching(toDubeolsikHangul(q))])
  const visible = brands
    .map((b) => {
      const offers = b.offers.filter((o) => (o.platform === OWN || filters.platforms.has(o.platform))
        // 검색 중에는 금액으로 거르지 않는다. 브랜드를 이름으로 찾았는데 5천원 미만이라 안 보이면 없는 줄 안다.
        // 1+1 묶음 행사는 금액이 없어도 5천원 거르기에 안 걸린다(2026-10-11 KFC 1+1이 안 떴다).
        && (!filters.minAmount5k || q !== '' || isBundle(o) || (o.amount ?? 0) >= (filters.minAmount ?? 5000))
        // 없는 멤버십의 전용 오퍼는 뺀다(MEMBERSHIP_FILTERABLE).
        && !(MEMBERSHIP_FILTERABLE[o.membership] && filters.memberships && !filters.memberships.has(MEMBERSHIP_FILTERABLE[o.membership]))
        && !hiddenFirstCome(o, firstComeChip, now))
      return offers.length === b.offers.length ? b : { ...b, offers }
    })
    .map((b) => {
      // 이름, 별칭으로 맞을 때만 오퍼를 그대로 둔다. 메뉴명이 맞은 것은 이름이 맞은 것이 아니다(#417 리뷰).
      if (platformHits.size === 0 || findBrandSuggestions([{ ...b, menus: [] }], q, 1).length > 0) return b
      const offers = b.offers.filter((o) => platformHits.has(o.platform))
      return offers.length === b.offers.length ? b : { ...b, offers }
    })
    // 특수 칩(한정, 랜덤, 네이버페이 등)만으로 들어온 브랜드(자기 분류 칩이 안 켜진 브랜드)는 그 오퍼만 남긴다. 카드에 상시 오퍼까지 섞이면
    // 칩을 켠 이유가 안 보인다. 분류 칩이 같이 켜진 브랜드는 그대로 둔다.
    .map((b) => {
      if (special.length === 0 || filters.categories.has(b.category)) return b
      const offers = b.offers.filter((o) => special.some((k) => SPECIAL_MATCH[k](o)))
      return offers.length === b.offers.length ? b : { ...b, offers }
    })
    .filter((b) => {
      if (b.offers.length === 0) return false
      // 업데이트만(메인 화면 쿠폰 카드 쪽 "업데이트 N곳" 칸): 오늘 처음 본 오퍼가 하나라도 있는 브랜드만.
      // 2026-10-05 사용자: 신규 탭은 최고 오퍼가 신규인 브랜드만(배지는 모든 신규 오퍼에 붙는다).
      if (filters.updatedOnly && !hasNewBest(b.offers, includesFrom(filters))) return false
      // 목록 검색도 자동완성과 같은 규칙으로 찾는다: 별칭, 메뉴명, 초성, 한영 전환(2026-10-08).
      // 전에는 대표명 포함만 봐서 "비비큐", "뿌링클", 소문자 "bhc"가 0건이었다.
      // 앱 이름 검색이면 위에서 그 앱 오퍼가 없는 브랜드는 오퍼가 비어 이미 빠졌다.
      if (q !== '' && platformHits.size === 0 && findBrandSuggestions([b], q, 1).length === 0) return false
      // 아무 분류도 안 고르면 전체다.
      if (filters.categories.size === 0) return true
      // 특수 칩이 켜져 있으면 위에서 오퍼를 이미 가렸다 — 남은 브랜드는 그 칩의 대상이다.
      return filters.categories.has(b.category) || special.length > 0
    })
  const include = includesFrom(filters)
  const sorted = firstComeChip ? sortBrands(visible, { ...filters, include }) : sortOutPreorder(visible, { ...filters, include })
  // 2026-10-15 사용자: 신규 탭 대신 기본 정렬일 때 신규(최고 오퍼가 신규인 브랜드)를 맨 위로. 신규끼리도 기본 정렬 순서.
  // 정렬을 바꾸면 끌어올리지 않고 전체 정렬을 따른다.
  if (sortSignature(filters.sorts) !== sortSignature(DEFAULT_SCALARS.sorts)) return sorted
  const isNew = (b) => hasNewBest(b.offers, include)
  return [...sorted.filter(isNew), ...sorted.filter((b) => !isNew(b))]
}

/**
 * 순위에서 고른 브랜드가 카드로 서게 하는 가장 작은 필터 변경(#219).
 * listFor(f)는 필터 f로 그려질 카드 이름 목록(숨김까지 적용한 것)을 돌려준다.
 * 분류만, 검색만, 둘 다 순서로 시험해 가장 적게 지운다. 어떻게 해도 안 서면 null.
 * 푸는 조건은 App.jsx rankBrands가 떼는 조건(분류, 검색)과 같아야 한다.
 */
export function revealFilters(filters, name, listFor) {
  const has = (f) => listFor(f).includes(name)
  if (has(filters)) return { filters, cleared: [] }
  const noCategory = { ...filters, categories: new Set() }
  const noSearch = { ...filters, search: '' }
  const neither = { ...noCategory, search: '' }
  if (filters.categories.size > 0 && has(noCategory)) return { filters: noCategory, cleared: ['category'] }
  if (filters.search.trim() !== '' && has(noSearch)) return { filters: noSearch, cleared: ['search'] }
  if (has(neither)) return { filters: neither, cleared: ['category', 'search'] }
  return null
}

/**
 * 기본 정렬에서 맨 위로 올라온 이유: 이름 → 'new'(신규 앞). 올라오지 않은 브랜드는 담지 않는다.
 * 노출과 클릭에 `pin`으로 실어, 같은 브랜드가 고정일 때와 아닐 때를 가른다(2026-10-27, 정렬 효과 분석).
 * 순서를 만드는 applyFilters(신규 앞)와 같은 조건을 쓴다. 한쪽만 고치면 표시가 어긋나서
 * filters.test.js가 실제 순서와 대조한다.
 */
export function pinKinds(brands, filters) {
  const kinds = new Map()
  if (sortSignature(filters.sorts) !== sortSignature(DEFAULT_SCALARS.sorts)) return kinds
  const include = includesFrom(filters)
  for (const b of brands) if (hasNewBest(b.offers, include)) kinds.set(b.name, 'new')
  return kinds
}

/**
 * 오퍼 목록을 그릴 때 쓰는 React 키.
 *
 * 앱 이름만으로는 겹친다. 서버는 같은 (브랜드, 앱)에 확정 오퍼와 랜덤 오퍼를 따로
 * 세운다(BrandComparisonService의 slot이 `platform`, `platform#random`, `platform#first-come`이다).
 * 선착순 배너는 같은 브랜드의 상시 할인과 다른 쿠폰이라 따로 선다(2026-09-30).
 * 둘이 함께 서면 키가 같아져 React가 한 줄을 지우거나 엉뚱한 자리에 다시 그린다.
 * 서버가 가르는 기준을 그대로 쓴다.
 */
export function offerKey(offer) {
  if (offer.firstCome) return `${offer.platform}#first-come`
  return certaintyOf(offer) === 'random' ? `${offer.platform}#random` : offer.platform
}

/**
 * 그 브랜드 카드에 큰 글씨로 찍을 최고 할인액. 없으면 null.
 *
 * `bestConfirmedAmount`와 가르는 이유 - 그 함수는 정렬 천장을 채우려고 특정메뉴
 * 쿠폰뿐인 브랜드에 MENU_LIMITED_SORTING_AMOUNT(4,999원)를 끼워 넣는다. 화면에
 * 4,999원을 진짜 가격처럼 찍으면 안 된다. 여기서는 넣을지만 `comparable`로 가르고
 * 금액은 항상 오퍼의 액면을 쓴다.
 *
 * 규칙은 하나(RULES 3)인데 "정렬 순서"와 "화면에 찍을 값"이 갈라야 해서 두 함수가
 * 된다. 두 함수를 한 파일에 나란히 두는 이유가 그것이다 - App.jsx에 흩어져 있으면
 * 한쪽만 고쳐도 아무도 모른다(2026-09-24 지적).
 */
export function displayBestAmount(offers, include = false) {
  const plain = offers.filter((o) => comparable(o, include) && o.amount != null && !o.soldOut)
  return plain.length === 0 ? null : Math.max(...plain.map((o) => o.amount))
}
