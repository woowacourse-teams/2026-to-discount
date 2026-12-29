import { resolveApiBase } from './apiBase.js'
import { settleYogiyoCaps } from './filters.js'

// 브라우저와 SSR은 같은 빌드 설정을 사용한다. 상대경로나 /api 프록시로 대체하지 않는다.
export const API_BASE = resolveApiBase(import.meta.env?.VITE_API_BASE_URL, import.meta.env?.VITE_APP_ENV)

// 응답 없는 서버에서 "불러오는 중"에 멈추지 않게 조회를 10초 뒤 끊는다(#588). 본문 읽기까지 덮는다.
// AbortSignal.timeout이 없는 옛 브라우저는 undefined라 제한 없이 보낸다. 제보, 설문 전송에는 쓰지 않는다(중복 저장 위험).
const TIMEOUT_MS = 10_000
function timeoutSignal() {
  return typeof AbortSignal !== 'undefined' && typeof AbortSignal.timeout === 'function'
    ? AbortSignal.timeout(TIMEOUT_MS) : undefined
}

export async function fetchBrands() {
  const res = await fetch(`${API_BASE}/api/brands`, { signal: timeoutSignal() })
  if (!res.ok) throw new Error(`API ${res.status}`)
  return settleYogiyoCaps(await res.json())
}

// 오늘 띄울 배너만 내려온다 — 기간 판정은 서버(Asia/Seoul)가 하고 정렬도
// 서버가 끝내 준다. 프론트는 받은 순서대로 돌리기만 한다.
export async function fetchBanners() {
  // index.html이 먼저 보낸 요청이 있으면 그 응답을 한 번만 쓴다. 실패했으면 여기서 다시 부른다.
  const early = typeof window !== 'undefined' ? window.__bannersEarly : null
  if (early) {
    window.__bannersEarly = null
    const got = await early
    if (Array.isArray(got)) return got
  }
  const res = await fetch(`${API_BASE}/api/banners`, { signal: timeoutSignal() })
  if (!res.ok) throw new Error(`API ${res.status}`)
  return res.json()
}

// 1달 기록은 전 브랜드 묶음(/api/history)을 처음 한 번만 받아 나눠 쓴다. 브랜드마다 받았더니
// 시트를 빨리 넘기는 사용자가 분당 제한에 걸렸다(2026-12-10, 1분 76건 → 429). 묶음은 gzip 19KB.
// 실패하면 다음 호출에서 다시 받는다. 404(묶음 경로가 없는 서버)는 기억해 두고 다시 묻지 않는다.
let bundle = null
function historyBundle() {
  bundle ??= fetch(`${API_BASE}/api/history?range=1m`, { signal: timeoutSignal() })
    .then((res) => (res.ok ? res.json() : Promise.reject(new Error(`API ${res.status}`, { cause: res.status }))))
    .catch((e) => { if (e.cause !== 404) bundle = null; throw e })
  return bundle
}

// 요청 실패, 비정상 응답, 파싱 오류는 예외다. "기록 없음"과 "못 받음"을 화면이 가르게 한다(#547).
// 묶음에 브랜드가 없으면 서버가 정상 응답으로 알려 준 기록 없음이라 빈 결과를 돌린다.
export async function fetchHistory(brand, range = '1m') {
  if (range === '1m') {
    try {
      return (await historyBundle())[brand] ?? { best: [], byPlatform: {} }
    } catch {
      // 묶음 경로가 아직 없는 서버(배포 순서)면 브랜드별로 받는다.
    }
  }
  const res = await fetch(`${API_BASE}/api/brands/${encodeURIComponent(brand)}/history?range=${encodeURIComponent(range)}`, { signal: timeoutSignal() })
  if (!res.ok) throw new Error(`API ${res.status}`)
  return res.json()
}
