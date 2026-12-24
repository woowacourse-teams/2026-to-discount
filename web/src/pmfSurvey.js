export const SURVEY_ID = 'pmf-2026-11'
// 설문 자리는 목록 사이 하나다(2026-12-24 사용자). 눌러야 열리던 하단 안내는 153명 중 응답 0명이라 없앴다.
export const SURVEY_ARM = 'inline'

// 몇 번째 카드 앞에 놓을지. 방문자마다 고정이다.
export function inlineSurveyBeforeCard(visitorId) {
  let hash = 2166136261
  for (const char of `${SURVEY_ID}:inline-position-v1:${visitorId}`) hash = Math.imul(hash ^ char.charCodeAt(0), 16777619)
  const bucket = (hash >>> 0) / 0x100000000
  if (bucket < 0.4) return 2
  return bucket < 0.8 ? 3 : 4
}

// 문구는 2026-12-24에 바꿨다. 저장값은 그대로지만 묻는 말이 달라져 앞의 응답 53건과 비율을 바로 견주지 않는다.
export const PMF_QUESTION = '이 서비스가 없어진다면 어떨 것 같으세요?'
export const PMF_OPTIONS = [
  ['very_disappointed', '많이 아쉬워요'], ['somewhat_disappointed', '조금 아쉬워요'],
  ['not_disappointed', '괜찮아요'], ['no_longer_using', '이제 잘 안 써요'],
]
export const FOLLOW_UP = [
  { id: 'benefit', title: '어떤 점이 가장 좋으세요?', options: [
    ['new_discounts', '새 할인을 알 수 있어서'], ['compare_apps', '여러 앱을 한 번에 비교해서'],
    ['save_money', '더 싸게 주문할 수 있어서'], ['conditions', '할인 금액과 조건이 잘 보여서'],
    ['no_benefit', '아직 잘 모르겠어요'], ['other', '기타'],
  ] },
  { id: 'missing', title: '어떤 점이 가장 아쉬우세요?', options: [
    ['few_discounts', '원하는 브랜드나 할인이 없어요'], ['expired', '끝난 할인이 보여요'],
    ['hard_to_find', '할인을 찾기 어려워요'], ['conditions', '조건이 헷갈려요'],
    ['small_discount', '할인이 기대보다 작아요'], ['none', '딱히 없어요'], ['other', '기타'],
  ] },
]
const KEY = `dk_survey_${SURVEY_ID}`
// 56일(서버 REASK_AFTER와 같은 값). 이 안에서는 서버에 묻지 않아 방문마다 조회가 늘지 않게 한다.
export const REASK_MS = 56 * 24 * 60 * 60 * 1000
export function terminalState(storage = globalThis.localStorage, now = Date.now()) {
  try {
    const value = storage.getItem(KEY)
    if (value === 'dismissed') return value
    const m = /^answered:(\d+):(.+)$/.exec(value ?? '')
    const at = m ? Date.parse(m[2]) : NaN
    // 옛 값 answered와 깨진 값은 서버에 묻는다.
    return Number.isFinite(at) && now - at < REASK_MS ? 'answered' : null
  } catch { return null }
}
export function rememberTerminal(value, storage) {
  try { (storage ?? globalThis.localStorage).setItem(KEY, value) } catch { /* 서버 기록으로도 중복 참여를 막는다. */ }
}
export function rememberAnswered(round, storage, now = Date.now()) {
  rememberTerminal(`answered:${round}:${new Date(now).toISOString()}`, storage)
}
// 첫 문항 답에 따라 이유 문항 하나를 고른다(설계 6-3).
export const followUpFor = choice => FOLLOW_UP.find(q => q.id === (['very_disappointed', 'somewhat_disappointed'].includes(choice) ? 'benefit' : 'missing'))
export function submission(draft, context) {
  const answers = {}
  for (const q of FOLLOW_UP) {
    if (!draft[q.id]) continue
    answers[q.id] = draft[q.id]
    const text = (draft[`${q.id}_text`] || '').trim()
    if (draft[q.id] === 'other' && text) answers[`${q.id}_text`] = text
  }
  const body = { visitorId: context.visitorId, sessionId: context.sessionId, surveyId: SURVEY_ID, choice: draft.choice, answers }
  if (Number.isInteger(context.round) && context.round > 0) body.round = context.round
  return body
}

export function canPreviewSurvey(env) {
  return env.DEV === true || env.VITE_APP_ENV === 'development'
}

// 첫 page_view가 원장에 도착하기 전의 조회를 최종 탈락으로 보지 않는다.
// 5, 10, 20, 40초로 늦춘다. 같은 공유기 뒤 여러 기기가 5초 주기로 몰려 nginx 분당 한도(IP당 60건)에 429가 났다(2026-11-12 17시대 440건).
export const retryMs = attempts => 5000 * 2 ** (attempts - 1)
export const isEligible = status => Boolean(status.surveyId === SURVEY_ID && status.enabled && status.eligible)
export const awaitingPageView = status => Boolean(status.enabled && status.state === 'available' && !status.eligible)
