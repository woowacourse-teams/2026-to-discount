// 방문 측정. 자체 서버 원장과 PostHog SDK로 나눈다 — 개인 식별로 이어질
// 값은 원래 안 받는다.
// Vercel Analytics(main.jsx)와 GA4(ga4.js, 임시)도 별도로 붙어 있다 —
// 셋의 관계는 SiteFooter 고지 문구와 docs/decisions/ADR-002 참고.
//
// 수집하지 않는 것: 원본 IP(서버가 날짜별 솔트로 해시), UA 문자열,
// 유입 URL 원본(direct/internal/external 구분만), 쿠키(localStorage만 씀).
// visitorId는 이 브라우저가 만든 난수라 지우면 그대로 끊긴다.

import { API_BASE } from './api.js'
import { getAnalyticsContext, getEntryFrom } from './analytics-context.js'
import { optedOut } from './privacy.js'
import { noteExit, noteHidden, takeReturn } from './linkReturn.js'
import { uiVariant } from './variant.js'
import { shareAnalyticsProps } from './shareAttribution.js'
import { bannerHoldout } from './bannerHoldout.js'

import { inApp, standalone } from './telemetry.js'
import { gaState } from './ga4.js'

const MAX_PENDING_POSTHOG_EVENTS = 100

// 이벤트마다 한 번만 발급하는 UUID다. 이 객체가 메모리 큐에 남아 있는 동안
// sendBeacon 실패 뒤 fetch로 폴백해도 같은 eventId가 PostHog $insert_id까지 간다.
function createEventId() {
  if (typeof crypto.randomUUID === 'function') return crypto.randomUUID()

  const bytes = crypto.getRandomValues(new Uint8Array(16))
  bytes[6] = (bytes[6] & 0x0f) | 0x40
  bytes[8] = (bytes[8] & 0x3f) | 0x80
  const hex = Array.from(bytes, (b) => b.toString(16).padStart(2, '0')).join('')
  return `${hex.slice(0, 8)}-${hex.slice(8, 12)}-${hex.slice(12, 16)}-${hex.slice(16, 20)}-${hex.slice(20)}`
}

// 유입 원본 URL은 안 보낸다 — 어디서 왔는지 분류만 필요하다.
function referrerKind() {
  const ref = document.referrer
  if (!ref) return 'direct'
  try {
    return new URL(ref).host === location.host ? 'internal' : 'external'
  } catch {
    return 'direct'
  }
}

// 유입처(2026-12-09): 첫 이벤트에만 외부 리퍼러의 호스트와 UTM 세 값을 싣는다.
// 전체 URL, 경로, 그 밖의 쿼리(검색어 포함)는 싣지 않는다.
const UTM_KEYS = ['utm_source', 'utm_medium', 'utm_campaign']
export function sourceProps(referrer, href, ownHost) {
  const out = {}
  try {
    const host = new URL(referrer).host
    if (host && host !== ownHost) out.refHost = host
  } catch { /* 리퍼러 없음 */ }
  try {
    const q = new URL(href).searchParams
    for (const k of UTM_KEYS) if (q.get(k)) out[k] = q.get(k)
  } catch { /* 주소 파싱 실패 */ }
  return out
}
let firstEventSent = false

// 처음 이벤트를 만들 때 읽는다. 모듈을 읽는 순간 window를 만지면 서버 렌더(SSR)에서 죽는다.
let context = null
const makeContext = () => ({
  ...getAnalyticsContext(),
  device: window.matchMedia('(hover: hover)').matches ? 'desktop' : 'mobile',
  viewport: `${window.innerWidth}x${window.innerHeight}`,
  referrer: referrerKind(),
  // 어느 화면 안을 보고 있었는지. 안 붙이면 클릭 수만 쌓이고 "어느
  // 화면에서 눌렀나"를 되짚을 수 없다.
  variant: uiVariant,
})

