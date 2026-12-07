// 배너 비노출군(#348): 방문자 10%에게 배너를 그리지 않아 배너가 링크 클릭을 늘렸는지 잰다.
// 방문자 id 해시로 정해 한 방문자는 계속 같은 군이다. 솔트가 설문 군(pmfSurvey.js)과 달라 두 군 나누기는 서로 독립이다.
// 실험을 끝내면 SHARE를 0으로 둔다(이벤트의 banner_holdout은 모두 false가 된다).
export const SHARE = 0.1

let holdout = false

export function inBannerHoldout(visitorId) {
  let hash = 2166136261
  for (const char of `banner-holdout-v1:${visitorId}`) hash = Math.imul(hash ^ char.charCodeAt(0), 16777619)
  return (hash >>> 0) / 0x100000000 < SHARE
}

// main.jsx가 첫 이벤트 전에 한 번 부른다. 서버 렌더와 시험은 부르지 않아 노출군(false)이다.
export function decideBannerHoldout(visitorId) {
  holdout = !!visitorId && inBannerHoldout(visitorId)
  return holdout
}

export const bannerHoldout = () => holdout
