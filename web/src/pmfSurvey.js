export const SURVEY_ID = 'pmf-2026-11'
function surveyHash(visitorId, purpose) {
  let hash = 2166136261
  for (const char of `${SURVEY_ID}:${purpose}:${visitorId}`) {
    hash = Math.imul(hash ^ char.charCodeAt(0), 16777619)
  }
  return hash >>> 0
}

export function surveyArm(visitorId) {
  const bucket = surveyHash(visitorId, 'entry-v1') / 0x100000000
  return bucket < 0.2 ? 'dock' : 'inline'
}

export function inlineSurveyBeforeCard(visitorId) {
  const bucket = surveyHash(visitorId, 'inline-position-v1') / 0x100000000
  if (bucket < 0.4) return 2
  return bucket < 0.8 ? 3 : 4
}

export const PMF_QUESTION = '저희 제품을 더 이상 쓸 수 없다면 어떨거 같으신가요?'
export const PMF_OPTIONS = [
  ['very_disappointed', '매우 실망'], ['somewhat_disappointed', '약간 실망'],
  ['not_disappointed', '실망하지 않음'], ['no_longer_using', '더 이상 쓰지 않음'],
]
export const FOLLOW_UP = [
  { id: 'benefit', title: '가장 도움이 되는 점이 무엇인가요?', options: [
    ['new_discounts', '새로운 할인 확인'], ['compare_apps', '여러 배달앱의 할인 비교'],
    ['save_money', '더 저렴하게 주문할 할인 찾기'], ['conditions', '할인율이 적용된 금액과 조건 확인'],
    ['no_benefit', '아직 도움이 되는 점을 느끼지 못함'], ['other', '기타'],
  ] },
  { id: 'missing', title: '가장 아쉬운 점이 무엇인가요?', options: [
    ['few_discounts', '원하는 브랜드나 할인이 부족함'], ['expired', '이미 끝난 할인이 표시됨'],
    ['hard_to_find', '원하는 할인을 찾기 어려움'], ['conditions', '할인 조건을 이해하기 어려움'],
    ['small_discount', '제공되는 할인 혜택이 기대보다 작음'], ['none', '특별히 아쉬운 점이 없음'], ['other', '기타'],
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
export function validDraft(draft) {
  return PMF_OPTIONS.some(([key]) => key === draft.choice) && FOLLOW_UP.every(q => {
    const value = draft[q.id]
    return !value || (q.options.some(([key]) => key === value)
      && (value !== 'other' || ((draft[`${q.id}_text`] || '').length <= 200)))
  })
}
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

export function canAdvanceQuestion(question, draft) {
  const value = draft[question.id]
  return question.options.some(([key]) => key === value)
    && (value !== 'other' || ((draft[`${question.id}_text`] || '').length <= 200))
}
// 첫 page_view가 원장에 도착하기 전의 조회를 최종 탈락으로 보지 않는다.
// 5, 10, 20, 40초로 늦춘다. 같은 공유기 뒤 여러 기기가 5초 주기로 몰려 nginx 분당 한도(IP당 60건)에 429가 났다(2026-11-12 17시대 440건).
export const retryMs = attempts => 5000 * 2 ** (attempts - 1)
export const isEligible = status => Boolean(status.surveyId === SURVEY_ID && status.enabled && status.eligible)
export const awaitingPageView = status => Boolean(status.enabled && status.state === 'available' && !status.eligible)