// 지금 걸려 있는 조건. 링크를 누른 순간 어떤 필터 상태였는지가 "분류를
// 설정한 사람이 실제로 이동까지 하는가"의 답이라, 이벤트마다 실어 보낸다.
// 화면이 바꿔주고 여기서는 들고만 있는다 — 이벤트를 쏘는 자리마다 상태를
// prop으로 끌고 다니면 새 필터가 늘 때 빠뜨린다.
let filterContext = {}
// 메인 화면 A/B(2026-10-05 ~ 10-17)는 쿠폰 카드로 끝났다. 집계가 이어지게 home 값은 계속 싣는다.
let homeContext = { home: 'coupon' }
// 홈 A/B(#291): main.jsx가 첫 이벤트 전에 이번 방문의 안(coupon | v2)을 정한다. 강제한 방문은 home_forced=1.
export function setHomeContext(arm, forced = false) {
  homeContext = forced ? { home: arm, home_forced: 1 } : { home: arm }
}
// 모든 이벤트 props에 싣는 공통 키. 서버 BRAND_SEARCH_PROPS가 이 이름을 모두 받는지
// scripts/verify-analytics-event-contract.mjs가 맞댄다. 공통 키를 늘리면 여기에도 적는다.
export const ALL_EVENT_PROP_KEYS = ['home', 'home_forced', 'entryFrom', 'banner_holdout']
function entryFromProps() {
  const entryFrom = getEntryFrom()
  return entryFrom ? { entryFrom } : {}
}

export function setFilterContext(next) {
  filterContext = next
}

let queue = []
let flushTimer = null
let postHogState = 'disabled'
let postHogSink = null
let pendingPostHogEvents = []

function warnPostHog(message, error) {
  if (import.meta.env?.DEV) console.warn(message, error)
}

function captureWithSink(sink, event) {
  try {
    sink(event)
  } catch (error) {
    // SDK 실패가 자체 원장 기록이나 사용자 기능을 막지 않게 한다.
    warnPostHog('PostHog 이벤트 fan-out에 실패했습니다.', error)
  }
}

function fanOutToPostHog(event) {
  if (postHogState === 'ready') {
    captureWithSink(postHogSink, event)
    return
  }
  if (postHogState !== 'buffering') return

  if (pendingPostHogEvents.length >= MAX_PENDING_POSTHOG_EVENTS) {
    warnPostHog('PostHog 대기 큐가 가득 차 새 이벤트를 건너뜁니다.')
    return
  }
  pendingPostHogEvents.push(event)
}

export function enablePostHogFanout() {
  if (postHogState === 'ready') return false
  if (postHogState === 'buffering') return true
  postHogState = 'buffering'
  return true
}

export function registerPostHogSink(sink) {
  if (postHogState !== 'buffering' || typeof sink !== 'function') return false

  const pending = pendingPostHogEvents
  pendingPostHogEvents = []
  for (const event of pending) captureWithSink(sink, event)

  postHogSink = sink
  postHogState = 'ready'
  return true
}

export function disablePostHogFanout() {
  postHogState = 'disabled'
  postHogSink = null
  pendingPostHogEvents = []
}

// main.jsx와 검증 코드가 같은 시작 순서를 사용한다. 첫 page_view 전에 fan-out을
// 켜야 SDK 청크가 준비될 때까지 동일 이벤트 객체를 보관할 수 있다.
export function startAnalyticsDelivery({ postHogConfigured, startPostHog }) {
  if (postHogConfigured) enablePostHogFanout()
  startAnalytics()
  if (postHogConfigured && typeof startPostHog === 'function') startPostHog()
}

function createAnalyticsEvent(event, additions = {}) {
  const { props, ...eventFields } = additions
  return {
    eventId: createEventId(),
    event,
    ...(context ??= makeContext()),
    path: location.pathname,
    ...eventFields,
    // 이벤트 고유 값이 먼저다. 서버가 props를 앞에서부터 세어 자르는데
    // (EventController.MAX_PROPS), 맥락을 앞에 두니 잘리는 쪽이 하필
    // 그 이벤트가 말하려던 값이었다 — banner_impression의 position이
    // 통째로 유실돼 상단/하단 구분이 안 됐다(2026-08-22). 넘치면 맥락이
    // 먼저 떨어져야 한다.
    // home 값(homeContext)은 모든 이벤트에 싣는다. 서버가 18개에서 자르므로(EventController.MAX_PROPS)
    // 필터 맥락보다 앞에 둔다: 링크 클릭은 고유 13 + A/B 1 + 필터 4 = 18이라 넘치면 필터가 먼저 떨어진다.
    // entryFrom(주소 ?from=, #221)도 필터 맥락 앞이다. 값이 없으면 키를 안 만든다.
    // banner_holdout(배너 비노출군, #348)도 모든 이벤트에 싣는다. 두 군을 PostHog에서 가르는 유일한 칸이다.
    props: { ...shareAnalyticsProps(), ...props, ...firstSourceProps(), ...homeContext, banner_holdout: bannerHoldout(), ...entryFromProps(), ...filterContext },

    clientTs: new Date().toISOString(),
  }
}

function firstSourceProps() {
  if (firstEventSent) return {}
  firstEventSent = true
  return sourceProps(document.referrer, location.href, location.host)
}

function enqueue(event, scheduleFlush = true) {
  queue.push(event)
  fanOutToPostHog(event)

  if (!scheduleFlush) return
  // 클릭마다 요청을 날리지 않고 잠깐 모은다.
  if (!flushTimer) flushTimer = setTimeout(() => flush(), 3000)
  if (queue.length >= 10) flush()
}

function post(body, useBeacon) {
  const url = `${API_BASE}/api/events`
  const json = JSON.stringify(body)
  // 페이지가 닫히는 중에는 fetch가 취소된다. 체류 시간이 바로 그 순간에
  // 나오므로 sendBeacon이 없으면 체류 데이터가 통째로 유실된다.
  //
  // 단, 비콘은 반드시 text/plain으로 보낸다. application/json은 CORS
  // 프리플라이트를 유발하는데 sendBeacon은 프리플라이트를 못 해서 아무
  // 경고 없이 그냥 사라진다(실제로 이 방식으로 체류 데이터가 통째로
  // 유실됐다). text/plain은 단순 요청이라 프리플라이트가 없다 —
  // 서버는 본문을 문자열로 받아 직접 파싱한다.
  if (useBeacon && navigator.sendBeacon) {
    // 큐잉에 실패하면(false) fetch로 한 번 더 시도한다. true를 받았는데도
    // 실제로 안 나가는 환경이 있어 이걸로 전부 막지는 못하지만, 확실히
    // 실패한 경우까지 버릴 이유는 없다.
    if (navigator.sendBeacon(url, new Blob([json], { type: 'text/plain;charset=UTF-8' }))) return
  }
  fetch(url, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: json,
    keepalive: true,
  }).catch(() => {})
}

function flush(useBeacon = false) {
  if (queue.length === 0) return
  const batch = queue
  queue = []
  clearTimeout(flushTimer)
  flushTimer = null
  post(batch, useBeacon)
}

export function track(event, props) {
  if (optedOut()) return
  // 배달앱으로 나간 순간(linkReturn.js). 돌아오면 app_return을 보낸다.
  if (event === 'offer_link_click' || event === 'banner_click') noteExit(props)
  enqueue(createAnalyticsEvent(event, {
    props,
  }))
}

// 체류 시간은 "보고 있던 시간"이어야 한다. 탭을 백그라운드로 돌린 시간은
// 빼야 실제로 읽은 시간에 가까워진다.
let visibleSince = typeof document !== 'undefined' && document.visibilityState === 'visible' ? Date.now() : null
let activeMs = 0
let exitSent = false

function accumulate() {
  if (visibleSince != null) {
    activeMs += Date.now() - visibleSince
    visibleSince = null
  }
}

function sendExit() {
  if (optedOut() || exitSent) return
  accumulate()
  exitSent = true
  enqueue(createAnalyticsEvent('page_exit', {
    dwellMs: activeMs,
    // 임시 GA4 누락 원인 측정(2026-12-09 ~ 2026-12-16, 12-16에 이 줄과 ga4.js gaState를 뺀다).
    // ga: 1 스크립트 로드됨, 0 로드 실패(차단기 추정), wait 아직 안 띄움. dwellMs로 10초 미만 비율을 센다.
    props: { ga: gaState() },
  }), false)
  flush(true)
}

export function startAnalytics() {
  if (optedOut()) return
  // inApp: 카카오톡 인앱 브라우저, standalone: 홈 화면에 설치해 연 것(2026-10-14)
  track('page_view', { inApp: inApp(), standalone: !!standalone() })
  // 같은 탭으로 배달앱에 갔다가 새로 열린 경우(linkReturn.js)
  const reopened = takeReturn(Date.now(), undefined, { reloaded: true })
  if (reopened) track('app_return', reopened)

  document.addEventListener('visibilitychange', () => {
    if (document.visibilityState === 'visible') {
      visibleSince = Date.now()
      exitSent = false
      // 새 탭이나 앱으로 갔다가 이 화면으로 돌아왔다
      const back = takeReturn()
      if (back) track('app_return', back)
    } else {
      noteHidden()
      // 모바일에서는 탭 전환이 곧 이탈인 경우가 많아 여기서 확정 전송한다.
      sendExit()
    }
  })
  // pagehide가 모바일 사파리 포함해 가장 확실하게 불린다.
  window.addEventListener('pagehide', sendExit)
}
